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
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.content.ContextCompat
import com.thomaswcode.decrastination.AppGraph
import com.thomaswcode.decrastination.core.Blocklist
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.messages.PhoneWhatsApp
import com.thomaswcode.decrastination.messages.WhatsAppScreen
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
 * The focus service: an accessibility service that hears every app come to the front. While a focus session runs (the timer,
 * D-175) it covers a blocked app with [BlockedActivity] (docs/spec/blocking.md):
 *
 * - **Apps and browsers**: a blocked app, or a browser blocked outright (Firefox and Tor by default), the moment it owns the
 *   window in use (window-state and windows-changed events, whichever comes first).
 * - **Sites**: in Chrome and Brave, the address bar is read as it changes; a blocked site is covered. With the address
 *   hidden (a video full screen), the page it last showed.
 * - **Picture-in-picture and split screen**: a blocked app floating is brought back and covered; one beside another app has
 *   both left and is covered.
 *
 * It also offers the automatic Teams syncs (with their banner), counts time in AnkiDroid (NF-03), reads the chat open in WhatsApp
 * (D-180, [WhatsAppScreen]), and looks for Felix every half minute. Nothing is blocked outside a session (D-171).
 */
class FocusService : AccessibilityService() {

    private lateinit var graph: AppGraph
    private lateinit var banner: CountdownBanner

    /** The chat open in WhatsApp, read as it changes (D-180). Made as the service connects. */
    private var whatsApp: WhatsAppScreen? = null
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

    private var lastBlockAt = Long.MIN_VALUE / 2
    private var lastBlockedName: String? = null
    private var lastPipRelaunchAt = Long.MIN_VALUE / 2
    private var lastUrlCheckAt = 0L
    private var urlCheckPending: String? = null

    /**
     * The blocked site each checked browser last showed in front (null: a page that isn't), for when Android hides its
     * address (picture-in-picture, a video full screen). Only what this connection has seen: while no service watched, any
     * browser may have moved on, so a browser not in it isn't known.
     */
    private val lastSite = mutableMapOf<String, Focus.Target.Site?>()

    /** What each browser's picture-in-picture video shows: the page it showed in front as it went into the corner, kept while it's there. */
    private val pipSite = mutableMapOf<String, Focus.Target.Site?>()

    /** Browsers given Back this connection, to show an address they hid ([lookForAddress]). */
    private val lookedFor = mutableSetOf<String>()

    /** Browsers brought forward this connection, from beside another app, to be looked at ([bringForward]). */
    private val broughtForward = mutableSetOf<String>()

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
        whatsApp = WhatsAppScreen(this, scope) { graph.messages.heard(it) }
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
        // Nothing known of what browsers show: while no service watched, any may have moved on.
        lastSite.clear()
        pipSite.clear()
        lookedFor.clear()
        broughtForward.clear()
        _connected.value = true
        Log.i(TAG, "Focus service connected")
        closeBlockedPictureInPicture()
        coverBlockedSideWindows()
        frontPackage()?.let { onFront(it) }
        handler.post(ticker)
        // A session started (here, on the widget or the website): what's on screen judged at once, not at its next change.
        scope.launch {
            graph.stores.session.state.map { it.timer?.running == true }.distinctUntilChanged().collect { on -> if (on) lookAtScreen() }
        }
        // Teams' notice of assignments, as the widget saw it: offered now, not at the next half-minute's look (D-169).
        scope.launch {
            graph.sync.teamsWidget.map { it?.noticedAt }.distinctUntilChanged().drop(1).collect { offerTeamsSync() }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
                // The windows on screen changed: a blocked app may have come forward before its own window-state event
                // (they can be 0.6 s late), or be in the corner or beside another.
                closeBlockedPictureInPicture()
                coverBlockedSideWindows()
                frontPackage()?.let(::onFront)
            }
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                val pkg = event.packageName?.toString() ?: return
                if (pkg == packageName) return
                // An app's late events can come after it has gone: what's in front is what counts.
                val front = frontPackage()
                onFront(if (front != null && front != pkg) front else pkg)
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                val pkg = event.packageName?.toString() ?: return
                if (graph.focus.isCheckedBrowser(pkg)) checkAddressLater(pkg)
                if (pkg == PhoneWhatsApp.WHATSAPP && graph.messages.state.value.reading) whatsApp?.changed()
            }
            else -> Unit
        }
    }

    /** [pkg] owns the window in use: AnkiDroid come or gone, its decks' counts read (NF-03); in a session, covered if it's blocked. */
    private fun onFront(pkg: String) {
        graph.anki.seen(pkg)
        if (pkg == packageName) return
        val target = graph.focus.target(pkg)
        when {
            target != null -> act(target)
            graph.focus.isCheckedBrowser(pkg) -> checkAddress(pkg)
        }
    }

    /** [target] covered, while a session runs. */
    private fun act(target: Focus.Target) {
        if (graph.focus.blocking() != null) block(target)
    }

    /**
     * Covers [target] with the block screen. NO_USER_ACTION tells Android this isn't the user leaving it, so a playing video
     * gets no onUserLeaveHint and doesn't float off into picture-in-picture. Window changes come in bursts as it opens: one
     * block per burst.
     */
    private fun block(target: Focus.Target) {
        val now = SystemClock.uptimeMillis()
        if (target.name == lastBlockedName && now - lastBlockAt < BLOCK_GAP_MS) return
        lastBlockAt = now
        lastBlockedName = target.name
        Log.i(TAG, "Blocking ${target.name}: a focus session")
        startActivity(
            BlockedActivity.intent(this, target)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
        )
    }

    // --- Sites in the checked browsers ---

    /** Address bars change with every keystroke and scroll: read at most every [URL_CHECK_MS]. */
    private fun checkAddressLater(browser: String) {
        val wait = URL_CHECK_MS - (SystemClock.uptimeMillis() - lastUrlCheckAt)
        if (wait <= 0) return checkAddress(browser)
        if (urlCheckPending == null) handler.postDelayed({ urlCheckPending?.let(::checkAddress); urlCheckPending = null }, wait)
        urlCheckPending = browser
    }

    private fun checkAddress(browser: String) {
        lastUrlCheckAt = SystemClock.uptimeMillis()
        if (frontPackage() != browser) return
        // The window in use first: a browser can have others (picture-in-picture, a pop-up).
        val root = rootInActiveWindow?.takeIf { it.packageName == browser }
            ?: windows.firstOrNull { it.isActive && it.root?.packageName == browser }?.root
            ?: windows.mapNotNull { it.root }.firstOrNull { it.packageName == browser }
            ?: return
        val text = root.findAccessibilityNodeInfosByViewId(Blocklist.urlBarId(browser)).firstOrNull()?.text?.toString()
        // Its address hidden, and no page of it seen since the service connected: Back, once, to leave full screen so it shows.
        if (text == null && browser !in lastSite && lookForAddress(browser)) return
        // No address bar (a video full screen hides it): still the page it last showed.
        val site = if (text != null) graph.focus.siteTarget(browser, text) else remembered(browser)
        if (text != null) lastSite[browser] = site
        if (site != null) act(site)
    }

    /**
     * [browser] is in front with its address hidden (a video full screen) and no page of it seen since the service
     * connected, so what it shows isn't known. In a session: Back, once per browser per connection, to leave full screen, so
     * the address shows and is read. One that still hides it is left unknown, as not blocked: Back again and again would make
     * a browser whose address bar can't be read at all (a new version) unusable. Says whether it pressed Back.
     */
    private fun lookForAddress(browser: String): Boolean {
        if (browser in lookedFor || graph.focus.blocking() == null) return false
        // Refused (Android can): not counted, so the next look tries again.
        if (!performGlobalAction(GLOBAL_ACTION_BACK)) return false
        lookedFor += browser
        Log.i(TAG, "$browser hides its address, and no page of it has been seen since connecting: Back, to see it")
        return true
    }

    /** The site [browser] last showed, while it's still blocked as the settings now say. */
    private fun remembered(browser: String): Focus.Target.Site? = lastSite[browser]?.takeIf(::stillBlocked)

    // --- Windows other than the one in use ---

    /**
     * A blocked app in picture-in-picture is never the window in use, so the active-window check misses it. In a session,
     * One UI's floating window offering no dismiss, the app is brought back to full screen, as tapping its icon does, where
     * the next window change covers it.
     */
    private fun closeBlockedPictureInPicture() {
        val inCorner = mutableSetOf<String>()
        for (window in windows) {
            if (!window.isInPictureInPictureMode) continue
            val root = window.root ?: continue
            val pkg = root.packageName?.toString() ?: continue
            val app = graph.focus.target(pkg)
            val browser = app == null && graph.focus.isCheckedBrowser(pkg)
            if (app == null && !browser) continue
            if (browser) {
                // Its page as it went into the corner, noted whether or not a session runs: its other windows may show other pages since.
                inCorner += pkg
                if (pkg !in pipSite && pkg in lastSite) pipSite[pkg] = lastSite[pkg]
            }
            if (graph.focus.blocking() == null) continue
            // A browser's video: its address, where Android still shows it, says whether it's a blocked site; where it
            // doesn't, the page it showed as it went into the corner. Neither known (it went there unseen), it's brought back to look.
            val address = if (browser) root.findAccessibilityNodeInfosByViewId(Blocklist.urlBarId(pkg)).firstOrNull()?.text?.toString() else null
            val known = app != null || address != null || pkg in pipSite
            val target = app ?: if (address != null) graph.focus.siteTarget(pkg, address) else pipSite[pkg]?.takeIf(::stillBlocked)
            if (known && target == null) continue
            val now = SystemClock.uptimeMillis()
            if (now - lastPipRelaunchAt < PIP_RELAUNCH_GAP_MS) continue
            lastPipRelaunchAt = now
            Log.i(TAG, "Picture-in-picture: $pkg, bringing it back to ${if (target == null) "look at it" else "cover it"}")
            // Known to be blocked, it's closed outright where the window offers that; otherwise (and always to look at a page
            // not known) it's brought back to full screen, as tapping its icon does.
            val dismiss = AccessibilityNodeInfo.AccessibilityAction.ACTION_DISMISS
            if (target != null && dismiss in root.actionList && root.performAction(dismiss.id)) continue
            packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        // Out of the corner: its page is forgotten with it.
        pipSite.keys.retainAll(inCorner)
    }

    /** A blocked app, or a blocked site in a checked browser, beside another app (split screen, a pop-up window): in a session, both left and it's covered. */
    private fun coverBlockedSideWindows() {
        if (graph.focus.blocking() == null) return
        val appWindows = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && !it.isInPictureInPictureMode }
        if (appWindows.size < 2) return
        val target = appWindows.filter { !it.isActive }.firstNotNullOfOrNull { windowTarget(it) }
        if (target == null) {
            // A browser there hiding its address, with no page of it seen since the service connected: brought forward, where
            // its address is read (or Back shows it).
            appWindows.filter { !it.isActive }.firstNotNullOfOrNull { unknownBrowser(it) }?.let(::bringForward)
            return
        }
        Log.i(TAG, "${target.name} is on screen beside another app: leaving both")
        performGlobalAction(GLOBAL_ACTION_HOME)
        handler.postDelayed({ block(target) }, 300)
    }

    /** The checked browser in [window], if it hides its address and no page of it has been seen since the service connected. */
    private fun unknownBrowser(window: AccessibilityWindowInfo): String? {
        val root = window.root ?: return null
        val pkg = root.packageName?.toString() ?: return null
        if (!graph.focus.isCheckedBrowser(pkg) || pkg in lastSite) return null
        return pkg.takeIf { root.findAccessibilityNodeInfosByViewId(Blocklist.urlBarId(pkg)).firstOrNull()?.text?.toString() == null }
    }

    /**
     * Brings [browser] forward from beside another app, as tapping its icon does, so what it shows is judged in front. Once
     * per browser per connection: one that doesn't come forward is left unknown, as not blocked, rather than launched again
     * and again.
     */
    private fun bringForward(browser: String) {
        if (!broughtForward.add(browser)) return
        Log.i(TAG, "$browser is beside another app hiding its address, with no page of it seen since connecting: bringing it forward to look")
        packageManager.getLaunchIntentForPackage(browser)?.let { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** What's blocked in [window]: its app, or the blocked site its browser's address bar shows. */
    private fun windowTarget(window: AccessibilityWindowInfo): Focus.Target? {
        val root = window.root ?: return null
        val pkg = root.packageName?.toString() ?: return null
        graph.focus.target(pkg)?.let { return it }
        if (!graph.focus.isCheckedBrowser(pkg)) return null
        val address = root.findAccessibilityNodeInfosByViewId(Blocklist.urlBarId(pkg)).firstOrNull()?.text?.toString()
        // No address bar (a video full screen in its pane): the page it last showed in front.
        return if (address != null) graph.focus.siteTarget(pkg, address) else remembered(pkg)
    }

    /** Whether [target] is still something the blocker covers, as the settings now say. */
    private fun stillBlocked(target: Focus.Target): Boolean = when (target) {
        is Focus.Target.Site -> graph.focus.isCheckedBrowser(target.browser) && target.name in graph.settings.value.blockedSites
        else -> graph.focus.target(target.name) == target
    }

    /** Everything on screen judged afresh: what's in picture-in-picture, beside another app, and in front. For a session just started. */
    private fun lookAtScreen() {
        closeBlockedPictureInPicture()
        coverBlockedSideWindows()
        frontPackage()?.takeIf { it != packageName }?.let(::onFront)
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

        /** Window changes come in bursts as a blocked app opens: one block screen per burst. */
        private const val BLOCK_GAP_MS = 500L

        /** The address bar is read at most this often as it changes. */
        private const val URL_CHECK_MS = 400L

        /** A picture-in-picture window is brought back at most this often, so one that won't come isn't launched again and again. */
        private const val PIP_RELAUNCH_GAP_MS = 2_000L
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
