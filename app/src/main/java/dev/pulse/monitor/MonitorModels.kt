package dev.pulse.monitor

sealed interface Reading<out T> {
    data class Value<T>(val value: T) : Reading<T>
    data class Unavailable(val reason: String) : Reading<Nothing>
}

data class CoreSnapshot(
    val id: Int,
    val usage: Reading<Float>,
    val frequencyKhz: Reading<Long>,
    val maxFrequencyKhz: Long? = null,
)

data class CpuSnapshot(
    val coreCount: Int,
    val overallUsage: Reading<Float>,
    val appUsage: Reading<Float>,
    val cores: List<CoreSnapshot>,
)

data class GpuSnapshot(
    val usage: Reading<Float>,
    val frequencyMHz: Reading<Double>,
    val driver: String?,
)

data class MemorySnapshot(
    val totalBytes: Long,
    val availableBytes: Long,
    val appPssBytes: Reading<Long>,
) {
    val usedBytes: Long get() = (totalBytes - availableBytes).coerceAtLeast(0)
    val usedPercent: Float get() = if (totalBytes > 0) usedBytes * 100f / totalBytes else 0f
}

data class BatterySnapshot(
    val level: Reading<Int>,
    val status: String,
    val systemHealth: String,
    val temperatureC: Reading<Float>,
    val voltageV: Reading<Float>,
    val currentMa: Reading<Float>,
    val estimatedPowerW: Reading<Float>,
    val chargeCounterMah: Reading<Long>,
    val designCapacityMah: Int?,
    val designCapacitySource: String,
    val estimatedFullCapacityMah: Double?,
    val estimatedHealthPercent: Float?,
    val estimateSamples: Int,
    val estimateNote: String,
)

data class StorageSnapshot(
    val totalBytes: Long,
    val freeBytes: Long,
) {
    val usedPercent: Float
        get() = if (totalBytes > 0) (totalBytes - freeBytes) * 100f / totalBytes else 0f
}

data class NetworkSnapshot(
    val downloadBytesPerSecond: Reading<Double>,
    val uploadBytesPerSecond: Reading<Double>,
)

data class DeviceSnapshot(
    val model: String,
    val soc: String,
    val androidVersion: String,
    val uptimeMillis: Long,
    val thermalStatus: String,
)

data class MonitorSnapshot(
    val timestamp: Long,
    val cpu: CpuSnapshot,
    val gpu: GpuSnapshot,
    val memory: MemorySnapshot,
    val battery: BatterySnapshot,
    val storage: StorageSnapshot,
    val network: NetworkSnapshot,
    val device: DeviceSnapshot,
)

data class MonitorUiState(
    val snapshot: MonitorSnapshot? = null,
    val isRunning: Boolean = false,
    val intervalSeconds: Int = 1,
    val cpuHistory: List<Float> = emptyList(),
    val memoryHistory: List<Float> = emptyList(),
    val batteryHistory: List<Float> = emptyList(),
    val adbStatus: String = "Shizuku 未运行",
    val adbReady: Boolean = false,
    val overlayKinds: Set<OverlayKind> = emptySet(),
    val overlayStatus: String = "点按浮窗切换简要/详细，拖动调整位置",
    val permissionVersion: Int = 0,
)
