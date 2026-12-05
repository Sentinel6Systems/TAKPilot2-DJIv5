package com.dji.sdk.sample.tak

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * [CalibrationCheck]: both reads, the timeout, and the answer-once rule. The SDK and the timer
 * are fakes. Nothing here can send a calibration command: the check only reads.
 */
class CalibrationCheckTest {

    private class FakeSdk : CalibrationCheck.Sdk {
        var linked = true
        val flyingReads = mutableListOf<(Boolean?) -> Unit>()
        val motorReads = mutableListOf<(Boolean?) -> Unit>()
        override fun isLinked() = linked
        override fun readIsFlying(then: (Boolean?) -> Unit) { flyingReads += then }
        override fun readMotorsOn(then: (Boolean?) -> Unit) { motorReads += then }
    }

    private val sdk = FakeSdk()
    private val timers = mutableListOf<() -> Unit>()
    private val answers = mutableListOf<String?>()

    private val origSdk = CalibrationCheck.sdk
    private val origSchedule = CalibrationCheck.schedule

    @Before fun install() {
        CalibrationCheck.sdk = sdk
        CalibrationCheck.schedule = { _, r -> timers += r }
    }

    @After fun restore() {
        CalibrationCheck.sdk = origSdk
        CalibrationCheck.schedule = origSchedule
    }

    private fun ask(running: Boolean = false) = CalibrationCheck.ask(running) { answers += it }

    @Test
    fun `no aircraft answers at once with no read`() {
        sdk.linked = false
        ask()
        assertEquals(listOf<String?>("No aircraft."), answers)
        assertEquals(0, sdk.flyingReads.size + sdk.motorReads.size)
    }

    @Test
    fun `a running calibration answers at once with no read`() {
        ask(running = true)
        assertEquals(listOf<String?>("A calibration is running."), answers)
        assertEquals(0, sdk.flyingReads.size + sdk.motorReads.size)
    }

    @Test
    fun `landed and motors off may start`() {
        ask()
        sdk.flyingReads.single()(false)
        assertEquals(emptyList<String?>(), answers)  // waits for the second read
        sdk.motorReads.single()(false)
        assertEquals(listOf<String?>(null), answers)
    }

    @Test
    fun `motors on refuse`() {
        ask()
        sdk.motorReads.single()(true)
        sdk.flyingReads.single()(false)
        assertEquals(listOf<String?>("The motors are on. Stop the motors."), answers)
    }

    @Test
    fun `flying refuses`() {
        ask()
        sdk.flyingReads.single()(true)
        sdk.motorReads.single()(true)
        assertEquals(listOf<String?>("The aircraft is flying. Land first."), answers)
    }

    @Test
    fun `a failed read refuses`() {
        ask()
        sdk.flyingReads.single()(null)
        sdk.motorReads.single()(false)
        assertEquals(listOf<String?>("The app could not read the aircraft. Nothing started."), answers)
    }

    @Test
    fun `no answer within the budget refuses, and a late answer is ignored`() {
        ask()
        sdk.flyingReads.single()(false)
        timers.single()()
        sdk.motorReads.single()(false)
        assertEquals(listOf<String?>("The app could not read the aircraft. Nothing started."), answers)
    }

    @Test
    fun `a reply that comes twice answers once`() {
        ask()
        sdk.flyingReads.single()(false)
        sdk.motorReads.single()(false)
        sdk.motorReads.single()(true)
        timers.single()()
        assertEquals(listOf<String?>(null), answers)
    }
}
