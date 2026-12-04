package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1.6.20: a VITURE Pro (35CA:101D) owner had to turn the experimental switch on by hand after every fresh start to have
 * the glasses' axes read. The first generation reads the same protocols as the Beast, so it starts on there too; a saved
 * choice still wins, and other VITURE models stay off.
 */
class VitureGen1Default1620Test {
    private val gen1 = intArrayOf(0x1019, 0x101D, 0x1131, 0x1121, 0x1141)

    @Test fun theFirstGenerationStartsOn() {
        for (id in gen1) {
            assertTrue("$id by default", VitureDevices.headTrackingByDefault(id))
            assertTrue("$id with nothing saved", VitureDevices.headTrackingOn(null, id))
        }
    }

    @Test fun otherVitureModelsStayOff() {
        // 1.6.63: 0x1015 (the Lite), as the Pro 2 (0x1301) is on by default now.
        assertFalse(VitureDevices.headTrackingByDefault(0x1015))
        assertFalse(VitureDevices.headTrackingByDefault(null))
    }

    @Test fun aSavedChoiceWinsOnTheFirstGenerationToo() {
        assertFalse(VitureDevices.headTrackingOn(false, 0x101D))
        assertTrue(VitureDevices.headTrackingOn(true, 0x1015))
    }

    /**
     * 1.6.29: 11-24's log had a 35CA:101D reporting "head tracking isn't supported yet" — its old switch was simply off, and
     * the owner went looking for a broken reader. A switch left off on a model that can be read says so now.
     */
    @Test fun aProWithTheSwitchOffIsToldToTurnItOnNotThatItIsUnsupported() {
        val off = HeadTrackingStatus.VitureNotYet(0x101D).summary
        assertTrue(off, off.contains("turned off"))
        assertFalse(off, off.contains("isn't supported"))
    }

    @Test fun theSwitchKeepsItsExperimentalNameThere() {
        assertTrue(VitureDevices.switchLabel(0x101D).contains("Experimental"))
    }
}
