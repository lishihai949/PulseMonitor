package dev.pulse.monitor

import android.os.Process
import java.io.File
import kotlin.system.exitProcess

/** Runs inside Shizuku's user-service process with shell (ADB) or root identity. */
class HardwareService : IHardwareService.Stub() {
    override fun destroy() {
        exitProcess(0)
    }

    override fun sampleHardware(): String = buildString {
        appendLine("service_uid=${Process.myUid()}")
        readProcStat()
        readCpuFrequencies()
        val devfreq = findGpuDevfreq()
        val kgslPresent = File("/sys/class/kgsl/kgsl-3d0").exists()
        val load = firstReadable(
            "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage",
            "/sys/class/kgsl/kgsl-3d0/devfreq/gpuload",
            "/sys/class/misc/mali0/device/utilization",
            "/sys/devices/platform/gpusys/utilization",
            devfreq?.resolve("load")?.absolutePath,
            devfreq?.resolve("utilization")?.absolutePath,
            devfreq?.resolve("gpu_load")?.absolutePath,
        )
        // KGSL and Linux devfreq report these frequencies in Hz.
        val frequency = firstReadable(
            "/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq",
            "/sys/class/kgsl/kgsl-3d0/gpuclk",
            devfreq?.resolve("cur_freq")?.absolutePath,
        )
        val busy = readTrimmed("/sys/class/kgsl/kgsl-3d0/gpubusy")
        if (load != null) appendLine("gpu_load=$load")
        if (frequency != null) appendLine("gpu_freq=$frequency")
        if (busy != null) appendLine("gpu_busy=$busy")
        when {
            kgslPresent -> appendLine("gpu_driver=KGSL")
            devfreq != null -> appendLine("gpu_driver=devfreq/${devfreq.name}")
            load != null || frequency != null -> appendLine("gpu_driver=vendor")
        }
    }

    private fun StringBuilder.readCpuFrequencies() {
        val root = File("/sys/devices/system/cpu")
        val cores = runCatching {
            root.listFiles()?.filter { it.name.matches(Regex("cpu\\d+")) }
        }.getOrNull().orEmpty()
        val reported = mutableSetOf<Int>()
        val offline = mutableSetOf<Int>()
        cores.sortedBy { it.name.removePrefix("cpu").toIntOrNull() ?: -1 }.forEach { core ->
            val id = core.name.removePrefix("cpu").toIntOrNull() ?: return@forEach
            val online = readTrimmed(core.resolve("online").absolutePath)
            if (online == "0") {
                offline += id
                appendLine("cpu_offline_$id=1")
            } else {
                val value = readTrimmed(core.resolve("cpufreq/scaling_cur_freq").absolutePath)
                    ?: readTrimmed(core.resolve("cpufreq/cpuinfo_cur_freq").absolutePath)
                if (value != null && reported.add(id)) appendLine("cpu_freq_$id=$value")
                readTrimmed(core.resolve("cpufreq/cpuinfo_max_freq").absolutePath)?.let { maximum ->
                    appendLine("cpu_max_$id=$maximum")
                }
            }
        }

        // Some devices expose policy-wide frequency even when cpuN/scaling_cur_freq is unavailable.
        val policies = runCatching {
            root.resolve("cpufreq").listFiles()?.filter { it.name.startsWith("policy") }
        }.getOrNull().orEmpty()
        policies.sortedBy { it.name }.forEach { policy ->
            val ids = firstReadable(
                policy.resolve("affected_cpus").absolutePath,
                policy.resolve("related_cpus").absolutePath,
            )?.let(CpuParser::parseCoreRanges).orEmpty().ifEmpty {
                listOfNotNull(policy.name.removePrefix("policy").toIntOrNull())
            }
            val value = firstReadable(
                policy.resolve("scaling_cur_freq").absolutePath,
                policy.resolve("cpuinfo_cur_freq").absolutePath,
            ) ?: return@forEach
            ids.filter { it !in offline }.forEach { id ->
                if (reported.add(id)) appendLine("cpu_freq_$id=$value")
            }
        }
    }

    private fun StringBuilder.readProcStat() {
        val lines = runCatching { File("/proc/stat").readLines() }.getOrDefault(emptyList())
        lines.filter { it.startsWith("cpu") }.forEach { line ->
            val name = line.substringBefore(' ')
            val values = line.substringAfter(' ', "").trim()
            if (values.isNotEmpty()) appendLine("stat_$name=$values")
        }
    }

    private fun findGpuDevfreq(): File? {
        return runCatching {
            File("/sys/class/devfreq").listFiles()?.firstOrNull { dir ->
                val name = dir.name.lowercase()
                name.contains("gpu") || name.contains("mali") || name.contains("kgsl") || name.contains("g3d")
            }
        }.getOrNull()
    }

    private fun firstReadable(vararg paths: String?): String? {
        return paths.filterNotNull().firstNotNullOfOrNull(::readTrimmed)
    }

    private fun readTrimmed(path: String): String? {
        return runCatching { File(path).readText().trim() }.getOrNull()?.takeIf(String::isNotEmpty)
    }
}
