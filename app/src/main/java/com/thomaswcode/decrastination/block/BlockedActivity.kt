package com.thomaswcode.decrastination.block

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.thomaswcode.decrastination.AppGraph
import com.thomaswcode.decrastination.core.About
import com.thomaswcode.decrastination.data.TaskTimer
import com.thomaswcode.decrastination.sync.protocol.StopSession
import com.thomaswcode.decrastination.ui.AppTheme
import com.thomaswcode.decrastination.ui.FelixFab
import com.thomaswcode.decrastination.ui.Format
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * What a blocked app shows instead while a focus session runs (D-175, docs/spec/blocking.md): what's blocked, the session
 * it's blocked for, and the ways on: **Back to it** opens the session's task, **End the session** stops the timer, which is
 * always allowed, and Back or **Go to the home screen** go there. It goes by itself once the session ends, or what it covers
 * is no longer blocked.
 *
 * Its own task (manifest), so neither Back nor Recents can reveal the app behind.
 */
class BlockedActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goHome()
        })
        val graph = AppGraph.get(this)
        setContent { AppTheme { Screen(graph) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    private fun goHome() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    private val targetName: String get() = intent.getStringExtra(EXTRA_TARGET).orEmpty()

    private fun targetLabel(): String = when (intent.getStringExtra(EXTRA_KIND)) {
        KIND_SITE -> targetName
        else -> runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(targetName, 0)).toString() }.getOrDefault(targetName)
    }

    @Composable
    private fun Screen(graph: AppGraph) {
        val session by graph.stores.session.state.collectAsStateWithLifecycle()
        val settings by graph.settings.state.collectAsStateWithLifecycle()
        val now by produceState(graph.clock.now()) {
            while (true) {
                delay(1_000)
                value = graph.clock.now()
            }
        }
        val timer = session.timer?.takeIf { it.running }
        // Its own target taken off the blocklist meanwhile.
        val targetBlocked = remember(settings) {
            when {
                targetName.isEmpty() -> true
                // A site: still listed, and its browser still one whose address bar is read.
                intent.getStringExtra(EXTRA_KIND) == KIND_SITE ->
                    targetName in settings.blockedSites && intent.getStringExtra(EXTRA_BROWSER)?.let { it in settings.checkedBrowsers } != false
                else -> graph.focus.target(targetName) != null
            }
        }
        // The session over (stopped, here or elsewhere, or its task done), or this no longer blocked: let it through.
        LaunchedEffect(timer == null, targetBlocked) {
            if (timer == null || !targetBlocked) finish()
        }
        Box(Modifier.fillMaxSize()) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                Column(
                    Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // On the app's pale lilac by day, its light lilac by night, as the website's ([com.thomaswcode.decrastination.ui.Colours]).
                    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(16.dp)) {
                        Text("Not now", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                    }
                    Text("${targetLabel()} is blocked while your focus session runs.", style = MaterialTheme.typography.bodyLarge)
                    timer?.let { SessionCard(it, now) }
                    timer?.let { t ->
                        Button(onClick = { openTask(t) }, modifier = Modifier.fillMaxWidth()) { Text("Back to it") }
                        OutlinedButton(onClick = { lifecycleScope.launch { graph.act(StopSession(t.sessionId)) } }, modifier = Modifier.fillMaxWidth()) { Text("End the session") }
                    }
                    TextButton(onClick = ::goHome, modifier = Modifier.fillMaxWidth()) { Text("Go to the home screen") }
                    // Room under it for Felix's button.
                    Spacer(Modifier.size(72.dp))
                }
            }
            // Felix here too (UI-16), about the session's task.
            FelixFab(
                this@BlockedActivity,
                timer?.let { About(taskId = it.taskId, taskTitle = it.label) } ?: About(),
                Modifier.align(Alignment.BottomEnd).safeDrawingPadding().padding(16.dp),
                // Its chat keeps a Back arrow: this task mustn't hold the app's home (D-121).
                back = true,
            )
        }
    }

    /** The session: what it's on, and till when, or how long it's run over (it blocks till it's stopped). */
    @Composable
    private fun SessionCard(timer: TaskTimer, now: Long) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Your focus session", style = MaterialTheme.typography.labelLarge)
                Text(timer.label, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    if (timer.endsAt > now) "Till ${Format.time(timer.endsAt, AppGraph.get(this@BlockedActivity).clock.zone())}" else "Over by ${Format.minutes(timer.overMin(now))}: blocking till you end it",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
    }

    /** The session's task, opened on its sheet in Work. */
    private fun openTask(timer: TaskTimer) {
        startActivity(TimerAlarms.sheet(this, timer))
        finish()
    }

    companion object {
        private const val EXTRA_TARGET = "target"
        private const val EXTRA_KIND = "kind"
        private const val EXTRA_BROWSER = "browser"
        private const val KIND_SITE = "site"

        fun intent(context: Context, target: Focus.Target): Intent =
            Intent(context, BlockedActivity::class.java)
                .putExtra(EXTRA_TARGET, target.name)
                .putExtra(EXTRA_KIND, if (target is Focus.Target.Site) KIND_SITE else "app")
                .putExtra(EXTRA_BROWSER, (target as? Focus.Target.Site)?.browser)
    }
}
