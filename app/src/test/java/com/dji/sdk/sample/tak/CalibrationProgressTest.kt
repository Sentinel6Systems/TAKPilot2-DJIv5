package com.dji.sdk.sample.tak

import com.dji.sdk.sample.tak.CalibrationProgress.Tone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The words of the Calibration group, from the SDK's enum names. */
class CalibrationProgressTest {

    // ---- Compass ----

    @Test
    fun `compass state`() {
        assertEquals("Normal", CalibrationProgress.compassState(false, null).text)
        assertEquals("Normal", CalibrationProgress.compassState(null, "NORMAL").text)
        assertEquals("Calibrate the compass.", CalibrationProgress.compassState(true, null).text)
        assertEquals("Calibrate the compass.", CalibrationProgress.compassState(false, "NEED_CALIBRATION").text)
        assertEquals("Restart the aircraft.", CalibrationProgress.compassState(null, "NEED_RESTART").text)
        assertEquals(Tone.FAIL, CalibrationProgress.compassState(false, "NEED_CHECK_INSTALL_DIRECTION").tone)
        assertEquals("—", CalibrationProgress.compassState(null, null).text)
        assertEquals("—", CalibrationProgress.compassState(null, "UNKNOWN").text)
    }

    @Test
    fun `compass stages run`() {
        val flat = CalibrationProgress.compass("HORIZONTAL", false)
        assertTrue(flat.running)
        assertEquals("Hold the aircraft level. Turn it 360°.", flat.text)
        val down = CalibrationProgress.compass("VERTICAL", true)
        assertTrue(down.running)
        assertEquals("Point the nose down. Turn it 360°.", down.text)
    }

    @Test
    fun `compass result only after a run was seen`() {
        assertEquals("Compass calibrated.", CalibrationProgress.compass("SUCCEEDED", true).text)
        assertEquals(Tone.FAIL, CalibrationProgress.compass("FAILED", true).tone)
        assertEquals("Compass calibration stopped.", CalibrationProgress.compass("IDLE", true).text)
        for (s in listOf("SUCCEEDED", "FAILED", "IDLE", "UNKNOWN", null)) {
            assertEquals(CalibrationProgress.NONE, CalibrationProgress.compass(s, false))
        }
    }

    // ---- IMU ----

    @Test
    fun `IMU state`() {
        assertEquals("Normal", CalibrationProgress.imuState("NORMAL").text)
        assertEquals("Warming up", CalibrationProgress.imuState("WARMING_UP").text)
        assertEquals("Calibrate the IMU.", CalibrationProgress.imuState("NEED_CALIBRATION").text)
        assertEquals(Tone.FAIL, CalibrationProgress.imuState("OFFSET_EXCEPTION").tone)
        assertEquals("—", CalibrationProgress.imuState(null).text)
    }

    @Test
    fun `IMU names the next side and counts the sides`() {
        val l = CalibrationProgress.imu("CALIBRATING", 40,
            toDo = listOf("LEFT_DOWN", "RIGHT_DOWN", "NOSE_DOWN", "TAIL_DOWN"),
            done = listOf("BOTTOM_DOWN"), failure = null, wasRunning = false)
        assertTrue(l.running)
        assertEquals("Side 2 of 5. Put the aircraft on its left side. Do not move it. (40 %)", l.text)
    }

    @Test
    fun `IMU with no side list still runs`() {
        val l = CalibrationProgress.imu("CALIBRATING", null, emptyList(), emptyList(), null, false)
        assertTrue(l.running)
        assertEquals("Do not move it.", l.text)
    }

    @Test
    fun `IMU result only after a run was seen`() {
        assertEquals("IMU calibrated. Restart the aircraft.",
            CalibrationProgress.imu("SUCCESSFUL", 100, emptyList(), emptyList(), null, true).text)
        assertEquals("IMU calibration failed. The aircraft moved. Do it again on level ground.",
            CalibrationProgress.imu("FAILED", null, emptyList(), emptyList(), "AIRCRAFT_HEAD_MOVED", true).text)
        assertEquals("IMU calibration failed. Do it again on level ground.",
            CalibrationProgress.imu("FAILED", null, emptyList(), emptyList(), "UNKNOWN", true).text)
        assertEquals(CalibrationProgress.NONE,
            CalibrationProgress.imu("SUCCESSFUL", 100, emptyList(), emptyList(), null, false))
        assertEquals(CalibrationProgress.NONE,
            CalibrationProgress.imu("NONE", null, emptyList(), emptyList(), null, true))
    }

    @Test
    fun `every IMU side has words`() {
        for (side in listOf("BOTTOM_DOWN", "TOP_DOWN", "NOSE_DOWN", "TAIL_DOWN", "LEFT_DOWN", "RIGHT_DOWN")) {
            assertFalse(side, CalibrationProgress.imuSide(side).contains("Do as"))
        }
        assertNull(CalibrationProgress.imuFailure("MONITOR"))
    }

    // ---- Gimbal Auto ----

    @Test
    fun `gimbal runs, then IDLE after a run is success`() {
        val run = CalibrationProgress.gimbal("IN_PROGRESS", 40, false)
        assertTrue(run.running)
        assertEquals("Calibrating: 40 %. Do not move the aircraft.", run.text)
        assertEquals("Gimbal calibrated.", CalibrationProgress.gimbal("IDLE", null, true).text)
        assertEquals(Tone.FAIL, CalibrationProgress.gimbal("FAILED", null, true).tone)
    }

    @Test
    fun `gimbal shows nothing it did not see run`() {
        for (s in listOf("IDLE", "FAILED", "UNKNOWN", null)) {
            assertEquals(CalibrationProgress.NONE, CalibrationProgress.gimbal(s, null, false))
        }
    }

    // ---- Gimbal Adjust ----

    @Test
    fun `adjust total text`() {
        assertEquals("—", CalibrationProgress.adjustTotal(null))
        assertEquals("0.0°", CalibrationProgress.adjustTotal(0.0))
        assertEquals("0.0°", CalibrationProgress.adjustTotal(-0.01))
        assertEquals("+0.3°", CalibrationProgress.adjustTotal(0.3))
        assertEquals("-1.2°", CalibrationProgress.adjustTotal(-1.2))
    }

    @Test
    fun `adjust stops at the limit`() {
        assertTrue(CalibrationProgress.adjustAllowed(9.9, 0.1))
        assertFalse(CalibrationProgress.adjustAllowed(10.0, 0.1))
        assertTrue(CalibrationProgress.adjustAllowed(10.0, -0.1))
        assertFalse(CalibrationProgress.adjustAllowed(-10.0, -0.1))
        assertTrue(CalibrationProgress.adjustAllowed(null, 0.1))
    }

    @Test
    fun `reset goes back to zero in commands of 2 degrees at most`() {
        assertEquals(emptyList<Double>(), CalibrationProgress.resetSteps(null))
        assertEquals(emptyList<Double>(), CalibrationProgress.resetSteps(0.0))
        assertEquals(listOf(-0.3), CalibrationProgress.resetSteps(0.3))
        assertEquals(listOf(2.0, 2.0, 1.1), CalibrationProgress.resetSteps(-5.1))
        val steps = CalibrationProgress.resetSteps(7.4)
        assertTrue(steps.all { Math.abs(it) <= CalibrationProgress.ADJUST_MAX_COMMAND })
        assertEquals(-7.4, steps.sum(), 1e-9)
    }
}
