package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.6.17: the notification cards in the Space ([NoticeCards]). */
class NoticeCards1617Test {
    private fun row(key: String, posted: Long, title: String = "Ann", text: String = "Hi") =
        NoteRow(key, "Messages", "com.example.messages", title, text, posted, clearable = true)

    @Test
    fun onlyNotificationsPostedAfterTheSpaceOpenedAreShown() {
        val cards = NoticeCards()
        assertEquals(1, cards.feed(listOf(row("old", 500), row("new", 1_500)), sinceMs = 1_000, nowMs = 10_000))
        assertEquals(listOf("new"), cards.visible(10_000).map { it.key })
    }

    @Test
    fun theSameNotificationIsNotShownTwice() {
        val cards = NoticeCards()
        cards.feed(listOf(row("a", 1_500)), sinceMs = 1_000, nowMs = 10_000)
        assertEquals(0, cards.feed(listOf(row("a", 1_500)), sinceMs = 1_000, nowMs = 11_000))
        assertEquals(1, cards.visible(11_000).size)
    }

    @Test
    fun atMostThreeCardsStayUpNewestFirst() {
        val cards = NoticeCards()
        cards.feed((1..5).map { row("k$it", 1_000L + it) }, sinceMs = 1_000, nowMs = 10_000)
        val keys = cards.visible(10_000).map { it.key }
        assertEquals(listOf("k5", "k4", "k3"), keys)
    }

    @Test
    fun aCardGoesAfterSixSecondsWithFades() {
        val cards = NoticeCards()
        cards.feed(listOf(row("a", 1_500)), sinceMs = 1_000, nowMs = 10_000)
        val item = cards.visible(10_000).single()
        assertEquals(0f, cards.alpha(item, 10_000), 0.001f)
        assertEquals(1f, cards.alpha(item, 11_000), 0.001f)
        assertTrue(cards.alpha(item, 15_800) < 1f)
        assertTrue(cards.visible(16_001).isEmpty())
    }

    @Test
    fun aNotificationWithNoTextAtAllIsLeftOut() {
        val cards = NoticeCards()
        assertEquals(0, cards.feed(listOf(row("a", 1_500, title = "", text = "")), sinceMs = 1_000, nowMs = 10_000))
    }

    @Test
    fun clearingLeavesNothingAndForgetsWhatWasShown() {
        val cards = NoticeCards()
        cards.feed(listOf(row("a", 1_500)), sinceMs = 1_000, nowMs = 10_000)
        cards.clear()
        assertTrue(cards.visible(10_000).isEmpty())
        assertEquals(1, cards.feed(listOf(row("a", 1_500)), sinceMs = 1_000, nowMs = 20_000))
        assertFalse(cards.visible(20_000).isEmpty())
    }
}
