package com.hayeco.flipspaces

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.hayeco.flipspaces.core.Look
import com.hayeco.flipspaces.core.XrHost
import com.hayeco.flipspaces.pcscreen.PcScreenAddress
import com.hayeco.flipspaces.pcscreen.PcScreenFinder
import com.hayeco.flipspaces.pcscreen.PcScreenPick
import com.hayeco.flipspaces.pcscreen.PcScreenSlots
import com.hayeco.flipspaces.pcscreen.PcScreenStore
import com.hayeco.flipspaces.ui.FlipSpacesTheme

/**
 * Unreleased (Woodboah on Reddit, 29 Nov 2026: Pocket XR on an XREAL Aura puck found no glasses, its tutorial kept
 * asking for them to be plugged into a phone, and PC screens could only be opened with adb): Pocket XR's home on an
 * Android XR device itself ([XrHost]). The system there shows the glasses and makes each app a window, so this screen
 * offers what Pocket XR can do there: its PC screens, each opened as a window of its own the system places, with the
 * computer each is paired with. No glasses steps, no tour. "Phone layout" opens the trackpad and settings as on a phone.
 *
 * On a phone it is also where PC screens open without glasses (the phone screen's PC screens row), each full screen.
 */
class XrHomeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val androidXr = isAndroidXr(this)
        // Opened again after "Phone layout" (the phone screen's PC screens row): the icon opens this screen again.
        if (androidXr && phoneLayoutChosen(this)) choosePhoneLayout(this, false)
        Log.i(TAG, "XR home opened (${if (androidXr) "Android XR" else "a phone"}: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL})")
        setContent {
            FlipSpacesTheme {
                var slots by remember { mutableStateOf(readSlots()) }
                // Back from a PC screen (paired there, or forgotten): read again.
                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { slots = readSlots() }
                // Back from the wake relay's screen: read whether it is on again.
                var relayOn by remember { mutableStateOf(com.hayeco.flipspaces.pcscreen.WakeRelayService.isOn(this)) }
                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { relayOn = com.hayeco.flipspaces.pcscreen.WakeRelayService.isOn(this) }
                // Mike, 29 Nov 2026 (the puck): the computers found nearby, here on the home, each one tap away.
                var found by remember { mutableStateOf(emptyList<Pair<String, List<PcScreenFinder.Host>>>()) }
                val finder = remember { PcScreenFinder(this) { found = PcScreenPick.byPc(it) } }
                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { finder.start() }
                LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { finder.stop() }
                val computers = found.map { (name, instances) -> Computer(name, instances, pairedWith(instances)) }
                // Mike, 29 Nov 2026: the Android XR tour, by itself the first time, else from the home's Tour row.
                var touring by rememberSaveable { mutableStateOf(androidXr && com.hayeco.flipspaces.core.XrTour.opensByItself(tourSeen(this))) }
                XrHomeScreen(
                    androidXr = androidXr,
                    slots = slots,
                    computers = computers,
                    onComputer = { tapComputer(it, slots) },
                    onOpen = { openPcScreen(it) },
                    onOpenAll = { XrHost.openAll(slots).forEach { openPcScreen(it) } },
                    relayOn = relayOn,
                    onWakeRelay = { startActivity(Intent(this, com.hayeco.flipspaces.pcscreen.WakeRelayActivity::class.java)) },
                    onPcVr = { openPcVr() },
                    onGetMac = { openUrl(com.hayeco.flipspaces.core.XrTour.Computer.MAC.url) },
                    onGetWindows = { openUrl(com.hayeco.flipspaces.core.XrTour.Computer.WINDOWS.url) },
                    onGetLinux = { openUrl(com.hayeco.flipspaces.core.XrTour.Computer.LINUX.url) },
                    onSendLogs = { SendLogs.send(this, this) },
                    onTour = { touring = true },
                    onPhoneLayout = {
                        if (androidXr) choosePhoneLayout(this, true)
                        startActivity(Intent(this, TrackpadActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
                        if (androidXr) finish()
                    },
                    onOpenStreamHost = {
                        startActivity(
                            Intent(this, com.hayeco.flipspaces.streamout.OutHostActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                        )
                    },
                    onOpenStreamDisplay = {
                        startActivity(
                            Intent(this, com.hayeco.flipspaces.streamin.InDisplayActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                        )
                    },
                )
                if (touring) {
                    androidx.activity.compose.BackHandler { touring = false; setTourSeen(this) }
                    XrTourScreen(
                        computers = computers,
                        slots = slots,
                        onComputer = { tapComputer(it, slots) },
                        onOpenLink = { openUrl(it) },
                        onShareLink = { shareLink(it) },
                        onClose = {
                            touring = false
                            setTourSeen(this)
                        },
                    )
                }
            }
        }
    }

    private fun readSlots(): List<XrHost.Slot> = (0 until PcScreenSlots.COUNT).map { PcScreenStore.summary(this, it) }

    /** The PC screens saved with one of [instances]' addresses, in order. */
    private fun pairedWith(instances: List<PcScreenFinder.Host>): List<Int> {
        val mine = instances.mapNotNull { PcScreenAddress.parse(it.typed) }.toSet()
        return (0 until PcScreenSlots.COUNT).filter { PcScreenAddress.parse(PcScreenStore.addressOf(this, it)) in mine }
    }

    /** A computer tapped ([XrHost.tapComputer]): its PC screen opened, or the first free one set up with it. */
    private fun tapComputer(c: Computer, slots: List<XrHost.Slot>) {
        when (val tap = XrHost.tapComputer(slots, c.pairedWith)) {
            is XrHost.Tap.Open -> openPcScreen(tap.slot)
            is XrHost.Tap.SetUp -> {
                // The host this PC screen uses: one no other PC screen has (a computer runs one host per screen).
                val taken = (0 until PcScreenSlots.COUNT).filter { it != tap.slot }
                    .mapNotNull { PcScreenAddress.parse(PcScreenStore.addressOf(this, it)) }.toSet()
                val host = PcScreenPick.instanceFor(tap.slot, c.instances) { PcScreenAddress.parse(it.typed) !in taken }
                if (host == null) {
                    Toast.makeText(this, getString(R.string.xr_home_computer_busy, c.name), Toast.LENGTH_LONG).show()
                    return
                }
                Log.i(TAG, "XR home: ${c.name} tapped: PC screen ${tap.slot + 1} set up with ${host.typed}")
                openPcScreen(tap.slot, host.typed)
            }
            XrHost.Tap.Full -> Toast.makeText(this, getString(R.string.xr_home_all_taken), Toast.LENGTH_LONG).show()
        }
    }

    /**
     * PC screen [slot] as a window of its own: each PC screen activity has its own task affinity and process
     * ([PcScreenSlots]), so on Android XR each is a separate window, and one already open comes to the front.
     */
    private fun openPcScreen(slot: Int, choose: String? = null) {
        Log.i(TAG, "XR home: opens PC screen ${slot + 1}")
        try {
            val i = Intent().setClassName(packageName, PcScreenSlots.activity(slot)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (choose != null) com.hayeco.flipspaces.pcscreen.PcScreenChooseKey.put(this, i, choose)
            startActivity(i)
        } catch (e: RuntimeException) {
            Log.w(TAG, "XR home: PC screen ${slot + 1} did not open: ${e.message}")
        }
    }

    /** The computer app's link sent on (mail, messages, another device), to be opened on the computer. */
    /** PC VR in the full space (Android XR only): its own task, so the home stays as it was behind it. */
    private fun openPcVr() {
        Log.i(TAG, "XR home: PC VR")
        startActivity(Intent(this, com.hayeco.flipspaces.pcvr.PcVrXrActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun shareLink(url: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
        try {
            startActivity(Intent.createChooser(send, null))
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "XR home: nothing to send the link with")
        }
    }

    private fun tourSeen(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(TOUR_SEEN, false)

    private fun setTourSeen(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(TOUR_SEEN, true).apply()
        Log.i(TAG, "XR tour closed")
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "XR home: no browser for $url")
        }
    }

    companion object {
        private const val TAG = "FlipSpaces/XrHome"
        private const val PREFS = "xr_home"
        private const val PHONE_LAYOUT = "phone_layout"
        private const val TOUR_SEEN = "tour_seen"

        /** Whether this is an Android XR device ([XrHost.isAndroidXr]), such as the Aura's puck. */
        fun isAndroidXr(context: Context): Boolean = XrHost.isAndroidXr { context.packageManager.hasSystemFeature(it) }

        fun phoneLayoutChosen(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(PHONE_LAYOUT, false)

        fun choosePhoneLayout(context: Context, on: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(PHONE_LAYOUT, on).apply()
            Log.i(TAG, "XR home: phone layout ${if (on) "chosen" else "no longer chosen"}")
        }

        /** What the app's icon opens here ([XrHost.home]). */
        fun home(context: Context): XrHost.Home = XrHost.home(isAndroidXr(context), phoneLayoutChosen(context))
    }
}

/** A computer found nearby: its name, its hosts (one per screen it offers) and the PC screens paired with it. */
internal data class Computer(val name: String, val instances: List<PcScreenFinder.Host>, val pairedWith: List<Int>)

@Composable
private fun XrHomeScreen(
    androidXr: Boolean,
    slots: List<XrHost.Slot>,
    computers: List<Computer>,
    onComputer: (Computer) -> Unit,
    onOpen: (Int) -> Unit,
    onOpenAll: () -> Unit,
    relayOn: Boolean,
    onWakeRelay: () -> Unit,
    onPcVr: () -> Unit,
    onGetMac: () -> Unit,
    onGetWindows: () -> Unit,
    onGetLinux: () -> Unit,
    onSendLogs: () -> Unit,
    onTour: () -> Unit,
    onPhoneLayout: () -> Unit,
    onOpenStreamHost: () -> Unit = {},
    onOpenStreamDisplay: () -> Unit = {},
) {
    Scaffold { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            item {
                Column(Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(painterResource(R.drawable.ic_launcher), contentDescription = null, modifier = Modifier.size(56.dp))
                        Spacer(Modifier.width(14.dp))
                        Text(
                            stringResource(if (androidXr) R.string.xr_home_title else R.string.xr_home_title_phone),
                            style = MaterialTheme.typography.headlineMedium,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        stringResource(if (androidXr) R.string.xr_home_intro else R.string.xr_home_intro_phone),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                Button(
                    onClick = onOpenAll,
                    modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth().height(56.dp),
                    shape = RoundedCornerShape(28.dp),
                ) {
                    Text(stringResource(if (slots.any { it is XrHost.Slot.Ready }) R.string.xr_home_open_all else R.string.xr_home_set_up_first))
                }
            }
            // Unreleased (1 Dec 2026): PC VR, SteamVR from the PC in the full space, on Android XR only.
            if (androidXr) item {
                XrCard { XrNavRow(stringResource(R.string.sys_pcvr_name), stringResource(R.string.xr_home_pcvr_detail), onPcVr) }
            }
            item { XrSection(stringResource(R.string.xr_home_nearby)) }
            item {
                XrCard {
                    if (computers.isEmpty()) {
                        Text(
                            stringResource(R.string.xr_home_nearby_none),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                    computers.forEachIndexed { i, c ->
                        if (i > 0) HorizontalDivider(color = Color(Look.RIM), modifier = Modifier.padding(horizontal = 16.dp))
                        val on = c.pairedWith.firstOrNull()
                        val detail = when (on) {
                            null -> stringResource(R.string.xr_home_computer_tap)
                            0 -> stringResource(R.string.xr_home_computer_on_1)
                            else -> stringResource(R.string.xr_home_computer_on_n, on + 1)
                        }
                        XrNavRow(c.name, detail) { onComputer(c) }
                    }
                }
            }
            item { XrSection(stringResource(R.string.xr_home_pc_screens)) }
            item {
                XrCard {
                    slots.forEachIndexed { i, slot ->
                        if (i > 0) HorizontalDivider(color = Color(Look.RIM), modifier = Modifier.padding(horizontal = 16.dp))
                        SlotRow(i, slot) { onOpen(i) }
                    }
                }
            }
            // Unreleased (Mike, 13 Dec 2026: the PC wake relay was hard to find in the trackpad Menu's Help and more): here
            // with the PC screens it serves, where a phone left at home reaches it without glasses too. Whether it is on,
            // what it does and why to keep it on.
            item {
                XrCard {
                    XrNavRow(
                        stringResource(R.string.wake_relay_title),
                        stringResource(if (relayOn) R.string.wake_relay_status_on else R.string.wake_relay_status_off) + " " +
                            stringResource(R.string.wake_relay_why),
                        onWakeRelay,
                    )
                }
            }
            item { XrSection(stringResource(R.string.xr_home_computer_title)) }
            item {
                XrCard {
                    Column(Modifier.padding(16.dp)) {
                        Text(stringResource(R.string.xr_home_computer_help), style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = onGetMac,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(20.dp),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                            ) { Text(stringResource(R.string.xr_home_get_mac), maxLines = 1) }
                            OutlinedButton(
                                onClick = onGetWindows,
                                modifier = Modifier.weight(1.15f),
                                shape = RoundedCornerShape(20.dp),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                            ) { Text(stringResource(R.string.xr_home_get_windows), maxLines = 1) }
                            OutlinedButton(
                                onClick = onGetLinux,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(20.dp),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                            ) { Text(stringResource(R.string.xr_home_get_linux), maxLines = 1) }
                        }
                    }
                }
            }
            item { XrSection(stringResource(R.string.xr_home_more)) }
            item {
                XrCard {
                    if (androidXr) {
                        XrNavRow(stringResource(R.string.xr_home_tour), stringResource(R.string.xr_home_tour_detail), onTour)
                        HorizontalDivider(color = Color(Look.RIM), modifier = Modifier.padding(horizontal = 16.dp))
                    }
                    XrNavRow(com.hayeco.flipspaces.core.LogBundle.BUTTON, com.hayeco.flipspaces.core.LogBundle.WHAT_IS_SENT, onSendLogs)
                    // Mike, 29 Nov 2026 (the puck): no Phone layout on Android XR, where the trackpad has no use; a phone
                    // keeps its way back to the trackpad.
                    if (!androidXr) {
                        HorizontalDivider(color = Color(Look.RIM), modifier = Modifier.padding(horizontal = 16.dp))
                        XrNavRow(stringResource(R.string.home_open_trackpad), stringResource(R.string.xr_home_trackpad_detail), onPhoneLayout)
                        HorizontalDivider(color = Color(Look.RIM), modifier = Modifier.padding(horizontal = 16.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            val context = androidx.compose.ui.platform.LocalContext.current
                            OutlinedButton(
                                onClick = onPhoneLayout,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(20.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                            ) {
                                Text("空间桌面", maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = {
                                    context.startActivity(
                                        Intent(context, DesktopModeActivity::class.java)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                                    )
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(20.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                            ) {
                                Text("桌面DeX", maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = onOpenStreamHost,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(20.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                            ) {
                                Text("串流主机", maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = onOpenStreamDisplay,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(20.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                            ) {
                                Text("串流显示", maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SlotRow(index: Int, slot: XrHost.Slot, onOpen: () -> Unit) {
    val title = if (index == 0) stringResource(R.string.pc_screen_tile) else stringResource(R.string.pc_screen_tile_n, index + 1)
    val detail = when (slot) {
        is XrHost.Slot.Ready -> stringResource(R.string.xr_home_slot_ready, slot.name)
        is XrHost.Slot.Unpaired -> stringResource(R.string.xr_home_slot_unpaired, slot.address)
        XrHost.Slot.Empty -> stringResource(R.string.xr_home_slot_empty)
    }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = if (slot is XrHost.Slot.Ready) Color(Look.ACCENT) else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        OutlinedButton(onClick = onOpen, shape = RoundedCornerShape(20.dp)) { Text(stringResource(R.string.xr_home_open)) }
    }
}

@Composable
private fun XrCard(content: @Composable () -> Unit) {
    Card(
        Modifier.widthIn(max = 720.dp).fillMaxWidth(),
        shape = RoundedCornerShape(Look.RADIUS_L.dp),
        colors = CardDefaults.cardColors(containerColor = Color(Look.CARD)),
        border = BorderStroke(1.dp, Color(Look.RIM)),
    ) { Column { content() } }
}

@Composable
private fun XrSection(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(top = 6.dp),
    )
}

@Composable
private fun XrNavRow(title: String, detail: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
