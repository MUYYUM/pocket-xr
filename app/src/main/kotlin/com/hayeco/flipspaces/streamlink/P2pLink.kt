package com.hayeco.flipspaces.streamlink

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.util.Log

/**
 * 1.6.52 / 1.6.66: 手机间串流的 WiFi Direct 连接。
 * - Edge S Pro（显示端）调用 [startGroup] 创建 5GHz 组 [GROUP_SSID] / [GROUP_PASS] 成为 Group Owner；
 * - 一加 11（计算端）调用 [join] 优先使用固定 SSID + 密码无弹窗直连（Android 10+），失败再回退扫描过滤匹配；
 * - 建组后补调 `requestConnectionInfo`，防止厂商 ROM 广播延迟导致迟迟拿不到 GO IP。
 */
class P2pLink(private val context: Context) {
    private val appContext = context.applicationContext
    private val manager: WifiP2pManager? = appContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private val channel: WifiP2pManager.Channel? = manager?.initialize(appContext, appContext.mainLooper, null)
    private val handler = android.os.Handler(appContext.mainLooper)

    @Volatile private var closed = false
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
            if (closed) return
            when (intent?.action) {
                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    val info = intent.getParcelableExtra<WifiP2pInfo>(WifiP2pManager.EXTRA_WIFI_P2P_INFO)
                    if (info?.groupFormed == true && info.groupOwnerAddress != null) {
                        val host = info.groupOwnerAddress.hostAddress ?: return
                        if (groupAddress != host) {
                            groupAddress = host
                            connectedPeer = intent.getParcelableExtra(WifiP2pManager.EXTRA_WIFI_P2P_DEVICE)
                            listener?.onReady(host)
                        }
                    }
                }
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val enabled = intent.getIntExtra("wifi_p2p_state", -1) == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                    listener?.onState(if (enabled) "P2P on" else "P2P off")
                }
                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                    listener?.onState("peers changed")
                }
            }
        }
    }

    fun setListener(l: Listener?) {
        listener = l
    }

    /** 显示端（Edge S Pro）：创建 5GHz 组成为 GO。 */
    fun startGroup() {
        if (closed) return
        val m = manager ?: return fail("no WifiP2pManager")
        val ch = channel ?: return fail("no channel")
        register()
        groupAddress = null
        val actionListener = object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                if (closed) return
                listener?.onState("group created; checking GO IP...")
                pollGroupAddress(m, ch, 0)
            }
            override fun onFailure(reason: Int) {
                if (!closed) fail("createGroup($reason)")
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val cfg = runCatching {
                WifiP2pConfig.Builder()
                    .setNetworkName(GROUP_SSID)
                    .setPassphrase(GROUP_PASS)
                    .setGroupOperatingBand(WifiP2pConfig.GROUP_OWNER_BAND_5GHZ)
                    .build()
            }.getOrNull()
            if (cfg != null) {
                m.createGroup(ch, cfg, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        if (closed) return
                        listener?.onState("5GHz group created ($GROUP_SSID); checking GO IP...")
                        pollGroupAddress(m, ch, 0)
                    }
                    override fun onFailure(reason: Int) {
                        if (closed) return
                        Log.w(TAG, "5GHz createGroup failed ($reason), falling back to default band")
                        m.createGroup(ch, actionListener)
                    }
                })
                return
            }
        }
        m.createGroup(ch, actionListener)
    }

    private fun pollGroupAddress(m: WifiP2pManager, ch: WifiP2pManager.Channel, tryNo: Int) {
        if (closed || groupAddress != null) return
        handler.postDelayed({
            if (closed || groupAddress != null) return@postDelayed
            runCatching {
                m.requestConnectionInfo(ch) { info ->
                    if (closed) return@requestConnectionInfo
                    val host = info?.takeIf { it.groupFormed }?.groupOwnerAddress?.hostAddress
                    if (!host.isNullOrBlank()) {
                        if (groupAddress != host) {
                            groupAddress = host
                            listener?.onReady(host)
                        }
                    } else if (tryNo < 8) {
                        pollGroupAddress(m, ch, tryNo + 1)
                    }
                }
            }
        }, 600L)
    }

    /** 计算端（一加 11）：优先无弹窗 5GHz 直连固定 SSID，失败再回退扫描匹配。 */
    fun join() {
        if (closed) return
        val m = manager ?: return fail("no WifiP2pManager")
        val ch = channel ?: return fail("no channel")
        register()
        groupAddress = null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            connectDirectBySsid(m, ch, band = WifiP2pConfig.GROUP_OWNER_BAND_5GHZ)
            return
        }
        startDiscoveryFallback(m, ch)
    }

    private fun connectDirectBySsid(m: WifiP2pManager, ch: WifiP2pManager.Channel, band: Int?) {
        if (closed) return
        val cfg = runCatching {
            val builder = WifiP2pConfig.Builder()
                .setNetworkName(GROUP_SSID)
                .setPassphrase(GROUP_PASS)
            if (band != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                builder.setGroupOperatingBand(band)
            }
            builder.build()
        }.getOrNull()
        if (cfg == null) {
            startDiscoveryFallback(m, ch)
            return
        }
        val tagBand = if (band == WifiP2pConfig.GROUP_OWNER_BAND_5GHZ) "5GHz" else "auto-band"
        listener?.onState("direct joining $GROUP_SSID ($tagBand)...")
        m.connect(ch, cfg, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                if (closed) return
                listener?.onState("direct connect sent ($tagBand); waiting for group")
                pollGroupAddress(m, ch, 0)
            }

            override fun onFailure(reason: Int) {
                if (closed) return
                if (band != null) {
                    Log.w(TAG, "direct 5GHz join failed ($reason), retrying auto band")
                    connectDirectBySsid(m, ch, band = null)
                } else {
                    Log.w(TAG, "direct join failed ($reason), falling back to peer discovery")
                    startDiscoveryFallback(m, ch)
                }
            }
        })
    }

    private fun startDiscoveryFallback(m: WifiP2pManager, ch: WifiP2pManager.Channel) {
        if (closed) return
        m.discoverPeers(ch, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                if (!closed) listener?.onState("discovering peers...")
            }
            override fun onFailure(reason: Int) {
                if (!closed) fail("discover($reason)")
            }
        })
        peersPoll(m, ch, 0)
    }

    private fun peersPoll(m: WifiP2pManager, ch: WifiP2pManager.Channel, tryNo: Int) {
        if (closed || groupAddress != null) return
        m.requestPeers(ch) { peers ->
            if (closed || groupAddress != null) return@requestPeers
            val list = peers?.deviceList?.toList() ?: emptyList()
            val found = pickBestPeer(list)
            if (found != null) {
                listener?.onState("connecting to ${found.deviceName}")
                val config = WifiP2pConfig().apply {
                    deviceAddress = found.deviceAddress
                    groupOwnerIntent = 0
                }
                m.connect(ch, config, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        if (!closed) {
                            listener?.onState("connect sent; wait for group")
                            pollGroupAddress(m, ch, 0)
                        }
                    }
                    override fun onFailure(reason: Int) {
                        if (!closed) fail("connect($reason)")
                    }
                })
            } else if (tryNo < PEERS_TRIES) {
                handler.postDelayed({ peersPoll(m, ch, tryNo + 1) }, 1500L)
            } else {
                fail("no peer found")
            }
        }
    }

    private fun pickBestPeer(list: List<WifiP2pDevice>): WifiP2pDevice? {
        if (list.isEmpty()) return null
        val keywords = listOf("PX", "Pocket", "GOOVIS", "D4", "RK3588", "Edge", "moto")
        val namedAvailable = list.firstOrNull { dev ->
            dev.status == WifiP2pDevice.AVAILABLE &&
                keywords.any { kw -> dev.deviceName?.contains(kw, ignoreCase = true) == true }
        }
        return namedAvailable
            ?: list.firstOrNull { dev -> keywords.any { kw -> dev.deviceName?.contains(kw, ignoreCase = true) == true } }
            ?: list.firstOrNull { it.status == WifiP2pDevice.AVAILABLE }
            ?: list.firstOrNull()
    }

    private fun fail(text: String) {
        if (closed) return
        listener?.onState(text)
        listener?.onFailed(text)
    }

    fun close() {
        closed = true
        listener = null
        handler.removeCallbacksAndMessages(null)
        if (registered) {
            runCatching { appContext.unregisterReceiver(receiver) }
            registered = false
        }
        runCatching { manager?.removeGroup(channel, null) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            runCatching { channel?.close() }
        }
    }

    private fun register() {
        if (registered || closed) return
        val f = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED)
            } else {
                appContext.registerReceiver(receiver, f)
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
        const val GROUP_SSID = "DIRECT-PX-Stream"
        const val GROUP_PASS = "PXRLINK1"
    }
}
