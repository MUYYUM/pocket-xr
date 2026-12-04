package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1.6.45 (Mike's Aura, 1.6.44, dumpsys: Desk #15908 holding Netflix's task #15766, whose only activity was
 * com.android.credentialmanager/.CredentialSelectorActivity).
 */
class ProtectedTasks0145Test {
    private val netflix = "com.netflix.mediaclient"
    private val picker = "com.android.credentialmanager"

    private fun parse(vararg lines: String) = LaunchDisplay.parse(arrayOf(*lines))

    @Test
    fun theDeskIsNeverTheAppsTaskItsChildIs() {
        // Just after the start: Netflix's screen on top of the Desk.
        val start = parse(LaunchDisplay.line(15908, netflix, null, listOf(15766)), LaunchDisplay.line(15911, "com.hayeco.flipspaces"))
        assertEquals(setOf(15766), ProtectedTasks.seen(start, netflix))
        // Then only the sign-in picker is left in it, under the picker's name: still Netflix's, by the remembered task.
        val later = parse(LaunchDisplay.line(15908, picker, picker, listOf(15766)), LaunchDisplay.line(15911, "com.hayeco.flipspaces"))
        assertFalse(later.any { it.isOf(netflix) })
        assertTrue(ProtectedTasks.open(later, netflix, setOf(15766)))
        assertEquals(setOf(15766), ProtectedTasks.stillThere(later, setOf(15766)))
        // Closed: the Desk stays, empty of it.
        val closed = parse(LaunchDisplay.line(15908, "com.sec.android.app.launcher", null, listOf(15999)))
        assertFalse(ProtectedTasks.open(closed, netflix, setOf(15766)))
    }

    @Test
    fun aPlainTaskIsItsOwnLeafAndOldLinesStillParse() {
        val plain = parse(LaunchDisplay.line(15869, netflix, netflix, listOf(15869))).single()
        assertEquals(listOf(15869), plain.leafIds)
        val old = parse("40 com.google.android.gm").single()
        assertEquals(listOf(40), old.leafIds)
        val owned = parse("41 $picker $netflix").single()
        assertTrue(owned.isOf(netflix))
        assertEquals(listOf(41), owned.leafIds)
    }
}
