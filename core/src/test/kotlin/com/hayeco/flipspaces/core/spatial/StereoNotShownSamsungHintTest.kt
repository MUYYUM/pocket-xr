package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Josh, 5 Dec 2026: Good Lock's MultiStar lifted One UI's 1920x1080 cap on his S23+, so Samsung phones get the hint. */
class StereoNotShownSamsungHintTest {
    @Test
    fun samsungPhonesGetTheMultiStarHint() {
        val text = StereoNotShown.notShownText(samsung = true)
        assertTrue(text, text.startsWith(StereoNotShown.NOT_SHOWN + ". "))
        assertTrue(text, text.endsWith("High resolutions for external display in Good Lock's MultiStar can fix this"))
        val steady = StereoNotShown.steadyNotShownText(samsung = true)
        assertTrue(steady, steady.startsWith(StereoNotShown.STEADY_NOT_SHOWN + ". "))
        assertTrue(steady, steady.contains("MultiStar"))
    }

    @Test
    fun otherPhonesKeepTheNoticeAsItWas() {
        assertEquals(StereoNotShown.NOT_SHOWN, StereoNotShown.notShownText(samsung = false))
        assertEquals(StereoNotShown.STEADY_NOT_SHOWN, StereoNotShown.steadyNotShownText(samsung = false))
    }
}
