package com.dji.sdk.sample.tak

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DialZoomTest {

    @Test
    fun c4NotchesStepTheTeleAndStopAtItsEnds() {
        val up = DialZoom.nextTeleTarget(5.0, 1, 2.0, 200.0)
        assertTrue(up > 5.0 && up < 6.0)
        assertEquals(5.0, DialZoom.nextTeleTarget(up, -1, 2.0, 200.0), 1e-9)
        // About 44 notches cover the tele's whole range.
        assertEquals(200.0, DialZoom.nextTeleTarget(2.0, 45, 2.0, 200.0), 0.0)
        // The tele never goes below its own lowest ratio: the wide camera is the pill's job.
        assertEquals(2.0, DialZoom.nextTeleTarget(2.5, -10, 2.0, 200.0), 0.0)
    }

    @Test
    fun aFastSpinIsMoreNotchesNotABiggerStep() {
        assertEquals(DialZoom.nextTeleTarget(DialZoom.nextTeleTarget(5.0, 1, 2.0, 200.0), 1, 2.0, 200.0),
            DialZoom.nextTeleTarget(5.0, 2, 2.0, 200.0), 1e-9)
    }
}
