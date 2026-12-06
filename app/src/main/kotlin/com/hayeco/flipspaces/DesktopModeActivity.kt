package com.hayeco.flipspaces

import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hayeco.flipspaces.core.AppCatalog
import com.hayeco.flipspaces.core.AppEntry
import com.hayeco.flipspaces.platform.DisplayMonitor
import com.hayeco.flipspaces.platform.InstalledApps
import com.hayeco.flipspaces.streamin.InDisplayActivity
import com.hayeco.flipspaces.streamout.OutHostActivity
import com.hayeco.flipspaces.ui.FlipSpacesTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.NetworkInterface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 2.4.0: 类 Samsung DeX / Lenovo ReadyFor 风格 2D PC 桌面模式。
 * - 从「空间桌面」退出时可直接进入本桌面模式，而原有的「PC 串流」(XrHomeActivity) 完整保留；
 * - 提供桌面快捷图标网格、开始菜单与全局搜索、底部任务栏与近期运行标签、自由小窗/全屏切换、
 *   系统音量/电量/时钟托盘、壁纸切换（含纯黑 OLED 透视），以及各模式一键互切与纯黑熄屏保护。
 */
class DesktopModeActivity : ComponentActivity() {
    private enum class DesktopTheme(val label: String, val topHex: Long, val bottomHex: Long) {
        DEEP_BLUE("深空蓝", 0xFF070C15L, 0xFF0E1B2EL),
        OLED_BLACK("纯黑透视", 0xFF000000L, 0xFF000000L),
        EMERALD_TECH("墨绿科技", 0xFF051110L, 0xFF0A201DL),
        ;

        fun next(): DesktopTheme = when (this) {
            DEEP_BLUE -> OLED_BLACK
            OLED_BLACK -> EMERALD_TECH
            EMERALD_TECH -> DEEP_BLUE
        }
    }

    private lateinit var installedApps: InstalledApps
    private lateinit var displayMonitor: DisplayMonitor

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        installedApps = InstalledApps(this)
        displayMonitor = DisplayMonitor(this)
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)

        setContent {
            FlipSpacesTheme {
                var apps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
                val iconCache = remember { mutableStateMapOf<String, Bitmap?>() }
                var pinnedKeys by remember {
                    mutableStateOf(prefs.getStringSet(KEY_PINNED_APPS, emptySet())?.toSet().orEmpty())
                }
                var recentApps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
                var freeformLaunch by remember {
                    mutableStateOf(prefs.getBoolean(KEY_FREEFORM_LAUNCH, true))
                }
                var theme by remember {
                    mutableStateOf(
                        runCatching {
                            DesktopTheme.valueOf(prefs.getString(KEY_THEME, DesktopTheme.DEEP_BLUE.name) ?: DesktopTheme.DEEP_BLUE.name)
                        }.getOrDefault(DesktopTheme.DEEP_BLUE),
                    )
                }
                var startMenuOpen by remember { mutableStateOf(false) }
                var searchQuery by remember { mutableStateOf("") }
                var oledShieldOn by remember { mutableStateOf(false) }
                var oledHintVisible by remember { mutableStateOf(true) }
                var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
                var batteryPct by remember { mutableIntStateOf(readBatteryPct()) }
                var statusMsg by remember { mutableStateOf<String?>(null) }

                LaunchedEffect(Unit) {
                    val loaded = withContext(Dispatchers.IO) {
                        AppCatalog.prepare(installedApps.load(), packageName, "")
                    }
                    apps = loaded
                    withContext(Dispatchers.IO) {
                        for (a in loaded.take(36)) {
                            val bmp = installedApps.icon(a, 96)
                            withContext(Dispatchers.Main) {
                                iconCache[a.key] = bmp
                            }
                        }
                    }
                }

                LaunchedEffect(Unit) {
                    while (true) {
                        nowMs = System.currentTimeMillis()
                        batteryPct = readBatteryPct()
                        delay(1_000L)
                    }
                }

                LaunchedEffect(statusMsg) {
                    if (statusMsg != null) {
                        delay(2_800L)
                        statusMsg = null
                    }
                }

                LaunchedEffect(oledShieldOn) {
                    setOledBrightness(oledShieldOn)
                    if (oledShieldOn) {
                        oledHintVisible = true
                        delay(2_500L)
                        oledHintVisible = false
                    }
                }

                BackHandler(enabled = startMenuOpen || oledShieldOn) {
                    when {
                        oledShieldOn -> Unit
                        startMenuOpen -> startMenuOpen = false
                    }
                }

                val desktopShortcuts = remember(apps, pinnedKeys) {
                    if (pinnedKeys.isEmpty()) {
                        apps.take(15)
                    } else {
                        val pinned = apps.filter { it.key in pinnedKeys }
                        val rest = apps.filter { it.key !in pinnedKeys }.take((15 - pinned.size).coerceAtLeast(0))
                        pinned + rest
                    }
                }

                val taskbarApps = remember(apps, pinnedKeys, recentApps) {
                    val merged = ArrayList<AppEntry>()
                    val seen = HashSet<String>()
                    for (a in recentApps) if (seen.add(a.key)) merged += a
                    for (a in apps) if (a.key in pinnedKeys && seen.add(a.key)) merged += a
                    if (merged.size < 6) {
                        for (a in apps) {
                            if (seen.add(a.key)) {
                                merged += a
                                if (merged.size >= 6) break
                            }
                        }
                    }
                    merged.take(10)
                }

                val filteredStartApps = remember(apps, searchQuery) {
                    val q = searchQuery.trim().lowercase(Locale.ROOT)
                    if (q.isEmpty()) apps else apps.filter { it.label.lowercase(Locale.ROOT).contains(q) }
                }

                fun onLaunchApp(app: AppEntry) {
                    startMenuOpen = false
                    recentApps = (listOf(app) + recentApps.filter { it.key != app.key }).take(8)
                    val modeText = launchAppOnDesktop(app, freeformLaunch)
                    statusMsg = "已启动 ${app.label}（$modeText）"
                }

                fun togglePin(app: AppEntry) {
                    val next = if (app.key in pinnedKeys) pinnedKeys - app.key else pinnedKeys + app.key
                    pinnedKeys = next
                    prefs.edit().putStringSet(KEY_PINNED_APPS, next).apply()
                    statusMsg = if (app.key in next) "已固定 ${app.label} 到桌面与任务栏" else "已取消固定 ${app.label}"
                }

                val bgBrush = Brush.verticalGradient(
                    colors = listOf(Color(theme.topHex), Color(theme.bottomHex)),
                )

                Box(Modifier.fillMaxSize().background(bgBrush)) {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .navigationBarsPadding(),
                    ) {
                        // Main Workspace Area
                        BoxWithConstraints(
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                        ) {
                            val isWide = maxWidth >= 680.dp
                            if (isWide) {
                                Row(
                                    Modifier.fillMaxSize(),
                                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                                ) {
                                    DesktopIconGrid(
                                        apps = desktopShortcuts,
                                        iconCache = iconCache,
                                        pinnedKeys = pinnedKeys,
                                        modifier = Modifier.weight(1.45f).fillMaxHeight(),
                                        onLaunch = ::onLaunchApp,
                                        onLongPress = ::togglePin,
                                    )
                                    DesktopControlCard(
                                        nowMs = nowMs,
                                        batteryPct = batteryPct,
                                        localIp = remember { localIpv4() },
                                        glassesCount = displayMonitor.snapshot().size,
                                        freeformLaunch = freeformLaunch,
                                        themeLabel = theme.label,
                                        statusMsg = statusMsg,
                                        modifier = Modifier.width(310.dp),
                                        onToggleFreeform = {
                                            freeformLaunch = !freeformLaunch
                                            prefs.edit().putBoolean(KEY_FREEFORM_LAUNCH, freeformLaunch).apply()
                                        },
                                        onCycleTheme = {
                                            theme = theme.next()
                                            prefs.edit().putString(KEY_THEME, theme.name).apply()
                                        },
                                        onOledShield = { oledShieldOn = true },
                                        onOpenSpace = ::openSpaceTrackpad,
                                        onOpenPcStream = ::openPcStreamMode,
                                        onOpenHost = ::openStreamHost,
                                        onOpenDisplay = ::openStreamDisplay,
                                    )
                                }
                            } else {
                                Column(
                                    Modifier.fillMaxSize(),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    DesktopControlCard(
                                        nowMs = nowMs,
                                        batteryPct = batteryPct,
                                        localIp = remember { localIpv4() },
                                        glassesCount = displayMonitor.snapshot().size,
                                        freeformLaunch = freeformLaunch,
                                        themeLabel = theme.label,
                                        statusMsg = statusMsg,
                                        modifier = Modifier.fillMaxWidth(),
                                        onToggleFreeform = {
                                            freeformLaunch = !freeformLaunch
                                            prefs.edit().putBoolean(KEY_FREEFORM_LAUNCH, freeformLaunch).apply()
                                        },
                                        onCycleTheme = {
                                            theme = theme.next()
                                            prefs.edit().putString(KEY_THEME, theme.name).apply()
                                        },
                                        onOledShield = { oledShieldOn = true },
                                        onOpenSpace = ::openSpaceTrackpad,
                                        onOpenPcStream = ::openPcStreamMode,
                                        onOpenHost = ::openStreamHost,
                                        onOpenDisplay = ::openStreamDisplay,
                                    )
                                    DesktopIconGrid(
                                        apps = desktopShortcuts,
                                        iconCache = iconCache,
                                        pinnedKeys = pinnedKeys,
                                        modifier = Modifier.weight(1f).fillMaxWidth(),
                                        onLaunch = ::onLaunchApp,
                                        onLongPress = ::togglePin,
                                    )
                                }
                            }

                            // Floating Start Menu Drawer
                            if (startMenuOpen) {
                                Box(
                                    Modifier
                                        .fillMaxSize()
                                        .clickable { startMenuOpen = false },
                                ) {
                                    Surface(
                                        modifier = Modifier
                                            .align(Alignment.BottomStart)
                                            .widthIn(max = 480.dp)
                                            .fillMaxWidth()
                                            .fillMaxHeight(0.82f)
                                            .clickable(enabled = false) {},
                                        shape = RoundedCornerShape(16.dp),
                                        color = Color(0xF0101722),
                                        border = BorderStroke(1.dp, Color(0xFF263449)),
                                    ) {
                                        Column(Modifier.padding(14.dp)) {
                                            Row(
                                                Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    "开始菜单 · 全部应用 (${filteredStartApps.size})",
                                                    style = MaterialTheme.typography.titleMedium,
                                                    color = Color(0xFFF1F5F9),
                                                )
                                                OutlinedButton(
                                                    onClick = { startActivity(Intent(Settings.ACTION_SETTINGS)) },
                                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                    shape = RoundedCornerShape(10.dp),
                                                ) {
                                                    Text("系统设置", fontSize = 12.sp)
                                                }
                                            }
                                            Spacer(Modifier.height(8.dp))
                                            OutlinedTextField(
                                                value = searchQuery,
                                                onValueChange = { searchQuery = it },
                                                placeholder = { Text("搜索已安装应用…") },
                                                singleLine = true,
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                            Spacer(Modifier.height(10.dp))
                                            LazyVerticalGrid(
                                                columns = GridCells.Adaptive(minSize = 78.dp),
                                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                items(filteredStartApps, key = { it.key }) { app ->
                                                    DesktopAppTile(
                                                        app = app,
                                                        icon = iconCache[app.key],
                                                        pinned = app.key in pinnedKeys,
                                                        onClick = { onLaunchApp(app) },
                                                        onLongClick = { togglePin(app) },
                                                    )
                                                }
                                            }
                                            HorizontalDivider(color = Color(0xFF223044), modifier = Modifier.padding(vertical = 8.dp))
                                            Row(
                                                Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                OutlinedButton(
                                                    onClick = ::openSpaceTrackpad,
                                                    modifier = Modifier.weight(1f),
                                                    shape = RoundedCornerShape(10.dp),
                                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                                                ) { Text("回 3D 空间", fontSize = 12.sp, maxLines = 1) }
                                                OutlinedButton(
                                                    onClick = ::openPcStreamMode,
                                                    modifier = Modifier.weight(1f),
                                                    shape = RoundedCornerShape(10.dp),
                                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                                                ) { Text("PC 串流", fontSize = 12.sp, maxLines = 1) }
                                                OutlinedButton(
                                                    onClick = {
                                                        startActivity(Intent(this@DesktopModeActivity, MainActivity::class.java).setAction(MainActivity.ACTION_SETTINGS))
                                                        finish()
                                                    },
                                                    modifier = Modifier.weight(1f),
                                                    shape = RoundedCornerShape(10.dp),
                                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                                                ) { Text("返回主页", fontSize = 12.sp, maxLines = 1) }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Bottom Samsung DeX / ReadyFor Style Taskbar
                        Surface(
                            modifier = Modifier.fillMaxWidth().height(56.dp),
                            color = Color(0xEB0E1520),
                            border = BorderStroke(1.dp, Color(0xFF223044)),
                        ) {
                            Row(
                                Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = { startMenuOpen = !startMenuOpen },
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (startMenuOpen) Color(0xFF0F2E2B) else Color(0xFF162030),
                                        contentColor = Color(0xFFF1F5F9),
                                    ),
                                    border = BorderStroke(1.dp, if (startMenuOpen) Color(0xFF2DD4BF) else Color(0xFF2C3E57)),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier.height(38.dp),
                                ) {
                                    Text("⊞ 开始", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                }

                                Row(
                                    Modifier
                                        .weight(1f)
                                        .horizontalScroll(rememberScrollState()),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    for (app in taskbarApps) {
                                        val isRecent = recentApps.any { it.key == app.key }
                                        Box(
                                            Modifier
                                                .size(38.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(if (isRecent) Color(0xFF122E32) else Color(0xFF151F2E))
                                                .border(
                                                    width = 1.dp,
                                                    color = if (isRecent) Color(0xFF2DD4BF) else Color(0xFF243247),
                                                    shape = RoundedCornerShape(10.dp),
                                                )
                                                .clickable { onLaunchApp(app) },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            val bmp = iconCache[app.key]
                                            if (bmp != null) {
                                                Image(
                                                    bitmap = bmp.asImageBitmap(),
                                                    contentDescription = app.label,
                                                    modifier = Modifier.size(26.dp).clip(RoundedCornerShape(6.dp)),
                                                )
                                            } else {
                                                Text(app.label.take(1), color = Color(0xFFCBD5E1), fontSize = 13.sp)
                                            }
                                        }
                                    }
                                }

                                // System tray controls (Volume, Screen-off, Clock)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    TrayChip("音-") { adjustMediaVolume(-1) }
                                    TrayChip("音+") { adjustMediaVolume(1) }
                                    TrayChip("熄屏") { oledShieldOn = true }
                                    Column(
                                        horizontalAlignment = Alignment.End,
                                        modifier = Modifier.padding(start = 4.dp),
                                    ) {
                                        Text(
                                            formatTimeShort(nowMs),
                                            color = Color(0xFFF1F5F9),
                                            fontSize = 12.sp,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        Text(
                                            if (batteryPct in 0..100) "$batteryPct%" else "AC",
                                            color = Color(0xFF2DD4BF),
                                            fontSize = 10.sp,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Pure-black OLED screen-off overlay
                    if (oledShieldOn) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(Color.Black)
                                .pointerInput(Unit) {
                                    detectTapGestures(
                                        onLongPress = {
                                            buzzOnce()
                                            oledShieldOn = false
                                        },
                                        onPress = {
                                            oledHintVisible = true
                                            tryAwaitRelease()
                                        },
                                    )
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (oledHintVisible) {
                                Text(
                                    "桌面纯黑熄屏省电中\n\n长按屏幕解锁桌面",
                                    color = Color(0xFF3E4B5C),
                                    textAlign = TextAlign.Center,
                                    fontSize = 14.sp,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun launchAppOnDesktop(app: AppEntry, freeform: Boolean): String {
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(ComponentName(app.packageName, app.activityName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
        if (freeform) {
            val dm = resources.displayMetrics
            val w = (dm.widthPixels * 0.72f).toInt().coerceAtLeast(600)
            val h = (dm.heightPixels * 0.72f).toInt().coerceAtLeast(480)
            val left = (dm.widthPixels - w) / 2
            val top = (dm.heightPixels - h) / 2
            val triedFreeform = runCatching {
                val opts = ActivityOptions.makeBasic().setLaunchBounds(Rect(left, top, left + w, top + h))
                val setMode = ActivityOptions::class.java.methods.firstOrNull { it.name == "setLaunchWindowingMode" }
                // WINDOWING_MODE_FREEFORM = 5 on AOSP
                setMode?.invoke(opts, 5)
                startActivity(intent, opts.toBundle())
            }.isSuccess
            if (triedFreeform) return "自由窗口模式"
        }
        return runCatching {
            startActivity(intent)
            "全屏模式"
        }.getOrElse {
            Toast.makeText(this, "无法启动 ${app.label}", Toast.LENGTH_SHORT).show()
            "启动失败"
        }
    }

    private fun adjustMediaVolume(dir: Int) {
        runCatching {
            val am = getSystemService(AudioManager::class.java) ?: return
            am.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                if (dir > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                AudioManager.FLAG_SHOW_UI,
            )
        }
    }

    private fun openSpaceTrackpad() {
        startActivity(
            Intent(this, TrackpadActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
        )
        finish()
    }

    private fun openPcStreamMode() {
        startActivity(
            Intent(this, XrHomeActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
        )
    }

    private fun openStreamHost() {
        startActivity(
            Intent(this, OutHostActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
    }

    private fun openStreamDisplay() {
        startActivity(
            Intent(this, InDisplayActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        finish()
    }

    private fun setOledBrightness(on: Boolean) {
        window.attributes = window.attributes.apply {
            screenBrightness = if (on) 0.01f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
    }

    private fun buzzOnce() {
        runCatching {
            val v = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Vibrator::class.java)
            }
            v?.vibrate(VibrationEffect.createOneShot(35L, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    private fun readBatteryPct(): Int = runCatching {
        getSystemService(BatteryManager::class.java)?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            ?.takeIf { it in 0..100 } ?: -1
    }.getOrElse { -1 }

    private fun localIpv4(): String {
        val out = mutableListOf<String>()
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            for (ni in ifaces) {
                if (!ni.isUp || ni.isLoopback) continue
                for (addr in ni.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        addr.hostAddress?.let { out += it }
                    }
                }
            }
        }
        return out.firstOrNull() ?: "离线"
    }

    companion object {
        private const val PREFS_NAME = "desktop_prefs"
        private const val KEY_PINNED_APPS = "pinned_apps"
        private const val KEY_FREEFORM_LAUNCH = "freeform_launch"
        private const val KEY_THEME = "desktop_theme"
    }
}

@Composable
private fun DesktopIconGrid(
    apps: List<AppEntry>,
    iconCache: Map<String, Bitmap?>,
    pinnedKeys: Set<String>,
    modifier: Modifier = Modifier,
    onLaunch: (AppEntry) -> Unit,
    onLongPress: (AppEntry) -> Unit,
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xAA0C131F)),
        border = BorderStroke(1.dp, Color(0xFF1F2D42)),
    ) {
        Column(Modifier.fillMaxSize().padding(14.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("PC 桌面工作区（长按图标可固定/取消）", color = Color(0xFF94A3B8), fontSize = 12.sp)
                Text("共 ${apps.size} 项", color = Color(0xFF64748B), fontSize = 11.5.sp)
            }
            Spacer(Modifier.height(10.dp))
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 82.dp),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(apps, key = { it.key }) { app ->
                    DesktopAppTile(
                        app = app,
                        icon = iconCache[app.key],
                        pinned = app.key in pinnedKeys,
                        onClick = { onLaunch(app) },
                        onLongClick = { onLongPress(app) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DesktopAppTile(
    app: AppEntry,
    icon: Bitmap?,
    pinned: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF131D2C))
                .border(1.dp, if (pinned) Color(0xFF2DD4BF) else Color(0xFF243247), RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (icon != null) {
                Image(
                    bitmap = icon.asImageBitmap(),
                    contentDescription = app.label,
                    modifier = Modifier.size(38.dp).clip(RoundedCornerShape(8.dp)),
                )
            } else {
                Text(app.label.take(1), color = Color(0xFFF1F5F9), fontSize = 18.sp)
            }
        }
        Spacer(Modifier.height(5.dp))
        Text(
            text = if (pinned) "★ ${app.label}" else app.label,
            color = Color(0xFFE2E8F0),
            fontSize = 11.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun DesktopControlCard(
    nowMs: Long,
    batteryPct: Int,
    localIp: String,
    glassesCount: Int,
    freeformLaunch: Boolean,
    themeLabel: String,
    statusMsg: String?,
    modifier: Modifier = Modifier,
    onToggleFreeform: () -> Unit,
    onCycleTheme: () -> Unit,
    onOledShield: () -> Unit,
    onOpenSpace: () -> Unit,
    onOpenPcStream: () -> Unit,
    onOpenHost: () -> Unit,
    onOpenDisplay: () -> Unit,
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xCC101722)),
        border = BorderStroke(1.dp, Color(0xFF223044)),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom,
            ) {
                Column {
                    Text(
                        formatClockFull(nowMs),
                        fontSize = 24.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFF8FAFC),
                    )
                    Text(
                        formatDateLine(nowMs),
                        fontSize = 12.sp,
                        color = Color(0xFF94A3B8),
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        "IP $localIp",
                        fontSize = 11.5.sp,
                        color = Color(0xFF2DD4BF),
                    )
                    Text(
                        "屏幕:$glassesCount · 电量:${if (batteryPct >= 0) "$batteryPct%" else "-"}",
                        fontSize = 11.sp,
                        color = Color(0xFF94A3B8),
                    )
                }
            }

            if (statusMsg != null) {
                Text(statusMsg, fontSize = 12.sp, color = Color(0xFF2DD4BF), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }

            // 1-tap mode switcher row (DeX keeps coexistence with Space & PC Stream)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ModeChip("3D 空间", Modifier.weight(1f), onClick = onOpenSpace)
                ModeChip("PC 串流", Modifier.weight(1f), onClick = onOpenPcStream)
                ModeChip("无线主机", Modifier.weight(1f), onClick = onOpenHost)
                ModeChip("无线显示", Modifier.weight(1f), onClick = onOpenDisplay)
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ModeChip(
                    if (freeformLaunch) "窗口：自由小窗" else "窗口：全屏打开",
                    Modifier.weight(1.2f),
                    highlighted = freeformLaunch,
                    onClick = onToggleFreeform,
                )
                ModeChip("壁纸：$themeLabel", Modifier.weight(1f), onClick = onCycleTheme)
                ModeChip("纯黑熄屏", Modifier.weight(0.85f), onClick = onOledShield)
            }
        }
    }
}

@Composable
private fun ModeChip(
    label: String,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    Surface(
        modifier = modifier.height(34.dp).clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = if (highlighted) Color(0xFF122E32) else Color(0xFF151F2E),
        border = BorderStroke(1.dp, if (highlighted) Color(0xFF2DD4BF) else Color(0xFF263449)),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp)) {
            Text(
                label,
                color = Color(0xFFE2E8F0),
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TrayChip(label: String, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.height(32.dp).clickable(onClick = onClick),
        shape = RoundedCornerShape(8.dp),
        color = Color(0xFF161F2E),
        border = BorderStroke(1.dp, Color(0xFF263449)),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
            Text(label, color = Color(0xFFCBD5E1), fontSize = 11.sp, maxLines = 1)
        }
    }
}

private fun formatTimeShort(ms: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))

private fun formatClockFull(ms: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(ms))

private fun formatDateLine(ms: Long): String =
    SimpleDateFormat("M月d日 EEEE", Locale.CHINA).format(Date(ms))
