package com.hayeco.flipspaces.spatial

import com.hayeco.flipspaces.core.AppEntry
import com.hayeco.flipspaces.core.pointer.Point
import com.hayeco.flipspaces.core.pointer.PointerSignal
import com.hayeco.flipspaces.core.spatial.ModeChoice
import com.hayeco.flipspaces.core.spatial.Quat
import com.hayeco.flipspaces.core.spatial.SpaceLayout
import com.hayeco.flipspaces.core.spatial.SpaceViewport
import com.hayeco.flipspaces.core.spatial.SpatialPointer
import com.hayeco.flipspaces.core.spatial.ViewFrustum
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentLinkedQueue

sealed interface SpaceCommand {
    /**
     * Opens [app] as a panel. [inFrontOfGaze] centres it where the user looks (the Space's
     * launcher); otherwise it takes the next free spot around the heading (phone and dock).
     */
    data class AddApp(val app: AppEntry, val inFrontOfGaze: Boolean = false) : SpaceCommand

    /** Open or close the Space's launcher (the phone's button, or the home button's key). */
    data object ToggleLauncher : SpaceCommand

    /** 0.5.37: open a saved window preset (the Menu): the windows now close, the preset's open exactly as saved. */
    data class OpenPreset(val preset: com.hayeco.flipspaces.core.spatial.WindowPreset) : SpaceCommand

    /** The apps the launcher lists, loaded off the GL thread. */
    data class LauncherApps(val apps: List<AppEntry>) : SpaceCommand

    /** A key typed while the launcher is open: [char], or null for backspace. */
    data class LauncherKey(val char: Char?) : SpaceCommand

    /** Search text from the phone's Spatial windows screen. */
    data class LauncherSearch(val query: String) : SpaceCommand

    /** 0.5.25 (Mike: the Android XR launcher): a keyboard's arrow, Enter or Esc while the launcher is open. */
    data class LauncherNav(val key: com.hayeco.flipspaces.core.spatial.LauncherKey) : SpaceCommand

    /**
     * A key from a hardware keyboard that reached the Space while a panel has focus (0.4.1):
     * it goes on to that panel's app. KeyEvent action, code, meta state, repeat and down time.
     */
    data class PanelKey(val action: Int, val keyCode: Int, val metaState: Int, val repeat: Int, val downTime: Long) : SpaceCommand

    /**
     * 1.6.52: AI 3D tuning from adb (the Control Center's steps): each level -1 leaves that one
     * where it is. The renderer writes them into its own SpaceStore, so they take effect at once.
     */
    data class DepthTune(
        val on: Boolean? = null,
        val strength: Int = -1,
        val smoothing: Int = -1,
        val detail: Int = -1,
        val rate: Int = -1,
    ) : SpaceCommand

    /**
     * The phone's trackpad was touched (0.4.2): Android may have moved focus to the phone, so
     * the focused panel (or the open launcher's Space) gets it back.
     */
    data object TrackpadTouched : SpaceCommand
    data class Remove(val panelId: Int) : SpaceCommand
    data object Recentre : SpaceCommand
    data object ClearLayout : SpaceCommand
    /** Field of view, background or pointer settings changed in SpaceStore. */
    data object SettingsChanged : SpaceCommand

    /** 1.2.3 (issue 59): the Game controller's touches on the focused window, in order. */
    data class PadTouches(val events: List<com.hayeco.flipspaces.core.pointer.TouchPointers.Event>) : SpaceCommand

    /** 1.2.3 (issue 59): the focused window's display on top, so a gamepad's input reaches its app. */
    data object FocusWindow : SpaceCommand

    /** 1.2.3 (issue 58): Side by side 3D on or off for the focused window's app. */
    data class SideBySide(val on: Boolean) : SpaceCommand

    /** Unreleased (discussion 303): full ([full]) or half side by side for the focused window's app. */
    data class SideBySideFormat(val full: Boolean) : SpaceCommand

    /** 1.2.3 (issue 58): 2D while moving for side by side windows, on or off. */
    data class SideBySideFlat(val on: Boolean) : SpaceCommand

    /** 1.6.0 (issue 119): Scroll by swiping on or off for the focused window's app. */
    data class SwipeScroll(val on: Boolean) : SpaceCommand

    /** 0.5.17: the arrange actions from the trackpad's drawer ([com.hayeco.flipspaces.core.spatial.Arrange]). */
    data class Arrange(val kind: com.hayeco.flipspaces.core.spatial.ArrangeKind) : SpaceCommand

    /**
     * 1.2.3 (issue 57): the focused window's app's text size, [steps] steps up or down; 0 puts it back to 100 %.
     * 1.2.7: [seq] numbers it, said back in [SpaceSession.textSizeSettledSeq] once the window laid out at the new size.
     */
    data class TextSize(val steps: Int, val seq: Long = 0L) : SpaceCommand

    /** 1.3.3: the focused window to this shape, width over height ([com.hayeco.flipspaces.core.spatial.WindowShape]). */
    data class Shape(val ratio: Float) : SpaceCommand

    /** 0.5.19: the wraparound turned on or off ([SpaceSession.wrap]): the Space wraps or unwraps its windows. */
    data object WrapChanged : SpaceCommand

    /**
     * 0.5.22 (the Glasses warp switch was never turned on): the switch was turned
     * [on] or off from the trackpad's Menu ([from]); the Space shows a short confirmation on the glasses.
     */
    data class GlassesWarpChanged(val on: Boolean, val from: String) : SpaceCommand

    /** Unreleased (a tester: desktop-like keyboard shortcuts): Ctrl+Alt and a letter on a hardware keyboard ([com.hayeco.flipspaces.core.spatial.KeyShortcut]). */
    data class Shortcut(val shortcut: com.hayeco.flipspaces.core.spatial.KeyShortcut) : SpaceCommand
}

data class PanelInfo(val id: Int, val label: String, val status: String, val displayId: Int?)

data class SpaceSnapshot(
    val running: Boolean = false,
    val launcherOpen: Boolean = false,
    /** The panel the pointer last pressed, which keys go to (0.4.1). */
    val focusedPanelId: Int? = null,
    val mode: ModeChoice? = null,
    val panels: List<PanelInfo> = emptyList(),
    val perf: String? = null,
    val problem: String? = null,
)

/**
 * The Space as last drawn, so the debug replay can aim at a panel spot: the display pixel a
 * hand must point at to reach [u], [v] of a panel (the topmost when [panelId] is null).
 */
class SpaceAim(val layout: SpaceLayout, val head: Quat, val frustum: ViewFrustum, val viewport: SpaceViewport) {
    fun pixelOf(panelId: Int?, u: Float, v: Float): Point? {
        val panel = (if (panelId != null) layout.panel(panelId) else layout.panels.lastOrNull()) ?: return null
        return SpatialPointer(frustum).also { it.viewport = viewport }.displayPixelOf(panel, u, v, head)
    }
}

/**
 * Between the phone and the Space on the glasses: commands from the phone screen and pointer
 * signals from the trackpad and hands queue here and are taken on the GL thread each frame; the
 * renderer publishes what it shows back as [state].
 */
object SpaceSession {
    /** 0.5.12: the display delay check is on: the Space shows a line fixed in the room. */
    @Volatile var delayCheck: Boolean = false

    /** 0.5.15: the level calibration is on: the Space shows a line fixed to the display. */
    @Volatile var levelCheck: Boolean = false

    /** 0.5.12: the head timing line ([com.hayeco.flipspaces.core.spatial.HeadTimingLine]), for the diagnostics screen. */
    @Volatile var timingLine: String? = null

    /** 0.5.10: the Space's frame pacing in words ([com.hayeco.flipspaces.core.spatial.FramePacer.line]), for the head chain line. */
    @Volatile var pacerLine: String? = null

    /** 0.5.14: the Space's pose to photons p50 (ms), for the hand numbers' frame to pointer; null until measured. */
    @Volatile var poseToPhotonsP50Ms: Double? = null

    /** 0.5.14: the hand cursor's measured interval between samples (ms), whose half is the glide's delay. */
    @Volatile var handIntervalMs: Double? = null

    internal val commands = ConcurrentLinkedQueue<SpaceCommand>()
    internal val signals = ConcurrentLinkedQueue<PointerSignal>()

    /** 0.5.17: buzzes the Space asks the phone's trackpad for (a window picked up, a bar button reached). */
    val haptics = ConcurrentLinkedQueue<com.hayeco.flipspaces.core.pointer.PadHaptic>()

    /** 0.5.82: counts the launcher's asks for the phone's keyboard (its search card pressed); the trackpad answers each. */
    val keyboardWanted = java.util.concurrent.atomic.AtomicInteger()

    fun haptic(h: com.hayeco.flipspaces.core.pointer.PadHaptic) {
        if (haptics.size < 16) haptics += h
    }

    /**
     * 0.5.17: the tracking mode (Smooth Follow, Body Anchor, Space locked), set from the
     * trackpad's drawer or the Space's Control panel; the renderer reads it every frame.
     */
    @Volatile var follow: com.hayeco.flipspaces.core.spatial.FollowMode = com.hayeco.flipspaces.core.spatial.FollowMode.BODY_ANCHOR

    /** 0.5.17: the window the trackpad holds in the Space, or null (published every frame). */
    @Volatile var heldPanelId: Int? = null
        internal set

    /** 0.5.17 cover screen: the held window is held to resize and push (the cover's Resize button), not to move. */
    @Volatile var heldAdjusts: Boolean = false
        internal set

    /** 0.5.19: the held window is held to curve (a Curve button). */
    @Volatile var heldCurves: Boolean = false
        internal set

    /** 0.5.19: the curve new windows open with (0 flat to 1), from the trackpad's menu; the renderer reads it at each new window. */
    @Volatile var curveDefault: Float = 0f

    /** 1.6.61 (issue 12): the size, percent, and distance, metres, new windows open at, from the trackpad's menu. */
    @Volatile var newWindowSize: Int = com.hayeco.flipspaces.core.spatial.NewWindowSize.DEFAULT_PERCENT
    @Volatile var newWindowDistance: Float = com.hayeco.flipspaces.core.spatial.NewWindowSize.DEFAULT_DISTANCE_M

    /** 0.5.19: the whole Space wrapped round Mike as one cylinder, from the trackpad's menu ([com.hayeco.flipspaces.core.spatial.SpaceWrap]). */
    @Volatile var wrap: Boolean = false

    /** 1.2.3 (issue 59): the focused window's app and its shape (width over height), for the Game controller's touches. */
    @Volatile var focusedApp: Pair<String, Float>? = null

    /** 1.2.3 (issue 59): the app and the spot (0 to 1 across and down) the dot is on, when it is on a window's picture. */
    @Volatile var pointerSpot: Triple<String, Float, Float>? = null

    /** 1.2.3 (issue 58): the focused window's label and whether its app shows Side by side 3D, for the trackpad's Menu. */
    @Volatile var focusedSideBySide: Pair<String, Boolean>? = null

    /** Unreleased (discussion 303): the focused window's app shows full side by side. */
    @Volatile var focusedSideBySideFull: Boolean = false

    /** 1.6.0 (issue 119): the focused window's label and whether its app has Scroll by swiping on, for the Menu. */
    @Volatile var focusedSwipeScroll: Pair<String, Boolean>? = null

    /** 1.3.3: the focused window's name and shape (width over height), for the Menu's Shape row. */
    @Volatile var focusedShape: Pair<String, Float>? = null

    /**
     * 0.5.37: the trackpad's state as the Control Center shows it (the trackpad publishes it every tick): Spatial Mouse in
     * use (and available), hand tracking running, cursor speed 0 to 100.
     */
    @Volatile var padSpatialMouse: Boolean = false
    @Volatile var padSpatialMouseAvailable: Boolean = true
    @Volatile var padHands: Boolean = false
    @Volatile var padCursorSpeed: Int = 50

    /** 1.2.3 (issue 53): the trackpad's still finger toward its long press, 0 to 1, for the cursor's fill ([com.hayeco.flipspaces.core.spatial.HoldFill]). */
    @Volatile var padHold: Float = 0f

    /**
     * 0.5.99 (Mike: record what the glasses show, as the Aura's puck does): the Control Center's or the Menu's Record
     * ([recordWanted]); whether the Space is recording ([recording], for the buttons and the trackpad); and the last
     * saved video's line, for a notice ([recordSaved]). The Space's renderer does the recording ([SpaceRecorder]).
     */
    @Volatile var recordWanted: Boolean = false
    @Volatile var recording: Boolean = false
    @Volatile var recordSaved: String? = null

    /** 0.5.37: what the Control Center asks of the trackpad; the trackpad takes them on its next tick. */
    sealed interface PadRequest {
        data object ToggleSpatialMouse : PadRequest
        data object ToggleHands : PadRequest
        data class Speed(val delta: Int) : PadRequest
    }

    val padRequests = java.util.concurrent.ConcurrentLinkedQueue<PadRequest>()

    /** 0.5.32: how many windows the Space has open, for the Menu's Arrange layouts ([com.hayeco.flipspaces.core.spatial.ArrangeLayouts.forCount]). */
    @Volatile var windowCount: Int = 0
        set(value) {
            field = value
            if (value > mostWindows) mostWindows = value
        }

    /** Unreleased: the most windows open at once since [ReviewMoment] last reset it, for the Play review's good session. */
    @Volatile var mostWindows: Int = 0

    /** 1.2.3 (issue 57): the focused window's label and its app's text size in percent, for the trackpad's Menu; null with none. */
    @Volatile var focusedTextSize: Pair<String, Int>? = null

    /**
     * 1.2.7: the highest [SpaceCommand.TextSize] number whose window has laid out again at its new size
     * ([com.hayeco.flipspaces.core.spatial.TextSizeSettle]), for the Menu's Text size keys ([com.hayeco.flipspaces.core.spatial.TextSizeLock]).
     */
    @Volatile var textSizeSettledSeq: Long = 0L

    /**
     * 1.6.41 (John Davis: no Text size in the Menu after clicking a window): the focused window, kept across Space
     * starts in this run ([com.hayeco.flipspaces.core.spatial.FocusedWindow.restored]), since the glasses' 2D / 3D
     * re-plug starts a new Space whose renderer had nothing focused.
     */
    @Volatile var focusKept: com.hayeco.flipspaces.core.spatial.FocusedWindow.Kept? = null

    /**
     * 1.6.38 (Mike, 28 Nov 2026: start with the launcher open): when a Space last drew (elapsed realtime, 0 for never this
     * run) and whether its launcher was open (or about to open), so the next Space tells a new start from a 2D / 3D or
     * Ultrawide re-plug ([com.hayeco.flipspaces.core.spatial.LauncherAtStart]).
     */
    @Volatile var spaceFrameMs: Long = 0L
    @Volatile var launcherOpenAtEnd: Boolean = false

    /**
     * Bridge test 5 (Crr66, 2 Dec 2026: "Home/Launcher button doesn't open launcher when you are in netflix, it just returns
     * to empty space"): when Home closed a protected app (elapsedRealtime), or 0. The Space opens its launcher once it is
     * back and settled ([SpaceRenderer]), in the same Space or the one a 2D / 3D re-plug brings.
     */
    @Volatile var launcherAfterHomeMs: Long = 0L

    /** How long a Home press over a protected app may wait for the Space to come back and open the launcher. */
    const val LAUNCHER_AFTER_HOME_MS = 20_000L

    /** 0.5.19: packages that crashed on a panel, and when (uptime), across Space starts. */
    val crashedApps = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** 0.5.19: a crashed app is not started again by a Space start for this long. */
    const val CRASH_HOLD_MS = 60_000L

    /**
     * 0.5.0: each tracked hand's status (present, pinch value, pressed, ray), from the hand
     * feed's thread, for the Space's per hand cursors.
     */
    @Volatile var hands: Map<com.hayeco.flipspaces.core.pointer.HandSide, com.hayeco.flipspaces.core.hands.HandStatus> = emptyMap()

    /** When the camera frame behind [hands] was taken, uptime ms. */
    @Volatile var handsCapturedAtMs: Long = 0L

    /** The last drawn frame's aim helper, null while no Space is drawing. */
    @Volatile var aim: SpaceAim? = null
        internal set

    /** True while the Space is on screen: pointer signals then go to it, not to DeX windows. */
    @Volatile var active: Boolean = false
        internal set(value) {
            val changed = field != value
            field = value
            if (changed) activeListeners.forEach { it(value) }
        }

    /**
     * 1.6.15 (Crr66: Netflix's DeX window over the Space was "inaccessible"): the package of a DeX window Pocket XR opened
     * over the Space for a protected app, while it is open. Pointer signals then go to the add-on's cursor on the glasses
     * display, which can click that window, instead of to the Space ([routesToSpace]). Null otherwise.
     */
    @Volatile var dexWindowOver: String? = null
        internal set(value) {
            val changed = field != value
            field = value
            if (changed) dexListeners.forEach { it(value) }
        }

    /** Told each time [dexWindowOver] changes. */
    val dexListeners = java.util.concurrent.CopyOnWriteArrayList<(String?) -> Unit>()

    /**
     * 1.6.22 (Crr66, 1.6.21: "Netflix still has no cursor"; his log: a mouse, captured by the Space, and the add-on's
     * pointer not turned on): a protected app full screen over the Space, while it is open. The Space then takes no
     * pointer: a mouse is not captured, so DeX's own arrow moves and clicks in the app, with or without the add-on.
     */
    /**
     * 1.6.42: a protected app the glasses are switched to 2D for ([com.hayeco.flipspaces.core.spatial.ProtectedFlat]):
     * waiting for 2D, then open ([launchedMs] set), until it closes. Kept here, not in the Space, because the glasses'
     * switch re-plugs their display and the Space starts again on the new one.
     */
    data class FlatFor(val app: AppEntry, val why: String, val sinceMs: Long, val launchedMs: Long? = null)

    @Volatile var flatFor: FlatFor? = null

    /**
     * Bridge test 11 (Crr66: "Pressing launcher brought back the Space, but YouTube was closed. Reopening restarted the
     * movie"): the apps full screen over the Space that came out of a Pocket XR window (its Full screen button), by
     * package. Home over one puts it back in a window instead of closing it ([windowAfterHome]).
     */
    val fullScreenFromWindow: MutableMap<String, AppEntry> = java.util.concurrent.ConcurrentHashMap()

    /** Bridge test 11: an app Home sent back to a window ([fullScreenFromWindow]) and when (elapsedRealtime), or null. */
    data class WindowAfterHome(val app: AppEntry, val sinceMs: Long)

    @Volatile var windowAfterHome: WindowAfterHome? = null

    /**
     * 1.6.45: the tasks each protected app was seen in on the glasses ([com.hayeco.flipspaces.core.spatial.ProtectedTasks]),
     * kept across Spaces, so an old one is closed before the app starts again.
     */
    val protectedTasks: MutableMap<String, Set<Int>> = java.util.concurrent.ConcurrentHashMap()

    @Volatile var protectedOver: String? = null
        internal set(value) {
            val changed = field != value
            field = value
            if (changed) dexListeners.forEach { it(dexWindowOver) }
        }

    /**
     * 1.6.41: closes the protected app full screen over the Space ([protectedOver]), with how it was asked for; set by
     * the Space while one is ([SpaceActivity.closeProtectedApp]), null otherwise.
     */
    @Volatile var closeProtected: ((String) -> Unit)? = null
        internal set

    /** Whether pointer signals go to the Space: it is up, no DeX window has been handed the pointer, no protected app is over it. */
    val routesToSpace: Boolean get() = active && dexWindowOver == null && protectedOver == null

    /** 0.5.3: the Space's watchdog saw its frames stop; GPU hand tracking pauses until they run again. */
    @Volatile var stalled: Boolean = false
        internal set

    /**
     * An OpenXR game has the glasses and the Space stops drawing on purpose. The watchdog then expects no frames (before,
     * every game start was taken for a stall and closed the windows after 4 s), and the hand model rests.
     */
    @Volatile var gameOwnsGlasses: Boolean = false

    /** 0.5.3, debug builds: the render thread sleeps this long once at its next frame (a stall for the watchdog). */
    @Volatile var debugStallMs: Long = 0L

    /** 0.5.26: the hand model runs on the GPU now (set by the camera's provider). */
    @Volatile var handModelOnGpu: Boolean = false

    /**
     * 0.5.26 ([com.hayeco.flipspaces.core.spatial.SpaceGpuGuard]): the Space missed its deadlines waiting for a GPU busy
     * with the hand model; the hand model moves to the CPU for the rest of its camera session.
     */
    @Volatile var handsOffGpu: Boolean = false

    /** 1.6.61: the guard found its move did not help: the hand model goes back to the GPU (taken by the camera's loop). */
    @Volatile var handsBackToGpu: Boolean = false

    /** 0.5.3: the Space has drawn steadily for a while (the MediaPipe CPU trial waits for it). */
    @Volatile var steady: Boolean = false
        internal set

    /**
     * Told on the thread that changed [active] (the main thread) each time it changes (0.4.3),
     * so the trackpad can take focus again once the Space closes.
     */
    val activeListeners = java.util.concurrent.CopyOnWriteArrayList<(Boolean) -> Unit>()

    private val _state = MutableStateFlow(SpaceSnapshot())
    val state: StateFlow<SpaceSnapshot> = _state.asStateFlow()

    fun send(command: SpaceCommand) {
        commands += command
    }

    fun submit(signal: PointerSignal) {
        if (signals.size < 256) signals += signal
    }

    internal fun publish(snapshot: SpaceSnapshot) {
        _state.value = snapshot
    }
}
