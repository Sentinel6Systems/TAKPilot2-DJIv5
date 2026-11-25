package com.dji.sdk.sample.tak

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.taklite.util.AppLog
import dji.sdk.keyvalue.key.DJIActionKeyInfo
import dji.sdk.keyvalue.key.DJIKey
import dji.sdk.keyvalue.key.DJIKeyInfo
import dji.sdk.keyvalue.key.KeyTools
import dji.sdk.keyvalue.value.common.CameraLensType
import dji.sdk.keyvalue.value.common.ComponentIndexType
import dji.v5.common.callback.CommonCallbacks
import dji.v5.common.error.IDJIError
import dji.v5.manager.KeyManager
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * WHAT DOES THIS AIRCRAFT ANSWER — a READ-ONLY survey of the whole MSDK key surface, for
 * bringing up a new aircraft type (first used on the M30).
 *
 * Every key class the SDK ships is walked by reflection. Each key that can be read is read
 * once per component that matters (both batteries, every camera lens, the FPV camera), and
 * the answer or the refusal goes into one tab-separated file. Keys that are ACTIONS are only
 * listed, never performed.
 *
 * ⚠ READS ONLY: `getValue` and nothing else. No setValue, no performAction, no listen. It
 * cannot fly, move or change the aircraft.
 *
 * ⚠ IT NEVER RUNS BY ITSELF. It runs only when the file `survey/request` exists in the app's
 * external files folder, which is put there by hand over USB:
 *   adb shell touch /sdcard/Android/data/<package>/files/survey/request
 * The request is removed when the survey starts. The result is `survey/survey-<time>.tsv`.
 * A request file that holds key-class names, comma-separated (for example
 * `RemoteControllerKey,GimbalKey`), limits the survey to those classes.
 *
 * ⚠ ON THE GROUND ONLY. A full survey is about 3400 reads over the same link as the flight
 * data and takes ten minutes or more. It does not start while the aircraft is flying (the
 * request stays for the next time), and it stops at the next read when the aircraft takes off.
 */
object AircraftSurvey {
    private const val TAG = "TP2Survey"
    private const val READ_TIMEOUT_MS = 4000L

    private val KEY_CLASSES = listOf(
        "ProductKey", "DJIProductKey", "CameraKey", "DJICameraKey", "GimbalKey", "DJIGimbalKey",
        "FlightControllerKey", "DJIFlightControllerKey", "FlightAssistantKey",
        "DJIFlightAssistantKey", "BatteryKey", "DJIBatteryKey", "RemoteControllerKey",
        "DJIRemoteControllerKey", "AirLinkKey", "DJIAirlinkKey", "OcuSyncKey", "DJIOcuSyncKey",
        "PayloadKey", "DJIPayloadKey", "SpotLightKey", "DJISpotLightKey", "SpeakerKey",
        "DJISpeakerKey", "BeaconKey", "DJIBeaconKey", "DJIAccessoryKey", "RtkMobileStationKey",
        "DJIRtkMobileStationKey", "RtkBaseStationKey", "DJIRtkBaseStationKey", "RadarKey",
        "DJIRadarKey", "LidarKey", "DJILidarKey", "OnboardKey", "DJIOnboardKey", "HmsKey",
        "DJIHmsKey", "DJIAppKey", "MobileNetworkKey", "DJIMobileNetworkKey",
        "MobileNetworkLinkRCKey", "DJIMobileNetworkLinkRCKey", "DJIRelayKey", "DJIWiFiKey",
    )

    private val running = AtomicBoolean(false)
    private val main = Handler(Looper.getMainLooper())
    /** The result file is written here, in order, and not on the UI thread. */
    private val io = java.util.concurrent.Executors.newSingleThreadExecutor()

    /** True when the aircraft is known to be flying. "Not known" is not flying. */
    private fun flying(): Boolean = TakBridgeHolder.hud()?.isFlying == true

    private data class Read(val cls: String, val name: String, val info: DJIKeyInfo<*>,
                            val where: String, val key: DJIKey<*>)

    /** Starts the survey if one was requested. Safe to call often. */
    fun runIfRequested(context: Context) {
        val dir = context.getExternalFilesDir("survey") ?: return
        val request = File(dir, "request")
        if (!request.exists()) return
        if (flying()) {
            AppLog.w(TAG, "survey requested, but the aircraft is flying — not started")
            return
        }
        if (!running.compareAndSet(false, true)) return
        val only = runCatching { request.readText() }.getOrDefault("")
            .split(',', '\n', ' ').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        request.delete()
        val out = File(dir, "survey-${System.currentTimeMillis()}.tsv")
        AppLog.i(TAG, "survey requested — reading every key, results to ${out.name}")
        io.execute {
            val reads = mutableListOf<Read>()
            val actions = mutableListOf<String>()
            collect(reads, actions, only)
            out.writeText("class\tkey\twhere\tget\tset\tlisten\tresult\n")
            for (a in actions) out.appendText("$a\t-\t-\t-\t-\tACTION (not performed)\n")
            main.post { readNext(reads, 0, out) }
        }
    }

    private fun collect(reads: MutableList<Read>, actions: MutableList<String>, only: Set<String>) {
        val seen = HashSet<String>()
        for (cls in KEY_CLASSES) {
            if (only.isNotEmpty() && cls !in only && cls.removePrefix("DJI") !in only) continue
            val c = runCatching { Class.forName("dji.sdk.keyvalue.key.$cls") }.getOrNull() ?: continue
            for (f in c.fields) {
                if (!java.lang.reflect.Modifier.isStatic(f.modifiers)) continue
                val info = runCatching { f.get(null) }.getOrNull() as? DJIKeyInfo<*> ?: continue
                if (info is DJIActionKeyInfo<*, *> || info.isCanPerformAction) {
                    actions += "$cls\t${f.name}"
                    continue
                }
                if (!info.isCanGet || info.isEvent) continue
                if (!seen.add("${info.componentType}/${info.identifier}/${f.name}")) continue
                for ((where, key) in targets(cls, info)) reads += Read(cls, f.name, info, where, key)
            }
        }
        AppLog.i(TAG, "survey: ${reads.size} reads, ${actions.size} actions listed")
    }

    /** The components each key is read on. */
    private fun targets(cls: String, info: DJIKeyInfo<*>): List<Pair<String, DJIKey<*>>> {
        val main = ComponentIndexType.LEFT_OR_MAIN
        return when {
            cls.contains("Camera") -> listOf(
                "main" to KeyTools.createKey(info, main),
                "main/WIDE" to KeyTools.createCameraKey(info, main, CameraLensType.CAMERA_LENS_WIDE),
                "main/ZOOM" to KeyTools.createCameraKey(info, main, CameraLensType.CAMERA_LENS_ZOOM),
                "main/THERMAL" to KeyTools.createCameraKey(info, main, CameraLensType.CAMERA_LENS_THERMAL),
                "FPV" to KeyTools.createKey(info, ComponentIndexType.FPV),
            )
            cls.contains("Battery") -> listOf(
                "battery0" to KeyTools.createKey(info, main),
                "battery1" to KeyTools.createKey(info, ComponentIndexType.RIGHT),
                // DJI's combined view of a two-battery aircraft, if the aircraft offers one.
                "aggregate" to KeyTools.createKey(info, ComponentIndexType.AGGREGATION),
            )
            cls.contains("Gimbal") -> listOf(
                "main" to KeyTools.createKey(info, main),
                "FPV" to KeyTools.createKey(info, ComponentIndexType.FPV),
            )
            else -> listOf("-" to KeyTools.createKey(info))
        }
    }

    /** The callback form of getValue. A generic R keeps it apart from getValue(key, default),
     *  which a callback of type Any would also match. */
    private fun <R> readAsync(key: DJIKey<R>, cb: CommonCallbacks.CompletionCallbackWithParam<R>) =
        KeyManager.getInstance().getValue(key, cb)

    @Suppress("UNCHECKED_CAST")
    private fun readNext(reads: List<Read>, i: Int, out: File) {
        if (i >= reads.size) {
            AppLog.i(TAG, "survey done: ${reads.size} reads -> ${out.name}")
            running.set(false)
            return
        }
        if (flying()) {
            AppLog.w(TAG, "survey stopped at $i / ${reads.size}: the aircraft is flying")
            io.execute { runCatching { out.appendText("STOPPED\t-\t-\t-\t-\t-\tthe aircraft is flying, $i of ${reads.size} read\n") } }
            running.set(false)
            return
        }
        val r = reads[i]
        val done = AtomicBoolean(false)
        fun finish(result: String) {
            if (!done.compareAndSet(false, true)) return
            val line = "${r.cls}\t${r.name}\t${r.where}\t${r.info.isCanGet}\t${r.info.isCanSet}\t" +
                "${r.info.isCanListen}\t${result.replace('\t', ' ').replace('\n', ' ').take(8000)}\n"
            io.execute { runCatching { out.appendText(line) } }
            if (i % 200 == 0) AppLog.i(TAG, "survey: $i / ${reads.size}")
            main.post { readNext(reads, i + 1, out) }
        }
        main.postDelayed({ finish("TIMEOUT") }, READ_TIMEOUT_MS)
        val callback: CommonCallbacks.CompletionCallbackWithParam<Any> =
            object : CommonCallbacks.CompletionCallbackWithParam<Any> {
                override fun onSuccess(t: Any?) = finish("OK $t")
                override fun onFailure(error: IDJIError) =
                    finish("ERR ${error.errorCode()} ${error.description()}")
            }
        try {
            readAsync(r.key as DJIKey<Any>, callback)
        } catch (e: Throwable) {
            finish("THREW ${e.message}")
        }
    }
}
