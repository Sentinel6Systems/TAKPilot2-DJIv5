package com.dji.sdk.sample.tak.aircraft

import com.taklite.client.tak.CotBuilder
import com.taklite.util.AppLog

/**
 * THE PROFILE IN USE. Everything aircraft-specific reads [profile]; nothing else decides
 * which aircraft this is.
 *
 * It starts as [AircraftProfiles.DEFAULT] and changes only when the aircraft says what it is
 * ([AircraftDetector] feeds [adopt]). A disconnect does NOT put the default back: a link
 * that drops and returns in flight must not swap the aircraft's facts underneath the flight
 * screen, and the next aircraft to connect announces itself anyway.
 *
 * No SDK import: the SDK half is [AircraftDetector], so this half runs in a unit test.
 */
object ActiveAircraft {
    private const val TAG = "TP2Aircraft"

    @Volatile
    var profile: AircraftProfile = AircraftProfiles.DEFAULT
        private set

    @Volatile
    var match: AircraftProfiles.Match = AircraftProfiles.Match.NOT_ANSWERED
        private set

    /** Told on the caller's thread when [profile] changes — marshal to the UI yourself. */
    @Volatile
    var onChanged: (() -> Unit)? = null

    /** Adopts the profile for what the aircraft reported. Null means "has not answered". */
    @Synchronized
    fun adopt(productType: String?, cameraType: String?) {
        val choice = AircraftProfiles.choose(productType, cameraType)
        // No answer keeps what is in use — see the class note on disconnects.
        if (choice.match == AircraftProfiles.Match.NOT_ANSWERED) return
        if (choice.profile == profile && choice.match == match) return
        profile = choice.profile
        match = choice.match
        CotBuilder.setSensorModel(choice.profile.cotSensorModel)
        AppLog.i(TAG, "aircraft profile '${choice.profile.id}' (${choice.match}) " +
            "for product=$productType camera=$cameraType")
        runCatching { onChanged?.invoke() }
    }

    /** Back to the start. For tests; the application never needs it. */
    @Synchronized
    internal fun resetForTest() {
        profile = AircraftProfiles.DEFAULT
        match = AircraftProfiles.Match.NOT_ANSWERED
        CotBuilder.setSensorModel(AircraftProfiles.DEFAULT.cotSensorModel)
    }
}
