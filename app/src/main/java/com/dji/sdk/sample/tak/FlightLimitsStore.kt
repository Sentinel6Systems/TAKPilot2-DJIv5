package com.dji.sdk.sample.tak

import android.content.SharedPreferences
import com.dji.sdk.sample.tak.aircraft.AircraftProfiles
import com.taklite.util.AppLog

/**
 * WHERE THE FLIGHT LIMITS ARE KEPT: ONE SET FOR EACH AIRCRAFT FAMILY (design decision).
 *
 * Before this there was one set for the controller. A value typed for one aircraft type went
 * to the next aircraft type that connected, with nothing on the screen to say so.
 *
 * ## What is kept for each family
 *
 * Max altitude, max distance, return-home altitude, the signal-lost choice, and the two
 * battery levels. NOT the stick mode: that is a setting of the controller, not of the aircraft.
 *
 * ## The family in use
 *
 * It is the family of the LAST AIRCRAFT THAT ANSWERED, kept in the preferences ([family]).
 * With no aircraft connected, Pre-Flight shows and changes that family's set: it is the
 * aircraft this controller flew last, and nearly always the one it flies next.
 *
 * ⚠ NOT [com.dji.sdk.sample.tak.aircraft.ActiveAircraft]: that starts each process as the
 * Matrice 4 until an aircraft answers. On the controller of a different aircraft, Pre-Flight
 * would then show the Matrice 4 set and send a different set when the aircraft connected.
 *
 * ## The upgrade changes nothing
 *
 * A family that has no value of its own reads the value from before families (the plain
 * key). So each family starts with the limits the controller has today, and gets its own
 * value only when the pilot changes one. No aircraft receives a default it did not have.
 * (Giving today's values to the Matrice 4 series only was considered and rejected: it would
 * have given the M30's controller the built-in defaults in place of its own limits.)
 *
 * No SDK import, so `FlightLimitsStoreTest` holds these rules.
 */
internal object FlightLimitsStore {

    private const val TAG = "TP2Limits"

    /** The family of the last aircraft that answered. Empty before any did. */
    const val KEY_FAMILY = "limit_aircraft_family"

    fun family(prefs: SharedPreferences): String = prefs.getString(KEY_FAMILY, "") ?: ""

    /**
     * Takes note of what the aircraft says it is.
     *
     * @param productType the name of the SDK's product type; null or a "no answer" value
     *   changes nothing.
     * @return true when the family in use changed. The screen must then load its fields again.
     */
    fun note(prefs: SharedPreferences, productType: String?): Boolean {
        val now = AircraftProfiles.limitsFamily(productType) ?: return false
        if (now == family(prefs)) return false
        prefs.edit().putString(KEY_FAMILY, now).apply()
        runCatching { AppLog.i(TAG, "flight limits are now those of the '$now' family") }
        return true
    }

    /** The key a value is WRITTEN to: the family's own key, or the plain key before any family. */
    fun keyFor(prefs: SharedPreferences, key: String): String =
        family(prefs).let { if (it.isEmpty()) key else "$key@$it" }

    /**
     * Reads a value: the family's own, else the one from before families, else [default].
     *
     * ⚠ `contains`, NOT "is it empty". An EMPTY limit is a real value: it means "leave what the
     * aircraft holds". A family whose pilot emptied a field must not get the old value back.
     */
    fun read(prefs: SharedPreferences, key: String, default: String): String {
        val own = keyFor(prefs, key)
        return when {
            prefs.contains(own) -> prefs.getString(own, default) ?: default
            else -> prefs.getString(key, default) ?: default
        }
    }

    /** The words for a family on the screen. Empty for "no aircraft has answered yet". */
    fun familyName(family: String): String = when (family) {
        "matrice4" -> "Matrice 4 series"
        "m30" -> "M30 series"
        "other" -> "an aircraft type that this app does not know"
        else -> ""
    }
}
