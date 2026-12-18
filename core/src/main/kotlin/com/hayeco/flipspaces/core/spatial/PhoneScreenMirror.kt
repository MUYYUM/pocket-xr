package com.hayeco.flipspaces.core.spatial

/**
 * This phone's own screen in a window of the Space: what "This Mac's screen in the glasses" is on the Mac. The window is
 * one of Pocket XR's own, like a PC screen's. Its picture is a virtual display that mirrors the phone's screen, made by
 * the panel service (the shell, through Shizuku) like every window's display, only with other flags: a display made
 * without [PanelDisplays.FLAG_OWN_CONTENT_ONLY] and with [FLAG_AUTO_MIRROR] shows the phone's screen instead of apps of
 * its own. Android asks the caller for CAPTURE_VIDEO_OUTPUT for that (docs/SPATIAL.md, the table of flags), which the
 * shell holds. Seen on an Android 16 emulator on 6 Dec 2026: the shell made such a display and its pictures arrived.
 *
 * A window that protects its content (FLAG_SECURE) is black in the mirror, as on any display that is not secure.
 */
object PhoneScreenMirror {
    /** `DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR` (written out, as [PanelDisplays]' flags are). */
    const val FLAG_AUTO_MIRROR = 1 shl 4

    /**
     * The mirror display's flags: it mirrors, and nothing more. Not public, so no app can be started on it and no other
     * app sees it; not trusted and with no touch, as nothing is ever sent to it.
     */
    const val FLAGS = FLAG_AUTO_MIRROR

    /** The phone's own main screen (`Display.DEFAULT_DISPLAY`): the one that is mirrored. */
    const val PHONE_DISPLAY = 0

    /**
     * The mirror display's label; with [PanelDisplays.NAME_PREFIX] its name is one of Pocket XR's own displays', so it is
     * never taken for the glasses.
     */
    const val LABEL = "this phone"

    /**
     * Whether a window on display [displayId] may show the phone's screen: any display but the phone's own, where the
     * window would show itself inside itself.
     */
    fun allowedOn(displayId: Int): Boolean = displayId > PHONE_DISPLAY

    /**
     * The phone's screen as it stands, from its panel's [panelW] x [panelH] pixels and its turn ([rotation], Android's
     * `Surface.ROTATION_*`: 1 and 3 are a quarter turn, which swaps the sides).
     */
    fun standing(panelW: Int, panelH: Int, rotation: Int): Pair<Int, Int> =
        if (rotation == 1 || rotation == 3) panelH to panelW else panelW to panelH

    /**
     * The picture's size in a window of [boxW] x [boxH] for a phone screen of [screenW] x [screenH]: the screen's shape,
     * as large as fits, centred by the window with black beside it, never stretched. Even numbers (a display's size is),
     * at least [MIN_SIDE] a side. Null when the window or the screen has no size yet.
     */
    fun size(boxW: Int, boxH: Int, screenW: Int, screenH: Int): Pair<Int, Int>? {
        if (boxW <= 0 || boxH <= 0 || screenW <= 0 || screenH <= 0) return null
        val (w, h) = if (boxW.toLong() * screenH > boxH.toLong() * screenW) {
            (boxH.toLong() * screenW / screenH).toInt() to boxH
        } else {
            boxW to (boxW.toLong() * screenH / screenW).toInt()
        }
        return even(w) to even(h)
    }

    const val MIN_SIDE = 16

    private fun even(v: Int): Int = (v / 2 * 2).coerceAtLeast(MIN_SIDE)
}
