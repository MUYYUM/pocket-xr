package com.hayeco.flipspaces.streamin

import android.Manifest
import android.app.Activity
import android.app.Presentation
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.hayeco.flipspaces.GlassesAutoOpen
import com.hayeco.flipspaces.core.DisplaySelector
import com.hayeco.flipspaces.platform.DisplayMonitor
import com.hayeco.flipspaces.spatial.HeadTracker
import com.hayeco.flipspaces.spatial.SpaceActivity
import com.hayeco.flipspaces.streamlink.P2pLink
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * 1.6.52 / 1.6.66: Edge S Pro（显示端）控制台与眼镜纯画面投射。
 * - Activity 始终留在 Edge S Pro 手机触屏上作为控制台（可随时点击 5GHz WiFi Direct 建组、看本机 IP / IMU 回传 / 帧率 / FEC 状态、退出）；
 * - 插入 **VITURE Pro Gen1 (35CA:101D)** 时，自动通过 [Presentation] 把纯净无遮挡视频画面投到眼镜屏（无触屏），同时抑制 [GlassesAutoOpen] 抢开本地 Space；
 * - 未插眼镜时在手机下方预览区域显示画面，插拔眼镜或用眼镜按键切换 2D/3D 分辨率时热切换渲染目标，不断开 P2P 组。
 */
class InDisplayActivity : Activity(), StreamIn.Listener {
    private lateinit var glassesStatusView: TextView
    private lateinit var liveStatsView: TextView
    private lateinit var logView: TextView
    private lateinit var scrollView: ScrollView
    private lateinit var previewHolderView: FrameLayout
    private lateinit var previewSurfaceView: SurfaceView
    private lateinit var previewHintView: TextView

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var displayManager: DisplayManager
    private lateinit var displayMonitor: DisplayMonitor

    private var session: StreamIn? = null
    private var p2p: P2pLink? = null
    private var presentation: GlassesStreamPresentation? = null
    private var activeGlassesDisplayId: Int = -1
    private var activeGlassesW: Int = 0
    private var activeGlassesH: Int = 0
    private var previewSurface: Surface? = null
    private val logLines = ArrayList<String>()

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

        displayManager = getSystemService(DisplayManager::class.java)
        displayMonitor = DisplayMonitor(this)

        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()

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
            text = "手机屏保留触控控制与状态监测；连接眼镜后自动纯净投屏。本机 IP：${localIpv4()}"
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
            setPadding(0, px(6), 0, px(12))
        }

        val btnRow = LinearLayout(this).apply {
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
        val lpMain = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f).apply { rightMargin = px(6) }
        val lpMid = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f).apply { rightMargin = px(6) }
        val lpEnd = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        btnRow.addView(p2pBtn, lpMain)
        btnRow.addView(restartBtn, lpMid)
        btnRow.addView(closeBtn, lpEnd)

        card.addView(glassesStatusView)
        card.addView(liveStatsView)
        card.addView(btnRow)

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
        val previewParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(160)).apply {
            bottomMargin = px(8)
        }

        logView = TextView(this).apply {
            text = "就绪（固定 P2P 组名：${P2pLink.GROUP_SSID}）"
            textSize = 12f
            setTextColor(Color.parseColor("#B6C2D1"))
            setPadding(px(12), px(10), px(12), px(10))
        }
        scrollView = ScrollView(this).apply {
            background = roundRect("#141921", px(12))
            addView(logView)
        }
        val logParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)

        root.addView(title)
        root.addView(sub)
        root.addView(card)
        root.addView(previewHintView)
        root.addView(previewHolderView, previewParams)
        root.addView(scrollView, logParams)
        setContentView(root)

        session = StreamIn(PAIR_CODE, preferHevc = true, preferAudio = true).also {
            it.listener = this
            it.start()
        }

        displayManager.registerDisplayListener(displayListener, mainHandler)
        refreshDisplayTarget()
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
        val modeNote = if (w >= 3840) "3D SBS ($w×$h)" else "2D 平屏 ($w×$h)"
        glassesStatusView.text = "眼镜状态：已连接 ${glasses.name} [$modeNote]"
        previewHolderView.visibility = View.GONE
        previewHintView.text = "已投屏至眼镜 ($modeNote)：手机屏保持常亮作控制台；若眼镜在 2D 模式可按镜腿切换 3D"

        if (presentation != null && activeGlassesDisplayId == glasses.id && activeGlassesW == w && activeGlassesH == h) {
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
        session = StreamIn(PAIR_CODE, preferHevc = true, preferAudio = true).also {
            it.listener = this
            it.start()
        }
        updateActiveOutputSurface()
        appendLog("已重置串流监听，本机 IP：${localIpv4()}")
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
        runCatching { displayManager.unregisterDisplayListener(displayListener) }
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
            liveStatsView.text = if (stats.linked) {
                "已连接 ${stats.peerName} | ${stats.width}×${stats.height} ${stats.codec.uppercase()} ${stats.fps}fps | " +
                    "FEC恢复 ${stats.fecRecovered} | 音频 ${if (stats.audioOn) "开" else "关"} | IMU发 ${stats.imuSent} ($ht)"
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
        private const val REQ_P2P = 102
        private const val MAX_LOGS = 60
    }
}
