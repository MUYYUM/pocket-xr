package com.hayeco.flipspaces.core.spatial

/**
 * PC screens and Back. Back on a PC screen that streams or connects stops it and shows its page of computers and
 * settings; Back on that page closes the PC screen's window. Its panel then said "PC screen closed. Reopen or close the
 * panel." over a black window, as if something had gone wrong (a tester's S23 Ultra, 7 Dec 2026). A PC screen whose
 * window closes soon after the Space sent it Back was closed on purpose, so its panel goes too and the Space is as it
 * was before the PC screen opened.
 */
object PcScreenBack {
    /**
     * How long after a Back the window's going counts as that Back's: the Space takes a window as gone after two empty
     * checks 1.5 s apart, about 3 s, so this leaves room for a slow phone.
     */
    const val WINDOW_MS = 8_000L

    /** Whether a PC screen's panel found empty at [emptyAtMs] closes, its Back last sent at [backSentMs] (null: never). */
    fun closesPanel(backSentMs: Long?, emptyAtMs: Long): Boolean =
        backSentMs != null && emptyAtMs >= backSentMs && emptyAtMs - backSentMs <= WINDOW_MS
}
