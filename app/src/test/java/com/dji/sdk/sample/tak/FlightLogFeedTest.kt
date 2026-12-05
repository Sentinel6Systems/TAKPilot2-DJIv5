package com.dji.sdk.sample.tak

import com.taklite.flightlog.FlightLogCsv
import com.taklite.flightlog.FlightLogDroneType
import com.taklite.flightlog.FlightLogSession
import com.taklite.flightlog.FlightLogSink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The flight log values of this application: the units, the signs and the battery
 * rules that [FlightLogFeed] applies to the bridge's values.
 */
class FlightLogFeedTest {

    private fun battery(
        connected: Boolean? = true, pct: Int? = 80, serial: String? = "<SERIAL>-B1",
    ) = FlightLogFeed.RawBattery(
        connected = connected, pct = pct, currentMa = -9000, remainMah = 4700, voltageMv = 25100,
        tempC = 30.5, cellsMv = listOf(4180, 4181, 4182, 4183, 4184, 4185),
        serial = serial, fullMah = 5880, discharges = 7,
    )

    private fun raw(
        lat: Double? = 45.2, lon: Double? = -100.9,
        motorsOn: Boolean? = true, isFlying: Boolean? = true,
        battery1: FlightLogFeed.RawBattery? = battery(),
        battery2: FlightLogFeed.RawBattery? = null,
        gimbalPitchScale: Double = 1.0,
        productType: String? = "DJI_MATRICE_4D_SERIES",
        cameraType: String? = "M4TD",
        photoCount: Long? = 0,
        ultrasonicDm: Int? = 29, sonarCeilingM: Double? = null,
        frequencyPoint: Int? = 5808,
        ultrasonicAtRelAltM: Double? = null,
    ) = FlightLogFeed.Raw(
        lat = lat, lon = lon, relAltM = 30.0, takeoffAltMslM = 600.0,
        velX = 3.0, velY = -4.0, velZ = -1.0,
        headingDeg = -90.0, pitchDeg = -3.0, rollDeg = 1.5,
        satellites = 20, gpsLevel = 5,
        homeSet = true, homeLat = 45.19, homeLon = -100.89,
        gimbalPitchDeg = -45.0, gimbalRollDeg = 0.1, gimbalYawDeg = -92.0,
        gimbalPitchScale = gimbalPitchScale,
        isFlying = isFlying, motorsOn = motorsOn,
        flightModeName = "GPS_NORMAL", flightModeValue = 6,
        photoCount = photoCount, recording = false,
        battery1 = battery1, battery2 = battery2,
        downlinkPct = 95, uplinkPct = 90, channelNumber = 13, frequencyPoint = frequencyPoint,
        ultrasonicDm = ultrasonicDm, sonarCeilingM = sonarCeilingM,
        ultrasonicAtRelAltM = ultrasonicAtRelAltM,
        warnings = listOf("STRONG WIND"),
        aircraftSerial = "<SERIAL>", productType = productType, cameraType = cameraType,
    )

    @Test
    fun theVelocityIsNorthEastDownAndTheSpeedIsHorizontal() {
        val f = FlightLogFeed.frame(raw())
        assertEquals(3.0, f.velocityNorthMs!!, 1e-9)
        assertEquals(-4.0, f.velocityEastMs!!, 1e-9)
        assertEquals(-1.0, f.velocityDownMs!!, 1e-9)
        assertEquals(5.0, f.speedMs!!, 1e-9)
    }

    @Test
    fun theHeightsAreAboveTakeoffAboveSeaLevelAndFromTheDownwardSensor() {
        val f = FlightLogFeed.frame(raw())
        assertEquals(30.0, f.altitudeM!!, 1e-9)
        // DJI's own formula: the takeoff point above sea level plus the height above it.
        assertEquals(630.0, f.altitudeMslM!!, 1e-9)
        // Decimetres.
        assertEquals(2.9, f.sonarAltitudeM!!, 1e-9)
    }

    @Test
    fun theAnglesAreFromZeroToThreeSixtyAndThePitchTakesTheAircraftScale() {
        val f = FlightLogFeed.frame(raw(gimbalPitchScale = 1.027))
        assertEquals(270.0, f.yawDeg!!, 1e-9)
        assertEquals(268.0, f.gimbalYawDeg!!, 1e-9)
        assertEquals(-45.0 * 1.027, f.gimbalPitchDeg!!, 1e-9)
        assertEquals(-45.0, FlightLogFeed.frame(raw()).gimbalPitchDeg!!, 1e-9)
    }

    @Test
    fun withNoFixThePositionIsEmptyAndNotZero() {
        for ((la, lo) in listOf<Pair<Double?, Double?>>(null to null, 0.0 to 0.0, Double.NaN to 1.0)) {
            val f = FlightLogFeed.frame(raw(lat = la, lon = lo))
            assertNull(f.latitude)
            assertNull(f.longitude)
        }
    }

    @Test
    fun theMotorAndFlyingStatesAreTheAircraftsAndNullWhenNotAnswered() {
        val ground = FlightLogFeed.frame(raw(motorsOn = true, isFlying = false))
        assertEquals(true, ground.isMotorsOn)
        assertEquals(false, ground.isFlying)
        val none = FlightLogFeed.frame(raw(motorsOn = null, isFlying = null))
        assertNull(none.isMotorsOn)
        assertNull(none.isFlying)
        assertEquals(6, ground.flyState)
        assertEquals("GPS_NORMAL", ground.flightMode)
    }

    @Test
    fun oneBatteryFillsSetOne() {
        val f = FlightLogFeed.frame(raw())
        assertEquals(80, f.battery1!!.percent)
        assertEquals(-9000, f.battery1!!.currentMa)
        assertEquals(4700, f.battery1!!.remainingMah)
        assertEquals(25100, f.battery1!!.voltageMv)
        assertEquals(6, f.battery1!!.cellsMv!!.size)
        assertNull(f.battery2)
        val h = FlightLogFeed.header(raw(), "2.7.0")
        assertEquals("<SERIAL>-B1", h.battery1!!.serialNumber)
        assertEquals(5880, h.battery1!!.fullCapacityMah)
        assertEquals(7, h.battery1!!.dischargeCount)
        assertNull(h.battery2)
    }

    @Test
    fun twoBatteriesFillBothSetsAndAPulledBatteryHasNoData() {
        val two = raw(battery2 = battery(pct = 78, serial = "<SERIAL>-B2"))
        val f = FlightLogFeed.frame(two)
        assertEquals(80, f.battery1!!.percent)
        assertEquals(78, f.battery2!!.percent)
        assertEquals("<SERIAL>-B2", FlightLogFeed.header(two, "2.7.0").battery2!!.serialNumber)
        // A pulled battery keeps its last percent in the SDK. Its connection says it is gone.
        val pulled = raw(battery1 = battery(connected = false), battery2 = battery(pct = 78))
        assertNull(FlightLogFeed.frame(pulled).battery1)
        assertNull(FlightLogFeed.header(pulled, "2.7.0").battery1)
        assertEquals(78, FlightLogFeed.frame(pulled).battery2!!.percent)
        // Before the first answer there is no battery data, not a battery at 0 %.
        assertNull(FlightLogFeed.frame(raw(battery1 = battery(pct = null))).battery1)
    }

    @Test
    fun theDownwardSensorAtItsLargestValueIsNotAHeight() {
        // 78 dm with a ceiling of 7.8 m: out of range, an empty cell.
        assertNull(FlightLogFeed.frame(raw(ultrasonicDm = 78, sonarCeilingM = 7.8)).sonarAltitudeM)
        assertEquals(6.1, FlightLogFeed.frame(raw(ultrasonicDm = 61, sonarCeilingM = 7.8)).sonarAltitudeM!!, 1e-9)
        // No ceiling measured for the aircraft: the value as it comes.
        assertEquals(7.8, FlightLogFeed.frame(raw(ultrasonicDm = 78, sonarCeilingM = null)).sonarAltitudeM!!, 1e-9)
    }

    @Test
    fun aSensorValueThatTheAircraftClimbedAwayFromIsOld() {
        // raw() is at 30 m above takeoff. The last report was 0.9 m at 0.6 m: old, empty.
        assertNull(FlightLogFeed.frame(raw(ultrasonicDm = 9, ultrasonicAtRelAltM = 0.6)).sonarAltitudeM)
        // A hover: no new report, the same height. The value is good.
        assertEquals(2.9, FlightLogFeed.frame(raw(ultrasonicAtRelAltM = 29.2)).sonarAltitudeM!!, 1e-9)
        // The height at the report is not known: the value as it comes.
        assertEquals(2.9, FlightLogFeed.frame(raw()).sonarAltitudeM!!, 1e-9)
    }

    @Test
    fun theProfileDecidesTheSecondBatteryAndAnUnknownAircraftSaysItItself() {
        // With a profile: its count, whatever the second position answers.
        assertTrue(FlightLogFeed.hasSecondBattery(2, profileKnown = true, secondConnected = null))
        assertFalse(FlightLogFeed.hasSecondBattery(1, profileKnown = true, secondConnected = true))
        // With no profile: the connection of the second battery.
        assertTrue(FlightLogFeed.hasSecondBattery(1, profileKnown = false, secondConnected = true))
        assertFalse(FlightLogFeed.hasSecondBattery(1, profileKnown = false, secondConnected = null))
        assertFalse(FlightLogFeed.hasSecondBattery(1, profileKnown = false, secondConnected = false))
    }

    @Test
    fun theHeaderHoldsTheFixedValuesTheModelAndDroneTypeZero() {
        val h = FlightLogFeed.header(raw(), "2.7.0")
        assertEquals("TAKPilot2-DJIv5_2.7.0", h.appVersion)
        assertEquals("<SERIAL>", h.planeSerialNumber)
        // dronetype is 0 for each aircraft: the AirData codes are not known.
        assertEquals(FlightLogDroneType.UNKNOWN, h.droneType)
        assertEquals(0, FlightLogFeed.header(raw(productType = "M30_SERIES"), "2.7.0").droneType)
        assertEquals("DJI Matrice 4TD", FlightLogFeed.header(raw(cameraType = "M4TD"), "2.7.0").planeName)
        assertEquals("DJI M30T",
            FlightLogFeed.header(raw(productType = "M30_SERIES", cameraType = "M30T"), "2.7.0").planeName)
        // Not answered: no model yet, so that the real one goes out later.
        assertNull(FlightLogFeed.header(raw(productType = null), "2.7.0").planeName)
    }

    @Test
    fun theOtherValuesGoToTheirFields() {
        val f = FlightLogFeed.frame(raw())
        assertEquals("13", f.radioChannel)
        assertEquals(5808, f.radioFrequencyMhz)
        // A value that cannot be a link frequency in MHz is no data.
        assertNull(FlightLogFeed.frame(raw(frequencyPoint = 0)).radioFrequencyMhz)
        assertNull(FlightLogFeed.frame(raw(frequencyPoint = null)).radioFrequencyMhz)
        assertEquals(95, f.downlinkSignalPct)
        assertEquals(90, f.uplinkSignalPct)
        assertEquals(listOf("STRONG WIND"), f.activeWarnings)
        assertEquals(0L, f.photoMark)
        assertEquals(false, f.isTakingVideo)
        assertEquals(5, f.gpsLevel)
    }

    /**
     * One flight is one file (design decision): the pilot leaves the flight screen in
     * flight and the bridge is kept, thus the snapshots go on and the record stays open.
     */
    @Test
    fun aFlightWithTheScreenLeftAndOpenedAgainIsOneFile() {
        val lines = ArrayList<String>()
        var files = 0
        var closed = 0
        val s = FlightLogSession(object : FlightLogSink {
            override fun open(fileName: String, headerLine: String): Boolean {
                files++; lines.add(headerLine); return true
            }
            override fun write(line: String) { lines.add(line) }
            override fun close() { closed++ }
        })
        fun snap(motorsOn: Boolean?, isFlying: Boolean?, photo: Long = 0) =
            FlightLogFeed.snapshot(raw(motorsOn = motorsOn, isFlying = isFlying, photoCount = photo), "2.7.0")
        val t = 1_800_000_000_000L
        s.onTick(t, snap(false, false), true)
        assertFalse(s.active)
        s.onTick(t + 100, snap(true, false), true)
        s.onTick(t + 5_000, snap(true, true), true)
        // The pilot is on Pre-Flight Setup for two minutes. The bridge is kept: rows go on.
        for (i in 1..120) s.onTick(t + 5_000 + i * 1_000L, snap(true, true), true)
        // Back on the flight screen: a photo, the landing, the motor stop.
        s.onTick(t + 126_000, snap(true, true, photo = 1), true)
        s.onTick(t + 130_000, snap(false, false, photo = 1), true)
        assertTrue(s.active)
        s.onTick(t + 140_000, snap(false, false, photo = 1), false)
        assertFalse(s.active)
        assertEquals(1, files)
        assertEquals(1, closed)
        assertEquals(FlightLogCsv.HEADER_LINE, lines[0])
        val cols = FlightLogCsv.COLUMNS
        val first = lines[1].trimEnd('\n').split(',')
        assertEquals("TAKPilot2-DJIv5_2.7.0", first[cols.indexOf("appVersion")])
        assertEquals("0", first[cols.indexOf("dronetype")])
        assertEquals("DJI Matrice 4TD", first[cols.indexOf("planename")])
        assertEquals("0", first[cols.indexOf("isflying")])
        assertEquals(1, lines.drop(1).count { it.split(',')[cols.indexOf("isTakingPhoto")] == "1" })
    }
}
