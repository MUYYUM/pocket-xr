package com.hayeco.flipspaces.platform.helper

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.core.ShizukuStatus
import com.hayeco.flipspaces.core.shell.HelperLaunch
import com.hayeco.flipspaces.core.shell.HelperStatus
import com.hayeco.flipspaces.core.shell.ShellBackend
import com.hayeco.flipspaces.platform.ShellAccess
import com.hayeco.flipspaces.spatial.PanelHostService
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbPairingRequiredException
import io.github.muntashirakon.adb.android.AdbMdns
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.InputStream
import java.io.OutputStream
import java.security.PrivateKey
import java.security.cert.Certificate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Unreleased (built-in shell helper, stage 1): Pocket XR's own way to the shell user, instead of the Shizuku app.
 *
 * Once, the user pairs Pocket XR with the phone's Wireless debugging ([AdbPairing], a 6-digit code typed into a
 * notification). Then [start] finds Wireless debugging's port (mDNS, `_adb-tls-connect._tcp`), connects to the phone
 * itself over ADB with the paired key ([AdbKeys], libadb-android) and runs one command, which starts [HelperMain] from
 * this APK as the shell user, detached from the ADB connection. The helper hands its binder back through
 * [ShellHelperProvider] ([received]), and the ADB connection is closed. After a phone restart it has to be started
 * again (Wi-Fi and Wireless debugging needed then; stage 3 may automate it).
 *
 * Every step is one FlipSpaces/ShellHelper line, and the helper's own lines are copied in, so Send logs shows where a
 * start failed. Nothing here has been tried on a phone yet.
 */
object BuiltInShell : ShellAccess {
    private const val TAG = "FlipSpaces/ShellHelper"
    private const val PREFS = "shell_helper"
    private const val KEY_PAIRED = "paired"
    private const val DISCOVER_MS = 10_000L
    private const val COMMAND_MS = 15_000L
    private const val ANSWER_MS = 10_000L

    override val backend = ShellBackend.BUILT_IN

    @Volatile private var helper: IShellHelper? = null
    @Volatile private var starting = false
    @Volatile private var answered: CountDownLatch? = null
    private val work = Executors.newSingleThreadScheduledExecutor { Thread(it, "shell-helper").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())

    /** Set by [ShellAccess.addListener]: the helper came up, or went away. */
    @Volatile var onAvailable: (() -> Unit)? = null
    @Volatile var onLost: (() -> Unit)? = null

    private val _status = MutableStateFlow(HelperStatus.NOT_PAIRED)
    /** For the setup screen. */
    val statusFlow: StateFlow<HelperStatus> = _status.asStateFlow()
    private val _problem = MutableStateFlow<String?>(null)
    /** The last start's or pairing's failure, word for word, for the setup screen. */
    val problem: StateFlow<String?> = _problem.asStateFlow()

    init {
        // The helper's own lines into Pocket XR's log every 30 s while it runs.
        work.scheduleWithFixedDelay({ pullLog() }, 30, 30, TimeUnit.SECONDS)
    }

    fun paired(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_PAIRED, false) && AdbKeys.exists(context)

    internal fun setPaired(context: Context, paired: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_PAIRED, paired).apply()
        refresh(context)
    }

    internal fun setProblem(text: String?) {
        _problem.value = text
    }

    fun helperStatus(context: Context): HelperStatus {
        val h = helper
        val alive = h?.asBinder()?.pingBinder() == true
        return HelperStatus.of(paired(context), alive, sameVersion = alive, starting = starting)
    }

    fun refresh(context: Context) {
        _status.value = helperStatus(context)
    }

    override fun status(context: Context): ShizukuStatus = helperStatus(context).toShizukuStatus()

    override fun uid(): Int? = helper?.let { h -> runCatching { h.uid() }.getOrNull() }

    override fun requestPermission(context: Context) {
        context.startActivity(Intent(context, ShellHelperActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun newProcess(command: Array<String>): java.lang.Process {
        val h = helper ?: throw java.io.IOException("Pocket XR's built-in shell helper is not running")
        return RemoteProcess(h.newProcess(command))
    }

    override fun bindPanelHost(context: Context, connection: ServiceConnection, version: Int) {
        val h = helper
        if (h == null) {
            Log.w(TAG, "panel host asked for, but the helper is not running")
            return
        }
        val name = ComponentName(context.packageName, PanelHostService::class.java.name)
        work.execute {
            val binder = runCatching { h.panelHost() }
                .onFailure { Log.w(TAG, "panel host from the helper failed: ${it.javaClass.simpleName}: ${it.message}") }
                .getOrNull()
            Log.i(TAG, "panel host from the helper: ${if (binder != null) "ready" else "none"}")
            main.post { connection.onServiceConnected(name, binder) }
        }
    }

    override fun unbindPanelHost(context: Context, connection: ServiceConnection, version: Int, remove: Boolean) {
        if (!remove) return
        val h = helper ?: return
        work.execute {
            runCatching { h.releasePanelHost() }
                .onSuccess { Log.i(TAG, "panel host released in the helper") }
                .onFailure { Log.w(TAG, "panel host release failed: ${it.javaClass.simpleName}: ${it.message}") }
        }
    }

    override fun alive(): Boolean = helper?.asBinder()?.pingBinder() == true

    /**
     * From [ShellHelperProvider], on a binder thread: the helper's binder. A helper from another Pocket XR version is
     * told to exit (its calls may not match this version's).
     */
    internal fun received(context: Context, binder: IBinder): String {
        val h = IShellHelper.Stub.asInterface(binder)
        val version = runCatching { h.versionCode() }.getOrElse {
            Log.w(TAG, "helper binder did not answer: ${it.javaClass.simpleName}: ${it.message}")
            return "no answer"
        }
        val ours = versionCode(context)
        if (version != ours) {
            Log.w(TAG, "a helper from versionCode $version reached Pocket XR $ours: told to exit")
            runCatching { h.exit() }
            return "wrong version"
        }
        val uid = runCatching { h.uid() }.getOrDefault(-1)
        runCatching {
            binder.linkToDeath({
                Log.w(TAG, "the helper's process died")
                if (helper?.asBinder() == binder) helper = null
                refresh(context)
                onLost?.invoke()
            }, 0)
        }
        helper = h
        Log.i(TAG, "helper connected: uid $uid, versionCode $version")
        pullLog()
        answered?.countDown()
        refresh(context)
        onAvailable?.invoke()
        return "ok"
    }

    /** Starts the helper over Wireless debugging, off the main thread. */
    fun start(context: Context) {
        val app = context.applicationContext
        if (starting) return
        starting = true
        setProblem(null)
        refresh(app)
        work.execute {
            try {
                startNow(app)
            } catch (e: Exception) {
                val why = "${e.javaClass.simpleName}: ${e.message}"
                Log.w(TAG, "start failed: $why", e)
                setProblem(why)
            } finally {
                starting = false
                refresh(app)
            }
        }
    }

    private fun startNow(context: Context) {
        Log.i(TAG, "start: Android ${Build.VERSION.SDK_INT}, ${Build.MANUFACTURER} ${Build.MODEL}")
        if (alive()) {
            Log.i(TAG, "start: the helper is already running")
            return
        }
        if (!AdbKeys.exists(context)) throw IllegalStateException("Pocket XR is not paired with Wireless debugging yet")
        val port = discover(context, AdbMdns.SERVICE_TYPE_TLS_CONNECT, DISCOVER_MS)
            ?: throw IllegalStateException("Wireless debugging was not found in ${DISCOVER_MS / 1000} s. Is it on, and is the phone on Wi-Fi?")
        Log.i(TAG, "start: Wireless debugging on port $port")
        val adb = PocketAdbManager(context)
        try {
            val connected = try {
                adb.connect("127.0.0.1", port)
            } catch (e: AdbPairingRequiredException) {
                setPaired(context, false)
                throw IllegalStateException("Wireless debugging does not know Pocket XR's key any more. Pair again.", e)
            }
            Log.i(TAG, "start: ADB connected: $connected")
            if (!connected && !adb.isConnected) throw IllegalStateException("ADB connection to port $port refused")
            val latch = CountDownLatch(1)
            answered = latch
            val command = HelperLaunch.command(
                context.applicationInfo.sourceDir, HelperMain::class.java.name, context.packageName, Process.myUid(), versionCode(context),
            )
            Log.i(TAG, "start: $command")
            val output = shell(adb, command)
            Log.i(TAG, "start: shell said: ${output.trim().take(500)}")
            val pid = HelperLaunch.startedPid(output) ?: throw IllegalStateException("the shell did not start the helper: ${output.trim().take(200)}")
            Log.i(TAG, "start: helper pid $pid; waiting up to ${ANSWER_MS / 1000} s for its binder")
            if (!latch.await(ANSWER_MS, TimeUnit.MILLISECONDS)) {
                val log = runCatching { shell(adb, "cat ${HelperLaunch.LOG_FILE}") }.getOrElse { "(its log could not be read: ${it.message})" }
                Log.w(TAG, "start: the helper did not answer. Its log:\n${log.take(4000)}")
                throw IllegalStateException("the helper started (pid $pid) but did not answer in ${ANSWER_MS / 1000} s")
            }
            Log.i(TAG, "start: done")
        } finally {
            answered = null
            runCatching { adb.disconnect() }
        }
    }

    /** Ends the helper. */
    fun stop(context: Context) {
        val h = helper ?: return
        work.execute {
            pullLog()
            runCatching { h.exit() }.onFailure { Log.w(TAG, "stop: ${it.javaClass.simpleName}: ${it.message}") }
            helper = null
            Log.i(TAG, "helper stopped")
            refresh(context.applicationContext)
            onLost?.invoke()
        }
    }

    /** Forgets the paired key (stops the helper first); the next start needs pairing again. */
    fun forget(context: Context) {
        stop(context)
        work.execute {
            AdbKeys.forget(context.applicationContext)
            setPaired(context.applicationContext, false)
            Log.i(TAG, "paired key forgotten")
        }
    }

    /** The helper's lines since the last pull, into Pocket XR's log (Send logs). */
    fun pullLog() {
        val h = helper ?: return
        runCatching { h.takeLogLines() }.getOrNull()?.forEach { Log.i(TAG, "helper: $it") }
    }

    /** The port of [serviceType] on this phone, or null in [timeoutMs]. */
    internal fun discover(context: Context, serviceType: String, timeoutMs: Long): Int? {
        val port = AtomicInteger(-1)
        val found = CountDownLatch(1)
        val mdns = AdbMdns(context, serviceType) { host, p ->
            Log.i(TAG, "mDNS _$serviceType._tcp: ${host?.hostAddress}:$p")
            if (host != null && p > 0) {
                port.set(p)
                found.countDown()
            }
        }
        mdns.start()
        try {
            found.await(timeoutMs, TimeUnit.MILLISECONDS)
        } finally {
            mdns.stop()
        }
        return port.get().takeIf { it > 0 }
    }

    /** Runs [command] over [adb] and returns what it printed, waiting at most [COMMAND_MS]. */
    private fun shell(adb: AbsAdbConnectionManager, command: String): String {
        val stream = adb.openStream("shell:$command")
        val text = StringBuffer()
        val reader = Thread {
            runCatching {
                stream.openInputStream().bufferedReader().use { r ->
                    val buffer = CharArray(1024)
                    while (true) {
                        val n = r.read(buffer)
                        if (n < 0) break
                        text.append(buffer, 0, n)
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
        reader.join(COMMAND_MS)
        runCatching { stream.close() }
        return text.toString()
    }

    private fun versionCode(context: Context): Int =
        context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode.toInt()
}

/** libadb's connection, with Pocket XR's paired key. */
internal class PocketAdbManager(context: Context) : AbsAdbConnectionManager() {
    private val keys = AdbKeys.load(context)

    init {
        api = Build.VERSION.SDK_INT
        setTimeout(10, TimeUnit.SECONDS)
    }

    override fun getPrivateKey(): PrivateKey = keys.first
    override fun getCertificate(): Certificate = keys.second
    override fun getDeviceName(): String = "Pocket XR"
}

/**
 * A process the helper started, as a java.lang.Process, so ShizukuBridge.shell and the head stream helper use it as
 * they used Shizuku's.
 */
internal class RemoteProcess(private val remote: IShellProcess) : java.lang.Process() {
    // All three at once, so the helper keeps no pipe end of its own (each can be taken once).
    private val stdout: InputStream = ParcelFileDescriptor.AutoCloseInputStream(remote.stdout())
    private val stderr: InputStream = ParcelFileDescriptor.AutoCloseInputStream(remote.stderr())
    private val stdin: OutputStream = ParcelFileDescriptor.AutoCloseOutputStream(remote.stdin())

    override fun getInputStream(): InputStream = stdout
    override fun getErrorStream(): InputStream = stderr
    override fun getOutputStream(): OutputStream = stdin

    override fun exitValue(): Int {
        val code = try {
            remote.exitValue()
        } catch (e: android.os.RemoteException) {
            return -1 // The helper is gone, and the process with it.
        }
        if (code == Int.MIN_VALUE) throw IllegalThreadStateException("process has not exited")
        return code
    }

    override fun waitFor(): Int = try {
        remote.waitFor()
    } catch (e: android.os.RemoteException) {
        -1
    }

    override fun destroy() {
        runCatching { remote.destroy() }
    }
}
