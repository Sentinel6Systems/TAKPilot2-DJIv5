package com.dji.sdk.sample.tak

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Computes the ground point the camera is looking at (the "slant point" / sensor
 * point of interest) from the aircraft position, altitude, and camera orientation.
 *
 * Default (no [DtedIndex] coverage) assumes flat ground at the aircraft's takeoff altitude
 * (good over level terrain). When DTED coverage is available for the area, [compute] instead
 * walks the line of sight out to the first ground it meets — see its doc.
 */
object CameraSlantPoint {

    private const val EARTH_RADIUS_M = 6_371_000.0
    private const val DEG = Math.PI / 180.0
    private const val MAX_RANGE_M = 10_000.0
    // When altitude/geometry can't give a valid range, plant the point this far along the
    // camera bearing (matches DJI UAS tool's behavior, so a point shows even on the ground).
    private const val FALLBACK_RANGE_M = 300.0
    // THE WALK ALONG THE LINE OF SIGHT (see [compute]). Steps are short near the aircraft,
    // where a metre of range matters, and grow with distance: 10 m out to 500 m, 2 % of the
    // distance after that, 50 m at most. About 280 terrain reads to the 10 km limit; a terrain
    // read is an array read (DtedTile holds the tile in memory).
    private const val STEP_MIN_M = 10.0
    private const val STEP_FRACTION = 0.02
    private const val STEP_MAX_M = 50.0
    /** Halvings of the last step once the ground is found: 50 m / 2^8 is under 0.2 m. */
    private const val REFINE_STEPS = 8

    /**
     * @param elevationMeters terrain elevation at (lat, lon) as sampled from DTED during the
     *   iteration that produced this point, or NaN when there was no coverage to sample (the
     *   flat-ground path has no way to know the target's absolute elevation — it only ever
     *   knows height *relative* to the aircraft's own ground). Carries the same uncorrected
     *   MSL-vs-WGS84 geoid offset as everything else DTED-derived here; see the class note.
     *
     *   ⚠ NaN, NOT 0.0. The
     *   old 0.0 was sea level, and a pin dropped with it was later differenced against the
     *   aircraft's real MSL — 60 m of fictitious depth at a 60 m field, 17° low at 15° down.
     *   Silent, because 0.0 could not be told from "at sea level". The overlay now places an
     *   unknown pin on the terrain under it; the wire sends CoT's own "not known" value.
     */
    data class GroundPoint(
        val lat: Double,
        val lon: Double,
        val rangeMeters: Double,
        val elevationMeters: Double = Double.NaN,
    )

    /**
     * Where the camera is looking, projected onto the ground.
     *
     * WITHOUT TERRAIN ([elevationAt] null, or no coverage under the aircraft): DJI UAS tool's
     * method over level ground at the takeoff height. Ground range = height / tan(|pitch|),
     * held to [MAX_RANGE_M]; a camera near level or up has no solution and gets
     * [FALLBACK_RANGE_M] so a point still shows. See [computeFlat].
     *
     * WITH TERRAIN: the line of sight is WALKED out from the aircraft, and the answer is the
     * FIRST place it is at or below the ground. That is what the camera sees: the near side of
     * a hill, not the far side or the valley behind it.
     *
     * ⚠ THIS REPLACED A GUESS-AND-REPEAT SOLVE THAT GAVE WRONG ANSWERS AT SHALLOW ANGLES
     * (measured in flight). It took a range from height / tan(angle), read the terrain height
     * at that range, and repeated with the new height, four times. That settles only where the
     * ground rises less steeply than the camera looks down. At 1.3 degrees down that is a 2 %
     * slope. The ground toward the target rose 5 %, and the four rounds went 2591 m, 300 m,
     * 1832 m, 58 m: the look-point was sent at 58 m with the camera on a target at 724 m. On
     * the crosshair readout, on the SPI of every TAK client, and on a dropped marker. A steep
     * camera settled, which is why the fault was not seen before.
     *
     * The aircraft's height in the terrain's frame is [aircraftMslMeters] when the caller has
     * it. [aglMeters] is DJI's height above the TAKEOFF POINT, which is the height above the
     * ground under the aircraft only until it flies over different ground (field-caught:
     * 17 m lower ground put the point 68 m short at 370 m).
     *
     * Where the terrain data ends before the ground is found, the walk goes on over level
     * ground at the last height read. The earth's curve is not included: 8 m at 10 km.
     *
     * Known limitation: DTED heights are on a geoid (MSL) datum; see [GroundPoint].
     *
     * @param lat,lon     aircraft position (deg)
     * @param aglMeters   aircraft height above the takeoff point (m)
     * @param bearingDeg  true bearing the camera points along (deg, 0..360)
     * @param pitchDeg    gimbal pitch (deg). DJI reports level=0, looking down=negative.
     * @param elevationAt optional terrain elevation lookup (meters) at a given (lat, lon);
     *                    null/omitted keeps the level-ground behavior.
     * @param aircraftMslMeters the aircraft's height on the terrain's datum, when known.
     */
    fun compute(
        lat: Double, lon: Double, aglMeters: Double,
        bearingDeg: Double, pitchDeg: Double,
        elevationAt: ((Double, Double) -> Double?)? = null,
        aircraftMslMeters: Double? = null,
    ): GroundPoint {
        val flat = computeFlat(lat, lon, aglMeters, bearingDeg, pitchDeg)
        if (elevationAt == null) return flat
        val groundUnderAircraft = elevationAt(lat, lon) ?: return flat

        val aircraftElev = aircraftMslMeters ?: (groundUnderAircraft + aglMeters)
        val depression = -pitchDeg
        // NO LINE TO WALK: the camera is near level or up, the angle is not a real one, or the
        // aircraft is not above its own ground. The same fallback as level ground gives, with
        // the terrain height at that point when there is one.
        if (!(depression > 1.0 && depression <= 90.0) || !(aircraftElev > groundUnderAircraft)) {
            val fallback = computeFlat(
                lat, lon, aircraftElev - groundUnderAircraft, bearingDeg, pitchDeg)
            val e = elevationAt(fallback.lat, fallback.lon)
            return if (e != null) fallback.copy(elevationMeters = e) else fallback
        }

        val drop = tan(depression * DEG)   // metres down for each metre out
        var d = 0.0                        // the last distance where the line is above the ground
        var groundAtD = groundUnderAircraft
        while (d < MAX_RANGE_M) {
            val next = minOf(d + (d * STEP_FRACTION).coerceIn(STEP_MIN_M, STEP_MAX_M), MAX_RANGE_M)
            val at = project(lat, lon, bearingDeg, next)
            val ground = elevationAt(at.lat, at.lon)
            if (ground == null) {
                // The terrain data ends here. Level ground at the last height from here on.
                val more = (aircraftElev - d * drop - groundAtD) / drop
                return project(lat, lon, bearingDeg, (d + more).coerceIn(d, MAX_RANGE_M))
            }
            if (aircraftElev - next * drop <= ground) {
                // The ground is between d and next. Halve the step to find where.
                var above = d
                var below = next
                var groundBelow: Double = ground
                for (i in 0 until REFINE_STEPS) {
                    val mid = (above + below) / 2.0
                    val m = project(lat, lon, bearingDeg, mid)
                    val g = elevationAt(m.lat, m.lon) ?: break
                    if (aircraftElev - mid * drop <= g) { below = mid; groundBelow = g } else above = mid
                }
                return project(lat, lon, bearingDeg, below).copy(elevationMeters = groundBelow)
            }
            d = next
            groundAtD = ground
        }
        // No ground inside the limit. Far and imprecise, not invalid: held at the limit, as
        // computeFlat holds it.
        return project(lat, lon, bearingDeg, MAX_RANGE_M).copy(elevationMeters = groundAtD)
    }

    private fun computeFlat(
        lat: Double, lon: Double, aglMeters: Double,
        bearingDeg: Double, pitchDeg: Double,
    ): GroundPoint {
        val depression = -pitchDeg // angle below horizon
        // Geometry edge case: a gimbal cannot physically pitch past straight down
        // (depression > 90°), but corrupted/uninitialized SDK data isn't bound by physics —
        // and tan() is periodic, so e.g. depression=200° gives tan(20°), a perfectly ordinary-
        // looking POSITIVE, finite, in-range result for an angle that doesn't correspond to any
        // real camera orientation. Bounding depression to (1, 90] is what the doc above already
        // assumes ("looking down=negative", i.e. pitch in roughly [-90,0]); past that, this has
        // no physical geometry to solve and falls back like every other no-solution case.
        val horizontalRange: Double = if (aglMeters > 0.0 && depression > 1.0 && depression <= 90.0) {
            // tan gives the ground (horizontal) distance directly.
            val d = aglMeters / tan(depression * DEG)
            when {
                // A range past MAX_RANGE_M is CLAMPED, not thrown away. This used to
                // substitute FALLBACK_RANGE_M, so shallowing the gimbal one degree across the
                // threshold snapped the look-point from ~10 km to 300 m in a single tick — on
                // the crosshair readout, the SPI, and every TAK client's map. A far solution is
                // imprecise, not invalid; the fallback is for geometry that has no solution at
                // all. This also puts the function back in agreement with its own doc above and
                // with cornerRange(), which already clamps.
                !d.isFinite() -> FALLBACK_RANGE_M
                d > MAX_RANGE_M -> MAX_RANGE_M
                d < 0.0 -> FALLBACK_RANGE_M
                else -> d
            }
        } else {
            FALLBACK_RANGE_M
        }
        return project(lat, lon, bearingDeg, horizontalRange)
    }

    /** Move [distanceM] from (lat,lon) along [bearingDeg] (great-circle, deg result). */
    private fun project(lat: Double, lon: Double, bearingDeg: Double, distanceM: Double): GroundPoint {
        val angDist = distanceM / EARTH_RADIUS_M
        val br = bearingDeg * DEG
        val lat1 = lat * DEG
        val lon1 = lon * DEG

        val lat2 = asin(
            sin(lat1) * cos(angDist) + cos(lat1) * sin(angDist) * cos(br)
        )
        val lon2 = lon1 + atan2(
            sin(br) * sin(angDist) * cos(lat1),
            cos(angDist) - sin(lat1) * sin(lat2)
        )
        val outLon = ((lon2 / DEG + 540.0) % 360.0) - 180.0 // normalize to -180..180
        return GroundPoint(lat2 / DEG, outLon, distanceM)
    }

    /** Normalize any heading/bearing to 0..360. */
    fun norm360(deg: Double): Double = ((deg % 360.0) + 360.0) % 360.0

    /** Great-circle distance between two points (haversine), meters. */
    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = (lat2 - lat1) * DEG
        val dLon = (lon2 - lon1) * DEG
        val a = sin(dLat / 2).let { it * it } +
            cos(lat1 * DEG) * cos(lat2 * DEG) * sin(dLon / 2).let { it * it }
        // Geometry edge case: near-antipodal inputs can push `a` a hair past 1.0 on pure
        // floating-point rounding (the squared-sine terms sum to slightly >1), which sends a
        // negative value into sqrt() and NaN out the far end — a corrupted/stale GPS pair is
        // exactly the kind of input that can land here. Clamped into the only range the math
        // is actually valid for; a legitimate `a` never leaves [0,1] anyway, so this changes
        // nothing for every normal input, only the ones that were already NaN.
        val aClamped = a.coerceIn(0.0, 1.0)
        return EARTH_RADIUS_M * 2 * atan2(sqrt(aClamped), sqrt(1 - aClamped))
    }

    /** True (not magnetic) initial bearing from point 1 to point 2, degrees 0..360. */
    fun initialBearingDeg(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val phi1 = lat1 * DEG
        val phi2 = lat2 * DEG
        val dLon = (lon2 - lon1) * DEG
        val y = sin(dLon) * cos(phi2)
        val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLon)
        return norm360(atan2(y, x) / DEG)
    }

    /**
     * Project the camera's rectangular field of view onto the ground — the footprint
     * polygon that "fans out" and shrinks/grows with FOV (zoom).
     *
     * Each corner is a ray at (pitch ± vfov/2) elevation and (bearing ± hfov/2) azimuth.
     * Rays that don't hit the ground (corner above horizon, e.g. shallow look angle) are
     * clamped to [MAX_RANGE_M] so the polygon stays finite. Corner order is clockwise:
     * near-left, near-right, far-right, far-left.
     *
     * @param hfovDeg horizontal field of view (deg)
     * @param vfovDeg vertical field of view (deg)
     * @return list of 4 ground corners (may be empty if geometry degenerate)
     */
    fun footprint(
        lat: Double, lon: Double, aglMeters: Double,
        bearingDeg: Double, pitchDeg: Double,
        hfovDeg: Double, vfovDeg: Double,
    ): List<GroundPoint> {
        val halfH = hfovDeg / 2.0
        val halfV = vfovDeg / 2.0
        // pitch is negative looking down; "near" edge looks down less (pitch + halfV),
        // "far" edge looks down more (pitch - halfV).
        val corners = listOf(
            cornerRange(aglMeters, pitchDeg + halfV) to (bearingDeg - halfH), // near-left
            cornerRange(aglMeters, pitchDeg + halfV) to (bearingDeg + halfH), // near-right
            cornerRange(aglMeters, pitchDeg - halfV) to (bearingDeg + halfH), // far-right
            cornerRange(aglMeters, pitchDeg - halfV) to (bearingDeg - halfH), // far-left
        )
        return corners.map { (range, brg) -> project(lat, lon, norm360(brg), range) }
    }

    /** Horizontal ground range for one frustum corner ray, with sane fallbacks. */
    private fun cornerRange(aglMeters: Double, cornerPitchDeg: Double): Double {
        val depression = -cornerPitchDeg
        // Same bound as computeFlat, same reason: past 90° there is no physical camera
        // orientation this corresponds to, and tan()'s periodicity would otherwise hand back
        // a plausible-looking finite range for a nonsensical angle.
        if (aglMeters <= 0.0 || depression <= 1.0 || depression > 90.0) return FALLBACK_RANGE_M
        val d = aglMeters / tan(depression * DEG)
        return if (d.isFinite() && d in 0.0..MAX_RANGE_M) d else MAX_RANGE_M
    }
}
