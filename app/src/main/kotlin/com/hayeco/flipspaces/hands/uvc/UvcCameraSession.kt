package com.hayeco.flipspaces.hands.uvc

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.hardware.usb.UsbRequest
import android.os.SystemClock
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.core.uvc.UvcBulkPayloadSplitter
import com.hayeco.flipspaces.core.uvc.UvcBulkReadPlan
import com.hayeco.flipspaces.core.uvc.UvcCamera
import com.hayeco.flipspaces.core.uvc.UvcChoice
import com.hayeco.flipspaces.core.uvc.UvcDescriptorParser
import com.hayeco.flipspaces.core.uvc.UvcFormatKind
import com.hayeco.flipspaces.core.uvc.UvcFrameAssembler
import com.hayeco.flipspaces.core.uvc.UvcRequest
import com.hayeco.flipspaces.core.uvc.UvcStreamControl
import com.hayeco.flipspaces.core.uvc.UvcStreamingInterface
import com.hayeco.flipspaces.core.uvc.UvcVideoFrame
import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.TimeoutException

/**
 * A USB Video Class camera read directly through Android's USB host API: descriptors from
 * UsbDeviceConnection.getRawDescriptors, the standard probe and commit negotiation with class
 * control requests, then bulk IN transfers split into payloads and frames by core. Only
 * requests from the public UVC specification are sent; nothing vendor specific.
 */
class UvcCameraSession(
    private val usb: UsbManager,
    private val device: UsbDevice,
    /**
     * Select the bulk streaming interface's alternate setting 0 before the probe and commit, not after. The XREAL Eye
     * streamed only this way (eye-camera-test 0.5, MrPopkorn's One, 30 November 2026): selecting alternate setting 0
     * is how UVC says "stop streaming", so selecting it after the commit stopped the stream it had just started.
     * Off for every other camera, which keeps the order proven on the Aura.
     */
    private val altZeroBeforeProbe: Boolean = false,
) : Closeable {
    private var connection: UsbDeviceConnection? = null
    private val claimed = mutableListOf<UsbInterface>()
    private var endpoint: UsbEndpoint? = null

    @Volatile
    private var running = false

    lateinit var camera: UvcCamera
        private set

    /** Android's name for the device (/dev/bus/usb/...), to match attach and detach broadcasts. */
    val deviceName: String get() = device.deviceName

    /** What the camera agreed to in the probe, for the setup screen. */
    var agreed: UvcStreamControl? = null
        private set

    fun open(): UvcCamera {
        val c = usb.openDevice(device) ?: throw IOException("Android would not open ${device.deviceName}; USB permission missing or the device went away")
        connection = c
        val raw = c.rawDescriptors ?: throw IOException("The device returned no USB descriptors")
        // 1.4.7: with the device's version and USB setup names, which differ between Aura firmwares (16.1.03 lists a
        // "uvc_bulk" function, 16.1.04 on a Fold4 showed no camera).
        UvcDescriptorParser.videoControlLines(raw).forEach { com.hayeco.flipspaces.Log.i("FlipSpacesHands", "UVC $it") }
        camera = UvcDescriptorParser.parse(raw) ?: throw IOException(
            "No USB Video Class interface on this device (USB version ${device.version}, setups: " +
                (0 until device.configurationCount).joinToString("; ") { device.getConfiguration(it).name ?: "unnamed" } + ")",
        )
        return camera
    }

    /**
     * Negotiates [choice] on [streaming] and reads frames until [stop] or an error. Blocks;
     * run it on its own thread. [onFrame] gets each complete frame on that thread with the
     * uptime (ms) of the USB transfer that completed it; the frame's array comes from
     * [allocate] and belongs to the receiver.
     *
     * The bulk endpoint is read with a queue of UsbRequests (UvcBulkReadPlan), so the host
     * controller always has buffers to fill and this thread sleeps in requestWait until one
     * completes. 0.2.0 called bulkTransfer in a loop, which on the Flip 7 returned at once about
     * 14,900 times a second between frames and kept a core busy.
     *
     * Throws [UsbLinkLostException] when the stream stops after it had worked (the glasses left
     * USB or the link broke) and a plain IOException when it never got going.
     */
    fun stream(
        streaming: UvcStreamingInterface,
        choice: UvcChoice,
        allocate: (Int) -> ByteArray,
        onFrame: (frame: UvcVideoFrame, capturedAtMs: Long) -> Unit,
        onStats: (Stats) -> Unit,
        afterCommit: (UvcCameraSession) -> Unit = {},
    ) {
        val c = connection ?: throw IOException("Camera not open")
        val ep = streaming.bulkEndpoint
        if (ep == null) {
            streamIso(c, streaming, choice, allocate, onFrame, onStats)
            return
        }
        claim(c, camera.controlInterface)
        val vs = claim(c, streaming.interfaceNumber)

        if (altZeroBeforeProbe) {
            Log.i(TAG, "Alternate setting 0 of interface ${vs.id} before the probe: " + if (c.setInterface(vs)) "set" else "not set")
        }

        val length = UvcStreamControl.lengthFor(camera.uvcVersion)
        val want = UvcStreamControl(
            hint = 1,
            formatIndex = choice.format.index,
            frameIndex = choice.frame.index,
            frameIntervalUnits = choice.intervalUnits,
        )
        val result = negotiate(c, streaming.interfaceNumber, want, length)
        agreed = result
        Log.i(TAG, "Committed $result")
        runCatching { afterCommit(this) }.onFailure { Log.w(TAG, "Camera controls not set: ${it.message}") }

        // Bulk streaming runs on alternate setting 0 (UVC 1.5, 2.4.3.2.2): select it explicitly. For the Eye it was
        // selected before the probe, and selecting it again here would stop the stream.
        if (!altZeroBeforeProbe) c.setInterface(vs)
        val usbEp = (0 until vs.endpointCount).map { vs.getEndpoint(it) }.firstOrNull { it.address == ep.address }
            ?: throw IOException("Endpoint 0x%02X not found on interface ${vs.id}".format(ep.address))
        endpoint = usbEp

        val packet = usbEp.maxPacketSize.coerceAtLeast(64)
        // Without a stated maximum, payloads end only at short packets.
        val maxPayload = result.maxPayloadTransferSize.toInt().takeIf { it > 0 }?.coerceAtMost(MAX_PAYLOAD) ?: MAX_PAYLOAD
        val plan = UvcBulkReadPlan.of(maxPayload, packet, result.maxVideoFrameSize.toInt().coerceAtLeast(0))
        val splitter = UvcBulkPayloadSplitter(maxPayload, packet)
        val assembler = UvcFrameAssembler(expectedBytes = expectedBytes(choice), allocate = allocate)
        val scratch = ByteArray(plan.requestBytes)
        Log.i(TAG, "Reading with ${plan.requests} queued requests of ${plan.requestBytes} B")

        running = true
        val requests = ArrayList<UsbRequest>(plan.requests)
        // XREAL Eye test build (MrPopkorn, 1 December 2026): with a USB camera app Android had opened holding the camera,
        // requestWait did not return for 34 s (no frame, and not even the 6 s first-frame check below ran). A watchdog
        // closes the connection when the loop has not come round for [STUCK_MS], so the read gives up and says why.
        loopAt = SystemClock.uptimeMillis()
        stuck = false
        val watchdog = Thread({
            while (running) {
                SystemClock.sleep(500)
                if (running && SystemClock.uptimeMillis() - loopAt > STUCK_MS) {
                    stuck = true
                    Log.w(TAG, "USB reads have not returned for ${STUCK_MS / 1000} s: closing the camera connection (another app may have the camera)")
                    running = false
                    runCatching { c.close() }
                    break
                }
            }
        }, "FlipSpacesUvcWatch").apply { isDaemon = true }
        watchdog.start()
        try {
            repeat(plan.requests) {
                val r = UsbRequest()
                if (!r.initialize(c, usbEp)) throw IOException("Android would not set up a USB request on endpoint 0x%02X".format(usbEp.address))
                val buffer = ByteBuffer.allocateDirect(plan.requestBytes)
                r.clientData = buffer
                requests += r
                if (!r.queue(buffer)) throw IOException("Android would not queue a USB read on endpoint 0x%02X".format(usbEp.address))
            }
            var lastFrameAt = SystemClock.uptimeMillis()
            var lastStatsAt = lastFrameAt
            // 0.5.55: one payload sink for the whole stream (it was a new lambda for every USB read, hundreds a second);
            // [readAt] carries the read's time into it.
            var readAt = lastFrameAt
            val sink: (ByteArray, Int) -> Unit = { payload, size ->
                val frames = assembler.onPayload(payload, 0, size)
                for (i in frames.indices) {
                    lastFrameAt = readAt
                    onFrame(frames[i], readAt)
                }
            }
            var bytes = 0L
            var reads = 0L
            var waits = 0L
            var errors = 0L
            var errorRun = 0
            while (running) {
                loopAt = SystemClock.uptimeMillis()
                var timedOut = false
                val done: UsbRequest? = try {
                    c.requestWait(WAIT_MS)
                } catch (_: TimeoutException) {
                    timedOut = true
                    null
                }
                val now = SystemClock.uptimeMillis()
                if (done != null) {
                    errorRun = 0
                    val buffer = done.clientData as ByteBuffer
                    val n = buffer.position()
                    buffer.flip()
                    buffer.get(scratch, 0, n)
                    reads++
                    bytes += n
                    readAt = now
                    splitter.onRead(scratch, n, plan.requestBytes, sink)
                    buffer.clear()
                    if (running && !done.queue(buffer)) throw UsbLinkLostException("Android would not queue the next USB read; the glasses may have left USB")
                } else if (timedOut) {
                    waits++
                } else if (running) {
                    // requestWait returned null: the transfer failed (the device went away, or a stall).
                    errors++
                    if (++errorRun >= MAX_ERROR_RUN) {
                        throw UsbLinkLostException("USB reads failed $errorRun times in a row; the glasses may have left USB")
                    }
                    SystemClock.sleep(ERROR_PAUSE_MS)
                }
                if (now - lastStatsAt >= 1000) {
                    onStats(Stats(assembler.framesDone, assembler.framesDropped, assembler.badHeaders, bytes, reads, waits, errors))
                    lastStatsAt = now
                }
                val limit = if (assembler.framesDone > 0) STALL_MS else FIRST_FRAME_MS
                if (running && now - lastFrameAt > limit) {
                    val counts = "$reads reads, $bytes bytes, $waits empty waits, $errors errors, ${assembler.framesDropped} broken frames, " +
                        "${assembler.badHeaders} bad headers"
                    if (assembler.framesDone > 0) {
                        throw UsbLinkLostException("The camera stopped sending video after ${assembler.framesDone} frames ($counts)")
                    }
                    throw IOException(
                        "The camera accepted ${choice.label} but sent no complete frame in ${FIRST_FRAME_MS / 1000} s ($counts). " +
                            "It may need commands outside the UVC standard, which Pocket XR does not send.",
                    )
                }
            }
        } catch (e: Exception) {
            if (stuck) throw UsbLinkLostException(STUCK_MESSAGE)
            throw e
        } finally {
            running = false
            watchdog.interrupt()
            if (stuck) {
                // The connection is closed: nothing to cancel or reap, and close() has nothing left to do.
                connection = null
                claimed.clear()
            }
            if (!stuck) requests.forEach { runCatching { it.cancel() } }
            // Reap the cancelled requests before freeing them, so no transfer still points at their buffers.
            var left = if (stuck) 0 else requests.size
            while (left > 0) {
                val r = try {
                    c.requestWait(REAP_MS)
                } catch (_: TimeoutException) {
                    null
                } ?: break
                if (r in requests) left--
            }
            requests.forEach { runCatching { it.close() } }
        }
        if (stuck) throw UsbLinkLostException(STUCK_MESSAGE)
    }

    /** When the bulk read loop last came round, for the watchdog. */
    @Volatile
    private var loopAt = 0L

    /** The watchdog closed the connection because the reads had stopped returning. */
    @Volatile
    private var stuck = false

    /**
     * 1.6.9: a camera with no bulk endpoint streams isochronously (the XREAL Air 2 Ultra's tracking cameras). The
     * probe and commit run on alternate setting 0 as for bulk; then the alternate setting whose endpoint carries the
     * agreed payload size is chosen, and the transfers are read through usbdevfs ([UsbIso]). Each isochronous packet
     * is one UVC payload, header first. Untested on the Ultra: the project has none.
     */
    private fun streamIso(
        c: UsbDeviceConnection,
        streaming: UvcStreamingInterface,
        choice: UvcChoice,
        allocate: (Int) -> ByteArray,
        onFrame: (frame: UvcVideoFrame, capturedAtMs: Long) -> Unit,
        onStats: (Stats) -> Unit,
    ) {
        if (!UsbIso.loaded) throw IOException("The camera streams over isochronous transfers and Pocket XR's reader for them did not load")
        claim(c, camera.controlInterface)
        val vs = claim(c, streaming.interfaceNumber)
        c.setInterface(vs)
        val length = UvcStreamControl.lengthFor(camera.uvcVersion)
        val want = UvcStreamControl(hint = 1, formatIndex = choice.format.index, frameIndex = choice.frame.index, frameIntervalUnits = choice.intervalUnits)
        val result = negotiate(c, streaming.interfaceNumber, want, length)
        agreed = result
        Log.i(TAG, "Committed $result")
        val alt = streaming.isoAltFor(result.maxPayloadTransferSize.toInt())
            ?: throw IOException("The camera has no bulk endpoint and no isochronous alternate setting")
        val iep = alt.endpoint!!
        val altIface = (0 until device.interfaceCount).map { device.getInterface(it) }
            .firstOrNull { it.id == streaming.interfaceNumber && it.alternateSetting == alt.alternate }
            ?: throw IOException("Android does not list alternate setting ${alt.alternate} of interface ${streaming.interfaceNumber}")
        if (!c.setInterface(altIface)) throw IOException("The camera refused alternate setting ${alt.alternate}")
        isoAlt0 = vs
        val packet = iep.payloadPerInterval
        Log.i(TAG, "Isochronous on alternate setting ${alt.alternate}, endpoint 0x%02X, $packet B a microframe (payloads up to ${result.maxPayloadTransferSize} B)".format(iep.address))
        val handle = UsbIso.start(c.fileDescriptor, iep.address, packet, ISO_PACKETS, ISO_URBS)
        if (handle in -4095L..0L) throw IOException("Android would not start isochronous reads (errno ${-handle})")

        val assembler = UvcFrameAssembler(expectedBytes = expectedBytes(choice), allocate = allocate)
        val buffer = java.nio.ByteBuffer.allocateDirect(packet * ISO_PACKETS)
        val heap = ByteArray(packet * ISO_PACKETS)
        val lengths = IntArray(ISO_PACKETS + 2)
        running = true
        var lastFrameAt = SystemClock.uptimeMillis()
        var lastStatsAt = lastFrameAt
        var bytes = 0L
        var reads = 0L
        var waits = 0L
        var errors = 0L
        var errorRun = 0
        try {
            while (running) {
                val n = UsbIso.reap(handle, buffer, lengths, WAIT_MS.toInt())
                val now = SystemClock.uptimeMillis()
                when {
                    n > 0 -> {
                        errorRun = 0
                        reads++
                        bytes += n
                        errors += lengths[1]
                        buffer.position(0)
                        buffer.get(heap, 0, n)
                        var at = 0
                        for (i in 0 until lengths[0]) {
                            val len = lengths[2 + i]
                            val frames = assembler.onPayload(heap, at, len)
                            for (f in frames) {
                                lastFrameAt = now
                                onFrame(f, now)
                            }
                            at += len
                        }
                    }
                    n == 0 -> waits++
                    running -> {
                        errors++
                        if (++errorRun >= MAX_ERROR_RUN) throw UsbLinkLostException("Isochronous reads failed $errorRun times in a row (errno ${-n}); the glasses may have left USB")
                        SystemClock.sleep(ERROR_PAUSE_MS)
                    }
                }
                if (now - lastStatsAt >= 1000) {
                    onStats(Stats(assembler.framesDone, assembler.framesDropped, assembler.badHeaders, bytes, reads, waits, errors))
                    lastStatsAt = now
                }
                val limit = if (assembler.framesDone > 0) STALL_MS else FIRST_FRAME_MS
                if (running && now - lastFrameAt > limit) {
                    val counts = "$reads reads, $bytes bytes, $waits empty waits, $errors errors, ${assembler.framesDropped} broken frames, ${assembler.badHeaders} bad headers"
                    if (assembler.framesDone > 0) throw UsbLinkLostException("The camera stopped sending video after ${assembler.framesDone} frames ($counts)")
                    throw IOException("The camera accepted ${choice.label} but sent no complete frame in ${FIRST_FRAME_MS / 1000} s over isochronous reads ($counts)")
                }
            }
        } finally {
            running = false
            UsbIso.stop(handle)
        }
    }

    /** 1.6.9: alternate setting 0 of an isochronous stream, set back on close so the camera stops sending. */
    private var isoAlt0: UsbInterface? = null

    fun stop() {
        running = false
    }

    override fun close() {
        running = false
        val c = connection ?: return
        // Stopping a bulk stream: CLEAR_FEATURE(ENDPOINT_HALT) on the video endpoint (UVC 1.5, 2.4.3.2.2).
        endpoint?.let { c.controlTransfer(0x02, 0x01, 0x00, it.address, null, 0, 200) }
        // An isochronous stream stops when its interface goes back to alternate setting 0.
        isoAlt0?.let { runCatching { c.setInterface(it) } }
        claimed.forEach { runCatching { c.releaseInterface(it) } }
        claimed.clear()
        c.close()
        connection = null
    }

    /**
     * One of a unit's controls read with [request] (GET_CUR, GET_MIN, GET_MAX or GET_DEF), [length] bytes, little endian,
     * signed when [signed]; null when the camera did not answer. 8 December 2026, for the XREAL Eye's exposure.
     */
    fun readControl(unitId: Int, selector: Int, length: Int, request: Int, signed: Boolean = false): Int? {
        val c = connection ?: return null
        if (unitId < 0) return null
        val buf = ByteArray(length)
        val got = c.controlTransfer(UvcRequest.TYPE_GET, request, UvcRequest.value(selector), UvcRequest.unitIndex(unitId, camera.controlInterface), buf, length, 500)
        if (got != length) return null
        var v = 0
        for (i in length - 1 downTo 0) v = (v shl 8) or (buf[i].toInt() and 0xFF)
        if (signed && length < 4) {
            val bits = length * 8
            if (v and (1 shl (bits - 1)) != 0) v -= 1 shl bits
        }
        return v
    }

    /** Sets one of a unit's controls (SET_CUR, [length] bytes little endian); true when the camera took it. */
    fun writeControl(unitId: Int, selector: Int, length: Int, value: Int): Boolean {
        val c = connection ?: return false
        if (unitId < 0) return false
        val buf = ByteArray(length) { ((value shr (8 * it)) and 0xFF).toByte() }
        return c.controlTransfer(UvcRequest.TYPE_SET, UvcRequest.SET_CUR, UvcRequest.value(selector), UvcRequest.unitIndex(unitId, camera.controlInterface), buf, length, 500) == length
    }

    val cameraTerminalId: Int get() = camera.cameraTerminalId
    val processingUnitId: Int get() = camera.processingUnitId

    private fun claim(c: UsbDeviceConnection, number: Int): UsbInterface {
        val iface = (0 until device.interfaceCount).map { device.getInterface(it) }
            .firstOrNull { it.id == number && it.alternateSetting == 0 }
            ?: throw IOException("Interface $number not found")
        if (claimed.none { it.id == number }) {
            // force = true detaches a kernel driver if one is bound; only the camera's own
            // interfaces are claimed, never the HID, audio or network ones.
            if (!c.claimInterface(iface, true)) throw IOException("Android would not let Pocket XR claim USB interface $number")
            claimed += iface
        }
        return iface
    }

    /** SET_CUR probe, GET_CUR probe, SET_CUR commit with what the camera returned. */
    private fun negotiate(c: UsbDeviceConnection, vs: Int, want: UvcStreamControl, length: Int): UvcStreamControl {
        var len = length
        var sent = c.controlTransfer(UvcRequest.TYPE_SET, UvcRequest.SET_CUR, UvcRequest.value(UvcRequest.VS_PROBE_CONTROL), vs, want.encode(len), len, 1000)
        if (sent < 0 && len > 26) {
            // Some cameras report a newer UVC version than their probe block; retry with 1.0's.
            len = 26
            sent = c.controlTransfer(UvcRequest.TYPE_SET, UvcRequest.SET_CUR, UvcRequest.value(UvcRequest.VS_PROBE_CONTROL), vs, want.encode(len), len, 1000)
        }
        if (sent < 0) throw IOException("The camera refused the UVC probe (SET_CUR returned $sent)")
        val reply = ByteArray(len)
        val got = c.controlTransfer(UvcRequest.TYPE_GET, UvcRequest.GET_CUR, UvcRequest.value(UvcRequest.VS_PROBE_CONTROL), vs, reply, len, 1000)
        if (got < 26) throw IOException("The camera did not answer the UVC probe (GET_CUR returned $got)")
        val agreed = UvcStreamControl.decode(reply, got)
        val committed = c.controlTransfer(UvcRequest.TYPE_SET, UvcRequest.SET_CUR, UvcRequest.value(UvcRequest.VS_COMMIT_CONTROL), vs, agreed.encode(len), len, 1000)
        if (committed < 0) throw IOException("The camera refused the UVC commit (SET_CUR returned $committed)")
        return agreed
    }

    private fun expectedBytes(choice: UvcChoice): Int =
        if (choice.format.kind == UvcFormatKind.UNCOMPRESSED && choice.format.bitsPerPixel > 0) {
            choice.frame.width * choice.frame.height * choice.format.bitsPerPixel / 8
        } else {
            0
        }

    /** [waits] counts requestWait calls that timed out with nothing to read (normal between frames, a few a second at most). */
    data class Stats(val frames: Long, val dropped: Long, val badHeaders: Long, val bytes: Long, val reads: Long, val waits: Long, val errors: Long)

    companion object {
        private const val TAG = "FlipSpacesUvc"
        private const val MAX_PAYLOAD = 4 * 1024 * 1024
        private const val WAIT_MS = 250L
        private const val REAP_MS = 50L
        private const val MAX_ERROR_RUN = 20
        private const val ERROR_PAUSE_MS = 5L

        /** 1.6.9: isochronous transfers: 32 microframes each (4 ms at high speed), 8 queued. */
        private const val ISO_PACKETS = 32
        private const val ISO_URBS = 8

        /** The read loop not coming round for this long means requestWait is stuck (another app has the camera). */
        private const val STUCK_MS = 8000L

        const val STUCK_MESSAGE = "USB reads stopped returning for 8 s: another app may have the glasses camera (a USB camera app Android opened by itself). Close it and hands carry on."

        /** No first frame for this long: the camera never streamed. */
        private const val FIRST_FRAME_MS = 6000L

        /** No frame for this long after frames had come: the link is lost. */
        private const val STALL_MS = 2000L
    }
}

/** The stream had worked and then stopped: the glasses left USB or the link broke. Worth reconnecting. */
class UsbLinkLostException(message: String) : IOException(message)
