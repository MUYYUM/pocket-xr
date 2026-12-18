package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.6.84 (issue #273): a saved window whose launcher activity the app no longer has is started with the current one. */
class StaleActivity1684Test {
    private val yt = "com.google.android.youtube"

    // The neckband's own words, 11 Dec 2026, Android 13.
    private val error = "Starting: Intent { act=android.intent.action.MAIN cat=[android.intent.category.LAUNCHER] flg=0x10a00000 " +
        "cmp=com.google.android.youtube/.app.honeycomb.Shell\$HomeActivity }\nError type 3\n" +
        "Error: Activity class {com.google.android.youtube/com.google.android.youtube.app.honeycomb.Shell\$HomeActivity} does not exist."

    @Test
    fun theMissingActivityErrorIsRecognised() {
        assertTrue(StaleActivity.isMissing(error))
        assertFalse(StaleActivity.isMissing(null))
        assertFalse(StaleActivity.isMissing("Error: Permission Denial: starting Intent with launchDisplayId=9"))
    }

    @Test
    fun theCurrentLauncherActivityIsTriedInstead() {
        val now = "com.google.android.apps.youtube.app.WatchWhileActivity"
        assertEquals(now, StaleActivity.replacement(yt, error, "com.google.android.youtube.app.honeycomb.Shell\$HomeActivity", now))
    }

    @Test
    fun noRetryWithTheSameActivityOrNone() {
        val saved = "com.google.android.youtube.app.honeycomb.Shell\$HomeActivity"
        assertNull(StaleActivity.replacement(yt, error, saved, saved))
        assertNull(StaleActivity.replacement(yt, error, ".app.honeycomb.Shell\$HomeActivity", saved))
        assertNull(StaleActivity.replacement(yt, error, saved, null))
        assertNull(StaleActivity.replacement(yt, null, saved, "x.Y"))
    }
}
