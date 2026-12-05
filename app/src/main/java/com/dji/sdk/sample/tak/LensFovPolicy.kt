package com.dji.sdk.sample.tak

/**
 * The lens whose picture is on the screen. MSDKv5 switches the video STREAM SOURCE (wide /
 * zoom / infrared) and composites nothing, so there are two cases and no picture-in-picture
 * blend case.
 */
enum class CameraLens { EO, IR }

/**
 * Which horizontal field of view the overlay projects with and the wire publishes, for the
 * lens that is live.
 *
 * The camera's live figure comes from its reported focal length ([CameraFov]) for the visible
 * lenses AND the thermal lens, and the overlay and the `<sensor>` cone already read one
 * accessor, so the screen and the wire cannot disagree. The gap this closes: before the thermal
 * focal read has answered — or when the aircraft refuses it — the fallback was the calibrated
 * VISIBLE base, projected across a thermal picture about half as wide. The thermal constant
 * is the fallback for that lens now, as the visible calibration is for the visible one.
 *
 * Pure, no SDK import, so the choice is pinned by a unit test rather than by a flight.
 *
 * @param liveHFov the horizontal field the camera itself reports, null before it has spoken.
 * @param calibratedHFov the application's calibratable visible-lens figure.
 * @param irHFov the thermal constant, the fallback for a camera that has not reported yet.
 */
internal fun publishedHFov(
    lens: CameraLens,
    liveHFov: Double?,
    calibratedHFov: Double,
    irHFov: Double,
): Double = when (lens) {
    // The camera reports the field for whatever lens is live, thermal included, so when it is
    // talking the lens is not consulted. The constants are the fallback for a camera that has
    // not reported yet.
    CameraLens.IR -> liveHFov ?: irHFov
    CameraLens.EO -> liveHFov ?: calibratedHFov
}

/**
 * The vertical field that pairs with [hDeg] under the live video aspect, in tangent space —
 * the only pairing that is self-consistent for a rectilinear lens:
 * `tan(hFov/2) / tan(vFov/2) == frameWidth / frameHeight`. Pure; [TakBridgeHolder.vFovFor]
 * calls it with the live aspect.
 */
internal fun vFovForAspect(hDeg: Double, aspect: Double): Double =
    2.0 * Math.toDegrees(Math.atan(Math.tan(Math.toRadians(hDeg / 2.0)) / aspect))

/**
 * The horizontal field under [aspect] for a lens whose DIAGONAL field is [dDeg]:
 * `tan(h/2) = tan(d/2) · w / sqrt(w² + h²)`. The one conversion [CameraFov]'s focal-length
 * route and the thermal fallback constant both go through, so they cannot disagree.
 */
internal fun hFovFromDiagonal(dDeg: Double, aspect: Double): Double {
    val f = aspect / Math.sqrt(aspect * aspect + 1.0)
    return 2.0 * Math.toDegrees(Math.atan(Math.tan(Math.toRadians(dDeg / 2.0)) * f))
}

/**
 * The shape (width / height) of the PICTURE the lens made, which is not always the shape of
 * the stream. The M30T sends its 5:4 thermal picture in the middle of a 16:9 stream, with
 * black bars at the sides: there the lens covers [thermalPictureAspect], and a field of view
 * spread across the whole stream is about 39 % too narrow per pixel (measured in flight).
 *
 * The stream shape is the answer for a visible lens, for an aircraft whose profile gives no
 * thermal shape, and for a thermal stream that is not wider than its picture (Matrice 4:
 * the stream is the picture). Pure, pinned by LensFovPolicyTest.
 */
internal fun activePictureAspect(
    streamAspect: Double,
    lens: CameraLens,
    thermalPictureAspect: Double?,
): Double =
    if (lens == CameraLens.IR && thermalPictureAspect != null &&
        streamAspect > thermalPictureAspect * 1.01) thermalPictureAspect
    else streamAspect

/**
 * The field of view of a picture whose true focal length is [focalFactor] times the one the
 * field [deg] was calculated from: `tan(true/2) = tan(deg/2) / focalFactor`. The same identity
 * as a zoom or a crop. A factor that is not a positive number changes nothing.
 */
internal fun fovForFocalFactor(deg: Double, focalFactor: Double): Double {
    if (!deg.isFinite() || !focalFactor.isFinite() || focalFactor <= 0.0) return deg
    return 2.0 * Math.toDegrees(Math.atan(Math.tan(Math.toRadians(deg / 2.0)) / focalFactor))
}

/** The focal factor of the lens that is live. Pure, pinned by LensFovPolicyTest. */
internal fun lensFocalFactor(lens: CameraLens, visible: Double, thermal: Double): Double =
    if (lens == CameraLens.IR) thermal else visible

/**
 * How far the live lens points from the gimbal's reported direction, degrees (yaw, pitch).
 * Zero for a visible lens: the gimbal figure is the visible lenses' direction.
 */
internal fun lensPointingOffset(
    lens: CameraLens,
    thermalYawDeg: Double,
    thermalPitchDeg: Double,
): Pair<Double, Double> =
    if (lens == CameraLens.IR) Pair(thermalYawDeg, thermalPitchDeg) else Pair(0.0, 0.0)

/**
 * The camera pitch the geometry uses: the gimbal's reported pitch times the aircraft's scale,
 * plus the offsets (the pilot's calibration and the live lens's own). Negative = down. Pure.
 * A scale that is not a positive number is taken as 1.
 */
internal fun correctedPitch(reportedDeg: Double, scale: Double, offsetDeg: Double): Double {
    val k = if (scale.isFinite() && scale > 0.0) scale else 1.0
    // NEVER PAST STRAIGHT DOWN OR STRAIGHT UP. With a scale
    // above 1 a camera at 88 deg down came out at 90.4, and CameraSlantPoint takes anything past
    // 90 for "no line to walk": the look point, the range and a dropped marker went to its
    // fallback point 300 m away along the bearing.
    return (reportedDeg * k + offsetDeg).coerceIn(-90.0, 90.0)
}
