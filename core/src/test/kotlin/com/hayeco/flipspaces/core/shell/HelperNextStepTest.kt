package com.hayeco.flipspaces.core.shell

import com.hayeco.flipspaces.core.shell.HelperNextStep.Button
import com.hayeco.flipspaces.core.shell.HelperNextStep.Hint
import com.hayeco.flipspaces.core.shell.HelperNextStep.Step
import com.hayeco.flipspaces.core.shell.HelperNextStep.Watch
import com.hayeco.flipspaces.core.shell.HelperTour.Facts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HelperNextStepTest {
    private fun facts(dev: Boolean?, wifi: Boolean?, status: HelperStatus) = Facts(dev, wifi, status)

    @Test fun aNewPhoneStartsWithDeveloperOptions() {
        val f = facts(dev = false, wifi = false, status = HelperStatus.NOT_PAIRED)
        assertEquals(Step.DEVELOPER_OPTIONS, HelperNextStep.next(f))
        assertEquals(Hint.TAP_BUILD_NUMBER, HelperNextStep.hint(Step.DEVELOPER_OPTIONS, f))
        assertEquals(Watch.DEVELOPER_OPTIONS, HelperNextStep.watch(Step.DEVELOPER_OPTIONS))
        assertEquals(Button.SET_UP, HelperNextStep.button(f))
        assertTrue(HelperNextStep.enabled(f))
        assertTrue(HelperNextStep.showSteps(f))
    }

    @Test fun developerOptionsOnAndNotPairedPairsNext() {
        val off = facts(dev = true, wifi = false, status = HelperStatus.NOT_PAIRED)
        assertEquals(Step.PAIR, HelperNextStep.next(off))
        assertEquals(Hint.TURN_ON_WIRELESS_THEN_PAIR, HelperNextStep.hint(Step.PAIR, off))
        val on = facts(dev = true, wifi = true, status = HelperStatus.NOT_PAIRED)
        assertEquals(Step.PAIR, HelperNextStep.next(on))
        assertEquals(Hint.PAIR_WITH_CODE, HelperNextStep.hint(Step.PAIR, on))
        // Pairing ends in the notification, not a setting.
        assertNull(HelperNextStep.watch(Step.PAIR))
    }

    @Test fun unreadableWirelessDebuggingStillSaysToTurnItOnBeforePairing() {
        val f = facts(dev = true, wifi = null, status = HelperStatus.NOT_PAIRED)
        assertEquals(Step.PAIR, HelperNextStep.next(f))
        assertEquals(Hint.TURN_ON_WIRELESS_THEN_PAIR, HelperNextStep.hint(Step.PAIR, f))
    }

    @Test fun unreadableDeveloperOptionsGoStraightToPairing() {
        // Phones that hide the setting still get the Wireless debugging page (it falls back to Developer options).
        assertEquals(Step.PAIR, HelperNextStep.next(facts(null, null, HelperStatus.NOT_PAIRED)))
    }

    @Test fun afterARestartWirelessDebuggingIsWatchedThenStarted() {
        val f = facts(dev = true, wifi = false, status = HelperStatus.STOPPED)
        assertEquals(Step.WIRELESS_DEBUGGING, HelperNextStep.next(f))
        assertEquals(Hint.TURN_ON_WIRELESS, HelperNextStep.hint(Step.WIRELESS_DEBUGGING, f))
        assertEquals(Watch.WIRELESS_DEBUGGING, HelperNextStep.watch(Step.WIRELESS_DEBUGGING))
        assertEquals(Button.START, HelperNextStep.button(f))
        // Once it turns on, the same decision says start.
        assertEquals(Step.START, HelperNextStep.next(f.copy(wirelessDebugging = true)))
    }

    @Test fun pairedWithWirelessDebuggingOnOrUnreadableStartsDirectly() {
        assertEquals(Step.START, HelperNextStep.next(facts(true, true, HelperStatus.STOPPED)))
        assertEquals(Step.START, HelperNextStep.next(facts(true, null, HelperStatus.STOPPED)))
        assertEquals(Step.START, HelperNextStep.next(facts(null, null, HelperStatus.STOPPED)))
        assertNull(HelperNextStep.watch(Step.START))
        assertEquals(Hint.NONE, HelperNextStep.hint(Step.START, facts(true, true, HelperStatus.STOPPED)))
    }

    @Test fun developerOptionsTurnedOffComeFirstEvenWhenPaired() {
        assertEquals(Step.DEVELOPER_OPTIONS, HelperNextStep.next(facts(false, false, HelperStatus.STOPPED)))
    }

    @Test fun startingWaitsWithTheButtonGreyed() {
        val f = facts(true, true, HelperStatus.STARTING)
        assertEquals(Step.STARTING, HelperNextStep.next(f))
        assertEquals(Button.START, HelperNextStep.button(f))
        assertFalse(HelperNextStep.enabled(f))
        assertNull(HelperNextStep.watch(Step.STARTING))
    }

    @Test fun runningIsReadyWithNoButtonAndNoSteps() {
        // Wireless debugging may be off again by now; the helper still runs.
        val f = facts(dev = true, wifi = false, status = HelperStatus.RUNNING)
        assertEquals(Step.READY, HelperNextStep.next(f))
        assertNull(HelperNextStep.button(f))
        assertFalse(HelperNextStep.enabled(f))
        assertFalse(HelperNextStep.showSteps(f))
        assertEquals(Hint.NONE, HelperNextStep.hint(Step.READY, f))
    }

    @Test fun developerOptionsAlreadyOnSaysPairWithCode() {
        // Mutton_Chap, Pixel 10 Fold: Developer options were on before Pocket XR, so pairing is the first thing to do.
        val f = facts(dev = true, wifi = false, status = HelperStatus.NOT_PAIRED)
        assertEquals(Button.PAIR, HelperNextStep.button(f))
        assertFalse(HelperNextStep.canPairAgain(f))
    }

    @Test fun blockedNotificationsComeBeforePairing() {
        // The code is typed into a notification: with them blocked, Wireless debugging would open and nothing would ask.
        val f = Facts(true, true, HelperStatus.NOT_PAIRED, notificationsBlocked = true)
        assertEquals(Step.NOTIFICATIONS, HelperNextStep.next(f))
        assertEquals(Hint.ALLOW_NOTIFICATIONS, HelperNextStep.hint(Step.NOTIFICATIONS, f))
        assertEquals(Button.ALLOW_NOTIFICATIONS, HelperNextStep.button(f))
        assertNull(HelperNextStep.watch(Step.NOTIFICATIONS))
        // Allowed again: pairing next.
        assertEquals(Step.PAIR, HelperNextStep.next(f.copy(notificationsBlocked = false)))
    }

    @Test fun developerOptionsStillComeFirstWithNotificationsBlocked() {
        val f = Facts(false, false, HelperStatus.NOT_PAIRED, notificationsBlocked = true)
        assertEquals(Step.DEVELOPER_OPTIONS, HelperNextStep.next(f))
        assertEquals(Button.SET_UP, HelperNextStep.button(f))
    }

    @Test fun blockedNotificationsDoNotStopAPairedPhone() {
        val f = Facts(true, true, HelperStatus.STOPPED, notificationsBlocked = true)
        assertEquals(Step.START, HelperNextStep.next(f))
        assertEquals(Button.START, HelperNextStep.button(f))
        assertTrue(HelperNextStep.canPairAgain(f))
    }

    @Test fun developerOptionsCountAsOnWhenDebuggingIsOn() {
        // 1.6.92 tester: the setting read 0 although Developer options showed as on, so setup stopped at that step.
        assertEquals(true, HelperNextStep.developerOptions(flag = false, usbDebugging = true, wirelessDebugging = null))
        assertEquals(true, HelperNextStep.developerOptions(flag = null, usbDebugging = null, wirelessDebugging = true))
        assertEquals(true, HelperNextStep.developerOptions(flag = true, usbDebugging = false, wirelessDebugging = false))
    }

    @Test fun developerOptionsOffStaysOffUntilTheStepWasShown() {
        assertEquals(false, HelperNextStep.developerOptions(flag = false, usbDebugging = false, wirelessDebugging = false))
        // After Settings was opened once, a flag that still reads 0 no longer holds setup at this step.
        assertNull(HelperNextStep.developerOptions(flag = false, usbDebugging = false, wirelessDebugging = false, shownOnce = true))
        assertNull(HelperNextStep.developerOptions(flag = null, usbDebugging = null, wirelessDebugging = null))
    }
}
