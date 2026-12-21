package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.6.80.3-nettest1: a Pixel 9 Pro's XREAL One listed only HID and audio, no NCM or ECM (Reddit, 10 December 2026). */
class OneNetworkSwitchTest {
    private val hid = UsbInterfaceInfo(UsbInterfaceInfo.USB_CLASS_HID)
    private val ncm = UsbInterfaceInfo(UsbInterfaceInfo.USB_CLASS_CDC, UsbInterfaceInfo.CDC_SUBCLASS_NCM)
    private val ecm = UsbInterfaceInfo(UsbInterfaceInfo.USB_CLASS_CDC, UsbInterfaceInfo.CDC_SUBCLASS_ECM)
    private val audio = UsbInterfaceInfo(UsbInterfaceInfo.USB_CLASS_AUDIO, 1)

    private fun usb(product: Int, vararg i: UsbInterfaceInfo) = GlassesReport.Usb(0x3318, product, "XREAL", emptyList(), i.toList())

    @Test fun theTestersOneIsFoundAndAWorkingOneIsNot() {
        val pixel = usb(0x0438, hid, audio, audio, audio, hid)
        assertEquals(pixel, OneNetworkSwitch.glassesWithoutNetwork(listOf(pixel)))
        assertNull(OneNetworkSwitch.glassesWithoutNetwork(listOf(usb(0x0438, hid, ncm, ecm, audio))))
        assertNull(OneNetworkSwitch.glassesWithoutNetwork(listOf(usb(0x0438, hid, ecm))))
    }

    @Test fun neverTheAuraNorTheAirFamilyNorAnotherVendor() {
        assertNull(OneNetworkSwitch.glassesWithoutNetwork(listOf(usb(0x043A, hid, audio))))
        assertNull(OneNetworkSwitch.glassesWithoutNetwork(listOf(usb(0x0424, hid, audio))))
        assertNull(OneNetworkSwitch.glassesWithoutNetwork(listOf(GlassesReport.Usb(0x35CA, 0x0438, "x", emptyList(), listOf(hid)))))
        for (pid in listOf(0x0435, 0x0436, 0x0437, 0x043D, 0x043E)) {
            assertNotNull("%04X".format(pid), OneNetworkSwitch.glassesWithoutNetwork(listOf(usb(pid, hid, audio))))
        }
    }

    @Test fun theSetIsTheEyeSetWithoutTheCamera() {
        assertArrayEquals(byteArrayOf(0x45, 0x00, 0x01, 0x00), XrealHidControl.networkOnPayload())
        val c = XrealHidControl.usbConfig(XrealHidControl.networkOnPayload())!!
        assertEquals(1, c["ncm"]); assertEquals(1, c["ecm"]); assertEquals(1, c["hid_ctrl"]); assertEquals(1, c["enable"])
        assertEquals(0, c["uvc0"]); assertEquals(0, c["uac"]); assertEquals(0, c["mtp"])
        val f = XrealHidControl.networkOn(7, 0x3318, 0x0438)
        assertEquals(XrealHidControl.FRAME_BYTES, f.size)
        val r = XrealHidControl.parse(f, f.size)!!
        assertEquals(XrealHidControl.SET_USB_CONFIG, r.command)
        assertEquals(7, r.requestId)
    }

    @Test(expected = IllegalArgumentException::class)
    fun theAuraNeverGetsTheSet() {
        XrealHidControl.networkOn(1, 0x3318, 0x043A)
    }

    @Test fun sentOnlyWhenNcmOrEcmIsNotOn() {
        assertEquals(OneNetworkSwitch.Decision.SEND, OneNetworkSwitch.decide(null))
        assertEquals(OneNetworkSwitch.Decision.SEND, OneNetworkSwitch.decide(mapOf("ncm" to 2, "ecm" to 2)))
        assertEquals(OneNetworkSwitch.Decision.SEND, OneNetworkSwitch.decide(mapOf("ncm" to 1, "ecm" to 2)))
        assertEquals(OneNetworkSwitch.Decision.SEND, OneNetworkSwitch.decide(mapOf("ncm" to 0, "ecm" to 1)))
        assertEquals(OneNetworkSwitch.Decision.ALREADY_ON, OneNetworkSwitch.decide(mapOf("ncm" to 1, "ecm" to 1)))
    }

    @Test fun oneTryEveryTenMinutes() {
        assertTrue(OneNetworkSwitch.mayTry(null, 0))
        assertFalse(OneNetworkSwitch.mayTry(1_000, 1_000 + OneNetworkSwitch.COOLDOWN_MS - 1))
        assertTrue(OneNetworkSwitch.mayTry(1_000, 1_000 + OneNetworkSwitch.COOLDOWN_MS))
    }

    @Test fun theStatusNoLongerBlamesAndroid() {
        val s = HeadTrackingStatus.OneWithoutNetwork(0x3318, 0x0438, listOf("HID", "audio"), OneNetworkStep.NEEDS_ACCESS).summary
        assertTrue(s, s.contains("3318:0438"))
        assertTrue(s, s.contains("list no USB network"))
        assertTrue(s, s.contains("HID, audio"))
        assertTrue(s, s.contains("USB access"))
        assertFalse(s, s.contains("may not have brought up"))
        assertFalse(HeadTrackingStatus.OneWithoutNetwork(0x3318, 0x0438, emptyList(), OneNetworkStep.FAILED, "x").tracking)
        val done = HeadTrackingStatus.OneWithoutNetwork(0x3318, 0x0438, listOf("HID"), OneNetworkStep.NOT_BACK, "0xD2 ncm 2, ecm 2; set done").summary
        assertTrue(done, done.contains("ncm 2, ecm 2; set done"))
    }
}
