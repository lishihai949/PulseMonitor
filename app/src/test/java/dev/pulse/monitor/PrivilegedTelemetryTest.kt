package dev.pulse.monitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivilegedTelemetryTest {
    @Test
    fun parsesPrivilegedCpuAndGpuValues() {
        val result = PrivilegedTelemetry.parse(
            """
            cpu_freq_0=1800000
            cpu_offline_3=1
            gpu_load=42 %
            gpu_freq=500000000
            gpu_busy=120 200
            gpu_driver=KGSL
            """.trimIndent()
        )
        assertEquals(1800000L, result.cpuFrequenciesKhz[0])
        assertTrue(3 in result.offlineCores)
        assertEquals("42 %", result.gpuLoad)
        assertEquals(500000000L, result.gpuFrequencyHz)
        assertEquals(120L to 200L, result.gpuBusy)
        assertEquals("KGSL", result.gpuDriver)
    }

    @Test
    fun ignoresMalformedOrNonPositiveValues() {
        val result = PrivilegedTelemetry.parse("cpu_freq_a=-1\ncpu_freq_1=0\ngpu_freq=bad\ninvalid")
        assertTrue(result.cpuFrequenciesKhz.isEmpty())
        assertNull(result.gpuFrequencyHz)
    }

    @Test
    fun convertsOnlyValidHertzValues() {
        assertEquals(500.0, PrivilegedTelemetry.gpuFrequencyMHz(500_000_000L)!!, 0.0)
        assertEquals(0.0, PrivilegedTelemetry.gpuFrequencyMHz(0L)!!, 0.0)
        assertNull(PrivilegedTelemetry.gpuFrequencyMHz(-1L))
    }

    @Test
    fun parsesServiceIdentityMaxFrequencyAndPerCoreTimes() {
        val result = PrivilegedTelemetry.parse(
            "service_uid=2000\ncpu_max_0=1800000\nstat_cpu0=100 20 30 400 10 5 5 0 900 800"
        )
        assertEquals(2000, result.serviceUid)
        assertEquals(1800000L, result.cpuMaxFrequenciesKhz[0])
        assertEquals(570L, result.cpuTimes["cpu0"]?.total)
        assertEquals(410L, result.cpuTimes["cpu0"]?.idle)
    }
}
