package com.thomaswcode.decrastination.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.data.RuntimeState
import com.thomaswcode.decrastination.data.TaskState
import com.thomaswcode.decrastination.enrich.KeyProblem
import com.thomaswcode.decrastination.widget.WidgetModel

/*
 * The cards that say what makes the list less than the whole picture (UI-17): a source that can't be read, a file that
 * couldn't be, Teams not synced, an empty timetable, Claude's key.
 */

/** Something that makes the plan less than the whole picture, and where it's put right. */
internal data class Trouble(val text: String, val fix: Fix) {
    enum class Fix { Setup, Teams, Timetable }
}

/** As the widget's warning has them, all of them. */
internal fun trouble(tasks: TaskState, runtime: RuntimeState, now: Long): List<Trouble> = buildList {
    if (runtime.unreadable.isNotEmpty()) add(Trouble("A saved file couldn't be read: Setup says what was kept", Trouble.Fix.Setup))
    Source.SYNCED.forEach { source -> tasks.status(source).error?.let { add(Trouble("Can't read ${source.label}: $it", Trouble.Fix.Setup)) } }
    SetupPage.timetableTrouble(tasks.emptyTimetable)?.let { add(Trouble(it, Trouble.Fix.Timetable)) }
    WidgetModel.teamsWarning(tasks, now)?.let { add(Trouble(it, Trouble.Fix.Teams)) }
}

@Composable
internal fun TroubleCard(trouble: List<Trouble>, onSetup: () -> Unit, onTeams: () -> Unit, onTimetable: (keep: Boolean) -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Needs a look", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onErrorContainer)
            trouble.forEach { Text("• ${it.text}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer) }
            val fixes = trouble.map { it.fix }.toSet()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (Trouble.Fix.Setup in fixes) Button(onClick = onSetup) { Text("Open Setup") }
                if (Trouble.Fix.Teams in fixes) OutlinedButton(onClick = onTeams) { Text("Sync Teams") }
                if (Trouble.Fix.Timetable in fixes) {
                    OutlinedButton(onClick = { onTimetable(true) }) { Text(SetupPage.KEEP_TIMETABLE) }
                    OutlinedButton(onClick = { onTimetable(false) }) { Text(SetupPage.TAKE_EMPTY_TIMETABLE) }
                }
            }
            if (Trouble.Fix.Teams in fixes) {
                Text("Syncing Teams takes over the screen for about a minute.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
    }
}

@Composable
internal fun KeyProblemCard(problem: KeyProblem?, onBox: Boolean, setup: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Claude has stopped working", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onErrorContainer)
            val detail = if (problem != null) "${problem.says}. ${SetupPage.keyFix(problem, onBox)}." else if (onBox) SetupPage.BOX_KEY else "Enter the phone's key in Setup."
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
            Button(onClick = setup) { Text("Open Setup") }
        }
    }
}
