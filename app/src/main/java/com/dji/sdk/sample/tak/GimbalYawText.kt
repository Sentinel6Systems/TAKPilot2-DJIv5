package com.dji.sdk.sample.tak

/**
 * THE HUD'S GIMBAL PAN LINE, under the gimbal pitch line.
 * Pure, no SDK import: GimbalYawTextTest pins it.
 *
 * The angle is the gimbal's yaw RELATIVE TO THE AIRCRAFT'S NOSE (`KeyYawRelativeToAircraftHeading`),
 * because the question a pilot asks is "is the camera looking where the aircraft points?" —
 * the true bearing is already on the crosshair. A word instead of a sign, as the pitch line
 * does: "-15" reads as a number, "15° LEFT" reads as a direction. Positive is to the right
 * (clockwise from above), DJI's convention for yaw.
 */
object GimbalYawText {

    /** Within this many degrees of the nose the camera counts as straight ahead. */
    const val AHEAD_DEG = 1.0

    fun label(relYawDeg: Double?): String = when {
        relYawDeg == null || !relYawDeg.isFinite() -> "PAN —"
        else -> {
            val d = ((relYawDeg % 360.0) + 540.0) % 360.0 - 180.0   // -180..180
            when {
                d >= AHEAD_DEG -> "PAN %.0f° RIGHT".format(java.util.Locale.US, d)
                d <= -AHEAD_DEG -> "PAN %.0f° LEFT".format(java.util.Locale.US, -d)
                else -> "PAN AHEAD"
            }
        }
    }
}
