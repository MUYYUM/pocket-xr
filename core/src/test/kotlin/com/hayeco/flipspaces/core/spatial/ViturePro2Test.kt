package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.6.63 (Matas, a Pixel 10 Pro with VITURE Pro 2 XR Glasses, 35CA:1301, Pocket XR 1.6.59): Steady had no pose. */
class ViturePro2Test {
    @Test fun thePro2IsSecondGenerationWithTheBeast() {
        assertEquals(0x1301, VitureDevices.PRO_2)
        assertTrue(VitureDevices.isSecondGeneration(0x1301))
        assertTrue(VitureDevices.isSecondGeneration(VitureDevices.BEAST))
        assertTrue(VitureDevices.isSecondGeneration(VitureDevices.BEAST_1201))
        // First generation (the Luma) and the Luma Ultra are not.
        assertFalse(VitureDevices.isSecondGeneration(0x1131))
        assertFalse(VitureDevices.isSecondGeneration(0x1101))
        assertFalse(VitureGen1Protocol.isGen1(0x1301))
    }

    @Test fun itsHeadTrackingIsOnWithNothingSaved() {
        assertTrue(VitureDevices.headTrackingByDefault(0x1301))
        assertTrue(VitureDevices.headTrackingOn(null, 0x1301))
        assertFalse(VitureDevices.headTrackingOn(false, 0x1301))
    }

    @Test fun untestedItKeepsTheDefaultAxesAndTheExperimentalLabel() {
        assertFalse(VitureDevices.isBeast(0x1301))
        assertEquals(AxisMap.DEFAULT, VitureDevices.defaultAxes(0x1301))
        assertEquals("Experimental VITURE head tracking", VitureDevices.switchLabel(0x1301))
    }

    @Test fun itCarriesTheMotionSensorAndIsReadOverVitureHid() {
        assertTrue(VitureDevices.carriesImu(0x1301, "VITURE PRO 2 XR Glasses"))
        val hid = UsbInterfaceInfo(UsbInterfaceInfo.USB_CLASS_HID, id = 0)
        assertEquals(ImuTransport.VITURE_HID, HeadImuTransport.choose(0x35CA, 0x1301, listOf(hid)))
    }
}
