package com.dji.sdk.sample.tak

import com.dji.sdk.sample.tak.aircraft.AircraftProfiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * One set of flight limits for each aircraft family. What must hold:
 *  - the upgrade changes nothing: a family with no value of its own has today's value;
 *  - a value changed for one family does not go to the other;
 *  - an aircraft that has not answered changes nothing.
 */
class FlightLimitsStoreTest {

    private val key = "limit_max_altitude_ft"

    @Test
    fun theFamilyOfEachProductType() {
        assertEquals("matrice4", AircraftProfiles.limitsFamily("DJI_MATRICE_4_SERIES"))
        assertEquals("matrice4", AircraftProfiles.limitsFamily("DJI_MATRICE_4D_SERIES"))
        assertEquals("m30", AircraftProfiles.limitsFamily("M30_SERIES"))
        assertEquals("other", AircraftProfiles.limitsFamily("SOME_NEW_AIRCRAFT"))
        assertNull(AircraftProfiles.limitsFamily(null))
        assertNull(AircraftProfiles.limitsFamily("UNKNOWN"))
        assertNull(AircraftProfiles.limitsFamily("UNRECOGNIZED"))
    }

    @Test
    fun beforeAnyAircraftAnswersThePlainKeyIsReadAndWritten() {
        val p = FakePrefs(mutableMapOf(key to "400"))
        assertEquals("", FlightLimitsStore.family(p))
        assertEquals(key, FlightLimitsStore.keyFor(p, key))
        assertEquals("400", FlightLimitsStore.read(p, key, "200"))
    }

    @Test
    fun aFamilyWithNoValueOfItsOwnHasTheValueFromBeforeFamilies() {
        val p = FakePrefs(mutableMapOf(key to "400"))
        assertTrue(FlightLimitsStore.note(p, "M30_SERIES"))
        assertEquals("400", FlightLimitsStore.read(p, key, "200"))
        assertTrue(FlightLimitsStore.note(p, "DJI_MATRICE_4D_SERIES"))
        assertEquals("400", FlightLimitsStore.read(p, key, "200"))
    }

    @Test
    fun aValueChangedForOneFamilyDoesNotGoToTheOther() {
        val p = FakePrefs(mutableMapOf(key to "400"))
        FlightLimitsStore.note(p, "M30_SERIES")
        p.edit().putString(FlightLimitsStore.keyFor(p, key), "250").apply()
        assertEquals("250", FlightLimitsStore.read(p, key, "200"))

        FlightLimitsStore.note(p, "DJI_MATRICE_4_SERIES")
        assertEquals("the Matrice 4 keeps the value it had", "400", FlightLimitsStore.read(p, key, "200"))

        FlightLimitsStore.note(p, "M30_SERIES")
        assertEquals("250", FlightLimitsStore.read(p, key, "200"))
    }

    @Test
    fun anEmptyLimitOfAFamilyStaysEmpty() {
        // Empty means "leave what the aircraft holds". It must not fall back to the old value.
        val p = FakePrefs(mutableMapOf(key to "400"))
        FlightLimitsStore.note(p, "M30_SERIES")
        p.edit().putString(FlightLimitsStore.keyFor(p, key), "").apply()
        assertEquals("", FlightLimitsStore.read(p, key, "200"))
    }

    @Test
    fun anAircraftThatHasNotAnsweredChangesNothing() {
        val p = FakePrefs()
        FlightLimitsStore.note(p, "M30_SERIES")
        assertFalse(FlightLimitsStore.note(p, null))
        assertFalse(FlightLimitsStore.note(p, "UNRECOGNIZED"))
        assertFalse("the same family again is no change", FlightLimitsStore.note(p, "M30_SERIES"))
        assertEquals("m30", FlightLimitsStore.family(p))
    }
}
