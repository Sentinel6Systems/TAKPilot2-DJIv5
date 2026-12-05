package com.dji.sdk.sample.tak

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * The run token and the one result of a [SpeakerBroadcast] run. No SDK, no Android, so the JVM
 * tests can hold it to its contract (`SpeakerRunGateTest`).
 *
 * ⚠ **EVERY ASYNC STEP OF A BROADCAST TAKES A TOKEN AND DOES NOTHING WHEN THE TOKEN IS OLD.**
 * Before this existed, Stop silenced the speaker and set IDLE, but the readiness poll was still
 * posted and a status answer could still be in flight. When the aircraft left IN_TRANSMISSION
 * the poll called `startPlay`, and the message went out AFTER the pilot pressed Stop — up to
 * eight seconds later. A flag that one path forgets to clear does not stop this; a token that
 * every path must match does, because Stop and every new pass move it.
 *
 * ⚠ **THE RESULT FIRES EXACTLY ONE TIME, AND A STOP FIRES IT TOO.** The flight screen holds the
 * message pills' write claim until the result arrives. A stop during the upload used to make
 * every later callback a no-op, so the result never came, the claim stayed held, and every
 * later message press was dropped without a word until the screen was restarted. The same rule
 * covers the other side: a result that fires two times would release a claim that a later run
 * holds.
 */
internal class SpeakerRunGate {

    private val generation = AtomicInteger(0)

    @Volatile
    private var pending: OneShot? = null

    /** Starts a new pass, or ends the current one at a stop. Every older token is now stale. */
    fun next(): Int = generation.incrementAndGet()

    /** The token of the pass that is going on now. */
    fun peek(): Int = generation.get()

    fun isCurrent(token: Int): Boolean = generation.get() == token

    /**
     * Holds [onResult] as the result of the run that starts now, and returns the one-shot form
     * that the run must call. Call it only for a run that is ACCEPTED — a refused press must not
     * replace the result of the run that is going out.
     */
    fun open(onResult: (Boolean, String?) -> Unit): (Boolean, String?) -> Unit {
        val shot = OneShot(onResult)
        pending = shot
        return shot
    }

    /** Removes the run's result so that a stop can report it. Null when there is no run. */
    fun takePending(): ((Boolean, String?) -> Unit)? {
        val p = pending
        pending = null
        return p
    }

    /** A result that does nothing after its first call (a completion callback can fire twice). */
    class OneShot(private val target: (Boolean, String?) -> Unit) : (Boolean, String?) -> Unit {
        private val fired = AtomicBoolean(false)
        override fun invoke(ok: Boolean, why: String?) {
            if (fired.compareAndSet(false, true)) target(ok, why)
        }
    }
}
