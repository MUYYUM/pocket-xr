package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unreleased (a Galaxy S23 Ultra tester with VITURE Pro glasses and a mouse: Back in an app opened full screen did not
 * bring the Space back, and only Show on XR glasses did). Android 12 and later move a task to the back at a Back past
 * its first screen, so the app's task stays on the glasses, hidden.
 */
class ProtectedBehindTest {
    private val yt = "com.google.android.youtube"
    private val space = "com.hayeco.flipspaces"

    private fun parse(vararg lines: String) = LaunchDisplay.parse(arrayOf(*lines))

    @Test
    fun visibilityRoundTripsAndOldLinesSayNothing() {
        val shown = parse(LaunchDisplay.line(70, yt, yt, listOf(70), visible = true)).single()
        assertEquals(true, shown.visible)
        assertEquals(listOf(70), shown.leafIds)
        assertEquals(yt, shown.owner)
        val hidden = parse(LaunchDisplay.line(70, yt, visible = false)).single()
        assertEquals(false, hidden.visible)
        assertNull(hidden.owner)
        assertTrue(hidden.children.isEmpty())
        assertNull(parse(LaunchDisplay.line(70, yt, yt, listOf(70))).single().visible)
        assertNull(parse("40 com.google.android.gm").single().visible)
    }

    @Test
    fun backPastTheFirstScreenLeavesTheTaskHidden() {
        val front = parse(LaunchDisplay.line(70, yt, yt, listOf(70), true), LaunchDisplay.line(12, space, space, listOf(12), false))
        assertTrue(ProtectedTasks.shown(front, yt, emptySet()))
        assertFalse(ProtectedTasks.behind(front, yt, emptySet()))
        // Back at YouTube's home: its task goes to the back, still there; the Space or DeX's desktop shows.
        val back = parse(LaunchDisplay.line(12, space, space, listOf(12), true), LaunchDisplay.line(70, yt, yt, listOf(70), false))
        assertTrue(ProtectedTasks.open(back, yt, emptySet()))
        assertTrue(ProtectedTasks.behind(back, yt, emptySet()))
        assertFalse(ProtectedTasks.shown(back, yt, emptySet()))
    }

    @Test
    fun nothingIsJudgedWithoutVisibilityOrInsideDeXsDesk() {
        // An older panel service gives no visibility: as before.
        val old = parse(LaunchDisplay.line(70, yt, yt, listOf(70)))
        assertFalse(ProtectedTasks.behind(old, yt, emptySet()))
        assertFalse(ProtectedTasks.shown(old, yt, emptySet()))
        // In DeX's Desk the root's visibility is the Desk's, not the app's.
        val desk = parse(LaunchDisplay.line(15908, "-", yt, listOf(15766), false))
        assertFalse(ProtectedTasks.behind(desk, yt, setOf(15766)))
        assertFalse(ProtectedTasks.shown(parse(LaunchDisplay.line(15908, "-", yt, listOf(15766), true)), yt, setOf(15766)))
        // Gone altogether is open's to say, not behind's.
        assertFalse(ProtectedTasks.behind(parse(LaunchDisplay.line(12, space, visible = true)), yt, emptySet()))
    }

    @Test
    fun oneShownTaskOfTheAppKeepsItInFront() {
        // The app's sign-in task hidden behind its own shown one.
        val two = parse(LaunchDisplay.line(70, yt, yt, listOf(70), false), LaunchDisplay.line(71, yt, yt, listOf(71), true))
        assertFalse(ProtectedTasks.behind(two, yt, emptySet()))
        // A remembered task renamed after another app's screen in it counts as the app's.
        val renamed = parse(LaunchDisplay.line(70, "com.android.credentialmanager", visible = false))
        assertTrue(ProtectedTasks.behind(renamed, yt, setOf(70)))
    }
}
