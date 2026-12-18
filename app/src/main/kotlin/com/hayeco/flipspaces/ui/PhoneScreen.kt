package com.hayeco.flipspaces.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.IconButton
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.hayeco.flipspaces.R
import com.hayeco.flipspaces.core.AppEntry
import com.hayeco.flipspaces.core.ContentMode
import com.hayeco.flipspaces.core.GlassesState
import com.hayeco.flipspaces.core.HostingAssessment
import com.hayeco.flipspaces.core.HostingAssessor
import com.hayeco.flipspaces.core.Look
import com.hayeco.flipspaces.core.SettingsTarget
import com.hayeco.flipspaces.core.spatial.FlatBanner
import com.hayeco.flipspaces.core.spatial.FlatFix
import kotlin.math.roundToInt

/*
 * 0.5.87 (Pocket XR; Mike: "do those now", the phone's settings screens of the redesign): the app's home on the phone. It was a
 * long engineering list (the window slot map, adb commands, every app with its package name). Now:
 * the name and icon with the glasses' status and the two things done here (open the trackpad, show Pocket XR on the
 * glasses); a settings list; and everything for setting up or debugging under Advanced, closed until opened. Cards are the
 * tokens' glass with a hairline rim ([Look]).
 */
@Composable
fun PhoneScreen(
    glasses: GlassesState,
    hosting: HostingAssessment?,
    settingsTarget: SettingsTarget?,
    apps: List<AppEntry>,
    query: String,
    message: String?,
    banner: FlatBanner?,
    onFix: (FlatFix) -> Unit,
    iconLoader: IconLoader,
    onQueryChange: (String) -> Unit,
    onMessageShown: () -> Unit,
    onOpenHome: () -> Unit,
    onOpenSettings: (SettingsTarget) -> Unit,
    onRetry: () -> Unit,
    onLaunch: (AppEntry) -> Unit,
    onOpenHands: () -> Unit,
    onOpenTrackpad: () -> Unit,
    onOpenTrackpadSettings: () -> Unit,
    onOpenSpatial: () -> Unit,
    onOpenHeadTracking: () -> Unit,
    onGlassesReport: () -> Unit,
    onSendLogs: () -> Unit = {},
    onGlassesCheck: () -> Unit = {},
    onOpenTour: () -> Unit = {},
    onOpenPcScreens: () -> Unit = {},
    onOpenStreamHost: () -> Unit = {},
    onOpenStreamDisplay: () -> Unit = {},
    onOpenWallpaper: () -> Unit = {},
) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        if (message != null) {
            snackbar.showSnackbar(message)
            onMessageShown()
        }
    }
    var advanced by rememberSaveable { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    // 1.6.41: the keyboard closed with Back lets go of the app search too, so its cursor does not stay.
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    val keyboardShown = WindowInsets.isImeVisible
    var keyboardWasShown by remember { mutableStateOf(false) }
    LaunchedEffect(keyboardShown) {
        if (keyboardWasShown && !keyboardShown) focusManager.clearFocus()
        keyboardWasShown = keyboardShown
    }
    val connected = glasses is GlassesState.Connected
    // 0.5.97: the in-app update check ([com.hayeco.flipspaces.UpdateChecker]).
    val context = androidx.compose.ui.platform.LocalContext.current
    // 1.1.15: the banner, unless put off with Later until the next version.
    val update by com.hayeco.flipspaces.UpdateChecker.banner.collectAsState()
    var checkUpdates by remember { mutableStateOf(com.hayeco.flipspaces.UpdateChecker.enabled(context)) }
    val updateStatus by com.hayeco.flipspaces.UpdateChecker.status.collectAsState()
    // 1.1.14 (a tester asked for a way to turn head tracking on and off): saved, applied at once.
    var headTracking by remember { mutableStateOf(com.hayeco.flipspaces.spatial.SpaceStore(context).headTracking) }
    var recentreFollowsTilt by remember { mutableStateOf(com.hayeco.flipspaces.spatial.SpaceStore(context).recentreFollowsTilt) }
    // 1.4.0: Steady mode in 6DoF, shown for the glasses that can hold it: the Aura, and 1.4.1 the One series with the
    // XREAL Eye on, where the user turns 6DoF on in the glasses' menu.
    var steadySixDof by remember { mutableStateOf(com.hayeco.flipspaces.spatial.SpaceStore(context).steadySixDof) }
    val glassesModel = remember { com.hayeco.flipspaces.spatial.SpaceStore(context).model }
    val sixDofGlasses = remember {
        com.hayeco.flipspaces.core.spatial.SteadyMode.sixDofOn(glassesModel, com.hayeco.flipspaces.core.spatial.XrealEye.seen(glassesModel, com.hayeco.flipspaces.spatial.GlassesUsbList.read(context)))
    }
    val sixDofByUser = !com.hayeco.flipspaces.core.spatial.SteadyMode.appAnchor(glassesModel)
    // 1.6.70: whether to show [DesktopModeOffCard] this visit (it stays once shown, to say what came of turning off).
    val desktopModeCard = remember {
        !com.hayeco.flipspaces.platform.WindowingProbe.dexInstalled(context) && com.hayeco.flipspaces.platform.WindowingProbe.desktopModeOn(context)
    }
    // Steady mode's Screen gap (a user on Windows asked for it), for the glasses that get Steady mode.
    val steadyGlasses = com.hayeco.flipspaces.core.spatial.SteadyMode.offeredOn(glassesModel)
    var steadyGap by remember { mutableStateOf(com.hayeco.flipspaces.spatial.SpaceStore(context).steadyScreenGap) }
    // 1.6.20: how many windows the Space holds.
    var maxWindows by remember { mutableStateOf(com.hayeco.flipspaces.spatial.SpaceStore(context).maxWindows) }
    // Unreleased (built-in helper, stage 2): the helper is the default backend, so its setup is a row here with its state,
    // read again each time this screen comes back (from the setup screen, or after a restart stopped the helper).
    val helperStatus by com.hayeco.flipspaces.platform.helper.BuiltInShell.statusFlow.collectAsState()
    var usingHelper by remember { mutableStateOf(com.hayeco.flipspaces.platform.ShellAccess.builtIn(context)) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        com.hayeco.flipspaces.platform.helper.BuiltInShell.refresh(context)
        usingHelper = com.hayeco.flipspaces.platform.ShellAccess.builtIn(context)
        onPauseOrDispose { }
    }
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 1.1.15: a newer version first on the screen, with Update and Later.
            update?.let { u ->
                item {
                    GlassCard(container = Color(Look.GLASS_RAISED)) {
                        Column(Modifier.padding(16.dp)) {
                            Text(com.hayeco.flipspaces.core.UpdateCheck.bannerLine(u.version), style = MaterialTheme.typography.titleMedium)
                            u.notes.lineSequence().map { it.trim().trimStart('#', '*', '-').trim() }.firstOrNull { it.isNotEmpty() }?.let {
                                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(onClick = { com.hayeco.flipspaces.UpdateChecker.open(context, u) }, shape = RoundedCornerShape(22.dp)) { Text(stringResource(R.string.home_update)) }
                                OutlinedButton(onClick = { com.hayeco.flipspaces.UpdateChecker.later(context) }, shape = RoundedCornerShape(22.dp)) { Text(stringResource(R.string.home_later)) }
                            }
                        }
                    }
                }
            }
            item { Header(connected) }
            // 1.6.80 (a vivo X300 Ultra in Russian: text past the frames' edges): at least 52 dp tall rather than exactly, so
            // a longer label or a larger font size wraps inside the button instead of being cut at its edges.
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min)) {
                    Button(onClick = onOpenTrackpad, modifier = Modifier.weight(1f).heightIn(min = 52.dp).fillMaxHeight(), shape = RoundedCornerShape(26.dp)) { Text(stringResource(R.string.home_open_trackpad), textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
                    if (connected) {
                        OutlinedButton(onClick = onOpenHome, modifier = Modifier.weight(1f).heightIn(min = 52.dp).fillMaxHeight(), shape = RoundedCornerShape(26.dp)) { Text(stringResource(R.string.home_show_on_glasses), textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
                    }
                }
            }
            // 1.1.11: not on a copy from Google Play or F-Droid, which bring their own updates. 1.1.15: the version and Check
            // for updates moved here from the end of the settings list, where few found them.
            if (com.hayeco.flipspaces.UpdateChecker.offered(context)) {
                item {
                    GlassCard {
                        ToggleRow(stringResource(R.string.home_check_for_updates), stringResource(R.string.home_version_line, com.hayeco.flipspaces.UpdateChecker.installed, updateLine(context, checkUpdates, updateStatus)), checkUpdates) {
                            checkUpdates = it
                            com.hayeco.flipspaces.UpdateChecker.setEnabled(context, it)
                        }
                        if (checkUpdates && updateStatus?.result != com.hayeco.flipspaces.UpdateChecker.Result.CHECKING) {
                            TextButton(
                                onClick = { com.hayeco.flipspaces.UpdateChecker.checkIfDue(context, force = true) },
                                modifier = Modifier.padding(start = 8.dp, bottom = 4.dp),
                            ) { Text(stringResource(R.string.home_check_now)) }
                        }
                    }
                }
            } else {
                // 1.6.50 (Crr66, 30 Nov 2026: "Playstore says its 48 but in the app I can't see a version number"): a copy
                // whose updates come from its store still says its version, without the update switch.
                item {
                    Text(
                        stringResource(R.string.home_version_line, com.hayeco.flipspaces.UpdateChecker.installed, "").trim(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
            banner?.let { b -> item { FlatBannerCard(b, onFix) } }
            item { GlassesCard(glasses, hosting) }
            if (hosting?.mode == ContentMode.MIRROR) {
                item { MirrorCard(hosting, settingsTarget, onOpenSettings, onRetry) }
            }
            // 1.6.70 (an XREAL 1S on a Beam Pro lost the Beam Pro's own casting after Turn on with Shizuku): while desktop
            // mode on external displays is on, a phone without DeX says so here, with a way to turn it off.
            if (desktopModeCard) item { DesktopModeOffCard(context) }
            item { SectionTitle(stringResource(R.string.home_settings)) }
            item {
                GlassCard {
                    // 0.5.101 (Mike: each settings screen only what is needed, each with a reset): Track two hands is
                    // on the Hands screen only (1.6.2: Calibrate hand aim is gone); Trackpad opens the trackpad's own Menu, where its
                    // settings are, instead of repeating the Open trackpad button.
                    // 1.5.0: the tour first, where someone looking for help looks.
                    NavRow(stringResource(R.string.tour_row), stringResource(R.string.tour_row_detail), onOpenTour)
                    RowDivider()
                    // 1.6.75 (Mike: wallpapers far easier to find): second, under the tour, rather than a card deep in
                    // Spatial windows.
                    NavRow(stringResource(R.string.wallpaper_title), stringResource(R.string.find_wallpaper_detail), onOpenWallpaper)
                    RowDivider()
                    // Unreleased (Woodboah): PC screens without glasses, and on an Android XR device its home.
                    NavRow(stringResource(R.string.home_pc_screens), stringResource(R.string.home_pc_screens_detail), onOpenPcScreens)
                    RowDivider()
                    // Unreleased (built-in helper, stage 2): the detail names the helper, not Shizuku, while the helper is in use.
                    NavRow(
                        stringResource(R.string.home_spatial_windows),
                        stringResource(if (usingHelper) R.string.home_spatial_windows_detail_helper else R.string.home_spatial_windows_detail),
                        onOpenSpatial,
                    )
                    RowDivider()
                    // Unreleased (built-in helper, stage 2): under Spatial windows, which need it.
                    NavRow(
                        stringResource(R.string.home_shell_helper),
                        stringResource(
                            if (!usingHelper) R.string.home_shell_helper_shizuku
                            else when (helperStatus) {
                                com.hayeco.flipspaces.core.shell.HelperStatus.RUNNING -> R.string.home_shell_helper_running
                                com.hayeco.flipspaces.core.shell.HelperStatus.STARTING -> R.string.home_shell_helper_starting
                                com.hayeco.flipspaces.core.shell.HelperStatus.STOPPED -> R.string.home_shell_helper_stopped
                                com.hayeco.flipspaces.core.shell.HelperStatus.NOT_PAIRED -> R.string.home_shell_helper_not_set_up
                            },
                        ),
                    ) {
                        context.startActivity(android.content.Intent(context, com.hayeco.flipspaces.platform.helper.ShellHelperActivity::class.java))
                    }
                    RowDivider()
                    NavRow(stringResource(R.string.home_stream_host), stringResource(R.string.home_stream_host_detail), onOpenStreamHost)
                    RowDivider()
                    NavRow(stringResource(R.string.home_stream_display), stringResource(R.string.home_stream_display_detail), onOpenStreamDisplay)
                    RowDivider()
                    ToggleRow(
                        stringResource(R.string.home_head_tracking),
                        if (headTracking) stringResource(R.string.home_head_tracking_on) else stringResource(R.string.home_head_tracking_off),
                        headTracking,
                    ) {
                        headTracking = it
                        com.hayeco.flipspaces.spatial.HeadTracker.setEnabled(context, it)
                    }
                    RowDivider()
                    // 1.2.13 (Discussion #81): a recenter lying back or looking down puts the windows where you look.
                    ToggleRow(
                        stringResource(R.string.home_recenter_tilt),
                        if (recentreFollowsTilt) stringResource(R.string.home_recenter_tilt_on) else stringResource(R.string.home_recenter_tilt_off),
                        recentreFollowsTilt,
                    ) {
                        recentreFollowsTilt = it
                        com.hayeco.flipspaces.spatial.HeadTracker.setRecentreFollowsTilt(context, it)
                    }
                    RowDivider()
                    if (sixDofGlasses) {
                        // 1.4.0 (docs/6DOF-PLAN.md): the Aura's Spatial Anchor holds the Steady mode screen in 6DoF.
                        ToggleRow(
                            stringResource(R.string.home_steady_6dof),
                            when {
                                !steadySixDof -> stringResource(R.string.home_steady_6dof_off)
                                sixDofByUser -> stringResource(R.string.home_steady_6dof_on_user)
                                else -> stringResource(R.string.home_steady_6dof_on)
                            },
                            steadySixDof,
                        ) {
                            steadySixDof = it
                            com.hayeco.flipspaces.spatial.SpaceStore(context).steadySixDof = it
                        }
                        RowDivider()
                    }
                    if (steadyGlasses) {
                        // The gap between the windows Steady mode lines up; a running Space arranges them again at once.
                        SliderRow(
                            stringResource(R.string.home_steady_screen_gap),
                            stringResource(R.string.home_steady_screen_gap_detail),
                            steadyGap,
                            com.hayeco.flipspaces.core.spatial.SteadyArrange.MIN_GAP..com.hayeco.flipspaces.core.spatial.SteadyArrange.MAX_GAP,
                            STEADY_GAP_STEPS,
                        ) {
                            val gap = steadyGapStep(it)
                            if (gap != steadyGap) {
                                steadyGap = gap
                                com.hayeco.flipspaces.spatial.SpaceStore(context).steadyScreenGap = gap
                                com.hayeco.flipspaces.spatial.SpaceSession.send(com.hayeco.flipspaces.spatial.SpaceCommand.SettingsChanged)
                            }
                        }
                        RowDivider()
                    }
                    // 1.6.20 (a Reddit user with an S26 Ultra asked for more than three PC screens): 6 to 12 windows.
                    SliderRow(
                        stringResource(R.string.home_max_windows, maxWindows),
                        stringResource(R.string.home_max_windows_detail),
                        maxWindows.toFloat(),
                        com.hayeco.flipspaces.core.spatial.PanelLimits.MAX_PANELS.toFloat()..com.hayeco.flipspaces.core.spatial.PanelLimits.MOST_PANELS.toFloat(),
                        com.hayeco.flipspaces.core.spatial.PanelLimits.MOST_PANELS - com.hayeco.flipspaces.core.spatial.PanelLimits.MAX_PANELS - 1,
                    ) {
                        val n = kotlin.math.round(it).toInt()
                        if (n != maxWindows) {
                            maxWindows = n
                            com.hayeco.flipspaces.spatial.SpaceStore(context).maxWindows = n
                            com.hayeco.flipspaces.core.spatial.PanelLimits.maxPanels = n
                            com.hayeco.flipspaces.spatial.SpaceSession.send(com.hayeco.flipspaces.spatial.SpaceCommand.SettingsChanged)
                        }
                    }
                    RowDivider()
                    // 1.1.16 (issue 12): the settings these glasses need and the head turn check, at any time.
                    NavRow(stringResource(R.string.home_glasses_setup_check), stringResource(R.string.home_glasses_setup_check_detail), onGlassesCheck)
                    RowDivider()
                    NavRow(stringResource(R.string.home_hands), stringResource(R.string.home_hands_detail), onOpenHands)
                    RowDivider()
                    NavRow(stringResource(R.string.home_trackpad), stringResource(R.string.home_trackpad_detail), onOpenTrackpadSettings)
                    // 1.1.14: the logs to Mike by email, the one line saying what goes.
                    RowDivider()
                    NavRow(com.hayeco.flipspaces.core.LogBundle.BUTTON, com.hayeco.flipspaces.core.LogBundle.WHAT_IS_SENT, onSendLogs)
                }
            }
            item {
                Row(
                    Modifier.fillMaxWidth().clickable { if (advanced) focusManager.clearFocus(); advanced = !advanced }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.home_advanced), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                    Text(if (advanced) stringResource(R.string.home_hide) else stringResource(R.string.home_show), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
            }
            if (advanced) {
                item {
                    GlassCard {
                        NavRow(stringResource(R.string.home_head_tracking_diagnostics), stringResource(R.string.home_head_tracking_diagnostics_detail), onOpenHeadTracking)
                        RowDivider()
                        // 0.5.102 (Mike): from the trackpad's Menu to here.
                        NavRow(stringResource(R.string.home_glasses_report), stringResource(R.string.home_glasses_report_detail), onGlassesReport)
                    }
                }
                // 0.5.101 (Mike): the freeform setup card is gone (it asked for adb settings only the old flat DeX windows
                // used, so it said "incomplete" while the Space worked), and so is the window slots card (DeX windows'
                // slots; windows are placed and arranged in the Space).
                // 1.6.41 (Crr66: the field read as "Open an app on the glasses", worked as a filter, and kept its cursor
                // blinking until Pocket XR was closed): the section's title above, the field named as a search, and Done,
                // the clear button or hiding Advanced let go of it.
                item { Column {
                    Text(
                        stringResource(R.string.home_open_app_on_glasses),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
                    )
                    OutlinedTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        label = { Text(stringResource(R.string.space_launcher_search_apps)) },
                        trailingIcon = if (query.isEmpty()) null else {
                            {
                                IconButton(onClick = { onQueryChange(""); focusManager.clearFocus() }) {
                                    Text("✕", style = MaterialTheme.typography.titleMedium)
                                }
                            }
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                    )
                } }
                items(apps, key = { it.key }) { app ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onLaunch(app) }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppIcon(app, 40.dp, iconLoader)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(app.label, style = MaterialTheme.typography.bodyLarge)
                            Text(app.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            // 1.1.15: the Ko-fi card that sat here is now the first row of the trackpad's Menu.
        }
    }
}

@Composable
private fun Header(connected: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 4.dp)) {
        Image(painterResource(R.drawable.ic_launcher), contentDescription = null, modifier = Modifier.size(56.dp))
        Spacer(Modifier.width(14.dp))
        Column {
            Text("Pocket XR", style = MaterialTheme.typography.headlineMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(if (connected) Color(Look.ACCENT) else Color(Look.INK_3))
                Spacer(Modifier.width(6.dp))
                Text(
                    if (connected) stringResource(R.string.home_glasses_connected) else stringResource(R.string.home_plug_in_to_begin),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun StatusDot(color: Color) {
    androidx.compose.foundation.Canvas(Modifier.size(8.dp)) { drawCircle(color) }
}

/** 0.5.87: the tokens' card (Look.CARD) with the hairline rim (Look.RIM). */
@Composable
private fun GlassCard(container: Color = Color(Look.CARD), content: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(Look.RADIUS_L.dp),
        colors = CardDefaults.cardColors(containerColor = container),
        border = BorderStroke(1.dp, Color(Look.RIM)),
    ) {
        Column { content() }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun RowDivider() = HorizontalDivider(color = Color(Look.RIM), modifier = Modifier.padding(horizontal = 16.dp))

@Composable
private fun NavRow(title: String, detail: String, onClick: () -> Unit) {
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

@Composable
private fun ToggleRow(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** A setting with a slider under its title and note, laid out like [ToggleRow]. */
@Composable
private fun SliderRow(title: String, detail: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Slider(value = value, onValueChange = onChange, valueRange = range, steps = steps)
    }
}

/** Screen gap's slider stops between 0 and 0.10, every 0.01. */
internal const val STEADY_GAP_STEPS = 9

/** The slider's position [value] as a Screen gap on its 0.01 stops. */
internal fun steadyGapStep(value: Float): Float =
    com.hayeco.flipspaces.core.spatial.SteadyArrange.clampGap((value * 100f).roundToInt() / 100f)

/** Why the glasses show the flat DeX home instead of the Space, with the one-tap fix. Shared with the glasses home. */
@Composable
fun FlatBannerCard(banner: FlatBanner, onFix: (FlatFix) -> Unit, modifier: Modifier = Modifier) {
    Card(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(Look.RADIUS_L.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(banner.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onErrorContainer)
            Text(banner.reason, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
            banner.fix?.let { fix -> OutlinedButton(onClick = { onFix(fix) }) { Text(fix.buttonLabel) } }
        }
    }
}

@Composable
private fun GlassesCard(glasses: GlassesState, hosting: HostingAssessment?) {
    GlassCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when (glasses) {
                is GlassesState.Connected -> {
                    Text(glasses.display.kindLabel, style = MaterialTheme.typography.titleMedium)
                    Text(glasses.display.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    hosting?.let { Text(stringResource(R.string.home_mode_line, it.mode.label), style = MaterialTheme.typography.bodyMedium) }
                    if (hosting?.dexOwnsDisplay == true) {
                        Text(stringResource(R.string.home_dex_owns_display), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                is GlassesState.NotConnected -> {
                    Text(stringResource(R.string.home_no_glasses_yet), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.home_no_glasses_help),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun MirrorCard(
    hosting: HostingAssessment,
    settingsTarget: SettingsTarget?,
    onOpenSettings: (SettingsTarget) -> Unit,
    onRetry: () -> Unit,
) {
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(Look.RADIUS_L.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.home_mirroring_title), style = MaterialTheme.typography.titleMedium)
            val context = androidx.compose.ui.platform.LocalContext.current
            val dex = androidx.compose.runtime.remember { com.hayeco.flipspaces.platform.WindowingProbe.dexInstalled(context) }
            Text(HostingAssessor.mirrorMessage(dex), style = MaterialTheme.typography.bodyMedium)
            hosting.lastError?.let {
                Text(stringResource(R.string.home_android_said_label), style = MaterialTheme.typography.bodySmall)
                SelectionContainer {
                    Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
            }
            settingsTarget?.let { target ->
                Text(target.hint, style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { onOpenSettings(target) }) { Text(target.buttonLabel) }
            }
            // 1.5.4: phones without DeX may hide those switches (a vivo V2562 does). Pocket XR can write the same settings
            // itself through Shizuku, as adb would.
            if (!dex) ShizukuDesktopRow(context)
            TextButton(onClick = onRetry) { Text(stringResource(R.string.home_try_again)) }
        }
    }
}

/** 1.5.4: "Turn on with Shizuku" for the external display settings, and what came of it. */
@Composable
private fun ShizukuDesktopRow(context: android.content.Context) {
    var busy by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<String?>(null) }
    // Unreleased (built-in helper, stage 2): DesktopModeSetter goes through whichever backend is in use, so the words
    // name the Pocket XR helper while it is the one.
    val helper = remember { com.hayeco.flipspaces.platform.ShellAccess.builtIn(context) }
    Text(stringResource(if (helper) R.string.home_desktop_shizuku_note_helper else R.string.home_desktop_shizuku_note), style = MaterialTheme.typography.bodySmall)
    // 1.6.70: said before the button, since the settings stay on through restarts.
    Text(stringResource(R.string.home_desktop_shizuku_casting), style = MaterialTheme.typography.bodySmall)
    Button(
        enabled = !busy,
        onClick = {
            busy = true
            said = context.getString(R.string.home_desktop_shizuku_working)
            val main = android.os.Handler(android.os.Looper.getMainLooper())
            Thread {
                val result = com.hayeco.flipspaces.platform.DesktopModeSetter.turnOn(context.applicationContext)
                val text = when (result) {
                    com.hayeco.flipspaces.platform.DesktopModeSetter.Result.NoShizuku -> context.getString(if (helper) R.string.home_desktop_shizuku_not_running_helper else R.string.home_desktop_shizuku_not_running)
                    com.hayeco.flipspaces.platform.DesktopModeSetter.Result.NeedsPermission -> context.getString(if (helper) R.string.home_desktop_shizuku_permission_helper else R.string.home_desktop_shizuku_permission)
                    com.hayeco.flipspaces.platform.DesktopModeSetter.Result.AlreadyOn -> context.getString(R.string.home_desktop_shizuku_already)
                    is com.hayeco.flipspaces.platform.DesktopModeSetter.Result.TurnedOn -> context.getString(R.string.home_desktop_shizuku_done)
                    is com.hayeco.flipspaces.platform.DesktopModeSetter.Result.Failed -> context.getString(R.string.home_desktop_shizuku_failed, result.why)
                }
                main.post {
                    said = text
                    busy = false
                }
            }.start()
        },
    ) { Text(stringResource(if (helper) R.string.home_desktop_shizuku_button_helper else R.string.home_desktop_shizuku_button)) }
    said?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}

/**
 * 1.6.70: shown on a phone without DeX while desktop mode on external displays is on (Turn on with Shizuku, Developer
 * options or adb). That mode stays on through restarts and stops the phone's own casting to the glasses, as on a Beam
 * Pro; Turn off puts it and the other two settings back through Shizuku ([com.hayeco.flipspaces.platform.DesktopModeSetter.turnOff]).
 * Stays after turning off, to say what came of it.
 */
@Composable
private fun DesktopModeOffCard(context: android.content.Context) {
    var on by remember { mutableStateOf(com.hayeco.flipspaces.platform.WindowingProbe.desktopModeOn(context)) }
    var busy by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<String?>(null) }
    // Unreleased (built-in helper, stage 2): turning it off goes through the helper while it is in use; say so.
    val helper = remember { com.hayeco.flipspaces.platform.ShellAccess.builtIn(context) }
    GlassCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (on) {
                Text(stringResource(R.string.home_desktop_mode_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(if (helper) R.string.home_desktop_mode_on_helper else R.string.home_desktop_mode_on), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        said = context.getString(R.string.home_desktop_mode_working)
                        val main = android.os.Handler(android.os.Looper.getMainLooper())
                        Thread {
                            val result = com.hayeco.flipspaces.platform.DesktopModeSetter.turnOff(context.applicationContext)
                            val text = when (result) {
                                com.hayeco.flipspaces.platform.DesktopModeSetter.Result.NoShizuku -> context.getString(if (helper) R.string.home_desktop_shizuku_not_running_helper else R.string.home_desktop_shizuku_not_running)
                                com.hayeco.flipspaces.platform.DesktopModeSetter.Result.NeedsPermission -> context.getString(if (helper) R.string.home_desktop_shizuku_permission_helper else R.string.home_desktop_shizuku_permission)
                                com.hayeco.flipspaces.platform.DesktopModeSetter.Result.AlreadyOn,
                                is com.hayeco.flipspaces.platform.DesktopModeSetter.Result.TurnedOn -> context.getString(R.string.home_desktop_mode_off_done)
                                is com.hayeco.flipspaces.platform.DesktopModeSetter.Result.Failed -> context.getString(R.string.home_desktop_shizuku_failed, result.why)
                            }
                            main.post {
                                said = text
                                busy = false
                                on = com.hayeco.flipspaces.platform.WindowingProbe.desktopModeOn(context)
                            }
                        }.start()
                    },
                ) { Text(stringResource(if (helper) R.string.home_desktop_mode_off_button_helper else R.string.home_desktop_mode_off_button)) }
            }
            said?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

/** 0.5.101: the update check's line:what the last check found and when, or that it is off. */
private fun updateLine(context: android.content.Context, on: Boolean, status: com.hayeco.flipspaces.UpdateChecker.Status?): String {
    if (!on) return context.getString(R.string.home_update_off)
    val s = status ?: return context.getString(R.string.home_update_every_12h)
    val now = System.currentTimeMillis()
    val ago = if (now - s.atMs < 60_000L) context.getString(R.string.home_just_now) else android.text.format.DateUtils.getRelativeTimeSpanString(s.atMs, now, android.text.format.DateUtils.MINUTE_IN_MILLIS).toString()
    return when (s.result) {
        com.hayeco.flipspaces.UpdateChecker.Result.CHECKING -> context.getString(R.string.home_update_checking)
        com.hayeco.flipspaces.UpdateChecker.Result.UP_TO_DATE -> context.getString(R.string.home_update_up_to_date, ago)
        com.hayeco.flipspaces.UpdateChecker.Result.AVAILABLE -> context.getString(R.string.home_update_available, ago)
        com.hayeco.flipspaces.UpdateChecker.Result.NO_RELEASES -> context.getString(R.string.home_update_no_releases, ago)
        com.hayeco.flipspaces.UpdateChecker.Result.FAILED -> context.getString(R.string.home_update_failed, ago)
    }
}
