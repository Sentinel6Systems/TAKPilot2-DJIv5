package com.dji.sdk.sample.tak

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class BatteryPolicyTest {
    // A reading measured on an M30.
    private val left = BatteryPack(26, 6049, 1502, 21722)
    private val right = BatteryPack(81, 5875, 4486, 24311)
    private val agg = BatteryPack(53, 11924, 5988, 24311)

    @Test
    fun oneBatteryIsTheFirstBatteryAsBefore() {
        assertSame(left, BatteryPolicy.combined(1, left, right, agg))
    }

    @Test
    fun twoBatteriesUseDjisCombinedView() {
        assertSame(agg, BatteryPolicy.combined(2, left, right, agg))
    }

    @Test
    fun withoutTheCombinedViewTheSameSumIsMade() {
        val c = BatteryPolicy.combined(2, left, right, null)
        assertEquals(agg, c)
    }

    @Test
    fun aCombinedViewWithNoCapacityIsNotUsed() {
        val c = BatteryPolicy.combined(2, left, right, BatteryPack(0, 0, 0, 0))
        assertEquals(53, c.pct)
    }

    @Test
    fun aSecondBatteryThatHasNotAnsweredLeavesTheFirst() {
        assertSame(left, BatteryPolicy.combined(2, left, null, null))
    }

    // A pulled battery keeps its last percent (measured on an M30). It must not hold the
    // combined figure up, with or without DJI's combined view.
    @Test
    fun aBatteryThatIsNotConnectedIsLeftOut() {
        assertSame(right, BatteryPolicy.combined(2, left, right, agg, firstConnected = false))
        assertSame(left, BatteryPolicy.combined(2, left, right, agg, secondConnected = false))
        assertSame(left, BatteryPolicy.combined(2, left, right, null, secondConnected = false))
    }

    @Test
    fun aConnectionThatIsKnownOrNotReportedChangesNothing() {
        assertSame(agg, BatteryPolicy.combined(2, left, right, agg, true, true))
        assertSame(agg, BatteryPolicy.combined(2, left, right, agg, null, null))
        assertSame(left, BatteryPolicy.combined(1, left, right, agg, false, false))
    }
}
