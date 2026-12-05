package com.dji.sdk.sample.tak

import android.content.Context
import android.net.Uri
import com.taklite.util.AppLog
import java.io.File
import java.util.zip.ZipInputStream

/**
 * Stores pilot-uploaded DTED (Digital Terrain Elevation Data, .dt0 to .dt5) files in a
 * single shared `terrain/` directory (no per-region subfolders — see [TerrainDatabase]'s doc
 * for why), while [TerrainDao] tracks which imported "region" (one row per uploaded .zip, e.g.
 * "Training area") references which tile filenames. Users manage regions, not individual tiles;
 * overlapping tiles between regions are physically stored once and shared.
 *
 * Purely storage/management today — [CameraSlantPoint]'s flat-ground assumption doesn't yet
 * consult these files to correct the Sensor Point of Interest; wiring an actual DTED reader
 * into that math (binary DTED parsing + terrain-aware slant-range solving) is a separate,
 * larger follow-up. This just gets files onto the device and lets the pilot manage them.
 */
object DtedStore {
    private const val TAG = "DtedStore"
    private const val DIR_NAME = "terrain"
    private const val LEGACY_DIR_NAME = "dted" // pre-Room per-region-folder layout, discarded
    /**
     * The tile extensions an import accepts.
     *
     * ⚠ **`dt3`-`dt5` WERE ADDED LATER, AND NOTHING ELSE HAD TO CHANGE.**
     * `DtedTile.open` takes the post spacing, the grid size and the origin from the UHL HEADER
     * and never looks at the filename, so a finer tile was always readable — the importer was
     * the only thing refusing it. NGA defines levels past 2 and tooling exists to build them.
     *
     * ⚠ **THE FAULT THIS FIXES WAS SILENT, AND THAT IS WHY IT MATTERED.** A zip holding ONLY
     * unaccepted tiles fails loudly ("No DTED tiles found"). A MIXED zip did not: the accepted
     * entries imported, the region appeared with a tile count, and the rest were dropped with
     * no mention anywhere. `DtedIndex`'s `loaded N/M` line could not reveal it either — `M`
     * counts files already in the pool, and a refused tile never reaches the pool.
     */
    private val TILE_EXTENSIONS = setOf("dt0", "dt1", "dt2", "dt3", "dt4", "dt5")

    // ---- Import bounds ----
    // A full DTED2 1°x1° cell is roughly 26 MB, DTED1 about 2.9 MB, DTED0 about 34 KB. Anything
    // far past the DTED2 figure is not a tile, whatever the archive claims, so a per-entry cap
    // stops a zip bomb without a legitimate tile ever reaching it.
    private const val MAX_TILE_BYTES = 96L * 1024 * 1024
    /** Whole-import ceiling. A real multi-cell region is comfortably inside this. */
    private const val MAX_IMPORT_BYTES = 8L * 1024 * 1024 * 1024
    /** Entry-count ceiling, for an archive that is small per entry but endless. */
    private const val MAX_TILES_PER_IMPORT = 4_000
    /** Never write the controller down to nothing. Filling internal storage does not just break
     *  this app — it destabilises the whole device, mid-flight if the pilot is importing then. */
    private const val FREE_SPACE_RESERVE_BYTES = 500L * 1024 * 1024

    data class ImportResult(val importedCount: Int, val error: String? = null)
    data class Region(
        val id: Long,
        val name: String,
        val importedAtMs: Long,
        val fileCount: Int,
        val totalBytes: Long,
    )

    fun dir(context: Context): File {
        wipeLegacyDirOnce(context)
        val d = File(context.filesDir, DIR_NAME)
        if (!d.exists()) d.mkdirs()
        return d
    }

    /** One-shot: the old per-region-folder layout is being retired wholesale (no migration —
     *  pilots re-import their region zips fresh against the new mechanism). */
    @Volatile private var legacyWiped = false
    private fun wipeLegacyDirOnce(context: Context) {
        if (legacyWiped) return
        legacyWiped = true
        val legacy = File(context.filesDir, LEGACY_DIR_NAME)
        if (legacy.exists()) {
            val ok = legacy.deleteRecursively()
            AppLog.i(TAG, "wiped legacy DTED dir ($LEGACY_DIR_NAME) -> $ok")
        }
    }

    /** Every tile file in the shared pool — flat, for [DtedIndex]'s elevation lookups (which
     *  don't care which region a tile came from, only where on Earth it is). Also sweeps any
     *  `pending` import row left behind by a crashed/interrupted import (see [TerrainDatabase]
     *  doc) — its partially-extracted files, if any, are harmless unreferenced leftovers.
     *
     *  ⚠ TILE FILES ONLY. This returned EVERY file in the pool, and the pool
     *  also holds the "<tile>.part" file of a tile being written (see [writeTileAtomically])
     *  and any ".part" a killed import left. A ".part" has a whole UHL header from its first
     *  80 bytes, so it was indexed as a tile, then failed at decode in flight. */
    fun listFiles(context: Context): List<File> {
        reconcileIncompleteImports(context)
        return dir(context).listFiles { f -> f.isFile && isTileName(f.name) }
            ?.sortedBy { it.name } ?: emptyList()
    }

    /** One entry per completed import ("region"), name-sorted. */
    fun listRegions(context: Context): List<Region> {
        reconcileIncompleteImports(context)
        return TerrainDatabase.get(context).terrainDao().listImports()
            .map { Region(it.id, it.displayName, it.importedAtMs, it.fileCount, it.totalBytes) }
    }

    /**
     * The imports running in THIS process. See [DtedImportTracker].
     *
     * ⚠ A "pending" ROW IS NOT ALWAYS A DEAD IMPORT. This sweep ran from
     * [listFiles] and [listRegions] and deleted every pending row. Both run DURING an import:
     * the pilot leaves Pre-Flight and comes back (renderDtedRegions), or the terrain index
     * loads cold in flight. The running import's row was deleted under it, its finishImport
     * then failed with "FOREIGN KEY constraint failed", and its tiles were later removed as
     * unreferenced. Only a row with no running import behind it is a crash leftover now.
     */
    private val tracker = DtedImportTracker()

    private fun reconcileIncompleteImports(context: Context) {
        val dao = TerrainDatabase.get(context).terrainDao()
        tracker.reconcile<ImportEntity>(
            pending = { dao.listIncompleteImports() },
            idOf = { it.id },
        ) { imp ->
            AppLog.w(TAG, "dropping incomplete import #${imp.id} \"${imp.displayName}\" (interrupted mid-import)")
            dao.deleteImportRow(imp.id)
        }
    }

    /** Deletes any tile file in the shared pool with zero remaining references — leftovers
     *  from an interrupted import or an interrupted deletion (see [TerrainDatabase] doc).
     *  Returns the number of files removed. */
    fun cleanUnreferencedTiles(context: Context): Int {
        val dao = TerrainDatabase.get(context).terrainDao()
        val pool = dir(context)
        // ⚠ NOT WHILE AN IMPORT RUNS. Its tiles are on disk before its rows are, so they look
        // unreferenced here. The Pre-Flight screen already skips this call then (the Import
        // button is disabled); this guard holds if a new caller forgets.
        val removed = tracker.ifIdle {
            val referenced = dao.allReferencedTiles().toHashSet()
            val orphaned = pool.listFiles { f -> f.isFile && f.name !in referenced } ?: emptyArray()
            var n = 0
            for (f in orphaned) if (runCatching { f.delete() }.getOrDefault(false)) n++
            n
        } ?: run {
            AppLog.i(TAG, "unreferenced tile clean-up skipped: an import is running")
            0
        }
        if (removed > 0) AppLog.i(TAG, "cleaned $removed unreferenced tile file(s)")
        return removed
    }

    /**
     * [import] on a worker thread, with both callbacks delivered on the MAIN thread.
     *
     * The import used to run synchronously in `onActivityResult`. A real region zip is tens to
     * hundreds of megabytes of decompress-and-write, i.e. tens of seconds at best — far past
     * the ANR budget — and the screen showed its previous text the whole time, because the
     * status line was only written after the call returned. Same shape as
     * [UasfmStore.downloadAsync], which is how this screen already runs its other long job.
     */
    fun importAsync(
        context: Context,
        uri: Uri,
        displayName: String,
        onProgress: (Int) -> Unit = {},
        onDone: (ImportResult) -> Unit,
    ) {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        Thread {
            val r = try {
                import(context, uri, displayName) { tiles -> main.post { onProgress(tiles) } }
            } catch (t: Throwable) {
                AppLog.w(TAG, "DTED import failed: ${t.message}")
                ImportResult(0, t.message ?: "Import failed")
            }
            main.post { onDone(r) }
        }.start()
    }

    /** Imports the picked document as a new region named after [displayName] (extension
     *  stripped): a .zip has every .dt0-.dt5 entry extracted into the shared pool
     *  (overwriting any same-named tile in place — the newest import always wins, no
     *  confirmation needed, by design). Anything that is not a .zip is refused: see
     *  [isRegionArchive].
     *  Crash-safe: the import row is inserted `pending` before any file I/O and only flipped
     *  to `complete` after every tile is on disk — see [TerrainDatabase]. */
    fun import(
        context: Context,
        uri: Uri,
        displayName: String,
        onProgress: (Int) -> Unit = {},
    ): ImportResult {
        // The name decides first. A file picker can give a zip with no name, or a name with
        // no ".zip", so the first bytes are read then: a zip starts "PK", a tile "UHL1".
        if (!isRegionArchive(displayName) && !isZipHeader(firstBytes(context, uri, 4))) {
            AppLog.w(TAG, "refusing import \"$displayName\" — not a .zip")
            return ImportResult(0, ZIP_ONLY_MESSAGE)
        }
        val regionName = sanitizeRegionName(displayName.substringBeforeLast('.'))
        val dao = TerrainDatabase.get(context).terrainDao()
        val pool = dir(context)
        // The row and the "running" mark are made as one step, so a sweep can never see this
        // pending row before it is marked running.
        val importId = tracker.begin {
            dao.insertImport(
                ImportEntity(
                    displayName = regionName,
                    importedAtMs = System.currentTimeMillis(),
                    fileCount = 0,
                    totalBytes = 0,
                    status = "pending",
                )
            )
        }
        try {
            val result = importZip(context, uri, pool, onProgress)
            if (result.tileNames.isEmpty()) {
                dao.deleteImportRow(importId) // don't leave an empty/failed region behind
                return ImportResult(0, result.error ?: "No DTED tiles found (.dt0 to .dt5)")
            }
            val totalBytes = result.tileNames.sumOf { File(pool, it).length() }
            dao.finishImport(importId, result.tileNames, totalBytes)
            DtedIndex.invalidate()
            AppLog.i(TAG, "import #$importId \"$regionName\": ${result.tileNames.size} tile(s), $totalBytes bytes")
            return ImportResult(result.tileNames.size, result.error)
        } finally {
            // In finally: an import that threw must not stay "running" for ever, or its row
            // would never be swept. The region deletes made while it ran are finished here.
            val freed = tracker.end(importId) { deferred ->
                val referenced = dao.allReferencedTiles().toHashSet()
                deferred.filter { it !in referenced }
                    .count { runCatching { File(pool, it).delete() }.getOrDefault(false) }
            }
            if (freed > 0) {
                AppLog.i(TAG, "removed $freed tile file(s) of region(s) deleted during the import")
                DtedIndex.invalidate()
            }
        }
    }

    private fun sanitizeRegionName(name: String): String {
        val cleaned = name.trim().replace(Regex("[/\\\\:*?\"<>|]"), "_")
        return cleaned.ifEmpty { "Region-${System.currentTimeMillis()}" }
    }

    private data class ExtractResult(val tileNames: List<String>, val error: String? = null)

    /**
     * Resolves one tile file INSIDE the pool, or null if the name cannot be made safe.
     *
     * A single-file import path (since removed, see [isRegionArchive]) built
     * `File(pool, displayName)` straight from the SAF display name. That name is chosen by
     * whoever authored the file, and a `/` in it walks out of the pool — the zip path had
     * always flattened separators, that one never did. Every stored name goes through here.
     *
     * Flattening separators is also what produces the intended "w101/n45.dt2" -> "w101_n45.dt2"
     * behaviour the zip import documents. The canonical-path check afterwards is belt and
     * braces: it proves the resolved file really is under the pool rather than trusting the
     * string rewriting to have caught every form.
     */
    // `internal` rather than private ONLY so DtedStorePathTest can pin it. This is a security
    // control, not a formatting helper — the same reasoning that makes OutboundLogRedactionTest
    // a test worth having. Do not widen it further.
    internal fun poolFile(pool: File, rawName: String): File? {
        val flat = rawName.replace('/', '_').replace('\\', '_').trim().trimStart('.')
        if (flat.isEmpty()) return null
        val f = File(pool, flat)
        return if (f.canonicalPath.startsWith(pool.canonicalPath + File.separator)) f else null
    }

    /** True when the name ends in a DTED tile extension, any case: what a zip entry must be
     *  to be kept, and what a pool file must be to be indexed (never a "*.part").
     *  `internal` only so DtedStorePathTest can pin it. */
    internal fun isTileName(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in TILE_EXTENSIONS

    /**
     * A region is imported as ONE .zip and nothing else (design decision).
     *
     * ⚠ A LOOSE TILE WAS ACCEPTED UNTIL THEN, AND IT LOST DATA WITH NO SIGN OF IT. A region
     * names each tile by latitude only ("n45.dt2") and keeps the longitude in the folder
     * ("w101/"). The zip path stores "w101_n45.dt2"; a tile picked by itself has no folder, so
     * every longitude's "n45.dt2" was stored under the same name and replaced the one before.
     * A controller with a region imported tile by tile showed 15 regions in Pre-Flight and
     * held 4 tiles. Nothing a pilot does by hand can put the longitude back, so the loose
     * tile is refused and the message says what to pick instead.
     */
    // `internal` only so DtedStorePathTest can pin it.
    internal fun isRegionArchive(displayName: String): Boolean =
        displayName.trim().lowercase().endsWith(".zip")

    /** True when [head] is the start of a zip archive (local file header, "PK" 3 4). */
    internal fun isZipHeader(head: ByteArray): Boolean =
        head.size >= 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() &&
            head[2] == 3.toByte() && head[3] == 4.toByte()

    /** The first [n] bytes of the picked document; fewer, or none, when it cannot be read. */
    private fun firstBytes(context: Context, uri: Uri, n: Int): ByteArray = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val buf = ByteArray(n)
            var got = 0
            while (got < n) {
                val r = input.read(buf, got, n - got)
                if (r < 0) break
                got += r
            }
            buf.copyOf(got)
        }
    }.getOrNull() ?: ByteArray(0)

    /**
     * True for a zip entry that is not a tile although its name ends like one. A zip made on a
     * Mac holds a small "._n45.dt2" beside every "n45.dt2", in a "__MACOSX" folder: the Finder's
     * own notes about the file. Kept, they doubled a region's file count and were refused one
     * by one when the tiles were opened.
     */
    internal fun isJunkEntry(entryName: String): Boolean {
        val parts = entryName.replace('\\', '/').split('/')
        return parts.any { it == "__MACOSX" } || parts.last().startsWith("._")
    }

    /** Shown after "Failed to import <name>: " on the Pre-Flight status line. */
    internal const val ZIP_ONLY_MESSAGE = "pick the region's .zip file, not a single tile"

    /** Extracts every .dt0-.dt5 entry from the zip into the shared pool, flattening each
     *  entry's path ("w101/n45.dt2" -> "w101_n45.dt2") so same-named tiles from different
     *  longitude folders don't collide with each other WITHIN this zip. Across zips, an
     *  identical flattened name is treated as the same physical tile and overwritten (the
     *  intended "duplicate imports are fine, newest wins" behavior). */
    private fun importZip(
        context: Context,
        uri: Uri,
        pool: File,
        onProgress: (Int) -> Unit = {},
    ): ExtractResult {
        val tileNames = mutableListOf<String>()
        // The extract used to have NO bound of any kind — not on entry count, not on bytes written,
        // and no check that the device could hold the result. A crafted (or simply enormous)
        // zip filled internal storage until the disk was full, which on this controller takes
        // the whole system down with it, not just this app. Three independent bounds, because
        // each catches a different shape: a zip bomb (few entries, vast output), a zip with
        // absurdly many entries, and an honest-but-too-big region on a nearly-full device.
        var written = 0L
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                ZipInputStream(input).use { zip ->
                    var entry = zip.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory && isTileName(entry.name) && !isJunkEntry(entry.name)) {
                            if (tileNames.size >= MAX_TILES_PER_IMPORT) {
                                return ExtractResult(tileNames,
                                    "Stopped at $MAX_TILES_PER_IMPORT tiles — is this a DTED region?")
                            }
                            if (pool.usableSpace < FREE_SPACE_RESERVE_BYTES) {
                                return ExtractResult(tileNames,
                                    "Stopped: the controller is running out of storage")
                            }
                            // The one resolver for a stored tile name.
                            val dest = poolFile(pool, entry.name)
                            if (dest == null) {
                                AppLog.w(TAG, "skipping zip entry with an unusable name: ${entry.name}")
                            } else {
                                // Copy through a counting limit rather than trusting the entry's
                                // declared size, which a hostile zip simply lies about.
                                val n = writeTileAtomically(dest) { out ->
                                    copyAtMost(zip, out, MAX_TILE_BYTES)
                                }
                                written += n
                                // Two entries can flatten to one name ("w101/n45.dt2" and
                                // "w101_n45.dt2"). The later one replaced the file, as between
                                // zips; the name is listed once, or the region's rows refuse
                                // the second and the whole import fails.
                                if (dest.name !in tileNames) tileNames.add(dest.name)
                                else AppLog.w(TAG, "zip entry stored over an earlier one: ${entry.name}")
                                onProgress(tileNames.size)
                                if (written > MAX_IMPORT_BYTES) {
                                    return ExtractResult(tileNames,
                                        "Stopped at ${written / (1024 * 1024)} MB — the archive is too large")
                                }
                            }
                        }
                        zip.closeEntry()
                        entry = zip.nextEntry
                    }
                }
            } ?: return ExtractResult(emptyList(), "Could not open zip")
        } catch (t: Throwable) {
            AppLog.w(TAG, "DTED zip import failed: ${t.message}")
            return ExtractResult(tileNames, "Zip import failed: ${t.message}")
        }
        return ExtractResult(tileNames)
    }

    /** Copies at most [limit] bytes, then stops. Returns what was written. A tile past the
     *  limit is truncated rather than allowed to run away; [DtedTile.open] rejects it on the
     *  next load, which is the correct outcome for a file that was never a real tile. */
    private fun copyAtMost(input: java.io.InputStream, out: java.io.OutputStream, limit: Long): Long {
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (total < limit) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), limit - total).toInt())
            if (n <= 0) break
            out.write(buf, 0, n)
            total += n
        }
        return total
    }

    /**
     * Writes one tile via a temporary file and a rename, so [dest] only ever exists as a whole
     * tile.
     *
     * Tiles used to be streamed straight onto the pooled filename. The pool is SHARED and an
     * identical name is deliberately overwritten ("newest import wins"), so a copy that died
     * part-way — the process being killed for an ANR was the likeliest cause — left a truncated
     * file where a region that is still marked `complete` expects a good tile. The pending ->
     * complete row protocol cannot catch that: the damaged tile belongs to the OLD region,
     * whose row is correct. A rename is atomic on this filesystem, so a failed import now
     * leaves the previous tile exactly as it was.
     */
    private fun writeTileAtomically(dest: File, write: (java.io.OutputStream) -> Long): Long {
        val tmp = File(dest.parentFile, dest.name + ".part")
        try {
            val n = tmp.outputStream().use { out -> write(out) }
            if (!tmp.renameTo(dest)) {
                // Same directory, so this should not happen; fall back rather than lose the
                // tile, accepting the non-atomic window in the rare case.
                tmp.copyTo(dest, overwrite = true)
            }
            return n
        } finally {
            if (tmp.exists()) runCatching { tmp.delete() }
        }
    }

    /** Deletes a region: removes its DB row and any tile file that only it referenced, leaving
     *  tiles still used by another region intact.
     *
     *  ⚠ WHILE AN IMPORT RUNS, THE FILES WAIT. "Only it referenced" is read
     *  from COMPLETE rows, and a running import has none yet. A tile that import had just
     *  written over (same name: "newest wins") was deleted here, and the import then made a
     *  row for a file that was gone. The row goes now; the files are deleted when the last
     *  import ends, and only those that no region references then. */
    fun deleteRegion(context: Context, region: Region): Boolean {
        val dao = TerrainDatabase.get(context).terrainDao()
        val pool = dir(context)
        val orphans = dao.deleteImportAndReturnOrphans(region.id)
        val now = tracker.deleteOrDefer(orphans) { name -> runCatching { File(pool, name).delete() } }
        if (now) {
            AppLog.i(TAG, "deleted region \"${region.name}\" (#${region.id}): ${orphans.size} tile(s) freed")
        } else {
            AppLog.i(TAG, "deleted region \"${region.name}\" (#${region.id}): ${orphans.size} tile file(s) " +
                "kept until the running import ends")
        }
        DtedIndex.invalidate()
        return true
    }
}

/**
 * Which imports run in this process, and the tile-file work that must wait for them.
 *
 * ONE LOCK for all of it, so each step is whole against the others: a new import's pending
 * row and its "running" mark ([begin]); the sweep of pending rows ([reconcile]); a region
 * delete's file removal ([deleteOrDefer]); and the deferred removal at the end ([end]).
 * Without it a sweep could read a row as pending, the import finish, and the sweep then
 * delete a row that had just become complete.
 *
 * Plain JVM code with the database calls passed in, so DtedImportTrackerTest runs it.
 */
internal class DtedImportTracker {
    private val lock = Any()
    private val running = HashSet<Long>()
    private val deferred = LinkedHashSet<String>()

    /** Runs [insert] (which makes the pending row) and marks its id running, as one step. */
    fun begin(insert: () -> Long): Long = synchronized(lock) { insert().also { running.add(it) } }

    /** Ends [id]. When no import is left running and tile names were deferred, [cleanUp]
     *  gets them (one time) and its result is returned; otherwise 0 and [cleanUp] not run. */
    fun end(id: Long, cleanUp: (Set<String>) -> Int): Int = synchronized(lock) {
        running.remove(id)
        if (running.isNotEmpty() || deferred.isEmpty()) return@synchronized 0
        val names = LinkedHashSet(deferred)
        deferred.clear()
        cleanUp(names)
    }

    fun isRunning(id: Long): Boolean = synchronized(lock) { id in running }

    /** Calls [drop] for each row from [pending] whose import is NOT running here: the rows
     *  a killed process left. Returns how many were dropped. */
    fun <T> reconcile(pending: () -> List<T>, idOf: (T) -> Long, drop: (T) -> Unit): Int =
        synchronized(lock) {
            val stale = pending().filter { idOf(it) !in running }
            stale.forEach(drop)
            stale.size
        }

    /** With no import running, calls [delete] for each name now and returns true. Otherwise
     *  keeps the names for [end] and returns false. */
    fun deleteOrDefer(names: Collection<String>, delete: (String) -> Unit): Boolean =
        synchronized(lock) {
            if (running.isEmpty()) { names.forEach(delete); true }
            else { deferred.addAll(names); false }
        }

    /** [block]'s result with no import running, or null (not run) while one runs. */
    fun <R> ifIdle(block: () -> R): R? = synchronized(lock) { if (running.isEmpty()) block() else null }
}
