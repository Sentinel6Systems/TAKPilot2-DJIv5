package com.dji.sdk.sample.tak

import android.content.Context
import com.taklite.util.AppLog
import dji.sdk.keyvalue.key.DJIGimbalKey
import dji.sdk.keyvalue.key.KeyTools
import dji.sdk.keyvalue.value.common.ComponentIndexType
import dji.sdk.keyvalue.value.common.EmptyMsg
import dji.sdk.keyvalue.value.gimbal.GimbalJoystickSettings
import dji.sdk.keyvalue.value.gimbal.GimbalResetType
import dji.v5.common.callback.CommonCallbacks
import dji.v5.common.error.IDJIError
import dji.v5.manager.KeyManager

/**
 * THE GIMBAL'S YAW: centre it, and put back yaw settings an earlier test build left behind.
 *
 * [centre] turns the gimbal straight ahead (`KeyGimbalReset`, ONLY_YAW) or puts its tilt level
 * (ONLY_PITCH), as the aircraft's profile says. A gimbal action, so it is done on a pilot's
 * press only, never on a timer.
 *
 * [restoreLeftOver] exists because earlier development builds tried to stop the M30's
 * right dial from panning: they set the gimbal's yaw speed to its minimum and asked for yaw
 * control off (refused), saving the pilot's values on the controller first. Both settings stay
 * in the gimbal, and DJI Pilot 2 uses them too. If a saved value is still here, it is written
 * back at connect and on the Home screen, then forgotten. With nothing saved it does nothing.
 */
object GimbalYaw {
    private const val TAG = "TP2GimbalYaw"
    private const val PREFS = "takpilot2_tak"
    private const val KEY_SAVED_SPEED = "yaw_lock_saved_speed"
    private const val KEY_SAVED_CTRL = "yaw_lock_saved_control"

    private val MAIN = ComponentIndexType.LEFT_OR_MAIN

    /**
     * The C2 button: the pan straight ahead, or the tilt level, as the aircraft's profile says
     * ([com.dji.sdk.sample.tak.aircraft.GimbalCentre]).
     */
    fun centre(what: com.dji.sdk.sample.tak.aircraft.GimbalCentre =
                   com.dji.sdk.sample.tak.aircraft.ActiveAircraft.profile.c2Centres) {
        val type = when (what) {
            com.dji.sdk.sample.tak.aircraft.GimbalCentre.PAN -> GimbalResetType.ONLY_YAW
            com.dji.sdk.sample.tak.aircraft.GimbalCentre.TILT -> GimbalResetType.ONLY_PITCH
        }
        runCatching {
            KeyManager.getInstance().performAction(
                KeyTools.createKey(DJIGimbalKey.KeyGimbalReset, MAIN),
                type,
                object : CommonCallbacks.CompletionCallbackWithParam<EmptyMsg> {
                    override fun onSuccess(t: EmptyMsg?) = AppLog.i(TAG, "gimbal centred ($type)")
                    override fun onFailure(error: IDJIError) {
                        AppLog.w(TAG, "gimbal centre ($type) refused: ${error.description()}")
                    }
                })
        }.onFailure { AppLog.w(TAG, "gimbal centre threw: ${it.message}") }
    }

    /** Puts back a yaw setting saved by an earlier test build, if there is one. */
    fun restoreLeftOver(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.contains(KEY_SAVED_SPEED)) {
            val saved = prefs.getInt(KEY_SAVED_SPEED, 50)
            val key = KeyTools.createKey(DJIGimbalKey.KeyYawControlMaxSpeed, MAIN)
            KeyManager.getInstance().setValue(key, saved, object : CommonCallbacks.CompletionCallback {
                override fun onSuccess() {
                    AppLog.i(TAG, "left-over yaw speed put back: $saved")
                    prefs.edit().remove(KEY_SAVED_SPEED).apply()
                }

                override fun onFailure(error: IDJIError) {
                    AppLog.w(TAG, "left-over yaw speed restore refused: ${error.description()}")
                }
            })
        }
        if (prefs.contains(KEY_SAVED_CTRL)) {
            // The M30 refused yaw control off, so nothing changed in the gimbal: forget it.
            // A saved -1 ("not set") would be written back as 1 if it ever mattered.
            val key = KeyTools.createKey(DJIGimbalKey.KeyGimbalJoystickSettings, MAIN)
            KeyManager.getInstance().getValue(key,
                object : CommonCallbacks.CompletionCallbackWithParam<GimbalJoystickSettings> {
                    override fun onSuccess(value: GimbalJoystickSettings?) {
                        if (value?.yawControlEnable != 0) {
                            prefs.edit().remove(KEY_SAVED_CTRL).apply()
                            return
                        }
                        value.yawControlEnable = prefs.getInt(KEY_SAVED_CTRL, 1).let { if (it < 0) 1 else it }
                        KeyManager.getInstance().setValue(key, value,
                            object : CommonCallbacks.CompletionCallback {
                                override fun onSuccess() {
                                    AppLog.i(TAG, "left-over yaw control put back on")
                                    prefs.edit().remove(KEY_SAVED_CTRL).apply()
                                }

                                override fun onFailure(error: IDJIError) {
                                    AppLog.w(TAG, "yaw control restore refused: ${error.description()}")
                                }
                            })
                    }

                    override fun onFailure(error: IDJIError) {}
                })
        }
    }
}
