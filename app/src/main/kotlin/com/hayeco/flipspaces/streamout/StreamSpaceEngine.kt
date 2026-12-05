package com.hayeco.flipspaces.streamout

import android.content.Context
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.os.PowerManager
import android.os.Process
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.LockSupport

/**
 * 1.7.0: 无头 EGL3 空间渲染直出引擎。
 * - 直接在独立高优 GL 线程把 [SpaceRenderer] 渲染进 [EncoderOut.inputSurface]；
 * - 彻底跳过 Android `VirtualDisplay`（60Hz 天花板）、`SpacePresentation` 与 SurfaceFlinger 额外合成周期，
 *   真正解锁 60 / 90 / 120 fps 精准帧控并绕过 ColorOS `launchDisplayId` 限制。
 */
class StreamSpaceEngine(
    private val appContext: Context,
    private val outputSurface: Surface,
    private val width: Int,
    private val height: Int,
    private val targetFps: Int,
    private val onLog: (String) -> Unit = {},
) {
    @Volatile private var closed = false
    private val startLatch = CountDownLatch(1)
    private var initError: Throwable? = null
    private var worker: Thread? = null

    fun start(): Boolean {
        worker = Thread({ runGlLoop() }, "stream-space-gl").apply { start() }
        runCatching { startLatch.await(3, TimeUnit.SECONDS) }
        val err = initError
        if (err != null) {
            onLog("EGL 直出初始化失败：${err.message}")
            return false
        }
        onLog("EGL 直出已启动：${width}x${height}@${targetFps}fps（跳过虚拟屏与 SurfaceFlinger）")
        return true
    }

    private fun runGlLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
        var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
        var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
        var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
        var renderer: SpaceRenderer? = null
        var thermalListener: PowerManager.OnThermalStatusChangedListener? = null

        try {
            // 关闭可能残留的手机端 SpaceActivity，防止双空间同时争夺 PanelHost
            SpaceActivity.streamVirtualDisplayId = -1
            runCatching { SpaceActivity.alive()?.finish() }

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
                val wantedView = if (width >= 3840) GlassesView.SBS_3D else GlassesView.FLAT_2D
                val plan = ViewModeChoice.plan(
                    wantedView,
                    listOf(Triple(width, height, fps.toFloat())),
                    fastestAllowed = true,
                    wide = WideKind.BY_VIEW,
                    glassesMenuOnly = true,
                )
                setViewPlan(plan)
            }
            renderer = r

            r.onSurfaceCreated(null, null)
            r.onSurfaceChanged(null, width, height)

            HeadTracker.acquire(appContext)
            PanelHost.connect(appContext)
            SpaceSession.active = true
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
            while (!closed) {
                r.onDrawFrame(null)
                EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, System.nanoTime())
                if (!EGL14.eglSwapBuffers(eglDisplay, eglSurface)) {
                    Log.w(TAG, "eglSwapBuffers returned false (0x${Integer.toHexString(EGL14.eglGetError())})")
                    break
                }
                nextFrameNs += periodNs
                val nowNs = System.nanoTime()
                val remainNs = nextFrameNs - nowNs
                if (remainNs > 0L) {
                    val sleepMs = (remainNs - 1_500_000L) / 1_000_000L
                    if (sleepMs > 0L) {
                        runCatching { Thread.sleep(sleepMs) }
                    }
                    val tailNs = nextFrameNs - System.nanoTime()
                    if (tailNs > 0L && !closed) {
                        LockSupport.parkNanos(tailNs)
                    }
                } else if (nowNs - nextFrameNs > periodNs * 2L) {
                    // 落后超 2 帧时重置节拍，防止连续追帧雪崩
                    nextFrameNs = nowNs
                }
            }
        } catch (t: Throwable) {
            initError = t
            startLatch.countDown()
            Log.w(TAG, "StreamSpaceEngine failed: ${t.message}", t)
        } finally {
            thermalListener?.let { tl ->
                runCatching { appContext.getSystemService(PowerManager::class.java)?.removeThermalStatusListener(tl) }
            }
            runCatching { renderer?.endRecordsAtExit("wireless stream closed") }
            runCatching { renderer?.shutdown() }
            runCatching { HeadTracker.release() }
            SpaceSession.active = false
            SpaceSession.aim = null
            SpaceSession.publish(SpaceSnapshot(running = false))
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
        private const val EGL_OPENGL_ES3_BIT_KHR = 0x0040
        private const val EGL_RECORDABLE_ANDROID = 0x3142
        private const val EGL_CONTEXT_PRIORITY_LEVEL_IMG = 0x3100
        private const val EGL_CONTEXT_PRIORITY_HIGH_IMG = 0x3101
    }
}
