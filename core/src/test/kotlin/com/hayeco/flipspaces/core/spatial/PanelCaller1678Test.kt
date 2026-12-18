package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.6.78 (a tester on a VITURE neckband, issue #273): the package a window's display is made in the name of. */
class PanelCaller1678Test {
    @Test fun theShellKeepsItsOwnPackage() {
        assertEquals("com.android.shell", PanelCaller.packageFor(listOf("com.android.shell")))
        assertEquals("com.android.shell", PanelCaller.packageFor(listOf("com.android.traceur", "com.android.shell")))
    }

    @Test fun anotherUidNamesOneOfItsOwn() {
        // Shizuku as the system uid, say: a package of that uid, never the shell's.
        assertEquals("android", PanelCaller.packageFor(listOf("android", "com.android.settings")))
    }

    @Test fun noPackagesFallsBackToTheShell() {
        assertEquals("com.android.shell", PanelCaller.packageFor(null))
        assertEquals("com.android.shell", PanelCaller.packageFor(emptyList()))
    }

    @Test fun onlyRootRefusedForThePackageIsRootRefused() {
        val android = "packageName must match the calling uid"
        assertTrue(PanelCaller.rootRefused(0, android))
        assertFalse(PanelCaller.rootRefused(2000, android))
        assertFalse(PanelCaller.rootRefused(0, "Permission Denial"))
        assertFalse(PanelCaller.rootRefused(0, null))
    }

    @Test fun theServicesErrorIsKnownAgainThroughItsDescription() {
        assertTrue(PanelCaller.isRootRefusal("IllegalStateException: ${PanelCaller.ROOT_REFUSED}"))
        assertTrue(PanelCaller.isRootRefusal(PanelCaller.ROOT_REFUSED))
        assertFalse(PanelCaller.isRootRefusal("SecurityException: packageName must match the calling uid"))
        assertFalse(PanelCaller.isRootRefusal(null))
    }

    @Test fun aPermanentFailureIsNotRetried() {
        assertEquals(PanelState.Failed(1, "root", permanent = true), PanelRecovery.afterFailure(1, "root", 0L, permanent = true))
        assertTrue(PanelRecovery.afterFailure(1, "x", 0L) is PanelState.RetryWait)
        // Its line is the reason alone, with no count of tries.
        assertEquals("root", PanelRecovery.label(PanelState.Failed(1, "root", permanent = true), "YouTube"))
    }
}
