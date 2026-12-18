package com.hayeco.flipspaces.streamin

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.GLUtils
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import com.hayeco.flipspaces.core.spatial.HeadView
import com.hayeco.flipspaces.core.spatial.Mat4
import com.hayeco.flipspaces.core.spatial.Quat
import com.hayeco.flipspaces.core.spatial.Vec3
import com.hayeco.flipspaces.core.spatial.ViewFrustum
import com.hayeco.flipspaces.spatial.HeadTracker
import com.hayeco.flipspaces.streamlink.StreamPowerPolicy
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.cos
import kotlin.math.sin

/**
 * Multi-host presentation modes on GOOVIS D4 Lite / glasses display.
 */
enum class WallLayoutMode(val label: String, val badge: String) {
    AUTO("智能(单机空间/多机墙)", "智能空间"),
    SINGLE_FOCUS("单机自由空间", "自由空间"),
    WALL_3D("3D 弧形多屏", "3D弧形"),
    WALL_FLAT("多屏平铺", "平铺墙"),
    ;

    fun next(): WallLayoutMode = when (this) {
        AUTO -> SINGLE_FOCUS
        SINGLE_FOCUS -> WALL_3D
        WALL_3D -> WALL_FLAT
        WALL_FLAT -> AUTO
    }
}

/**
 * Multi-screen panel size presets for 3D curved arc comfort tuning.
 */
enum class WallScalePreset(val label: String, val factor: Float) {
    COMPACT("紧凑", 0.86f),
    STANDARD("标准", 1.0f),
    CINEMA("巨幕", 1.16f),
    ;

    fun next(): WallScalePreset = when (this) {
        COMPACT -> STANDARD
        STANDARD -> CINEMA
        CINEMA -> COMPACT
    }
}

/**
 * Multi-screen optical backdrop mode on birdbath waveguides (VITURE Pro Gen1).
 */
enum class WallBackdropMode(val label: String) {
    AR_TRANSPARENT("AR透视"),
    CINEMA_DARK("深空影院"),
    ;

    fun next(): WallBackdropMode = when (this) {
        AR_TRANSPARENT -> CINEMA_DARK
        CINEMA_DARK -> AR_TRANSPARENT
    }
}

/**
 * Output stereo eye mapping for single-focus anti-split & quick 2D/3D toggling.
 */
enum class WallOutputEyeMode(val label: String) {
    AUTO("自动"),
    FORCE_3D_SBS("3D双目"),
    FORCE_2D_MONO("2D单屏"),
    ;

    fun next(): WallOutputEyeMode = when (this) {
        AUTO -> FORCE_3D_SBS
        FORCE_3D_SBS -> FORCE_2D_MONO
        FORCE_2D_MONO -> AUTO
    }
}

/**
 * Display-side wireless mouse pointer modes (rendered in stereo GL across both eyes).
 */
enum class DisplayCursorMode(val label: String) {
    OFF("关闭"),
    DPAD_CURSOR("遥控鼠标"),
    HEAD_AIR_MOUSE("体感飞鼠"),
    ;

    fun next(): DisplayCursorMode = when (this) {
        OFF -> DPAD_CURSOR
        DPAD_CURSOR -> HEAD_AIR_MOUSE
        HEAD_AIR_MOUSE -> OFF
    }
}

/**
 * Pure geometry helpers for 3D curved arc panels and 2D flat tiled multi-screen walls.
 */
object WallLayoutMath {
    data class ArcPanelPose(
        val centerX: Float,
        val centerY: Float,
        val centerZ: Float,
        val yawDeg: Float,
        val width: Float,
        val height: Float,
    )

    data class FlatTileRect(
        val ndcLeft: Float,
        val ndcBottom: Float,
        val ndcRight: Float,
        val ndcTop: Float,
    )

    fun wall3dFovDeg(preset: WallScalePreset): Float = when (preset) {
        WallScalePreset.COMPACT -> 68f
        WallScalePreset.STANDARD -> 62f
        WallScalePreset.CINEMA -> 57f
    }

    fun resolveEffectiveLayout(selected: WallLayoutMode, hostCount: Int): WallLayoutMode =
        if (selected == WallLayoutMode.AUTO) {
            if (hostCount <= 1) WallLayoutMode.SINGLE_FOCUS else WallLayoutMode.WALL_3D
        } else {
            selected
        }

    fun resolveSbsOutput(outWidth: Int, outHeight: Int, @Suppress("UNUSED_PARAMETER") eyeMode: WallOutputEyeMode): Boolean =
        outWidth >= 3000 && outWidth > outHeight * 2

    /** Maps a relative head rotation quaternion into normalized (0..1, 0..1) air-mouse screen coordinates. */
    fun headPoseToCursor(relPose: Quat, fovXDeg: Float = 24f, fovYDeg: Float = 15f): Pair<Float, Float> {
        val f = relPose.normalized().rotate(Vec3(0f, 0f, -1f))
        val horiz = kotlin.math.hypot(f.x.toDouble(), f.z.toDouble()).coerceAtLeast(1e-5)
        val yawDeg = Math.toDegrees(kotlin.math.atan2(f.x.toDouble(), (-f.z).toDouble().coerceAtLeast(1e-4))).toFloat()
        val pitchDeg = Math.toDegrees(kotlin.math.atan2(f.y.toDouble(), horiz)).toFloat()
        val nx = (0.5f + yawDeg / fovXDeg.coerceAtLeast(1f)).coerceIn(0.02f, 0.98f)
        val ny = (0.5f - pitchDeg / fovYDeg.coerceAtLeast(1f)).coerceIn(0.02f, 0.98f)
        return nx to ny
    }

    fun arcPanels(count: Int, radiusM: Float = 2.50f): List<ArcPanelPose> {
        val n = count.coerceIn(1, 4)
        return when (n) {
            1 -> {
                val w = 1.62f
                listOf(ArcPanelPose(0f, 0f, -radiusM, 0f, w, w * 9f / 16f))
            }
            2 -> {
                val w = 1.06f
                val h = w * 9f / 16f
                val angles = floatArrayOf(-14.5f, 14.5f)
                angles.map { deg ->
                    val rad = Math.toRadians(deg.toDouble())
                    ArcPanelPose(
                        centerX = (radiusM * sin(rad)).toFloat(),
                        centerY = 0f,
                        centerZ = (-radiusM * cos(rad)).toFloat(),
                        yawDeg = -deg,
                        width = w,
                        height = h,
                    )
                }
            }
            3 -> {
                val w = 0.72f
                val h = w * 9f / 16f
                val angles = floatArrayOf(-17.2f, 0f, 17.2f)
                angles.map { deg ->
                    val rad = Math.toRadians(deg.toDouble())
                    ArcPanelPose(
                        centerX = (radiusM * sin(rad)).toFloat(),
                        centerY = 0f,
                        centerZ = (-radiusM * cos(rad)).toFloat(),
                        yawDeg = -deg,
                        width = w,
                        height = h,
                    )
                }
            }
            else -> {
                val w = 0.94f
                val h = w * 9f / 16f
                val angles = floatArrayOf(-13.5f, 13.5f)
                val rows = floatArrayOf(0.31f, -0.31f)
                buildList {
                    for (rowY in rows) {
                        for (deg in angles) {
                            val rad = Math.toRadians(deg.toDouble())
                            add(
                                ArcPanelPose(
                                    centerX = (radiusM * sin(rad)).toFloat(),
                                    centerY = rowY,
                                    centerZ = (-radiusM * cos(rad)).toFloat(),
                                    yawDeg = -deg,
                                    width = w,
                                    height = h,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }

    fun flatTiles(count: Int, eyeAspect: Float = 16f / 9f): List<FlatTileRect> {
        val n = count.coerceIn(1, 4)
        val srcAspect = 16f / 9f
        fun ndcBox(cx: Float, cy: Float, maxW: Float, maxH: Float): FlatTileRect {
            // Convert normalized NDC width/height respecting eyeAspect: (wNdc * eyeAspect) / hNdc = srcAspect
            val heightIfFullWidth = (maxW * eyeAspect) / srcAspect
            val (w, h) = if (heightIfFullWidth <= maxH) {
                maxW to heightIfFullWidth
            } else {
                (maxH * srcAspect / eyeAspect) to maxH
            }
            return FlatTileRect(cx - w * 0.5f, cy - h * 0.5f, cx + w * 0.5f, cy + h * 0.5f)
        }
        return when (n) {
            1 -> listOf(ndcBox(0f, 0f, 1.82f, 1.72f))
            2 -> listOf(
                ndcBox(-0.48f, 0f, 0.90f, 1.60f),
                ndcBox(0.48f, 0f, 0.90f, 1.60f),
            )
            3 -> listOf(
                ndcBox(-0.47f, 0.45f, 0.88f, 0.82f),
                ndcBox(0.47f, 0.45f, 0.88f, 0.82f),
                ndcBox(0f, -0.45f, 0.88f, 0.82f),
            )
            else -> listOf(
                ndcBox(-0.47f, 0.45f, 0.88f, 0.82f),
                ndcBox(0.47f, 0.45f, 0.88f, 0.82f),
                ndcBox(-0.47f, -0.45f, 0.88f, 0.82f),
                ndcBox(0.47f, -0.45f, 0.88f, 0.82f),
            )
        }
    }
}

/**
 * Dedicated EGL14 + OpenGL ES 3.0 hardware compositor for simultaneous multi-host playback.
 * Renders up to 4 concurrent MediaCodec OES SurfaceTextures in [WallLayoutMode.WALL_3D]
 * (curved world-locked arc driven by local [HeadTracker] pose) or [WallLayoutMode.WALL_FLAT].
 */
class MultiScreenWallRenderer : StreamIn.MultiSurfaceProvider {
    private val tag = "MultiWallGL"

    private class HostSlotTex(
        val ip: String,
        val oesTexId: Int,
        val surfaceTexture: SurfaceTexture,
        val surface: Surface,
    ) {
        @Volatile var srcWidth: Int = 1920
        @Volatile var srcHeight: Int = 1080
        @Volatile var hasFrame: Boolean = false
        @Volatile var dirty: Boolean = false
        var badgeTexId: Int = 0
        var lastBadgeKey: String = ""
        val texMatrix = FloatArray(16).apply {
            android.opengl.Matrix.setIdentityM(this, 0)
        }
    }

    private val glThread = HandlerThread("PocketXR-WallGL", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val glHandler = Handler(glThread.looper)

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglConfig: EGLConfig? = null
    private var eglPbuffer: EGLSurface = EGL14.EGL_NO_SURFACE
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var outputSurface: Surface? = null
    private var outWidth: Int = 0
    private var outHeight: Int = 0

    private var program = 0
    private var vao = 0
    private var vbo = 0
    private var uMvpLoc = -1
    private var uTexMatLoc = -1
    private var uUVRangeLoc = -1
    private var uActiveLoc = -1
    private var uHasFrameLoc = -1
    private var uBorderColorLoc = -1
    private var uArTransparentLoc = -1
    private var uBorderlessLoc = -1

    private var badgeProgram = 0
    private var uBadgeMvpLoc = -1
    private var uBadgeTexLoc = -1

    private val slots = LinkedHashMap<String, HostSlotTex>()
    @Volatile private var orderedIps: List<String> = emptyList()
    @Volatile private var activeIp: String? = null
    @Volatile private var hostBadges: Map<String, String> = emptyMap()
    @Volatile private var mode: WallLayoutMode = WallLayoutMode.AUTO
    @Volatile private var scalePreset: WallScalePreset = WallScalePreset.STANDARD
    @Volatile private var backdropMode: WallBackdropMode = WallBackdropMode.AR_TRANSPARENT
    @Volatile private var outputEyeMode: WallOutputEyeMode = WallOutputEyeMode.AUTO
    @Volatile private var headTrackingEnabled: Boolean = true
    @Volatile private var anchorPose: Quat = Quat.IDENTITY
    @Volatile private var anchorInit = false
    @Volatile private var cursorVisible = false
    @Volatile private var cursorNormX = 0.5f
    @Volatile private var cursorNormY = 0.5f
    @Volatile private var cursorPressed = false
    private var cursorTexId = 0
    private var cursorPressedTexId = 0
    @Volatile private var running = false
    @Volatile private var released = false
    @Volatile private var sceneDirty = true

    private var choreographer: Choreographer? = null
    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running || released) return
            drawFrameLocked()
            choreographer?.postFrameCallback(this)
        }
    }

    init {
        val latch = CountDownLatch(1)
        glHandler.post {
            try {
                initEglContextOnly()
                initGlProgram()
                choreographer = Choreographer.getInstance()
            } catch (t: Throwable) {
                Log.e(tag, "GL init failed: ${t.message}", t)
            } finally {
                latch.countDown()
            }
        }
        latch.await(2, TimeUnit.SECONDS)
    }

    fun setLayoutMode(next: WallLayoutMode) {
        if (mode != next) {
            mode = next
            sceneDirty = true
        }
    }

    fun setScalePreset(next: WallScalePreset) {
        if (scalePreset != next) {
            scalePreset = next
            sceneDirty = true
        }
    }

    fun setBackdropMode(next: WallBackdropMode) {
        if (backdropMode != next) {
            backdropMode = next
            sceneDirty = true
        }
    }

    fun setOutputEyeMode(next: WallOutputEyeMode) {
        if (outputEyeMode != next) {
            outputEyeMode = next
            sceneDirty = true
        }
    }

    fun setHeadTrackingEnabled(enabled: Boolean) {
        if (headTrackingEnabled != enabled) {
            headTrackingEnabled = enabled
            anchorInit = false
            sceneDirty = true
        }
    }

    fun setCursorState(visible: Boolean, normX: Float, normY: Float, pressed: Boolean) {
        val nx = normX.coerceIn(0.0f, 1.0f)
        val ny = normY.coerceIn(0.0f, 1.0f)
        val moved = visible && (kotlin.math.abs(cursorNormX - nx) > 1e-4f || kotlin.math.abs(cursorNormY - ny) > 1e-4f)
        if (cursorVisible != visible || cursorPressed != pressed || moved) {
            sceneDirty = true
        }
        cursorVisible = visible
        cursorNormX = nx
        cursorNormY = ny
        cursorPressed = pressed
    }

    fun currentHeadAirCursor(): Pair<Float, Float>? {
        val rawPose = HeadTracker.renderPose(System.nanoTime() + 8_000_000L, record = false)
            ?: HeadTracker.poseAt(SystemClock.uptimeMillis())
            ?: return null
        if (!anchorInit) {
            anchorPose = rawPose
            anchorInit = true
        }
        val rel = HeadView.pose((anchorPose.conjugate() * rawPose).normalized(), 0f)
        return WallLayoutMath.headPoseToCursor(rel)
    }

    override fun updateHostBadges(badges: Map<String, String>) {
        if (hostBadges != badges) {
            hostBadges = badges
            sceneDirty = true
        }
    }

    fun recenter() {
        val latest = HeadTracker.renderPose(System.nanoTime(), record = false)
            ?: HeadTracker.poseAt(SystemClock.uptimeMillis())
            ?: return
        anchorPose = latest
        anchorInit = true
        sceneDirty = true
    }

    fun attachOutput(surface: Surface, width: Int, height: Int) {
        if (released || width <= 0 || height <= 0) return
        val latch = CountDownLatch(1)
        glHandler.post {
            try {
                destroyWindowSurfaceOnly()
                outWidth = width
                outHeight = height
                outputSurface = surface
                val cfg = eglConfig ?: return@post
                val attribs = intArrayOf(EGL14.EGL_NONE)
                eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, cfg, surface, attribs, 0)
                if (eglSurface == EGL14.EGL_NO_SURFACE) {
                    Log.e(tag, "eglCreateWindowSurface failed: 0x${Integer.toHexString(EGL14.eglGetError())}")
                    return@post
                }
                EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
                sceneDirty = true
                if (!running) {
                    running = true
                    choreographer?.postFrameCallback(frameCallback)
                }
            } catch (t: Throwable) {
                Log.e(tag, "attachOutput failed: ${t.message}", t)
            } finally {
                latch.countDown()
            }
        }
        latch.await(2, TimeUnit.SECONDS)
    }

    fun detachOutput() {
        val latch = CountDownLatch(1)
        glHandler.post {
            running = false
            choreographer?.removeFrameCallback(frameCallback)
            destroyWindowSurfaceOnly()
            latch.countDown()
        }
        latch.await(2, TimeUnit.SECONDS)
    }

    override fun acquireSurface(hostIp: String, width: Int, height: Int): Surface? {
        if (released) return null
        val existing = synchronized(slots) { slots[hostIp] }
        if (existing != null) {
            if (width > 0 && height > 0) {
                existing.srcWidth = width
                existing.srcHeight = height
            }
            return existing.surface
        }
        var created: Surface? = null
        val latch = CountDownLatch(1)
        glHandler.post {
            try {
                if (released || eglContext == EGL14.EGL_NO_CONTEXT) return@post
                if (eglSurface == EGL14.EGL_NO_SURFACE) {
                    val cur = if (eglPbuffer != EGL14.EGL_NO_SURFACE) eglPbuffer else EGL14.EGL_NO_SURFACE
                    EGL14.eglMakeCurrent(eglDisplay, cur, cur, eglContext)
                }
                synchronized(slots) {
                    slots[hostIp]?.let {
                        if (width > 0 && height > 0) {
                            it.srcWidth = width
                            it.srcHeight = height
                        }
                        created = it.surface
                        return@post
                    }
                    val texArr = IntArray(1)
                    GLES30.glGenTextures(1, texArr, 0)
                    val texId = texArr[0]
                    GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
                    GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
                    GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
                    GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
                    GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

                    val st = SurfaceTexture(texId)
                    if (width > 0 && height > 0) st.setDefaultBufferSize(width, height)
                    val surf = Surface(st)
                    val slotTex = HostSlotTex(hostIp, texId, st, surf).apply {
                        if (width > 0 && height > 0) {
                            srcWidth = width
                            srcHeight = height
                        }
                    }
                    st.setOnFrameAvailableListener({
                        slotTex.dirty = true
                        slotTex.hasFrame = true
                    }, glHandler)
                    slots[hostIp] = slotTex
                    created = surf
                    sceneDirty = true
                }
            } catch (t: Throwable) {
                Log.e(tag, "acquireSurface($hostIp) failed: ${t.message}", t)
            } finally {
                latch.countDown()
            }
        }
        latch.await(2, TimeUnit.SECONDS)
        return created
    }

    override fun updateSourceGeometry(hostIp: String, width: Int, height: Int) {
        synchronized(slots) {
            slots[hostIp]?.let {
                if (width > 0 && height > 0 && (it.srcWidth != width || it.srcHeight != height)) {
                    it.srcWidth = width
                    it.srcHeight = height
                    sceneDirty = true
                }
            }
        }
    }

    override fun releaseHost(hostIp: String) {
        glHandler.post {
            val removed = synchronized(slots) { slots.remove(hostIp) } ?: return@post
            sceneDirty = true
            runCatching { removed.surfaceTexture.setOnFrameAvailableListener(null) }
            runCatching { removed.surface.release() }
            runCatching { removed.surfaceTexture.release() }
            runCatching { GLES30.glDeleteTextures(1, intArrayOf(removed.oesTexId), 0) }
            if (removed.badgeTexId != 0) {
                runCatching { GLES30.glDeleteTextures(1, intArrayOf(removed.badgeTexId), 0) }
                removed.badgeTexId = 0
            }
        }
    }

    override fun setHostState(orderedIps: List<String>, activeIp: String?) {
        if (this.orderedIps != orderedIps || this.activeIp != activeIp) {
            this.orderedIps = orderedIps
            this.activeIp = activeIp
            sceneDirty = true
        }
    }

    fun releaseAll() {
        if (released) return
        released = true
        val latch = CountDownLatch(1)
        glHandler.post {
            running = false
            choreographer?.removeFrameCallback(frameCallback)
            synchronized(slots) {
                for (s in slots.values) {
                    runCatching { s.surfaceTexture.setOnFrameAvailableListener(null) }
                    runCatching { s.surface.release() }
                    runCatching { s.surfaceTexture.release() }
                    runCatching { GLES30.glDeleteTextures(1, intArrayOf(s.oesTexId), 0) }
                    if (s.badgeTexId != 0) {
                        runCatching { GLES30.glDeleteTextures(1, intArrayOf(s.badgeTexId), 0) }
                        s.badgeTexId = 0
                    }
                }
                slots.clear()
            }
            if (program != 0) GLES30.glDeleteProgram(program)
            if (badgeProgram != 0) GLES30.glDeleteProgram(badgeProgram)
            if (cursorTexId != 0) {
                GLES30.glDeleteTextures(1, intArrayOf(cursorTexId), 0)
                cursorTexId = 0
            }
            if (cursorPressedTexId != 0) {
                GLES30.glDeleteTextures(1, intArrayOf(cursorPressedTexId), 0)
                cursorPressedTexId = 0
            }
            if (vao != 0) GLES30.glDeleteVertexArrays(1, intArrayOf(vao), 0)
            if (vbo != 0) GLES30.glDeleteBuffers(1, intArrayOf(vbo), 0)
            destroyWindowSurfaceOnly()
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (eglPbuffer != EGL14.EGL_NO_SURFACE) {
                    EGL14.eglDestroySurface(eglDisplay, eglPbuffer)
                    eglPbuffer = EGL14.EGL_NO_SURFACE
                }
                if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
                EGL14.eglTerminate(eglDisplay)
            }
            eglDisplay = EGL14.EGL_NO_DISPLAY
            eglContext = EGL14.EGL_NO_CONTEXT
            latch.countDown()
        }
        latch.await(2, TimeUnit.SECONDS)
        glThread.quitSafely()
    }

    private fun drawFrameLocked() {
        val surface = eglSurface
        if (surface == EGL14.EGL_NO_SURFACE || outWidth <= 0 || outHeight <= 0) return

        val snapshot: List<HostSlotTex> = synchronized(slots) {
            val order = orderedIps
            val list = ArrayList<HostSlotTex>(slots.size)
            for (ip in order) {
                slots[ip]?.let { list.add(it) }
            }
            for ((ip, s) in slots) {
                if (ip !in order) list.add(s)
            }
            list
        }
        val visibleSlots = snapshot.take(4)
        val curLayout = WallLayoutMath.resolveEffectiveLayout(mode, visibleSlots.size)
        val anySlotDirty = snapshot.any { it.dirty }
        if (!StreamPowerPolicy.shouldRenderWallFrame(
                isWall3d = curLayout == WallLayoutMode.WALL_3D,
                headTrackingEnabled = headTrackingEnabled,
                hasVisibleSlots = visibleSlots.isNotEmpty(),
                sceneDirty = sceneDirty,
                anySlotDirty = anySlotDirty,
            )
        ) {
            return
        }
        sceneDirty = false

        if (!EGL14.eglMakeCurrent(eglDisplay, surface, surface, eglContext)) return

        // Update any pending video textures cleanly on GL thread
        for (s in snapshot) {
            if (s.dirty) {
                s.dirty = false
                runCatching {
                    s.surfaceTexture.updateTexImage()
                    s.surfaceTexture.getTransformMatrix(s.texMatrix)
                }
            }
        }

        // Pure OLED-off black (0,0,0) in AR_TRANSPARENT mode for zero glowing dark haze on waveguide glasses
        GLES30.glViewport(0, 0, outWidth, outHeight)
        if (backdropMode == WallBackdropMode.AR_TRANSPARENT) {
            GLES30.glClearColor(0.0f, 0.0f, 0.0f, 1.0f)
        } else {
            GLES30.glClearColor(0.031f, 0.047f, 0.071f, 1.0f)
        }
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        if (visibleSlots.isEmpty()) {
            EGL14.eglSwapBuffers(eglDisplay, surface)
            return
        }

        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glUseProgram(program)
        GLES30.glBindVertexArray(vao)

        val sbsOutput = WallLayoutMath.resolveSbsOutput(outWidth, outHeight, outputEyeMode)
        val eyeCount = if (sbsOutput) 2 else 1
        val eyeW = outWidth / eyeCount
        val eyeH = outHeight
        val eyeAspect = eyeW.toFloat() / eyeH.coerceAtLeast(1)

        if (curLayout == WallLayoutMode.WALL_3D) {
            val relPose = if (!headTrackingEnabled) {
                Quat.IDENTITY
            } else {
                val rawPose = HeadTracker.renderPose(System.nanoTime() + 16_000_000L, record = false)
                    ?: HeadTracker.poseAt(SystemClock.uptimeMillis())
                if (rawPose != null && !anchorInit) {
                    anchorPose = rawPose
                    anchorInit = true
                }
                if (rawPose != null) {
                    HeadView.pose((anchorPose.conjugate() * rawPose).normalized(), 0f)
                } else {
                    Quat.IDENTITY
                }
            }
            val headView = Mat4.rotation(relPose.conjugate())
            val proj = ViewFrustum(eyeW, eyeH, WallLayoutMath.wall3dFovDeg(scalePreset)).projection(near = 0.05f, far = 25f)
            val panels = WallLayoutMath.arcPanels(visibleSlots.size)

            for (eyeIdx in 0 until eyeCount) {
                GLES30.glViewport(eyeIdx * eyeW, 0, eyeW, eyeH)
                val eyeShiftX = if (!sbsOutput || outputEyeMode == WallOutputEyeMode.FORCE_2D_MONO) 0f else if (eyeIdx == 0) -0.0315f else 0.0315f
                val viewProj = proj * Mat4.translation(Vec3(-eyeShiftX, 0f, 0f)) * headView

                GLES30.glUseProgram(program)
                for (i in visibleSlots.indices) {
                    val slot = visibleSlots[i]
                    val pose = panels[i]
                    val pw = pose.width
                    val ph = pose.height
                    val model = Mat4.translation(Vec3(pose.centerX, pose.centerY, pose.centerZ)) *
                        Mat4.rotation(Quat.fromYawPitch(pose.yawDeg, 0f)) *
                        scaleMat(pw, ph, 1f)
                    drawQuad(slot, viewProj * model, eyeIdx, slot.ip == activeIp)
                }
                if (badgeProgram != 0) {
                    GLES30.glUseProgram(badgeProgram)
                    for (i in visibleSlots.indices) {
                        val slot = visibleSlots[i]
                        val pose = panels[i]
                        val pw = pose.width
                        val ph = pose.height
                        val bw = pw * 0.72f
                        val bh = bw * (56f / 448f)
                        val model = Mat4.translation(Vec3(pose.centerX, pose.centerY + ph * 0.5f + bh * 0.75f, pose.centerZ)) *
                            Mat4.rotation(Quat.fromYawPitch(pose.yawDeg, 0f)) *
                            scaleMat(bw, bh, 1f)
                        drawBadge(slot, viewProj * model, slot.ip == activeIp)
                    }
                }
                drawCursorOverlay(eyeAspect)
            }
        } else if (curLayout == WallLayoutMode.SINGLE_FOCUS) {
            val activeSlot = visibleSlots.firstOrNull { it.ip == activeIp } ?: visibleSlots.first()
            val fullMvp = scaleMat(2f, 2f, 1f)
            for (eyeIdx in 0 until eyeCount) {
                GLES30.glViewport(eyeIdx * eyeW, 0, eyeW, eyeH)
                GLES30.glUseProgram(program)
                drawQuad(activeSlot, fullMvp, eyeIdx, isActive = false, borderless = true)
                drawCursorOverlay(eyeAspect)
            }
        } else {
            val tiles = WallLayoutMath.flatTiles(visibleSlots.size, eyeAspect)
            for (eyeIdx in 0 until eyeCount) {
                GLES30.glViewport(eyeIdx * eyeW, 0, eyeW, eyeH)
                GLES30.glUseProgram(program)
                for (i in visibleSlots.indices) {
                    val slot = visibleSlots[i]
                    val tile = tiles[i]
                    val cx = (tile.ndcLeft + tile.ndcRight) * 0.5f
                    val cy = (tile.ndcBottom + tile.ndcTop) * 0.5f
                    val sx = tile.ndcRight - tile.ndcLeft
                    val sy = tile.ndcTop - tile.ndcBottom
                    val mvp = Mat4.translation(Vec3(cx, cy, 0f)) * scaleMat(sx, sy, 1f)
                    drawQuad(slot, mvp, eyeIdx, slot.ip == activeIp)
                }
                if (badgeProgram != 0) {
                    GLES30.glUseProgram(badgeProgram)
                    for (i in visibleSlots.indices) {
                        val slot = visibleSlots[i]
                        val tile = tiles[i]
                        val cx = (tile.ndcLeft + tile.ndcRight) * 0.5f
                        val bw = (tile.ndcRight - tile.ndcLeft) * 0.62f
                        val bh = (bw * eyeAspect) * (56f / 448f)
                        val cy = tile.ndcTop - bh * 0.5f - 0.025f
                        val mvp = Mat4.translation(Vec3(cx, cy, 0f)) * scaleMat(bw, bh, 1f)
                        drawBadge(slot, mvp, slot.ip == activeIp)
                    }
                }
                drawCursorOverlay(eyeAspect)
            }
        }

        GLES30.glBindVertexArray(0)
        GLES30.glDisable(GLES30.GL_BLEND)
        EGL14.eglSwapBuffers(eglDisplay, surface)
    }

    private fun drawQuad(slot: HostSlotTex, mvp: Mat4, eyeIdx: Int, isActive: Boolean, borderless: Boolean = false) {
        val isSbsSource = slot.srcWidth >= 3000 || (slot.srcHeight > 0 && slot.srcWidth.toFloat() / slot.srcHeight > 2.4f)
        val forceFlat2d = outputEyeMode == WallOutputEyeMode.FORCE_2D_MONO
        val uMin = when {
            !isSbsSource -> 0f
            forceFlat2d -> 0f
            eyeIdx == 0 -> 0f
            else -> 0.5f
        }
        val uMax = when {
            !isSbsSource -> 1f
            forceFlat2d -> 0.5f
            eyeIdx == 0 -> 0.5f
            else -> 1.0f
        }

        GLES30.glUniformMatrix4fv(uMvpLoc, 1, false, mvp.m, 0)
        GLES30.glUniformMatrix4fv(uTexMatLoc, 1, false, slot.texMatrix, 0)
        GLES30.glUniform2f(uUVRangeLoc, uMin, uMax)
        GLES30.glUniform1f(uActiveLoc, if (isActive) 1.0f else 0.0f)
        GLES30.glUniform1f(uHasFrameLoc, if (slot.hasFrame) 1.0f else 0.0f)
        GLES30.glUniform1f(uArTransparentLoc, if (backdropMode == WallBackdropMode.AR_TRANSPARENT) 1.0f else 0.0f)
        GLES30.glUniform1f(uBorderlessLoc, if (borderless) 1.0f else 0.0f)
        if (isActive) {
            // Obsidian Teal #2DD4BF
            GLES30.glUniform3f(uBorderColorLoc, 0.176f, 0.831f, 0.749f)
        } else {
            // Subtle slate hairline #2C3A52
            GLES30.glUniform3f(uBorderColorLoc, 0.173f, 0.227f, 0.322f)
        }

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, slot.oesTexId)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun drawBadge(slot: HostSlotTex, mvp: Mat4, isActive: Boolean) {
        val rawText = hostBadges[slot.ip] ?: slot.ip
        val label = (if (isActive) "★ $rawText" else rawText).take(34)
        val key = "${if (isActive) 1 else 0}|$label"
        if (slot.badgeTexId == 0) {
            val arr = IntArray(1)
            GLES30.glGenTextures(1, arr, 0)
            slot.badgeTexId = arr[0]
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, slot.badgeTexId)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        } else {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, slot.badgeTexId)
        }
        if (key != slot.lastBadgeKey) {
            slot.lastBadgeKey = key
            uploadBadgeBitmap(label, isActive)
        }
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, slot.badgeTexId)
        GLES30.glUniformMatrix4fv(uBadgeMvpLoc, 1, false, mvp.m, 0)
        GLES30.glUniform1i(uBadgeTexLoc, 0)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun uploadBadgeBitmap(label: String, isActive: Boolean) {
        val bmp = Bitmap.createBitmap(448, 56, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.TRANSPARENT)
        val rect = RectF(2f, 2f, 446f, 54f)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isActive) Color.parseColor("#E60F2E2B") else Color.parseColor("#D9101722")
            style = Paint.Style.FILL
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isActive) Color.parseColor("#2DD4BF") else Color.parseColor("#2A3B52")
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isActive) Color.parseColor("#F0FDFA") else Color.parseColor("#E2E8F0")
            textSize = 22f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = isActive
        }
        canvas.drawRoundRect(rect, 26f, 26f, bgPaint)
        canvas.drawRoundRect(rect, 26f, 26f, borderPaint)
        val fm = textPaint.fontMetrics
        val baseline = 28f - (fm.ascent + fm.descent) * 0.5f
        canvas.drawText(label, 224f, baseline, textPaint)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bmp, 0)
        bmp.recycle()
    }

    private fun ensureCursorTextures() {
        if (cursorTexId != 0 && cursorPressedTexId != 0) return
        fun makeCursorTex(pressed: Boolean): Int {
            val arr = IntArray(1)
            GLES30.glGenTextures(1, arr, 0)
            val id = arr[0]
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

            val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.TRANSPARENT)
            if (pressed) {
                val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#882DD4BF")
                    style = Paint.Style.FILL
                }
                canvas.drawCircle(10f, 10f, 9f, ring)
            }
            val arrow = Path().apply {
                moveTo(6f, 6f)
                lineTo(6f, 48f)
                lineTo(17f, 38f)
                lineTo(25f, 54f)
                lineTo(32f, 50f)
                lineTo(24f, 34f)
                lineTo(38f, 33f)
                close()
            }
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#080C12")
                style = Paint.Style.STROKE
                strokeWidth = 4.5f
                strokeJoin = Paint.Join.ROUND
            }
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (pressed) Color.parseColor("#99F6E4") else Color.parseColor("#F8FAFC")
                style = Paint.Style.FILL
            }
            canvas.drawPath(arrow, strokePaint)
            canvas.drawPath(arrow, fillPaint)
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bmp, 0)
            bmp.recycle()
            return id
        }
        if (cursorTexId == 0) cursorTexId = makeCursorTex(false)
        if (cursorPressedTexId == 0) cursorPressedTexId = makeCursorTex(true)
    }

    private fun drawCursorOverlay(eyeAspect: Float) {
        if (!cursorVisible || badgeProgram == 0) return
        ensureCursorTextures()
        val tex = if (cursorPressed) cursorPressedTexId else cursorTexId
        if (tex == 0) return
        val ndcX = cursorNormX * 2f - 1f
        val ndcY = 1f - cursorNormY * 2f
        val ptrNdcH = 0.072f
        val ptrNdcW = ptrNdcH / eyeAspect.coerceAtLeast(0.5f)
        // Offset center so arrow tip at local top-left ~(0.09, 0.09) lands directly on (ndcX, ndcY)
        val cx = ndcX + ptrNdcW * 0.40f
        val cy = ndcY - ptrNdcH * 0.40f
        val mvp = Mat4.translation(Vec3(cx, cy, 0f)) * scaleMat(ptrNdcW, ptrNdcH, 1f)
        GLES30.glUseProgram(badgeProgram)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
        GLES30.glUniformMatrix4fv(uBadgeMvpLoc, 1, false, mvp.m, 0)
        GLES30.glUniform1i(uBadgeTexLoc, 0)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun scaleMat(sx: Float, sy: Float, sz: Float): Mat4 {
        val m = Mat4.identity().m.copyOf()
        m[0] = sx
        m[5] = sy
        m[10] = sz
        return Mat4(m)
    }

    private fun initEglContextOnly() {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val ver = IntArray(2)
        EGL14.eglInitialize(eglDisplay, ver, 0, ver, 1)
        val cfgAttribs = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, 0x0040, // EGL_OPENGL_ES3_BIT_KHR
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numCfg = IntArray(1)
        EGL14.eglChooseConfig(eglDisplay, cfgAttribs, 0, configs, 0, 1, numCfg, 0)
        val cfg = configs[0] ?: throw IllegalStateException("No EGL ES3 config found")
        eglConfig = cfg
        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
        eglContext = EGL14.eglCreateContext(eglDisplay, cfg, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        if (eglContext == EGL14.EGL_NO_CONTEXT) {
            throw IllegalStateException("eglCreateContext failed: 0x${Integer.toHexString(EGL14.eglGetError())}")
        }
        val pbufAttribs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
        eglPbuffer = EGL14.eglCreatePbufferSurface(eglDisplay, cfg, pbufAttribs, 0)
    }

    private fun destroyWindowSurfaceOnly() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            val fallback = if (eglPbuffer != EGL14.EGL_NO_SURFACE) eglPbuffer else EGL14.EGL_NO_SURFACE
            EGL14.eglMakeCurrent(eglDisplay, fallback, fallback, eglContext)
            if (eglSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(eglDisplay, eglSurface)
                eglSurface = EGL14.EGL_NO_SURFACE
            }
        }
        outputSurface = null
    }

    private fun initGlProgram() {
        val cur = if (eglPbuffer != EGL14.EGL_NO_SURFACE) eglPbuffer else EGL14.EGL_NO_SURFACE
        EGL14.eglMakeCurrent(eglDisplay, cur, cur, eglContext)
        val vs = compileShader(
            GLES30.GL_VERTEX_SHADER,
            """
            #version 300 es
            layout(location = 0) in vec2 aPos;
            layout(location = 1) in vec2 aUv;
            uniform mat4 uMvp;
            uniform mat4 uTexMat;
            uniform vec2 uUVRange;
            out vec2 vLocalUv;
            out vec2 vTexCoord;
            void main() {
                gl_Position = uMvp * vec4(aPos, 0.0, 1.0);
                vLocalUv = aUv;
                vec2 subUv = vec2(mix(uUVRange.x, uUVRange.y, aUv.x), aUv.y);
                vTexCoord = (uTexMat * vec4(subUv, 0.0, 1.0)).xy;
            }
            """.trimIndent(),
        )
        val fs = compileShader(
            GLES30.GL_FRAGMENT_SHADER,
            """
            #version 300 es
            #extension GL_OES_EGL_image_external_essl3 : require
            precision mediump float;
            in vec2 vLocalUv;
            in vec2 vTexCoord;
            uniform samplerExternalOES uTex;
            uniform float uActive;
            uniform float uHasFrame;
            uniform float uArTransparent;
            uniform float uBorderless;
            uniform vec3 uBorderColor;
            out vec4 fragColor;

            float roundedBoxSdf(vec2 p, vec2 b, float r) {
                vec2 d = abs(p) - b + vec2(r);
                return length(max(d, 0.0)) + min(max(d.x, d.y), 0.0) - r;
            }

            void main() {
                float alpha = 1.0;
                float dist = -1.0;
                if (uBorderless < 0.5) {
                    vec2 aspectUv = (vLocalUv - 0.5) * vec2(1.777778, 1.0);
                    vec2 halfBox = vec2(0.888889, 0.5);
                    dist = roundedBoxSdf(aspectUv, halfBox, 0.036);
                    alpha = 1.0 - smoothstep(-0.005, 0.005, dist);
                    if (alpha <= 0.001) discard;
                }

                vec4 video = uHasFrame > 0.5
                    ? texture(uTex, vTexCoord)
                    : (uArTransparent > 0.5 ? vec4(0.0, 0.0, 0.0, 1.0) : vec4(0.063, 0.090, 0.133, 1.0));
                vec3 baseRgb = video.rgb;
                if (uArTransparent > 0.5 && uHasFrame > 0.5) {
                    float maxCh = max(baseRgb.r, max(baseRgb.g, baseRgb.b));
                    baseRgb *= smoothstep(0.018, 0.055, maxCh);
                }
                if (uBorderless > 0.5) {
                    fragColor = vec4(baseRgb, 1.0);
                    return;
                }
                float borderW = uActive > 0.5 ? 0.014 : 0.007;
                float borderMask = smoothstep(-borderW - 0.004, -borderW, dist);
                float borderStrength = uArTransparent > 0.5
                    ? (uActive > 0.5 ? 0.72 : (uHasFrame > 0.5 ? 0.0 : 0.35))
                    : (uActive > 0.5 ? 0.92 : 0.65);
                vec3 rgb = mix(baseRgb, uBorderColor, borderMask * borderStrength);
                fragColor = vec4(rgb, alpha);
            }
            """.trimIndent(),
        )
        program = GLES30.glCreateProgram()
        GLES30.glAttachShader(program, vs)
        GLES30.glAttachShader(program, fs)
        GLES30.glLinkProgram(program)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)

        uMvpLoc = GLES30.glGetUniformLocation(program, "uMvp")
        uTexMatLoc = GLES30.glGetUniformLocation(program, "uTexMat")
        uUVRangeLoc = GLES30.glGetUniformLocation(program, "uUVRange")
        uActiveLoc = GLES30.glGetUniformLocation(program, "uActive")
        uHasFrameLoc = GLES30.glGetUniformLocation(program, "uHasFrame")
        uBorderColorLoc = GLES30.glGetUniformLocation(program, "uBorderColor")
        uArTransparentLoc = GLES30.glGetUniformLocation(program, "uArTransparent")
        uBorderlessLoc = GLES30.glGetUniformLocation(program, "uBorderless")

        val bvs = compileShader(
            GLES30.GL_VERTEX_SHADER,
            """
            #version 300 es
            layout(location = 0) in vec2 aPos;
            layout(location = 1) in vec2 aUv;
            uniform mat4 uMvp;
            out vec2 vTexCoord;
            void main() {
                gl_Position = uMvp * vec4(aPos, 0.0, 1.0);
                vTexCoord = vec2(aUv.x, 1.0 - aUv.y);
            }
            """.trimIndent(),
        )
        val bfs = compileShader(
            GLES30.GL_FRAGMENT_SHADER,
            """
            #version 300 es
            precision mediump float;
            in vec2 vTexCoord;
            uniform sampler2D uTex;
            out vec4 fragColor;
            void main() {
                vec4 c = texture(uTex, vTexCoord);
                if (c.a <= 0.01) discard;
                fragColor = c;
            }
            """.trimIndent(),
        )
        badgeProgram = GLES30.glCreateProgram()
        GLES30.glAttachShader(badgeProgram, bvs)
        GLES30.glAttachShader(badgeProgram, bfs)
        GLES30.glLinkProgram(badgeProgram)
        GLES30.glDeleteShader(bvs)
        GLES30.glDeleteShader(bfs)
        uBadgeMvpLoc = GLES30.glGetUniformLocation(badgeProgram, "uMvp")
        uBadgeTexLoc = GLES30.glGetUniformLocation(badgeProgram, "uTex")

        val quad = floatArrayOf(
            // x,    y,   u,  v
            -0.5f, -0.5f, 0f, 0f,
             0.5f, -0.5f, 1f, 0f,
            -0.5f,  0.5f, 0f, 1f,
             0.5f,  0.5f, 1f, 1f,
        )
        val bb: FloatBuffer = ByteBuffer.allocateDirect(quad.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        bb.put(quad).position(0)

        val vaoArr = IntArray(1)
        val vboArr = IntArray(1)
        GLES30.glGenVertexArrays(1, vaoArr, 0)
        GLES30.glGenBuffers(1, vboArr, 0)
        vao = vaoArr[0]
        vbo = vboArr[0]
        GLES30.glBindVertexArray(vao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, quad.size * 4, bb, GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, 8)
        GLES30.glBindVertexArray(0)
    }

    private fun compileShader(type: Int, src: String): Int {
        val sh = GLES30.glCreateShader(type)
        GLES30.glShaderSource(sh, src)
        GLES30.glCompileShader(sh)
        val status = IntArray(1)
        GLES30.glGetShaderiv(sh, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES30.glGetShaderInfoLog(sh)
            GLES30.glDeleteShader(sh)
            throw IllegalStateException("Shader compile error: $log")
        }
        return sh
    }
}
