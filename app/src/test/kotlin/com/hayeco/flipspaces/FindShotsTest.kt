package com.hayeco.flipspaces

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.test.core.app.ApplicationProvider
import com.hayeco.flipspaces.core.GlassesState
import com.hayeco.flipspaces.core.Look
import com.hayeco.flipspaces.core.pointer.SpacePrompt
import com.hayeco.flipspaces.core.pointer.TrackpadSettings
import com.hayeco.flipspaces.ui.FlipSpacesTheme
import com.hayeco.flipspaces.ui.PhoneScreen
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.lang.reflect.Proxy

/**
 * 1.6.75: pictures of where Open the Space and Wallpaper are now found (the trackpad's prompt, the Menu's tiles, the
 * Wallpaper screen and Pocket XR Settings), drawn by Robolectric's native graphics like [MenuShotsTest]. Written to
 * app/build/outputs/find-shots, then copied to docs/design by hand as find-*.png.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w412dp-h915dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FindShotsTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val dir = File("build/outputs/find-shots").apply { mkdirs() }

    private fun host(answers: Map<String, Any?>): PadHost =
        Proxy.newProxyInstance(PadHost::class.java.classLoader, arrayOf(PadHost::class.java)) { proxy, m, args ->
            val t = m.returnType
            when {
                m.name == "equals" -> proxy === args?.get(0)
                m.name == "hashCode" -> System.identityHashCode(proxy)
                m.name == "toString" -> "shots host"
                m.name in answers -> answers[m.name]
                t == java.lang.Boolean.TYPE -> false
                t == Integer.TYPE -> 0
                t == java.lang.Float.TYPE -> 0f
                t == java.lang.Long.TYPE -> 0L
                t == java.lang.Double.TYPE -> 0.0
                t == List::class.java -> emptyList<Any>()
                t == String::class.java -> ""
                t == Pair::class.java -> null
                t.isEnum -> t.enumConstants!![0]
                else -> null
            }
        } as PadHost

    private fun save(name: String, view: View, w: Int, h: Int?) {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            if (h == null) View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED) else View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        val bmp = Bitmap.createBitmap(view.measuredWidth, view.measuredHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Look.PAGE)
        view.draw(canvas)
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val w get() = (412 * app.resources.displayMetrics.density).toInt()
    private val h get() = (915 * app.resources.displayMetrics.density).toInt()

    private fun trackpad(name: String, answers: Map<String, Any?>) {
        val screen = PadScreen(app, host(answers)).apply { configure(TrackpadSettings(), false) }
        save(name, screen, w, h)
    }

    private fun menu(name: String, answers: Map<String, Any?>) {
        val screen = PadScreen(app, host(answers)).apply {
            configure(TrackpadSettings(), false)
            openDrawer()
        }
        val body = PadScreen::class.java.getDeclaredField("drawerBody").apply { isAccessible = true }.get(screen) as ViewGroup
        (body.parent as? ViewGroup)?.removeView(body)
        save(name, body, w, null)
    }

    @Test
    fun drawTheTrackpad() {
        val waiting = mapOf<String, Any?>("glassesConnected" to true, "spacePrompt" to SpacePrompt.OPEN, "glassesCheckAvailable" to true)
        trackpad("find-trackpad-open-space", waiting)
        trackpad("find-trackpad-plug-in", mapOf("spacePrompt" to SpacePrompt.PLUG_IN))
        menu("find-menu-open-space", waiting)
        menu(
            "find-menu-session",
            mapOf(
                "spaceActive" to true, "glassesConnected" to true, "windowCount" to 3, "steadyOffered" to true,
                "currentFollow" to com.hayeco.flipspaces.core.spatial.FollowMode.BODY_ANCHOR,
            ),
        )
    }

    private fun compose(name: String, activity: ComponentActivity) {
        shadowOf(Looper.getMainLooper()).idle()
        save(name, activity.window.decorView, w, h)
    }

    /**
     * The scene previews are painted off the main thread; the shot waits for them (up to a minute), so it shows what the
     * phone shows a moment after the screen opens rather than the placeholder gradient.
     */
    private fun wallpaperShot(name: String) {
        val activity = Robolectric.buildActivity(WallpaperActivity::class.java).setup().get()
        val until = System.currentTimeMillis() + 60_000L
        while (System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            if (com.hayeco.flipspaces.ui.previewsReady && activity.isPictureLoaded()) break
            Thread.sleep(100)
        }
        Thread.sleep(200)
        compose(name, activity)
    }

    /** The thumbnail of your picture is read off the main thread too. */
    private fun WallpaperActivity.isPictureLoaded(): Boolean =
        !com.hayeco.flipspaces.spatial.WallpaperLoader.pictureFile(this).exists() ||
            WallpaperActivity::class.java.getDeclaredField("picture\$delegate").apply { isAccessible = true }
                .get(this).let { (it as androidx.compose.runtime.State<*>).value != null }

    @Test
    fun drawTheWallpaperScreen() {
        wallpaperShot("find-wallpaper-screen")
        // With a panorama of your own chosen: a sky gradient twice as wide as it is tall, saved where the picker saves.
        val file = com.hayeco.flipspaces.spatial.WallpaperLoader.pictureFile(app).apply { parentFile?.mkdirs() }
        val bmp = Bitmap.createBitmap(1024, 512, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawPaint(android.graphics.Paint().apply {
            shader = android.graphics.LinearGradient(0f, 0f, 0f, 512f, intArrayOf(0xFF2B4C8C.toInt(), 0xFFE7A15A.toInt(), 0xFF1B1F2A.toInt()), null, android.graphics.Shader.TileMode.CLAMP)
        })
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        com.hayeco.flipspaces.spatial.SpaceStore(app).wallpaper =
            com.hayeco.flipspaces.core.spatial.Wallpaper.Settings(scene = com.hayeco.flipspaces.core.spatial.Wallpaper.Scene.PICTURE)
        wallpaperShot("find-wallpaper-screen-panorama")
        file.delete()
    }

    @Test
    fun drawPocketXrSettings() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            FlipSpacesTheme {
                PhoneScreen(
                    glasses = GlassesState.NotConnected(),
                    hosting = null,
                    settingsTarget = null,
                    apps = emptyList(),
                    query = "",
                    message = null,
                    banner = null,
                    onFix = {},
                    iconLoader = { _, _ -> null },
                    onQueryChange = {},
                    onMessageShown = {},
                    onOpenHome = {},
                    onOpenSettings = {},
                    onRetry = {},
                    onLaunch = {},
                    onOpenHands = {},
                    onOpenTrackpad = {},
                    onOpenTrackpadSettings = {},
                    onOpenSpatial = {},
                    onOpenHeadTracking = {},
                    onGlassesReport = {},
                )
            }
        }
        compose("find-settings", activity)
    }
}
