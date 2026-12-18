package com.hayeco.flipspaces

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import com.hayeco.flipspaces.hands.HandTrackingService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * XREAL Eye test 5 (MrPopkorn, 1 December 2026): the hand tracking notification is a status, so its channel puts no dot
 * on Pocket XR's icon, and the old channel (which did) is gone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class HandsNotificationBadgeTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val manager get() = app.getSystemService(NotificationManager::class.java)

    @Test fun theHandsStatusShowsNoBadge() {
        HandTrackingService.ensureChannel(app)
        val channel = assertNotNullChannel(HandTrackingService.CHANNEL)
        assertFalse(channel.canShowBadge())
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
    }

    @Test fun theOldChannelIsDeleted() {
        manager.createNotificationChannel(NotificationChannel("hands", "Hand tracking", NotificationManager.IMPORTANCE_LOW))
        HandTrackingService.ensureChannel(app)
        assertNull(manager.getNotificationChannel("hands"))
    }

    private fun assertNotNullChannel(id: String): NotificationChannel = manager.getNotificationChannel(id).also { assertNotNull(it) }
}
