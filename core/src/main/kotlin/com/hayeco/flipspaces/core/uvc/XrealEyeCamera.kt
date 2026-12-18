package com.hayeco.flipspaces.core.uvc

import com.hayeco.flipspaces.core.spatial.GlassesSetup

/**
 * The XREAL Eye, the camera that clips onto the XREAL One and One Pro, as the glasses' hand camera. What is known comes
 * from the standalone Eye camera test on MrPopkorn's One with the Eye (Galaxy S23 Ultra, eye-camera-test 0.5,
 * 30 November 2026):
 *
 * - From cold the glasses list no camera on USB (GetUsbConfigAll reads uvc0 2). XRCam's SetUsbConfigAll with "enable"
 *   ([com.hayeco.flipspaces.core.spatial.XrealHidControl.eyeCamera]) takes them off USB; they came back 3.2 s later
 *   with a UVC 1.0 camera: control interface #9, streaming interface #10, bulk endpoint 0x89 with 512 B packets.
 * - It offers HEVC 2048x1512 and 1920x1080 up to 60 fps, and MJPEG. HEVC 1920x1080 at 30 fps gave the first picture
 *   0.7 s after reading started, and 439 of 452 frames were shown in 14 s with c2.qti.hevc.decoder. MJPEG was not tried then; it is the default since 8 December 2026 ([choose]).
 * - It streamed only with the streaming interface's alternate setting 0 selected before the probe and commit
 *   ([selectsAltBeforeProbe]). Selecting it after the commit, as Pocket XR does for the Aura, stopped the stream.
 *
 * Hand tracking with the Eye is untested: the project has no One, and the test above showed pictures, not hands.
 */
object XrealEyeCamera {
    const val XREAL_VENDOR = 0x3318
    const val AURA_PRODUCT = 0x043A

    /** The mode the Eye camera test proved: HEVC 1920x1080 at 30 fps. */
    const val WIDTH = 1920
    const val HEIGHT = 1080
    const val FPS = 30.0

    /** The Eye's taller mode (4:3), tried for hands held low in the picture (8 December 2026). */
    const val TALL_WIDTH = 2048
    const val TALL_HEIGHT = 1512

    /** The glasses came back with the camera 3.2 s after the set; this leaves room for a slower phone or hub. */
    const val REENUMERATE_TIMEOUT_MS = 12_000L

    /** How often one hand tracking session may send the camera-on set (a replug turns the camera off again). */
    const val MAX_TURN_ONS = 3

    private val HEVC = setOf("HEVC", "H265", "HVC1")

    /** An XREAL One series product (One, One Pro, 1S, One Pro+), which can carry the Eye. Never the Aura. */
    fun isOneSeries(vendorId: Int, productId: Int): Boolean =
        vendorId == XREAL_VENDOR && productId != AURA_PRODUCT && productId in GlassesSetup.ONE_SERIES_PRODUCTS

    /**
     * Whether the camera set with "enable" may go to these glasses: only the One series. A set with "enable" took
     * Mike's Aura off USB until a replug (15 November 2026), so the Aura (0x043A) never gets it.
     */
    fun mayEnable(vendorId: Int, productId: Int): Boolean = isOneSeries(vendorId, productId)

    /** The Eye needs alternate setting 0 before the probe; other cameras keep the order proven on the Aura. */
    fun selectsAltBeforeProbe(vendorId: Int, productId: Int): Boolean = isOneSeries(vendorId, productId)

    /**
     * What to stream from the Eye: MJPEG 1920x1080 at the rate nearest 30 fps; with [hevc], or where there is no such
     * MJPEG frame, HEVC 1920x1080; else the HEVC landscape size nearest 1920 wide; else what [UvcFormatChooser] picks
     * for any camera. [tall]: HEVC 2048x1512 first, where offered.
     */
    fun choose(formats: List<UvcFormat>, tall: Boolean = false, hevc: Boolean = false): UvcChoice? {
        // 8 December 2026 (a One Pro+ with the Eye on a Find N5): MJPEG 1920x1080 by default. The Eye's HEVC is starved,
        // about 3.5 KB a picture at 56 pictures a second on a stream agreed at 30: keyframes of 2 KB come out as grey
        // blocks below a good top, and moving hands smear until the next keyframe. Its MJPEG came at the 30 fps agreed,
        // every picture whole, and decoded in about 6 ms (HEVC 40 to 54 ms): MediaPipe saw 30 of 30 frames (17 to 21 of
        // about 55 on HEVC) and a hand in 97 to 100 % of them while one was up. [tall] or [hevc] keep HEVC.
        if (!tall && !hevc) {
            for (format in formats.filter { it.kind == UvcFormatKind.MJPEG }) {
                val frame = format.frames.firstOrNull { it.width == WIDTH && it.height == HEIGHT } ?: continue
                return UvcChoice(format, frame, intervalNear(frame, FPS))
            }
        }
        val hevcFormats = formats.filter { it.fourcc.uppercase() in HEVC }
        if (tall) for (format in hevcFormats) {
            val frame = format.frames.firstOrNull { it.width == TALL_WIDTH && it.height == TALL_HEIGHT } ?: continue
            return UvcChoice(format, frame, intervalNear(frame, FPS))
        }
        for (format in hevcFormats) {
            val frame = format.frames.firstOrNull { it.width == WIDTH && it.height == HEIGHT } ?: continue
            return UvcChoice(format, frame, intervalNear(frame, FPS))
        }
        for (format in hevcFormats) {
            val frame = format.frames.filter { it.width >= it.height }.minByOrNull { kotlin.math.abs(it.width - WIDTH) } ?: continue
            return UvcChoice(format, frame, intervalNear(frame, FPS))
        }
        return UvcFormatChooser.choose(formats)
    }

    /** The frame interval (100 ns units) nearest [fps] that the frame offers. */
    fun intervalNear(frame: UvcFrame, fps: Double): Long {
        val want = (1e7 / fps).toLong()
        if (frame.continuous && frame.intervalUnits.size == 3) {
            val (min, max, step) = frame.intervalUnits
            val s = step.coerceAtLeast(1)
            val clamped = want.coerceIn(min, max)
            return (min + ((clamped - min + s / 2) / s) * s).coerceIn(min, max)
        }
        val offered = (frame.intervalUnits + frame.defaultIntervalUnits).filter { it > 0 }
        return offered.minByOrNull { kotlin.math.abs(it - want) } ?: want
    }

    /**
     * Whether to send the camera-on set now (Mike, 30 November 2026: only on a tap). [tapped] is a start the user
     * tapped (Start on the Hands screen or the trackpad gesture button), not the plug-in auto start or PC VR, so
     * plugging in never takes the glasses off USB. [hasVideo]: the glasses already list a camera, so there is nothing
     * to turn on.
     */
    fun shouldTurnOn(tapped: Boolean, vendorId: Int, productId: Int, hasVideo: Boolean, turnOnsSoFar: Int): Boolean =
        tapped && !hasVideo && mayEnable(vendorId, productId) && turnOnsSoFar < MAX_TURN_ONS

    /**
     * Whether to send the camera-off set when hands stop (Mike, 30 November 2026: off only if Pocket XR turned it on).
     * [turnedOnByUs] is true only after Pocket XR sent the on set to glasses that listed no camera.
     */
    fun shouldTurnOff(turnedOnByUs: Boolean, vendorId: Int, productId: Int): Boolean =
        turnedOnByUs && mayEnable(vendorId, productId)

    /**
     * How long the Eye's camera needs on USB before its stream is started (XREAL Eye test 4, MrPopkorn's One, 1 December
     * 2026). Every stream started 0.4 to 2.2 s after the camera appeared gave 3 frames of 322 bytes and stalled, and the
     * camera stayed that way until it was turned off; every stream started 13 s or more after it appeared ran (13, 13.4,
     * 16 and 19 s in his logs). 13 s is the shortest wait seen to work; a shorter one is untested.
     */
    const val SETTLE_MS = 13_000L

    /** How long to wait now before the first stream, the camera having appeared on USB at [cameraUpAtMs] (null: unknown). */
    fun settleWaitMs(cameraUpAtMs: Long?, nowMs: Long): Long =
        if (cameraUpAtMs == null) 0L else (cameraUpAtMs + SETTLE_MS - nowMs).coerceIn(0L, SETTLE_MS)

    /**
     * XREAL Eye test 6 (MrPopkorn's log, 2 December 2026): the Eye stopped sending pictures after streams of 1.7 and
     * 2.3 minutes, and in every log so far (5 stops) each new stream started 250 ms after a stop got 3 frames and
     * stalled (15 of 15), as streams started right after the camera appeared did. So the settle wait also counts from
     * the last stop: the later of the two. Untested whether a rest brings the picture back.
     */
    /**
     * XREAL Eye test 6 (MrPopkorn: "when we toggle on the hand tracking ... we could see through the glasses a small
     * loading bar until the hand tracking is ready"): the whole seconds left of a settle wait of [waitMs], for the line
     * said on the glasses; at least 1 while any wait is left.
     */
    fun secondsLeft(waitMs: Long): Int = if (waitMs <= 0L) 0 else ((waitMs + 999L) / 1000L).toInt()

    fun settleFromMs(cameraUpAtMs: Long?, stoppedAtMs: Long?): Long? = when {
        cameraUpAtMs == null -> stoppedAtMs
        stoppedAtMs == null -> cameraUpAtMs
        else -> maxOf(cameraUpAtMs, stoppedAtMs)
    }

    /** A stream that ended with fewer frames than this counts as short (MrPopkorn's stalled Eye: 3 frames a try). */
    const val SHORT_STREAM_FRAMES = 30

    /**
     * Short streams in a row before the camera is turned off and on again. 2 from Eye test 7: each try now waits
     * [SETTLE_MS] first, so two short ones are about half a minute.
     */
    const val SHORT_STREAMS_BEFORE_RESTART = 2

    /** Camera restarts a hands session may make. */
    const val MAX_RESTARTS = 2

    /**
     * Whether to turn the Eye's camera off and on again (XREAL Eye test build, MrPopkorn's One, 1 December 2026: after
     * 5.7 minutes and 17,506 frames the Eye stopped, and every reconnect after that got 3 frames of 322 bytes and
     * stalled, 2.4 s a try, until hands were stopped). Only in a session the user tapped, which may turn it on again,
     * after [SHORT_STREAMS_BEFORE_RESTART] short streams in a row, at most [MAX_RESTARTS] times. Whether a restart
     * brings the picture back is untested.
     */
    fun shouldRestartCamera(tapped: Boolean, vendorId: Int, productId: Int, shortStreamsInARow: Int, restartsSoFar: Int): Boolean =
        tapped && mayEnable(vendorId, productId) && shortStreamsInARow >= SHORT_STREAMS_BEFORE_RESTART && restartsSoFar < MAX_RESTARTS

    /** Counts short streams in a row: [frames] from the stream that just ended, [before] the count so far. */
    fun shortStreams(before: Int, frames: Long): Int = if (frames < SHORT_STREAM_FRAMES) before + 1 else 0

    // ---- 8 December 2026: a One Pro+ with the Eye on a Find N5 (Snapdragon), "hands are too low and gesture detection
    // is weak". Two runs (1080p, then 2048x1512) with frames kept every 2 s. ----

    /**
     * A control's range as the camera reports it (GET_MIN, GET_MAX, GET_DEF, GET_CUR), or null where it did not answer.
     */
    data class ControlRange(val min: Int, val max: Int, val default: Int, val current: Int?)

    /**
     * What the Eye's controls are set to for hand tracking. Facing a window, its auto exposure set itself for the sky,
     * and the room and the hands came out near black (14:32 to 14:33: dark hands on a dark room, MediaPipe's confidence
     * 0.55 to 0.9 and hands lost); facing away, the same hands were clear and tracked. The Eye offers backlight
     * compensation and brightness (its descriptors, 14:35:05), so backlight compensation goes to its maximum, which
     * makes auto exposure weigh the dark middle over the bright edges, and brightness a third of the way from its
     * default to its maximum. Auto exposure stays on. [backlight] and [brightness] override (a value the camera's range
     * clamps), from the tuning files of the Eye camera folder.
     */
    data class Exposure(val backlight: Int?, val brightness: Int?)

    fun exposure(backlightRange: ControlRange?, brightnessRange: ControlRange?, backlight: Int? = null, brightness: Int? = null): Exposure =
        Exposure(
            backlight = backlightRange?.let { r -> (backlight ?: r.max).coerceIn(r.min, r.max) },
            brightness = brightnessRange?.let { r ->
                (brightness ?: (r.default + (r.max - r.default) * BRIGHTNESS_SHARE).toInt()).coerceIn(r.min, r.max)
            },
        )

    /** How far from its default toward its maximum the brightness goes ([exposure]). */
    const val BRIGHTNESS_SHARE = 1f / 3f

    /**
     * How far a hand already being followed may look before it is taken for a hand on a screen
     * ([com.hayeco.flipspaces.core.hands.ScreenHands]), metres. In the two runs 554 of about 2,090 hands were dropped
     * as too far. 12 hung fingers down at 1.2 to 1.8 m: another person behind, rightly dropped. Most others were the
     * wearer's own, pointing up, read at 1.1 to 1.4 m in the dark frames, where MediaPipe drew the hand small. A new hand
     * must still read near (0.6 m) to be taken up, so a screen's hands, which never do, stay out.
     */
    const val FOLLOWED_MAX_M = 1.6f

    /**
     * Where the "Hand low in the camera" hint and the low hand checks start for the Eye. The Eye looks straight ahead,
     * so a relaxed pointing hand sits low: the palms tracked were at 0.73 to 0.90 of the picture's height. The hint came
     * up at 0.90 (the Aura's); 0.95 leaves it for hands really leaving the picture.
     */
    const val LOW_HINT_FROM = 0.95f

    /** The bottom band no pinch starts in ([com.hayeco.flipspaces.core.hands.PinchLockSettings.lowBandShare]): 6 %, the Aura's 12 % halved. */
    const val LOW_BAND_SHARE = 0.06f
}
