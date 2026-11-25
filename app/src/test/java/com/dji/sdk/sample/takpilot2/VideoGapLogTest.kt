package com.dji.sdk.sample.takpilot2

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoGapLogTest {

    @Test
    fun `a gap with a free main thread came from before the application`() {
        // Seen in flight: a short freeze, the main thread on time throughout.
        assertEquals(GapCause.UPSTREAM, classifyGap(shownGapMs = 400, mainStallMs = 10))
        assertEquals(GapCause.UPSTREAM, classifyGap(shownGapMs = 1500, mainStallMs = 0))
    }

    @Test
    fun `a gap the main thread was stalled through is the application's`() {
        assertEquals(GapCause.MAIN_THREAD, classifyGap(shownGapMs = 400, mainStallMs = 380))
        // Half of the gap is enough: a frame is shown one draw after the stall ends.
        assertEquals(GapCause.MAIN_THREAD, classifyGap(shownGapMs = 400, mainStallMs = 200))
        assertEquals(GapCause.UPSTREAM, classifyGap(shownGapMs = 400, mainStallMs = 199))
    }
}
