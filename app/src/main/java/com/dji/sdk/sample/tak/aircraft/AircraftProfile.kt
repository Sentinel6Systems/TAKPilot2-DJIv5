package com.dji.sdk.sample.tak.aircraft

/**
 * ONE AIRCRAFT TYPE'S FACTS, IN ONE TABLE.
 *
 * Everything the application needs to know that differs from one aircraft type to another
 * goes here, and the code reads it from [ActiveAircraft.profile] instead of from a number
 * written where it is used. One file per aircraft ([Matrice4Profile], [M30Profile]), so work
 * on one type cannot change another.
 *
 * ⚠ A PROFILE IS DATA, NOT A SECOND COPY OF THE CODE. Where two aircraft need different
 * steps, the profile NAMES the scheme ([VisibleScheme]) and the code has one function per
 * scheme.
 *
 * ⚠ ADD A FIELD ONLY WHEN SOMETHING READS IT, or when it records a difference that is already
 * known and waits for hardware. A table of unread guesses is a table nobody can trust.
 *
 * ⚠ THE CONTROLS ARE THE SAME ON EVERY AIRCRAFT. A button, a dial or an on-screen control
 * does the same thing whatever is connected, as far as the aircraft and its controller allow,
 * so a pilot who changes aircraft does not relearn the application. A profile says HOW a
 * function is carried out on its aircraft; it does not move the function to another control.
 * Where an aircraft lacks a function, or its controller lacks the control, that case is
 * decided on its own and written down here.
 *
 * NO ANDROID OR SDK IMPORTS, ON PURPOSE: [AircraftProfilesTest] pins every value.
 */
data class AircraftProfile(
    /** Short fixed name for logs and tests. Never shown to the pilot, never sent anywhere. */
    val id: String,

    /** The `model` attribute of the `<sensor>` tag in every drone CoT. Other clients may match
     *  on it, so it must name the aircraft that is really flying. */
    val cotSensorModel: String,

    /** False hides the IR button and makes the thermal buttons on the controller do nothing. */
    val hasThermal: Boolean,

    /** The wide lens's 35mm-equivalent focal length. The zoom readout is the live focal
     *  length divided by this, and it is the visible field of view at 1X. */
    val wideF35Mm: Double,

    /** The thermal lens's DIAGONAL field, degrees: the fallback until the camera reports its
     *  own focal length, or for a camera that refuses that read. */
    val thermalFallbackDfovDeg: Double,

    /** The shape (width / height) of the thermal PICTURE when the aircraft sends it inside a
     *  wider stream with black bars at the sides. Null when the thermal stream has the shape
     *  of its picture. The field of view and the overlays must use the picture, not the
     *  stream: see [com.dji.sdk.sample.tak.activePictureAspect]. */
    val thermalPictureAspect: Double? = null,

    /** The picture's TRUE focal length divided by the one the camera reports, for the visible
     *  lenses (wide and zoom). The camera reports a 35 mm-equivalent focal length of the full
     *  4:3 sensor; the 16:9 video is a cropped part of it, so the picture is more magnified
     *  than the reported figure says. 1.0 = the reported figure is used as it comes.
     *  See [com.dji.sdk.sample.tak.fovForFocalFactor]. */
    val visibleFocalFactor: Double = 1.0,

    /** The same for the thermal lens. */
    val thermalFocalFactor: Double = 1.0,

    /** Where the thermal lens points against the gimbal's reported direction, degrees:
     *  positive yaw = right, positive pitch = up. The visible lenses are the reference. */
    val thermalYawOffsetDeg: Double = 0.0,
    val thermalPitchOffsetDeg: Double = 0.0,

    /** The camera's TRUE pitch divided by the pitch the gimbal reports. 1.0 = the reported
     *  figure is used as it comes. See [com.dji.sdk.sample.tak.correctedPitch]. */
    val gimbalPitchScale: Double = 1.0,

    /** How the visible picture is served. See [VisibleScheme]. */
    val visibleScheme: VisibleScheme,

    /** Flight batteries. Two: the HUD shows each one and the CoT carries DJI's combined
     *  view ([com.dji.sdk.sample.tak.BatteryPolicy]). */
    val batteryCount: Int = 1,

    /** The largest height that the downward sensor (`KeyUltrasonicHeight`) reports, metres.
     *  Above its range the sensor gives this value and no more, thus the flight log leaves
     *  `sonar_altitude(m)` empty at or above it. Null = not measured on this aircraft: the
     *  log then writes each value as it comes. */
    val sonarCeilingM: Double? = null,

    /** What the C2 button puts back to the centre. See [GimbalCentre]. */
    val c2Centres: GimbalCentre = GimbalCentre.PAN,

    /** The longest 35mm-equivalent focal length the camera can report. A reported value over
     *  this is a wrong answer and is not used for the field of view. */
    val maxF35Mm: Double = 2000.0,

    /** False removes the R3 corner swap (map / vision-assist view) and its "MAP" label: the
     *  aircraft has no vision-assist picture, so the corner is always the map. */
    val hasVisionAssist: Boolean = true,

    /** The calibrations that the Pre-Flight Calibration group shows for this aircraft. A card
     *  that is not in the set is GONE. Empty by default: a new profile shows none until DJI's
     *  capability file for that aircraft is checked. */
    val calibrations: Set<Calibration> = emptySet(),
)

/**
 * The calibrations that Pre-Flight can start (design decision). DJI's
 * capability files in MSDK 5.18 declare all four for the M30 series and the Matrice 4D series.
 */
enum class Calibration {
    COMPASS,
    IMU,
    GIMBAL_AUTO,
    GIMBAL_ADJUST;

    companion object {
        val ALL: Set<Calibration> = values().toSet()
    }
}

/**
 * What the C2 button centres. C2 is "put the camera back to the centre" on every aircraft; the
 * axis is the one that the pilot can move on that aircraft.
 */
enum class GimbalCentre {
    /** The pan goes straight ahead; the tilt stays. The M30 series (design decision). */
    PAN,

    /** The tilt goes level. The Matrice 4 series: its pilot has no pan control, only tilt
     *  (design decision). */
    TILT,
}

/**
 * Which stream sources give the visible-light picture.
 *
 * The flight screen reads this for the live camera at entry, for 1X, for the way back from
 * thermal, and for which focal length gives the field of view.
 */
enum class VisibleScheme {
    /** The zoom stream at 1X is the wide framing, so the zoom stream is the only visible
     *  source and a wide source is moved to it. Measured on the Matrice 4TD. */
    ZOOM_STREAM_ONLY,

    /** The zoom lens starts much tighter than the wide lens, so 1X is the wide camera and
     *  the zoom camera (the tele) takes over above it. The tele REFUSES ratio 1.0 on the M30
     *  (measured). The zoom pill toggles WIDE / TELE and C4 zooms the tele, as in
     *  DJI Pilot 2 (design decision). */
    WIDE_THEN_ZOOM,
}
