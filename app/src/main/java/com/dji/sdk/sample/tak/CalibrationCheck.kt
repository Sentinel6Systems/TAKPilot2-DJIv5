package com.dji.sdk.sample.tak

import com.taklite.util.AppLog
import dji.sdk.keyvalue.key.FlightControllerKey

/**
 * THE CHECK BEFORE A CALIBRATION STARTS: linked, not flying, motors off, nothing running.
 * Asked of the AIRCRAFT at the moment it matters, with the TWO-argument `getValue` (a fresh
 * read, never a cached value). The decision is [CalibrationGate]'s.
 *
 * NOT [AircraftFlightCheck]. That one lets an UNLINKED aircraft through, because a mode
 * change with the aircraft off is ordinary. A calibration needs a linked aircraft, and it also
 * needs the motors off.
 *
 * ⚠ IT ALWAYS ANSWERS, AND IT ANSWERS ONCE. Each read has [TIMEOUT_MS]; a read that does not
 * answer is null, and null refuses. A late reply is ignored.
 *
 * The callback can arrive on an SDK thread or the main thread. The caller posts to the main
 * thread and checks that its screen still exists.
 */
object CalibrationCheck {

    private const val TAG = "CalibrationCheck"

    internal const val TIMEOUT_MS = 3_000L

    /** What this object needs from the SDK. A seam for [CalibrationCheckTest]. */
    internal interface Sdk {
        fun isLinked(): Boolean
        fun readIsFlying(then: (Boolean?) -> Unit)
        fun readMotorsOn(then: (Boolean?) -> Unit)
    }

    private object LiveSdk : Sdk {
        override fun isLinked() = DjiSdkBridge.isProductConnected
        override fun readIsFlying(then: (Boolean?) -> Unit) = FreshRead.bool(TAG, FlightControllerKey.KeyIsFlying, then)
        override fun readMotorsOn(then: (Boolean?) -> Unit) = FreshRead.bool(TAG, FlightControllerKey.KeyAreMotorsOn, then)
    }

    // ---- Seams. Production values here; tests replace both. ----
    internal var sdk: Sdk = LiveSdk
    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    internal var schedule: (Long, () -> Unit) -> Unit = { ms, r -> main.postDelayed(r, ms) }

    /**
     * @param running a calibration runs now, as the group's last read shows.
     * @param callback the reason for the pilot, or null when the calibration may start.
     */
    fun ask(running: Boolean, callback: (String?) -> Unit) {
        val answered = java.util.concurrent.atomic.AtomicBoolean(false)
        fun once(reason: String?, why: String) {
            if (answered.compareAndSet(false, true)) {
                AppLog.i(TAG, "calibration check: ${reason ?: "may start"} ($why)")
                callback(reason)
            }
        }

        val linked = sdk.isLinked()
        if (!linked || running) {
            once(CalibrationGate.reason(linked, null, null, running), "before any read")
            return
        }

        // Both reads at once. Each slot is set one time: by its reply or by the timeout.
        val flying = java.util.concurrent.atomic.AtomicReference<Boolean?>()
        val motors = java.util.concurrent.atomic.AtomicReference<Boolean?>()
        val flyingDone = java.util.concurrent.atomic.AtomicBoolean(false)
        val motorsDone = java.util.concurrent.atomic.AtomicBoolean(false)
        fun decideIfBoth() {
            if (flyingDone.get() && motorsDone.get()) {
                once(CalibrationGate.reason(true, flying.get(), motors.get(), false),
                    "flying=${flying.get()} motors=${motors.get()}")
            }
        }
        schedule(TIMEOUT_MS) {
            flyingDone.set(true); motorsDone.set(true)
            decideIfBoth()
        }
        sdk.readIsFlying { v ->
            if (flyingDone.compareAndSet(false, true)) { flying.set(v); decideIfBoth() }
        }
        sdk.readMotorsOn { v ->
            if (motorsDone.compareAndSet(false, true)) { motors.set(v); decideIfBoth() }
        }
    }
}
