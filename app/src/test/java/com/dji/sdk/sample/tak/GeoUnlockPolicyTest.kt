package com.dji.sdk.sample.tak

import org.junit.Assert.assertEquals
import org.junit.Test

class GeoUnlockPolicyTest {
    private val now = 1_800_000_000_000L          // 2027-01-15
    private val end2030 = 1_924_991_999_000L      // 2030-12-31 (UTC)

    @Test
    fun notReadIsUnknown() {
        val s = GeoUnlockPolicy.summarize(null, now)
        assertEquals(GeoUnlockState.UNREAD, s.state)
        assertEquals("GEO UNLOCK: —", s.text)
    }

    @Test
    fun noCertificateSaysNone() {
        assertEquals(GeoUnlockState.NONE, GeoUnlockPolicy.summarize(emptyList(), now).state)
    }

    @Test
    fun anEnabledCountryCertificateInDateIsOnWithItsEndDate() {
        val s = GeoUnlockPolicy.summarize(listOf(UnlockCert("COUNTRY_UNLOCK", true, true, end2030)), now)
        assertEquals(GeoUnlockState.ON, s.state)
        assertEquals("GEO UNLOCK: COUNTRY ON TO 2030-12-31", s.text)
    }

    @Test
    fun theCountryCertificateIsNamedFirstAndTheRestCounted() {
        val s = GeoUnlockPolicy.summarize(listOf(
            UnlockCert("GEO_UNLOCK", true, true, end2030 + 86_400_000L),
            UnlockCert("COUNTRY_UNLOCK", true, true, end2030)), now)
        assertEquals("GEO UNLOCK: COUNTRY ON TO 2030-12-31 +1", s.text)
    }

    @Test
    fun aCertificateSwitchedOffIsOff() {
        val s = GeoUnlockPolicy.summarize(listOf(UnlockCert("COUNTRY_UNLOCK", false, true, end2030)), now)
        assertEquals(GeoUnlockState.OFF, s.state)
        assertEquals("GEO UNLOCK: OFF (1 ON AIRCRAFT)", s.text)
    }

    @Test
    fun aCertificatePastItsEndIsExpiredEvenIfEnabled() {
        val s = GeoUnlockPolicy.summarize(listOf(UnlockCert("COUNTRY_UNLOCK", true, true, now - 1)), now)
        assertEquals(GeoUnlockState.EXPIRED, s.state)
    }

    @Test
    fun theSdksInvalidFlagCountsAsExpired() {
        val s = GeoUnlockPolicy.summarize(listOf(UnlockCert("COUNTRY_UNLOCK", true, false, end2030)), now)
        assertEquals(GeoUnlockState.EXPIRED, s.state)
    }
}
