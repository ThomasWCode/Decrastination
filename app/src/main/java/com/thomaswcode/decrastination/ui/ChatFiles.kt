package com.thomaswcode.decrastination.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.thomaswcode.decrastination.AppGraph
import com.thomaswcode.decrastination.R
import com.thomaswcode.decrastination.core.ChatFile
import com.thomaswcode.decrastination.core.ChatMessage
import com.thomaswcode.decrastination.core.PcAsk
import com.thomaswcode.decrastination.core.PcStep
import com.thomaswcode.decrastination.files.BoxFiles
import com.thomaswcode.decrastination.sync.protocol.AnswerPcAsk
import com.thomaswcode.decrastination.views.ChatViews
import com.thomaswcode.decrastination.views.FileRow
import com.thomaswcode.decrastination.views.FilesView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The files waiting to go with your next message (D-191), sent to Files as each was picked; and those still being sent, by name. */
internal val chatFiles = MutableStateFlow<List<ChatFile>>(emptyList())
internal val chatFilesSending = MutableStateFlow<List<String>>(emptyList())

/** The most files a message takes, as the server holds to it. */
internal const val MAX_CHAT_FILES = 8

/** A picker for files to go with your next message: each sent to Files at once, and [say] told where one couldn't be. */
@Composable
internal fun rememberChatFile(graph: AppGraph, say: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val room = MAX_CHAT_FILES - chatFiles.value.size - chatFilesSending.value.size
        uris.take(room.coerceAtLeast(0)).forEach { uri -> send(graph, context, uri, say) }
        if (uris.size > room) say("$MAX_CHAT_FILES files a message at most.")
    }
    return { launcher.launch(arrayOf("*/*")) }
}

private fun send(graph: AppGraph, context: Context, uri: Uri, say: (String) -> Unit) {
    val key = uri.toString()
    graph.scope.launch(Dispatchers.Main.immediate) {
        chatFilesSending.update { it + key }
        try {
            val (file, why) = BoxFiles(context.applicationContext, graph).upload(uri)
            if (file != null) chatFiles.update { (it + file).take(MAX_CHAT_FILES) } else say("A file wasn't sent: ${why.orEmpty().replaceFirstChar { it.lowercase() }}")
        } finally {
            chatFilesSending.update { it - key }
        }
    }
}

/** The files waiting to go with your message: each a chip with its ✕, which takes it off the message (it stays in Files); those still being sent, said. */
@Composable
internal fun DraftFiles(files: List<ChatFile>, sending: Int) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        files.forEach { file ->
            InputChip(
                selected = false,
                onClick = { chatFiles.update { it - file } },
                label = { Text(file.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                trailingIcon = { Icon(painterResource(R.drawable.ic_close), contentDescription = "Not with it", modifier = Modifier.size(16.dp)) },
            )
        }
        if (sending > 0) InputChip(selected = false, onClick = {}, enabled = false, label = { Text(if (sending == 1) "Sending a file…" else "Sending $sending files…") })
    }
}

/** A message's files (D-191), yours or his: each its name and size, to download from Files. */
@Composable
internal fun MessageFiles(graph: AppGraph, message: ChatMessage) {
    if (message.files.isEmpty()) return
    Column(Modifier.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        message.files.forEach { file -> FileLine(graph, file.id, file.name, file.size, Format.bytes(file.size)) }
    }
}

/** One file: its name and size, and Download, which asks whether it's to go from Files once it's here; then where it went, to open. */
@Composable
private fun FileLine(graph: AppGraph, id: String, name: String, bytes: Long, size: String, after: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var asking by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf<BoxFiles.Saved?>(null) }
    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(size, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(enabled = !busy, onClick = { asking = true }) { Text(if (busy) "Saving…" else "Download") }
            }
            saved?.let { s ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(s.said, style = MaterialTheme.typography.bodySmall, color = if (s.uri == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary, modifier = Modifier.weight(1f))
                    s.uri?.let { uri -> TextButton(onClick = { open(context, uri, s.type) }) { Text("Open") } }
                }
            }
        }
    }
    if (asking) {
        var delete by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text("Download $name") },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(delete, { delete = it })
                    Text("Delete it from Files once it's downloaded")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    asking = false
                    busy = true
                    scope.launch {
                        try {
                            saved = BoxFiles(context.applicationContext, graph).download(id, name, bytes, delete)
                            after()
                        } finally {
                            busy = false
                        }
                    }
                }) { Text("Download") }
            },
            dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
        )
    }
}

private fun open(context: Context, uri: Uri, type: String) {
    val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(view)
    } catch (_: ActivityNotFoundException) {
        // Nothing opens it: it's in Downloads all the same.
    } catch (_: SecurityException) {
        // A viewer can be present but unavailable to this app.
    }
}

/** What a job on your PC asks of you (D-190): the step or the job in full, and Allow and Deny while it waits; then how it was answered. */
@Composable
internal fun PcAskCard(graph: AppGraph, message: ChatMessage, live: Boolean, now: Long) {
    val ask = message.ask ?: return
    val view = ChatViews.ask(message.id, ask, live, now)
    var sending by remember(message.id) { mutableStateOf(false) }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(view.heading, style = MaterialTheme.typography.titleSmall)
            Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                SelectionContainer {
                    Text(view.what, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, modifier = Modifier.fillMaxWidth().padding(8.dp))
                }
            }
            if (view.keys) Text("This would read your keys.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            if (view.waiting && live) {
                val run = ask.kind == PcAsk.Kind.Run
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !sending, onClick = {
                        sending = true
                        graph.scope.launch { runCatching { graph.act(AnswerPcAsk(message.id, true)) }; sending = false }
                    }) { Text(view.yes) }
                    OutlinedButton(enabled = !sending, onClick = {
                        sending = true
                        graph.scope.launch { runCatching { graph.act(AnswerPcAsk(message.id, false)) }; sending = false }
                    }) { Text(view.no) }
                }
                Text("Unanswered by ${Format.time(view.until, graph.clock.zone())}, it's " + if (run) "dropped." else "denied.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                view.state?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary) }
            }
        }
    }
}

/** What a job on your PC did (D-190), a step a line, each with how it was let, folded under his message. */
@Composable
internal fun PcSteps(message: ChatMessage) {
    if (message.steps.isEmpty()) return
    Column(Modifier.padding(start = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("What your PC did", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        message.steps.forEach { step ->
            val stopped = step.how == PcStep.How.Denied || step.how == PcStep.How.Blocked
            Text(step.line.take(STEP_LINE), style = MaterialTheme.typography.bodySmall, color = if (stopped) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The most of a step shown in its line. */
private const val STEP_LINE = 300

/** Files on the box (D-191), off the menu: what's there, each to download or delete, and a file to send there. */
class FilesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val graph = AppGraph.get(this)
        setContent { AppTheme { Files(graph, this) } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Files(graph: AppGraph, activity: Activity) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val box = remember { BoxFiles(context.applicationContext, graph) }
    var view by remember { mutableStateOf<FilesView?>(null) }
    var said by remember { mutableStateOf<String?>(null) }
    var listError by remember { mutableStateOf<String?>(null) }
    var loads by remember { mutableStateOf(0) }
    var deleting by remember { mutableStateOf<FileRow?>(null) }
    var sending by remember { mutableStateOf(0) }
    LaunchedEffect(loads) {
        val (got, why) = box.list()
        view = got ?: view
        listError = why
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            sending = uris.size
            try {
                for (uri in uris) {
                    val (_, why) = box.upload(uri)
                    if (why != null) said = "A file wasn't sent: ${why.replaceFirstChar { it.lowercase() }}"
                }
            } finally {
                sending = 0
                loads++
            }
        }
    }
    Scaffold(topBar = { BackBar("Files", activity) }) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item(key = "top") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    view?.let { Text(it.about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(view?.used.orEmpty(), style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                        OutlinedButton(enabled = sending == 0, onClick = { pick.launch(arrayOf("*/*")) }) { Text(if (sending > 0) "Sending…" else "Send a file") }
                    }
                    listError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    said?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = { said = null }) { Text("Dismiss") }
                    }
                }
            }
            val files = view?.files.orEmpty()
            if (view != null && files.isEmpty()) item(key = "none") { Text("Nothing's in Files.", style = MaterialTheme.typography.bodyLarge) }
            items(files, key = { it.id }) { file ->
                ElevatedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        FileLine(graph, file.id, file.name, file.bytes, "${file.size} · from ${file.from}, ${file.came} · ${file.goes}") { loads++ }
                        TextButton(onClick = { deleting = file }) { Text("Delete") }
                    }
                }
            }
        }
    }
    deleting?.let { file ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${file.name}?") },
            text = { Text("It goes from Files, for the website too. A message naming it keeps its ID, name, size and type.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    scope.launch {
                        box.delete(file.id)?.let { said = it }
                        loads++
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}
