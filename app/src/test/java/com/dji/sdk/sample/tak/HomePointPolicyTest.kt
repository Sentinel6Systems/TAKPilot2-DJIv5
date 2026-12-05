package com.dji.sdk.sample.tak

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomePointPolicyTest {

    @Test
    fun aGoodRecentGpsFixIsAccepted() {
        assertNull(HomePointPolicy.refusal(hasFix = true, isGps = true, accuracyM = 4.0, ageMs = 1_000))
        assertNull(HomePointPolicy.refusal(true, true, 10.0, 10_000))
    }

    @Test
    fun noFixOrANetworkFixIsRefused() {
        val noGps = "Home point not changed. The controller has no GPS position."
        assertEquals(noGps, HomePointPolicy.refusal(false, false, null, 0))
        // ⚠ The case this exists for: a network fix is never a home point, even one that
        // claims to be accurate.
        assertEquals(noGps, HomePointPolicy.refusal(true, false, 3.0, 0))
    }

    @Test
    fun aCoarseGpsFixIsRefused() {
        assertEquals(
            "Home point not changed. The controller GPS position is ±25 m. " +
                "It must be ±10 m or better. Go to open sky and try again.",
            HomePointPolicy.refusal(true, true, 25.0, 0))
        assertTrue(HomePointPolicy.refusal(true, true, 10.1, 0)!!.contains("±10 m"))
        assertTrue(HomePointPolicy.refusal(true, true, null, 0)!!.contains("of unknown accuracy"))
        assertTrue(HomePointPolicy.refusal(true, true, Double.NaN, 0)!!.contains("of unknown accuracy"))
    }

    @Test
    fun anOldGpsFixIsRefused() {
        assertEquals(
            "Home point not changed. The controller GPS position is 40 s old. Wait for a new position.",
            HomePointPolicy.refusal(true, true, 4.0, 40_000))
        assertTrue(HomePointPolicy.refusal(true, true, 4.0, 10_001) != null)
    }

    @Test
    fun theConfirmTextShowsAccuracyAndDistance() {
        assertEquals(
            "Set the home point to the controller position?\n" +
                "45.123456, -100.123456 (GPS, ±4 m)\n" +
                "120 m from the current home point.\n" +
                "Return to Home flies the aircraft to this point.",
            HomePointPolicy.confirmText(45.123456, -100.123456,4.2, 120.4))
        // No home point yet: no distance line.
        assertEquals(
            "Set the home point to the controller position?\n" +
                "45.123456, -100.123456 (GPS, ±4 m)\n" +
                "Return to Home flies the aircraft to this point.",
            HomePointPolicy.confirmText(45.123456, -100.123456,4.2, null))
    }
}
