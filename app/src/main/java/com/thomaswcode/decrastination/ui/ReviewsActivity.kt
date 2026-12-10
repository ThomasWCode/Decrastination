package com.thomaswcode.decrastination.ui

import android.app.Activity
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thomaswcode.decrastination.AppGraph
import com.thomaswcode.decrastination.sync.protocol.UndoTidy
import kotlinx.coroutines.launch

/**
 * The weeks' records (LR-01), newest first: what each learned of your pace, the tidy of what's remembered with its Undo,
 * and that week's check-in answers.
 */
class ReviewsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val graph = AppGraph.get(this)
        setContent { AppTheme { Reviews(graph, this) } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Reviews(graph: AppGraph, activity: Activity) {
    val log by graph.log.state.collectAsStateWithLifecycle()
    val memory by graph.memory.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val zone = graph.clock.zone()
    var said by remember { mutableStateOf<String?>(null) }
    val cards = ReviewPage.cards(log, memory, zone)
    // A Back arrow, as every page off the menu has.
    Scaffold(topBar = { BackBar("Reviews", activity) }) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            said?.let { item(key = "said") { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.secondary) } }
            if (cards.isEmpty()) item(key = "none") { Text(ReviewPage.NONE_YET, style = MaterialTheme.typography.bodyLarge) }
            items(cards, key = { it.review.at }) { card ->
                ReviewCard(card, onUndoTidy = { scope.launch { said = graph.act(UndoTidy(card.review.at)) } })
            }
        }
    }
}

@Composable
private fun ReviewCard(card: ReviewPage.Card, onUndoTidy: () -> Unit) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(card.week, style = MaterialTheme.typography.titleMedium)
            card.lines.forEach { MarkdownText(it, MaterialTheme.typography.bodyMedium) }
            card.tidy?.let { tidy ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tidy, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    if (card.tidyUndoable) TextButton(onClick = onUndoTidy) { Text("Undo") }
                }
            }
            card.checkIn?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}
