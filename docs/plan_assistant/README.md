# The app as an assistant: a plan

A plan written on 10 Dec 2026 against `main` at 839d87a2 (6.16.0), from your message of that day and the thirteen questions answered then (Q174 to Q186, [below](#the-questions)). Stages 0 to 5b are built (7.0.0 to 7.6.0, 11 to 13 Dec 2026): what they built is D-170 to D-191, with the questions building them asked (Q187 to Q219); stage 6, the handover, was done on 20 Dec 2026 ([below](#what-stage-6-did)). It reverses more decisions than any plan before it, D-90's "a rewrite of the app isn't wanted" among them, so each reversal is named.

How the app works today is in `docs/spec/`; what it decided, in [decisions.md](../decisions.md). The plan numbers its own decisions A-1 to A-15, as the website's plan numbered its W's: each becomes a D-number in the release that builds it.

## Why

Your word: "I currently do not use Decrastination for more than glancing at the Work tab. The method of planning things into my day does not work because too many things come up to ensure I cannot stick to it, and then the nagging becomes such that I just ignore the notifications."

The nagging is the plan's own. Felix speaks only around scheduled work, with no daily ceiling (D-58), and his notification is outside the four-a-day count (D-73). Around one slot he may write up to three times at its start (`FelixRules.MAX_PER_SLOT`), once at its end if it was missed, now and then when it was kept, and once when the day is done. Every one of those takes it that the plan held. On a day that went another way each is wrong, and no wording mends that: the slots are what has to go.

What you asked for instead is an assistant on the lines of OpenAI's dots (announced 29 Sep 2026, https://openai.com/index/introducing-dots/): one that knows your deadlines, mail, messages and calendar, tells you what matters, helps you start, and doesn't manage your minutes. A dot has a cloud computer of its own and can't be copied here. Its rules can: what it does unasked is read-only, what acts waits for your yes, and it learns from what you tell it.

## What it sets out to do

**Goals**: deadlines known and told, never planned to the minute; one list of what's waiting on you, from every place it can wait; Felix able to read what a person helping you would read (all of Gmail, the calendar, WhatsApp, the school's mail); help with starting a piece of work, not only a reminder that it's due; nothing sent in your name, ever; no data lost on the way.

**Not in scope**: sending a message or an email; a linked WhatsApp device (below); any other chat app; a way to the school's mail that doesn't go through the PC; work planned to times in any form, a lighter one included; a new look.

## The decisions

| A | What | Reverses or amends |
|---|---|---|
| A-1 | **No timed plan.** No slots, no day's allocation, no calendar events for work, no breaks laid, nothing learned from slots kept | D-21, D-22, D-25 to D-36, D-39 to D-41, D-108 to D-110, D-113 to D-118, D-122, D-124's placing, with a rule's days and session lengths (Q181); D-71 (Q183); D-42 amended (the calendar you made holds A-4's events, and nothing is pinned or taken by a move there) |
| A-2 | **Blocking only in a focus session**, one you start or one Felix offers and you accept (Q174). Nothing blocks by itself | D-55 ("gone and stay gone"), D-90's line on them, D-1's second half, D-45 to D-53, D-54's first half (nothing earns now); D-112 amended (the timer is on a task or a step, and a session is one) |
| A-3 | **Each dated task has a start-by day**, from its effort and the days left, shown in Work and told by Felix. Advice, never a plan | replaces `Plan.wontFit` |
| A-4 | **Deadlines as all-day events in your calendar** (Q185): three for each dated task, two days before it's due, the day before and on the day, each titled by how near it is; none on a start-by day, and none once the due day has passed | D-39 (the only events were slots) |
| A-5 | **All of Gmail is read**, not the starred conversations alone; a starred one is still a task | D-10 |
| A-6 | **WhatsApp is read three ways, none of them a linked device**: its notifications, its nightly backup, and its screen while it's in front (Q175, Q176) | new |
| A-7 | **"Needs you"**: one item for each mail conversation or chat that's waiting on you, closed by itself when your answer is seen, and never a second copy of a task | new |
| A-8 | **Felix can look things up**: read-only tools over mail, messages, the calendar and tasks. What acts is a proposal you accept: a draft, an event, a task. A draft is never sent | amends D-93 (what he sees) |
| A-9 | **Heavy work runs on the PC while it's on, and on the server otherwise**, never waiting for the PC; the school's mail alone needs the PC (Q177) | amends D-142 |
| A-10 | **The mail brief is folded in** (Q178): it stops writing to you (its email, its starred notes, its drafts) and becomes the PC's worker, which reads the school's mail and runs the jobs it's given | new |
| A-11 | **No ceiling on what Felix says unasked** (Q179), but a gate on the calls: plain rules decide what's put to him at all, and every message is counted | keeps D-58's "no daily ceiling", drops "only around scheduled work" |
| A-12 | **Help starting**: on any task, its first ten minutes, what it needs gathered (the email, the assignment's text), and a focus session offered | extends AI-15 from a slot's piece to a task |
| A-13 | **Your pace is learned from what you say, and nothing else** (Q180): "going to need longer for that" of one task lengthens the app's estimates for others of its kind and class | D-69 amended (your reckoning of a task now teaches); D-4 and D-35 kept: only the app's own estimates are stretched |
| A-14 | **Felix acts on your PC** (Q212, Q213): a job the PC's worker runs as you under Claude Code, Bash with it. Reading, and writing in the folders you list, go ahead; every other Bash command, and any write, move or delete elsewhere, is asked of you on the phone first, and one unanswered is no. Started only by your words or your tap | amends A-8 (what acts is no longer a proposal alone) and D-177 (the PC's jobs) |
| A-15 | **Files through the box** (Q212, Q214): from the PC, an email or you, kept a week for you to download or to go to the PC, never in the database | new |

Three decisions among those stay as they are:

- **D-43**, the app never deletes an event of yours that it can tell from its own. Stage 1's removal of the slots' events and A-4's own events both go by it, with the fingerprints in `calendar.json`.
- **D-44**, calendar events judged busy one by one (`EventJudge`). A busy event no longer takes time from a plan; it's still when Felix keeps quiet (D-58) and when a session isn't offered. (Reversed since by D-193, 7.7.0: events aren't judged, and nothing waits for one.)
- **D-56**, the blocker checked by hand on the phone: a focus session's blocking is.

## What goes

| Part | Where it is | Stage |
|---|---|---|
| The planner and slotter | `core/` `Planner.kt` (1,510 lines), `Slotter.kt` (502), `Plan.kt`, `SlotState.kt`, `Sittings.kt`, `Rebalance.kt` and their tests | 1 |
| The Day tab, and the website's Day page | `DayScreen`, `DayGrid`, `DayDrag`, `MoveSheet`; `web/` `Day.tsx` | 1 |
| Work written to the calendar | `engine/calendar/CalendarWriter.kt`, `app/calendar/SlotCalendar.kt` | 1, what stage 2's events can use of them kept |
| Felix's messages about slots | `FelixRules.due`'s slot reasons: start, end, kept, day done | 1 |
| Blocking by itself, earned free time, and the protection that guards them | `BlockPolicy`, `Focus`'s credit, `Protection`, `Watchdog` | 1; a session's blocking is built in 2 |
| Pace and yields learned from slots | `learning.json`'s yields, `log.json`'s slots and days | 1 |
| The week's review as it is: what it learns from slots, and its changes to the settings | `learn/Learning.kt`'s review, `enrich/ClaudeReviewer.kt` | 1; the week's note is built in 2 |
| The mail brief's email, starred notes and drafts | the PC's skill, outside this repository | 6, when the app is first used (off since 20 Dec) |

All of it in this repository is deleted in stage 1, not switched off there and deleted later: the app isn't used between the stages (Q186), so nothing is kept working only to be taken out at the end, and no later stage is built round code that's going.

`FocusService` isn't deleted: besides blocking it runs the Teams sync's banner (`TeamsAutoSync`) and AnkiDroid's counting (`AnkiWatch`), and it's what a focus session and the WhatsApp screen reader need.

`protect/Watchdog.kt` goes, and Android holds two of its classes by name: `WatchdogWorker`, periodic work under a name of its own that every start of the app asks for again, and the device admin's `AdminReceiver`; `BootReceiver` calls the watchdog too. So stage 1:

- cancels that work by its name, or WorkManager goes on trying every 15 minutes to make a class that's gone;
- has the device admin given up before its build is installed, by disarming, which gives it up: a build without the receiver can't;
- applies or drops each settings change still waiting, the worker being what applied them when due;
- is checked with `private/tools/held_by_name.py` before it's built.

No store exists for slots alone. What's theirs sits inside `session.json`, `calendar.json`, `log.json` and `model.json`, so stage 1 raises those stores' versions with a migration each, tested from every earlier shape ([data-and-migrations.md](../plan_v4/data-and-migrations.md)). `calendar.json`'s fingerprints aren't the slots' and are kept: the removal of the slots' events tells the copies a sync brought back by them (D-43), and A-4's events need them after. A migration runs when its store is first read, before that removal has run in the same build, so `calendar.json`'s keeps what the removal needs, the events still to remove with the fingerprints, and the removal lets the first go when it's done.

## What stays

The Work tab, which becomes the app's list of everything; every source; the readings with their steps, next step and summary; the chat, Felix's memory, notes and reminders; photos of work; the timer (D-112); the check-in; the website's Work page; the server, its commands and its copies.

## What's new

### Deadlines (A-3, A-4)

Work shows each dated task with its due day and its start-by day: the due day less the days its effort needs at your pace, a rule in `:core` with no day capacity in it. A task past its start-by day and untouched is the one a morning's message names.

The calendar's events are all-day, written by the phone as slot events were, each tagged as the app's own (`CUSTOM_APP_PACKAGE` and a URI) so that a copy Google's sync brings back isn't taken for yours. Each dated task has three (Q185):

- two days before it's due, "DUE 2 DAYS: " and its title; the day before, "DUE TOMORROW: "; on the day, "DUE TODAY: ". A deadline that isn't the day's end has its time in the title ("DUE TODAY 08:30: "), a default of the plan's.
- Each is on a day of its own, so its title never changes: all three are written when the task is first seen, and one seen late has only the days still to come.
- A task finished has all of its events removed, those on days gone by too (a default of the plan's). One deleted likewise; one re-dated has them moved.
- Once the due day has passed with the task not done, nothing more is written: Work shows it overdue, as now, and the calendar is quiet until it's given a new date ahead, which brings three more.
- No event marks a start-by day. Work that takes days is therefore in the calendar only two days before it's due, and its start-by day is Work's and Felix's to say.
- A week's task of weekly work has them like any other (a default of the plan's).

### Focus sessions (A-2)

A session is the timer with blocking on while it runs: started from a task or a step, or from Felix's offer. It ends at its time, when you end it, or when the task is done. There's no credit, nothing earned and nothing guarded: ending a session is always allowed, so device admin, the watchdog and the settings' waits lose their reason and go in stage 1, with the blocking they guarded. Between that stage and the one that builds this, nothing is blocked at all.

### Your pace (A-13)

Today the pace is a multiplier for each kind and class of work, learned from the minutes of slots kept, and for untimed work from your answer to "How was it?" alone ([learning.md](../spec/learning.md)). With no slots the first is gone, and nothing takes its place: a session's minutes teach nothing. What you say is what's left (Q180):

- the answer to "How was it?": *harder* 10 % up, *easier* 10 % down, as an untimed completion's is now. Today's 5 % is for work a kept slot timed, and none is timed that way again;
- what you tell Felix of a task, "going to need longer for that": with a figure of yours ("twice as long"), the pace of its kind and class moves by it, within today's bounds of 0.5 and 3.0; with none, as a *harder* does (a default of the plan's).

Others of the same kind and class are what "similar" means, as the pace is keyed today. It still stretches only the app's own estimates (D-4, D-35): minutes you give the task itself are kept as given. It learns slowly, a few answers a month where a slot gave one for each piece, so an estimate is mostly its reading's. The chat's schema is near the size the API will compile, so this is said through a field it has or a call of its own, settled in stage 5 with a live compile.

### Weekly work, the widget and the week (Q181 to Q183)

- **Weekly work** (D-124) is a task that returns: each Monday one task of your own with the week's total, due on its Sunday, with a start-by day like any other, its minutes counted by the timer or a session. A rule's days and session lengths go, as nothing places them; what falls short is dropped, as now. D-124 is amended that far and no further: its Sunday is shown as its due day, in Work and by the calendar's three events, but stays a plan and never a deadline. So the task is never overdue (the week closes and what's left is dropped), and it stays out of the record of deadlines met, Stats' on time or late with it.
- **The widget** is a list of deadlines: the next tasks by due day, the overdue in red, each with ▶ to start the timer on it (a session from stage 2), and ↻. No headline, no ✓ and no "Then:" line, which were a slot's. Its warning strip stays. The timer counts a piece's minutes today (D-112), and with the planner deleted there's no piece: so its move to a task or a step (A-2's amendment of D-112) is stage 1's, a step's own minutes or a task's left, and only a session's blocking waits for stage 2.
- **The week** is a note of Felix's on Sunday evening, five lines at most: what was finished against its due day, and what's due next week with its start-by days. It changes no setting and learns nothing, which reverses D-71: what the review could change was the margin, undated minutes, the free-time ratio and the school day's hours, each the planner's or the blocker's and gone with them. D-123 stays in what's left of it: a note asked for midweek is of the week so far, and Sunday's still comes. Stats shows completions, on time or late, sessions' minutes by subject, Felix's messages by reason (A-11), and the pace with what you said that made it.

### Mail (A-5, A-7, A-8, A-10)

The server already holds what it needs to read all of Gmail: IMAP with an app password (D-10), held there encrypted (D-133, D-143), today asked only for starred conversations (`StarredConversations.list` in `GmailSource.kt`). The read widens to the inbox and the sent mail of the last weeks, headers first and a body only when a conversation may be waiting on you; Felix's tools search the rest on demand.

The school's mail has no API the app can use. The PC reads it through the browser it's signed in to, as the mail brief does today, and sends what it finds to the server as commands from a client paired like a phone.

A conversation waiting on you is one "Needs you" item, keyed by the conversation, so the same email never appears twice and never beside a task made from it. It closes when your reply is seen in the sent mail.

A draft is written when you ask for one on an item, or when Felix proposes one and you accept: into Gmail's drafts by IMAP, or into the school's mail by the PC from a queue that waits for it. The one write to Gmail the app makes today, unstarring and archiving a finished email (D-106), is unchanged.

### WhatsApp (A-6)

Three readers, as none sees everything:

- **Its notifications**, by a notification listener (the app has none today; the Teams widget does). Incoming messages as they arrive; nothing from a muted chat, nothing you send.
- **Its nightly backup**, decrypted on the phone. Everything, both ways, with WhatsApp's own id for each message, up to a day late.
- **Its screen while it's in front**, read by `FocusService`, whose configuration today reads content changes only in Chrome and Brave and, armed, three system apps. What you send, as you send it, and what you read with a chat open, for which no notification is posted.

A message from the first or third reader is provisional, and none is matched to the backup's rows one by one: a notification's time and a message's own can fall in different minutes, and two messages can be the same words in the same minute. A backup stands for everything up to its newest message instead. Once one is read, every provisional row older than that, less a few minutes' margin, is dropped and the backup's rows are what's held, on the server only once those rows have reached it; a row inside the margin goes with the next night's. Between the two provisional readers, the same chat, sender and text within a few minutes is taken as one message, which can be wrong for a day and no longer. Felix doesn't say you haven't answered someone on the strength of provisional rows alone.

Tried on the phone on 10 Dec 2026:

- The local backups were `.crypt14`, which need a key from WhatsApp's own storage. With end-to-end encrypted backup switched on and its 64-digit key chosen, the next backup was `.crypt15`.
- That file decrypted with the key to a zlib-compressed SQLite database, whose `message` table has `key_id`, `chat_row_id`, `from_me`, `timestamp` and `text_data`. AES-GCM and inflate are in Android's own libraries.
- A whole database is written about every six days, with small `msgstore-increment-N` files each night between.

Stage 0 answered the rest ([below](#what-stage-0-found)): the app reads the folder with all-files access, and decrypts a backup itself, the nightly increments too. An increment isn't a database but the changes since the backup before, its messages in WhatsApp's own protobuf. So the backup is a day late at most only if the app reads the increments as well as the whole database, which stage 4 does.

The key stays on the phone, in the app's encrypted settings, and the phone sends up only what the server lacks. The server says which is the newest message it holds from a backup, the provisional rows left out: they reach it through the day and are newer than any backup, so counting them would have the phone send nothing and the day's messages dropped with nothing in their place. The phone sends every message after that from the backup it has read; the server keeps them all (Q184). So a server that has lost its messages, or been rebuilt without them, is sent them all again at the phone's next read, with no cursor of the phone's own to move back.

A linked device (the server joining the account as WhatsApp Web does) would see everything live. It isn't used: WhatsApp's help centre says linking to an unofficial client "may result in a temporary or permanent ban", and the number is your own. Exporting each chat by driving WhatsApp's screen was weighed too (Q175) and isn't used: one chat at a time, its whole history each time, and minutes of the phone taken.

### Where the work runs (A-9, A-10)

The server keeps a queue of jobs. The PC's worker, a paired client, says it's there each minute and takes what's waiting; a job that needs thought (a deep read of the mail, research for a task) runs there under Claude Code. With the PC away the server runs the same job itself, through `ModelGateway` and under the cap, so nothing waits. Only a job that needs the school's mail waits for the PC, and says so.

A job run on the PC makes no call to the API: it runs under Claude Code's own sign-in, so it costs nothing a call and the cap doesn't count it. It's put on record all the same. The worker reports each job's kind, length and outcome to the server, which keeps them beside the calls `model.json` records. D-142 is amended to that: the API is called from the server only (an unpaired phone still asking by itself, D-143), and the PC's jobs are the one piece of Claude's work outside `ModelGateway`.

The app and the website show whether the PC is there. On the PC, a tray icon shows the worker idle, working ("don't close the lid") or unable to reach the server.

### Your PC and your files (A-14, A-15; stage 5b)

**Starting one.** You ask Felix in the chat ("save the attachment from the physics email to Documents\School", "send me the essay draft on my desktop", "put that file in Downloads"), or tap a card he offers. He writes a brief, with what to do, the paths you named, and the files on the box it needs. The server queues it as a job only the PC runs, as the school's mail is. What an email, a chat, a file or a page says never starts one, and goes into a brief only as what it is, quoted, never as what to do.

**The run.** `claude -p` as you, from a folder of its own, with Bash, the file tools and web fetch, and none of the account's own settings. Claude Code's sandbox doesn't run on Windows itself (WSL2 alone), so the fence is its permissions (Q213):

- **Go ahead by themselves**: reading files; writing in the folders listed in Settings (Downloads, and what you add); Bash commands on a short list that only read (a folder's listing, a file's text).
- **Asked of you**: every other Bash command, and any write, move or delete outside the listed folders. Claude Code hands each to a tool of the worker's (`--permission-prompt-tool`), which asks the server; the phone shows a card with the command or path in full, Allow or Deny, and so does the website. One unanswered in five minutes is Deny. Claude Code is told of a deny, and finds another way or stops. A command that would read your keys (the environment, the registry's) is said to as such on its card: Bash as you can read every key this PC holds, whatever the worker leaves out of its own environment.
- **Never**: the worker's own folder and token, and what Claude Code's deny rules name.

What it did is kept with the job, each step with its command or path and whether a rule or you allowed it, and shown under Felix's answer as his looks are. A file it overwrites is copied first, into a folder of the worker's, for a week.

**Files through the box** (A-15, Q214):

- **From the PC to you**: a job uploads a file to the box, which lists it in Files; Felix's answer carries a card with *Download*. On the phone it's saved to Downloads.
- **From an email**: Felix puts an attachment in Files, read over the server's own Gmail sign-in, read-only.
- **From you to the PC**: the chat's attach takes any file (a photo still goes to Felix to see; any other file goes to Files, and to Claude only if you ask him to read it), and the website's Files page takes uploads. A job given one fetches it from the box and saves it where you said, which outside the listed folders is asked first.
- **Kept** a week, then deleted; or deleted by hand from Files; and each download offers *Delete after downloading*. Never in the database, so Litestream never carries one to R2, nor the nightly file to B2, and a backup holds none. 200 MB a file and 2 GB in all, the oldest going first past that (the plan's figures, yours to change).

**The switches** (D-189) stop it as any of the PC's jobs: Claude off or the box asleep gives it none, and cut off kills the run. It costs no call to the API, as the PC's jobs run under the subscription; Felix's brief is one chat call.

### Felix (A-8, A-11, A-12)

Today Felix answers in one structured reply, with at most two further rounds when he asks for more (`ChatRounds.MAX_ROUNDS`), and a web search is a call of its own. His tools are built the same way, as calls of their own beside the chat's schema, which is already near the size the API will compile: search the mail, read a conversation, search the messages, read the calendar, read a task in full. None writes.

What makes him speak changes from slots to events: a deadline's start-by day reached, a deadline moved, something new that needs you, a reminder of yours, the morning. An event is put to him only if a plain rule passes it (not a chat you've muted, not a sender you've told him to leave, not a second time for the same item in a day), and he may answer that it isn't worth a message. Each message is counted by its reason, shown in Stats, and rated as now.

## The stages

Stages 1 to 5b are each a release, in the order that's simplest to build: what goes first, then each new part on what's left. Stage 0 is tests with nothing kept, and stage 6 the handover: a change to the PC's skill, and a PR of docs with no version raised. The app isn't used until the last is in, beyond what testing needs, and a stage needn't leave it tidy or fit for use (Q186). So between the stages:

- what's deleted is gone at once, and a screen that has lost what it showed is bare until its own stage: Stats, and no note of the week, from stage 1 to stage 2;
- nothing is blocked from stage 1 to stage 2;
- the mail brief goes on writing to you as it does until stage 6, beside the "Needs you" items stage 3 makes of the same mail.

Two things hold at every stage all the same, as the app stays installed on a phone in daily use: no data is lost that this plan doesn't name as going, and the accessibility service is never taken down, the Teams sync's banner and AnkiDroid's counting being its work too.

A merge deploys the server, and the phone and the server run the same rules, so a stage's build is installed on the phone before its merge wherever it changes what both run (stages 1, 2 and 5) or a store (stages 1, 3 and 4; D-138). That's every stage but 0 and 6.

| Stage | What | On the phone |
|---|---|---|
| 0 | The unknowns: the backup's increments, the app's reach to the backup folder, WhatsApp's screen as the service sees it, a draft put into Gmail by IMAP, a PC paired as a client | a test build, nothing kept |
| 1 | The removal: the planner, the slotter and Day deleted, and with them Felix's messages about slots, work in the calendar (what was written is removed), blocking by itself, earned free time, protection, the week's review and all that's learned from slots; their stores migrated. What's left is made to stand without them: the widget a list of deadlines, the timer on a task or a step, weekly work a task that returns | disarmed before the install, and installed before the merge; checked: every store read after its migration, the calendar clean with no copy left, the watchdog's work gone from WorkManager, no device admin, no settings change left waiting, the service bound, the widget's list and a timer started from it |
| 2 | Start-by days, the all-day events, focus sessions; the week's note and Stats | installed before the merge; checked: a task's three events in the calendar and gone when it's done, a session blocking and ending |
| 3 | The queue, the PC's worker and its icon; all of Gmail; "Needs you"; drafts (built, 7.2.0: [below](#what-stage-3-built)) | installed before the merge; checked: an item appearing and closing, a draft in Gmail |
| 4 | WhatsApp's three readers and the messages' own storage (built, 7.3.0: [below](#what-stage-4-built)) | installed before the merge; checked: a message from each reader, a backup taking their place, and the server's messages cleared and filled again from the phone |
| 5 | Felix's tools, help starting, what he says unasked, and the pace from what you tell him (built, 7.4.0: [below](#what-stage-5-built)) | installed before the merge; checked: a look-up, a start, a day's count, an estimate lengthened by your word |
| 5a | The switches (Q210, 7.5.0): Claude, the box and R2 turned off, each by itself or all together, so nothing more can be spent; a call to Claude under way cut off or let finish, as you choose when it's asked (built, 7.5.0: [below](#what-stage-5a-built)) | installed before the merge; checked: each off and on again, and one turned off in the middle of an answer |
| 5b | Felix on your PC, and files through the box (A-14, A-15; Q212 to Q214, 7.6.0): a job run as you with Bash, each risky step asked on the phone; Files on the phone and the website, both ways (built, 7.6.0: [below](#what-stage-5b-built)) | installed before the merge; checked: a file pulled from the PC to the phone, one sent to a folder on the PC, an attachment downloaded, a command denied and then allowed, a run cut off |
| 6 | The handover: the mail brief's own email, notes and drafts stopped; the decisions and the specs read through as a whole; the app used from here (done, 20 Dec 2026: [below](#what-stage-6-did)) | nothing new to install; the whole tried as it's meant to be used |

## What stage 0 found

Tried on 10 Dec 2026, on the phone with a test build installed and taken off again, and from this PC; nothing of it was kept.

**The backup folder (A-6).** With all-files access (`MANAGE_EXTERNAL_STORAGE`, granted over adb for the test; an app asks for it with Android's `ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION` page), the app lists `Android/media/com.whatsapp/WhatsApp/Databases` and reads its files; without it, the folder is there and lists empty. The grant didn't restart the app, so the focus service ran on through it.

**Decrypting on the phone.** The test build decrypted the full backup itself, with Android's own `Cipher` (AES-GCM) and `Inflater`, in under a second for 11 MB, to a database of the same size and counts as the PC's tools gave; the same steps in Python on the PC gave the same bytes. What it took:

- the header: a length byte, a `1` byte when the backup holds a features table, then a protobuf (`BackupPrefix`) whose field 3 holds the IV in its own field 1;
- the key: HMAC-SHA256 of the 64-digit key under 32 zero bytes, then HMAC-SHA256 of `backup encryption` and a byte `1` under that;
- the end: a full backup ends with an MD5 of everything before it, after the GCM tag; the tools read a file whose last 16 bytes aren't that as a multi-file backup, its last 16 bytes the tag.

**The increments.** The first `.crypt15` increment came the next night, at 02:13 (`msgstore-increment-1.db.crypt15`, 19 KB). It decrypts exactly as the whole backup does: the same key and header, and an MD5 at the end. The Python copy of the test build's steps gave the same bytes as the PC's tools. Inside is a zip, not a database:

- `messages.bin`: every message added or changed since the backup before, as one length-prefixed protobuf. Its layout is WhatsApp Web's history sync (`HistorySync`, each message a `WebMessageInfo`), as open-source clients such as whatsmeow define it. Each chat comes with its JID. Each message has its key (the chat, whether it's yours, and WhatsApp's id, the database's `key_id`), its row's `_id`, its time in seconds and its status. Its content is plain text (field 1), text with a quote or a link (6), a document (7) or an edit (12, naming the message it replaces).
- a JSON file for each table's rows changed or deleted: receipts, chats, calls, contacts' ids and others. `deletedMessages_1.json` lists the `_id`s of messages deleted.
- `header.json`: what each file holds, and how many messages the database holds with the increment applied.

This one held the 41 messages since the whole backup at 10:51 and two older ones changed, 43 in all. The whole backup's 40,671 messages and the 41 make the header's 40,712. Its one deleted id was a message written and deleted between the two.

So a backup, as this plan uses the word, is the newest whole database with every increment since applied in order. Each increment adds, replaces and deletes rows by their `_id`. Whether each holds only the changes since the one before, or all since the whole database, wasn't seen: the `.crypt14` ones' sizes rise and fall, which suggests the first. Read in order, either gives the same rows. WhatsApp publishes no schema for the protobuf. The fields above are read by their numbers, as this increment held them.

**WhatsApp's screen (A-6).** `FocusService` as it's configured hears WhatsApp already: its content changes come from every app, and nothing filters them by package. About 160 events came in a minute of use. WhatsApp marks no view as sensitive to accessibility (`isAccessibilityDataSensitive`), so the service needs no `isAccessibilityTool` flag to see them. What it sees:

- a chat (`com.whatsapp.Conversation`): its name (`conversation_contact_name`); each message a `conversation_row_text` holding its text (`message_text`, 489 characters the longest seen), its time (`date`, hours and minutes) and, only on one of yours, its ticks (`status`), which is how yours are told from theirs; the day between them (`conversation_row_date_divider`); calls (`conversation_row_call_log`) and reactions as rows of their own;
- the chat list (`com.whatsapp.home.ui.HomeActivity`): each chat's name, last message and time (`conversations_row_contact_name`, `single_msg_tv`, `conversations_row_date`), and on some rows a `msg_from_tv` not looked into;
- a locked chat asks to be unlocked first (`ChatLockRequestAuthInterstitialActivity`), and is read like any other once it's open;
- what you send appears as a new row with its ticks; the tap on Send came with no view id.

Not tried: a group chat's rows (whose sender's name is on each message), a photo's caption, and a message long enough to be cut with *Read more*.

**A draft in Gmail by IMAP (A-8).** With the app password the server holds: `APPEND` to the folder with the `\Drafts` special use, flagged `\Draft`, a reply to a starred conversation by its `In-Reply-To` and `References`, addressed to you alone. Gmail put it in that conversation (the same `X-GM-THRID`), and it opened in Gmail as a draft to edit, inside the conversation. Labelled `\Trash`, then expunged from the Trash by its UID, it was gone for good. `ImapClient` can't send one today: it writes each command as one line and waits for no `+` from the server, which a message's literal needs. Stage 3 adds that.

**The PC as a client (A-9).** The PC claimed a code made on the Phone page, as a phone does, and with its token read every view and the whole state, and heard `GET /api/events` (the revision, then a heartbeat every 25 seconds). It was refused what's the website's alone: the devices, the credentials, a pairing code. Revoked on the Phone page, it's marked so on the box. Two things stage 3 has to change, as the server takes every device for a phone (`Client.Phone`):

- **Freshness.** The website's "From the phone … ago" is the newest contact of any device (`Devices.lastSeen`), so a worker saying it's there each minute would hide a phone that's gone quiet. During the test it said "just now", when the phone's last contact was five minutes before.
- **What a phone alone may do.** A worker's token would pass for a phone's on the routes only a phone uses: a seed, the switch, Firebase's id, the parent code, a task's photo. And the time zone the server keeps is whatever a device says in `X-Zone`. So a device has a kind, given at its pairing.

## What stage 3 built

7.2.0, 11 Dec 2026: D-177 (the queue and the PC's worker), D-178 ("Needs you", all of Gmail) and D-179 (drafts). How each works is in [spec/needs.md](../spec/needs.md) and [spec/server.md](../spec/server.md) §The queue, §Devices. Built otherwise than planned above:

- **The read of Gmail** is of All Mail's last 21 days by flags and labels alone, where the plan had the inbox and the sent mail read by their headers: a message's labels say whether it's yours, in the inbox or starred, so one listing places every conversation, and a text is fetched only for one that may be waiting on you. A list's or a machine's mail is told by four headers and never read.
- **What closes an item** is more than your reply seen (Q193): the conversation archived, a task made of it, a later message of theirs that wants nothing, and *Not waiting on me*, which *Bring back* undoes.
- **The worker is a device of its own kind, not a client that sends commands.** It takes a job and sends back its answer on two routes of its own; its token opens nothing else, so it reads no state. What stage 0 found is settled that way: a worker seen is no phone seen, and no route of a phone's takes its token.
- **A job carries its own words.** The plan had the worker fetch a job's prompt from this repository; the queue's job holds its instructions, its question and the shape of its answer, so the worker holds none and the server runs the same job from the same row.
- **The worker is a new script** (`worker/worker.py`), not the mail brief's skill changed: the brief goes on as it was until stage 6 (Q186).
- **A school conversation's key** is a hash of its sender and subject, as Outlook's page shows no id; two conversations from one sender under one subject are one item.
- **A fresh email** (Q198) is built as far as writing and saving it; nothing asks for one until Felix's tools (stage 5).

Measured on this PC, with Claude Code 2.1.346:

- A job with no tools, its answer held to a schema (`--json-schema`), ran headless in about 2 seconds; one that picks the browser and lists its tabs through Claude in Chrome, in about 8.
- `--setting-sources ""` is needed. Without it every job was given the account's own `CLAUDE.md` and output style, which would have coloured a draft's voice; with `project` alone the `CLAUDE.md` still came. With it empty, Claude Code still says the folder, the system, the date and the account it's signed in with, so a draft's instructions say to take no name or address from anywhere but the conversation and your notes.
- `--bare` can't be used: it never reads the subscription's sign-in, only an API key.
- The worker leaves `ANTHROPIC_API_KEY` out of what it starts, so a job never bills the API, whatever the PC's environment holds.

Checked on 11 Dec 2026, the phone on 7.2.0 and the box on the branch's image before the merge (D-138):

- **An item appearing**: the first read of Gmail judged twelve conversations and listed two; the phone pulled them, and Work showed them on the phone and the website. The server ran those two readings itself through the API, as no worker was paired yet.
- **A draft in Gmail**: *Draft a reply* was written by the PC's worker in about five seconds and appended to Gmail's drafts, in its conversation, flagged a draft, unsent. With *How you write emails* filled in, a second came out in that voice.
- **An item closing**: *Not waiting on me* put one away and *Bring back* brought it back, on the website, the phone following. Closing by a reply seen and by an archive is left to use.
- **The school's mail**: *Read school mail now* was read by the PC through Chrome in a little over two minutes and listed one item; a draft asked for it was typed into Outlook's own reply and left in its drafts in two minutes, nothing sent.
- Not checked: TalkBack; Felix's `sync` of Outlook from the chat; the tray icon's look.

## What stage 4 built

7.3.0, 12 Dec 2026: D-180 (WhatsApp's three readers) and D-181 (the messages' own storage). How both work is in [spec/messages.md](../spec/messages.md). Built otherwise than planned above:

- **The server's copy is kept the same by day, not filled past its newest** (Q201). "Every message after the newest" would miss what changes behind it: of 40,671 messages on the phone, 904 had come more than an hour after they were sent and 50 more than a day after, and one can be taken back up to two days later. Each day has a digest, and a day that differs is sent whole. So what's deleted in WhatsApp goes from the server too.
- **A backup of far fewer messages takes nothing away.** A phone set up afresh would otherwise clear the server's history the first night.
- **An increment holds the changes since the one before it**, which stage 0 left unseen: two nights' were read beside each other. A night's messages can come in several chunks.
- **No contact's name is in the backup**, which the plan didn't know: a third permission, contacts, names the chats (Q204).
- **A notification says which chat it's of.** Its tag is the SHA-256 of the chat's id, so a chat of the same name as another is told apart.
- **The provisional rows are in no backup** (Q203), where the plan had the backups take them in. The resets clear them.
- **No line of a chat makes an item in "Needs you" yet** (Q200): that's stage 5's, with the readings it takes.

Checked on 12 Dec 2026, the phone on 7.3.0 and the box on the branch's image before the merge (D-138):

- **A message from each reader**: one sent in a group was heard off the screen, with five earlier ones of the day; one received was heard by its notification within a second. All seven matched what the backup then held, by chat, minute, words and sender.
- **A backup taking their place**: one made on demand sent the one day that had changed. Five of the seven gave way to it, and the two inside its last three minutes waited for the next.
- **The server cleared and filled again**: the reset left nothing on either side, and the next 15-minute sync sent all of it back in about five seconds.
- Not checked: a photo's notification, and how its words sit beside the screen's row of it.

## What stage 5 built

7.4.0, 13 Dec 2026: D-182 to D-188. How each works is in [spec/felix.md](../spec/felix.md) §What he can look in and §His messages, [spec/needs.md](../spec/needs.md) §WhatsApp's chats and [spec/learning.md](../spec/learning.md) §The pace. Built otherwise than planned above:

- **His tools are words in an answer he already gives, not calls of their own.** `details` named tasks' texts, the numbers and the calendar; it now names a look as well ("mail:trip form"). So the schema gained no field: a `Pace` and a `Draft` are two more names for a change. The API compiled it (live, 13 Dec).
- **Four rounds and six looks a message**, where there were two rounds: an email's found, then read, then a chat beside it.
- **A look at the newest in every chat** wasn't planned. Tried on real messages, "has anyone asked me to do something" spent all six looks on searches for "can you" and "please", and had no answer. With one look at every chat it had one.
- **An item from a chat is for more than a reply** (Q206), so most chats make none.
- **The school's mail answers later** (Q207): the search is a job of the PC's, and he's asked again with what it found.
- **An event you tell him of goes into your calendar** (Q208), which the plan had only as something he'd propose.
- **No cap, an alert** (Q205), where the plan had a cap set before this stage.

Tried on 13 Dec 2026, on a private copy of the server's stores and messages, through the app's own calls and parsers:

- **Eleven messages to Felix**: what needs you, a search of the mail, a chat read, the newest in them all, help starting, a pace, a school search, a new email's draft, a reply's, an event, a sender to leave alone. Two showed faults, put right and tried again (the looks above, and a pace's line that said 1.8× where twice had been asked for, as the figure stood at 0.9 already). A chat's answer cost 6 to 15 cents, one with a look about twice that.
- **What he says unasked**, three runs each of a start, a deadline moved, something that needs you and a morning: 2 to 4 cents each.
- **Chats read for what needs you**: 41 of the 82 times in a fortnight that a chat was left three hours with theirs the newest. Nine made an item, each something to do beyond a reply. About 5 cents for six chats.

Checked on 13 Dec 2026, the phone on 7.4.0 and the box on the branch's image before the merge (D-138):

- **A look-up**: asked of an email not in "Needs you", he read its conversation and searched Gmail, and answered from it, said under his answer.
- **A start**: *Help me start* gave the first steps of a task and a session's card; its Start ran the timer on the task's first step.
- **A day's count**: Stats' messages by why he wrote.
- **An estimate lengthened by your word**: 1.5× of one class, on the task's sheet and in Stats, then taken back with its Undo on both sides.
- Not checked: TalkBack; a Start, Moved or Needs message coming by itself; an item from a real chat; the school's mail searched by the PC for a question.

## What stage 5a built

7.5.0, 13 Dec 2026 (D-189): Settings' *Switches* on the phone and the website, as [server.md](../spec/server.md) §The switches has them. Decided in building, each yours to change: Claude off gives the PC's worker no jobs too, as they're Claude's; a reading's second look isn't one task with its first, so let finish ends with the call out; asleep, the heartbeat still goes, as it costs nothing and a box gone quiet would read as down; R2's switch acts within the update script's three minutes, as only the host can stop Litestream.

## What stage 5b built

7.6.0, 13 Dec 2026 (D-190, D-191): how each works is in [spec/server.md](../spec/server.md) §The queue and §Files, [spec/felix.md](../spec/felix.md) and [worker/README.md](../../worker/README.md). Built otherwise than planned above:

- **Auto mode, not each step asked** (Q218): Claude Code's auto mode judges each step itself, so writes anywhere and web fetches go ahead. Only a delete and a command that reads your keys are asked, by a hook of the worker's before each step; the worker's own folder is denied there. There's no list of folders in Settings.
- **A job asked before today waits for your word** (Q217), and one two days old is dropped. The plan had it run whenever the PC came on.
- **The PC's Claude writes what it did in Felix's voice**, so a job needs no call to the API beyond the chat's own.
- **An ask is a notification of its own** (Q215), with Allow and Deny, besides the chat's card.
- **Felix reads text, PDFs, Word, Excel and pictures** (Q216): a PDF or a picture goes to Claude as it is, the rest is read into words on the server.
- **A job is never run twice.** One that fails, runs late or is cut off by the switches is over and said, where the mail's jobs are given back. It may have done part of what it was asked.

Tried on 13 Dec 2026 on this PC, through `worker/pc.py` and a stand-in server: a job asked to make a folder, write a file, change one, delete one, fetch one from Files and send one back. Its delete was asked and allowed, and both files it overwrote were copied aside first. A command that also read a variable named for a key was asked and denied, and the job said what it hadn't done.

## What stage 6 did

20 Dec 2026, with no version raised: a change to the PC's skill, and a PR of docs.

- **The mail brief writes you nothing.** Three settings of its skill are off (its email, its starred notes, its drafts), and its runner leaves the mail's write tool out of what a scheduled run may use, so one can't write to Gmail at all. A run started by hand that morning read both mailboxes, wrote its file and sent nothing.
- **Otherwise than planned**: A-10 had the brief become the PC's worker. The worker was built as a script of its own (stage 3), so the brief's skill was left with nothing to do but read the mail into a file on the PC, and its schedule was switched off the same day, at your word. The skill is kept and runs only if you ask for it.
- **What the brief left**: a starred note of its already in Gmail is a task until it's finished or unstarred, and a draft of its in a conversation stops the app drafting there until it's sent or deleted (Q199).
- **Chrome.** The worker read the school's mail only while the PC's Chrome was open, and didn't open it: the brief's runner was what opened Chrome, at its two times a day. With that schedule gone, the worker starts Chrome itself where it's shut (7.10.8, D-199), in the profile chosen for it, so Chrome doesn't stop at its picker (7.10.9).
- **The decisions and the specs read through**, a file at a time against the code. Put right: what still told of questions about calendar events (D-193), of a night that holds things back (D-194), of the app's lines in his old voice (D-195) and of slots; numbers and names that had drifted (four rounds a message, 16,000 characters brought, `FelixPrompts.timerOn`); and lists that had fallen behind (the commands that refuse, the server's routes and what `meta` holds, the resets, what's sent to Claude for his messages, what the log holds, the checks CI runs).
- **Found in the reading and left for a release of its own**, being code: comments that still spoke of slots, the night and event questions, and Stats' line on what's learned, which left out what you tell Felix of your pace (D-186), both put right in 7.10.8; and whether a Start, Moved or Needs message in two texts should show as two bubbles, as a question's does (`FelixAnswers.SPLIT`).

Tried on 20 Dec 2026, the phone, the box and the PC's worker all on 7.10.7:

- **The app as it opens**: the chat, with the morning's message, which told of a chat and of the calendar; Work, with Needs you over the overdue and the dated work, each with its day to start by; Stats, This week, Reviews, Files and Settings.
- **Felix and the school's mail**: asked what's waiting there, he answered from its item; his reply's chip had the PC read Outlook, done in 93 seconds.
- **From a week's use, by counts on the phone's stores**: items from Gmail, the school's mail and a chat; items closed by a reply seen, by an archive and as settled; a Start message and several of something new that needs you, come by themselves. These were left unchecked at stages 3 and 5.
- Not checked: TalkBack; the week's note, whose first since the stores were reset comes that evening; a session in Stats, none having run since the reset; the tray icon's look.

## What could go wrong

- **No way back by a setting.** Stage 1 deletes and migrates at once, so going back from it is a restore, not a switch: the phone's copy kept before its install, and the server's nightly files from before its merge. What the migrations drop (the slots' record, the yields) is in those and nowhere else.
- **More noise, not less.** With no ceiling (Q179), every email and message is a chance to speak. The gate, the count and the ratings are how it's seen early; a ceiling is one line to add if they show it.
- **Cost.** A tool makes several calls where one was made. No monthly cap is set by default (D-91), nor was one for stage 5 (Q205): an unusual day's spend is said instead (D-188), and a job the server runs because the PC is away is counted like any other. The PC's jobs cost nothing a call and aren't under the cap, so they're recorded apart (above), not left unseen.
- **Other people's words.** WhatsApp messages and mail are other people's. They're held on the phone and the server, never in a log, a test or this repository (D-79). The server keeps every message, with none aged out (Q184): the whole history on the phone on 10 Dec 2026 was 22 MB as WhatsApp keeps it, against the box's 200 GB, so it costs nothing. They're kept out of the server's copies all the same, for their size there: the nightly file in B2 is never deleted by the server ([hosting.md](../spec/hosting.md) §The copies), so each night's would hold the whole history again, against B2's free 10 GB. The messages are a copy of what the phone's backup holds, sent again whenever the server holds fewer than it should (above), so they need none. A "Needs you" item does hold a line of someone's words, as a task from a starred email does today, and is copied as the stores are. [privacy.md](../spec/privacy.md) is rewritten in the stage that first stores them.
- **The screen reader.** It reads another app's layout, which changes. It fails without a word, and it must never take the accessibility service down: Android drops a service that crashes as it connects.
- **The messages don't fit a JSON store.** The app's stores are written whole; tens of thousands of messages aren't. Stage 4 gives them a database of their own on the server, outside Litestream and the nightly file (above), and a small store on the phone for the provisional rows and the last backup read, in no backup (Q203); the resets clear both.
- **Two places a job can run.** The PC's worker and the server must do the same job from the same words, or what Felix knows depends on whether the PC was on. A job's prompt lives in this repository, and the queue's job carries it to whichever runs it.

## The questions

- **Q174, blocking without a plan**: *focus sessions*: blocking only in a session you start or accept (A-2).
- **Q175, how WhatsApp is read**: you asked for two routes weighed: every chat exported while the Teams sync has the phone, or the notifications and the nightly backup with the screen watched for what you send. The second (A-6); why not the first is above.
- **Q176, when the screen reader is built**: *all three from the start*, against the plan's advice to add it last.
- **Q177, where the thinking runs**: "Never wait for the PC to be on: run heavy jobs on it when on but otherwise use the server. Add an icon in the taskbar or somewhere to tell me that Decrastination is working and I should not close the lid. Outlook through Chrome will still have to happen just through this computer." (A-9).
- **Q178, the mail brief** (your word, unasked): it "mainly just repeats other emails as 'tasks' when those emails already exist", its summary "gets clogged with things that are already done", and its drafts "are often not very helpful"; so: "merge mailbrief into Decrastination, making Decrastination the user-focused one", with drafts written by Decrastination, into Gmail or into the school's mail through a queue, and the app knowing whether the computer is on (A-10).
- **Q179, how often Felix speaks unasked**: *no fixed cap*: "Let's try this first with the other changes and because I believe it will not be nagging as the nagging stems from not doing planned tasks on time." (A-11).
- **Q180, whether pace is still learned** (your word, unasked): "Pace should be learned only by what I say, like 'going to need longer for that' could make future similar tasks apply that too." (A-13).
- **Q181, weekly work without a planner**: *a returning task*: each Monday, the week's total, due Sunday; a rule's days and session lengths dropped.
- **Q182, the widget with no slot to show**: *a deadlines list*, against the plan's advice of one task to start as its headline.
- **Q183, the week's review and Stats**: *a short weekly note* of Felix's that changes no setting; Stats from completions, sessions and his messages.
- **Q184, how long the server keeps a message**: asked first what it would cost in storage ("My worry is not about privacy if the box is hacked: it is about how much storage this will use"): nothing, at 22 MB for five years of them. Then *everything*, where the plan had 90 days. The phone keeps no history of its own to search: Felix searches the server's.
- **Q185, the calendar's events**: the plan had one on the due day and a "start" one for work of two hours or more. Yours: "dont have all-day events on their start days. but for all events have all-day events for two days before due, one day before due and on the due day (as long as not completed by then). Start the event titles with 'DUE 2 DAYS: _' OR 'DUE TODAY: _' etc." And once the due day has passed: "the app should keep showing it as overdue. the calendar should show nothing unless the event's due date is resheduled for the future" (A-4).
- **Q186, how the stages are used** (your word, unasked): "the app will not be used until all stages are complete, aside from any necessary testing, and stages do not need to leave the app tidy and ready-for-use." So what goes is deleted in stage 1, where the plan had it switched off there and deleted last; a stage is ordered by what's simplest to build; and the mail brief writes to you until the last.
- **Q187, which timer is a session** (stage 2): *every timer blocks*: one Start everywhere, the timer you had becoming the session (D-175).
- **Q188, a session at its zero** (stage 2): *it blocks till you stop it*, where the plan had a session end at its time: past its zero the timer runs on as −mm:ss and blocks on, ending only at Stop or with what it's on done (D-175).
- **Q189, the start-by day's figure** (stage 2): asked first whether it's what you do in a day or for each task: for each task alone, not added up. Then *an hour a day*: a 40-minute homework starts the day before it's due, a 3-hour piece three days before (D-173).
- **Q190, which tasks have the calendar's events** (stage 2): *every dated task*, where the plan had real deadlines and weekly work: a guessed email date and the daily cards too, the cards a "DUE TODAY" event every day (D-174).
- **Q191, how the week's note is written** (stage 2): *Felix writes it*, a message of his at the week's record, one call a week; with Claude off, the same in the app's words (D-176).
- **Q192, the daily cards' time** (stage 2, your word, unasked): "anki should be due per day now, not specifically before 21:30". Then *the day's end, the setting gone*: due at 23:59 of their Anki day, the time taken out of Settings, the website and Felix's settings (D-9).
- **Q193, what closes an item** (stage 3): *reply, button or archive*: your reply seen in the sent mail, a *Not waiting on me* button, or the conversation archived out of the inbox (D-178).
- **Q194, how often the school's mail is read** (stage 3): *every 3 hours*, while the PC is on (D-177).
- **Q195, the voice a draft is written in** (stage 3): *a Settings field, filled from voice.md*: your own words on how you write, on the phone and the website (D-179). Later that day, of the mail brief's `voice.md`: "it is not how I want the email voice to be", and a new one asked for, worked out from your sent mail in Gmail and Outlook, by who it's to, for you to check. Nothing is put in the field until you have.
- **Q196, fresh emails** (stage 3): *drafts only, asked via Felix in stage 5*: never sent (D-179).
- **Q197, the school's mail read when asked** (stage 3, your word, unasked): "Decrastination, probably through me asking in the chat, should be able to trigger the computer to read in outlook if it is on, outside of the usual 3-hour schedule." Felix's `sync` of Outlook, and *Read school mail now* on Work (D-177).
- **Q198, emails from scratch** (stage 3, your word, unasked): "Decrastination should be able to send gmail and outlook emails from scratch if I tell it to", taken with Q196 as drafts: the writer and its prompt take a fresh email as well as a reply (`MailDrafts.fresh`, `NeedsPrompts.fresh`), and the asking comes with Felix's tools in stage 5.
- **Q199, a conversation that holds a draft already** (7.2.1, 12 Dec, found checking 7.2.0's drafts: Gmail's page shows one draft in a conversation, the newest, so one made here hid the draft there before it): *refuse to draft and say so* (D-179).

- **Q200, chats in "Needs you"** (stage 4): *stage 5*, with Felix's tools: this stage reads and stores, and makes no call to Claude.
- **Q201, a message deleted in WhatsApp** (stage 4): *it goes from the server too*, where the plan had the server keep what it had been sent (D-181).
- **Q202, locked chats** (stage 4): *read*, like any other (D-180).
- **Q203, what's heard live in the app's own backups** (stage 4): *left out*, where the plan had them taken in (D-181).
- **Q204, the permissions** (stage 4): *all three*: notifications, all files, and contacts, which the plan hadn't seen was needed (D-180).

- **Q205, the monthly cap** (stage 5): "No cap, but build it to alert me if the spend is unusually high, indicating that something may be wrong/looping." (D-188).
- **Q206, which chats are in "Needs you"** (stage 5): "Add it after a few hours, but do not just add a task that says "reply to this WhatsApp message", as WhatsApp has notifications and unread messages for that. It should only be added as a task if either Claude has some information to add to it that may be useful when I'm replying, or it contains a task to do more than just replying to the message itself." (D-183).
- **Q207, the school's mail searched for an answer** (stage 5): "Yes, and he answers when it's back. If the PC is not on, he should be told and then be able to choose whether he still wants to wait for it. If the task requires reading Outlook, then waiting until the computer is on is fine. However, if it's not totally necessary, he may choose to skip that." (D-182).
- **Q208, an event told to Felix** (stage 5): *Google Calendar too*, in the calendar the deadlines go in, at its time; one he finds himself waits for your yes (D-187).
- **Q209, when the day to start something is said** (stage 5): *18:15* on a school day and 11:00 on others, one message for all of it (D-184).
- **Q210, everything turned off** (your word while stage 5 was being built, 13 Dec): "build a new feature that allows me to shut down everything. It should shut down calls to Claude as well as to the box and R2 so that nothing can be spent (should be able to choose which of those to shut down, or all of them). If a claude task is running, ask if to cut that off or let it finish first." Its own release, 7.5.0 (5a above).
- **Q212, Felix on your PC** (your word, 13 Dec, on hearing how it could be done): "Plan to build that method of performing actions on the computer that you described earlier. I actually do want it to have Bash, though. Also make it easy to download any files that are pushed to the box." Stage 5b, A-14 and A-15.
- **Q213, how it's fenced with Bash**: "As you, risky steps OK'd (Recommended)": it runs as you; reading and writing in the folders you list go ahead; each other Bash command, and any write or delete elsewhere, comes to the phone to allow or deny, unanswered being no. (not: a Windows user of its own, which couldn't save just anywhere; one approval for the whole job.)
- **Q214, how long files are kept**: "7 days. However, I'm given the option to manually delete. Also, when I download them, I'm given the option to delete after the download." Asked with it whether a file of yours can go to the PC: yes, the same way back, from the chat's attach (any file, not photos alone) or the website's Files page.
- **Q211, how far the box goes off**: "Asleep (Recommended)". It stops all its work, calls and syncs, and refuses everything but the switches, so it's woken from the phone or the website (D-189).
- **Q215, how a step is asked** (stage 5b): *Notification + chat*: a notification of its own with Allow and Deny, and the same card in the chat and on the website (D-190).
- **Q216, what Felix reads of a file** (stage 5b): "text, pdf, word, pictures, excel" (D-191).
- **Q217, a job asked while the PC's off** (stage 5b): "if before midnight, runs automatically when it comes online. if within 48 hours, asks whether I still want it run. after 48 hours, drops it and alerts me." (D-190).
- **Q218, how much is asked** (stage 5b, amending Q213): "can the claude on my PC just run in auto mode so claude itself blocks any actually dangerous commands and rarely needs to ask me. outside writes and web fetches are almost always fine." Then *Auto + a short ask list*: auto mode decides, and a delete or a read of your keys is asked whatever it decides (D-190).
- **Q219, how soon a cut job stops** (stage 5b, from its phone check, amending D-189's "next minute's poll"): *10 s while busy*: the worker asks every ten seconds while a job runs, so a job on your PC cut off stops within that rather than up to a minute after Felix says it's stopped.

## Still open

- The plan's own defaults, each said where it stands and yours to change: a due time in an event's title, a finished task's events removed from days gone by too (both built in 7.1.0), and "longer" with no figure counted as a *harder*.
