package com.hayeco.flipspaces.pcvr

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Collections
import kotlin.concurrent.thread

/** Helper protocol v2: the phone's token never crosses the network once a helper speaks v2. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PcVrHelperV2Test {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val token = "0123456789abcdef0123456789abcdef"

    /** The same vector the Windows and Linux helpers check against (pc-helper/PROTOCOL-V2.md). */
    @Test fun signMatchesTheSharedVector() {
        assertEquals("3eb1bd439947eb762998e566ccc2e099c791118b2f40579cc4f7da2b5061b7f9", PcVrHelper.tokenId(token))
        assertEquals(
            "7b5aa916a838a81cbd3415c3357c4dc0a3b964540b6dce70c7ab6ab975b092f8",
            PcVrHelper.sign(token, "00112233445566778899aabbccddeeff", """{"op":"status"}"""),
        )
    }

    /** A fake helper: answers pair with [token], then each later connection per [v2]. Records every line it got. */
    private class FakeHelper(val token: String, var v2: Boolean) {
        val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        val lines: MutableList<String> = Collections.synchronizedList(mutableListOf())
        init {
            thread(isDaemon = true) {
                while (!server.isClosed) {
                    val c = runCatching { server.accept() }.getOrNull() ?: break
                    c.use {
                        val r = BufferedReader(InputStreamReader(c.getInputStream()))
                        val w = c.getOutputStream()
                        val first = JSONObject(r.readLine() ?: return@use).also { lines.add(it.toString()) }
                        val reply = when {
                            first.optString("op") == "pair" -> JSONObject().put("ok", true).put("token", token)
                            first.optString("op") == "hello" && v2 -> {
                                val nonce = "aabbccddeeff00112233445566778899"
                                w.write((JSONObject().put("ok", true).put("v", 2).put("nonce", nonce).toString() + "\n").toByteArray())
                                val env = JSONObject(r.readLine()).also { lines.add(it.toString()) }
                                val ok = env.optString("id") == PcVrHelper.tokenId(token) &&
                                    env.optString("auth") == PcVrHelper.sign(token, nonce, env.optString("body"))
                                if (ok) JSONObject().put("ok", true).put("steamvr", "ready").put("signed", true)
                                else JSONObject().put("ok", false).put("why", "not paired")
                            }
                            first.optString("op") == "hello" -> JSONObject().put("ok", false).put("why", "not paired")
                            first.optString("token") == token -> JSONObject().put("ok", true).put("steamvr", "ready")
                            else -> JSONObject().put("ok", false).put("why", "not paired")
                        }
                        w.write((reply.toString() + "\n").toByteArray())
                    }
                }
            }
        }
        val pc get() = PcVrHelper.Pc(InetAddress.getLoopbackAddress(), server.localPort, "fake-${server.localPort}")
    }

    @Test fun v2HelperGetsASignedRequestAndNeverTheToken() {
        val fake = FakeHelper(token, v2 = true)
        val helper = PcVrHelper(app)
        assertTrue(helper.pair(fake.pc))
        fake.lines.clear()
        assertEquals("ready", helper.status(fake.pc, start = false))
        assertFalse(fake.lines.any { it.contains(token) })
        assertTrue(fake.lines.any { it.contains("\"auth\"") })
        fake.server.close()
    }

    @Test fun oldHelperStillWorks() {
        val fake = FakeHelper(token, v2 = false)
        val helper = PcVrHelper(app)
        assertTrue(helper.pair(fake.pc))
        assertEquals("ready", helper.status(fake.pc, start = false))
        fake.server.close()
    }

    @Test fun aHelperThatSpokeV2IsNeverSentTheTokenAgain() {
        val fake = FakeHelper(token, v2 = true)
        val helper = PcVrHelper(app)
        assertTrue(helper.pair(fake.pc))
        assertEquals("ready", helper.status(fake.pc, start = false))
        fake.v2 = false
        fake.lines.clear()
        assertNull(helper.status(fake.pc, start = false))
        assertFalse(fake.lines.any { it.contains(token) })
        fake.server.close()
    }
}
