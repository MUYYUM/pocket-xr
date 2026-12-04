package com.hayeco.flipspaces.core.spatial

/**
 * 1.6.38 (Mike, 28 Nov 2026: "When it first opens Pocket XR on my glasses, it just shows nothing and expects the user to
 * know to click the home button to open the launcher, but it should just start with the launcher open"): whether a Space
 * opens its launcher by itself when it starts.
 *
 * A new Space with no windows opens it, in front of where the user looks. Glasses that switch 2D / 3D or Ultrawide
 * re-plug the display, and the Space starts again within seconds; a Space that ran less than [NEW_START_MS] before is
 * such a re-start (as the glasses' own 3D ask counts a plug-in), and it opens the launcher only when it was open (or
 * about to open) as the last Space ended, so the first plug-in's launcher outlives its own 3D switch, and a launcher the
 * user closed stays closed.
 */
object LauncherAtStart {
    /** A Space gone this long is a new start, not a re-plug (the display control's own figure). */
    const val NEW_START_MS = 10_000L

    /** How long a new Space runs before the launcher opens, so the head pose it is placed by is a real one. */
    const val SETTLE_MS = 800L

    enum class Why(val line: String?) {
        NONE(null),
        EMPTY_START("opened at the Space's start: no windows open"),
        KEPT("opened again after the display re-plugged: it was open in the Space before"),
    }

    /**
     * Why the Space opens its launcher now, or [Why.NONE]: [windows] open, the launcher [open] already, the last Space's
     * last frame [sinceLastSpaceMs] ago (null for none this run), and whether the launcher was open in it ([openInLastSpace]).
     */
    fun decide(windows: Int, open: Boolean, sinceLastSpaceMs: Long?, openInLastSpace: Boolean): Why = when {
        open -> Why.NONE
        sinceLastSpaceMs == null || sinceLastSpaceMs >= NEW_START_MS -> if (windows == 0) Why.EMPTY_START else Why.NONE
        openInLastSpace -> Why.KEPT
        else -> Why.NONE
    }
}
