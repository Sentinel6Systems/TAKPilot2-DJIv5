package com.dji.sdk.sample.tak

/**
 * MAY A CALIBRATION START NOW? The Pre-Flight Calibration group asks this
 * before the confirm dialog and again after Start.
 *
 * Pure, with no SDK import: [CalibrationGateTest] holds each row.
 *
 * ⚠ AN UNKNOWN REFUSES. A calibration changes the sensor state of the aircraft. A flying or
 * motors-on value that the app could not read is not "on the ground".
 */
object CalibrationGate {

    /**
     * @param linked an aircraft is linked to the controller.
     * @param flying the aircraft's KeyIsFlying, read fresh. Null = no answer.
     * @param motorsOn the aircraft's KeyAreMotorsOn, read fresh. Null = no answer.
     * @param running a calibration runs in the aircraft now.
     * @return the reason for the pilot, or null when the calibration may start.
     */
    fun reason(linked: Boolean, flying: Boolean?, motorsOn: Boolean?, running: Boolean): String? = when {
        !linked -> "No aircraft."
        running -> "A calibration is running."
        flying == true -> "The aircraft is flying. Land first."
        motorsOn == true -> "The motors are on. Stop the motors."
        flying == null || motorsOn == null -> "The app could not read the aircraft. Nothing started."
        else -> null
    }
}
