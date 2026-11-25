package com.dji.sdk.sample.tak.aircraft

import com.dji.sdk.sample.tak.TakBridgeHolder
import com.dji.sdk.sample.tak.hFovFromDiagonal
import com.taklite.client.tak.CotBuilder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Pins which aircraft gets which profile, and that the Matrice 4 profile holds exactly the
 * values the code carried before profiles existed. If a Matrice 4 row here has to change,
 * the Matrice 4's behaviour is changing: that is a decision, not a refactor.
 */
class AircraftProfilesTest {

    @Before
    @After
    fun reset() {
        ActiveAircraft.resetForTest()
        // The shape in use before the first video frame; another test may have moved it.
        TakBridgeHolder.setVideoAspect(16.0 / 9.0)
    }

    // ---------------------------------------------------------------- the Matrice 4, pinned

    @Test
    fun theMatrice4ProfileHoldsTheValuesTheCodeUsedToCarry() {
        val p = Matrice4Profile.PROFILE
        assertEquals("M4TD", p.cotSensorModel)
        assertTrue(p.hasThermal)
        assertEquals(24.0, p.wideF35Mm, 0.0)
        assertEquals(44.6, p.thermalFallbackDfovDeg, 0.0)
        assertEquals(VisibleScheme.ZOOM_STREAM_ONLY, p.visibleScheme)
        assertEquals(1, p.batteryCount)
        assertTrue(p.hasVisionAssist)
        assertEquals(2000.0, p.maxF35Mm, 0.0)
    }

    @Test
    fun beforeAnyAircraftAnswersTheMatrice4ProfileIsInUse() {
        assertSame(Matrice4Profile.PROFILE, ActiveAircraft.profile)
        assertEquals(AircraftProfiles.Match.NOT_ANSWERED, ActiveAircraft.match)
        assertTrue("model=\"M4TD\"" in droneXml())
        // 44.6 deg diagonal under the 16:9 shape in use before the first frame.
        assertEquals(hFovFromDiagonal(44.6, 16.0 / 9.0), TakBridgeHolder.irHFov, 1e-9)
    }

    @Test
    fun bothMatrice4ProductTypesGetTheMatrice4Profile() {
        for (type in listOf("DJI_MATRICE_4_SERIES", "DJI_MATRICE_4D_SERIES")) {
            for (camera in listOf(null, "M4T", "M4TD", "M4E", "M4D")) {
                val c = AircraftProfiles.choose(type, camera)
                assertSame("$type/$camera", Matrice4Profile.PROFILE, c.profile)
                assertEquals(AircraftProfiles.Match.KNOWN, c.match)
            }
        }
    }

    @Test
    fun aMatrice4ConnectingChangesNothing() {
        var told = 0
        ActiveAircraft.onChanged = { told++ }
        try {
            ActiveAircraft.adopt("DJI_MATRICE_4D_SERIES", null)
            ActiveAircraft.adopt("DJI_MATRICE_4D_SERIES", "M4TD")
        } finally {
            ActiveAircraft.onChanged = null
        }
        assertSame(Matrice4Profile.PROFILE, ActiveAircraft.profile)
        assertEquals(AircraftProfiles.Match.KNOWN, ActiveAircraft.match)
        assertEquals("the profile itself never changed, so one notice for KNOWN only", 1, told)
        assertTrue("model=\"M4TD\"" in droneXml())
    }

    // -------------------------------------------------------------------------- the M30

    @Test
    fun theM30SeriesIsToldApartByItsCamera() {
        assertSame(M30Profile.M30T, AircraftProfiles.choose("M30_SERIES", "M30T").profile)
        assertSame(M30Profile.M30, AircraftProfiles.choose("M30_SERIES", "M30").profile)
        // The camera answers late. Until it does, the thermal button stays.
        assertSame(M30Profile.M30T, AircraftProfiles.choose("M30_SERIES", null).profile)
    }

    @Test
    fun theM30HasTwoBatteries() {
        assertEquals(2, M30Profile.M30T.batteryCount)
        assertEquals(2, M30Profile.M30.batteryCount)
        assertEquals(1, AircraftProfiles.UNKNOWN.batteryCount)
    }

    // The tele reports ratio x 24 mm: 4800 mm at 200X. The Matrice 4's 2000 mm limit refused
    // every answer above about 83X (measured in flight).
    @Test
    fun theM30sFocalLengthLimitHoldsItsWholeZoomRange() {
        assertTrue(M30Profile.M30T.maxF35Mm >= 200 * M30Profile.M30T.wideF35Mm)
        assertEquals(M30Profile.M30T.maxF35Mm, M30Profile.M30.maxF35Mm, 0.0)
    }

    @Test
    fun theM30HasNoVisionAssistCornerView() {
        assertFalse(M30Profile.M30T.hasVisionAssist)
        assertFalse(M30Profile.M30.hasVisionAssist)
    }

    @Test
    fun theTwoM30ProfilesDifferOnlyInTheThermalLensAndTheName() {
        assertTrue(M30Profile.M30T.hasThermal)
        assertFalse(M30Profile.M30.hasThermal)
        assertEquals(
            M30Profile.M30T,
            M30Profile.M30.copy(id = "m30t", cotSensorModel = "M30T", hasThermal = true))
    }

    @Test
    fun anM30tConnectingPutsItsOwnValuesInUse() {
        ActiveAircraft.adopt("M30_SERIES", null)
        ActiveAircraft.adopt("M30_SERIES", "M30T")
        assertSame(M30Profile.M30T, ActiveAircraft.profile)
        val xml = droneXml()
        assertTrue("model=\"M30T\"" in xml)
        assertFalse("M4TD" in xml)
        // 59 deg: the figure measured in flight (the spec sheet says 61).
        assertEquals(hFovFromDiagonal(59.0, 16.0 / 9.0), TakBridgeHolder.irHFov, 1e-9)
    }

    @Test
    fun aPlainM30LosesTheThermalButtonOnceItsCameraAnswers() {
        ActiveAircraft.adopt("M30_SERIES", null)
        assertTrue(ActiveAircraft.profile.hasThermal)
        ActiveAircraft.adopt("M30_SERIES", "M30")
        assertFalse(ActiveAircraft.profile.hasThermal)
        assertTrue("model=\"M30\"" in droneXml())
    }

    // --------------------------------------------------------------- unknown and no answer

    @Test
    fun anAircraftWithNoProfileIsUnknownAndSaysSoOnTheWire() {
        val c = AircraftProfiles.choose("MAVIC_MINI_2", null)
        assertEquals(AircraftProfiles.Match.UNKNOWN, c.match)
        assertEquals("UNKNOWN", c.profile.cotSensorModel)
        // Everything else is the Matrice 4's: the only values proven in flight.
        assertEquals(
            Matrice4Profile.PROFILE,
            c.profile.copy(id = "matrice4", cotSensorModel = "M4TD"))

        ActiveAircraft.adopt("MAVIC_MINI_2", null)
        val xml = droneXml()
        assertTrue("model=\"UNKNOWN\"" in xml)
        assertFalse("an unknown aircraft must not claim to be a Matrice", "M4TD" in xml)
    }

    @Test
    fun theSdksNoAnswerValuesAreNotAnUnknownAircraft() {
        for (type in listOf(null, "UNKNOWN", "UNRECOGNIZED")) {
            assertEquals(AircraftProfiles.Match.NOT_ANSWERED,
                AircraftProfiles.choose(type, null).match)
        }
    }

    @Test
    fun noAnswerKeepsTheProfileInUse() {
        // A link that drops and returns in flight must not swap the aircraft's facts.
        ActiveAircraft.adopt("M30_SERIES", "M30T")
        ActiveAircraft.adopt(null, null)
        ActiveAircraft.adopt("UNKNOWN", null)
        assertSame(M30Profile.M30T, ActiveAircraft.profile)
        assertEquals(AircraftProfiles.Match.KNOWN, ActiveAircraft.match)
    }

    @Test
    fun aBlankSensorModelIsRefused() {
        CotBuilder.setSensorModel("  ")
        CotBuilder.setSensorModel(null)
        assertTrue("model=\"M4TD\"" in droneXml())
    }

    @Test
    fun everyProfileHasItsOwnIdAndPlausibleLensValues() {
        val all = listOf(Matrice4Profile.PROFILE, M30Profile.M30T, M30Profile.M30,
            AircraftProfiles.UNKNOWN)
        assertEquals(all.size, all.map { it.id }.toSet().size)
        for (p in all) {
            assertTrue(p.id, p.cotSensorModel.isNotBlank())
            assertTrue(p.id, p.wideF35Mm in 10.0..50.0)
            assertTrue(p.id, p.thermalFallbackDfovDeg in 10.0..120.0)
        }
    }

    private fun droneXml(): String = CotBuilder.buildDronePLI(
        "UID-DRONE", "UAS-BRAVO",
        45.2, -100.8, 100.0, 250.0, 7.5, 66,
        null, "UID-DRONE-SPI",
        65.8, 39.9, 250.0, -10.0, 300.0, 0.0,
        0.0, -10.0, 250.0,
        true, 300,
        7100, 4686, 15.9,
        "UID-PILOT")
}
