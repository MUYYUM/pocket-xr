package com.hayeco.flipspaces.streamin

import android.Manifest
import android.app.Activity
import android.app.Presentation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PorterDuff
import com.hayeco.flipspaces.GlassesAutoOpen
import com.hayeco.flipspaces.core.DisplaySelector
import com.hayeco.flipspaces.core.ShizukuStatus
import com.hayeco.flipspaces.core.spatial.DetectedGesture
import com.hayeco.flipspaces.core.spatial.GlassesGesture
import com.hayeco.flipspaces.core.spatial.GlassesGestureDetector
import com.hayeco.flipspaces.platform.DisplayMonitor
import com.hayeco.flipspaces.platform.ShizukuBridge
import com.hayeco.flipspaces.spatial.HeadTracker
import com.hayeco.flipspaces.spatial.SpaceActivity
import com.hayeco.flipspaces.streamlink.LanDiscovery
import com.hayeco.flipspaces.streamlink.P2pLink
import com.hayeco.flipspaces.streamlink.Wire
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * 1.6.52 / 1.8.0: GOOVIS D4 Lite 与双屏手机（Edge S Pro 等）通用的无线串流显示端。
 * - 支持多主机并发待机接入（如一加 11 + Windows 电脑）与 `<150ms` 无断线一键切换；
 * - 支持 **GOOVIS D4 Lite (RK3588S)** 单屏直投模式：无外接副屏时自动全屏输出至主屏，支持遥控器/方向键焦点导航、左右键盲切主机、与悬浮 HUD 菜单；
 * - 兼容双屏手机插入 **VITURE Pro Gen1 (35CA:101D)** 时通过 [Presentation] 投射纯画面与手机口袋黑屏防误触。
 */
class InDisplayActivity : Activity(), StreamIn.Listener {
    private lateinit var glassesStatusView: TextView
    private lateinit var liveStatsView: TextView
    private lateinit var hostsContainer: LinearLayout
    private lateinit var logView: TextView
    private lateinit var scrollView: ScrollView
    private lateinit var contentScroll: ScrollView
    private lateinit var previewHolderView: FrameLayout
    private lateinit var previewSurfaceView: SurfaceView
    private lateinit var previewHintView: TextView
    private lateinit var fullScreenSurfaceView: SurfaceView
    private lateinit var boxBannerView: TextView
    private lateinit var boxHudOverlay: FrameLayout
    private lateinit var hudTitleView: TextView
    private lateinit var hudHostsContainer: LinearLayout
    private lateinit var hudFirstFocusBtn: Button
    private lateinit var hudLayoutBtn: Button
    private lateinit var hudScaleBtn: Button
    private lateinit var hudBackdropBtn: Button
    private lateinit var hudEyeModeBtn: Button
    private lateinit var hudHeadTrackBtn: Button
    private lateinit var hudCursorModeBtn: Button
    private lateinit var consoleLayoutBtn: Button
    private lateinit var consoleBackdropBtn: Button
    private lateinit var consoleEyeModeBtn: Button
    private lateinit var consoleHeadTrackBtn: Button
    private lateinit var consoleCursorModeBtn: Button
    private lateinit var pocketOverlay: FrameLayout
    private lateinit var gestureOverlay: FrameLayout
    private lateinit var gestureStatusLiveView: TextView
    private lateinit var gestureToggleBtn: Button
    private lateinit var gestureSensBtn: Button
    private lateinit var gesturePolarityBtn: Button
    private lateinit var gestureCloseBtn: Button
    private val gestureBindButtons = LinkedHashMap<GlassesGesture, Button>()
    private lateinit var consoleGestureBtn: Button
    private lateinit var uiTwinWrap: SbsTwinViewGroup

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var displayManager: DisplayManager
    private lateinit var displayMonitor: DisplayMonitor

    private var session: StreamIn? = null
    private var p2p: P2pLink? = null
    private var lanBroadcaster: LanDiscovery.Broadcaster? = null
    private var presentation: GlassesStreamPresentation? = null
    @Volatile private var activeGlassesDisplayId: Int = -1
    @Volatile private var activeGlassesW: Int = 0
    @Volatile private var activeGlassesH: Int = 0
    private var previewSurface: Surface? = null
    private var fullScreenSurface: Surface? = null
    private var fullScreenSurfaceW: Int = 0
    private var fullScreenSurfaceH: Int = 0
    private var boxModeEnabled: Boolean = false
    private var defaultBoxDevice: Boolean = false
    private var currentModeNote: String = ""
    private var isExternalDisplayActive: Boolean = false
    private var lastMismatchShown: String? = null
    private var lastMismatchSyncMs: Long = 0L
    private var forcedScaleWarning: String? = null
    private var lastForcedWarnLogged: String? = null
    private var lastKnownPhysW: Int = 0
    private var lastSizeResetAttemptMs: Long = 0L
    private var sizeResetAttemptsInEpisode: Int = 0
    private var requestedShizukuPerm: Boolean = false
    @Volatile private var gestureSuppressUntilMs: Long = 0L
    private var warnedLowDisplayVolume: Boolean = false
    private var lastPolledPhysW: Int = 0
    private var lastPolledPhysH: Int = 0
    private var lastPolledLogicalW: Int = 0
    private var gestureOverlayVisible: Boolean = false
    private var gesturesEnabled: Boolean = true
    private var gestureSensitivityPct: Int = 100
    private var gestureInvertSide: Boolean = false
    private val gestureBindings = LinkedHashMap<GlassesGesture, GestureAction>()
    private val gestureDetector = GlassesGestureDetector()
    private var boxFullscreenActive: Boolean = false
    private var forceShowConsole: Boolean = false
    private var hasVideoFrame: Boolean = false
    private var boxHudVisible: Boolean = false
    private var currentHosts: List<StreamIn.HostInfo> = emptyList()
    private var wallLayoutMode: WallLayoutMode = WallLayoutMode.AUTO
    private var lastEffectiveLayout: WallLayoutMode = WallLayoutMode.SINGLE_FOCUS
    private var wallScalePreset: WallScalePreset = WallScalePreset.STANDARD
    private var wallBackdropMode: WallBackdropMode = WallBackdropMode.AR_TRANSPARENT
    private var wallOutputEyeMode: WallOutputEyeMode = WallOutputEyeMode.AUTO
    private var headTrackingEnabled: Boolean = true
    private var displayCursorMode: DisplayCursorMode = DisplayCursorMode.OFF
    private var cursorX: Float = 0.5f
    private var cursorY: Float = 0.5f
    private var cursorPressed: Boolean = false
    private var cursorDirX: Float = 0f
    private var cursorDirY: Float = 0f
    private var cursorHoldSteps: Int = 0
    private var touchCursorActive: Boolean = false
    private var touchLastX: Float = 0f
    private var touchLastY: Float = 0f
    private var touchDownX: Float = 0f
    private var touchDownY: Float = 0f
    private var touchMoved: Boolean = false
    private var physicalMouseSeen: Boolean = false
    private var lastActiveStreamW: Int = 0
    private var wallRenderer: MultiScreenWallRenderer? = null
    private var wallAttachedSurface: Surface? = null
    private var wallAttachedW: Int = 0
    private var wallAttachedH: Int = 0
    private var pocketShieldOn: Boolean = false
    private var autoOpenedApplied: Boolean = false
    private var backCallback: OnBackInvokedCallback? = null
    private val logLines = ArrayList<String>()

    private val hideBannerTask = Runnable {
        if (::boxBannerView.isInitialized) {
            boxBannerView.visibility = View.GONE
        }
    }

    private val hideHudTask = Runnable {
        if (boxFullscreenActive && hasVideoFrame) {
            setBoxHudVisible(false)
        }
    }

    private val cursorTickTask: Runnable = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            when (displayCursorMode) {
                DisplayCursorMode.DPAD_CURSOR -> {
                    if (cursorDirX != 0f || cursorDirY != 0f) {
                        cursorHoldSteps = (cursorHoldSteps + 1).coerceAtMost(40)
                        val speed = 0.008f + (cursorHoldSteps / 40f) * 0.016f
                        cursorX = (cursorX + cursorDirX * speed).coerceIn(0.02f, 0.98f)
                        cursorY = (cursorY + cursorDirY * speed).coerceIn(0.02f, 0.98f)
                        pushCursorState(sendToHost = true)
                        mainHandler.postDelayed(this, 16L)
                    }
                }
                DisplayCursorMode.HEAD_AIR_MOUSE -> {
                    val pos = wallRenderer?.currentHeadAirCursor()
                    if (pos != null) {
                        cursorX = pos.first
                        cursorY = pos.second
                        pushCursorState(sendToHost = true)
                    }
                    mainHandler.postDelayed(this, 16L)
                }
                DisplayCursorMode.OFF -> Unit
            }
        }
    }

    private val unlockPocketTask = Runnable {
        setPocketShield(false)
    }

    private val volumeRecenterTask = Runnable {
        if (pocketShieldOn) {
            wallRenderer?.recenter()
            if (session?.sendRecenter() == true || wallRenderer != null) {
                buzzOnce()
                appendLog("口袋盲操：长按音量下已回正视角")
            }
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {
            mainHandler.post { refreshDisplayTarget() }
        }
        override fun onDisplayRemoved(displayId: Int) {
            mainHandler.post { refreshDisplayTarget() }
        }
        override fun onDisplayChanged(displayId: Int) {
            mainHandler.post { refreshDisplayTarget() }
        }
    }

    private val displayPollTask: Runnable = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            val nextDelay = checkSilentDisplayModeChange()
            mainHandler.postDelayed(this, nextDelay)
        }
    }

    private val shizukuPermListener = rikka.shizuku.Shizuku.OnRequestPermissionResultListener { _, grantResult ->
        if (grantResult == PackageManager.PERMISSION_GRANTED) {
            mainHandler.post {
                sizeResetAttemptsInEpisode = 0
                lastSizeResetAttemptMs = 0L
                appendLog("已获 Shizuku 授权，切 3D 时将自动解除 GOOVIS 缩放")
                showBoxBanner("Shizuku 已授权：切 3D 将自动恢复 3840×1080")
                refreshDisplayTarget()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        GlassesAutoOpen.streamDisplayActive = true
        SpaceActivity.alive()?.finish()
        HeadTracker.acquire(this)
        runCatching { rikka.shizuku.Shizuku.addRequestPermissionResultListener(shizukuPermListener) }
        StreamInKeepAliveService.onStopRequested = { runOnUiThread { if (!isFinishing) finish() } }
        StreamInKeepAliveService.start(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val cb = OnBackInvokedCallback {
                if (!handleCustomBack()) finish()
            }
            backCallback = cb
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb)
        }

        displayManager = getSystemService(DisplayManager::class.java)
        displayMonitor = DisplayMonitor(this)

        val streamPrefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val hasTouch = packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
        val defaultBox = isBoxDisplayDevice(Build.MANUFACTURER, Build.MODEL, Build.BOARD, hasTouch)
        defaultBoxDevice = defaultBox
        boxModeEnabled = if (streamPrefs.contains(KEY_BOX_FULLSCREEN)) {
            streamPrefs.getBoolean(KEY_BOX_FULLSCREEN, defaultBox)
        } else {
            defaultBox
        }
        if (streamPrefs.getInt(KEY_LAYOUT_SCHEMA_VER, 1) < CURRENT_LAYOUT_SCHEMA_VER) {
            streamPrefs.edit()
                .putString(KEY_WALL_LAYOUT, WallLayoutMode.AUTO.name)
                .putString(KEY_OUTPUT_EYE_MODE, WallOutputEyeMode.AUTO.name)
                .putInt(KEY_LAYOUT_SCHEMA_VER, CURRENT_LAYOUT_SCHEMA_VER)
                .apply()
        }
        wallLayoutMode = runCatching {
            WallLayoutMode.valueOf(streamPrefs.getString(KEY_WALL_LAYOUT, WallLayoutMode.AUTO.name) ?: WallLayoutMode.AUTO.name)
        }.getOrDefault(WallLayoutMode.AUTO)
        wallScalePreset = runCatching {
            WallScalePreset.valueOf(streamPrefs.getString(KEY_WALL_SCALE, WallScalePreset.STANDARD.name) ?: WallScalePreset.STANDARD.name)
        }.getOrDefault(WallScalePreset.STANDARD)
        wallBackdropMode = runCatching {
            WallBackdropMode.valueOf(streamPrefs.getString(KEY_WALL_BACKDROP, WallBackdropMode.AR_TRANSPARENT.name) ?: WallBackdropMode.AR_TRANSPARENT.name)
        }.getOrDefault(WallBackdropMode.AR_TRANSPARENT)
        // Cold start always auto-detects the glasses' physical 2D/3D mode so stale FORCE_2D_MONO never clips half an eye.
        wallOutputEyeMode = WallOutputEyeMode.AUTO
        // Cold start always re-arms 3DoF head tracking so accidental 0DoF toggles never persist across launches.
        headTrackingEnabled = true
        streamPrefs.edit().putBoolean(KEY_HEAD_TRACKING, true).apply()
        displayCursorMode = runCatching {
            DisplayCursorMode.valueOf(streamPrefs.getString(KEY_CURSOR_MODE, DisplayCursorMode.OFF.name) ?: DisplayCursorMode.OFF.name)
        }.getOrDefault(DisplayCursorMode.OFF)
        loadGesturePrefs(streamPrefs)

        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()

        val rootWrap = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }

        fullScreenSurfaceView = SurfaceView(this).apply {
            visibility = View.GONE
            holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(holder: SurfaceHolder) {
                    fullScreenSurface = holder.surface
                    updateActiveOutputSurface()
                }
                override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                    fullScreenSurface = holder.surface
                    fullScreenSurfaceW = width
                    fullScreenSurfaceH = height
                    val m = displayManager.getDisplay(Display.DEFAULT_DISPLAY)?.mode
                    val physW = m?.physicalWidth?.takeIf { it > 0 } ?: activeGlassesW
                    uiTwinWrap.setTwinMode(physW >= 3840 && width >= 3840)
                    updateActiveOutputSurface()
                    if (!isMultiWallEffective() && wallOutputEyeMode == WallOutputEyeMode.AUTO && width > 0 && height > 0) {
                        session?.requestResolutionSync(width, height)
                    }
                }
                override fun surfaceDestroyed(holder: SurfaceHolder) {
                    fullScreenSurface = null
                    fullScreenSurfaceW = 0
                    fullScreenSurfaceH = 0
                    updateActiveOutputSurface()
                }
            })
            setOnClickListener {
                if (boxFullscreenActive) {
                    setBoxHudVisible(!boxHudVisible)
                }
            }
            setOnTouchListener { _, ev ->
                if (!boxFullscreenActive || displayCursorMode == DisplayCursorMode.OFF) {
                    false
                } else {
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            touchCursorActive = true
                            touchLastX = ev.x
                            touchLastY = ev.y
                            touchDownX = ev.x
                            touchDownY = ev.y
                            touchMoved = false
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val eyeW = (width / if (WallLayoutMath.resolveSbsOutput(width, height, wallOutputEyeMode)) 2f else 1f).coerceAtLeast(320f)
                            val hPx = height.toFloat().coerceAtLeast(240f)
                            val dx = (ev.x - touchLastX) / eyeW
                            val dy = (ev.y - touchLastY) / hPx
                            touchLastX = ev.x
                            touchLastY = ev.y
                            if (kotlin.math.hypot((ev.x - touchDownX).toDouble(), (ev.y - touchDownY).toDouble()) > 14.0) {
                                touchMoved = true
                            }
                            cursorX = (cursorX + dx * 1.4f).coerceIn(0.02f, 0.98f)
                            cursorY = (cursorY + dy * 1.4f).coerceIn(0.02f, 0.98f)
                            pushCursorState(sendToHost = true)
                        }
                        MotionEvent.ACTION_UP -> {
                            if (touchCursorActive && !touchMoved) {
                                cursorPressed = true
                                pushCursorState(sendToHost = false)
                                session?.sendPointer(Wire.PTR_DOWN, cursorX, cursorY, 1)
                                mainHandler.postDelayed({
                                    cursorPressed = false
                                    pushCursorState(sendToHost = false)
                                    session?.sendPointer(Wire.PTR_UP, cursorX, cursorY, 0)
                                }, 80L)
                            }
                            touchCursorActive = false
                        }
                        MotionEvent.ACTION_CANCEL -> touchCursorActive = false
                    }
                    true
                }
            }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#080C12"))
            setPadding(px(18), px(20), px(18), px(14))
        }

        val devLabel = friendlyDeviceName()
        val title = TextView(this).apply {
            text = "Pocket XR · 多屏同屏空间显示"
            textSize = 20f
            setTextColor(Color.parseColor("#F1F5F9"))
        }
        val sub = TextView(this).apply {
            text = "设备：$devLabel · 多主机同屏并发渲染与 3D 弧形空间墙 · IP：${localIpv4()}"
            textSize = 12.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, px(4), 0, px(12))
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundRect("#101722", px(14), "#223044")
            setPadding(px(16), px(14), px(16), px(14))
        }

        glassesStatusView = TextView(this).apply {
            text = "显示模式：检测中…"
            textSize = 13f
            setTextColor(Color.parseColor("#F1F5F9"))
        }
        liveStatsView = TextView(this).apply {
            text = "等待主机（一加 11 / Edge S Pro / PC）接入… · IMU: ${imuTag()}"
            textSize = 12.5f
            setTextColor(Color.parseColor("#2DD4BF"))
            setPadding(0, px(6), 0, px(8))
        }

        val hostsTitle = TextView(this).apply {
            text = "已接入主机（支持同屏并发渲染与声音/焦点秒切）"
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, px(2), 0, px(4))
        }
        hostsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, px(8))
        }

        val btnRow1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val p2pBtn = makeBtn("WiFi Direct 建组 (5GHz)", "#2563EB").apply {
            setOnClickListener { startP2pGroup() }
        }
        val restartBtn = makeBtn("重置监听", "#161F2E").apply {
            setOnClickListener { restartStreamSession() }
        }
        val closeBtn = makeBtn("退出", "#7F1D1D").apply {
            setOnClickListener { finish() }
        }
        val lpMain = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f).apply { rightMargin = px(6) }
        val lpMid = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f).apply { rightMargin = px(6) }
        val lpEnd = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        btnRow1.addView(p2pBtn, lpMain)
        btnRow1.addView(restartBtn, lpMid)
        btnRow1.addView(closeBtn, lpEnd)

        val btnRow2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, px(8), 0, 0)
        }
        consoleLayoutBtn = makeBtn("布局：${wallLayoutMode.label}", "#122E32").apply {
            setOnClickListener { cycleWallLayoutMode(streamPrefs) }
        }
        consoleBackdropBtn = makeBtn("背景：${wallBackdropMode.label}", "#131C2B").apply {
            setOnClickListener { cycleWallBackdropMode(streamPrefs) }
        }
        val recenterBtn = makeBtn("回正视角", "#131C2B").apply {
            setOnClickListener {
                wallRenderer?.recenter()
                val sent = session?.sendRecenter() == true
                appendLog(if (sent || wallRenderer != null) "已本地+远端同步回正视角" else "尚未连接主机，无法回正视角")
            }
        }
        val pocketBtn = makeBtn("口袋锁屏", "#161F2E").apply {
            setOnClickListener { setPocketShield(true) }
        }
        val lpQuad0 = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f).apply { rightMargin = px(6) }
        val lpQuad1 = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f).apply { rightMargin = px(6) }
        val lpQuad2 = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f).apply { rightMargin = px(6) }
        val lpQuad3 = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f)
        btnRow2.addView(consoleLayoutBtn, lpQuad0)
        btnRow2.addView(consoleBackdropBtn, lpQuad1)
        btnRow2.addView(recenterBtn, lpQuad2)
        btnRow2.addView(pocketBtn, lpQuad3)

        val btnRow3 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, px(8), 0, 0)
        }
        consoleEyeModeBtn = makeBtn("2D/3D：${wallOutputEyeMode.label}", "#131C2B").apply {
            setOnClickListener { cycleOutputEyeMode(streamPrefs) }
        }
        consoleHeadTrackBtn = makeBtn(if (headTrackingEnabled) "头追：3DoF悬停" else "头追：0DoF跟随", if (headTrackingEnabled) "#122E32" else "#1E293B").apply {
            setOnClickListener { toggleHeadTracking(streamPrefs) }
        }
        consoleCursorModeBtn = makeBtn("鼠标：${displayCursorMode.label}", if (displayCursorMode != DisplayCursorMode.OFF) "#122E32" else "#131C2B").apply {
            setOnClickListener { cycleDisplayCursorMode(streamPrefs) }
        }
        val consoleRefreshBtn = makeBtn("刷新防卡", "#131C2B").apply {
            setOnClickListener { triggerManualRefresh() }
        }
        val lpR3Quad0 = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f).apply { rightMargin = px(6) }
        val lpR3Quad1 = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.1f).apply { rightMargin = px(6) }
        val lpR3Quad2 = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f).apply { rightMargin = px(6) }
        val lpR3Quad3 = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f)
        btnRow3.addView(consoleEyeModeBtn, lpR3Quad0)
        btnRow3.addView(consoleHeadTrackBtn, lpR3Quad1)
        btnRow3.addView(consoleCursorModeBtn, lpR3Quad2)
        btnRow3.addView(consoleRefreshBtn, lpR3Quad3)

        val btnRow4 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, px(8), 0, 0)
        }
        val modeSpaceBtn = makeBtn("空间桌面", "#131C2B").apply {
            setOnClickListener {
                startActivity(
                    Intent(this@InDisplayActivity, com.hayeco.flipspaces.TrackpadActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                )
                finish()
            }
        }
        val modeDexBtn = makeBtn("桌面DeX", "#122E32").apply {
            setOnClickListener {
                startActivity(
                    Intent(this@InDisplayActivity, com.hayeco.flipspaces.DesktopModeActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                )
                finish()
            }
        }
        val modePcBtn = makeBtn("PC串流", "#131C2B").apply {
            setOnClickListener {
                startActivity(
                    Intent(this@InDisplayActivity, com.hayeco.flipspaces.XrHomeActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                )
                finish()
            }
        }
        val modeHostBtn = makeBtn("切主机端", "#131C2B").apply {
            setOnClickListener {
                startActivity(
                    Intent(this@InDisplayActivity, com.hayeco.flipspaces.streamout.OutHostActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                )
                finish()
            }
        }
        val exitSpaceBtn = makeBtn("退出空间", "#3B1822").apply {
            setOnClickListener {
                com.hayeco.flipspaces.AppExit.closeSpaceOnly(this@InDisplayActivity, "display console")
                startActivity(
                    Intent(this@InDisplayActivity, com.hayeco.flipspaces.DesktopModeActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                )
                finish()
            }
        }
        val lpFive = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = px(5) }
        val lpFiveEnd = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        btnRow4.addView(modeSpaceBtn, lpFive)
        btnRow4.addView(modeDexBtn, lpFive)
        btnRow4.addView(modePcBtn, lpFive)
        btnRow4.addView(modeHostBtn, lpFive)
        btnRow4.addView(exitSpaceBtn, lpFiveEnd)

        val btnRow5 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, px(8), 0, 0)
        }
        consoleGestureBtn = makeBtn(
            "镜腿手势：${if (gesturesEnabled) "已开" else "已关"} · 点击自定义敲击/摇头（1/2/3敲 · 重敲 · 左右腿）",
            if (gesturesEnabled) "#122E32" else "#161F2E",
        ).apply {
            setOnClickListener { openGestureSettingsOverlay() }
        }
        btnRow5.addView(consoleGestureBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        card.addView(glassesStatusView)
        card.addView(liveStatsView)
        card.addView(hostsTitle)
        card.addView(hostsContainer)
        card.addView(btnRow1)
        card.addView(btnRow2)
        card.addView(btnRow3)
        card.addView(btnRow4)
        card.addView(btnRow5)

        val boxModeSwitch = Switch(this).apply {
            text = "GOOVIS D4 Lite / 单屏直投全屏模式（来流自动隐去控制台）"
            isChecked = boxModeEnabled
            setTextColor(Color.parseColor("#E8EEF5"))
            setPadding(0, px(10), 0, px(4))
            setOnCheckedChangeListener { _, checked ->
                boxModeEnabled = checked
                forceShowConsole = false
                streamPrefs.edit().putBoolean(KEY_BOX_FULLSCREEN, checked).apply()
                refreshDisplayTarget()
            }
        }
        val autoOpenSwitch = Switch(this).apply {
            text = "插上眼镜 / 打开应用时自动进入串流显示模式"
            isChecked = streamPrefs.getBoolean(KEY_AUTO_OPEN_DISPLAY, defaultBox)
            setTextColor(Color.parseColor("#E8EEF5"))
            setPadding(0, px(4), 0, px(4))
            setOnCheckedChangeListener { _, checked ->
                streamPrefs.edit().putBoolean(KEY_AUTO_OPEN_DISPLAY, checked).apply()
            }
        }
        val autoPocketSwitch = Switch(this).apply {
            text = "插镜自启时自动进黑屏口袋遮罩"
            isChecked = streamPrefs.getBoolean(KEY_AUTO_POCKET_SHIELD, false)
            setTextColor(Color.parseColor("#98A4B3"))
            setPadding(0, px(2), 0, px(2))
            setOnCheckedChangeListener { _, checked ->
                streamPrefs.edit().putBoolean(KEY_AUTO_POCKET_SHIELD, checked).apply()
            }
        }
        card.addView(boxModeSwitch)
        card.addView(autoOpenSwitch)
        card.addView(autoPocketSwitch)

        previewHintView = TextView(this).apply {
            text = "预览窗口（手机调试时显示；接副屏眼镜或启用单屏全屏直投时自动切换全屏）"
            textSize = 11.5f
            setTextColor(Color.parseColor("#98A4B3"))
            setPadding(0, px(10), 0, px(4))
        }

        previewSurfaceView = SurfaceView(this)
        previewSurfaceView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                previewSurface = holder.surface
                updateActiveOutputSurface()
            }
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                previewSurface = holder.surface
                updateActiveOutputSurface()
            }
            override fun surfaceDestroyed(holder: SurfaceHolder) {
                previewSurface = null
                updateActiveOutputSurface()
            }
        })
        previewHolderView = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(previewSurfaceView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        val previewParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(150)).apply {
            bottomMargin = px(8)
        }

        logView = TextView(this).apply {
            text = "就绪（局域网广播已开启 | 固定 P2P 组名：${P2pLink.GROUP_SSID}）"
            textSize = 12f
            setTextColor(Color.parseColor("#B6C2D1"))
            setPadding(px(12), px(10), px(12), px(10))
        }
        scrollView = ScrollView(this).apply {
            background = roundRect("#0B1018", px(12), "#1C2738")
            addView(logView)
            setOnTouchListener { v, _ ->
                v.parent?.requestDisallowInterceptTouchEvent(true)
                false
            }
        }
        val logParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(140))

        root.addView(title)
        root.addView(sub)
        root.addView(card)
        root.addView(previewHintView)
        root.addView(previewHolderView, previewParams)
        root.addView(scrollView, logParams)

        contentScroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(Color.parseColor("#080C12"))
            addView(root, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        // GOOVIS D4 Lite 全屏遥控器悬浮菜单（方向键选择，确认键执行，菜单/返回呼出）
        boxHudOverlay = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(if (wallBackdropMode == WallBackdropMode.AR_TRANSPARENT) Color.TRANSPARENT else Color.parseColor("#7A04070B"))
            val hudCard = LinearLayout(this@InDisplayActivity).apply {
                orientation = LinearLayout.VERTICAL
                background = roundRect("#E6101722", px(14), "#263449")
                setPadding(px(18), px(16), px(18), px(16))
            }
            hudTitleView = TextView(this@InDisplayActivity).apply {
                text = "GOOVIS D4 Lite · ${wallLayoutMode.label}（方向键选焦点 / 切换多屏布局）"
                textSize = 13.5f
                setTextColor(Color.parseColor("#F1F5F9"))
                setPadding(0, 0, 0, px(8))
            }
            hudHostsContainer = LinearLayout(this@InDisplayActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 0, 0, px(10))
            }
            val hudActions = LinearLayout(this@InDisplayActivity).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val hudActions2 = LinearLayout(this@InDisplayActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, px(6), 0, 0)
            }
            hudFirstFocusBtn = makeBtn("切主机", "#2563EB").apply {
                textSize = 11.5f
                setPadding(px(10), px(7), px(10), px(7))
                setOnClickListener {
                    val next = session?.switchNextHost()
                    showBoxBanner(if (next != null) "已切换焦点主机：${next.name}" else "当前只有 1 台主机")
                    resetHudAutoHide()
                }
            }
            hudLayoutBtn = makeBtn("布局：${wallLayoutMode.label}", "#122E32").apply {
                textSize = 11.5f
                setPadding(px(10), px(7), px(10), px(7))
                setOnClickListener {
                    cycleWallLayoutMode(streamPrefs)
                    resetHudAutoHide()
                }
            }
            hudEyeModeBtn = makeBtn("2D/3D：${wallOutputEyeMode.label}", "#131C2B").apply {
                textSize = 11.5f
                setPadding(px(10), px(7), px(10), px(7))
                setOnClickListener {
                    cycleOutputEyeMode(streamPrefs)
                    resetHudAutoHide()
                }
            }
            hudHeadTrackBtn = makeBtn(if (headTrackingEnabled) "头追：3DoF" else "头追：0DoF", if (headTrackingEnabled) "#122E32" else "#1E293B").apply {
                textSize = 11.5f
                setPadding(px(10), px(7), px(10), px(7))
                setOnClickListener {
                    toggleHeadTracking(streamPrefs)
                    resetHudAutoHide()
                }
            }
            hudCursorModeBtn = makeBtn("鼠标：${displayCursorMode.label}", if (displayCursorMode != DisplayCursorMode.OFF) "#122E32" else "#131C2B").apply {
                textSize = 11.5f
                setPadding(px(10), px(7), px(10), px(7))
                setOnClickListener {
                    cycleDisplayCursorMode(streamPrefs)
                    resetHudAutoHide()
                }
            }
            val hudRecenterBtn = makeBtn("回正", "#131C2B").apply {
                textSize = 11.5f
                setPadding(px(10), px(7), px(10), px(7))
                setOnClickListener {
                    wallRenderer?.recenter()
                    session?.sendRecenter()
                    showBoxBanner("已同步回正视角")
                    resetHudAutoHide()
                }
            }
            hudScaleBtn = makeBtn("缩放：${wallScalePreset.label}", "#131C2B").apply {
                textSize = 11.5f
                setPadding(px(9), px(7), px(9), px(7))
                setOnClickListener {
                    cycleWallScalePreset(streamPrefs)
                    resetHudAutoHide()
                }
            }
            hudBackdropBtn = makeBtn("背景：${wallBackdropMode.label}", "#131C2B").apply {
                textSize = 11.5f
                setPadding(px(9), px(7), px(9), px(7))
                setOnClickListener {
                    cycleWallBackdropMode(streamPrefs)
                    resetHudAutoHide()
                }
            }
            val hudHostDockBtn = makeBtn("主机Dock", "#131C2B").apply {
                textSize = 11.5f
                setPadding(px(9), px(7), px(9), px(7))
                setOnClickListener {
                    session?.sendPointer(Wire.PTR_DOCK)
                    showBoxBanner("已呼出主机应用 Dock")
                    resetHudAutoHide()
                }
            }
            val hudHostBackBtn = makeBtn("主机返回", "#131C2B").apply {
                textSize = 11.5f
                setPadding(px(9), px(7), px(9), px(7))
                setOnClickListener {
                    session?.sendPointer(Wire.PTR_BACK)
                    resetHudAutoHide()
                }
            }
            val hudHostDexBtn = makeBtn("主机DeX", "#122E32").apply {
                textSize = 11.5f
                setPadding(px(9), px(7), px(9), px(7))
                setOnClickListener {
                    session?.sendPointer(Wire.PTR_DESKTOP_MODE)
                    showBoxBanner("已通知主机进入类 DeX 桌面模式")
                    resetHudAutoHide()
                }
            }
            val hudGestureBtn = makeBtn("手势", "#122E32").apply {
                textSize = 11.5f
                setPadding(px(9), px(7), px(9), px(7))
                setOnClickListener {
                    setBoxHudVisible(false)
                    openGestureSettingsOverlay()
                }
            }
            val hudRefreshBtn = makeBtn("刷新", "#131C2B").apply {
                textSize = 11.5f
                setPadding(px(9), px(7), px(9), px(7))
                setOnClickListener {
                    triggerManualRefresh()
                    resetHudAutoHide()
                }
            }
            val hudConsoleBtn = makeBtn("控制台", "#161F2E").apply {
                textSize = 11.5f
                setPadding(px(9), px(7), px(9), px(7))
                setOnClickListener {
                    forceShowConsole = true
                    setBoxHudVisible(false)
                    applyFullscreenUiVisibility()
                }
            }
            val hudHideBtn = makeBtn("隐藏", "#1B2434").apply {
                textSize = 11.5f
                setPadding(px(9), px(7), px(9), px(7))
                setOnClickListener { setBoxHudVisible(false) }
            }
            listOf(hudFirstFocusBtn, hudLayoutBtn, hudEyeModeBtn, hudHeadTrackBtn, hudCursorModeBtn, hudRecenterBtn).forEachIndexed { idx, b ->
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (idx > 0) leftMargin = px(6)
                }
                hudActions.addView(b, lp)
            }
            listOf(hudScaleBtn, hudBackdropBtn, hudHostDockBtn, hudHostBackBtn, hudHostDexBtn, hudGestureBtn, hudRefreshBtn, hudConsoleBtn, hudHideBtn).forEachIndexed { idx, b ->
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (idx > 0) leftMargin = px(6)
                }
                hudActions2.addView(b, lp)
            }
            hudCard.addView(hudTitleView)
            hudCard.addView(hudHostsContainer)
            hudCard.addView(hudActions)
            hudCard.addView(hudActions2)
            addView(
                hudCard,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                    bottomMargin = px(28)
                },
            )
            setOnClickListener { setBoxHudVisible(false) }
            // setOnClickListener 会默认打开 focusable，显式关闭以免遥控器切源重建芯片后焦点被遮罩吞掉
            isFocusable = false
        }

        boxBannerView = TextView(this).apply {
            visibility = View.GONE
            textSize = 14f
            setTextColor(Color.parseColor("#F1F5F9"))
            background = roundRect("#D9101722", px(10), "#2DD4BF")
            setPadding(px(16), px(8), px(16), px(8))
        }

        pocketOverlay = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            val hint = TextView(this@InDisplayActivity).apply {
                text = "口袋黑屏防误触模式\n\n长按屏幕 1.5 秒解锁控制界面\n长按音量下键 0.6 秒盲操回正视角"
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#44505E"))
            }
            addView(hint, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        mainHandler.removeCallbacks(unlockPocketTask)
                        mainHandler.postDelayed(unlockPocketTask, POCKET_UNLOCK_HOLD_MS)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        mainHandler.removeCallbacks(unlockPocketTask)
                    }
                }
                true
            }
        }

        gestureOverlay = buildGestureOverlay(streamPrefs)

        rootWrap.addView(fullScreenSurfaceView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        uiTwinWrap = SbsTwinViewGroup(this) { refreshDisplayTarget() }.apply {
            addView(contentScroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(boxHudOverlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(gestureOverlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(
                boxBannerView,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                    topMargin = px(22)
                },
            )
            addView(pocketOverlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        rootWrap.addView(uiTwinWrap, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(rootWrap)

        // 先探测初始分辨率（外接副屏优先；若单屏直投开启则读主屏物理分辨率）
        val initialSize = resolvePreferredInitialSize()
        val initW = initialSize.first
        val initH = initialSize.second

        session = StreamIn(
            pairCode = PAIR_CODE,
            initialWidth = initW,
            initialHeight = initH,
            preferHevc = true,
            preferAudio = true,
            deviceName = devLabel,
            batteryProvider = { readBatteryPct() },
        ).also {
            it.setForceMono2d(false)
            it.setHeadTrackingEnabled(headTrackingEnabled)
            it.listener = this
            it.start()
        }

        lanBroadcaster = LanDiscovery.Broadcaster(devLabel) {
            val gw = activeGlassesW
            val gh = activeGlassesH
            if (gw > 0 && gh > 0) Triple(gw, gh, true) else Triple(1920, 1080, false)
        }.also { it.start() }

        renderHostChips(emptyList())
        displayManager.registerDisplayListener(displayListener, mainHandler)
        refreshDisplayTarget()
        handleIntentExtras(intent)
    }

    override fun onResume() {
        super.onResume()
        suppressGesturesFor(3_000L)
        HeadTracker.onImuSampleForGesture = { report -> handleGestureImuSample(report) }
        HeadTracker.kick("display resumed")
        session?.ensureImuForwardActive()
        refreshDisplayTarget()
        mainHandler.removeCallbacks(displayPollTask)
        mainHandler.postDelayed(displayPollTask, DISPLAY_POLL_MS)
        if (boxModeEnabled && !requestedShizukuPerm) {
            mainHandler.postDelayed({
                if (!isFinishing && !isDestroyed && !requestedShizukuPerm &&
                    ShizukuBridge.status(applicationContext) == ShizukuStatus.NO_PERMISSION
                ) {
                    requestedShizukuPerm = true
                    ShizukuBridge.requestPermission()
                }
            }, 600L)
        }
    }

    override fun onPause() {
        mainHandler.removeCallbacks(displayPollTask)
        HeadTracker.onImuSampleForGesture = null
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntentExtras(intent)
        if (intent.getBooleanExtra("autoFromPlug", false)) {
            autoOpenedApplied = false
            forceShowConsole = false
            refreshDisplayTarget()
        }
    }

    private fun handleIntentExtras(i: Intent?) {
        i?.getStringExtra("cursor_mode")?.let { raw ->
            val target = when (raw.lowercase(java.util.Locale.ROOT)) {
                "dpad" -> DisplayCursorMode.DPAD_CURSOR
                "air" -> DisplayCursorMode.HEAD_AIR_MOUSE
                "off" -> DisplayCursorMode.OFF
                else -> null
            }
            if (target != null) {
                setDisplayCursorMode(getSharedPreferences(PREFS_NAME, MODE_PRIVATE), target)
            }
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        mainHandler.post { refreshDisplayTarget() }
    }

    private fun resolvePreferredInitialSize(): Pair<Int, Int> {
        val ext = displayMonitor.snapshot()
            .filter(DisplaySelector::isEligible)
            .maxByOrNull { it.widthPx.toLong() * it.heightPx }
        if (ext != null) return ext.widthPx to ext.heightPx
        if (boxModeEnabled) {
            val mainDisp = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
            val m = mainDisp?.mode
            if (m != null && m.physicalWidth > 0 && m.physicalHeight > 0) {
                return m.physicalWidth to m.physicalHeight
            }
        }
        return 1920 to 1080
    }

    private fun effectiveWallLayout(): WallLayoutMode =
        WallLayoutMath.resolveEffectiveLayout(wallLayoutMode, currentHosts.size)

    private fun isMultiWallEffective(): Boolean =
        effectiveWallLayout() != WallLayoutMode.SINGLE_FOCUS

    private fun checkSilentDisplayModeChange(): Long {
        val ext = displayMonitor.snapshot()
            .filter(DisplaySelector::isEligible)
            .maxByOrNull { it.widthPx.toLong() * it.heightPx }
        val physW: Int
        val physH: Int
        val logicalW: Int
        if (ext != null) {
            physW = ext.widthPx
            physH = ext.heightPx
            logicalW = ext.widthPx
        } else if (boxModeEnabled) {
            val m = displayManager.getDisplay(Display.DEFAULT_DISPLAY)?.mode
            physW = m?.physicalWidth?.takeIf { it > 0 } ?: 1920
            physH = m?.physicalHeight?.takeIf { it > 0 } ?: 1080
            logicalW = logicalDisplayWidth()
        } else {
            return DISPLAY_STEADY_POLL_MS
        }
        val elapsedMs = System.currentTimeMillis() - lastSizeResetAttemptMs
        val overrideRetryPending = ext == null && boxModeEnabled &&
            shouldAttemptBoxSizeReset(physW, logicalW, sizeResetAttemptsInEpisode, elapsedMs)
        if (!overrideRetryPending && physW == lastPolledPhysW && physH == lastPolledPhysH && logicalW == lastPolledLogicalW) {
            return DISPLAY_STEADY_POLL_MS
        }
        lastPolledPhysW = physW
        lastPolledPhysH = physH
        lastPolledLogicalW = logicalW
        refreshDisplayTarget()
        return DISPLAY_POLL_MS
    }

    private fun renderHostChips(hosts: List<StreamIn.HostInfo>) {
        currentHosts = hosts
        if (!::hostsContainer.isInitialized) return
        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()

        hostsContainer.removeAllViews()
        val multiWallOn = isMultiWallEffective()
        if (hosts.isEmpty()) {
            hostsContainer.addView(
                TextView(this).apply {
                    text = "暂无在线主机（手机点「开始串流」或电脑开启 Pocket XR 推流后即刻显示）"
                    textSize = 11.5f
                    setTextColor(Color.parseColor("#64748B"))
                },
            )
        } else {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            hosts.forEachIndexed { idx, h ->
                val tag = if (h.active) (if (multiWallOn) "● 焦点" else "● 当前") else if (multiWallOn) "● 同屏" else "○ 待机"
                val bgHex = if (h.active) "#0F2E2B" else if (multiWallOn) "#131C2B" else "#161F2E"
                val fpsPart = if (h.liveFps > 0) " ${h.liveFps}fps" else ""
                val chip = makeBtn("$tag  ${h.name} (${h.width}×${h.height}$fpsPart)", bgHex).apply {
                    textSize = 11.5f
                    setOnClickListener {
                        if (!h.active) {
                            session?.switchToHost(h.ip)
                            showBoxBanner("已切换焦点主机：${h.name}")
                        }
                    }
                }
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (idx > 0) leftMargin = px(6)
                }
                row.addView(chip, lp)
            }
            hostsContainer.addView(row)
        }

        if (::hudHostsContainer.isInitialized) {
            val prevHudFocus = if (boxHudVisible && ::boxHudOverlay.isInitialized) boxHudOverlay.findFocus() else null
            val wasOnChipOrNext = prevHudFocus == null ||
                prevHudFocus === hudFirstFocusBtn ||
                prevHudFocus.parent === hudHostsContainer
            hudHostsContainer.removeAllViews()
            if (hosts.isEmpty()) {
                hudHostsContainer.addView(
                    TextView(this).apply {
                        text = "等待主机接入…"
                        textSize = 12f
                        setTextColor(Color.parseColor("#94A3B8"))
                    },
                )
            } else {
                hosts.forEachIndexed { idx, h ->
                    val tag = if (h.active) "★ " else if (multiWallOn) "▣ " else "○ "
                    val bgHex = if (h.active) "#0F2E2B" else if (multiWallOn) "#131C2B" else "#161F2E"
                    val fpsPart = if (h.liveFps > 0) " · ${h.liveFps}fps" else ""
                    val chip = makeBtn("$tag${h.name}$fpsPart", bgHex).apply {
                        textSize = 12f
                        setOnClickListener {
                            session?.switchToHost(h.ip)
                            showBoxBanner("已切换焦点主机：${h.name}")
                            resetHudAutoHide()
                        }
                    }
                    val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        if (idx > 0) leftMargin = px(8)
                    }
                    hudHostsContainer.addView(chip, lp)
                }
            }
            if (boxHudVisible && ::hudFirstFocusBtn.isInitialized && (wasOnChipOrNext || boxHudOverlay.findFocus() == null)) {
                hudFirstFocusBtn.post {
                    if (boxHudVisible) hudFirstFocusBtn.requestFocus()
                }
            }
        }
    }

    private fun showBoxBanner(text: String) {
        if (!::boxBannerView.isInitialized) return
        boxBannerView.text = text
        boxBannerView.visibility = View.VISIBLE
        mainHandler.removeCallbacks(hideBannerTask)
        mainHandler.postDelayed(hideBannerTask, 2_500L)
    }

    private fun setBoxHudVisible(visible: Boolean) {
        boxHudVisible = visible
        if (!::boxHudOverlay.isInitialized) return
        boxHudOverlay.visibility = if (visible) View.VISIBLE else View.GONE
        mainHandler.removeCallbacks(hideHudTask)
        if (visible) {
            hudFirstFocusBtn.post { hudFirstFocusBtn.requestFocus() }
            resetHudAutoHide()
        }
    }

    private fun resetHudAutoHide() {
        mainHandler.removeCallbacks(hideHudTask)
        if (boxHudVisible && boxFullscreenActive && hasVideoFrame) {
            mainHandler.postDelayed(hideHudTask, 8_000L)
        }
    }

    private fun applyFullscreenUiVisibility() {
        val immersive = boxFullscreenActive && hasVideoFrame && !forceShowConsole
        contentScroll.visibility = if (immersive) View.GONE else View.VISIBLE
        if (!immersive) {
            setBoxHudVisible(false)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let { ctl ->
                if (immersive) {
                    ctl.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                    ctl.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                } else {
                    ctl.show(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                }
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = if (immersive) {
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                    View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            } else {
                View.SYSTEM_UI_FLAG_VISIBLE
            }
        }
    }

    private fun handleCustomBack(): Boolean {
        if (pocketShieldOn) return true
        if (gestureOverlayVisible) {
            closeGestureSettingsOverlay()
            return true
        }
        if (boxHudVisible) {
            setBoxHudVisible(false)
            return true
        }
        if (boxFullscreenActive && hasVideoFrame && !forceShowConsole) {
            setBoxHudVisible(true)
            return true
        }
        return false
    }

    private fun setPocketShield(on: Boolean) {
        pocketShieldOn = on
        pocketOverlay.visibility = if (on) View.VISIBLE else View.GONE
        window.attributes = window.attributes.apply {
            screenBrightness = if (on) 0.01f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (handleCustomBack()) return
        super.onBackPressed()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (pocketShieldOn && event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            when (event.action) {
                KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
                    mainHandler.removeCallbacks(volumeRecenterTask)
                    mainHandler.postDelayed(volumeRecenterTask, VOLUME_HOLD_RECENTER_MS)
                }
                KeyEvent.ACTION_UP -> mainHandler.removeCallbacks(volumeRecenterTask)
            }
            return true
        }
        if (boxFullscreenActive && hasVideoFrame && !forceShowConsole) {
            if (!boxHudVisible && displayCursorMode != DisplayCursorMode.OFF) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> if (displayCursorMode == DisplayCursorMode.DPAD_CURSOR) {
                        updateDpadCursorAxis(event.action, -1f, cursorDirY)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> if (displayCursorMode == DisplayCursorMode.DPAD_CURSOR) {
                        updateDpadCursorAxis(event.action, 1f, cursorDirY)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> if (displayCursorMode == DisplayCursorMode.DPAD_CURSOR) {
                        updateDpadCursorAxis(event.action, cursorDirX, -1f)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> if (displayCursorMode == DisplayCursorMode.DPAD_CURSOR) {
                        updateDpadCursorAxis(event.action, cursorDirX, 1f)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                            cursorPressed = true
                            pushCursorState(sendToHost = false)
                            session?.sendPointer(Wire.PTR_DOWN, cursorX, cursorY, 1)
                        } else if (event.action == KeyEvent.ACTION_UP) {
                            cursorPressed = false
                            pushCursorState(sendToHost = false)
                            session?.sendPointer(Wire.PTR_UP, cursorX, cursorY, 0)
                        }
                        return true
                    }
                    KeyEvent.KEYCODE_VOLUME_UP -> {
                        if (event.action == KeyEvent.ACTION_DOWN) {
                            session?.sendPointer(Wire.PTR_SCROLL, 0f, 140f, 0)
                        }
                        return true
                    }
                    KeyEvent.KEYCODE_VOLUME_DOWN -> {
                        if (event.action == KeyEvent.ACTION_DOWN) {
                            session?.sendPointer(Wire.PTR_SCROLL, 0f, -140f, 0)
                        }
                        return true
                    }
                    KeyEvent.KEYCODE_BACK -> {
                        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                            session?.sendPointer(Wire.PTR_BACK, cursorX, cursorY, 0)
                        }
                        return true
                    }
                }
            }
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && !boxHudVisible) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        setBoxHudVisible(true)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        val next = session?.switchNextHost()
                        if (next != null && currentHosts.size >= 2) {
                            showBoxBanner("已切换主机：${next.name}")
                        } else {
                            setBoxHudVisible(true)
                        }
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (isMultiWallEffective()) {
                            cycleWallScalePreset(getSharedPreferences(PREFS_NAME, MODE_PRIVATE))
                        } else {
                            setBoxHudVisible(true)
                        }
                        return true
                    }
                    KeyEvent.KEYCODE_VOLUME_DOWN -> {
                        wallRenderer?.recenter()
                        if (session?.sendRecenter() == true || wallRenderer != null) {
                            showBoxBanner("已同步回正视角")
                        }
                        return true
                    }
                }
            } else if (boxHudVisible && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                resetHudAutoHide()
                if (event.keyCode == KeyEvent.KEYCODE_MENU) {
                    setBoxHudVisible(false)
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        val isMouse = event.isFromSource(InputDevice.SOURCE_MOUSE) && event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE
        if (isMouse && boxFullscreenActive && hasVideoFrame) {
            physicalMouseSeen = true
            val eyeW = (fullScreenSurfaceView.width / if (WallLayoutMath.resolveSbsOutput(fullScreenSurfaceView.width, fullScreenSurfaceView.height, wallOutputEyeMode)) 2f else 1f).coerceAtLeast(320f)
            val hPx = fullScreenSurfaceView.height.toFloat().coerceAtLeast(240f)
            cursorX = ((event.x % eyeW) / eyeW).coerceIn(0.01f, 0.99f)
            cursorY = (event.y / hPx).coerceIn(0.01f, 0.99f)
            when (event.actionMasked) {
                MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_MOVE -> {
                    pushCursorState(visibleOverride = true, sendToHost = true)
                }
                MotionEvent.ACTION_BUTTON_PRESS -> {
                    if (event.actionButton == MotionEvent.BUTTON_SECONDARY) {
                        session?.sendPointer(Wire.PTR_RIGHT_CLICK, cursorX, cursorY, 2)
                    } else {
                        cursorPressed = true
                        pushCursorState(visibleOverride = true, sendToHost = false)
                        session?.sendPointer(Wire.PTR_DOWN, cursorX, cursorY, 1)
                    }
                }
                MotionEvent.ACTION_BUTTON_RELEASE -> {
                    cursorPressed = false
                    pushCursorState(visibleOverride = true, sendToHost = false)
                    session?.sendPointer(Wire.PTR_UP, cursorX, cursorY, 0)
                }
                MotionEvent.ACTION_SCROLL -> {
                    val v = event.getAxisValue(MotionEvent.AXIS_VSCROLL) * 120f
                    val h = event.getAxisValue(MotionEvent.AXIS_HSCROLL) * 120f
                    session?.sendPointer(Wire.PTR_SCROLL, h, v, 0)
                }
            }
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    private fun buzzOnce() {
        runCatching {
            val v = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Vibrator::class.java)
            }
            v?.vibrate(VibrationEffect.createOneShot(35L, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    private fun refreshDisplayTarget() {
        val candidates = displayMonitor.snapshot()
        val glasses = candidates.filter(DisplaySelector::isEligible)
            .maxByOrNull { it.widthPx.toLong() * it.heightPx }
        val extDisplay = glasses?.let { displayMonitor.display(it.id) }

        if (glasses == null || extDisplay == null) {
            if (presentation != null) {
                appendLog("眼镜外接屏已断开，切回单屏模式")
            }
            dismissPresentation()
            if (boxModeEnabled) {
                val mainDisp = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
                val mode = mainDisp?.mode
                val w = mode?.physicalWidth?.takeIf { it > 0 } ?: 1920
                val h = mode?.physicalHeight?.takeIf { it > 0 } ?: 1080
                val logicalW = logicalDisplayWidth()
                lastPolledPhysW = w
                lastPolledPhysH = h
                lastPolledLogicalW = logicalW
                val prevPhysW = lastKnownPhysW
                lastKnownPhysW = w
                if (prevPhysW > 0 && (prevPhysW >= 3000) != (w >= 3000)) {
                    suppressGesturesFor(3_000L)
                    sizeResetAttemptsInEpisode = 0
                    lastSizeResetAttemptMs = 0L
                    wallOutputEyeMode = WallOutputEyeMode.AUTO
                    if (::hudEyeModeBtn.isInitialized) hudEyeModeBtn.text = "2D/3D：${wallOutputEyeMode.label}"
                    if (::consoleEyeModeBtn.isInitialized) consoleEyeModeBtn.text = "2D/3D：${wallOutputEyeMode.label}"
                    wallRenderer?.setOutputEyeMode(WallOutputEyeMode.AUTO)
                    session?.setForceMono2d(false)
                    HeadTracker.kick("display mode switched ${prevPhysW}->${w}")
                    val msg = if (w >= 3000) "已自动识别眼镜切换为 3D (${w}×${h})" else "已自动识别眼镜切换为 2D (${w}×${h})"
                    showBoxBanner(msg)
                    appendLog(msg)
                }
                if (w < 3840 || logicalW >= 3840) {
                    sizeResetAttemptsInEpisode = 0
                    lastSizeResetAttemptMs = 0L
                }
                val nowMs = System.currentTimeMillis()
                if (shouldAttemptBoxSizeReset(w, logicalW, sizeResetAttemptsInEpisode, nowMs - lastSizeResetAttemptMs)) {
                    sizeResetAttemptsInEpisode++
                    lastSizeResetAttemptMs = nowMs
                    Thread({
                        runCatching {
                            when (ShizukuBridge.status(applicationContext)) {
                                ShizukuStatus.READY -> {
                                    val res = ShizukuBridge.shell(listOf("wm", "size", "reset"), timeoutSeconds = 5)
                                    if (res.exitCode == 0) {
                                        mainHandler.post { appendLog("已通过 Shizuku 自动解除 GOOVIS 缩放，恢复 3840×1080 3D") }
                                        mainHandler.postDelayed({ if (!isFinishing && !isDestroyed) refreshDisplayTarget() }, 450L)
                                        mainHandler.postDelayed({ if (!isFinishing && !isDestroyed) refreshDisplayTarget() }, 1_200L)
                                    }
                                }
                                ShizukuStatus.NO_PERMISSION -> {
                                    if (!requestedShizukuPerm) {
                                        requestedShizukuPerm = true
                                        mainHandler.post { ShizukuBridge.requestPermission() }
                                    }
                                }
                                else -> Unit
                            }
                        }
                    }, "shizuku-wm-reset").apply { isDaemon = true; start() }
                }
                uiTwinWrap.setTwinMode(w >= 3840 && logicalW >= 3840)
                forcedScaleWarning = box3dScaleForcedWarning(w, logicalW)
                if (forcedScaleWarning == null) lastForcedWarnLogged = null
                boxFullscreenActive = true
                activeGlassesDisplayId = Display.DEFAULT_DISPLAY
                activeGlassesW = w
                activeGlassesH = h
                val (syncW, syncH) = resolveEffectiveDisplaySize(w, h, logicalW, fullScreenSurfaceW, fullScreenSurfaceH)
                fullScreenSurfaceView.visibility = View.VISIBLE
                previewHolderView.visibility = View.GONE
                val modeNote = if (syncW >= 3840) "3D SBS ($syncW×$syncH)" else if (w >= 3840) "2D 窗口 ($syncW×$syncH / 物理 $w×$h)" else "2D ($syncW×$syncH)"
                currentModeNote = modeNote
                isExternalDisplayActive = false
                previewHintView.text = "GOOVIS D4 Lite / 单屏直投模式 [$modeNote]：来流后自动全屏，按方向键/菜单呼出控制栏"
                val warnLine = forcedScaleWarning?.let { "\n$it" } ?: ""
                glassesStatusView.text = "显示模式：单屏全屏直投 [$modeNote | IMU：${imuTag()}]$warnLine"
                forcedScaleWarning?.let { msg ->
                    if (msg != lastForcedWarnLogged) {
                        lastForcedWarnLogged = msg
                        appendLog(msg)
                        if (boxFullscreenActive) showBoxBanner(msg)
                    }
                }
                applyFullscreenUiVisibility()
                session?.updateTargetSize(syncW, syncH)
                updateActiveOutputSurface()
                session?.requestResolutionSync(syncW, syncH)
                return
            }

            uiTwinWrap.setTwinMode(false)
            forcedScaleWarning = null
            boxFullscreenActive = false
            fullScreenSurfaceView.visibility = View.GONE
            activeGlassesDisplayId = -1
            activeGlassesW = 0
            activeGlassesH = 0
            currentModeNote = ""
            isExternalDisplayActive = false
            previewHolderView.visibility = View.VISIBLE
            previewHintView.text = "未检测到眼镜外接屏：当前在手机预览窗显示（支持 2D 1920×1080 / 3D 3840×1080）"
            glassesStatusView.text = "显示模式：未连接外接屏（IMU：${imuTag()}）"
            applyFullscreenUiVisibility()
            updateActiveOutputSurface()
            return
        }

        uiTwinWrap.setTwinMode(false)
        forcedScaleWarning = null
        boxFullscreenActive = false
        fullScreenSurfaceView.visibility = View.GONE
        val w = glasses.widthPx
        val h = glasses.heightPx
        lastPolledPhysW = w
        lastPolledPhysH = h
        lastPolledLogicalW = w
        val prevW = activeGlassesW
        val prevH = activeGlassesH
        val modeNote = if (w >= 3840) "3D SBS ($w×$h)" else "2D 平屏 ($w×$h)"
        currentModeNote = "${glasses.name} [$modeNote]"
        isExternalDisplayActive = true
        glassesStatusView.text = "显示模式：外接屏 ${glasses.name} [$modeNote | IMU：${imuTag()}]"
        previewHolderView.visibility = View.GONE
        previewHintView.text = "已投屏至外接眼镜 ($modeNote)：眼镜切 2D/3D 会自动通知主机重协商；可点「口袋黑屏防误触」"
        applyFullscreenUiVisibility()

        if (presentation != null && activeGlassesDisplayId == glasses.id && prevW == w && prevH == h) {
            session?.updateTargetSize(w, h)
            updateActiveOutputSurface()
            return
        }

        dismissPresentation()
        activeGlassesDisplayId = glasses.id
        activeGlassesW = w
        activeGlassesH = h
        val p = GlassesStreamPresentation(this, extDisplay) { updateActiveOutputSurface() }
        presentation = p
        runCatching { p.show() }
            .onSuccess { appendLog("已打开外接屏 Presentation：${glasses.name} ($w×$h)") }
            .onFailure {
                appendLog("打开外接屏 Presentation 失败：${it.message}")
                presentation = null
            }
        session?.updateTargetSize(w, h)
        updateActiveOutputSurface()
        session?.requestResolutionSync(w, h)
        if (!autoOpenedApplied && intent?.getBooleanExtra("autoFromPlug", false) == true) {
            autoOpenedApplied = true
            if (getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getBoolean(KEY_AUTO_POCKET_SHIELD, false)) {
                mainHandler.postDelayed({ if (!isFinishing && !isDestroyed && presentation != null) setPocketShield(true) }, 350L)
            }
        }
    }

    private fun readBatteryPct(): Int {
        return runCatching {
            val bm = getSystemService(BatteryManager::class.java)
            val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            if (pct in 0..100) pct else -1
        }.getOrElse { -1 }
    }

    private fun cycleWallScalePreset(prefs: android.content.SharedPreferences) {
        wallScalePreset = wallScalePreset.next()
        prefs.edit().putString(KEY_WALL_SCALE, wallScalePreset.name).apply()
        if (::hudScaleBtn.isInitialized) hudScaleBtn.text = "缩放：${wallScalePreset.label}"
        wallRenderer?.setScalePreset(wallScalePreset)
        showBoxBanner("3D 画面缩放：${wallScalePreset.label} (${(wallScalePreset.factor * 100).toInt()}%)")
    }

    private fun cycleWallBackdropMode(prefs: android.content.SharedPreferences) {
        wallBackdropMode = wallBackdropMode.next()
        prefs.edit().putString(KEY_WALL_BACKDROP, wallBackdropMode.name).apply()
        val label = "背景：${wallBackdropMode.label}"
        if (::hudBackdropBtn.isInitialized) hudBackdropBtn.text = label
        if (::consoleBackdropBtn.isInitialized) consoleBackdropBtn.text = label
        if (::boxHudOverlay.isInitialized) {
            boxHudOverlay.setBackgroundColor(if (wallBackdropMode == WallBackdropMode.AR_TRANSPARENT) Color.TRANSPARENT else Color.parseColor("#7A04070B"))
        }
        wallRenderer?.setBackdropMode(wallBackdropMode)
        showBoxBanner("背景模式：${wallBackdropMode.label}")
    }

    private fun cycleWallLayoutMode(prefs: android.content.SharedPreferences) {
        wallLayoutMode = wallLayoutMode.next()
        prefs.edit().putString(KEY_WALL_LAYOUT, wallLayoutMode.name).apply()
        val label = "布局：${wallLayoutMode.label}"
        if (::hudLayoutBtn.isInitialized) hudLayoutBtn.text = label
        if (::consoleLayoutBtn.isInitialized) consoleLayoutBtn.text = label
        val eff = effectiveWallLayout()
        if (::hudTitleView.isInitialized && currentHosts.isEmpty()) {
            hudTitleView.text = "GOOVIS D4 Lite · ${wallLayoutMode.label}（${eff.label}）"
        }
        renderHostChips(currentHosts)
        updateActiveOutputSurface()
        val tip = if (wallLayoutMode == WallLayoutMode.AUTO) {
            "已切回智能布局：当前自动使用「${eff.label}」"
        } else {
            "已切换显示布局：${wallLayoutMode.label}"
        }
        showBoxBanner(tip)
        appendLog(tip)
    }

    private fun cycleOutputEyeMode(prefs: android.content.SharedPreferences) {
        wallOutputEyeMode = wallOutputEyeMode.next()
        prefs.edit().putString(KEY_OUTPUT_EYE_MODE, WallOutputEyeMode.AUTO.name).apply()
        val label = "2D/3D：${wallOutputEyeMode.label}"
        if (::hudEyeModeBtn.isInitialized) hudEyeModeBtn.text = label
        if (::consoleEyeModeBtn.isInitialized) consoleEyeModeBtn.text = label
        wallRenderer?.setOutputEyeMode(wallOutputEyeMode)
        session?.setForceMono2d(wallOutputEyeMode == WallOutputEyeMode.FORCE_2D_MONO)
        updateActiveOutputSurface()
        val detail = when (wallOutputEyeMode) {
            WallOutputEyeMode.AUTO -> "自动匹配硬件 (${if (activeGlassesW >= 3000) "3D 双目" else "2D 平屏"})"
            WallOutputEyeMode.FORCE_3D_SBS -> "3D 双目立体"
            WallOutputEyeMode.FORCE_2D_MONO -> "2D 平面（双目同步不分裂）"
        }
        showBoxBanner("2D/3D 输出模式：$detail")
        appendLog("2D/3D 输出模式：$detail")
    }

    private fun toggleHeadTracking(prefs: android.content.SharedPreferences) {
        headTrackingEnabled = !headTrackingEnabled
        prefs.edit().putBoolean(KEY_HEAD_TRACKING, headTrackingEnabled).apply()
        val label = if (headTrackingEnabled) "头追：3DoF悬停" else "头追：0DoF跟随"
        val hudLabel = if (headTrackingEnabled) "头追：3DoF" else "头追：0DoF"
        val bg = if (headTrackingEnabled) "#122E32" else "#1E293B"
        val px10 = (10 * resources.displayMetrics.density).toInt()
        if (::hudHeadTrackBtn.isInitialized) {
            hudHeadTrackBtn.text = hudLabel
            hudHeadTrackBtn.background = focusableRect(bg, px10)
        }
        if (::consoleHeadTrackBtn.isInitialized) {
            consoleHeadTrackBtn.text = label
            consoleHeadTrackBtn.background = focusableRect(bg, px10)
        }
        wallRenderer?.setHeadTrackingEnabled(headTrackingEnabled)
        session?.setHeadTrackingEnabled(headTrackingEnabled)
        if (!headTrackingEnabled) {
            wallRenderer?.recenter()
        }
        showBoxBanner(if (headTrackingEnabled) "已开启头部追踪（3DoF 空间悬停）" else "已关闭头部追踪（0DoF 随头跟随）")
        appendLog(label)
    }

    private fun cycleDisplayCursorMode(prefs: android.content.SharedPreferences) {
        setDisplayCursorMode(prefs, displayCursorMode.next())
    }

    private fun setDisplayCursorMode(prefs: android.content.SharedPreferences, mode: DisplayCursorMode) {
        displayCursorMode = mode
        prefs.edit().putString(KEY_CURSOR_MODE, mode.name).apply()
        cursorDirX = 0f
        cursorDirY = 0f
        cursorHoldSteps = 0
        cursorPressed = false
        mainHandler.removeCallbacks(cursorTickTask)
        val label = "鼠标：${mode.label}"
        val active = mode != DisplayCursorMode.OFF
        val px10 = (10 * resources.displayMetrics.density).toInt()
        if (::hudCursorModeBtn.isInitialized) {
            hudCursorModeBtn.text = label
            hudCursorModeBtn.background = focusableRect(if (active) "#122E32" else "#131C2B", px10)
        }
        if (::consoleCursorModeBtn.isInitialized) {
            consoleCursorModeBtn.text = label
            consoleCursorModeBtn.background = focusableRect(if (active) "#122E32" else "#131C2B", px10)
        }
        pushCursorState(sendToHost = active)
        if (mode == DisplayCursorMode.HEAD_AIR_MOUSE) {
            mainHandler.post(cursorTickTask)
        }
        val tip = when (mode) {
            DisplayCursorMode.OFF -> "显示端鼠标已关闭（恢复方向键切主机）"
            DisplayCursorMode.DPAD_CURSOR -> "遥控鼠标已开启（方向键移指针 · OK左键 · 音量滚轮 · 菜单键呼出HUD）"
            DisplayCursorMode.HEAD_AIR_MOUSE -> "体感飞鼠已开启（转头指哪打哪 · OK左键 · 菜单键呼出HUD）"
        }
        showBoxBanner(tip)
        appendLog(tip)
    }

    private fun updateDpadCursorAxis(action: Int, nextX: Float, nextY: Float) {
        if (action == KeyEvent.ACTION_DOWN) {
            val wasIdle = cursorDirX == 0f && cursorDirY == 0f
            cursorDirX = nextX
            cursorDirY = nextY
            if (wasIdle) {
                cursorHoldSteps = 0
                mainHandler.removeCallbacks(cursorTickTask)
                mainHandler.post(cursorTickTask)
            }
        } else if (action == KeyEvent.ACTION_UP) {
            cursorDirX = 0f
            cursorDirY = 0f
            cursorHoldSteps = 0
            mainHandler.removeCallbacks(cursorTickTask)
        }
    }

    private fun pushCursorState(visibleOverride: Boolean? = null, sendToHost: Boolean = false) {
        val visible = visibleOverride ?: (displayCursorMode != DisplayCursorMode.OFF || physicalMouseSeen)
        wallRenderer?.setCursorState(visible, cursorX, cursorY, cursorPressed)
        if (sendToHost) {
            session?.sendPointer(Wire.PTR_MOVE_ABS, cursorX, cursorY, if (cursorPressed) 1 else 0)
        }
    }

    private fun triggerManualRefresh() {
        session?.forceRefreshAll()
        wallRenderer?.recenter()
        showBoxBanner("已刷新关键帧并回正防卡")
        appendLog("已触发手动刷新关键帧 (IDR)")
    }

    private fun updateActiveOutputSurface() {
        val s = session ?: return
        val pres = presentation
        val outSurface: Surface?
        val outW: Int
        val outH: Int
        if (pres != null && pres.surface?.isValid == true) {
            outSurface = pres.surface
            val sz = resolveOutputSurfaceSize(activeGlassesW, activeGlassesH, pres.surfaceW, pres.surfaceH)
            outW = sz.first
            outH = sz.second
        } else if (boxFullscreenActive && fullScreenSurface?.isValid == true) {
            outSurface = fullScreenSurface
            val sz = resolveEffectiveDisplaySize(activeGlassesW, activeGlassesH, logicalDisplayWidth(), fullScreenSurfaceW, fullScreenSurfaceH)
            outW = sz.first
            outH = sz.second
        } else {
            val prev = previewSurface
            if (prev != null && prev.isValid) {
                outSurface = prev
                outW = 1920
                outH = 1080
            } else {
                outSurface = null
                outW = 1920
                outH = 1080
            }
        }

        val effLayout = effectiveWallLayout()
        lastEffectiveLayout = effLayout
        val isMultiWall = effLayout != WallLayoutMode.SINGLE_FOCUS
        s.updateTargetSize(outW, outH)
        if (wallAttachedSurface == null) {
            s.setOutputSurface(null, outW, outH)
        }
        val wr = wallRenderer ?: MultiScreenWallRenderer().also { wallRenderer = it }
        wr.setLayoutMode(wallLayoutMode)
        wr.setScalePreset(wallScalePreset)
        wr.setBackdropMode(wallBackdropMode)
        wr.setOutputEyeMode(wallOutputEyeMode)
        wr.setHeadTrackingEnabled(headTrackingEnabled)
        s.setMultiSurfaceProvider(wr, multiWallMode = isMultiWall)
        if (outSurface != null && outSurface.isValid) {
            if (wallAttachedSurface !== outSurface || wallAttachedW != outW || wallAttachedH != outH) {
                wr.attachOutput(outSurface, outW, outH)
                wallAttachedSurface = outSurface
                wallAttachedW = outW
                wallAttachedH = outH
            }
        } else if (wallAttachedSurface != null) {
            wr.detachOutput()
            wallAttachedSurface = null
            wallAttachedW = 0
            wallAttachedH = 0
        }
    }

    private fun restartStreamSession() {
        session?.close()
        hasVideoFrame = false
        lastActiveStreamW = 0
        renderHostChips(emptyList())
        val (initW, initH) = resolvePreferredInitialSize()
        val devLabel = friendlyDeviceName()
        session = StreamIn(
            pairCode = PAIR_CODE,
            initialWidth = initW,
            initialHeight = initH,
            preferHevc = true,
            preferAudio = true,
            deviceName = devLabel,
            batteryProvider = { readBatteryPct() },
        ).also {
            it.setForceMono2d(wallOutputEyeMode == WallOutputEyeMode.FORCE_2D_MONO)
            it.setHeadTrackingEnabled(headTrackingEnabled)
            it.listener = this
            it.start()
        }
        applyFullscreenUiVisibility()
        updateActiveOutputSurface()
        appendLog("已重置多主机监听 (${initW}×${initH})，本机 IP：${localIpv4()}")
    }

    private fun startP2pGroup() {
        if (!hasP2pPermissions()) {
            requestPermissions(p2pPermissions(), REQ_P2P)
            return
        }
        p2p?.close()
        val link = P2pLink(this)
        p2p = link
        link.setListener(object : P2pLink.Listener {
            override fun onReady(host: String) {
                runOnUiThread {
                    glassesStatusView.text = "P2P 建组就绪 | 主机填 IP：$host"
                    appendLog("P2P ready: GO=$host (SSID=${P2pLink.GROUP_SSID})")
                }
            }

            override fun onState(text: String) {
                runOnUiThread { appendLog("P2P: $text | IP=${localIpv4()}") }
            }

            override fun onFailed(text: String) {
                runOnUiThread { appendLog("P2P failed: $text") }
            }
        })
        link.startGroup()
    }

    private fun p2pPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.NEARBY_WIFI_DEVICES)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    private fun hasP2pPermissions(): Boolean =
        p2pPermissions().all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_P2P && grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
            startP2pGroup()
        } else if (requestCode == REQ_P2P) {
            appendLog("需要定位 / 附近设备权限才能开启 WiFi Direct")
        }
    }

    private fun dismissPresentation() {
        runCatching { presentation?.dismiss() }
        presentation = null
    }

    override fun onDestroy() {
        runCatching { rikka.shizuku.Shizuku.removeRequestPermissionResultListener(shizukuPermListener) }
        HeadTracker.onImuSampleForGesture = null
        mainHandler.removeCallbacksAndMessages(null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            backCallback?.let { runCatching { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) } }
            backCallback = null
        }
        StreamInKeepAliveService.onStopRequested = null
        StreamInKeepAliveService.stop(this)
        runCatching { displayManager.unregisterDisplayListener(displayListener) }
        lanBroadcaster?.close()
        lanBroadcaster = null
        dismissPresentation()
        wallRenderer?.detachOutput()
        wallAttachedSurface = null
        session?.setMultiSurfaceProvider(null)
        session?.close()
        session = null
        wallRenderer?.releaseAll()
        wallRenderer = null
        p2p?.close()
        p2p = null
        HeadTracker.release()
        GlassesAutoOpen.streamDisplayActive = false
        super.onDestroy()
    }

    override fun onText(text: String) {
        runOnUiThread { appendLog(text) }
    }

    override fun onError(text: String) {
        runOnUiThread { appendLog("失败：$text") }
    }

    override fun onVideoActive() {
        runOnUiThread {
            hasVideoFrame = true
            suppressGesturesFor(3_000L)
            appendLog("首帧视频已解码上屏")
            applyFullscreenUiVisibility()
            if (!headTrackingEnabled) {
                showBoxBanner("当前头追已关闭（0DoF）· 按菜单键打开「头追」可恢复 3DoF")
            }
        }
    }

    override fun onHostsChanged(hosts: List<StreamIn.HostInfo>) {
        val hasHosts = hosts.isNotEmpty()
        StreamInKeepAliveService.setStreamingActive(hasHosts)
        lanBroadcaster?.activeStream = hasHosts
        runOnUiThread {
            renderHostChips(hosts)
            val nextEff = effectiveWallLayout()
            if (nextEff != lastEffectiveLayout) {
                updateActiveOutputSurface()
                if (wallLayoutMode == WallLayoutMode.AUTO) {
                    val note = if (nextEff == WallLayoutMode.SINGLE_FOCUS) {
                        "单台主机连接，已恢复全屏自由空间桌面"
                    } else {
                        "已接入 ${hosts.size} 台设备，自动展开 3D 多屏墙"
                    }
                    showBoxBanner(note)
                    appendLog(note)
                }
            }
            if (hosts.isEmpty()) {
                hasVideoFrame = false
                applyFullscreenUiVisibility()
            }
        }
    }

    override fun onStats(stats: StreamIn.Stats) {
        runOnUiThread {
            val ht = imuTag()
            val forcedWarn = forcedScaleWarning
            if (isExternalDisplayActive && currentModeNote.isNotEmpty()) {
                glassesStatusView.text = "显示模式：外接屏 $currentModeNote | IMU：$ht"
            } else if (boxFullscreenActive && currentModeNote.isNotEmpty()) {
                val warnLine = forcedWarn?.let { "\n$it" } ?: ""
                glassesStatusView.text = "显示模式：单屏全屏直投 [$currentModeNote | IMU：$ht]$warnLine"
            } else {
                glassesStatusView.text = "显示模式：未连接外接屏（IMU：$ht）"
            }
            val effLayout = effectiveWallLayout()
            val multiWallNow = effLayout != WallLayoutMode.SINGLE_FOCUS
            val targetW = (wallAttachedW.takeIf { it > 0 } ?: activeGlassesW).takeIf { it > 0 } ?: 1920
            val targetH = (wallAttachedH.takeIf { it > 0 } ?: activeGlassesH).takeIf { it > 0 } ?: 1080
            val imuMode = if (stats.poseDirect) "POSE直传" else "IMU"
            val audioMode = if (stats.audioOn) stats.audioCodec.uppercase() else "OFF"
            val depthTag = if (stats.bitDepth == 10) " 10bit" else ""
            val nackTag = if (stats.nackSent > 0) " | NACK ${stats.nackSent}" else ""
            val hostsTag = if (stats.hostCount > 1) " [${stats.hostCount}台接入]" else ""
            val mismatch = if (stats.linked && !multiWallNow && wallOutputEyeMode == WallOutputEyeMode.AUTO) {
                mismatchHint(stats.width, targetW)
            } else {
                null
            }
            val newStreamW = if (stats.linked) stats.width else 0
            lastActiveStreamW = newStreamW
            if (!stats.linked) {
                lastMismatchShown = null
                lastMismatchSyncMs = 0L
            } else {
                if (mismatch != null && mismatch != lastMismatchShown) {
                    lastMismatchShown = mismatch
                    appendLog(mismatch)
                } else if (mismatch == null) {
                    lastMismatchShown = null
                }
                if (StreamIn.shouldRenegotiateForTarget(
                        stats.width,
                        stats.height,
                        targetW,
                        targetH,
                        multiWallNow,
                        wallOutputEyeMode == WallOutputEyeMode.FORCE_2D_MONO,
                    )
                ) {
                    val nowMs = System.currentTimeMillis()
                    if (nowMs - lastMismatchSyncMs >= 2_000L) {
                        lastMismatchSyncMs = nowMs
                        session?.requestResolutionSync(targetW, targetH)
                    }
                }
            }
            if (stats.linked && stats.audioOn && !warnedLowDisplayVolume) {
                warnedLowDisplayVolume = true
                runCatching {
                    val am = getSystemService(AudioManager::class.java)
                    if (am != null) {
                        val curVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                        if (curVol <= 2 && maxVol > 0) {
                            val vHint = "提示：显示端当前媒体音量偏低 ($curVol/$maxVol)，请按 D4 音量+ 调大音量"
                            appendLog(vHint)
                            if (boxFullscreenActive) showBoxBanner(vHint)
                        }
                    }
                }
            } else if (!stats.linked || !stats.audioOn) {
                warnedLowDisplayVolume = false
            }
            val layoutTag = if (wallLayoutMode == WallLayoutMode.AUTO) "智能·${effLayout.badge}" else wallLayoutMode.badge
            val trackLabel = if (headTrackingEnabled) "3DoF悬停" else "0DoF跟随"
            liveStatsView.text = if (stats.linked) {
                val base = "已连接 ${stats.peerName}$hostsTag · $layoutTag($trackLabel) | ${stats.width}×${stats.height} ${stats.codec.uppercase()}$depthTag ${stats.fps}fps | " +
                    "FEC恢复 ${stats.fecRecovered}$nackTag | 丢帧 ${stats.lostFrames} | 音频 $audioMode | $imuMode ${stats.imuHz}Hz ($ht)"
                if (mismatch != null) "$base\n$mismatch" else base
            } else {
                if (hasVideoFrame) {
                    hasVideoFrame = false
                    applyFullscreenUiVisibility()
                }
                "等待主机连接… | 本机 IP：${localIpv4()} | IMU 已发 ${stats.imuSent} ($ht)"
            }
            if (::hudTitleView.isInitialized && stats.linked) {
                val eyeTag = if (wallOutputEyeMode == WallOutputEyeMode.AUTO) "" else " · ${wallOutputEyeMode.label}"
                hudTitleView.text = "[$layoutTag·$trackLabel$eyeTag] ${stats.peerName}$hostsTag · ${stats.width}×${stats.height} ${stats.fps}fps · 丢帧 ${stats.lostFrames}"
            }
        }
    }

    private fun imuTag(): String = HeadTracker.status.value::class.simpleName ?: "Unknown"

    private fun appendLog(line: String) {
        logLines += line
        while (logLines.size > MAX_LOGS) logLines.removeAt(0)
        logView.text = logLines.joinToString("\n")
        scrollView.post { scrollView.scrollTo(0, logView.bottom) }
    }

    private fun makeBtn(label: String, hexBg: String): Button {
        val px10 = (10 * resources.displayMetrics.density).toInt()
        return Button(this).apply {
            text = label
            textSize = 12f
            isAllCaps = false
            isFocusable = true
            isFocusableInTouchMode = false
            setTextColor(Color.parseColor("#F1F5F9"))
            background = focusableRect(hexBg, px10)
            setPadding(px10, px10, px10, px10)
        }
    }

    private fun focusableRect(hex: String, radiusPx: Int): StateListDrawable {
        val focused = GradientDrawable().apply {
            setColor(Color.parseColor(hex))
            cornerRadius = radiusPx.toFloat()
            setStroke((2 * resources.displayMetrics.density).toInt().coerceAtLeast(2), Color.parseColor("#38BDF8"))
        }
        val normal = roundRect(hex, radiusPx, "#263449")
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focused)
            addState(intArrayOf(), normal)
        }
    }

    private fun roundRect(hex: String, radiusPx: Int, strokeHex: String? = null) = GradientDrawable().apply {
        setColor(Color.parseColor(hex))
        cornerRadius = radiusPx.toFloat()
        if (strokeHex != null) {
            setStroke((1 * resources.displayMetrics.density).toInt().coerceAtLeast(1), Color.parseColor(strokeHex))
        }
    }

    private fun localIpv4(): String {
        val out = mutableListOf<String>()
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            for (ni in ifaces) {
                if (!ni.isUp || ni.isLoopback) continue
                for (addr in ni.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        addr.hostAddress?.let { out += it }
                    }
                }
            }
        }
        return if (out.isEmpty()) "未知" else out.joinToString(", ")
    }

    private enum class GestureAction(val key: String, val label: String) {
        NONE("none", "无动作"),
        RECENTER("recenter", "快速居中 / 回正"),
        TOGGLE_HEAD_TRACK("head_track", "切换头追 3DoF / 0DoF"),
        CYCLE_2D_3D("eye_mode", "切换 2D / 3D 显示"),
        TOGGLE_HUD("hud", "呼出 / 隐藏控制栏"),
        HOST_DOCK("host_dock", "呼出主机应用 Dock"),
        HOST_BACK("host_back", "主机返回"),
        HOST_DEX("host_dex", "主机桌面 DeX"),
        SWITCH_HOST("switch_host", "切换下一台主机"),
        TOGGLE_CURSOR("cursor", "开关显示端鼠标"),
        CYCLE_LAYOUT("layout", "切换单机 / 多屏布局"),
        REFRESH_IDR("refresh", "刷新防卡"),
        ;

        fun next(): GestureAction {
            val all = entries
            return all[(ordinal + 1) % all.size]
        }

        companion object {
            fun fromKey(k: String?): GestureAction = entries.firstOrNull { it.key == k } ?: NONE
        }
    }

    private fun defaultActionFor(g: GlassesGesture): GestureAction = when (g) {
        GlassesGesture.TAP_SINGLE -> GestureAction.NONE
        GlassesGesture.TAP_DOUBLE -> GestureAction.RECENTER
        GlassesGesture.TAP_TRIPLE -> GestureAction.HOST_DOCK
        GlassesGesture.TAP_HEAVY -> GestureAction.NONE
        GlassesGesture.TAP_LEFT -> GestureAction.HOST_BACK
        GlassesGesture.TAP_RIGHT -> GestureAction.TOGGLE_HUD
        GlassesGesture.HEAD_SHAKE -> GestureAction.RECENTER
    }

    private fun suppressGesturesFor(durationMs: Long = 3_000L) {
        val until = System.currentTimeMillis() + durationMs
        if (until > gestureSuppressUntilMs) {
            gestureSuppressUntilMs = until
        }
        gestureDetector.reset()
    }

    private fun loadGesturePrefs(prefs: android.content.SharedPreferences) {
        gesturesEnabled = prefs.getBoolean(KEY_GESTURES_ENABLED, true)
        gestureSensitivityPct = prefs.getInt(KEY_GESTURE_SENSITIVITY, 100).coerceIn(50, 200)
        gestureInvertSide = prefs.getBoolean(KEY_GESTURE_INVERT_SIDE, false)
        gestureDetector.sensitivityPct = gestureSensitivityPct
        gestureDetector.invertSidePolarity = gestureInvertSide
        gestureBindings.clear()
        for (g in GlassesGesture.entries) {
            val saved = prefs.getString(KEY_GESTURE_PREFIX + g.key, null)
            gestureBindings[g] = if (saved != null) GestureAction.fromKey(saved) else defaultActionFor(g)
        }
    }

    private fun handleGestureImuSample(report: com.hayeco.flipspaces.core.spatial.ImuReport) {
        if (!gesturesEnabled) return
        if (System.currentTimeMillis() < gestureSuppressUntilMs) {
            gestureDetector.reset()
            return
        }
        val detected: DetectedGesture = gestureDetector.feed(report.timestampNs, report.gyro, report.accel) ?: return
        var action = gestureBindings[detected.gesture] ?: GestureAction.NONE
        if (action == GestureAction.NONE && (detected.gesture == GlassesGesture.TAP_LEFT || detected.gesture == GlassesGesture.TAP_RIGHT)) {
            action = gestureBindings[GlassesGesture.TAP_DOUBLE] ?: GestureAction.NONE
        }
        mainHandler.post {
            val peakTxt = "%.2f rad/s".format(java.util.Locale.ROOT, detected.peakRadS)
            val statusTxt = "实时识别：${detected.gesture.label} ($peakTxt) → ${action.label}"
            if (::gestureStatusLiveView.isInitialized) {
                gestureStatusLiveView.text = statusTxt
            }
            if (action != GestureAction.NONE) {
                executeGestureAction(detected.gesture, action)
            } else {
                appendLog(statusTxt)
            }
        }
    }

    private fun executeGestureAction(gesture: GlassesGesture, action: GestureAction) {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        if (gestureOverlayVisible && action == GestureAction.TOGGLE_HUD) {
            closeGestureSettingsOverlay()
            return
        }
        when (action) {
            GestureAction.NONE -> Unit
            GestureAction.RECENTER -> {
                wallRenderer?.recenter()
                session?.sendRecenter()
                buzzOnce()
                showBoxBanner("手势[${gesture.label}]：已快速居中回正")
                appendLog("手势触发：${gesture.label} → 快速居中")
            }
            GestureAction.TOGGLE_HEAD_TRACK -> {
                toggleHeadTracking(prefs)
            }
            GestureAction.CYCLE_2D_3D -> {
                cycleOutputEyeMode(prefs)
            }
            GestureAction.TOGGLE_HUD -> {
                setBoxHudVisible(!boxHudVisible)
            }
            GestureAction.HOST_DOCK -> {
                session?.sendPointer(Wire.PTR_DOCK)
                showBoxBanner("手势[${gesture.label}]：已呼出主机应用 Dock")
            }
            GestureAction.HOST_BACK -> {
                session?.sendPointer(Wire.PTR_BACK)
                showBoxBanner("手势[${gesture.label}]：已发送主机返回")
            }
            GestureAction.HOST_DEX -> {
                session?.sendPointer(Wire.PTR_DESKTOP_MODE)
                showBoxBanner("手势[${gesture.label}]：已打开主机桌面 DeX")
            }
            GestureAction.SWITCH_HOST -> {
                val next = session?.switchNextHost()
                showBoxBanner(if (next != null) "手势[${gesture.label}]：已切换至 ${next.name}" else "手势：当前只有 1 台主机")
            }
            GestureAction.TOGGLE_CURSOR -> {
                val next = if (displayCursorMode == DisplayCursorMode.OFF) DisplayCursorMode.HEAD_AIR_MOUSE else DisplayCursorMode.OFF
                setDisplayCursorMode(prefs, next)
            }
            GestureAction.CYCLE_LAYOUT -> {
                cycleWallLayoutMode(prefs)
            }
            GestureAction.REFRESH_IDR -> {
                triggerManualRefresh()
            }
        }
    }

    private fun buildGestureOverlay(prefs: android.content.SharedPreferences): FrameLayout {
        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()
        val overlay = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#B305080D"))
            isClickable = true
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundRect("#F2101722", px(14), "#2DD4BF")
            setPadding(px(18), px(14), px(18), px(14))
        }
        val title = TextView(this).apply {
            text = "镜腿敲击与摇头手势自定义（VITURE Pro Gen1 实时识别）"
            textSize = 14.5f
            setTextColor(Color.parseColor("#F1F5F9"))
        }
        gestureStatusLiveView = TextView(this).apply {
            text = "实时识别：现在可轻敲左/右镜腿或快速摇头测试"
            textSize = 11.5f
            setTextColor(Color.parseColor("#2DD4BF"))
            setPadding(0, px(4), 0, px(8))
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, px(8))
        }
        gestureToggleBtn = makeBtn(if (gesturesEnabled) "总开关：开" else "总开关：关", if (gesturesEnabled) "#122E32" else "#1E293B").apply {
            textSize = 11.5f
            setOnClickListener {
                gesturesEnabled = !gesturesEnabled
                prefs.edit().putBoolean(KEY_GESTURES_ENABLED, gesturesEnabled).apply()
                gestureDetector.reset()
                text = if (gesturesEnabled) "总开关：开" else "总开关：关"
                background = focusableRect(if (gesturesEnabled) "#122E32" else "#1E293B", px(10))
                if (::consoleGestureBtn.isInitialized) {
                    consoleGestureBtn.text = "镜腿手势：${if (gesturesEnabled) "已开" else "已关"} · 点击自定义敲击/摇头（1/2/3敲 · 重敲 · 左右腿）"
                }
            }
        }
        val sensChoices = listOf(75, 100, 140, 180)
        gestureSensBtn = makeBtn("灵敏度：$gestureSensitivityPct%", "#131C2B").apply {
            textSize = 11.5f
            setOnClickListener {
                val idx = sensChoices.indexOfFirst { it >= gestureSensitivityPct }.let { if (it < 0) 0 else (it + 1) % sensChoices.size }
                gestureSensitivityPct = sensChoices[idx]
                gestureDetector.sensitivityPct = gestureSensitivityPct
                prefs.edit().putInt(KEY_GESTURE_SENSITIVITY, gestureSensitivityPct).apply()
                text = "灵敏度：$gestureSensitivityPct%"
            }
        }
        gesturePolarityBtn = makeBtn(if (gestureInvertSide) "左右极性：反转" else "左右极性：标准", "#131C2B").apply {
            textSize = 11.5f
            setOnClickListener {
                gestureInvertSide = !gestureInvertSide
                gestureDetector.invertSidePolarity = gestureInvertSide
                prefs.edit().putBoolean(KEY_GESTURE_INVERT_SIDE, gestureInvertSide).apply()
                text = if (gestureInvertSide) "左右极性：反转" else "左右极性：标准"
            }
        }
        gestureCloseBtn = makeBtn("完成关闭", "#2563EB").apply {
            textSize = 11.5f
            setOnClickListener { closeGestureSettingsOverlay() }
        }
        val lpTop = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = px(6) }
        val lpTopEnd = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f)
        topRow.addView(gestureToggleBtn, lpTop)
        topRow.addView(gestureSensBtn, lpTop)
        topRow.addView(gesturePolarityBtn, lpTop)
        topRow.addView(gestureCloseBtn, lpTopEnd)

        val rowsWrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        gestureBindButtons.clear()
        for (g in GlassesGesture.entries) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, px(3), 0, px(3))
            }
            val gLabel = TextView(this).apply {
                text = g.label
                textSize = 12f
                setTextColor(Color.parseColor("#CBD5E1"))
            }
            val curAct = gestureBindings[g] ?: GestureAction.NONE
            val bindBtn = makeBtn(curAct.label, if (curAct == GestureAction.NONE) "#131C2B" else "#122E32").apply {
                textSize = 11.5f
                setPadding(px(10), px(6), px(10), px(6))
                setOnClickListener {
                    val nextAct = (gestureBindings[g] ?: GestureAction.NONE).next()
                    gestureBindings[g] = nextAct
                    prefs.edit().putString(KEY_GESTURE_PREFIX + g.key, nextAct.key).apply()
                    text = nextAct.label
                    background = focusableRect(if (nextAct == GestureAction.NONE) "#131C2B" else "#122E32", px(10))
                }
            }
            gestureBindButtons[g] = bindBtn
            row.addView(gLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f))
            row.addView(bindBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f))
            rowsWrap.addView(row)
        }

        val scroll = ScrollView(this).apply {
            addView(rowsWrap)
        }
        panel.addView(title)
        panel.addView(gestureStatusLiveView)
        panel.addView(topRow)
        panel.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(310)))

        overlay.addView(
            panel,
            FrameLayout.LayoutParams(px(620), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER),
        )
        overlay.setOnClickListener { closeGestureSettingsOverlay() }
        overlay.isFocusable = false
        return overlay
    }

    private fun openGestureSettingsOverlay() {
        gestureOverlayVisible = true
        if (::gestureOverlay.isInitialized) {
            gestureOverlay.visibility = View.VISIBLE
            if (::gestureCloseBtn.isInitialized) {
                gestureCloseBtn.post { gestureCloseBtn.requestFocus() }
            }
        }
    }

    private fun closeGestureSettingsOverlay() {
        gestureOverlayVisible = false
        if (::gestureOverlay.isInitialized) {
            gestureOverlay.visibility = View.GONE
        }
    }

    private fun logicalDisplayWidth(): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val w = windowManager.currentWindowMetrics.bounds.width()
                if (w > 0) return w
            }
        }
        return resources.displayMetrics.widthPixels
    }

    /**
     * 1.8.3: 在 3840×1080 双目全宽 3D 模式下，将子界面按单眼半宽 (1920px) 布局并镜像复制到右眼，
     * 使控制台、悬浮遥控 HUD 与提示横幅不再横跨中缝被左右眼劈成两半。
     */
    private class SbsTwinViewGroup(
        context: Context,
        private val onWidthChanged: () -> Unit = {},
    ) : FrameLayout(context) {
        private var twinEnabled = false
        private var mirrorBitmap: Bitmap? = null
        private var mirrorCanvas: Canvas? = null
        private var lastMirrorVisible = false

        init {
            setWillNotDraw(false)
        }

        private fun hasVisibleUiChild(): Boolean {
            for (i in 0 until childCount) {
                if (getChildAt(i).visibility == View.VISIBLE) return true
            }
            return false
        }

        fun setTwinMode(enabled: Boolean) {
            if (twinEnabled == enabled) return
            twinEnabled = enabled
            if (!enabled) releaseMirrorBuffer()
            parent?.requestTransparentRegion(this)
            requestLayout()
            invalidate()
        }

        override fun onDescendantInvalidated(child: View, target: View) {
            super.onDescendantInvalidated(child, target)
            if (twinEnabled && width >= 3840) {
                val nowVisible = hasVisibleUiChild()
                val changed = nowVisible != lastMirrorVisible
                if (changed) {
                    lastMirrorVisible = nowVisible
                    parent?.requestTransparentRegion(this)
                }
                if (nowVisible || changed) {
                    invalidate()
                }
            }
        }

        override fun gatherTransparentRegion(region: android.graphics.Region?): Boolean {
            val result = super.gatherTransparentRegion(region)
            if (region != null && twinEnabled && width >= 3840 && hasVisibleUiChild()) {
                // 1.8.6: SurfaceView 会把 3840 全宽标为透明穿透区，必须将右半屏 UI 区域从 TransparentRegion 扣回，
                // 否则 SurfaceFlinger/HWC 会直接跳过右眼镜像的 Console 与 HUD 图层。
                region.op(width / 2, 0, width, height, android.graphics.Region.Op.DIFFERENCE)
            }
            return result
        }

        override fun onDetachedFromWindow() {
            releaseMirrorBuffer()
            super.onDetachedFromWindow()
        }

        private fun releaseMirrorBuffer() {
            mirrorCanvas = null
            mirrorBitmap?.recycle()
            mirrorBitmap = null
        }

        private fun ensureMirrorBuffer(w: Int, h: Int): Bitmap? {
            if (w <= 0 || h <= 0) return null
            val existing = mirrorBitmap
            if (existing != null && !existing.isRecycled && existing.width == w && existing.height == h) {
                return existing
            }
            releaseMirrorBuffer()
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            mirrorBitmap = bmp
            mirrorCanvas = Canvas(bmp)
            return bmp
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (oldw > 0 && w != oldw) {
                post(onWidthChanged)
            }
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val fullW = MeasureSpec.getSize(widthMeasureSpec)
            val fullH = MeasureSpec.getSize(heightMeasureSpec)
            if (!twinEnabled || fullW < 3840) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                return
            }
            val eyeW = fullW / 2
            val eyeWSpec = MeasureSpec.makeMeasureSpec(eyeW, MeasureSpec.EXACTLY)
            val eyeHSpec = MeasureSpec.makeMeasureSpec(fullH, MeasureSpec.EXACTLY)
            for (i in 0 until childCount) {
                val child = getChildAt(i)
                if (child.visibility != View.GONE) {
                    measureChildWithMargins(child, eyeWSpec, 0, eyeHSpec, 0)
                }
            }
            setMeasuredDimension(fullW, fullH)
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            val fullW = right - left
            if (!twinEnabled || fullW < 3840) {
                super.onLayout(changed, left, top, right, bottom)
                return
            }
            super.onLayout(changed, 0, 0, fullW / 2, bottom - top)
        }

        override fun dispatchDraw(canvas: Canvas) {
            val fullW = width
            val fullH = height
            if (!twinEnabled || fullW < 3840) {
                super.dispatchDraw(canvas)
                return
            }
            val halfW = fullW / 2
            canvas.save()
            canvas.clipRect(0, 0, halfW, fullH)
            super.dispatchDraw(canvas)
            canvas.restore()

            if (fullH <= 0) return
            val hasVisible = hasVisibleUiChild()
            if (hasVisible != lastMirrorVisible) {
                lastMirrorVisible = hasVisible
                post { parent?.requestTransparentRegion(this) }
            }
            if (!hasVisible) return

            // 1.8.6: 保持外层硬件加速以避开 Android 8.29MB 软件层上限；仅在有可见 UI 时按单眼半宽 (1920×1080) 镜像到右眼。
            val bmp = ensureMirrorBuffer(halfW, fullH) ?: return
            val offscreen = mirrorCanvas ?: return
            offscreen.drawColor(android.graphics.Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            offscreen.save()
            offscreen.clipRect(0, 0, halfW, fullH)
            super.dispatchDraw(offscreen)
            offscreen.restore()
            canvas.drawBitmap(bmp, halfW.toFloat(), 0f, null)
        }
    }

    /** 投射到外接眼镜屏幕上的纯净无遮挡视频画面。 */
    private class GlassesStreamPresentation(
        outerContext: Context,
        display: Display,
        private val onSurfaceReady: () -> Unit,
    ) : Presentation(outerContext, display) {
        @Volatile
        var surface: Surface? = null
            private set

        @Volatile
        var surfaceW: Int = 0
            private set

        @Volatile
        var surfaceH: Int = 0
            private set

        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val root = FrameLayout(context).apply {
                setBackgroundColor(Color.BLACK)
            }
            val sv = SurfaceView(context)
            sv.holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(holder: SurfaceHolder) {
                    surface = holder.surface
                    onSurfaceReady()
                }
                override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                    surface = holder.surface
                    surfaceW = width
                    surfaceH = height
                    onSurfaceReady()
                }
                override fun surfaceDestroyed(holder: SurfaceHolder) {
                    surface = null
                    surfaceW = 0
                    surfaceH = 0
                    onSurfaceReady()
                }
            })
            root.addView(sv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            setContentView(root)
        }
    }

    companion object {
        private const val PAIR_CODE = "PXRLINK"
        private const val PREFS_NAME = "stream_prefs"
        private const val KEY_AUTO_OPEN_DISPLAY = "auto_open_stream_display"
        private const val KEY_AUTO_POCKET_SHIELD = "auto_pocket_shield"
        private const val KEY_BOX_FULLSCREEN = "box_fullscreen_mode"
        private const val KEY_WALL_LAYOUT = "wall_layout_mode"
        private const val KEY_WALL_SCALE = "wall_scale_preset"
        private const val KEY_WALL_BACKDROP = "wall_backdrop_mode"
        private const val KEY_OUTPUT_EYE_MODE = "output_eye_mode"
        private const val KEY_HEAD_TRACKING = "head_tracking_enabled"
        private const val KEY_CURSOR_MODE = "display_cursor_mode"
        private const val KEY_GESTURES_ENABLED = "glasses_gestures_enabled"
        private const val KEY_GESTURE_SENSITIVITY = "glasses_gesture_sensitivity_pct"
        private const val KEY_GESTURE_INVERT_SIDE = "glasses_gesture_invert_side"
        private const val KEY_GESTURE_PREFIX = "glasses_gesture_bind_"
        private const val KEY_LAYOUT_SCHEMA_VER = "layout_schema_ver"
        private const val CURRENT_LAYOUT_SCHEMA_VER = 2
        private const val DISPLAY_POLL_MS = 1_000L
        private const val DISPLAY_STEADY_POLL_MS = 2_000L
        private const val REQ_P2P = 102
        private const val MAX_LOGS = 60
        private const val POCKET_UNLOCK_HOLD_MS = 1_500L
        private const val VOLUME_HOLD_RECENTER_MS = 600L

        internal fun resolveEffectiveDisplaySize(
            physicalW: Int,
            physicalH: Int,
            logicalW: Int,
            surfaceW: Int,
            surfaceH: Int,
        ): Pair<Int, Int> {
            val hasOverride = physicalW >= 3840 && logicalW in 1 until physicalW
            return when {
                !hasOverride && physicalW > 0 && physicalH > 0 -> physicalW to physicalH
                surfaceW > 0 && surfaceH > 0 -> surfaceW to surfaceH
                logicalW > 0 && physicalH > 0 -> logicalW to physicalH
                physicalW > 0 && physicalH > 0 -> physicalW to physicalH
                else -> 1920 to 1080
            }
        }

        internal fun resolveOutputSurfaceSize(
            physicalW: Int,
            physicalH: Int,
            surfaceW: Int,
            surfaceH: Int,
        ): Pair<Int, Int> = when {
            surfaceW > 0 && surfaceH > 0 -> surfaceW to surfaceH
            physicalW > 0 && physicalH > 0 -> physicalW to physicalH
            else -> 1920 to 1080
        }

        internal fun isBoxDisplayDevice(
            manufacturer: String,
            model: String,
            board: String,
            hasTouchscreen: Boolean,
        ): Boolean {
            if (!hasTouchscreen) return true
            val blob = "$manufacturer $model $board".lowercase(java.util.Locale.ROOT)
            return blob.contains("goovis") || blob.contains("d4") || blob.contains("rk3588")
        }

        internal fun shouldLaunchStreamDisplayHome(
            isBoxDevice: Boolean,
            hasSavedAutoOpen: Boolean,
            savedAutoOpen: Boolean,
        ): Boolean = if (!isBoxDevice) false else (!hasSavedAutoOpen || savedAutoOpen)

        internal fun mismatchHint(streamW: Int, displayW: Int): String? = when {
            streamW >= 3840 && displayW in 1..2560 ->
                "提示：主机正在发 3D (3840×1080)，当前屏幕为 2D (${displayW}px) — 请长按眼镜切 3D 或在主机切 2D"
            streamW in 1..2560 && displayW >= 3840 ->
                "提示：当前眼镜为 3D (3840×1080)，主机仍在发 2D (${streamW}px) — 请在主机选自动/3D"
            else -> null
        }

        internal fun shouldAttemptBoxSizeReset(
            physicalW: Int,
            logicalW: Int,
            attempts: Int,
            elapsedSinceLastMs: Long,
        ): Boolean = physicalW >= 3840 && logicalW in 1 until physicalW && attempts < 5 && elapsedSinceLastMs >= 1_200L

        internal fun box3dScaleForcedWarning(physicalW: Int, logicalW: Int): String? =
            if (physicalW >= 3840 && logicalW in 1 until physicalW) {
                "⚠ GOOVIS 系统在切 3D 后强加了 ${logicalW} 居中缩放（物理 ${physicalW}），Android 14 禁止普通 App 自行解除。请在 D4 Lite 安装并开启 Shizuku 授权给 Pocket XR（即可自动恢复 3D），或执行 adb shell wm size reset"
            } else {
                null
            }

        internal fun friendlyDeviceName(): String {
            val m = Build.MODEL.orEmpty().trim()
            return m.ifEmpty { "Pocket XR Display" }
        }
    }
}
