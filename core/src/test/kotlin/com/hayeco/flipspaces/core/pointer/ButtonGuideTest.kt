package com.hayeco.flipspaces.core.pointer

import com.hayeco.flipspaces.core.pointer.ButtonGuide.Box
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.6.38 (Mike, 28 Nov 2026): the trackpad's button guide, once with the Space up, its labels clear of every button. */
class ButtonGuideTest {
    @Test
    fun showsByItselfOnceOnTheOpenPhoneWithTheSpaceUp() {
        assertTrue(ButtonGuide.showsByItself(seen = false, cover = false, spaceUp = true, busy = false))
        assertFalse(ButtonGuide.showsByItself(seen = true, cover = false, spaceUp = true, busy = false))
        assertFalse(ButtonGuide.showsByItself(seen = false, cover = true, spaceUp = true, busy = false))
        assertFalse(ButtonGuide.showsByItself(seen = false, cover = false, spaceUp = false, busy = false))
        assertFalse(ButtonGuide.showsByItself(seen = false, cover = false, spaceUp = true, busy = true))
    }

    /** The Flip 7's landscape row, in dp: Back and Home in the corners, Lock, Keyboard, Curve, Recentre in the middle. */
    private val landscape = listOf(
        Box(26f, 315f, 96f, 369f),
        Box(259f, 315f, 329f, 369f),
        Box(337f, 315f, 407f, 369f),
        Box(415f, 315f, 485f, 369f),
        Box(493f, 315f, 563f, 369f),
        Box(804f, 315f, 874f, 369f),
    )

    /** Portrait: Keyboard at the top right, Curve and Lock at the end of the window keys' row, the bar's Back, Recentre and Home. */
    private val portrait = listOf(
        Box(322f, 45f, 378f, 101f),
        Box(252f, 730f, 302f, 790f),
        Box(310f, 730f, 360f, 790f),
        Box(20f, 800f, 134f, 880f),
        Box(135f, 800f, 250f, 880f),
        Box(251f, 800f, 365f, 880f),
    )

    /** A label's height at a width: fewer lines when wider (a 40 character label, 6.5 dp a character, 16 dp a line). */
    private val heightFor: (Int, Float) -> Float = { _, w -> 16f + 16f * kotlin.math.ceil(40f * 6.5f / (w - 16f)) }

    private fun place(buttons: List<Box>, width: Float, height: Float) = ButtonGuide.place(
        buttons, buttons.map { ButtonGuide.labelWidth(it.width, 96f, 140f, 8f) }, 64f, heightFor,
        width, height, minTop = 40f, gap = 10f, margin = 8f,
    )

    private fun check(buttons: List<Box>, width: Float, height: Float): List<ButtonGuide.Placed> {
        val placed = place(buttons, width, height)
        val labels = placed.map { it.label }
        for ((i, p) in placed.withIndex()) {
            val l = p.label
            assertTrue("label $i on screen: $l", l.left >= 8f && l.right <= width - 8f && l.top >= 40f && l.bottom <= height)
            for (b in buttons) assertFalse("label $i covers a button: $l over $b", l.overlaps(b))
            for ((j, o) in labels.withIndex()) if (j != i) assertFalse("labels $i and $j overlap", l.overlaps(o))
            // The line runs within both the label and its button, and crosses no other button or label.
            val b = buttons[i]
            assertTrue("line $i in its button", p.lineX >= b.left && p.lineX <= b.right)
            assertTrue("line $i in its label", p.lineX >= l.left && p.lineX <= l.right)
            val line = if (p.above) Box(p.lineX - 1f, l.bottom, p.lineX + 1f, b.top) else Box(p.lineX - 1f, b.bottom, p.lineX + 1f, l.top)
            for ((j, o) in buttons.withIndex()) if (j != i) assertFalse("line $i crosses button $j", line.overlaps(o))
            for ((j, o) in labels.withIndex()) if (j != i) assertFalse("line $i crosses label $j", line.overlaps(o))
        }
        return placed
    }

    @Test
    fun landscapeLabelsClearOfTheButtonsAndEachOther() {
        check(landscape, 900f, 400f)
    }

    @Test
    fun portraitLabelsClearOfTheButtonsAndEachOther() {
        check(portrait, 385f, 900f)
    }

    @Test
    fun aButtonAtTheTopGetsItsLabelUnderIt() {
        val placed = place(portrait, 385f, 900f)
        assertFalse(placed[0].above)
        assertEquals(111f, placed[0].label.top, 0.01f)
        assertTrue(placed[3].above)
    }

    @Test
    fun homeUnderTheRowRunsItsLineBetweenCurveAndLock() {
        val home = check(portrait, 385f, 900f)[5]
        assertTrue(home.lineX > 302f && home.lineX < 310f)
    }
}
