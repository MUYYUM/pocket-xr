package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.UiText
import com.hayeco.flipspaces.core.uvc.XrealEyeCamera

/**
 * 1.6.80.3-nettest1 (a Pixel 9 Pro on Android 17 with an XREAL One, USB 3318:0438, Reddit, 10 December 2026): the
 * windows turned with the head. Every one of 17 plug-ins listed only HID and audio on USB, no CDC NCM or ECM, so there
 * was no network for Android to bring up, and the status blamed Android. A working One (MrPopkorn's, issue 12) lists
 * NCM at #1 and ECM at #3, and GetUsbConfigAll (0xD2) reads "ncm 1, ecm 1".
 *
 * Why this One left them out is not known. This test build asks: with USB access it reads 0xD2 and, when ncm or ecm is
 * not on, sends SetUsbConfigAll with ncm, ecm and hid_ctrl on and "enable" ([XrealHidControl.networkOn]), the same
 * kind of set the XREAL Eye camera code already sends to the One series. Never to the Aura. Untested on any glasses.
 */
object OneNetworkSwitch {
    /** One try at most this often, so glasses that come back still without a network are not switched in a loop. */
    const val COOLDOWN_MS = 10 * 60_000L

    /** How long to wait for the glasses to come back on USB with a network after the set. */
    const val BACK_TIMEOUT_MS = 10_000L

    /** One series glasses on USB that list no CDC NCM or ECM interface, or null. Never the Aura. */
    fun glassesWithoutNetwork(usb: List<GlassesReport.Usb>): GlassesReport.Usb? =
        usb.firstOrNull { XrealEyeCamera.isOneSeries(it.vendorId, it.productId) && !HeadImuTransport.hasCdcNetwork(it.infos) }

    fun mayTry(lastTryMs: Long?, nowMs: Long): Boolean = lastTryMs == null || nowMs - lastTryMs >= COOLDOWN_MS

    enum class Decision { SEND, ALREADY_ON }

    /**
     * Whether to send the set, from GetUsbConfigAll's answer ([XrealHidControl.usbConfig], null when there was none).
     * Both on already: nothing is sent, the answer alone goes in the log.
     */
    fun decide(config: Map<String, Int>?): Decision =
        if (config != null && config["ncm"] == 1 && config["ecm"] == 1) Decision.ALREADY_ON else Decision.SEND
}

/** Where [HeadTrackingStatus.OneWithoutNetwork] got to. */
enum class OneNetworkStep { NEEDS_ACCESS, ALREADY_ON, NOT_BACK, FAILED }

/** The line for [step]; [detail] is the glasses' answer or the error. */
fun OneNetworkStep.text(detail: String): String = when (this) {
    OneNetworkStep.NEEDS_ACCESS -> UiText.get("spatial_head_one_net_access", "Pocket XR needs USB access to ask the glasses to turn their USB network on. Allow it in Android's prompt, or unplug the glasses and plug them in again to see the prompt again.")
    OneNetworkStep.ALREADY_ON -> UiText.format("spatial_head_one_net_already_on", "The glasses say their USB network is already on (%1\$s), yet they don't list it. Please send logs from the gear menu.", detail)
    OneNetworkStep.NOT_BACK -> UiText.format("spatial_head_one_net_not_back", "Pocket XR asked the glasses to turn their USB network on (%1\$s), but it hasn't appeared. Unplug the glasses, plug them in again and send logs from the gear menu.", detail)
    OneNetworkStep.FAILED -> UiText.format("spatial_head_one_net_failed", "Pocket XR could not ask the glasses to turn their USB network on (%1\$s). Please send logs from the gear menu.", detail)
}
