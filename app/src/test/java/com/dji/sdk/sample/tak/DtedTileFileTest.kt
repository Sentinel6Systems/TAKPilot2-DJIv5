package com.dji.sdk.sample.tak

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * WHICH FILES BECOME TILES, AND WHAT A BROKEN TILE DOES.
 *
 * Three faults, one path: the pool listing gave the index every file, ".part" files too; the
 * tile opener read only the 80-byte header, so a file cut short was indexed; and a failed
 * decode was not remembered, so each lookup in the cell made a new grid and read the file
 * again. The tiles here are small synthetic ones built to the MIL-PRF-89020B layout.
 */
class DtedTileFileTest {

    private fun dir(): File =
        File(System.getProperty("java.io.tmpdir"), "dted-tile-test").apply {
            deleteRecursively(); mkdirs()
        }

    /**
     * A tile at 45N 101W, 30 arc-second posts, [nLon] x [nLat] posts all at [height] m.
     * UHL fields at the offsets DtedTile.open reads; DSI and ACC are blank; each column
     * record is 8 bytes of record header, the posts, then a 4-byte checksum.
     */
    private fun tileBytes(nLon: Int = 3, nLat: Int = 3, height: Int = 100): ByteArray {
        val uhl = StringBuilder()
            .append("UHL1")
            .append("1010000W")              // 4..12  origin longitude
            .append("0450000N")              // 12..20 origin latitude
            .append("0300")                  // 20..24 longitude interval, 0.1 arc-second
            .append("0300")                  // 24..28 latitude interval
            .append(" ".repeat(47 - 28))     // 28..47 accuracy, security, reference
            .append("%04d".format(nLon))     // 47..51
            .append("%04d".format(nLat))     // 51..55
        while (uhl.length < 80) uhl.append(' ')
        val out = java.io.ByteArrayOutputStream()
        out.write(uhl.toString().toByteArray(Charsets.US_ASCII))
        out.write(ByteArray(648 + 2700) { ' '.code.toByte() })
        repeat(nLon) {
            out.write(ByteArray(8) { 0 })
            repeat(nLat) { out.write(height shr 8 and 0x7F); out.write(height and 0xFF) }
            out.write(ByteArray(4) { 0 })
        }
        return out.toByteArray()
    }

    // A point inside the tile above: 45N 101W plus less than two posts each way.
    private val inLat = 45.005
    private val inLon = -100.995

    @Test
    fun aWholeTileOpensAndGivesItsHeight() {
        val f = File(dir(), "w101_n45.dt0").apply { writeBytes(tileBytes()) }
        assertEquals(DtedTile.requiredLength(3, 3), f.length())
        val t = DtedTile.open(f)
        assertNotNull(t)
        assertEquals(100.0, t!!.elevationAt(inLat, inLon)!!, 1e-9)
        assertTrue(t.usable)
    }

    @Test
    fun aTileShorterThanItsHeaderSaysIsNotOpened() {
        val whole = tileBytes()
        val d = dir()
        // One byte short, and a copy that stopped inside the headers: both refused.
        assertNull(DtedTile.open(File(d, "a.dt0").apply { writeBytes(whole.copyOf(whole.size - 1)) }))
        assertNull(DtedTile.open(File(d, "b.dt0").apply { writeBytes(whole.copyOf(500)) }))
        // Longer is fine: some producers pad the end.
        assertNotNull(DtedTile.open(File(d, "c.dt0").apply { writeBytes(whole + ByteArray(16)) }))
    }

    @Test
    fun theRequiredLengthIsHeadersPlusColumnRecords() {
        // 80 + 648 + 2700 = 3428 bytes of headers, then nLon records of 12 + 2 x nLat.
        assertEquals(3428L + 3L * (12 + 2 * 3), DtedTile.requiredLength(3, 3))
        // A full DTED2 cell: 3601 x 3601 posts, past Int range in the product, not overflowed.
        assertEquals(3428L + 3601L * (12 + 2 * 3601), DtedTile.requiredLength(3601, 3601))
    }

    /**
     * The tile is opened whole and then cut short on disk before the first lookup, so its
     * decode fails. Then the file is made whole again: the tile still answers null, which
     * proves the failure was remembered and the file was not read again.
     */
    @Test
    fun aFailedDecodeIsRememberedAndNotRetried() {
        val whole = tileBytes()
        val f = File(dir(), "w101_n45.dt0").apply { writeBytes(whole) }
        val t = DtedTile.open(f)!!
        f.writeBytes(whole.copyOf(whole.size - 20))
        assertNull(t.elevationAt(inLat, inLon))
        assertFalse(t.usable)
        f.writeBytes(whole)
        assertNull(t.elevationAt(inLat, inLon))
        assertFalse(t.usable)
        // A new tile object (what DtedIndex.invalidate gives after a re-import) tries again.
        assertEquals(100.0, DtedTile.open(f)!!.elevationAt(inLat, inLon)!!, 1e-9)
    }

    @Test
    fun onlyRealTileFilesAreIndexed() {
        for (name in listOf("w101_n45.dt0", "w101_n45.dt2", "W101_N45.DT2", "n45.Dt5", "a.dt3")) {
            assertTrue(name, DtedStore.isTileName(name))
        }
        for (name in listOf("w101_n45.dt2.part", "w101_n45.DT2.PART", "w101_n45.dt6",
                "w101_n45.dt", "readme.txt", "w101_n45", ".part")) {
            assertFalse(name, DtedStore.isTileName(name))
        }
    }
}
