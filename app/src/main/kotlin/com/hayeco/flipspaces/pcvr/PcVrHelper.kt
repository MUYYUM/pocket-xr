package com.hayeco.flipspaces.pcvr

import android.content.Context
import android.os.Build
import com.hayeco.flipspaces.Log
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

/**
 * The phone's side of the Pocket XR PC helper (pc-helper/PocketXrPcHelper.ps1): find it on the local network, be
 * allowed once on the PC, and ask it to start SteamVR. Blocking calls: run off the main and GL threads.
 */
class PcVrHelper(context: Context) {
    /** What the loading scene says while the helper works. */
    enum class Stage { LOOKING, NO_HELPER, ASK_ON_PC, REFUSED, NO_STEAM, NO_ALVR, STARTING_STEAMVR, STEAMVR_READY }

    class Pc(val address: InetAddress, val port: Int, val name: String)

    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("pcvr_helper", Context.MODE_PRIVATE)

    /** The helper's answer to a broadcast, or the PC it was found at last time; null if none answers. */
    fun find(): Pc? {
        val last = prefs.getString("address", null)
        DatagramSocket().use { socket ->
            socket.broadcast = true
            socket.soTimeout = FIND_WAIT_MS
            val ask = "POCKETXR-FIND 1".toByteArray()
            val targets = listOfNotNull(last?.let { runCatching { InetAddress.getByName(it) }.getOrNull() }, InetAddress.getByName("255.255.255.255"))
            repeat(FIND_TRIES) {
                for (t in targets) runCatching { socket.send(DatagramPacket(ask, ask.size, t, PORT)) }
                val buf = ByteArray(256)
                val packet = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(packet)
                    val parts = String(packet.data, 0, packet.length).trim().split(" ", limit = 4)
                    if (parts.size >= 4 && parts[0] == "POCKETXR-HERE") {
                        prefs.edit().putString("address", packet.address.hostAddress).apply()
                        return Pc(packet.address, parts[2].toIntOrNull() ?: PORT, hereName(parts[3]))
                    }
                } catch (_: SocketTimeoutException) {
                }
            }
        }
        return null
    }

    /**
     * The helper on the computer at [host] only, asked there directly: a PC screen pairs with one computer, and the first
     * helper to answer a broadcast may be another's (Mike's phone, 19 Nov 2026: pairing with his Mac found his Windows
     * PC's helper, so nobody typed the PIN). Null if that computer's helper does not answer.
     */
    fun findAt(host: InetAddress): Pc? {
        DatagramSocket().use { socket ->
            socket.soTimeout = FIND_WAIT_MS
            val ask = "POCKETXR-FIND 1".toByteArray()
            repeat(FIND_TRIES) {
                runCatching { socket.send(DatagramPacket(ask, ask.size, host, PORT)) }
                val buf = ByteArray(256)
                val packet = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(packet)
                    val parts = String(packet.data, 0, packet.length).trim().split(" ", limit = 4)
                    if (packet.address == host && parts.size >= 4 && parts[0] == "POCKETXR-HERE") {
                        return Pc(packet.address, parts[2].toIntOrNull() ?: PORT, hereName(parts[3]))
                    }
                } catch (_: SocketTimeoutException) {
                }
            }
        }
        return null
    }

    private fun tokenFor(pc: Pc): String? = prefs.getString("token:${pc.name}", null)

    /** One request, one answer. */
    private fun ask(pc: Pc, request: JSONObject, waitMs: Int): JSONObject? = runCatching {
        Socket().use { s ->
            s.connect(InetSocketAddress(pc.address, pc.port), CONNECT_MS)
            s.soTimeout = waitMs
            s.getOutputStream().write((request.toString() + "\n").toByteArray())
            val line = BufferedReader(InputStreamReader(s.getInputStream())).readLine() ?: return@use null
            JSONObject(line)
        }
    }.onFailure { Log.w(TAG, "PC helper on ${pc.name}: ${it.message}") }.getOrNull()

    /**
     * A request that needs this phone's token. Helper protocol v2 (Dec 2026): the token never crosses the network. The
     * phone says hello, the helper answers with a fresh nonce, and the request goes with an HMAC of it keyed by the
     * token ([sign]), so someone listening on the network, or a device answering in the PC's name, gets nothing it can use
     * again. A helper too old for v2 gets the old request with the token, unless this PC's helper has answered v2
     * before: then an answer without v2 is someone else's, and nothing is sent (null, as for no answer).
     */
    private fun authed(pc: Pc, token: String, request: JSONObject, waitMs: Int): JSONObject? {
        val v2Key = "v2:${pc.name}"
        var spokeV2 = false
        val answer = runCatching {
            Socket().use { s ->
                s.connect(InetSocketAddress(pc.address, pc.port), CONNECT_MS)
                s.soTimeout = CONNECT_MS * 2
                val out = s.getOutputStream()
                val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                out.write((JSONObject().put("op", "hello").put("v", 2).toString() + "\n").toByteArray())
                val hello = reader.readLine()?.let { runCatching { JSONObject(it) }.getOrNull() }
                val nonce = hello?.optString("nonce").orEmpty()
                if (hello?.optInt("v") != 2 || nonce.length < 16) return@use null
                spokeV2 = true
                s.soTimeout = waitMs
                out.write((envelope(token, nonce, request.toString()).toString() + "\n").toByteArray())
                reader.readLine()?.let { JSONObject(it) }
            }
        }.onFailure { Log.w(TAG, "PC helper on ${pc.name}: ${it.message}") }.getOrNull()
        if (spokeV2) {
            if (!prefs.getBoolean(v2Key, false)) prefs.edit().putBoolean(v2Key, true).apply()
            return answer
        }
        if (prefs.getBoolean(v2Key, false)) {
            Log.w(TAG, "PC helper on ${pc.name} answered without v2, though it spoke v2 before: nothing sent")
            return null
        }
        return ask(pc, JSONObject(request.toString()).put("token", token), waitMs)
    }

    /** The PC's user is asked once whether this phone may start SteamVR. True if allowed. */
    fun pair(pc: Pc): Boolean {
        val answer = ask(pc, JSONObject().put("op", "pair").put("phone", phoneName()), PAIR_WAIT_MS) ?: return false
        val token = answer.optString("token")
        if (!answer.optBoolean("ok") || token.isEmpty()) return false
        prefs.edit().putString("token:${pc.name}", token).apply()
        return true
    }

    /**
     * "off", "starting" or "ready"; "no_steam" or "no_alvr" when the PC is missing one; "unpaired" if the PC forgot this
     * phone; null if the helper doesn't answer. Starting also has the helper trust this phone in ALVR and set it up.
     */
    /**
     * PC screens: what the helper says of its computer: its system ("linux", "mac", or "" for Windows and older helpers)
     * and whether it makes a virtual screen per PC screen (the Mac helper's own, beside Sunshine); null if it does not
     * answer.
     */
    fun hostInfo(pc: Pc): Pair<String, Boolean>? {
        val token = tokenFor(pc) ?: return null
        val answer = authed(pc, token, JSONObject().put("op", "status"), CONNECT_MS * 2) ?: return null
        return answer.optString("os", "") to answer.optBoolean("virtual", false)
    }

    /**
     * PC screens on a Mac: the helper brings the virtual screen of the Sunshine on [port] out of mirroring at this size,
     * just before the stream launches (Sunshine cannot capture a mirrored screen, and checks its screen before its own
     * prep command runs). True once the screen is ready (about 1 to 1.5 s).
     */
    fun screenPrepare(pc: Pc, port: Int, width: Int, height: Int, fps: Int): Boolean {
        val token = tokenFor(pc) ?: return false
        val answer = authed(pc, token, JSONObject().put("op", "screen-prepare").put("port", port)
            .put("width", width).put("height", height).put("fps", fps), PREPARE_WAIT_MS) ?: return false
        return answer.optBoolean("ok")
    }

    fun status(pc: Pc, start: Boolean): String? {
        val token = tokenFor(pc) ?: return "unpaired"
        val request = JSONObject().put("op", if (start) "start" else "status").put("alvr", alvrName)
        val answer = authed(pc, token, request, START_WAIT_MS) ?: return null
        if (!answer.optBoolean("ok")) {
            if (answer.optString("why") == "not paired") prefs.edit().remove("token:${pc.name}").apply()
            return "unpaired"
        }
        if (!answer.optBoolean("steam", true)) return "no_steam"
        if (!answer.optBoolean("alvr", true)) return "no_alvr"
        return answer.optString("steamvr")
    }

    /** The streamer is asked for a fresh full frame, when the picture has stopped (the freeze guard). */
    fun freshFrame(pc: Pc) {
        val token = tokenFor(pc) ?: return
        authed(pc, token, JSONObject().put("op", "idr"), CONNECT_MS)
    }

    /** This phone has been allowed on [pc] before. */
    fun knows(pc: Pc): Boolean = tokenFor(pc) != null

    /**
     * PC screens: the helper types [pin] into the Apollo on HTTP port [port] for the user, and gives this phone the
     * permissions a PC screen needs. Null when it worked, else why not.
     */
    fun apolloPin(pc: Pc, pin: String, port: Int): String? {
        val token = tokenFor(pc) ?: return "not paired"
        val answer = authed(pc, token, JSONObject().put("op", "apollo-pin").put("pin", pin).put("name", phoneName()).put("port", port), APOLLO_WAIT_MS)
            ?: return "no answer"
        if (answer.optString("why") == "not paired") prefs.edit().remove("token:${pc.name}").apply()
        return if (answer.optBoolean("ok")) null else answer.optString("why", "refused")
    }

    /** PC screens: the helper asks the PC's user, then runs the PC screens setup there. True when it started. */
    fun screensSetup(pc: Pc): Boolean {
        val token = tokenFor(pc) ?: return false
        return authed(pc, token, JSONObject().put("op", "screens-setup").put("phone", phoneName()), SETUP_WAIT_MS)?.optBoolean("ok") == true
    }

    /** The PC found by the last [startSteamVr], for later requests. */
    @Volatile var lastPc: Pc? = null
        private set

    /** The phone's name in ALVR, sent so the helper can trust it. */
    var alvrName: String = ""

    /**
     * The whole start: find the PC, be allowed if needed, start SteamVR and wait until it is ready, telling [stage]
     * each step. Stops early when [stop] says so (the stream started by itself, or PC VR closed).
     */
    fun startSteamVr(stage: (Stage, String?) -> Unit, stop: () -> Boolean) {
        stage(Stage.LOOKING, null)
        val pc = find()
        if (pc == null) {
            Log.i(TAG, "PC helper: none answered on the local network")
            stage(Stage.NO_HELPER, null)
            return
        }
        Log.i(TAG, "PC helper: found on ${pc.name} (${pc.address.hostAddress})")
        lastPc = pc
        var state = status(pc, start = true)
        if (state == "unpaired") {
            stage(Stage.ASK_ON_PC, pc.name)
            if (!pair(pc)) {
                Log.i(TAG, "PC helper: not allowed on ${pc.name}")
                stage(Stage.REFUSED, pc.name)
                return
            }
            state = status(pc, start = true)
        }
        val deadline = System.currentTimeMillis() + READY_WAIT_MS
        while (!stop() && System.currentTimeMillis() < deadline) {
            when (state) {
                "ready" -> {
                    Log.i(TAG, "PC helper: SteamVR ready on ${pc.name}")
                    stage(Stage.STEAMVR_READY, pc.name)
                    return
                }
                null -> return
                "no_steam" -> {
                    stage(Stage.NO_STEAM, pc.name)
                    return
                }
                "no_alvr" -> {
                    stage(Stage.NO_ALVR, pc.name)
                    return
                }
                else -> stage(Stage.STARTING_STEAMVR, pc.name)
            }
            Thread.sleep(POLL_MS)
            state = status(pc, start = state == "off")
        }
    }

    /** The name the phone's owner gave it ("Mike's Z Flip7"), as the PC's question shows it. */
    private fun phoneName(): String =
        runCatching { android.provider.Settings.Global.getString(app.contentResolver, "device_name") }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: Build.MODEL

    companion object {
        /** The Linux helper ends its answer with its Sunshine ports ("steamdeck 47989,48989,49989"), only when they look like ports. */
        private val HERE_PORTS = Regex("""\s+(\d{4,5}(?:,\d{4,5})*)$""")

        /** The computer's name from the rest of a "POCKETXR-HERE 1 <port> <rest>" answer: a name may have spaces. */
        fun hereName(rest: String): String = rest.replace(HERE_PORTS, "").trim()

        /** The Sunshine ports at the end of that rest, or none. */
        fun herePorts(rest: String): List<Int> =
            HERE_PORTS.find(rest)?.groupValues?.get(1)?.split(",")?.mapNotNull { it.toIntOrNull() }.orEmpty()

        /** Helper protocol v2: which phone (a hash of its token, which says nothing of the token itself). */
        fun tokenId(token: String): String = hex(java.security.MessageDigest.getInstance("SHA-256").digest(token.toByteArray()))

        /** Helper protocol v2: HMAC-SHA256 keyed by the token, over the helper's nonce, a newline and the request. */
        fun sign(token: String, nonce: String, body: String): String = hex(hmacSha256(token.toByteArray(), "$nonce\n$body".toByteArray()))

        /**
         * HMAC-SHA256 (RFC 2104) on MessageDigest alone: javax.crypto.Mac could not start under the unit tests' JDK on
         * Mike's PC (Oracle's provider check), and MessageDigest works everywhere. The shared test vector checks it.
         */
        private fun hmacSha256(key: ByteArray, message: ByteArray): ByteArray {
            val block = 64
            val k = (if (key.size > block) java.security.MessageDigest.getInstance("SHA-256").digest(key) else key).copyOf(block)
            val inner = java.security.MessageDigest.getInstance("SHA-256").run {
                update(ByteArray(block) { (k[it].toInt() xor 0x36).toByte() })
                digest(message)
            }
            return java.security.MessageDigest.getInstance("SHA-256").run {
                update(ByteArray(block) { (k[it].toInt() xor 0x5c).toByte() })
                digest(inner)
            }
        }

        /** The v2 request line: {"v":2,"id","body","auth"}, the request itself as a string so both ends sign the same bytes. */
        fun envelope(token: String, nonce: String, body: String): JSONObject =
            JSONObject().put("v", 2).put("id", tokenId(token)).put("body", body).put("auth", sign(token, nonce, body))

        private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

        private const val TAG = "PocketXrAlvr"
        const val PORT = 47610
        private const val FIND_WAIT_MS = 700
        private const val FIND_TRIES = 3
        private const val CONNECT_MS = 2_000
        /** The PC's user has a minute to answer, as the helper waits. */
        private const val PAIR_WAIT_MS = 65_000
        /** Starting may first set ALVR up over its API. */
        private const val START_WAIT_MS = 8_000
        private const val POLL_MS = 1_000L
        private const val READY_WAIT_MS = 120_000L
        /** Apollo takes the PIN and the permissions in a few seconds; the helper tries for up to 20. */
        // Up to 40 s on a Mac or Linux PC: its helper waits for the pairing to show in Sunshine before typing the PIN.
        private const val APOLLO_WAIT_MS = 50_000
        private const val PREPARE_WAIT_MS = 10_000
        /** The PC's user has two minutes to say yes to the setup. */
        private const val SETUP_WAIT_MS = 125_000

        /** Where the PC helper is downloaded (its releases, tagged pc-helper-v*). */
        const val DOWNLOAD_URL = "https://github.com/pocket-xr/pocket-xr/releases?q=pc-helper"
    }
}
