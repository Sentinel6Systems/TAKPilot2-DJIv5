package com.dji.sdk.sample.tak

import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.dji.sdk.sample.R
import com.taklite.client.tak.TakCertEnroller
import com.taklite.client.tak.TakManager
import com.taklite.client.tak.TakMissionClient
import com.taklite.util.AppLog
import java.util.UUID

/**
 * The TAK server connection — BOTH ACCOUNTS — in the TAK group of Pre-Flight.
 *
 * ⚠ THIS WAS A SCREEN OF ITS OWN (`TakServerActivity`), behind a
 * "Configure TAK Server" button, because a column of it on the one long Pre-Flight page
 * buried the things that change. Pre-Flight now has a left rail and shows one group at a time,
 * so the configuration is on the TAK page again, below the generated summary.
 * This class is not an Activity: [TakConnectActivity] owns the views, calls
 * [bind] one time, and passes on its resume and pause.
 *
 * ## The two accounts
 *
 *  - **Standard** is the connection every message goes out on. Its channels are this aircraft's
 *    audience.
 *  - **Elevated** is a second certificate under its own TAK Server username, so the live-video
 *    link reaches only the channel that account is in.
 *
 * They share the host and both ports: one controller, two certificates.
 *
 * ## What this panel does NOT own
 *
 *  - **The split policy.** `TakManager.videoFor` decides which connection carries the video
 *    url. This panel only decides whether a second connection exists at all.
 *  - **The channel state.** The server holds it. Both lists are mirrors that follow it, and a
 *    tick is a request, not a local truth — the list is read again after every write.
 *
 * ⚠ **THE TAK LOCK IS IN THIS PANEL**, beside the server host, and [bind] sets it up last.
 *
 * @param onChanged called when the connection or the channels change. The host paints its
 *   generated summaries again.
 * @param onVideoIdsChanged called when a new callsign changed a video Broadcast ID. The video
 *   cards are on the same screen and must show the new value.
 */
class TakServerPanel(
    private val activity: AppCompatActivity,
    private val onChanged: () -> Unit = {},
    private val onVideoIdsChanged: () -> Unit = {},
) {

    // The code below was written inside an Activity. These names keep it unchanged.
    private val applicationContext: android.content.Context get() = activity.applicationContext
    private val filesDir: java.io.File get() = activity.filesDir
    private val MODE_PRIVATE = android.content.Context.MODE_PRIVATE
    private fun getSharedPreferences(name: String, mode: Int) =
        activity.getSharedPreferences(name, mode)
    private fun <T : View?> findViewById(id: Int): T = activity.findViewById<T>(id)
    /** A late answer from the network must not touch the views of a screen that is gone. */
    private fun runOnUiThread(block: () -> Unit) =
        activity.runOnUiThread { if (!activity.isDestroyed) block() }

    private lateinit var status: TextView

    /** Wires the panel. Call ONE time, after the layout is set and before the host's locks. */
    fun bind() {
        AppLog.v(TAG, "bind")

        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)

        // ⚠ BASIC HAS ONE TAK ACCOUNT. Hiding the section is the VISIBLE half only — the socket,
        // splitConfigured and chb_enabled were already torn down by AppModeTransition, and every
        // dial path below is gated on the same predicate (see connectVideoChannelWithCerts).
        // Nothing here may re-enroll or re-dial: a screen that could would put the split back
        // behind a UI that no longer mentions it.
        if (!AppMode.elevatedAccountAllowed(prefs)) {
            findViewById<android.view.View>(R.id.takElevatedSection).visibility =
                android.view.View.GONE
        }

        val host = findViewById<EditText>(R.id.takHost)
        val enrollPort = findViewById<EditText>(R.id.takEnrollPort)
        val cotPort = findViewById<EditText>(R.id.takCotPort)
        val username = findViewById<EditText>(R.id.takUsername)
        val password = findViewById<EditText>(R.id.takPassword)
        val callsign = findViewById<EditText>(R.id.takCallsign)
        status = findViewById(R.id.takStatus)

        // Restore last-used values (except password).
        host.setText(prefs.getString(KEY_HOST, ""))
        enrollPort.setText(prefs.getInt(KEY_ENROLL_PORT, 8446).toString())
        cotPort.setText(prefs.getInt(KEY_COT_PORT, 8089).toString())
        username.setText(prefs.getString(KEY_USERNAME, ""))
        callsign.setText(prefs.getString(KEY_CALLSIGN, "sUAS"))
        // Letters, digits, - and _ only: the video Broadcast ID takes the
        // callsign by default, and a space there breaks a stream. See SafeName.
        SafeNameField.attach(callsign)
        // An eye in each password field, so a pilot can check what was typed (PasswordEye).
        PasswordEye.attach(password)
        PasswordEye.attach(findViewById(R.id.takVideoPassword))

        // Camera look-point toggle (applies live to the running bridge + persists).
        val cameraPoint = findViewById<android.widget.CheckBox>(R.id.takCameraPoint)
        cameraPoint.isChecked = prefs.getBoolean(KEY_CAMERA_POINT, false)
        cameraPoint.setOnCheckedChangeListener { _, isOn ->
            prefs.edit().putBoolean(KEY_CAMERA_POINT, isOn).apply()
            TakBridgeHolder.setCameraPointEnabled(isOn)
        }
        TakBridgeHolder.setCameraPointEnabled(cameraPoint.isChecked)

        // My Channels. The channels come from the server and go back to the server, and no
        // <dest group> goes on any message — that attribute is what once made the server drop
        // every marker.
        refreshChannels()
        // The server pushes t-x-g-c when the channels change, from this controller or from a
        // server administrator. Listening beats a timer: the screen follows in about a
        // second, and it asks the server nothing while nothing changes.
        TakManager.getInstance().addGroupChangeListener(groupChangeListener)
        // AND read them again when TAK connects. The refresh above needs a connection, so a
        // screen opened before TAK is up would otherwise show an empty list for ever.
        TakManager.getInstance().addListener(connectionListener)

        // ⚠ THE LISTENERS ABOVE HOLD THIS ACTIVITY. TakManager outlives the screen, so they are
        // removed in onDestroy below. Without that this Activity leaks and its dead views are
        // repainted.

        // Reflect live state on open. Auto-connect already happened at app launch
        // (TakAutoConnect.attemptOnAppLaunch, from the home screen) — if we're still not
        // connected but have saved certs, try again here too (covers the case where this
        // screen is opened before that first attempt lands, or after a manual disconnect).
        when {
            TakManager.getInstance().isConnected -> {
                // Track it, so connectionListener can correct this line if the link later drops
                // while the pilot is sitting on this screen.
                trackedCallsign = callsign.text.toString().trim().ifEmpty { "sUAS" }
                setStatus("Connected. The aircraft position is sent to TAK.", ContextCompat.getColor(applicationContext, R.color.tp_state_go))
            }
            prefs.getBoolean(KEY_LOGGED_OUT, false) ->
                setStatus("Logged out. Type the host, the username and the password to sign in.", ContextCompat.getColor(applicationContext, R.color.tp_text_secondary))
            hasSavedCerts(prefs) -> {
                // ⚠ NO DIAL FROM HERE ANY MORE. As a screen of its own this code
                // dialled when it opened. It is now part of Pre-Flight, whose onResume calls
                // TakAutoConnect.retryIfDown at the same moment, and TakManager.connect() is
                // not reentrant: two dials at once can leave a second socket thread that
                // publishes for the same uid. One dial, from the host. This line only says so,
                // and connectionListener paints the result.
                trackedCallsign = callsign.text.toString().trim().ifEmpty { "sUAS" }
                setStatus("Connecting again with the saved enrollment…", ContextCompat.getColor(applicationContext, R.color.tp_text_secondary))
            }
            else -> setStatus("Not connected.", ContextCompat.getColor(applicationContext, R.color.tp_text_secondary))
        }

        findViewById<Button>(R.id.takConnectButton).setOnClickListener {
            AppLog.v(TAG, "tap: Connect")
            // Held down for the whole attempt, the same way Apply does it and for a
            // stronger reason. Enrollment is seconds long (RSA-2048 keygen + three HTTPS round
            // trips) and `isConnected` stays false throughout, so the guard below is no
            // defence against a second tap. Two enrolments in flight write the SAME two files
            // (tak_clientcert.p12, tak_truststore.p12) with no temp-and-rename, each with its
            // own key pair, and then both call the non-reentrant TakManager.connect() — which
            // can leave an orphaned second TakClient socket thread publishing PLI for the same
            // uid, or load a half-written keystore and fail TLS in a way that looks nothing
            // like "you tapped twice".
            setConnectBusy(true)
            val h = host.text.toString().trim()
            val u = username.text.toString().trim()
            val p = password.text.toString()
            val cs = callsign.text.toString().trim().ifEmpty { "sUAS" }
            if (!SafeName.isValid(cs)) {
                setStatus("The callsign takes letters, digits, - and _ only. " +
                    "Not allowed: ${SafeName.badChars(cs)}.",
                    ContextCompat.getColor(applicationContext, R.color.tp_state_danger))
                setConnectBusy(false)
                return@setOnClickListener
            }
            val ep = enrollPort.text.toString().trim().toIntOrNull() ?: 8446
            val cp = cotPort.text.toString().trim().toIntOrNull() ?: 8089

            if (TakManager.getInstance().isConnected) {
                val savedCallsign = prefs.getString(KEY_CALLSIGN, "sUAS") ?: "sUAS"
                if (cs == savedCallsign) {
                    setStatus("Already connected.", ContextCompat.getColor(applicationContext, R.color.tp_state_go))
                    setConnectBusy(false)
                    return@setOnClickListener
                }
                changeCallsignWhileConnected(prefs, savedCallsign, cs)
                setConnectBusy(false)
                return@setOnClickListener
            }
            val prefsCallsignBefore = prefs.getString(KEY_CALLSIGN, null)
            prefs.edit()
                .putString(KEY_HOST, h.ifEmpty { prefs.getString(KEY_HOST, "") })
                .putInt(KEY_ENROLL_PORT, ep)
                .putInt(KEY_COT_PORT, cp)
                .putString(KEY_USERNAME, u.ifEmpty { prefs.getString(KEY_USERNAME, "") })
                .putString(KEY_CALLSIGN, cs)
                .apply()
            followCallsignInVideo(prefs, oldCallsign = prefsCallsignBefore, newCallsign = cs)

            // If we already enrolled before, reconnect with saved certs — no password needed.
            if (hasSavedCerts(prefs) && p.isEmpty()) {
                reconnectFromSaved(prefs, cs)
                return@setOnClickListener
            }
            if (h.isEmpty() || u.isEmpty() || p.isEmpty()) {
                setStatus("The first enrollment needs the host, the username and the password.",
                    ContextCompat.getColor(applicationContext, R.color.tp_state_danger))
                setConnectBusy(false)
                return@setOnClickListener
            }
            enrollAndConnect(h, ep, cp, u, p, cs)
        }

        findViewById<Button>(R.id.takDisconnectButton).setOnClickListener {
            AppLog.v(TAG, "tap: Disconnect / Log out")
            // Full LOG OUT: stop everything AND clear the saved enrollment so the app won't silently
            // reconnect the old user, and a different user can enroll cleanly. Each teardown step is
            // guarded — a throw from the closing socket must NOT abort the logout (that crash was
            // why logout never stuck). clearEnrollment + the logged-out flag always run.
            runCatching { VideoStreamerHolder.stop() }
            runCatching { TakBridgeHolder.stop() }
            runCatching { TakManager.getInstance().disconnect() }
            runCatching { TakForegroundService.stop(applicationContext) }
            runCatching { clearEnrollment(prefs) }
            // Reset the UI fields so it's clearly a fresh login.
            username.setText("")
            password.setText("")
            // clearEnrollment() above already cleared cert B's files/prefs and disconnected it —
            // this just resets THIS screen's Elevated-account fields to match.
            runCatching { findViewById<android.widget.Switch>(R.id.takVideoChannelEnabled).isChecked = false }
            runCatching { findViewById<EditText>(R.id.takVideoUsername).setText("") }
            runCatching { findViewById<EditText>(R.id.takVideoPassword).setText("") }
            runCatching { findViewById<android.widget.LinearLayout>(R.id.takVideoChannelsList).removeAllViews() }
            setVideoChannelStatus("", ContextCompat.getColor(applicationContext, R.color.tp_text_secondary))
            setStatus("Logged out. Type the host, the username and the password to sign in as a different user.",
                ContextCompat.getColor(applicationContext, R.color.tp_text_secondary))
        }

        setupVideoChannelSection(prefs, host, enrollPort, cotPort)
        // LAST, deliberately. Every setup above populates and enables its own fields, so a lock
        // applied before them would be undone on the way past.
        setupTakLock()
    }

    fun onResume() {
        TakManager.getInstance().addListener(connectionListener)
        TakManager.getInstance().addGroupChangeListener(groupChangeListener)
    }

    fun onPause() {
        TakManager.getInstance().removeListener(connectionListener)
        TakManager.getInstance().removeGroupChangeListener(groupChangeListener)
    }

    /**
     * A NEW CALLSIGN WITHOUT A LOG OUT.
     *
     * Before this, the button answered "Already connected." and the callsign did not change
     * until the pilot logged out and enrolled again with the password. The certificates do not
     * depend on the callsign, so the saved enrollment connects again under the new name.
     *
     * The connection is made again by [TakAutoConnect.reconnect], the one path that also
     * starts the bridge and the service with the callsign from the preferences. It refuses a
     * second attempt while one is in progress.
     *
     * ⚠ NOT WHILE THE VIDEO IS LIVE OR THE AIRCRAFT FLIES. The reconnect closes the socket that
     * carries the aircraft's position and starts the bridge again. The flying state is the
     * bridge's own, which is null when the flight screen stopped the bridge; the change is not
     * destructive, so that reading is enough here.
     */
    private fun changeCallsignWhileConnected(
        prefs: android.content.SharedPreferences, oldCallsign: String, newCallsign: String,
    ) {
        val danger = ContextCompat.getColor(applicationContext, R.color.tp_state_danger)
        if (VideoStreamerHolder.isActive) {
            setStatus("Stop LIVE before you change the callsign.", danger)
            return
        }
        if (TakBridgeHolder.hud()?.isFlying == true) {
            setStatus("The aircraft is flying. Land before you change the callsign.", danger)
            return
        }
        if (TakAutoConnect.connecting) {
            setStatus("A connection attempt is in progress. Touch the button again in a moment.",
                ContextCompat.getColor(applicationContext, R.color.tp_state_unknown))
            return
        }
        AppLog.i(TAG, "callsign changed while connected — reconnecting with the saved enrollment")
        prefs.edit().putString(KEY_CALLSIGN, newCallsign).apply()
        followCallsignInVideo(prefs, oldCallsign = oldCallsign, newCallsign = newCallsign)
        trackedCallsign = newCallsign
        if (TakAutoConnect.reconnect(applicationContext)) {
            setStatus("Callsign changed to \"$newCallsign\". Connecting again…",
                ContextCompat.getColor(applicationContext, R.color.tp_state_unknown))
        } else {
            setStatus("The callsign is saved, but the connection did not start again. " +
                "Touch the button again.", danger)
        }
        onChanged()
    }

    /**
     * The TAK configuration lock, now the only lock on this screen.
     *
     * The channel rows are built in code, so [ConfigLock.apply] cannot reach them by id — they
     * are painted again instead, and each row reads the lock as it is built. Both lists need
     * that, not just the Standard one.
     */
    private fun setupTakLock() {
        ConfigLock.install(
            activity, R.id.takLockConfig, TakConnectActivity.KEY_TAK_LOCKED, takLockedFields,
            "Unlock TAK server settings?",
            "The lock prevents an accidental change to a server that works. " +
                "A wrong value stops the aircraft sending data to your team.",
            afterChange = {
                renderChannels(latestChannels)
                if (latestVideoChannels.isNotEmpty()) renderVideoChannels(latestVideoChannels)
            },
        )
    }

    private val takLockedFields = listOf(
        R.id.takHost, R.id.takEnrollPort, R.id.takCotPort,
        R.id.takUsername, R.id.takPassword, R.id.takCallsign,
        R.id.takDisconnectButton,
        // The Elevated account locks with the server fields — it is the MORE privileged
        // account, and a stray tap on its switch would put video on every channel.
        R.id.takVideoChannelEnabled, R.id.takVideoUsername, R.id.takVideoPassword,
        R.id.takVideoConnectButton,
    )

    private fun enrollAndConnect(
        host: String, enrollPort: Int, cotPort: Int,
        username: String, password: String, droneCallsign: String,
    ) {
        // Check the obvious thing first. Without this the enrollment goes ahead, the socket
        // fails somewhere inside TLS, and the pilot gets a stack-shaped message about a handshake
        // — which reads as "the TAK server is broken" when the truth is there is no network at
        // all. One plain sentence, before anything else happens.
        if (!NetworkStatus.hasInternet(activity)) {
            AppLog.w(TAG, "enroll aborted — no validated network")
            setStatus("No network connection. Connect to Wi-Fi or mobile data, then try again.",
                ContextCompat.getColor(applicationContext, R.color.tp_state_danger))
            setConnectBusy(false)
            return
        }
        setStatus("Enrolling with $host:$enrollPort …", ContextCompat.getColor(applicationContext, R.color.tp_text_secondary))

        // Stable pilot uid persisted across restarts.
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        var uid = prefs.getString(KEY_UID, "") ?: ""
        if (uid.isEmpty()) {
            uid = "TAKPilot2-" + UUID.randomUUID().toString().substring(0, 8)
            prefs.edit().putString(KEY_UID, uid).apply()
        }
        // The drone gets its own distinct uid so it shows as a separate air track.
        val droneUid = "$uid-DRONE"

        Thread {
            TakCertEnroller.enroll(host, enrollPort, username, password, uid, filesDir,
                object : TakCertEnroller.EnrollmentCallback {
                    override fun onSuccess(trustStorePath: String, clientCertPath: String) {
                        // Persist certs so we never have to re-enroll — future connects reuse these.
                        prefs.edit()
                            .putString(KEY_TRUSTSTORE, trustStorePath)
                            .putString(KEY_CLIENTCERT, clientCertPath)
                            .putBoolean(KEY_LOGGED_OUT, false)   // new enrollment → allow auto-reconnect again
                            .apply()
                        runOnUiThread { setStatus("Enrolled. Connecting …", ContextCompat.getColor(applicationContext, R.color.tp_text_secondary)) }
                        // connectWithCerts re-enables the button on its way through, but
                        // it can also throw (an unreadable keystore, a TakClient constructor
                        // failure) — and this runs on a worker thread, where nothing would
                        // catch it. Without this the button stays dead for the life of the
                        // screen and the pilot cannot retry at all.
                        runCatching {
                            connectWithCerts(uid, username, droneUid, droneCallsign,
                                host, cotPort, trustStorePath, clientCertPath)
                        }.onFailure {
                            AppLog.e(TAG, "connect after enrollment failed: ${it.message}", it)
                            runOnUiThread {
                                setStatus("Enrolled, but the connection failed: ${it.message}",
                                    ContextCompat.getColor(applicationContext, R.color.tp_state_danger))
                            }
                            setConnectBusy(false)
                        }
                    }

                    override fun onError(error: String) {
                        runOnUiThread { setStatus("Error: $error", ContextCompat.getColor(applicationContext, R.color.tp_state_danger)) }
                        setConnectBusy(false)
                    }
                })
        }.start()
    }

    /** Connect using already-enrolled cert files (no re-enrollment / re-entry of password). */
    private fun connectWithCerts(
        uid: String, username: String, droneUid: String, droneCallsign: String,
        host: String, cotPort: Int, trustStorePath: String, clientCertPath: String,
    ) {
        val certPw = TakCertEnroller.DEFAULT_P12_PASSWORD
        trackedCallsign = droneCallsign
        TakManager.getInstance().connect(
            uid, droneCallsign, "Cyan", "Team Member",
            host, cotPort, trustStorePath, certPw, clientCertPath, certPw,
        )
        runOnUiThread {
            // This used to paint a green "Connected." the instant connect() returned.
            // connect() is fire-and-forget — it starts TakClient's socket thread and returns,
            // so a dead server, a wrong port or a revoked cert all left the screen asserting a
            // connection that never happened. Report the state we can actually vouch for
            // (trying) and let connectionListener paint the answer when the socket reports it.
            // "Unknown" is its own state here, per the standing rule — not a guess either way.
            setStatus("Connecting to $host:$cotPort as \"$droneCallsign\"…",
                ContextCompat.getColor(applicationContext, R.color.tp_state_unknown))
            // Both async routes (fresh enrolment and saved-cert reconnect) end here, so this is
            // the one place the Connect button comes back for a successful attempt.
            setConnectBusy(false)
            // Started regardless of the outcome, deliberately: the bridge records the flight
            // locally with no server and no network, and the service keeps the process alive
            // for TakClient's reconnect loop. Only the STATUS was ever the lie here.
            TakBridgeHolder.start(droneUid, droneCallsign)
            TakForegroundService.start(applicationContext, droneCallsign)
        }
    }

    /**
     * The callsign whose connection this screen is following — set when it starts an attempt,
     * or on open if a connection is already live. Non-null is also the signal that this screen
     * has standing to report a failure: while it is null, an unrelated disconnect event must
     * not paint a red failure over a screen the pilot has not connected from.
     */
    @Volatile private var trackedCallsign: String? = null

    /** Reconnect using saved certs + saved server settings, no UI entry needed. */
    private fun reconnectFromSaved(prefs: android.content.SharedPreferences, droneCallsign: String) {
        val host = prefs.getString(KEY_HOST, "") ?: ""
        val username = prefs.getString(KEY_USERNAME, "") ?: ""
        val cotPort = prefs.getInt(KEY_COT_PORT, 8089)
        val ts = prefs.getString(KEY_TRUSTSTORE, "") ?: ""
        val cc = prefs.getString(KEY_CLIENTCERT, "") ?: ""
        var uid = prefs.getString(KEY_UID, "") ?: ""
        if (uid.isEmpty()) {
            uid = "TAKPilot2-" + UUID.randomUUID().toString().substring(0, 8)
            prefs.edit().putString(KEY_UID, uid).apply()
        }
        if (host.isEmpty() || ts.isEmpty() || cc.isEmpty()) {
            setStatus("The saved enrollment is not complete. Enroll again.", ContextCompat.getColor(applicationContext, R.color.tp_state_danger))
            setConnectBusy(false)
            return
        }
        // Same reasoning as the enrolment path — connectWithCerts frees the button itself,
        // but it runs on this worker thread, so a throw here would otherwise strand it disabled.
        Thread {
            runCatching {
                connectWithCerts(uid, username, "$uid-DRONE", droneCallsign, host, cotPort, ts, cc)
            }.onFailure {
                AppLog.e(TAG, "reconnect from saved enrollment failed: ${it.message}", it)
                runOnUiThread {
                    setStatus("Could not connect: ${it.message}",
                        ContextCompat.getColor(applicationContext, R.color.tp_state_danger))
                }
                setConnectBusy(false)
            }
        }.start()
    }

    /** Delete the saved enrollment (cert files + prefs) so a different user can sign in clean.
     *  Also clears cert B (the Elevated account) — a logout must not leave a second,
     *  more-privileged certificate behind for the next person to sign in on top of. */
    private fun clearEnrollment(prefs: android.content.SharedPreferences) {
        val ts = prefs.getString(KEY_TRUSTSTORE, "") ?: ""
        val cc = prefs.getString(KEY_CLIENTCERT, "") ?: ""
        if (ts.isNotEmpty()) { val f = java.io.File(ts); val ok = runCatching { f.delete() }.getOrDefault(false); com.taklite.util.AppLog.i("TakConnect", "delete truststore $ts -> $ok (exists=${f.exists()})") }
        if (cc.isNotEmpty()) { val f = java.io.File(cc); val ok = runCatching { f.delete() }.getOrDefault(false); com.taklite.util.AppLog.i("TakConnect", "delete clientcert $cc -> $ok (exists=${f.exists()})") }
        // Also nuke any cert files by their well-known names, in case the prefs paths drifted.
        listOf("tak_clientcert.p12", "tak_truststore.p12").forEach {
            val f = java.io.File(filesDir, it); if (f.exists()) { val ok = runCatching { f.delete() }.getOrDefault(false); com.taklite.util.AppLog.i("TakConnect", "delete $it -> $ok") }
        }
        prefs.edit()
            .remove(KEY_TRUSTSTORE)
            .remove(KEY_CLIENTCERT)
            .remove(KEY_UID)
            .remove(KEY_USERNAME)
            .remove(KEY_CHANNELS)
            .putBoolean(KEY_LOGGED_OUT, true)   // block auto-reconnect until a fresh enroll
            .apply()
        com.taklite.util.AppLog.i("TakConnect", "enrollment cleared")
        clearVideoEnrollment(prefs)
    }

    /** True if we have saved cert files on disk from a previous enrollment. */
    private fun hasSavedCerts(prefs: android.content.SharedPreferences): Boolean {
        val ts = prefs.getString(KEY_TRUSTSTORE, "") ?: ""
        val cc = prefs.getString(KEY_CLIENTCERT, "") ?: ""
        return ts.isNotEmpty() && cc.isNotEmpty() &&
            java.io.File(ts).exists() && java.io.File(cc).exists()
    }


    // ---- Elevated account (cert B) ----
    //
    // Cert B enrolls under its OWN TAK Server username/password (see TakCertEnroller's doc: the
    // username/password authenticate a CSR signing request, there is no cert file to "upload"),
    // so it lands in a different channel/group than cert A. It reuses cert A's host/enroll
    // port/CoT port — one aircraft, one controller, two certificates — only the username,
    // password and file-name prefix differ.

    /** Enroll cert B and, on success, connect the video channel. Mirrors [enrollAndConnect]. */
    private fun enrollAndConnectVideo(
        host: String, enrollPort: Int, cotPort: Int, username: String, password: String,
    ) {
        AppLog.v(TAG, "enrollAndConnectVideo: host=$host enrollPort=$enrollPort cotPort=$cotPort user=$username")
        // Basic has no second account. The button is inside the hidden section; this is the
        // backstop, so no path can enroll one. (A cert B minted here would sit unused behind a
        // hidden section — it could not change the first-run decision, which runs once and whose
        // flag survives an install over the top.)
        if (!AppMode.elevatedAccountAllowed(getSharedPreferences(PREFS, MODE_PRIVATE))) {
            AppLog.i(TAG, "Basic mode: Elevated enroll refused")
            return
        }
        // The same check cert A makes first. Without it the enrollment goes ahead, the socket
        // fails inside TLS, and the pilot gets a handshake message for what is really no
        // network at all.
        if (!NetworkStatus.hasInternet(activity)) {
            AppLog.w(TAG, "Elevated enroll aborted — no validated network")
            setVideoChannelStatus("No network connection. Connect to Wi-Fi or mobile data, then try again.",
                ContextCompat.getColor(applicationContext, R.color.tp_state_danger))
            return
        }
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        var uid = prefs.getString(KEY_CHB_UID, "") ?: ""
        if (uid.isEmpty()) {
            uid = "TAKPilot2-" + UUID.randomUUID().toString().substring(0, 8) + "-VIDEO"
            prefs.edit().putString(KEY_CHB_UID, uid).apply()
        }
        setVideoChannelStatus("Enrolling the Elevated account with $host:$enrollPort …",
            ContextCompat.getColor(applicationContext, R.color.tp_text_secondary))
        Thread {
            TakCertEnroller.enroll(host, enrollPort, username, password, uid, filesDir, "tak_video_",
                object : TakCertEnroller.EnrollmentCallback {
                    override fun onSuccess(trustStorePath: String, clientCertPath: String) {
                        prefs.edit()
                            .putString(KEY_CHB_TRUSTSTORE, trustStorePath)
                            .putString(KEY_CHB_CLIENTCERT, clientCertPath)
                            .putString(KEY_CHB_USERNAME, username)
                            .putBoolean(KEY_CHB_LOGGED_OUT, false)
                            .apply()
                        runOnUiThread {
                            setVideoChannelStatus("Enrolled. Connecting …",
                                ContextCompat.getColor(applicationContext, R.color.tp_text_secondary))
                        }
                        // Same reasoning as the cert A path: this runs on a worker thread, so a
                        // throw here reaches nothing but Android's default handler.
                        runCatching {
                            connectVideoChannelWithCerts(host, cotPort, trustStorePath, clientCertPath)
                        }.onFailure {
                            AppLog.e(TAG, "Elevated connect after enrollment failed: ${it.message}", it)
                            runOnUiThread {
                                setVideoChannelStatus("Enrolled, but the connection failed: ${it.message}",
                                    ContextCompat.getColor(applicationContext, R.color.tp_state_danger))
                            }
                        }
                    }

                    override fun onError(error: String) {
                        AppLog.w(TAG, "Elevated account enrollment failed: $error")
                        runOnUiThread {
                            setVideoChannelStatus("Error: $error",
                                ContextCompat.getColor(applicationContext, R.color.tp_state_danger))
                        }
                    }
                })
        }.start()
    }

    /** Connect cert B using already-enrolled files. Mirrors [connectWithCerts]. */
    private fun connectVideoChannelWithCerts(
        host: String, cotPort: Int, trustStorePath: String, clientCertPath: String,
    ) {
        // ⚠ THE FUNNEL, GATED. Every cert-B dial on this screen comes through here — enroll, the
        // switch, and the onCreate auto-redial — and this screen dials OUTSIDE
        // TakAutoConnect.reconnect, so the gate there does not cover it. Hiding the section in
        // Basic is not enough on its own. Defence in depth: the onCreate path is gated at its
        // own condition too.
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        if (!AppMode.elevatedAccountAllowed(prefs)) {
            AppLog.i(TAG, "Basic mode: Elevated dial refused")
            return
        }
        // ⚠ Queued on ElevatedChannel, never dialled from here directly. These calls come from
        // worker threads that outlive the screen (enrollment's onSuccess, the saved-cert
        // reconnect), and a direct dial could interleave with a clear elsewhere — stopping a
        // client before its thread started, which the shared core cannot survive. The channel
        // reads the mode again at the moment of the dial, and AGAIN after it. FORCED: a fresh
        // enrollment's certificates must be dialled even over a configured channel; the
        // channel waits for any just-started client to settle first.
        ElevatedChannel.dial(prefs, host, cotPort, trustStorePath, clientCertPath, force = true) {
            java.io.File(trustStorePath).exists() && java.io.File(clientCertPath).exists()
        }
        runOnUiThread {
            // "Connecting", not "connected": the socket is being dialled on its own thread and
            // nothing has answered yet. The channel list that follows is the proof it works.
            setVideoChannelStatus("Elevated account: connecting …",
                ContextCompat.getColor(applicationContext, R.color.tp_state_unknown))
            refreshVideoChannels()
        }
    }

    /** Reconnect cert B using saved certs, no UI entry needed. Mirrors [reconnectFromSaved]. */
    private fun reconnectVideoFromSaved(prefs: android.content.SharedPreferences) {
        val host = prefs.getString(KEY_HOST, "") ?: ""
        val cotPort = prefs.getInt(KEY_COT_PORT, 8089)
        val ts = prefs.getString(KEY_CHB_TRUSTSTORE, "") ?: ""
        val cc = prefs.getString(KEY_CHB_CLIENTCERT, "") ?: ""
        if (host.isEmpty() || ts.isEmpty() || cc.isEmpty()) return
        Thread {
            runCatching { connectVideoChannelWithCerts(host, cotPort, ts, cc) }
                .onFailure {
                    AppLog.e(TAG, "Elevated reconnect from saved enrollment failed: ${it.message}", it)
                    runOnUiThread {
                        setVideoChannelStatus("Could not connect the Elevated account: ${it.message}",
                            ContextCompat.getColor(applicationContext, R.color.tp_state_danger))
                    }
                }
        }.start()
    }

    /** True if cert B has saved cert files on disk from a previous enrollment. Mirrors
     *  [hasSavedCerts]. */
    private fun hasSavedVideoCerts(prefs: android.content.SharedPreferences): Boolean {
        val ts = prefs.getString(KEY_CHB_TRUSTSTORE, "") ?: ""
        val cc = prefs.getString(KEY_CHB_CLIENTCERT, "") ?: ""
        return ts.isNotEmpty() && cc.isNotEmpty() &&
            java.io.File(ts).exists() && java.io.File(cc).exists()
    }

    /** Deletes cert B's files + prefs and disconnects it. Called from [clearEnrollment] (full
     *  logout) and also usable on its own if the pilot turns the Elevated switch off. */
    private fun clearVideoEnrollment(prefs: android.content.SharedPreferences) {
        // A removal, not a drop: single-connection behaviour comes back. Through ElevatedChannel,
        // so it cannot stop a client another path has only just started.
        ElevatedChannel.clear()
        val ts = prefs.getString(KEY_CHB_TRUSTSTORE, "") ?: ""
        val cc = prefs.getString(KEY_CHB_CLIENTCERT, "") ?: ""
        if (ts.isNotEmpty()) { val f = java.io.File(ts); runCatching { f.delete() } }
        if (cc.isNotEmpty()) { val f = java.io.File(cc); runCatching { f.delete() } }
        listOf("tak_video_clientcert.p12", "tak_video_truststore.p12").forEach {
            val f = java.io.File(filesDir, it); if (f.exists()) runCatching { f.delete() }
        }
        prefs.edit()
            .remove(KEY_CHB_TRUSTSTORE)
            .remove(KEY_CHB_CLIENTCERT)
            .remove(KEY_CHB_UID)
            .remove(KEY_CHB_USERNAME)
            .putBoolean(KEY_CHB_LOGGED_OUT, true)
            .apply()
        AppLog.i(TAG, "Elevated account enrollment cleared")
    }

    private fun setVideoChannelStatus(text: String, color: Int) {
        findViewById<TextView>(R.id.takVideoChannelStatus)?.let {
            it.text = text
            it.setTextColor(color)
        }
    }

    /** Read-only — cert B never writes activebits. Mirrors [refreshChannels]/[renderChannels]
     *  but with no check boxes: nothing here can change what B is a member of. */
    private fun refreshVideoChannels() {
        // One reader for the Elevated list, shared with the flight screen's dialog.
        TakMissionManager.listElevatedChannels(activity) { chans -> renderVideoChannels(chans ?: return@listElevatedChannels) }
    }

    /**
     * Wires the "Elevated Account" section (cert B) — OFF by default. [host]/[enrollPort]/
     * [cotPort] are cert A's already-on-screen fields, reused as-is (one aircraft, one
     * controller, two certificates — only the username/password/file-prefix differ).
     */
    private fun setupVideoChannelSection(
        prefs: android.content.SharedPreferences,
        host: EditText, enrollPort: EditText, cotPort: EditText,
    ) {
        val enabledSwitch = findViewById<android.widget.Switch>(R.id.takVideoChannelEnabled)
        val fields = findViewById<android.widget.LinearLayout>(R.id.takVideoChannelFields)
        val connectButton = findViewById<Button>(R.id.takVideoConnectButton)
        val channelsLabel = findViewById<TextView>(R.id.takVideoChannelsLabel)
        val videoUsername = findViewById<EditText>(R.id.takVideoUsername)
        val videoPassword = findViewById<EditText>(R.id.takVideoPassword)

        videoUsername.setText(prefs.getString(KEY_CHB_USERNAME, ""))

        fun paintEnabled(on: Boolean) {
            fields.visibility = if (on) android.view.View.VISIBLE else android.view.View.GONE
            connectButton.visibility = if (on) android.view.View.VISIBLE else android.view.View.GONE
            channelsLabel.visibility = if (on) android.view.View.VISIBLE else android.view.View.GONE
        }

        val enabled = prefs.getBoolean(KEY_CHB_ENABLED, false)
        enabledSwitch.isChecked = enabled
        paintEnabled(enabled)
        // ⚠ The mode is the FIRST conjunct. This runs on every onCreate and dials OUTSIDE
        // TakAutoConnect.reconnect; on chb_enabled alone it would put the split back in Basic the
        // moment the pilot opened this screen, behind a section that is hidden.
        if (AppMode.elevatedAccountAllowed(prefs) &&
            enabled && hasSavedVideoCerts(prefs) && !prefs.getBoolean(KEY_CHB_LOGGED_OUT, false)
        ) {
            // ⚠ DO NOT RE-DIAL A CONNECTION THAT IS ALREADY UP. This runs on every onCreate,
            // and a reconnect tears the Elevated socket down and re-dials it — which also ends
            // a running Emergency Broadcast. A pilot opening this screen to read a channel must
            // change nothing on the wire.
            if (TakManager.getInstance().isVideoChannelConnected) {
                // ⚠ BUT THE LIST STILL HAS TO BE READ.
                // refreshVideoChannels() used to be reachable only THROUGH the reconnect, so
                // the one path a pilot is most likely to be on — coming back to Pre-Flight with
                // the Elevated account already up — left the read-only list empty and the
                // status line blank under a heading that promised both. Worse, the overlap
                // check needs this list: with it unread, the one server mistake this screen can
                // see (a channel ACTIVE on both accounts, which fails the split OPEN) went
                // unreported on exactly that path. Reading is an HTTPS GET on a worker; it
                // touches no socket of ours.
                setVideoChannelStatus("Elevated account connected.",
                    ContextCompat.getColor(applicationContext, R.color.tp_state_go))
                refreshVideoChannels()
            } else {
                setVideoChannelStatus("Reconnecting the Elevated account …",
                    ContextCompat.getColor(applicationContext, R.color.tp_text_secondary))
                reconnectVideoFromSaved(prefs)
            }
        }

        enabledSwitch.setOnCheckedChangeListener { _, isOn ->
            AppLog.v(TAG, "Elevated account enable toggle -> $isOn")
            prefs.edit().putBoolean(KEY_CHB_ENABLED, isOn).apply()
            paintEnabled(isOn)
            if (!isOn) {
                // Turning the switch off REMOVES the video channel for this session — on purpose,
                // thus clearVideoChannel() and not disconnectVideoChannel(): the Standard
                // connection carries video again, as before the split existed. It does NOT
                // delete the saved enrollment (that is clearVideoEnrollment's job, on full Log
                // Out); switching back on reconnects from the same saved certs.
                ElevatedChannel.clear()
                setVideoChannelStatus("The Elevated account is off. The video link goes out on the Standard account again.",
                    ContextCompat.getColor(applicationContext, R.color.tp_text_secondary))
            } else if (hasSavedVideoCerts(prefs)) {
                reconnectVideoFromSaved(prefs)
            }
        }

        connectButton.setOnClickListener {
            val h = host.text.toString().trim()
            val ep = enrollPort.text.toString().trim().toIntOrNull() ?: 8446
            val cp = cotPort.text.toString().trim().toIntOrNull() ?: 8089
            val u = videoUsername.text.toString().trim()
            val p = videoPassword.text.toString()
            if (h.isEmpty() || u.isEmpty() || p.isEmpty()) {
                setVideoChannelStatus("The Elevated account needs the host (above), its username and its password.",
                    ContextCompat.getColor(applicationContext, R.color.tp_state_danger))
                return@setOnClickListener
            }
            enrollAndConnectVideo(h, ep, cp, u, p)
        }
    }

    /**
     * The Elevated account's channel rows — WRITABLE, the same as the Standard account's. They
     * were read-only when the split first shipped, on the reasoning that the application never
     * changes what the Elevated account is a member of. The case for reversing it: another
     * organisation may put that account in several channels, and the pilot needs to choose
     * which of them the aircraft reaches.
     *
     * ⚠ **THIS IS ALSO THE "IGNORE INCOMING" CONTROL, AND IT IS THE ONLY ONE THAT CAN EXIST.**
     * Inbound CoT carries no channel label — a TAK client sends and receives plain CoT and the
     * SERVER decides delivery (`<dest group>` is the invention that once destroyed markers and
     * must never come back). So the application cannot
     * filter arriving traffic by channel. Unticking a channel is what stops it arriving, and it
     * works because the server stops sending it, not because the client throws it away.
     */
    private fun renderVideoChannels(channels: List<TakMissionClient.Channel>) {
        val list = findViewById<android.widget.LinearLayout>(R.id.takVideoChannelsList) ?: return
        list.removeAllViews()
        latestVideoChannels = channels
        if (channels.isEmpty()) {
            setVideoChannelStatus("This server has no channels for the Elevated account.",
                ContextCompat.getColor(applicationContext, R.color.tp_text_secondary))
            return
        }
        checkChannelOverlap()
        updatingVideoChannels = true
        for (ch in channels) {
            val row = android.widget.CheckBox(activity).apply {
                text = TakMissionManager.channelLabel(ch)
                // ⚠ LOCKED IS NOT DISABLED — the same rule as the Standard rows above. Dimming
                // the tick hides which channels are on, and that is the one thing a pilot opens
                // this screen to read.
                setTextColor(ContextCompat.getColor(applicationContext,
                    if (takConfigLocked()) R.color.tp_text_secondary else R.color.tp_text_primary))
                isChecked = ch.active
                isClickable = !takConfigLocked()
                isFocusable = !takConfigLocked()
                buttonTintList = android.content.res.ColorStateList.valueOf(
                    ContextCompat.getColor(applicationContext, R.color.tp_accent))
                setOnCheckedChangeListener { _, checked ->
                    if (updatingVideoChannels) return@setOnCheckedChangeListener
                    ch.active = checked
                    pushElevatedActiveChannels()
                }
            }
            list.addView(row)
        }
        updatingVideoChannels = false
    }

    /** True while the Elevated boxes are being set from server data, so the listener does not
     *  treat a repaint as a pilot's tap and PUT it straight back. The Standard rows have the
     *  same guard and the same reason. */
    private var updatingVideoChannels = false

    /**
     * Sends the COMPLETE set of the Elevated account's active channels to the server.
     *
     * ⚠ **IT CHANGES EVERY CONTROLLER ON THE ACCOUNT.** activebits is absolute and belongs to
     * the ACCOUNT, and the Elevated account is one shared TAK Server user across every
     * controller. Unticking the video channel here takes video away
     * from every controller signed in as that account, not just this one. The section says so
     * above the rows; this is the comment for whoever reads the code instead.
     */
    private fun pushElevatedActiveChannels() {
        val bits = latestVideoChannels.filter { it.active && it.bitpos >= 0 }.map { it.bitpos }
        setVideoChannelStatus("Sending the active channels of the Elevated account (${bits.size})…",
            ContextCompat.getColor(applicationContext, R.color.tp_text_secondary))
        TakMissionManager.setElevatedActiveChannels(activity, bits) { ok ->
            if (ok) {
                AppLog.i(TAG, "Elevated active channels -> ${bits.size} channel(s)")
                setVideoChannelStatus(
                    "The server accepted the active channels of the Elevated account (${bits.size}). " +
                        "This applies to every controller on that account.",
                    ContextCompat.getColor(applicationContext, R.color.tp_state_go))
            } else {
                AppLog.w(TAG, "the server refused the Elevated channel change")
                setVideoChannelStatus("The server refused the change.",
                    ContextCompat.getColor(applicationContext, R.color.tp_state_danger))
            }
            // Re-read either way: on success to confirm what the server actually holds, on
            // failure because the boxes now show something the server did not accept. The same
            // reasoning the Standard rows follow — this screen mirrors the server, it does not
            // hold the state.
            refreshVideoChannels()
        }
    }

    /** The Elevated account's channels, as last read — for [checkChannelOverlap]. */
    private var latestVideoChannels: List<TakMissionClient.Channel> = emptyList()

    /**
     * The one server mistake this screen can see: a channel ACTIVE on BOTH accounts. Everyone
     * in it would get the Elevated copy of the aircraft, video included — the split fails open
     * and nothing on the server says so. Checked whenever either list is painted. The fix is on
     * the server, so the line says that and offers no control.
     */
    private fun checkChannelOverlap() {
        val standard = latestChannels.filter { it.active }.map { it.name }.toSet()
        val elevated = latestVideoChannels.filter { it.active }.map { it.name }.toSet()
        val shared = standard.intersect(elevated)
        if (shared.isEmpty()) {
            // Clear ONLY our own line, so a connect or enrollment status is not wiped — and
            // clear it the moment the server is corrected.
            if (overlapWarningShown) {
                overlapWarningShown = false
                setVideoChannelStatus("", ContextCompat.getColor(
                    applicationContext, R.color.tp_text_secondary))
            }
            return
        }
        overlapWarningShown = true
        AppLog.w(TAG, "Standard and Elevated accounts share active channel(s): $shared")
        setVideoChannelStatus("The Standard and Elevated accounts are both in channel ${shared.joinToString()}. " +
            "Everyone in that channel gets the video. Correct this on the server.",
            ContextCompat.getColor(applicationContext, R.color.tp_state_danger))
    }

    /** True while takVideoChannelStatus holds the overlap warning, so checkChannelOverlap can
     *  retract its own line and nothing else's. */
    private var overlapWarningShown = false

    private fun setStatus(text: String, color: Int) {
        status.text = text
        status.setTextColor(color)
    }

    /**
     * Holds the Connect button down for the duration of an attempt. Safe from any
     * thread — both async routes finish on a worker — and safe to call after the screen has
     * gone, since findViewById returns null then.
     */
    private fun setConnectBusy(busy: Boolean) {
        runOnUiThread {
            findViewById<Button>(R.id.takConnectButton)?.isEnabled = !busy
        }
    }

    // ---- My Channels ----


    /**
     * The channels, as the SERVER holds them.
     *
     * This is not a local preference any more. The check box shows the server's `active` state,
     * and a change PUTs the new set to the server — the method a real TAK client uses. Nothing
     * is stored on the controller, thus nothing here can disagree with the server.
     *
     * EVERY CHANNEL CAN BE SWITCHED ON AND OFF, including a receive-only one. The check box is
     * the `active` flag, and `active` governs RECEIVE as well as send. A first version disabled
     * the box on a receive-only channel, which confused "cannot publish to it" with "cannot use
     * it" — and left a channel that could be switched off by a server administrator with no way to switch
     * it back on from the controller. A traffic feed such as ADS-B is exactly the channel a
     * pilot wants to turn off and on: it is noisy, and switching it off stops the traffic.
     *
     * The direction is shown as text instead. It tells the pilot what the channel will and will
     * not carry, and it takes nothing away from them.
     */
    private fun renderChannels(channels: List<TakMissionClient.Channel>) {
        val list = findViewById<android.widget.LinearLayout>(R.id.takChannelsList)
        list.removeAllViews()
        latestChannels = channels
        if (channels.isEmpty()) {
            // A server with channels turned off returns none. Say so, and offer no control:
            // writing to such a server is reported to cause real trouble on it.
            findViewById<TextView>(R.id.takChannelsStatus).text =
                "This server has no channels."
            return
        }
        for (ch in channels) {
            val row = android.widget.CheckBox(activity).apply {
                // Two-way is the normal case and gets no label — a note on every row is
                // noise, and the exception is what a pilot needs to see.
                text = when {
                    ch.canSend && ch.canReceive -> ch.name
                    ch.canReceive -> "${ch.name} - Rx Only"
                    ch.canSend -> "${ch.name} - Tx Only"
                    else -> "${ch.name} - no direction"
                }
                // Secondary text is the only hint that the row is locked. The tick stays
                // full contrast, because the tick is the information.
                setTextColor(androidx.core.content.ContextCompat.getColor(
                    applicationContext,
                    if (takConfigLocked()) R.color.tp_text_secondary else R.color.tp_text_primary))
                // Enabled for every channel. See the note above: the box is `active`, and a
                // receive-only channel is still one a pilot may want on or off.
                // ⚠ THE LOCK STOPS A CHANGE, NOT THE READING. The rows still follow the
                // server while locked — a pilot must always be able to SEE the scope of this
                // aircraft. The lock exists to stop an accidental change, not to hide the truth.
                //
                // ⚠ LOCKED IS NOT DISABLED. isEnabled=false greys the tick as well as the row,
                // and a pilot then cannot tell a checked box from an unchecked one — which
                // defeats the paragraph above. The row stays at full contrast and stops taking
                // touches instead. The check box keeps its own tint for the same reason.
                isChecked = ch.active
                isClickable = !takConfigLocked()
                isFocusable = !takConfigLocked()
                buttonTintList = android.content.res.ColorStateList.valueOf(
                    androidx.core.content.ContextCompat.getColor(
                        applicationContext, R.color.tp_accent))
                setOnCheckedChangeListener { _, checked ->
                    if (updatingChannels) return@setOnCheckedChangeListener
                    ch.active = checked
                    pushActiveChannels()
                }
            }
            list.addView(row)
        }
        checkChannelOverlap()
    }

    /**
     * Sends the COMPLETE set of active channels to the server.
     *
     * ⚠ activebits is ABSOLUTE. Anything not in this list is switched off, thus the whole set
     * goes every time and never a change. ⚠ It applies to the CERTIFICATE — every controller
     * enrolled as this user gets this set.
     */
    private fun pushActiveChannels() {
        // ⚠ NEVER WRITE TO A SERVER THAT HAS NO CHANNELS. It is reported
        // that a channel change sent to a server which does not have channels
        // enabled can do real damage server side. No row
        // exists when the list is empty, thus no toggle can fire this, but the guard is here
        // so that stays true if a caller is ever added.
        if (latestChannels.isEmpty()) {
            AppLog.w(TAG, "channel write refused — this server returned no channels")
            return
        }
        val bits = latestChannels.filter { it.active && it.bitpos >= 0 }.map { it.bitpos }
        val status = findViewById<TextView>(R.id.takChannelsStatus)
        status.text = "Sending the active channels to the server (${bits.size})…"
        TakMissionManager.setActiveChannels(bits) { ok ->
            status.text = if (ok) "The server accepted the active channels (${bits.size})."
                          else "The server refused the change. See the Debug Log."
            status.setTextColor(androidx.core.content.ContextCompat.getColor(applicationContext,
                if (ok) R.color.tp_state_go else R.color.tp_state_danger))
            // Read it back. The server is the truth, not what was just tapped.
            refreshChannels()
        }
    }

    /** Re-reads the channels from the server and repaints. The server can be changed
     *  by a server administrator, thus the screen must follow it and not a local copy. */
    private fun refreshChannels() {
        TakMissionManager.listChannels { chans ->
            updatingChannels = true
            renderChannels(chans)
            updatingChannels = false
        }
    }

    /** The server told us the channels changed. Read them again — the event carries a notice,
     *  not a list. */
    private val groupChangeListener = TakManager.GroupChangeListener {
        AppLog.i(TAG, "channels changed on the server — re-reading")
        refreshChannels()
        findViewById<TextView>(R.id.takChannelsStatus)?.text =
            "The server changed the channels. The list is up to date."
        onChanged()
    }

    /**
     * Reads the channels again when TAK connects, and is what actually paints the
     * connection status. The false branch used to be empty, which is why a failed connect left
     * a green "Connected." on the screen for ever: nothing ever corrected it.
     *
     * TakClient reports a failed connect as a disconnect (its run loop catches the TLS/socket
     * exception, calls onDisconnected, sleeps ~5s and tries again), so this fires repeatedly
     * while a bad host or a revoked cert keeps failing. Repainting the same line is harmless,
     * and the retry wording stays honest for both cases — a first attempt that never landed and
     * a live link that dropped are the same thing to the pilot: not connected, still trying.
     */
    private val connectionListener = object : TakManager.TakUserListener {
        override fun onTakUserUpdated(user: com.taklite.client.tak.TakUser) {}
        override fun onTakUserRemoved(uid: String) {}
        override fun onTakUserDeleted(uid: String) {}
        override fun onTakConnectionChanged(connected: Boolean) {
            val callsign = trackedCallsign
            runOnUiThread {
                if (connected) {
                    AppLog.i(TAG, "TAK connected — reading the channels")
                    setStatus(
                        if (callsign != null) "Connected. The aircraft position is sent as \"$callsign\"."
                        else "Connected.",
                        ContextCompat.getColor(applicationContext, R.color.tp_state_go),
                    )
                    refreshChannels()
                    onChanged()
                } else if (callsign != null) {
                    // Only speak up once this screen has actually attempted a connection —
                    // otherwise an unrelated disconnect event would paint a failure over a
                    // screen the pilot has not asked to connect from yet.
                    AppLog.w(TAG, "TAK not connected — retrying")
                    setStatus("Not connected. The app tries again. Check the server settings and the enrollment.",
                        ContextCompat.getColor(applicationContext, R.color.tp_state_danger))
                    onChanged()
                }
            }
        }
    }

    /** The TAK configuration lock. The channel rows read it each time they are painted, thus a
     *  lock or unlock takes effect without leaving the screen. */
    private fun takConfigLocked(): Boolean =
        getSharedPreferences(PREFS, MODE_PRIVATE)
            .getBoolean(TakConnectActivity.KEY_TAK_LOCKED, false)

    private var latestChannels: List<TakMissionClient.Channel> = emptyList()
    /** True while the check boxes are being set from server data, so the listener does not
     *  treat a repaint as a pilot's tap and PUT it straight back. */
    private var updatingChannels = false

    /**
     * THE BROADCAST ID FOLLOWS THE CALLSIGN: each video server whose id
     * is empty or still the old callsign takes the new one. An id set on purpose stays. Not
     * while the video section is locked: the lock stops every change to it.
     */
    private fun followCallsignInVideo(
        prefs: android.content.SharedPreferences, oldCallsign: String?, newCallsign: String,
    ) {
        if (prefs.getBoolean("video_config_locked", false)) return
        val edit = prefs.edit()
        var changed = false
        for (slot in 1..2) {
            val key = VideoServersPanel.vKey(slot, "streamid")
            val now = prefs.getString(key, "") ?: ""
            val next = SafeName.followCallsign(now, oldCallsign, newCallsign) ?: continue
            if (next == now) continue
            edit.putString(key, next)
            changed = true
            AppLog.i(TAG, "video server $slot broadcast id follows the callsign")
        }
        if (!changed) return
        edit.apply()
        VideoServersPanel.mirrorActiveSlot(prefs)
        onVideoIdsChanged()
    }

    companion object {
        private const val TAG = "TakServerPanel"

        /** ⚠ The same preference FILE Pre-Flight uses — nothing migrated when this screen took
         *  the fields, so every key below is the key that was already written. */
        private val PREFS get() = TakConnectActivity.PREFS

        private const val KEY_HOST = "host"
        private const val KEY_ENROLL_PORT = "enroll_port"
        private const val KEY_COT_PORT = "cot_port"
        private const val KEY_USERNAME = "username"
        private const val KEY_CALLSIGN = "callsign"
        private const val KEY_CAMERA_POINT = "camera_point"
        private const val KEY_CHANNELS = "channels"
        private const val KEY_LOGGED_OUT = "logged_out"
        private const val KEY_UID = "uid"
        private const val KEY_TRUSTSTORE = "truststore_path"
        private const val KEY_CLIENTCERT = "clientcert_path"

        // ---- Elevated account (cert B). "CHB" = "channel B". ----
        internal const val KEY_CHB_ENABLED = "chb_enabled"
        private const val KEY_CHB_USERNAME = "chb_username"
        private const val KEY_CHB_UID = "chb_uid"
        private const val KEY_CHB_TRUSTSTORE = "chb_truststore_path"
        private const val KEY_CHB_CLIENTCERT = "chb_clientcert_path"
        private const val KEY_CHB_LOGGED_OUT = "chb_logged_out"
    }
}
