package dev.pulse.monitor

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.Environment
import android.os.PowerManager
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import java.io.File
import kotlin.math.abs

class MonitorRepository(context: Context) {
    private val appContext = context.applicationContext
    private val activityManager = appContext.getSystemService(ActivityManager::class.java)
    private val batteryManager = appContext.getSystemService(BatteryManager::class.java)
    private val powerManager = appContext.getSystemService(PowerManager::class.java)
    val batteryHealthEstimator = BatteryHealthEstimator(appContext)

    private var previousCpuTimes: Map<String, CpuTimes> = emptyMap()
    private var previousAppCpu: AppCpuTimes? = null
    private var previousNetwork: NetworkCounters? = null
    private var previousGpuBusy: GpuBusy? = null
    private var policyCoreFiles: Map<Int, File>? = null

    private val clockTicks: Long = runCatching {
        Os.sysconf(OsConstants._SC_CLK_TCK)
    }.getOrDefault(100L).coerceAtLeast(1L)

    fun sample(privileged: PrivilegedTelemetry = PrivilegedTelemetry.EMPTY): MonitorSnapshot {
        return MonitorSnapshot(
            timestamp = System.currentTimeMillis(),
            cpu = readCpu(privileged),
            gpu = readGpu(privileged),
            memory = readMemory(),
            battery = readBattery(),
            storage = readStorage(),
            network = readNetwork(),
            device = readDevice(),
        )
    }

    private fun readCpu(privileged: PrivilegedTelemetry): CpuSnapshot {
        val directTimes = readLines("/proc/stat")
            .filter { it.startsWith("cpu") }
            .mapNotNull { line -> CpuParser.parseTimes(line)?.let { line.substringBefore(' ') to it } }
            .toMap()
        val currentTimes = directTimes + privileged.cpuTimes
        val previous = previousCpuTimes
        val statCoreIds = currentTimes.keys.mapNotNull { key ->
            key.removePrefix("cpu").toIntOrNull()
        }
        val possibleCoreIds = readTrimmed("/sys/devices/system/cpu/possible")
            ?.let(CpuParser::parseCoreRanges)
            .orEmpty()
        val coreIds = when {
            possibleCoreIds.isNotEmpty() -> possibleCoreIds
            statCoreIds.isNotEmpty() -> statCoreIds.sorted()
            else -> (0 until Runtime.getRuntime().availableProcessors()).toList()
        }

        val overall: Reading<Float> = currentTimes["cpu"]?.let { current ->
            val usage = CpuParser.usagePercent(previous["cpu"], current)
            if (usage != null) {
                Reading.Value(usage)
            } else {
                Reading.Unavailable(if (previous.isEmpty()) "正在采样" else "统计已重置")
            }
        } ?: Reading.Unavailable("系统未开放 CPU 统计")

        val cores = coreIds.map { id ->
            val current = currentTimes["cpu$id"]
            val usage: Reading<Float> = current?.let {
                val value = CpuParser.usagePercent(previous["cpu$id"], current)
                if (value != null) {
                    Reading.Value(value)
                } else {
                    Reading.Unavailable(if (previous.isEmpty()) "正在采样" else "暂无增量")
                }
            } ?: Reading.Unavailable(
                when {
                    readTrimmed("/sys/devices/system/cpu/cpu$id/online") == "0" -> "离线"
                    File("/sys/devices/system/cpu/cpu$id").exists() -> "无独立计数"
                    else -> "未开放"
                }
            )
            CoreSnapshot(
                id = id,
                usage = usage,
                frequencyKhz = readCoreFrequency(id, privileged),
                maxFrequencyKhz = readCoreMaxFrequency(id, privileged),
            )
        }
        previousCpuTimes = currentTimes

        return CpuSnapshot(
            coreCount = coreIds.size,
            overallUsage = overall,
            appUsage = readAppCpuUsage(),
            cores = cores,
        )
    }

    private fun readCoreFrequency(id: Int, privileged: PrivilegedTelemetry): Reading<Long> {
        if (id in privileged.offlineCores) return Reading.Unavailable("离线")
        privileged.cpuFrequenciesKhz[id]?.let { return Reading.Value(it) }
        val root = "/sys/devices/system/cpu/cpu$id"
        if (readTrimmed("$root/online") == "0") return Reading.Unavailable("离线")
        val value = readTrimmed("$root/cpufreq/scaling_cur_freq")?.toLongOrNull()
            ?: readTrimmed("$root/cpufreq/cpuinfo_cur_freq")?.toLongOrNull()
            ?: readPolicyFrequency(id)
        return if (value != null && value > 0) {
            Reading.Value(value)
        } else {
            Reading.Unavailable(if (privileged.serviceUid != null) "ADB 已连接，节点不可读" else "未开放")
        }
    }

    private fun readCoreMaxFrequency(id: Int, privileged: PrivilegedTelemetry): Long? {
        privileged.cpuMaxFrequenciesKhz[id]?.let { return it }
        readTrimmed("/sys/devices/system/cpu/cpu$id/cpufreq/cpuinfo_max_freq")?.toLongOrNull()?.let { return it }
        val files = policyCoreFiles ?: loadPolicyCoreFiles().also { policyCoreFiles = it }
        return files[id]?.let { policy ->
            readTrimmed("${policy.absolutePath}/cpuinfo_max_freq")?.toLongOrNull()
        }
    }

    private fun readPolicyFrequency(id: Int): Long? {
        val files = policyCoreFiles ?: loadPolicyCoreFiles().also { policyCoreFiles = it }
        val directory = files[id] ?: return null
        return listOf("scaling_cur_freq", "cpuinfo_cur_freq").firstNotNullOfOrNull { name ->
            readTrimmed("${directory.absolutePath}/$name")?.toLongOrNull()
        }
    }

    private fun loadPolicyCoreFiles(): Map<Int, File> {
        val result = mutableMapOf<Int, File>()
        val policies = runCatching {
            File("/sys/devices/system/cpu/cpufreq").listFiles()?.filter { it.name.startsWith("policy") }
        }.getOrNull().orEmpty()
        policies.forEach { policy ->
            val ids = listOf("affected_cpus", "related_cpus").firstNotNullOfOrNull { name ->
                readTrimmed("${policy.absolutePath}/$name")
            }?.let(CpuParser::parseCoreRanges).orEmpty().ifEmpty {
                listOfNotNull(policy.name.removePrefix("policy").toIntOrNull())
            }
            ids.forEach { id -> result.putIfAbsent(id, policy) }
        }
        return result
    }

    private fun readAppCpuUsage(): Reading<Float> {
        val jiffies = readSelfCpuJiffies() ?: return Reading.Unavailable("无法读取本进程统计")
        val now = AppCpuTimes(jiffies, SystemClock.elapsedRealtime())
        val previous = previousAppCpu
        previousAppCpu = now
        if (previous == null) return Reading.Unavailable("正在采样")
        val elapsedMillis = now.elapsedMillis - previous.elapsedMillis
        val deltaJiffies = now.jiffies - previous.jiffies
        if (elapsedMillis <= 0 || deltaJiffies < 0) return Reading.Unavailable("正在重新采样")
        val usage = deltaJiffies * 1000f * 100f / (clockTicks * elapsedMillis)
        return Reading.Value(usage)
    }

    private fun readSelfCpuJiffies(): Long? {
        val line = readLines("/proc/self/stat").firstOrNull() ?: return null
        val endOfName = line.lastIndexOf(')')
        if (endOfName < 0 || endOfName + 2 > line.length) return null
        val fields = line.substring(endOfName + 2).split(' ')
        if (fields.size <= 12) return null
        val user = fields[11].toLongOrNull() ?: return null
        val system = fields[12].toLongOrNull() ?: return null
        return user + system
    }

    private fun readGpu(privileged: PrivilegedTelemetry): GpuSnapshot {
        val directLoadPaths = listOf(
            "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage",
            "/sys/class/kgsl/kgsl-3d0/devfreq/gpuload",
            "/sys/class/misc/mali0/device/utilization",
            "/sys/devices/platform/gpusys/utilization",
        )
        val devfreq = gpuDevfreqDirectory()
        val devfreqLoad = devfreq?.let { dir ->
            listOf("load", "utilization", "gpu_load").firstNotNullOfOrNull { name ->
                readTrimmed("${dir.absolutePath}/$name")
            }
        }
        val directLoad = privileged.gpuLoad
            ?: directLoadPaths.firstNotNullOfOrNull(::readTrimmed)
            ?: devfreqLoad
        val usage: Reading<Float> = directLoad?.let(::parsePercentage)?.let { value ->
            Reading.Value(value.coerceIn(0f, 100f))
        } ?: readGpuBusyUsage(privileged.gpuBusy, privileged.serviceUid != null)

        // Only read frequency nodes whose kernel interface is defined in Hz.
        val frequencyPaths = buildList {
            add("/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq")
            add("/sys/class/kgsl/kgsl-3d0/gpuclk")
            devfreq?.let { add("${it.absolutePath}/cur_freq") }
        }
        val frequencyHz = privileged.gpuFrequencyHz ?: frequencyPaths.firstNotNullOfOrNull { path ->
            readTrimmed(path)?.toLongOrNull()
        }
        val frequency: Reading<Double> = frequencyHz
            ?.let(PrivilegedTelemetry::gpuFrequencyMHz)
            ?.let { Reading.Value(it) }
            ?: Reading.Unavailable(if (privileged.serviceUid != null) "ADB 已连接，GPU 频率节点不可读" else "未开放")
        val driver = privileged.gpuDriver?.let { "$it · ADB/Root" } ?: when {
            directLoadPaths.any { File(it).exists() } || File("/sys/class/kgsl/kgsl-3d0").exists() -> "Qualcomm KGSL / 厂商节点"
            devfreq != null -> "devfreq：${devfreq.name}"
            else -> null
        }
        return GpuSnapshot(usage, frequency, driver)
    }

    private fun readGpuBusyUsage(privilegedBusy: Pair<Long, Long>?, enhanced: Boolean): Reading<Float> {
        val values = privilegedBusy?.let { listOf(it.first, it.second) }
            ?: readTrimmed("/sys/class/kgsl/kgsl-3d0/gpubusy")
                ?.split(Regex("\\s+"))
                ?.mapNotNull(String::toLongOrNull)
        if (values == null || values.size < 2 || values[1] <= 0) {
            return Reading.Unavailable(if (enhanced) "ADB 已连接，GPU 节点不可读" else "系统未开放 GPU 统计")
        }
        val current = GpuBusy(values[0], values[1])
        val previous = previousGpuBusy
        previousGpuBusy = current
        if (previous == null) return Reading.Unavailable("正在采样")
        val busyDelta = current.busy - previous.busy
        val totalDelta = current.total - previous.total
        if (busyDelta < 0 || totalDelta <= 0 || busyDelta > totalDelta) {
            return Reading.Unavailable("正在重新采样")
        }
        return Reading.Value(busyDelta * 100f / totalDelta)
    }

    private fun gpuDevfreqDirectory(): File? {
        return runCatching {
            File("/sys/class/devfreq").listFiles()?.firstOrNull { dir ->
                val name = dir.name.lowercase()
                name.contains("gpu") || name.contains("mali") || name.contains("kgsl") || name.contains("g3d")
            }
        }.getOrNull()
    }

    private fun parsePercentage(value: String): Float? {
        return Regex("-?\\d+(?:\\.\\d+)?").find(value)?.value?.toFloatOrNull()
    }

    private fun readMemory(): MemorySnapshot {
        val info = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(info)
        val pss = runCatching {
            val stats = activityManager.getProcessMemoryInfo(intArrayOf(Process.myPid())).firstOrNull()
            stats?.totalPss?.takeIf { it > 0 }?.times(1024L)
        }.getOrNull()
        return MemorySnapshot(
            totalBytes = info.totalMem,
            availableBytes = info.availMem,
            appPssBytes = if (pss != null) Reading.Value(pss) else Reading.Unavailable("系统未提供 PSS"),
        )
    }

    private fun readBattery(): BatterySnapshot {
        val intent = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val rawLevel = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 0) ?: 0
        val level = if (rawLevel >= 0 && scale > 0) (rawLevel * 100 + scale / 2) / scale else -1
        val statusCode = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = statusCode == BatteryManager.BATTERY_STATUS_CHARGING ||
            statusCode == BatteryManager.BATTERY_STATUS_FULL
        val chargeMicroAh = batteryManager.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        val estimate = if (level in 0..100 && chargeMicroAh > 0) {
            batteryHealthEstimator.update(level, chargeMicroAh, charging)
        } else {
            batteryHealthEstimator.currentEstimate().copy(
                note = if (chargeMicroAh <= 0) "此设备未开放有效充电计，无法估算容量" else "等待有效电量数据"
            )
        }

        val temperatureRaw = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            ?: Int.MIN_VALUE
        val voltageRaw = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, Int.MIN_VALUE)
            ?: Int.MIN_VALUE
        val currentMicroAmps = batteryManager.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        val current = currentMicroAmps.takeIf { it != Long.MIN_VALUE }?.let { microAmps ->
            Reading.Value(microAmps / 1000f)
        } ?: Reading.Unavailable("未开放")
        val voltage = voltageRaw.takeIf { it > 0 }?.let { millivolts ->
            Reading.Value(millivolts / 1000f)
        } ?: Reading.Unavailable("未开放")
        val power = if (current is Reading.Value && voltage is Reading.Value) {
            Reading.Value(abs(current.value / 1000f * voltage.value))
        } else {
            Reading.Unavailable("需要电流与电压读数")
        }

        return BatterySnapshot(
            level = if (level in 0..100) Reading.Value(level) else Reading.Unavailable("未开放"),
            status = batteryStatus(statusCode),
            systemHealth = batteryHealth(intent?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1) ?: -1),
            temperatureC = if (temperatureRaw > -1000) {
                Reading.Value(temperatureRaw / 10f)
            } else {
                Reading.Unavailable("未开放")
            },
            voltageV = voltage,
            currentMa = current,
            estimatedPowerW = power,
            chargeCounterMah = if (chargeMicroAh > 0) {
                Reading.Value(chargeMicroAh / 1000)
            } else {
                Reading.Unavailable("未开放")
            },
            designCapacityMah = batteryHealthEstimator.designCapacity(),
            designCapacitySource = batteryHealthEstimator.designCapacitySource(),
            estimatedFullCapacityMah = estimate.fullCapacityMah,
            estimatedHealthPercent = estimate.healthPercent,
            estimateSamples = estimate.samples,
            estimateNote = estimate.note,
        )
    }

    private fun batteryStatus(status: Int): String = when (status) {
        BatteryManager.BATTERY_STATUS_CHARGING -> "充电中"
        BatteryManager.BATTERY_STATUS_DISCHARGING -> "放电中"
        BatteryManager.BATTERY_STATUS_FULL -> "已充满"
        BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "未充电"
        else -> "状态未知"
    }

    private fun batteryHealth(health: Int): String = when (health) {
        BatteryManager.BATTERY_HEALTH_GOOD -> "良好（系统状态）"
        BatteryManager.BATTERY_HEALTH_OVERHEAT -> "过热"
        BatteryManager.BATTERY_HEALTH_DEAD -> "失效"
        BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "过压"
        BatteryManager.BATTERY_HEALTH_COLD -> "过冷"
        BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "故障"
        else -> "未知"
    }

    private fun readStorage(): StorageSnapshot {
        val stat = StatFs(Environment.getDataDirectory().absolutePath)
        return StorageSnapshot(totalBytes = stat.totalBytes, freeBytes = stat.availableBytes)
    }

    private fun readNetwork(): NetworkSnapshot {
        val rx = TrafficStats.getTotalRxBytes()
        val tx = TrafficStats.getTotalTxBytes()
        if (rx < 0 || tx < 0) {
            return NetworkSnapshot(
                Reading.Unavailable("系统未提供计数器"),
                Reading.Unavailable("系统未提供计数器"),
            )
        }
        val now = NetworkCounters(rx, tx, SystemClock.elapsedRealtime())
        val previous = previousNetwork
        previousNetwork = now
        if (previous == null) {
            return NetworkSnapshot(Reading.Unavailable("正在建立基准"), Reading.Unavailable("正在建立基准"))
        }
        val elapsedSeconds = (now.elapsedMillis - previous.elapsedMillis) / 1000.0
        val rxDelta = now.rxBytes - previous.rxBytes
        val txDelta = now.txBytes - previous.txBytes
        if (elapsedSeconds <= 0 || rxDelta < 0 || txDelta < 0) {
            return NetworkSnapshot(Reading.Unavailable("正在重新采样"), Reading.Unavailable("正在重新采样"))
        }
        return NetworkSnapshot(
            Reading.Value(rxDelta / elapsedSeconds),
            Reading.Value(txDelta / elapsedSeconds),
        )
    }

    private fun readDevice(): DeviceSnapshot {
        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            when (powerManager.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> "正常"
                PowerManager.THERMAL_STATUS_LIGHT -> "轻度热压力"
                PowerManager.THERMAL_STATUS_MODERATE -> "中度热压力"
                PowerManager.THERMAL_STATUS_SEVERE -> "严重热压力"
                PowerManager.THERMAL_STATUS_CRITICAL -> "临界热压力"
                PowerManager.THERMAL_STATUS_EMERGENCY -> "紧急热压力"
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "即将热关机"
                else -> "未知"
            }
        } else {
            "需要 Android 10+"
        }
        val manufacturer = Build.MANUFACTURER.orEmpty().trim()
        val model = Build.MODEL.orEmpty().trim()
        val fullModel = if (model.startsWith(manufacturer, ignoreCase = true)) model else "$manufacturer $model"
        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else Build.HARDWARE
        return DeviceSnapshot(
            model = fullModel.trim().ifBlank { "未知设备" },
            soc = soc.orEmpty().ifBlank { "未知 SoC" },
            androidVersion = "Android ${Build.VERSION.RELEASE} · API ${Build.VERSION.SDK_INT}",
            uptimeMillis = SystemClock.elapsedRealtime(),
            thermalStatus = thermal,
        )
    }

    private fun readTrimmed(path: String): String? {
        return runCatching { File(path).readText().trim() }.getOrNull()?.takeIf(String::isNotEmpty)
    }

    private fun readLines(path: String): List<String> {
        return runCatching { File(path).readLines() }.getOrDefault(emptyList())
    }

    private data class AppCpuTimes(val jiffies: Long, val elapsedMillis: Long)
    private data class NetworkCounters(val rxBytes: Long, val txBytes: Long, val elapsedMillis: Long)
    private data class GpuBusy(val busy: Long, val total: Long)
}
