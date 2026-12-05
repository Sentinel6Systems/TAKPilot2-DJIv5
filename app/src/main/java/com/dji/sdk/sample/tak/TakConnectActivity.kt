package com.dji.sdk.sample.tak

import java.util.Locale
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.taklite.client.tak.TakManager
import com.dji.sdk.sample.R
import com.dji.sdk.sample.tak.aircraft.Calibration
import com.dji.sdk.sample.takpilot2.MaplibreStyle
import com.dji.sdk.sample.takpilot2.Units
import com.dji.sdk.sample.takpilot2.markRailItem
import com.taklite.util.AppLog

/**
 * Minimal TAK enroll + connect screen for TAKPilot2.
 *
 * Reuses taklite's TakCertEnroller (cert enrollment over HTTPS) and TakManager
 * (TLS CoT client). On success it starts a DroneTakBridge that streams the M30's
 * position to the server as an air track. This is the fast path to verify
 * drone -> CoT -> TAK end-to-end; the full QR enrollment wizard comes later.
 */
class TakConnectActivity : AppCompatActivity() {

    /** True only while code writes the battery fields for display — see the watcher in
     *  [setupBattery], which must not mistake that for the pilot typing. */
    private var suppressBatterySave = false

    /** This instance's speaker callbacks, kept so [onDestroy] can tell them apart. */
    private var speakerRecorderCb: (() -> Unit)? = null
    private var speakerBroadcastCb: (() -> Unit)? = null

    override fun onDestroy() {
        if (::airDataPanel.isInitialized) airDataPanel.release()
        // ⚠ CLEAR ONLY OUR OWN. A mode change rebuilds this screen
        // with finish() + startActivity(), so the NEW instance's onCreate sets these callbacks
        // before the OLD instance's onDestroy runs. Nulling them unconditionally left the new
        // screen's voice-message rows deaf until it was opened again.
        if (SpeakerRecorder.onChanged === speakerRecorderCb) SpeakerRecorder.onChanged = null
        if (SpeakerBroadcast.onChanged === speakerBroadcastCb) SpeakerBroadcast.onChanged = null
        if (SpeakerRecorder.recording) SpeakerRecorder.cancel()
        // The same rule for the map download's callback: only our own.
        com.dji.sdk.sample.takpilot2.CustomMapTiles.let {
            if (it.onChanged === mapDownloadCb) it.onChanged = null
        }
        // The TAK listeners went with the TAK configuration to TakServerPanel, which
        // attaches and detaches its own. This screen holds none of those — but it DOES hold
        // the avoidance one, and DjiObstacleState outlives the Activity.
        runCatching { DjiObstacleState.removeChangeListener(avoidanceListener) }
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_tak_connect)
        setupRail()

        // Menu button on the left of the action bar, on every screen you can reach from Home.
        // Returns to the home screen, same as the system back gesture — a pilot should not have
        // to learn a different way out of each screen.
        supportActionBar?.apply {
            setDisplayHomeAsUpEnabled(true)
            setHomeAsUpIndicator(R.drawable.ic_menu)
        }
        AppLog.v(TAG, "onCreate")

        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        setupSdCardSection()
        setupCalibrationSection()
        setupDroneSettings(prefs)
        setupMapDisplay()
        setupDtedSection()
        setupUasfmSection()
        setupSpeakerMessagesSection()
        setupVideoControls(prefs)

        // THE TAK AND VIDEO SERVER CONFIGURATION IS ON THIS SCREEN AGAIN (design decision),
        // in the TAK group and the Video group. Each was its own screen behind a
        // "Configure…" button while Pre-Flight was one long column. The two panels keep their
        // own code; this screen gives them its views and its resume and pause.
        // A change in a panel can change what the three generated summaries say, so each
        // panel calls back and the summaries are painted again.
        val repaintSummaries = {
            if (!isDestroyed) {
                paintVideoSummary(prefs)
                // One read of the Facts for both generated summaries.
                val facts = currentFacts(prefs)
                paintTakSummary(facts)
                paintAppModeSummary(prefs, facts)
            }
        }
        videoPanel = VideoServersPanel(this, onChanged = repaintSummaries).also { it.bind() }
        takPanel = TakServerPanel(
            this,
            onChanged = repaintSummaries,
            // The callsign can change the Broadcast ID of a video server. The cards must show
            // the new value: a card that keeps the old text writes it back at its next edit.
            onVideoIdsChanged = { videoPanel.reload() },
        ).also { it.bind() }
        // The AirData group.
        airDataPanel = AirDataPanel(this, motorsOn = { TakBridgeHolder.motorsOn() }).also { it.bind() }
        paintTakSummary()
        setupAppModeSection(prefs)
        // LAST, deliberately. Every setup above populates and enables its own fields, so a lock
        // applied before them would be undone on the way past.
        setupConfigLocks()
    }

    /**
     * THE LEFT RAIL (design decision). One section group shows at a time. The other
     * groups are GONE, not removed: every `setup…` function still finds its views, and
     * [setupConfigLocks] still runs last.
     *
     * ⚠ THE SELECTED GROUP IS KEPT IN THE INTENT, NOT IN SAVED STATE. A mode change builds
     * this screen again with [rebuildWithoutSavedState], which copies the intent and drops the
     * saved state on purpose. The intent is thus the one place that survives it, and the pilot
     * comes back to the group they changed the mode from.
     */
    private val railTabs = listOf(
        R.id.pfRailAircraft to R.id.pfTabAircraft,
        R.id.pfRailMemoryCard to R.id.pfTabMemoryCard,
        R.id.pfRailCalibration to R.id.pfTabCalibration,
        R.id.pfRailTak to R.id.pfTabTak,
        R.id.pfRailVideo to R.id.pfTabVideo,
        R.id.pfRailMapData to R.id.pfTabMapData,
        R.id.pfRailAirData to R.id.pfTabAirData,
        R.id.pfRailSpeaker to R.id.pfTabSpeaker,
        R.id.pfRailMode to R.id.pfTabMode,
    )

    private fun setupRail() {
        for ((index, tab) in railTabs.withIndex()) {
            findViewById<TextView>(tab.first).setOnClickListener {
                AppLog.v(TAG, "tap: rail item $index")
                showRailTab(index)
                // The new group starts at its top, not at the scroll position of the last one.
                findViewById<android.widget.ScrollView>(R.id.pfScroll).scrollTo(0, 0)
            }
        }
        showRailTab(intent.getIntExtra(EXTRA_RAIL_TAB, 0))
    }

    /** Shows one group and marks its rail item. An index out of range shows the first group. */
    private fun showRailTab(requested: Int) {
        val index = if (requested in railTabs.indices) requested else 0
        intent.putExtra(EXTRA_RAIL_TAB, index)
        for ((i, tab) in railTabs.withIndex()) {
            val selected = i == index
            findViewById<View>(tab.second).visibility = if (selected) View.VISIBLE else View.GONE
            // One function with the Field Guide's rail, so the two rails look the same.
            findViewById<TextView>(tab.first).markRailItem(selected)
        }
        syncCalibrationActive()
    }

    /**
     * Section 8 — ENHANCED or BASIC. The mode itself is decided on first run by
     * TAKPilot2Application, never here; this screen only offers the change.
     *
     * ⚠ **THE PASSWORD IS ON THIS CONTROL AND IN BOTH DIRECTIONS** (design decision). In
     * Basic the configuration locks take no password at all, so this is the only gate left:
     * without it, a user could reach Basic, untick a lock for free, and return to Enhanced with
     * every section editable. And Basic -> Enhanced is NOT the safe direction — it re-narrows the
     * audience, and a team that can see the video loses it — so it asks too. A deliberate
     * departure from [ConfigLock]'s own asymmetry, which holds only because locking is safe.
     *
     * ⚠ **REFUSED IN FLIGHT AND WITH A STREAM LIVE — AND CHECKED TWICE.** The transition closes a
     * socket that carries the aircraft's position, camera point and markers, not only the video
     * link: a user on the Elevated channel would lose the TRACK. The airborne flag alone
     * is not enough — a live stream must refuse it too.
     * Asked before the dialog, so nobody types a password for nothing, and again at the moment
     * of the change, so a takeoff while the dialog was open is still caught.
     */
    private fun setupAppModeSection(prefs: android.content.SharedPreferences) {
        paintAppModeSummary(prefs)
        findViewById<Button>(R.id.appModeButton).setOnClickListener {
            val target =
                if (AppMode.of(prefs) == AppMode.ENHANCED) AppMode.BASIC else AppMode.ENHANCED
            AppLog.v(TAG, "tap: Change Mode (-> $target)")
            refuseInFlightOrLive { promptForModeChange(prefs, target) }
        }
    }

    /**
     * Rebuilds this screen from the preferences alone, after a mode change.
     *
     * ⚠ **NOT `recreate()`.**
     * `recreate()` saves and RESTORES view state, as a configuration change does. The restore
     * runs after onCreate, so the radio listeners are already attached, and each radio replays
     * the OLD screen's checked state through setChecked — a GONE parent does not stop it. On the
     * way to BASIC with Server 2 active, the hidden active-server radio replayed "Server 2" and
     * its listener wrote video_active_slot=2 straight back over the transition's forced 1: LIVE
     * then published to the server BASIC hides. The return to ENHANCED was undone the same way.
     * Every control here is rebuilt from the preferences anyway, so restored view state can only
     * ever be stale: a new instance with no saved state is the whole fix. (The active-server
     * listener refuses Server 2 in BASIC as well — defence in depth.)
     *
     * A new onCreate also re-runs setupConfigLocks LAST, which is the ordering this screen
     * depends on.
     */
    private fun rebuildWithoutSavedState() {
        val fresh = android.content.Intent(intent)
        finish()
        overridePendingTransition(0, 0)
        startActivity(fresh)
        overridePendingTransition(0, 0)
    }

    /**
     * Runs [proceed] on the main thread only if no stream is live and the AIRCRAFT says it is on
     * the ground. See [AircraftFlightCheck] for why this is a fresh read and not the bridge's
     * cached HUD, which reads "grounded" on a flying aircraft whenever the flight screen has
     * stopped the bridge.
     */
    private fun refuseInFlightOrLive(proceed: () -> Unit) {
        if (modeCheckPending) return
        if (VideoStreamerHolder.isActive) {
            Toast.makeText(this, "Stop LIVE before you change the mode.", Toast.LENGTH_LONG).show()
            AppLog.i(TAG, "mode change refused: a stream is live")
            return
        }
        setModeCheckPending(true)
        AircraftFlightCheck.ask { flying ->
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                setModeCheckPending(false)
                // ⚠ THE ANSWER CAN ARRIVE AFTER THIS SCREEN HAS GONE. Showing the password
                // dialog on a destroyed activity throws
                // BadTokenException and kills the application; changing the mode from a screen
                // the pilot has left is no better. A late answer is dropped.
                // ⚠ And NOT ONLY when the screen is finishing: a child
                // screen opened during the check stays on the stack, built for the OLD mode, and
                // the rebuild puts the new Pre-Flight on top of it. So the answer is used only
                // while this screen is in front, and the pilot is told when it was not.
                if (isFinishing || !lifecycle.currentState.isAtLeast(
                        androidx.lifecycle.Lifecycle.State.RESUMED)) {
                    AppLog.i(TAG, "flying-state answer arrived after the pilot left the screen — " +
                        "the mode was not changed")
                    Toast.makeText(applicationContext, "You left Pre-Flight during the check. " +
                        "The mode was not changed.", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                when (flying) {
                    false -> proceed()
                    true -> {
                        Toast.makeText(this, "The aircraft is flying. Land before you change " +
                            "the mode.", Toast.LENGTH_LONG).show()
                        AppLog.i(TAG, "mode change refused: aircraft flying")
                    }
                    null -> {
                        Toast.makeText(this, "The app could not confirm that the aircraft is on the ground. " +
                            "The mode was not changed.", Toast.LENGTH_LONG).show()
                        AppLog.i(TAG, "mode change refused: flying state unknown")
                    }
                }
            }
        }
    }

    /** True while [AircraftFlightCheck] is answering a mode change. See [refuseInFlightOrLive]. */
    private var modeCheckPending = false

    /** The Application Mode button stays disabled for the check, so a second tap cannot start a second one. */
    private fun setModeCheckPending(pending: Boolean) {
        modeCheckPending = pending
        findViewById<Button>(R.id.appModeButton)?.isEnabled = !pending
    }

    /** The two configuration panels that were their own screens. See onCreate. */
    private lateinit var videoPanel: VideoServersPanel
    private lateinit var takPanel: TakServerPanel
    private lateinit var airDataPanel: AirDataPanel

    /** The disclosure, then the confirmation, then the one ordered transition. */
    private fun promptForModeChange(
        prefs: android.content.SharedPreferences,
        target: AppMode,
    ) {
        // Read BEFORE the change: the disclosure describes what is about to happen.
        val facts = AppModeTransition.facts(
            prefs, TakMissionManager.hasElevatedEnrollment(this), target,
            emergencyActive = TakManager.getInstance().isEmergencyBroadcastActive)
        UnlockConfirm.show(
            this,
            // ⚠ From AppModeTransition.dialogTitle, which a test holds, so a literal cannot
            // escape its own template and show the pilot raw Kotlin.
            AppModeTransition.dialogTitle(target),
            AppModeTransition.describeAudienceChange(target, facts),
            "Change Mode",
            switchLabel = "I want to change the application mode",
        ) {
            // The second check, at the moment of the change.
            refuseInFlightOrLive {
                val changed = AppModeTransition.apply(prefs, target) {
                    TakAutoConnect.dialVideoChannelIfAllowed(applicationContext)
                }
                if (changed) rebuildWithoutSavedState()
            }
        }
    }

    /** The Facts both generated summaries read, for the mode the controller is in now. */
    private fun currentFacts(prefs: android.content.SharedPreferences): AppModeTransition.Facts =
        AppModeTransition.facts(prefs, TakMissionManager.hasElevatedEnrollment(this), AppMode.of(prefs))

    /**
     * What section 8 says, GENERATED from the state — never typed. A fixed
     * "the live-video link goes only to the Elevated account's channel" is
     * false on an Enhanced controller with no Elevated account connected.
     */
    private fun paintAppModeSummary(
        prefs: android.content.SharedPreferences,
        f: AppModeTransition.Facts = currentFacts(prefs),
    ) {
        val mode = AppMode.of(prefs)
        // ⚠ Every claim about the video link is conditioned on the ADVERTISEMENT: with it off,
        // nobody gets a link, whatever the accounts — including the state BASIC itself creates
        // when the CoT named Server 2.
        val advertised = f.advertNow != null
        findViewById<TextView>(R.id.appModeSummary).text = when (mode) {
            AppMode.ENHANCED ->
                "Elevated. Two TAK accounts, two video servers, Broadcast Override. " + when {
                    !advertised -> "No video address is advertised, so no channel gets a video link."
                    f.elevatedInUse -> "The live-video link goes only to the Elevated account's channel."
                    // Not "no Elevated account": it is set up, only switched off.
                    f.elevatedEnrolled -> "The Elevated account is switched off, so the live-video " +
                        "link goes to every active channel."
                    else -> "No Elevated account is set up, so the live-video link goes to every " +
                        "active channel."
                }
            AppMode.BASIC ->
                "Basic. One TAK account and one video server. Every active channel receives " +
                    "this aircraft" +
                    (if (advertised) " and its video link." else ". No video address is advertised.") +
                    " The locks need no password."
        }
    }

    /**
     * The three lines Pre-Flight keeps of the TAK configuration.
     *
     * ⚠ **GENERATED, NEVER TYPED.** Each line is built from the live state every time this
     * screen appears, so none of them can say something the application stopped doing — which
     * is the failure mode a hand-written summary has, when the only thing tying the words to
     * the truth is a comment asking a human to remember.
     *
     * What a pilot needs before a flight is WHO this aircraft is signed in as and WHO can see
     * it. Everything that changes those answers is one tap away in [TakServerPanel].
     */
    private fun paintTakSummary(
        facts: AppModeTransition.Facts = currentFacts(getSharedPreferences(PREFS, MODE_PRIVATE)),
    ) {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val tm = TakManager.getInstance()
        val statusLine = findViewById<TextView>(R.id.takSummaryStatus) ?: return
        val channelLine = findViewById<TextView>(R.id.takSummaryChannels)
        val elevatedLine = findViewById<TextView>(R.id.takSummaryElevated)

        val user = prefs.getString(TakServerPanel.KEY_USERNAME, "") ?: ""
        val callsign = prefs.getString(TakServerPanel.KEY_CALLSIGN, "") ?: ""
        when {
            tm.isConnected -> {
                statusLine.text = "Connected as \"$user\"" +
                    if (callsign.isNotEmpty()) ". The aircraft callsign is \"$callsign\"." else "."
                statusLine.setTextColor(
                    ContextCompat.getColor(applicationContext, R.color.tp_state_go))
            }
            user.isEmpty() -> {
                statusLine.text = "No TAK server is set up. Type the server settings below."
                statusLine.setTextColor(
                    ContextCompat.getColor(applicationContext, R.color.tp_text_secondary))
            }
            else -> {
                // ⚠ "Not connected" and "not set up" are different answers and must look
                // different. An enrolled controller that cannot reach its server is a fault to
                // go and fix; an unconfigured one is a job not started.
                statusLine.text = "Not connected. Signed in as \"$user\"."
                statusLine.setTextColor(
                    ContextCompat.getColor(applicationContext, R.color.tp_state_unknown))
            }
        }

        // The channels come from the SERVER, so there is nothing to show until it answers.
        // Until then the line says that rather than showing an empty list, which would read as
        // "this aircraft reaches nobody".
        channelLine.text = if (tm.isConnected) "Reading the channels…" else ""
        if (tm.isConnected) {
            TakMissionManager.listChannels { chans ->
                val active = chans.filter { it.active }
                channelLine.text = when {
                    chans.isEmpty() -> "This server has no channels."
                    active.isEmpty() -> "No channel is active. Nobody receives this aircraft."
                    else -> "Active: " + active.joinToString(", ") { TakMissionManager.channelLabel(it) }
                }
            }
        }

        // An Elevated enrollment that is not logged out: Facts reads both.
        val enrolled = facts.elevatedEnrolled
        // ⚠ EVERY BRANCH IS CONDITIONED ON THE ADVERTISEMENT, as the Application Mode summary is. With it off no
        // channel gets a link, whatever the accounts, and the
        // two generated lines on this one screen must not disagree. From the same Facts as that summary.
        val advertised = facts.advertNow != null
        val noAdvert = "No video address is advertised."
        if (!AppMode.elevatedAccountAllowed(prefs)) {
            // ⚠ BASIC: ONE ACCOUNT, AND THE LINE SAYS WHAT THAT MEANS. Tested FIRST and never
            // keyed off the saved certificates: those survive the switch to Basic on purpose
            // (the mode is a mute, not a removal), so a summary that read them would promise a
            // split that AppModeTransition has already torn down.
            elevatedLine.text = "One TAK account. Every active channel receives this aircraft" +
                if (advertised) " and its video." else ". $noAdvert"
        } else if (enrolled && !prefs.getBoolean(TakServerPanel.KEY_CHB_ENABLED, false)) {
            // ⚠ An enrolled account that is merely switched off is NOT "no Elevated account".
            // If that line were shown for both, the video half would be true and the
            // account half would not, and a pilot reading it would go looking to enroll one.
            elevatedLine.text = if (advertised) "The Elevated account is off. The video link " +
                "goes to every active channel." else "The Elevated account is off. $noAdvert"
        } else if (enrolled) {
            elevatedLine.text = "Elevated account: reading the channels…"
            TakMissionManager.listElevatedChannels(this) { chans ->
                val active = chans?.filter { it.active }.orEmpty()
                elevatedLine.text = when {
                    active.isEmpty() -> "Elevated account: no channel is active. Nobody gets " +
                        "the video link."
                    advertised -> "Video link on: " +
                        active.joinToString(", ") { TakMissionManager.channelLabel(it) }
                    else -> "Elevated account on: " +
                        active.joinToString(", ") { TakMissionManager.channelLabel(it) } +
                        ". $noAdvert"
                }
            }
        } else {
            // No second account. Say what that MEANS rather than leaving a blank: with no
            // split, the video link rides the Standard connection and everybody in its
            // channels can play it.
            elevatedLine.text = if (advertised) "No Elevated account is set up. The video link goes to " +
                "every active channel." else "No Elevated account is set up. $noAdvert"
        }
    }

    /** Drone flight-limit fields — auto-saved as the pilot types (no submit action needed;
     *  these are just local prefs, applied to the aircraft on its next connect by
     *  FlightLimitsController, not sent anywhere from here). */
    private fun setupDroneSettings(prefs: android.content.SharedPreferences) {
        val maxAlt = findViewById<EditText>(R.id.limitMaxAltitude)
        val maxRadius = findViewById<EditText>(R.id.limitMaxRadius)
        val rthAlt = findViewById<EditText>(R.id.limitRthAltitude)

        maxAlt.setText(FlightLimitsController.savedMaxAltitudeFt(this))
        maxRadius.setText(FlightLimitsController.savedMaxRadiusFt(this))
        rthAlt.setText(FlightLimitsController.savedRthAltitudeFt(this))

        val limitsWarning = findViewById<TextView>(R.id.limitsWarning)

        /**
         * RTH ALTITUDE ABOVE MAX ALTITUDE IS A REAL CONFIGURATION, AND A BAD ONE.
         *
         * Each field is validated only against the aircraft's own accepted range (20-500m), so
         * both can be individually legal while contradicting each other. The aircraft is then
         * told to climb to an RTH height its own ceiling forbids, and what it does about that is
         * firmware's decision, not the pilot's — it may clamp, or it may refuse the climb and
         * come home low, straight through whatever the pilot set a ceiling to stay above.
         *
         * A warning rather than a block: the pilot may be mid-edit, and refusing input on the way
         * to a valid pair is its own hazard. It says what will happen and lets them fix it.
         */
        fun checkLimits() {
            val maxFt = maxAlt.text.toString().trim().toDoubleOrNull()
            val rthFt = rthAlt.text.toString().trim().toDoubleOrNull()
            if (maxFt != null && rthFt != null && rthFt > maxFt) {
                limitsWarning.text = "The return-home altitude (${rthFt.toInt()} ft) is higher than the max altitude " +
                    "(${maxFt.toInt()} ft). The aircraft cannot climb to its return-home altitude."
                limitsWarning.visibility = View.VISIBLE
            } else {
                limitsWarning.visibility = View.GONE
            }
        }

        val save = save@{
            // A reload for a different aircraft family sets the three fields one at a time.
            // A save in the middle would write two fields of the OLD family into the new one.
            if (loadingLimits) return@save
            FlightLimitsController.save(
                this, maxAlt.text.toString(), maxRadius.text.toString(), rthAlt.text.toString(),
            )
            checkLimits()
            renderAircraftValues()
        }
        listOf(maxAlt, maxRadius, rthAlt).forEach { it.doAfterTextChanged { save() } }
        // Run once on open: a contradiction saved by an earlier build must surface without the
        // pilot having to touch a field.
        checkLimits()
        recheckLimits = { checkLimits() }
        shownLimitsFamily = FlightLimitsController.family(this)

        setupBattery()
        setupStickMode()
        setupControlResponse()
        setupFailsafe()
        setupAvoidance()
        setupApplyButton()
    }

    /** True while [reloadLimitsForFamily] fills the fields. No listener saves then. */
    private var loadingLimits = false
    /** The range and cross-field check of setupDroneSettings, for a reload. */
    private var recheckLimits: (() -> Unit)? = null
    /** The aircraft family whose limits the fields show now. */
    private var shownLimitsFamily = ""

    /**
     * THE AIRCRAFT IS OF A DIFFERENT FAMILY FROM THE SET ON THE SCREEN: load its set
     * (design decision; the rules are in [FlightLimitsStore]). Called from the one-second
     * tick, so the fields follow the aircraft a moment after it connects.
     *
     * ⚠ NOTHING IS SAVED BY THE LOAD. Every listener of these controls reads [loadingLimits]
     * or `suppressBatterySave` first.
     */
    private fun reloadLimitsForFamily() {
        val f = FlightLimitsController
        shownLimitsFamily = f.family(this)
        AppLog.i(TAG, "Pre-Flight shows the limits of the '$shownLimitsFamily' family")
        loadingLimits = true
        suppressBatterySave = true
        try {
            findViewById<EditText>(R.id.limitMaxAltitude).setText(f.savedMaxAltitudeFt(this))
            findViewById<EditText>(R.id.limitMaxRadius).setText(f.savedMaxRadiusFt(this))
            findViewById<EditText>(R.id.limitRthAltitude).setText(f.savedRthAltitudeFt(this))
            findViewById<EditText>(R.id.limitLowBattery).setText(f.savedLowBatteryPct(this))
            findViewById<EditText>(R.id.limitCriticalBattery).setText(f.savedCriticalBatteryPct(this))
            findViewById<RadioGroup>(R.id.limitFailsafeGroup).check(failsafeRadioId(f.savedFailsafe(this)))
        } finally {
            loadingLimits = false
            suppressBatterySave = false
        }
        recheckLimits?.invoke()
        renderAircraftValues()
    }

    /** Battery warning/critical levels. Saved as typed, like the limits above; pushed to the
     *  aircraft only on Apply, because these decide when it comes home on its own. */
    private fun setupBattery() {
        val low = findViewById<EditText>(R.id.limitLowBattery)
        val crit = findViewById<EditText>(R.id.limitCriticalBattery)
        low.setText(FlightLimitsController.savedLowBatteryPct(this))
        crit.setText(FlightLimitsController.savedCriticalBatteryPct(this))
        val onEdit: (android.text.Editable?) -> Unit = edit@{
            // The read-back writes into these fields when the aircraft refuses the write.
            // Without this guard that write would be saved back as a pilot edit.
            if (suppressBatterySave) return@edit
            FlightLimitsController.saveBattery(
                this@TakConnectActivity, low.text.toString(), crit.text.toString())
            renderAircraftValues()
        }
        listOf(low, crit).forEach { it.doAfterTextChanged(onEdit) }
        renderLimitsReadBack()
    }

    /** Shows what the AIRCRAFT reports, not what was typed. Blank until a read-back has landed —
     *  "unknown" and "what you asked for" must not look the same. */
    private fun renderLimitsReadBack() {
        val f = FlightLimitsController
        // Metres in, feet out: the fields above take feet, so a read-back in metres would make
        // the pilot convert to check their own entry.
        fun ft(m: Int?) = m?.let { Units.feet(it.toDouble()) } ?: "—"
        val parts = listOfNotNull(
            f.aircraftMaxAltM?.let { "max altitude ${ft(it)}" },
            f.aircraftMaxRadiusM?.let { "max distance ${ft(it)}" },
            f.aircraftRthAltM?.let { "return-home altitude ${ft(it)}" },
            f.aircraftWarningPct?.let { "battery warning $it%" },
            f.aircraftCriticalPct?.let { "battery critical $it%" },
            f.aircraftFailsafe?.let { "if the signal is lost: " + failsafeWords(it) },
        )
        findViewById<TextView>(R.id.limitReadBackStatus).text =
            if (parts.isEmpty()) "" else "In the aircraft now: " + parts.joinToString(" · ")
        renderAircraftValues()

        // Once the aircraft has refused them, the two battery fields stop pretending. They are
        // left in place rather than removed: the getters still work, so the levels the aircraft
        // holds are worth showing, and an airframe that DOES accept them should get working
        // fields. A field that takes a number and silently discards it is the worst of the three.
        if (f.batteryThresholdsRefused) {
            val low = findViewById<EditText>(R.id.limitLowBattery)
            val crit = findViewById<EditText>(R.id.limitCriticalBattery)
            suppressBatterySave = true
            try {
                f.aircraftWarningPct?.let { low.setText(it.toString()) }
                f.aircraftCriticalPct?.let { crit.setText(it.toString()) }
            } finally {
                suppressBatterySave = false
            }
            for (field in listOf(low, crit)) {
                field.isEnabled = false
                field.isFocusable = false
                field.isFocusableInTouchMode = false
            }
            findViewById<TextView>(R.id.limitBatteryNotice).apply {
                visibility = View.VISIBLE
                text = "This aircraft sets its own battery levels. The app cannot change them. " +
                    "It warns at ${f.aircraftWarningPct ?: "—"}% and lands at " +
                    "${f.aircraftCriticalPct ?: "—"}%."
            }
        }
    }

    /**
     * THE AIRCRAFT'S VALUE UNDER EACH FIELD (design decision).
     *
     * The one line under Apply lists what the aircraft holds, but it is a screen away from
     * the fields, so a pilot could not compare a field with the aircraft at a glance. Each
     * field now has its own line, and the colour gives the comparison:
     *
     *  - green: the aircraft holds what the field says;
     *  - amber, with the word DIFFERENT: it holds another value. The colour alone is not
     *    enough in sunlight;
     *  - grey dash: the aircraft did not answer. ⚠ Unknown is its own state, never "same".
     *
     * An EMPTY limit field means "leave the aircraft's value alone", so its line is not
     * compared: it states the value in the plain colour.
     *
     * Called after every read-back and after every edit, so the comparison follows the typing.
     */
    private fun renderAircraftValues() {
        val f = FlightLimitsController
        fun paint(id: Int, value: String?, same: Boolean?) {
            val line = findViewById<TextView>(id) ?: return
            line.text = when {
                value == null -> "Aircraft: —"
                same == false -> "Aircraft: $value. DIFFERENT."
                else -> "Aircraft: $value"
            }
            line.setTextColor(ContextCompat.getColor(applicationContext, when {
                value == null -> R.color.tp_text_tertiary
                same == true -> R.color.tp_state_go_soft
                same == false -> R.color.tp_state_caution
                else -> R.color.tp_text_secondary
            }))
        }
        // The fields take feet and the aircraft holds metres. The comparison is in METRES,
        // the unit that is sent, so a rounding in the feet shown cannot make a false DIFFERENT.
        fun limit(lineId: Int, fieldId: Int, aircraftM: Int?) {
            val typedM = FlightLimitsController.ftToM(findViewById<EditText>(fieldId).text.toString())
            paint(lineId, aircraftM?.let { Units.feet(it.toDouble()) },
                if (aircraftM == null || typedM == null) null else typedM == aircraftM)
        }
        limit(R.id.limitMaxAltitudeAircraft, R.id.limitMaxAltitude, f.aircraftMaxAltM)
        limit(R.id.limitMaxRadiusAircraft, R.id.limitMaxRadius, f.aircraftMaxRadiusM)
        limit(R.id.limitRthAltitudeAircraft, R.id.limitRthAltitude, f.aircraftRthAltM)

        fun percent(lineId: Int, fieldId: Int, aircraftPct: Int?) {
            val typed = findViewById<EditText>(fieldId).text.toString().trim().toIntOrNull()
            paint(lineId, aircraftPct?.let { "$it%" },
                if (aircraftPct == null || typed == null) null else typed == aircraftPct)
        }
        percent(R.id.limitLowBatteryAircraft, R.id.limitLowBattery, f.aircraftWarningPct)
        percent(R.id.limitCriticalBatteryAircraft, R.id.limitCriticalBattery, f.aircraftCriticalPct)

        val stick = f.aircraftStickMode
        val stickChoice = FlightLimitsController.StickMode.values().firstOrNull { it.sdk == stick }
        paint(R.id.stickModeAircraft, stick?.let { stickChoice?.label ?: it.name },
            stick?.let { stickChoice == f.savedStickMode(this) })

        val failsafe = f.aircraftFailsafe
        val failsafeChoice = FlightLimitsController.Failsafe.values().firstOrNull { it.sdk == failsafe }
        paint(R.id.limitFailsafeStatus,
            failsafe?.let { failsafeWords(it) },
            failsafe?.let { failsafeChoice == f.savedFailsafe(this) })
    }

    /** The signal-loss behaviour the aircraft holds, in the words on the three buttons of the
     *  group, not the controller's longer labels. A value with no button is its SDK name. */
    private fun failsafeWords(sdk: dji.sdk.keyvalue.value.flightcontroller.FailsafeAction): String =
        when (FlightLimitsController.Failsafe.values().firstOrNull { it.sdk == sdk }) {
            FlightLimitsController.Failsafe.GO_HOME -> "Return Home"
            FlightLimitsController.Failsafe.HOVER -> "Hover"
            FlightLimitsController.Failsafe.LAND -> "Land"
            null -> sdk.name.replace('_', ' ').lowercase()
        }

    /** The radio button of one signal-loss behaviour. */
    private fun failsafeRadioId(f: FlightLimitsController.Failsafe): Int = when (f) {
        FlightLimitsController.Failsafe.GO_HOME -> R.id.failsafeGoHome
        FlightLimitsController.Failsafe.HOVER -> R.id.failsafeHover
        FlightLimitsController.Failsafe.LAND -> R.id.failsafeLand
    }

    /**
     * WHICH AIRCRAFT THESE SETTINGS GO TO. From the product type the SDK holds, as the Home
     * screen reads it, and the profile name when the aircraft is one this application knows.
     *
     * ⚠ NOT FROM ActiveAircraft ALONE: that keeps its profile after a disconnect on purpose,
     * so it would go on naming an aircraft that is switched off.
     */
    private fun renderAircraftLine() {
        val line = findViewById<TextView>(R.id.pfAircraftLine) ?: return
        val type = if (DjiSdkBridge.isProductConnected) runCatching {
            dji.v5.manager.KeyManager.getInstance().getValue(
                dji.sdk.keyvalue.key.KeyTools.createKey(dji.sdk.keyvalue.key.ProductKey.KeyProductType))
        }.getOrNull() else null
        // The limits on this page are those of this aircraft's family. See FlightLimitsStore.
        FlightLimitsController.noteProductType(this, type?.name)
        if (FlightLimitsController.family(this) != shownLimitsFamily) reloadLimitsForFamily()
        val set = FlightLimitsController.familyName(this).let {
            if (it.isEmpty()) "" else " These are the settings for the $it."
        }
        val choice = com.dji.sdk.sample.tak.aircraft.AircraftProfiles.choose(type?.name, null)
        val active = com.dji.sdk.sample.tak.aircraft.ActiveAircraft
        val (text, colour) = when (choice.match) {
            com.dji.sdk.sample.tak.aircraft.AircraftProfiles.Match.NOT_ANSWERED ->
                "No aircraft is connected. The settings are saved. The app sends them when the " +
                    "aircraft connects.$set" to R.color.tp_text_secondary
            com.dji.sdk.sample.tak.aircraft.AircraftProfiles.Match.UNKNOWN ->
                "Unknown aircraft ($type) connected.$set" to R.color.tp_state_caution
            else -> {
                val name = if (active.match ==
                    com.dji.sdk.sample.tak.aircraft.AircraftProfiles.Match.KNOWN)
                    active.profile.cotSensorModel else type.toString()
                "$name connected.$set" to R.color.tp_state_go_soft
            }
        }
        line.text = text
        line.setTextColor(ContextCompat.getColor(applicationContext, colour))
    }

    /**
     * Control response. Applies on selection rather than on the Apply button: it is a camera-feel
     * setting the pilot wants to try, not a flight limit, and waiting for Apply to feel it would
     * make it hard to compare the two.
     */
    private fun setupControlResponse() {
        val group = findViewById<RadioGroup>(R.id.controlResponseGroup)
        group.check(
            if (ControlResponse.saved(this) == ControlResponse.Mode.PRECISION)
                R.id.controlResponsePrecision else R.id.controlResponseNormal
        )
        renderControlResponse()
        group.setOnCheckedChangeListener { _, id ->
            val mode = if (id == R.id.controlResponsePrecision) ControlResponse.Mode.PRECISION
                       else ControlResponse.Mode.NORMAL
            ControlResponse.save(this, mode)
            ControlResponse.apply(this) { runOnUiThread { renderControlResponse() } }
        }
    }

    /** What the GIMBAL reports holding. Blank until a read-back lands. */
    private fun renderControlResponse() {
        val v = ControlResponse.aircraftPitchSpeed
        findViewById<TextView>(R.id.controlResponseStatus).text =
            if (v == null) "" else "Aircraft: speed $v"
    }

    private fun setupStickMode() {
        val group = findViewById<RadioGroup>(R.id.stickModeGroup)
        fun idFor(m: FlightLimitsController.StickMode) = when (m) {
            FlightLimitsController.StickMode.MODE_1 -> R.id.stickMode1
            FlightLimitsController.StickMode.MODE_2 -> R.id.stickMode2
            FlightLimitsController.StickMode.MODE_3 -> R.id.stickMode3
        }
        group.check(idFor(FlightLimitsController.savedStickMode(this)))
        group.setOnCheckedChangeListener { _, checkedId ->
            val choice = when (checkedId) {
                R.id.stickMode1 -> FlightLimitsController.StickMode.MODE_1
                R.id.stickMode3 -> FlightLimitsController.StickMode.MODE_3
                else -> FlightLimitsController.StickMode.MODE_2
            }
            FlightLimitsController.saveStickMode(this, choice)
            renderAircraftValues()
            AppLog.i(TAG, "stick mode selected: ${choice.label} (sent on Apply)")
        }
    }

    /**
     * Pushes everything in this section to the aircraft now, and reads it back.
     *
     * The button disables for the duration. Without that a pilot can queue a second push on top
     * of a running one, and the SDK's callbacks then interleave in an order nobody can reason
     * about — for settings that decide when the aircraft flies itself home.
     */
    private fun setupApplyButton() {
        // TWO BUTTONS, ONE ACTION (design decision): one at the top of the Aircraft group,
        // where a pilot sees it, and one after the last value it sends. Both are disabled for
        // the whole send, so a touch on one cannot start a second send from the other.
        val lower = findViewById<Button>(R.id.limitApplyButton)
        val top = findViewById<Button>(R.id.limitApplyButtonTop)
        val buttons = listOf(lower, top)
        val bar = findViewById<android.widget.ProgressBar>(R.id.limitApplyProgress)
        val status = findViewById<TextView>(R.id.limitApplyStatus)
        fun say(text: String, colour: Int) {
            status.text = text
            status.setTextColor(ContextCompat.getColor(applicationContext, colour))
        }
        val start = View.OnClickListener { touched ->
            AppLog.v(TAG, "tap: Apply to Aircraft")
            // The progress bar, the result and the read-back are at the LOWER button. A touch
            // on the top one moves the page there, so the pilot sees the send happen.
            if (touched === top) {
                val scroll = findViewById<android.widget.ScrollView>(R.id.pfScroll)
                val where = android.graphics.Rect()
                lower.getDrawingRect(where)
                scroll.offsetDescendantRectToMyCoords(lower, where)
                val gap = (12 * resources.displayMetrics.density).toInt()
                scroll.smoothScrollTo(0, (where.top - gap).coerceAtLeast(0))
            }
            buttons.forEach { it.isEnabled = false }
            bar.visibility = View.VISIBLE
            bar.progress = 0
            FlightLimitsController.applyToAircraft(
                this,
                onProgress = { done, total, name ->
                    bar.max = total
                    bar.progress = done
                    say("Sending $done of $total: $name…", R.color.tp_text_tertiary)
                },
                onDone = { ok, summary ->
                    buttons.forEach { it.isEnabled = true }
                    bar.visibility = View.GONE
                    // The apply finished and something did not take. That is an answer,
                    // so it is caution — unknown is for "the aircraft never replied".
                    say(summary, if (ok) R.color.tp_state_go else R.color.tp_state_caution)
                    renderLimitsReadBack()
                },
            )
        }
        buttons.forEach { it.setOnClickListener(start) }
    }


    /** Codec and TCP transport are part of WHAT the stream is — the wrong codec breaks playback
     *  outright for some viewers, so they lock with the server fields. The quality profile stays
     *  live; it is an in-flight choice about bandwidth, not part of what the stream IS. The two
     *  codec RadioButtons are listed individually because disabling a RadioGroup does not
     *  disable its children. */
    /**
     * ⚠ EMPTY ON PURPOSE. The video configuration fields moved to [VideoServersPanel], so
     * there is nothing on THIS screen for the generic lock to disable. The lock still does its
     * two jobs: `afterChange` stops the active-server toggle taking touches, and the servers
     * screen reads `video_config_locked` when it opens.
     */
    private val videoLockedFields = emptyList<Int>()
    // ⚠ videoServer1/videoServer2 are NOT in that list, and this is deliberate. applyLock dims
    // to 45%, which on a radio button greys the DOT as well as the label — and the dot is the
    // one thing a pilot must be able to read while locked: which server the video is going to.
    // The toggle is locked by lockVideoServerToggle instead: full contrast, no touch response.

    /**
     * Per-section locks over settings that are painful to get wrong and rarely need changing.
     *
     * Unlocking asks for a password; locking does not. The asymmetry is deliberate — locking is
     * the safe direction, and gating it would only train people to dismiss dialogs.
     */
    /** THE TWO BATTERY PERCENTAGES ONLY. The numeric limit fields stay editable: editing one
     *  only saves it locally, and nothing reaches the aircraft without Apply or a connect.
     *
     *  ⚠ THE STICK MODE AND THE SIGNAL-LOSS BEHAVIOUR ARE NOT ON THIS LIST. The checkbox says
     *  "Lock battery levels", and it once locked three unrelated groups — a control that does
     *  more than its label says is a control a pilot cannot reason about. This lock's scope is
     *  the battery levels, exactly the two percentages.
     *
     *  ⚠ APPLY IS NOT ON THIS LIST. The lock guards what the configuration IS, not what you do
     *  with it. A locked, known-good configuration must still be pushable to a freshly connected
     *  aircraft — needing to re-send it is exactly when a pilot must not be fighting a lock. */
    private val aircraftLockedFields = listOf(
        R.id.limitLowBattery, R.id.limitCriticalBattery,
    )

    // ======================= 7. SPEAKER MESSAGES =======================
    //
    // Recording belongs on the ground, not over live video, so the flight panel carries only the
    // three fire buttons and this screen carries everything that makes them.
    //
    // ⚠ NO CONFIG LOCK ON THIS SECTION, deliberately. The three configuration locks guard aircraft
    // CONFIGURATION; a message is CONTENT, and locking it would stop a pilot re-recording in
    // the field, which is the point of the feature. Delete asks for confirmation instead — the
    // right speed bump for the one action that cannot be undone.

    private val speakerRowIds = listOf(
        // name, status, record, play, delete
        arrayOf(R.id.speakerMsg1Name, R.id.speakerMsg1Status, R.id.speakerMsg1Record,
            R.id.speakerMsg1Play, R.id.speakerMsg1Delete, R.id.speakerMsg1Export,
            R.id.speakerMsg1Import),
        arrayOf(R.id.speakerMsg2Name, R.id.speakerMsg2Status, R.id.speakerMsg2Record,
            R.id.speakerMsg2Play, R.id.speakerMsg2Delete, R.id.speakerMsg2Export,
            R.id.speakerMsg2Import),
        arrayOf(R.id.speakerMsg3Name, R.id.speakerMsg3Status, R.id.speakerMsg3Record,
            R.id.speakerMsg3Play, R.id.speakerMsg3Delete, R.id.speakerMsg3Export,
            R.id.speakerMsg3Import),
    )

    private fun setupSpeakerMessagesSection() {
        for ((i, ids) in speakerRowIds.withIndex()) {
            val slot = i + 1
            val name = findViewById<android.widget.EditText>(ids[0])
            name.setText(SpeakerMessages.label(this, slot))
            // Saved as it is typed, like the limit fields. Upper-cased and capped by the store,
            // because the label is a pill face and the pill is 78dp wide.
            name.doAfterTextChanged { e ->
                SpeakerMessages.saveLabel(this@TakConnectActivity, slot, e?.toString() ?: "")
            }

            findViewById<android.widget.Button>(ids[2]).setOnClickListener {
                onRecordTapped(slot)
            }
            findViewById<android.widget.Button>(ids[3]).setOnClickListener {
                onSendTapped(slot)
            }
            findViewById<android.widget.Button>(ids[4]).setOnClickListener {
                confirmDeleteMessage(slot)
            }
            findViewById<TextView>(ids[5]).setOnClickListener { onExportTapped(slot) }
            findViewById<TextView>(ids[6]).setOnClickListener { onImportTapped(slot) }
        }
        speakerRecorderCb = { runOnUiThread { renderSpeakerMessages() } }
        speakerBroadcastCb = { runOnUiThread { renderSpeakerMessages() } }
        SpeakerRecorder.onChanged = speakerRecorderCb
        SpeakerBroadcast.onChanged = speakerBroadcastCb
        renderSpeakerMessages()
    }

    private fun renderSpeakerMessages() {
        for ((i, ids) in speakerRowIds.withIndex()) {
            val slot = i + 1
            val status = findViewById<TextView>(ids[1]) ?: continue
            val record = findViewById<android.widget.Button>(ids[2])
            val play = findViewById<android.widget.Button>(ids[3])
            val delete = findViewById<android.widget.Button>(ids[4])
            val recordingThis = SpeakerRecorder.recording && SpeakerRecorder.slot == slot
            val message = SpeakerMessages.saved(this, slot)

            // Clears any red refusal text from a previous import attempt.
            status.setTextColor(androidx.core.content.ContextCompat.getColor(
                this, R.color.tp_text_tertiary))
            status.text = when {
                recordingThis -> "Recording…  %.1f s".format(SpeakerRecorder.elapsedMs / 1000.0)
                message == null -> "Not recorded."
                else -> "%.1f s · %d KB".format(
                    message.durationMs / 1000.0, message.bytes / 1024)
            }
            // A changing label is right HERE and wrong on the flight screen: this is an action in
            // progress, not a state pill, and the rule against changing labels is about the latter.
            record.text = if (recordingThis) "Stop" else if (message == null) "Record" else "Re-record"
            record.isEnabled = !SpeakerRecorder.recording || recordingThis
            play.isEnabled = message != null && !SpeakerRecorder.recording
            delete.isEnabled = message != null && !SpeakerRecorder.recording
        }
    }

    private fun speakerStatus(text: String) {
        findViewById<TextView>(R.id.speakerMsgStatus)?.text = text
    }

    private fun onRecordTapped(slot: Int) {
        if (SpeakerRecorder.recording) {
            SpeakerRecorder.stop { durationMs, bytes, ok ->
                val take = SpeakerRecorder.lastTake()
                val stored = ok && take != null &&
                    SpeakerMessages.store(this, slot, take, durationMs)
                runOnUiThread {
                    speakerStatus(
                        if (stored) "Message $slot recorded, %.1f s.".format(durationMs / 1000.0)
                        else "That recording was too short to keep.")
                    renderSpeakerMessages()
                }
            }
            return
        }
        // ⚠ A DENIED RECORD_AUDIO GIVES SILENCE WITH NO ERROR — the pilot would only find out
        // when the message they thought they made turns out to be nothing. Ask before recording,
        // and refuse this press rather than raising a dialog over one.
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(
            this, android.Manifest.permission.RECORD_AUDIO
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!granted) {
            androidx.core.app.ActivityCompat.requestPermissions(
                this, arrayOf(android.Manifest.permission.RECORD_AUDIO), REQ_MIC_PREFLIGHT)
            speakerStatus("Allow the microphone, then touch Record again.")
            return
        }
        SpeakerRecorder.start(this, slot) { ok, why ->
            runOnUiThread {
                speakerStatus(if (ok) "Speak now. Touch Stop when you are finished."
                              else "Could not record: ${why ?: "the microphone did not open"}")
                renderSpeakerMessages()
            }
        }
    }

    private fun onSendTapped(slot: Int) {
        speakerStatus("Sending message $slot to the aircraft…")
        SpeakerBroadcast.play(this, slot) { ok, why ->
            runOnUiThread {
                // A run that was stopped or reset reports STOPPED. This screen has no Stop, so
                // that comes only from the flight screen's reset; it is not a refusal, and the
                // status line keeps its text rather than show a new one.
                if (!ok && why == SpeakerBroadcast.STOPPED) return@runOnUiThread
                speakerStatus(if (ok) "Playing message $slot on the aircraft."
                              else "The message was not sent: ${why ?: "refused"}")
            }
        }
    }

    /**
     * The slot a file picker is working on.
     *
     * ⚠ PERSISTED, NOT HELD IN MEMORY. The Storage Access Framework hands back a Uri and nothing
     * else — no extras survive the round trip — and this Activity can be destroyed while the
     * picker is in front of it. A slot held only in a field comes back null and the import lands
     * in the wrong place, or nowhere.
     */
    private var pendingMessageSlot: Int
        get() = getSharedPreferences(PREFS, MODE_PRIVATE).getInt("msg_pending_slot", 0)
        set(v) { getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putInt("msg_pending_slot", v).apply() }

    private fun onExportTapped(slot: Int) {
        if (SpeakerMessages.saved(this, slot) == null) {
            speakerStatus("Record message $slot before you export it.")
            return
        }
        pendingMessageSlot = slot
        startActivityForResult(
            Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/octet-stream"
                putExtra(Intent.EXTRA_TITLE, SpeakerMessages.bundleName(this@TakConnectActivity, slot))
            }, REQUEST_CODE_MSG_EXPORT)
    }

    private fun onImportTapped(slot: Int) {
        pendingMessageSlot = slot
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }, REQUEST_CODE_MSG_IMPORT)
    }

    private fun onMessageExportPicked(uri: Uri) {
        val slot = pendingMessageSlot
        if (slot !in SpeakerMessages.SLOTS) return
        speakerStatus("Exporting message $slot…")
        // Off the main thread — small files, but the pattern is the pattern.
        Thread {
            // ⚠ NOT AN ELVIS. exportTo returns NULL FOR SUCCESS, so `?.use { … } ?: "failed"`
            // turns every success into a failure — the stream being null and the export
            // succeeding both produce null and become indistinguishable. That exact mistake made
            // a working import report a failure and skip its own success path.
            val stream = try { contentResolver.openOutputStream(uri) } catch (t: Throwable) { null }
            val why = if (stream == null) "Could not open that location"
                      else stream.use { SpeakerMessages.exportTo(this, slot, it) }
            runOnUiThread {
                speakerStatus(why ?: "Message $slot exported. Copy it to another controller " +
                    "and import it there.")
            }
        }.start()
    }

    private fun onMessageImportPicked(uri: Uri) {
        val slot = pendingMessageSlot
        if (slot !in SpeakerMessages.SLOTS) return
        speakerStatus("Importing into message $slot…")
        Thread {
            // See the note in onMessageExportPicked: null means SUCCESS here, not "no stream".
            val stream = try { contentResolver.openInputStream(uri) } catch (t: Throwable) { null }
            val why = if (stream == null) "Could not open that file"
                      else stream.use { SpeakerMessages.importFrom(this, slot, it) }
            runOnUiThread {
                if (why == null) {
                    // The label came from the bundle — put it in the field the pilot sees.
                    findViewById<android.widget.EditText>(speakerRowIds[slot - 1][0])
                        ?.setText(SpeakerMessages.label(this, slot))
                    speakerStatus("Message $slot imported.")
                } else {
                    // ⚠ THE REFUSAL GOES WHERE THE PILOT IS LOOKING. It used to go only to
                    // the one status line at the BOTTOM of section 7 — below slot 3, on a
                    // scrolling form — so importing into slot 1 put the reason two rows off the
                    // screen and it read as a silent failure. A refusal
                    // the pilot cannot see is the same as no refusal at all.
                    findViewById<TextView>(speakerRowIds[slot - 1][1])?.apply {
                        text = why
                        setTextColor(androidx.core.content.ContextCompat.getColor(
                            this@TakConnectActivity, R.color.tp_btn_danger_dialog))
                    }
                    speakerStatus(why)
                    // And a dialog, because an import is a deliberate act with a file the
                    // pilot chose: they are entitled to be told plainly that it was rejected.
                    androidx.appcompat.app.AlertDialog.Builder(this, R.style.TakDialogTheme)
                        .setTitle("Message $slot not imported")
                        .setMessage("$why\n\nYou can import only a .tp2msg file that TAKPilot2 " +
                            "exported. The speaker cannot play other audio " +
                            "files.")
                        .setPositiveButton("OK", null)
                        .show()
                }
                renderSpeakerMessages()
            }
        }.start()
    }

    private fun confirmDeleteMessage(slot: Int) {
        androidx.appcompat.app.AlertDialog.Builder(this, R.style.TakDialogTheme_Destructive)
            .setTitle("Delete message $slot?")
            .setMessage("This removes the recording from this controller. There is no other copy. " +
                "You cannot get it back.")
            .setPositiveButton("Delete") { _, _ ->
                SpeakerMessages.delete(this, slot)
                speakerStatus("Message $slot deleted.")
                renderSpeakerMessages()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /**
     * ⚠ ONE IMPLEMENTATION, IN [ConfigLock]. The two private methods that
     * used to live here moved there when [TakServerPanel] took the TAK configuration and
     * needed the same lock. Both of its rules — locked is not hidden, and a control whose state
     * IS its tick must not be dimmed — came from real faults, and a second copy is how one
     * screen keeps them while the other quietly stops.
     */
    private fun setupConfigLocks() {
        ConfigLock.install(
            this, R.id.limitBatteryLock, KEY_AIRCRAFT_LOCKED, aircraftLockedFields,
            "Unlock battery levels?",
            "These levels set when the aircraft warns you and when it lands by itself. A wrong " +
                "level can make the aircraft land far from you.",
        )
        // ⚠ The TAK lock is NOT here any more — it went with the fields it guards, to
        // TakServerPanel. Nothing of the TAK configuration stayed on
        // this screen, so there is nothing left for it to protect. The video lock DID stay,
        // because the active-server toggle it also guards stayed.
        ConfigLock.install(
            this, R.id.videoLockConfig, KEY_VIDEO_LOCKED, videoLockedFields,
            "Unlock video server settings?",
            "The lock prevents an accidental change to video settings that work. " +
                "A wrong setting can stop the video to your team.",
            // The toggle is a radio button pair built in the layout, but it must not be dimmed
            // — see the note on videoLockedFields.
            // The server cards are on this page now, and they lock and unlock in place.
            afterChange = {
                lockVideoServerToggle(it)
                videoPanel.applyLock(it)
            },
        )
    }


    /**
     * Obstacle-avoidance toggles.
     *
     * Different in kind from the limits above: those are offered to the aircraft, these are
     * ENFORCED on it at every connect (see [DjiObstacleState.applyAtConnect]). The status line
     * therefore reports what the AIRCRAFT currently says, not what the checkbox says — the whole
     * hazard being addressed is a pilot who believes avoidance is on because a box is ticked.
     */
    /**
     * The avoidance section — A MIRROR, NOT A CONTROL.
     *
     * It had three check boxes and wrote a selection to the aircraft at every connect. All of
     * that is gone. The reasons are in [DjiObstacleState]'s own note; the short version is that
     * the one API it used is REJECTED by this airframe, which made the write blind, and that
     * these settings live in the AIRCRAFT with DJI Pilot 2 already on this controller to set
     * them properly.
     *
     * ⚠ WHAT MUST NOT BE LOST IS THE READING. The incident this pattern came from was
     * not really about enforcement — it was about a screen showing a protection the aircraft
     * did not have. So the state still appears here, sourced from the aircraft every connect,
     * and an unread value says "not available" rather than quietly looking like "off".
     */
    private fun setupAvoidance() {
        renderAvoidance()
        // The reads land on DJI's callback thread and arrive after this screen is built.
        DjiObstacleState.addChangeListener(avoidanceListener)
    }

    /** Held as a field so it can be REMOVED. A lambda created at the call site is a new
     *  object every time and could never be unregistered — which is how a listener list leaks
     *  a dead Activity. */
    private val avoidanceListener: () -> Unit = { runOnUiThread { renderAvoidance() } }

    private fun renderAvoidance() {
        val o = DjiObstacleState
        tile(R.id.avoidTileOverall, "Avoidance", o.overallAvoidance)
        tile(R.id.avoidTileDownward, "Downward", o.downwardAvoidance)
        tile(R.id.avoidTileVision, "Vision positioning", o.visionPositioning)
        tile(R.id.avoidTilePrecision, "Precision landing", o.precisionLanding)
        tile(R.id.avoidTileRth, "RTH avoidance", o.rthAvoidance)

        // The conclusion in words, under the tiles, in the colour of its state.
        val cushion = o.cushionedLanding
        val braking = o.downwardBrakingM?.let {
            // Feet first: every other distance on this page is in feet.
            " Downward braking distance: %.1f ft (%.1f m).".format(it * Units.FEET_PER_METER, it)
        } ?: ""
        findViewById<TextView>(R.id.avoidStatus)?.apply {
            text = when (cushion) {
                true -> "The aircraft slows down before it touches the ground."
                false -> "⚠ The aircraft does NOT slow down before it touches the ground."
                null -> "The app does not know if the aircraft slows down before it touches the ground."
            } + braking
            setTextColor(ContextCompat.getColor(applicationContext, when (cushion) {
                true -> R.color.tp_state_go_soft
                false -> R.color.tp_state_danger
                null -> R.color.tp_state_unknown
            }))
        }
    }

    /**
     * One tile of the obstacle readout: the name, and below it what the AIRCRAFT reports.
     *
     * ⚠ THREE STATES, NEVER TWO. "ON", "OFF" and "Not available" are different facts, in three
     * colours. An unread value must not look like "off", and it must not look like "it is
     * coming": for some of these settings nothing can read it on this aircraft.
     */
    private fun tile(id: Int, name: String, value: Boolean?) {
        val view = findViewById<TextView>(id) ?: return
        val state = when (value) {
            true -> "ON"
            false -> "OFF"
            null -> "Not available"
        }
        val colour = ContextCompat.getColor(applicationContext, when (value) {
            true -> R.color.tp_state_go
            false -> R.color.tp_state_danger
            null -> R.color.tp_state_unknown
        })
        view.text = android.text.SpannableString("$name\n$state").apply {
            val from = name.length + 1
            setSpan(android.text.style.ForegroundColorSpan(colour), from, length, 0)
            setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), from, length, 0)
            setSpan(android.text.style.RelativeSizeSpan(1.2f), from, length, 0)
        }
    }

    private fun setupFailsafe() {
        val group = findViewById<RadioGroup>(R.id.limitFailsafeGroup)
        val status = findViewById<TextView>(R.id.limitFailsafeStatus)

        group.check(failsafeRadioId(FlightLimitsController.savedFailsafe(this)))

        // This line is the AIRCRAFT'S VALUE now, painted by renderAircraftValues. It was a
        // sentence that sent the pilot to the Debug Log, from before the setting was read back.

        group.setOnCheckedChangeListener { _, checkedId ->
            val choice = when (checkedId) {
                R.id.failsafeHover -> FlightLimitsController.Failsafe.HOVER
                R.id.failsafeLand -> FlightLimitsController.Failsafe.LAND
                else -> FlightLimitsController.Failsafe.GO_HOME
            }
            if (loadingLimits) return@setOnCheckedChangeListener
            AppLog.i("TP2Limits", "signal-loss failsafe set to '${choice.label}' (applies on next connect)")
            FlightLimitsController.saveFailsafe(this, choice)
            renderAircraftValues()
        }
    }

    /**
     * The style of the small map on the flight screen.
     *
     * STREET AND HYBRID SAVE WHEN THEY ARE TOUCHED (design decision). They had to wait
     * for a "Save Map Display" button, the only setting on Pre-Flight that did, and a pilot
     * who did not touch it flew with the old map.
     *
     * CUSTOM needs an address. The field and its button show only while Custom is selected,
     * and the address is checked BEFORE it is saved: an http:// address, or one with no
     * {z}/{x}/{y}, saved without a word and then showed as a blank map on the flight screen.
     * A touch on Custom with a good address already in the field saves at once. With no good
     * address, the selection is NOT saved until the button is touched, and the line says so.
     */
    private fun setupMapDisplay() {
        val group = findViewById<RadioGroup>(R.id.mapStyleGroup)
        val customUrl = findViewById<EditText>(R.id.mapCustomUrl)
        val block = findViewById<View>(R.id.mapCustomBlock)
        val status = findViewById<TextView>(R.id.mapStatus)

        fun say(text: String, problem: Boolean = false) {
            status.text = text
            status.setTextColor(ContextCompat.getColor(applicationContext,
                if (problem) R.color.tp_state_caution else R.color.tp_text_secondary))
        }
        fun saveCustom(): Boolean {
            val problem = MaplibreStyle.validateCustomUrl(customUrl.text.toString())
            if (problem != null) {
                say("Custom is not saved. $problem", problem = true)
                return false
            }
            MaplibreStyle.saveStyleChoice(this, "custom", customUrl.text.toString())
            say("Saved: Custom.")
            return true
        }

        // Fill BEFORE the listener is attached, so the fill is not taken for a touch.
        val saved = MaplibreStyle.savedStyleChoice(this)
        when (saved) {
            "street" -> group.check(R.id.mapStyleStreet)
            "custom" -> group.check(R.id.mapStyleCustom)
            else -> group.check(R.id.mapStyleHybrid)
        }
        customUrl.setText(MaplibreStyle.savedCustomUrl(this))
        block.visibility = if (saved == "custom") View.VISIBLE else View.GONE
        say("")

        group.setOnCheckedChangeListener { _, id ->
            block.visibility = if (id == R.id.mapStyleCustom) View.VISIBLE else View.GONE
            when (id) {
                // The saved address stays as it is: a half-typed one is not written.
                R.id.mapStyleStreet -> {
                    MaplibreStyle.saveStyleChoice(this, "street", MaplibreStyle.savedCustomUrl(this))
                    say("Saved: Street.")
                }
                R.id.mapStyleHybrid -> {
                    MaplibreStyle.saveStyleChoice(this, "hybrid", MaplibreStyle.savedCustomUrl(this))
                    say("Saved: Hybrid.")
                }
                else -> if (MaplibreStyle.validateCustomUrl(customUrl.text.toString()) == null) {
                    saveCustom()
                } else {
                    say("Custom is not saved yet. Type the address of your map server, " +
                        "then touch Save Map Address.", problem = true)
                }
            }
        }

        findViewById<Button>(R.id.mapDisplaySaveButton).setOnClickListener {
            AppLog.v(TAG, "tap: Save Map Address")
            saveCustom()
        }
        setupMapDownload()
    }

    /**
     * Says again that Custom is not saved, when that is the state. The line is set by a touch,
     * and a screen that Android builds again keeps the selection and the typed address but
     * not the line: seen on the controller with a typed address and an empty line.
     */
    private fun remindCustomNotSaved() {
        val group = findViewById<RadioGroup>(R.id.mapStyleGroup) ?: return
        if (group.checkedRadioButtonId != R.id.mapStyleCustom) return
        val typed = findViewById<EditText>(R.id.mapCustomUrl).text.toString().trim()
        if (MaplibreStyle.savedStyleChoice(this) == "custom" &&
            MaplibreStyle.savedCustomUrl(this) == typed) return
        findViewById<TextView>(R.id.mapStatus)?.apply {
            text = "Custom is not saved yet. Touch Save Map Address."
            setTextColor(ContextCompat.getColor(applicationContext, R.color.tp_state_caution))
        }
    }

    /** This instance's callback for the map download, kept so onDestroy clears only its own. */
    private var mapDownloadCb: (() -> Unit)? = null

    /**
     * OFFLINE MAP: the custom map of a circle, saved on the controller (design decision).
     * The rules and the arithmetic are in [com.dji.sdk.sample.takpilot2.CustomMapTiles].
     *
     * The download runs on with this screen closed, so the screen reads the state of the
     * download each time it is shown and does not keep a copy.
     */
    private fun setupMapDownload() {
        val tiles = com.dji.sdk.sample.takpilot2.CustomMapTiles
        val nameField = findViewById<EditText>(R.id.mapDlName)
        val latField = findViewById<EditText>(R.id.mapDlLat)
        val lonField = findViewById<EditText>(R.id.mapDlLon)
        val radiusField = findViewById<EditText>(R.id.mapDlRadius)
        val download = findViewById<Button>(R.id.mapDlDownload)
        radiusField.setText("10")

        findViewById<Button>(R.id.mapDlUseLocation).setOnClickListener {
            AppLog.v(TAG, "tap: Offline Map Use My Location")
            val loc = lastKnownPhoneLocation()
            if (loc == null) {
                mapDownloadSay("The controller has no GPS position.", problem = true)
                return@setOnClickListener
            }
            latField.setText("%.4f".format(Locale.US, loc.first))
            lonField.setText("%.4f".format(Locale.US, loc.second))
        }

        download.setOnClickListener {
            if (tiles.running) {
                AppLog.v(TAG, "tap: Stop Download")
                tiles.stop()
                return@setOnClickListener
            }
            AppLog.v(TAG, "tap: Download Map")
            // The download uses the SAVED address. An address that is typed and not saved is
            // not the map on the flight screen, and its tiles would not show there.
            val address = MaplibreStyle.savedCustomUrl(this)
            if (MaplibreStyle.savedStyleChoice(this) != "custom" ||
                MaplibreStyle.validateCustomUrl(address) != null ||
                address != findViewById<EditText>(R.id.mapCustomUrl).text.toString().trim()) {
                mapDownloadSay("Touch Save Map Address first.", problem = true)
                return@setOnClickListener
            }
            val name = nameField.text.toString().trim()
            if (name.isEmpty()) {
                mapDownloadSay("Type a name for the area.", problem = true)
                return@setOnClickListener
            }
            val lat = latField.text.toString().trim().toDoubleOrNull()
            val lon = lonField.text.toString().trim().toDoubleOrNull()
            val radius = radiusField.text.toString().trim().toDoubleOrNull()
            if (lat == null || lon == null || lat !in -85.0..85.0 || lon !in -180.0..180.0) {
                mapDownloadSay("Type a correct center latitude and longitude.", problem = true)
                return@setOnClickListener
            }
            if (radius == null || radius <= 0 || radius > tiles.MAX_RADIUS_MI) {
                mapDownloadSay("Type a radius from 1 to 15 miles.", problem = true)
                return@setOnClickListener
            }
            mapDownloadSay("Asking the server…")
            tiles.download(this, address, name, lat, lon, radius) { result ->
                if (!isDestroyed) renderMapDownload(result)
            }
            renderMapDownload()
        }

        mapDownloadCb = { if (!isDestroyed) renderMapDownload() }
        tiles.onChanged = mapDownloadCb
        renderMapDownload()
    }

    /**
     * One row for each downloaded area: the name, then the radius, the date, the size and
     * the detail, and Delete. The same row as a terrain region, built the same way.
     */
    private fun renderMapAreas() {
        val tiles = com.dji.sdk.sample.takpilot2.CustomMapTiles
        val container = findViewById<LinearLayout>(R.id.mapDlList) ?: return
        container.removeAllViews()
        for (area in tiles.areas(this)) {
            val radius = if (area.radiusMi == Math.floor(area.radiusMi))
                area.radiusMi.toInt().toString() else "%.1f".format(Locale.US, area.radiusMi)
            container.addView(regionRow(
                title = area.name,
                titleColour = ContextCompat.getColor(applicationContext, R.color.tp_text_primary),
                detail = "$radius mile radius · " +
                    "Downloaded ${dtedDateFormat.format(java.util.Date(area.timeMs))} · " +
                    "${area.count} map pieces · ${mapSize(area.bytes)}",
            ) {
                AppLog.v(TAG, "tap: delete offline map area #${area.id}")
                // ⚠ NOT WHILE A DOWNLOAD RUNS: the delete removes the files that no area
                // in the list uses, and the files of a download are not in the list yet.
                if (tiles.running) {
                    mapDownloadSay("Stop the download first.", problem = true)
                    return@regionRow
                }
                androidx.appcompat.app.AlertDialog.Builder(
                    this@TakConnectActivity, R.style.TakDialogTheme_Destructive)
                    .setTitle("Delete this offline map area?")
                    .setMessage("\"${area.name}\" is removed from this controller. With " +
                        "no network, the flight screen then shows no map for that area. " +
                        "You need Wi-Fi to download it again.")
                    .setPositiveButton("Delete") { _, _ ->
                        mapDownloadSay("Deleting \"${area.name}\"…")
                        tiles.deleteArea(this@TakConnectActivity, area.id) {
                            if (!isDestroyed) renderMapDownload()
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            })
        }
    }

    /**
     * One row of a list of saved areas: the name, the detail line below it, and Delete at the
     * end. The offline map areas and the terrain regions use the same row.
     */
    private fun regionRow(
        title: String,
        titleColour: Int,
        detail: String,
        onDelete: () -> Unit,
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setBackgroundColor(ContextCompat.getColor(applicationContext, R.color.tp_surface_dialog))
            setPadding(12, 10, 12, 10)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 6 }
        }
        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        info.addView(TextView(this).apply {
            text = title
            setTextColor(titleColour)
            textSize = 15f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        info.addView(TextView(this).apply {
            text = detail
            setTextColor(ContextCompat.getColor(applicationContext, R.color.tp_text_tertiary))
            textSize = 12f
        })
        row.addView(info)
        row.addView(TextView(this).apply {
            text = "Delete"
            setTextColor(ContextCompat.getColor(applicationContext, R.color.tp_btn_danger_dialog))
            textSize = 13f
            setPadding(20, 8, 4, 8)
            setOnClickListener { onDelete() }
        })
        return row
    }

    private fun mapDownloadSay(text: String, problem: Boolean = false) {
        findViewById<TextView>(R.id.mapDlStatus)?.apply {
            this.text = text
            setTextColor(ContextCompat.getColor(applicationContext,
                if (problem) R.color.tp_state_caution else R.color.tp_text_secondary))
        }
    }

    /** Megabytes below one gigabyte, gigabytes above. */
    private fun mapSize(bytes: Long): String {
        val mb = bytes / 1024.0 / 1024.0
        return if (mb >= 1024) "%.1f GB".format(Locale.US, mb / 1024.0)
            else "%.0f MB".format(Locale.US, mb)
    }

    /**
     * The Offline Map line and its button, from the state of the download. [result] is given
     * one time, when a download ends.
     */
    private fun renderMapDownload(
        result: com.dji.sdk.sample.takpilot2.CustomMapTiles.Result? = null,
    ) {
        val tiles = com.dji.sdk.sample.takpilot2.CustomMapTiles
        val download = findViewById<Button>(R.id.mapDlDownload) ?: return
        // A changing label is right for an action in progress, as on the Record button.
        download.text = if (tiles.running) "Stop Download" else "Download Map"
        if (tiles.running) {
            val p = tiles.progress
            mapDownloadSay(if (p == null) "Asking the server…"
                else "Downloading… ${p.done} of ${p.total} map pieces, ${mapSize(p.bytes)}.")
            return
        }
        renderMapAreas()
        val count = tiles.areas(this).size
        val forOtherAddress = count > 0 &&
            tiles.savedTemplate(this) != MaplibreStyle.savedCustomUrl(this)
        val onController = when {
            count == 0 -> "No offline map area is saved."
            forOtherAddress -> "⚠ The saved areas are for a different map address, so the " +
                "flight screen does not use them. The next download removes them."
            else -> "Offline map areas saved: $count."
        }
        if (result == null) {
            mapDownloadSay(onController)
            return
        }
        val problem = result.error != null || result.failed > 0 || result.stoppedAtLimit
        val what = when {
            result.error != null -> result.error
            result.stoppedByPilot -> "The download was stopped. The map pieces that came are saved."
            result.stoppedAtLimit -> "The download stopped at the limit of 1 GB. " +
                "The map pieces that came are saved. Use a smaller radius."
            result.failed > 0 -> "The download is complete, but ${result.failed} map pieces did " +
                "not come. Touch Download Map again to get them."
            else -> "The download is complete."
        }
        mapDownloadSay("$what\n$onController", problem = problem)
    }

    /** DTED elevation-region management — upload a region .zip via the system document picker
     *  (any file; DTED extensions aren't a registered MIME type so we don't filter by type),
     *  list imported regions (one row each — never individual tiles, see DtedStore/TerrainDatabase),
     *  allow deleting a whole region. */
    private fun setupDtedSection() {
        findViewById<Button>(R.id.dtedUploadButton).setOnClickListener {
            AppLog.v(TAG, "tap: Import Region")
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            startActivityForResult(intent, REQUEST_CODE_DTED_PICK)
        }
        // The "Clean Unused Tiles" button is gone (design decision): a pilot does not
        // know what an unused tile is. The clean-up runs after a region is deleted. See there.
        renderDtedRegions()
    }

    // ---- 6. FAA Airspace Ceilings (UASFM) ----

    /** Download UASFM ceilings for an area. Deliberately a manual, explicit action on wifi
     *  rather than anything automatic in flight: the flight screen must never depend on having
     *  a network, and a silent background fetch would be exactly the wrong thing to discover
     *  had failed while airborne. */
    private fun setupUasfmSection() {
        val latField = findViewById<EditText>(R.id.uasfmLat)
        val lonField = findViewById<EditText>(R.id.uasfmLon)
        val radiusField = findViewById<EditText>(R.id.uasfmRadius)
        val status = findViewById<TextView>(R.id.uasfmStatus)
        val downloadBtn = findViewById<Button>(R.id.uasfmDownloadButton)

        radiusField.setText("50")
        renderUasfmStatus()

        /** Reads the three fields, or null (with a toast) if they don't make sense. */
        fun readBbox(): UasfmStore.Bbox? {
            val lat = latField.text.toString().trim().toDoubleOrNull()
            val lon = lonField.text.toString().trim().toDoubleOrNull()
            val radius = radiusField.text.toString().trim().toDoubleOrNull()
            if (lat == null || lon == null || lat !in -90.0..90.0 || lon !in -180.0..180.0) {
                Toast.makeText(this, "Type a correct center latitude and longitude.", Toast.LENGTH_SHORT).show()
                return null
            }
            if (radius == null || radius <= 0 || radius > 500) {
                Toast.makeText(this, "Type a radius from 1 to 500 miles.", Toast.LENGTH_SHORT).show()
                return null
            }
            return UasfmStore.bboxAround(lat, lon, radius)
        }

        findViewById<Button>(R.id.uasfmUseLocationButton).setOnClickListener {
            AppLog.v(TAG, "tap: UASFM Use My Location")
            val loc = lastKnownPhoneLocation()
            if (loc == null) {
                Toast.makeText(this, "The controller has no GPS position.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            latField.setText("%.4f".format(Locale.US, loc.first))
            lonField.setText("%.4f".format(Locale.US, loc.second))
        }

        // The "Check Size" button is gone (design decision). The download shows the
        // count while it runs, and an area with no FAA data says so when it ends.
        downloadBtn.setOnClickListener {
            val bbox = readBbox() ?: return@setOnClickListener
            val label = "%.3f, %.3f  ·  %s mi".format(
                latField.text.toString().trim().toDoubleOrNull() ?: 0.0,
                lonField.text.toString().trim().toDoubleOrNull() ?: 0.0,
                radiusField.text.toString().trim(),
            )
            AppLog.i(TAG, "UASFM download starting for $label")
            downloadBtn.isEnabled = false
            status.text = "Downloading…"
            UasfmStore.downloadAsync(
                context = this,
                bbox = bbox,
                areaLabel = label,
                onProgress = { count -> status.text = "Downloading… $count map squares" },
                onDone = { result ->
                    downloadBtn.isEnabled = true
                    if (result.error != null) {
                        AppLog.w(TAG, "UASFM download failed: ${result.error}")
                        status.text = result.error
                    } else {
                        // Surface off-grid skips rather than burying them: a non-zero count
                        // means the FAA moved off the 1/120 degree grid this design assumes,
                        // and the pilot would otherwise have coverage holes with no hint why.
                        val warn = if (result.offGridSkipped > 0)
                            "\n⚠ ${result.offGridSkipped} map squares were skipped: the FAA data has a different grid. Report this."
                        else ""
                        renderUasfmStatus(extra = warn)
                        Toast.makeText(this, "FAA ceilings downloaded", Toast.LENGTH_SHORT).show()
                    }
                },
            )
        }

        findViewById<Button>(R.id.uasfmClearButton).setOnClickListener {
            AppLog.v(TAG, "tap: UASFM Clear Data")
            // Every action that removes data asks first (design decision). This one and
            // the terrain region Delete did not, while Format and the speaker Delete did.
            androidx.appcompat.app.AlertDialog.Builder(this, R.style.TakDialogTheme_Destructive)
                .setTitle("Clear the FAA ceiling data?")
                .setMessage("The downloaded ceilings are removed from this controller. The " +
                    "flight screen then shows the 400 ft default. You need wifi to download " +
                    "them again.")
                .setPositiveButton("Clear Data") { _, _ ->
                    UasfmStore.clear(this)
                    renderUasfmStatus()
                    Toast.makeText(this, "FAA ceiling data cleared", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun renderUasfmStatus(extra: String = "") {
        val status = findViewById<TextView>(R.id.uasfmStatus)
        val meta = UasfmStore.meta(this)
        status.text = if (meta == null) {
            "No FAA ceiling data is downloaded. The flight screen shows the 400 ft limit of Part 107."
        } else if (meta.cellCount == 0) {
            // What the removed "Check Size" button said for an area with no data.
            "The FAA has no ceiling data for ${meta.areaLabel}. It is probably uncontrolled " +
                "airspace, where the 400 ft limit of Part 107 applies.$extra"
        } else {
            "Map squares: ${meta.cellCount}, for ${meta.areaLabel}\n" +
                "Downloaded ${dtedDateFormat.format(java.util.Date(meta.downloadedAtMs))}  ·  " +
                "FAA effective ${meta.effectiveLabel}\n" +
                (UasfmStore.airspaceMeta(this)?.let {
                    "Airspace classes: ${it.classCount} areas, ${it.segmentCount} segments"
                } ?: com.taklite.airspace.CeilingBands.NO_CLASS_DATA_TEXT) + extra
        }
    }

    /**
     * Most recent GPS/network fix from the device, or null. This is
     * the controller's position.
     *
     * Goes through [OperatorLocation] rather than calling `getLastKnownLocation` here, because
     * that method reads a CACHE that nothing fills unless some app has asked for position
     * updates. On a phone dedicated to flying, nothing has, so it returned null for ever — which
     * reads as a permission fault when it is not one. [OperatorLocation.start] issues the real
     * `requestLocationUpdates` that fills it, and applies an age gate so a fix from days ago at
     * some other location is not offered up as "here".
     */
    private fun lastKnownPhoneLocation(): Pair<Double, Double>? {
        OperatorLocation.start(this)
        val loc = OperatorLocation.latest ?: return null
        return loc.latitude to loc.longitude
    }

    private val dtedDateFormat = java.text.SimpleDateFormat("MMM d, yyyy", java.util.Locale.US)

    /** One compact row per imported region — a name/date/file-count/size summary plus a
     *  delete button, never a per-tile listing (that's what used to run the screen on for a
     *  long, mostly-empty scroll with a full multi-hundred-tile region). */
    private fun renderDtedRegions() {
        val container = findViewById<LinearLayout>(R.id.dtedFileList)
        val status = findViewById<TextView>(R.id.dtedStatus)
        container.orientation = LinearLayout.VERTICAL
        container.removeAllViews()
        val regions = DtedStore.listRegions(this)
        status.text = if (regions.isEmpty()) "No terrain region is imported."
            else "Terrain regions imported: ${regions.size}."
        for (region in regions) {
            container.addView(regionRow(
                title = region.name,
                titleColour = Color.WHITE,
                detail = "Imported ${dtedDateFormat.format(java.util.Date(region.importedAtMs))} · " +
                    "${region.fileCount} files · ${mapSize(region.totalBytes)}",
            ) {
                AppLog.v(TAG, "tap: delete DTED region ${region.name} (#${region.id})")
                androidx.appcompat.app.AlertDialog.Builder(
                    this@TakConnectActivity, R.style.TakDialogTheme_Destructive)
                    .setTitle("Delete this terrain region?")
                    .setMessage("\"${region.name}\" is removed from this controller. " +
                        "Markers in that area are then less accurate. You must import " +
                        "the region's .zip file again to get it back.")
                    .setPositiveButton("Delete") { _, _ ->
                        DtedStore.deleteRegion(this@TakConnectActivity, region)
                        // The clean-up that the removed button did: files that no region
                        // uses, left by an import or a delete that was stopped.
                        // ⚠ NOT WHILE AN IMPORT RUNS: an import writes its files before
                        // the region is complete, and a clean-up then could remove them.
                        // The Import button is disabled for the length of an import.
                        if (findViewById<Button>(R.id.dtedUploadButton)?.isEnabled == true) {
                            val removed = DtedStore.cleanUnreferencedTiles(this@TakConnectActivity)
                            if (removed > 0) AppLog.i(TAG, "removed $removed terrain files that no region uses")
                        }
                        renderDtedRegions()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            })
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        // ⚠ THIS WAS `if (requestCode != REQUEST_CODE_DTED_PICK) return`, and adding a second
        // picker to that shape would have dropped its result on the floor with no error at all —
        // the silent-failure class this application keeps finding. Every request code is handled here.
        when (requestCode) {
            REQUEST_CODE_MSG_EXPORT -> { onMessageExportPicked(uri); return }
            REQUEST_CODE_MSG_IMPORT -> { onMessageImportPicked(uri); return }
            REQUEST_CODE_DTED_PICK -> Unit
            else -> return
        }
        val name = queryDisplayName(uri) ?: "Region-${System.currentTimeMillis()}"
        val status = findViewById<TextView>(R.id.dtedStatus)
        val importButton = findViewById<Button>(R.id.dtedUploadButton)
        // Off the main thread. A region zip is tens to hundreds of megabytes to decompress
        // and write — an ANR every time, on a screen that also showed no sign of working.
        importButton?.isEnabled = false
        status.text = "Importing $name…"
        DtedStore.importAsync(
            this, uri, name,
            onProgress = { tiles -> status.text = "Importing $name… $tiles files" },
        ) { result ->
            importButton?.isEnabled = true
            // Clears any red refusal text from a previous import attempt.
            status.setTextColor(androidx.core.content.ContextCompat.getColor(
                this, R.color.tp_text_tertiary))
            status.text = when {
                result.error != null && result.importedCount == 0 -> "$name was not imported: ${result.error}"
                result.error != null -> "Imported ${result.importedCount} files from $name (${result.error})"
                else -> "Imported ${result.importedCount} files from $name."
            }
            if (result.importedCount == 0) Toast.makeText(this, status.text, Toast.LENGTH_SHORT).show()
            renderDtedRegions()
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
            }
        }.getOrNull()
    }

    /**
     * The video controls that change in the field: the quality, every flight, and which server
     * is active, per operation.
     *
     * ⚠ **Everything else moved to [VideoServersPanel].** Twenty
     * set-once controls in one column made the sub-sections easy to mix up, and the worst of
     * it was that every field belonged to whichever server the toggle above had selected —
     * nothing said which one once the pilot had scrolled into them. The servers screen shows
     * both at once and each field writes its own.
     *
     * The summary line is generated so it cannot go stale: it states where the video is pushed
     * and what the CoT will tell the team, which is what a pilot needs to read before a flight.
     */
    private fun setupVideoControls(prefs: android.content.SharedPreferences) {
        // ⚠ The two one-shot migrations that sat here run from TAKPilot2Application now, BEFORE
        // the mode is read or enforced. A migration must never sit behind something a mode can
        // gate — and the first-run rule reads the slots, so they must exist before it runs.
        val vServerGroup = findViewById<android.widget.RadioGroup>(R.id.videoServerGroup)
        val vServer1 = findViewById<android.widget.RadioButton>(R.id.videoServer1)
        val vServer2 = findViewById<android.widget.RadioButton>(R.id.videoServer2)
        val vProfileGroup = findViewById<android.widget.RadioGroup>(R.id.videoProfileGroup)
        val vSummary = findViewById<TextView>(R.id.videoSummary)

        // BASIC HAS ONE VIDEO SERVER, so the choice between two is hidden: GONE.
        // The label and the group were INVISIBLE while the lock box shared their row: a GONE
        // group let the box stretch, and a GONE label pulled the box up under the quality
        // radios. The lock is in the title row now (design decision) and does not move
        // when these go. A hidden radio still refuses Server 2 at the write, below.
        if (!AppMode.secondVideoServerAllowed(prefs)) {
            findViewById<TextView>(R.id.videoActiveServerLabel).visibility = android.view.View.GONE
            vServerGroup.visibility = android.view.View.GONE
        }

        /** Checks the quality radio that [slot] has saved. */
        fun checkProfileOf(slot: Int) = when (prefs.getString(vKey(slot, "profile"), "standard")) {
            "low" -> vProfileGroup.check(R.id.videoProfileLow)
            "high" -> vProfileGroup.check(R.id.videoProfileHigh)
            else -> vProfileGroup.check(R.id.videoProfileStandard)
        }

        fun selectedProfile(): String = when (vProfileGroup.checkedRadioButtonId) {
            R.id.videoProfileLow -> "low"
            R.id.videoProfileHigh -> "high"
            else -> "standard"
        }

        // The quality belongs to the SLOT, so both servers keep their own — an external server
        // often wants a different one from an internal server. It is written straight through
        // because the flight screen's LIVE button reads the mirror, not this screen.
        vProfileGroup.setOnCheckedChangeListener { _, _ ->
            val slot = activeVideoSlot(prefs)
            prefs.edit()
                .putString(vKey(slot, "profile"), selectedProfile())
                .putString(KEY_V_PROFILE, selectedProfile())
                .apply()
            AppLog.v(TAG, "video profile -> ${selectedProfile()}")
        }

        /**
         * The active-server choice. Selecting one makes it live, which is acceptable here and
         * nowhere else: the flight screen stops the stream in onStop, so nothing can be
         * streaming while this screen is showing.
         */
        vServerGroup.setOnCheckedChangeListener { _, checkedId ->
            val slot = if (checkedId == R.id.videoServer2) 2 else 1
            // ⚠ Refused at the WRITE, not only hidden: a hidden radio can still be checked by a
            // view-state restore, and its listener then writes. See rebuildWithoutSavedState.
            if (slot == 2 && !AppMode.secondVideoServerAllowed(prefs)) {
                AppLog.i(TAG, "Basic mode: active server 2 refused")
                return@setOnCheckedChangeListener
            }
            if (slot == activeVideoSlot(prefs)) return@setOnCheckedChangeListener
            prefs.edit().putInt(KEY_V_ACTIVE_SLOT, slot).apply()
            mirrorActiveSlot(prefs)
            checkProfileOf(slot)
            paintVideoSummary(prefs)
            // The TAK Server and Application Mode summaries both say who receives the video link, and the link follows the ACTIVE
            // slot — so a change here makes both stale on this same screen.
            paintTakSummary()
            paintAppModeSummary(prefs)
            // The ACTIVE badge on the server cards follows the toggle.
            videoPanel.reload()
            AppLog.i(TAG, "active video server -> slot $slot (${slotName(prefs, slot)})")
        }

        vServerGroup.check(
            if (activeVideoSlot(prefs) == 2) R.id.videoServer2 else R.id.videoServer1)
        checkProfileOf(activeVideoSlot(prefs))
        paintVideoSummary(prefs)
        mirrorActiveSlot(prefs)
    }

    /**
     * ⚠ The servers screen can rename a server, change its transport or change where it
     * advertises, and all three show in section 2. Without this the pilot comes back to a
     * summary line describing the configuration as it was BEFORE they edited it — which is
     * worse than no summary, because it reads as authoritative.
     */
    override fun onResume() {
        super.onResume()
        takPanel.onResume()
        if (::airDataPanel.isInitialized) airDataPanel.resume()
        // The avoidance section's values come from a bounded read that gives up. Opening
        // this screen is a pilot asking for them, so ask the aircraft again if any are still
        // unknown — reads only. See DjiObstacleState.refreshIfIncomplete.
        DjiObstacleState.refreshIfIncomplete()
        // The values under the fields: ask the aircraft now, not only after an Apply. Reads
        // only. With no aircraft there is nothing to ask and the lines keep their dash.
        remindCustomNotSaved()
        renderMapDownload()
        renderAircraftValues()
        if (DjiSdkBridge.isProductConnected) {
            FlightLimitsController.readAircraft { if (!isDestroyed) renderLimitsReadBack() }
        }
        val p = getSharedPreferences(PREFS, MODE_PRIVATE)
        paintVideoSummary(p)
        mirrorActiveSlot(p)
        // The Application Mode summary is GENERATED from state that the TAK Server and Video Servers screens change, so it
        // is repainted here as well as in onCreate — painted once, it went stale about who
        // receives the video when the pilot came back from either screen.
        paintAppModeSummary(p)
        // ⚠ RETRY THE TAK CONNECTION HERE. Before the TAK configuration moved to its own
        // screen this was Pre-Flight's job and nobody noticed, because the old onCreate did it
        // on the way past. Pre-Flight is the screen a pilot actually opens before a flight, so
        // it is the right place for it — see TakAutoConnect.retryIfDown.
        TakAutoConnect.retryIfDown(applicationContext)
        // Repainted on EVERY resume, not only on create: coming back from TakServerPanel is
        // the one moment the summary is most likely to be wrong, because the pilot just went
        // there to change exactly what it reports.
        paintTakSummary()
        sdHandler.post(sdTick)
        calResumed = true
        syncCalibrationActive()
    }

    override fun onPause() {
        super.onPause()
        takPanel.onPause()
        if (::airDataPanel.isInitialized) airDataPanel.pause()
        sdHandler.removeCallbacks(sdTick)
        calResumed = false
        syncCalibrationActive()
    }

    // ---------------------------------------------------------------- Calibration

    /**
     * THE CALIBRATION GROUP. Compass, IMU,
     * Gimbal Auto and Gimbal Adjust. The reads are [SensorCalibration]'s, the words are
     * [CalibrationProgress]'s, and the refusal is [CalibrationGate]'s.
     *
     * ⚠ ONE WAY TO START A CALIBRATION: the card's button, then [CalibrationCheck], then the
     * confirm dialog, then [CalibrationCheck] AGAIN, then the command. Nothing else here sends
     * a calibration command.
     *
     * The poll and the live picture run only while this group is in view and the screen is in
     * front ([syncCalibrationActive]).
     */
    private val calHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val calTick = object : Runnable {
        override fun run() {
            if (DjiSdkBridge.isProductConnected) {
                SensorCalibration.refresh { runOnUiThread { if (!isDestroyed) renderCalibration() } }
            } else {
                renderCalibration()
            }
            calHandler.postDelayed(this, 1000)
        }
    }
    private var calActive = false
    /** Set in onResume and onPause. Not the lifecycle state: inside onResume it still reads
     *  STARTED, because the RESUMED event comes after onResume returns. */
    private var calResumed = false

    /** The calibrations that this screen saw run. A result shows only after a run was seen:
     *  the aircraft keeps "succeeded" or "failed" from an earlier run. */
    private val calSeenRunning = mutableSetOf<Calibration>()
    /** The result of a run seen here. It stays until the pilot touches the card again. */
    private val calResult = mutableMapOf<Calibration, CalibrationProgress.Line>()
    /** A line this screen set: a refusal, or what the aircraft said to a command. */
    private val calNotes = mutableMapOf<Calibration, CalibrationProgress.Line>()
    /** True while [CalibrationCheck] answers. The buttons are disabled for it. */
    private var calChecking = false
    /** The live picture of Gimbal Adjust. Made when the group comes into view, removed when it
     *  goes, so the camera stream has no surface on this screen when it is not seen. */
    private var calVideo: com.dji.sdk.sample.takpilot2.FpvTextureView? = null

    private fun setupCalibrationSection() {
        findViewById<Button>(R.id.calCompassButton).setOnClickListener {
            AppLog.v(TAG, "tap: compass calibration button")
            // One button: while the compass calibrates it reads Stop. Stop needs no check.
            if (SensorCalibration.compassRunning) stopCompass() else checkThenConfirm(Calibration.COMPASS)
        }
        findViewById<Button>(R.id.calImuButton).setOnClickListener {
            AppLog.v(TAG, "tap: IMU calibration button"); checkThenConfirm(Calibration.IMU)
        }
        findViewById<Button>(R.id.calGimbalButton).setOnClickListener {
            AppLog.v(TAG, "tap: gimbal calibration button"); checkThenConfirm(Calibration.GIMBAL_AUTO)
        }
        val step = CalibrationProgress.ADJUST_STEP
        val axes = listOf(
            Triple(SensorCalibration.Axis.ROLL, R.id.calAdjustRollMinus, R.id.calAdjustRollPlus),
            Triple(SensorCalibration.Axis.PITCH, R.id.calAdjustPitchMinus, R.id.calAdjustPitchPlus),
            Triple(SensorCalibration.Axis.YAW, R.id.calAdjustYawMinus, R.id.calAdjustYawPlus),
        )
        for ((axis, minus, plus) in axes) {
            findViewById<Button>(minus).setOnClickListener { adjustStep(axis, -step) }
            findViewById<Button>(plus).setOnClickListener { adjustStep(axis, step) }
        }
        findViewById<Button>(R.id.calAdjustReset).setOnClickListener { confirmAdjustReset() }
        renderCalibration()
    }

    /** Starts or stops the poll and the live picture. Called on a rail change, resume and pause. */
    private fun syncCalibrationActive() {
        val shown = findViewById<View>(R.id.pfTabCalibration)?.visibility == View.VISIBLE
        val active = shown && calResumed && !isFinishing
        if (active == calActive) return
        calActive = active
        if (active) {
            calHandler.post(calTick)
            attachCalVideo()
        } else {
            calHandler.removeCallbacks(calTick)
            detachCalVideo()
        }
    }

    private fun attachCalVideo() {
        if (calVideo != null) return
        if (Calibration.GIMBAL_ADJUST !in
            com.dji.sdk.sample.tak.aircraft.ActiveAircraft.profile.calibrations) return
        val frame = findViewById<android.widget.FrameLayout>(R.id.calAdjustVideo) ?: return
        calVideo = com.dji.sdk.sample.takpilot2.FpvTextureView(this).also {
            // Under the level line, which is the frame's last child.
            frame.addView(it, 0, android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT))
        }
    }

    /** Removing the view destroys its surface, and the view takes it off the stream itself. */
    private fun detachCalVideo() {
        calVideo?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        calVideo = null
    }

    private fun calNote(c: Calibration, text: String,
                        tone: CalibrationProgress.Tone = CalibrationProgress.Tone.WARN) {
        calNotes[c] = CalibrationProgress.Line(text, tone)
        renderCalibration()
    }

    /** The first check, before the dialog. A late answer, after the pilot left, is dropped. */
    private fun checkThenConfirm(c: Calibration) {
        if (calChecking) return
        calNotes.remove(c); calResult.remove(c)
        askCalibrationGate(c, requireResumed = true) { confirmCalibration(c) }
    }

    /**
     * Asks [CalibrationCheck] with the buttons disabled. On the main thread: a refusal goes on
     * the card of [c], a clear answer runs [onClear]. Nothing happens on a screen that is gone.
     * [requireResumed]: the answer is also dropped when this screen is no longer in front.
     */
    private fun askCalibrationGate(c: Calibration, requireResumed: Boolean, onClear: () -> Unit) {
        setCalChecking(true)
        CalibrationCheck.ask(SensorCalibration.anyRunning) { reason ->
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                setCalChecking(false)
                val left = isFinishing || (requireResumed && !lifecycle.currentState.isAtLeast(
                    androidx.lifecycle.Lifecycle.State.RESUMED))
                if (left) {
                    if (requireResumed) AppLog.i(TAG, "calibration check answered after the pilot left — dropped")
                    return@runOnUiThread
                }
                if (reason != null) calNote(c, reason) else onClear()
            }
        }
    }

    private fun confirmCalibration(c: Calibration) {
        val (title, message) = when (c) {
            Calibration.COMPASS -> "Calibrate the compass?" to
                "Move away from metal, cars and buildings. After you touch Start, hold the " +
                "aircraft level and turn it 360°. Then point the nose down and turn it 360°.\n\n" +
                "The motors must stay off."
            Calibration.IMU -> "Calibrate the IMU?" to
                "Put the aircraft on dry, level ground. Do not move it unless the app tells you " +
                "to turn it onto the next side.\n\nYou cannot stop this calibration after it " +
                "starts. Restart the aircraft when it is done."
            Calibration.GIMBAL_AUTO -> "Calibrate the gimbal?" to
                "Put the aircraft on level ground and remove the gimbal cover. The gimbal moves " +
                "by itself. Do not move the aircraft until it is done."
            Calibration.GIMBAL_ADJUST -> return
        }
        android.app.AlertDialog.Builder(this, R.style.TakDialogTheme_Destructive)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("Start") { _, _ ->
                // ⚠ CHECKED AGAIN AT THE MOMENT OF THE COMMAND: the motors can start while the
                // dialog is open. Never from a screen the pilot has left.
                askCalibrationGate(c, requireResumed = false) { sendCalibrationStart(c) }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun sendCalibrationStart(c: Calibration) {
        calNote(c, "Starting…", CalibrationProgress.Tone.NEUTRAL)
        val onResult: (String?) -> Unit = { error ->
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                // NOT "done": the aircraft took the command. The progress comes from the poll.
                if (error == null) calNote(c, "Started. Waiting for the aircraft.", CalibrationProgress.Tone.NEUTRAL)
                else calNote(c, "The aircraft did not start the calibration.", CalibrationProgress.Tone.FAIL)
            }
        }
        when (c) {
            Calibration.COMPASS -> SensorCalibration.startCompass(onResult)
            Calibration.IMU -> SensorCalibration.startImu(onResult)
            Calibration.GIMBAL_AUTO -> SensorCalibration.startGimbal(onResult)
            Calibration.GIMBAL_ADJUST -> Unit
        }
    }

    private fun stopCompass() {
        val c = Calibration.COMPASS
        SensorCalibration.stopCompass { error ->
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (error != null) calNote(c, "The aircraft did not stop the calibration.", CalibrationProgress.Tone.FAIL)
            }
        }
    }

    /**
     * Why Gimbal Adjust may not move now, from the poll's last read of the aircraft. A read
     * older than 2.5 s ([SensorCalibration.READ_BUDGET_MS]) counts as no read: unknown refuses.
     */
    private fun adjustBlockedReason(): String? {
        val s = SensorCalibration
        val fresh = s.safetyReadAtMs != 0L &&
            android.os.SystemClock.elapsedRealtime() - s.safetyReadAtMs <= SensorCalibration.READ_BUDGET_MS
        return CalibrationGate.reason(DjiSdkBridge.isProductConnected,
            if (fresh) s.flying else null, if (fresh) s.motorsOn else null, s.anyRunning)
    }

    private fun adjustStep(axis: SensorCalibration.Axis, step: Double) {
        val c = Calibration.GIMBAL_ADJUST
        calNotes.remove(c)
        adjustBlockedReason()?.let { calNote(c, it); return }
        if (!CalibrationProgress.adjustAllowed(SensorCalibration.total(axis), step)) {
            calNote(c, "Limit reached. The total is ±${CalibrationProgress.ADJUST_LIMIT.toInt()}° at most."); return
        }
        // A list of one: on success the empty rest repaints the card.
        sendAdjustSteps(listOf(axis to step))
    }

    private fun confirmAdjustReset() {
        val c = Calibration.GIMBAL_ADJUST
        calNotes.remove(c)
        adjustBlockedReason()?.let { calNote(c, it); return }
        android.app.AlertDialog.Builder(this, R.style.TakDialogTheme_Destructive)
            .setTitle("Reset the gimbal adjust?")
            .setMessage("Roll, pitch and yaw go back to zero.")
            .setPositiveButton("Reset") { _, _ ->
                adjustBlockedReason()?.let { calNote(c, it); return@setPositiveButton }
                val steps = SensorCalibration.Axis.values().flatMap { axis ->
                    CalibrationProgress.resetSteps(SensorCalibration.total(axis)).map { axis to it }
                }
                sendAdjustSteps(steps)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** One command after the other: the SDK takes at most 2 degrees in one. */
    private fun sendAdjustSteps(steps: List<Pair<SensorCalibration.Axis, Double>>) {
        val c = Calibration.GIMBAL_ADJUST
        if (steps.isEmpty() || isDestroyed) { renderCalibration(); return }
        val (axis, deg) = steps.first()
        SensorCalibration.adjust(axis, deg) { error ->
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (error != null) calNote(c, "The aircraft did not move the gimbal.", CalibrationProgress.Tone.FAIL)
                else sendAdjustSteps(steps.drop(1))
            }
        }
    }

    private fun setCalChecking(checking: Boolean) {
        calChecking = checking
        renderCalibration()
    }

    /** The line of one card: a running step, else this screen's note, else a result seen here. */
    private fun calLine(c: Calibration,
                        line: (Boolean) -> CalibrationProgress.Line): CalibrationProgress.Line {
        val l = line(c in calSeenRunning)
        if (l.running) {
            calSeenRunning += c; calNotes.remove(c); calResult.remove(c)
            return l
        }
        if (c in calSeenRunning && l.text.isNotEmpty()) {
            calResult[c] = l; calSeenRunning -= c
        }
        return calNotes[c] ?: calResult[c] ?: CalibrationProgress.NONE
    }

    private fun paintCalLine(view: TextView?, line: CalibrationProgress.Line, hideEmpty: Boolean) {
        view ?: return
        view.text = line.text
        view.setTextColor(ContextCompat.getColor(applicationContext, when {
            line.text == "—" -> R.color.tp_text_tertiary
            line.tone == CalibrationProgress.Tone.OK -> R.color.tp_state_go
            line.tone == CalibrationProgress.Tone.WARN -> R.color.tp_state_caution
            line.tone == CalibrationProgress.Tone.FAIL -> R.color.tp_state_danger
            else -> R.color.tp_text_secondary
        }))
        if (hideEmpty) view.visibility = if (line.text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun renderCalibration() {
        findViewById<View>(R.id.pfTabCalibration) ?: return
        val s = SensorCalibration
        val have = com.dji.sdk.sample.tak.aircraft.ActiveAircraft.profile.calibrations
        fun show(id: Int, on: Boolean) { findViewById<View>(id).visibility = if (on) View.VISIBLE else View.GONE }
        show(R.id.calNone, have.isEmpty())
        show(R.id.calCompassCard, Calibration.COMPASS in have)
        show(R.id.calImuCard, Calibration.IMU in have)
        show(R.id.calGimbalCard, Calibration.GIMBAL_AUTO in have)
        show(R.id.calAdjustCard, Calibration.GIMBAL_ADJUST in have)
        if (Calibration.GIMBAL_ADJUST !in have) detachCalVideo() else if (calActive) attachCalVideo()

        paintCalLine(findViewById(R.id.calCompassState),
            CalibrationProgress.compassState(s.compassHasError, s.compassCheck), hideEmpty = false)
        paintCalLine(findViewById(R.id.calCompassStatus),
            calLine(Calibration.COMPASS) { CalibrationProgress.compass(s.compassStatus, it) }, hideEmpty = true)
        findViewById<Button>(R.id.calCompassButton).text =
            if (SensorCalibration.compassRunning) "Stop" else "Calibrate Compass"

        paintCalLine(findViewById(R.id.calImuState), CalibrationProgress.imuState(s.imuCheck), hideEmpty = false)
        paintCalLine(findViewById(R.id.calImuStatus), calLine(Calibration.IMU) {
            CalibrationProgress.imu(s.imuState, s.imuProgress, s.imuToDo, s.imuDone, s.imuFailure, it)
        }, hideEmpty = true)

        paintCalLine(findViewById(R.id.calGimbalStatus),
            calLine(Calibration.GIMBAL_AUTO) { CalibrationProgress.gimbal(s.gimbalStatus, s.gimbalProgress, it) },
            hideEmpty = true)

        findViewById<TextView>(R.id.calAdjustRollTotal).text = CalibrationProgress.adjustTotal(s.rollTotal)
        findViewById<TextView>(R.id.calAdjustPitchTotal).text = CalibrationProgress.adjustTotal(s.pitchTotal)
        findViewById<TextView>(R.id.calAdjustYawTotal).text = CalibrationProgress.adjustTotal(s.yawTotal)
        // Only a definite "no" hides the yaw row: an unknown shows it, and the aircraft refuses.
        show(R.id.calAdjustYawRow, s.yawAdjustSupported != false)
        paintCalLine(findViewById(R.id.calAdjustStatus),
            calNotes[Calibration.GIMBAL_ADJUST] ?: CalibrationProgress.NONE, hideEmpty = true)

        for (id in listOf(R.id.calCompassButton, R.id.calImuButton, R.id.calGimbalButton,
                R.id.calAdjustReset)) {
            findViewById<Button>(id).isEnabled = !calChecking
        }
    }

    // ---------------------------------------------------------------- 0. Memory Card

    private val sdHandler = android.os.Handler(android.os.Looper.getMainLooper())
    /** Re-reads the card once a second while the screen is up: the state after a format
     *  arrives this way, and so does a card inserted while the pilot watches. */
    private val sdTick = object : Runnable {
        override fun run() {
            if (DjiSdkBridge.isProductConnected) AircraftStorage.refresh { runOnUiThread { renderSdCard() } }
            else renderSdCard()
            renderAircraftLine()
            sdHandler.postDelayed(this, 1000)
        }
    }

    private fun setupSdCardSection() {
        findViewById<android.widget.Button>(R.id.sdCardFormatButton).setOnClickListener { confirmFormatSdCard() }
        renderSdCard()
    }

    /** Human text for the card state. Every value this SDK can report is named: an unnamed
     *  state would read as a fault when several of them are normal. */
    private fun sdStateText(s: dji.sdk.keyvalue.value.camera.CameraSDCardState?): String = when (s) {
        null -> "Not known"
        dji.sdk.keyvalue.value.camera.CameraSDCardState.NORMAL -> "Ready"
        dji.sdk.keyvalue.value.camera.CameraSDCardState.NOT_INSERTED -> "No card"
        dji.sdk.keyvalue.value.camera.CameraSDCardState.FULL -> "Full"
        dji.sdk.keyvalue.value.camera.CameraSDCardState.READ_ONLY -> "Write protected"
        dji.sdk.keyvalue.value.camera.CameraSDCardState.FORMATTING -> "Formatting"
        dji.sdk.keyvalue.value.camera.CameraSDCardState.FORMAT_NEEDED -> "Needs a format"
        dji.sdk.keyvalue.value.camera.CameraSDCardState.FORMAT_RECOMMENDED -> "Format recommended"
        dji.sdk.keyvalue.value.camera.CameraSDCardState.INVALID -> "Invalid card"
        dji.sdk.keyvalue.value.camera.CameraSDCardState.INVALID_FILE_SYSTEM -> "Unknown file system"
        dji.sdk.keyvalue.value.camera.CameraSDCardState.SLOW, dji.sdk.keyvalue.value.camera.CameraSDCardState.WRITING_SLOWLY -> "Slow card"
        dji.sdk.keyvalue.value.camera.CameraSDCardState.BUSY -> "Busy"
        dji.sdk.keyvalue.value.camera.CameraSDCardState.INITIALIZING -> "Starting"
        dji.sdk.keyvalue.value.camera.CameraSDCardState.RECOVERING_FILES -> "Recovering files"
        dji.sdk.keyvalue.value.camera.CameraSDCardState.NO_REMAINING_FILE_INDICES -> "No file numbers left"
        dji.sdk.keyvalue.value.camera.CameraSDCardState.USB_CONNECTED -> "USB connected"
        dji.sdk.keyvalue.value.camera.CameraSDCardState.UNKNOWN_ERROR -> "Error"
        else -> s.name.replace('_', ' ')
    }

    private fun gb(mb: Int): String = if (mb >= 1024) String.format(java.util.Locale.US, "%.1f GB", mb / 1024.0) else "$mb MB"

    /** Free OF total when the SDK has given both; it reports the capacity. */
    private fun sdFreeText(): String {
        val free = AircraftStorage.sdFreeMb ?: return "Not known"
        val total = AircraftStorage.sdTotalMb
        return if (total != null && total > 0) "${gb(free)} of ${gb(total)}" else gb(free)
    }

    /** Why the Format button is not available, or null when it is. Separate strings: the pilot
     *  needs to know WHICH reason applies — a disabled button with no reason is the fault the
     *  exterior-lights button already taught. */
    private fun formatBlockedReason(): String? {
        val hud = TakBridgeHolder.hud()
        val s = AircraftStorage.sdState
        return when {
            !DjiSdkBridge.isProductConnected -> "No aircraft"
            hud?.isFlying == true -> "Not while the aircraft is flying"
            hud?.isRecording == true -> "Not while recording"
            s == null -> "Waiting for the camera"
            s == dji.sdk.keyvalue.value.camera.CameraSDCardState.NOT_INSERTED -> "No card"
            s == dji.sdk.keyvalue.value.camera.CameraSDCardState.READ_ONLY -> "Card is write protected"
            s == dji.sdk.keyvalue.value.camera.CameraSDCardState.FORMATTING -> "Formatting"
            else -> null
        }
    }

    private fun renderSdCard() {
        val stateView = findViewById<TextView>(R.id.sdCardState) ?: return
        val status = findViewById<TextView>(R.id.sdCardStatus)
        val button = findViewById<android.widget.Button>(R.id.sdCardFormatButton)
        stateView.text = sdStateText(AircraftStorage.sdState)
        findViewById<TextView>(R.id.sdCardFree).text = sdFreeText()
        val blocked = formatBlockedReason()
        button.isEnabled = blocked == null
        button.alpha = if (blocked == null) 1.0f else 0.45f
        val text = when {
            blocked != null -> blocked
            AircraftStorage.recordingToInternal -> "The camera saves to its internal memory, not to this card."
            else -> ""
        }
        status.text = text
        status.visibility = if (text.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE
    }

    /** ⚠ IRREVERSIBLE, AND THE FILES MAY BE NEEDED LATER. The free space is
     *  quoted so the pilot can see whether the card holds anything; the button says what it does. */
    private fun confirmFormatSdCard() {
        android.app.AlertDialog.Builder(this, R.style.TakDialogTheme_Destructive)
            .setTitle("Format the memory card?")
            .setMessage("This erases all data on the memory card in the aircraft. You cannot get the photos and " +
                "videos back.\n\nFree space now: ${sdFreeText()}")
            .setPositiveButton("Format") { _, _ ->
                // ⚠ RE-VERIFIED AT THE MOMENT OF THE ACTION, ASKED OF THE AIRCRAFT. The enabled
                // state of this button comes from formatBlockedReason, which reads
                // TakBridgeHolder.hud() — null whenever the flight screen has stopped the
                // bridge, so it reads "grounded" on a flying aircraft with TAK up. That stays
                // as the advisory display; the irreversible act fails CLOSED. (The recording
                // half of that function has the same shape and is not re-verified here.)
                AircraftFlightCheck.ask { flying ->
                    runOnUiThread {
                        // Never format from a screen the pilot has left: the answer can arrive late.
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (flying == false) {
                            doFormatSdCard()
                        } else {
                            android.widget.Toast.makeText(this,
                                if (flying == true) "The card was not formatted. The aircraft is flying."
                                else "The card was not formatted. The app could not confirm that the aircraft is on the ground.",
                                android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun doFormatSdCard() {
        val button = findViewById<android.widget.Button>(R.id.sdCardFormatButton)
        val status = findViewById<TextView>(R.id.sdCardStatus)
        button.isEnabled = false; button.alpha = 0.45f
        status.text = "Formatting…"; status.visibility = android.view.View.VISIBLE
        AircraftStorage.formatSdCard { error ->
            runOnUiThread {
                // NOT "done": the camera has taken the request; the CARD STATE, re-read by the
                // poll, is what says it finished.
                status.text = if (error == null) "The camera accepted the format command."
                              else "The aircraft did not format the card."
                status.visibility = android.view.View.VISIBLE
            }
        }
    }

    private fun slotName(prefs: android.content.SharedPreferences, slot: Int): String =
        prefs.getString(vKey(slot, "name"), "")?.takeIf { it.isNotBlank() } ?: "Server $slot"

    /**
     * The server buttons and the one-line summary — everything in section 2 that the servers
     * screen can change.
     *
     * Derived text only, so it is safe to call on every resume: it attaches no listener and
     * touches no field the pilot is editing.
     */
    private fun paintVideoSummary(prefs: android.content.SharedPreferences) {
        val summary = findViewById<TextView>(R.id.videoSummary) ?: return
        findViewById<android.widget.RadioButton>(R.id.videoServer1)?.text = slotName(prefs, 1)
        findViewById<android.widget.RadioButton>(R.id.videoServer2)?.text = slotName(prefs, 2)

        val slot = activeVideoSlot(prefs)
        val host = prefs.getString(vKey(slot, "host"), "") ?: ""
        if (host.isEmpty()) {
            summary.text = "No video server set. Type the server settings below."
            return
        }
        val transport = VideoTransport.fromPref(prefs.getString(vKey(slot, "transport"), null))
        val port = prefs.getInt(
            vKey(slot, if (transport == VideoTransport.SRT) "srt_port" else "rtsp_port"),
            transport.defaultPort)
        val other = if (slot == 1) 2 else 1
        val team = when (prefs.getString(vKey(slot, "advertise"), "self")) {
            "off" -> "the team gets no video address"
            "other" -> "team plays from ${prefs.getString(vKey(other, "host"), "") ?: ""}:" +
                    prefs.getInt(vKey(other, "rtsp_port"), VideoTransport.RTSP.defaultPort)
            else -> "team plays from $host:" +
                    prefs.getInt(vKey(slot, "rtsp_port"), VideoTransport.RTSP.defaultPort)
        }
        // The path on its own line: it is the name the server sees, and with the random token
        // on it cannot be read from the broadcast id alone.
        val path = StreamPath.compose(
            prefs.getString(vKey(slot, "streamid"), "") ?: "",
            prefs.getBoolean(vKey(slot, "random_path"), false))
        summary.text = "${slotName(prefs, slot)} · $host · ${transport.label} $port · $team" +
            "\nStream path $path"
    }

    /**
     * Copies the ACTIVE slot onto the plain `video_*` keys that [DroneVideoStreamer] reads.
     * A short name for [VideoServersPanel.mirrorActiveSlot], the one mirror.
     *
     * ⚠ The streamer knows nothing about slots, so an edit that is not mirrored is an edit the
     * stream never sees. Two places change WHICH slot is active — this screen's radios and
     * [AppModeTransition] — and both mirror.
     */
    private fun mirrorActiveSlot(prefs: android.content.SharedPreferences) =
        // ⚠ THIS USED TO BE A SECOND COPY, AND IT HAD DRIFTED: it never wrote the three
        // read-leg keys, so switching the active server here sent the new server's host with
        // the old server's read scheme, port and passphrase. One mirror now — see its doc.
        VideoServersPanel.mirrorActiveSlot(prefs)


    /** Preference key for one field of one video server slot: the one helper, in the panel. */
    private fun vKey(slot: Int, base: String) = VideoServersPanel.vKey(slot, base)

    /** The server the video goes to now: 1 or 2. */
    private fun activeVideoSlot(prefs: android.content.SharedPreferences): Int =
        if (prefs.getInt(KEY_V_ACTIVE_SLOT, 1) == 2) 2 else 1


    /**
     * Locks the active-server toggle without hiding which server is active.
     *
     * LOCKED IS NOT DISABLED — the same rule the channel rows follow. The buttons keep full
     * contrast and their tint, and stop taking touches. A pilot must always be able to SEE
     * where the video is going; the lock exists to stop an accidental swap, not to hide the
     * destination.
     */
    private fun lockVideoServerToggle(locked: Boolean) {
        for (id in listOf(R.id.videoServer1, R.id.videoServer2)) {
            findViewById<android.widget.RadioButton>(id)?.apply {
                isClickable = !locked
                isFocusable = !locked
            }
        }
    }



    companion object {
        private const val TAG = "TakConnectActivity"
        /** Which rail group to open: an index into `railTabs`. See [setupRail]. */
        private const val EXTRA_RAIL_TAB = "rail_tab"
        private const val REQUEST_CODE_DTED_PICK = 2001
        private const val REQUEST_CODE_MSG_EXPORT = 2002
        private const val REQUEST_CODE_MSG_IMPORT = 2003
        /** Shared with the flight screen, which reads the TAK lock to gate its channel dialog. */
        internal const val PREFS = "takpilot2_tak"

        /** Push-to-record needs the microphone at runtime — see onRecordTapped. */
        private const val REQ_MIC_PREFLIGHT = 4101
        // The TAK connection keys (host, ports, username, callsign, certificate paths, uid,
        // and the Elevated account's "chb_*" set) live in TakServerPanel, which owns the
        // fields that write them. This screen had a second, unused set of the same names.

        private const val KEY_V_HOST = "video_host"
        private const val KEY_V_PORT = "video_port"

        /** The one slot-key helper, [VideoServersPanel.vKey], for the migrations below. */
        private fun slotKey(slot: Int, base: String) = VideoServersPanel.vKey(slot, base)

        /**
         * Moves a single-server configuration into slot 1, once.
         *
         * An install upgrading from a build that had ONE video server keeps its settings on the
         * plain `video_*` keys. Copying them into slot 1 is what stops the upgrade looking like the
         * video configuration was wiped.
         *
         * It runs one time and marks itself done. It must not run again: after the first edit the
         * slot is the truth and the plain keys are only a mirror of it, so copying back would undo
         * whatever the pilot last did on the other server.
         */
        internal fun migrateVideoSlots(prefs: android.content.SharedPreferences) {
            if (prefs.getBoolean(KEY_V_SLOTS_MIGRATED, false)) return
            prefs.edit()
                .putString(slotKey(1, "name"), "Server 1")
                .putString(slotKey(1, "host"), prefs.getString(KEY_V_HOST, "") ?: "")
                .putInt(slotKey(1, "port"), prefs.getInt(KEY_V_PORT, 8554))
                .putString(slotKey(1, "user"), prefs.getString(KEY_V_USER, "") ?: "")
                .putString(slotKey(1, "pass"), prefs.getString(KEY_V_PASS, "") ?: "")
                .putString(slotKey(1, "streamid"), prefs.getString(KEY_V_STREAMID, "") ?: "")
                // The old `video_tcp` boolean is NOT read across. It could only say UDP or TCP,
                // and UDP no longer exists; every upgrading controller starts on RTSP, which is
                // what all of them were flying.
                .putString(slotKey(1, "transport"), VideoTransport.RTSP.prefValue)
                .putString(slotKey(1, "profile"), prefs.getString(KEY_V_PROFILE, "standard") ?: "standard")
                .putString(slotKey(1, "codec"), prefs.getString(KEY_V_CODEC, null) ?: VideoCodec.H264.prefValue)
                // Slot 2 starts empty and inherits only the defaults. A half-filled second server
                // would be worse than an obviously blank one.
                .putString(slotKey(2, "name"), "Server 2")
                .putInt(slotKey(2, "port"), 8554)
                .putString(slotKey(2, "transport"), VideoTransport.RTSP.prefValue)
                .putString(slotKey(2, "profile"), "standard")
                .putString(slotKey(2, "codec"), VideoCodec.H264.prefValue)
                .putInt(KEY_V_ACTIVE_SLOT, 1)
                .putBoolean(KEY_V_SLOTS_MIGRATED, true)
                .apply()
            AppLog.i(TAG, "video config migrated to slot 1")
        }

        /**
         * Second slot migration: ONE port became a port PER PROTOCOL.
         *
         * It needs its own flag because [migrateVideoSlots] has already run on every upgraded
         * controller and will never run again.
         *
         * ⚠ **Which protocol the old port belonged to depends on the slot's transport.** A slot
         * left on RTSP had an RTSP port; a slot already switched to SRT had an SRT ingest port, and
         * its RTSP port was never asked for — the build used the constant 8554 for it, so that is
         * what goes in.
         *
         * The login is NOT split. One pair authorises the publish on either protocol: SRT has no
         * login of its own, and the media server reads the same credentials out of the stream id.
         *
         * ⚠ It also recovers from a SHORT-LIVED SPLIT LAYOUT that earlier development builds
         * wrote (`rtsp_user`/`rtsp_pass`). Those keys are read back into the one login if the
         * original is empty, so a controller that ran one of those builds does not come up with
         * no credentials.
         */
        internal fun migrateVideoProtocolSplit(prefs: android.content.SharedPreferences) {
            if (prefs.getBoolean(KEY_V_PROTO_SPLIT_MIGRATED, false)) return
            val e = prefs.edit()
            for (slot in 1..2) {
                val oldPort = prefs.getInt(slotKey(slot, "port"), VideoTransport.RTSP.defaultPort)
                val onSrt = VideoTransport.fromPref(prefs.getString(slotKey(slot, "transport"), null)) ==
                        VideoTransport.SRT
                if (!prefs.contains(slotKey(slot, "rtsp_port"))) {
                    e.putInt(slotKey(slot, "rtsp_port"),
                        if (onSrt) VideoTransport.RTSP.defaultPort else oldPort)
                }
                if (!prefs.contains(slotKey(slot, "srt_port"))) {
                    e.putInt(slotKey(slot, "srt_port"),
                        if (onSrt) oldPort else VideoTransport.SRT.defaultPort)
                }
                // Recover a login left behind by the split-layout builds.
                if ((prefs.getString(slotKey(slot, "user"), "") ?: "").isEmpty()) {
                    prefs.getString(slotKey(slot, "rtsp_user"), null)?.takeIf { it.isNotEmpty() }
                        ?.let { e.putString(slotKey(slot, "user"), it) }
                }
                if ((prefs.getString(slotKey(slot, "pass"), "") ?: "").isEmpty()) {
                    prefs.getString(slotKey(slot, "rtsp_pass"), null)?.takeIf { it.isNotEmpty() }
                        ?.let { e.putString(slotKey(slot, "pass"), it) }
                }
                // The passphrase only changed key name.
                if (!prefs.contains(slotKey(slot, "srt_phrase"))) {
                    e.putString(slotKey(slot, "srt_phrase"),
                        prefs.getString(slotKey(slot, "srtpass"), "") ?: "")
                }
            }
            e.putBoolean(KEY_V_PROTO_SPLIT_MIGRATED, true).apply()
            AppLog.i(TAG, "video config migrated to a port per protocol")
        }


        /** Internal: the first-run rule reads all three locks; this is the battery lock. */
        internal const val KEY_AIRCRAFT_LOCKED = "aircraft_config_locked"
        internal const val KEY_TAK_LOCKED = "tak_config_locked"
        internal const val KEY_VIDEO_LOCKED = "video_config_locked"
        /** The lock of the AirData group. */
        internal const val KEY_AIRDATA_LOCKED = "airdata_config_locked"

        private const val KEY_V_USER = "video_user"
        /** Named constant, not a literal. The save site used a bare "video_pass" while the
         *  restore site did not exist at all — a constant makes the pair impossible to miss. */
        private const val KEY_V_PASS = "video_pass"
        internal const val KEY_V_STREAMID = "video_streamid"
        // The plain transport, port-per-protocol, passphrase and advertisement keys
        // (video_transport, video_rtsp_port, video_srt_port, video_srt_passphrase, video_adv_*)
        // had constants here for this screen's own copy of the mirror. That copy is gone — it had
        // drifted, see VideoServersPanel.mirrorActiveSlot — and the one mirror names every key
        // it writes in one place. Do not reintroduce a second set of names for them here.

        /** Guard for [migrateVideoProtocolSplit]. Separate from the slot-migration flag, which
         *  has already run everywhere and cannot carry a second meaning. */
        internal const val KEY_V_PROTO_SPLIT_MIGRATED = "video_port_per_protocol_migrated"

        private const val KEY_V_PROFILE = "video_profile"
        /** The outbound codec ("h264"/"h265") — read by VideoStreamerHolder.buildConfig. */
        private const val KEY_V_CODEC = "video_codec"
        /** Which of the two video-server slots is live: 1 or 2. The slot keys themselves are
         *  built by [vKey]; these plain keys stay as the mirror every consumer reads. */
        private const val KEY_V_ACTIVE_SLOT = "video_active_slot"
        /** One-shot marker for [migrateVideoSlots]. */
        internal const val KEY_V_SLOTS_MIGRATED = "video_slots_migrated"
    }

    /** Action-bar menu button behaves the same as the system back gesture. */
    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

}

