package com.dji.sdk.sample.tak.aircraft

/**
 * WHICH PROFILE FOR WHICH AIRCRAFT.
 *
 * The aircraft says what it is through two SDK values: the PRODUCT TYPE (the family) and the
 * CAMERA TYPE (which tells apart two aircraft of one family, M30 and M30T). Both arrive here
 * as their enum NAMES, so this file needs no SDK import and [AircraftProfilesTest] can pin
 * the whole rule without an aircraft.
 *
 * TO ADD AN AIRCRAFT TYPE: write its profile file, add its product type to [choose], add its
 * rows to the test. Nothing else.
 */
object AircraftProfiles {

    /** In use before any aircraft has answered: today's behaviour, unchanged. */
    val DEFAULT: AircraftProfile = Matrice4Profile.PROFILE

    /**
     * For an aircraft type with no profile. The Matrice 4 values, because something must be
     * in use and those are the only ones proven in flight — but the CoT does NOT claim to be
     * a Matrice: a wrong airframe name on the channel is worse than an honest unknown.
     */
    val UNKNOWN: AircraftProfile = Matrice4Profile.PROFILE.copy(
        id = "unknown",
        cotSensorModel = "UNKNOWN",
    )

    /** How a profile was arrived at — the Home screen words an unknown aircraft differently. */
    enum class Match { NOT_ANSWERED, KNOWN, UNKNOWN }

    data class Choice(val profile: AircraftProfile, val match: Match)

    /**
     * @param productType the name of the SDK's product type, null before the aircraft answers.
     * @param cameraType the name of the main camera's type, null before the camera answers.
     */
    fun choose(productType: String?, cameraType: String?): Choice = when (productType) {
        // The SDK's own two "no answer" values. They are NOT an unknown aircraft: treating
        // them as one would put UNKNOWN on the channel for the moment before the real answer.
        null, "UNKNOWN", "UNRECOGNIZED" -> Choice(DEFAULT, Match.NOT_ANSWERED)

        "DJI_MATRICE_4_SERIES", "DJI_MATRICE_4D_SERIES" ->
            Choice(Matrice4Profile.PROFILE, Match.KNOWN)

        // One product type for both. Until the camera has answered it is taken for the M30T:
        // showing a thermal button that is refused is a smaller fault than hiding one that
        // works.
        "M30_SERIES" ->
            Choice(if (cameraType == "M30") M30Profile.M30 else M30Profile.M30T, Match.KNOWN)

        else -> Choice(UNKNOWN, Match.UNKNOWN)
    }

    /**
     * The group of aircraft that share ONE set of flight limits (max altitude, max distance,
     * return-home altitude, signal-lost choice, battery levels). See `FlightLimitsStore`.
     *
     * The M30 and the M30T are one family: the thermal lens does not change how high or how
     * far the aircraft may fly. An aircraft with no profile is "other", so its limits are
     * never those of an aircraft that this application knows.
     *
     * @return null while the aircraft has not said what it is. The caller keeps the family
     *   it has.
     */
    fun limitsFamily(productType: String?): String? {
        val choice = choose(productType, null)
        return when {
            choice.match == Match.NOT_ANSWERED -> null
            choice.match == Match.UNKNOWN -> "other"
            choice.profile === Matrice4Profile.PROFILE -> "matrice4"
            else -> "m30"
        }
    }
}
