package com.dji.sdk.sample.tak

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The quality levels against the 1920x1200 panel both DJI controllers have. */
class StreamProfileTest {
    private fun size(p: StreamProfile, screenW: Int = 1920, screenH: Int = 1200): Pair<Int, Int> {
        // The same arithmetic as ScreenCaptureEncoder.
        var h = minOf(p.maxHeight, screenH)
        var w = (screenW.toDouble() / screenH * h).toInt()
        w -= w % 2; h -= h % 2
        return w to h
    }

    @Test
    fun theThreeLevelsOnTheDjiPanel() {
        assertEquals(640 to 400, size(StreamProfile.LOW))
        assertEquals(960 to 600, size(StreamProfile.STANDARD))
        assertEquals(1728 to 1080, size(StreamProfile.HIGH))
    }

    @Test
    fun standardIsExactlyHalfTheScreenAndTheCellularBudget() {
        assertEquals(600_000, StreamProfile.STANDARD.bitrateBps)
        assertEquals(10, StreamProfile.STANDARD.fps)
        assertEquals(1_200_000, StreamProfile.HIGH.bitrateBps)
        assertEquals(250_000, StreamProfile.LOW.bitrateBps)
    }

    @Test
    fun theSavedNamesStillResolve() {
        assertEquals(StreamProfile.LOW, StreamProfile.fromPref("low"))
        assertEquals(StreamProfile.HIGH, StreamProfile.fromPref("high"))
        assertEquals(StreamProfile.STANDARD, StreamProfile.fromPref("standard"))
        assertEquals(StreamProfile.STANDARD, StreamProfile.fromPref(null))
    }

    @Test
    fun onlyTheFullScreenNeedsLevel5() {
        for (c in VideoCodec.values()) {
            assertFalse(c.needsLevel5(960, 600))
            assertFalse(c.needsLevel5(1440, 900))
            assertFalse(c.needsLevel5(1728, 1080))
            assertTrue(c.needsLevel5(1920, 1200))
        }
    }
}
