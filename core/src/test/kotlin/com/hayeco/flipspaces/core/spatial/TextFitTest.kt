package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.6.80: [TextFit] with a font whose every character is half its size wide. */
class TextFitTest {
    private val measure: (String, Float) -> Float = { s, size -> s.length * size * 0.5f }

    @Test
    fun aLabelThatFitsKeepsItsSize() {
        val f = TextFit.fit("Snap windows", 25f, 400f, measure)
        assertEquals("Snap windows", f.text)
        assertEquals(25f, f.size, 0f)
        assertFalse(f.cut)
    }

    @Test
    fun aLabelALittleTooWideIsDrawnSmallerAndWhole() {
        // 20 characters at 25 = 250 wide, in 220.
        val f = TextFit.fit("a".repeat(20), 25f, 220f, measure)
        assertEquals("a".repeat(20), f.text)
        assertTrue("size ${f.size}", f.size < 25f && f.size >= 25f * TextFit.MIN_SCALE)
        assertTrue(measure(f.text, f.size) <= 220f)
    }

    @Test
    fun aLabelFarTooWideStopsShrinkingAndIsCut() {
        val f = TextFit.fit("a".repeat(40), 25f, 220f, measure)
        assertEquals(25f * TextFit.MIN_SCALE, f.size, 0.001f)
        assertTrue(f.cut)
        assertTrue("${measure(f.text, f.size)}", measure(f.text, f.size) <= 220f)
    }

    @Test
    fun noSpaceDrawsNothing() {
        assertEquals("", TextFit.fit("Recenter view", 25f, 0f, measure).text)
        assertEquals(TextFit.ELLIPSIS, TextFit.ellipsize("Recenter view", 10f, 7f, measure))
    }

    @Test
    fun theCutDropsTrailingSpaces() {
        assertEquals("ab…", TextFit.ellipsize("ab cd", 10f, 16f, measure))
    }
}
