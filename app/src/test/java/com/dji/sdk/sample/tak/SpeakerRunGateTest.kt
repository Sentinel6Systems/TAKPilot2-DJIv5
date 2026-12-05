package com.dji.sdk.sample.tak

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins [SpeakerRunGate] — the token and the one result that [SpeakerBroadcast] hangs every async
 * step on.
 *
 * SpeakerBroadcast itself is not tested here: it makes its main-thread Handler when it loads and
 * calls `MegaphoneManager` directly, and neither exists on the JVM. These tests hold the two
 * rules that [SpeakerBroadcast] depends on: an old token does nothing (a stopped message cannot
 * play), and the run's result fires one time, a stop included (the message claim is released).
 */
class SpeakerRunGateTest {

    private val results = mutableListOf<Pair<Boolean, String?>>()
    private val record: (Boolean, String?) -> Unit = { ok, why -> results += ok to why }

    @Test fun `a stop makes the token of the pass stale`() {
        val g = SpeakerRunGate()
        val pass = g.next()
        assertTrue(g.isCurrent(pass))
        g.next()                                  // the stop
        assertFalse(g.isCurrent(pass))            // the readiness poll of that pass does nothing
    }

    @Test fun `a newer pass makes the older pass stale`() {
        val g = SpeakerRunGate()
        val first = g.next()
        val repeat = g.next()
        assertFalse(g.isCurrent(first))
        assertTrue(g.isCurrent(repeat))
        assertEquals(repeat, g.peek())
    }

    @Test fun `a stop before the play reports the run one time`() {
        val g = SpeakerRunGate()
        val result = g.open(record)
        g.next()
        val stopped = g.takePending()
        stopped!!(false, SpeakerBroadcast.STOPPED)
        stopped(false, SpeakerBroadcast.STOPPED)  // a second stop answer
        result(false, "late failure")             // a stale path that slips through
        assertEquals(listOf(false to SpeakerBroadcast.STOPPED), results)
    }

    @Test fun `a stop after the play started reports nothing more`() {
        val g = SpeakerRunGate()
        val result = g.open(record)
        result(true, null)                        // the play started; the claim is released
        g.takePending()!!(false, SpeakerBroadcast.STOPPED)
        assertEquals(listOf(true to null), results)
    }

    @Test fun `the result fires one time when the SDK answers twice`() {
        val g = SpeakerRunGate()
        val result = g.open(record)
        result(false, "refused")
        result(false, "refused")                  // an SDK completion can fire twice
        assertEquals(1, results.size)
    }

    @Test fun `a take leaves nothing for a second stop`() {
        val g = SpeakerRunGate()
        g.open(record)
        g.takePending()
        assertNull(g.takePending())
    }

    @Test fun `a new run replaces the result held for the stop`() {
        val g = SpeakerRunGate()
        val firstSeen = mutableListOf<String?>()
        val first = g.open { _, why -> firstSeen += why }
        first(true, null)
        g.open(record)
        g.takePending()!!(false, SpeakerBroadcast.STOPPED)
        assertEquals(listOf<String?>(null), firstSeen)
        assertEquals(listOf(false to SpeakerBroadcast.STOPPED), results)
    }
}
