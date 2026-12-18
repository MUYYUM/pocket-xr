package com.hayeco.flipspaces.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unreleased: when the Play build asks for Google Play's rating sheet ([ReviewAsk]). */
class ReviewAskTest {
    private val good = ReviewAsk.Session(openMs = ReviewAsk.GOOD_SESSION_MS, mostWindows = 1)
    private val settled = ReviewAsk.SETTLED_MS

    private fun ask(
        state: ReviewAsk.State = ReviewAsk.State(goodSessions = 1),
        session: ReviewAsk.Session = good,
        playBuild: Boolean = true,
        fromPlay: Boolean = true,
        installedAgoMs: Long = settled,
        crashPending: Boolean = false,
        coverScreen: Boolean = false,
    ) = ReviewAsk.shouldAsk(playBuild, fromPlay, state, session, installedAgoMs, crashPending, coverScreen)

    @Test
    fun aSettledPlayUserIsAskedAfterTheirFirstGoodSession() = assertTrue(ask())

    @Test
    fun onlyThePlayBuildFromPlay() {
        assertFalse(ask(playBuild = false))
        assertFalse("a Play-shaped copy sideloaded", ask(fromPlay = false))
    }

    @Test
    fun aShortOrEmptySessionIsNotAGoodMoment() {
        assertFalse(ask(session = good.copy(openMs = ReviewAsk.GOOD_SESSION_MS - 1)))
        assertFalse(ask(session = good.copy(mostWindows = 0)))
        assertEquals(10L * 60 * 1000, ReviewAsk.GOOD_SESSION_MS)
    }

    @Test
    fun notOnTheFirstDay() {
        val new = ReviewAsk.SETTLED_MS - 1
        assertFalse(ask(installedAgoMs = new, state = ReviewAsk.State(goodSessions = 1)))
        assertTrue("a second good session counts as settled", ask(installedAgoMs = new, state = ReviewAsk.State(goodSessions = 2)))
    }

    @Test
    fun neverAfterACrashOrOnTheCover() {
        assertFalse(ask(crashPending = true))
        assertFalse(ask(coverScreen = true))
    }

    @Test
    fun askedOnce() {
        val asked = ReviewAsk.askedFor(ReviewAsk.State(goodSessions = 5))
        assertFalse(ask(state = asked))
    }

    @Test
    fun playNotAnsweringIsTriedAgainAFewTimes() {
        var s = ReviewAsk.State(goodSessions = 3)
        repeat(ReviewAsk.MAX_TRIES - 1) { s = ReviewAsk.failed(s) }
        assertTrue(ask(state = s))
        assertFalse(ask(state = ReviewAsk.failed(s)))
    }

    @Test
    fun onlyGoodSessionsCount() {
        val s = ReviewAsk.closed(ReviewAsk.State(), good.copy(openMs = 1000))
        assertEquals(0, s.goodSessions)
        assertEquals(1, ReviewAsk.closed(s, good).goodSessions)
    }

    @Test
    fun theMenuRowSaysWhatItDoes() {
        assertEquals("Rate Pocket XR on Google Play", ReviewAsk.RATE_ROW)
        for (line in listOf(ReviewAsk.RATE_ROW, ReviewAsk.RATE_SUBTITLE)) {
            assertFalse(line, '—' in line)
            assertFalse(line, Regex("\\b(we|our|us)\\b", RegexOption.IGNORE_CASE).containsMatchIn(line))
        }
    }
}
