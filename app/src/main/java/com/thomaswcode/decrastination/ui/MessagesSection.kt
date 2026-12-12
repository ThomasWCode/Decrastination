package com.thomaswcode.decrastination.ui

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thomaswcode.decrastination.AppGraph
import com.thomaswcode.decrastination.block.FocusService
import com.thomaswcode.decrastination.data.Secret
import com.thomaswcode.decrastination.messages.Crypt15
import com.thomaswcode.decrastination.messages.MessagesWorker
import com.thomaswcode.decrastination.messages.PhoneWhatsApp
import kotlinx.coroutines.launch

/** WhatsApp on Setup and Settings → Sources (D-180): whether it's read, and what each of its readers needs and has. This phone's alone. */
@Composable
internal fun MessagesSection(graph: AppGraph, activity: Activity) {
    val state by graph.messages.state.collectAsStateWithLifecycle()
    val secrets by graph.secrets.present.collectAsStateWithLifecycle()
    var refresh by remember { mutableIntStateOf(0) }
    var entering by remember { mutableStateOf(false) }
    // Looked at again on coming back from Android's own pages.
    LifecycleResumeEffect(Unit) {
        refresh++
        onPauseOrDispose { }
    }
    val files = remember(refresh) { graph.whatsApp.filesAllowed() }
    val notices = remember(refresh) { PhoneWhatsApp.notificationsAllowed(activity) }
    val contacts = remember(refresh) { PhoneWhatsApp.contactsAllowed(activity) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        refresh++
        // The names a backup's chats go by are read with it: read again, as it was, for them.
        if (granted) MessagesWorker.now(graph.app, again = true)
    }
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(MessagesPage.SWITCH, style = MaterialTheme.typography.bodyLarge)
            Text(MessagesPage.NOTE, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            MessagesPage.held(state, graph.clock.now(), graph.clock.zone())?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(
            checked = state.reading,
            onCheckedChange = { on ->
                graph.scope.launch {
                    graph.messages.read(on)
                    if (on) MessagesWorker.now(graph.app)
                }
            },
        )
    }
    if (!state.reading) return
    val backup = MessagesPage.backup(state, Secret.WhatsAppKey in secrets, files, graph.replica.paired, graph.clock.now(), graph.clock.zone())
    SetupItem(
        backup.title, backup.done, backup.detail,
        action = if (files) "Enter key" to { entering = true } else "Allow" to { PhoneWhatsApp.filesPage(activity)?.let { open(activity, it) } },
    )
    MessagesPage.notifications(notices).let { SetupItem(it.title, it.done, it.detail, action = if (notices) null else "Allow" to { open(activity, PhoneWhatsApp.notificationsPage(activity)) }) }
    MessagesPage.screen(FocusService.isRunning(activity)).let { SetupItem(it.title, it.done, it.detail) }
    MessagesPage.contacts(contacts).let { SetupItem(it.title, it.done, it.detail, action = if (contacts) null else "Allow" to { ask.launch(PhoneWhatsApp.CONTACTS) }) }
    if (entering) {
        BackupKeyDialog(onDismiss = { entering = false }) { key ->
            entering = false
            graph.scope.launch {
                graph.secrets.put(Secret.WhatsAppKey, key)
                MessagesWorker.now(graph.app)
            }
        }
    }
}

private fun open(activity: Activity, page: Intent) {
    runCatching { activity.startActivity(page) }
}

/** The backup's key: one field, checked to be one, stored encrypted and never shown again. */
@Composable
private fun BackupKeyDialog(onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var typed by remember { mutableStateOf("") }
    val key = Crypt15.key(typed)
    val wrong = typed.isNotEmpty() && key == null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("WhatsApp's backup key") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    typed,
                    { typed = it },
                    label = { Text("64 digits") },
                    singleLine = true,
                    isError = wrong,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                if (wrong) Text(MessagesPage.NOT_A_KEY, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                Text(MessagesPage.KEY_NOTE, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(enabled = key != null, onClick = { key?.let(onSave) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
