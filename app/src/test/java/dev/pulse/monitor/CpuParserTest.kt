package dev.pulse.monitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CpuParserTest {
    @Test
    fun parsesAggregateCpuWithoutDoubleCountingGuestTime() {
        val times = CpuParser.parseTimes("cpu  100 20 30 400 10 5 5 0 900 800")!!
        assertEquals(570, times.total)
        assertEquals(410, times.idle)
    }

    @Test
    fun calculatesUsageFromCounterDelta() {
        val previous = CpuTimes(total = 1000, idle = 600)
        val current = CpuTimes(total = 1200, idle = 700)
        assertEquals(50f, CpuParser.usagePercent(previous, current)!!)
    }

    @Test
    fun rejectsInvalidCounterDelta() {
        assertNull(CpuParser.usagePercent(CpuTimes(1000, 500), CpuTimes(900, 400)))
        assertNull(CpuParser.usagePercent(null, CpuTimes(900, 400)))
    }

    @Test
    fun parsesPossibleCoreRanges() {
        assertEquals(listOf(0, 1, 2, 3, 5, 6), CpuParser.parseCoreRanges("0-3,5-6"))
        assertEquals(emptyList<Int>(), CpuParser.parseCoreRanges("not-a-range"))
    }

    @Test
    fun parsesPolicyCoreListsWithSpaces() {
        assertEquals(listOf(0, 1, 2, 5, 6), CpuParser.parseCoreRanges("0-2  5 6"))
    }
}
