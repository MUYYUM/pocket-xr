package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1.6.37 (Crr66: a wallpaper behind the windows, "so you have a virtual room"). Unreleased (users: the wallpapers look
 * low quality and bland): Pocket XR's scenes are drawn live by shaders; the pictures themselves are checked on a PC with
 * tools/wallpaper-preview, and the shader files by the app's WallpaperAssetsTest.
 */
class WallpaperTest {
    private val painted = Wallpaper.Scene.entries.filter { it.painted }

    @Test fun offUntilChosenAndSavedByKey() {
        assertFalse(Wallpaper.Settings().on)
        Wallpaper.Scene.entries.forEach { assertEquals(it, Wallpaper.Scene.of(it.key)) }
        assertEquals(Wallpaper.Scene.NONE, Wallpaper.Scene.of("gone in a later version"))
        assertEquals(Wallpaper.Scene.NONE, Wallpaper.Scene.of(null))
        assertEquals(Wallpaper.Scene.entries.toSet(), Wallpaper.Scene.SHOWN.toSet())
    }

    @Test fun eachSceneHasItsShader() {
        for (scene in painted) assertEquals(scene.key, scene.shader)
        assertEquals(null, Wallpaper.Scene.NONE.shader)
        assertEquals(null, Wallpaper.Scene.PICTURE.shader)
    }

    @Test fun fullBrightnessMotionAndDarkLensesByDefault() {
        val s = Wallpaper.Settings(Wallpaper.Scene.AURORA)
        assertEquals(100, s.brightness)
        assertTrue(s.motion)
        assertTrue(s.darkens)
        assertFalse(s.copy(darkenLenses = false).darkens)
        // With no wallpaper the lenses are left alone, whatever the switch says.
        assertFalse(Wallpaper.Settings().darkens)
        assertTrue(Wallpaper.Settings(Wallpaper.Scene.PICTURE).darkens)
    }

    @Test fun theLogSaysWhatIsDrawn() {
        val s = Wallpaper.Settings(Wallpaper.Scene.NIGHT_SKY, brightness = 80, motion = false)
        assertEquals("wallpaper: night_sky, drawn live by Pocket XR, brightness 80 %, motion off, the lenses darkened where the glasses can", Wallpaper.line(s))
        assertTrue(Wallpaper.line(s.copy(darkenLenses = false)).endsWith(", the lenses left as they are"))
        assertEquals("wallpaper: none (the room through the glasses)", Wallpaper.line(Wallpaper.Settings()))
    }

    @Test fun timeLoopsAndHoldsStillWithMotionOff() {
        assertEquals(0f, Wallpaper.Live.time(123_456L, motion = false), 0f)
        assertEquals(12.5f, Wallpaper.Live.time(12_500L, motion = true), 1e-4f)
        // Once round the loop it starts again; never exactly 0, which means still.
        assertEquals(1f, Wallpaper.Live.time(4_097_000L, motion = true), 1e-3f)
        assertTrue(Wallpaper.Live.time(0L, motion = true) > 0f)
    }

    @Test fun theNoiseIsTheShadersHash() {
        // The same values the shaders' hash and the PC preview tool give (worked out there in JavaScript).
        assertEquals(0f, Wallpaper.Live.hash(0, 0, 0), 0f)
        assertEquals(0.8648304343223572f, Wallpaper.Live.hash(1, 2, 3), 1e-7f)
        assertEquals(0.7663101553916931f, Wallpaper.Live.hash(63, 63, 63), 1e-7f)
        val n = Wallpaper.Live.NOISE
        val lattice = Wallpaper.Live.noiseLattice()
        assertEquals(n * n * n, lattice.size)
        // x fastest, as the 3D texture is uploaded.
        assertEquals(Wallpaper.Live.hash(5, 0, 0), lattice[5], 0f)
        assertEquals(Wallpaper.Live.hash(1, 2, 3), lattice[(3 * n + 2) * n + 1], 0f)
        assertTrue(lattice.all { it in 0f..1f })
        // Spread evenly: the mean near a half.
        assertEquals(0.5, lattice.average(), 0.01)
    }

    @Test fun halfFloats() {
        assertEquals(0x3C00, Wallpaper.Live.half(1f).toInt() and 0xFFFF)
        assertEquals(0x3800, Wallpaper.Live.half(0.5f).toInt() and 0xFFFF)
        assertEquals(0, Wallpaper.Live.half(0f).toInt())
        // A small value keeps its precision: within 0.1 % of itself.
        val v = 0.0123f
        val h = Wallpaper.Live.half(v).toInt() and 0xFFFF
        val back = Math.scalb(1f + (h and 0x3FF) / 1024f, (h shr 10) - 15)
        assertEquals(v, back, v * 0.001f)
    }

    @Test fun theBakeFitsTheGpusPromise() {
        // OpenGL ES 3 promises 2048 a side; the phones Pocket XR runs on take 8192 or more (the picture path asks).
        assertTrue(Wallpaper.Live.SKY_W <= 8192 && Wallpaper.Live.RIDGE_W <= 8192)
        assertEquals(0, Wallpaper.Live.SKY_H % Wallpaper.Live.BAKE_ROWS)
        assertEquals(2 * Wallpaper.Live.SKY_H, Wallpaper.Live.SKY_W)
    }

    @Test fun panoramasAndFramedPictures() {
        assertTrue(Wallpaper.isPanorama(8000, 4000))
        assertTrue(Wallpaper.isPanorama(4096, 2048))
        assertFalse(Wallpaper.isPanorama(4000, 3000))
        assertFalse(Wallpaper.isPanorama(1920, 1080))
        // A 16:9 photo at the default width is a wide curved screen ahead, its shape kept on the cylinder: the arc
        // (radius 1) against its height, 2 tan(half height), is 16:9.
        val f = Wallpaper.frame(1920, 1080, Wallpaper.DEFAULT_PICTURE_DEG)
        assertEquals(110f, f.widthDeg, 0.01f)
        val arc = Math.toRadians(f.widthDeg.toDouble())
        val tall2 = 2 * kotlin.math.tan(Math.toRadians(f.heightDeg / 2.0))
        assertEquals(16.0 / 9.0, arc / tall2, 0.001)
        // A tall portrait is held to the height limit and narrows instead, keeping its shape.
        val tall = Wallpaper.frame(1000, 2000, 120)
        assertEquals(Wallpaper.MAX_PICTURE_HEIGHT_DEG, tall.heightDeg, 0.01f)
        assertEquals(0.5, Math.toRadians(tall.widthDeg.toDouble()) / (2 * kotlin.math.tan(Math.toRadians(60.0))), 0.001)
        assertEquals(Wallpaper.MAX_PICTURE_DEG, Wallpaper.pictureDeg(500))
        assertEquals(Wallpaper.MIN_BRIGHTNESS, Wallpaper.brightness(0))
    }

    @Test fun uvIsTheInverseOfTheSample() {
        for ((u, v) in listOf(0.5f to 0.5f, 0.25f to 0.4f, 0.8f to 0.7f)) {
            val yaw = (u - 0.5f) * 2f * Math.PI.toFloat()
            val pitch = (0.5f - v) * Math.PI.toFloat()
            val c = kotlin.math.cos(pitch)
            val (u2, v2) = Wallpaper.Live.uv(kotlin.math.sin(yaw) * c, kotlin.math.sin(pitch), -kotlin.math.cos(yaw) * c)
            assertEquals(u, u2, 1e-4f)
            assertEquals(v, v2, 1e-4f)
        }
        // Ahead (-z) is the middle of the picture.
        val (u, v) = Wallpaper.Live.uv(0f, 0f, -1f)
        assertEquals(0.5f, u, 1e-5f)
        assertEquals(0.5f, v, 1e-5f)
    }
}
