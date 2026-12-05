package com.hayeco.flipspaces.streamin

import android.Manifest
import android.app.Activity
import android.app.Presentation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import com.hayeco.flipspaces.GlassesAutoOpen
import com.hayeco.flipspaces.core.DisplaySelector
import com.hayeco.flipspaces.platform.DisplayMonitor
import com.hayeco.flipspaces.spatial.HeadTracker
import com.hayeco.flipspaces.spatial.SpaceActivity
import com.hayeco.flipspaces.streamlink.LanDiscovery
import com.hayeco.flipspaces.streamlink.P2pLink
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * 1.6.52 / 1.6.67: Edge S Pro（显示端）控制台与眼镜纯画面投射。
 * - 手机触屏保留控制台，附带局域网 UDP 自动发现广播、5GHz WiFi Direct 建组、远程「回正视角」、以及「口袋黑屏防误触模式」；
 * - 插入 **VITURE Pro Gen1 (35CA:101D)** 时通过 [Presentation] 投射纯画面，自动抑制 [GlassesAutoOpen] 与 USB 弹窗；
 * - 镜腿按键切换 2D (1920×1080) ↔ 3D SBS (3840×1080) 时自动通知一加 11 快速重协商分辨率。
 */
class InDisplayActivity : Activity(), StreamIn.Listener {
    private lateinit var glassesStatusView: TextView
    private lateinit var liveStatsView: TextView
    private lateinit var logView: TextView
    private lateinit var scrollView: ScrollView
    private lateinit var previewHolderView: FrameLayout
    private lateinit var previewSurfaceView: SurfaceView
    private lateinit var previewHintView: TextView
    private lateinit var pocketOverlay: FrameLayout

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
    private var pocketShieldOn: Boolean = false
    private var autoOpenedApplied: Boolean = false
    private var backCallback: OnBackInvokedCallback? = null
    private val logLines = ArrayList<String>()

    private val unlockPocketTask = Runnable {
        setPocketShield(false)
    }

    private val volumeRecenterTask = Runnable {
        if (pocketShieldOn && session?.sendRecenter() == true) {
            buzzOnce()
            appendLog("口袋盲操：长按音量下已发送回正视角")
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        GlassesAutoOpen.streamDisplayActive = true
        SpaceActivity.alive()?.finish()
        HeadTracker.acquire(this)
        StreamInKeepAliveService.onStopRequested = { runOnUiThread { if (!isFinishing) finish() } }
        StreamInKeepAliveService.start(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val cb = OnBackInvokedCallback {
                if (!pocketShieldOn) finish()
            }
            backCallback = cb
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb)
        }

        displayManager = getSystemService(DisplayManager::class.java)
        displayMonitor = DisplayMonitor(this)

        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()

        val rootWrap = FrameLayout(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F1319"))
            setPadding(px(18), px(20), px(18), px(14))
        }

        val title = TextView(this).apply {
            text = "无线串流显示（眼镜端）"
            textSize = 20f
            setTextColor(Color.parseColor("#E8EEF5"))
        }
        val sub = TextView(this).apply {
            text = "手机屏保留控制台，支持同 WiFi 自动发现；连接眼镜后自动纯净投屏。IP：${localIpv4()}"
            textSize = 12.5f
            setTextColor(Color.parseColor("#98A4B3"))
            setPadding(0, px(4), 0, px(12))
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundRect("#181E27", px(14))
            setPadding(px(16), px(14), px(16), px(14))
        }

        glassesStatusView = TextView(this).apply {
            text = "眼镜状态：检测中…"
            textSize = 13f
            setTextColor(Color.parseColor("#E8EEF5"))
        }
        liveStatsView = TextView(this).apply {
            text = "等待一加 11 连接… | IMU: ${imuTag()}"
            textSize = 12.5f
            setTextColor(Color.parseColor("#8AB4F8"))
            setPadding(0, px(6), 0, px(10))
        }

        val btnRow1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val p2pBtn = makeBtn("WiFi Direct 建组 (5GHz)", "#2E6BE6").apply {
            setOnClickListener { startP2pGroup() }
        }
        val restartBtn = makeBtn("重置监听", "#253041").apply {
            setOnClickListener { restartStreamSession() }
        }
        val closeBtn = makeBtn("退出", "#9E3B3B").apply {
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
        val recenterBtn = makeBtn("回正视角", "#1E4D3B").apply {
            setOnClickListener {
                if (session?.sendRecenter() == true) {
                    appendLog("已向主机发送回正视角指令")
                } else {
                    appendLog("尚未连接主机，无法回正视角")
                }
            }
        }
        val pocketBtn = makeBtn("口袋黑屏防误触", "#2B3442").apply {
            setOnClickListener { setPocketShield(true) }
        }
        val lpHalfLeft = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = px(6) }
        val lpHalfRight = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f)
        btnRow2.addView(recenterBtn, lpHalfLeft)
        btnRow2.addView(pocketBtn, lpHalfRight)

        card.addView(glassesStatusView)
        card.addView(liveStatsView)
        card.addView(btnRow1)
        card.addView(btnRow2)

        val streamPrefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val autoOpenSwitch = Switch(this).apply {
            text = "插上眼镜自动进入串流显示模式"
            isChecked = streamPrefs.getBoolean(KEY_AUTO_OPEN_DISPLAY, false)
            setTextColor(Color.parseColor("#E8EEF5"))
            setPadding(0, px(10), 0, px(4))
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
        card.addView(autoOpenSwitch)
        card.addView(autoPocketSwitch)

        previewHintView = TextView(this).apply {
            text = "手机预览窗口（未插眼镜时用于验证画面；插上眼镜后自动切为眼镜纯黑全屏）"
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
            background = roundRect("#141921", px(12))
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

        val contentScroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(Color.parseColor("#0F1319"))
            addView(root, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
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

        rootWrap.addView(contentScroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        rootWrap.addView(pocketOverlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(rootWrap)

        // 启动 StreamIn 前先探测当前已接入眼镜的初始分辨率，消除手机预览与眼镜 3840x1080 启动竞态
        val initialGlasses = displayMonitor.snapshot()
            .filter(DisplaySelector::isEligible)
            .maxByOrNull { it.widthPx.toLong() * it.heightPx }
        val initW = initialGlasses?.widthPx ?: 1920
        val initH = initialGlasses?.heightPx ?: 1080

        session = StreamIn(
            pairCode = PAIR_CODE,
            initialWidth = initW,
            initialHeight = initH,
            preferHevc = true,
            preferAudio = true,
            batteryProvider = { readBatteryPct() },
        ).also {
            it.listener = this
            it.start()
        }

        lanBroadcaster = LanDiscovery.Broadcaster("Edge S Pro") {
            val gw = activeGlassesW
            val gh = activeGlassesH
            if (gw > 0 && gh > 0) Triple(gw, gh, true) else Triple(1920, 1080, false)
        }.also { it.start() }

        displayManager.registerDisplayListener(displayListener, mainHandler)
        refreshDisplayTarget()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("autoFromPlug", false)) {
            autoOpenedApplied = false
            refreshDisplayTarget()
        }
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
        if (pocketShieldOn) return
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
        return super.dispatchKeyEvent(event)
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
                appendLog("眼镜外接屏已断开，画面切回手机预览窗口")
            }
            dismissPresentation()
            activeGlassesDisplayId = -1
            activeGlassesW = 0
            activeGlassesH = 0
            previewHolderView.visibility = View.VISIBLE
            previewHintView.text = "未检测到眼镜外接屏：当前在手机预览窗显示（支持 2D 1920×1080 / 3D 3840×1080）"
            glassesStatusView.text = "眼镜状态：未连接外接屏（IMU：${imuTag()}）"
            updateActiveOutputSurface()
            return
        }

        val w = glasses.widthPx
        val h = glasses.heightPx
        val prevW = activeGlassesW
        val prevH = activeGlassesH
        val modeNote = if (w >= 3840) "3D SBS ($w×$h)" else "2D 平屏 ($w×$h)"
        glassesStatusView.text = "眼镜状态：已连接 ${glasses.name} [$modeNote]"
        previewHolderView.visibility = View.GONE
        previewHintView.text = "已投屏至眼镜 ($modeNote)：眼镜切 2D/3D 会自动通知主机重协商；可点「口袋黑屏防误触」"

        if (presentation != null && activeGlassesDisplayId == glasses.id && prevW == w && prevH == h) {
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
            .onSuccess { appendLog("已打开眼镜 Presentation：${glasses.name} ($w×$h)") }
            .onFailure {
                appendLog("打开眼镜 Presentation 失败：${it.message}")
                presentation = null
            }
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

    private fun updateActiveOutputSurface() {
        val s = session ?: return
        val pres = presentation
        if (pres != null && pres.surface?.isValid == true) {
            val outW = if (activeGlassesW > 0) activeGlassesW else 3840
            val outH = if (activeGlassesH > 0) activeGlassesH else 1080
            s.setOutputSurface(pres.surface, outW, outH)
        } else {
            val prev = previewSurface
            if (prev != null && prev.isValid) {
                s.setOutputSurface(prev, 1920, 1080)
            } else {
                s.setOutputSurface(null, 1920, 1080)
            }
        }
    }

    private fun restartStreamSession() {
        session?.close()
        val initW = if (activeGlassesW > 0) activeGlassesW else 1920
        val initH = if (activeGlassesH > 0) activeGlassesH else 1080
        session = StreamIn(
            pairCode = PAIR_CODE,
            initialWidth = initW,
            initialHeight = initH,
            preferHevc = true,
            preferAudio = true,
            batteryProvider = { readBatteryPct() },
        ).also {
            it.listener = this
            it.start()
        }
        updateActiveOutputSurface()
        appendLog("已重置串流监听 (${initW}×${initH})，本机 IP：${localIpv4()}")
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
        session?.close()
        session = null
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
        runOnUiThread { appendLog("首帧视频已解码上屏") }
    }

    override fun onStats(stats: StreamIn.Stats) {
        runOnUiThread {
            val ht = imuTag()
            val imuMode = if (stats.poseDirect) "POSE直传" else "IMU"
            val audioMode = if (stats.audioOn) stats.audioCodec.uppercase() else "OFF"
            val depthTag = if (stats.bitDepth == 10) " 10bit" else ""
            val nackTag = if (stats.nackSent > 0) " | NACK ${stats.nackSent}" else ""
            liveStatsView.text = if (stats.linked) {
                "已连接 ${stats.peerName} | ${stats.width}×${stats.height} ${stats.codec.uppercase()}$depthTag ${stats.fps}fps | " +
                    "FEC恢复 ${stats.fecRecovered}$nackTag | 丢帧 ${stats.lostFrames} | 音频 $audioMode | $imuMode ${stats.imuHz}Hz ($ht)"
            } else {
                "等待一加 11 连接… | 本机 IP：${localIpv4()} | IMU 已发 ${stats.imuSent} ($ht)"
            }
        }
    }

    private fun imuTag(): String = HeadTracker.status.value::class.simpleName ?: "Unknown"

    private fun appendLog(line: String) {
        logLines += line
        while (logLines.size > MAX_LOGS) logLines.removeAt(0)
        logView.text = logLines.joinToString("\n")
        scrollView.post { scrollView.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    private fun makeBtn(label: String, hexBg: String): Button {
        val px10 = (10 * resources.displayMetrics.density).toInt()
        return Button(this).apply {
            text = label
            textSize = 12f
            isAllCaps = false
            setTextColor(Color.parseColor("#E8EEF5"))
            background = roundRect(hexBg, px10)
            setPadding(px10, px10, px10, px10)
        }
    }

    private fun roundRect(hex: String, radiusPx: Int) = GradientDrawable().apply {
        setColor(Color.parseColor(hex))
        cornerRadius = radiusPx.toFloat()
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

    /** 投射到 VITURE Pro Gen1 眼镜外接屏上的纯净无遮挡视频画面。 */
    private class GlassesStreamPresentation(
        outerContext: Context,
        display: Display,
        private val onSurfaceReady: () -> Unit,
    ) : Presentation(outerContext, display) {
        @Volatile
        var surface: Surface? = null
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
                    onSurfaceReady()
                }

                override fun surfaceDestroyed(holder: SurfaceHolder) {
                    surface = null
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
        private const val REQ_P2P = 102
        private const val MAX_LOGS = 60
        private const val POCKET_UNLOCK_HOLD_MS = 1_500L
        private const val VOLUME_HOLD_RECENTER_MS = 600L
    }
}
