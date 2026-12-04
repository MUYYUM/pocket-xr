package com.hayeco.flipspaces

import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hayeco.flipspaces.core.Look
import com.hayeco.flipspaces.core.XrHost
import com.hayeco.flipspaces.core.XrTour

/**
 * Mike, 29 Nov 2026: the tour for Android XR ([XrTour]), over the XR home, made to look like the place it describes.
 * Each step has a drawn scene of PC screen windows floating in an arc around the viewer (the one bold element), with
 * the words and choices beside it. Back and Next sit on a fixed bar under the step names; Skip closes it.
 */
private val Deep = Color(0xFF0A0F1C)
private val Night = Color(0xFF111A2E)
private val Glow = Color(0xFF1C2C52)
private val Accent = Color(Look.ACCENT)
private val AccentSoft = Color(0xFF8FB6FF)
private val Ink2 = Color(0xFFA9B4C8)
private val Line = Color(0x33FFFFFF)

@Composable
internal fun XrTourScreen(
    computers: List<Computer>,
    slots: List<XrHost.Slot>,
    onComputer: (Computer) -> Unit,
    onOpenLink: (String) -> Unit,
    onShareLink: (String) -> Unit,
    onClose: () -> Unit,
) {
    var stepName by rememberSaveable { mutableStateOf(XrTour.Step.WELCOME.name) }
    val step = XrTour.Step.valueOf(stepName)
    var pickedName by rememberSaveable { mutableStateOf<String?>(null) }
    val picked = pickedName?.let { XrTour.Computer.valueOf(it) }
    val context = LocalContext.current
    val motion = remember {
        runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }.getOrDefault(1f) > 0f
    }
    val findState = XrTour.find(computers.size, slots.count { it is XrHost.Slot.Ready })

    BoxWithConstraints(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Night, Deep))),
    ) {
        val wide = maxWidth > 760.dp
        Column(Modifier.fillMaxSize()) {
            // Top: the step names, the current one lit; Skip at the end.
            Row(Modifier.fillMaxWidth().padding(start = 32.dp, end = 20.dp, top = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                StepRail(step, Modifier.weight(1f))
                if (step != XrTour.Step.DONE) {
                    TextButton(onClick = onClose) { Text(stringResource(R.string.xr_tour_skip), color = Ink2) }
                }
            }
            // Middle: the scene and the words, side by side on a wide window.
            Box(Modifier.weight(1f).fillMaxWidth()) {
                AnimatedContent(step, transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) }, label = "xr-tour-step") { s ->
                    val scene: @Composable (Modifier) -> Unit = { m -> Scene(s, picked, findState, motion, m) }
                    val words: @Composable (Modifier) -> Unit = { m ->
                        Words(s, picked, computers, findState, { pickedName = it.name }, onComputer, onOpenLink, onShareLink, m)
                    }
                    if (wide) {
                        Row(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            scene(Modifier.weight(0.9f).fillMaxHeight())
                            Spacer(Modifier.width(36.dp))
                            words(Modifier.weight(1.1f).fillMaxHeight())
                        }
                    } else {
                        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
                            scene(Modifier.fillMaxWidth().height(180.dp))
                            words(Modifier.fillMaxWidth().weight(1f))
                        }
                    }
                }
            }
            // Bottom: Back and Next.
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                XrTour.back(step)?.let { b ->
                    OutlinedButton(
                        onClick = { stepName = b.name },
                        modifier = Modifier.height(52.dp).width(150.dp),
                        shape = RoundedCornerShape(26.dp),
                        border = BorderStroke(1.dp, Line),
                    ) { Text(stringResource(R.string.xr_tour_back), color = Color.White) }
                }
                val next = XrTour.next(step)
                Button(
                    onClick = { if (next != null) stepName = next.name else onClose() },
                    modifier = Modifier.height(52.dp).width(if (next == null) 220.dp else 150.dp),
                    shape = RoundedCornerShape(26.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Accent),
                ) { Text(stringResource(if (next != null) R.string.xr_tour_next else R.string.xr_tour_finish), fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}

/** The steps as a rail: a short line per step, the done ones and the current one in the accent, the current one longer. */
@Composable
private fun StepRail(step: XrTour.Step, modifier: Modifier) {
    val at = XrTour.STEPS.indexOf(step)
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        XrTour.STEPS.forEachIndexed { i, _ ->
            Box(
                Modifier.height(4.dp).width(if (i == at) 34.dp else 16.dp).clip(RoundedCornerShape(2.dp))
                    .background(if (i <= at) Accent else Line),
            )
        }
        Spacer(Modifier.width(12.dp))
        Text("${at + 1} / ${XrTour.STEPS.size}", color = Ink2, fontSize = 13.sp)
    }
}

@Composable
private fun Words(
    step: XrTour.Step,
    picked: XrTour.Computer?,
    computers: List<Computer>,
    findState: XrTour.Find,
    onPick: (XrTour.Computer) -> Unit,
    onComputer: (Computer) -> Unit,
    onOpenLink: (String) -> Unit,
    onShareLink: (String) -> Unit,
    modifier: Modifier,
) {
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
        when (step) {
            XrTour.Step.WELCOME -> Heading(stringResource(R.string.xr_tour_welcome_title), stringResource(R.string.xr_tour_welcome_body))
            XrTour.Step.COMPUTER -> {
                Heading(stringResource(R.string.xr_tour_computer_title), stringResource(R.string.xr_tour_computer_body))
                Spacer(Modifier.height(18.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    XrTour.Computer.entries.forEach { c -> ComputerTile(c, c == picked, Modifier.weight(1f)) { onPick(c) } }
                }
                if (picked != null) {
                    Spacer(Modifier.height(18.dp))
                    NumberedSteps(stringResource(computerSteps(picked)))
                    Spacer(Modifier.height(14.dp))
                    LinkPill(picked.url, onShareLink, onOpenLink)
                }
            }
            XrTour.Step.FIND -> {
                Heading(stringResource(R.string.xr_tour_find_title), stringResource(R.string.xr_tour_find_body))
                Spacer(Modifier.height(16.dp))
                when (findState) {
                    XrTour.Find.PAIRED -> Note(stringResource(R.string.xr_tour_find_paired), Accent)
                    XrTour.Find.LOOKING -> Note(stringResource(R.string.xr_tour_find_looking), Ink2)
                    XrTour.Find.FOUND -> Unit
                }
                computers.forEach { c ->
                    Spacer(Modifier.height(10.dp))
                    ComputerRow(c.name) { onComputer(c) }
                }
            }
            XrTour.Step.WINDOWS -> {
                Heading(stringResource(R.string.xr_tour_windows_title), stringResource(R.string.xr_tour_windows_body))
                Spacer(Modifier.height(14.dp))
                Tip(Glyph.MOVE, stringResource(R.string.xr_tour_windows_move))
                Tip(Glyph.RESIZE, stringResource(R.string.xr_tour_windows_size))
                Tip(Glyph.MORE, stringResource(R.string.xr_tour_windows_more))
                Tip(Glyph.KEYS, stringResource(R.string.xr_tour_windows_input))
                Tip(Glyph.END, stringResource(R.string.xr_tour_windows_end))
            }
            XrTour.Step.DONE -> Heading(stringResource(R.string.xr_tour_done_title), stringResource(R.string.xr_tour_done_body))
        }
    }
}

@Composable
private fun Heading(title: String, body: String) {
    Text(title, color = Color.White, fontSize = 32.sp, lineHeight = 38.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp)
    Spacer(Modifier.height(12.dp))
    Text(body, color = Ink2, fontSize = 17.sp, lineHeight = 26.sp)
}

@Composable
private fun Note(text: String, color: Color) {
    Text(text, color = color, fontSize = 15.sp, lineHeight = 22.sp)
}

/** A computer to pick: a drawn symbol over its name, lit when picked. */
@Composable
private fun ComputerTile(c: XrTour.Computer, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier.clip(shape).background(if (on) Accent.copy(alpha = 0.16f) else Color(0x0FFFFFFF))
            .border(if (on) 2.dp else 1.dp, if (on) Accent else Line, shape)
            .clickable(onClick = onClick).padding(vertical = 18.dp, horizontal = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Canvas(Modifier.size(44.dp)) { computerGlyph(c, if (on) AccentSoft else Color.White) }
        Spacer(Modifier.height(10.dp))
        Text(
            stringResource(computerName(c)), color = Color.White, fontSize = 15.sp, lineHeight = 19.sp,
            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center, minLines = 2,
        )
    }
}

/** The install instructions as numbered steps: one per sentence (they are a sequence). */
@Composable
private fun NumberedSteps(text: String) {
    val parts = text.split(Regex("(?<=[.。!！])\\s*")).map { it.trim() }.filter { it.isNotEmpty() }
    parts.forEachIndexed { i, p ->
        Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
            Box(Modifier.size(24.dp).clip(CircleShape).background(Accent.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                Text("${i + 1}", color = AccentSoft, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.width(12.dp))
            Text(p, color = Color.White, fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

/** The download link, to read on the computer, with Send the link and Open it here. */
@Composable
private fun LinkPill(url: String, onShare: (String) -> Unit, onOpen: (String) -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0x14FFFFFF)).padding(14.dp),
    ) {
        Text(stringResource(R.string.xr_tour_link_on_computer), color = Ink2, fontSize = 13.sp)
        Spacer(Modifier.height(4.dp))
        Text(url.removePrefix("https://"), color = AccentSoft, fontSize = 15.sp, fontFamily = FontFamily.Monospace)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = { onShare(url) },
                shape = RoundedCornerShape(20.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0x22FFFFFF), contentColor = Color.White),
            ) { Text(stringResource(R.string.xr_tour_send_link)) }
            TextButton(onClick = { onOpen(url) }) { Text(stringResource(R.string.xr_tour_open_link), color = AccentSoft) }
        }
    }
}

/** A computer found nearby, ready to tap. */
@Composable
private fun ComputerRow(name: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(Color(0x14FFFFFF)).border(1.dp, Line, shape).clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(28.dp)) { monitor(Color.White, Offset(size.width / 2, size.height / 2), size.width * 0.9f) }
        Spacer(Modifier.width(14.dp))
        Text(name, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        Box(Modifier.clip(RoundedCornerShape(16.dp)).background(Accent).padding(horizontal = 14.dp, vertical = 7.dp)) {
            Text(stringResource(R.string.xr_tour_find_tap), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

private enum class Glyph { MOVE, RESIZE, MORE, KEYS, END }

/** One thing to know about the windows, with its own small drawn sign. */
@Composable
private fun Tip(g: Glyph, text: String) {
    Row(Modifier.padding(vertical = 7.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.size(32.dp).clip(RoundedCornerShape(9.dp)).background(Accent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(18.dp)) { tipGlyph(g) }
        }
        Spacer(Modifier.width(14.dp))
        Text(text, color = Color.White, fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

private fun computerName(c: XrTour.Computer): Int = when (c) {
    XrTour.Computer.WINDOWS -> R.string.xr_tour_computer_windows
    XrTour.Computer.MAC -> R.string.xr_tour_computer_mac
    XrTour.Computer.LINUX -> R.string.xr_tour_computer_linux
}

private fun computerSteps(c: XrTour.Computer): Int = when (c) {
    XrTour.Computer.WINDOWS -> R.string.xr_tour_steps_windows
    XrTour.Computer.MAC -> R.string.xr_tour_steps_mac
    XrTour.Computer.LINUX -> R.string.xr_tour_steps_linux
}

// ---- The scenes ----

/** The step's scene: windows floating in an arc around the viewer, drawn to suit the step. */
@Composable
private fun Scene(step: XrTour.Step, picked: XrTour.Computer?, find: XrTour.Find, motion: Boolean, modifier: Modifier) {
    val pulse = if (step == XrTour.Step.FIND && find == XrTour.Find.LOOKING && motion) {
        val t = rememberInfiniteTransition(label = "xr-tour-pulse")
        t.animateFloat(0f, 1f, infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart), label = "pulse").value
    } else {
        -1f
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxWidth().aspectRatio(1.25f)) {
            // The room's floor glow.
            drawCircle(Brush.radialGradient(listOf(Glow, Color.Transparent), center = Offset(size.width / 2, size.height * 0.62f), radius = size.width * 0.6f))
            when (step) {
                XrTour.Step.WELCOME -> arcOfWindows(lit = 1, check = false)
                XrTour.Step.COMPUTER -> laptopWithDownload(picked)
                XrTour.Step.FIND -> laptopFound(pulse, find)
                XrTour.Step.WINDOWS -> windowWithControls()
                XrTour.Step.DONE -> arcOfWindows(lit = 3, check = true)
            }
        }
    }
}

/** A window as the glasses show it: a rounded pane with a small move bar under it. */
private fun DrawScope.pane(c: Offset, w: Float, h: Float, lit: Boolean, bar: Boolean = true) {
    val tl = Offset(c.x - w / 2, c.y - h / 2)
    drawRoundRect(
        Brush.verticalGradient(listOf(if (lit) Color(0xFF2B4A8A) else Color(0xFF1B2640), if (lit) Color(0xFF1A2F5C) else Color(0xFF131B2E)), tl.y, tl.y + h),
        tl, Size(w, h), CornerRadius(w * 0.05f),
    )
    drawRoundRect(if (lit) AccentSoft else Line, tl, Size(w, h), CornerRadius(w * 0.05f), style = Stroke(width = if (lit) 2.5f else 1.5f))
    // A desktop inside: a task bar and two app windows.
    if (lit) {
        drawRect(Color(0x33FFFFFF), Offset(tl.x + w * 0.06f, tl.y + h * 0.84f), Size(w * 0.88f, h * 0.06f))
        drawRoundRect(Color(0x44FFFFFF), Offset(tl.x + w * 0.1f, tl.y + h * 0.14f), Size(w * 0.42f, h * 0.5f), CornerRadius(4f))
        drawRoundRect(Color(0x2EFFFFFF), Offset(tl.x + w * 0.46f, tl.y + h * 0.3f), Size(w * 0.42f, h * 0.44f), CornerRadius(4f))
    }
    if (bar) drawLine(if (lit) AccentSoft else Line, Offset(c.x - w * 0.12f, tl.y + h + h * 0.09f), Offset(c.x + w * 0.12f, tl.y + h + h * 0.09f), strokeWidth = 5f, cap = StrokeCap.Round)
}

/** Three windows in a curve, the middle one nearest; [lit] of them show a desktop. */
private fun DrawScope.arcOfWindows(lit: Int, check: Boolean) {
    val cx = size.width / 2
    val cy = size.height * 0.42f
    val w = size.width * 0.34f
    val h = w * 0.62f
    pane(Offset(cx - w * 1.02f, cy + h * 0.08f), w * 0.82f, h * 0.82f, lit >= 2)
    pane(Offset(cx + w * 1.02f, cy + h * 0.08f), w * 0.82f, h * 0.82f, lit >= 3)
    pane(Offset(cx, cy), w, h, lit >= 1)
    // The viewer, from behind: a head and shoulders.
    val vy = size.height * 0.86f
    drawCircle(Color(0xFF2A3550), size.width * 0.045f, Offset(cx, vy - size.width * 0.07f))
    drawArc(Color(0xFF2A3550), 180f, 180f, true, Offset(cx - size.width * 0.1f, vy - size.width * 0.02f), Size(size.width * 0.2f, size.width * 0.16f))
    if (check) {
        val c = Offset(cx + w * 0.5f, cy - h * 0.5f)
        drawCircle(Accent, size.width * 0.05f, c)
        val p = Path().apply {
            moveTo(c.x - size.width * 0.022f, c.y)
            lineTo(c.x - size.width * 0.006f, c.y + size.width * 0.017f)
            lineTo(c.x + size.width * 0.024f, c.y - size.width * 0.016f)
        }
        drawPath(p, Color.White, style = Stroke(width = 5f, cap = StrokeCap.Round))
    }
}

/** A laptop drawn with lines: a screen and a base. */
private fun DrawScope.laptop(c: Offset, w: Float, color: Color) {
    val h = w * 0.6f
    drawRoundRect(color, Offset(c.x - w / 2, c.y - h), Size(w, h), CornerRadius(w * 0.04f), style = Stroke(width = 3f))
    drawLine(color, Offset(c.x - w * 0.62f, c.y + w * 0.03f), Offset(c.x + w * 0.62f, c.y + w * 0.03f), strokeWidth = 5f, cap = StrokeCap.Round)
}

private fun DrawScope.laptopWithDownload(picked: XrTour.Computer?) {
    val c = Offset(size.width / 2, size.height * 0.68f)
    val w = size.width * 0.5f
    laptop(c, w, Color.White.copy(alpha = 0.85f))
    // The computer's own symbol on its screen, once picked.
    if (picked != null) {
        val g = Offset(c.x, c.y - w * 0.3f)
        val s = w * 0.28f
        translateGlyph(g, s) { computerGlyph(picked, AccentSoft) }
    }
    // The app arriving: an arrow down into the screen.
    val ax = c.x
    val top = size.height * 0.08f
    val bottom = c.y - w * 0.62f
    drawLine(Accent, Offset(ax, top), Offset(ax, bottom), strokeWidth = 6f, cap = StrokeCap.Round)
    val head = Path().apply {
        moveTo(ax - w * 0.08f, bottom - w * 0.08f)
        lineTo(ax, bottom)
        lineTo(ax + w * 0.08f, bottom - w * 0.08f)
    }
    drawPath(head, Accent, style = Stroke(width = 6f, cap = StrokeCap.Round))
}

private fun DrawScope.laptopFound(pulse: Float, find: XrTour.Find) {
    val c = Offset(size.width * 0.5f, size.height * 0.66f)
    val w = size.width * 0.4f
    // Rings from the laptop while looking; still rings once found.
    val centre = Offset(c.x, c.y - w * 0.3f)
    if (pulse >= 0f) {
        for (k in 0..2) {
            val f = (pulse + k / 3f) % 1f
            drawCircle(Accent.copy(alpha = (1f - f) * 0.5f), w * (0.4f + f * 0.9f), centre, style = Stroke(width = 2.5f))
        }
    } else {
        drawCircle(Accent.copy(alpha = 0.35f), w * 0.75f, centre, style = Stroke(width = 2f))
        drawCircle(Accent.copy(alpha = 0.18f), w * 1.05f, centre, style = Stroke(width = 2f))
    }
    laptop(c, w, if (find == XrTour.Find.LOOKING) Color.White.copy(alpha = 0.7f) else AccentSoft)
    // A link line up to a floating window once found or paired.
    if (find != XrTour.Find.LOOKING) {
        val win = Offset(size.width * 0.5f, size.height * 0.16f)
        pane(win, size.width * 0.34f, size.width * 0.2f, lit = true, bar = false)
    }
}

/** One window with its controls called out: the move bar under it and a resize corner. */
private fun DrawScope.windowWithControls() {
    val c = Offset(size.width / 2, size.height * 0.42f)
    val w = size.width * 0.66f
    val h = w * 0.6f
    pane(c, w, h, lit = true, bar = false)
    // The move bar, lit, with arrows either side.
    val by = c.y + h / 2 + h * 0.1f
    drawLine(Accent, Offset(c.x - w * 0.14f, by), Offset(c.x + w * 0.14f, by), strokeWidth = 9f, cap = StrokeCap.Round)
    arrow(Offset(c.x - w * 0.22f, by), -1f)
    arrow(Offset(c.x + w * 0.22f, by), 1f)
    // The resize corner, lit.
    val br = Offset(c.x + w / 2, c.y + h / 2)
    val corner = Path().apply {
        moveTo(br.x - w * 0.09f, br.y + 8f)
        quadraticTo(br.x + 8f, br.y + 8f, br.x + 8f, br.y - h * 0.15f)
    }
    drawPath(corner, Accent, style = Stroke(width = 7f, cap = StrokeCap.Round))
}

private fun DrawScope.arrow(at: Offset, dir: Float) {
    val s = size.width * 0.025f
    val p = Path().apply {
        moveTo(at.x - dir * s, at.y - s)
        lineTo(at.x, at.y)
        lineTo(at.x - dir * s, at.y + s)
    }
    drawPath(p, AccentSoft, style = Stroke(width = 4f, cap = StrokeCap.Round))
}

/** Runs [block] in a box of side [s] centred on [c]. */
private fun DrawScope.translateGlyph(c: Offset, s: Float, block: DrawScope.() -> Unit) {
    drawContext.transform.translate(c.x - s / 2, c.y - s / 2)
    val saved = drawContext.size
    drawContext.size = Size(s, s)
    block()
    drawContext.size = saved
    drawContext.transform.translate(-(c.x - s / 2), -(c.y - s / 2))
}

/** Each computer's sign, drawn plainly (no makers' logos): four panes, a laptop, a terminal prompt. */
private fun DrawScope.computerGlyph(c: XrTour.Computer, color: Color) {
    val w = size.width
    when (c) {
        XrTour.Computer.WINDOWS -> {
            val g = w * 0.06f
            val s = (w - g) / 2 * 0.9f
            val o = (w - (2 * s + g)) / 2
            for (i in 0..1) for (j in 0..1) {
                drawRoundRect(color, Offset(o + i * (s + g), o + j * (s + g)), Size(s, s), CornerRadius(w * 0.04f))
            }
        }
        XrTour.Computer.MAC -> laptop(Offset(w / 2, w * 0.78f), w * 0.78f, color)
        XrTour.Computer.LINUX -> {
            drawRoundRect(color, Offset(w * 0.06f, w * 0.14f), Size(w * 0.88f, w * 0.72f), CornerRadius(w * 0.1f), style = Stroke(width = w * 0.06f))
            val p = Path().apply {
                moveTo(w * 0.24f, w * 0.36f)
                lineTo(w * 0.42f, w * 0.5f)
                lineTo(w * 0.24f, w * 0.64f)
            }
            drawPath(p, color, style = Stroke(width = w * 0.07f, cap = StrokeCap.Round))
            drawLine(color, Offset(w * 0.5f, w * 0.64f), Offset(w * 0.74f, w * 0.64f), strokeWidth = w * 0.07f, cap = StrokeCap.Round)
        }
    }
}

private fun DrawScope.monitor(color: Color, c: Offset, w: Float) {
    val h = w * 0.62f
    drawRoundRect(color, Offset(c.x - w / 2, c.y - h / 2 - w * 0.08f), Size(w, h), CornerRadius(w * 0.08f), style = Stroke(width = w * 0.08f))
    drawLine(color, Offset(c.x - w * 0.2f, c.y + h / 2 + w * 0.12f), Offset(c.x + w * 0.2f, c.y + h / 2 + w * 0.12f), strokeWidth = w * 0.08f, cap = StrokeCap.Round)
}

private fun DrawScope.tipGlyph(g: Glyph) {
    val w = size.width
    val col = AccentSoft
    val sw = w * 0.11f
    when (g) {
        Glyph.MOVE -> {
            drawRoundRect(col, Offset(w * 0.1f, w * 0.12f), Size(w * 0.8f, w * 0.5f), CornerRadius(w * 0.08f), style = Stroke(width = sw * 0.7f))
            drawLine(col, Offset(w * 0.32f, w * 0.84f), Offset(w * 0.68f, w * 0.84f), strokeWidth = sw, cap = StrokeCap.Round)
        }
        Glyph.RESIZE -> {
            drawLine(col, Offset(w * 0.2f, w * 0.8f), Offset(w * 0.8f, w * 0.2f), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(col, Offset(w * 0.5f, w * 0.2f), Offset(w * 0.8f, w * 0.2f), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(col, Offset(w * 0.8f, w * 0.2f), Offset(w * 0.8f, w * 0.5f), strokeWidth = sw, cap = StrokeCap.Round)
        }
        Glyph.MORE -> {
            drawRoundRect(col, Offset(w * 0.05f, w * 0.3f), Size(w * 0.4f, w * 0.4f), CornerRadius(w * 0.06f), style = Stroke(width = sw * 0.7f))
            drawRoundRect(col, Offset(w * 0.55f, w * 0.3f), Size(w * 0.4f, w * 0.4f), CornerRadius(w * 0.06f), style = Stroke(width = sw * 0.7f))
        }
        Glyph.KEYS -> {
            drawRoundRect(col, Offset(w * 0.05f, w * 0.25f), Size(w * 0.9f, w * 0.5f), CornerRadius(w * 0.08f), style = Stroke(width = sw * 0.7f))
            for (i in 0..2) drawCircle(col, w * 0.05f, Offset(w * (0.3f + i * 0.2f), w * 0.45f))
            drawLine(col, Offset(w * 0.3f, w * 0.6f), Offset(w * 0.7f, w * 0.6f), strokeWidth = sw * 0.6f, cap = StrokeCap.Round)
        }
        Glyph.END -> {
            drawLine(col, Offset(w * 0.25f, w * 0.25f), Offset(w * 0.75f, w * 0.75f), strokeWidth = sw, cap = StrokeCap.Round)
            drawLine(col, Offset(w * 0.75f, w * 0.25f), Offset(w * 0.25f, w * 0.75f), strokeWidth = sw, cap = StrokeCap.Round)
        }
    }
}
