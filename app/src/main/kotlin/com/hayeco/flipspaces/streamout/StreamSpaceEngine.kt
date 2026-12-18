package com.hayeco.flipspaces.streamout

import android.content.Context
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.Surface
import com.hayeco.flipspaces.core.AppCatalog
import com.hayeco.flipspaces.core.spatial.GlassesView
import com.hayeco.flipspaces.core.spatial.ViewModeChoice
import com.hayeco.flipspaces.core.spatial.WideKind
import com.hayeco.flipspaces.platform.InstalledApps
import com.hayeco.flipspaces.spatial.HeadTracker
import com.hayeco.flipspaces.spatial.PanelHost
import com.hayeco.flipspaces.spatial.SpaceActivity
import com.hayeco.flipspaces.spatial.SpaceCommand
import com.hayeco.flipspaces.spatial.SpaceRenderer
import com.hayeco.flipspaces.spatial.SpaceSession
import com.hayeco.flipspaces.spatial.SpaceSnapshot
import com.hayeco.flipspaces.spatial.SpaceStore
import com.hayeco.flipspaces.streamlink.StreamPowerPolicy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.LockSupport

/**
 * 1.7.0 / 1.7.2: 无头 EGL3 空间渲染直出引擎。
 * - 直接在独立高优 GL 线程把 [SpaceRenderer] 渲染进 [EncoderOut.inputSurface]；
 * - 维护全局 [isActive] 所有权标记，防止旧 `SpaceActivity.onDestroy()` 异步倒序断开 `PanelHost` 或清空 `SpaceSession`；
 * - 所有 [PanelHost.connect] / [PanelHost.disconnect] 均在主线程串行执行，并支持动态 RTT 头动预测补偿。
 */
class StreamSpaceEngine(
    private val appContext: Context,
    private val outputSurface: Surface,
    private val width: Int,
    private val height: Int,
    private val targetFps: Int,
    initialEcoMode: Boolean = false,
    private val onLog: (String) -> Unit = {},
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var closed = false
    @Volatile private var standbyPaused = false
    @Volatile var ecoPowerMode: Boolean = initialEcoMode
        private set
    @Volatile var onResumeRequestIdr: (() -> Unit)? = null
    private val ownershipReleased = AtomicBoolean(false)
    @Volatile private var registeredActive = false
    @Volatile private var rendererRef: SpaceRenderer? = null
    @Volatile private var pendingWirelessExtraDelayMs = 18f
    private val startLatch = CountDownLatch(1)
    private var initError: Throwable? = null
    private var worker: Thread? = null

    fun setStandbyPaused(paused: Boolean) {
        standbyPaused = paused
        if (!paused) {
            rendererRef?.lastVisualActivityMs = SystemClock.uptimeMillis()
        }
    }

    fun setEcoPowerMode(enabled: Boolean) {
        ecoPowerMode = enabled
        rendererRef?.ecoPowerMode = enabled
    }

    fun start(): Boolean {
        activeCount.incrementAndGet()
        registeredActive = true
        worker = Thread({ runGlLoop() }, "stream-space-gl").apply { start() }
        val latched = runCatching { startLatch.await(3, TimeUnit.SECONDS) }.getOrDefault(false)
        val err = initError
        if (!latched || err != null) {
            closed = true
            releaseOwnershipOnce()
            val reason = err?.message ?: "初始化超时 (>3s)"
            onLog("EGL 直出初始化失败：$reason")
            return false
        }
        onLog("EGL 直出已启动：${width}x${height}@${targetFps}fps（跳过虚拟屏与 SurfaceFlinger）")
        return true
    }

    private fun releaseOwnershipOnce(): Boolean {
        if (!registeredActive || !ownershipReleased.compareAndSet(false, true)) return false
        return activeCount.decrementAndGet() <= 0
    }

    /** 实时更新无线串流 RTT + 编解码头动预测延迟补偿（ms）。 */
    fun setWirelessExtraDelayMs(ms: Float) {
        val clamped = ms.coerceIn(0f, 60f)
        pendingWirelessExtraDelayMs = clamped
        rendererRef?.wirelessExtraDelayMs = clamped
    }

    private fun closeStaleSpaceActivityOnMain() {
        SpaceActivity.streamVirtualDisplayId = -1
        if (SpaceActivity.alive() == null) return
        val latch = CountDownLatch(1)
        mainHandler.post {
            runCatching { SpaceActivity.alive()?.finish() }
            latch.countDown()
        }
        runCatching { latch.await(400, TimeUnit.MILLISECONDS) }
    }

    private fun runGlLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
        var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
        var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
        var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
        var renderer: SpaceRenderer? = null
        var thermalListener: PowerManager.OnThermalStatusChangedListener? = null

        try {
            closeStaleSpaceActivityOnMain()

            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            require(eglDisplay !== EGL14.EGL_NO_DISPLAY) { "eglGetDisplay failed" }
            val vers = IntArray(2)
            require(EGL14.eglInitialize(eglDisplay, vers, 0, vers, 1)) { "eglInitialize failed" }

            val config = chooseEglConfig(eglDisplay)
            eglContext = createEs3Context(eglDisplay, config)
            eglSurface = EGL14.eglCreateWindowSurface(
                eglDisplay,
                config,
                outputSurface,
                intArrayOf(EGL14.EGL_NONE),
                0,
            )
            require(eglSurface !== EGL14.EGL_NO_SURFACE) { "eglCreateWindowSurface failed (0x${Integer.toHexString(EGL14.eglGetError())})" }
            require(EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
                "eglMakeCurrent failed (0x${Integer.toHexString(EGL14.eglGetError())})"
            }

            val fps = targetFps.coerceIn(30, 120)
            val periodNs = 1_000_000_000L / fps
            val store = SpaceStore(appContext)
            val r = SpaceRenderer(appContext).apply {
                setDisplaySize(width, height)
                setDisplayId(Display.INVALID_DISPLAY)
                setRefreshRate(fps.toFloat())
                setDisplayTiming(periodNs, 0L, 0L, height, width)
                setGlasses(store.glasses)
                ecoPowerMode = this@StreamSpaceEngine.ecoPowerMode
                wirelessExtraDelayMs = pendingWirelessExtraDelayMs
                headlessViewToggleCallback = { _ ->
                    onLog("无线模式：请长按眼镜镜腿切换 2D / 3D，或在主机端切换输出分辨率模式")
                }
                val wantedView = if (width >= 3840) GlassesView.SBS_3D else GlassesView.FLAT_2D
                val plan = ViewModeChoice.plan(
                    wantedView,
                    listOf(Triple(width, height, fps.toFloat())),
                    fastestAllowed = true,
                    wide = if (width >= 3840) WideKind.SIDE_BY_SIDE else WideKind.BY_VIEW,
                    glassesMenuOnly = true,
                )
                setViewPlan(plan)
            }
            renderer = r
            rendererRef = r

            r.onSurfaceCreated(null, null)
            r.onSurfaceChanged(null, width, height)

            HeadTracker.acquire(appContext)
            mainHandler.post {
                if (!closed) {
                    PanelHost.connect(appContext)
                    SpaceSession.active = true
                }
            }
            loadLauncherAppsAsync()

            val pm = appContext.getSystemService(PowerManager::class.java)
            if (pm != null) {
                r.setThermalStatus(pm.currentThermalStatus)
                val tl = PowerManager.OnThermalStatusChangedListener { st -> r.setThermalStatus(st) }
                thermalListener = tl
                runCatching { pm.addThermalStatusListener(appContext.mainExecutor, tl) }
            }

            startLatch.countDown()

            var nextFrameNs = System.nanoTime()
            var wasStandby = false
            while (!closed) {
                if (standbyPaused) {
                    wasStandby = true
                    runCatching { Thread.sleep(200L) }
                    continue
                }
                if (wasStandby) {
                    wasStandby = false
                    r.lastVisualActivityMs = SystemClock.uptimeMillis()
                    nextFrameNs = System.nanoTime()
                    onResumeRequestIdr?.invoke()
                }
                r.onDrawFrame(null)
                EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, System.nanoTime())
                if (!EGL14.eglSwapBuffers(eglDisplay, eglSurface)) {
                    Log.w(TAG, "eglSwapBuffers returned false (0x${Integer.toHexString(EGL14.eglGetError())})")
                    break
                }
                val idleMs = (SystemClock.uptimeMillis() - r.lastVisualActivityMs).coerceAtLeast(0L)
                val activePeriodNs = StreamPowerPolicy.effectiveFramePeriodNs(fps, idleMs, ecoPowerMode)
                nextFrameNs += activePeriodNs
                val nowNs = System.nanoTime()
                val remainNs = nextFrameNs - nowNs
                if (remainNs > 0L) {
                    if (activePeriodNs > periodNs) {
                        while (!closed && !standbyPaused) {
                            val leftMs = (nextFrameNs - System.nanoTime()) / 1_000_000L
                            if (leftMs <= 1L) break
                            val idleNow = SystemClock.uptimeMillis() - r.lastVisualActivityMs
                            if (idleNow < StreamPowerPolicy.IDLE_THRESHOLD_MS) {
                                nextFrameNs = System.nanoTime()
                                break
                            }
                            runCatching { Thread.sleep(minOf(leftMs, 8L)) }
                        }
                    } else {
                        val sleepMs = (remainNs - 1_500_000L) / 1_000_000L
                        if (sleepMs > 0L) {
                            runCatching { Thread.sleep(sleepMs) }
                        }
                        val tailNs = nextFrameNs - System.nanoTime()
                        if (tailNs > 0L && !closed) {
                            LockSupport.parkNanos(tailNs)
                        }
                    }
                } else if (nowNs - nextFrameNs > activePeriodNs * 2L) {
                    // 落后超 2 帧时重置节拍，防止连续追帧雪崩
                    nextFrameNs = nowNs
                }
            }
        } catch (t: Throwable) {
            initError = t
            startLatch.countDown()
            Log.w(TAG, "StreamSpaceEngine failed: ${t.message}", t)
        } finally {
            rendererRef = null
            thermalListener?.let { tl ->
                runCatching { appContext.getSystemService(PowerManager::class.java)?.removeThermalStatusListener(tl) }
            }
            runCatching { renderer?.endRecordsAtExit("wireless stream closed") }
            runCatching { renderer?.shutdown() }
            runCatching { HeadTracker.release() }
            val lastOwner = releaseOwnershipOnce()
            val disconnectLatch = CountDownLatch(1)
            mainHandler.post {
                if (lastOwner) {
                    runCatching { PanelHost.disconnect() }
                    SpaceSession.active = false
                    SpaceSession.aim = null
                    SpaceSession.publish(SpaceSnapshot(running = false))
                }
                disconnectLatch.countDown()
            }
            runCatching { disconnectLatch.await(400, TimeUnit.MILLISECONDS) }
            if (eglDisplay !== EGL14.EGL_NO_DISPLAY) {
                runCatching {
                    EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                }
                if (eglSurface !== EGL14.EGL_NO_SURFACE) runCatching { EGL14.eglDestroySurface(eglDisplay, eglSurface) }
                if (eglContext !== EGL14.EGL_NO_CONTEXT) runCatching { EGL14.eglDestroyContext(eglDisplay, eglContext) }
                runCatching { EGL14.eglTerminate(eglDisplay) }
            }
        }
    }

    private fun loadLauncherAppsAsync() {
        Thread({
            val installed = InstalledApps(appContext)
            val found = runCatching { AppCatalog.prepare(installed.load(), appContext.packageName) }.getOrDefault(emptyList())
            SpaceSession.send(SpaceCommand.LauncherApps(found))
        }, "stream-apps-load").start()
    }

    private fun chooseEglConfig(display: EGLDisplay): EGLConfig {
        val configs = arrayOfNulls<EGLConfig>(1)
        val num = IntArray(1)
        val withRecordable = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT_KHR,
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE,
        )
        if (EGL14.eglChooseConfig(display, withRecordable, 0, configs, 0, 1, num, 0) && num[0] > 0 && configs[0] != null) {
            return configs[0]!!
        }
        val plain = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT_KHR,
            EGL14.EGL_NONE,
        )
        require(EGL14.eglChooseConfig(display, plain, 0, configs, 0, 1, num, 0) && num[0] > 0 && configs[0] != null) {
            "eglChooseConfig failed"
        }
        return configs[0]!!
    }

    private fun createEs3Context(display: EGLDisplay, config: EGLConfig): EGLContext {
        val highPrioAttr = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION, 3,
            EGL_CONTEXT_PRIORITY_LEVEL_IMG, EGL_CONTEXT_PRIORITY_HIGH_IMG,
            EGL14.EGL_NONE,
        )
        val hi = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, highPrioAttr, 0)
        if (hi !== EGL14.EGL_NO_CONTEXT) return hi
        val plainAttr = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
        val ctx = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, plainAttr, 0)
        require(ctx !== EGL14.EGL_NO_CONTEXT) { "eglCreateContext failed" }
        return ctx
    }

    fun close() {
        if (closed) return
        closed = true
        runCatching { worker?.join(1_500L) }
        worker = null
    }

    companion object {
        private const val TAG = "StreamSpaceEngine"
        private val activeCount = AtomicInteger(0)
        val isActive: Boolean get() = activeCount.get() > 0

        private const val EGL_OPENGL_ES3_BIT_KHR = 0x0040
        private const val EGL_RECORDABLE_ANDROID = 0x3142
        private const val EGL_CONTEXT_PRIORITY_LEVEL_IMG = 0x3100
        private const val EGL_CONTEXT_PRIORITY_HIGH_IMG = 0x3101
    }
}
