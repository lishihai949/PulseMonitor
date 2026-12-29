package dev.pulse.monitor

import kotlin.math.abs

object OverlayText {
    fun content(kind: OverlayKind, snapshot: MonitorSnapshot?, expanded: Boolean): String {
        if (snapshot == null) return "正在等待监测数据…"
        return when (kind) {
            OverlayKind.PROCESSOR -> processor(snapshot, expanded)
            OverlayKind.MEMORY -> memory(snapshot, expanded)
            OverlayKind.BATTERY -> battery(snapshot, expanded)
            OverlayKind.DEVICE -> device(snapshot, expanded)
        }
    }

    private fun processor(snapshot: MonitorSnapshot, expanded: Boolean): String = buildString {
        val cpu = snapshot.cpu
        val gpu = snapshot.gpu
        line("CPU", percent(cpu.overallUsage))
        line("GPU", percent(gpu.usage))
        if (expanded) {
            line("核心数量", "${cpu.coreCount} 核")
            line("本 App CPU", percent(cpu.appUsage))
            cpu.cores.forEach { core ->
                line(
                    "核心 ${core.id}",
                    "${percent(core.usage)} · ${value(core.frequencyKhz, ::formatFrequency)}",
                )
            }
            line("GPU 频率", value(gpu.frequencyMHz, ::formatMegahertz))
            gpu.driver?.let { line("GPU 驱动", it) }
        } else {
            line("GPU 频率", value(gpu.frequencyMHz, ::formatMegahertz))
        }
    }.trimEnd()

    private fun memory(snapshot: MonitorSnapshot, expanded: Boolean): String = buildString {
        val memory = snapshot.memory
        line("内存占用", "${memory.usedPercent.oneDecimal()}%")
        if (expanded) {
            line("已用", formatBytes(memory.usedBytes))
            line("可用", formatBytes(memory.availableBytes))
            line("总量", formatBytes(memory.totalBytes))
            line("本 App PSS", value(memory.appPssBytes, ::formatBytes))
        } else {
            line("可用", formatBytes(memory.availableBytes))
        }
    }.trimEnd()

    private fun battery(snapshot: MonitorSnapshot, expanded: Boolean): String = buildString {
        val battery = snapshot.battery
        line("电量", value(battery.level) { "$it%" })
        line("状态", battery.status)
        if (expanded) {
            line("系统健康", battery.systemHealth)
            line("温度", value(battery.temperatureC) { "${it.oneDecimal()} °C" })
            line("电压", value(battery.voltageV) { "${it.oneDecimal()} V" })
            line("电流", value(battery.currentMa) { "${it.oneDecimal()} mA" })
            line("瞬时功率", value(battery.estimatedPowerW) { "${abs(it).oneDecimal()} W" })
            line("电荷计数", value(battery.chargeCounterMah) { "$it mAh" })
            line("设计容量", battery.designCapacityMah?.let { "$it mAh" } ?: "未提供")
            line("容量来源", battery.designCapacitySource)
            line("满充容量估算", battery.estimatedFullCapacityMah?.let { "${it.oneDecimal()} mAh" } ?: "样本不足")
            line("容量健康度估算", battery.estimatedHealthPercent?.let { "${it.oneDecimal()}%" } ?: "待估算")
            line("估算样本", "${battery.estimateSamples} 组")
            line("估算说明", battery.estimateNote)
        } else {
            line("温度", value(battery.temperatureC) { "${it.oneDecimal()} °C" })
            line("电流", value(battery.currentMa) { "${it.oneDecimal()} mA" })
        }
    }.trimEnd()

    private fun device(snapshot: MonitorSnapshot, expanded: Boolean): String = buildString {
        val storage = snapshot.storage
        line("下载", value(snapshot.network.downloadBytesPerSecond, ::formatRate))
        line("上传", value(snapshot.network.uploadBytesPerSecond, ::formatRate))
        line("热状态", snapshot.device.thermalStatus)
        if (expanded) {
            line("存储占用", "${storage.usedPercent.oneDecimal()}%")
            line("存储已用", formatBytes(storage.totalBytes - storage.freeBytes))
            line("存储可用", formatBytes(storage.freeBytes))
            line("存储总量", formatBytes(storage.totalBytes))
            line("开机时长", formatDuration(snapshot.device.uptimeMillis))
            line("设备", snapshot.device.model)
            line("SoC", snapshot.device.soc)
            line("系统", snapshot.device.androidVersion)
        } else {
            line("存储可用", formatBytes(storage.freeBytes))
        }
    }.trimEnd()

    private fun StringBuilder.line(label: String, text: String) {
        append(label).append("  ").appendLine(text)
    }

    private fun percent(reading: Reading<Float>): String = value(reading) { "${it.oneDecimal()}%" }

    private fun <T> value(reading: Reading<T>, formatter: (T) -> String): String = when (reading) {
        is Reading.Value -> formatter(reading.value)
        is Reading.Unavailable -> reading.reason
    }
}
