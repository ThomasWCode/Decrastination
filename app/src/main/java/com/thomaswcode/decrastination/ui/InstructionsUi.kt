package com.thomaswcode.decrastination.ui

import android.app.Activity
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.thomaswcode.decrastination.AppGraph
import com.thomaswcode.decrastination.core.About
import com.thomaswcode.decrastination.core.Instruction
import com.thomaswcode.decrastination.core.InstructionRules
import com.thomaswcode.decrastination.core.InstructionStatus
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.enrich.InstructionPrompts
import com.thomaswcode.decrastination.sync.protocol.ApplyInstruction
import com.thomaswcode.decrastination.sync.protocol.DeleteInstruction
import com.thomaswcode.decrastination.sync.protocol.RereadInstruction
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.launch

/** Examples of what an instruction can say, for the box you write one in. */
const val INSTRUCTION_EXAMPLES = "For example: “I can't do anything on Saturday”, “I can work on my train journeys”, " +
    "“this email is just an email”, “this can't be done until Moments Prep is done”, “the due date should be Friday”."

/**
 * The box you write an instruction in again. [initial] is its earlier wording.
 */
@Composable
fun InstructionDialog(what: String, initial: String, onDismiss: () -> Unit, onSend: suspend (String) -> String?) {
    // Kept through the screen being made again (a turn of the phone), as a long one can be.
    var text by rememberSaveable { mutableStateOf(initial) }
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var problem by rememberSaveable { mutableStateOf<String?>(null) }
    val length = text.trim().length
    val tooLong = length > InstructionPrompts.MAX_TEXT
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Instruction") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(what, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                OutlinedTextField(
                    text, { text = it; problem = null },
                    label = { Text("In your words") },
                    readOnly = saving,
                    isError = tooLong || problem != null,
                    supportingText = { Text(problem ?: "$length of ${InstructionPrompts.MAX_TEXT} characters") },
                    minLines = 3,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "Claude reads it and makes the changes at once, each said with its Undo. $INSTRUCTION_EXAMPLES",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(enabled = length > 0 && !tooLong && !saving, onClick = {
                saving = true
                scope.launch {
                    try {
                        problem = onSend(text)
                        if (problem == null) onDismiss()
                    } finally {
                        saving = false
                    }
                }
            }) { Text("Send to Claude") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * One instruction as a tile's content: what it's about, your words, and Claude's reading, with
 * what you can do next: apply or discard it, write it again, or take it back.
 */
@Composable
fun InstructionContent(graph: AppGraph, instruction: Instruction, tasks: Map<String, TaskItem>, now: Long, zone: ZoneId) {
    val scope = rememberCoroutineScope()
    var rewriting by rememberSaveable { mutableStateOf(false) }
    Text(aboutLine(instruction.about, now, zone), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
    Text("“${instruction.text}”", style = MaterialTheme.typography.bodyLarge, fontStyle = FontStyle.Italic, modifier = Modifier.padding(top = 2.dp))
    when (instruction.state) {
        InstructionStatus.Reading -> Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (instruction.note == null) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(instruction.note ?: "Claude is reading it…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        InstructionStatus.Unclear -> Text(
            instruction.note ?: "Claude couldn't turn it into a change",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(top = 8.dp),
        )
        InstructionStatus.Understood, InstructionStatus.Applied -> Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                if (instruction.state == InstructionStatus.Applied) "In use:" else "Claude understood:",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            instruction.changes.forEach { Text("• " + InstructionRules.describe(it, tasks, zone), style = MaterialTheme.typography.bodyMedium) }
            // Why taking it back was refused, where it was.
            instruction.note?.takeIf { instruction.state == InstructionStatus.Applied }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        when (instruction.state) {
            InstructionStatus.Understood -> {
                Button(onClick = { scope.launch { graph.act(ApplyInstruction(instruction.id)) } }) { Text("Apply") }
                OutlinedButton(onClick = { scope.launch { graph.act(DeleteInstruction(instruction.id)) } }) { Text("Discard") }
            }
            InstructionStatus.Unclear -> {
                Button(onClick = { rewriting = true }) { Text("Write again") }
                OutlinedButton(onClick = { scope.launch { graph.act(DeleteInstruction(instruction.id)) } }) { Text("Discard") }
            }
            InstructionStatus.Reading -> OutlinedButton(onClick = { scope.launch { graph.act(DeleteInstruction(instruction.id)) } }) { Text("Discard") }
            InstructionStatus.Applied -> OutlinedButton(onClick = { scope.launch { graph.act(DeleteInstruction(instruction.id)) } }) { Text("Take back") }
        }
    }
    if (rewriting) {
        InstructionDialog(aboutLine(instruction.about, now, zone), initial = instruction.text, onDismiss = { rewriting = false }) { text ->
            graph.act(RereadInstruction(instruction.id, text))
        }
    }
}

/**
 * Your words about [about] said to Claude, in the chat (Q29), which opens: Claude answers
 * there, with cards of what he's made. One of yours still waiting is answered with them (D-98).
 */
fun sendInstruction(activity: Activity, text: String, about: About) {
    activity.startActivity(AskActivity.intent(activity, about, text))
}

/** [time] as a day, where you are. */
fun dayOf(time: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()
