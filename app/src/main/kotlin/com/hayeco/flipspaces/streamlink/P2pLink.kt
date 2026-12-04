package com.hayeco.flipspaces.streamlink

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.util.Log

/**
 * 1.6.52: 手机间串流的 WiFi Direct 连接。Edge S Pro（显示端）创建组成为 Group Owner，
 * 一加 11（计算端）发现并连接；两端都通过 [requestAddress] 拿到对端可连的 IP。
 * 手动 IP 直连（调试/开发期，或 P2P 不可用时）由上层直接走 [LinkSession.connect]。
 *
 * 权限（AndroidManifest）：ACCESS_FINE_LOCATION（P2P 发现）、NEARBY_WIFI_DEVICES（13+）。
 */
class P2pLink(private val context: Context) {
    private val manager: WifiP2pManager? = context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private val channel: WifiP2pManager.Channel? = manager?.initialize(context, context.mainLooper, null)
    private val handler = android.os.Handler(context.mainLooper)

    private var groupAddress: String? = null
    private var connectedPeer: WifiP2pDevice? = null
    private var listener: Listener? = null
    private var registered = false

    interface Listener {
        /** P2P 链路可用（已建组或已连接），[host] 为对端（GO）的 IP。 */
        fun onReady(host: String)
        fun onState(text: String)
        fun onFailed(text: String)
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: Intent?) {
            when (intent?.action) {
                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    val info = intent.getParcelableExtra<WifiP2pInfo>(WifiP2pManager.EXTRA_WIFI_P2P_INFO)
                    if (info?.groupFormed == true && info.groupOwnerAddress != null) {
                        groupAddress = info.groupOwnerAddress.hostAddress
                        connectedPeer = intent.getParcelableExtra(WifiP2pManager.EXTRA_WIFI_P2P_DEVICE)
                        listener?.onReady(info.groupOwnerAddress.hostAddress ?: "unknown")
                    }
                }
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val enabled = intent.getIntExtra("wifi_p2p_state", -1) == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                    listener?.onState(if (enabled) "P2P on" else "P2P off")
                }
                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                    // 由 join() 主动轮询 requestPeers，这里只通知
                    listener?.onState("peers changed")
                }
            }
        }
    }

    fun setListener(l: Listener?) {
        listener = l
    }

    /** 显示端（Edge S Pro）：创建组成为 GO，优先协商 5GHz 频段以降低抖动。 */
    fun startGroup() {
        val m = manager ?: return fail("no WifiP2pManager")
        val ch = channel ?: return fail("no channel")
        register()
        val actionListener = object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                listener?.onState("group created; wait for the peer to join")
            }
            override fun onFailure(reason: Int) {
                fail("createGroup($reason)")
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val cfg = runCatching {
                WifiP2pConfig.Builder()
                    .setNetworkName("DIRECT-PX-Stream")
                    .setPassphrase("PXRLINK1")
                    .setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_5GHZ)
                    .build()
            }.getOrNull()
            if (cfg != null) {
                m.createGroup(ch, cfg, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        listener?.onState("5GHz group created; wait for the peer to join")
                    }
                    override fun onFailure(reason: Int) {
                        Log.w(TAG, "5GHz createGroup failed ($reason), falling back to default band")
                        m.createGroup(ch, actionListener)
                    }
                })
                return
            }
        }
        m.createGroup(ch, actionListener)
    }

    /** 计算端（一加 11）：发现并连接到 GO。 */
    fun join() {
        val m = manager ?: return fail("no WifiP2pManager")
        val ch = channel ?: return fail("no channel")
        register()
        m.discoverPeers(ch, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                listener?.onState("discovering peers")
            }
            override fun onFailure(reason: Int) {
                fail("discover($reason)")
            }
        })
        // 轮询 peers 并连接第一个可用的（简化：连第一个；多设备场景后续可加名字过滤）
        peersPoll(m, ch, 0)
    }

    private fun peersPoll(m: WifiP2pManager, ch: WifiP2pManager.Channel, tryNo: Int) {
        m.requestPeers(ch) { peers ->
            val list = peers?.deviceList?.toList() ?: emptyList()
            val found = list.firstOrNull { it.status == WifiP2pDevice.AVAILABLE } ?: list.firstOrNull()
            if (found != null) {
                listener?.onState("connecting to ${found.deviceName}")
                val config = WifiP2pConfig().apply {
                    deviceAddress = found.deviceAddress
                    groupOwnerIntent = 0
                }
                m.connect(ch, config, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        listener?.onState("connect sent; wait for group")
                    }
                    override fun onFailure(reason: Int) {
                        fail("connect($reason)")
                    }
                })
            } else if (tryNo < PEERS_TRIES) {
                handler.postDelayed({ peersPoll(m, ch, tryNo + 1) }, 1500L)
            } else {
                fail("no peer found")
            }
        }
    }

    private fun fail(text: String) {
        listener?.onState(text)
        listener?.onFailed(text)
    }

    fun close() {
        handler.removeCallbacksAndMessages(null)
        if (registered) {
            runCatching { context.unregisterReceiver(receiver) }
            registered = false
        }
        runCatching { manager?.removeGroup(channel, null) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            runCatching { channel?.close() }
        }
    }

    private fun register() {
        if (registered) return
        val f = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED)
            } else {
                context.registerReceiver(receiver, f)
            }
        }.onSuccess {
            registered = true
        }.onFailure {
            Log.w(TAG, "registerReceiver failed: ${it.message}")
        }
    }

    companion object {
        private const val TAG = "StreamP2p"
        private const val PEERS_TRIES = 10
    }
}
