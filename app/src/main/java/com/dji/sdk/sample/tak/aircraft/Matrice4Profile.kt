package com.dji.sdk.sample.tak.aircraft

/**
 * THE MATRICE 4 SERIES — the aircraft this application was built and flown on (a Matrice 4TD
 * with a DJI RC Plus 2).
 *
 * ⚠ [AircraftProfilesTest] pins each of the first five values. The lens corrections below
 * them were measured in flight.
 * Changing a value here changes how the application flies the Matrice 4; nothing else does.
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
        // MEASURED IN FLIGHT on a Matrice 4TD (RC Plus 2): a TAK marker on a fixed target,
        // the target moved round the picture by gimbal tilt and yaw from one hover.
        //  - Wide, 16:9 video: the target was 1.20 to 1.22 times as far from the centre as the
        //    marker at the left and right edges, 1.16 top to bottom (a dark picture). The same
        //    factor as the M30 series: the 16:9 video against the 4:3 figure the camera reports.
        //  - Thermal: the stream is 1920x1080 with the 5:4 picture in the middle (screen x
        //    210..1710), as on the M30T. With the stream's shape the target was at 0.79 of the
        //    marker's distance; a 5:4 picture with the 44.6 deg above gives 0.787. So the shape
        //    was missing and the lens figure is right: no thermal focal factor.
        //  - Gimbal fixed, lens changed: the target moved 32 px up and 17 px left in IR
        //    (about 2343 px focal): the thermal lens points 0.8 deg lower, 0.4 deg right. The
        //    zoom camera is within 0.4 deg at 3X and 7X: no offset for it.
        // ⚠ NOT MEASURED: photo mode (a 4:3 stream), zoom above 7X, a second Matrice 4.
        // ⚠ NOT A LENS FAULT: the barometric height can read high; not corrected here.
        visibleFocalFactor = 1.20,
        thermalPictureAspect = 5.0 / 4.0,
        thermalYawOffsetDeg = 0.4,
        thermalPitchOffsetDeg = -0.8,
        // THE MARKER SAT LOW BY A PART OF THE GIMBAL ANGLE (MEASURED IN FLIGHT on a Matrice
        // 4TD, a TAK marker placed on the map, the crosshair on the target, 60 to 69 m away):
        //     gimbal 18.2 down: 0.42 deg low (2.3 %)     44.5: 1.2 (2.7 %)     43.6: 1.3 (3.0 %)
        //     55.2: 1.5 (2.7 %)     42.3: 1.1 (2.6 %)
        // One number fits all five: the camera looks 2.7 % further down than the gimbal figure.
        // The M30T shows no such offset with the same kind of marker, so it belongs to this
        // aircraft type or unit.
        // ⚠ The barometric height can read high; not corrected here.
        // ⚠ Measured from 18 to 55 deg down; not verified outside that range.
        gimbalPitchScale = 1.027,
        // MEASURED IN FLIGHT on one Matrice 4TD: the downward sensor's height stayed at 7.8 m in
        // every log row from 9 m to 30 m above the takeoff point. Below that it moved.
        sonarCeilingM = 7.8,
        // Design decision: this aircraft has no pan control, thus C2 levels the tilt.
        c2Centres = GimbalCentre.TILT,
        // SDK 5.18 capability file M4DSeries (the Matrice 4TD) declares all four.
        calibrations = Calibration.ALL,
    )
}
