package com.hayeco.flipspaces.pcscreen

import android.app.Application
import android.os.Handler
import android.os.Looper
import android.view.PointerIcon
import android.view.SurfaceView
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PcScreenCursorTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun streamCursorHidesAndRestoresPointerIconAcrossViews() {
        val main = Handler(Looper.getMainLooper())
        val root = FrameLayout(app)
        val surface = SurfaceView(app)

        PcScreenCursor.setStreamCursorHidden(app, main, true, root, surface)
        val expected = PointerIcon.getSystemIcon(app, PointerIcon.TYPE_NULL)
        assertNotNull(root.pointerIcon)
        assertEquals(expected, root.pointerIcon)
        assertEquals(expected, surface.pointerIcon)

        val worker = Thread {
            PcScreenCursor.setStreamCursorHidden(app, main, false, root, surface)
        }
        worker.start()
        worker.join()
        shadowOf(Looper.getMainLooper()).idle()

        assertNull(root.pointerIcon)
        assertNull(surface.pointerIcon)
    }
}
