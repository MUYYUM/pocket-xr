package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.spatial.LaunchDisplay.Move
import com.hayeco.flipspaces.core.spatial.LaunchDisplay.PhoneTask
import com.hayeco.flipspaces.core.spatial.LaunchDisplay.WindowApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1.6.59 (John Davis: after Send in Outlook in the glasses, Outlook took the phone's screen and Pocket XR lost it): an
 * app's task that comes back to the phone after a new press in its window goes back to the window again.
 */
class LaunchDisplay1659Test {
    private val outlook = "com.microsoft.office.outlook"
    private val home = PhoneTask(1, "com.sec.android.app.launcher")
    private val trackpad = PhoneTask(2, "com.hayeco.flipspaces")
    private val own = "com.hayeco.flipspaces"

    @Test
    fun outlookSentBackAfterSendGoesToItsWindowAgain() {
        val watch = StrayTaskWatch(own)
        assertTrue(watch.check(listOf(home, trackpad), listOf(WindowApp(9, outlook, null)), 1_000).isEmpty())
        // Compose tapped at 1 000: Outlook's task lands on the phone and is moved to the window.
        val compose = listOf(WindowApp(9, outlook, 1_000))
        assertEquals(listOf(Move(40, outlook, 9)), watch.check(listOf(PhoneTask(40, outlook), home, trackpad), compose, 1_300))
        // The move took: the phone is back to the home screen and the trackpad.
        assertTrue(watch.check(listOf(home, trackpad), compose, 1_700).isEmpty())
        // Send tapped in the window at 30 000: Outlook brings the same task back to the phone.
        val send = listOf(WindowApp(9, outlook, 30_000))
        val again = watch.check(listOf(PhoneTask(40, outlook), home, trackpad), send, 30_400)
        assertEquals(listOf(Move(40, outlook, 9, again = true)), again)
        assertTrue(LaunchDisplay.moveLine(again.single(), null).contains("back to the phone's screen after a new press"))
    }

    @Test
    fun withNoNewPressPocketXrDoesNotFightAndroid() {
        val watch = StrayTaskWatch(own)
        watch.check(listOf(home), listOf(WindowApp(9, outlook, null)), 500)
        val pressed = listOf(WindowApp(9, outlook, 1_000))
        assertEquals(1, watch.check(listOf(PhoneTask(40, outlook), home), pressed, 1_300).size)
        // Android sends it straight back, with no press since the move: left on the phone, read after read.
        assertTrue(watch.check(listOf(PhoneTask(40, outlook), home), pressed, 1_700).isEmpty())
        assertTrue(watch.check(listOf(PhoneTask(40, outlook), home), pressed, 2_100).isEmpty())
        // One move per press: a new press moves it once more, and only once.
        val later = listOf(WindowApp(9, outlook, 5_000))
        assertEquals(1, watch.check(listOf(PhoneTask(40, outlook), home), later, 5_200).size)
        assertTrue(watch.check(listOf(PhoneTask(40, outlook), home), later, 5_600).isEmpty())
    }

    @Test
    fun aPhoneTaskThatWentToAWindowIsThatWindowsWhenItComesBack() {
        val watch = StrayTaskWatch(own)
        // Outlook was open on the phone when the watch began: the user's.
        watch.check(listOf(PhoneTask(30, outlook), home), listOf(WindowApp(9, outlook, null)), 500)
        assertTrue(watch.check(listOf(PhoneTask(30, outlook), home), listOf(WindowApp(9, outlook, 1_000)), 1_200).isEmpty())
        // Opened in a window, its task left the phone for the window's display.
        assertTrue(watch.check(listOf(home), listOf(WindowApp(9, outlook, 2_000)), 2_200).isEmpty())
        // After Send in the window, Outlook brings that task back to the phone: it goes to the window.
        assertEquals(listOf(Move(30, outlook, 9)), watch.check(listOf(PhoneTask(30, outlook), home), listOf(WindowApp(9, outlook, 9_000)), 9_300))
    }

    @Test
    fun theUsersOwnPhoneTasksStillStay() {
        val watch = StrayTaskWatch(own)
        watch.check(listOf(PhoneTask(30, outlook), home), listOf(WindowApp(9, outlook, null)), 500)
        // Never off the phone, so still the user's, whatever is pressed in the window.
        for (t in listOf(1_200L, 1_600L, 2_000L)) {
            assertTrue(watch.check(listOf(PhoneTask(30, outlook), home), listOf(WindowApp(9, outlook, 1_000)), t).isEmpty())
        }
        // A moved task is never taken for the user's, though it is still listed on the phone right after the move.
        val pressed = listOf(WindowApp(9, outlook, 3_000))
        assertEquals(1, watch.check(listOf(PhoneTask(41, outlook), PhoneTask(30, outlook), home), pressed, 3_200).size)
        assertTrue(watch.check(listOf(PhoneTask(41, outlook), PhoneTask(30, outlook), home), pressed, 3_600).isEmpty())
        assertEquals(listOf(Move(41, outlook, 9, again = true)), watch.check(listOf(PhoneTask(41, outlook), PhoneTask(30, outlook), home), listOf(WindowApp(9, outlook, 4_000)), 4_100))
        assertTrue(LaunchDisplay.plan(listOf(PhoneTask(41, outlook)), listOf(WindowApp(9, outlook, 4_000)), emptySet(), mapOf(41 to 4_000L), 4_100).isEmpty())
    }
}
