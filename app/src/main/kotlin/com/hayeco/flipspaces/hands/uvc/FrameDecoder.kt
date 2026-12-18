package com.hayeco.flipspaces.hands.uvc

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import com.hayeco.flipspaces.core.hands.DetectionScale
import com.hayeco.flipspaces.core.uvc.MjpegTableInserter
import com.hayeco.flipspaces.core.uvc.ReuseShelf
import com.hayeco.flipspaces.core.uvc.UvcChoice
import com.hayeco.flipspaces.core.uvc.UvcFormatKind
import com.hayeco.flipspaces.core.uvc.UvcVideoFrame
import com.hayeco.flipspaces.core.uvc.XrealUltraCamera
import com.hayeco.flipspaces.core.uvc.YuvConverter
import java.io.Closeable

/**
 * Turns UVC frames into Bitmaps for MediaPipe, shrunk with DetectionScale (1920x1080 becomes
 * 960x540). MJPEG and YUV decoders reuse one Bitmap: the result is valid until the next
 * [decode] call, so take a copy to keep it.
 */
interface FrameDecoder : Closeable {
    fun decode(frame: UvcVideoFrame): Bitmap?

    /**
     * As [decode]; with [picture] false an H.264 or HEVC frame is still decoded (the next ones need it) but not turned
     * into a picture, and null comes back. Others decode as usual.
     */
    fun decode(frame: UvcVideoFrame, picture: Boolean): Bitmap? = decode(frame)

    /**
     * True for H.264 and HEVC, whose frames depend on earlier ones: every frame must be decoded,
     * in order, so none can be skipped as stale before decoding.
     */
    val needsEveryFrame: Boolean get() = false

    /**
     * Gives back a picture [decode] returned, once nothing uses it any more, so the next frame can be drawn into it
     * (the H.264 and HEVC decoder keeps a few, [ReuseShelf]). Others ignore it.
     */
    fun recycle(bitmap: Bitmap) = Unit

    /** What the decoder saw since it started, for the log; null when there is nothing to say. */
    fun statsLine(): String? = null

    override fun close() = Unit

    companion object {
        fun forChoice(choice: UvcChoice, xrealUltra: Boolean = false): FrameDecoder {
            val w = choice.frame.width
            val h = choice.frame.height
            return when {
                xrealUltra -> UltraDecoder()
                choice.format.kind == UvcFormatKind.MJPEG -> MjpegDecoder(w, h)
                choice.format.fourcc == "YUY2" -> YuvDecoder(w, h, nv12 = false)
                choice.format.fourcc == "NV12" -> YuvDecoder(w, h, nv12 = true)
                choice.format.kind == UvcFormatKind.H264 || choice.format.fourcc == "H264" -> CodecDecoder(MediaFormat.MIMETYPE_VIDEO_AVC, w, h, ::avcKeyframe)
                choice.format.fourcc == "HEVC" || choice.format.fourcc == "H265" -> CodecDecoder(MediaFormat.MIMETYPE_VIDEO_HEVC, w, h) { d, n -> com.hayeco.flipspaces.core.uvc.HevcNal.isKeyframe(d, n) }
                else -> throw IllegalArgumentException("No decoder for ${choice.format.label}")
            }
        }
    }
}

private class MjpegDecoder(width: Int, height: Int) : FrameDecoder {
    private val tables = MjpegTableInserter()
    private val options = BitmapFactory.Options().apply {
        inSampleSize = DetectionScale.sampleSize(width, height)
        inPreferredConfig = Bitmap.Config.ARGB_8888
        inMutable = true
    }

    override fun decode(frame: UvcVideoFrame): Bitmap? {
        val jpeg = tables.fix(frame.data, frame.size)
        val bitmap = try {
            BitmapFactory.decodeByteArray(jpeg.data, 0, jpeg.length, options)
        } catch (_: IllegalArgumentException) {
            // The reused bitmap no longer fits (the stream changed size): decode into a new one.
            options.inBitmap = null
            BitmapFactory.decodeByteArray(jpeg.data, 0, jpeg.length, options)
        }
        // Decode the next frame into the same pixels instead of a new 2 MB bitmap.
        if (bitmap != null) options.inBitmap = bitmap
        return bitmap
    }
}

private class YuvDecoder(private val width: Int, private val height: Int, private val nv12: Boolean) : FrameDecoder {
    private val step = DetectionScale.sampleSize(width, height)
    private val pixels = IntArray((width / step) * (height / step))
    private val bitmap = Bitmap.createBitmap(width / step, height / step, Bitmap.Config.ARGB_8888)

    override fun decode(frame: UvcVideoFrame): Bitmap? {
        val argb = if (nv12) {
            YuvConverter.nv12ToArgb(frame.data, width, height, step, pixels)
        } else {
            YuvConverter.yuy2ToArgb(frame.data, width, height, step, pixels)
        }
        bitmap.setPixels(argb, 0, width / step, 0, 0, width / step, height / step)
        return bitmap
    }
}

/**
 * H.264 or HEVC frame based streams through MediaCodec, which uses the phone's hardware
 * decoder. Frames carry their parameter sets in band (Annex B), so no codec config is set.
 */
/** Whether an H.264 access unit (Annex B) holds an IDR slice (NAL type 5). */
private fun avcKeyframe(data: ByteArray, size: Int): Boolean {
    var i = 0
    val end = minOf(size, data.size)
    while (i + 3 < end) {
        if (data[i].toInt() == 0 && data[i + 1].toInt() == 0 && data[i + 2].toInt() == 1) {
            if (data[i + 3].toInt() and 0x1F == 5) return true
            i += 3
        } else {
            i++
        }
    }
    return false
}

private class CodecDecoder(
    mime: String,
    private val width: Int,
    private val height: Int,
    private val keyframe: (ByteArray, Int) -> Boolean,
) : FrameDecoder {
    override val needsEveryFrame: Boolean get() = true

    // 8 December 2026 (XREAL Eye, Find N5): about 1 in 10 kept pictures were grey blocks. A frame the codec had no input
    // buffer for within 10 ms was dropped without a word, and every picture after it, until a keyframe, was decoded
    // from a missing one. Now the wait is longer, and after a missing frame the pictures are held back (by their
    // timestamps, as the codec answers several frames late) until a keyframe, or [MAX_HELD_BACK_FRAMES].
    private var waitingForKey = false
    private var heldInARow = 0
    private val brokenPts = HashSet<Long>()
    private var fed = 0L
    private var notFed = 0L
    private var gaps = 0L
    private var heldBack = 0L
    private var keyframes = 0L
    private var lastKeyAt = -1L
    private var keyInterval = -1L
    private var gaveUp = 0L

    // A frame that never reached the codec. Only the decoder's own misses count: the stream's broken-frame count comes
    // up to a second late, and acting on it would hold back good pictures after a keyframe that came in that second.
    private fun gap() {
        gaps++
        waitingForKey = true
        heldInARow = 0
    }

    override fun statsLine(): String =
        "Decoder: $fed frames fed, $notFed with no input buffer, $gaps gaps, $heldBack pictures held back for a keyframe" +
            (if (gaveUp > 0) " ($gaveUp waits given up)" else "") +
            ", $keyframes keyframes" + (if (keyInterval > 0) ", the last $keyInterval frames apart" else "")

    private val codec = MediaCodec.createDecoderByType(mime).apply {
        val format = MediaFormat.createVideoFormat(mime, width, height)
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        configure(format, null, null, 0)
        start()
    }
    private val info = MediaCodec.BufferInfo()
    private var ptsUs = 0L

    // XREAL Eye test build (1 December 2026): the plane copies, the pixel array and a few pictures are reused; a new
    // set for every frame was about 7 MB, 230 to 390 MB a second with the Eye's HEVC.
    private var yb = ByteArray(0)
    private var ub = ByteArray(0)
    private var vb = ByteArray(0)
    private var argb = IntArray(0)
    private val pictures = ReuseShelf<Bitmap>(maxKept = 4)

    override fun recycle(bitmap: Bitmap) {
        if (!bitmap.isRecycled && bitmap.isMutable) pictures.give(bitmap)
    }

    private fun planeCopy(old: ByteArray, plane: java.nio.ByteBuffer): ByteArray {
        val n = plane.remaining()
        val out = if (old.size >= n) old else ByteArray(n)
        plane.get(out, 0, n)
        return out
    }

    override fun decode(frame: UvcVideoFrame): Bitmap? = decode(frame, picture = true)

    override fun decode(frame: UvcVideoFrame, picture: Boolean): Bitmap? {
        val input = codec.dequeueInputBuffer(INPUT_WAIT_US)
        if (input >= 0) {
            val buffer = codec.getInputBuffer(input) ?: return null
            buffer.clear()
            if (frame.size > buffer.capacity()) {
                codec.queueInputBuffer(input, 0, 0, ptsUs, 0)
                notFed++
                gap()
                return null
            }
            buffer.put(frame.data, 0, frame.size)
            ptsUs += 33_333
            if (keyframe(frame.data, frame.size)) {
                keyframes++
                if (lastKeyAt >= 0) keyInterval = fed - lastKeyAt
                lastKeyAt = fed
                waitingForKey = false
            } else if (waitingForKey) {
                if (++heldInARow > MAX_HELD_BACK_FRAMES) {
                    waitingForKey = false
                    gaveUp++
                } else {
                    if (brokenPts.size > 256) brokenPts.clear()
                    brokenPts += ptsUs
                }
            }
            fed++
            codec.queueInputBuffer(input, 0, frame.size, ptsUs, 0)
        } else {
            notFed++
            gap()
        }
        var latest: Bitmap? = null
        while (true) {
            val output = codec.dequeueOutputBuffer(info, 2_000)
            if (output < 0) break
            if (brokenPts.remove(info.presentationTimeUs)) {
                heldBack++
                codec.releaseOutputBuffer(output, false)
                continue
            }
            if (!picture) {
                codec.releaseOutputBuffer(output, false)
                continue
            }
            codec.getOutputImage(output)?.use { image ->
                val step = DetectionScale.sampleSize(image.width, image.height)
                val (y, u, v) = image.planes
                yb = planeCopy(yb, y.buffer)
                ub = planeCopy(ub, u.buffer)
                vb = planeCopy(vb, v.buffer)
                val ow = image.width / step
                val oh = image.height / step
                if (argb.size < ow * oh) argb = IntArray(ow * oh)
                YuvConverter.planarToArgb(
                    y = yb, yOffset = 0, yRowStride = y.rowStride,
                    u = ub, uOffset = 0, v = vb, vOffset = 0,
                    uvRowStride = u.rowStride, uvPixelStride = u.pixelStride,
                    width = image.width, height = image.height, step = step, out = argb,
                )
                // Only the newest decoded picture goes on; an older one from this same call goes back first.
                latest?.let { recycle(it) }
                val picture = pictures.take { it.width == ow && it.height == oh && !it.isRecycled }
                    ?: Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888)
                picture.setPixels(argb, 0, ow, 0, 0, ow, oh)
                latest = picture
            }
            codec.releaseOutputBuffer(output, false)
        }
        return latest
    }

    private companion object {
        /** 8 December 2026: 30 ms (was 10); a frame that still finds no buffer is counted and held back as a gap. */
        const val INPUT_WAIT_US = 30_000L

        /**
         * The longest a run of pictures is held back waiting for a keyframe after a missing frame: an encoder that sends
         * keyframes only at the start would otherwise stop the pictures for good.
         */
        const val MAX_HELD_BACK_FRAMES = 30
    }

    override fun close() {
        runCatching { codec.stop() }
        codec.release()
    }
}

/**
 * 1.6.9: the XREAL Air 2 Ultra's grey tracking cameras ([XrealUltraCamera]): only camera 0's frames are used (the
 * other camera's come in between and are skipped), unscrambled into a 480x640 grey picture and drawn as ARGB for
 * MediaPipe. Untested on the Ultra: the project has none.
 */
private class UltraDecoder : FrameDecoder {
    private val grey = ByteArray(XrealUltraCamera.PICTURE_BYTES)
    private val other = ByteArray(XrealUltraCamera.PICTURE_BYTES)
    private val pixels = IntArray(XrealUltraCamera.PICTURE_BYTES)
    private val bitmap = Bitmap.createBitmap(XrealUltraCamera.OUT_WIDTH, XrealUltraCamera.OUT_HEIGHT, Bitmap.Config.ARGB_8888)

    /** 1.6.11: when the telemetry doesn't give the byte order, the first frames vote by [XrealUltraCamera.smoothness]. */
    private var swapVotes = 0
    private var plainVotes = 0
    private var swapped: Boolean? = null

    override fun decode(frame: UvcVideoFrame): Bitmap? {
        if (XrealUltraCamera.cameraOf(frame.data, frame.size) != XrealUltraCamera.CAMERA_0) return null
        val order = XrealUltraCamera.pairSwapped(frame.data, frame.size) ?: swapped ?: vote(frame) ?: return null
        if (!XrealUltraCamera.descramble(frame.data, frame.size, grey, camera0 = true, swapped = order)) return null
        for (i in grey.indices) {
            val v = grey[i].toInt() and 0xFF
            pixels[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        bitmap.setPixels(pixels, 0, XrealUltraCamera.OUT_WIDTH, 0, 0, XrealUltraCamera.OUT_WIDTH, XrealUltraCamera.OUT_HEIGHT)
        return bitmap
    }

    /** One frame's vote; the order once 5 frames agree more one way than the other (or after 9), else null. */
    private fun vote(frame: UvcVideoFrame): Boolean? {
        XrealUltraCamera.descramble(frame.data, frame.size, grey, camera0 = true, swapped = true)
        XrealUltraCamera.descramble(frame.data, frame.size, other, camera0 = true, swapped = false)
        val s = XrealUltraCamera.smoothness(grey)
        val p = XrealUltraCamera.smoothness(other)
        if (s < p) swapVotes++ else plainVotes++
        com.hayeco.flipspaces.Log.i("FlipSpacesHands", "Ultra byte order vote: pair-swapped $s, as sent $p (lower is smoother)")
        if (swapVotes >= 5 || plainVotes >= 5 || swapVotes + plainVotes >= 9) {
            swapped = swapVotes >= plainVotes
            com.hayeco.flipspaces.Log.i("FlipSpacesHands", "Ultra byte order: ${if (swapped == true) "pair-swapped" else "as sent"} ($swapVotes to $plainVotes)")
        }
        return swapped
    }
}
