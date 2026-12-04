package com.hayeco.flipspaces.core.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * handjitter13 (4 December 2026): frames sent to two landmarkers, answered out of order, each keep their entry
 * ([InFlightTable]'s queueOf), so the one hand landmarker's hand still gets its crop's mapping.
 */
class InFlightQueuesTest {
    private data class Sent(val use: PalmSearch.Use)

    @Test
    fun theSearchAnsweringFirstNoLongerDropsTheFrameBeforeIt() {
        val t = InFlightTable<Sent>(capacity = 2) { it.use }
        t.add(100, Sent(PalmSearch.Use.ONE))
        t.add(133, Sent(PalmSearch.Use.TWO))
        assertEquals(PalmSearch.Use.TWO, t.take(133)?.use)
        assertEquals(PalmSearch.Use.ONE, t.take(100)?.use)
        assertEquals(0L, t.dropped)
        assertEquals(0, t.size())
    }

    @Test
    fun withoutQueuesTheSameOrderLostTheFrame() {
        // The cause, kept as a record: 0.5.14 to handjitter12's table.
        val t = InFlightTable<Sent>(capacity = 2)
        t.add(100, Sent(PalmSearch.Use.ONE))
        t.add(133, Sent(PalmSearch.Use.TWO))
        t.take(133)
        assertNull(t.take(100))
        assertEquals(1L, t.dropped)
    }

    @Test
    fun aFrameOneLandmarkerDroppedStillGoesWhenItAnswersALaterOne() {
        val t = InFlightTable<Sent>(capacity = 3) { it.use }
        t.add(100, Sent(PalmSearch.Use.ONE))
        t.add(133, Sent(PalmSearch.Use.TWO))
        t.add(166, Sent(PalmSearch.Use.ONE))
        assertEquals(PalmSearch.Use.ONE, t.take(166)?.use)
        assertEquals(1L, t.dropped)
        assertEquals(PalmSearch.Use.TWO, t.take(133)?.use)
        assertEquals(0, t.size())
    }
}
