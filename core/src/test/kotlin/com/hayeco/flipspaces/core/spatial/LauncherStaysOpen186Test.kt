package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.AppEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1.6.86 (issue #273: "pressing recenter makes the main menu disappear"): the home tray's Recentre and Steady only change
 * the view, so the launcher stays open after them; the buttons that open something still close it.
 */
class LauncherStaysOpen186Test {
    private val apps = (0 until 6).map { AppEntry("App $it", "com.example.app$it", "Main") }

    private fun opened(): XrLauncher = XrLauncher().apply {
        setApps(apps)
        buttons = LauncherButton.values().toList()
        open(0f, 5f, 0L)
        frame(600L)
    }

    private fun rayAt(l: XrLauncher, x: Float, y: Float) = Ray(Vec3.ZERO, l.placement.toWorld(x, y).normalized())

    private fun tapButton(l: XrLauncher, b: LauncherButton): List<XrLauncherAction> {
        val r = LauncherGrid.buttons(l.buttons.size)[l.buttons.indexOf(b)]
        l.down(rayAt(l, r.cx, r.cy), 0, 1000L)
        return l.input(LauncherInput.Release(false), 0, 1032L)
    }

    @Test
    fun recentreAndSteadyKeepTheLauncherOpen() {
        for (b in listOf(LauncherButton.RECENTRE, LauncherButton.STEADY)) {
            val l = opened()
            assertEquals(listOf(XrLauncherAction.Button(b)), tapButton(l, b))
            assertTrue("$b keeps it open", l.isOpen)
        }
    }

    @Test
    fun buttonsThatOpenSomethingStillCloseIt() {
        for (b in LauncherButton.values().filter { !it.keepsLauncherOpen }) {
            val l = opened()
            val out = tapButton(l, b)
            assertEquals(XrLauncherAction.Button(b), out.first())
            assertTrue("$b closes it", out.any { it is XrLauncherAction.Closed })
            assertFalse(l.isOpen)
        }
    }
}
