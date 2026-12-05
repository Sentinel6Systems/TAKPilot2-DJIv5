package com.dji.sdk.sample.tak

import com.taklite.util.AppLog
import dji.sdk.keyvalue.key.KeyTools
import dji.v5.common.callback.CommonCallbacks
import dji.v5.common.error.IDJIError
import dji.v5.manager.KeyManager

/**
 * ONE BOOLEAN KEY, ASKED OF THE AIRCRAFT NOW, with the TWO-argument `getValue` (the rule:
 * the one-argument form reads MSDK's local cache, which answers null for a key nothing has
 * fetched). A failure or a throw answers null, and null is "unknown".
 *
 * The one copy of the read that [CalibrationCheck] and [AircraftFlightCheck] each had.
 */
internal object FreshRead {

    fun bool(tag: String, key: dji.sdk.keyvalue.key.DJIKeyInfo<Boolean>, then: (Boolean?) -> Unit) {
        runCatching {
            KeyManager.getInstance().getValue(
                KeyTools.createKey(key),
                object : CommonCallbacks.CompletionCallbackWithParam<Boolean> {
                    override fun onSuccess(value: Boolean?) = then(value)
                    override fun onFailure(error: IDJIError) {
                        AppLog.w(tag, "read failed: ${error.description()}")
                        then(null)
                    }
                },
            )
        }.onFailure {
            AppLog.w(tag, "read threw: ${it.message}")
            then(null)
        }
    }
}
