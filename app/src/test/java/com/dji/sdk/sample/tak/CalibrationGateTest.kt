package com.dji.sdk.sample.tak

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Every row of [CalibrationGate]. A calibration changes the sensor state of the aircraft,
 *  so each refusal is written out. */
class CalibrationGateTest {

    @Test
    fun `no aircraft refuses before anything else`() {
        assertEquals("No aircraft.", CalibrationGate.reason(false, false, false, false))
        assertEquals("No aircraft.", CalibrationGate.reason(false, true, true, true))
    }

    @Test
    fun `a calibration that runs refuses a second one`() {
        assertEquals("A calibration is running.", CalibrationGate.reason(true, false, false, true))
    }

    @Test
    fun `flying refuses`() {
        assertEquals("The aircraft is flying. Land first.", CalibrationGate.reason(true, true, false, false))
        assertEquals("The aircraft is flying. Land first.", CalibrationGate.reason(true, true, null, false))
    }

    @Test
    fun `motors on refuse`() {
        assertEquals("The motors are on. Stop the motors.", CalibrationGate.reason(true, false, true, false))
        assertEquals("The motors are on. Stop the motors.", CalibrationGate.reason(true, null, true, false))
    }

    @Test
    fun `an unknown refuses`() {
        val unknown = "The app could not read the aircraft. Nothing started."
        assertEquals(unknown, CalibrationGate.reason(true, null, false, false))
        assertEquals(unknown, CalibrationGate.reason(true, false, null, false))
        assertEquals(unknown, CalibrationGate.reason(true, null, null, false))
    }

    @Test
    fun `landed with the motors off may start`() {
        assertNull(CalibrationGate.reason(true, false, false, false))
    }
}
