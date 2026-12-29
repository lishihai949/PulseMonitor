package dev.pulse.monitor

import java.io.File
import kotlin.system.exitProcess

/** Runs inside Shizuku's user-service process with shell (ADB) or root identity. */
class HardwareService : IHardwareService.Stub() {
    override fun destroy() {
        exitProcess(0)
    }

    override fun sampleHardware(): String = buildString {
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
        cores.sortedBy { it.name.removePrefix("cpu").toIntOrNull() ?: -1 }.forEach { core ->
            val id = core.name.removePrefix("cpu").toIntOrNull() ?: return@forEach
            val online = readTrimmed(core.resolve("online").absolutePath)
            if (online == "0") {
                appendLine("cpu_offline_$id=1")
            } else {
                readTrimmed(core.resolve("cpufreq/scaling_cur_freq").absolutePath)?.let { value ->
                    appendLine("cpu_freq_$id=$value")
                }
            }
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
