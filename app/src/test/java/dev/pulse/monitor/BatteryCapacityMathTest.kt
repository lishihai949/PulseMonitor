package dev.pulse.monitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BatteryCapacityMathTest {
    @Test
    fun estimatesCapacityFromDischargeAndLevelDelta() {
        val start = BatteryAnchor(level = 80, chargeMicroAh = 4_000_000, charging = false)
        val end = BatteryAnchor(level = 70, chargeMicroAh = 3_550_000, charging = false)
        assertEquals(4500.0, BatteryCapacityMath.estimateFullCapacity(start, end)!!, 0.01)
    }

    @Test
    fun rejectsDirectionChangesAndSmallDeltas() {
        val start = BatteryAnchor(80, 4_000_000, false)
        assertNull(BatteryCapacityMath.estimateFullCapacity(start, BatteryAnchor(81, 4_050_000, false)))
        assertNull(BatteryCapacityMath.estimateFullCapacity(start, BatteryAnchor(85, 4_200_000, true)))
        assertNull(BatteryCapacityMath.estimateFullCapacity(start, BatteryAnchor(75, 4_200_000, false)))
        assertNull(BatteryCapacityMath.estimateFullCapacity(start, BatteryAnchor(85, 4_500_000, false)))
        val charging = BatteryAnchor(20, 1_000_000, true)
        assertNull(BatteryCapacityMath.estimateFullCapacity(charging, BatteryAnchor(15, 750_000, true)))
    }

    @Test
    fun estimatesCapacityWhileCharging() {
        val start = BatteryAnchor(level = 20, chargeMicroAh = 1_000_000, charging = true)
        val end = BatteryAnchor(level = 25, chargeMicroAh = 1_250_000, charging = true)
        assertEquals(5000.0, BatteryCapacityMath.estimateFullCapacity(start, end)!!, 0.01)
    }

    @Test
    fun returnsMedianForEvenAndOddLists() {
        assertEquals(4000.0, BatteryCapacityMath.median(listOf(3000.0, 5000.0, 4000.0))!!, 0.0)
        assertEquals(4000.0, BatteryCapacityMath.median(listOf(3000.0, 5000.0))!!, 0.0)
        assertNull(BatteryCapacityMath.median(emptyList()))
    }
}
