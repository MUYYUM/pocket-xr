package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtectedAppsTest {
    @Test fun knownStreamingAppsAreProtected() {
        val p = ProtectedApps()
        assertTrue(p.isProtected("com.netflix.mediaclient"))
        assertTrue(p.isProtected("com.disney.disneyplus"))
        assertFalse(p.isProtected("com.example.notes"))
    }

    @Test fun anAppSeenProtectingIsRemembered() {
        val p = ProtectedApps()
        assertTrue(p.remember("com.example.bank"))
        assertFalse(p.remember("com.example.bank"))
        assertFalse(p.remember("com.netflix.mediaclient"))
        val saved = ProtectedApps(p.encode())
        assertTrue(saved.isProtected("com.example.bank"))
        assertFalse(saved.isProtected("com.example.notes"))
    }

    // 1.6.63 (Matas, Pixel 10 Pro): one black page made Firefox and Chrome open full screen on the glasses every time.
    @Test fun aBrowserIsNeverRemembered() {
        val p = ProtectedApps()
        assertFalse(p.remember("com.android.chrome"))
        assertFalse(p.remember("org.mozilla.firefox"))
        assertFalse(p.isProtected("com.android.chrome"))
        assertFalse(p.isProtected("org.mozilla.firefox"))
    }

    @Test fun browsersSavedByOlderVersionsAreLetGo() {
        // What 1.6.59 saved on his phone after the two offers were taken, with a non-browser kept.
        val saved = ProtectedApps(listOf("org.mozilla.firefox", "com.android.chrome", "com.example.bank").joinToString("\n"))
        assertFalse(saved.isProtected("org.mozilla.firefox"))
        assertFalse(saved.isProtected("com.android.chrome"))
        assertTrue(saved.isProtected("com.example.bank"))
        assertEquals("com.example.bank", saved.encode())
    }
}
