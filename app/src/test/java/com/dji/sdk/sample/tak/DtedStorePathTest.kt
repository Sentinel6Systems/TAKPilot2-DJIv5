package com.dji.sdk.sample.tak

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The tile-name resolver is a SECURITY CONTROL, not a formatting helper, so it is pinned
 * the same way `OutboundLogRedactionTest` pins the outbound-log redaction.
 *
 * The defect: `DtedStore.importSingleFile` built `File(pool, displayName)` straight from the SAF
 * display name — chosen by whoever authored the file — so a name containing a separator wrote
 * outside the tile pool. The zip path had always flattened separators; this one never did. Both
 * go through `poolFile` now, and these cases are what "safe" has to mean for it.
 */
class DtedStorePathTest {

    private fun pool(): File =
        File(System.getProperty("java.io.tmpdir"), "dted-pool-test").apply {
            deleteRecursively(); mkdirs()
        }

    @Test
    fun separatorsAreFlattenedRatherThanFollowed() {
        val pool = pool()
        // The documented zip behaviour: a nested entry becomes one pooled file.
        val f = DtedStore.poolFile(pool, "w101/n45.dt2")
        assertNotNull(f)
        assertEquals("w101_n45.dt2", f!!.name)
        assertEquals(pool.canonicalPath, f.parentFile!!.canonicalPath)
    }

    /**
     * The actual contract: whatever comes in, the result is either refused (null) or lands
     * DIRECTLY in the pool. It is deliberately not "hostile input is always refused" — "/"
     * flattens to the harmless name "_", which is safe, and which `isTileName` rejects at both
     * call sites long before anything is written. Asserting refusal there would be pinning an
     * assumption rather than the property that matters.
     */
    @Test
    fun traversalCannotEscapeThePool() {
        val pool = pool()
        val hostile = listOf(
            "../evil.dt2",
            "../../evil.dt2",
            "/etc/passwd.dt2",
            "..\\evil.dt2",
            "sub/../../evil.dt2",
            "....//evil.dt2",
            "/",
            "..",
        )
        for (name in hostile) {
            val f = DtedStore.poolFile(pool, name) ?: continue
            assertTrue(
                "\"$name\" resolved outside the pool: ${f.canonicalPath}",
                f.canonicalPath.startsWith(pool.canonicalPath + File.separator),
            )
            // And directly in the pool — never in a subdirectory it invented on the way.
            assertEquals(pool.canonicalPath, f.parentFile!!.canonicalPath)
        }
    }

    @Test
    fun namesThatReduceToNothingAreRefused() {
        val pool = pool()
        assertNull(DtedStore.poolFile(pool, ""))
        assertNull(DtedStore.poolFile(pool, "   "))
        assertNull(DtedStore.poolFile(pool, "..."))
    }

    @Test
    fun anOrdinaryTileNameIsUntouched() {
        val pool = pool()
        val f = DtedStore.poolFile(pool, "n45_w101.dt2")
        assertNotNull(f)
        assertEquals("n45_w101.dt2", f!!.name)
    }

    /**
     * A region zip names each tile by LATITUDE ONLY and keeps the longitude in the folder, so
     * "n45.dt2" is in the archive once per longitude. Every one of them must get its own file:
     * if two shared a name, the later one would silently replace the earlier and the region
     * would still list its full tile count. Single files imported one by one did exactly
     * that (15 imports, 4 tiles left).
     *
     * The layouts are those of real region archives: level 0 + level 2 in one zip, and level 3.
     */
    @Test
    fun everyTileOfARegionZipGetsItsOwnFile() {
        val pool = pool()
        val entries = mutableListOf<String>()
        for (lon in 97..105) for (lat in 43..47) {
            entries += "w$lon/n$lat.dt0"
            entries += "w$lon/n$lat.dt2"
            entries += "w$lon/n$lat.dt3"
        }
        val stored = entries.map { DtedStore.poolFile(pool, it)!!.name }
        assertEquals(entries.size, stored.toSet().size)
        // The longitude is what keeps them apart.
        assertTrue("w101_n45.dt2" in stored && "w102_n45.dt2" in stored)
    }

    /**
     * Only a region .zip is imported (design decision). A tile picked by itself has lost
     * its longitude folder, and that is what let fifteen imports leave four tiles.
     */
    @Test
    fun onlyAZipIsARegionArchive() {
        assertTrue(DtedStore.isRegionArchive("region-12m-dt3.zip"))
        assertTrue(DtedStore.isRegionArchive("AREA.ZIP"))
        assertTrue(DtedStore.isRegionArchive(" area.zip "))
        for (loose in listOf("n45.dt2", "n45.dt0", "w101_n45.dt3", "n45", "", "area.zip.dt2", "zip")) {
            assertTrue("\"$loose\" must be refused", !DtedStore.isRegionArchive(loose))
        }
    }

    // A picker can give a zip with no ".zip" in its name. Its first bytes say what it is; a
    // tile starts "UHL1" and is still refused.
    @Test
    fun aZipIsKnownByItsFirstBytes() {
        assertTrue(DtedStore.isZipHeader(byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4)))
        assertTrue(DtedStore.isZipHeader(byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4, 20, 0)))
        assertTrue(!DtedStore.isZipHeader("UHL1".toByteArray()))
        assertTrue(!DtedStore.isZipHeader(byteArrayOf('P'.code.toByte(), 'K'.code.toByte())))
        assertTrue(!DtedStore.isZipHeader(ByteArray(0)))
    }

    // A zip made on a Mac carries "._" files that end like tiles. They are not tiles.
    @Test
    fun finderFilesInAZipAreNotTiles() {
        assertTrue(DtedStore.isJunkEntry("__MACOSX/w101/._n45.dt2"))
        assertTrue(DtedStore.isJunkEntry("w101/._n45.dt2"))
        assertTrue(DtedStore.isJunkEntry("._n45.dt2"))
        assertTrue(DtedStore.isJunkEntry("__MACOSX\\w101\\n45.dt2"))
        assertTrue(!DtedStore.isJunkEntry("w101/n45.dt2"))
        assertTrue(!DtedStore.isJunkEntry("region/w101/n45.dt3"))
        assertTrue(!DtedStore.isJunkEntry("n45.dt2"))
    }
}
