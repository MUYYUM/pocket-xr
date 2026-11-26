package com.hayeco.flipspaces.core.spatial

import java.util.Locale

/**
 * 1.6.17: the size and distance each app's window was last put at, so an app opens the way the user left it instead of at
 * the default. Position is not kept: a new window still opens in front of the gaze, where the user is looking.
 *
 * Stored as one line per app, `package|width|height|distance`, in the Space's preferences.
 */
class AppWindowSizes(text: String? = null) {
    data class Size(val widthDeg: Float, val heightDeg: Float, val distanceM: Float)

    private val sizes = LinkedHashMap<String, Size>()

    init {
        text?.lineSequence()?.forEach { line ->
            val f = line.trim().split('|')
            if (f.size != 4) return@forEach
            val pkg = f[0].trim()
            val w = f[1].toFloatOrNull() ?: return@forEach
            val h = f[2].toFloatOrNull() ?: return@forEach
            val d = f[3].toFloatOrNull() ?: return@forEach
            if (pkg.isEmpty()) return@forEach
            sizes[pkg] = Size(
                w.coerceIn(PanelLimits.MIN_SIZE_DEG, PanelLimits.MAX_WIDTH_DEG),
                h.coerceIn(PanelLimits.MIN_SIZE_DEG, PanelLimits.MAX_HEIGHT_DEG),
                d.coerceIn(PanelLimits.MIN_DISTANCE, PanelLimits.MAX_DISTANCE),
            )
        }
    }

    /** [pkg]'s remembered size, null when it has no window size yet. */
    fun of(pkg: String): Size? = sizes[pkg]

    /** Remembers a window's size; true when it changed (so the caller saves). */
    fun note(pkg: String, widthDeg: Float, heightDeg: Float, distanceM: Float): Boolean {
        if (pkg.isEmpty()) return false
        val size = Size(
            widthDeg.coerceIn(PanelLimits.MIN_SIZE_DEG, PanelLimits.MAX_WIDTH_DEG),
            heightDeg.coerceIn(PanelLimits.MIN_SIZE_DEG, PanelLimits.MAX_HEIGHT_DEG),
            distanceM.coerceIn(PanelLimits.MIN_DISTANCE, PanelLimits.MAX_DISTANCE),
        )
        if (sizes[pkg] == size) return false
        sizes[pkg] = size
        return true
    }

    fun encode(): String = sizes.entries.joinToString("") { (pkg, s) ->
        String.format(Locale.ROOT, "%s|%.2f|%.2f|%.2f\n", pkg, s.widthDeg, s.heightDeg, s.distanceM)
    }
}
