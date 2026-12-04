package com.hayeco.flipspaces.streamin

import android.app.Activity
import android.os.Bundle
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import com.hayeco.flipspaces.R

/**
 * 1.6.52: Edge S Pro（显示端）的串流显示入口。在眼镜 display 上全屏显示解码帧；
 * 本活动应被启动到眼镜 display（像 SpaceActivity 一样），SurfaceView 的输出就是解码目标。
 */
class InDisplayActivity : Activity(), StreamIn.Listener {
    private lateinit var status: TextView
    private var session: StreamIn? = null
    private var surface: SurfaceView? = null

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        val root = FrameLayout(this)
        val sv = SurfaceView(this)
        surface = sv
        root.addView(sv, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        status = TextView(this).apply { text = "等待一加 11 连接…" }
        root.addView(status, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(root)
        sv.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                session = StreamIn(PAIR_CODE, holder.surface).also { it.listener = this@InDisplayActivity }
                session!!.start()
            }
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {}
            override fun surfaceDestroyed(holder: SurfaceHolder) {
                session?.close()
                session = null
            }
        })
    }

    override fun onDestroy() {
        session?.close()
        session = null
        super.onDestroy()
    }

    override fun onText(text: String) {
        runOnUiThread { status.text = text }
    }

    override fun onError(text: String) {
        runOnUiThread { status.text = "失败：$text" }
    }

    companion object {
        private const val PAIR_CODE = "PXRLINK"
    }
}
