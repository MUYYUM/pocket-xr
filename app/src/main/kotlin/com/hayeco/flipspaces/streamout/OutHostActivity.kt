package com.hayeco.flipspaces.streamout

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.hayeco.flipspaces.R

/**
 * 1.6.52: 一加 11（计算端）的串流主机入口。输入 Edge S Pro 的 IP（WiFi Direct 建链后为 GO 地址，
 * 也可手动输入），启动虚拟眼镜 Space 并把画面编码发给显示端。
 */
class OutHostActivity : Activity(), StreamOut.Listener {
    private lateinit var status: TextView
    private var out: StreamOut? = null

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val title = TextView(this).apply { text = "串流主机（一加 11）：把本机空间画面发给 Edge S Pro" }
        val host = EditText(this).apply { hint = "Edge S Pro 的 IP（WiFi Direct 建组后自动）" }
        val button = Button(this).apply { text = "开始串流" }
        status = TextView(this).apply { text = "未连接" }
        root.addView(title)
        root.addView(host)
        root.addView(button)
        root.addView(status)
        setContentView(root)
        button.setOnClickListener {
            val h = host.text.toString().trim()
            if (h.isEmpty()) {
                status.text = "请输入 IP"
                return@setOnClickListener
            }
            startStream(h)
        }
        // 调试：adb 启动自动开流（am start -e host 192.168.x.x）
        intent.getStringExtra("host")?.let { h ->
            host.setText(h)
            status.text = "auto start with $h"
            startStream(h)
        }
    }

    private fun startStream(h: String) {
        out?.close()
        out = StreamOut(this, h, PAIR_CODE).also { it.listener = this }
        out!!.start()
    }

    override fun onDestroy() {
        out?.close()
        out = null
        super.onDestroy()
    }

    override fun onText(text: String) {
        runOnUiThread { status.append("\n$text") }
    }

    override fun onError(text: String) {
        runOnUiThread { status.append("\n失败：$text") }
    }

    companion object {
        private const val PAIR_CODE = "PXRLINK"
    }
}
