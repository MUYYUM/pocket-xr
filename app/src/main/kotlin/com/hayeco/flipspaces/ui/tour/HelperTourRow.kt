package com.hayeco.flipspaces.ui.tour

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hayeco.flipspaces.R
import com.hayeco.flipspaces.core.Look
import com.hayeco.flipspaces.core.shell.HelperNextStep
import com.hayeco.flipspaces.core.shell.HelperStatus
import com.hayeco.flipspaces.core.shell.HelperTour
import com.hayeco.flipspaces.platform.helper.HelperSetup

/**
 * Unreleased (built-in helper, stage 2): the setup step's row for Pocket XR's own helper, where the Shizuku row was.
 * The row ticks when the helper runs; under it the steps tick as the phone shows them done ([HelperTour]) and the one
 * to do now is lit. One button under them does the next missing step itself ([HelperNextStep], the app's HelperSetup),
 * so nobody has to find their way through Settings.
 */
@Composable
internal fun HelperSetupRow(facts: HelperTour.Facts, reduced: Boolean, onHelper: (HelperTour.Action) -> Unit) {
    val ready = HelperTour.ready(facts)
    SetupRow(
        done = ready,
        title = stringResource(R.string.tour_helper),
        line = stringResource(
            when (facts.status) {
                HelperStatus.NOT_PAIRED -> R.string.tour_helper_not_paired
                HelperStatus.STOPPED -> R.string.tour_helper_stopped
                HelperStatus.STARTING -> R.string.tour_helper_starting
                HelperStatus.RUNNING -> R.string.tour_helper_running
            },
        ),
        detail = if (ready) null else stringResource(R.string.tour_helper_what),
        reduced = reduced,
        // Like Shizuku started with Wireless debugging, the helper stops when the phone restarts.
        footnote = if (ready) stringResource(R.string.helper_setup_after_restart) else null,
    )
    if (!ready) {
        val current = HelperTour.current(facts)
        val next = HelperNextStep.next(facts)
        Column(Modifier.padding(start = 52.dp, end = 16.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Start needs no tick of its own: the row above ticks once the helper runs.
            listOf(HelperTour.Step.DEVELOPER_OPTIONS, HelperTour.Step.WIRELESS_DEBUGGING, HelperTour.Step.PAIR).forEach { step ->
                HelperStepLine(
                    number = step.ordinal + 1,
                    text = stringResource(stepWords(step)),
                    done = HelperTour.done(step, facts),
                    lit = step == current,
                )
            }
            HelperNextStep.button(facts)?.let { button ->
                val words = stringResource(HelperSetup.buttonText(button))
                // Greyed while it starts: a second tap would only start it twice.
                PillButton(words, primary = HelperNextStep.enabled(facts), onClick = { if (HelperNextStep.enabled(facts)) onHelper(HelperTour.Action.SET_UP) })
            }
            nextWords(HelperNextStep.hint(next, facts), next)?.let { Text(stringResource(it), color = Ink2, fontSize = 13.sp, lineHeight = 18.sp) }
        }
        // For someone who already has Shizuku set up: back to the Shizuku row, as before stage 2.
        TextButton(onClick = { onHelper(HelperTour.Action.USE_SHIZUKU) }, modifier = Modifier.padding(start = 40.dp, bottom = 4.dp)) {
            Text(stringResource(R.string.tour_helper_use_shizuku), color = Ink2, fontSize = 13.sp)
        }
    }
}

/** Under the Shizuku row: the way back to Pocket XR's own helper. */
@Composable
internal fun UseHelperLink(onHelper: (HelperTour.Action) -> Unit) {
    TextButton(onClick = { onHelper(HelperTour.Action.USE_HELPER) }, modifier = Modifier.padding(start = 40.dp, bottom = 4.dp)) {
        Text(stringResource(R.string.tour_helper_use_own), color = Ink2, fontSize = 13.sp)
    }
}

/** A numbered step: a tick once done, and the accent while it is the one to do now. */
@Composable
private fun HelperStepLine(number: Int, text: String, done: Boolean, lit: Boolean) {
    val on by animateFloatAsState(if (lit || done) 1f else 0f, tween(if (lit || done) ENTER_MS else EXIT_MS, easing = EnterEasing), label = "helper step")
    val tick by animateFloatAsState(if (done) 1f else 0f, tween(ENTER_MS, easing = EnterEasing), label = "helper step tick")
    val doneWord = stringResource(R.string.tour_setup_done)
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { if (done) stateDescription = doneWord }, verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 1.dp).size(22.dp).clip(CircleShape).background(mix(Color(Look.GLASS_HOVER), Accent, on)), contentAlignment = Alignment.Center) {
            if (tick > 0.01f) {
                Canvas(Modifier.size(22.dp)) { tickRing(Offset(size.width / 2f, size.height / 2f), size.width * 0.36f, 0f, tick, Color.White, widthDp = 2f) }
            } else {
                Text("$number", color = mix(Ink2, Color.White, on), fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.clearAndSetSemantics { })
            }
        }
        Spacer(Modifier.width(12.dp))
        Text(text, color = if (done) Ink3 else mix(Ink2, Ink, on), fontSize = 14.sp, lineHeight = 20.sp)
    }
}

/** What the button will do, in a line (the same words the setup screen shows). */
private fun nextWords(hint: HelperNextStep.Hint, step: HelperNextStep.Step): Int? =
    HelperSetup.hintText(hint) ?: if (step == HelperNextStep.Step.START) R.string.helper_setup_next_start else null

private fun stepWords(step: HelperTour.Step): Int = when (step) {
    HelperTour.Step.DEVELOPER_OPTIONS -> R.string.helper_setup_check_developer
    HelperTour.Step.WIRELESS_DEBUGGING -> R.string.helper_setup_check_wireless
    HelperTour.Step.PAIR, HelperTour.Step.START -> R.string.helper_setup_check_paired
}
