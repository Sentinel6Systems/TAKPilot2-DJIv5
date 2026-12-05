package com.dji.sdk.sample.tak

import com.taklite.util.AppLog
import dji.sdk.keyvalue.key.DJIActionKeyInfo
import dji.sdk.keyvalue.key.FlightControllerKey
import dji.sdk.keyvalue.key.GimbalKey
import dji.sdk.keyvalue.key.KeyTools
import dji.sdk.keyvalue.value.common.ComponentIndexType
import dji.sdk.keyvalue.value.common.EmptyMsg
import dji.sdk.keyvalue.value.flightcontroller.IMUCalibrationInfo
import dji.sdk.keyvalue.value.gimbal.GimbalCalibrationStatusInfo
import dji.v5.common.callback.CommonCallbacks
import dji.v5.common.error.IDJIError
import dji.v5.manager.KeyManager

/**
 * THE AIRCRAFT'S SENSOR CALIBRATIONS (Pre-Flight Calibration group): compass,
 * IMU, gimbal auto calibration and gimbal adjust. Not the AR aim or the lens figures, which the
 * code calls "calibration" too.
 *
 * READS: [refresh] asks the aircraft with the two-argument `getValue`. The
 * screen calls it once each second while the group is in view, as the memory card does. No
 * listener: the bridge owns the listeners.
 *
 * ⚠ COMMANDS: each `start…` is called from ONE place only, the Start button of a confirm
 * dialog, after [CalibrationCheck]. No test and no code path starts a calibration by itself.
 * A calibration changes the sensor state of the aircraft.
 *
 * The values are kept as enum NAMES, so [CalibrationProgress] needs no SDK.
 */
object SensorCalibration {

    private const val TAG = "SensorCalibration"
    private val GIMBAL = ComponentIndexType.LEFT_OR_MAIN

    /** A read that has not answered after this is given up, so the next poll can start.
     *  Also the age at which Pre-Flight's Gimbal Adjust takes the safety read as no read. */
    internal const val READ_BUDGET_MS = 2_500L

    // ---- Compass ----
    @Volatile var compassStatus: String? = null; private set
    @Volatile var compassHasError: Boolean? = null; private set
    @Volatile var compassCheck: String? = null; private set

    // ---- IMU ----
    @Volatile var imuState: String? = null; private set
    @Volatile var imuProgress: Int? = null; private set
    @Volatile var imuToDo: List<String> = emptyList(); private set
    @Volatile var imuDone: List<String> = emptyList(); private set
    @Volatile var imuFailure: String? = null; private set
    @Volatile var imuCheck: String? = null; private set

    // ---- Gimbal ----
    @Volatile var gimbalStatus: String? = null; private set
    @Volatile var gimbalProgress: Int? = null; private set
    @Volatile var rollTotal: Double? = null; private set
    @Volatile var pitchTotal: Double? = null; private set
    @Volatile var yawTotal: Double? = null; private set
    @Volatile var yawAdjustSupported: Boolean? = null; private set

    // ---- For Gimbal Adjust, which has no dialog for each step ----
    @Volatile var flying: Boolean? = null; private set
    @Volatile var motorsOn: Boolean? = null; private set
    /** When [flying] and [motorsOn] were last both read. 0 = never. */
    @Volatile var safetyReadAtMs: Long = 0L; private set

    /** True while the aircraft reports a compass calibration in progress. */
    val compassRunning: Boolean
        get() = compassStatus == "HORIZONTAL" || compassStatus == "VERTICAL"

    /** True while the aircraft reports a calibration in progress. */
    val anyRunning: Boolean
        get() = compassRunning || imuState == "CALIBRATING" || gimbalStatus == "IN_PROGRESS"

    private val refreshing = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Reads everything the group shows. One refresh at a time; [onDone] runs one time. */
    fun refresh(onDone: () -> Unit) {
        if (!refreshing.compareAndSet(false, true)) return
        val reads = 13
        val outstanding = java.util.concurrent.atomic.AtomicInteger(reads)
        val fired = java.util.concurrent.atomic.AtomicBoolean(false)
        val flyingNow = java.util.concurrent.atomic.AtomicReference<Boolean?>()
        val motorsNow = java.util.concurrent.atomic.AtomicReference<Boolean?>()
        fun finish() {
            if (!fired.compareAndSet(false, true)) return
            // ⚠ THE SAFETY VALUES ARE NEVER KEPT FROM AN EARLIER READ. No answer is null.
            flying = flyingNow.get()
            motorsOn = motorsNow.get()
            safetyReadAtMs = if (flying != null && motorsOn != null)
                android.os.SystemClock.elapsedRealtime() else 0L
            refreshing.set(false)
            runCatching { onDone() }
        }
        fun step() { if (outstanding.decrementAndGet() <= 0) finish() }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ finish() }, READ_BUDGET_MS)

        // A failed display read keeps the last value: a value that blinks to a dash is noise.
        read(KeyTools.createKey(FlightControllerKey.KeyCompassCalibrationStatus), ::step) { compassStatus = it?.name }
        read(KeyTools.createKey(FlightControllerKey.KeyCompassHasError), ::step) { compassHasError = it }
        read(KeyTools.createKey(FlightControllerKey.KeyCompassCheckStatus), ::step) { compassCheck = it?.name }
        read(KeyTools.createKey(FlightControllerKey.KeyIMUCalibrationInfo), ::step) { info: IMUCalibrationInfo? ->
            imuState = info?.calibrationState?.name
            imuProgress = info?.calibrationProgress
            imuToDo = info?.orientationsToCalibrate?.map { it.name } ?: emptyList()
            imuDone = info?.orientationsCalibrated?.map { it.name } ?: emptyList()
        }
        read(KeyTools.createKey(FlightControllerKey.KeyIMUFailureReason), ::step) { imuFailure = it?.name }
        read(KeyTools.createKey(FlightControllerKey.KeyIMUCheckStatus), ::step) { imuCheck = it?.name }
        read(KeyTools.createKey(GimbalKey.KeyGimbalCalibrationStatus, GIMBAL), ::step) { s: GimbalCalibrationStatusInfo? ->
            gimbalStatus = s?.status?.name
            gimbalProgress = s?.progress
        }
        read(KeyTools.createKey(GimbalKey.KeyFineTuneRollTotalDegree, GIMBAL), ::step) { rollTotal = it }
        read(KeyTools.createKey(GimbalKey.KeyFineTunePitchTotalDegree, GIMBAL), ::step) { pitchTotal = it }
        read(KeyTools.createKey(GimbalKey.KeyFineTuneYawTotalDegree, GIMBAL), ::step) { yawTotal = it }
        read(KeyTools.createKey(GimbalKey.KeyYawAdjustSupported, GIMBAL), ::step) { yawAdjustSupported = it }
        // The safety reads: only a success sets the value. flyingNow and motorsNow start from
        // null, so a failure stays null for this round.
        read(KeyTools.createKey(FlightControllerKey.KeyIsFlying), ::step) { flyingNow.set(it) }
        read(KeyTools.createKey(FlightControllerKey.KeyAreMotorsOn), ::step) { motorsNow.set(it) }
    }

    /** All values back to unknown. Called when the aircraft goes. */
    fun resetOnDisconnect() {
        compassStatus = null; compassHasError = null; compassCheck = null
        imuState = null; imuProgress = null; imuToDo = emptyList(); imuDone = emptyList()
        imuFailure = null; imuCheck = null
        gimbalStatus = null; gimbalProgress = null
        rollTotal = null; pitchTotal = null; yawTotal = null; yawAdjustSupported = null
        flying = null; motorsOn = null; safetyReadAtMs = 0L
    }

    // ---------------------------------------------------------------- Commands

    /** Each returns null on success or the SDK's error text. */
    fun startCompass(onResult: (String?) -> Unit) =
        act(KeyTools.createKey(FlightControllerKey.KeyStartCompassCalibration), "compass start", onResult)

    fun stopCompass(onResult: (String?) -> Unit) =
        act(KeyTools.createKey(FlightControllerKey.KeyStopCompassCalibration), "compass stop", onResult)

    fun startImu(onResult: (String?) -> Unit) =
        act(KeyTools.createKey(FlightControllerKey.KeyStartIMUCalibration), "IMU start", onResult)

    fun startGimbal(onResult: (String?) -> Unit) =
        act(KeyTools.createKey(GimbalKey.KeyGimbalCalibrate, GIMBAL), "gimbal calibration start", onResult)

    enum class Axis { ROLL, PITCH, YAW }

    /** The fine-tune total of one axis, as the last read shows it. Null = unknown. */
    fun total(axis: Axis): Double? = when (axis) {
        Axis.ROLL -> rollTotal
        Axis.PITCH -> pitchTotal
        Axis.YAW -> yawTotal
    }

    /** One fine-tune step on one axis, at most 2 degrees (the SDK's limit for one command). */
    fun adjust(axis: Axis, degrees: Double, onResult: (String?) -> Unit) {
        val info: DJIActionKeyInfo<Double, EmptyMsg> = when (axis) {
            Axis.ROLL -> GimbalKey.KeyFineTuneRollInDegrees
            Axis.PITCH -> GimbalKey.KeyFineTunePitchInDegrees
            Axis.YAW -> GimbalKey.KeyFineTuneYawInDegrees
        }
        val what = "gimbal adjust $axis $degrees"
        AppLog.i(TAG, what)
        perform(what, onResult) { cb ->
            KeyManager.getInstance().performAction(KeyTools.createKey(info, GIMBAL), degrees, cb)
        }
    }

    private fun act(
        key: dji.sdk.keyvalue.key.DJIKey.ActionKey<EmptyMsg, EmptyMsg>,
        what: String,
        onResult: (String?) -> Unit,
    ) {
        AppLog.i(TAG, "$what requested by the pilot")
        perform(what, onResult) { cb -> KeyManager.getInstance().performAction(key, cb) }
    }

    /** Sends one command through [call]. [onResult] runs ONE time: null on
     *  success, else the SDK's error text. */
    private fun perform(
        what: String,
        onResult: (String?) -> Unit,
        call: (CommonCallbacks.CompletionCallbackWithParam<EmptyMsg>) -> Unit,
    ) {
        val once = java.util.concurrent.atomic.AtomicBoolean(false)
        runCatching {
            call(object : CommonCallbacks.CompletionCallbackWithParam<EmptyMsg> {
                override fun onSuccess(t: EmptyMsg?) {
                    if (once.compareAndSet(false, true)) { AppLog.i(TAG, "$what: accepted"); onResult(null) }
                }
                override fun onFailure(error: IDJIError) {
                    if (once.compareAndSet(false, true)) {
                        AppLog.w(TAG, "$what: refused: ${error.description()}"); onResult(error.description() ?: "refused")
                    }
                }
            })
        }.onFailure {
            AppLog.w(TAG, "$what threw: ${it.message}")
            if (once.compareAndSet(false, true)) onResult(it.message ?: "error")
        }
    }

    /** A display read: success sets the value, failure keeps the last one. */
    private fun <T> read(key: dji.sdk.keyvalue.key.DJIKey<T>, step: () -> Unit, set: (T?) -> Unit) {
        runCatching {
            KeyManager.getInstance().getValue(key, object : CommonCallbacks.CompletionCallbackWithParam<T> {
                override fun onSuccess(value: T?) { runCatching { set(value) }; step() }
                override fun onFailure(error: IDJIError) { step() }
            })
        }.onFailure { step() }
    }
}
