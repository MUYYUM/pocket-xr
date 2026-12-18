package com.hayeco.flipspaces.spatial

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.SystemClock
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.core.spatial.Wallpaper
import java.io.File
import java.util.concurrent.Executors

/**
 * 1.6.37: makes the wallpaper ([Wallpaper]) off the render thread, for [WallpaperGl] to upload. Unreleased: a scene of
 * Pocket XR's own is its shader's source, read from the app's assets ([Wallpaper.Live]); the GPU draws it. Your picture
 * is the copy [savePicture] made when you chose it.
 */
object WallpaperLoader {
    private const val TAG = "FlipSpaces/Space"

    /** What the loader made: nothing, a painted scene, or a picture. [gain] is the brightness, 0 to 1. */
    sealed class Loaded(val line: String, val gain: Float) {
        class None(line: String) : Loaded(line, 0f)

        /**
         * A scene of Pocket XR's own: the fragment shaders of its three passes (each complete, from #version on) and the
         * two vertex shaders. [motion] as set ([Wallpaper.Settings.motion]).
         */
        class Painted(val scene: Wallpaper.Scene, val sources: Sources, val motion: Boolean, line: String, gain: Float) : Loaded(line, gain)

        class Picture(val bitmap: Bitmap, val panorama: Boolean, val frame: Wallpaper.Frame, val ambient: FloatArray, line: String, gain: Float) : Loaded(line, gain)
    }

    /** The newest result; [WallpaperGl] uploads it when it changes. Null until the first [request]. */
    @Volatile var loaded: Loaded? = null
        private set

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "PocketXR-wallpaper").also { it.priority = Thread.MIN_PRIORITY + 1 } }
    @Volatile private var wanted: Wallpaper.Settings? = null

    /** A scene's shader sources: the same text the PC preview tool (tools/wallpaper-preview) puts together. */
    class Sources(val liveVertex: String, val bakeVertex: String, val live: String, val bakeSky: String, val bakeRidges: String)

    /** The last scene's sources, kept so the brightness or Motion can change without reading them again. */
    private var sources: Pair<Wallpaper.Scene, Sources>? = null
    private var picture: Pair<Long, Bitmap>? = null

    /** Makes [settings]' wallpaper, unless it is what is shown already; the newest request wins. */
    fun request(context: Context, settings: Wallpaper.Settings) {
        if (settings == wanted) return
        wanted = settings
        val app = context.applicationContext
        worker.execute {
            if (wanted != settings) return@execute
            val made = runCatching { make(app, settings) }.getOrElse { e ->
                Loaded.None("wallpaper: ${settings.scene.key} not made (${e.javaClass.simpleName}: ${e.message}); the room shows instead")
            }
            if (wanted == settings) {
                loaded = made
                Log.i(TAG, made.line)
            }
        }
    }

    /** The 2048 x 1024 pictures 1.6.37 to 1.6.84 painted into the cache, deleted once (up to 16 MB). */
    private var oldCacheCleared = false

    private fun make(context: Context, s: Wallpaper.Settings): Loaded {
        if (!oldCacheCleared) {
            oldCacheCleared = true
            runCatching { File(context.cacheDir, "wallpaper").listFiles()?.filter { it.name.endsWith(".rgba16f") }?.forEach { it.delete() } }
        }
        val gain = Wallpaper.brightness(s.brightness) / 100f
        return when {
            s.scene == Wallpaper.Scene.NONE -> Loaded.None(Wallpaper.line(s))
            s.scene == Wallpaper.Scene.PICTURE -> pictureOf(context, s, gain)
            else -> {
                val start = SystemClock.uptimeMillis()
                val src = sources?.takeIf { it.first == s.scene }?.second ?: sourcesOf(context, s.scene)
                sources = s.scene to src
                Loaded.Painted(s.scene, src, s.motion, Wallpaper.line(s) + "; its shader read in ${SystemClock.uptimeMillis() - start} ms", gain)
            }
        }
    }

    /** [scene]'s three fragment shaders: common.glsl, the scene's own file, and each pass's main, after #version. */
    fun sourcesOf(context: Context, scene: Wallpaper.Scene): Sources {
        fun read(name: String) = context.assets.open("wallpaper/$name").bufferedReader().use { it.readText() }
        val body = read("common.glsl") + "\n" + read("${scene.shader}.glsl") + "\n"
        fun program(main: String) = "#version 300 es\n" + body + read(main)
        return Sources(read("live.vert"), read("bake.vert"), program("main_live.glsl"), program("main_bake_sky.glsl"), program("main_bake_ridges.glsl"))
    }

    private fun pictureOf(context: Context, s: Wallpaper.Settings, gain: Float): Loaded {
        val file = pictureFile(context)
        if (!file.exists()) return Loaded.None(Wallpaper.line(s) + "; no picture saved, so the room shows")
        val bmp = picture?.takeIf { it.first == file.lastModified() }?.second
            ?: BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 })
            ?: return Loaded.None(Wallpaper.line(s) + "; the saved picture could not be read")
        picture = file.lastModified() to bmp
        val panorama = Wallpaper.isPanorama(bmp.width, bmp.height)
        val frame = Wallpaper.frame(bmp.width, bmp.height, s.pictureDeg)
        val what = "${bmp.width}x${bmp.height}, " + if (panorama) "a 360 panorama all around" else "a screen ahead %.0f by %.0f degrees".format(java.util.Locale.ROOT, frame.widthDeg, frame.heightDeg)
        return Loaded.Picture(bmp, panorama, frame, ambientOf(bmp), Wallpaper.line(s, what), gain)
    }

    /** The picture's average colour, darker: the light around a framed picture, so it seems to light the space. */
    private fun ambientOf(bmp: Bitmap): FloatArray {
        val small = Bitmap.createScaledBitmap(bmp, 16, 16, true)
        var r = 0f
        var g = 0f
        var b = 0f
        for (y in 0 until 16) for (x in 0 until 16) {
            val p = small.getPixel(x, y)
            r += (p shr 16 and 255) / 255f
            g += (p shr 8 and 255) / 255f
            b += (p and 255) / 255f
        }
        if (small !== bmp) small.recycle()
        val k = AMBIENT / 256f
        // Never black: the room would show through around the picture.
        val floor = Wallpaper.Live.FLOOR
        return floatArrayOf(maxOf(r * k, floor), maxOf(g * k, floor), maxOf(b * k, floor))
    }

    /** How much of the picture's average colour lights the space around it. */
    private const val AMBIENT = 0.3f

    fun pictureFile(context: Context): File = File(File(context.filesDir, "wallpaper"), "picture.jpg")

    /**
     * The saved picture, small (about 512 pixels wide), for its tile on the phone, and whether it is a panorama; null
     * while none is saved. Off the main thread. 1.6.75: moved here from Spatial windows for the Wallpaper screen.
     */
    fun pictureThumb(context: Context): Pair<Bitmap, Boolean>? {
        val f = pictureFile(context)
        if (!f.exists()) return null
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(f.path, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 512) sample *= 2
        val bmp = android.graphics.BitmapFactory.decodeFile(f.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        return bmp to Wallpaper.isPanorama(bounds.outWidth, bounds.outHeight)
    }

    /**
     * Copies the picture at [uri] (the photo picker's) into the app's own files, at most [MAX_SIDE] pixels on its longer
     * side (its orientation applied), so the Space can read it at any time. Off the main thread. Returns its size and
     * whether it is a panorama, for the phone's line, or throws.
     */
    fun savePicture(context: Context, uri: Uri): Pair<Int, Int> {
        val max = MAX_SIDE
        val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            val w = info.size.width
            val h = info.size.height
            val k = minOf(1f, max.toFloat() / maxOf(w, h))
            if (k < 1f) decoder.setTargetSize((w * k).toInt().coerceAtLeast(1), (h * k).toInt().coerceAtLeast(1))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.memorySizePolicy = ImageDecoder.MEMORY_POLICY_LOW_RAM
        }
        val file = pictureFile(context)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "picture.tmp")
        tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        tmp.renameTo(file)
        val size = bmp.width to bmp.height
        bmp.recycle()
        // The next request reads the new file.
        picture = null
        wanted = null
        return size
    }

    /**
     * Your picture's longest side, pixels. Unreleased (Crr66, test 12: "I supplied an 8K panorama but you take over only
     * 4K"): 8192, was 4096. A panorama of 8192 by 4096 is 23 pixels a degree (4096 wide was 11; the glasses show about 43
     * at 1920 across 44 degrees). Its texture is 128 MB instead of 32, plus a third for mipmaps; a phone whose largest
     * texture is smaller still gets it scaled to that ([WallpaperGl]). A picture saved before is not made bigger: choose it
     * again.
     */
    const val MAX_SIDE = 8192
}
