package com.hayeco.flipspaces.core.shell

import com.hayeco.flipspaces.core.shell.HelperTour.Facts
import com.hayeco.flipspaces.core.shell.HelperTour.Mark
import com.hayeco.flipspaces.core.shell.HelperTour.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HelperTourTest {
    private fun facts(dev: Boolean?, wifi: Boolean?, status: HelperStatus) = Facts(dev, wifi, status)

    @Test fun aNewPhoneStartsAtDeveloperOptions() {
        val f = facts(dev = false, wifi = false, status = HelperStatus.NOT_PAIRED)
        assertEquals(Step.DEVELOPER_OPTIONS, HelperTour.current(f))
        Step.entries.forEach { assertFalse(HelperTour.done(it, f)) }
        assertFalse(HelperTour.ready(f))
        assertFalse(HelperTour.canStart(f))
    }

    @Test fun stepsTickInOrder() {
        assertEquals(Step.WIRELESS_DEBUGGING, HelperTour.current(facts(true, false, HelperStatus.NOT_PAIRED)))
        assertEquals(Step.PAIR, HelperTour.current(facts(true, true, HelperStatus.NOT_PAIRED)))
        val paired = facts(true, true, HelperStatus.STOPPED)
        assertEquals(Step.START, HelperTour.current(paired))
        assertTrue(HelperTour.done(Step.PAIR, paired))
        assertFalse(HelperTour.done(Step.START, paired))
        assertTrue(HelperTour.canStart(paired))
    }

    @Test fun startingIsStillTheStartStepButNotOfferedTwice() {
        val f = facts(true, true, HelperStatus.STARTING)
        assertEquals(Step.START, HelperTour.current(f))
        assertFalse(HelperTour.canStart(f))
        assertFalse(HelperTour.ready(f))
    }

    @Test fun runningTicksEverything() {
        // Wireless debugging may be off again by now: the helper still runs, so nothing is left to do.
        val f = facts(dev = true, wifi = false, status = HelperStatus.RUNNING)
        Step.entries.forEach { assertTrue(HelperTour.done(it, f)) }
        assertNull(HelperTour.current(f))
        assertTrue(HelperTour.ready(f))
    }

    @Test fun afterARestartWirelessDebuggingIsAskedForAgain() {
        val f = facts(dev = true, wifi = false, status = HelperStatus.STOPPED)
        assertEquals(Step.WIRELESS_DEBUGGING, HelperTour.current(f))
        assertTrue(HelperTour.done(Step.PAIR, f))
    }

    @Test fun unreadableWirelessDebuggingIsNeverTicked() {
        val f = facts(dev = true, wifi = null, status = HelperStatus.NOT_PAIRED)
        assertEquals(Mark.UNKNOWN, HelperTour.mark(Step.WIRELESS_DEBUGGING, f))
        assertFalse(HelperTour.done(Step.WIRELESS_DEBUGGING, f))
        // Nothing after it is done, so it is the step to do.
        assertEquals(Step.WIRELESS_DEBUGGING, HelperTour.current(f))
    }

    @Test fun anUnknownStepIsPassedOverOnceALaterOneIsDone() {
        val f = facts(dev = true, wifi = null, status = HelperStatus.STOPPED)
        assertEquals(Step.START, HelperTour.current(f))
        assertFalse(HelperTour.done(Step.WIRELESS_DEBUGGING, f))
    }

    @Test fun pairingImpliesDeveloperOptionsOnlyWhenUnreadable() {
        assertEquals(Mark.DONE, HelperTour.mark(Step.DEVELOPER_OPTIONS, facts(null, null, HelperStatus.STOPPED)))
        assertEquals(Mark.UNKNOWN, HelperTour.mark(Step.DEVELOPER_OPTIONS, facts(null, null, HelperStatus.NOT_PAIRED)))
        // Read as off: off, paired or not, and it comes first again.
        val off = facts(dev = false, wifi = null, status = HelperStatus.STOPPED)
        assertEquals(Mark.TO_DO, HelperTour.mark(Step.DEVELOPER_OPTIONS, off))
        assertEquals(Step.DEVELOPER_OPTIONS, HelperTour.current(off))
    }

    @Test fun nothingReadableStillLightsTheFirstStep() {
        assertEquals(Step.DEVELOPER_OPTIONS, HelperTour.current(facts(null, null, HelperStatus.NOT_PAIRED)))
    }
}
