package com.thomaswcode.decrastination.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thomaswcode.decrastination.AppGraph
import com.thomaswcode.decrastination.core.Given
import com.thomaswcode.decrastination.core.Memories
import com.thomaswcode.decrastination.enrich.MemoryTidy
import com.thomaswcode.decrastination.sync.protocol.DeleteFact
import com.thomaswcode.decrastination.sync.protocol.DeleteRule
import com.thomaswcode.decrastination.sync.protocol.Remember
import com.thomaswcode.decrastination.sync.protocol.UndoTidy
import kotlinx.coroutines.launch

/**
 * The list of what Felix remembers (AI-21; Settings → Felix; the
 * chat's menu too): the standing instructions on how he behaves and the facts about you, each with
 * its delete, and a way to add an instruction in your own words. Saved at once, as the school
 * calendar is: they're his, not settings.
 */
@Composable
fun MemorySection(graph: AppGraph) {
    val log by graph.log.state.collectAsStateWithLifecycle()
    val memory by graph.memory.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    // What's run out let go of as the list opens, so it never shows what he no longer uses.
    LaunchedEffect(Unit) { graph.conversation.forgetExpired() }
    var rule by rememberSaveable { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    val length = rule.trim().length
    val tooLong = length > Memories.MAX_TEXT
    // What adding one did ("Felix will: …", or why it wasn't added).
    var said by rememberSaveable { mutableStateOf<String?>(null) }
    val small = MaterialTheme.typography.bodySmall
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        if (memory.facts.isEmpty() && memory.rules.isEmpty()) {
            Text("Nothing yet. What you tell Felix that's worth keeping (\"football is on Tuesdays\", \"don't message me before 8\") is kept here, and sent with every call.", style = small, color = quiet)
        }
        if (memory.rules.isNotEmpty()) Text("How Felix should behave", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
        // Each with how long it holds: till when, or with which task.
        val zone = graph.clock.zone()
        val titles = graph.tasks.value.tasks.associate { it.id to it.title }
        memory.rules.forEach { r -> Entry(r.text + (Memories.held(r.until, null, { null }, zone)?.let { " ($it)" } ?: ""), "Delete") { scope.launch { graph.act(DeleteRule(r)) } } }
        if (memory.facts.isNotEmpty()) Text("Remembered, newest first", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
        memory.facts.asReversed().forEach { f -> Entry("${f.topic}: ${f.text}" + (Memories.held(f.until, f.taskId, titles::get, zone)?.let { " ($it)" } ?: ""), "Delete") { scope.launch { graph.act(DeleteFact(f)) } } }
        log.undoableTidy(memory.facts)?.let { record ->
            Entry("Felix tidied his memory", "Undo") { scope.launch { said = graph.act(UndoTidy(record.at)) } }
        }
        if (memory.facts.isNotEmpty()) {
            val used = Memories.chars(memory.facts) * 100 / Memories.FACT_BUDGET_CHARS
            Text("$used% of the room for facts used. Past ${(MemoryTidy.DUE_SHARE * 100).toInt()}%, Felix tidies them on Sundays into fewer lines; past it all, the oldest go.", style = small, color = quiet)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = rule,
                onValueChange = { rule = it },
                label = { Text("A standing instruction for Felix") },
                isError = tooLong,
                supportingText = { Text("$length of ${Memories.MAX_TEXT} characters") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            TextButton(enabled = length > 0 && !tooLong && !saving, onClick = {
                val submitted = rule
                val action = Remember(listOf(Given(text = submitted.trim(), kind = Given.RULE)))
                saving = true
                scope.launch {
                    try {
                        val edits = graph.act(action)
                        said = action.said(edits)
                        if (action.refused(edits) == null && rule == submitted) rule = ""
                    } finally {
                        saving = false
                    }
                }
            }) { Text("Add") }
        }
        said?.let { Text(it, style = small, color = quiet) }
    }
}
