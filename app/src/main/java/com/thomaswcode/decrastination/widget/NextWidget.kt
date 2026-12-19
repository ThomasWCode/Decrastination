package com.thomaswcode.decrastination.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.color.ColorProvider
import androidx.glance.material3.ColorProviders
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.thomaswcode.decrastination.AppGraph
import com.thomaswcode.decrastination.R
import com.thomaswcode.decrastination.block.TimerAlarms
import com.thomaswcode.decrastination.sync.protocol.StartSession
import com.thomaswcode.decrastination.sync.protocol.StopSession
import com.thomaswcode.decrastination.core.left
import com.thomaswcode.decrastination.ui.Colours
import com.thomaswcode.decrastination.ui.MainActivity
import com.thomaswcode.decrastination.ui.OpenTaskActivity
import kotlin.math.roundToInt

/**
 * What's due, on the home screen (stage 1 of docs/plan_assistant, Q182): the open tasks by their due day, the overdue first
 * and in red, each with ▶ to start the timer on it (■ to stop the one running on it), and ↻. A tap on a task opens it where
 * it lives; the count over the list opens the app. What's wrong is said first, in a strip of its own.
 */
/** The lilac and the red for what's on the widget's lilac card, by day and by night, in what reads there ([Colours.accentOn]). */
private object OnCard {
    val accent = ColorProvider(day = Colours.accentOn(Colours.Light), night = Colours.accentOn(Colours.Dark))
    val error = ColorProvider(day = Colours.errorOn(Colours.Light), night = Colours.errorOn(Colours.Dark))
}

/** The frame round the card and the list ([Colours.WidgetFrameDay], [Colours.WidgetFrameNight]): graphite by night, as the app's background. */
private val Frame = ColorProvider(day = Colours.WidgetFrameDay, night = Colours.WidgetFrameNight)

class NextWidget : GlanceAppWidget() {

    /** Exact, so the list can fill whatever height the widget is given. */
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val graph = AppGraph.get(context)
        WidgetUpdater.scheduleRedraw(context, graph)
        provideContent {
            // Recomposes as the tasks change while the widget's session lasts; WidgetUpdater redraws it after that, and at
            // midnight and deadlines.
            val tasks by graph.tasks.state.collectAsState()
            val session by graph.stores.session.state.collectAsState()
            val learning by graph.stores.learning.state.collectAsState()
            val model = WidgetModel.from(tasks, graph.clock.now(), graph.clock.zone(), session.timer) { it.left(learning.calibration.multiplierFor(it), learning.calibration.stepMultiplierFor(it)).roundToInt() }
            // The app's lilac ([com.thomaswcode.decrastination.ui.Colours], D-150), as the app has it.
            GlanceTheme(colors = ColorProviders(light = Colours.Light, dark = Colours.Dark)) { Content(model) }
        }
    }

    /*
     * As the app is laid out: the count and ↻ in a card of the accent colour, the tasks under it as tiles a shade off the
     * background with a sliver between each, the overdue marked down their edge, and trouble in the error colours, first.
     * A Glance column draws at most ten children: spacing is padding, and the list is one lazy column, however long.
     */
    @Composable
    private fun Content(model: WidgetModel) {
        val context = LocalContext.current
        val app = actionStartActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        Column(
            GlanceModifier.fillMaxSize().appWidgetBackground().cornerRadius(20.dp)
                .background(Frame).padding(8.dp),
        ) {
            model.warning?.let { Warning(it, app) }
            Row(
                GlanceModifier.fillMaxWidth().cornerRadius(16.dp).background(GlanceTheme.colors.primaryContainer).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // The count opens the app, which has all of it.
                Text(
                    model.summary,
                    maxLines = 2,
                    modifier = GlanceModifier.defaultWeight().clickable(app),
                    style = TextStyle(color = GlanceTheme.colors.onPrimaryContainer, fontSize = 15.sp, fontWeight = FontWeight.Bold),
                )
                Spacer(GlanceModifier.width(8.dp))
                Image(
                    ImageProvider(R.drawable.ic_refresh),
                    contentDescription = "Sync now",
                    colorFilter = ColorFilter.tint(OnCard.accent),
                    modifier = GlanceModifier.size(28.dp).clickable(actionRunCallback<RefreshAction>()),
                )
            }
            if (model.list.isNotEmpty()) {
                Spacer(GlanceModifier.height(6.dp))
                LazyColumn(GlanceModifier.fillMaxWidth().defaultWeight().cornerRadius(16.dp)) {
                    items(model.list) { row ->
                        when (row) {
                            is WidgetModel.Day -> DayRow(row)
                            is WidgetModel.Line -> ListRow(row)
                        }
                    }
                    if (model.more > 0) {
                        item {
                            Text(
                                "${model.more} more in the app",
                                maxLines = 1,
                                modifier = GlanceModifier.fillMaxWidth().background(GlanceTheme.colors.surfaceVariant)
                                    .padding(horizontal = 14.dp, vertical = 7.dp).clickable(app),
                                style = TextStyle(color = GlanceTheme.colors.primary, fontSize = 13.sp, fontWeight = FontWeight.Medium),
                            )
                        }
                    }
                }
            }
        }
    }

    /** A day's heading over its tasks; the overdue's in red. */
    @Composable
    private fun DayRow(day: WidgetModel.Day) {
        Text(
            day.text,
            maxLines = 1,
            modifier = GlanceModifier.fillMaxWidth().padding(start = 8.dp, top = 6.dp, bottom = 3.dp),
            style = TextStyle(color = if (day.urgent) GlanceTheme.colors.error else GlanceTheme.colors.primary, fontSize = 13.sp, fontWeight = FontWeight.Bold),
        )
    }

    /** A task as a tile: the overdue marked in red down its edge, when it's due and its minutes, ▶ or ■ beside. */
    @Composable
    private fun ListRow(line: WidgetModel.Line) {
        val context = LocalContext.current
        Box(GlanceModifier.fillMaxWidth().padding(bottom = 3.dp)) {
            Row(
                GlanceModifier.fillMaxWidth().background(GlanceTheme.colors.surfaceVariant).padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(GlanceModifier.defaultWeight().clickable(actionStartActivity(OpenTaskActivity.intent(context, line.taskId))), verticalAlignment = Alignment.CenterVertically) {
                    Box(GlanceModifier.width(4.dp).height(18.dp).cornerRadius(2.dp).background(if (line.urgent) GlanceTheme.colors.error else GlanceTheme.colors.outline)) {}
                    Column(GlanceModifier.defaultWeight().padding(start = 10.dp, end = 8.dp)) {
                        Text(
                            line.text,
                            maxLines = 1,
                            style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 14.sp, fontWeight = if (line.urgent) FontWeight.Medium else FontWeight.Normal),
                        )
                        if (line.due.isNotEmpty()) {
                            Text(line.due, maxLines = 1, style = TextStyle(color = if (line.urgent) GlanceTheme.colors.error else GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp))
                        }
                    }
                    // The minutes, or while a timer runs on it, the timer's pill in their place.
                    Pill(line.timerPill ?: line.minutes, urgent = line.urgent)
                }
                Spacer(GlanceModifier.width(8.dp))
                Image(
                    ImageProvider(if (line.timing) R.drawable.ic_stop else R.drawable.ic_play),
                    contentDescription = if (line.timing) "Stop the timer" else "Start a timer",
                    colorFilter = ColorFilter.tint(GlanceTheme.colors.primary),
                    modifier = GlanceModifier.size(24.dp).clickable(actionRunCallback<StartAction>(StartAction.parameters(line))),
                )
            }
        }
    }

    /**
     * A short value set apart, as the app's pills are; [urgent] in the error colours. The others
     * are in the surface colour, which stands apart from the tiles in light mode as in dark.
     */
    @Composable
    private fun Pill(text: String, urgent: Boolean = false) {
        Text(
            text,
            maxLines = 1,
            modifier = GlanceModifier.cornerRadius(10.dp)
                .background(if (urgent) GlanceTheme.colors.errorContainer else GlanceTheme.colors.surface)
                .padding(horizontal = 8.dp, vertical = 2.dp),
            style = TextStyle(
                color = if (urgent) GlanceTheme.colors.onErrorContainer else GlanceTheme.colors.onSurface,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            ),
        )
    }

    /** What's wrong, set apart in the error colours, first; a tap opens the app, whose ⋮ menu leads to the fix. */
    @Composable
    private fun Warning(text: String, app: Action) {
        Box(GlanceModifier.fillMaxWidth().padding(bottom = 6.dp)) {
            Text(
                text,
                maxLines = 1,
                modifier = GlanceModifier.fillMaxWidth().cornerRadius(12.dp).background(GlanceTheme.colors.errorContainer)
                    .padding(horizontal = 12.dp, vertical = 5.dp).clickable(app),
                style = TextStyle(color = GlanceTheme.colors.onErrorContainer, fontSize = 12.sp, fontWeight = FontWeight.Bold),
            )
        }
    }
}

/**
 * ▶: a timer started on [TASK], on its step [STEP] (none, -1, for the task) (D-112); or ■: the one running on it stopped, down the
 * app's own path, and the widget drawn again.
 */
class StartAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        when (val action = shown(parameters)) {
            is StopSession -> TimerAlarms.stop(context, action)
            is StartSession -> TimerAlarms.start(context, action)
            else -> Unit
        }
        WidgetUpdater.update(context)
    }

    companion object {
        val TASK = ActionParameters.Key<String>("task")
        val STEP = ActionParameters.Key<Int>("step")
        private val STOP = ActionParameters.Key<Boolean>("stop")
        private val EXPECTED = ActionParameters.Key<String>("expected")
        private val STEP_KEY = ActionParameters.Key<String>("stepKey")

        internal fun parameters(line: WidgetModel.Line) = actionParametersOf(
            TASK to line.taskId,
            STEP to (line.step ?: -1),
            STOP to line.timing,
            EXPECTED to line.expected.orEmpty(),
            STEP_KEY to line.stepKey.orEmpty(),
        )

        /** A callback from a widget drawn by an older build can only refresh it. */
        internal fun shown(parameters: ActionParameters): com.thomaswcode.decrastination.sync.protocol.Action? {
            val stop = parameters[STOP] ?: return null
            val expected = (parameters[EXPECTED] ?: return null).ifEmpty { null }
            if (stop) return expected?.let(::StopSession)
            val taskId = parameters[TASK] ?: return null
            val step = (parameters[STEP] ?: return null).takeIf { it >= 0 }
            return StartSession(taskId, step, expected, parameters[STEP_KEY]?.ifEmpty { null })
        }
    }
}

/** ↻: reads every source now, and asks the Teams widget to sync Teams (Q21: a sync on a tap). */
class RefreshAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        AppGraph.get(context).sync.refreshAll(teams = true)
    }
}
