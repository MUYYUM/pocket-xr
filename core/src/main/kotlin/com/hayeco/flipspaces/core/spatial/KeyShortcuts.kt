package com.hayeco.flipspaces.core.spatial

/**
 * Unreleased (a tester with a Dell keyboard and mouse: desktop-like shortcuts): Ctrl+Alt with a letter on a hardware
 * keyboard runs one of the Space's own actions. Ctrl+Alt is used because Android keeps Meta (Win) combinations for itself
 * (none reach an app: phone test, 19 Nov 2026, in the app's ShortcutKeys) and DeX's own shortcuts are Win,
 * Alt+Tab and Alt+F4 ones, while Ctrl or Alt alone are what apps use for their own (Ctrl+C, Alt+Enter). AltGr, which
 * European layouts type @, { or the euro sign with, is Alt on the right with no Ctrl, so typing with it is left alone.
 * Shift and Meta held as well mean it is not one of these.
 *
 * The keys reach the Space only while its own window has Android's key focus: once a window's app has it (after a click
 * in that window, which gives the app the keyboard), Android sends every key straight to that app.
 *
 * Plain Kotlin, so the matching is tested on the JVM; the key codes and meta bits are Android's `KeyEvent` ones.
 */
enum class KeyShortcut(val keyCode: Int, val label: String, private val keyName: String = ('A' + (keyCode - KEYCODE_A)).toString()) {
    /** Ctrl+Alt+R: the Space recentered on the gaze, as the trackpad's Recenter. */
    RECENTER(KEYCODE_R, "Recenter"),

    /** Ctrl+Alt+A: every window held together, or let go of (the Menu's Adjust all, the mouse wheel's click). */
    ADJUST_ALL(KEYCODE_A, "Adjust all"),

    /** Ctrl+Alt+G: the windows gathered in front (the Menu's Arrange). */
    ARRANGE(KEYCODE_G, "Arrange"),

    /** Ctrl+Alt+L: the launcher opened or closed (the Apps button). */
    LAUNCHER(KEYCODE_L, "Apps"),

    /** Ctrl+Alt+W: the focused window closed, as its Close button does. */
    CLOSE_WINDOW(KEYCODE_W, "Close window"),

    /**
     * Unreleased (a tester: switch windows with the arrow keys): Ctrl+Alt+Left, the window on the left of
     * the focused one focused and turned to ([WindowCycle]). Bare arrows, and Ctrl or Alt with an arrow, stay the app's.
     */
    PREVIOUS_WINDOW(KEYCODE_DPAD_LEFT, "Previous window", "Left"),

    /** Ctrl+Alt+Right: the window on the right of the focused one, as [PREVIOUS_WINDOW]. */
    NEXT_WINDOW(KEYCODE_DPAD_RIGHT, "Next window", "Right"),
    ;

    /** How the keys are written for people: "Ctrl+Alt+R", "Ctrl+Alt+Right". */
    val keys: String get() = "Ctrl+Alt+$keyName"

    companion object {
        /** The shortcut for a key's [keyCode] and [metaState], or null when it is a key for the app. */
        fun match(keyCode: Int, metaState: Int): KeyShortcut? {
            if (metaState and META_CTRL_ON == 0 || metaState and META_ALT_ON == 0) return null
            if (metaState and (META_SHIFT_ON or META_META_ON) != 0) return null
            return entries.firstOrNull { it.keyCode == keyCode }
        }

        // android.view.KeyEvent's values.
        const val META_SHIFT_ON = 0x1
        const val META_ALT_ON = 0x2
        const val META_ALT_LEFT_ON = 0x10
        const val META_ALT_RIGHT_ON = 0x20
        const val META_CTRL_ON = 0x1000
        const val META_CTRL_LEFT_ON = 0x2000
        const val META_META_ON = 0x10000
    }
}

private const val KEYCODE_DPAD_LEFT = 21
private const val KEYCODE_DPAD_RIGHT = 22
private const val KEYCODE_A = 29
private const val KEYCODE_G = 35
private const val KEYCODE_L = 40
private const val KEYCODE_R = 46
private const val KEYCODE_W = 51
