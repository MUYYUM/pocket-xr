package com.hayeco.flipspaces.platform.helper

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.R
import com.hayeco.flipspaces.SendLogs
import com.hayeco.flipspaces.core.shell.HelperNextStep
import com.hayeco.flipspaces.core.shell.HelperStatus
import com.hayeco.flipspaces.core.shell.HelperTour
import com.hayeco.flipspaces.core.shell.ShellBackend
import com.hayeco.flipspaces.platform.ShellAccess
import com.hayeco.flipspaces.ui.FlipSpacesTheme

/**
 * Unreleased (built-in shell helper, stage 1): the setup screen, reached from [BuiltInShell.requestPermission] and
 * Settings' "Pocket XR helper" row. Stage 2: Shizuku is a secondary choice for someone who already uses it.
 * Unreleased (built-in helper, stage 2, Mike on a Flip 7): one button that does the next missing step itself
 * ([HelperSetup]); the steps show as ticks only while something is missing, and once the helper runs the screen just
 * says Ready. A back arrow at the top, as the other screens have.
 */
class ShellHelperActivity : ComponentActivity() {
    private val tag = "FlipSpaces/ShellHelper"
    private var usingHelper by mutableStateOf(true)

    /** Bumped on each return, so the settings read by [HelperSetup.facts] are read again. */
    private var asked by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        usingHelper = ShellAccess.builtIn(this)
        setContent {
            FlipSpacesTheme {
                val status by BuiltInShell.statusFlow.collectAsStateWithLifecycle()
                val problem by BuiltInShell.problem.collectAsStateWithLifecycle()
                val facts = remember(asked, status) { HelperSetup.facts(this@ShellHelperActivity).copy(status = status) }
                Surface(Modifier.fillMaxSize()) {
                    Screen(facts, problem)
                }
            }
        }
        // The banners' "Set up helper": carry on at once (only on a fresh open, not after a rotation).
        if (savedInstanceState == null) goIfAsked(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        goIfAsked(intent)
    }

    private fun goIfAsked(intent: Intent?) {
        if (intent?.getBooleanExtra(HelperSetup.EXTRA_GO, false) != true) return
        intent.removeExtra(HelperSetup.EXTRA_GO)
        Log.i(tag, "setup screen opened to carry on")
        next()
    }

    override fun onResume() {
        super.onResume()
        BuiltInShell.refresh(this)
        BuiltInShell.pullLog()
        // Stage 2: the choice can change elsewhere (or be made on first use), so it is read again on each return.
        usingHelper = ShellAccess.builtIn(this)
        asked++
        // Back here with the helper running: the "paired, starting" notification has done its job.
        if (BuiltInShell.helperStatus(this) == HelperStatus.RUNNING) AdbPairing.end(this)
    }

    override fun onDestroy() {
        // Closed for good (Back): nothing is waiting on Settings any more. Not on a rotation.
        if (isFinishing && !isChangingConfigurations) HelperSetup.stopWatching("setup screen closed")
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != NOTIFICATION_REQUEST) return
        Log.i(tag, "notification permission: ${if (grantResults.firstOrNull() == 0) "allowed" else "not allowed"}; carrying on")
        HelperSetup.go(this, "setup screen")
    }

    /** The one button. */
    private fun next() {
        if (HelperSetup.askFirst(this, NOTIFICATION_REQUEST)) return
        HelperSetup.go(this, "setup screen")
    }

    @Composable
    private fun Screen(facts: HelperTour.Facts, problem: String?) {
        Column(Modifier.safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { finish() }) {
                    Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.tour_back), modifier = Modifier.size(24.dp))
                }
                Text(stringResource(R.string.shell_helper_title), style = MaterialTheme.typography.titleLarge)
            }
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Body(facts, problem)
            }
        }
    }

    @Composable
    private fun Body(facts: HelperTour.Facts, problem: String?) {
        val step = HelperNextStep.next(facts)
        // Stage 2: with Shizuku chosen, say so first, with the way back to the helper.
        if (!usingHelper) {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.shell_helper_using_shizuku), style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = { choose(ShellBackend.BUILT_IN) }) { Text(stringResource(R.string.shell_helper_use_helper)) }
                }
            }
        }
        if (step == HelperNextStep.Step.READY) {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.helper_setup_ready), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.helper_setup_after_restart), style = MaterialTheme.typography.bodySmall)
                }
            }
        } else {
            Text(stringResource(R.string.helper_setup_intro), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(statusText(facts.status)), style = MaterialTheme.typography.titleMedium)
            HelperNextStep.button(facts)?.let { button ->
                Button(onClick = { next() }, enabled = HelperNextStep.enabled(facts), modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(HelperSetup.buttonText(button)))
                }
            }
            // Pairing by hand when a paired phone no longer lets Pocket XR in (its pairing was cleared in Settings).
            if (HelperNextStep.canPairAgain(facts)) {
                TextButton(onClick = { HelperSetup.pairAgain(this@ShellHelperActivity) }) { Text(stringResource(R.string.helper_setup_pair_again)) }
            }
            HelperSetup.hintText(HelperNextStep.hint(step, facts))?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall) }
            if (step == HelperNextStep.Step.START) Text(stringResource(R.string.helper_setup_next_start), style = MaterialTheme.typography.bodySmall)
            if (HelperNextStep.showSteps(facts)) Checklist(facts)
        }
        if (problem != null) {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.shell_helper_problem), style = MaterialTheme.typography.titleMedium)
                    SelectionContainer { Text(problem, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
        Text(stringResource(R.string.shell_helper_tried), style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { SendLogs.send(this@ShellHelperActivity, this@ShellHelperActivity) }) { Text(stringResource(R.string.shell_helper_send_logs)) }
            if (facts.status == HelperStatus.RUNNING) {
                TextButton(onClick = { BuiltInShell.stop(this@ShellHelperActivity) }) { Text(stringResource(R.string.shell_helper_stop)) }
            }
            if (facts.status != HelperStatus.NOT_PAIRED) {
                TextButton(onClick = { BuiltInShell.forget(this@ShellHelperActivity) }) { Text(stringResource(R.string.shell_helper_forget)) }
            }
        }
        // Stage 2: Shizuku is the secondary choice, last and small, for someone who already has it set up.
        if (usingHelper) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.shell_helper_shizuku_hint), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { choose(ShellBackend.SHIZUKU) }) {
                    Text(stringResource(R.string.shell_helper_use_shizuku), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }

    /** What is done and what is missing, as ticks: the button does the missing one. */
    @Composable
    private fun Checklist(facts: HelperTour.Facts) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    HelperTour.Step.DEVELOPER_OPTIONS to R.string.helper_setup_check_developer,
                    HelperTour.Step.WIRELESS_DEBUGGING to R.string.helper_setup_check_wireless,
                    HelperTour.Step.PAIR to R.string.helper_setup_check_paired,
                ).forEachIndexed { i, (step, words) ->
                    val done = HelperTour.done(step, facts)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (done) "✓" else "${i + 1}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.width(24.dp))
                        Text(
                            stringResource(words),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }

    private fun choose(backend: ShellBackend) {
        ShellAccess.choose(this, backend)
        usingHelper = backend == ShellBackend.BUILT_IN
    }

    private fun statusText(status: HelperStatus): Int = when (status) {
        HelperStatus.NOT_PAIRED -> R.string.helper_setup_status_not_paired
        HelperStatus.STOPPED -> R.string.helper_setup_status_stopped
        HelperStatus.STARTING -> R.string.helper_setup_status_starting
        HelperStatus.RUNNING -> R.string.helper_setup_ready
    }

    private companion object {
        const val NOTIFICATION_REQUEST = 4109
    }
}
