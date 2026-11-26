package com.dji.sdk.sample.takpilot2

import android.content.Context
import android.util.AttributeSet
import android.widget.ScrollView

/**
 * A ScrollView that never grows past [maxHeightPx] and scrolls inside that height instead.
 *
 * Made for the Markers list (dialog_markers.xml). With a dozen markers the dialog
 * grew to the whole screen, and the platform AlertDialog then squeezed its own button row to
 * make room: Clear All and Close were cut off at the bottom. Capping the list keeps the dialog
 * short enough for every button to show in full. 0 means no cap.
 */
class MaxHeightScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : ScrollView(context, attrs) {

    var maxHeightPx: Int = 0
        set(value) {
            field = value
            requestLayout()
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        var spec = heightMeasureSpec
        if (maxHeightPx > 0) {
            val size = MeasureSpec.getSize(heightMeasureSpec)
            val cap = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) maxHeightPx
                else minOf(size, maxHeightPx)
            spec = MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST)
        }
        super.onMeasure(widthMeasureSpec, spec)
    }
}
