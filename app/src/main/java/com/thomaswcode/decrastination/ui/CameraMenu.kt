package com.thomaswcode.decrastination.ui

import android.app.Activity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.thomaswcode.decrastination.AppGraph
import com.thomaswcode.decrastination.block.PhotoFiles
import com.thomaswcode.decrastination.core.Enrichments
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.sources.gmail.GmailThreads
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


/** A task's photo of the work can be added (AI-23): an open one Claude reads, as its own sheet offers it. */
internal fun takesPhoto(task: TaskItem): Boolean = task.isOpen && Enrichments.jobFor(task, GmailThreads::textRead) != null

/**
 * Work's camera button (6.5.0): what the photo's for, as a sheet of two. *New tasks from a photo* (NF-01, as the button did);
 * *Add a photo to a task*, the tasks whose own sheet offers it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CameraMenu(
    graph: AppGraph,
    tasks: List<TaskItem>,
    onNewTasks: () -> Unit,
    onTask: (String) -> Unit,
    onClose: () -> Unit,
) {
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            ListTile(0, 2, onClick = onNewTasks) {
                Text("New tasks from a photo", style = MaterialTheme.typography.bodyLarge)
                Text("Homework photographed, read into tasks of your own to check", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            ListTile(1, 2, onClick = { open = if (open == TASK) null else TASK }) {
                Text("Add a photo to a task", style = MaterialTheme.typography.bodyLarge, fontWeight = if (open == TASK) FontWeight.SemiBold else null)
                Text("Kept with it, and Claude reads it again with it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (open == TASK) {
                val takes = tasks.filter(::takesPhoto).sortedBy { it.dueAt ?: Long.MAX_VALUE }
                if (takes.isEmpty()) Hint("No open task Claude reads.")
                takes.forEachIndexed { i, task ->
                    ListTile(i, takes.size, onClick = { onTask(task.id) }) {
                        Text(task.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                        if (task.photo != null) Text("Has a photo: this one in its place", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
}

private const val TASK = "task"

/**
 * A photo of [taskId]'s work (AI-23), from Work's camera menu (6.5.0): from the camera or the gallery, kept with it and read with it,
 * as its own sheet's button does. Stays composed till the picture comes back, as its launchers are its own.
 */
@Composable
internal fun TaskPhoto(graph: AppGraph, activity: Activity, taskId: String, say: (String) -> Unit, onClose: () -> Unit) {
    val shot = remember { File(activity.cacheDir, "photos/task.jpg") }
    var choosing by rememberSaveable { mutableStateOf(true) }
    val picture = rememberPicture(activity, graph.scope, shot) { taken ->
        if (taken) {
            graph.scope.launch {
                val jpeg = withContext(Dispatchers.IO) { PhotoFiles.shrink(shot).also { shot.delete() } }
                if (jpeg == null) {
                    say("Couldn't read the photo.")
                } else {
                    graph.photos.attachPhoto(taskId, jpeg)
                    say(if (graph.claudeAskable()) "Photo kept: Claude reads the task again with it." else "Photo kept: it's read with the task once Claude is on.")
                }
            }
        } else {
            shot.delete()
        }
        onClose()
    }
    if (choosing) {
        CameraOrGallery("A photo of the work", "Kept with the task, and Claude reads it again with it.", onCamera = {
            choosing = false
            picture.camera()
        }, onGallery = {
            choosing = false
            picture.gallery()
        }, onDismiss = onClose)
    }
}
