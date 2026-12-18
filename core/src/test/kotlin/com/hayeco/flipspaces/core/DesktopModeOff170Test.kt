package com.hayeco.flipspaces.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.6.70: turning the external display settings off again (a Beam Pro lost its own casting to the glasses). */
class DesktopModeOff170Test {
    private val freeform = FreeformSetup.enableFreeform.key
    private val resizable = FreeformSetup.forceResizable.key
    private val desktop = FreeformSetup.desktopOnExternal.key

    @Test
    fun beforeKeepsUnsetAsNull() {
        val before = FreeformSetup.before(mapOf(freeform to "null", resizable to "1\n", desktop to null))
        assertEquals(mapOf(freeform to null, resizable to "1", desktop to null), before)
    }

    @Test
    fun theRecordRoundTrips() {
        val before = mapOf(freeform to "0", resizable to null, desktop to null)
        assertEquals(before, FreeformSetup.decodeBefore(FreeformSetup.encodeBefore(before)))
        assertNull(FreeformSetup.decodeBefore(null))
        assertNull(FreeformSetup.decodeBefore(""))
        assertNull(FreeformSetup.decodeBefore("something_else\t1"))
    }

    @Test
    fun withARecordTheOthersGoBackAndDesktopGoesOff() {
        val targets = FreeformSetup.offTargets(mapOf(freeform to "1", resizable to null, desktop to "1"))
        assertEquals(mapOf(freeform to "1", resizable to null, desktop to null), targets)
        val commands = FreeformSetup.offCommands(mapOf(freeform to "1", resizable to "1", desktop to "1"), targets)
        assertEquals(
            listOf(
                listOf("settings", "delete", "global", resizable),
                listOf("settings", "delete", "global", desktop),
            ),
            commands,
        )
    }

    @Test
    fun withoutARecordAllThreeAreUnset() {
        val targets = FreeformSetup.offTargets(null)
        assertTrue(targets.values.all { it == null })
        val commands = FreeformSetup.offCommands(FreeformSetup.all.associate { it.key to "1" }, targets)
        assertEquals(FreeformSetup.all.map { listOf("settings", "delete", "global", it.key) }, commands)
    }

    @Test
    fun settingsAlreadyOffAreLeftAlone() {
        val commands = FreeformSetup.offCommands(mapOf(freeform to "0", resizable to "null", desktop to "1"), FreeformSetup.offTargets(null))
        assertEquals(listOf(listOf("settings", "delete", "global", desktop)), commands)
        assertTrue(FreeformSetup.offCommands(mapOf(freeform to "0", resizable to null, desktop to "0"), FreeformSetup.offTargets(null)).isEmpty())
    }

    @Test
    fun aValueToPutBackIsPut() {
        val commands = FreeformSetup.offCommands(mapOf(freeform to "1", resizable to "1", desktop to "0"), mapOf(freeform to "0", resizable to "1", desktop to null))
        assertEquals(listOf(listOf("settings", "put", "global", freeform, "0")), commands)
    }

    @Test
    fun desktopModeReadsOnlyOneAsOn() {
        assertTrue(FreeformSetup.desktopModeOn("1\n"))
        assertFalse(FreeformSetup.desktopModeOn("0"))
        assertFalse(FreeformSetup.desktopModeOn("null"))
        assertFalse(FreeformSetup.desktopModeOn(null))
    }
}
