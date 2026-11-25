package com.dji.sdk.sample.tak

/**
 * The outbound video quality tier the pilot picks (LIVE pill, touch and hold).
 *
 * This used to be `StreamTranscoder.TranscodeProfile`, nested inside a 348-line class that was
 * never constructed. That class was a decode -> scale -> encode pipeline for the aircraft feed;
 * this application captures the composited screen instead ([ScreenCaptureEncoder]), so the
 * only living part of the file was this enum. The class is gone — and with it a latent defect,
 * where the encoder was built on the first INFO_OUTPUT_FORMAT_CHANGED and a mid-stream
 * resolution change (thermal 5:4 to visible 16:9) left stale dimensions and silently wrong
 * geometry. If a decode-transcode path is ever wanted back, that must be fixed first.
 *
 * Renamed while moving: nothing transcodes any more, so "Transcode" described a pipeline that no
 * longer exists. The CONSTANT names are unchanged because [prefValue] derives from them, and a
 * saved preference has to keep resolving.
 */
enum class StreamProfile(val maxHeight: Int, val fps: Int, val bitrateBps: Int) {
    // ⚠ THESE LEVELS WERE CHOSEN BY MEASUREMENT ON THE M30's CONTROLLER,
    // the first DJI RC Plus, on a viewer about 1330 pixels wide. Both DJI controllers have a
    // 1920x1200 screen and the stream is a shrunk copy of it.
    //
    //   STANDARD  960x600, exactly half the screen, 10 fps, 600 kbps. At 400 kbps it kept 99 %
    //             of the edge sharpness a perfect copy of that size has, on about 300-450 kbps
    //             for a still picture, but 400 was too low for a moving picture
    //             (measured), thus 600. The old 1152x720 / 15 fps / 800 kbps level used MORE data (about 620
    //             kbps) for a SOFTER picture (463 against 714 on the same scale): that
    //             controller's encoder does not spend its allowance at the larger size.
    //             Standard is the level that must survive a poor cellular link.
    //   HIGH      1728x1080, 15 fps, 1200 kbps: the crisp picture for a good link. A still
    //             picture used about 940 kbps at this size.
    //   LOW       640x400, one third of the screen, 10 fps, 250 kbps: for a very bad link.
    //             Seen on a live stream: low grade, as intended,
    //             and enough when only a basic picture is needed.
    //
    // The bitrate is a target, not a ceiling: the encoder runs VBR and a moving picture was
    // measured at 1.4x to 2x the target. Keep that in mind before raising a number here.
    LOW(400, 10, 250_000),        // 640x400   — very poor links
    STANDARD(600, 10, 600_000),   // 960x600   — default, cellular
    HIGH(1080, 15, 1_200_000);    // 1728x1080 — good links

    /** The pref-file spelling, derived so a rename cannot desynchronise the two. */
    val prefValue: String get() = name.lowercase()

    /** The menu label — "Low", "Standard", "High". */
    val label: String get() = name.lowercase().replaceFirstChar { it.uppercase() }

    companion object {
        fun fromPref(name: String?): StreamProfile = when (name) {
            "low" -> LOW
            "high" -> HIGH
            // Also the landing place for the legacy "original" profile — see
            // VideoStreamerHolder.normalizeProfile.
            else -> STANDARD
        }
    }
}
