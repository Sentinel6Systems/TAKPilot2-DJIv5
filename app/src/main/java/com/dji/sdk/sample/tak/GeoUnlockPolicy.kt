package com.dji.sdk.sample.tak

/**
 * WHAT THE "GEO UNLOCK" LINE ON THE ENTER FLIGHT CARD SAYS, from the unlock certificates the
 * aircraft holds. Pure, no SDK import: GeoUnlockPolicyTest pins it. [GeoUnlock] reads the
 * certificates and feeds them here.
 *
 * Why the line exists: an M30 can report "Aircraft in GEO Zone. Unable to take off" where
 * another aircraft flies, while its DJI account holds many country unlock certificates.
 * Whether one of them is on THIS aircraft, switched on and in date, is a pre-flight question
 * that no screen answered.
 */
data class UnlockCert(
    /** The SDK's licence type name, e.g. COUNTRY_UNLOCK. */
    val type: String,
    val enabled: Boolean,
    /** The SDK's own validity flag. */
    val valid: Boolean,
    /** End of the validity window, epoch ms; 0 when the aircraft gives none. */
    val endMs: Long,
)

enum class GeoUnlockState { UNREAD, NONE, OFF, EXPIRED, ON }

data class GeoUnlockSummary(val state: GeoUnlockState, val text: String)

object GeoUnlockPolicy {

    /**
     * @param certs the certificates on the aircraft, null when they have not been read.
     * @param nowMs the time now, so a certificate past its end counts as expired.
     */
    fun summarize(certs: List<UnlockCert>?, nowMs: Long): GeoUnlockSummary {
        if (certs == null) return GeoUnlockSummary(GeoUnlockState.UNREAD, "GEO UNLOCK: —")
        if (certs.isEmpty()) return GeoUnlockSummary(GeoUnlockState.NONE, "GEO UNLOCK: NONE")
        fun inDate(c: UnlockCert) = c.valid && (c.endMs == 0L || c.endMs > nowMs)
        val live = certs.filter { it.enabled && inDate(it) }
        if (live.isNotEmpty()) {
            // The certificate that reaches furthest is the one the pilot can plan around; a
            // country certificate is named first because it covers the most.
            val best = live.sortedWith(compareByDescending<UnlockCert> { it.type == "COUNTRY_UNLOCK" }
                .thenByDescending { if (it.endMs == 0L) Long.MAX_VALUE else it.endMs }).first()
            val more = if (live.size > 1) " +${live.size - 1}" else ""
            return GeoUnlockSummary(GeoUnlockState.ON,
                "GEO UNLOCK: ${label(best.type)} ON${until(best.endMs)}$more")
        }
        // Present but not usable: say which, because the fix differs — switch it on in DJI
        // Pilot 2, or ask DJI for a new one.
        return if (certs.any { inDate(it) })
            GeoUnlockSummary(GeoUnlockState.OFF, "GEO UNLOCK: OFF (${certs.size} ON AIRCRAFT)")
        else
            GeoUnlockSummary(GeoUnlockState.EXPIRED, "GEO UNLOCK: EXPIRED")
    }

    private fun label(type: String): String = when (type) {
        "COUNTRY_UNLOCK" -> "COUNTRY"
        "GEO_UNLOCK" -> "ZONE"
        "CIRCLE_UNLOCK_AREA", "PENTAGON_UNLOCK_AREA" -> "AREA"
        else -> type.replace('_', ' ')
    }

    private fun until(endMs: Long): String {
        if (endMs == 0L) return ""
        val f = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        f.timeZone = java.util.TimeZone.getTimeZone("UTC")
        return " TO " + f.format(java.util.Date(endMs))
    }
}
