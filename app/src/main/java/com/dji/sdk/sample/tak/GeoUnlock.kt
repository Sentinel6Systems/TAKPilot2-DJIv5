package com.dji.sdk.sample.tak

import com.taklite.util.AppLog
import dji.v5.common.callback.CommonCallbacks
import dji.v5.common.error.IDJIError
import dji.v5.manager.aircraft.flysafe.FlyZoneManager
import dji.v5.manager.aircraft.flysafe.info.FlyZoneLicenseInfo

/**
 * READS THE GEO UNLOCK CERTIFICATES ON THE AIRCRAFT for the Enter Flight card. See
 * [GeoUnlockPolicy] for what the line says.
 *
 * READ ONLY: `pullFlyZoneLicensesFromAircraft` copies the list off the aircraft. Nothing here
 * loads, enables or removes a certificate — that stays in DJI Pilot 2, with the owner's DJI
 * account. Once per connect; [resetOnDisconnect] makes the next aircraft read fresh.
 */
object GeoUnlock {
    private const val TAG = "TP2GeoUnlock"

    @Volatile private var certs: List<UnlockCert>? = null
    @Volatile private var reading = false
    @Volatile private var attempted = false
    /** Counts the disconnects. An answer that comes after one belongs to the aircraft that
     *  left and is dropped. */
    @Volatile private var session = 0

    fun summary(): GeoUnlockSummary =
        GeoUnlockPolicy.summarize(certs, System.currentTimeMillis())

    /** Reads once per connect. A refused read is tried again on the next [retry]. */
    fun readIfNeeded(onDone: () -> Unit) {
        if (certs != null || reading || attempted) return
        reading = true
        attempted = true
        val asked = session
        runCatching {
            FlyZoneManager.getInstance().pullFlyZoneLicensesFromAircraft(
                object : CommonCallbacks.CompletionCallbackWithParam<List<FlyZoneLicenseInfo>> {
                    override fun onSuccess(list: List<FlyZoneLicenseInfo>?) {
                        if (asked != session) return
                        val got = list.orEmpty().map {
                            UnlockCert(it.licenseType?.name ?: "UNKNOWN", it.isEnabled, it.isValid,
                                it.endTimeStamp.let { t -> if (t in 1 until 100_000_000_000L) t * 1000 else t })
                        }
                        // Type, state and dates only; the certificate's serial and area stay out
                        // of the log.
                        AppLog.i(TAG, "unlock certificates on the aircraft: ${got.size} " +
                            got.joinToString { "${it.type}/${if (it.enabled) "on" else "off"}" +
                                "/${if (it.valid) "valid" else "invalid"}" })
                        certs = got
                        reading = false
                        onDone()
                    }

                    override fun onFailure(error: IDJIError) {
                        if (asked != session) return
                        AppLog.w(TAG, "unlock certificates read refused: ${error.description()}")
                        reading = false
                        onDone()
                    }
                })
        }.onFailure {
            AppLog.w(TAG, "unlock certificates read threw: ${it.message}")
            reading = false
        }
    }

    /** Allows one more read after a refusal. From the Home screen's resume. */
    fun retry() { if (certs == null && !reading) attempted = false }

    fun resetOnDisconnect() {
        // A read in flight is ended here too. Its answer may never come, and `reading` then
        // stopped every later read until the application started again.
        session++
        certs = null
        attempted = false
        reading = false
    }
}
