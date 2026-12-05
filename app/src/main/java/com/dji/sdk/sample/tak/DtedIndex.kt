package com.dji.sdk.sample.tak

import android.content.Context
import com.taklite.util.AppLog

/**
 * In-memory index of parsed DTED tile headers (not full elevation grids — see [DtedTile]'s
 * direct-seek lookup) for whatever's currently in [DtedStore]. Rebuilt lazily on first use;
 * [DtedStore.import] and [DtedStore.delete] call [invalidate] so the next lookup picks up
 * the change.
 */
object DtedIndex {
    private const val TAG = "DtedIndex"
    @Volatile private var tiles: List<DtedTile>? = null

    @Synchronized
    fun invalidate() {
        tiles = null
    }

    @Synchronized
    private fun ensureLoaded(context: Context): List<DtedTile> {
        tiles?.let { return it }
        val files = DtedStore.listFiles(context)
        // FINEST TILE FIRST. elevationAt() returns the first tile that covers the point, and
        // DtedStore.listFiles() hands them back sorted by FILENAME — so for a cell imported at
        // several levels ("w101_n45.dt0", "w101_n45.dt2") the .dt0 sorted first and won every
        // lookup. The DTED2 the pilot imported was parsed, indexed, and never read.
        //
        // That is not a rounding detail. DTED0 is ~900m posts against DTED2's ~30m, and marker
        // placement divides terrain error by tan(look angle): at 21° down, 1m of terrain error
        // becomes 2.6m of horizontal miss (at 54° only 0.7m). Measured in flight — drops at
        // 54° landed within a metre while drops at 21° were ~10ft out.
        val loaded = files.mapNotNull { DtedTile.open(it) }.sortedBy { it.postSpacingDeg }
        AppLog.i(TAG, "loaded ${loaded.size}/${files.size} DTED tile(s); " +
            "finest post spacing ${loaded.firstOrNull()?.postSpacingDeg ?: 0.0}°")
        tiles = loaded
        return loaded
    }

    /** Elevation (meters, DTED's native vertical datum) at (lat, lon), or null if no
     *  uploaded tile covers the point. */
    fun elevationAt(context: Context, lat: Double, lon: Double): Double? {
        // Lock-free once loaded: [tiles] is volatile, and this runs a few hundred times per
        // look-point walk and once per AR target per frame. Only a cold index takes the lock.
        for (t in tiles ?: ensureLoaded(context)) {
            val e = t.elevationAt(lat, lon)
            if (e != null) return e
        }
        return null
    }

    /**
     * True when a usable tile holds (lat, lon), even where [elevationAt] answers null there.
     * That null then means a VOID in the data (DTED marks posts it has no height for, and one
     * void post of the four around a point voids the point), not the end of the data.
     *
     * ⚠ NO CONTEXT, ON PURPOSE: this reads only the index that is ALREADY loaded, and answers
     * false while it is not. [CameraSlantPoint.compute] takes it as a default argument, and it
     * always asks [elevationAt] under the aircraft first, which loads the index. So the walk
     * sees the real coverage, and a JVM test (no index ever loaded) sees none — the behaviour
     * the tests had before this existed.
     *
     * A tile whose decode failed is not counted ([DtedTile.usable]): every height in it is
     * null, and walking through a whole broken cell as a void would put the point far out.
     */
    fun covers(lat: Double, lon: Double): Boolean =
        tiles?.any { it.usable && it.contains(lat, lon) } ?: false
}
