package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.spatial.LaunchDisplay.Move
import com.hayeco.flipspaces.core.spatial.LaunchDisplay.PhoneTask
import com.hayeco.flipspaces.core.spatial.LaunchDisplay.WindowApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1.6.62 (John Davis, Galaxy S20 FE on Android 11: joining a Teams meeting from Teams in a window opened it on the
 * phone): a call screen that comes late, or with Android's permission screen on top, still goes back to the window.
 */
class LaunchDisplay1662Test {
    private val teams = "com.microsoft.teams"
    private val permissions = "com.google.android.permissioncontroller"
    private val home = PhoneTask(1, "com.sec.android.app.launcher")
    private val trackpad = PhoneTask(2, "com.hayeco.flipspaces")
    private val own = "com.hayeco.flipspaces"

    private fun started(watch: StrayTaskWatch) =
        assertTrue(watch.check(listOf(home, trackpad), listOf(WindowApp(9, teams, null)), 500).isEmpty())

    @Test
    fun aCallScreenThatComesSecondsAfterJoinNowGoesToTheWindow() {
        val watch = StrayTaskWatch(own)
        started(watch)
        // Join now pressed at 1 000; Teams connects, and its call screen lands on the phone 12 s later.
        val joined = listOf(WindowApp(9, teams, 1_000))
        assertTrue(watch.check(listOf(home, trackpad), joined, 6_000).isEmpty())
        assertEquals(listOf(Move(60, teams, 9)), watch.check(listOf(PhoneTask(60, teams), home, trackpad), joined, 13_000))
        assertTrue(LaunchDisplay.watching(joined, 13_000))
    }

    @Test
    fun aCallScreenUnderAndroidsPermissionScreenIsStillTeams() {
        val watch = StrayTaskWatch(own)
        started(watch)
        // Android 11's "Only this time": the meeting's task opens with the microphone question on top.
        val call = PhoneTask(61, permissions, owner = teams)
        assertEquals(listOf(Move(61, teams, 9)), watch.check(listOf(call, home, trackpad), listOf(WindowApp(9, teams, 1_000)), 1_800))
    }

    @Test
    fun androidElevensTaskNamesGiveTheOwner() {
        // The service writes a StackInfo's task names as the owner; parse reads it back.
        val t = LaunchDisplay.parse(arrayOf(LaunchDisplay.line(61, permissions, teams))).single()
        assertTrue(t.isOf(teams))
    }

    @Test
    fun anotherAppsTaskAndTheUsersOwnStayOnThePhone() {
        val watch = StrayTaskWatch(own)
        // Teams was open on the phone before the watch: the user's, left alone.
        watch.check(listOf(PhoneTask(30, teams), home), listOf(WindowApp(9, teams, null)), 500)
        val pressed = listOf(WindowApp(9, teams, 1_000))
        // A permission screen started by another app is not Teams'.
        assertTrue(watch.check(listOf(PhoneTask(30, teams), PhoneTask(62, permissions, owner = "com.whatsapp"), home), pressed, 1_500).isEmpty())
        // After the 20 s a new Teams task is the user's.
        assertTrue(watch.check(listOf(PhoneTask(63, teams), home), pressed, 1_000 + LaunchDisplay.WINDOW_MS + 1).isEmpty())
    }
}
