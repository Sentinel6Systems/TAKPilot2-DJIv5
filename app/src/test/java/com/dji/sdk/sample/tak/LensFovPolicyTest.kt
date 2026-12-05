package com.dji.sdk.sample.tak

import org.junit.Assert.assertEquals
import org.junit.Test

class LensFovPolicyTest {

    private val eo = 73.0      // the calibrated visible figure (TakBridgeHolder.DEFAULT_HFOV)
    private val ir = 35.5      // the thermal fallback, from the measured 52.7 mm focal length
    private val liveEo = 65.8  // what the camera reports on a visible lens
    private val liveIr = 35.3  // what the camera reports on the thermal lens

    @Test
    fun `the camera's live figure wins on either lens`() {
        assertEquals(liveEo, publishedHFov(CameraLens.EO, liveEo, eo, ir), 0.0)
        assertEquals(liveIr, publishedHFov(CameraLens.IR, liveIr, eo, ir), 0.0)
    }

    @Test
    fun `the constants are the fallback before the camera has spoken`() {
        assertEquals(eo, publishedHFov(CameraLens.EO, null, eo, ir), 0.0)
        // THE GAP THIS CLOSES: thermal with no report used to fall back to the visible base.
        assertEquals(ir, publishedHFov(CameraLens.IR, null, eo, ir), 0.0)
    }

    @Test
    fun `the vertical follows the tangent identity`() {
        // tan(h/2)/tan(v/2) == aspect, by construction.
        val h = 50.0
        val v = vFovForAspect(h, 1.5)
        val ratio = Math.tan(Math.toRadians(h / 2)) / Math.tan(Math.toRadians(v / 2))
        assertEquals(1.5, ratio, 1e-9)
    }

    @Test
    fun `diagonal to horizontal is the same conversion CameraFov applies`() {
        // The M4TD thermal: 52.7 mm equivalent -> 44.6 deg diagonal (CameraFov's measured
        // figure, DJI publishes 45). Under the bare 640x512 sensor that is about 35.5 wide.
        val d = 2.0 * Math.toDegrees(Math.atan(43.27 / (2.0 * 52.7)))
        assertEquals(44.6, d, 0.1)
        assertEquals(35.5, hFovFromDiagonal(d, 640.0 / 512.0), 0.1)
        // A 16:9 visible frame at 84 deg diagonal (the published wide FOV) is about 76 wide.
        assertEquals(76.2, hFovFromDiagonal(84.0, 16.0 / 9.0), 0.2)
    }

    @Test
    fun `a thermal picture inside a wider stream uses the picture's shape`() {
        // M30T, measured in flight: 1920x1080 stream, 5:4 picture in the middle.
        assertEquals(1.25, activePictureAspect(16.0 / 9.0, CameraLens.IR, 5.0 / 4.0), 0.0)
        // The camera's 40 mm lens (56.8 deg diagonal) is then about 37 deg high, not 29.7.
        val h = hFovFromDiagonal(56.8, 1.25)
        assertEquals(45.8, h, 0.2)
        assertEquals(37.4, vFovForAspect(h, 1.25), 0.2)
    }

    @Test
    fun `the stream's shape is used everywhere else`() {
        // A visible lens on the same aircraft.
        assertEquals(16.0 / 9.0, activePictureAspect(16.0 / 9.0, CameraLens.EO, 5.0 / 4.0), 0.0)
        // An aircraft with no thermal shape in its profile.
        assertEquals(16.0 / 9.0, activePictureAspect(16.0 / 9.0, CameraLens.IR, null), 0.0)
        // A thermal stream that already has the shape of its picture (Matrice 4).
        assertEquals(1.25, activePictureAspect(640.0 / 512.0, CameraLens.IR, null), 0.0)
        assertEquals(1.25, activePictureAspect(640.0 / 512.0, CameraLens.IR, 5.0 / 4.0), 0.0)
    }

    @Test
    fun `the focal factor narrows the field as a zoom does`() {
        // M30T wide, measured in flight: reported 24 mm -> 76.3 deg wide on 16:9; a ground
        // test measured a picture 1.20 times as magnified, about 66 deg wide.
        val reported = hFovFromDiagonal(84.1, 16.0 / 9.0)
        assertEquals(66.4, fovForFocalFactor(reported, 1.20), 0.3)
        // M30T thermal: reported 40 mm -> 56.8 deg diagonal; 0.956 gives the measured 59.
        val ir = hFovFromDiagonal(56.8, 1.25)
        assertEquals(hFovFromDiagonal(59.0, 1.25), fovForFocalFactor(ir, 0.956), 0.15)
        // 1.0, and a value that is not a factor, change nothing.
        assertEquals(50.0, fovForFocalFactor(50.0, 1.0), 1e-9)
        assertEquals(50.0, fovForFocalFactor(50.0, 0.0), 0.0)
        assertEquals(50.0, fovForFocalFactor(50.0, Double.NaN), 0.0)
    }

    @Test
    fun `each lens has its own focal factor and only thermal has a pointing offset`() {
        assertEquals(1.20, lensFocalFactor(CameraLens.EO, 1.20, 0.956), 0.0)
        assertEquals(0.956, lensFocalFactor(CameraLens.IR, 1.20, 0.956), 0.0)
        assertEquals(Pair(1.8, 0.5), lensPointingOffset(CameraLens.IR, 1.8, 0.5))
        assertEquals(Pair(0.0, 0.0), lensPointingOffset(CameraLens.EO, 1.8, 0.5))
    }

    @Test
    fun `the gimbal pitch scale explains five sample pitches`() {
        // Measured in flight: reported gimbal pitch, and the elevation of the target.
        val shots = listOf(-18.2 to -18.6, -44.5 to -45.7, -43.6 to -44.9, -55.2 to -56.7,
            -42.3 to -43.4)
        for ((reported, target) in shots) {
            assertEquals(target, correctedPitch(reported, 1.027, 0.0), 0.2)
        }
        // 1.0 and a value that is not a scale change nothing; the offset is added after.
        assertEquals(-30.0, correctedPitch(-30.0, 1.0, 0.0), 0.0)
        assertEquals(-30.0, correctedPitch(-30.0, Double.NaN, 0.0), 0.0)
        assertEquals(-31.3, correctedPitch(-30.0, 1.027, -0.5), 0.05)
    }

    @Test
    fun `the corrected pitch never goes past straight down`() {
        // Matrice 4, camera at 88 and 90 deg down: 90.4 and 92.4 without the limit.
        assertEquals(-90.0, correctedPitch(-88.0, 1.027, 0.0), 0.0)
        assertEquals(-90.0, correctedPitch(-90.0, 1.027, -0.8), 0.0)
        // Just before the limit the scale still applies.
        assertEquals(-87.3, correctedPitch(-85.0, 1.027, 0.0), 0.05)
        assertEquals(90.0, correctedPitch(89.5, 1.027, 0.0), 0.0)
    }
}
