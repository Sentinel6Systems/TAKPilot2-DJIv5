package com.dji.sdk.sample.tak

import kotlin.math.roundToInt

/**
 * WHICH CONTROLLER POSITION MAY BECOME THE AIRCRAFT'S HOME POINT (design
 * decision: GPS, ±10 m, at most 10 s old).
 *
 * ⚠ THE HOME POINT IS WHERE RETURN TO HOME FLIES — and the signal-loss failsafe with it. The
 * old Reset Home Point took the newest fix from EITHER provider. The network provider answers
 * from Wi-Fi and cell towers, often ±100 m to ±800 m, and the controller listens to both, so a
 * coarse fix arriving just before the tap could move the home point hundreds of metres from
 * the pilot without a word. The confirm dialog showed only the coordinates, which nobody can
 * check by eye. So:
 *  - GPS only. A network fix is never a home point, whatever accuracy it claims.
 *  - ±[MAX_ACCURACY_M] or better, as the fix itself reports it.
 *  - At most [MAX_AGE_MS] old. OperatorLocation seeds from a cache that may be ten minutes
 *    old — fine for the pilot's TAK marker, not for this.
 *
 * Pure: no Android, no SDK, so the rule is pinned by HomePointPolicyTest.
 */
object HomePointPolicy {
    const val MAX_ACCURACY_M = 10.0
    const val MAX_AGE_MS = 10_000L

    /** How far the aircraft's read-back may be from what was sent and still count as set. */
    const val READ_BACK_TOLERANCE_M = 3.0

    /**
     * Null when the fix may be used, otherwise the refusal the pilot sees.
     *
     * @param isGps      the fix came from the GPS provider
     * @param accuracyM  the fix's own accuracy (68 %), or null when it reports none
     * @param ageMs      how old the fix is now
     */
    fun refusal(hasFix: Boolean, isGps: Boolean, accuracyM: Double?, ageMs: Long): String? = when {
        !hasFix || !isGps ->
            "Home point not changed. The controller has no GPS position."
        accuracyM == null || !accuracyM.isFinite() || accuracyM > MAX_ACCURACY_M ->
            "Home point not changed. The controller GPS position is " +
                "${accuracyText(accuracyM)}. It must be ±${MAX_ACCURACY_M.roundToInt()} m or better. " +
                "Go to open sky and try again."
        ageMs > MAX_AGE_MS ->
            "Home point not changed. The controller GPS position is ${ageMs / 1000} s old. " +
                "Wait for a new position."
        else -> null
    }

    /** The confirm dialog's text. [fromHomeM] null when the aircraft has no home point yet. */
    fun confirmText(lat: Double, lon: Double, accuracyM: Double, fromHomeM: Double?): String =
        "Set the home point to the controller position?\n" +
            "%.6f, %.6f (GPS, ±%d m)\n".format(lat, lon, accuracyM.roundToInt()) +
            (if (fromHomeM != null) "${fromHomeM.roundToInt()} m from the current home point.\n" else "") +
            "Return to Home flies the aircraft to this point."

    private fun accuracyText(accuracyM: Double?): String =
        if (accuracyM == null || !accuracyM.isFinite()) "of unknown accuracy"
        else "±${accuracyM.roundToInt()} m"
}
