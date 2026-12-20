# Blocking

What the blocker covers, what the accessibility service does, and the timer on a task or a step, a focus session.
Only a focus session blocks: the timer, while it runs, past its zero too, till it's stopped or what it's on is done (D-175). Nothing blocks by itself (D-171).

## The focus service

`block/FocusService.kt` is an accessibility service (`res/xml/focus_service_config.xml`). It hears every app come to the front (window-state and windows-changed events). Its work:
- **A session's blocking** (D-175, below).
- **AnkiDroid's counting** (NF-03, `block/AnkiWatch.kt`): its decks' counts read as it comes to the front and as it goes, so studying there is seen as work on its tasks ([sources.md](sources.md), [learning.md](learning.md)).
- **The automatic Teams syncs**, offered with their 10-second banner while the phone is unlocked and in use (`block/TeamsAutoSync.kt`, `block/CountdownBanner.kt`; [sources.md](sources.md)). A notice of assignments the Teams widget saw is offered at once (D-169).
- **The chat open in WhatsApp**, read as it changes, at most every second and a half and off the main thread (D-180, `messages/WhatsAppScreen.kt`; [messages.md](messages.md)).
- **Felix's look** every half minute, and at each unlock (LR-03, [felix.md](felix.md)). Once the phone sends commands, his look is the server's alone, its `looks` job each minute ([server.md](server.md) §Jobs).

Setup's *This phone* says whether it's running, with *Open* to Android's accessibility settings where it isn't.
Nothing guards it or the settings: every settings change applies at once (`settings/Preferences.kt`).

## What's blocked

`core/Blocklist.kt` holds the defaults; `Settings.blockedApps`, `blockedSites`, `checkedBrowsers` and `blockedBrowsers` hold the lists, edited in Settings → Blocking (the blocked apps first, then a search over launchable apps). The page is the phone's alone: the website doesn't show it. The defaults never hold calls, messages, study apps, maps and travel, banking, authenticators, AI assistants or health and support apps; the picker excludes Decrastination and lists browsers separately.
- **Apps**: video and social apps (YouTube, TikTok's two builds, Netflix, BBC iPlayer, Twitch, Webtoon, Snapchat, Bluesky, Discord, LinkedIn).
- **Sites**: the same services' sites. A site matches its subdomains, and an entry with a path matches its sub-paths (`Blocklist.blockedSite`).
- **Browsers read for the sites**: Chrome and Brave, whose address bar (`<browser>:id/url_bar`) can be read.
- **Browsers blocked outright**: Firefox (three builds) and Tor, whose address bars aren't read.

`Focus.target` and `Focus.siteTarget` say what an app in front, or an address, comes to on the lists.

## A session's blocking

D-175. While a timer runs (`Focus.blocking`: one running, past its zero too), the service covers what's on the lists with the block screen (`block/BlockedActivity.kt`):
- **In front**: a blocked app, a browser blocked outright, or a checked browser whose address bar shows a blocked site, read as it changes, at most every 400 ms. A hidden bar uses only a page seen during the current session. With no known page the service tries Back once per browser each session. Stopping clears remembered matches and pending checks. Idle browser events never read an address.
- **In the corner**. The service first tries to dismiss a blocked picture-in-picture window. If it cannot, it brings the app forward to cover it. A browser with an unknown page comes forward for inspection. Relaunches are at least two seconds apart.
- **Beside another app** (split screen, a pop-up window): covered too.
- **As a session starts**, what's on screen is judged at once (`FocusService.lookAtScreen`).

The block screen is started so it doesn't count as you leaving what's in front (`FLAG_ACTIVITY_NO_USER_ACTION`), one a burst of window changes (500 ms). It says "Not now", what's blocked "while your focus session runs", the session's task and "till 17:30", or past its zero "Over by 5 min: blocking till you end it". *Back to it* opens the task's sheet, *End the session* stops the timer (`StopSession`), and *Go to the home screen* leaves; Felix's button is there too. It closes itself once no session runs or what it covered is off the lists.

## The timer on a task or a step: a focus session

D-112, D-175; [plan_v4/answers.md](../plan_v4/answers.md) §The timer. **Start** runs a countdown in a silent notification (channel *Timer*) with **Stop**, counted down by Android's own chronometer, its tap opening the task's sheet.
- **Its minutes**: on a step, the step's own at the pace learned (`TaskItem.plannedStepMinutes` by `Calibration.stepMultiplierFor`, your total shared out as given); on a task, what's left of it at the pace learned (`TaskItem.left`: with steps, the smaller of that and its steps still to do less the minutes worked no ticked step has taken); at least one. The widget shows each task's minutes so.
- **Where it's started**: on a task's sheet, on each step still to do, or on the task where it has no steps; and on the widget, each task's ▶ (its first step still to do, else the task, `WidgetModel.startStep`), ■ while it runs on that task, with a pill "⏱ till 17:30", then "⏱ over".
- **Your word you're on it**: something done on its task (`Looks.noteActivity`), and Felix is told of it beside its task ("timer on it since 17:02, 8 min left", `FelixPrompts.timerOn`).
- **One at a time.** Start names the session it would replace, or expects an idle timer. Stop names the session shown. The owner checks that ID in the same write that starts or stops a timer. An old button leaves a newer session alone, even on the same task. The *Task deadlines* widget sends the action it displayed and refreshes after a tap.
- **On both task sheets**, an explicit total is shared across the steps. The displayed estimates keep that total. Learned pace can change the countdown on a step without an explicit override. A hidden task cannot start a timer. A running timer can still be stopped.

- **At its zero** an exact alarm says "Time's up" once (channel *Timer over*, popping up whatever the hour, so it's seen on silent too), and the running one is retitled "Over on: …", its counter running on as −mm:ss: its base stays at the zero throughout, so it carries on with a minus sign rather than starting again from nothing. "Time's up" stays only beside the timer it's about: a Start on another, a Stop or what it's on done takes it away (`TimerAlarms.keepsTimeUp`).
- **It ends** by **Stop** (its notification's, the sheet's, the widget's ■), kept with its stop till the next Start; or by what it's on done, running or stopped: its step ticked, renamed or gone, or its task closed, hidden or gone. It's cleared then (`Focus.settleTimer`, at a tick, a completion, each change of the tasks, and at a start). A step ticked while its timer runs has the timer stopped first, so the minutes it ran are the step's own (`Focus.tickBlock`). A step's own timer's minutes are kept on it as they're counted (`SubStep.timedMin`), over its length too, so its tick keeps them all and none goes to the next step ticked; an untick, or your task opened again, leaves them on it, and a step to do deleted in the form takes them out of the worked time with it; the task's other timed minutes, not yet taken by a step, it takes at its tick up to its length; one ticked while a timer runs on its whole task keeps what that timer's run so far, as it's counted on the task later; a task finished while its timer runs has the minutes it ran up to its close, on its completion's record too (`Focus.onCompleted`). An Undo doesn't restart it.
- **Its minutes are counted on its task** (`TaskItem.workedMin`) as it stops, is replaced or ends: what it ran, at most twice its own, so one left running overnight doesn't count the night. They come off what's left of the task, and count towards a week of weekly work (D-124).
- **It blocks while it runs** (above), past its zero too, overnight too, till it's stopped or what it's on is done; its notification says so. **It teaches nothing**: the pace is learned from "How was it?" alone ([learning.md](learning.md)). Its minutes, as they're counted, are kept as a session in the log for Stats (`ActivityLog.sessions`: its task, kind, class, start and minutes).
- **On the website** it's started and stopped from a task's sheet, by the same commands (`StartSession`, `StopSession`). Its alarm and notifications stay the phone's, made to match what it hears. A browser that asked for pushes is told "Time's up" too (*When a timer ends*), opening Work.
- **It's kept** in `session.json` (`SessionState.timer`, Focus's), not backed up. Its notifications and alarm are made to match it at each change and at a start (`block/TimerAlarms.kt`), so after a restart it's shown again, and a zero gone by meanwhile is told then, within half an hour of it. Later than that (the phone off over it, so its alarm went with a reboot) it's marked told without a word (`TimerAlarms.timely`). It runs on across midnight till it's stopped or what it's on is done; a reset leaves it.

## Never break the phone

- Blocking only runs during a focus session. It can use Back to reveal a hidden address, dismiss a picture-in-picture window or bring an app forward. The service still notices the foreground app for other duties, including Anki. It reads the open WhatsApp chat only when Messages reading is on. Stop a session from its notification, block screen, sheet or widget.
- The service must never crash as it connects: Android then drops it from the enabled list without a word.
- A failure in one piece of its work is logged, never allowed to bring it down. A receiver's failure is logged too, not a crash, as a crash would take the service's connection with it (`TimerReceiver`).
- Android can connect one instance twice, and can keep a stale connection after a crash: each connection is guarded, and a look that finds its connection gone ends it (`FocusService.tick`). Whether it really runs is its own connection's word in its process, else Android's list of bound services (`FocusService.isRunning`).
