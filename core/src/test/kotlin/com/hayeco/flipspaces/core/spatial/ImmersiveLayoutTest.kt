package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unreleased (a Galaxy S23 Ultra tester with VITURE Pro glasses: "when I'm in immersive mode and try to switch layouts,
 * immersive mode doesn't close and the layout doesn't change").
 */
class ImmersiveLayoutTest {
    private val video = SpacePanel(1, "YouTube", "y", "y", yawDeg = -30f, pitchDeg = 8f, distanceM = 1.4f, widthDeg = 40f, heightDeg = 22.5f)
    private val chat = SpacePanel(2, "Chat", "c", "c", yawDeg = 25f, pitchDeg = 0f, distanceM = 1.2f, widthDeg = 24f, heightDeg = 34f)
    private val mail = SpacePanel(3, "Mail", "m", "m", yawDeg = 60f, pitchDeg = 0f, distanceM = 1.6f, widthDeg = 30f, heightDeg = 30f)
    private val layout = SpaceLayout(listOf(video, chat, mail))

    private fun on(m: ImmersiveMode): Pair<SpaceLayout, Long> {
        assertTrue(m.enter(layout, 1, gazeYaw = 0f, gazePitch = 0f, nowMs = 0L))
        var l = layout
        var t = 0L
        while (m.phase != ImmersiveMode.Phase.ON) {
            t += 16L
            m.step(l, t)?.let { l = it.layout }
        }
        return l to t
    }

    private fun arranged(l: SpaceLayout): SpaceLayout =
        ArrangeLayouts.place(ArrangeKind.COLLECT, l.panels, 0f, 1).fold(l) { acc, p -> acc.replace(p) }

    @Test
    fun theOldWayImmersivesExitUndidTheLayout() {
        // What the tester saw: the layout placed the windows while Immersive was on, the others stayed hidden, and the exit
        // glided every window back to where it was before Immersive.
        val m = ImmersiveMode()
        var (l, t) = on(m)
        val target = arranged(l)
        l = target
        assertEquals(0f, m.alpha(2, t), 0f)
        m.exit(t)
        while (m.active) {
            t += 16L
            m.step(l, t)?.let { l = it.layout }
        }
        assertEquals(video.yawDeg, l.panel(1)!!.yawDeg, 0.01f)
        assertNotEquals(target.panel(1)!!.yawDeg, l.panel(1)!!.yawDeg, 0.5f)
    }

    @Test
    fun aLayoutChosenInImmersiveLeavesItAndStays() {
        val m = ImmersiveMode()
        val (l, t) = on(m)
        val back = m.leave(l)!!
        // Immersive is over at once: nothing hidden, nothing of its motion left to play.
        assertFalse(m.active)
        assertNull(m.heroId)
        assertEquals(1f, m.alpha(2, t), 0f)
        assertFalse(m.hidden(3, t))
        // Every window is back where it was before it, the movie with its own size and curve, the others at their distance.
        for (p in layout.panels) {
            val b = back.panel(p.id)!!
            assertEquals(p.yawDeg, b.yawDeg, 1e-3f)
            assertEquals(p.distanceM, b.distanceM, 1e-4f)
            assertEquals(p.widthDeg, b.widthDeg, 1e-3f)
            assertEquals(p.curve, b.curve, 1e-4f)
        }
        // The layout is then laid out from there and nothing moves it back.
        val target = arranged(back)
        assertNull(m.step(target, t + 5_000L))
        assertNull(m.leave(target))
        assertEquals(target, target.let { m.home(it) })
    }

    @Test
    fun leavingWhileEnteringOrExitingWorksToo() {
        val m = ImmersiveMode()
        m.enter(layout, 1, 0f, 0f, 0L)
        val half = m.step(layout, ImmersiveMode.ENTER_MS / 2)!!.layout
        val back = m.leave(half)!!
        assertEquals(video.distanceM, back.panel(1)!!.distanceM, 1e-4f)
        assertEquals(chat.distanceM, back.panel(2)!!.distanceM, 1e-4f)
        assertFalse(m.active)

        val (l, t) = on(m)
        m.exit(t)
        val mid = m.step(l, t + 100L)!!.layout
        assertEquals(mail.distanceM, m.leave(mid)!!.panel(3)!!.distanceM, 1e-4f)
        assertFalse(m.active)
    }

    @Test
    fun aSavedLayoutReusingTheMoviesIdIsNotHidden() {
        // A saved layout closes every window and opens its own, whose first window can take the movie's id (1).
        val m = ImmersiveMode()
        val (l, t) = on(m)
        m.leave(l)
        val preset = SpaceLayout(listOf(chat.copy(id = 1), mail.copy(id = 2)))
        assertEquals(1f, m.alpha(2, t), 0f)
        assertNull(m.step(preset, t + 16L))
    }
}
