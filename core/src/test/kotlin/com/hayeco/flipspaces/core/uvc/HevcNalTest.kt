package com.hayeco.flipspaces.core.uvc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HevcNalTest {
    private fun nal(type: Int, vararg payload: Int) = byteArrayOf(0, 0, 0, 1, (type shl 1).toByte(), 1) + ByteArray(payload.size) { payload[it].toByte() }

    @Test fun anIdrWithItsParameterSetsIsAKeyframe() {
        val au = nal(32, 0x0C) + nal(33, 0x01) + nal(34, 0xC1) + nal(19, 0xAF, 0x00, 0x01)
        assertEquals(listOf(32, 33, 34, 19), HevcNal.types(au))
        assertTrue(HevcNal.isKeyframe(au))
    }

    @Test fun aCraIsAKeyframeAndATrailingPictureIsNot() {
        assertTrue(HevcNal.isKeyframe(nal(21, 0x10)))
        assertFalse(HevcNal.isKeyframe(nal(1, 0x10, 0x20)))
        assertFalse(HevcNal.isKeyframe(nal(1, 0x10) + nal(39, 0x05)))
    }

    @Test fun onlyTheGivenSizeIsRead() {
        val au = nal(1, 0x10) + nal(19, 0x00)
        assertFalse(HevcNal.isKeyframe(au, 8))
        assertTrue(HevcNal.isKeyframe(au, au.size))
    }

}
