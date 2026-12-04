package com.hayeco.flipspaces.streamin

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.hayeco.flipspaces.core.DisplaySelector
import com.hayeco.flipspaces.platform.AppLauncher
import com.hayeco.flipspaces.platform.DisplayMonitor
import com.hayeco.flipspaces.spatial.HeadTracker
import com.hayeco.flipspaces.streamlink.P2pLink
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * 1.6.52 / 1.6.65: Edge S Pro（显示端）的串流显示入口。
 * - 自动 acquire/release [HeadTracker]，将 VITURE Pro Gen1 (35CA:101D) 的 IMU 经无线回传一加 11；
 * - 跑在眼镜外接屏上时全屏黑底无遮挡，收到首帧视频自动隐藏状态浮层；
 * - 跑在手机默认屏时附带 WiFi Direct 5GHz 建组、本机 IP 显示与一键投屏到眼镜按钮。
 */
class InDisplayActivity : Activity(), StreamIn.Listener {
    private lateinit var status: TextView
    private var overlayBar: LinearLayout? = null
    private var session: StreamIn? = null
    private var p2p: P2pLink? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        HeadTracker.acquire(this)

        val onGlasses = display?.displayId?.let { it != Display.DEFAULT_DISPLAY } ?: false
        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }
        val sv = SurfaceView(this)
        root.addView(sv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        status = TextView(this).apply {
            text = "等待一加 11 连接… 本机 IP：${localIpv4()}"
            textSize = 13f
            setTextColor(Color.parseColor("#E8EEF5"))
            setPadding(px(12), px(8), px(12), px(8))
            setBackgroundColor(Color.parseColor("#990F1319"))
        }

        if (onGlasses) {
            val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.TOP or Gravity.START
                setMargins(px(16), px(16), px(16), px(16))
            }
            root.addView(status, lp)
        } else {
            val bar = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#CC141921"))
                    cornerRadius = px(12).toFloat()
                }
                setPadding(px(14), px(14), px(14), px(14))
            }
            bar.addView(status)
            val btnRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, px(10), 0, 0)
            }
            val p2pBtn = makeBtn("WiFi Direct 建组 (5GHz)", "#2E6BE6").apply {
                setOnClickListener { startP2pGroup() }
            }
            val glassesBtn = makeBtn("投屏到眼镜", "#253041").apply {
                setOnClickListener { moveToGlassesDisplay() }
            }
            val closeBtn = makeBtn("关闭", "#9E3B3B").apply {
                setOnClickListener { finish() }
            }
            val lpBtn = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = px(6) }
            val lpClose = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            btnRow.addView(p2pBtn, lpBtn)
            btnRow.addView(glassesBtn, lpBtn)
            btnRow.addView(closeBtn, lpClose)
            bar.addView(btnRow)
            overlayBar = bar

            val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.TOP
                setMargins(px(16), px(20), px(16), px(16))
            }
            root.addView(bar, lp)
        }

        setContentView(root)
        sv.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                session?.close()
                session = StreamIn(PAIR_CODE, holder.surface, preferHevc = true).also { it.listener = this@InDisplayActivity }
                session!!.start()
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {}

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                session?.close()
                session = null
            }
        })
    }

    private fun moveToGlassesDisplay() {
        val displays = DisplayMonitor(this).snapshot()
        val target = displays.filter(DisplaySelector::isEligible).maxByOrNull { it.widthPx.toLong() * it.heightPx }
        if (target == null) {
            status.text = "未检测到已连接的眼镜显示屏（请先插入眼镜）"
            return
        }
        session?.close()
        session = null
        val failure = AppLauncher.openStreamDisplay(this, target.id)
        if (failure == null) {
            finish()
        } else {
            status.text = "投屏到眼镜失败：${failure.message}"
        }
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
                runOnUiThread { status.text = "P2P 建组就绪，主机请填 IP：$host" }
            }

            override fun onState(text: String) {
                runOnUiThread { status.text = "P2P：$text | 本机 IP：${localIpv4()}" }
            }

            override fun onFailed(text: String) {
                runOnUiThread { status.text = "P2P 失败：$text" }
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
            status.text = "需要定位 / 附近设备权限才能开启 WiFi Direct"
        }
    }

    override fun onDestroy() {
        session?.close()
        session = null
        p2p?.close()
        p2p = null
        HeadTracker.release()
        super.onDestroy()
    }

    override fun onText(text: String) {
        runOnUiThread {
            status.visibility = View.VISIBLE
            overlayBar?.visibility = View.VISIBLE
            status.text = "$text | IP: ${localIpv4()}"
        }
    }

    override fun onError(text: String) {
        runOnUiThread {
            status.visibility = View.VISIBLE
            overlayBar?.visibility = View.VISIBLE
            status.text = "失败：$text"
        }
    }

    override fun onVideoActive() {
        runOnUiThread {
            status.visibility = View.GONE
            overlayBar?.visibility = View.GONE
        }
    }

    private fun makeBtn(label: String, hexBg: String): Button {
        val px10 = (10 * resources.displayMetrics.density).toInt()
        return Button(this).apply {
            text = label
            textSize = 12f
            isAllCaps = false
            setTextColor(Color.parseColor("#E8EEF5"))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(hexBg))
                cornerRadius = px10.toFloat()
            }
            setPadding(px10, px10, px10, px10)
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

    companion object {
        private const val PAIR_CODE = "PXRLINK"
        private const val REQ_P2P = 102
    }
}
