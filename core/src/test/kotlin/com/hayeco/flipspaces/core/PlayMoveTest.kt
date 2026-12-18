package com.hayeco.flipspaces.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unreleased: the Menu's "Pocket XR is on Google Play" card for copies from GitHub ([PlayMove]). */
class PlayMoveTest {
    private val now = 1_800_000_000_000L
    private val fresh = PlayMove.State()

    @Test
    fun aGitHubCopySeesIt() = assertTrue(PlayMove.shows(playBuild = false, fresh, now))

    @Test
    fun thePlayBuildNeverSeesIt() = assertFalse(PlayMove.shows(playBuild = true, fresh, now))

    @Test
    fun openingPlayEndsIt() {
        val done = PlayMove.opened(fresh)
        assertFalse(PlayMove.shows(false, done, now))
        assertFalse(PlayMove.shows(false, done, now + 10 * PlayMove.SNOOZE_MS))
    }

    @Test
    fun notNowHidesItForSevenDays() {
        val later = PlayMove.notNow(fresh, now)
        assertFalse(PlayMove.shows(false, later, now))
        assertFalse(PlayMove.shows(false, later, now + PlayMove.SNOOZE_MS - 1))
        assertTrue(PlayMove.shows(false, later, now + PlayMove.SNOOZE_MS))
        assertEquals(7L * 24 * 60 * 60 * 1000, PlayMove.SNOOZE_MS)
    }

    @Test
    fun dontShowAgainHidesItForGood() = assertFalse(PlayMove.shows(false, PlayMove.hide(fresh), now + 100 * PlayMove.SNOOZE_MS))

    @Test
    fun theLinkIsPocketXrsPlayPage() {
        assertEquals("https://play.google.com/store/apps/details?id=com.hayeco.flipspaces", PlayMove.PLAY_URL)
        for (line in listOf(PlayMove.TITLE, PlayMove.BODY, PlayMove.OPEN_PLAY, PlayMove.NOT_NOW, PlayMove.HIDE)) {
            assertFalse(line, '—' in line)
            assertFalse(line, Regex("\\b(we|our|us)\\b", RegexOption.IGNORE_CASE).containsMatchIn(line))
        }
    }
}
