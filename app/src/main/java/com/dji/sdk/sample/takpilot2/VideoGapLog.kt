package com.dji.sdk.sample.takpilot2

import android.content.Context
import android.content.IntentFilter
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.dji.sdk.sample.tak.TakBridgeHolder
import com.dji.sdk.sample.tak.VideoStreamerHolder
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Where a gap in the pilot's video came from, as far as the controller can tell. */
internal enum class GapCause {
    /** The main thread was stalled for most of the gap: the application showed frames late. */
    MAIN_THREAD,

    /** The main thread was free: no frame came out of the SDK's decoder. The aircraft link,
     *  the decoder, or a USB host on the controller's port. */
    UPSTREAM,
}

/**
 * The pilot's video is a TextureView: a frame is shown when the main thread draws. So a gap
 * between shown frames with a main thread that was stalled for at least half of it is the
 * application's; a gap with a free main thread is not. Pure, pinned by VideoGapLogTest.
 */
internal fun classifyGap(shownGapMs: Long, mainStallMs: Long): GapCause =
    if (mainStallMs * 2 >= shownGapMs) GapCause.MAIN_THREAD else GapCause.UPSTREAM

/**
 * A record of the gaps in the pilot's video, for a flight with no USB cable (the reason:
 * short freezes in flight, and nothing on the controller recorded them).
 *
 * ALWAYS ON, and not through AppLog: AppLog writes on the calling thread, which is one of
 * the causes this file is here to find. A line is written on this class's own thread, to
 * `Android/data/<package>/files/videogap.log`, only for a gap of [GAP_MS] or more and once
 * each [SUMMARY_MS]. Read it out after landing.
 *
 * [onFrameShown] and the heartbeat run on the main thread; their state is main-thread only.
 */
class VideoGapLog(context: Context) {

    private companion object {
        const val TAG = "TP2VideoGap"
        const val GAP_MS = 250L
        const val BEAT_MS = 50L
        const val SUMMARY_MS = 60_000L
        const val MAX_FILE_BYTES = 1_000_000L
        const val USB_STATE = "android.hardware.usb.action.USB_STATE"
    }

    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var thread: HandlerThread? = null
    private var io: Handler? = null

    private var lastShown = 0L
    private var lastBeat = 0L
    private var stallSinceShown = 0L
    private var windowStart = 0L
    private var frames = 0
    private var gaps = 0
    private var worstGap = 0L
    private var worstStall = 0L

    // Writer-thread only.
    private var lastGcCount = 0L
    private var lastGcBlockedMs = 0L
    private val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    /** How late the main thread ran a task it was due to run: its stall, to [BEAT_MS]. */
    private val beat = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            noteStall(now)
            lastBeat = now
            if (now - windowStart >= SUMMARY_MS) summary(now)
            main.postDelayed(this, BEAT_MS)
        }
    }

    fun start() {
        if (thread != null) return
        val t = HandlerThread("VideoGapLog").also { it.start() }
        thread = t
        io = Handler(t.looper)
        val now = SystemClock.elapsedRealtime()
        lastShown = 0L; lastBeat = now; stallSinceShown = 0L
        windowStart = now; frames = 0; gaps = 0; worstGap = 0L; worstStall = 0L
        write("START ${Build.MODEL} ${versionText()}")
        main.postDelayed(beat, BEAT_MS)
    }

    fun stop() {
        main.removeCallbacks(beat)
        write("STOP")
        thread?.quitSafely()
        thread = null
        io = null
    }

    /** Call for each frame the view shows (onSurfaceTextureUpdated, main thread). */
    fun onFrameShown() {
        val now = SystemClock.elapsedRealtime()
        // A stall that has just ended may not have reached the heartbeat yet.
        noteStall(now)
        frames++
        val gap = if (lastShown == 0L) 0L else now - lastShown
        if (gap >= GAP_MS) {
            gaps++
            if (gap > worstGap) worstGap = gap
            write("GAP shown=${gap}ms main=${stallSinceShown}ms" +
                " cause=${classifyGap(gap, stallSinceShown)}")
        }
        lastShown = now
        stallSinceShown = 0L
    }

    private fun noteStall(now: Long) {
        val late = now - lastBeat - BEAT_MS
        if (late > stallSinceShown) stallSinceShown = late
        if (late > worstStall) worstStall = late
    }

    private fun summary(now: Long) {
        val seconds = (now - windowStart) / 1000.0
        write("SUMMARY frames=$frames fps=${"%.1f".format(Locale.US, frames / seconds)}" +
            " gaps=$gaps worstGap=${worstGap}ms worstMain=${worstStall}ms")
        windowStart = now; frames = 0; gaps = 0; worstGap = 0L; worstStall = 0L
    }

    /** The state around the line is read on the writer thread: none of it is free. */
    private fun write(text: String) {
        val wall = System.currentTimeMillis()
        val live = VideoStreamerHolder.isRunning
        val lens = TakBridgeHolder.activeLens
        io?.post {
            runCatching {
                val line = "${stamp.format(Date(wall))} $text live=${if (live) 1 else 0}" +
                    " lens=$lens usb=${usbAttached()} ${gcText()} thermal=${thermal()}"
                Log.i(TAG, line)
                val file = File(app.getExternalFilesDir(null), "videogap.log")
                if (file.length() > MAX_FILE_BYTES) {
                    file.renameTo(File(file.parentFile, "videogap.1.log"))
                }
                file.appendText(line + "\n")
            }.onFailure { Log.w(TAG, "write failed: ${it.message}") }
        }
    }

    /** 1 with a USB host on the controller's port (a computer), 0 without, ? when unknown. */
    private fun usbAttached(): String {
        val state = app.registerReceiver(null, IntentFilter(USB_STATE)) ?: return "?"
        return if (state.getBooleanExtra("connected", false)) "1" else "0"
    }

    /** Collections and the time they blocked the application, since the line before. */
    private fun gcText(): String {
        val count = Debug.getRuntimeStat("art.gc.gc-count")?.toLongOrNull() ?: return "gc=?"
        val blocked = Debug.getRuntimeStat("art.gc.blocking-gc-time")?.toLongOrNull() ?: 0L
        val text = "gc=+${count - lastGcCount}/${blocked - lastGcBlockedMs}ms"
        lastGcCount = count
        lastGcBlockedMs = blocked
        return text
    }

    private fun thermal(): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return "?"
        val pm = app.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return "?"
        return pm.currentThermalStatus.toString()
    }

    private fun versionText(): String = runCatching {
        val info = app.packageManager.getPackageInfo(app.packageName, 0)
        @Suppress("DEPRECATION")
        "v${info.versionName} (${info.versionCode})"
    }.getOrDefault("v?")
}
