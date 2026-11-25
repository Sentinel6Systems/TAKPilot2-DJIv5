package com.dji.sdk.sample.tak.aircraft

/**
 * THE MATRICE 4 SERIES — the aircraft this application was built and flown on (a Matrice 4TD
 * with a DJI RC Plus 2).
 *
 * ⚠ EVERY VALUE HERE WAS MOVED OUT OF THE CODE UNCHANGED, and [AircraftProfilesTest] pins each
 * one. Changing a value here changes how the application flies the Matrice 4; nothing else
 * does.
 *
 * This is also the profile in use before any aircraft has answered — see [ActiveAircraft].
 */
object Matrice4Profile {
    val PROFILE = AircraftProfile(
        id = "matrice4",
        cotSensorModel = "M4TD",
        hasThermal = true,
        // MEASURED (the optical focal key reads 240 while the wide camera is live) and it
        // matches DJI's published 24mm.
        wideF35Mm = 24.0,
        // From the focal length MEASURED on the aircraft — KeyCameraIRFocalLength 527, a
        // 52.7 mm equivalent: 2·atan(43.27 / (2·52.7)). DJI publishes 45 for this lens.
        thermalFallbackDfovDeg = 44.6,
        visibleScheme = VisibleScheme.ZOOM_STREAM_ONLY,
    )
}
