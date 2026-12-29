package dev.pulse.monitor

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayTextTest {
    private val snapshot = MonitorSnapshot(
        timestamp = 1L,
        cpu = CpuSnapshot(
            coreCount = 2,
            overallUsage = Reading.Value(25f),
            appUsage = Reading.Value(3f),
            cores = listOf(
                CoreSnapshot(0, Reading.Value(10f), Reading.Value(1_800_000L), 1_800_000L),
                CoreSnapshot(1, Reading.Value(20f), Reading.Value(2_500_000L), 2_500_000L),
            ),
        ),
        gpu = GpuSnapshot(Reading.Value(40f), Reading.Value(500.0), "KGSL"),
        memory = MemorySnapshot(8_000_000_000L, 3_000_000_000L, Reading.Value(100_000_000L)),
        battery = BatterySnapshot(
            level = Reading.Value(80),
            status = "放电中",
            systemHealth = "良好（系统状态）",
            temperatureC = Reading.Value(30f),
            voltageV = Reading.Value(4f),
            currentMa = Reading.Value(-500f),
            estimatedPowerW = Reading.Value(2f),
            chargeCounterMah = Reading.Value(3200L),
            designCapacityMah = 4000,
            designCapacitySource = "手动填写",
            estimatedFullCapacityMah = 3800.0,
            estimatedHealthPercent = 95f,
            estimateSamples = 4,
            estimateNote = "测试",
        ),
        storage = StorageSnapshot(128_000_000_000L, 60_000_000_000L),
        network = NetworkSnapshot(Reading.Value(1024.0), Reading.Value(512.0)),
        device = DeviceSnapshot("测试手机", "测试 SoC", "Android 15", 60_000L, "正常"),
    )

    @Test
    fun detailedProcessorContainsAppCpuEveryCoreAndGpu() {
        val text = OverlayText.content(OverlayKind.PROCESSOR, snapshot, expanded = true)
        assertTrue(text.contains("本 App CPU"))
        assertTrue(text.contains("核心 0"))
        assertTrue(text.contains("核心 1"))
        assertTrue(text.contains("GPU 频率"))
    }

    @Test
    fun compactProcessorOmitsPerCoreDetails() {
        val text = OverlayText.content(OverlayKind.PROCESSOR, snapshot, expanded = false)
        assertFalse(text.contains("核心 0"))
        assertTrue(text.contains("CPU"))
        assertTrue(text.contains("GPU"))
    }

    @Test
    fun detailedBatteryAndDeviceExposeAllFields() {
        val battery = OverlayText.content(OverlayKind.BATTERY, snapshot, expanded = true)
        assertTrue(battery.contains("容量健康度估算"))
        assertTrue(battery.contains("估算样本"))
        val device = OverlayText.content(OverlayKind.DEVICE, snapshot, expanded = true)
        assertTrue(device.contains("存储总量"))
        assertTrue(device.contains("开机时长"))
        assertTrue(device.contains("SoC"))
    }
}
