package com.dji.sdk.sample.tak

import org.junit.Assert.assertEquals
import org.junit.Test

class GimbalYawTextTest {

    @Test
    fun unknownIsADash() {
        assertEquals("PAN —", GimbalYawText.label(null))
        assertEquals("PAN —", GimbalYawText.label(Double.NaN))
    }

    @Test
    fun nearTheNoseIsAhead() {
        assertEquals("PAN AHEAD", GimbalYawText.label(0.0))
        assertEquals("PAN AHEAD", GimbalYawText.label(0.9))
        assertEquals("PAN AHEAD", GimbalYawText.label(-0.9))
    }

    @Test
    fun aDirectionWordNotASign() {
        assertEquals("PAN 15° RIGHT", GimbalYawText.label(15.0))
        assertEquals("PAN 15° LEFT", GimbalYawText.label(-15.0))
    }

    @Test
    fun anglesPastHalfATurnFoldBack() {
        // The M30's gimbal reaches ±310°: 300° right is 60° left.
        assertEquals("PAN 60° LEFT", GimbalYawText.label(300.0))
        assertEquals("PAN 60° RIGHT", GimbalYawText.label(-300.0))
    }
}
