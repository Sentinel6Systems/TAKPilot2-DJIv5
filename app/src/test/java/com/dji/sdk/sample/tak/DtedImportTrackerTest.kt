package com.dji.sdk.sample.tak

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A RUNNING IMPORT IS NOT A CRASH LEFTOVER.
 *
 * The sweep of "pending" import rows ran during imports (Pre-Flight re-rendered, or a cold
 * terrain index load) and deleted the row of the import that was still writing; finishImport
 * then failed on the foreign key. And a region delete during an import removed tiles the
 * import had just written. [DtedImportTracker] holds both rules; the database calls are
 * passed in, so these run on the JVM with a list standing in for the table.
 */
class DtedImportTrackerTest {

    @Test
    fun theSweepLeavesARunningImportAndDropsALeftOne() {
        val t = DtedImportTracker()
        val id = t.begin { 5L }
        assertTrue(t.isRunning(id))
        val dropped = mutableListOf<Long>()
        // Row 5 is this process's running import; row 7 was left by a killed process.
        t.reconcile<Long>(pending = { listOf(5L, 7L) }, idOf = { it }) { dropped += it }
        assertEquals(listOf(7L), dropped)

        // Once the import ends, its row (if still pending, e.g. it threw) is a leftover.
        t.end(id) { 0 }
        assertFalse(t.isRunning(id))
        dropped.clear()
        t.reconcile<Long>(pending = { listOf(5L) }, idOf = { it }) { dropped += it }
        assertEquals(listOf(5L), dropped)
    }

    @Test
    fun aRegionDeleteWithNoImportRunningRemovesTheFilesAtOnce() {
        val t = DtedImportTracker()
        val deleted = mutableListOf<String>()
        assertTrue(t.deleteOrDefer(listOf("a.dt2", "b.dt2")) { deleted += it })
        assertEquals(listOf("a.dt2", "b.dt2"), deleted)
    }

    @Test
    fun aRegionDeleteDuringAnImportWaitsForTheImportToEnd() {
        val t = DtedImportTracker()
        val id = t.begin { 1L }
        val deleted = mutableListOf<String>()
        assertFalse(t.deleteOrDefer(listOf("a.dt2", "b.dt2")) { deleted += it })
        assertTrue("nothing deleted while the import runs", deleted.isEmpty())

        // At the end the caller gets the names and removes those no region references then.
        // Here the import has referenced "a.dt2" (it wrote that tile again), so only "b.dt2"
        // goes.
        val referencedAfterImport = setOf("a.dt2")
        var seen: Set<String>? = null
        val freed = t.end(id) { names ->
            seen = names
            names.filter { it !in referencedAfterImport }.onEach { deleted += it }.size
        }
        assertEquals(setOf("a.dt2", "b.dt2"), seen)
        assertEquals(1, freed)
        assertEquals(listOf("b.dt2"), deleted)

        // The deferred names are handed over one time only.
        val id2 = t.begin { 2L }
        var calledAgain = false
        assertEquals(0, t.end(id2) { calledAgain = true; 0 })
        assertFalse(calledAgain)
    }

    @Test
    fun withTwoImportsTheCleanUpWaitsForTheLast() {
        val t = DtedImportTracker()
        val a = t.begin { 1L }
        val b = t.begin { 2L }
        t.deleteOrDefer(listOf("x.dt1")) { error("must not delete while imports run") }
        var ran = false
        assertEquals(0, t.end(a) { ran = true; 1 })
        assertFalse("one import still runs", ran)
        assertEquals(1, t.end(b) { ran = true; it.size })
        assertTrue(ran)
    }

    @Test
    fun theFullCleanUpDoesNotRunDuringAnImport() {
        val t = DtedImportTracker()
        assertEquals(3, t.ifIdle { 3 })
        val id = t.begin { 9L }
        assertNull(t.ifIdle { error("must not run during an import") })
        t.end(id) { 0 }
        assertEquals(4, t.ifIdle { 4 })
    }
}
