package com.dji.sdk.sample.tak

import android.content.Context
import android.media.MediaCodec
import com.taklite.util.AppLog
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer

/**
 * DIAGNOSTIC: saves the first seconds of a stream twice — as the encoder made it
 * and as the MPEG-TS packetiser sends it over SRT — so the two can be compared off the
 * controller. H.265 over SRT lost frames with no packet lost in transit (naks=0), while the
 * same encoder output over RTSP was clean.
 *
 * ⚠ ONLY WHEN REQUESTED BY HAND over USB, like [AircraftSurvey]:
 *   adb shell touch /sdcard/Android/data/<package>/files/survey/dumpstream
 * The request is removed when a stream starts. Each file stops at [LIMIT] bytes.
 */
object StreamDump {
    private const val TAG = "TP2StreamDump"
    private const val LIMIT = 6L * 1024 * 1024

    @Volatile private var raw: FileOutputStream? = null
    @Volatile private var ts: FileOutputStream? = null
    @Volatile private var index: FileOutputStream? = null
    private var rawBytes = 0L
    private var tsBytes = 0L

    fun armIfRequested(context: Context, codecExt: String) {
        val dir = context.getExternalFilesDir("survey") ?: return
        val request = File(dir, "dumpstream")
        if (!request.exists()) return
        request.delete()
        close()
        rawBytes = 0; tsBytes = 0
        raw = FileOutputStream(File(dir, "dump-raw.$codecExt"))
        ts = FileOutputStream(File(dir, "dump.ts"))
        index = FileOutputStream(File(dir, "dump-index.txt"))
        AppLog.i(TAG, "stream dump armed ($codecExt)")
    }

    /** One encoder output buffer (Annex-B), config buffers included. Called for EVERY encoded
     *  frame, so the normal, unarmed case returns on the volatile read without taking the
     *  lock; the armed case re-checks under it. */
    fun frame(buf: ByteBuffer, info: MediaCodec.BufferInfo) {
        if (raw == null) return
        synchronized(this) {
            val out = raw ?: return
            if (rawBytes > LIMIT) return
            val d = buf.duplicate()
            val bytes = ByteArray(d.remaining())
            d.get(bytes)
            runCatching {
                out.write(bytes)
                index?.write("${bytes.size} ${info.presentationTimeUs} ${info.flags}\n".toByteArray())
            }
            rawBytes += bytes.size
        }
    }

    /** One SRT payload of MPEG-TS packets, before encryption. Same unlocked fast path as
     *  [frame]. */
    fun ts(bytes: ByteArray) {
        if (ts == null) return
        synchronized(this) {
            val out = ts ?: return
            if (tsBytes > LIMIT) return
            runCatching { out.write(bytes) }
            tsBytes += bytes.size
        }
    }

    @Synchronized
    fun close() {
        if (raw != null) AppLog.i(TAG, "stream dump closed: raw=$rawBytes ts=$tsBytes bytes")
        runCatching { raw?.close() }; runCatching { ts?.close() }; runCatching { index?.close() }
        raw = null; ts = null; index = null
    }
}
