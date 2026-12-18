package com.hayeco.flipspaces.streamout

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Switch
import android.widget.TextView
import android.view.View
import com.hayeco.flipspaces.TrackpadActivity
import com.hayeco.flipspaces.streamlink.LanDiscovery
import com.hayeco.flipspaces.streamlink.LinkSession
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * 1.6.52 / 1.6.67: 一加 11（计算端）的串流主机控制台。
 * 串流实际运行在前台服务 [StreamOutService] 中，因此点击「打开触控板控制空间」或按返回键都不会断流；
 * 支持：局域网 UDP 自动发现设备点击秒连、IP 记忆、分辨率模式（自动匹配眼镜 / 3D SBS / 2D 平屏）、
 * HEVC 硬件预检、轻量 XOR FEC、同步无线音频、WiFi Direct 5GHz 直连。
 */
class OutHostActivity : Activity() {
    private lateinit var hostInput: EditText
    private lateinit var discoveryContainer: LinearLayout
    private lateinit var resSpinner: Spinner
    private lateinit var qualitySpinner: Spinner
    private lateinit var fpsSpinner: Spinner
    private lateinit var hevcSwitch: Switch
    private lateinit var hevc10BitSwitch: Switch
    private lateinit var audioSwitch: Switch
    private lateinit var audioAntiLeakSwitch: Switch
    private lateinit var fecSwitch: Switch
    private lateinit var ecoSwitch: Switch
    private lateinit var startBtn: Button
    private lateinit var stopBtn: Button
    private lateinit var p2pBtn: Button
    private lateinit var trackpadBtn: Button
    private lateinit var diagBtn: Button
    private lateinit var diagView: TextView
    private lateinit var quickAutoBtn: Button
    private lateinit var quick2dBtn: Button
    private lateinit var quick3dBtn: Button
    private lateinit var quickHeadTrackBtn: Button
    private lateinit var liveStatsView: TextView
    private lateinit var statusView: TextView
    private lateinit var scrollView: ScrollView
    private lateinit var hostPocketOverlay: FrameLayout
    private lateinit var hostPocketHint: TextView
    private var hostPocketOn: Boolean = false
    private var diagExpanded: Boolean = false

    private val handler = Handler(Looper.getMainLooper())
    private val unlockHostPocketTask = Runnable {
        buzzOnce()
        setHostPocketShield(false)
    }
    private val fadeHostHintTask = Runnable {
        if (hostPocketOn && ::hostPocketHint.isInitialized) {
            hostPocketHint.visibility = View.INVISIBLE
        }
    }
    private var lanScanner: LanDiscovery.Scanner? = null
    private var pendingAction = PendingAction.NONE
    private var lastAppliedP2pHost = ""
    private var lastAudioPromptedP2pHost = ""

    private enum class PendingAction { NONE, P2P_JOIN, START_WITH_AUDIO }

    private val pollTask = object : Runnable {
        override fun run() {
            renderState(StreamOutService.state.value)
            handler.postDelayed(this, 350L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences(StreamOutService.PREFS_NAME, MODE_PRIVATE)
        if (!prefs.getBoolean(StreamOutService.KEY_AUDIO_ANTI_LEAK_MIGRATED_260, false)) {
            prefs.edit()
                .putBoolean(StreamOutService.KEY_AUDIO_ANTI_LEAK, false)
                .putBoolean(StreamOutService.KEY_AUDIO_ANTI_LEAK_MIGRATED_260, true)
                .apply()
        }
        val savedHost = prefs.getString(StreamOutService.KEY_HOST, "") ?: ""
        val savedHevc = prefs.getBoolean(StreamOutService.KEY_HEVC, true)
        val savedHevc10Bit = prefs.getBoolean(StreamOutService.KEY_HEVC_10BIT, false)
        val savedAudio = prefs.getBoolean(StreamOutService.KEY_AUDIO, false)
        val savedAudioAntiLeak = prefs.getBoolean(StreamOutService.KEY_AUDIO_ANTI_LEAK, false)
        val savedFec = prefs.getBoolean(StreamOutService.KEY_FEC, true)
        val savedRes = StreamOut.ResolutionMode.fromKey(prefs.getString(StreamOutService.KEY_RES_MODE, null))
        val savedQuality = StreamOut.QualityPreset.fromKey(prefs.getString(StreamOutService.KEY_QUALITY, null))
        val savedFps = prefs.getInt(StreamOutService.KEY_FPS, 60)
        val savedHeadTrack = prefs.getBoolean(StreamOutService.KEY_HEAD_TRACKING, true)
        val savedEcoMode = prefs.getBoolean(StreamOutService.KEY_ECO_MODE, false)
        StreamOutService.probeCodecsAsync()

        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#080C12"))
            setPadding(px(18), px(22), px(18), px(16))
        }
        root.setOnApplyWindowInsetsListener { v, insets ->
            val topInset = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                insets.getInsets(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()).top
            } else {
                @Suppress("DEPRECATION")
                insets.systemWindowInsetTop
            }
            val bottomInset = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                insets.getInsets(WindowInsets.Type.navigationBars()).bottom
            } else {
                @Suppress("DEPRECATION")
                insets.systemWindowInsetBottom
            }
            v.setPadding(px(18), topInset + px(14), px(18), bottomInset + px(16))
            insets
        }

        val title = TextView(this).apply {
            text = "无线串流主机 · Pocket XR"
            textSize = 20f
            setTextColor(Color.parseColor("#F1F5F9"))
        }
        val sub = TextView(this).apply {
            text = "后台常驻保活，切去触控板不断流 · 本机 IP：${localIpv4()}"
            textSize = 12.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, px(4), 0, px(10))
        }

        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, px(10))
        }
        val modeSpaceBtn = makeButton("空间", "#131C2B").apply {
            textSize = 11.5f
            setPadding(px(6), px(9), px(6), px(9))
            setOnClickListener {
                startActivity(
                    Intent(this@OutHostActivity, TrackpadActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                )
            }
        }
        val modeDexBtn = makeButton("桌面DeX", "#131C2B").apply {
            textSize = 11.5f
            setPadding(px(6), px(9), px(6), px(9))
            setOnClickListener {
                startActivity(
                    Intent(this@OutHostActivity, com.hayeco.flipspaces.DesktopModeActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                )
            }
        }
        val modePcBtn = makeButton("PC串流", "#131C2B").apply {
            textSize = 11.5f
            setPadding(px(6), px(9), px(6), px(9))
            setOnClickListener {
                startActivity(
                    Intent(this@OutHostActivity, com.hayeco.flipspaces.XrHomeActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                )
            }
        }
        val modeHostBtn = makeButton("主机", "#122E32").apply {
            textSize = 11.5f
            setPadding(px(6), px(9), px(6), px(9))
            background = roundRect("#122E32", px(10), "#2DD4BF")
        }
        val modeDisplayBtn = makeButton("显示", "#131C2B").apply {
            textSize = 11.5f
            setPadding(px(6), px(9), px(6), px(9))
            setOnClickListener {
                StreamOutService.stopStream(this@OutHostActivity)
                startActivity(
                    Intent(this@OutHostActivity, com.hayeco.flipspaces.streamin.InDisplayActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                )
                finish()
            }
        }
        val modeLp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = px(5) }
        val modeLpEnd = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        modeRow.addView(modeSpaceBtn, modeLp)
        modeRow.addView(modeDexBtn, modeLp)
        modeRow.addView(modePcBtn, modeLp)
        modeRow.addView(modeHostBtn, modeLp)
        modeRow.addView(modeDisplayBtn, modeLpEnd)

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundRect("#101722", px(14), "#223044")
            setPadding(px(16), px(14), px(16), px(14))
        }

        val ipLabel = TextView(this).apply {
            text = "显示端 IP（GOOVIS D4 Lite / 电脑）"
            textSize = 12.5f
            setTextColor(Color.parseColor("#94A3B8"))
        }
        hostInput = EditText(this).apply {
            hint = "例如 192.168.49.1"
            setText(savedHost)
            setTextColor(Color.parseColor("#F1F5F9"))
            setHintTextColor(Color.parseColor("#526175"))
            background = roundRect("#0B1018", px(10), "#223044")
            setPadding(px(14), px(10), px(14), px(10))
            isSingleLine = true
        }
        val ipWrapParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = px(4)
            bottomMargin = px(10)
        }

        val resLabel = TextView(this).apply {
            text = "输出分辨率模式"
            textSize = 12.5f
            setTextColor(Color.parseColor("#94A3B8"))
        }
        val modes = StreamOut.ResolutionMode.entries
        resSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@OutHostActivity, android.R.layout.simple_spinner_dropdown_item, modes.map { it.label })
            setSelection(modes.indexOf(savedRes).coerceAtLeast(0))
            background = roundRect("#0B1018", px(10), "#223044")
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                    val key = modes.getOrElse(pos) { StreamOut.ResolutionMode.AUTO }.key
                    prefs.edit().putString(StreamOutService.KEY_RES_MODE, key).apply()
                }
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        }
        val resWrapParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = px(4)
            bottomMargin = px(10)
        }

        val qualLabel = TextView(this).apply {
            text = "画质与码率预设"
            textSize = 12.5f
            setTextColor(Color.parseColor("#94A3B8"))
        }
        val qualities = StreamOut.QualityPreset.entries
        qualitySpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@OutHostActivity, android.R.layout.simple_spinner_dropdown_item, qualities.map { it.label })
            setSelection(qualities.indexOf(savedQuality).coerceAtLeast(0))
            background = roundRect("#0B1018", px(10), "#223044")
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                    val key = qualities.getOrElse(pos) { StreamOut.QualityPreset.BALANCED }.key
                    prefs.edit().putString(StreamOutService.KEY_QUALITY, key).apply()
                }
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        }
        val qualWrapParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = px(4)
            bottomMargin = px(10)
        }

        val fpsLabel = TextView(this).apply {
            text = "目标编码帧率"
            textSize = 12.5f
            setTextColor(Color.parseColor("#94A3B8"))
        }
        val fpsValues = listOf(60, 90, 120)
        val fpsLabels = listOf("60 fps（省电稳帧）", "90 fps（高刷流畅）", "120 fps（极速高刷）")
        fpsSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@OutHostActivity, android.R.layout.simple_spinner_dropdown_item, fpsLabels)
            setSelection(fpsValues.indexOf(savedFps).coerceAtLeast(0))
            background = roundRect("#0B1018", px(10), "#223044")
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                    val valFps = fpsValues.getOrElse(pos) { 60 }
                    prefs.edit().putInt(StreamOutService.KEY_FPS, valFps).apply()
                }
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        }
        val fpsWrapParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = px(4)
            bottomMargin = px(10)
        }

        hevcSwitch = Switch(this).apply {
            text = "优先 HEVC (H.265) 编码"
            isChecked = savedHevc
            setTextColor(Color.parseColor("#E8EEF5"))
            setPadding(0, px(2), 0, px(6))
            setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean(StreamOutService.KEY_HEVC, checked).apply() }
        }
        hevc10BitSwitch = Switch(this).apply {
            text = "HEVC 10-bit 高色深（减少暗场色带，自动兼容回退）"
            isChecked = savedHevc10Bit
            setTextColor(Color.parseColor("#C7D3E3"))
            setPadding(0, px(2), 0, px(6))
            setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean(StreamOutService.KEY_HEVC_10BIT, checked).apply() }
        }
        fecSwitch = Switch(this).apply {
            text = "自适应 RS(16+1..3) + NACK 单片重传抗丢包"
            isChecked = savedFec
            setTextColor(Color.parseColor("#E8EEF5"))
            setPadding(0, px(2), 0, px(6))
            setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean(StreamOutService.KEY_FEC, checked).apply() }
        }
        audioSwitch = Switch(this).apply {
            text = "同步无线音频到眼镜（开启后连接会弹系统内录框；关闭则全程零弹窗秒连）"
            isChecked = savedAudio
            setTextColor(Color.parseColor("#E8EEF5"))
            setPadding(0, px(2), 0, px(4))
            setOnCheckedChangeListener { _, checked -> prefs.edit().putBoolean(StreamOutService.KEY_AUDIO, checked).apply() }
        }
        audioAntiLeakSwitch = Switch(this).apply {
            text = "防漏音低外放（开=手机降约 20% 音量并温和增益；关=原音量最佳音质）"
            isChecked = savedAudioAntiLeak
            setTextColor(Color.parseColor("#C7D3E3"))
            setPadding(0, px(2), 0, px(2))
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(StreamOutService.KEY_AUDIO_ANTI_LEAK, checked).apply()
                StreamOutService.setAudioAntiLeakLive(checked)
            }
        }
        val audioTip = TextView(this).apply {
            text = "说明：默认关闭防漏音以获得最高信噪比与清晰度；若周围安静怕外放太大再开启防漏音（需绝对 0 声可插蓝牙/USB 耳机）"
            textSize = 11f
            setTextColor(Color.parseColor("#7E8C9E"))
            setPadding(0, 0, 0, px(8))
        }
        ecoSwitch = Switch(this).apply {
            text = "续航省电模式 (Eco)（静止 12→5fps · 码率≤14M · AI 3D 限频降载）"
            isChecked = savedEcoMode
            setTextColor(Color.parseColor("#E8EEF5"))
            setPadding(0, px(2), 0, px(2))
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(StreamOutService.KEY_ECO_MODE, checked).apply()
                StreamOutService.setEcoPowerModeLive(this@OutHostActivity, checked)
            }
        }
        val ecoTip = TextView(this).apply {
            text = if (Build.VERSION.SDK_INT >= 34) {
                "省电技巧：Android 14+ 支持直接按手机电源键锁屏熄屏，眼镜空间窗口与推流仍可继续保持活跃（比纯黑遮罩更省电）。"
            } else {
                "省电技巧：阅读/观影时可使用下方「纯黑熄屏」关闭 OLED 像素，并开启 Eco 模式大幅降低 GPU 与编码功耗。"
            }
            textSize = 11f
            setTextColor(Color.parseColor("#7E8C9E"))
            setPadding(0, 0, 0, px(10))
        }

        discoveryContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, px(8))
        }
        renderDiscoveredPeers(emptyList())

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        startBtn = makeButton("开始串流", "#2563EB").apply {
            setOnClickListener { beginStartFlow() }
        }
        stopBtn = makeButton("停止", "#7F1D1D").apply {
            isEnabled = false
            setOnClickListener { StreamOutService.stopStream(this@OutHostActivity) }
        }
        val btnHalf = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            rightMargin = px(8)
        }
        val btnHalfEnd = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        btnRow.addView(startBtn, btnHalf)
        btnRow.addView(stopBtn, btnHalfEnd)

        p2pBtn = makeButton("WiFi Direct 直连 (5GHz 免弹窗)", "#161F2E").apply {
            setOnClickListener { beginP2pJoin() }
        }
        val p2pParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = px(8)
        }

        trackpadBtn = makeButton("打开触控板控制空间（后台不断流）", "#0F2E2B").apply {
            setOnClickListener {
                startActivity(
                    Intent(this@OutHostActivity, TrackpadActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                )
            }
        }
        val padParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = px(8)
        }

        val quickLabel = TextView(this).apply {
            text = "实时快捷控制（串流中免断开瞬切 2D/3D、头追与刷新）"
            textSize = 11.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, px(10), 0, px(6))
        }
        fun applyHostQuickResUi(activeMode: StreamOut.ResolutionMode) {
            val map = listOf(
                quickAutoBtn to StreamOut.ResolutionMode.AUTO,
                quick2dBtn to StreamOut.ResolutionMode.FLAT_2D,
                quick3dBtn to StreamOut.ResolutionMode.SBS_3D,
            )
            for ((b, m) in map) {
                b.background = roundRect(if (m == activeMode) "#122E32" else "#161F2E", px(10), if (m == activeMode) "#2DD4BF" else "#263449")
            }
        }
        fun selectQuickResMode(mode: StreamOut.ResolutionMode) {
            prefs.edit().putString(StreamOutService.KEY_RES_MODE, mode.key).apply()
            val idx = modes.indexOf(mode).coerceAtLeast(0)
            resSpinner.setSelection(idx)
            applyHostQuickResUi(mode)
            StreamOutService.setResolutionModeLive(mode)
        }
        quickAutoBtn = makeButton("自动", "#161F2E").apply { textSize = 12f; setOnClickListener { selectQuickResMode(StreamOut.ResolutionMode.AUTO) } }
        quick2dBtn = makeButton("2D 平屏", "#161F2E").apply { textSize = 12f; setOnClickListener { selectQuickResMode(StreamOut.ResolutionMode.FLAT_2D) } }
        quick3dBtn = makeButton("3D 双目", "#161F2E").apply { textSize = 12f; setOnClickListener { selectQuickResMode(StreamOut.ResolutionMode.SBS_3D) } }
        applyHostQuickResUi(savedRes)
        val quickRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val qLp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = px(6) }
        val qLpEnd = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        quickRow1.addView(quickAutoBtn, qLp)
        quickRow1.addView(quick2dBtn, qLp)
        quickRow1.addView(quick3dBtn, qLpEnd)

        var hostHeadTrack = savedHeadTrack
        quickHeadTrackBtn = makeButton(if (hostHeadTrack) "头追：3DoF悬停" else "头追：0DoF跟随", if (hostHeadTrack) "#122E32" else "#1E293B").apply {
            textSize = 12f
            setOnClickListener {
                hostHeadTrack = !hostHeadTrack
                prefs.edit().putBoolean(StreamOutService.KEY_HEAD_TRACKING, hostHeadTrack).apply()
                text = if (hostHeadTrack) "头追：3DoF悬停" else "头追：0DoF跟随"
                background = roundRect(if (hostHeadTrack) "#122E32" else "#1E293B", px(10), if (hostHeadTrack) "#2DD4BF" else "#475569")
                StreamOutService.setHeadTrackingLive(hostHeadTrack)
            }
        }
        val quickRecenterBtn = makeButton("回正", "#131C2B").apply {
            textSize = 12f
            setOnClickListener { StreamOutService.recenterLive() }
        }
        val quickRefreshBtn = makeButton("刷新", "#131C2B").apply {
            textSize = 12f
            setOnClickListener { StreamOutService.refreshIdrLive() }
        }
        val quickBlackOffBtn = makeButton("纯黑熄屏", "#161F2E").apply {
            textSize = 12f
            setOnClickListener { setHostPocketShield(true) }
        }
        val quickRow2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            val p = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            p.topMargin = px(6)
            layoutParams = p
        }
        val q2Left = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.45f).apply { rightMargin = px(6) }
        val q2Mid = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.78f).apply { rightMargin = px(6) }
        val q2Mid2 = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.78f).apply { rightMargin = px(6) }
        val q2End = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.05f)
        quickRow2.addView(quickHeadTrackBtn, q2Left)
        quickRow2.addView(quickRecenterBtn, q2Mid)
        quickRow2.addView(quickRefreshBtn, q2Mid2)
        quickRow2.addView(quickBlackOffBtn, q2End)

        val spaceStore = com.hayeco.flipspaces.spatial.SpaceStore(this)
        var ai3dOn = spaceStore.depth3dOn
        var ai3dStrength = spaceStore.depthStrengthLevel.coerceIn(
            com.hayeco.flipspaces.core.spatial.Depth3d.strengthLevels().first,
            com.hayeco.flipspaces.core.spatial.Depth3d.strengthLevels().last,
        )
        fun strengthSummary(lvl: Int): String =
            "立体：${lvl + 1}档 (${com.hayeco.flipspaces.core.spatial.Depth3d.strengthText(lvl)})"
        val ai3dStrengthView = TextView(this).apply {
            text = strengthSummary(ai3dStrength)
            textSize = 11.5f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#CBD5E1"))
        }
        val quickAi3dBtn = makeButton(if (ai3dOn) "AI 3D：开" else "AI 3D：关", if (ai3dOn) "#122E32" else "#1E293B").apply {
            textSize = 12f
            setOnClickListener {
                ai3dOn = !ai3dOn
                spaceStore.depth3dOn = ai3dOn
                text = if (ai3dOn) "AI 3D：开" else "AI 3D：关"
                background = roundRect(if (ai3dOn) "#122E32" else "#1E293B", px(10), if (ai3dOn) "#2DD4BF" else "#475569")
            }
        }
        val ai3dMinusBtn = makeButton("立体 -", "#131C2B").apply {
            textSize = 12f
            setOnClickListener {
                val minLvl = com.hayeco.flipspaces.core.spatial.Depth3d.strengthLevels().first
                ai3dStrength = (spaceStore.depthStrengthLevel - 1).coerceAtLeast(minLvl)
                spaceStore.depthStrengthLevel = ai3dStrength
                ai3dStrengthView.text = strengthSummary(ai3dStrength)
            }
        }
        val ai3dPlusBtn = makeButton("立体 +", "#131C2B").apply {
            textSize = 12f
            setOnClickListener {
                val maxLvl = com.hayeco.flipspaces.core.spatial.Depth3d.strengthLevels().last
                ai3dStrength = (spaceStore.depthStrengthLevel + 1).coerceAtMost(maxLvl)
                spaceStore.depthStrengthLevel = ai3dStrength
                ai3dStrengthView.text = strengthSummary(ai3dStrength)
            }
        }
        val quickRow3 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val p = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            p.topMargin = px(6)
            layoutParams = p
        }
        val q3ToggleLp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f).apply { rightMargin = px(6) }
        val q3StepLp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.72f).apply { rightMargin = px(6) }
        val q3LabelLp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.35f).apply { rightMargin = px(6) }
        val q3StepEndLp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.72f)
        quickRow3.addView(quickAi3dBtn, q3ToggleLp)
        quickRow3.addView(ai3dMinusBtn, q3StepLp)
        quickRow3.addView(ai3dStrengthView, q3LabelLp)
        quickRow3.addView(ai3dPlusBtn, q3StepEndLp)

        diagBtn = makeButton("无线链路诊断（硬件编码 / WiFi 锁 / RTT 抖动）", "#131A26").apply {
            textSize = 12f
            setOnClickListener {
                diagExpanded = !diagExpanded
                diagView.visibility = if (diagExpanded) View.VISIBLE else View.GONE
            }
        }
        diagView = TextView(this).apply {
            visibility = View.GONE
            textSize = 11.5f
            setTextColor(Color.parseColor("#CBD5E1"))
            background = roundRect("#0B1018", px(10), "#223044")
            setPadding(px(12), px(10), px(12), px(10))
        }

        card.addView(ipLabel)
        card.addView(hostInput, ipWrapParams)
        card.addView(discoveryContainer)
        card.addView(resLabel)
        card.addView(resSpinner, resWrapParams)
        card.addView(qualLabel)
        card.addView(qualitySpinner, qualWrapParams)
        card.addView(fpsLabel)
        card.addView(fpsSpinner, fpsWrapParams)
        card.addView(hevcSwitch)
        card.addView(hevc10BitSwitch)
        card.addView(fecSwitch)
        card.addView(audioSwitch)
        card.addView(audioAntiLeakSwitch)
        card.addView(audioTip)
        card.addView(ecoSwitch)
        card.addView(ecoTip)
        card.addView(btnRow)
        card.addView(p2pBtn, p2pParams)
        card.addView(trackpadBtn, padParams)
        card.addView(quickLabel)
        card.addView(quickRow1)
        card.addView(quickRow2)
        card.addView(quickRow3)
        card.addView(diagBtn, padParams)
        card.addView(diagView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = px(6)
        })

        liveStatsView = TextView(this).apply {
            text = "实时状态：未连接"
            textSize = 12.5f
            setTextColor(Color.parseColor("#2DD4BF"))
            background = roundRect("#101722", px(10), "#223044")
            setPadding(px(14), px(10), px(14), px(10))
        }
        val statsParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = px(10)
        }

        statusView = TextView(this).apply {
            text = "日志就绪"
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(px(12), px(10), px(12), px(10))
        }
        scrollView = ScrollView(this).apply {
            background = roundRect("#0B1018", px(12), "#1C2738")
            addView(statusView)
            setOnTouchListener { v, _ ->
                v.parent?.requestDisallowInterceptTouchEvent(true)
                false
            }
        }
        val logParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(160)).apply {
            topMargin = px(8)
        }

        root.addView(title)
        root.addView(sub)
        root.addView(modeRow)
        root.addView(card)
        root.addView(liveStatsView, statsParams)
        root.addView(scrollView, logParams)
        val outerScroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(Color.parseColor("#080C12"))
            addView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        hostPocketHint = TextView(this).apply {
            text = "主机纯黑熄屏省电中（后台串流持续运行）\n\n长按屏幕 1.5 秒点亮控制台\n按音量下键盲操回正视角"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#3B4758"))
        }
        hostPocketOverlay = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            addView(hostPocketHint, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        handler.removeCallbacks(fadeHostHintTask)
                        hostPocketHint.visibility = View.VISIBLE
                        handler.removeCallbacks(unlockHostPocketTask)
                        handler.postDelayed(unlockHostPocketTask, POCKET_UNLOCK_HOLD_MS)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        handler.removeCallbacks(unlockHostPocketTask)
                        if (hostPocketOn) {
                            handler.removeCallbacks(fadeHostHintTask)
                            handler.postDelayed(fadeHostHintTask, POCKET_HINT_FADE_MS)
                        }
                    }
                }
                true
            }
        }
        val frameRoot = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(outerScroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(hostPocketOverlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        setContentView(frameRoot)

        handleHostExtra(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleHostExtra(intent)
    }

    private fun handleHostExtra(i: Intent?) {
        if (i?.hasExtra("pocket_shield") == true) {
            setHostPocketShield(i.getBooleanExtra("pocket_shield", false))
        }
        i?.getStringExtra("host")?.let { h ->
            hostInput.setText(h)
            savePrefs(h)
            StreamOutService.startStream(
                context = this,
                host = h,
                preferHevc = hevcSwitch.isChecked,
                enableFec = fecSwitch.isChecked,
                resMode = selectedResMode(),
                qualityPreset = selectedQuality(),
                fps = selectedFps(),
                wantAudio = false,
                prefer10Bit = hevc10BitSwitch.isChecked,
                audioAntiLeak = audioAntiLeakSwitch.isChecked,
                ecoMode = ecoSwitch.isChecked,
            )
        }
    }

    override fun onResume() {
        super.onResume()
        lanScanner?.close()
        lanScanner = LanDiscovery.Scanner { peers ->
            handler.post { renderDiscoveredPeers(peers) }
        }.also { it.start() }
        handler.post(pollTask)
    }

    override fun onPause() {
        lanScanner?.close()
        lanScanner = null
        handler.removeCallbacks(pollTask)
        super.onPause()
    }

    private fun renderDiscoveredPeers(peers: List<LanDiscovery.Peer>) {
        discoveryContainer.removeAllViews()
        if (peers.isEmpty()) {
            val emptyHint = TextView(this).apply {
                text = "同 WiFi/热点打开「无线串流显示」后，将自动出现在此处"
                textSize = 11.5f
                setTextColor(Color.parseColor("#6E7B8B"))
                setPadding(0, 0, 0, px(4))
            }
            discoveryContainer.addView(emptyHint)
            return
        }
        for (p in peers) {
            val tagMode = if (p.width >= 3840) "3D" else "2D"
            val glassesState = if (p.glassesConnected) "已插眼镜" else "未插眼镜"
            val btn = makeButton("发现设备：${p.name} (${p.ip}) · $tagMode · $glassesState · 点此直连", "#131C2B").apply {
                textSize = 12f
                setOnClickListener {
                    val cur = StreamOutService.state.value
                    if (cur.running && cur.host == p.ip) {
                        liveStatsView.text = "已连接到 ${p.name} (${p.ip})，无需重复连接"
                        return@setOnClickListener
                    }
                    hostInput.setText(p.ip)
                    resSpinner.setSelection(0)
                    beginStartFlow()
                }
            }
            discoveryContainer.addView(btn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = px(6)
            })
        }
    }

    private fun selectedResMode(): StreamOut.ResolutionMode {
        val modes = StreamOut.ResolutionMode.entries
        val idx = resSpinner.selectedItemPosition
        return modes.getOrElse(idx) { StreamOut.ResolutionMode.AUTO }
    }

    private fun selectedQuality(): StreamOut.QualityPreset {
        val presets = StreamOut.QualityPreset.entries
        val idx = qualitySpinner.selectedItemPosition
        return presets.getOrElse(idx) { StreamOut.QualityPreset.BALANCED }
    }

    private fun selectedFps(): Int = listOf(60, 90, 120).getOrElse(fpsSpinner.selectedItemPosition) { 60 }

    private fun savePrefs(host: String) {
        getSharedPreferences(StreamOutService.PREFS_NAME, MODE_PRIVATE).edit()
            .putString(StreamOutService.KEY_HOST, host)
            .putBoolean(StreamOutService.KEY_HEVC, hevcSwitch.isChecked)
            .putBoolean(StreamOutService.KEY_HEVC_10BIT, hevc10BitSwitch.isChecked)
            .putBoolean(StreamOutService.KEY_AUDIO, audioSwitch.isChecked)
            .putBoolean(StreamOutService.KEY_AUDIO_ANTI_LEAK, audioAntiLeakSwitch.isChecked)
            .putBoolean(StreamOutService.KEY_FEC, fecSwitch.isChecked)
            .putBoolean(StreamOutService.KEY_ECO_MODE, ecoSwitch.isChecked)
            .putString(StreamOutService.KEY_RES_MODE, selectedResMode().key)
            .putString(StreamOutService.KEY_QUALITY, selectedQuality().key)
            .putInt(StreamOutService.KEY_FPS, selectedFps())
            .apply()
    }

    private fun beginStartFlow() {
        val h = hostInput.text.toString().trim()
        if (h.isEmpty()) {
            liveStatsView.text = "请先输入显示端 IP，或点 WiFi Direct 直连"
            return
        }
        savePrefs(h)
        if (!hasNotificationPermission()) {
            pendingAction = PendingAction.START_WITH_AUDIO
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFY)
            return
        }
        launchStreamWithOptionalAudio(h)
    }

    private fun launchStreamWithOptionalAudio(host: String) {
        if (!audioSwitch.isChecked) {
            StreamOutService.startStream(
                context = this,
                host = host,
                preferHevc = hevcSwitch.isChecked,
                enableFec = fecSwitch.isChecked,
                resMode = selectedResMode(),
                qualityPreset = selectedQuality(),
                fps = selectedFps(),
                wantAudio = false,
                prefer10Bit = hevc10BitSwitch.isChecked,
                audioAntiLeak = audioAntiLeakSwitch.isChecked,
                ecoMode = ecoSwitch.isChecked,
            )
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingAction = PendingAction.START_WITH_AUDIO
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_AUDIO)
            return
        }
        val mpm = getSystemService(MediaProjectionManager::class.java)
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_PROJECTION)
    }

    private fun beginP2pJoin() {
        savePrefs(hostInput.text.toString().trim())
        if (!hasP2pPermissions()) {
            pendingAction = PendingAction.P2P_JOIN
            requestPermissions(p2pPermissions(), REQ_P2P)
            return
        }
        StreamOutService.startP2pJoin(this)
    }

    @Deprecated("Uses standard Activity result for MediaProjection")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PROJECTION) {
            val h = hostInput.text.toString().trim()
            if (h.isEmpty()) return
            val granted = resultCode == RESULT_OK && data != null
            StreamOutService.startStream(
                context = this,
                host = h,
                preferHevc = hevcSwitch.isChecked,
                enableFec = fecSwitch.isChecked,
                resMode = selectedResMode(),
                qualityPreset = selectedQuality(),
                fps = selectedFps(),
                wantAudio = granted,
                prefer10Bit = hevc10BitSwitch.isChecked,
                projResultCode = resultCode,
                projData = data,
                audioAntiLeak = audioAntiLeakSwitch.isChecked,
                ecoMode = ecoSwitch.isChecked,
            )
            if (!granted) {
                audioSwitch.isChecked = false
                getSharedPreferences(StreamOutService.PREFS_NAME, MODE_PRIVATE).edit()
                    .putBoolean(StreamOutService.KEY_AUDIO, false)
                    .apply()
                liveStatsView.text = "已取消系统内录授权并关闭无线音频（后续将零弹窗秒连）"
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
        when (requestCode) {
            REQ_P2P -> {
                if (granted) StreamOutService.startP2pJoin(this)
                else liveStatsView.text = "需要定位 / 附近设备权限才能使用 WiFi Direct"
            }
            REQ_AUDIO -> {
                val h = hostInput.text.toString().trim()
                if (granted && h.isNotEmpty()) {
                    val mpm = getSystemService(MediaProjectionManager::class.java)
                    startActivityForResult(mpm.createScreenCaptureIntent(), REQ_PROJECTION)
                } else if (h.isNotEmpty()) {
                    liveStatsView.text = "未授予音频权限，已自动按仅画面启动串流"
                    StreamOutService.startStream(
                        context = this,
                        host = h,
                        preferHevc = hevcSwitch.isChecked,
                        enableFec = fecSwitch.isChecked,
                        resMode = selectedResMode(),
                        qualityPreset = selectedQuality(),
                        fps = selectedFps(),
                        wantAudio = false,
                        prefer10Bit = hevc10BitSwitch.isChecked,
                        audioAntiLeak = audioAntiLeakSwitch.isChecked,
                        ecoMode = ecoSwitch.isChecked,
                    )
                }
            }
            REQ_NOTIFY -> {
                val h = hostInput.text.toString().trim()
                if (pendingAction == PendingAction.START_WITH_AUDIO && h.isNotEmpty()) {
                    launchStreamWithOptionalAudio(h)
                }
            }
        }
        pendingAction = PendingAction.NONE
    }

    private fun renderState(st: StreamOutService.HostUiState) {
        startBtn.isEnabled = !st.running
        stopBtn.isEnabled = st.running
        if (st.p2pHost.isNotEmpty() && st.p2pHost != lastAppliedP2pHost) {
            lastAppliedP2pHost = st.p2pHost
            hostInput.setText(st.p2pHost)
        }
        if (st.p2pNeedsAudioConfirm && st.p2pHost.isNotEmpty() && st.p2pHost != lastAudioPromptedP2pHost && !st.running) {
            lastAudioPromptedP2pHost = st.p2pHost
            hostInput.setText(st.p2pHost)
            beginStartFlow()
        }
        val s = st.stats
        val batText = if (s.peerBatteryPct in 0..100) " | 显示端 ${s.peerBatteryPct}%" else ""
        val imuTag = if (s.poseDirect) "POSE直传" else "IMU"
        val audioTag = when {
            !s.audioOn -> ""
            s.audioSilentWarning -> " | 音频:静音警告!"
            s.audioCodec == LinkSession.CODEC_AUDIO_OPUS -> " | 音频:OPUS-RED"
            else -> " | 音频:PCM"
        }
        val fecLabel = if (!s.fecOn) "关" else if (s.fecMode == LinkSession.FEC_RS) {
            if (s.rsParity == 0) "RS(16+0·零冗余省电)" else "RS(16+${s.rsParity})"
        } else {
            "交错XOR×${s.fecStride}"
        }
        val nackTag = if (s.nackRetransmitted > 0) " | NACK补片 ${s.nackRetransmitted}" else ""
        val depthTag = if (s.bitDepth == 10) " 10bit" else ""
        liveStatsView.setTextColor(Color.parseColor(if (s.audioSilentWarning) "#F6AD55" else if (s.standby) "#FBBF24" else "#2DD4BF"))
        liveStatsView.text = if (s.connected && s.standby) {
            "已连接 ${s.peerName} [待机中 · 显示端正在看其他主机] | RTT ${"%.1f".format(s.rttMs)}ms$batText"
        } else if (s.connected) {
            "已连接 ${s.peerName} | ${s.width}×${s.height} ${s.codec.uppercase()}$depthTag ${s.fps}/${s.targetFps}fps (${s.renderPath}) | " +
                "${"%.1f".format(s.bitrateMbps)}Mbps | $fecLabel$nackTag | RTT ${"%.1f".format(s.rttMs)}ms | 预测+${"%.0f".format(s.wirelessPredictMs)}ms | $imuTag ${s.imuHz}Hz | 丢包 ${s.lostPackets}$audioTag$batText"
        } else if (st.running) {
            "正在连接 ${st.host}…（后台重连中）"
        } else if (st.p2pState.isNotEmpty()) {
            "P2P：${st.p2pState}"
        } else {
            "实时状态：未连接"
        }
        if (diagExpanded) {
            fun capText(v: Boolean?) = when (v) {
                true -> "支持"
                false -> "不支持（将退AVC）"
                null -> "检测中…"
            }
            diagView.text = buildString {
                val ecoLabel = if (st.ecoMode) "Eco续航(12→5fps深度休眠/≤14M)" else "动态降频(20→8fps静止)"
                append("渲染通路：${s.renderPath}（VBR + 3s IDR + $ecoLabel + 预测+${"%.0f".format(s.wirelessPredictMs)}ms）\n")
                append("HEVC 3D：${capText(st.hevc3dSupported)} | 2D：${capText(st.hevc2dSupported)} | 10-bit：${capText(st.hevc10BitSupported)}\n")
                append("WiFi 低延迟锁：${if (st.wifiLockHeld) "已锁定" else "未锁定（串流后开启）"} | 姿态：${if (s.poseDirect) "VITURE 四元数直传(TYPE_POSE)" else "IMU(TYPE_IMU)"}\n")
                append("RTT 最小/当前/峰值：${"%.1f".format(s.rttMinMs)} / ${"%.1f".format(s.rttMs)} / ${"%.1f".format(s.rttMaxMs)} ms\n")
                val antiLeakTag = if (s.audioOn && st.audioAntiLeakEnabled) "·防漏音" else ""
                append("音频：${if (s.audioOn) (if (s.audioCodec == LinkSession.CODEC_AUDIO_OPUS) "OPUS-RED(真无损防丢)" else "PCM") + antiLeakTag else "关"}${if (s.audioSilentWarning) " [警告：持续5秒无声]" else ""} | 抗丢包：$fecLabel$nackTag")
                if (s.peerBatteryPct in 0..100) append(" | 显示端电量：${s.peerBatteryPct}%")
            }
        }
        val textLogs = st.logs.joinToString("\n")
        if (statusView.text.toString() != textLogs) {
            statusView.text = textLogs
            scrollView.post { scrollView.fullScroll(ScrollView.FOCUS_DOWN) }
        }
    }

    private fun p2pPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.NEARBY_WIFI_DEVICES)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    private fun hasP2pPermissions(): Boolean =
        p2pPermissions().all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun hasNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun makeButton(label: String, hexBg: String): Button {
        val px12 = (12 * resources.displayMetrics.density).toInt()
        return Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(Color.parseColor("#F1F5F9"))
            background = roundRect(hexBg, (10 * resources.displayMetrics.density).toInt(), "#263449")
            setPadding(px12, px(10), px12, px(10))
        }
    }

    private fun px(v: Int): Int = (v * resources.displayMetrics.density).toInt()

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

    private fun setHostPocketShield(on: Boolean) {
        hostPocketOn = on
        handler.removeCallbacks(unlockHostPocketTask)
        handler.removeCallbacks(fadeHostHintTask)
        hostPocketOverlay.visibility = if (on) View.VISIBLE else View.GONE
        if (on) {
            hostPocketHint.visibility = View.VISIBLE
            handler.postDelayed(fadeHostHintTask, POCKET_HINT_FADE_MS)
            if (Build.VERSION.SDK_INT < 34) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        window.attributes = window.attributes.apply {
            screenBrightness = if (on) 0.01f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let { ctl ->
                if (on) {
                    ctl.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    ctl.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                } else {
                    ctl.show(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                }
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = if (on) {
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

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (hostPocketOn) {
            if (event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                StreamOutService.recenterLive()
                buzzOnce()
            }
            if (event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || event.keyCode == KeyEvent.KEYCODE_BACK) {
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (hostPocketOn) return
        super.onBackPressed()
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

    companion object {
        private const val REQ_P2P = 101
        private const val REQ_AUDIO = 102
        private const val REQ_PROJECTION = 103
        private const val REQ_NOTIFY = 104
        private const val POCKET_UNLOCK_HOLD_MS = 1_500L
        private const val POCKET_HINT_FADE_MS = 2_500L
    }
}
