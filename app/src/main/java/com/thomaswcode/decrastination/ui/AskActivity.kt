package com.thomaswcode.decrastination.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.speech.RecognizerIntent
import android.widget.Toast
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.thomaswcode.decrastination.AppGraph
import com.thomaswcode.decrastination.R
import com.thomaswcode.decrastination.block.TimerAlarms
import com.thomaswcode.decrastination.block.Focus
import com.thomaswcode.decrastination.sync.protocol.StartSession
import com.thomaswcode.decrastination.core.About
import com.thomaswcode.decrastination.core.ChatActs
import com.thomaswcode.decrastination.core.ChatMessage
import com.thomaswcode.decrastination.core.ChatPhoto
import com.thomaswcode.decrastination.core.ChatSummary
import com.thomaswcode.decrastination.core.GmailWrites
import com.thomaswcode.decrastination.core.Ids
import com.thomaswcode.decrastination.core.Instruction
import com.thomaswcode.decrastination.core.InstructionRules
import com.thomaswcode.decrastination.core.InstructionStatus
import com.thomaswcode.decrastination.core.Kind
import com.thomaswcode.decrastination.core.Memories
import com.thomaswcode.decrastination.core.OwnTaskRules
import com.thomaswcode.decrastination.core.Proposal
import com.thomaswcode.decrastination.core.ProposalState
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.core.Speaker
import com.thomaswcode.decrastination.core.TaskItem
import com.thomaswcode.decrastination.felix.ChatPrompts
import com.thomaswcode.decrastination.felix.Conversation
import com.thomaswcode.decrastination.felix.Draft
import com.thomaswcode.decrastination.felix.FelixAnswers
import com.thomaswcode.decrastination.felix.FelixWords
import com.thomaswcode.decrastination.felix.Replies
import com.thomaswcode.decrastination.felix.Unsent
import com.thomaswcode.decrastination.sync.protocol.ApplyProposal
import com.thomaswcode.decrastination.sync.protocol.CancelAnswer
import com.thomaswcode.decrastination.sync.protocol.ClearChat
import com.thomaswcode.decrastination.sync.protocol.DiscardProposal
import com.thomaswcode.decrastination.sync.protocol.MarkAnswered
import com.thomaswcode.decrastination.sync.protocol.RateMessage
import com.thomaswcode.decrastination.sync.protocol.ReadChat
import com.thomaswcode.decrastination.sync.protocol.SendMessage
import com.thomaswcode.decrastination.sync.protocol.UndoAct
import com.thomaswcode.decrastination.sync.protocol.UndoMemory
import com.thomaswcode.decrastination.sync.protocol.UndoProposal
import com.thomaswcode.decrastination.sync.protocol.UnmarkAnswered
import com.thomaswcode.decrastination.sync.protocol.WithdrawQuestion
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Asking Claude (Q29), in place of the Instructions page: **Chat**, where you tell it about
 * your work and it answers with cards to add a task or apply changes, and where every message of
 * Felix's is, what he writes unasked among them; and **Your changes**, the instructions in use (taken
 * back there) and any still to check. A message about a task, an event or a day comes from its page,
 * with what it's about shown over the box. Each day's date over its first message, the time under each,
 * and a divider over what's new; scrolled back, the earlier messages; a message swiped or held to reply
 * to it ([ChatScreenState], docs/spec/felix.md §The chat). Opened from his notification, it opens
 * at the message it was for; left once it's been seen (Q120: 3 seconds on screen, a message of yours
 * sent, or at once from his notification), what's in it is read ([Conversation.read]). The app's home
 * (D-121): the Plan button opens Work or returns to the current tab. Back at the root sends the app to the back.
 * The box's words are the app's ([Conversation.draft]), so every chat screen shows the same ones.
 */
class AskActivity : ComponentActivity() {

    /** What the message being written is about, from the page that opened this one. */
    private val about = mutableStateOf(About())

    /** Words handed in to send (the Calendar's box), or only to go in the box ([sendHanded]). */
    private val handed = mutableStateOf<String?>(null)

    /** Whether [handed] is sent, or only put in the box to be changed or sent (*What gives?*, PL-02). */
    private var sendHanded = true

    /** The screen's state beside the chat: the divider, where it opens, the earlier pages, the reply being written. */
    private val screen = ChatScreenState()

    /** Opened from his notification just now: what was unread is marked already, as it was before it was read. */
    private var openedAt = false

    /** Whether the Chat tab is the one showing, not Your changes: only then is the chat on screen. */
    private var chatTab by mutableStateOf(true)

    /**
     * Opened from the block screen ([EXTRA_BACK]): its bar keeps a Back arrow in place of the Plan button, and
     * has neither Setup's mark nor Work's menu, as the block screen's own task mustn't hold the app's pages.
     */
    private var back = false

    /** Back on the chat at its task's root, the app's home, sends the app to the back rather than closing the chat (D-121). */
    private val toBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            moveTaskToBack(true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val graph = AppGraph.get(this)
        back = (savedInstanceState ?: intent.extras)?.getBoolean(EXTRA_BACK, false) ?: false
        onBackPressedDispatcher.addCallback(this, toBack)
        // Made again (turned, or brought back): what it's about kept, the words handed in already sent, and
        // the tab showing, the message being replied to and the archive's pages loaded, as they were.
        if (savedInstanceState == null) {
            take(intent)
        } else {
            about.value = aboutFrom(savedInstanceState)
            chatTab = savedInstanceState.getBoolean(STATE_CHAT_TAB, true)
            // The message replied to from the window at once; one scrolled back to, from the archive, off the main thread.
            val replying = savedInstanceState.getString(STATE_REPLYING)
            val inWindow = replying?.let { id -> graph.chat.value.messages.firstOrNull { it.id == id } }
            screen.restored(savedInstanceState.getInt(STATE_EARLIER), inWindow, savedInstanceState.getBoolean(STATE_OFFERED))
            if (replying != null && inWindow == null) {
                screen.restoringReply(replying)
                lifecycleScope.launch { withContext(Dispatchers.IO) { graph.conversation.outbox.find(replying) }?.let(screen::restoredReply) }
            }
            // After a stop of the process, the box's words back; turned, the holder has them already.
            val saved = Draft(savedInstanceState.getString(STATE_DRAFT).orEmpty(), savedInstanceState.getLong(STATE_DRAFT_AT))
            graph.conversation.draft.value = ChatScreenState.restoredDraft(graph.conversation.draft.value, saved)
        }
        // A message that couldn't be kept comes back to the screen in front, or the next to come in front (U-05).
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                graph.conversation.unsent.filterNotNull().collect { takeUnsent(graph) }
            }
        }
        setContent { AppTheme { Screen(graph) } }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val a = about.value
        outState.putString(EXTRA_TASK, a.taskId)
        outState.putString(EXTRA_TASK_TITLE, a.taskTitle)
        outState.putString(EXTRA_EVENT, a.eventKey)
        outState.putString(EXTRA_EVENT_TITLE, a.eventTitle)
        outState.putLong(EXTRA_EVENT_START, a.eventStart ?: 0L)
        outState.putString(EXTRA_DAY, a.day)
        outState.putInt(STATE_EARLIER, screen.earlier)
        outState.putString(STATE_REPLYING, screen.replyingTo?.id)
        outState.putBoolean(STATE_OFFERED, screen.offered)
        outState.putBoolean(STATE_CHAT_TAB, chatTab)
        outState.putBoolean(EXTRA_BACK, back)
        val draft = AppGraph.get(this).conversation.draft.value
        outState.putString(STATE_DRAFT, draft.text)
        outState.putLong(STATE_DRAFT_AT, draft.at)
    }

    /** The box's words are now [text], as of now. */
    private fun setDraft(graph: AppGraph, text: String) {
        graph.conversation.draft.value = Draft(text, graph.clock.now())
    }

    /** The message that couldn't be kept taken back into the box, and let go of: its subject and reply with it, where the box was empty. */
    private fun takeUnsent(graph: AppGraph) {
        val unsent = graph.conversation.unsent.getAndUpdate { null } ?: return
        val (text, asItWas) = ChatScreenState.withUnsent(graph.conversation.draft.value.text, unsent)
        setDraft(graph, text)
        if (asItWas) {
            about.value = unsent.about
            screen.replyingTo = unsent.replyTo
        }
    }

    /** What a message is about, from an intent's extras or a saved state's. */
    private fun aboutFrom(b: Bundle?): About = About(
        taskId = b?.getString(EXTRA_TASK),
        taskTitle = b?.getString(EXTRA_TASK_TITLE),
        eventKey = b?.getString(EXTRA_EVENT),
        eventTitle = b?.getString(EXTRA_EVENT_TITLE),
        eventStart = b?.getLong(EXTRA_EVENT_START, 0L)?.takeIf { it != 0L },
        day = b?.getString(EXTRA_DAY),
    )

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    private fun take(intent: Intent) {
        // Every way in is to the chat: left on Your changes, the Chat tab's shown.
        showingChat(true)
        about.value = aboutFrom(intent.extras)
        sendHanded = intent.getBooleanExtra(EXTRA_SEND, true)
        handed.value = intent.getStringExtra(EXTRA_TEXT)
        // From his notification: opened at its message, what was unread marked for this visit, and what
        // it held read now (now as it opens, not as the work runs, which may be after another came).
        intent.getStringExtra(EXTRA_OPEN_AT)?.let { id ->
            val graph = AppGraph.get(this)
            screen.opened(graph.chat.value, graph.clock.now(), at = id)
            openedAt = true
            val now = graph.clock.now()
            graph.scope.launch { graph.act(ReadChat(now)) }
        }
    }

    override fun onResume() {
        super.onResume()
        // Not the block screen's chat: left alone in that task, Back closes it, as its arrow does.
        toBack.isEnabled = isTaskRoot && !back
        // What waits for Claude (it was off, resting, or capped) is tried again on opening.
        val graph = AppGraph.get(this)
        // What's unread marked for this visit, for its divider: from his notification, as it was when it
        // opened; on Your changes, once the Chat tab's shown.
        if (!openedAt && chatTab) screen.opened(graph.chat.value, graph.clock.now())
        // From his notification, seen at once: you read it there.
        if (openedAt) screen.markSeen()
        openedAt = false
        graph.conversation.chatInFront = chatTab
        if (chatTab) watchSeen()
        graph.scope.launch {
            graph.conversation.answerChat()
            // On the screen they're shown on: you're waiting on them.
            graph.instructions.readInstructions(interactive = true)
        }
    }

    override fun onPause() {
        super.onPause()
        val graph = AppGraph.get(this)
        seeing?.cancel()
        graph.conversation.chatInFront = false
        graph.conversation.chatSeen = false
        val now = graph.clock.now()
        // Every message closed again for the next visit, its labels done with, and what it showed read, where it was seen (Q120).
        val read = chatTab && screen.seen(now)
        screen.paused(read = now.takeIf { read })
        // What arrived while it was on screen was seen: read up to now, so only what comes after is his notification.
        // Passed through unseen, his notification's left as it is: nothing took it away, and one swiped off stays off.
        if (read) graph.scope.launch { graph.act(ReadChat(now)) }
    }

    /** Counting this visit's time on screen, till it's seen ([watchSeen]). */
    private var seeing: Job? = null

    /**
     * The chat on screen, seen once it's been there [ChatScreenState.READ_AFTER_MS], unbroken (Q120), or at once
     * where it's marked so already ([seen]).
     */
    private fun watchSeen() {
        seeing?.cancel()
        val graph = AppGraph.get(this)
        seeing = lifecycleScope.launch {
            if (!screen.seen(graph.clock.now())) delay(ChatScreenState.READ_AFTER_MS)
            seen()
        }
    }

    /** This visit seen: his notification taken away, as what it held is on the screen, and what it shows read as it's left. */
    private fun seen() {
        val graph = AppGraph.get(this)
        screen.markSeen()
        graph.conversation.chatSeen = true
        graph.conversation.outbox.notify(graph.clock.now())
    }

    /** A message of yours sent from here: you've answered, so you've read (Q120), whatever the time on screen. */
    private fun seenBySending() {
        seeing?.cancel()
        seen()
    }

    /**
     * The Chat tab shown, or Your changes ([chat] false): the chat's on screen only on its tab, so what
     * arrives while the other's showing is his notification. Left for it, the chat is left as the screen
     * is (what it showed read where it was seen, every message closed again); back on it, it's opened as
     * the screen is, at what came meanwhile, and his notification's taken away once it's seen. Called
     * before the tab changes, so the chat is drawn knowing where it opens.
     */
    private fun showingChat(chat: Boolean) {
        if (chatTab == chat) return
        chatTab = chat
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        val graph = AppGraph.get(this)
        graph.conversation.chatInFront = chat
        val now = graph.clock.now()
        if (chat) {
            screen.opened(graph.chat.value, now)
            watchSeen()
        } else {
            seeing?.cancel()
            graph.conversation.chatSeen = false
            val read = screen.seen(now)
            screen.paused(read = now.takeIf { read })
            if (read) graph.scope.launch { graph.act(ReadChat(now)) }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Screen(graph: AppGraph) {
        val chat by graph.chat.state.collectAsStateWithLifecycle()
        // The archive read a month at a time, only as it's wanted (D-96): its newest pages as you scroll back
        // to them (or had them before the screen was made again), and the messages replies on screen quote
        // from it; off the main thread. Till then, whether it holds any is said by whether it has a month's file.
        val archiveChanged by graph.chatArchive.changes.collectAsStateWithLifecycle()
        var quoted by remember { mutableStateOf(emptySet<String>()) }
        val archiveRead by produceState(0 to emptyList<ChatMessage>(), screen.earlier, archiveChanged) {
            val earlier = screen.earlier
            value = earlier to if (earlier == 0) emptyList() else withContext(Dispatchers.IO) { graph.chatArchive.recent(earlier + ChatScreenState.PAGE) }
        }
        val archive = archiveRead.second
        // Pages asked for and not read yet: a quote's message further back waits for them.
        val reading = archiveRead.first != screen.earlier
        val quotes by produceState(emptyList<ChatMessage>(), quoted, archiveChanged) {
            value = if (quoted.isEmpty()) emptyList() else withContext(Dispatchers.IO) { quoted.mapNotNull(graph.chatArchive::find) }
        }
        val holds = remember(chat.messages, archiveChanged) { graph.chatArchive.holdsAny }
        val unread = screen.earlier == 0 && holds
        val instructions by graph.instructions.state.collectAsStateWithLifecycle()
        val tasks by graph.tasks.state.collectAsStateWithLifecycle()
        val settings by graph.settings.state.collectAsStateWithLifecycle()
        val byId = tasks.tasks.associateBy { it.id }
        val now = graph.clock.now()
        val zone = graph.clock.zone()
        val scope = rememberCoroutineScope()
        val tab = if (chatTab) 0 else 1
        // At once, not a frame later: a box whose words came late would put back what's just been typed, dropping keys.
        val held by graph.conversation.draft.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
        val draft = held.text
        var menu by remember { mutableStateOf(false) }
        var clearing by remember { mutableStateOf(false) }
        // What he remembers, from the menu, each to delete, as Settings → Felix has it.
        var remembering by rememberSaveable { mutableStateOf(false) }
        // A card's task being changed before it's added: "<message id>|<proposal id>".
        var editing by rememberSaveable { mutableStateOf<String?>(null) }
        val model by graph.stores.model.state.collectAsStateWithLifecycle()
        val claudeOn = serviceAccess(graph).active(settings, model.aiUsage.keyProblem)
        val toCheck = instructions.instructions.filter { it.state != InstructionStatus.Applied }.sortedByDescending { it.at }
        val inUse = instructions.applied.reversed()
        // His messages waiting for your answer (D-99), shown so: all but a check-in's under way can be
        // marked answered, each or all at once, with an Undo for a moment.
        val checkIn = chat.felix.checkInDraft != null
        val awaiting = Replies.awaitingIds(chat.messages, checkIn, now, zone)
        val markable = Replies.markable(chat.messages, checkIn, awaiting)
        val snackbar = remember { SnackbarHostState() }
        fun mark(ids: Collection<String>) {
            scope.launch {
                val marked = graph.act(MarkAnswered(ids.toList()))
                if (marked.ids.isEmpty()) return@launch
                val said = if (marked.ids.size == 1) "Marked answered" else "${marked.ids.size} marked answered"
                val undo = withTimeoutOrNull(ChatRows.UNDO_BAR_MS) { snackbar.showSnackbar(said, actionLabel = "Undo", duration = SnackbarDuration.Indefinite) }
                if (undo == SnackbarResult.ActionPerformed) graph.act(UnmarkAnswered(marked))
            }
        }

        // Words handed in: sent, or, when only to be put there, put in the box.
        val words = handed.value
        LaunchedEffect(words) {
            if (words != null) {
                // Sent, they're your answer: the visit's seen. Only put in the box, they aren't.
                if (sendHanded) seenBySending()
                // Let go of once sent: cleared first, they recomposed this effect away, which cancelled
                // the send halfway, its message saved to the file but neither shown nor answered.
                val sent = sendHanded && graph.act(SendMessage(words, about.value, Ids.next()))
                handed.value = null
                if (!sent) setDraft(graph, ChatScreenState.withHanded(graph.conversation.draft.value.text, words)) else about.value = About()
            }
        }

        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                TopAppBar(
                    title = { Text(settings.felixName) },
                    navigationIcon = {
                        if (back) {
                            IconButton(onClick = { finish() }) { Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back") }
                        } else {
                            // Plan (UI-16) returns to the open Work or Stats tab. With neither open, Work opens over chat.
                            IconButton(onClick = {
                                startActivity(Intent(this@AskActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                            }) { Icon(painterResource(R.drawable.ic_calendar), contentDescription = "Plan") }
                        }
                    },
                    actions = {
                        // The home's bar (UI-18): Setup's mark, and Work's menu under the chat's own items. Not the
                        // block screen's chat ([back]): what they open would go into the block screen's task.
                        if (!back) SetupMark(graph, this@AskActivity)
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ic_more_vert), contentDescription = "Menu") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(text = { Text("Mark all answered") }, enabled = markable.isNotEmpty(), onClick = {
                                    menu = false
                                    mark(markable)
                                })
                                DropdownMenuItem(text = { Text("What ${settings.felixName} remembers") }, onClick = {
                                    menu = false
                                    remembering = true
                                })
                                DropdownMenuItem(text = { Text("Clear the chat") }, enabled = chat.messages.isNotEmpty(), onClick = {
                                    menu = false
                                    clearing = true
                                })
                                if (!back) {
                                    HorizontalDivider()
                                    MainActivity.MENU.forEach { (label, page) ->
                                        DropdownMenuItem(text = { Text(label) }, onClick = {
                                            menu = false
                                            startActivity(Intent(this@AskActivity, page))
                                        })
                                    }
                                }
                            }
                        }
                    },
                )
            },
        ) { padding ->
            Column(Modifier.padding(padding).fillMaxSize().imePadding()) {
                PrimaryTabRow(selectedTabIndex = tab) {
                    Tab(selected = tab == 0, onClick = { showingChat(true) }, text = { Text("Chat") })
                    Tab(selected = tab == 1, onClick = { showingChat(false) }, text = {
                        // How many wait to be checked, as a badge: the label stays one line.
                        BadgedBox(badge = { if (toCheck.isNotEmpty()) Badge { Text("${toCheck.size}") } }) { Text("Your changes") }
                    })
                }
                if (tab == 0) {
                    Chat(graph, screen, chat.messages, archive, quotes, unread, reading, byId, now, zone, claudeOn, awaiting, markable, onMark = ::mark, onQuoted = { quoted = quoted + it }, onEdit = { m, p -> editing = "$m|$p" })
                    // His replies to offer (UI-06), under his last message: a tap answers it, as a reply to
                    // it from anywhere does (a check-in's answer, an event's, with no call).
                    // His newest message still waiting for your answer since your last turn, a question or a nudge (with
                    // several asked together, the one before it once that's answered): the box and the chips answer it
                    // (D-98); else his last message's replies, where it's his. One of his you chose to reply to (a swipe,
                    // its waiting line tapped) shows its own. A nudge just above the box takes it with no strip, your
                    // words its reply ([quiet]); one further up has its strip, as a question has.
                    val turn = Replies.turn(chat.messages, checkIn, now, zone)
                    val pending = turn.pending
                    val nudge = turn.nudge
                    val quiet = turn.quiet
                    val chosen = screen.replyingTo?.takeIf { it.from == Speaker.Felix && it.answeredAt == null && it.suggestedReplies.isNotEmpty() }
                    val last = chosen ?: turn.last
                    LaunchedEffect(pending?.id, checkIn, quiet?.id) { screen.offer(pending?.takeIf { quiet == null }, checkIn, nudge) }
                    if (last != null && last.suggestedReplies.isNotEmpty()) {
                        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            last.suggestedReplies.forEach { reply ->
                                SuggestionChip(onClick = {
                                    // Answered by it: the box replies to nothing, till his next question's offered.
                                    if (screen.replyingTo?.id == last.id) screen.sent()
                                    seenBySending()
                                    graph.scope.launch { graph.act(SendMessage(reply, id = Ids.next(), replyTo = last.id)) }
                                }, label = { Text(reply) })
                            }
                        }
                    }
                    // The photos waiting to go with your next message (6.8.0), and the tick box, ticked each time they're shown.
                    val drafted by chatDraft.collectAsStateWithLifecycle()
                    var deleting by rememberSaveable { mutableStateOf(true) }
                    val pickPhoto = rememberChatPhoto(graph, this@AskActivity, settings.felixName) { if (chatDraft.value.size == 1) deleting = true }
                    // The files waiting to go with it (D-191), each sent to Files as it's picked.
                    val filed by chatFiles.collectAsStateWithLifecycle()
                    val filing by chatFilesSending.collectAsStateWithLifecycle()
                    val pickFile = rememberChatFile(graph) { said -> Toast.makeText(this@AskActivity, said, Toast.LENGTH_LONG).show() }
                    InputBar(
                        name = settings.felixName,
                        draft = draft,
                        onDraft = { setDraft(graph, it) },
                        about = about.value,
                        onForget = { about.value = About() },
                        replyingTo = screen.replyingTo,
                        onNotReplying = { screen.notReplying() },
                        now = now,
                        zone = zone,
                        photos = drafted.isNotEmpty(),
                        onPhoto = pickPhoto.takeIf { drafted.size < ChatPhoto.MAX },
                        pictures = { DraftPhotos(this@AskActivity, drafted, deleting) { deleting = it } },
                        files = filed.isNotEmpty() || filing.isNotEmpty(),
                        sendable = filing.isEmpty(),
                        onFile = pickFile.takeIf { filed.size + filing.size < MAX_CHAT_FILES },
                        attached = { DraftFiles(filed, filing.size) },
                    ) {
                        // Kept whatever the screen does meanwhile (Back at once): sent from the app's scope, the
                        // box cleared at once and filled again only if it couldn't be.
                        val text = draft
                        val subject = about.value
                        val replying = screen.replyingTo
                        // Its photos (6.8.0), each let go once it's answered, or kept a fortnight, as the box was ticked.
                        val pictures = drafted.map { ChatPhoto(it, kept = !deleting) }
                        val attached = filed
                        val app = applicationContext
                        setDraft(graph, "")
                        about.value = About()
                        chatDraft.value = emptyList()
                        chatFiles.value = emptyList()
                        screen.sent()
                        seenBySending()
                        graph.scope.launch {
                            // The box's own reply to his nudge takes none of its subject: your words go to him as they are. A subject given
                            // takes its place (6.6.0's, on the website too): the words go as a turn about it, not as the answer to a question
                            // about something else; a message chosen with Reply still is.
                            // One whose write failed (a full disk) is as one not sent: back in the box, to send again (U-05). One
                            // the chat kept before a later write failed went: its answer asked for, not sent again from the box.
                            val id = UUID.randomUUID().toString()
                            // Its photos where the message that names them finds them, and the server's copy is sent from, first.
                            val kept = withContext(Dispatchers.IO) { pictures.all { keepDrafted(graph, app, it.hash) } }
                            val sent = kept && runCatching { graph.act(SendMessage(text, subject, id, (replying ?: quiet?.takeIf { subject == About() })?.id, replying != null, pictures, attached)) }
                                .getOrElse { error ->
                                    if (graph.chat.value.messages.any { it.id == id }) {
                                        Log.w(AppGraph.TAG, "Your message was kept, a write after it failed: its answer asked for", error)
                                        graph.conversation.answerChat()
                                        true
                                    } else {
                                        Log.w(AppGraph.TAG, "Your message couldn't be kept: it's back in the box", error)
                                        false
                                    }
                                }
                            // Back through the holder, as this screen may be gone. Another still waiting for a screen isn't written over.
                            if (!sent) graph.conversation.unsent.update { waiting -> waiting?.copy(text = text + "\n\n" + waiting.text) ?: Unsent(text, subject, replying) }
                            // Its photos back in the box with it; gone with it, their waiting copies let go.
                            if (!sent) chatDraft.update { (pictures.map { it.hash } + it).distinct().take(ChatPhoto.MAX) } else withContext(Dispatchers.IO) { pictures.forEach { File(draftDir(app), "${it.hash}.jpg").delete() } }
                            // Its files back in the box with it.
                            if (!sent) chatFiles.update { (attached + it).distinctBy { f -> f.id }.take(MAX_CHAT_FILES) }
                        }
                    }
                } else {
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                        section("To check", toCheck, graph, byId, now, zone)
                        section("In use", inUse, graph, byId, now, zone)
                        if (instructions.instructions.isEmpty()) {
                            item(key = "none") {
                                Text(
                                    "No changes in use. What you apply from the chat is listed here, and taken back here too.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 28.dp, vertical = 16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        editing?.split('|', limit = 2)?.let { (messageId, proposalId) ->
            val proposal = chat.messages.firstOrNull { it.id == messageId }?.proposals?.firstOrNull { it.id == proposalId }
            val task = proposal?.task
            // Added as it came (D-60): it's changed as any task of yours is, in the form.
            val added = proposal?.made?.takeIf { proposal.state == ProposalState.Applied }?.let { id -> tasks.tasks.firstOrNull { it.id == id } }
            if (added != null) {
                OwnTaskForm(graph, added) { editing = null }
            } else if (task == null || proposal.state == ProposalState.Applied) {
                LaunchedEffect(editing) { editing = null }
            } else {
                OwnTaskForm(graph, editing = null, initial = task, onSave = { changed ->
                    graph.act(ApplyProposal(messageId, proposalId, changed))
                    graph.chat.value.messages.firstOrNull { it.id == messageId }?.proposals?.firstOrNull { it.id == proposalId }?.state == ProposalState.Applied
                }) { editing = null }
            }
        }
        if (remembering) {
            ModalBottomSheet(onDismissRequest = { remembering = false }) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                    Text("What ${settings.felixName} remembers", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 16.dp))
                    MemorySection(graph)
                }
            }
        }
        // The very first email finished here, by Felix's done, waits for your OK: asked here too.
        GmailOkSheet(graph)
        if (clearing) {
            AlertDialog(
                onDismissRequest = { clearing = false },
                title = { Text("Clear the chat?") },
                text = { Text("Its messages go, the earlier ones too. What you added or applied from it stays: your tasks, and your changes (taken back under Your changes).") },
                confirmButton = {
                    TextButton(onClick = {
                        clearing = false
                        screen.cleared()
                        scope.launch { graph.act(ClearChat) }
                    }) { Text("Clear") }
                },
                dismissButton = { TextButton(onClick = { clearing = false }) { Text("Cancel") } },
            )
        }
    }

    private fun LazyListScope.section(title: String, list: List<Instruction>, graph: AppGraph, tasks: Map<String, TaskItem>, now: Long, zone: ZoneId) {
        if (list.isEmpty()) return
        item(key = "title-$title") { SectionHeading(title, trailing = "${list.size}") }
        itemsIndexed(list, key = { _, it -> it.id }) { index, instruction ->
            ListTile(index, list.size) { InstructionContent(graph, instruction, tasks, now, zone) }
        }
    }

    companion object {
        private const val EXTRA_TEXT = "text"
        private const val EXTRA_SEND = "send"
        private const val EXTRA_TASK = "task"
        private const val EXTRA_TASK_TITLE = "taskTitle"
        private const val EXTRA_EVENT = "event"
        private const val EXTRA_EVENT_TITLE = "eventTitle"
        private const val EXTRA_EVENT_START = "eventStart"
        private const val EXTRA_DAY = "day"
        private const val EXTRA_OPEN_AT = "openAt"
        private const val EXTRA_BACK = "back"
        private const val STATE_EARLIER = "earlier"
        private const val STATE_REPLYING = "replyingTo"
        private const val STATE_OFFERED = "offered"
        private const val STATE_CHAT_TAB = "chatTab"
        private const val STATE_DRAFT = "draft"
        private const val STATE_DRAFT_AT = "draftAt"

        /**
         * The chat, about [about], with [text] to send; with [send] false, only put in the box, to be
         * changed or sent. From his notification, opened at
         * the message [openAt], what the notification held read. From the block screen ([back]), with a Back
         * arrow in place of the Plan button.
         */
        fun intent(context: Context, about: About = About(), text: String? = null, send: Boolean = true, openAt: String? = null, back: Boolean = false): Intent = Intent(context, AskActivity::class.java)
            .putExtra(EXTRA_OPEN_AT, openAt)
            .putExtra(EXTRA_BACK, back)
            .putExtra(EXTRA_TEXT, text)
            .putExtra(EXTRA_SEND, send)
            .putExtra(EXTRA_TASK, about.taskId)
            .putExtra(EXTRA_TASK_TITLE, about.taskTitle)
            .putExtra(EXTRA_EVENT, about.eventKey)
            .putExtra(EXTRA_EVENT_TITLE, about.eventTitle)
            .putExtra(EXTRA_EVENT_START, about.eventStart ?: 0L)
            .putExtra(EXTRA_DAY, about.day)
    }
}

/**
 * The conversation, newest at the foot, kept in view as it grows; each day's date over its first
 * message, and the divider over the first unread, for this visit (docs/spec/felix.md §The chat).
 * Opened at his notification's message, else at the first unread, else at the foot; scrolled back to
 * the top, the archive's earlier messages, a page at a time ([unread]: it holds some, none read yet), and
 * what replies on screen quote from it ([quotes], asked for by [onQuoted]). A message swiped right, or held
 * for Reply, is the one the next replies to. His silences (he chose not to write) aren't shown.
 */
@Composable
private fun ColumnScope.Chat(
    graph: AppGraph,
    screen: ChatScreenState,
    all: List<ChatMessage>,
    archive: List<ChatMessage>,
    quotes: List<ChatMessage>,
    unread: Boolean,
    reading: Boolean,
    tasks: Map<String, TaskItem>,
    now: Long,
    zone: ZoneId,
    claudeOn: Boolean,
    awaiting: Set<String>,
    markable: Set<String>,
    onMark: (Collection<String>) -> Unit,
    onQuoted: (Set<String>) -> Unit,
    onEdit: (messageId: String, proposalId: String) -> Unit,
) {
    val list = rememberLazyListState()
    val name = graph.settings.value.felixName
    val scope = rememberCoroutineScope()
    var lookup by remember { mutableStateOf<Job?>(null) }
    // Your rating of one of his being written (D-120): its message and thumb, held here, not in the message's row,
    // so a turn of the phone, which makes the screen again, keeps the box and what's in it (U-03).
    var ratingId by rememberSaveable { mutableStateOf<String?>(null) }
    var ratingUp by rememberSaveable { mutableStateOf(true) }
    ratingId?.let { id ->
        (all + archive).firstOrNull { it.id == id }?.let { message ->
            RateDialog(message, ratingUp, onDismiss = { ratingId = null }) { thumb, words, preferred ->
                ratingId = null
                graph.scope.launch { graph.act(RateMessage(message.id, thumb, words, preferred)) }
            }
        }
    }
    val rows = remember(all, archive, quotes, unread, screen.earlier, screen.firstUnread, zone) { screen.items(all, archive, zone, unread, quotes) }
    val shown = all.filter { it.from == Speaker.You || it.text.isNotBlank() }
    // Yours waiting for his answer, with nothing to say why (Claude off, resting, a failed call): he's
    // typing, whatever he's written unasked since.
    val waiting = all.lastOrNull { it.from == Speaker.You && it.answeredAt == null }
    val typing = waiting != null && waiting.note == null
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    // At the foot once it's been put somewhere: what follows slides into view.
    var settled by remember { mutableStateOf(false) }
    // Where it opens (his notification's message, else the first unread, with the divider over it), or a
    // quote tapped: that message, once, its pages read first ([reading]); one no longer there (the chat
    // cleared), the foot.
    LaunchedEffect(screen.scrollTo, rows.size, reading) {
        val target = screen.scrollTo ?: return@LaunchedEffect
        val at = rows.indexOfFirst { it.key == target }
        if (at < 0 && reading) return@LaunchedEffect
        if (at < 0) list.scrollToItem(rows.size + 1) else list.scrollToItem(1 + if (at > 0 && rows[at - 1] == ChatRows.Item.Divider) at - 1 else at)
        settled = true
        screen.scrolled()
    }
    // Else at the foot, kept there as the conversation grows (not as earlier pages load over it). Where it
    // opens at a message, not: read as the list is drawn, as that message's scroll clears it at once.
    val opening = screen.scrollTo
    LaunchedEffect(shown.lastOrNull()?.id, waiting?.note, typing) {
        if (shown.isEmpty() || opening != null) return@LaunchedEffect
        val foot = rows.size + if (typing) 2 else 1
        if (settled) list.animateScrollToItem(foot) else list.scrollToItem(foot)
        settled = true
    }
    // Replies on screen quoting what isn't read of the archive: those messages read, for their quotes.
    val known = remember(all, archive, quotes) { (all + archive + quotes).mapTo(HashSet()) { it.id } }
    LaunchedEffect(list, rows, known) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.mapTo(HashSet()) { it.key } }.collect { keys ->
            val past = rows.mapNotNullTo(HashSet()) { r -> (r as? ChatRows.Item.Message)?.takeIf { it.key in keys }?.message?.replyTo?.takeIf { it !in known } }
            if (past.isNotEmpty()) onQuoted(past)
        }
    }
    // Scrolled back near the top by you: the archive's next page, as a messaging app loads its history;
    // a few rows before the top, so the list keeps your place by the message you're at as it grows over it.
    val archived by rememberUpdatedState(archive.size.takeUnless { unread })
    LaunchedEffect(list) {
        var dragged = false
        launch { list.interactionSource.interactions.collect { if (it is DragInteraction.Start) dragged = true } }
        snapshotFlow { list.firstVisibleItemIndex }.collect { if (dragged && it <= EARLIER_WITHIN) screen.loadEarlier(archived) }
    }
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(key = "intro") {
            Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!claudeOn) {
                    Text(
                        SetupPage.chatGuide(graph.sendsCommands()),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (shown.isEmpty()) {
                    Text(
                        ChatRows.intro(graph.settings.value.felixName),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ChatRows.EXAMPLES.forEach { Text("“$it”", style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
        items(rows, key = { it.key }) { row ->
            when (row) {
                ChatRows.Item.Earlier -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    TextButton(onClick = { screen.loadEarlier(archive.size.takeUnless { unread }) }) { Text("Earlier messages") }
                }
                is ChatRows.Item.Day -> DayLine(row.date, today)
                ChatRows.Item.Divider -> NewMessages()
                is ChatRows.Item.Message -> {
                    val message = row.message
                    val flash = screen.flash == message.id
                    LaunchedEffect(flash) {
                        if (flash) {
                            delay(FLASH_MS)
                            screen.flashed()
                        }
                    }
                    SwipeToReply(onReply = { screen.replyTo(message) }) {
                        if (message.from == Speaker.You) {
                            Yours(graph, message, row.quote, name, flash, now, zone, onQuote = { id ->
                                // One further back than the pages read: the archive read back as far as it. Only the
                                // last quote tapped is followed: one still being looked for gives way.
                                lookup?.cancel()
                                if (!screen.reveal(id, all, archive)) lookup = scope.launch { withContext(Dispatchers.IO) { graph.chatArchive.back(id) }?.let { screen.revealBack(id, it) } }
                            }) { screen.replyTo(message) }
                        } else {
                            val markIt = if (!row.archived && message.id in markable) { { onMark(listOf(message.id)) } } else null
                            Claudes(graph, screen, message, tasks, flash, now, zone, onEdit, live = !row.archived, waiting = !row.archived && message.id in awaiting, onMarkAnswered = markIt, onRate = { up -> ratingId = message.id; ratingUp = up }) { screen.replyTo(message) }
                        }
                    }
                }
            }
        }
        if (typing) item(key = "typing") { Typing(graph) }
        item(key = "end") { Box(Modifier.size(1.dp)) }
    }
}

/** How long the message his notification opened the chat at stays tinted. */
private const val FLASH_MS = 1_000L

/** How near the top of the list (in rows) scrolling back loads the archive's next page. */
private const val EARLIER_WITHIN = 5

/** The line over a day's first message: "Today", "Yesterday", or its date. */
@Composable
private fun DayLine(date: LocalDate, today: LocalDate) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text(
            ChatRows.dayLine(date, today),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 12.dp, vertical = 4.dp),
        )
    }
}

/** The line over the first message unread when the chat opened, for that visit only, as messaging apps draw it. */
@Composable
private fun NewMessages() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.primary)
        Text("New messages", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 8.dp))
        HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.primary)
    }
}

/**
 * A message's row, swiped right to reply to it (docs/spec/felix.md §The chat): the reply arrow shown
 * as it's dragged, a haptic tick past a third of the width, and let go there, [onReply]; it springs back
 * either way. A drag more down than across scrolls the list instead.
 */
@Composable
private fun SwipeToReply(onReply: () -> Unit, content: @Composable () -> Unit) {
    val haptic = LocalHapticFeedback.current
    var width by remember { mutableIntStateOf(0) }
    var offset by remember { mutableFloatStateOf(0f) }
    var past by remember { mutableStateOf(false) }
    val reach = width / 3f
    Box(
        Modifier.fillMaxWidth()
            .onSizeChanged { width = it.width }
            .draggable(
                orientation = Orientation.Horizontal,
                state = rememberDraggableState { delta ->
                    offset = (offset + delta).coerceIn(0f, reach * 1.2f)
                    val over = reach > 0f && offset >= reach
                    if (over && !past) haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                    past = over
                },
                onDragStopped = {
                    if (past) onReply()
                    past = false
                    animate(offset, 0f) { value, _ -> offset = value }
                },
            ),
    ) {
        Icon(
            painterResource(R.drawable.ic_reply),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.align(Alignment.CenterStart).padding(start = 8.dp).graphicsLayer { alpha = if (reach > 0f) (offset / reach).coerceIn(0f, 1f) else 0f },
        )
        Box(Modifier.fillMaxWidth().offset { IntOffset(offset.roundToInt(), 0) }) { content() }
    }
}

/**
 * A message's bubble, [colour] in [shape]: held, Reply and Copy, Mark answered where it waits
 * for your answer ([onMarkAnswered], D-99), and a thumb up or down on one of his ([onRate], D-120); the
 * one his notification opened the chat at ([flash]) tinted for a moment.
 */
@Composable
private fun Bubble(message: ChatMessage, colour: Color, shape: Shape, flash: Boolean, onReply: () -> Unit, onTap: () -> Unit = {}, onMarkAnswered: (() -> Unit)? = null, onRate: ((Boolean) -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    val tint by animateColorAsState(if (flash) MaterialTheme.colorScheme.tertiaryContainer else colour, label = "flash")
    Box {
        Surface(
            color = tint,
            contentColor = contentColorFor(colour),
            shape = shape,
            modifier = Modifier.widthIn(max = 320.dp).clip(shape).combinedClickable(onClick = onTap, onLongClick = { menu = true }),
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), content = content)
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("Reply") }, onClick = {
                menu = false
                onReply()
            })
            onMarkAnswered?.let { mark ->
                DropdownMenuItem(text = { Text("Mark answered") }, onClick = {
                    menu = false
                    mark()
                })
            }
            DropdownMenuItem(text = { Text("Copy") }, onClick = {
                menu = false
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Message", message.text))
            })
            onRate?.let { rate ->
                listOf(true, false).forEach { up ->
                    DropdownMenuItem(
                        text = { Text(if (up) "Thumbs up" else "Thumbs down") },
                        leadingIcon = { Icon(painterResource(if (up) R.drawable.ic_thumb_up else R.drawable.ic_thumb_down), contentDescription = null) },
                        onClick = {
                            menu = false
                            rate(up)
                        },
                    )
                }
            }
        }
    }
}

/**
 * When [message] was sent, in small type under its bubble; while it waits for your answer
 * ([waiting], D-99), saying so, a tap on it the message's Reply ([onAnswer]); and, rated, your thumb
 * after it (D-120), a tap on it your rating to change ([onRated]).
 */
@Composable
private fun Time(message: ChatMessage, zone: ZoneId, waiting: Boolean = false, onAnswer: () -> Unit = {}, onRated: () -> Unit = {}) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (!waiting) {
            Text(Format.time(message.at, zone), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
        } else {
            Row(Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Reply", onClick = onAnswer).padding(horizontal = 6.dp, vertical = 2.dp)) {
                Text(Format.time(message.at, zone), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(" · waiting for your answer", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
        }
        if (message.rating.isNotEmpty()) {
            val up = message.rating == Conversation.RATED_UP
            Icon(
                painterResource(if (up) R.drawable.ic_thumb_up else R.drawable.ic_thumb_down),
                contentDescription = if (up) "Rated thumbs up: change" else "Rated thumbs down: change",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clip(CircleShape).clickable(onClick = onRated).padding(4.dp).size(14.dp),
            )
        }
    }
}

/**
 * Your rating of his [message] (D-120), from holding it: the thumb you chose ([up]), his message, the texts he
 * didn't send where he wrote some, one of which you may pick as the one you'd rather have had, and what you'd say of it, which may be nothing. Saved,
 * [onSave] with your thumb, words and pick; Remove, on one already rated, with null, taking it off.
 */
@Composable
private fun RateDialog(message: ChatMessage, up: Boolean, onDismiss: () -> Unit, onSave: (Boolean?, String, String) -> Unit) {
    // Kept through a turn of the phone, as the chat's box is (U-03).
    var words by rememberSaveable(message.id) { mutableStateOf(message.feedback) }
    var preferred by rememberSaveable(message.id) { mutableStateOf(message.preferred) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(painterResource(if (up) R.drawable.ic_thumb_up else R.drawable.ic_thumb_down), contentDescription = null) },
        title = { Text(if (up) "Thumbs up" else "Thumbs down") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(message.text, style = MaterialTheme.typography.bodyMedium)
                // What else he wrote and didn't send (D-120): tapped, the one you'd rather have had; tapped again, none.
                if (message.unsent.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("He also wrote: tap one you'd rather have had", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        message.unsent.forEach { text ->
                            val picked = text == preferred
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (picked) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).selectable(selected = picked, onClick = { preferred = if (picked) "" else text }),
                            ) {
                                Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = words,
                    onValueChange = { words = it.take(Conversation.MAX_FEEDBACK) },
                    label = { Text(if (up) "What was good? (optional)" else "What's off? (optional)") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(up, words, preferred) }) { Text("Save") } },
        dismissButton = {
            Row {
                if (message.rating.isNotEmpty()) TextButton(onClick = { onSave(null, "", "") }) { Text("Remove") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

/** The message a reply answers, over its words: who wrote it and its first line, in a tinted block; tapped, [onOpen] goes to it. */
@Composable
private fun Quote(quote: ChatMessage, name: String, onOpen: () -> Unit) {
    Row(
        Modifier.padding(bottom = 6.dp).height(IntrinsicSize.Min).clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)).clickable(onClick = onOpen),
    ) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
        Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            Text(if (quote.from == Speaker.Felix) name else "You", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            Text(quote.said.trim().lineSequence().first(), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * A message of yours, on the right: what it replies to where that isn't the message above ([quote],
 * tapped, [onQuote] goes to it), what it's about, your words and their time; and, while it waits for a
 * reason (Claude off, a failed call), why. Held, [onReply] is Reply.
 */
@Composable
private fun Yours(graph: AppGraph, message: ChatMessage, quote: ChatMessage?, name: String, flash: Boolean, now: Long, zone: ZoneId, onQuote: (String) -> Unit, onReply: () -> Unit) {
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        Bubble(message, MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp), flash, onReply) {
            quote?.let { Quote(it, name) { onQuote(it.id) } }
            if (message.about != About()) Text(aboutLine(message.about, now, zone), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
            MessagePhotos(graph, message, now)
            // Its files (D-191), each to download from Files.
            MessageFiles(graph, message)
            if (message.text.isNotBlank()) Text(message.text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Time(message, zone)
        // While it's answered, he's typing ([Typing]), under it.
        val note = message.note
        if (message.answeredAt == null && note != null) {
            Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 6.dp))
            // Why the server couldn't be asked, once the phone sends commands, as nothing in the chat changes then to say so.
            var unasked by remember(message.id) { mutableStateOf<String?>(null) }
            Row {
                TextButton(onClick = { graph.scope.launch { graph.tryAgain().let { why -> withContext(Dispatchers.Main) { unasked = why } } } }) { Text("Try again") }
                TextButton(onClick = { scope.launch { graph.act(WithdrawQuestion(message.id)) } }) { Text("Take back") }
            }
            unasked?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }
    }
}

/**
 * Felix answering, on his side (in place of "Felix is thinking… 12 s"): three
 * dots rising in turn in a bubble of his, as a messaging app shows someone typing; and once the
 * call has run [ChatRows.CANCEL_AFTER_S], a way to stop waiting (AC-08).
 */
@Composable
private fun Typing(graph: AppGraph) {
    val since by graph.conversation.answeringSince.collectAsStateWithLifecycle()
    var clock by remember { mutableStateOf(graph.clock.now()) }
    LaunchedEffect(since) {
        while (since != null) {
            clock = graph.clock.now()
            delay(1_000)
        }
    }
    val long = since?.let { (clock - it) / 1_000 >= ChatRows.CANCEL_AFTER_S } == true
    val name = graph.settings.value.felixName
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(18.dp, 18.dp, 18.dp, 4.dp)) {
            Dots(Modifier.padding(horizontal = 16.dp, vertical = 15.dp).semantics { contentDescription = "$name is typing" })
        }
        if (long) TextButton(onClick = { graph.scope.launch { graph.act(CancelAnswer) } }) { Text("Cancel") }
    }
}

/** Three dots, each rising and brightening in turn, [DOT_STEP_MS] after the one before: a wave every [DOT_CYCLE_MS]. */
@Composable
private fun Dots(modifier: Modifier) {
    val wave = rememberInfiniteTransition(label = "typing")
    val colour = MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { i ->
            val up by wave.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(DOT_CYCLE_MS / 2, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse,
                    initialStartOffset = StartOffset(i * DOT_STEP_MS),
                ),
                label = "dot $i",
            )
            Box(
                Modifier.size(8.dp)
                    .graphicsLayer {
                        translationY = -up * 3.dp.toPx()
                        alpha = 0.35f + 0.65f * up
                    }
                    .background(colour, CircleShape),
            )
        }
    }
}

/** The typing dots' wave ([Dots]): one rise and fall, and how far behind the one before each dot rises. */
private const val DOT_CYCLE_MS = 1_200
private const val DOT_STEP_MS = 200

/**
 * A message of Felix's, on the left: his words and their time; what he did under them folded behind a
 * chevron at the bubble's corner, red where something went wrong, and unfolded as it always was, with
 * every Undo (docs/spec/felix.md §The chat); the label that says it in a line ([Labelled]); and
 * outside the fold, a task he shows you. Held, [onReply] is Reply, and
 * Mark answered ([onMarkAnswered]) while it's [waiting] for your answer, which its time line says (D-99).
 */
@Composable
private fun Claudes(graph: AppGraph, screen: ChatScreenState, message: ChatMessage, tasks: Map<String, TaskItem>, flash: Boolean, now: Long, zone: ZoneId, onEdit: (String, String) -> Unit, live: Boolean, waiting: Boolean = false, onMarkAnswered: (() -> Unit)? = null, onRate: (Boolean) -> Unit = {}, onReply: () -> Unit) {
    val folds = ChatSummary.folds(message)
    val open = message.id in screen.open
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column {
            // A look of his in two texts (D-120): each but the last in a bubble of its own above it, held as the message is.
            val texts = FelixAnswers.texts(message)
            texts.dropLast(1).forEach { text ->
                Bubble(message, MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(18.dp, 18.dp, 18.dp, 4.dp), flash, onReply, onMarkAnswered = onMarkAnswered, onRate = onRate) {
                    MarkdownText(text, MaterialTheme.typography.bodyLarge)
                }
                Spacer(Modifier.height(4.dp))
            }
            Labelled(screen, message) {
                // A tap on the bubble opens or closes what's folded, as its chevron does: a bigger place to tap.
                Bubble(message, MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(18.dp, 18.dp, 18.dp, 4.dp), flash, onReply, onTap = { if (folds) screen.toggle(message.id) }, onMarkAnswered = onMarkAnswered, onRate = onRate) {
                    MarkdownText(texts.last(), MaterialTheme.typography.bodyLarge)
                    if (folds) Chevron(open, ChatSummary.problems(message) > 0, Modifier.align(Alignment.End)) { screen.toggle(message.id) }
                }
            }
            Time(message, zone, waiting, onAnswer = onReply, onRated = { onRate(message.rating == Conversation.RATED_UP) })
        }
        // A photo check's line and what was left out, in the chat under his words, not folded (6.10.1).
        Outside(message)
        // What a job on your PC asks of you, with Allow and Deny, and the files it sent (D-190, D-191): the point of the message, never folded.
        PcAskCard(graph, message, live, now)
        MessageFiles(graph, message)
        // A message in the app's words carries its own button: the week's review to open, its summary to send.
        // A task he shows you (AI-14), the point of the message: never folded.
        message.proposals.filter { it.open != null }.forEach { ProposalCard(graph, message.id, it, tasks, now, zone, onEdit, live) }
        AnimatedVisibility(folds && open) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // What he searched the web for, and the pages it found, each to open.
                Searched(message)
                // What a job on your PC did, a step a line (D-190).
                PcSteps(message)
                message.proposals.filter { it.open == null }.forEach { ProposalCard(graph, message.id, it, tasks, now, zone, onEdit, live) }
                // What it remembered or forgot (AI-21), in small type under its words, each with its Undo.
                Remembered(graph, message, live)
                // What it did beyond its cards (AI-14; D-60, everything he does), likewise, each with its Undo;
                // and what it says of them with nothing to undo (a change refused, where a time went).
                Acts(graph, message, live)
            }
        }
    }
}

/** The corner of a bubble with something folded under it: down while it's closed, up while it's open; red where something under it went wrong. */
@Composable
private fun Chevron(open: Boolean, problem: Boolean, modifier: Modifier, onToggle: () -> Unit) {
    Icon(
        painterResource(R.drawable.ic_expand_more),
        contentDescription = if (open) "Hide what he did" else "Show what he did",
        tint = if (problem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.size(24.dp).clip(CircleShape).clickable(onClick = onToggle).graphicsLayer { rotationZ = if (open) 180f else 0f },
    )
}

/**
 * [bubble] with [message]'s label behind it (Q5: A), where it gets one ([ChatScreenState.labels]):
 * [LABEL_IN_MS] after it's shown the label slides out from under the bubble's edge, to its right where
 * there's room, else below it, from its start; it stays [LABEL_STAYS_MS] and slides back, and is gone.
 * Drawn under the bubble, so it comes out from behind it, and over nothing else, so the list doesn't move;
 * never wider than the row, its end cut. Tapped, it opens what's folded.
 */
@Composable
private fun Labelled(screen: ChatScreenState, message: ChatMessage, bubble: @Composable () -> Unit) {
    val line = remember(message) { ChatSummary.line(message) }
    // Looked at again once its line has something in it (an answer's changes and acts are kept after its
    // words), and at each opening of the chat, as what's unread then has changed.
    val shows = remember(message.id, line.isEmpty, screen.visit) { screen.labels(message) }
    if (!shows) {
        bubble()
        return
    }
    var out by remember { mutableStateOf(false) }
    // Its time counted from when its row is on screen, not when the list made it ready, a little ahead.
    var placed by remember { mutableStateOf(false) }
    LaunchedEffect(message.id, placed) {
        if (!placed) return@LaunchedEffect
        screen.labelled(message.id)
        delay(LABEL_IN_MS)
        out = true
        delay(LABEL_STAYS_MS)
        out = false
    }
    val slide by animateFloatAsState(if (out) 1f else 0f, tween(LABEL_SLIDE_MS), label = "label")
    val gap = with(LocalDensity.current) { 6.dp.roundToPx() }
    BoxWithConstraints(Modifier.onPlaced { placed = true }) {
        val room = constraints.maxWidth
        val widest = maxWidth
        var bubbleSize by remember { mutableStateOf(IntSize.Zero) }
        var labelSize by remember { mutableStateOf(IntSize.Zero) }
        val beside = bubbleSize.width + gap + labelSize.width <= room
        Box {
            // Only while it's out or sliding: back behind the bubble, it's gone, for a tap and TalkBack too.
            if (out || slide > 0f) {
                Box(Modifier.matchParentSize()) {
                    Label(
                        line,
                        Modifier.align(Alignment.TopStart)
                            .wrapContentSize(Alignment.TopStart, unbounded = true)
                            .widthIn(max = widest)
                            .onSizeChanged { labelSize = it }
                            .offset {
                                // From behind the bubble's end, its bottom edge level with the bubble's, to beside it;
                                // or from behind its bottom, at its start, to below it.
                                val x = maxOf(0, bubbleSize.width - labelSize.width)
                                val y = maxOf(0, bubbleSize.height - labelSize.height)
                                if (beside) IntOffset(x + ((bubbleSize.width + gap - x) * slide).roundToInt(), y) else IntOffset(0, y + ((bubbleSize.height + gap - y) * slide).roundToInt())
                            }
                            .graphicsLayer { alpha = (slide * 3f).coerceAtMost(1f) },
                    ) { screen.unfold(message.id) }
                }
            }
            Box(Modifier.onSizeChanged { bubbleSize = it }) { bubble() }
        }
    }
}

/** A message's label (Q5: A): what he did, and in red what went wrong, in a small pill. */
@Composable
private fun Label(line: ChatSummary.Line, modifier: Modifier, onOpen: () -> Unit) {
    val container = MaterialTheme.colorScheme.secondaryContainer
    val red = Colours.errorOn(MaterialTheme.colorScheme, container)
    val shape = RoundedCornerShape(10.dp)
    Surface(color = container, shape = shape, modifier = modifier.clip(shape).clickable(onClick = onOpen)) {
        Text(
            buildAnnotatedString {
                append(line.did)
                if (line.wrong.isNotEmpty()) {
                    if (line.did.isNotEmpty()) append(" · ")
                    withStyle(SpanStyle(color = red)) { append(line.wrong) }
                }
            },
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

/** When a label slides out after its bubble's shown, how long it stays, and how long it takes to slide. */
private const val LABEL_IN_MS = 300L
private const val LABEL_STAYS_MS = 5_000L
private const val LABEL_SLIDE_MS = 250

/** What [message]'s searches were for, in small type, and the pages they found, each a link to open. */
@Composable
private fun Searched(message: ChatMessage) {
    if (message.searched.isEmpty() && message.sources.isEmpty()) return
    val context = LocalContext.current
    Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (message.searched.isNotEmpty()) {
            Text("Searched the web for " + message.searched.joinToString(", ") { "“$it”" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        message.sources.forEach { source ->
            Text(
                source.title.ifBlank { Uri.parse(source.url).host ?: source.url },
                style = MaterialTheme.typography.bodySmall.copy(textDecoration = TextDecoration.Underline),
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(source.url))) }
                },
            )
        }
    }
}

/**
 * What [message] remembered or forgot (AI-21), a line each in small type, each with its Undo while
 * it can be taken back (D-64): a fact gone, and the one it replaced back.
 */
@Composable
private fun Remembered(graph: AppGraph, message: ChatMessage, live: Boolean) {
    val memory by graph.memory.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var said by remember(message.id) { mutableStateOf<String?>(null) }
    val edits = message.memoryEdits
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    edits.forEachIndexed { i, edit ->
        Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                edit.line,
                style = MaterialTheme.typography.bodySmall,
                color = quiet,
                textDecoration = if (edit.undone) TextDecoration.LineThrough else null,
                modifier = Modifier.weight(1f),
            )
            when {
                edit.undone -> Text("Undone", style = MaterialTheme.typography.labelMedium, color = quiet, modifier = Modifier.padding(horizontal = 12.dp))
                // From the archive, nothing to do: only the window's are acted on.
                live && Memories.undo(memory, edit) != null -> TextButton(onClick = { scope.launch { said = graph.act(UndoMemory(message.id, i)) } }) { Text("Undo") }
            }
        }
    }
    said?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 4.dp)) }
}

/**
 * What [message]'s actions did (a step ticked or to do again, a task done, open again or
 * deleted, a setting set; a reminder set, moved or cancelled, a note added or deleted), a line each in small type, each with its Undo while it can be taken back;
 * and the lines with nothing to undo (a change not made, where a time went, a text read in full).
 */
@Composable
private fun Acts(graph: AppGraph, message: ChatMessage, live: Boolean) {
    if (message.acts.isEmpty()) return
    // Read as they change: whether each can still be taken back.
    val tasks by graph.tasks.state.collectAsStateWithLifecycle()
    val settings by graph.settings.state.collectAsStateWithLifecycle()
    val chat by graph.chat.state.collectAsStateWithLifecycle()
    val felix by graph.stores.felix.state.collectAsStateWithLifecycle()
    // A starred email's finish while it stands: its Done's Undo takes it back.
    val gmail by graph.gmailFinishes.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var said by remember(message.id) { mutableStateOf<String?>(null) }
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    message.acts.forEachIndexed { i, act ->
        Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                act.line,
                style = MaterialTheme.typography.bodySmall,
                color = quiet,
                textDecoration = if (act.undone) TextDecoration.LineThrough else null,
                modifier = Modifier.weight(1f),
            )
            when {
                act.undone -> Text("Undone", style = MaterialTheme.typography.labelMedium, color = quiet, modifier = Modifier.padding(horizontal = 12.dp))
                live && ChatActs.canUndo(act, tasks.tasks, settings, chat.messages, felix.notes, felix.reminders, messageId = message.id, now = graph.clock.now(), finishing = GmailWrites.standing(gmail.writes), readAt = { s -> tasks.status(s).lastSuccessAt }) -> TextButton(onClick = { scope.launch { said = graph.act(UndoAct(message.id, i)) } }) { Text("Undo") }
            }
        }
    }
    said?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 4.dp)) }
}

/** What was left out of [message], his answer, said in the chat under his words, not folded (6.10.1, your note of 20 Nov), red. */
@Composable
private fun Outside(message: ChatMessage) {
    val note = message.note ?: return
    Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
    }
}

/**
 * One thing Felix did, made as it came (D-60), with what you can do about it: undo it,
 * change a task it added, or make it again once undone. One from before everything was made as it came still waits to be added
 * or applied, changed first, or set aside.
 */
@Composable
private fun ProposalCard(graph: AppGraph, messageId: String, proposal: Proposal, tasks: Map<String, TaskItem>, now: Long, zone: ZoneId, onEdit: (String, String) -> Unit, live: Boolean) {
    val scope = rememberCoroutineScope()
    val applied = proposal.state == ProposalState.Applied
    val discarded = proposal.state == ProposalState.Discarded
    val container = if (discarded) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.secondaryContainer
    Card(
        modifier = Modifier.fillMaxWidth().padding(end = 24.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = container),
    ) {
        // Its labels and buttons in what reads on the card ([OnCard]).
        OnCard(container) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // A task shown (AI-14): its name, and Open, to its sheet.
                proposal.open?.let { id ->
                    val context = LocalContext.current
                    val shown = tasks[id]
                    // A focus session offered on it (D-185): on its step, while that's still to do.
                    val session = proposal.session
                    val step = session?.let { shown?.let(it::stepIn) }
                    Text(if (session != null) FelixWords.SESSION else "Task", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text(shown?.title ?: "A task no longer listed", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (shown != null && step != null) Text(FelixWords.sessionStep(shown.subSteps[step].title), style = MaterialTheme.typography.bodyMedium)
                    if (shown != null) {
                        var said by remember(proposal.id) { mutableStateOf<String?>(null) }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (session != null && live && Focus.canTime(shown, step)) {
                                val current by graph.stores.session.state.collectAsStateWithLifecycle()
                                val start = StartSession(id, step, current.timer?.takeIf { it.running }?.sessionId, Focus.timerStepKey(shown, step))
                                Button(onClick = { scope.launch { said = TimerAlarms.start(context, start) } }) { Text("Start") }
                            }
                            val open = {
                                context.startActivity(
                                    Intent(context, MainActivity::class.java)
                                        .putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_TASKS)
                                        .putExtra(MainActivity.EXTRA_TASK, id)
                                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                                )
                            }
                            if (session == null) Button(onClick = open) { Text("Open") } else TextButton(onClick = open) { Text("Open") }
                        }
                        (said ?: "Done".takeIf { session != null && !shown.isOpen })?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                    return@Column
                }
                // Added, the task as it is now (changed since with Change, or on its page); else as he gave it.
                val task = proposal.made?.takeIf { applied }?.let { tasks[it] }?.takeIf { it.source == Source.Own }?.let(OwnTaskRules::draftOf) ?: proposal.task
                if (task != null) {
                    Text(if (task.kind == Kind.Event) "New event of yours" else "New task of yours", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text(task.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(taskLine(task, now, zone), style = MaterialTheme.typography.bodyMedium)
                    if (task.steps.isNotEmpty()) {
                        task.steps.forEach { s -> Text("• " + stepLine(s.title, s.minutes, s.from, s.dueAt, s.anyOrder, now, zone), style = MaterialTheme.typography.bodySmall) }
                    }
                    if (task.notes.isNotBlank()) Text(task.notes, style = MaterialTheme.typography.bodySmall)
                } else {
                    Text("Changes", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    // In the words it was proposed in: made, the task's estimate is the new one.
                    val lines = proposal.lines.takeIf { it.size == proposal.changes.size } ?: proposal.changes.map { InstructionRules.describe(it, tasks, zone) }
                    lines.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
                }
                proposal.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    when {
                        // From the archive: what became of it, with nothing to do, as only the window's are acted on.
                        !live -> Text(
                            when {
                                applied -> if (proposal.task != null) "Added" else if (proposal.instant) "Done" else "Applied"
                                discarded -> "Set aside"
                                proposal.instant -> if (proposal.note == null) "Undone" else "Not made"
                                else -> "Not added"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.CenterVertically),
                        )
                        applied -> {
                            Text(
                                when {
                                    proposal.task != null -> "Added"
                                    proposal.instant -> "Done"
                                    else -> "Applied"
                                },
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.align(Alignment.CenterVertically),
                            )
                            if (proposal.made != null || proposal.before.isNotEmpty() || proposal.schoolBefore != null) TextButton(onClick = { scope.launch { graph.act(UndoProposal(messageId, proposal.id)) } }) { Text("Undo") }
                            // A task it added is yours to change, in the form, from here too.
                            if (proposal.task != null && proposal.made in tasks) TextButton(onClick = { onEdit(messageId, proposal.id) }) { Text("Change") }
                        }
                        discarded -> {
                            Text("Set aside", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterVertically))
                            TextButton(onClick = { scope.launch { graph.act(DiscardProposal(messageId, proposal.id, discarded = false)) } }) { Text("Bring back") }
                        }
                        // Made as it came, and since undone, or not made (its note says why): made again here.
                        proposal.instant -> {
                            if (proposal.note == null) Text("Undone", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterVertically))
                            TextButton(onClick = { scope.launch { graph.act(ApplyProposal(messageId, proposal.id)) } }) { Text(if (proposal.note == null) "Redo" else "Try again") }
                            if (proposal.task != null) TextButton(onClick = { onEdit(messageId, proposal.id) }) { Text("Change first") }
                        }
                        // From before everything was made as it came (D-60): still to add or apply.
                        else -> {
                            Button(onClick = { scope.launch { graph.act(ApplyProposal(messageId, proposal.id)) } }) { Text(if (task != null) "Add" else "Apply") }
                            if (task != null) OutlinedButton(onClick = { onEdit(messageId, proposal.id) }) { Text("Change first") }
                            TextButton(onClick = { scope.launch { graph.act(DiscardProposal(messageId, proposal.id)) } }) { Text("Set aside") }
                        }
                    }
                }
            }
        }
    }
}

/** The box you write in, with the message it replies to and what it's about over it, and Send. With the keyboard open the photo, file and voice buttons are hidden. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun InputBar(
    name: String,
    draft: String,
    onDraft: (String) -> Unit,
    about: About,
    onForget: () -> Unit,
    replyingTo: ChatMessage?,
    onNotReplying: () -> Unit,
    now: Long,
    zone: ZoneId,
    photos: Boolean = false,
    onPhoto: (() -> Unit)? = null,
    pictures: @Composable () -> Unit = {},
    files: Boolean = false,
    sendable: Boolean = true,
    onFile: (() -> Unit)? = null,
    attached: @Composable () -> Unit = {},
    onSend: () -> Unit,
) {
    // Your words by voice (UI-07): put in the box after what's there, not sent, so they're read first. DictationApp's
    // when it's installed (D-192), its words cleaned up as it cleans its own; Android's speech screen otherwise. Both
    // give the words as RecognizerIntent.EXTRA_RESULTS.
    val context = LocalContext.current
    val speech = remember {
        Intent("com.thomaswcode.dictationapp.action.DICTATE").setPackage("com.thomaswcode.dictationapp")
            .takeIf { it.resolveActivity(context.packageManager) != null }
            ?: Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-GB")
    }
    val keyboardOpen = WindowInsets.isImeVisible
    val canSpeak = remember { speech.resolveActivity(context.packageManager) != null }
    val listen = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.let { heard ->
            onDraft((if (draft.isBlank()) heard else "${draft.trimEnd()} $heard").take(ChatPrompts.MAX_TEXT))
        }
    }
    Surface(tonalElevation = 3.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            // The message this one replies to: whose, its first line, and ✕ to reply to none.
            replyingTo?.let { r ->
                Row(Modifier.fillMaxWidth().padding(bottom = 6.dp).height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(3.dp).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
                    Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                        Text(if (r.from == Speaker.Felix) "Replying to $name" else "Replying to you", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Text(r.said.trim().lineSequence().first(), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = onNotReplying) { Icon(painterResource(R.drawable.ic_close), contentDescription = "Not replying", modifier = Modifier.size(18.dp)) }
                }
            }
            if (about != About()) {
                InputChip(
                    selected = true,
                    onClick = onForget,
                    label = { Text(aboutLine(about, now, zone), maxLines = 1) },
                    trailingIcon = { Icon(painterResource(R.drawable.ic_close), contentDescription = "Not about it", modifier = Modifier.size(16.dp)) },
                )
            }
            // The photos waiting to go with it (6.8.0), and the files (D-191).
            if (photos) pictures()
            if (files) attached()
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    draft,
                    { onDraft(it.take(ChatPrompts.MAX_TEXT)) },
                    placeholder = { Text("Tell $name…") },
                    maxLines = 5,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.weight(1f),
                )
                if (!keyboardOpen) {
                    // A photo with it (6.8.0), four at most: none once there are.
                    IconButton(enabled = onPhoto != null, onClick = { onPhoto?.invoke() }) {
                        Icon(painterResource(R.drawable.ic_camera), contentDescription = "Add a photo")
                    }
                    // A file with it (D-191), eight at most.
                    IconButton(enabled = onFile != null, onClick = { onFile?.invoke() }) {
                        Icon(painterResource(R.drawable.ic_attach), contentDescription = "Add a file")
                    }
                    if (canSpeak) {
                        IconButton(onClick = { listen.launch(speech) }) {
                            Icon(painterResource(R.drawable.ic_mic), contentDescription = "Say it")
                        }
                    }
                }
                // A photo alone is a message, and a file: each counts as words. Not while a file's still being sent to Files.
                IconButton(enabled = sendable && (draft.isNotBlank() || photos || files), onClick = onSend) {
                    Icon(painterResource(R.drawable.ic_send), contentDescription = "Send")
                }
            }
        }
    }
}

