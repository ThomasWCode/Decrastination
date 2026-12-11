package com.thomaswcode.decrastination.block

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.core.content.ContextCompat
import com.thomaswcode.decrastination.AppGraph
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.sync.Sync
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The focus service: an accessibility service that hears every app come to the front. It offers the automatic Teams syncs
 * (with their banner), counts time in AnkiDroid (NF-03), and looks for Felix every half minute. Nothing is blocked: a focus
 * session's blocking is built here in the assistant plan's stage 2 (A-2).
 */
class FocusService : AccessibilityService() {

    private lateinit var graph: AppGraph
    private lateinit var banner: CountdownBanner
    /**
     * The work of one connection. A failure in one piece of it is logged, never allowed to bring
     * the service down. Cancelled when the connection ends; a new one starts its own.
     */
    private var scope = newScope()

    private fun newScope() = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, error -> Log.e(TAG, "Focus service work failed", error) },
    )

    /**
     * Connected and set up. Android can connect one instance twice (after a crash it can hold two
     * connections to it) and connect it again after a disconnection, so both are guarded.
     */
    private var active = false

    /** Events arrive on the main thread; deferred work runs there too. */
    private val handler = Handler(Looper.getMainLooper())

    /** When the phone was last unlocked (elapsed realtime), for the first-unlock Teams sync. */
    private var unlockedAt = Long.MIN_VALUE / 2

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_OFFER_TEAMS_SYNC -> offerTeamsSync(force = true)
                Intent.ACTION_USER_PRESENT -> {
                    unlockedAt = SystemClock.elapsedRealtime()
                    handler.post { tick() }
                }
                Intent.ACTION_SCREEN_OFF -> banner.cancel()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        hosted = true
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        // First: a new service has none till it's connected, and everything below reads it.
        graph = AppGraph.get(this)
        // A stretch in AnkiDroid begun before the service stopped is let go (NF-03).
        graph.anki.reset()
        if (active) {
            Log.i(TAG, "Focus service connected again")
            return
        }
        active = true
        if (!scope.isActive) scope = newScope()
        banner = CountdownBanner(this)
        ContextCompat.registerReceiver(
            this,
            screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(ACTION_OFFER_TEAMS_SYNC)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        // Connected (or restarted) while the phone is already unlocked and in use: the unlock it
        // missed counts, so the first-unlock Teams sync can still be offered.
        val power = getSystemService(PowerManager::class.java)
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (power?.isInteractive == true && keyguard?.isKeyguardLocked != true) unlockedAt = SystemClock.elapsedRealtime()
        _connected.value = true
        Log.i(TAG, "Focus service connected")
        frontPackage()?.let { onFront(it) }
        handler.post(ticker)
        // Teams' notice of assignments, as the widget saw it: offered now, not at the next half-minute's look (D-169).
        scope.launch {
            graph.sync.teamsWidget.map { it?.noticedAt }.distinctUntilChanged().drop(1).collect { offerTeamsSync() }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> frontPackage()?.let(::onFront)
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                val pkg = event.packageName?.toString() ?: return
                if (pkg == packageName) return
                // An app's late events can come after it has gone: what's in front is what counts.
                onFront(frontPackage() ?: pkg)
            }
            else -> Unit
        }
    }

    /** [pkg] owns the window in use: AnkiDroid come or gone, its decks' counts read (NF-03). */
    private fun onFront(pkg: String) {
        graph.anki.seen(pkg)
    }

    /** The package of the window the user is using (its active window), or null if there's none to read. */
    private fun frontPackage(): String? =
        (windows.firstOrNull { it.isActive }?.root ?: rootInActiveWindow)?.packageName?.toString()

    // --- Every half minute ---

    private val ticker = object : Runnable {
        override fun run() {
            tick()
            if (active) handler.postDelayed(this, TICK_MS)
        }
    }

    private fun tick() {
        // The connection is gone though this instance lives on: switched off while a stale
        // connection keeps it bound (no onUnbind comes), or, after a crash and restart, reset by
        // that stale connection while Android still counts it bound. Both seen on the phone.
        if (serviceInfo == null) {
            disconnect("its connection is gone")
            return
        }
        scope.launch {
            // Felix's look (LR-03): cheap with nothing to say, his rules being pure.
            graph.scope.launch { runCatching { graph.looks.check() }.onFailure { Log.w(TAG, "Felix's look failed", it) } }
            offerTeamsSync()
        }
    }

    /** The automatic Teams sync (Q21), when due, while the phone is unlocked and in use; with [force], now (a test hook). */
    private fun offerTeamsSync(force: Boolean = false) {
        if (banner.isShowing) return
        if (!inUse()) return
        val runtime = graph.runtime.value
        val offeredAt = graph.clock.now()
        val trigger = TeamsAutoSync.due(
            now = offeredAt,
            zone = graph.clock.zone(),
            settings = graph.settings.value,
            state = runtime.teamsAuto,
            teamsSyncedAt = teamsSyncedAt(),
            unlocked = SystemClock.elapsedRealtime() - unlockedAt < UNLOCK_WINDOW_MS,
            noticedAt = graph.sync.teamsWidget.value?.noticedAt,
        ) ?: if (force) TeamsAutoSync.Trigger.Delayed else return
        Log.i(TAG, "Offering an automatic Teams sync ($trigger)")
        banner.show(
            message = "Syncing Teams in %d s",
            seconds = BANNER_SECONDS,
            onDelay = { scope.launch { graph.runtime.update { it.copy(teamsAuto = TeamsAutoSync.delayed(it.teamsAuto, graph.clock.now(), offeredAt)) } } },
            onSkip = { scope.launch { graph.runtime.update { it.copy(teamsAuto = TeamsAutoSync.skipped(it.teamsAuto, graph.clock.now(), graph.clock.zone(), graph.settings.value)) } } },
            onUndo = { scope.launch { graph.resumeTeamsAutoSync() } },
            onStart = { tapped ->
                scope.launch {
                    // Ten seconds on, or its message tapped: is it still a moment to take the screen?
                    // A call begun, or the phone locked: offered again in five minutes, as Delay does.
                    // Quiet hours begun, automatic syncs switched off or Teams read meanwhile: not now,
                    // counted as offered (BUG-P2-010, D-169), unless a tap asked for it.
                    if (!inUse()) {
                        graph.runtime.update { it.copy(teamsAuto = TeamsAutoSync.delayed(it.teamsAuto, graph.clock.now(), offeredAt)) }
                        return@launch
                    }
                    if (!force && !tapped && !TeamsAutoSync.stillWanted(graph.clock.now(), graph.clock.zone(), graph.settings.value, offeredAt, teamsSyncedAt(), graph.sync.teamsWidget.value?.noticedAt)) {
                        recordOffer()
                        return@launch
                    }
                    if (tapped) Log.i(TAG, "The automatic Teams sync asked for by a tap on its banner")
                    // Counted as offered first, so the next look doesn't offer it again meanwhile.
                    val before = graph.runtime.value.teamsAuto
                    recordOffer()
                    val why = graph.sync.requestTeamsSync(automatic = true) ?: return@launch
                    // One already running is as good as one started.
                    if (why == Sync.TEAMS_BUSY) return@launch
                    Log.w(TAG, "Automatic Teams sync didn't start: $why")
                    // Not started (its sync service off, no answer): offered again shortly, not in three hours.
                    graph.runtime.update { it.copy(teamsAuto = TeamsAutoSync.retry(before, it.teamsAuto, graph.clock.now(), offeredAt)) }
                }
            },
        )
    }

    /**
     * When Teams was last read. The widget's own times where it's been read since the app started: a sync it's just
     * finished is known before the tasks' record of Teams has been read again.
     */
    private fun teamsSyncedAt(): Long? = listOfNotNull(graph.tasks.value.status(Source.Teams).dataAsOf, graph.sync.teamsWidget.value?.syncedAt).maxOrNull()

    /** The phone on, unlocked, and not in a call: a moment the Teams sync may take the screen. */
    private fun inUse(): Boolean {
        val power = getSystemService(PowerManager::class.java)
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (power?.isInteractive != true || keyguard?.isKeyguardLocked == true) return false
        return getSystemService(AudioManager::class.java)?.mode == AudioManager.MODE_NORMAL
    }

    private suspend fun recordOffer() {
        graph.runtime.update { it.copy(teamsAuto = TeamsAutoSync.offered(it.teamsAuto, graph.clock.now(), graph.clock.zone(), graph.settings.value)) }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        disconnect("unbound")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnect("destroyed")
        hosted = false
        super.onDestroy()
    }

    private fun disconnect(why: String) {
        if (!active) return
        active = false
        handler.removeCallbacksAndMessages(null)
        runCatching { unregisterReceiver(screenReceiver) }
        banner.cancel()
        _connected.value = false
        Log.i(TAG, "Focus service disconnected: $why")
        scope.cancel()
    }

    companion object {
        private const val TAG = AppGraph.TAG
        private const val TICK_MS = 30_000L
        private const val UNLOCK_WINDOW_MS = 90_000L
        private const val BANNER_SECONDS = 10
        const val ACTION_OFFER_TEAMS_SYNC = "com.thomaswcode.decrastination.action.OFFER_TEAMS_SYNC"

        private val _connected = MutableStateFlow(false)

        /** This process's instance has a working connection: events reach it. */
        val connected: StateFlow<Boolean> = _connected.asStateFlow()

        /** An instance lives in this process (Android created it and hasn't destroyed it). */
        @Volatile
        private var hosted = false

        /**
         * Whether the service is really running. Here, where it lives, its own connection says;
         * Android can count an instance bound that it no longer sends anything (after a crash).
         * From a process without it, Android's list of bound services is all there is.
         */
        fun isRunning(context: Context): Boolean = if (hosted) _connected.value else isBound(context)

        /**
         * Whether Android has this service bound. [AccessibilityManager.getEnabledAccessibilityServiceList]
         * lists the bound services, not the setting's enabled ones: a crashed service, still in the
         * setting, isn't in it (a crash on the phone showed exactly that).
         */
        fun isBound(context: Context): Boolean {
            val manager = context.getSystemService(AccessibilityManager::class.java) ?: return false
            return manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any {
                val info = it.resolveInfo.serviceInfo
                info.packageName == context.packageName && info.name == FocusService::class.java.name
            }
        }
    }
}
