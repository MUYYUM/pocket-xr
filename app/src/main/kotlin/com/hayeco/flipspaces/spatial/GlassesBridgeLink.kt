package com.hayeco.flipspaces.spatial

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.core.spatial.FramerCounts
import com.hayeco.flipspaces.core.spatial.ImuReport
import com.hayeco.flipspaces.core.spatial.ImuReportType
import com.hayeco.flipspaces.core.spatial.Vec3
import com.hayeco.flipspaces.core.spatial.VitureAxes
import com.hayeco.pocketxr.bridge.IGlassesBridge
import com.hayeco.pocketxr.bridge.IGlassesBridgeCallback
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 1.6.42: VITURE glasses through the Pocket XR Glasses Bridge (github.com/pocket-xr/glasses-bridge), a separate app
 * that reads them with VITURE's own SDK. VITURE's SDK may not be linked into Pocket XR (GPL), so the bridge holds it and
 * sends the motion sensor's samples over binder ([IGlassesBridge], Apache-2.0, copied unchanged from the bridge). The
 * samples go into the same fusion as every other reader's. Only Pocket XR may bind the bridge (its LINK permission).
 *
 * The bridge stamps each sample with System.nanoTime when VITURE's SDK hands it over; both apps read the same clock, so
 * the stamps are this process's own and the link's delay does not move them ([delayLine]).
 *
 * Not yet: the Luma Ultra's 6DoF pose (the bridge sends it, [IGlassesBridgeCallback.pose]); Pocket XR keeps its own
 * reader for the Luma Ultra until that is wired and tried with one.
 */
class GlassesBridgeLink private constructor(
    private val context: Context,
    private val connection: Connection,
    private val bridge: IGlassesBridge,
    axes: VitureAxes,
    private val timeoutMs: Int,
) : VitureLink {
    /** Capped, so a stalled reader never lets batches pile up without bound; a full queue drops the new batch. */
    private val queue = LinkedBlockingQueue<List<ImuReport>>(QUEUE_BATCHES)
    private val closed = AtomicBoolean(false)
    @Volatile private var ended: String? = null
    @Volatile private var nReports = 0L
    @Volatile private var nBatches = 0L

    /** The link's delay, sample stamp to arrival here, in microseconds: the sum and the largest, for [delayLine]. */
    @Volatile private var delaySumUs = 0L
    @Volatile private var delayMaxUs = 0L

    @Volatile override var axes: VitureAxes = axes

    override val label: String = "VITURE glasses through the Pocket XR Glasses Bridge (VITURE SDK ${connection.sdk.ifEmpty { "not included" }})"

    override var startLine: String = ""
        private set

    override val clockLine: String get() = "stamped by the bridge on System.nanoTime; ${delayLine()}"

    override val counts: FramerCounts get() = FramerCounts(reports = nReports, imu = nReports, bytes = nReports * 32)

    override val noReportsHint: String = "The Pocket XR Glasses Bridge sent no motion. Open the bridge: it shows the glasses, USB access and a test."

    private val callback = object : IGlassesBridgeCallback.Stub() {
        override fun imu(hostNs: LongArray, deviceTime: LongArray, values: FloatArray, n: Int) {
            // The arrays come from another process: their sizes are checked before they are read.
            if (closed.get() || n <= 0 || n > MAX_BATCH || hostNs.size < n || values.size < n * 6) return
            val a = axes
            val batch = ArrayList<ImuReport>(n)
            for (i in 0 until n) {
                val o = i * 6
                batch += ImuReport(
                    deviceId = 0L,
                    timestampNs = hostNs[i],
                    type = ImuReportType.IMU,
                    gyro = a.apply(sdkToHead(values[o], values[o + 1], values[o + 2])),
                    accel = a.apply(sdkToHead(values[o + 3], values[o + 4], values[o + 5]).let(::toMs2)),
                    mag = Vec3.ZERO,
                    temperatureC = 0f,
                )
            }
            val delayUs = (System.nanoTime() - hostNs[n - 1]) / 1000
            delaySumUs += delayUs
            if (delayUs > delayMaxUs) delayMaxUs = delayUs
            nBatches++
            nReports += n
            queue.offer(batch)
        }

        override fun pose(hostNs: LongArray, values: FloatArray, status: IntArray, n: Int) = Unit

        override fun state(line: String, streaming: Boolean) {
            Log.i(TAG, "bridge: $line")
            if (!streaming && !closed.get()) {
                ended = line
                queue.offer(emptyList())
            }
        }
    }

    override fun read(out: ArrayList<ImuReport>): Int {
        out.clear()
        // Bridge test 4 (Crr66's log, 1 Dec 2026: after "no user for 15 s; stopping the stream" the head thread went on and
        // later fought a new one for the glasses): poll's InterruptedException clears the thread's interrupt, so the head
        // loop read a lost stream, not a stop, and carried on. The interrupt is put back and the stream ends.
        val first = try {
            queue.poll(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            return -1
        }
        if (first != null) out.addAll(first)
        while (true) out.addAll(queue.poll() ?: break)
        if (out.isEmpty() && (ended != null || connection.lost)) return -1
        return out.size
    }

    private fun delayLine(): String {
        val b = nBatches
        return if (b == 0L) "no samples yet" else "link delay %.2f ms on average, %.2f ms at most, over %d batches".format(
            java.util.Locale.ROOT, delaySumUs / 1000.0 / b, delayMaxUs / 1000.0, b,
        )
    }

    /** Stops the bridge's stream and unbinds. Once; any thread. */
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        Log.i(TAG, "bridge closed: $nReports samples; ${delayLine()}" + (ended?.let { "; it said: $it" } ?: ""))
        runCatching { bridge.stop() }
        runCatching { context.unbindService(connection) }
    }

    class Connection : ServiceConnection {
        private val ready = CountDownLatch(1)
        @Volatile var bridge: IGlassesBridge? = null
        @Volatile var lost = false
        var sdk: String = ""

        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            bridge = IGlassesBridge.Stub.asInterface(service)
            ready.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            lost = true
            Log.w(TAG, "the Pocket XR Glasses Bridge went away")
        }

        override fun onNullBinding(name: ComponentName?) {
            lost = true
            ready.countDown()
        }

        /** Null when the bind took longer than [ms], or the thread was interrupted (its interrupt is kept, so it stops). */
        fun await(ms: Long): IGlassesBridge? = try {
            if (ready.await(ms, TimeUnit.MILLISECONDS)) bridge else null
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        }
    }

    companion object {
        private const val TAG = "HeadTracker"

        /**
         * 1.6.49.1-bridgetest2 (Crr66's VITURE Luma XR through bridgetest1, 30 Nov 2026: the launcher "rotated by 45
         * degree", turning the head rolled it and looking up or down moved it left and right): VITURE's SDK sends its raw
         * samples as x front, y left, z up, not as Pocket XR's own reader's x right, y up, z back. Worn, the accelerometer
         * read about (-0.26, 0.00, 0.97) g: gravity on z, the head's nod on x (negative looking down, so x is front), y still.
         * Read unturned, a turn about the sensor's z (up) was taken as a roll and a nod about its y as a turn, as he saw.
         * Gyro and accelerometer alike: right = -y, up = z, back = -x (a proper rotation). Tried on the Luma XR (gen1) only.
         */
        internal fun sdkToHead(x: Float, y: Float, z: Float): Vec3 = Vec3(-y, z, -x)

        /**
         * The same log: the SDK's accelerometer is in g (a mean of 1.00 where the fusion wants 9.81 m/s2), so the gravity
         * start gate never passed and nothing levelled the picture. A reading near 1 is taken as g, near 9.8 as m/s2 already.
         */
        internal fun toMs2(v: Vec3): Vec3 {
            val n = kotlin.math.sqrt(v.x * v.x + v.y * v.y + v.z * v.z)
            return if (n in 0.3f..3f) Vec3(v.x * G, v.y * G, v.z * G) else v
        }

        private const val G = 9.80665f
        const val PACKAGE = "com.hayeco.pocketxr.bridge"
        private const val SERVICE = "com.hayeco.pocketxr.bridge.BridgeService"

        /** The most samples one call may carry, and the most batches waiting to be read. */
        private const val MAX_BATCH = 64
        private const val QUEUE_BATCHES = 256

        /**
         * The Pocket XR release key's SHA-256 (the GitHub releases'). The bridge is bound only when signed with it or
         * with this Pocket XR's own key, so an app that only took the bridge's package name is never bound.
         */
        private const val RELEASE_CERT_SHA256 = "33ead4cdfac9571696abcb2aea4465891c30ed1d82571278a4a54b870ba293ad"

        /** The rate asked of the glasses; the bridge takes the fastest they support up to this. */
        private const val IMU_HZ = 1000

        /** How long a bind may take before it counts as failed. */
        private const val BIND_MS = 3000L

        /** The Luma Ultra's product ids (VITURE's SDK page): left to Pocket XR's own reader until its 6DoF is wired. */
        private val LUMA_ULTRA = setOf(0x1101, 0x1104)

        /** The installed bridge cannot read glasses (no SDK in its build): not tried again until Pocket XR restarts. */
        @Volatile var unusable = false
            private set

        /** The bridge is installed and signed by Pocket XR's own key or the release key (see [RELEASE_CERT_SHA256]). */
        fun installed(context: Context): Boolean = runCatching {
            val pm = context.packageManager
            pm.getPackageInfo(PACKAGE, 0)
            val release = RELEASE_CERT_SHA256.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            val trusted = pm.checkSignatures(context.packageName, PACKAGE) == android.content.pm.PackageManager.SIGNATURE_MATCH ||
                pm.hasSigningCertificate(PACKAGE, release, android.content.pm.PackageManager.CERT_INPUT_SHA256)
            if (!trusted && !untrustedLogged) {
                untrustedLogged = true
                Log.w(TAG, "an app named $PACKAGE is installed but not signed by Pocket XR's key: it is not used")
            }
            trusted
        }.getOrDefault(false)

        @Volatile private var untrustedLogged = false

        /** True when the bridge should read [productId]: it is installed with the SDK, and it is not a Luma Ultra (not yet). */
        fun takes(context: Context, productId: Int): Boolean = !unusable && productId !in LUMA_ULTRA && installed(context)

        /**
         * Binds the bridge and starts its stream. Blocks up to [BIND_MS] for the bind; throws with the bridge's own words
         * when it cannot start (no USB access yet, no SDK in its build). Not on the main thread.
         */
        fun open(context: Context, axes: VitureAxes, readTimeoutMs: Int): GlassesBridgeLink {
            val app = context.applicationContext
            val connection = Connection()
            val intent = Intent().setClassName(PACKAGE, SERVICE)
            val bound = try {
                app.bindService(intent, connection, Context.BIND_AUTO_CREATE)
            } catch (e: SecurityException) {
                throw IOException("Android refused the bind to the Pocket XR Glasses Bridge (${e.message}): it may be signed by another key than this Pocket XR")
            }
            if (!bound) {
                runCatching { app.unbindService(connection) }
                throw IOException("the Pocket XR Glasses Bridge could not be bound")
            }
            val bridge = connection.await(BIND_MS) ?: run {
                runCatching { app.unbindService(connection) }
                throw IOException("the Pocket XR Glasses Bridge did not answer within ${BIND_MS / 1000} s")
            }
            try {
                val version = bridge.version()
                val g = bridge.glasses()
                connection.sdk = g.getString("sdk") ?: ""
                Log.i(TAG, "bridge: link version $version, SDK ${connection.sdk.ifEmpty { "not included" }}, glasses \"${g.getString("name")}\" " +
                    "%04X:%04X, USB access ${g.getBoolean("usbAccess")}, gyro unit ${if (g.getBoolean("gyroUnitChecked")) "checked" else "not yet checked"}"
                        .format(java.util.Locale.ROOT, g.getInt("vendorId"), g.getInt("productId")))
                // A bridge built without VITURE's SDK cannot read the glasses: Pocket XR's own reader keeps them.
                if (connection.sdk.isEmpty()) {
                    unusable = true
                    runCatching { app.unbindService(connection) }
                    throw IOException("the Pocket XR Glasses Bridge installed has no VITURE SDK in its build; Pocket XR's own reader is used")
                }
                val link = GlassesBridgeLink(app, connection, bridge, axes, readTimeoutMs)
                val refused = bridge.start(link.callback, IMU_HZ, false)
                if (refused != null) {
                    link.closed.set(true)
                    runCatching { app.unbindService(connection) }
                    throw IOException(refused)
                }
                link.startLine = "started by the bridge"
                return link
            } catch (e: android.os.RemoteException) {
                runCatching { app.unbindService(connection) }
                throw IOException("the Pocket XR Glasses Bridge failed: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }
}
