package com.hayeco.flipspaces.core.spatial

/**
 * 1.6.84 (a tester on a VITURE neckband, issue #273): a window saved with YouTube's old launcher activity
 * (".app.honeycomb.Shell$HomeActivity") came back empty on every Space start, as `am start` answered "Error: Activity
 * class {...} does not exist." An app update can rename its launcher activity, so a saved window's name goes stale.
 * Such a start is tried once more with the activity Android names for the package now.
 */
object StaleActivity {
    /** Whether [launchError] is `am start`'s answer for an activity the package no longer has. */
    fun isMissing(launchError: String?): Boolean {
        val e = launchError ?: return false
        return "Activity class" in e && "does not exist" in e
    }

    /** [name] in full: a name starting with "." is short for one in [packageName]. */
    fun expand(packageName: String, name: String): String = if (name.startsWith(".")) packageName + name else name

    /**
     * The activity to try instead of [saved] after [launchError], or null when there is none: the error must be a missing
     * activity, and [current] (the package's launcher activity now, null when it has none) must name a different one.
     */
    fun replacement(packageName: String, launchError: String?, saved: String, current: String?): String? {
        if (!isMissing(launchError) || current.isNullOrBlank()) return null
        return current.takeIf { expand(packageName, it) != expand(packageName, saved) }
    }
}
