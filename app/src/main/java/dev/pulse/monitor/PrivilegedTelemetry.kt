package dev.pulse.monitor

data class PrivilegedTelemetry(
    val cpuFrequenciesKhz: Map<Int, Long> = emptyMap(),
    val offlineCores: Set<Int> = emptySet(),
    val gpuLoad: String? = null,
    val gpuFrequencyHz: Long? = null,
    val gpuBusy: Pair<Long, Long>? = null,
    val gpuDriver: String? = null,
    val serviceUid: Int? = null,
    val cpuMaxFrequenciesKhz: Map<Int, Long> = emptyMap(),
    val cpuTimes: Map<String, CpuTimes> = emptyMap(),
) {
    companion object {
        val EMPTY = PrivilegedTelemetry()

        fun gpuFrequencyMHz(hz: Long): Double? = hz.takeIf { it >= 0 }?.div(1_000_000.0)

        fun parse(output: String): PrivilegedTelemetry {
            val frequencies = mutableMapOf<Int, Long>()
            val maxFrequencies = mutableMapOf<Int, Long>()
            val times = mutableMapOf<String, CpuTimes>()
            val offline = mutableSetOf<Int>()
            var load: String? = null
            var frequency: Long? = null
            var busy: Pair<Long, Long>? = null
            var driver: String? = null
            var uid: Int? = null
            output.lineSequence().forEach { line ->
                val key = line.substringBefore('=')
                val value = line.substringAfter('=', "")
                when {
                    key.startsWith("cpu_freq_") -> {
                        val id = key.removePrefix("cpu_freq_").toIntOrNull()
                        val khz = value.toLongOrNull()
                        if (id != null && khz != null && khz > 0) frequencies[id] = khz
                    }
                    key.startsWith("cpu_max_") -> {
                        val id = key.removePrefix("cpu_max_").toIntOrNull()
                        val khz = value.toLongOrNull()
                        if (id != null && khz != null && khz > 0) maxFrequencies[id] = khz
                    }
                    key.startsWith("stat_cpu") -> {
                        val name = key.removePrefix("stat_")
                        CpuParser.parseTimes("$name $value")?.let { times[name] = it }
                    }
                    key.startsWith("cpu_offline_") -> {
                        key.removePrefix("cpu_offline_").toIntOrNull()?.let(offline::add)
                    }
                    key == "gpu_load" -> load = value
                    key == "gpu_freq" -> frequency = value.toLongOrNull()
                    key == "gpu_busy" -> {
                        val values = value.split(Regex("\\s+")).mapNotNull(String::toLongOrNull)
                        if (values.size >= 2) busy = values[0] to values[1]
                    }
                    key == "gpu_driver" -> driver = value
                    key == "service_uid" -> uid = value.toIntOrNull()
                }
            }
            return PrivilegedTelemetry(
                cpuFrequenciesKhz = frequencies,
                offlineCores = offline,
                gpuLoad = load,
                gpuFrequencyHz = frequency,
                gpuBusy = busy,
                gpuDriver = driver,
                serviceUid = uid,
                cpuMaxFrequenciesKhz = maxFrequencies,
                cpuTimes = times,
            )
        }
    }
}
