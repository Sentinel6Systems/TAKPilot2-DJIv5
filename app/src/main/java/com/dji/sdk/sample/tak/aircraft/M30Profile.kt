package com.dji.sdk.sample.tak.aircraft

/**
 * THE M30 SERIES — M30T (with the thermal lens) and M30 (without).
 *
 * ⚠ NOTHING HERE HAS BEEN PROVEN IN FLIGHT. Each value says where it comes from:
 *
 *   SPEC        DJI's published specification
 *   SDK         the MSDK 5.18 enum list
 *   MEASURED    read from an M30 on the ground
 *   UNVERIFIED  a reasoned starting point that waits for a ground test
 *
 * An M30 connected today gets these values and, for everything a profile does not hold yet,
 * the Matrice 4 code path. That is a starting point for ground tests, not a flight release.
 *
 * KNOWN DIFFERENCES THAT STILL NEED CODE, kept here so they are found in one place:
 *
 *  - The zoom lens starts much tighter than the wide lens (SPEC), and its camera refuses
 *    ratio 1.0 (MEASURED). The wide camera is 1X; see [VisibleScheme.WIDE_THEN_ZOOM].
 *    The zoom pill toggles WIDE / TELE; C4 zooms the tele (DialZoom). WORKS on the ground.
 *  - The zoom camera serves the hybrid focal-length key (MEASURED: 120.3 mm at ratio 5.0, so
 *    ratio x 24 holds). The thermal focal-length key is not checked yet.
 *  - No vision-assist view: the aircraft refuses it (MEASURED). R3 and the corner's
 *    "MAP" label are removed on this aircraft (design decision); the corner is always the map.
 *  - Two flight batteries: both read, and DJI's combined view (MEASURED).
 *  - A dedicated FPV camera (SPEC); whether the vision-assist corner view exists is not known.
 *  - Its controller is the first DJI RC Plus (MEASURED): left dial tilt and right
 *    dial pan by the firmware; C4 is a dial (`KeyScrollWheel`) that the application uses for
 *    tele zoom. The controller refuses changes to its wheel settings, and the gimbal refuses
 *    yaw control off and a yaw speed below 1, so the right dial cannot be made to zoom.
 *  - The thermal lens has its own zoom key (`KeyThermalZoomRatios`); the zoom key the
 *    visible lenses use is reported not to answer for it. UNVERIFIED.
 *  - The light and speaker are different accessories. The spotlight is reported to answer to
 *    the spotlight keys (on/off and brightness) rather than to payload widgets as the
 *    Matrice 4's light does, and the speaker to the megaphone manager with no port named.
 *    Ports and commands are UNVERIFIED.
 *  - The camera is reported to offer about ten thermal palettes; the three this application
 *    cycles are expected to be among them. UNVERIFIED.
 *  - The lights map, the obstacle-setting quirks and the gimbal speed values were all
 *    measured on a Matrice 4TD and are UNVERIFIED here.
 */
object M30Profile {
    val M30T = AircraftProfile(
        id = "m30t",
        cotSensorModel = "M30T",
        hasThermal = true,                             // SDK: camera type M30T
        wideF35Mm = 24.0,                              // SPEC: 24 mm equivalent, 84 deg diagonal
        thermalFallbackDfovDeg = 59.0,                 // MEASURED in flight (spec: 61, camera: 56.8)
        // Measured in flight: the IR stream is 1920x1080 with the 5:4 picture in the middle
        // (screen x 210..1710 of 1920). A unit at the horizon was drawn 100 px above it.
        thermalPictureAspect = 5.0 / 4.0,
        // MEASURED in flight, one M30T: a marker on a shed, the shed put at the centre, top,
        // bottom and sides of the picture by gimbal tilt and yaw from one hover.
        //  - Wide: the shed was 1.20 to 1.22 times as far from the centre as the marker.
        //    Zoom 5X: 1.19. One factor for both: the 16:9 video against the 4:3 figure.
        //  - Thermal: 0.92 (corners) to 0.975 (centre column); 59 deg diagonal fits best.
        //    The camera's 40 mm gives 56.8 deg: tan(28.4) / tan(29.5) = 0.956.
        //  - Thermal: the shed was 53 px left of and 16 px below the marker in every shot,
        //    at about 1700 px focal: the lens points 1.8 deg right and 0.5 deg up.
        // Zoom above 5X and a second M30T are NOT measured.
        visibleFocalFactor = 1.20,
        thermalFocalFactor = 0.956,
        thermalYawOffsetDeg = 1.8,
        thermalPitchOffsetDeg = 0.5,
        visibleScheme = VisibleScheme.WIDE_THEN_ZOOM,  // MEASURED
        batteryCount = 2,                              // MEASURED: both read, plus the combined view
        hasVisionAssist = false,                       // MEASURED: the aircraft refuses it
        maxF35Mm = 5000.0,                             // MEASURED: ratio x 24 mm, 4800 mm at 200X
        calibrations = Calibration.ALL,                // SDK 5.18 capability file M30Series
    )

    /** The M30 has no thermal lens. The thermal fallback is kept equal to the M30T's so the
     *  two profiles differ only where the aircraft do; nothing reads it without a thermal
     *  source live. */
    val M30 = M30T.copy(
        id = "m30",
        cotSensorModel = "M30",
        hasThermal = false,                            // SDK: camera type M30
    )
}
