package com.thomaswcode.decrastination.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.thomaswcode.decrastination.AppGraph
import com.thomaswcode.decrastination.data.RestoreControls
import com.thomaswcode.decrastination.sync.ReplicaWorker
import com.thomaswcode.decrastination.views.SwitchesChange
import com.thomaswcode.decrastination.views.SwitchesView
import kotlinx.coroutines.launch

/**
 * Settings' Switches (D-189, Q210): Claude, the box and R2, each on or off, or all off at once, at the server, which holds them; read
 * as the page opens. Sleep blocks further calls on the box whichever choice is made for the PC.
 */
@Composable
internal fun SwitchesSection(graph: AppGraph) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var view by remember { mutableStateOf<SwitchesView?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf<Pair<SwitchesChange, List<String>>?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun shown(answer: Pair<SwitchesView?, String?>) {
        view = answer.first ?: view
        problem = answer.second
    }

    fun change(change: SwitchesChange) {
        if (busy) return
        busy = true
        scope.launch {
            val answer = graph.replica.switches(change)
            val asked = answer.first?.takeIf { it.ask }
            if (asked != null) asking = change to SwitchesPage.running(asked)
            shown(answer)
            // Woken, what waited on the phone goes now (Q211).
            if (change.asleep == false && answer.first?.asleep == false) ReplicaWorker.now(context)
            busy = false
        }
    }

    LaunchedEffect(Unit) { shown(graph.replica.switches()) }

    Column(Modifier.padding(vertical = 8.dp)) {
        val v = view
        when {
            v == null -> Quiet(problem ?: "Reading them from the box…")
            else -> {
                SwitchRow(SwitchesPage.CLAUDE, v.claude) { change(SwitchesChange(claude = it)) }
                Quiet(SwitchesPage.CLAUDE_NOTE)
                SwitchRow(SwitchesPage.BOX, !v.asleep) { change(SwitchesChange(asleep = !it)) }
                Quiet(SwitchesPage.BOX_NOTE)
                SwitchRow(SwitchesPage.R2, v.r2) { change(SwitchesChange(r2 = it)) }
                Quiet(SwitchesPage.R2_NOTE)
                v.r2Status?.let { Quiet(it) }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    OutlinedButton(onClick = { change(SwitchesChange.ALL_OFF) }, enabled = !busy && (v.claude || !v.asleep || v.r2)) { Text(SwitchesPage.ALL_OFF) }
                }
                if (v.running.isNotEmpty()) {
                    Text(SwitchesPage.RUNNING, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 16.dp, top = 8.dp))
                    SwitchesPage.running(v).forEach { Quiet(it) }
                    if (v.finishing) {
                        Quiet(if (v.asleep) SwitchesPage.ASLEEP_FINISHING else SwitchesPage.FINISHING)
                        // Let finish, and still to be cut off (D-189).
                        TextButton(onClick = { change(SwitchesChange(claude = false, running = SwitchesChange.CUT)) }, enabled = !busy, modifier = Modifier.padding(start = 8.dp)) { Text(SwitchesPage.CUT) }
                    }
                }
                problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
            }
        }
    }

    asking?.let { (asked, running) ->
        StopDialog(running, sleep = asked.asleep == true) { choice ->
            asking = null
            if (choice != null) change(asked.copy(running = choice))
        }
    }
}

@Composable
private fun StopDialog(running: List<String>, sleep: Boolean = false, answer: (String?) -> Unit) {
    AlertDialog(
        onDismissRequest = { answer(null) },
        title = { Text(SwitchesPage.ASK_TITLE) },
        text = { Text((running + if (sleep) SwitchesPage.ASK_SLEEP else SwitchesPage.ASK_TEXT).joinToString("\n\n")) },
        confirmButton = { TextButton(onClick = { answer(SwitchesChange.CUT) }) { Text(SwitchesPage.CUT) } },
        dismissButton = {
            Row {
                TextButton(onClick = { answer(null) }) { Text(SwitchesPage.KEEP) }
                TextButton(onClick = { answer(SwitchesChange.FINISH) }) { Text(if (sleep) SwitchesPage.SLEEP else SwitchesPage.FINISH) }
            }
        },
    )
}

/** Only a confirmed preview asks the switches to change. Leaving it alone preserves both controls. */
@Composable
internal fun SpendingDialog(graph: AppGraph, offer: RestoreControls, done: (String?) -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf<List<String>?>(null) }
    fun restore(choice: String?) {
        if (busy) return
        busy = true
        scope.launch {
            val (answer, problem) = graph.restoreControls(offer, choice)
            busy = false
            when {
                answer == null -> done(problem ?: SwitchesPage.UNREACHED)
                answer.problem != null -> done(answer.problem)
                answer.ask -> running = SwitchesPage.running(answer)
                else -> done("Restored the Claude switch and spending cap.")
            }
        }
    }
    val jobs = running
    if (jobs != null) {
        StopDialog(jobs) { if (it == null) done(null) else restore(it) }
    } else {
        AlertDialog(
            title = { Text("Restore Claude settings too?") },
            text = { Text("Kept ${offer.current.describe()}.\n\nThe backup has ${offer.saved.describe()}.") },
            onDismissRequest = { if (!busy) done(null) },
            confirmButton = { TextButton(enabled = !busy, onClick = { restore(null) }) { Text("Restore both") } },
            dismissButton = { TextButton(enabled = !busy, onClick = { done(null) }) { Text("Keep current") } },
        )
    }
}

@Composable
private fun Quiet(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
}
