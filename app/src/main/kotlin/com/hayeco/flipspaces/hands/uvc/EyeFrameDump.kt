package com.hayeco.flipspaces.hands.uvc

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import com.hayeco.flipspaces.Log
import java.io.File
import java.util.Locale

/**
 * Pictures from the glasses camera for measuring where hands sit in it (XREAL Eye, 8 December 2026: hands held at a
 * comfortable height keep getting "Hand low in the camera"). Off unless a file named `capture` is put in the
 * `eye-camera` folder of the app's external files (`adb shell touch .../files/eye-camera/capture`); then the upright
 * decoded frame is kept as a JPEG every [EVERY_MS], at most [KEEP] files, oldest replaced. A file named `tall` in the same
 * folder streams the Eye's 2048x1512 mode instead of 1920x1080 ([com.hayeco.flipspaces.core.uvc.XrealEyeCamera.choose]),
 * read when a stream starts, and a file named `hevc` streams HEVC 1920x1080 instead of MJPEG. A number in a file named `backlight` or `brightness` there overrides the Eye's exposure
 * ([EyeExposure]).
 */
object EyeFrameDump {
    private const val DIR = "eye-camera"
    private const val EVERY_MS = 2_000L
    private const val CHECK_EVERY_MS = 1_000L
    private const val KEEP = 40

    @Volatile private var capturing = false
    private var checkedAtMs = Long.MIN_VALUE / 2
    private var savedAtMs = Long.MIN_VALUE / 2
    private var n = 0

    private fun dir(context: Context): File = File(context.getExternalFilesDir(null) ?: context.filesDir, DIR)

    /** A whole number written in the file [name] of the Eye camera folder, or null (no file, or no number in it). */
    fun number(context: Context, name: String): Int? =
        runCatching { File(dir(context), name).takeIf { it.isFile }?.readText()?.trim()?.toIntOrNull() }.getOrNull()

    /** Whether the switch file [name] is there. */
    fun flag(context: Context, name: String): Boolean = runCatching { File(dir(context), name).exists() }.getOrDefault(false)

    /** Whether the `tall` switch file is there. */
    fun tall(context: Context): Boolean = flag(context, "tall")

    /** Called with each decoded frame on the detection thread; copies one now and then while `capture` is there. */
    fun offer(context: Context, frame: Bitmap, rotation: Int) {
        val now = SystemClock.uptimeMillis()
        if (now - checkedAtMs >= CHECK_EVERY_MS) {
            checkedAtMs = now
            capturing = runCatching { File(dir(context), "capture").exists() }.getOrDefault(false)
        }
        if (!capturing || now - savedAtMs < EVERY_MS) return
        savedAtMs = now
        val upright = runCatching {
            if (rotation == 0) frame.copy(Bitmap.Config.ARGB_8888, false)
            else Bitmap.createBitmap(frame, 0, 0, frame.width, frame.height, Matrix().apply { postRotate(rotation.toFloat()) }, true)
        }.getOrNull() ?: return
        val index = n++ % KEEP
        Thread({
            runCatching {
                val d = dir(context).apply { mkdirs() }
                d.listFiles { f -> f.name.startsWith("frame-%02d-".format(Locale.ROOT, index)) }?.forEach { it.delete() }
                val name = "frame-%02d-%dx%d-%d.jpg".format(Locale.ROOT, index, upright.width, upright.height, System.currentTimeMillis())
                File(d, name).outputStream().use { upright.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                Log.i("FlipSpacesHands", "Camera frame kept: $DIR/$name")
            }.onFailure { Log.w("FlipSpacesHands", "Camera frame not kept: ${it.message}") }
            upright.recycle()
        }, "EyeFrameDump").start()
    }
}
