package com.dji.sdk.sample.tak

import com.dji.sdk.sample.tak.aircraft.AircraftProfiles
import com.taklite.flightlog.FlightLogBattery
import com.taklite.flightlog.FlightLogBatteryInfo
import com.taklite.flightlog.FlightLogFrame
import com.taklite.flightlog.FlightLogHeader
import com.taklite.flightlog.FlightLogSnapshot

/**
 * Builds the flight log values of this application from the values that `DroneTakBridge` holds.
 * The format and the rules are in `com.taklite.flightlog`.
 *
 * **ALL UNIT AND SIGN CORRECTIONS FOR THE FLIGHT LOG ARE IN THIS FILE.** The bridge gives [Raw]:
 * the values as its listens hold them. [frame] makes the log values. A value that a test
 * shows wrong is corrected here and nowhere else.
 *
 * **This object subscribes to nothing and makes no SDK call**. The bridge fills
 * [Raw] from the listens that it owns.
 *
 * What is measured and what is not:
 *  - MEASURED: `KeyUltrasonicHeight` is in decimetres. The height in
 *    `KeyAircraftLocation3D` is the height above the takeoff point.
 *  - MEASURED IN FLIGHT on a Matrice 4TD: `KeyAircraftVelocity` is
 *    north / east / down in m/s (checked against the position; z negative in a climb);
 *    `KeyCurrent` is mA and negative while the battery discharges; `KeyVoltage` and
 *    `KeyCellVoltages` are mV; the pitch is negative with the nose down; the gimbal yaw is
 *    from true north. The downward sensor stops at 7.8 m, and it can stop its reports (see
 *    [sonarAltitude]).
 *  - NOT MEASURED: the roll sign and the gimbal roll sign (SDK documentation); all of the
 *    above on the M30 series; the second battery of the M30 series.
 */
object FlightLogFeed {

    /** One battery as the bridge's listens hold it. Null = not answered. */
    class RawBattery(
        val connected: Boolean?,
        val pct: Int?,
        val currentMa: Int?,
        val remainMah: Int?,
        val voltageMv: Int?,
        val tempC: Double?,
        val cellsMv: List<Int>?,
        val serial: String?,
        val fullMah: Int?,
        val discharges: Int?,
    )

    /** The values of the bridge, as it holds them. Null = not answered. */
    class Raw(
        val lat: Double?, val lon: Double?,
        /** `KeyAircraftLocation3D.altitude`: metres above the takeoff point. */
        val relAltM: Double?,
        /** `KeyTakeoffLocationAltitude`: the takeoff point above sea level, metres. */
        val takeoffAltMslM: Double?,
        /** `KeyAircraftVelocity`: x north, y east, z down, m/s. */
        val velX: Double?, val velY: Double?, val velZ: Double?,
        /** `KeyCompassHeading`, degrees, -180..180 or 0..360. */
        val headingDeg: Double?,
        /** `KeyAircraftAttitude`, degrees. */
        val pitchDeg: Double?, val rollDeg: Double?,
        val satellites: Int?,
        /** `GPSSignalLevel.value()`. */
        val gpsLevel: Int?,
        val homeSet: Boolean, val homeLat: Double?, val homeLon: Double?,
        /** `KeyGimbalAttitude`, degrees, as reported. */
        val gimbalPitchDeg: Double?, val gimbalRollDeg: Double?, val gimbalYawDeg: Double?,
        /** `AircraftProfile.gimbalPitchScale`: the Matrice 4 looks further down than its figure. */
        val gimbalPitchScale: Double,
        val isFlying: Boolean?, val motorsOn: Boolean?,
        val flightModeName: String?, val flightModeValue: Int?,
        /** Counts the stills that the camera completed. */
        val photoCount: Long?,
        val recording: Boolean?,
        val battery1: RawBattery?,
        /** Null on an aircraft with one battery. */
        val battery2: RawBattery?,
        val downlinkPct: Int?, val uplinkPct: Int?,
        /** `AirLinkKey.KeyChannelNumber`. */
        val channelNumber: Int?,
        /** `AirLinkKey.KeyFrequencyPoint`: MHz (5808 on a Matrice 4TD). */
        val frequencyPoint: Int? = null,
        /** `KeyUltrasonicHeight`: decimetres. */
        val ultrasonicDm: Int?,
        /** `AircraftProfile.sonarCeilingM`: the sensor's largest value, null = not measured. */
        val sonarCeilingM: Double? = null,
        /** `relAltM` at the time of the last `ultrasonicDm` report. Null = not known. */
        val ultrasonicAtRelAltM: Double? = null,
        val warnings: List<String>,
        val aircraftSerial: String?,
        /** The name of the SDK's product type, null before the aircraft answers. */
        val productType: String?,
        /** The name of the main camera's type, null before the camera answers. */
        val cameraType: String? = null,
    )

    private fun validFix(lat: Double?, lon: Double?): Boolean =
        lat != null && lon != null && lat.isFinite() && lon.isFinite() &&
            lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)

    private fun norm360(deg: Double): Double = ((deg % 360.0) + 360.0) % 360.0

    private fun battery(b: RawBattery?): FlightLogBattery? {
        // A battery that was pulled keeps its last values (measured on the M30):
        // its connection says that it is gone, and then the log has no data for it.
        if (b == null || b.connected == false || b.pct == null) return null
        return FlightLogBattery(
            percent = b.pct,
            currentMa = b.currentMa,
            remainingMah = b.remainMah,
            voltageMv = b.voltageMv,
            temperatureC = b.tempC,
            cellsMv = b.cellsMv,
        )
    }

    private fun batteryInfo(b: RawBattery?): FlightLogBatteryInfo? {
        if (b == null || b.connected == false) return null
        return FlightLogBatteryInfo(
            serialNumber = b.serial?.takeIf { it.isNotBlank() },
            fullCapacityMah = b.fullMah?.takeIf { it > 0 },
            dischargeCount = b.discharges,
        )
    }

    /** The aircraft moved this far up or down with no new sensor report: the value is old. */
    const val SONAR_STALE_ALTITUDE_M = 1.5

    /**
     * The height from the downward sensor, or null when the value is not a height.
     *
     *  - At its largest value the sensor is out of range (`AircraftProfile.sonarCeilingM`).
     *  - THE SENSOR REPORTS CHANGES ONLY, AND IT CAN STOP. Measured on a Matrice 4TD: the
     *    last report can come low in the takeoff climb, and that value then stays while the
     *    aircraft flies far above it. A time limit is the wrong test, because a steady hover gives no
     *    new report and its value is good. The test is the height above takeoff: when it is
     *    more than [SONAR_STALE_ALTITUDE_M] from its value at the last report, the sensor
     *    value is old and the cell is empty.
     */
    private fun sonarAltitude(r: Raw): Double? {
        val m = r.ultrasonicDm?.let { it / 10.0 } ?: return null
        if (r.sonarCeilingM != null && m >= r.sonarCeilingM - 0.05) return null
        val at = r.ultrasonicAtRelAltM
        val now = r.relAltM
        if (at != null && now != null && Math.abs(now - at) > SONAR_STALE_ALTITUDE_M) return null
        return m
    }

    /** The values for one row. Pure. */
    fun frame(r: Raw): FlightLogFrame {
        val fix = validFix(r.lat, r.lon)
        val home = r.homeSet && validFix(r.homeLat, r.homeLon)
        val vx = r.velX
        val vy = r.velY
        val takeoff = r.takeoffAltMslM?.takeIf { it.isFinite() && it != 0.0 }
        return FlightLogFrame(
            // No fix: empty cells. A position of 0,0 is not a position.
            latitude = if (fix) r.lat else null,
            longitude = if (fix) r.lon else null,
            altitudeM = r.relAltM,
            // DJI's own sea-level formula: the takeoff point plus the height above it.
            altitudeMslM = if (takeoff != null && r.relAltM != null) takeoff + r.relAltM else null,
            sonarAltitudeM = sonarAltitude(r),
            speedMs = if (vx != null && vy != null) Math.sqrt(vx * vx + vy * vy) else null,
            satellites = r.satellites,
            gpsLevel = r.gpsLevel,
            homeLatitude = if (home) r.homeLat else null,
            homeLongitude = if (home) r.homeLon else null,
            velocityNorthMs = vx,
            velocityEastMs = vy,
            velocityDownMs = r.velZ,
            pitchDeg = r.pitchDeg,
            rollDeg = r.rollDeg,
            yawDeg = r.headingDeg?.let { norm360(it) },
            // The aircraft's scale and nothing else: the pilot's aim offsets are a display
            // calibration and are not part of the record.
            gimbalPitchDeg = r.gimbalPitchDeg?.let { correctedPitch(it, r.gimbalPitchScale, 0.0) },
            gimbalRollDeg = r.gimbalRollDeg,
            gimbalYawDeg = r.gimbalYawDeg?.let { norm360(it) },
            isFlying = r.isFlying,
            isMotorsOn = r.motorsOn,
            flyState = r.flightModeValue,
            flightMode = r.flightModeName,
            photoMark = r.photoCount,
            isTakingVideo = r.recording,
            battery1 = battery(r.battery1),
            battery2 = battery(r.battery2),
            downlinkSignalPct = r.downlinkPct,
            uplinkSignalPct = r.uplinkPct,
            radioChannel = r.channelNumber?.toString(),
            // Only a value that can be a link frequency in MHz. All other values: no data.
            radioFrequencyMhz = r.frequencyPoint?.takeIf { it in 900..6000 },
            activeWarnings = r.warnings,
        )
    }

    /**
     * True when the log has a second battery.
     *
     * An aircraft with a profile: the profile's battery count decides. The second battery
     * position of a one-battery aircraft can give an answer with no battery in it, thus its
     * answer is not used. An aircraft with NO profile has no count: there the connection of
     * the second battery decides, so that a new two-battery aircraft has both in its record
     * before it has a profile.
     */
    fun hasSecondBattery(profileBatteryCount: Int, profileKnown: Boolean, secondConnected: Boolean?): Boolean =
        profileBatteryCount >= 2 || (!profileKnown && secondConnected == true)

    /** The values that go out one time for each file. */
    fun header(r: Raw, appVersionName: String): FlightLogHeader = FlightLogHeader(
        appVersion = "TAKPilot2-DJIv5_$appVersionName",
        planeSerialNumber = r.aircraftSerial?.takeIf { it.isNotBlank() },
        battery1 = batteryInfo(r.battery1),
        battery2 = batteryInfo(r.battery2),
        // 0 = unknown: the app has no table of AirData's type numbers; the model is plain text in `planename`.
        droneType = com.taklite.flightlog.FlightLogDroneType.UNKNOWN,
        // The table is with the profiles: an aircraft type is added in one place.
        planeName = AircraftProfiles.flightLogModelName(r.productType, r.cameraType),
    )

    fun snapshot(r: Raw, appVersionName: String): FlightLogSnapshot =
        FlightLogSnapshot(frame(r), header(r, appVersionName))
}
