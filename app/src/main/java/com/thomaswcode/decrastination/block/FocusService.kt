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
import com.thomaswcode.decrastination.R
import com.thomaswcode.decrastination.core.Blocklist
import com.thomaswcode.decrastination.core.Source
import com.thomaswcode.decrastination.protect.GuardRules
import com.thomaswcode.decrastination.protect.Watchdog
import com.thomaswcode.decrastination.sync.Sync
import kotlin.math.abs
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
 * The blocker (docs/spec/blocking-and-protection.md).
 * An accessibility service: it hears every app come to the front, and covers a blocked one
 * with [BlockedActivity] when [Focus] says so:
 *
 * - **Apps and browsers**: a blocked app, or a browser blocked outright (Firefox and Tor by default), the moment it owns the window in use
 *   (window changes as well as window states, so within about 0.2 s), or anywhere on screen in a
 *   split or pop-up window.
 * - **Sites**: in the checked browsers (Chrome and Brave by default), the address bar is read as it changes.
 * - **Picture-in-picture**: the block screen starts with NO_USER_ACTION, so covering a playing
 *   video never sends it there, and a blocked app already floating is brought back and covered.
 * - **Free time**: while a blocked app is allowed on earned time, the time is spent, and it's
 *   blocked when that runs out.
 *
 * Besides: it offers the automatic Teams syncs (with their banner),
 * applies pending setting changes when due, runs the watchdog's check, and, once protection is
 * armed, the settings guard (layer 2), which backs out of this app's own pages in Settings.
 */
class FocusService : AccessibilityService() {

    private lateinit var graph: AppGraph
    private lateinit var labels: GuardRules.Labels
    private lateinit var banner: CountdownBanner
    /**
     * The work of one connection. A failure in one piece of it is logged, never allowed to bring
     * the blocker down. Cancelled when the connection ends; a new one starts its own.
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

    private var lastBlockAt = Long.MIN_VALUE / 2
    private var lastBlockedName: String? = null
    private var lastPipRelaunchAt = Long.MIN_VALUE / 2

    /** A blocked app allowed on earned time, and since when (elapsed realtime). */
    private var spending: Pair<Focus.Target, Long>? = null

    /** When the countdown shown says free time runs out (the wall clock), or 0 for none shown. */
    private var shownEndsAt = 0L

    /** Whether this spending period has had its last minute's warning: once a period, a new one begun inside its last minute too. */
    private var warned = false

    private var lastUrlCheckAt = 0L
    private var urlCheckPending: String? = null

    /**
     * The blocked site each checked browser last showed in front (null: a page that isn't), for
     * when Android hides its address (picture-in-picture, a video full screen). Only what this
     * connection has seen: while no service watched, any browser may have moved on, blocked page or
     * not, so a browser not in it isn't known.
     */
    private val lastSite = mutableMapOf<String, Focus.Target.Site?>()

    /**
     * What each browser's picture-in-picture video shows: the page the browser showed in front as
     * it went into the corner (if this connection saw it), kept while it's there, whatever the
     * browser's other windows show meanwhile.
     */
    private val pipSite = mutableMapOf<String, Focus.Target.Site?>()

    /** Browsers given Back this connection, to show an address they hid ([lookForAddress]). */
    private val lookedFor = mutableSetOf<String>()

    /** Browsers brought forward this connection, from beside another app, to be looked at ([bringForward]). */
    private val broughtForward = mutableSetOf<String>()

    /** Whether each checked browser's address bar can still be read ([AddressHealth]). */
    private val addresses = AddressHealth()

    /** The site [browser] last showed, while it's still blocked as the settings now say. */
    private fun remembered(browser: String): Focus.Target.Site? = lastSite[browser]?.takeIf(::stillBlocked)

    /** Notes what [browser] shows. */
    private fun rememberSite(browser: String, site: Focus.Target.Site?) {
        lastSite[browser] = site
    }

    // The settings guard's pacing, as tested on the phone.
    private var lastGuardAt = 0L
    private var lastBackAt = Long.MIN_VALUE / 2
    private var lookPending: String? = null
    private var emptyLooks = 0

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
                Intent.ACTION_SCREEN_OFF -> {
                    // Locked, nothing is being used: stop, so the time asleep isn't spent.
                    stopSpending()
                    banner.cancel()
                }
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
        labels = GuardRules.Labels(
            app = getString(R.string.app_name),
            service = getString(R.string.focus_service_label),
            serviceDescriptionStart = getString(R.string.focus_service_description).substringBefore("."),
        )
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
        // Nothing known of what browsers show: while no service watched, any may have moved on,
        // to a blocked page or from one. One hiding its address is looked at afresh.
        lastSite.clear()
        pipSite.clear()
        lookedFor.clear()
        broughtForward.clear()
        addresses.clear()
        _unreadableBrowsers.value = emptySet()
        // Nothing is being spent yet: a countdown left by an instance that died spending goes.
        FreeTimeNotice.cancel(this)
        // Connected (or restarted) while the phone is already unlocked and in use: the unlock it
        // missed counts, so the first-unlock Teams sync can still be offered.
        val power = getSystemService(PowerManager::class.java)
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (power?.isInteractive == true && keyguard?.isKeyguardLocked != true) unlockedAt = SystemClock.elapsedRealtime()
        _connected.value = true
        Log.i(TAG, "Focus service connected")
        closeBlockedPictureInPicture()
        coverBlockedSideWindows()
        frontPackage()?.let { onFront(it, firstLook = true) }
        handler.post(ticker)
        // Teams' notice of assignments, as the widget saw it: offered now, not at the next half-minute's look (D-169).
        scope.launch {
            graph.sync.teamsWidget.map { it?.noticedAt }.distinctUntilChanged().drop(1).collect { offerTeamsSync() }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
                // The windows on screen changed: a blocked app may have come forward before its own
                // window-state event (they can be 0.6 s late), or be visible beside another.
                closeBlockedPictureInPicture()
                coverBlockedSideWindows()
                frontPackage()?.let { onFront(it, firstLook = false) }
            }
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                val pkg = event.packageName?.toString() ?: return
                if (pkg == packageName) return
                // A blocked app's late events can come after it has gone: judge what's in front.
                val front = frontPackage()
                // A checked browser's own window changed while it's in front (brought there, a new page
                // of it): a visit, for whether its address can be read. Not another app's window over it
                // (a notification, the keyboard), nor its own event arriving late, once it's gone.
                if (front == pkg && graph.focus.isCheckedBrowser(pkg) && graph.focus.target(pkg) == null) {
                    addresses.visit(pkg)
                    noteAddresses()
                }
                onFront(if (front != null && front != pkg) front else pkg, firstLook = true)
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                val pkg = event.packageName?.toString() ?: return
                if (graph.focus.isCheckedBrowser(pkg)) checkAddressLater(pkg)
                if (GuardRules.watches(pkg)) guard(pkg, firstLook = false)
            }
            AccessibilityEvent.TYPE_VIEW_CLICKED -> onClick(event)
            else -> Unit
        }
    }

    /** [pkg] owns the window in use: block it, let it spend free time, or leave it. */
    private fun onFront(pkg: String, firstLook: Boolean) {
        // AnkiDroid come or gone: the decks' counts read (NF-03).
        graph.anki.seen(pkg)
        if (pkg == packageName) {
            // Time in this app isn't time on the blocked one, unless that's still on screen.
            stopSpendingUnlessAside()
            return
        }
        val target = graph.focus.target(pkg)
        when {
            target != null -> act(target)
            graph.focus.isCheckedBrowser(pkg) -> checkAddress(pkg)
            else -> stopSpendingUnlessAside()
        }
        if (GuardRules.watches(pkg)) guard(pkg, firstLook)
    }

    /** What [target] meets now. */
    private fun act(target: Focus.Target) {
        when (val verdict = graph.focus.verdict()) {
            is BlockPolicy.Verdict.Block -> {
                stopSpending()
                block(target, verdict.reason)
            }
            BlockPolicy.Verdict.Spend -> startSpending(target)
            is BlockPolicy.Verdict.Allow -> stopSpending()
        }
    }

    /**
     * Covers [target] with the block screen. NO_USER_ACTION tells Android this isn't the user
     * leaving it, so a playing video gets no onUserLeaveHint and doesn't float off into
     * picture-in-picture. Window changes come in bursts as it opens: one block per burst.
     */
    private fun block(target: Focus.Target, reason: BlockPolicy.Reason) {
        val now = SystemClock.uptimeMillis()
        if (target.name == lastBlockedName && now - lastBlockAt < BLOCK_GAP_MS) return
        lastBlockAt = now
        lastBlockedName = target.name
        Log.i(TAG, "Blocking ${target.name}: $reason")
        startActivity(
            BlockedActivity.intent(this, target, reason)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
        )
        scope.launch { graph.recordBlock(target, reason) }
    }

    // --- Free time ---

    private fun startSpending(target: Focus.Target) {
        if (spending?.first == target) return
        commitSpending()
        spending = target to SystemClock.elapsedRealtime()
        // Block again the moment it runs out.
        handler.removeCallbacks(creditCheck)
        // Free time, or between slots till the next one starts (BL-10).
        val left = graph.focus.spendableMs()
        handler.postDelayed(creditCheck, left.coerceIn(1_000L, SPEND_TICK_MS))
        shownEndsAt = 0L
        countdown(target, left)
    }

    /**
     * Counted down where it can be seen, and a heads-up a minute before the end (IMP-P2-011), for free
     * time running out in [left]. Shown again when that end moves by more than a moment (credit
     * earned meanwhile, work a sync found done), so it reaches zero, and warns, when the app is
     * really covered.
     */
    private fun countdown(target: Focus.Target, left: Long) {
        val endsAt = graph.clock.now() + left
        if (abs(endsAt - shownEndsAt) < COUNTDOWN_SLACK_MS) return
        shownEndsAt = endsAt
        FreeTimeNotice.show(this, labelOf(target), endsAt)
        handler.removeCallbacks(warnEnding)
        if (left > FreeTimeNotice.WARN_MS) {
            handler.postDelayed(warnEnding, left - FreeTimeNotice.WARN_MS)
        } else if (!warned) {
            // Begun inside its last minute (an app opened again with under a minute left, or a slot that close): warned
            // at once, with the time there really is (U-08).
            handler.post(warnEnding)
        }
    }

    private fun stopSpending() {
        val was = spending != null
        commitSpending()
        spending = null
        handler.removeCallbacks(creditCheck)
        handler.removeCallbacks(warnEnding)
        shownEndsAt = 0L
        warned = false
        if (was) FreeTimeNotice.cancel(this)
    }

    /** A minute of free time left, while it's still being spent: said once. More earned since, it's set again for the new end instead. */
    private val warnEnding: Runnable = Runnable {
        val (target, since) = spending ?: return@Runnable
        val left = graph.focus.spendableMs(spentMs = SystemClock.elapsedRealtime() - since)
        if (left > FreeTimeNotice.WARN_MS + COUNTDOWN_SLACK_MS) {
            shownEndsAt = 0L
            return@Runnable countdown(target, left)
        }
        warned = true
        FreeTimeNotice.warn(this, labelOf(target), left)
    }

    /** [target] in words: the app's name, or the site. */
    private fun labelOf(target: Focus.Target): String = when (target) {
        is Focus.Target.Site -> target.name
        else -> runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(target.name, 0)).toString() }.getOrDefault(target.name)
    }

    /**
     * Something not blocked is in use: free time stops, unless what's spending it is still on
     * screen in picture-in-picture or beside this app, where it keeps running.
     */
    private fun stopSpendingUnlessAside() {
        if (spending?.first?.let(::aside) != true) stopSpending()
    }

    /** Takes the time spent so far off the credit (at once, though it's saved a moment later). */
    private fun commitSpending() {
        val (target, since) = spending ?: return
        val now = SystemClock.elapsedRealtime()
        spending = target to now
        // The app's scope: this connection's may be ending.
        graph.focus.spendSoon(now - since, graph.scope)
    }

    /**
     * While free time is being spent: gone from the screen, it stops; out of time, or with work
     * now due, whatever's blocked on screen is covered; otherwise it looks again later. The time
     * left counts what's been spent since the last [commitSpending].
     */
    private val creditCheck: Runnable = Runnable {
        val (target, since) = spending ?: return@Runnable
        // Taken off the blocklist meanwhile (a removal that fell due): no longer charged.
        if (!stillBlocked(target)) return@Runnable stopSpending()
        if (frontPackage() != packageOf(target) && !aside(target)) return@Runnable stopSpending()
        val left = graph.focus.spendableMs(spentMs = SystemClock.elapsedRealtime() - since)
        val verdict = graph.focus.verdict()
        // Allowed outright now (quiet hours, a parent's unblock): free time isn't spent, nor is
        // anything covered when it would have run out.
        if (verdict is BlockPolicy.Verdict.Allow) return@Runnable stopSpending()
        if (left > 0 && verdict !is BlockPolicy.Verdict.Block) {
            // Saved as it goes: the service stopped (a crash, the process killed), at most one
            // check's worth is lost, not all of it since spending began.
            commitSpending()
            handler.postDelayed(creditCheck, left.coerceIn(1_000L, SPEND_TICK_MS))
            countdown(target, left)
        } else {
            // Spent first, so the policy now says blocked: each is covered where it is (in front,
            // in the corner, beside another app).
            stopSpending()
            lookAtScreen()
        }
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
        if (text != null) {
            addresses.read(browser)
            noteAddresses()
        }
        // Its address hidden, and no page of it seen since the service connected: Back, once, to
        // leave full screen so it shows.
        if (text == null && browser !in lastSite && lookForAddress(browser)) return
        // No address bar (a video full screen hides it): still the page it last showed.
        val site = if (text != null) graph.focus.siteTarget(browser, text) else remembered(browser)
        if (text != null) rememberSite(browser, site)
        if (site != null) act(site) else stopSpendingUnlessAside()
    }

    /**
     * [browser] is in front with its address hidden (a video full screen) and no page of it seen
     * since the service connected, so what it shows isn't known. While anything is blocked: Back,
     * once per browser per connection, to leave full screen, so the address shows and is read. One
     * that still hides it is left unknown, as not blocked: Back again and again would make a
     * browser whose address bar can't be read at all (a new version) unusable. Says whether it
     * pressed Back.
     */
    private fun lookForAddress(browser: String): Boolean {
        if (browser in lookedFor || graph.focus.verdict() is BlockPolicy.Verdict.Allow) return false
        // Refused (Android can): not counted, so the next look tries again.
        if (!performGlobalAction(GLOBAL_ACTION_BACK)) return false
        lookedFor += browser
        Log.i(TAG, "$browser hides its address, and no page of it has been seen since connecting: Back, to see it")
        return true
    }

    /** A browser's address bar found unreadable, or readable again: the watchdog says so now. */
    private fun noteAddresses() {
        val now = addresses.unreadable
        if (now == _unreadableBrowsers.value) return
        _unreadableBrowsers.value = now
        Log.w(TAG, "Browsers whose address bar can't be read: $now")
        val app = applicationContext
        graph.scope.launch { Watchdog.check(app, repair = true) }
    }

    // --- Windows other than the one in use ---

    /**
     * A blocked app in picture-in-picture is never the window in use, so the active-window check
     * misses it. One UI's floating window offers no dismiss, so the app is brought back to full
     * screen, as tapping its icon does, where the next window change covers it.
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
                // Its page as it went into the corner, noted whatever the policy: the browser's
                // other windows may show other pages since.
                inCorner += pkg
                if (pkg !in pipSite && pkg in lastSite) pipSite[pkg] = lastSite[pkg]
            }
            val verdict = graph.focus.verdict()
            if (verdict is BlockPolicy.Verdict.Allow) continue
            // A browser's video: its address, where Android still shows it, says whether it's a
            // blocked site; where it doesn't, the page it showed as it went into the corner.
            // Neither known (it went there unseen), it's brought back to look.
            val address = if (browser) root.findAccessibilityNodeInfosByViewId(Blocklist.urlBarId(pkg)).firstOrNull()?.text?.toString() else null
            val known = app != null || address != null || pkg in pipSite
            val target = app ?: if (address != null) graph.focus.siteTarget(pkg, address) else pipSite[pkg]?.takeIf(::stillBlocked)
            if (known && target == null) continue
            // Allowed on free time: a video playing in the corner spends it like one in front.
            if (verdict == BlockPolicy.Verdict.Spend && target != null) {
                startSpending(target)
                continue
            }
            val now = SystemClock.uptimeMillis()
            if (now - lastPipRelaunchAt < PIP_RELAUNCH_GAP_MS) continue
            lastPipRelaunchAt = now
            Log.i(TAG, "Picture-in-picture: $pkg, bringing it back to ${if (target == null) "look at it" else "cover it"}")
            // Known to be blocked, it can be closed outright where the window offers that; otherwise
            // (and always to look at a page not known) it's brought back to full screen, as tapping
            // its icon does.
            val dismiss = AccessibilityNodeInfo.AccessibilityAction.ACTION_DISMISS
            if (target != null && verdict is BlockPolicy.Verdict.Block && dismiss in root.actionList && root.performAction(dismiss.id)) continue
            packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        // Out of the corner: its page is forgotten with it.
        pipSite.keys.retainAll(inCorner)
    }

    /**
     * A blocked app, or a blocked site in a checked browser, beside another app (split screen, a
     * pop-up window). On free time it spends it, as it would in front; blocked, both are left and
     * it's covered.
     */
    private fun coverBlockedSideWindows() {
        val appWindows = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && !it.isInPictureInPictureMode }
        if (appWindows.size < 2) return
        val verdict = graph.focus.verdict()
        if (verdict is BlockPolicy.Verdict.Allow) return
        val target = appWindows.filter { !it.isActive }.firstNotNullOfOrNull { windowTarget(it) }
        if (target == null) {
            // A browser there hiding its address, with no page of it seen since the service
            // connected: brought forward, where its address is read (or Back shows it).
            appWindows.filter { !it.isActive }.firstNotNullOfOrNull { unknownBrowser(it) }?.let(::bringForward)
            return
        }
        if (verdict !is BlockPolicy.Verdict.Block) return startSpending(target)
        Log.i(TAG, "${target.name} is on screen beside another app: leaving both")
        performGlobalAction(GLOBAL_ACTION_HOME)
        handler.postDelayed({ block(target, verdict.reason) }, 300)
    }

    /** The checked browser in [window], if it hides its address and no page of it has been seen since the service connected. */
    private fun unknownBrowser(window: AccessibilityWindowInfo): String? {
        val root = window.root ?: return null
        val pkg = root.packageName?.toString() ?: return null
        if (!graph.focus.isCheckedBrowser(pkg) || pkg in lastSite) return null
        return pkg.takeIf { root.findAccessibilityNodeInfosByViewId(Blocklist.urlBarId(pkg)).firstOrNull()?.text?.toString() == null }
    }

    /**
     * Brings [browser] forward from beside another app, as tapping its icon does, so what it shows
     * is judged in front. Once per browser per connection: one that doesn't come forward is left
     * unknown, as not blocked, rather than launched again and again.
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

    /** Whether [target] is playing in a picture-in-picture window. */
    private fun inPictureInPicture(target: Focus.Target): Boolean {
        val pkg = packageOf(target)
        return windows.any { it.isInPictureInPictureMode && it.root?.packageName?.toString() == pkg }
    }

    /** Whether [target] is on screen outside the window in use: in picture-in-picture, or beside another app. */
    private fun aside(target: Focus.Target): Boolean = inPictureInPicture(target) || windows.any {
        it.type == AccessibilityWindowInfo.TYPE_APPLICATION && !it.isActive && !it.isInPictureInPictureMode && windowTarget(it) == target
    }

    /** Whether [target] is still something the blocker covers, as the settings now say. */
    private fun stillBlocked(target: Focus.Target): Boolean = when (target) {
        is Focus.Target.Site -> graph.focus.isCheckedBrowser(target.browser) && target.name in graph.settings.value.blockedSites
        else -> graph.focus.target(target.name) == target
    }

    private fun packageOf(target: Focus.Target): String = when (target) {
        is Focus.Target.Site -> target.browser
        else -> target.name
    }

    /**
     * Everything on screen judged afresh: what's in picture-in-picture, beside another app, and in
     * front. For when the policy changes with no window change to say so.
     */
    private fun lookAtScreen() {
        closeBlockedPictureInPicture()
        coverBlockedSideWindows()
        frontPackage()?.takeIf { it != packageName }?.let { front ->
            when {
                graph.focus.target(front) != null -> onFront(front, firstLook = false)
                graph.focus.isCheckedBrowser(front) -> checkAddress(front)
            }
        }
    }

    /** The package of the window the user is using (its active window), or null if there's none to read. */
    private fun frontPackage(): String? =
        (windows.firstOrNull { it.isActive }?.root ?: rootInActiveWindow)?.packageName?.toString()

    // --- The settings guard (layer 2), armed only ---

    /**
     * Looks at [pkg]'s window and presses Back if it's one of this app's pages. At most once per
     * [GUARD_INTERVAL_MS] and never within [BACK_COOLDOWN_MS] of pressing Back; a change that
     * arrives meanwhile is looked at once the wait is over, since the last of a burst often fills
     * the page in. A window showing nothing yet is looked at again shortly (as tested on the phone).
     */
    private fun guard(pkg: String, firstLook: Boolean) {
        if (!graph.settings.value.armed) return
        if (firstLook) emptyLooks = 0
        val now = SystemClock.uptimeMillis()
        val wait = maxOf(if (firstLook) 0L else GUARD_INTERVAL_MS - (now - lastGuardAt), BACK_COOLDOWN_MS - (now - lastBackAt))
        if (wait > 0) return lookLater(pkg, wait)
        lastGuardAt = now
        val texts = screenTexts(pkg)
        if (texts.isEmpty()) {
            if (emptyLooks++ < MAX_EMPTY_LOOKS) lookLater(pkg, GUARD_INTERVAL_MS)
            return
        }
        emptyLooks = 0
        val verdict = GuardRules.decide(pkg, texts, labels)
        if (verdict is GuardRules.Verdict.Back) {
            // Back goes to the window in use: beside another app, wait until Settings is the one.
            val front = frontPackage()
            if (front != null && front != pkg) return
            lastBackAt = now
            Log.i(TAG, "Guard: Back, from ${verdict.reason}")
            // Android can refuse Back (a window mid-transition): Home leaves the page all the same.
            if (!performGlobalAction(GLOBAL_ACTION_BACK)) {
                Log.i(TAG, "Guard: Back refused, Home instead")
                performGlobalAction(GLOBAL_ACTION_HOME)
            }
        }
    }

    private fun lookLater(pkg: String, delayMs: Long) {
        if (lookPending == null) handler.postDelayed(deferredLook, delayMs)
        lookPending = pkg
    }

    private val deferredLook = Runnable {
        val pkg = lookPending ?: return@Runnable
        lookPending = null
        guard(pkg, firstLook = false)
    }

    /**
     * A tap on this service's name in Settings while a shortcut page is showing: putting it on an
     * accessibility shortcut would let a key press switch it off (as tested on the phone), so it's
     * undone at once; the watchdog takes it off any shortcut too.
     */
    private fun onClick(event: AccessibilityEvent) {
        if (!graph.settings.value.armed || event.packageName?.toString() != GuardRules.SETTINGS) return
        if (event.text.none { labels.service in it.toString() }) return
        if (screenTexts(GuardRules.SETTINGS).none { "shortcut" in it.lowercase() }) return
        Log.i(TAG, "Guard: the focus service was tapped on a shortcut page")
        performGlobalAction(GLOBAL_ACTION_BACK)
        scope.launch { Watchdog.check(this@FocusService, repair = true) }
    }

    /** The texts and descriptions in [pkg]'s window, breadth first, at most [MAX_NODES] nodes. */
    private fun screenTexts(pkg: String): List<String> {
        val root = windows.mapNotNull { it.root }.firstOrNull { it.packageName == pkg }
            ?: rootInActiveWindow?.takeIf { it.packageName == pkg }
            ?: return emptyList()
        val texts = mutableListOf<String>()
        val queue = ArrayDeque<AccessibilityNodeInfo>().apply { add(root) }
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_NODES) {
            val node = queue.removeFirst()
            visited++
            node.text?.toString()?.takeIf { it.isNotBlank() }?.let(texts::add)
            node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let(texts::add)
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
        }
        return texts
    }

    // --- Every half minute ---

    private var lastWatchdogAt = 0L

    private val ticker = object : Runnable {
        override fun run() {
            tick()
            if (active) handler.postDelayed(this, TICK_MS)
        }
    }

    private fun tick() {
        // The connection is gone though this instance lives on: switched off while a stale
        // connection keeps it bound (no onUnbind comes), or, after a crash and restart, reset by
        // that stale connection while Android still counts it bound. Both seen on the phone; in
        // the second Android delivers it nothing, so the watchdog has to restart it.
        if (serviceInfo == null) {
            disconnect("its connection is gone")
            return
        }
        // An app already on screen when blocking or free time begins (16:45, new work due) sends no
        // event of its own, nor does a blocked site already open in a checked browser, nor one in
        // picture-in-picture or beside another app: look at the screen now. (While free time is
        // being spent, its own check does this.)
        if (spending == null) lookAtScreen()
        scope.launch {
            graph.protection.applyDueChanges()
            // A day with nothing to do starts with free time (BL-07), given once.
            runCatching { graph.focus.grantAllowanceIfDue() }.onFailure { Log.w(TAG, "Giving the day's free time failed", it) }
            // A slot whose end went by while its alarm couldn't ring (PL-13).
            runCatching { graph.slots.sweep() }.onFailure { Log.w(TAG, "Looking at missed slots failed", it) }
            // Felix's look (LR-03): cheap with nothing to say, his rules being pure.
            graph.scope.launch { runCatching { graph.looks.check() }.onFailure { Log.w(TAG, "Felix's look failed", it) } }
            val now = SystemClock.elapsedRealtime()
            if (now - lastWatchdogAt >= WATCHDOG_MS) {
                lastWatchdogAt = now
                Watchdog.check(this@FocusService, repair = true)
            }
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
        commitSpending()
        if (spending != null) FreeTimeNotice.cancel(this)
        spending = null
        handler.removeCallbacksAndMessages(null)
        runCatching { unregisterReceiver(screenReceiver) }
        banner.cancel()
        _connected.value = false
        Log.i(TAG, "Focus service disconnected: $why")
        // Off is a protection problem: the watchdog says so at once rather than at its next run,
        // and, once armed, switches the service back on.
        val app = applicationContext
        graph.scope.launch { Watchdog.check(app, repair = true) }
        scope.cancel()
    }

    companion object {
        private const val TAG = AppGraph.TAG
        private const val BLOCK_GAP_MS = 500L
        private const val PIP_RELAUNCH_GAP_MS = 2_000L
        private const val URL_CHECK_MS = 400L
        private const val SPEND_TICK_MS = 30_000L

        /** How far the end of free time can move before its countdown is shown again: clocks' drift, not credit. */
        private const val COUNTDOWN_SLACK_MS = 2_000L
        private const val GUARD_INTERVAL_MS = 250L
        private const val BACK_COOLDOWN_MS = 1_000L
        private const val MAX_EMPTY_LOOKS = 4
        private const val MAX_NODES = 400
        private const val TICK_MS = 30_000L
        private const val WATCHDOG_MS = 5 * 60_000L
        private const val UNLOCK_WINDOW_MS = 90_000L
        private const val BANNER_SECONDS = 10
        const val ACTION_OFFER_TEAMS_SYNC = "com.thomaswcode.decrastination.action.OFFER_TEAMS_SYNC"

        private val _connected = MutableStateFlow(false)

        private val _unreadableBrowsers = MutableStateFlow<Set<String>>(emptySet())

        /** Checked browsers whose address bar this connection can't read ([AddressHealth]): their blocked sites go uncovered. */
        val unreadableBrowsers: StateFlow<Set<String>> = _unreadableBrowsers.asStateFlow()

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
