package com.dji.sdk.sample.tak

import com.taklite.util.AppLog
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.floor

/**
 * Parsed DTED tile (MIL-PRF-89020B: UHL + DSI + ACC + per-longitude data records).
 *
 * The header's own longitude-interval field already bakes in the latitude-dependent post
 * spacing DTED uses above 50°/70°/etc. (fewer longitude posts at high latitude, to keep
 * physical spacing roughly constant) — nothing special-cased here, [nLon]/[lonIntervalDeg]
 * are just read from the file as given.
 *
 * This used to look up every point with a fresh `RandomAccessFile` open + 4 seeks, on
 * whichever thread called it — including the flight overlay's `onDraw`, at up to 70 contacts
 * and 10 Hz, i.e. hundreds of blocking file opens per second on the render thread. [elevationAt]
 * now decodes the WHOLE tile into memory ([grid]) on its first call and every later call is a
 * pure array read. Worst case (a full DTED2 tile, 2 bytes/post) is ~26 MB resident, and a
 * flight normally touches 1-4 tiles — affordable on the controllers this app targets (the
 * least free RAM measured on one is ~1800 MB).
 *
 * ⚠ A FAILED DECODE IS REMEMBERED, AND THE TILE THEN ANSWERS NULL. Before, a
 * failed decode left [grid] null, so EVERY later lookup in the cell tried again: a new ~26 MB
 * ShortArray for DTED2, a full re-read of the file and a WARN line, at the look-point walk's
 * few hundred reads per solve. A per-point file read was the fallback after that, which is
 * the per-lookup file cost again. A tile that cannot be decoded is not usable, so it now says so once.
 * [DtedIndex.invalidate] makes new tile objects, so a re-import of the cell tries again.
 */
class DtedTile private constructor(
    private val file: File,
    private val originLonDeg: Double,
    private val originLatDeg: Double,
    private val lonIntervalDeg: Double,
    private val latIntervalDeg: Double,
    private val nLon: Int,
    private val nLat: Int,
    private val dataStartOffset: Long,
) {
    /**
     * Post spacing in degrees of latitude — i.e. this tile's RESOLUTION, straight from its own
     * header. Smaller is finer: DTED0 is 30 arc-seconds (~0.00833°, roughly 900m posts), DTED2
     * is 1 arc-second (~0.000278°, roughly 30m).
     *
     * Exposed so [DtedIndex] can prefer the finest tile covering a point. It matters more than
     * it looks: pilots import archives holding several levels for the same cell, and reading
     * the coarse one silently costs marker accuracy at shallow look angles — see the ordering
     * note in DtedIndex.
     */
    val postSpacingDeg: Double get() = latIntervalDeg

    private val recordLength = 12L + 2L * nLat

    private val minLon = originLonDeg
    private val maxLon = originLonDeg + (nLon - 1) * lonIntervalDeg
    private val minLat = originLatDeg
    private val maxLat = originLatDeg + (nLat - 1) * latIntervalDeg

    fun contains(lat: Double, lon: Double): Boolean =
        lon in minLon..maxLon && lat in minLat..maxLat

    /** The whole tile decoded to elevations, 2 bytes/post, `[col * nLat + row]`. Null until
     *  the first [elevationAt] call; see [ensureDecoded]. */
    @Volatile private var grid: ShortArray? = null

    /** True after a decode failed. Set one time; see the class note. */
    @Volatile private var decodeFailed = false

    /**
     * False when this tile cannot give heights: its decode failed. [DtedIndex.covers] uses it,
     * so the look-point walk does not walk through a whole broken cell as if it were a small
     * void. Before the first [elevationAt] call the decode was not tried and this is true.
     */
    val usable: Boolean get() = !decodeFailed

    /** Bilinear-interpolated elevation (meters, DTED's native vertical datum) at (lat, lon),
     *  or null if outside this tile or a surrounding post is void/unreadable. */
    fun elevationAt(lat: Double, lon: Double): Double? {
        if (!contains(lat, lon)) return null
        val fc = (lon - originLonDeg) / lonIntervalDeg
        val fr = (lat - originLatDeg) / latIntervalDeg
        val c0 = floor(fc).toInt().coerceIn(0, nLon - 1)
        val r0 = floor(fr).toInt().coerceIn(0, nLat - 1)
        val c1 = (c0 + 1).coerceAtMost(nLon - 1)
        val r1 = (r0 + 1).coerceAtMost(nLat - 1)
        val tc = (fc - c0).coerceIn(0.0, 1.0)
        val tr = (fr - r0).coerceIn(0.0, 1.0)

        // Null: the decode failed (remembered, see the class note). No re-read here.
        val g = ensureDecoded() ?: return null
        // Raw posts compared as ints, so the hot path boxes nothing.
        val i00 = g[c0 * nLat + r0].toInt(); val i10 = g[c1 * nLat + r0].toInt()
        val i01 = g[c0 * nLat + r1].toInt(); val i11 = g[c1 * nLat + r1].toInt()
        if (i00 == VOID_VALUE || i10 == VOID_VALUE || i01 == VOID_VALUE || i11 == VOID_VALUE) {
            return null
        }
        val e00 = i00.toDouble(); val e10 = i10.toDouble()
        val e01 = i01.toDouble(); val e11 = i11.toDouble()
        val eLow = e00 + (e10 - e00) * tc
        val eHigh = e01 + (e11 - e01) * tc
        return eLow + (eHigh - eLow) * tr
    }

    /** Decodes the whole tile into [grid] on first call; every later call is a volatile-field
     *  read plus an already-cheap synchronized check. One sequential pass over the file
     *  (one open, one forward read per column record) rather than the per-lookup seeks. */
    private fun ensureDecoded(): ShortArray? {
        grid?.let { return it }
        if (decodeFailed) return null
        synchronized(this) {
            grid?.let { return it }
            if (decodeFailed) return null
            val decoded = runCatching {
                val recLen = recordLength.toInt()
                val buf = ByteArray(recLen)
                ShortArray(nLon * nLat).also { g ->
                    RandomAccessFile(file, "r").use { raf ->
                        raf.seek(dataStartOffset)
                        for (col in 0 until nLon) {
                            raf.readFully(buf, 0, recLen)
                            for (row in 0 until nLat) {
                                g[col * nLat + row] = decodePost(
                                    buf[8 + 2 * row].toInt() and 0xFF,
                                    buf[9 + 2 * row].toInt() and 0xFF,
                                ).toShort()
                            }
                        }
                    }
                }
            }.onFailure {
                AppLog.w(TAG, "DTED tile ${file.name} decode failed, tile not used until re-import: ${it.message}")
            }.getOrNull()
            if (decoded == null) decodeFailed = true else grid = decoded
            return decoded
        }
    }

    /** One DTED post from its two bytes: sign-magnitude, high bit = negative. */
    private fun decodePost(b0: Int, b1: Int): Int {
        val magnitude = ((b0 and 0x7F) shl 8) or b1
        return if (b0 and 0x80 != 0) -magnitude else magnitude
    }

    companion object {
        private const val TAG = "DtedTile"
        private const val UHL_LEN = 80L
        private const val DSI_LEN = 648L
        private const val ACC_LEN = 2700L
        private const val DATA_START = UHL_LEN + DSI_LEN + ACC_LEN
        private const val VOID_VALUE = -32767

        /** Files already reported as too short, so each is logged once. */
        private val loggedShort: MutableSet<String> =
            java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap())

        /** The length in bytes a tile with this grid must have: headers plus nLon column
         *  records of (12 + 2 x nLat) bytes. Long math: a big grid passes Int range. */
        internal fun requiredLength(nLon: Int, nLat: Int): Long =
            DATA_START + nLon.toLong() * (12L + 2L * nLat)

        /** Parses just the 80-byte UHL header. Returns null if the file isn't a recognizable
         *  DTED tile (wrong magic, unparseable fields, etc.) — never throws. */
        fun open(file: File): DtedTile? {
            return try {
                RandomAccessFile(file, "r").use { raf ->
                    val header = ByteArray(80)
                    raf.readFully(header)
                    val text = String(header, Charsets.US_ASCII)
                    if (!text.startsWith("UHL1")) return null

                    val lonStr = text.substring(4, 12).trim()
                    val latStr = text.substring(12, 20).trim()
                    val lonIntervalRaw = text.substring(20, 24).trim().toIntOrNull() ?: return null
                    val latIntervalRaw = text.substring(24, 28).trim().toIntOrNull() ?: return null
                    val nLon = text.substring(47, 51).trim().toIntOrNull() ?: return null
                    val nLat = text.substring(51, 55).trim().toIntOrNull() ?: return null
                    if (nLon <= 0 || nLat <= 0) return null

                    val originLon = parseDmsH(lonStr) ?: return null
                    val originLat = parseDmsH(latStr) ?: return null
                    val lonIntervalDeg = (lonIntervalRaw / 10.0) / 3600.0
                    val latIntervalDeg = (latIntervalRaw / 10.0) / 3600.0
                    if (lonIntervalDeg <= 0 || latIntervalDeg <= 0) return null

                    // ⚠ A TRUNCATED TILE WAS INDEXED. Only these 80 header bytes
                    // were read, so a file cut short (a copy that died, a ".part" leftover, a
                    // tile clipped by the importer's size cap) looked whole here and failed
                    // later, at decode, in flight. The header says how long the file must be:
                    // the data starts at DATA_START, and each of the nLon column records is
                    // 12 bytes plus 2 per latitude post. Shorter than that is not a tile.
                    val needed = requiredLength(nLon, nLat)
                    val actual = raf.length()
                    if (actual < needed) {
                        // Once per file and length: the index is rebuilt after every import
                        // and delete, and the same short file must not fill the log.
                        if (loggedShort.add("${file.absolutePath}:$actual")) {
                            AppLog.w(TAG, "skipping DTED tile ${file.name}: $actual bytes, " +
                                "the header needs $needed (file is cut short)")
                        }
                        return null
                    }

                    DtedTile(file, originLon, originLat, lonIntervalDeg, latIntervalDeg, nLon, nLat, DATA_START)
                }
            } catch (t: Throwable) {
                null
            }
        }

        /** Parses a DDDMMSSH-style origin field (degrees/minutes/seconds + hemisphere letter).
         *  Tolerant of 6-8 digit encodings (some tools zero-pad the degree field differently)
         *  by taking the last 2 digits as seconds, the next 2 as minutes, and whatever's left
         *  as degrees. */
        private fun parseDmsH(raw: String): Double? {
            val m = Regex("(\\d+)\\s*([NSEW])").find(raw) ?: return null
            val digits = m.groupValues[1]
            val hemi = m.groupValues[2]
            if (digits.length < 5) return null
            val sec = digits.takeLast(2).toIntOrNull() ?: return null
            val min = digits.dropLast(2).takeLast(2).toIntOrNull() ?: return null
            val deg = digits.dropLast(4).toIntOrNull() ?: return null
            var value = deg + min / 60.0 + sec / 3600.0
            if (hemi == "S" || hemi == "W") value = -value
            return value
        }
    }
}
