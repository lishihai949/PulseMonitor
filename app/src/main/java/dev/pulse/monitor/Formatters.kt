package dev.pulse.monitor

import java.util.Locale
import kotlin.math.abs

fun formatBytes(bytes: Long): String = formatBytes(bytes.toDouble())

fun formatBytes(bytes: Double): String {
    val absolute = abs(bytes)
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var value = absolute
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) {
        value /= 1024
        unit++
    }
    val formatted = if (value >= 100 || unit == 0) {
        String.format(Locale.getDefault(), "%.0f", value)
    } else {
        String.format(Locale.getDefault(), "%.1f", value)
    }
    return "${if (bytes < 0) "-" else ""}$formatted ${units[unit]}"
}

fun formatRate(bytesPerSecond: Double): String = "${formatBytes(bytesPerSecond)}/s"

fun formatFrequency(khz: Long): String {
    val mhz = khz / 1000.0
    return if (mhz >= 1000) {
        String.format(Locale.getDefault(), "%.2f GHz", mhz / 1000.0)
    } else {
        String.format(Locale.getDefault(), "%.0f MHz", mhz)
    }
}

fun formatMegahertz(mhz: Double): String {
    return if (mhz >= 1000) {
        String.format(Locale.getDefault(), "%.2f GHz", mhz / 1000.0)
    } else {
        String.format(Locale.getDefault(), "%.0f MHz", mhz)
    }
}

fun formatDuration(millis: Long): String {
    val totalSeconds = millis.coerceAtLeast(0) / 1000
    val days = totalSeconds / 86400
    val hours = totalSeconds % 86400 / 3600
    val minutes = totalSeconds % 3600 / 60
    return when {
        days > 0 -> "$days 天 $hours 小时"
        hours > 0 -> "$hours 小时 $minutes 分"
        else -> "$minutes 分钟"
    }
}

fun Float.oneDecimal(): String = String.format(Locale.getDefault(), "%.1f", this)
fun Double.oneDecimal(): String = String.format(Locale.getDefault(), "%.1f", this)
