package com.dji.sdk.sample.tak

/**
 * THE M30's C4 DIAL ZOOMS THE TELE. Pure, no SDK import: DialZoomTest pins it.
 *
 * MEASURED on the M30's controller, the first DJI RC Plus: C4 reports as
 * `KeyScrollWheel`, one small count per notch (1 to 3 per report, signed), and the firmware does
 * NOT zoom with it for an application other than DJI Pilot 2. The tele is continuous from 2X to
 * 200X (`ZoomRatiosRange{isContinuous=true, gears=[2, 5, 10, 20, 40, 80, 160, 200]}`). So the
 * application zooms the tele from the notch count.
 */
object DialZoom {

    /** Doublings of the zoom per notch. About 44 notches from 2X to 200X. NOT TUNED in flight. */
    const val DOUBLINGS_PER_NOTCH = 0.15

    /** The tele's new target after [notches] of C4, held inside the tele's own range. */
    fun nextTeleTarget(target: Double, notches: Int, min: Double, max: Double): Double =
        (target * Math.pow(2.0, notches * DOUBLINGS_PER_NOTCH)).coerceIn(min, max)
}
