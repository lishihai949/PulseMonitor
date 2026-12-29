package dev.pulse.monitor

import android.content.Context
import kotlin.math.abs

data class BatteryAnchor(
    val level: Int,
    val chargeMicroAh: Long,
    val charging: Boolean,
)

data class BatteryEstimate(
    val fullCapacityMah: Double?,
    val healthPercent: Float?,
    val samples: Int,
    val note: String,
)

object BatteryCapacityMath {
    fun estimateFullCapacity(start: BatteryAnchor, end: BatteryAnchor): Double? {
        if (start.charging != end.charging) return null
        val levelDelta = end.level - start.level
        val chargeDelta = end.chargeMicroAh - start.chargeMicroAh
        val validDirection = if (start.charging) {
            levelDelta >= 2 && chargeDelta > 0
        } else {
            levelDelta <= -2 && chargeDelta < 0
        }
        if (!validDirection) return null
        val estimate = abs(chargeDelta) / 1000.0 * 100.0 / abs(levelDelta)
        return estimate.takeIf { it in 500.0..30000.0 }
    }

    fun median(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 0) {
            (sorted[middle - 1] + sorted[middle]) / 2.0
        } else {
            sorted[middle]
        }
    }
}

class BatteryHealthEstimator(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences("battery_health", Context.MODE_PRIVATE)
    private val profileCapacity: Int? by lazy { readProfileCapacity() }

    fun designCapacity(): Int? = userDesignCapacity() ?: profileCapacity

    fun designCapacitySource(): String = when {
        userDesignCapacity() != null -> "手动录入"
        profileCapacity != null -> "系统电源配置"
        else -> "未提供"
    }

    fun userDesignCapacity(): Int? {
        return preferences.getInt(KEY_DESIGN_CAPACITY, 0).takeIf { it > 0 }
    }

    fun setDesignCapacity(value: Int?) {
        preferences.edit().putInt(KEY_DESIGN_CAPACITY, value ?: 0).apply()
    }

    fun reset() {
        preferences.edit()
            .remove(KEY_ANCHOR_LEVEL)
            .remove(KEY_ANCHOR_CHARGE)
            .remove(KEY_ANCHOR_CHARGING)
            .remove(KEY_ESTIMATES)
            .apply()
    }

    fun update(level: Int, chargeMicroAh: Long, charging: Boolean): BatteryEstimate {
        val estimates = savedEstimates()
        if (level !in 0..100 || chargeMicroAh <= 0) {
            return result(estimates, "此设备未开放有效充电计，无法估算容量")
        }

        val current = BatteryAnchor(level, chargeMicroAh, charging)
        val previous = savedAnchor()
        if (previous == null || previous.charging != charging) {
            saveAnchor(current)
            return result(estimates, "正在建立容量估算基准")
        }

        val estimate = BatteryCapacityMath.estimateFullCapacity(previous, current)
        if (estimate != null) {
            val updated = (estimates + estimate).takeLast(MAX_ESTIMATES)
            preferences.edit().putString(KEY_ESTIMATES, updated.joinToString(",")).apply()
            saveAnchor(current)
            return result(updated, null)
        }
        if (abs(current.level - previous.level) >= 2) {
            // A driver counter reset or implausible sample must not leave a stale anchor forever.
            saveAnchor(current)
            return result(estimates, "上次样本无效，已重新建立容量估算基准")
        }

        return result(estimates, "保持同方向充放电，累计至少 2% 电量变化后形成估算")
    }

    fun currentEstimate(): BatteryEstimate = result(savedEstimates(), null)

    private fun result(estimates: List<Double>, pendingNote: String?): BatteryEstimate {
        val fullCapacity = BatteryCapacityMath.median(estimates)
        val design = designCapacity()
        val health = if (fullCapacity != null && design != null && design > 0) {
            (fullCapacity * 100.0 / design).toFloat().takeIf { it in 20f..120f }
        } else {
            null
        }
        val note = when {
            pendingNote != null && fullCapacity == null -> pendingNote
            fullCapacity == null -> "等待有效的充放电数据"
            design == null -> "已估算满充容量；录入设计容量后可计算健康度"
            health == null -> "当前估算偏差过大，请继续采样或重置后重试"
            else -> "基于 ${estimates.size} 组电量变化的中位数，仅作参考，非官方诊断"
        }
        return BatteryEstimate(fullCapacity, health, estimates.size, note)
    }

    private fun savedAnchor(): BatteryAnchor? {
        val level = preferences.getInt(KEY_ANCHOR_LEVEL, -1)
        val charge = preferences.getLong(KEY_ANCHOR_CHARGE, -1)
        if (level < 0 || charge <= 0 || !preferences.contains(KEY_ANCHOR_CHARGING)) return null
        return BatteryAnchor(level, charge, preferences.getBoolean(KEY_ANCHOR_CHARGING, false))
    }

    private fun saveAnchor(anchor: BatteryAnchor) {
        preferences.edit()
            .putInt(KEY_ANCHOR_LEVEL, anchor.level)
            .putLong(KEY_ANCHOR_CHARGE, anchor.chargeMicroAh)
            .putBoolean(KEY_ANCHOR_CHARGING, anchor.charging)
            .apply()
    }

    private fun savedEstimates(): List<Double> {
        return preferences.getString(KEY_ESTIMATES, null)
            ?.split(',')
            ?.mapNotNull { it.toDoubleOrNull() }
            ?.filter { it in 500.0..30000.0 }
            .orEmpty()
    }

    private fun readProfileCapacity(): Int? {
        return runCatching {
            val profile = Class.forName("com.android.internal.PowerProfile")
                .getConstructor(Context::class.java)
                .newInstance(appContext)
            val capacity = profile.javaClass
                .getMethod("getAveragePower", String::class.java)
                .invoke(profile, "battery.capacity") as Double
            capacity.toInt().takeIf { it > 0 }
        }.getOrNull()
    }

    private companion object {
        const val KEY_DESIGN_CAPACITY = "design_capacity"
        const val KEY_ANCHOR_LEVEL = "anchor_level"
        const val KEY_ANCHOR_CHARGE = "anchor_charge"
        const val KEY_ANCHOR_CHARGING = "anchor_charging"
        const val KEY_ESTIMATES = "estimates"
        const val MAX_ESTIMATES = 15
    }
}
