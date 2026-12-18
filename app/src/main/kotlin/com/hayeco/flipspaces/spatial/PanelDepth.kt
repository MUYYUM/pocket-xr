package com.hayeco.flipspaces.spatial

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES30
import android.os.SystemClock
import com.hayeco.depthcore.DepthLite
import com.hayeco.depthcore.DepthModel
import com.hayeco.depthcore.DepthRefine
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.core.spatial.DepthGuard
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ArrayBlockingQueue

/**
 * Live 2D to 3D for the focused window (AI 3D, on from 1.6.15, off from the Control Center): the window's picture is read
 * back small, Depth-Anything-V2-Small (INT8, 224 x 126) turns it into relative depth, [DepthRefine] smooths it along the picture's
 * edges and flattens text, and the result goes to the window's shader as an 8-bit texture. Each eye then samples the
 * picture shifted horizontally by its depth (nearer content further apart), the same warp the desktop prototype
 * (depth3d/prototype.py) and the demo APK use.
 *
 * GL thread only for the readback and the upload; inference runs on one background thread, and while it is busy only
 * the newest picture is kept, so a slow run drops frames instead of queueing them.
 *
 * 1.6.20: two depth textures per window and the shader fades from the old map to the new one over [Params.fadeMs], so a
 * new map no longer pops in at 6-8 Hz, and a scene cut eases over a shorter fade. The refine reuses its buffers
 * ([DepthRefine.Scratch]) — it used to allocate about 13 MB per map, which made the phone pause every second or two.
 *
 * 1.6.22/1.6.23: no allocation per map at all (the model's input bitmap, the readback's pixels and the row scratch are
 * reused), a picture with no text skips the refine's second pass, the worker is asked before the period is spent, and the
 * log line splits inference from refine.
 *
 * 1.6.34: the map is a keyframe — 322 x 182 costs the phone about 440 ms, so about 2.5 maps a second — and between
 * keyframes a motion field carries it along with the picture: the window is read back tiny (96 x 48) on the GL thread
 * every other frame, 8 x 8 blocks are matched against the frame before (±6 px, a 4 x 4 SAD each), and the shifts
 * accumulate from the keyframe's own picture onwards. The shader then samples the map at `uv - shift`, so an edge keeps
 * its depth while it moves, at the render's 60 Hz. A block whose best match is poor (new content, a cut) eases its shift
 * back to none instead of jumping, and every new map publishes at the shift its own picture already had, so the warp does
 * not step when the map is replaced.
 *
 * 1.6.36: before the ONNX CPU session, [DepthLite] is tried — the same network through LiteRT's GPU delegate, which runs
 * on the phone's Adreno instead of its four busy cores. A refusal or a fault falls back to the ONNX path, and the log's
 * "model:" line says which one is running. Measured on the test phone: 224x126 infer 25 ms (CPU 62), so about 10 maps a
 * second with the refine.
 *
 * 1.6.37: the GPU session follows the detail step — Fast (224x126) and Balanced (280x154) have GPU exports and run on
 * the Adreno; Fine (322x182) has none and stays on the ONNX CPU session. A size whose GPU program will not build is
 * remembered, so the load is not retried for it on every map.
 *
 * 1.6.38: two more levers for the rate. The fp16 exports are tried first (the Adreno's OpenCL runs them about twice as
 * fast, and a driver that refuses one falls back to fp32). And a GPU map is refined at the model's own resolution
 * ([DepthRefine.refineLow]) and up-sampled by the shader, so the CPU side of a map drops from the refine's 45 ms at the
 * readback's resolution to a few milliseconds — the phone then sustains 30 Hz maps at Balanced, which is what the rate
 * steps from 1.6.38 ask for.
 */
internal class PanelDepth(private val context: Context) {

    companion object {
        private const val TAG = "FlipSpaces/Depth3d"
        /**
         * 1.6.33: the model's input, up from 224x126. Its output is 14 * floor(side / 14) and these two are multiples of
         * 14 (23 and 13), so the map comes out exactly 322x182. Both sides are multiples of 14 for that reason.
         *
         * 224x126 put a portrait app's face — about a third of a landscape window — at some 70 pixels wide, and what came
         * back was a smooth dome: on the glasses, a face had no depth of its own and its outline doubled when warped. A
         * 322x182 input gives that face about 100 pixels and the same photo a visibly sharper map at 72 ms a frame here
         * (measured on a desktop CPU; the phone runs this one at about 2.7x that).
         */
        const val MODEL_W = 280
        const val MODEL_H = 154

        /** 1.6.20: a map this different from the last is a scene cut, and fades in [CUT_FADE] of the usual time. */
        private const val CUT = 0.18f
        private const val CUT_FADE = 0.35f

        /**
         * 1.6.34: the motion field's grid. 96 x 48 is small enough to read back every other frame (a 18 KB readback) and
         * to match 12 x 6 blocks of 8 x 8 pixels in about a millisecond, and fine enough for a shift that is
         * interpolated in the shader.
         */
        const val MOTION_W = 96
        const val MOTION_H = 48

        /** 1.6.34: the readback's block size and grid (the shader divides by these), its search radius, and the shift cap.
         * 1.6.43: the blocks are 6 x 6 now, so the grid is 16 x 8 instead of 12 x 6 — a captured frame showed the depth
         * edges sitting about 2 map pixels off the picture's, and the coarsest part of the carry was the motion grid: a
         * block's shift covers the whole block, so an edge inside it could be up to half a block (4 px) from where the
         * content actually is. The SAD taps are every 3 px now (a 3 x 3 over a 6 x 6 block) instead of every 2 (4 x 4 over
         * 8 x 8), which keeps the matching cost about the same. */
        private const val CELL = 6
        const val COLS = MOTION_W / CELL
        const val ROWS = MOTION_H / CELL
        private const val SEARCH = 6
        private const val MAX_SHIFT = 48f

        /** 1.6.34: at most one motion step this often (ms), and the mean SAD (0 to 255) above which a block is new content.
         * 1.6.42: 26 was too loose — a flat area matched almost anything within the window, and a block flipped between
         * matched and not from frame to frame, which read as a block whose depth jumped. 18 keeps a match to a real edge. */
        private const val MOTION_MS = 20L
        private const val SAD_OK = 18

        /** 1.6.34: a shift is stored as 16 bits, 1/64 of a grid pixel each way: 0.3 px at 1920, and no drift over a second. */
        private const val SHIFT_SCALE = 64f

        /**
         * 1.6.35: the model's name for a size, one export each (the graph is built for a fixed input). Both sides are
         * multiples of 14, so the map comes back exactly that size. Measured on the test phone (4 threads, INT8, nothing
         * else running): 140x84 24 ms, 196x112 47 ms, 224x126 62 ms, 280x154 95 ms, 322x182 128 ms a map.
         */
        private fun asset(w: Int, h: Int) = "dav2s_${w}x${h}_int8.onnx"

        /** Mean absolute difference of two 8-bit maps, normalized to [0, 1]. */
        internal fun meanDiff(a: ByteArray, b: ByteArray): Float {
            if (a.isEmpty() || a.size != b.size) return 0f
            var sum = 0L
            for (i in a.indices) sum += kotlin.math.abs((a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF))
            return sum.toFloat() / (a.size * 255f)
        }

        internal fun isSceneCut(a: ByteArray, b: ByteArray): Boolean =
            a.isNotEmpty() && a.size == b.size && meanDiff(a, b) > CUT

        /** O(N) 256-bin histogram p55 convergence depth clamped to [0.35, 0.62]. */
        internal fun estimateConvergence(depth8: ByteArray): Float {
            if (depth8.isEmpty()) return 0.5f
            val hist = IntArray(256)
            for (b in depth8) hist[b.toInt() and 0xFF]++
            val target = (depth8.size * 55) / 100
            var acc = 0
            for (v in 0..255) {
                acc += hist[v]
                if (acc > target) return (v / 255f).coerceIn(0.35f, 0.62f)
            }
            return 0.5f
        }

        /** 2.7.0: 完整包含窗口画面的等比 Fit-Inside 映射范围 [p0, q0, p1, q1]，供模型输入与着色器精确互逆采样。 */
        internal fun fitInsideCrop(texW: Int, texH: Int, modelW: Int, modelH: Int): FloatArray {
            if (texW <= 0 || texH <= 0 || modelW <= 0 || modelH <= 0) {
                return floatArrayOf(0f, 0f, 1f, 1f)
            }
            val ar = modelW.toFloat() / modelH
            val war = texW.toFloat() / texH
            return if (war < ar) {
                val scaleX = (war / ar).coerceIn(0.15f, 1f)
                val p0 = (1f - scaleX) * 0.5f
                floatArrayOf(p0, 0f, 1f - p0, 1f)
            } else {
                val scaleY = (ar / war).coerceIn(0.15f, 1f)
                val q0 = (1f - scaleY) * 0.5f
                floatArrayOf(0f, q0, 1f, 1f - q0)
            }
        }

        /** 排除 fit-inside 留白与上下 12% 影院黑边 / 左右 6% 边缘的自适应 p55 收敛面。 */
        internal fun estimateConvergence(depth8: ByteArray, w: Int, h: Int, crop: FloatArray? = null): Float {
            if (w < 16 || h < 16 || w * h != depth8.size) return estimateConvergence(depth8)
            val u0 = crop?.getOrNull(0)?.coerceIn(0f, 0.9f) ?: 0f
            val v0 = crop?.getOrNull(1)?.coerceIn(0f, 0.9f) ?: 0f
            val u1 = crop?.getOrNull(2)?.coerceIn(u0 + 0.05f, 1f) ?: 1f
            val v1 = crop?.getOrNull(3)?.coerceIn(v0 + 0.05f, 1f) ?: 1f
            val uw = u1 - u0
            val vh = v1 - v0
            val y0 = ((v0 + vh * 0.12f) * h).toInt().coerceIn(0, h - 1)
            val y1 = ((v0 + vh * 0.88f) * h).toInt().coerceIn(y0 + 1, h)
            val x0 = ((u0 + uw * 0.06f) * w).toInt().coerceIn(0, w - 1)
            val x1 = ((u0 + uw * 0.94f) * w).toInt().coerceIn(x0 + 1, w)
            val hist = IntArray(256)
            var count = 0
            for (y in y0 until y1) {
                val row = y * w
                for (x in x0 until x1) {
                    hist[depth8[row + x].toInt() and 0xFF]++
                    count++
                }
            }
            if (count <= 0) return 0.5f
            val target = (count * 55) / 100
            var acc = 0
            for (v in 0..255) {
                acc += hist[v]
                if (acc > target) return (v / 255f).coerceIn(0.35f, 0.62f)
            }
            return 0.5f
        }
    }

    /**
     * 1.6.15: AI 3D's steps ([com.hayeco.flipspaces.core.spatial.Depth3d]): the time a new map takes to fade in
     * ([fadeMs]), the readback's long side ([longSide]) and how often a map is asked for ([periodMs]).
     *
     * 1.6.35: [modelW] x [modelH] is the model's input, which the detail step now moves (224x126, 280x154, 322x182).
     * Until 1.6.34 only the readback followed the step, so "Fast" cost the same inference as "Fine" and the setting was
     * mainly a picture-quality switch, not a rate one.
     */
    class Params(
        val fadeMs: Long = 180L,
        val longSide: Int = 448,
        val periodMs: Long = 167L,
        val modelW: Int = MODEL_W,
        val modelH: Int = MODEL_H,
    )

    /** Written by the GL thread each time it submits; read there and by the worker, so volatile. */
    @Volatile var params = Params()

    /** 1.6.30: when the last debug capture was written, ms. Worker thread only. */
    private var capturedAtMs = 0L

    /** 1.6.31: maps dropped because the model had nothing to say about the picture. Worker thread only, cleared every 5 s. */
    private var flatSkipped = 0

    /** GL thread: a window's two depth textures, fade, motion field, and adaptive convergence plane. */
    class DepthMap(val cur: Int, val prev: Int, val mix: Float, val disp: Int, val conv: Float)

    private class Request(
        val panelId: Int,
        val w: Int,
        val h: Int,
        val rgb: IntArray,
        val crop: FloatArray,
        val baseX: FloatArray,
        val baseY: FloatArray,
    )

    private class Result(
        val panelId: Int,
        val w: Int,
        val h: Int,
        val data: ByteArray,
        val cut: Boolean,
        val conv: Float,
        val crop: FloatArray,
        val baseX: FloatArray,
        val baseY: FloatArray,
    )

    private val queue = ArrayBlockingQueue<Request>(1)
    @Volatile private var closed = false

    @Volatile private var latest: Result? = null

    /** The worker has a picture in hand: the GL thread then skips its readback, which would only be dropped. */
    @Volatile private var busy = false

    /** The time the last map took, and when it finished, for the log line. */
    @Volatile var lastMs = 0f
        private set
    @Volatile var lastResultMs = 0L
        private set

    /** 1.6.45: the map's own size, for the guide texture the renderer keeps at the map's resolution. */
    val mapWidth: Int get() = latest?.w ?: 0
    val mapHeight: Int get() = latest?.h ?: 0

    /** 1.6.22: the last inference and the last refine alone, so the log shows where a slow map spends its time. */
    @Volatile var lastInferMs = 0L
        private set
    @Volatile var lastRefineMs = 0L
        private set

    private val thread = Thread({ work() }, "space-depth3d").apply {
        start()
    }

    // ---- GL thread ----
    private var fbo = 0
    private var colorTex = 0
    private var rw = 0
    private var rh = 0
    private val depthPbo = IntArray(2)
    private var depthPboSlot = 0
    private var depthPboPending = false
    private var pendingPanelId = -1
    private var pendingW = 0
    private var pendingH = 0
    private var pendingCrop = floatArrayOf(0f, 0f, 1f, 1f)
    private val pendingBaseX = FloatArray(COLS * ROWS)
    private val pendingBaseY = FloatArray(COLS * ROWS)
    private var lastSubmitMs = 0L

    /**
     * 1.6.47: the window's centre the last readback covered, in window UV ([u0, v0, u1, v1]) — the depth map's own part
     * of the window. Written by the GL thread, read by the renderer each frame, so volatile.
     */
    @Volatile var crop = floatArrayOf(0f, 0f, 1f, 1f)

    /** 1.6.23: the readback's converted pixels; two, so the one just sent is never overwritten, and reused per map. */
    private val readPx = arrayOf(IntArray(0), IntArray(0))
    private var readSlot = 0

    /** 1.6.20: the two depth textures, the one drawn and the one it fades from (-1: none), and the fade's clock. */
    private val depthTex = IntArray(2)
    private var depthW = 0
    private var depthH = 0
    private var shownSlot = -1
    private var prevSlot = -1
    private var shownAtMs = 0L
    private var fadeMs = 0L
    /** 1.6.26: the gap between the last maps, ms (smoothed), so [map]'s fade ends before the next one; 0 before two. */
    private var intervalMs = 0L
    private var lastMapAtMs = 0L
    private var uploadedFor = -1
    private var uploaded: Result? = null
    private var shownConv = 0.5f

    // ---- 1.6.34: the motion field (GL thread only) ----
    private var mFbo = 0
    private var mTex = 0
    private val motionPbo = IntArray(2)
    private var motionPboSlot = 0
    private var motionPboPending = false
    /** The luma of the last two motion samples, rows bottom first (the map's own rows, so y needs no flip). */
    private var luma = ByteArray(0)
    private var lumaPrev = ByteArray(0)
    private var haveLuma = false
    private var lastMotionAtMs = 0L
    private var motionTex = 0
    private var lastMotionCopiesSeen = -1L
    private var lastDepthChangeMs = 0L

    /** 2.9.0: mean normalized pixel luma change from the latest motion PBO step (1f when unknown/reset). */
    @Volatile var lastLumaDiff = 1f
        private set

    /** Accumulated motion since stream start and the base captured for the currently shown map. */
    private val totalX = FloatArray(COLS * ROWS)
    private val totalY = FloatArray(COLS * ROWS)
    private val shownBaseX = FloatArray(COLS * ROWS)
    private val shownBaseY = FloatArray(COLS * ROWS)
    private val shiftX = FloatArray(COLS * ROWS)
    private val shiftY = FloatArray(COLS * ROWS)
    private val smoothTmp = FloatArray(COLS * ROWS)

    /** The motion field as the shader reads it: RGBA8, 16 bits per axis ([SHIFT_SCALE]). */
    private var dispTex = 0
    private val dispBytes = ByteArray(COLS * ROWS * 4)
    private var dispDirty = false

    /** 1.6.34: the last motion step's time, its mean shift and the blocks it could match, for the log line. */
    @Volatile var lastMotionUs = 0L
        private set
    @Volatile var lastShiftPx = 0f
        private set
    @Volatile var lastMatched = 0
        private set
    /** 1.6.34: the largest mean shift since the log line last cleared it, so a scroll is not missed between two lines. */
    @Volatile var peakShiftPx = 0f
        private set

    /**
     * GL thread: reads the panel's picture back and asks for a new depth map once [Params.periodMs] has passed. [texId]
     * is the panel's level 0 (a `GL_TEXTURE_2D`); leaves the viewport as it found it.
     */
    fun refresh(
        panelId: Int,
        texId: Int,
        texW: Int,
        texH: Int,
        surfaceW: Int,
        surfaceH: Int,
        nowMs: Long,
        copiesSeen: Long = -1L,
        ecoMode: Boolean = false,
    ) {
        if (closed || texId == 0 || texW <= 0 || texH <= 0) return
        val p = params
        // 1.6.34 / 1.7.0: 双缓冲 PBO 异步回读运动场与深度图，消除 GL 线程同步等待 GPU 冲刷造成的卡顿。
        sampleMotion(texId, surfaceW, surfaceH, nowMs, copiesSeen, ecoMode)
        if (depthPboPending) drainDepthPbo(panelId)
        if (busy) return
        if (haveLuma && lastLumaDiff < DepthGuard.LOW_CHANGE_THRESHOLD &&
            (nowMs - lastDepthChangeMs) >= DepthGuard.effectiveStillMs(ecoMode) &&
            latest?.panelId == panelId
        ) {
            return
        }
        if (nowMs - lastSubmitMs < p.periodMs) return
        lastSubmitMs = nowMs
        // 2.7.0: 用 Fit-Inside 将整幅画面（含竖屏/超宽屏）完整送入模型并用 CLAMP_TO_EDGE 延拓边缘，
        // 使 Depth-Anything 能看到完整上下人物关系；同时 uCrop 存储与着色器 sampleDepthAt 严格互逆的区段。
        val gpu = DepthLite.has(p.modelW, p.modelH)
        val side = if (gpu) p.modelW else p.longSide
        val w = side
        val h = (side.toLong() * p.modelH / p.modelW).toInt().coerceAtLeast(1)
        val cropRect = fitInsideCrop(texW, texH, p.modelW, p.modelH)
        val p0 = cropRect[0]
        val q0 = cropRect[1]
        val p1 = cropRect[2]
        val q1 = cropRect[3]
        val sx = 1f / (p1 - p0).coerceAtLeast(1e-4f)
        val sy = 1f / (q1 - q0).coerceAtLeast(1e-4f)
        val tx = -p0 * sx
        val ty = -q0 * sy
        ensureTarget(w, h)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glViewport(0, 0, w, h)
        GLES30.glDisable(GLES30.GL_BLEND)
        val prog = GlKit.flat
        GLES30.glUseProgram(prog.id)
        GLES30.glUniformMatrix4fv(prog.mvp, 1, false, GlKit.FULL_TARGET, 0)
        val m = floatArrayOf(sx, 0f, 0f, 0f, 0f, sy, 0f, 0f, 0f, 0f, 1f, 0f, tx, ty, 0f, 1f)
        GLES30.glUniformMatrix4fv(prog.tex, 1, false, m, 0)
        GLES30.glUniform4f(prog.tint, 1f, 1f, 1f, 1f)
        GlKit.applyRow(prog, null)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glUniform1i(prog.sampler, 0)
        GlKit.drawQuad()
        // 1.7.0: 异步回读到空闲 PBO，下一帧渲染开始时零阻塞取出像素，保持 crop 与运动基准原子对齐
        val writeSlot = depthPboSlot
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, depthPbo[writeSlot])
        GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, 0)
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, surfaceW, surfaceH)
        GLES30.glEnable(GLES30.GL_BLEND)

        pendingPanelId = panelId
        pendingW = w
        pendingH = h
        pendingCrop = cropRect
        totalX.copyInto(pendingBaseX)
        totalY.copyInto(pendingBaseY)
        depthPboPending = true
        depthPboSlot = 1 - writeSlot
    }

    private fun drainDepthPbo(expectedPanelId: Int) {
        depthPboPending = false
        val readIdx = 1 - depthPboSlot
        val pboId = depthPbo[readIdx]
        val w = pendingW
        val h = pendingH
        if (pboId == 0 || w <= 0 || h <= 0 || pendingPanelId != expectedPanelId) return
        val byteSize = w * h * 4
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, pboId)
        val buf = runCatching {
            GLES30.glMapBufferRange(GLES30.GL_PIXEL_PACK_BUFFER, 0, byteSize, GLES30.GL_MAP_READ_BIT) as? ByteBuffer
        }.getOrNull()
        if (buf == null) {
            GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
            return
        }
        val px = readPx[readSlot].takeIf { it.size == w * h } ?: IntArray(w * h).also { readPx[readSlot] = it }
        readSlot = 1 - readSlot
        for (y in 0 until h) {
            val src = (h - 1 - y) * w * 4
            val dst = y * w
            for (x in 0 until w) {
                val o = src + x * 4
                val r = buf.get(o).toInt() and 0xFF
                val g = buf.get(o + 1).toInt() and 0xFF
                val b = buf.get(o + 2).toInt() and 0xFF
                px[dst + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        GLES30.glUnmapBuffer(GLES30.GL_PIXEL_PACK_BUFFER)
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
        queue.poll()
        queue.offer(
            Request(
                pendingPanelId,
                w,
                h,
                px,
                pendingCrop.copyOf(),
                pendingBaseX.copyOf(),
                pendingBaseY.copyOf(),
            ),
        )
    }

    /**
     * GL thread: the two depth textures for [panelId] and how far the newer one has faded in, or null while there is
     * none for that window. Uploads a new map.
     */
    fun map(panelId: Int, nowMs: Long): DepthMap? {
        if (closed) return null
        val r = latest ?: return null
        if (r.panelId != panelId) return null
        if (r !== uploaded) {
            upload(r, nowMs)
            uploaded = r
        }
        // 1.6.34: a motion step leaves the field in a byte array; the texture takes it here, once per frame at most.
        uploadDisp()
        if (shownSlot < 0) return null
        val cur = depthTex[shownSlot]
        if (cur == 0) return null
        val prev = if (prevSlot >= 0) depthTex[prevSlot] else 0
        // 1.6.26: the fade must end before the next map arrives. At 300 ms of smoothing and a map every 200 ms it never got
        // there: the depth drawn was always a mix of two maps, two updates old, which on a moving picture is a double,
        // smeared edge. It is also eased out, so most of the new map shows early in the fade.
        val fade = if (intervalMs > 0L) minOf(fadeMs, intervalMs * 3L / 4L) else fadeMs
        val x = if (fade <= 0L) 1f else ((nowMs - shownAtMs).toFloat() / fade).coerceIn(0f, 1f)
        val mix = 1f - (1f - x) * (1f - x)
        return DepthMap(cur, prev, mix, dispTex, shownConv)
    }

    /**
     * 1.6.34: one motion step. Reads the panel's picture back at [MOTION_W] x [MOTION_H] and matches each 8 x 8 block
     * against the sample before, adding the match to that block's shift since the shown map's picture. Also called for a
     * window that has no map yet (its shifts start over), so the shader contract is simply: shift = motion since the map.
     *
     * GL thread only; leaves the viewport, the framebuffer and the blend as it found them.
     */
    private fun sampleMotion(texId: Int, surfaceW: Int, surfaceH: Int, nowMs: Long, copiesSeen: Long, ecoMode: Boolean) {
        if (texId != motionTex) {
            // 1.6.34: another window (or a new texture): nothing accumulated here means anything for it.
            motionTex = texId
            lastMotionCopiesSeen = -1L
            lastLumaDiff = 1f
            lastDepthChangeMs = nowMs
            haveLuma = false
            motionPboPending = false
            totalX.fill(0f)
            totalY.fill(0f)
            shownBaseX.fill(0f)
            shownBaseY.fill(0f)
            shiftX.fill(0f)
            shiftY.fill(0f)
            encodeDisp()
            dispDirty = true
        }
        if (motionPboPending) {
            drainMotionPbo()
        }
        if (copiesSeen >= 0L && copiesSeen == lastMotionCopiesSeen) return
        val motionPeriodMs = if (ecoMode) 33L else MOTION_MS
        if (nowMs - lastMotionAtMs < motionPeriodMs) return
        lastMotionAtMs = nowMs
        lastMotionCopiesSeen = copiesSeen
        ensureMotionTarget()
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, mFbo)
        GLES30.glViewport(0, 0, MOTION_W, MOTION_H)
        GLES30.glDisable(GLES30.GL_BLEND)
        val prog = GlKit.flat
        GLES30.glUseProgram(prog.id)
        GLES30.glUniformMatrix4fv(prog.mvp, 1, false, GlKit.FULL_TARGET, 0)
        GLES30.glUniformMatrix4fv(prog.tex, 1, false, GlKit.IDENTITY, 0)
        GLES30.glUniform4f(prog.tint, 1f, 1f, 1f, 1f)
        GlKit.applyRow(prog, null)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
        GLES30.glUniform1i(prog.sampler, 0)
        GlKit.drawQuad()
        val writeSlot = motionPboSlot
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, motionPbo[writeSlot])
        GLES30.glReadPixels(0, 0, MOTION_W, MOTION_H, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, 0)
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, surfaceW, surfaceH)
        GLES30.glEnable(GLES30.GL_BLEND)
        motionPboPending = true
        motionPboSlot = 1 - writeSlot
    }

    private fun drainMotionPbo() {
        motionPboPending = false
        val readIdx = 1 - motionPboSlot
        val pboId = motionPbo[readIdx]
        if (pboId == 0) return
        val n = MOTION_W * MOTION_H
        val byteSize = n * 4
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, pboId)
        val buf = runCatching {
            GLES30.glMapBufferRange(GLES30.GL_PIXEL_PACK_BUFFER, 0, byteSize, GLES30.GL_MAP_READ_BIT) as? ByteBuffer
        }.getOrNull()
        if (buf == null) {
            GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
            return
        }
        if (luma.size != n) {
            luma = ByteArray(n)
            lumaPrev = ByteArray(n)
            haveLuma = false
        }
        var diffSum = 0L
        val checkDiff = haveLuma
        // Rows bottom first, as the readback's own (v = 0 first) and the depth map's: no flip for y anywhere.
        for (i in 0 until n) {
            val o = i * 4
            val r = buf.get(o).toInt() and 0xFF
            val g = buf.get(o + 1).toInt() and 0xFF
            val b = buf.get(o + 2).toInt() and 0xFF
            val yVal = (r * 77 + g * 151 + b * 28) shr 8
            luma[i] = yVal.toByte()
            if (checkDiff) diffSum += kotlin.math.abs(yVal - (lumaPrev[i].toInt() and 0xFF))
        }
        GLES30.glUnmapBuffer(GLES30.GL_PIXEL_PACK_BUFFER)
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
        if (!checkDiff) {
            haveLuma = true
            luma.copyInto(lumaPrev)
            lastLumaDiff = 1f
            lastDepthChangeMs = SystemClock.uptimeMillis()
            return
        }
        val meanDiff = diffSum.toFloat() / (n * 255f)
        lastLumaDiff = meanDiff
        if (meanDiff >= DepthGuard.LOW_CHANGE_THRESHOLD) {
            lastDepthChangeMs = SystemClock.uptimeMillis()
        }
        if (meanDiff < 0.002f) {
            lastShiftPx = 0f
            lastMatched = COLS * ROWS
            lastMotionUs = 0L
            return
        }
        val t0 = System.nanoTime()
        var matched = 0
        var sum = 0f
        for (by in 0 until ROWS) {
            val y0 = by * CELL
            val yLo = maxOf(-SEARCH, -y0)
            val yHi = minOf(SEARCH, MOTION_H - CELL - y0)
            for (bx in 0 until COLS) {
                val x0 = bx * CELL
                val xLo = maxOf(-SEARCH, -x0)
                val xHi = minOf(SEARCH, MOTION_W - CELL - x0)
                var best = Int.MAX_VALUE
                var bdx = 0
                var bdy = 0
                for (dy in yLo..yHi) {
                    for (dx in xLo..xHi) {
                        // A preference for a small shift: a flat area matches everywhere, and its depth should hold.
                        val cost = blockSad(luma, lumaPrev, x0, y0, dx, dy) + (kotlin.math.abs(dx) + kotlin.math.abs(dy)) * 2
                        if (cost < best) {
                            best = cost
                            bdx = dx
                            bdy = dy
                        }
                    }
                }
                val i = by * COLS + bx
                val sad = best - (kotlin.math.abs(bdx) + kotlin.math.abs(bdy)) * 2
                // 1.6.43: 9 taps a block now (the 3 x 3), against 16 before.
                if (sad <= SAD_OK * 9) {
                    // 1.6.34: the block was found at (x0 + bdx) in the sample before, so the content has moved back by
                    // (bdx, bdy) since: the shift the shader samples the map at.
                    totalX[i] = shownBaseX[i] + (totalX[i] - shownBaseX[i] - bdx).coerceIn(-MAX_SHIFT, MAX_SHIFT)
                    totalY[i] = shownBaseY[i] + (totalY[i] - shownBaseY[i] - bdy).coerceIn(-MAX_SHIFT, MAX_SHIFT)
                    matched++
                } else {
                    totalX[i] = shownBaseX[i] + (totalX[i] - shownBaseX[i]) * 0.85f
                    totalY[i] = shownBaseY[i] + (totalY[i] - shownBaseY[i]) * 0.85f
                }
                val rx = (totalX[i] - shownBaseX[i]).coerceIn(-MAX_SHIFT, MAX_SHIFT)
                val ry = (totalY[i] - shownBaseY[i]).coerceIn(-MAX_SHIFT, MAX_SHIFT)
                shiftX[i] = rx
                shiftY[i] = ry
                sum += kotlin.math.abs(rx)
            }
        }
        lastMotionUs = (System.nanoTime() - t0) / 1000L
        lastShiftPx = sum / (COLS * ROWS)
        if (lastShiftPx > peakShiftPx) peakShiftPx = lastShiftPx
        lastMatched = matched
        luma.copyInto(lumaPrev)
        // 1.6.51: one block's bad match must not tear the depth: the field is smoothed over its 3x3 neighbourhood
        // before it is encoded. Measured on real video (the glasses owner's recording, 96x48 grid, this match):
        // about a third of the block borders had a step over 2 px — each step drags the depth map apart there, and
        // at full strength that read as "the picture bends". A moving picture's real motion is a whole-field shift
        // (the smoothing does not touch it); the tears are the local matches the smoothing removes.
        smoothField(shiftX)
        smoothField(shiftY)
        encodeDisp()
        dispDirty = true
    }

    /** 1.6.51: a 3x3 box over the field, reflect at the borders (the field is COLS x ROWS blocks). */
    private fun smoothField(f: FloatArray) {
        val tmp = smoothTmp
        for (y in 0 until ROWS) {
            for (x in 0 until COLS) {
                var s = 0f
                var n = 0
                for (dy in -1..1) {
                    val yy = (y + dy).coerceIn(0, ROWS - 1)
                    for (dx in -1..1) {
                        val xx = (x + dx).coerceIn(0, COLS - 1)
                        s += f[yy * COLS + xx]
                        n++
                    }
                }
                tmp[y * COLS + x] = s / n
            }
        }
        tmp.copyInto(f)
    }

    /** 1.6.34: the sum of |a - b| over a block's taps (every [SAD_STEP] pixels), the shift applied inside the grid.
     * 1.6.43: every 3 px over a 6 x 6 block (a 3 x 3), against every 2 over 8 x 8 (a 4 x 4) — nine taps instead of
     * sixteen, so the finer grid costs about the same to match. */
    private fun blockSad(a: ByteArray, b: ByteArray, x0: Int, y0: Int, dx: Int, dy: Int): Int {
        var sum = 0
        var y = 0
        while (y < CELL) {
            val ra = (y0 + y) * MOTION_W
            val rb = (y0 + y + dy) * MOTION_W
            var x = 0
            while (x < CELL) {
                sum += kotlin.math.abs((a[ra + x0 + x].toInt() and 0xFF) - (b[rb + x0 + x + dx].toInt() and 0xFF))
                x += 3
            }
            y += 3
        }
        return sum
    }

    /** 1.6.34: the shifts as the shader reads them: two bytes an axis, [SHIFT_SCALE] each ([GlKit.DEPTH_WARP]). */
    private fun encodeDisp() {
        var o = 0
        for (i in shiftX.indices) {
            val vx = (shiftX[i] * SHIFT_SCALE + 32768f).toInt().coerceIn(0, 65535)
            val vy = (shiftY[i] * SHIFT_SCALE + 32768f).toInt().coerceIn(0, 65535)
            dispBytes[o] = (vx shr 8).toByte()
            dispBytes[o + 1] = (vx and 0xFF).toByte()
            dispBytes[o + 2] = (vy shr 8).toByte()
            dispBytes[o + 3] = (vy and 0xFF).toByte()
            o += 4
        }
    }

    private fun uploadDisp() {
        if (!dispDirty) return
        dispDirty = false
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        if (dispTex == 0) {
            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            dispTex = ids[0]
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, dispTex)
            GLES30.glTexImage2D(
                GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, COLS, ROWS, 0,
                GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, ByteBuffer.wrap(dispBytes),
            )
            // Linear: the shader's uv falls between blocks, and a block edge must not show as a step in the depth.
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        } else {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, dispTex)
            GLES30.glTexSubImage2D(
                GLES30.GL_TEXTURE_2D, 0, 0, 0, COLS, ROWS,
                GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, ByteBuffer.wrap(dispBytes),
            )
        }
    }

    private fun ensureMotionTarget() {
        if (mFbo != 0) return
        releaseMotionTarget()
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        mTex = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, mTex)
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, GLES30.GL_RGBA8, MOTION_W, MOTION_H)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glGenFramebuffers(1, ids, 0)
        mFbo = ids[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, mFbo)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, mTex, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glGenBuffers(2, motionPbo, 0)
        val mBytes = MOTION_W * MOTION_H * 4
        for (id in motionPbo) {
            GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, id)
            GLES30.glBufferData(GLES30.GL_PIXEL_PACK_BUFFER, mBytes, null, GLES30.GL_STREAM_READ)
        }
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
    }

    private fun ensureTarget(w: Int, h: Int) {
        if (fbo != 0 && rw == w && rh == h) return
        releaseTarget()
        rw = w
        rh = h
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        colorTex = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, colorTex)
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, GLES30.GL_RGBA8, w, h)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glGenFramebuffers(1, ids, 0)
        fbo = ids[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, colorTex, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glGenBuffers(2, depthPbo, 0)
        val pboBytes = w * h * 4
        for (id in depthPbo) {
            GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, id)
            GLES30.glBufferData(GLES30.GL_PIXEL_PACK_BUFFER, pboBytes, null, GLES30.GL_STREAM_READ)
        }
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
    }

    /** 1.6.20: puts [r] in the texture the last map is not in, and starts its fade from the one that is drawn. */
    private fun upload(r: Result, nowMs: Long) {
        if (depthW != r.w || depthH != r.h) {
            releaseDepthTextures()
            depthW = r.w
            depthH = r.h
        }
        if (uploadedFor != r.panelId) {
            uploadedFor = r.panelId
            shownSlot = -1
            prevSlot = -1
        }
        crop = r.crop
        shownConv = r.conv
        r.baseX.copyInto(shownBaseX)
        r.baseY.copyInto(shownBaseY)
        for (i in shiftX.indices) {
            shiftX[i] = (totalX[i] - shownBaseX[i]).coerceIn(-MAX_SHIFT, MAX_SHIFT)
            shiftY[i] = (totalY[i] - shownBaseY[i]).coerceIn(-MAX_SHIFT, MAX_SHIFT)
        }
        smoothField(shiftX)
        smoothField(shiftY)
        encodeDisp()
        dispDirty = true
        val target = if (shownSlot == 0) 1 else 0
        val from = shownSlot
        // The old map becomes the fade's source before `target` is rewritten (with two textures target is not `from`).
        prevSlot = if (from >= 0) from else -1
        writeDepth(target, r)
        shownSlot = target
        shownAtMs = nowMs
        // 1.6.26: how far apart the maps really come (smoothed), for [map]'s fade: the rate set in the Space is a wish, the
        // inference decides the rest.
        if (lastMapAtMs > 0L) {
            val d = nowMs - lastMapAtMs
            intervalMs = if (intervalMs <= 0L) d else (intervalMs * 3 + d) / 4
        }
        lastMapAtMs = nowMs
        fadeMs = when {
            prevSlot < 0 -> 0L
            r.cut -> (params.fadeMs * CUT_FADE).toLong()
            else -> params.fadeMs
        }
    }

    private fun writeDepth(slot: Int, r: Result) {
        var tex = depthTex[slot]
        val fresh = tex == 0
        if (fresh) {
            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            tex = ids[0]
            depthTex[slot] = tex
        }
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        val data = ByteBuffer.wrap(r.data)
        if (fresh) {
            GLES30.glTexImage2D(
                GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R8, r.w, r.h, 0,
                GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, data,
            )
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        } else {
            GLES30.glTexSubImage2D(
                GLES30.GL_TEXTURE_2D, 0, 0, 0, r.w, r.h,
                GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, data,
            )
        }
    }

    /** A new GL context: the old one's framebuffer and textures are gone. The worker and its model stay. */
    fun forget() {
        fbo = 0
        colorTex = 0
        rw = 0
        rh = 0
        depthPbo[0] = 0
        depthPbo[1] = 0
        depthPboSlot = 0
        depthPboPending = false
        pendingPanelId = -1
        pendingW = 0
        pendingH = 0
        depthTex[0] = 0
        depthTex[1] = 0
        depthW = 0
        depthH = 0
        shownSlot = -1
        prevSlot = -1
        shownAtMs = 0L
        fadeMs = 0L
        uploadedFor = -1
        uploaded = null
        shownConv = 0.5f
        lastSubmitMs = 0L
        // 1.6.34: the motion field's GL names are gone with the context too.
        mFbo = 0
        mTex = 0
        motionPbo[0] = 0
        motionPbo[1] = 0
        motionPboSlot = 0
        motionPboPending = false
        dispTex = 0
        dispDirty = false
        motionTex = 0
        lastMotionCopiesSeen = -1L
        lastLumaDiff = 1f
        haveLuma = false
        lastMotionAtMs = 0L
        crop = floatArrayOf(0f, 0f, 1f, 1f)
        totalX.fill(0f)
        totalY.fill(0f)
        shownBaseX.fill(0f)
        shownBaseY.fill(0f)
        shiftX.fill(0f)
        shiftY.fill(0f)
    }

    fun release() {
        // The GL names die with the context this is called from; the worker ends itself after the run in hand.
        closed = true
        thread.interrupt()
        latest = null
    }

    private fun releaseDepthTextures() {
        if (depthTex[0] != 0 || depthTex[1] != 0) {
            GLES30.glDeleteTextures(2, depthTex, 0)
            depthTex[0] = 0
            depthTex[1] = 0
        }
        depthW = 0
        depthH = 0
        shownSlot = -1
        prevSlot = -1
        uploaded = null
    }

    private fun releaseTarget() {
        if (fbo != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
        if (colorTex != 0) GLES30.glDeleteTextures(1, intArrayOf(colorTex), 0)
        if (depthPbo[0] != 0 || depthPbo[1] != 0) {
            GLES30.glDeleteBuffers(2, depthPbo, 0)
            depthPbo[0] = 0
            depthPbo[1] = 0
        }
        fbo = 0
        colorTex = 0
        depthPboPending = false
        depthPboSlot = 0
    }

    private fun releaseMotionTarget() {
        if (mFbo != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(mFbo), 0)
        if (mTex != 0) GLES30.glDeleteTextures(1, intArrayOf(mTex), 0)
        if (motionPbo[0] != 0 || motionPbo[1] != 0) {
            GLES30.glDeleteBuffers(2, motionPbo, 0)
            motionPbo[0] = 0
            motionPbo[1] = 0
        }
        mFbo = 0
        mTex = 0
        motionPboPending = false
        motionPboSlot = 0
    }

    // ---- the worker ----

    private fun work() {
        // 1.6.25: at -1 (as it was) its four inference threads took a frame's CPU from 7 to 13 ms and 60 fps fell to 41
        // with a video (Edge S30, 1.6.24), so this became a background job.
        // 1.6.35: background (-10) turned out to be the other extreme: playing a video, the four inference threads were
        // squeezed into about one core and a map that takes 400 ms when the phone is idle took 2.5 s — 0.4 maps a second,
        // which is what "3 Hz is unwatchable" was. Plain 0 sits below the UI's own threads (-2 to -4) but is no longer
        // the first thing the scheduler drops. The session is created below, so its inference threads start here too.
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT)
        var model: DepthModel? = null
        var modelW = 0
        var modelH = 0
        /** 1.6.36: the GPU session, when the phone's driver takes it; [gpuFailed] so a refused size is not asked again. */
        var lite: DepthLite? = null
        val gpuFailed = HashSet<Pair<Int, Int>>()
        val cpuFailed = HashSet<Pair<Int, Int>>()
        val scratch = DepthRefine.Scratch()
        // 1.6.22: the ARGB bitmap the model reads is reused between maps (it used to be a new ~450 KB one every time).
        var bmp: Bitmap? = null
        var loggedMs = 0L
        var frames = 0
        /** 1.6.28: whether the map before this one was a cut, so the eased 2 %/98 % points start over. */
        var lastWasCut = false
        var convEma = 0.5f
        var convInit = false
        try {
            while (!closed) {
            val req = try {
                queue.take()
            } catch (e: InterruptedException) {
                break
            }
            if (closed) break
            busy = true
            try {
                val p = params
                val wantSize = p.modelW to p.modelH
                if (DepthLite.has(p.modelW, p.modelH)) {
                    if (lite == null || lite.inW != p.modelW || lite.inH != p.modelH) {
                        if (lite != null) runCatching { lite.close() }
                        lite = null
                        if (wantSize !in gpuFailed) {
                            try {
                                val g = DepthLite(context.assets, DepthLite.asset(p.modelW, p.modelH), p.modelW, p.modelH)
                                lite = g
                                Log.i(TAG, "model: litert ${g.accelerator} ${g.inW} x ${g.inH}, loaded in ${g.loadMs} ms")
                            } catch (t: Throwable) {
                                gpuFailed += wantSize
                                Log.w(TAG, "litert gpu unavailable for ${p.modelW}x${p.modelH} (${t.javaClass.simpleName}: ${t.message}); onnxruntime cpu runs")
                            }
                        }
                    }
                } else if (lite != null) {
                    runCatching { lite.close() }
                    lite = null
                }
                if (lite == null) {
                    // Fallback to 224x126 ONNX when the requested size has no ONNX asset (e.g. Fast 196x112).
                    val targetCpu = if (wantSize !in cpuFailed) wantSize else (224 to 126)
                    if (model == null || modelW != targetCpu.first || modelH != targetCpu.second) {
                        var loadW = targetCpu.first
                        var loadH = targetCpu.second
                        if ((loadW to loadH) !in cpuFailed) {
                            try {
                                val bytes = DepthModel.readAsset(context.assets, asset(loadW, loadH))
                                if (modelW != 0 && (modelW != loadW || modelH != loadH)) scratch.resetBounds()
                                model?.close()
                                model = null
                                model = DepthModel(bytes, loadW, loadH, DepthModel.PROVIDER_CPU)
                                modelW = loadW
                                modelH = loadH
                                Log.i(TAG, "model: ${model.provider} ${loadW} x ${loadH}, loaded in ${model.loadMs} ms")
                            } catch (t: Throwable) {
                                cpuFailed += loadW to loadH
                                Log.w(TAG, "onnx load failed for ${loadW}x${loadH}: ${t.message}")
                                val fb = 224 to 126
                                if ((loadW to loadH) != fb && fb !in cpuFailed && (model == null || modelW != fb.first || modelH != fb.second)) {
                                    loadW = fb.first
                                    loadH = fb.second
                                    val bytes = DepthModel.readAsset(context.assets, asset(loadW, loadH))
                                    if (modelW != 0 && (modelW != loadW || modelH != loadH)) scratch.resetBounds()
                                    model?.close()
                                    model = null
                                    model = DepthModel(bytes, loadW, loadH, DepthModel.PROVIDER_CPU)
                                    modelW = loadW
                                    modelH = loadH
                                    Log.i(TAG, "model: ${model.provider} ${loadW} x ${loadH} (fallback), loaded in ${model.loadMs} ms")
                                }
                            }
                        }
                    }
                }
                if (lite == null && model == null) continue
                val g = lite
                val mw = g?.inW ?: modelW
                val mh = g?.inH ?: modelH
                val t0 = SystemClock.uptimeMillis()
                // 1.6.22: one bitmap per worker, refilled in place: no per-map allocation for the model's input.
                // 1.6.23: [req].rgb is already upright (the readback's rows are written that way).
                var frame = bmp
                if (frame == null || frame.width != req.w || frame.height != req.h) {
                    frame?.recycle()
                    frame = Bitmap.createBitmap(req.w, req.h, Bitmap.Config.ARGB_8888)
                    bmp = frame
                }
                frame.setPixels(req.rgb, 0, req.w, 0, 0, req.w, req.h)
                val tInfer = SystemClock.uptimeMillis()
                val disp = if (g != null) g.run(frame) else model!!.run(frame)
                val tRefine = SystemClock.uptimeMillis()
                // 1.6.28: a new window or a cut starts the eased 2 %/98 % points over, so a scene change is not held back.
                if (latest?.panelId != req.panelId || lastWasCut) scratch.resetBounds()
                // 1.6.20: the scratch's buffers are reused, so a map no longer allocates the refine's working set.
                // 1.6.38: on the GPU the refine runs at the model's own resolution and the shader's bilinear sampling does
                // the upsampling; the ORT CPU path keeps the full refine.
                // 1.6.46: the GPU path uses [DepthRefine.refineLow] again — its guided pass is what keeps a depth edge on
                // the picture's edge, and the renderer's edge-aware taps that tried to do that instead cost half its
                // frames (about 25 billion taps a second in stereo, an Adreno 650's texture units just about maxed out).
                val depth = if (g != null) {
                    DepthRefine.refineLow(req.rgb, req.w, req.h, disp, mw, mh, req.crop, scratch)
                } else {
                    DepthRefine.refine(req.rgb, req.w, req.h, disp, mw, mh, req.crop, scratch)
                }
                val tEnd = SystemClock.uptimeMillis()
                lastInferMs = tRefine - tInfer
                lastRefineMs = tEnd - tRefine
                // 1.6.31: a page the model has nothing to say about (a dark app menu: its output is one value plus INT8 noise)
                // was stretched by the 2 %/98 % points into a map that came out different every time — measured on the glasses,
                // the same still menu's left side went 42 -> 104 of 255 and its right 65 -> 41, which is the "the depth itself
                // moves" a Pro owner reported. Below FLAT_RANGE the map that is up stays, so a menu holds still.
                if (scratch.range < DepthRefine.FLAT_RANGE) {
                    flatSkipped++
                } else {
                    // 1.6.38: the map is the model's own size on the GPU (the shader up-samples it), the readback's on the
                    // CPU path: the depth texture follows the map, not the picture.
                    val mapW = g?.inW ?: req.w
                    val mapH = g?.inH ?: req.h
                    val map = DepthRefine.toLuma8(depth)
                    // Back to the texture's rows, v = 0 first.
                    flipRows(map, mapW, mapH)
                    // 1.6.20: a map that differs from the last one this much is a cut: the shader then eases it in faster.
                    val prev = latest
                    val cut = prev != null && prev.panelId == req.panelId && isSceneCut(map, prev.data)
                    val targetConv = estimateConvergence(map, mapW, mapH, req.crop)
                    if (!convInit || prev == null || prev.panelId != req.panelId || cut) {
                        convEma = targetConv
                        convInit = true
                    } else {
                        convEma += (targetConv - convEma) * 0.15f
                    }
                    lastWasCut = cut
                    latest = Result(req.panelId, mapW, mapH, map, cut, convEma, req.crop, req.baseX, req.baseY)
                    captureIfAsked(req, map, tEnd, disp, mapW, mapH)
                }
                lastMs = (tEnd - t0).toFloat()
                lastResultMs = tEnd
                frames++
                if (lastResultMs - loggedMs >= 5000) {
                    loggedMs = lastResultMs
                    Log.i(TAG, "depth: ${req.w}x${req.h} from ${mw}x${mh} in ${lastMs.toInt()} ms (infer $lastInferMs, refine $lastRefineMs); $frames maps in 5 s, $flatSkipped flat skipped; spread ${"%.3f".format(scratch.range)}; motion ${lastMotionUs}us, ${lastMatched}/${
                        COLS * ROWS
                    } blocks, shift ${"%.2f".format(lastShiftPx)} px (peak ${"%.2f".format(peakShiftPx)}); ${shownNote()}")
                    frames = 0
                    flatSkipped = 0
                    peakShiftPx = 0f
                }
            } catch (t: Throwable) {
                Log.w(TAG, "depth failed: ${t.message}")
                val g = lite
                if (g != null) {
                    // 1.6.36: the GPU session itself failed (a driver fault, a lost context): drop it and let the ORT
                    // session load on the next request, instead of idling the worker as a failed load would. 1.6.37:
                    // remember the size, so a repeated fault does not rebuild the GPU program every map.
                    Log.w(TAG, "litert gpu failed mid-run; falling back to onnxruntime cpu")
                    runCatching { g.close() }
                    lite = null
                    gpuFailed += g.inW to g.inH
                    scratch.resetBounds()
                }
            } finally {
                busy = false
            }
        }
        } finally {
            try {
                lite?.close()
            } catch (t: Throwable) {
                Log.w(TAG, "litert close: ${t.message}")
            }
            try {
                model?.close()
            } catch (t: Throwable) {
                Log.w(TAG, "model close: ${t.message}")
            }
            runCatching { bmp?.recycle() }
        }
    }

    private fun shownNote(): String = if (latest != null) "texture shown" else "no map yet"

    /**
     * 1.6.30: the picture and the map it produced, written to <external files>/capture/ (picture.png, depth.png, depth.txt)
     * while a file named "on" is in that folder, at most once a second. The glasses' display cannot be captured — screencap
     * of it is black — so this is how the 3D can be looked at on a PC: the warp is a pure function of these two images.
     */
    private fun captureIfAsked(req: Request, depth8: ByteArray, nowMs: Long, raw: FloatArray?, mw: Int, mh: Int) {
        if (nowMs - capturedAtMs < 1000L) return
        val dir = java.io.File(context.getExternalFilesDir(null) ?: context.filesDir, "capture")
        if (!java.io.File(dir, "on").exists()) return
        capturedAtMs = nowMs
        runCatching {
            dir.mkdirs()
            // 1.6.32: the model's own output, before any refinement, little-endian float32, row by row: tells a smooth model
            // output apart from a refine that flattened it.
            if (raw != null) {
                java.nio.ByteBuffer.allocate(raw.size * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).also { bb ->
                    bb.asFloatBuffer().put(raw)
                    java.io.FileOutputStream(java.io.File(dir, "raw.bin")).use { it.write(bb.array()) }
                }
            }
            val rgb = Bitmap.createBitmap(req.w, req.h, Bitmap.Config.ARGB_8888)
            rgb.setPixels(req.rgb, 0, req.w, 0, 0, req.w, req.h)
            java.io.FileOutputStream(java.io.File(dir, "picture.png")).use { rgb.compress(Bitmap.CompressFormat.PNG, 100, it) }
            rgb.recycle()
            // depth8 is in the texture's rows (v = 0 first); written the way the picture is seen. 1.6.38: on the GPU it is
            // the model's own size, so it is scaled to the picture's for the capture (1.6.39: a plain bilinear over the
            // bytes, no Bitmap round-trip).
            val map = if (mw == req.w && mh == req.h) {
                depth8
            } else {
                val out = ByteArray(req.w * req.h)
                val sx = mw.toFloat() / req.w
                val sy = mh.toFloat() / req.h
                for (y in 0 until req.h) {
                    val fy = (y + 0.5f) * sy - 0.5f
                    val y0 = fy.toInt().coerceIn(0, mh - 1)
                    val y1 = (y0 + 1).coerceAtMost(mh - 1)
                    val ty = fy - y0
                    val r0 = y0 * mw
                    val r1 = y1 * mw
                    for (x in 0 until req.w) {
                        val fx = (x + 0.5f) * sx - 0.5f
                        val x0 = fx.toInt().coerceIn(0, mw - 1)
                        val x1 = (x0 + 1).coerceAtMost(mw - 1)
                        val tx = fx - x0
                        val a = depth8[r0 + x0].toInt() and 0xFF
                        val b = depth8[r0 + x1].toInt() and 0xFF
                        val c = depth8[r1 + x0].toInt() and 0xFF
                        val d = depth8[r1 + x1].toInt() and 0xFF
                        val v = (a + (b - a) * tx) * (1f - ty) + (c + (d - c) * tx) * ty
                        out[y * req.w + x] = v.toInt().toByte()
                    }
                }
                out
            }
            val px = IntArray(req.w * req.h)
            for (y in 0 until req.h) {
                val row = (req.h - 1 - y) * req.w
                for (x in 0 until req.w) {
                    val v = map[row + x].toInt() and 0xFF
                    px[y * req.w + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                }
            }
            val dm = Bitmap.createBitmap(px, req.w, req.h, Bitmap.Config.ARGB_8888)
            java.io.FileOutputStream(java.io.File(dir, "depth.png")).use { dm.compress(Bitmap.CompressFormat.PNG, 100, it) }
            dm.recycle()
            java.io.File(dir, "depth.txt").writeText(
                "${req.w}x${req.h}; infer $lastInferMs ms, refine $lastRefineMs ms, total ${lastMs.toInt()} ms; " +
                    "panel ${req.panelId}; motion ${lastMotionUs}us, ${lastMatched}/${COLS * ROWS} blocks, " +
                    "shift ${"%.2f".format(lastShiftPx)} px, peak ${"%.2f".format(peakShiftPx)} px\n",
            )
        }.onFailure { Log.w(TAG, "capture not written", it) }
    }

    /** 1.6.23: the row scratch, so a map's byte flip allocates nothing. Worker thread only. */
    private var rowByte = ByteArray(0)

    private fun flipRows(b: ByteArray, w: Int, h: Int) {
        if (rowByte.size != w) rowByte = ByteArray(w)
        val row = rowByte
        for (y in 0 until h / 2) {
            System.arraycopy(b, y * w, row, 0, w)
            System.arraycopy(b, (h - 1 - y) * w, b, y * w, w)
            System.arraycopy(row, 0, b, (h - 1 - y) * w, w)
        }
    }
}
