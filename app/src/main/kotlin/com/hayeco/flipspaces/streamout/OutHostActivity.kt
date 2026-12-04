package com.hayeco.flipspaces.streamout

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import com.hayeco.flipspaces.streamlink.P2pLink
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * 1.6.52 / 1.6.65: 一加 11（计算端）的串流主机入口。
 * 支持自动记忆上次 IP 与 HEVC 首选、停止串流、WiFi Direct 自动搜寻显示端建链，以及状态日志滚动显示。
 */
class OutHostActivity : Activity(), StreamOut.Listener {
    private lateinit var hostInput: EditText
    private lateinit var hevcSwitch: Switch
    private lateinit var startBtn: Button
    private lateinit var stopBtn: Button
    private lateinit var p2pBtn: Button
    private lateinit var statusView: TextView
    private lateinit var scrollView: ScrollView

    private var out: StreamOut? = null
    private var p2p: P2pLink? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val savedHost = prefs.getString(KEY_HOST, "") ?: ""
        val savedHevc = prefs.getBoolean(KEY_HEVC, true)

        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F1319"))
            setPadding(px(20), px(24), px(20), px(20))
        }

        val title = TextView(this).apply {
            text = "无线串流主机（计算端）"
            textSize = 20f
            setTextColor(Color.parseColor("#E8EEF5"))
        }
        val sub = TextView(this).apply {
            text = "运行完整空间与 AI 3D，无线发送给显示端或电脑调试器。本机 IP：${localIpv4()}"
            textSize = 13f
            setTextColor(Color.parseColor("#98A4B3"))
            setPadding(0, px(6), 0, px(16))
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundRect("#181E27", px(14))
            setPadding(px(16), px(16), px(16), px(16))
        }

        val ipLabel = TextView(this).apply {
            text = "显示端 IP（Edge S Pro / 电脑）"
            textSize = 13f
            setTextColor(Color.parseColor("#98A4B3"))
        }
        hostInput = EditText(this).apply {
            hint = "例如 192.168.49.1"
            setText(savedHost)
            setTextColor(Color.parseColor("#E8EEF5"))
            setHintTextColor(Color.parseColor("#5E6B7B"))
            background = roundRect("#10141B", px(10))
            setPadding(px(14), px(12), px(14), px(12))
            isSingleLine = true
        }
        val ipWrapParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = px(6)
            bottomMargin = px(12)
        }

        hevcSwitch = Switch(this).apply {
            text = "优先 HEVC (H.265) 编码"
            isChecked = savedHevc
            setTextColor(Color.parseColor("#E8EEF5"))
            setPadding(0, px(4), 0, px(14))
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        startBtn = makeButton("开始串流", "#2E6BE6").apply {
            setOnClickListener {
                val h = hostInput.text.toString().trim()
                if (h.isEmpty()) {
                    appendLog("请输入显示端 IP，或先点下方 WiFi Direct 自动连接")
                    return@setOnClickListener
                }
                prefs.edit().putString(KEY_HOST, h).putBoolean(KEY_HEVC, hevcSwitch.isChecked).apply()
                startStream(h, hevcSwitch.isChecked)
            }
        }
        stopBtn = makeButton("停止", "#9E3B3B").apply {
            isEnabled = false
            setOnClickListener { stopStream() }
        }
        val btnHalf = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            rightMargin = px(8)
        }
        val btnHalfEnd = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        btnRow.addView(startBtn, btnHalf)
        btnRow.addView(stopBtn, btnHalfEnd)

        p2pBtn = makeButton("WiFi Direct 自动连接 (5GHz)", "#253041").apply {
            setOnClickListener { startP2pJoin() }
        }
        val p2pParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = px(10)
        }

        card.addView(ipLabel)
        card.addView(hostInput, ipWrapParams)
        card.addView(hevcSwitch)
        card.addView(btnRow)
        card.addView(p2pBtn, p2pParams)

        statusView = TextView(this).apply {
            text = "状态：未连接"
            textSize = 13f
            setTextColor(Color.parseColor("#B6C2D1"))
            setPadding(px(14), px(14), px(14), px(14))
        }
        scrollView = ScrollView(this).apply {
            background = roundRect("#141921", px(12))
            addView(statusView)
        }
        val logParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
            topMargin = px(14)
        }

        root.addView(title)
        root.addView(sub)
        root.addView(card)
        root.addView(scrollView, logParams)
        setContentView(root)

        // 调试：adb 启动自动开流（am start -e host 192.168.x.x）
        intent.getStringExtra("host")?.let { h ->
            hostInput.setText(h)
            appendLog("auto start with $h")
            startStream(h, hevcSwitch.isChecked)
        }
    }

    private fun startStream(host: String, preferHevc: Boolean) {
        out?.close()
        out = StreamOut(this, host, PAIR_CODE, preferHevc = preferHevc).also { it.listener = this }
        out!!.start()
        startBtn.isEnabled = false
        stopBtn.isEnabled = true
        appendLog("connecting $host (${if (preferHevc) "HEVC" else "AVC"})...")
    }

    private fun stopStream() {
        out?.close()
        out = null
        startBtn.isEnabled = true
        stopBtn.isEnabled = false
        appendLog("stream stopped")
    }

    private fun startP2pJoin() {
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
                    hostInput.setText(host)
                    getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putString(KEY_HOST, host).apply()
                    appendLog("P2P ready: GO=$host")
                    if (out == null) startStream(host, hevcSwitch.isChecked)
                }
            }

            override fun onState(text: String) {
                runOnUiThread { appendLog("P2P: $text") }
            }

            override fun onFailed(text: String) {
                runOnUiThread { appendLog("P2P failed: $text") }
            }
        })
        link.join()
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
            startP2pJoin()
        } else if (requestCode == REQ_P2P) {
            appendLog("需要定位 / 附近设备权限才能使用 WiFi Direct")
        }
    }

    override fun onDestroy() {
        out?.close()
        out = null
        p2p?.close()
        p2p = null
        super.onDestroy()
    }

    override fun onText(text: String) {
        runOnUiThread { appendLog(text) }
    }

    override fun onError(text: String) {
        runOnUiThread {
            appendLog("失败：$text")
            startBtn.isEnabled = true
            stopBtn.isEnabled = false
        }
    }

    private fun appendLog(line: String) {
        statusView.append("\n$line")
        scrollView.post { scrollView.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    private fun makeButton(label: String, hexBg: String): Button {
        val px12 = (12 * resources.displayMetrics.density).toInt()
        return Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(Color.parseColor("#E8EEF5"))
            background = roundRect(hexBg, (10 * resources.displayMetrics.density).toInt())
            setPadding(px12, px12, px12, px12)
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

    companion object {
        private const val PAIR_CODE = "PXRLINK"
        private const val PREFS_NAME = "stream_prefs"
        private const val KEY_HOST = "last_host"
        private const val KEY_HEVC = "prefer_hevc"
        private const val REQ_P2P = 101
    }
}
