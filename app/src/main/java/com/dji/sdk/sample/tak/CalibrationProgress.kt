package com.dji.sdk.sample.tak

import java.util.Locale

/**
 * THE WORDS OF THE CALIBRATION GROUP: what the aircraft reports, as lines for the pilot.
 *
 * The SDK values come in as their enum NAMES, as in `AircraftProfiles.choose`, so this file
 * has no SDK import and [CalibrationProgressTest] holds every line without an aircraft.
 *
 * ⚠ A RESULT IS SHOWN ONLY AFTER THE APP SAW THE RUN ([wasRunning]). The aircraft can keep
 * "succeeded" or "failed" from an earlier calibration. Shown when the screen opens, it would
 * read as the result of a calibration that the pilot did not start.
 *
 * Words: about 80 % ASD-STE100, short sentences, the screen's own labels.
 */
object CalibrationProgress {

    enum class Tone { NEUTRAL, OK, WARN, FAIL }

    /** One line for the pilot. [running] is true while the aircraft calibrates. */
    data class Line(val text: String, val tone: Tone, val running: Boolean = false)

    val NONE = Line("", Tone.NEUTRAL)
    private val UNKNOWN_STATE = Line("—", Tone.NEUTRAL)

    // ---------------------------------------------------------------- Compass

    /** The State line. [hasError] is KeyCompassHasError, [check] is KeyCompassCheckStatus
     *  (not declared for every aircraft, so it can stay null). */
    fun compassState(hasError: Boolean?, check: String?): Line = when {
        check == "NEED_CHECK_INSTALL_DIRECTION" -> Line("Compass fault. Contact DJI support.", Tone.FAIL)
        check == "NEED_RESTART" -> Line("Restart the aircraft.", Tone.WARN)
        check == "NEED_CALIBRATION" || hasError == true -> Line("Calibrate the compass.", Tone.WARN)
        check == "NORMAL" || hasError == false -> Line("Normal", Tone.OK)
        else -> UNKNOWN_STATE
    }

    /** [status] is KeyCompassCalibrationStatus: IDLE, HORIZONTAL, VERTICAL, SUCCEEDED, FAILED. */
    fun compass(status: String?, wasRunning: Boolean): Line = when (status) {
        "HORIZONTAL" -> Line("Hold the aircraft level. Turn it 360°.", Tone.WARN, running = true)
        "VERTICAL" -> Line("Point the nose down. Turn it 360°.", Tone.WARN, running = true)
        "SUCCEEDED" -> if (wasRunning) Line("Compass calibrated.", Tone.OK) else NONE
        "FAILED" -> if (wasRunning) Line("Compass calibration failed. Move away from metal and " +
            "do it again.", Tone.FAIL) else NONE
        // Back to IDLE with no result: the pilot touched Stop, or the aircraft stopped it.
        "IDLE" -> if (wasRunning) Line("Compass calibration stopped.", Tone.WARN) else NONE
        else -> NONE
    }

    // ---------------------------------------------------------------- IMU

    /** The State line. [check] is KeyIMUCheckStatus. */
    fun imuState(check: String?): Line = when (check) {
        "NORMAL" -> Line("Normal", Tone.OK)
        "WARMING_UP" -> Line("Warming up", Tone.WARN)
        "NEED_CALIBRATION" -> Line("Calibrate the IMU.", Tone.WARN)
        "NEED_RESTART" -> Line("Restart the aircraft.", Tone.WARN)
        "NEED_CHECK_INSTALL_DIRECTION", "OFFSET_EXCEPTION" -> Line("IMU fault. Contact DJI support.", Tone.FAIL)
        else -> UNKNOWN_STATE
    }

    /** What the pilot does for one side. The SDK's IMUCalibrationOrientation names. */
    fun imuSide(orientation: String?): String = when (orientation) {
        "BOTTOM_DOWN" -> "Put the aircraft level on its landing gear."
        "TOP_DOWN" -> "Put the aircraft upside down."
        "NOSE_DOWN" -> "Put the aircraft nose down."
        "TAIL_DOWN" -> "Put the aircraft tail down."
        "LEFT_DOWN" -> "Put the aircraft on its left side."
        "RIGHT_DOWN" -> "Put the aircraft on its right side."
        else -> "Do as the aircraft shows."
    }

    /** Why the IMU calibration failed, from KeyIMUFailureReason. Null = no reason to give. */
    fun imuFailure(reason: String?): String? = when (reason) {
        "ACCE_MOVE_TOO_LARGE", "AIRCRAFT_HEAD_MOVED", "AIRCRAFT_VIRBRATED" -> "The aircraft moved."
        "WAITING_AIRCRAFT_STATIONARY" -> "The aircraft did not stay still."
        "GYRO_BIAS_TOO_LARGE", "ACCE_BIAS_TOO_LARGE" -> "The sensor values are out of range."
        "GYRO_DEAD", "ACCE_DEAD", "COMPASS_DEAD", "BAROMETER_DEAD" ->
            "A sensor does not answer. Contact DJI support."
        "BAROMETER_NEGATIVE", "COMPASS_MOD_TOO_LARGE", "COMPASS_NOISE_TOO_LARGE",
        "BAROMETER_NOISE_TOO_LARGE" -> "A sensor gave bad values."
        else -> null
    }

    /**
     * From KeyIMUCalibrationInfo.
     * @param state IMUCalibrationState: NONE, CALIBRATING, SUCCESSFUL, FAILED.
     * @param toDo the sides still to do, in the aircraft's order.
     * @param done the sides done.
     */
    fun imu(
        state: String?,
        progress: Int?,
        toDo: List<String>,
        done: List<String>,
        failure: String?,
        wasRunning: Boolean,
    ): Line = when (state) {
        "CALIBRATING" -> {
            val total = toDo.size + done.size
            val side = if (total > 0) "Side ${minOf(done.size + 1, total)} of $total. " else ""
            val what = if (toDo.isNotEmpty()) imuSide(toDo.first()) + " " else ""
            val pct = progress?.let { " ($it %)" } ?: ""
            Line("$side${what}Do not move it.$pct", Tone.WARN, running = true)
        }
        "SUCCESSFUL" -> if (wasRunning) Line("IMU calibrated. Restart the aircraft.", Tone.OK) else NONE
        "FAILED" -> if (wasRunning) {
            val why = imuFailure(failure)?.let { "$it " } ?: ""
            Line("IMU calibration failed. ${why}Do it again on level ground.", Tone.FAIL)
        } else NONE
        else -> NONE
    }

    // ---------------------------------------------------------------- Gimbal Auto

    /**
     * From KeyGimbalCalibrationStatus: IDLE, IN_PROGRESS, FAILED, and a progress.
     * ⚠ THE SDK HAS NO "SUCCEEDED". IN_PROGRESS and then IDLE is the end of a good run, as in
     * DJI's own sample.
     */
    fun gimbal(status: String?, progress: Int?, wasRunning: Boolean): Line = when (status) {
        "IN_PROGRESS" -> Line("Calibrating: ${progress ?: 0} %. Do not move the aircraft.",
            Tone.WARN, running = true)
        "IDLE" -> if (wasRunning) Line("Gimbal calibrated.", Tone.OK) else NONE
        "FAILED" -> if (wasRunning) Line("Gimbal calibration failed. Put the aircraft level, " +
            "remove the gimbal cover, and do it again.", Tone.FAIL) else NONE
        else -> NONE
    }

    // ---------------------------------------------------------------- Gimbal Adjust

    /** One touch on − or + (degrees). */
    const val ADJUST_STEP = 0.1

    /** The SDK's limit for the total on each axis (degrees). */
    const val ADJUST_LIMIT = 10.0

    /** The most that the SDK takes in one fine-tune command (degrees). */
    const val ADJUST_MAX_COMMAND = 2.0

    /** The total as the card shows it: "+0.3°", "0.0°", "—". */
    fun adjustTotal(total: Double?): String = when {
        total == null -> "—"
        Math.abs(total) < 0.05 -> "0.0°"
        else -> String.format(Locale.US, "%+.1f°", total)
    }

    /** True when one more step of [step] keeps the total inside the limit. An unknown total
     *  lets the step go: the aircraft refuses a step past its own limit. */
    fun adjustAllowed(total: Double?, step: Double): Boolean =
        total == null || Math.abs(total + step) <= ADJUST_LIMIT + 1e-6

    /** The commands that bring [total] back to zero, each at most [ADJUST_MAX_COMMAND]. */
    fun resetSteps(total: Double?): List<Double> {
        if (total == null || Math.abs(total) < 0.05) return emptyList()
        val out = mutableListOf<Double>()
        var left = -total
        while (Math.abs(left) > 1e-6) {
            val step = left.coerceIn(-ADJUST_MAX_COMMAND, ADJUST_MAX_COMMAND)
            out += Math.round(step * 10) / 10.0
            left -= step
        }
        return out.filter { Math.abs(it) > 1e-6 }
    }
}
