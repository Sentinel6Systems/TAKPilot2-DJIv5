package com.dji.sdk.sample.tak.aircraft


/**
 * WHICH PROFILE FOR WHICH AIRCRAFT.
 *
 * The aircraft says what it is through two SDK values: the PRODUCT TYPE (the family) and the
 * CAMERA TYPE (which tells apart two aircraft of one family, M30 and M30T). Both arrive here
 * as their enum NAMES, so this file needs no SDK import and [AircraftProfilesTest] can pin
 * the whole rule without an aircraft.
 *
 * TO ADD AN AIRCRAFT TYPE: write its profile file, add its product type to [choose] (and, when its SDK
 * name does not read well, to the model table of [flightLogModelName]), add its rows to the
 * test. Nothing else. The flight log takes all other
 * aircraft facts from the profile ([AircraftProfile.batteryCount],
 * [AircraftProfile.gimbalPitchScale]) and leaves a cell empty when the aircraft does not answer.
 */
object AircraftProfiles {

    /**
     * In use before any aircraft has answered: the Matrice 4 profile WITHOUT the values that
     * belong to one aircraft's camera unit.
     *
     * ⚠ NOT THE MATRICE 4 PROFILE ITSELF. That profile holds a
     * gimbal pitch scale and where its thermal lens points, measured on a Matrice 4TD. An M30T
     * is on this profile until it answers, and for a whole flight if the answer never comes;
     * an aircraft with no profile is on it always. Those must not get another aircraft's
     * pointing values. The video focal factor and the thermal picture shape stay: both
     * measured aircraft have the same.
     */
    val DEFAULT: AircraftProfile = Matrice4Profile.PROFILE.copy(
        gimbalPitchScale = 1.0,
        thermalYawOffsetDeg = 0.0,
        thermalPitchOffsetDeg = 0.0,
        // The range of one aircraft's downward sensor is not another aircraft's.
        sonarCeilingM = null,
    )

    /**
     * For an aircraft type with no profile. The [DEFAULT] values, because something must be
     * in use — but the CoT does NOT claim to be a Matrice: a wrong airframe name on the
     * channel is worse than an honest unknown.
     */
    val UNKNOWN: AircraftProfile = DEFAULT.copy(
        id = "unknown",
        cotSensorModel = "UNKNOWN",
        // A calibration command for an aircraft this application does not know is not sent.
        calibrations = emptySet(),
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
     * The aircraft model in plain words, for the column `planename` of the flight log
     * (design decision). From what the aircraft reports, never a guess:
     *  - The CAMERA type names the model in a family of aircraft with a built-in camera
     *    (`M4TD` in the Matrice 4D series is "DJI Matrice 4TD"; `M30T` is "DJI M30T").
     *  - In such a family, the text waits for the camera's answer: the family name alone
     *    would be written one time and never made exact.
     *  - Any other product type: the SDK's own name made readable ("DJI Matrice 400"), so a
     *    new aircraft gives a useful text with no code change.
     *
     * @return null while the aircraft has not said what it is.
     */
    fun flightLogModelName(productType: String?, cameraType: String?): String? = when (productType) {
        null, "UNKNOWN", "UNRECOGNIZED" -> null
        in CAMERA_FAMILIES -> CAMERA_MODELS[cameraType]
            ?: if (cameraType == null) null
            else com.taklite.flightlog.FlightLogModelName.readable("DJI", productType)
        else -> PRODUCT_MODELS[productType] ?: com.taklite.flightlog.FlightLogModelName.readable("DJI", productType)
    }

    /** Product types whose model the camera type names. */
    private val CAMERA_FAMILIES = setOf(
        "DJI_MATRICE_4_SERIES", "DJI_MATRICE_4D_SERIES", "M30_SERIES", "DJI_MAVIC_3_ENTERPRISE_SERIES")

    /** The SDK's camera type names of built-in cameras, to the model. */
    private val CAMERA_MODELS = mapOf(
        "M4E" to "DJI Matrice 4E", "M4T" to "DJI Matrice 4T",
        "M4D" to "DJI Matrice 4D", "M4TD" to "DJI Matrice 4TD",
        "M30" to "DJI M30", "M30T" to "DJI M30T",
        "M3E" to "DJI Mavic 3E", "M3T" to "DJI Mavic 3T", "M3M" to "DJI Mavic 3M",
    )

    /** Product types whose readable SDK name is not the usual model name. */
    private val PRODUCT_MODELS = mapOf(
        "M300_RTK" to "DJI Matrice 300 RTK", "M350_RTK" to "DJI Matrice 350 RTK",
        "DJI_MATRICE_400" to "DJI Matrice 400",
    )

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
