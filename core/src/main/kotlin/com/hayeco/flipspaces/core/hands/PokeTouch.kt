package com.hayeco.flipspaces.core.hands

import com.hayeco.flipspaces.core.pointer.HandSide
import com.hayeco.flipspaces.core.pointer.Point
import com.hayeco.flipspaces.core.pointer.PointerSignal
import java.util.Locale
import kotlin.math.ln

/**
 * 12 December 2026, Mike: "when aura users on the puck use android xr they are able to actually touch the floating app
 * windows and scroll and touch on it like its a tablet screen. implement that into pocket xr".
 *
 * Finger touch for the phone's own hand tracking: point with the index finger, push the hand forward to touch the window
 * under the finger's dot, move it to drag or scroll, pull back to let go. It is off by default (the Hands screen's "Touch
 * with your finger"), and with it off nothing here runs.
 *
 * What it can and cannot be, plainly:
 * - Android XR on the Aura's puck reads the hand in 3D from the glasses' two grey tracking cameras and knows where each
 *   window is, so a fingertip meeting a window is a real contact. A phone reads only the Aura's colour camera (the grey
 *   cameras are not on USB: docs/6DOF-PLAN.md), one picture with no depth.
 * - So the touch here is a push, not a contact. The hand's distance changes are read from how big the palm looks
 *   ([CameraModel.palmSize]): a hand 3 cm nearer at 45 cm looks about 7 % bigger. Only changes are used, never the
 *   distance itself, which the camera cannot give reliably ([com.hayeco.flipspaces.core.spatial.TwoHandDepth]).
 * - The dot under the finger is where the touch lands. It goes where the existing hand cursor goes (the same camera ray,
 *   [HandGestureRecognizer.pixelOf]), aimed through the index fingertip instead of the pinch point.
 *
 * None of this has been tried on glasses yet. Every number below is a first guess to tune from logs.
 */
data class PokeSettings(
    /** The fingers must read as pointing this long before touch takes over from the pinch, ms. */
    val engageMs: Long = 100,
    /** Touch stays in charge this long after the finger stops pointing, so a frame or two of doubt does not flip modes. */
    val leaveMs: Long = 250,
    /** The push that presses: the palm's log size grows this much over [baseWindowMs] (about 3 cm at 45 cm). */
    val pressRise: Float = 0.07f,
    /** The furthest back (smallest) the palm was over this long is the push's start. */
    val baseWindowMs: Long = 500,
    /** A press lets go when the palm's log size falls this much below its nearest point while pressed (about 1.5 cm). */
    val releaseDrop: Float = 0.035f,
    /** Frames in a row the drop must hold for, so one blurred frame mid scroll does not let go. */
    val releaseFrames: Int = 2,
    /** A press lets go when the hand is lost this long, where it was. */
    val lostMs: Long = 200,
    /** Smoothing of the palm's log size, Hz; light, so a quick push still reads quickly. */
    val sizeCutoffHz: Float = 4f,
    /** From this share of [pressRise] the dot stops following the finger, so the push itself does not move it. */
    val freezeFrom: Float = 0.35f,
    /** A held touch moves only once the finger has gone this far from the press, degrees (Android's touch slop). */
    val slopDeg: Float = 1.2f,
) {
    fun line(): String = "push %.2f in %d ms, let go %.2f back, freeze from %.0f%%, slop %.1f deg".fmt(
        pressRise, baseWindowMs, releaseDrop, freezeFrom * 100f, slopDeg,
    )
}

/**
 * Whether a hand is pointing: the index finger straight, the middle finger and one of ring or pinky curled, and the thumb
 * not on the index (that is a pinch). Straightness is a finger's knuckle to tip distance over its three bones laid end
 * to end: 1 for a straight finger, about 0.2 to 0.5 for a curled one. A straight finger stays straight in the picture at
 * any angle (a line projects to a line), so this works on the image landmarks too, also with the finger pointing away
 * from the camera; the world landmarks are used when MediaPipe gives them.
 */
object PointingPose {
    const val INDEX_STRAIGHT = 0.85f
    const val OTHER_CURLED = 0.7f

    /** Thumb to index (the pinch measure) above which the thumb is clear of the index. */
    const val THUMB_CLEAR = 0.4f

    fun straightness(hand: HandFrame, mcp: Int): Float {
        val p = hand.world ?: hand.landmarks
        val bones = p[mcp].distance3To(p[mcp + 1]) + p[mcp + 1].distance3To(p[mcp + 2]) + p[mcp + 2].distance3To(p[mcp + 3])
        if (bones < 1e-6f) return 0f
        return p[mcp].distance3To(p[mcp + 3]) / bones
    }

    fun isPointing(hand: HandFrame): Boolean {
        if (straightness(hand, HandFrame.INDEX_MCP) < INDEX_STRAIGHT) return false
        if (straightness(hand, HandFrame.MIDDLE_MCP) > OTHER_CURLED) return false
        val ring = straightness(hand, HandFrame.RING_MCP) <= OTHER_CURLED
        val pinky = straightness(hand, HandFrame.PINKY_MCP) <= OTHER_CURLED
        if (!ring && !pinky) return false
        return hand.pinchRatio >= THUMB_CLEAR
    }
}

/**
 * The push detector: the palm's smoothed log size in, press and release out. Pure, one hand.
 */
class PokeDetector(val settings: PokeSettings = PokeSettings()) {
    private val size = OneEuroFilter(settings.sizeCutoffHz, 0f, 1f)
    private val recent = ArrayDeque<Pair<Long, Float>>()

    var pressed = false
        private set

    /** The palm's smoothed log size on the last frame. */
    var level = Float.NaN
        private set

    /** Where the current push started (the furthest back the hand was lately). */
    var base = Float.NaN
        private set

    /** The nearest the hand came while pressed. */
    private var peak = Float.NaN
    private var dropFrames = 0

    /** How far into a press the push is, 0 to 1 (1 while pressed). */
    val progress: Float
        get() = when {
            pressed -> 1f
            level.isNaN() || base.isNaN() -> 0f
            else -> ((level - base) / settings.pressRise).coerceIn(0f, 1f)
        }

    sealed interface Event {
        /** The push crossed [PokeSettings.pressRise]; [rise] is how far it went. */
        data class Press(val rise: Float, val fromMs: Long) : Event

        data class Release(val why: String) : Event
    }

    /**
     * One frame: [palmSize] is [CameraModel.palmSize] (any scale, only its changes count). Returns a press or a release
     * on the frame it happens, else null.
     */
    fun update(palmSize: Float, nowMs: Long): Event? {
        if (palmSize <= 1e-6f || !palmSize.isFinite()) return null
        val l = size.filter(ln(palmSize), nowMs)
        level = l
        recent.addLast(nowMs to l)
        while (recent.isNotEmpty() && recent.first().first < nowMs - settings.baseWindowMs) recent.removeFirst()
        if (!pressed) {
            val low = recent.minBy { it.second }
            base = low.second
            if (l - base >= settings.pressRise) {
                pressed = true
                peak = l
                dropFrames = 0
                return Event.Press(l - base, low.first)
            }
            return null
        }
        peak = maxOf(peak, l)
        dropFrames = if (peak - l >= settings.releaseDrop) dropFrames + 1 else 0
        if (dropFrames >= settings.releaseFrames) {
            val why = "pulled back %.3f from its nearest".fmt(peak - l)
            endPress()
            return Event.Release(why)
        }
        return null
    }

    /** Lets go without a pull back (the finger stopped pointing, the hand was lost). */
    fun release() {
        if (pressed) endPress()
    }

    private fun endPress() {
        pressed = false
        peak = Float.NaN
        dropFrames = 0
        // The next push is measured from here on, not from before this press.
        recent.clear()
        base = Float.NaN
    }

    fun reset() {
        size.reset()
        recent.clear()
        pressed = false
        level = Float.NaN
        base = Float.NaN
        peak = Float.NaN
        dropFrames = 0
    }
}

/** A finger touch step for the log, with the pinch traces. */
data class PokeStep(val text: String) : PinchTrace {
    override fun line() = text
}

/**
 * One hand's finger touch: the dot under the index fingertip, the push to press, the drag while pressed. It sends the
 * same [PointerSignal]s a pinch sends (MoveTo, Down, Up, Cancel), so the Space and the DeX cursor handle a touch exactly
 * as they handle a pinch: a press on a window's content is a touch, a drag scrolls, a press on the Move pill moves it.
 *
 * [pixelOf] turns an image landmark into the display pixel the hand cursor would put it at
 * ([HandGestureRecognizer.pixelOf]); [pixelsPerDegree] measures the slop.
 */
class PokeRecognizer(
    val settings: PokeSettings = PokeSettings(),
    private val camera: () -> CameraModel = { CameraModel() },
    private val pixelOf: (Landmark) -> Point,
    private val pixelsPerDegree: () -> Float,
    private val dragGain: () -> Float = { 1f },
) {
    val detector = PokeDetector(settings)
    private val fx = PointerFilterSettings().filter()
    private val fy = PointerFilterSettings().filter()
    private val history = ArrayDeque<Pair<Long, Point>>()

    /** Touch is in charge of this hand (it points, or a touch is held). */
    var active = false
        private set

    private var pointingSinceMs: Long? = null
    private var lastPointingMs = Long.MIN_VALUE
    private var lastSeenMs = Long.MIN_VALUE

    /** The dot as last shown. */
    var cursor: Point? = null
        private set

    /** Where the touch went down, and the finger's dot then, for the drag. */
    private var pressAt: Point? = null
    private var pressFinger: Point? = null
    private var dragging = false
    private var frozen: Point? = null

    val pressed: Boolean get() = detector.pressed

    /**
     * Whether touch should be in charge for [hand] at [nowMs]: it points now and has for [PokeSettings.engageMs], or touch
     * is already in charge and pointed within [PokeSettings.leaveMs] or holds a press. Call once a frame, before [update].
     */
    fun wants(hand: HandFrame?, nowMs: Long): Boolean {
        if (hand != null && PointingPose.isPointing(hand)) {
            val since = pointingSinceMs ?: nowMs.also { pointingSinceMs = it }
            lastPointingMs = nowMs
            if (nowMs - since >= settings.engageMs) return true
        } else {
            pointingSinceMs = null
        }
        if (!active) return false
        if (detector.pressed) return hand != null || nowMs - lastSeenMs < settings.lostMs
        return nowMs - lastPointingMs < settings.leaveMs
    }

    /** Touch takes this hand over, the dot starting at [from] (where the pinch cursor was) when known. */
    fun begin(from: Point?): List<PokeStep> {
        active = true
        fx.reset()
        fy.reset()
        history.clear()
        detector.reset()
        cursor = from
        return listOf(PokeStep("Finger touch on: pointing, push the hand forward to touch"))
    }

    /** Touch hands the hand back to the pinch; a held touch is let go where it was. */
    fun end(nowMs: Long, why: String): Pair<List<PointerSignal>, List<PokeStep>> {
        val signals = mutableListOf<PointerSignal>()
        val steps = mutableListOf<PokeStep>()
        if (detector.pressed) {
            val at = cursor
            signals += PointerSignal.Up(at, nowMs)
            steps += PokeStep("Touch let go at ${at.xy()}: $why")
        }
        steps += PokeStep("Finger touch off: $why")
        clear()
        active = false
        return signals to steps
    }

    /** One frame's hand (null when it was not found) while touch is in charge. */
    fun update(hand: HandFrame?, nowMs: Long, side: HandSide?): Triple<List<PointerSignal>, HandStatus, List<PokeStep>> {
        val signals = mutableListOf<PointerSignal>()
        val steps = mutableListOf<PokeStep>()
        if (hand == null) {
            if (detector.pressed && nowMs - lastSeenMs >= settings.lostMs) {
                detector.release()
                signals += PointerSignal.Up(cursor, lastSeenMs)
                steps += PokeStep("Touch let go at ${cursor.xy()}: hand lost for ${nowMs - lastSeenMs} ms")
                endTouch()
            }
            return Triple(signals, HandStatus(false, HandPose.POINT, detector.pressed, detector.progress, cursor, side = side), steps)
        }
        lastSeenMs = nowMs
        val raw = pixelOf(hand[HandFrame.INDEX_TIP])
        val smooth = Point(fx.filter(raw.x, nowMs), fy.filter(raw.y, nowMs))
        history.addLast(nowMs to smooth)
        while (history.size > 1 && history.first().first < nowMs - settings.baseWindowMs - 100) history.removeFirst()

        val wasPressed = detector.pressed
        val event = detector.update(camera().palmSize(hand), nowMs)
        // The finger stopped pointing mid press: let go where the touch was.
        if (wasPressed && event == null && !PointingPose.isPointing(hand) && nowMs - lastPointingMs >= settings.leaveMs) {
            detector.release()
            signals += PointerSignal.Up(cursor, nowMs)
            steps += PokeStep("Touch let go at ${cursor.xy()}: the finger stopped pointing")
            endTouch()
        }
        when (event) {
            is PokeDetector.Event.Press -> {
                // The touch lands where the dot was when the push began, not where the push carried the fingertip.
                val at = frozen ?: history.lastOrNull { it.first <= event.fromMs }?.second ?: smooth
                pressAt = at
                pressFinger = smooth
                dragging = false
                cursor = at
                signals += PointerSignal.Down(at, nowMs, pinch = true, rightHand = side?.let { it == HandSide.RIGHT })
                steps += PokeStep("Touch at ${at.xy()}: pushed %.3f (palm %.0f%% bigger) in %d ms".fmt(
                    event.rise, (kotlin.math.exp(event.rise) - 1f) * 100f, nowMs - event.fromMs,
                ))
            }
            is PokeDetector.Event.Release -> {
                val at = cursor
                signals += PointerSignal.Up(at, nowMs)
                steps += PokeStep("Touch let go at ${at.xy()}: ${event.why}${if (dragging) ", after a drag" else ""}")
                endTouch()
            }
            null -> Unit
        }
        if (detector.pressed && event !is PokeDetector.Event.Press) {
            val from = pressFinger ?: smooth
            val at = pressAt ?: from
            val moved = smooth.distanceTo(from)
            if (!dragging && moved > settings.slopDeg * pixelsPerDegree()) {
                dragging = true
                steps += PokeStep("Touch dragging from ${at.xy()}")
            }
            if (dragging) {
                val g = dragGain()
                val next = Point(at.x + (smooth.x - from.x) * g, at.y + (smooth.y - from.y) * g)
                cursor = next
                signals += PointerSignal.MoveTo(next.x, next.y, nowMs)
            }
        } else if (!detector.pressed) {
            // Hovering: the dot follows the finger, and holds still once a push is under way.
            val shown = if (detector.progress >= settings.freezeFrom) {
                frozen ?: (history.lastOrNull { it.first <= nowMs - 66 }?.second ?: smooth).also { frozen = it }
            } else {
                frozen = null
                smooth
            }
            if (shown != cursor) signals += PointerSignal.MoveTo(shown.x, shown.y, nowMs)
            cursor = shown
        }
        val status = HandStatus(
            present = true,
            pose = HandPose.POINT,
            pinched = detector.pressed,
            pinchProgress = detector.progress,
            cursor = cursor,
            locked = frozen != null && !detector.pressed,
            side = side,
        )
        return Triple(signals, status, steps)
    }

    private fun endTouch() {
        pressAt = null
        pressFinger = null
        dragging = false
        frozen = null
    }

    private fun clear() {
        endTouch()
        detector.reset()
        history.clear()
        pointingSinceMs = null
    }

    fun reset() {
        clear()
        active = false
        cursor = null
        lastPointingMs = Long.MIN_VALUE
        lastSeenMs = Long.MIN_VALUE
    }
}

private fun Point?.xy(): String = this?.let { "%.0f, %.0f".fmt(it.x, it.y) } ?: "no cursor"

private fun String.fmt(vararg args: Any?) = String.format(Locale.ROOT, this, *args)
