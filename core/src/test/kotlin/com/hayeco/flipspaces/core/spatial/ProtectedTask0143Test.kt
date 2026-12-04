package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1.6.43 (Mike's Aura, 1.6.42: Netflix "closed" 2 s after each start; dumpsys: Netflix's task #15766 held only
 * com.android.credentialmanager/.CredentialSelectorActivity, inside DeX's Desk root task): a task is the app's by who
 * started it too, not only by its top or base activity.
 */
class ProtectedTask0143Test {
    private val netflix = "com.netflix.mediaclient"

    @Test
    fun aTaskFilledByTheSignInPickerIsStillNetflix() {
        val line = LaunchDisplay.line(15766, "com.android.credentialmanager", netflix)
        val task = LaunchDisplay.parse(arrayOf(line)).single()
        assertEquals("com.android.credentialmanager", task.packageName)
        assertTrue(task.isOf(netflix))
        // 1.6.42 matched the activity's package only, and saw no Netflix.
        assertFalse(task.packageName == netflix)
    }

    @Test
    fun aDeskHoldingNetflixAmongOthersCountsAndOldLinesStillParse() {
        val desk = LaunchDisplay.parse(arrayOf(LaunchDisplay.line(15833, "com.android.credentialmanager", "com.sec.android.app.launcher,$netflix"))).single()
        assertTrue(desk.isOf(netflix))
        val old = LaunchDisplay.parse(arrayOf("40 com.google.android.gm")).single()
        assertEquals(null, old.owner)
        assertTrue(old.isOf("com.google.android.gm"))
        assertFalse(old.isOf(netflix))
    }
}
