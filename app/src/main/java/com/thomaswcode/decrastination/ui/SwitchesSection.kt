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
import com.thomaswcode.decrastination.sync.ReplicaWorker
import com.thomaswcode.decrastination.views.SwitchesChange
import com.thomaswcode.decrastination.views.SwitchesView
import kotlinx.coroutines.launch

/**
 * Settings' Switches (D-189, Q210): Claude, the box and R2, each on or off, or all off at once, at the server, which holds them; read
 * as the page opens. One that stops Claude while something's asking it asks first: cut it off, or let it finish.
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
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    OutlinedButton(onClick = { change(SwitchesChange.ALL_OFF) }, enabled = !busy && (v.claude || !v.asleep || v.r2)) { Text(SwitchesPage.ALL_OFF) }
                }
                if (v.running.isNotEmpty()) {
                    Text(SwitchesPage.RUNNING, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 16.dp, top = 8.dp))
                    SwitchesPage.running(v).forEach { Quiet(it) }
                    if (v.finishing) {
                        Quiet(SwitchesPage.FINISHING)
                        // Let finish, and still to be cut off (D-189).
                        TextButton(onClick = { change(SwitchesChange(claude = false, running = SwitchesChange.CUT)) }, enabled = !busy, modifier = Modifier.padding(start = 8.dp)) { Text(SwitchesPage.CUT) }
                    }
                }
                problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
            }
        }
    }

    asking?.let { (asked, running) ->
        AlertDialog(
            onDismissRequest = { asking = null },
            title = { Text(SwitchesPage.ASK_TITLE) },
            text = { Text((running + SwitchesPage.ASK_TEXT).joinToString("\n\n")) },
            confirmButton = {
                TextButton(onClick = {
                    asking = null
                    change(asked.copy(running = SwitchesChange.CUT))
                }) { Text(SwitchesPage.CUT) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { asking = null }) { Text(SwitchesPage.KEEP) }
                    TextButton(onClick = {
                        asking = null
                        change(asked.copy(running = SwitchesChange.FINISH))
                    }) { Text(SwitchesPage.FINISH) }
                }
            },
        )
    }
}

@Composable
private fun Quiet(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
}
