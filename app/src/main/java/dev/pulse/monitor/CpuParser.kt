package dev.pulse.monitor

import kotlin.math.roundToInt

data class CpuTimes(val total: Long, val idle: Long)

object CpuParser {
    fun parseTimes(line: String): CpuTimes? {
        val parts = line.trim().split(Regex("\\s+"))
        if (parts.isEmpty() || !parts[0].startsWith("cpu")) return null
        val values = parts.drop(1).take(8).map { it.toLongOrNull() ?: return null }
        if (values.size < 4 || values.any { it < 0 }) return null
        // Guest time is already included in user/nice, so only the first eight fields are summed.
        val total = values.sum()
        val idle = values[3] + values.getOrElse(4) { 0L }
        return CpuTimes(total = total, idle = idle)
    }

    fun usagePercent(previous: CpuTimes?, current: CpuTimes): Float? {
        if (previous == null) return null
        val totalDelta = current.total - previous.total
        val idleDelta = current.idle - previous.idle
        if (totalDelta <= 0 || idleDelta < 0 || idleDelta > totalDelta) return null
        return ((totalDelta - idleDelta) * 1000f / totalDelta).roundToInt() / 10f
    }

    fun parseCoreRanges(value: String): List<Int> {
        return value.trim().split(Regex("[,\\s]+")).filter { it.isNotBlank() }.flatMap { part ->
            val bounds = part.split('-').mapNotNull { it.trim().toIntOrNull() }
            when (bounds.size) {
                1 -> listOf(bounds[0])
                2 -> if (bounds[1] >= bounds[0]) bounds[0]..bounds[1] else emptyList()
                else -> emptyList()
            }
        }.distinct().sorted()
    }
}
