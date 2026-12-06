package com.hayeco.flipspaces.streamlink

import android.util.Log
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * 1.6.52: 手机间串流的连接层。TCP 控制面（JSON 行）负责配对、参数协商和一次时钟同步；
 * UDP 流面（[Wire.PORT_STREAM]）随后由会话层建立。服务端 = Edge S Pro（显示端），客户端 = 一加 11（计算端）。
 *
 * 握手时序：
 *   client → {"v":1,"name":"...","code":"PXRLINK"}            配对
 *   server → {"ok":true,"name":"...","w":3840,"h":1080,"fps":60}  参数确认（w/h=编码画面尺寸）
 *   client → {"clock":t1}  →  server → {"clock":t1,"clock2":t2}  客户端记录接收时刻 t3
 *   时钟偏移 θ = ((t2-t1) - (t3-t2)) / 2（NTP 推导，往返对称假设），RTT = t3-t1
 */
class LinkSession(
    private val name: String,
    private val pairCode: String,
    private val width: Int,
    private val height: Int,
    private val fps: Int,
    private val preferredCodec: String = CODEC_HEVC,
    private val controlPort: Int = Wire.PORT_CONTROL,
    private val preferAudio: Boolean = false,
    private val preferredAudioCodec: String = CODEC_AUDIO_PCM,
    private val preferredFecMode: String = FEC_XOR,
    private val prefer10Bit: Boolean = false,
) {
    var peerName: String = ""
        private set
    var peerWidth: Int = width
        private set
    var peerHeight: Int = height
        private set
    var peerFps: Int = fps
        private set
    var negotiatedCodec: String = CODEC_AVC
        private set
    var negotiatedAudio: Boolean = false
        private set
    var negotiatedAudioCodec: String = CODEC_AUDIO_PCM
        private set
    var negotiatedFecMode: String = FEC_XOR
        private set
    var negotiatedBitDepth: Int = 8
        private set
    var peerIp: String = ""
        private set

    /** 时钟同步结果（客户端）：与服务端时钟的偏移 ns（服务端 - 客户端），以及 RTT ns。服务端侧为 0。 */
    var clockOffsetNs: Long = 0L
        private set
    var rttNs: Long = 0L
        private set

    /** 客户端一侧：连到 [host] 并完成握手。返回 null 表示成功，否则返回错误。 */
    fun connect(host: String): String? {
        val s = try {
            Socket().apply {
                connect(InetSocketAddress(host, controlPort), 5_000)
                soTimeout = 10_000
            }
        } catch (e: Exception) {
            return "connect: ${e.message}"
        }
        return handshake(s, client = true)
    }

    /** 服务端一侧：接受一个连接并完成握手。 */
    fun accept(server: ServerSocket): String? {
        val s = try {
            server.accept().apply { soTimeout = 10_000 }
        } catch (e: Exception) {
            return "accept: ${e.message}"
        }
        return handshake(s, client = false)
    }

    /** 对已 accept 的客户端 Socket 执行服务端握手（确保使用连接瞬间的最新配置）。 */
    fun handshakeServer(sock: Socket): String? = runCatching {
        sock.soTimeout = 10_000
        handshake(sock, client = false)
    }.getOrElse { "handshake: ${it.message}" }

    private fun handshake(s: Socket, client: Boolean): String? {
        peerIp = s.inetAddress?.hostAddress.orEmpty()
        try {
            val out = OutputStreamWriter(s.getOutputStream(), Charsets.UTF_8)
            val inp = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
            if (client) {
                send(
                    out,
                    JSONObject()
                        .put("v", 1)
                        .put("name", name)
                        .put("code", pairCode)
                        .put("codec", preferredCodec)
                        .put("audio", preferAudio)
                        .put("audioCodec", preferredAudioCodec)
                        .put("fecMode", preferredFecMode)
                        .put("bitDepth", if (prefer10Bit) 10 else 8)
                        .put("w", width)
                        .put("h", height)
                        .put("fps", fps)
                        .toString(),
                )
            }
            val first = inp.readLine() ?: return "no handshake line"
            val j = JSONObject(first)
            if (client) {
                if (!j.optBoolean("ok", false)) return j.optString("err", "refused")
                peerName = j.optString("name", "")
                peerWidth = j.optInt("w", width)
                peerHeight = j.optInt("h", height)
                peerFps = j.optInt("fps", fps)
                negotiatedCodec = j.optString("codec", CODEC_AVC)
                negotiatedAudio = j.optBoolean("audio", false)
                negotiatedAudioCodec = if (negotiatedAudio) j.optString("audioCodec", CODEC_AUDIO_PCM) else CODEC_AUDIO_PCM
                negotiatedFecMode = if (j.optString("fecMode", FEC_XOR) == FEC_RS) FEC_RS else FEC_XOR
                negotiatedBitDepth = if (negotiatedCodec == CODEC_HEVC && j.optInt("bitDepth", 8) == 10) 10 else 8
                // 客户端先发时钟探测，等应答计算偏移
                val t1 = System.nanoTime()
                send(out, JSONObject().put("clock", t1).toString())
                val line = inp.readLine() ?: return "no clock line"
                val c = JSONObject(line)
                if (c.optLong("clock", 0L) == t1 && c.has("clock2")) {
                    val t2 = c.getLong("clock2")
                    val t3 = System.nanoTime()
                    rttNs = t3 - t1
                    clockOffsetNs = ((t2 - t1) - (t3 - t2)) / 2L
                }
            } else {
                if (j.optInt("v", 0) != 1) {
                    send(out, JSONObject().put("ok", false).put("err", "version").toString())
                    return "bad version"
                }
                peerName = j.optString("name", "?")
                if (j.optString("code", "") != pairCode) {
                    send(out, JSONObject().put("ok", false).put("err", "bad code").toString())
                    return "bad pair code"
                }
                val peerCodec = j.optString("codec", CODEC_AVC)
                negotiatedCodec = if (preferredCodec == CODEC_HEVC && peerCodec == CODEC_HEVC) CODEC_HEVC else CODEC_AVC
                val peerAudio = j.optBoolean("audio", false)
                negotiatedAudio = preferAudio && peerAudio
                val peerAudioCodec = j.optString("audioCodec", CODEC_AUDIO_PCM)
                negotiatedAudioCodec = if (negotiatedAudio && preferredAudioCodec == CODEC_AUDIO_OPUS && peerAudioCodec == CODEC_AUDIO_OPUS) {
                    CODEC_AUDIO_OPUS
                } else {
                    CODEC_AUDIO_PCM
                }
                val peerFec = j.optString("fecMode", FEC_XOR)
                negotiatedFecMode = if (preferredFecMode == FEC_RS && peerFec == FEC_RS) FEC_RS else FEC_XOR
                val peerDepth = j.optInt("bitDepth", 8)
                negotiatedBitDepth = if (negotiatedCodec == CODEC_HEVC && prefer10Bit && peerDepth == 10) 10 else 8
                val reqW = j.optInt("w", 0)
                val reqH = j.optInt("h", 0)
                val finalW = if (reqW in 640..7680 && reqH in 360..4320) reqW else width
                val finalH = if (reqW in 640..7680 && reqH in 360..4320) reqH else height
                val reqFps = j.optInt("fps", 0)
                val finalFps = if (reqFps in 30..120) reqFps else fps
                peerWidth = finalW
                peerHeight = finalH
                peerFps = finalFps
                send(
                    out,
                    JSONObject()
                        .put("ok", true)
                        .put("name", name)
                        .put("w", finalW)
                        .put("h", finalH)
                        .put("fps", finalFps)
                        .put("codec", negotiatedCodec)
                        .put("audio", negotiatedAudio)
                        .put("audioCodec", negotiatedAudioCodec)
                        .put("fecMode", negotiatedFecMode)
                        .put("bitDepth", negotiatedBitDepth)
                        .toString(),
                )
                val clockJson = inp.readLine()?.let { runCatching { JSONObject(it) }.getOrNull() }
                if (clockJson != null && clockJson.has("clock")) {
                    val t1 = clockJson.getLong("clock")
                    send(out, JSONObject().put("clock", t1).put("clock2", System.nanoTime()).toString())
                }
            }
            Log.i(TAG, "link: $peerName (${peerWidth}x${peerHeight}@${peerFps}), rtt ${rttNs / 1e6} ms")
            return null
        } catch (e: Exception) {
            return "${e.javaClass.simpleName}: ${e.message}"
        } finally {
            runCatching { s.close() }
        }
    }

    private fun send(out: OutputStreamWriter, line: String) {
        out.write(line)
        out.write("\n")
        out.flush()
    }

    companion object {
        private const val TAG = "StreamLink"
        const val CODEC_HEVC = "hevc"
        const val CODEC_AVC = "avc"
        const val CODEC_AUDIO_PCM = "pcm"
        const val CODEC_AUDIO_OPUS = "opus"
        const val FEC_XOR = "xor"
        const val FEC_RS = "rs"

        fun mimeOf(codec: String): String =
            if (codec == CODEC_HEVC) android.media.MediaFormat.MIMETYPE_VIDEO_HEVC
            else android.media.MediaFormat.MIMETYPE_VIDEO_AVC
    }
}
