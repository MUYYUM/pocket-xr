package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** 1.6.65 (Josh, 5 Dec 2026, Galaxy S23+ with an XREAL Aura, his 1.6.64 log). Times in ms since 20:32:00. */
class Josh0165Test {
    @Test
    fun ultrawideThatNeverShowsGivesUpAsUltrawide() {
        val w = StereoNotShown()
        // 20:32:19.893 Ultrawide on (Steady mode remembered); 20.054 display 6 removed; the link stayed open (22.915 answered).
        w.sent(19_893, StereoNotShown.Ask.ULTRAWIDE)
        assertEquals(StereoNotShown.Verdict.NONE, w.displayGone(20_054))
        assertEquals(StereoNotShown.Verdict.NONE, w.tick(27_000, linkOpen = true))
        assertEquals(StereoNotShown.Verdict.GIVE_UP, w.tick(28_054, linkOpen = true))
        assertEquals(StereoNotShown.Ask.ULTRAWIDE, w.ask)
    }

    @Test
    fun ultrawideSentDuringA3dWatchTakesItOver() {
        val w = StereoNotShown()
        w.sent(0)
        w.sent(1_000, StereoNotShown.Ask.ULTRAWIDE)
        assertEquals(StereoNotShown.Ask.ULTRAWIDE, w.ask)
        // A later 3D ask, after the watch ended, is a 3D one again.
        w.displayGone(1_200)
        w.displayUp(3_000, sbs = true)
        assertEquals(StereoNotShown.Verdict.KEPT, w.tick(6_000, linkOpen = true))
        w.sent(10_000)
        assertEquals(StereoNotShown.Ask.STEREO, w.ask)
    }

    @Test
    fun ultrawideShownAndHeldIsKept() {
        // Mike's Aura on the Flip 7: the wide display comes about 2 s after the re-plug and stays.
        val w = StereoNotShown()
        w.sent(0, StereoNotShown.Ask.ULTRAWIDE)
        w.displayGone(150)
        w.displayUp(2_300, sbs = true)
        assertEquals(StereoNotShown.Verdict.KEPT, w.tick(5_300, linkOpen = true))
    }

    @Test
    fun aSettledWornBiasIsSavedWithNoStaticOne() {
        // 20:17:01 worn 0.00027, -0.00915, 0.00135; 20:18:01 about 0.00040, -0.00930, 0.00170 after 28 yaw updates.
        val minuteAgo = Vec3(0.00027f, -0.00915f, 0.00135f)
        val now = Vec3(0.00040f, -0.00930f, 0.00170f)
        assertNotNull(BiasSavePolicy.settled(now, minuteAgo, staticBias = null, yawUpdates = 28))
    }

    @Test
    fun aBiasStillLearningIsNotSaved() {
        // 20:16:01 -0.00752 to 20:17:01 -0.00915 on y: still learning.
        assertNull(BiasSavePolicy.settled(Vec3(0.00027f, -0.00915f, 0.00135f), Vec3(0.00019f, -0.00752f, 0.00084f), null, yawUpdates = 22))
        // Too few yaw updates (20:16:21, 16 updates, but moving).
        assertNull(BiasSavePolicy.settled(Vec3(0f, -0.0090f, 0f), Vec3(0f, -0.0089f, 0f), null, yawUpdates = 10))
        // No minute behind it yet.
        assertNull(BiasSavePolicy.settled(Vec3(0f, -0.0090f, 0f), null, null, yawUpdates = 30))
        // A static bias known: the usual rule (BiasSavePolicy.decide) applies.
        assertNull(BiasSavePolicy.settled(Vec3(0f, -0.0090f, 0f), Vec3(0f, -0.0090f, 0f), Vec3(0f, -0.002f, 0f), yawUpdates = 30))
    }
}
