package com.thomaswcode.decrastination.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.thomaswcode.decrastination.core.Need
import com.thomaswcode.decrastination.core.NeedDraft
import com.thomaswcode.decrastination.core.NeedRules
import com.thomaswcode.decrastination.data.NeedsState
import com.thomaswcode.decrastination.sync.protocol.Action
import com.thomaswcode.decrastination.sync.protocol.AskDraft
import com.thomaswcode.decrastination.sync.protocol.DismissNeed
import com.thomaswcode.decrastination.sync.protocol.ReadSchoolMail
import com.thomaswcode.decrastination.sync.protocol.ReopenNeed
import java.time.ZoneId

/*
 * What's waiting on you in your mail, at the top of Work (D-178): each conversation someone's waiting on you in, with a reply's
 * draft to ask for (D-179) and a way to put it away; then how the mail and the PC stand (D-177). The server makes the list and
 * the phone pulls it, so every button here is an action sent ([act]); its words are the website's too ([NeedsPage]).
 */

/** Whether the section has anything to say yet: nothing before the server's first read reaches this phone. */
internal fun NeedsState.shown(): Boolean = needs.isNotEmpty() || gmail.readAt != null || gmail.note != null || school.readAt != null || school.askedAt != null || pc.since != 0L

/** The section, as items of Work's list: its heading, an item a tile, then its foot. */
internal fun LazyListScope.needsSection(state: NeedsState, now: Long, zone: ZoneId, expanded: Boolean, onToggle: () -> Unit, act: (Action) -> Unit) {
    val open = NeedRules.listed(state.needs)
    item(key = "needs") {
        FoldingHeading(
            NeedsPage.TITLE,
            expanded,
            onToggle,
            summary = open.size.takeIf { it > 0 }?.toString(),
            detail = if (open.isEmpty()) NeedsPage.NOTHING else "In your mail and messages, waiting on you",
        )
    }
    if (!expanded) return
    itemsIndexed(open, key = { _, it -> "need-" + it.key }) { index, need -> ListTile(index, open.size) { NeedTile(need, state, now, zone, act) } }
    item(key = "needs-foot") { NeedsFoot(state, now, act) }
}

@Composable
private fun NeedTile(need: Need, state: NeedsState, now: Long, zone: ZoneId, act: (Action) -> Unit) {
    var showDraft by rememberSaveable(need.key) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(need.what, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        // A chat has no subject of its own.
        if (need.subject.isNotBlank()) Text(need.subject, style = MaterialTheme.typography.bodyMedium)
        Text(NeedsPage.line(need, now), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        NeedsPage.by(need, now, zone)?.let { Pill(it) }
        if (need.quote.isNotBlank()) Text("“${need.quote}”", style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic, color = MaterialTheme.colorScheme.onSurfaceVariant)
        NeedsPage.know(need)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.secondary) }
        NeedsPage.draft(need, state.pc)?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = if (need.draft?.state == NeedDraft.State.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary)
        }
        val text = need.draft?.text.orEmpty()
        if (showDraft && text.isNotBlank()) Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (NeedsPage.canDraft(need)) Button(onClick = { act(AskDraft(need.key)) }) { Text(if (need.draft == null) NeedsPage.DRAFT else NeedsPage.DRAFT_AGAIN) }
            if (text.isNotBlank()) OutlinedButton(onClick = { showDraft = !showDraft }) { Text(if (showDraft) "Hide the draft" else "Read the draft") }
            OutlinedButton(onClick = { act(DismissNeed(need.key)) }) { Text(NeedsPage.dismiss(need)) }
        }
    }
}

/** Under the list: those put away lately, each to bring back; how the mail was last read and whether the PC's on; the school's mail read now. */
@Composable
private fun NeedsFoot(state: NeedsState, now: Long, act: (Action) -> Unit) {
    Column(Modifier.padding(start = 28.dp, end = 20.dp, top = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        NeedsPage.putAway(state, now).forEach { need ->
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Put away: ${need.what}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 14.dp))
                TextButton(onClick = { act(ReopenNeed(need.key)) }) { Text(NeedsPage.BRING_BACK) }
            }
        }
        val small = MaterialTheme.typography.bodySmall
        val muted = MaterialTheme.colorScheme.onSurfaceVariant
        Text(NeedsPage.gmail(state.gmail, now), style = small, color = if (state.gmail.note != null) MaterialTheme.colorScheme.error else muted)
        NeedsPage.chats(state.chats, now)?.let { Text(it, style = small, color = if (state.chats.note != null) MaterialTheme.colorScheme.error else muted) }
        Text(NeedsPage.school(state.school, state.pc, now), style = small, color = if (state.school.note != null && state.school.askedAt == null) MaterialTheme.colorScheme.error else muted)
        Text(NeedsPage.pc(state.pc, now), style = small, color = muted)
        if (state.school.askedAt == null) TextButton(onClick = { act(ReadSchoolMail) }) { Text(NeedsPage.READ_SCHOOL) }
    }
}
