package com.hayeco.flipspaces

import com.hayeco.flipspaces.core.spatial.Wallpaper
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Unreleased (users: the wallpapers look low quality and bland): each of Pocket XR's scenes is a shader in
 * assets/wallpaper with its phone preview beside it, and the new switches are in every language.
 */
class WallpaperAssetsTest {
    private val main = sequenceOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    private val dir = File(main, "assets/wallpaper")

    @Test fun everySceneHasItsShaderAndPreview() {
        for (f in listOf("common.glsl", "live.vert", "bake.vert", "main_live.glsl", "main_bake_sky.glsl", "main_bake_ridges.glsl")) {
            assertTrue("$f is missing", File(dir, f).isFile)
        }
        for (scene in Wallpaper.Scene.entries.filter { it.painted }) {
            val src = File(dir, "${scene.shader}.glsl").readText()
            for (fn in listOf("vec4 bakeSky(vec3 d)", "vec4 bakeRidges(float az)", "vec3 live(vec3 d, float pix)")) {
                assertTrue("${scene.key} has no $fn", src.contains(fn))
            }
            // A version line belongs only at the very top, which WallpaperLoader adds.
            assertTrue("${scene.key} has its own #version", !src.contains("#version"))
            val preview = File(dir, "previews/${scene.shader}.jpg")
            assertTrue("${scene.key} has no preview", preview.isFile && preview.length() in 5_000L..400_000L)
        }
    }

    @Test fun theSwitchesAreTranslated() {
        val names = listOf("wallpaper_darken", "wallpaper_darken_help", "wallpaper_motion", "wallpaper_motion_help")
        val files = File(main, "res").listFiles()!!.filter { it.name.startsWith("values") }.map { File(it, "wallpaper_strings.xml") }.filter { it.isFile }
        assertTrue(files.size >= 14)
        for (f in files) {
            val text = f.readText()
            for (n in names) assertTrue("${f.parentFile.name} has no $n", text.contains("name=\"$n\""))
        }
    }
}
