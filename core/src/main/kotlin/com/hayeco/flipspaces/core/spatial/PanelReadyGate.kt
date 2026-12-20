package com.hayeco.flipspaces.core.spatial

import java.util.Locale

/**
 * Test build fencetest1 (Crr66, Galaxy S20 Exynos 990 + VITURE Luma XR, gpuprobe1 logs of 20 Dec 2026): with YouTube's
 * window at 720p60 the Space's draws waited longer and longer (to about 130 ms, 8 frames) while the GPU was only 3 to
 * 24 % busy at its lowest clocks. So the Space was not waiting on GPU load but on something its frame depends on. The
 * lead: each refresh copied the newest window image as soon as the display handed it over, before whoever drew it
 * (SurfaceFlinger composing the decoder's video into the window's display) had finished, so the copy, and with it the
 * whole Space frame, waited for that drawing.
 *
 * Here a window image is copied only once it is finished (its fence has signalled; the app side asks, never waits).
 * When the picked image is not finished, the newest older one that is is copied instead; when none is, nothing is copied
 * this refresh and the window keeps its last picture. After [maxSkips] refreshes in a row with nothing finished the
 * picked one is copied anyway, so a phone whose fences never read as finished still shows the window moving.
 */
class PanelReadyGate(val maxSkips: Int = DEFAULT_MAX_SKIPS) {
    private var skipStreak = 0

    /** Over the current 5 s line: copies of the picked image, of an older finished one, skipped refreshes, forced copies. */
    var picked = 0
        private set
    var older = 0
        private set
    var skipped = 0
        private set
    var forced = 0
        private set
    var longestStreak = 0
        private set

    /**
     * The waiting image to copy, as an index (oldest first), given the one wanted ([want]) and whether each is finished.
     * Null: copy nothing this refresh.
     */
    fun choose(want: Int?, ready: (Int) -> Boolean): Int? {
        if (want == null) return null
        for (i in want downTo 0) {
            if (ready(i)) {
                if (i == want) picked++ else older++
                skipStreak = 0
                return i
            }
        }
        skipStreak++
        longestStreak = maxOf(longestStreak, skipStreak)
        if (skipStreak > maxSkips) {
            forced++
            skipStreak = 0
            return want
        }
        skipped++
        return null
    }

    /** The 5 s line's counts as words, then cleared. */
    fun line(): String {
        val s = String.format(
            Locale.ROOT,
            "ready check: %d copied as picked, %d an older finished picture instead, %d refreshes kept the last picture (none finished), %d copied unfinished after %d skips, longest wait %d refreshes",
            picked, older, skipped, forced, maxSkips, longestStreak,
        )
        picked = 0; older = 0; skipped = 0; forced = 0; longestStreak = 0
        return s
    }

    companion object {
        /** 6 refreshes, 100 ms at 60 Hz: past this a window would look frozen. */
        const val DEFAULT_MAX_SKIPS = 6
    }
}
