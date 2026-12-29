package dev.pulse.monitor

import android.content.Context

enum class OverlayKind(val key: String, val title: String, val description: String) {
    PROCESSOR("processor", "处理器", "整机/每核 CPU、频率与 GPU"),
    MEMORY("memory", "内存", "系统内存与本 App PSS"),
    BATTERY("battery", "电池", "电量、供电与容量估算"),
    DEVICE("device", "设备", "存储、网络、热状态与系统信息");

    companion object {
        private const val PREFS = "overlay_windows"

        fun enabled(context: Context): Set<OverlayKind> {
            val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return entries.filterTo(mutableSetOf()) { preferences.getBoolean("enabled_${it.key}", false) }
        }

        fun setEnabled(context: Context, kind: OverlayKind, enabled: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean("enabled_${kind.key}", enabled).apply()
        }

        fun isExpanded(context: Context, kind: OverlayKind): Boolean {
            return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean("expanded_${kind.key}", false)
        }

        fun toggleExpanded(context: Context, kind: OverlayKind) {
            val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val key = "expanded_${kind.key}"
            preferences.edit().putBoolean(key, !preferences.getBoolean(key, false)).apply()
        }
    }
}
