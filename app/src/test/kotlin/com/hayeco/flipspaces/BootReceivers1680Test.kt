package com.hayeco.flipspaces

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import com.hayeco.flipspaces.pcscreen.WakeRelayBoot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 1.6.80 (Google Play on 1.5.2, 1.6.0, 1.6.70 and 1.6.78: "restricted foreground service types" from BOOT_COMPLETED,
 * at HandTrackingService.onStartCommand). The glasses ready service no longer starts at boot
 * ([com.hayeco.flipspaces.core.GlassesReady]). The only receiver left for boot is the PC wake relay's, whose code
 * reaches its own connectedDevice service and screen and nothing of hand tracking (call graph of the 1.6.79 APK).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class BootReceivers1680Test {
    private val app: Application = ApplicationProvider.getApplicationContext()

    /**
     * Pocket XR's own receivers. A library brings WorkManager's RescheduleReceiver, which also lists boot; it ships
     * disabled and Pocket XR schedules no WorkManager work (its update check is a JobService).
     */
    private fun receiversFor(action: String): List<String> =
        app.packageManager.queryBroadcastReceivers(Intent(action).setPackage(app.packageName), PackageManager.MATCH_ALL)
            .map { it.activityInfo.name }
            .filter { it.startsWith("com.hayeco.flipspaces.") }

    @Test fun onlyTheWakeRelayStartsAtBoot() {
        assertEquals(listOf(WakeRelayBoot::class.java.name), receiversFor(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(emptyList<String>(), receiversFor(Intent.ACTION_LOCKED_BOOT_COMPLETED))
    }

    @Test fun theGlassesReadyServiceStillStartsAfterAnUpdate() {
        assertTrue(GlassesReadyReceiver::class.java.name in receiversFor(Intent.ACTION_MY_PACKAGE_REPLACED))
    }
}
