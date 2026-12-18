package com.hayeco.flipspaces

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser

/**
 * XREAL Eye test build 3 (MrPopkorn's One with the Eye, 1 December 2026): the One series is in the plug-in device filter
 * only with the video class, so Android offers Pocket XR when the Eye's camera comes on (not only a USB camera app) and
 * nothing new when a One is plugged in with the camera off.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class XrealEyeUsbFilterTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    private data class Entry(val vendor: Int, val product: Int, val cls: String?)

    private fun entries(): List<Entry> {
        val out = mutableListOf<Entry>()
        app.resources.getXml(R.xml.usb_glasses).use { x ->
            while (x.next() != XmlPullParser.END_DOCUMENT) {
                if (x.eventType == XmlPullParser.START_TAG && x.name == "usb-device") {
                    out += Entry(
                        x.getAttributeValue(null, "vendor-id").toInt(),
                        x.getAttributeValue(null, "product-id").toInt(),
                        x.getAttributeValue(null, "class"),
                    )
                }
            }
        }
        return out
    }

    @Test fun theOneSeriesIsOfferedOnlyWithItsCamera() {
        val ones = entries().filter { it.vendor == 0x3318 && it.product in com.hayeco.flipspaces.core.spatial.GlassesSetup.ONE_SERIES_PRODUCTS }
        assertEquals(com.hayeco.flipspaces.core.spatial.GlassesSetup.ONE_SERIES_PRODUCTS, ones.map { it.product }.toSet())
        assertTrue(ones.toString(), ones.all { it.cls == "14" })
    }

    @Test fun theAuraStaysAsItWas() {
        assertTrue(entries().any { it.vendor == 0x3318 && it.product == 0x043A && it.cls == null })
    }
}
