# The app as an assistant: a plan

A plan, not started, written on 10 Dec 2026 against `main` at 839d87a2 (6.16.0), from your message of that day and the six questions answered then (Q174 to Q179, [below](#the-questions)). Nothing here is built. It reverses more decisions than any plan before it, D-90's "a rewrite of the app isn't wanted" among them, so each reversal is named.

How the app works today is in `docs/spec/`; what it decided, in [decisions.md](../decisions.md). The plan numbers its own decisions A-1 to A-12, as the website's plan numbered its W's: each becomes a D-number in the release that builds it.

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
| A-1 | **No timed plan.** No slots, no day's allocation, no calendar events for work, no breaks laid, nothing learned from slots kept | D-21, D-22, D-25 to D-36, D-39 to D-41, D-108 to D-110, D-113 to D-118, D-122, D-124's placing; D-42 amended (the calendar you made holds A-4's events, and nothing is pinned or taken by a move there) |
| A-2 | **Blocking only in a focus session**, one you start or one Felix offers and you accept (Q174). Nothing blocks by itself | D-55 ("gone and stay gone"), D-90's line on them, D-1's second half, D-45 to D-53, D-54's first half (nothing earns now); D-112 amended (the timer is on a task or a step, and a session is one) |
| A-3 | **Each dated task has a start-by day**, from its effort and the days left, shown in Work and told by Felix. Advice, never a plan | replaces `Plan.wontFit` |
| A-4 | **Deadlines as all-day events in your calendar**: one on each dated task's due day, and a "start" one on its start-by day for work of two hours or more (a default of the plan's, not asked) | D-39 (the only events were slots) |
| A-5 | **All of Gmail is read**, not the starred conversations alone; a starred one is still a task | D-10 |
| A-6 | **WhatsApp is read three ways, none of them a linked device**: its notifications, its nightly backup, and its screen while it's in front (Q175, Q176) | new |
| A-7 | **"Needs you"**: one item for each mail conversation or chat that's waiting on you, closed by itself when your answer is seen, and never a second copy of a task | new |
| A-8 | **Felix can look things up**: read-only tools over mail, messages, the calendar and tasks. What acts is a proposal you accept: a draft, an event, a task. A draft is never sent | amends D-93 (what he sees) |
| A-9 | **Heavy work runs on the PC while it's on, and on the server otherwise**, never waiting for the PC; the school's mail alone needs the PC (Q177) | amends D-142 |
| A-10 | **The mail brief is folded in** (Q178): it stops writing to you (its email, its starred notes, its drafts) and becomes the PC's worker, which reads the school's mail and runs the jobs it's given | new |
| A-11 | **No ceiling on what Felix says unasked** (Q179), but a gate on the calls: plain rules decide what's put to him at all, and every message is counted | keeps D-58's "no daily ceiling", drops "only around scheduled work" |
| A-12 | **Help starting**: on any task, its first ten minutes, what it needs gathered (the email, the assignment's text), and a focus session offered | extends AI-15 from a slot's piece to a task |

Three decisions among those stay as they are:

- **D-43**, the app never deletes an event of yours that it can tell from its own. Stage 1's removal of the slots' events and A-4's own events both go by it, with the fingerprints in `calendar.json`.
- **D-44**, calendar events judged busy one by one (`EventJudge`). A busy event no longer takes time from a plan; it's still when Felix keeps quiet (D-58) and when a session isn't offered.
- **D-56**, the blocker checked by hand on the phone: a focus session's blocking is.

## What goes

| Part | Where it is | Stage |
|---|---|---|
| The planner and slotter | `core/` `Planner.kt` (1,510 lines), `Slotter.kt` (502), `Plan.kt`, `SlotState.kt`, `Sittings.kt`, `Rebalance.kt` and their tests | unhooked in 1, deleted in 6 |
| The Day tab, and the website's Day page | `DayScreen`, `DayGrid`, `DayDrag`, `MoveSheet`; `web/` `Day.tsx` | hidden in 1, deleted in 6 |
| Work written to the calendar | `engine/calendar/CalendarWriter.kt`, `app/calendar/SlotCalendar.kt` | stopped in 1 |
| Felix's messages about slots | `FelixRules.due`'s slot reasons: start, end, kept, day done | stopped in 1 |
| Blocking by itself, earned free time, and the protection that guards them | `BlockPolicy`, `Focus`'s credit, `Protection`, `Watchdog` | stopped in 1, reshaped in 2 |
| Pace and yields learned from slots | `learning.json`'s yields, `log.json`'s slots and days | 6 |
| The mail brief's email, starred notes and drafts | the PC's skill, outside this repository | 3 |

`FocusService` isn't deleted: besides blocking it runs the Teams sync's banner (`TeamsAutoSync`), AnkiDroid's counting (`AnkiWatch`) and settings changes whose wait is over, and it's what a focus session and the WhatsApp screen reader need.

No store exists for slots alone. What's theirs sits inside `session.json`, `calendar.json`, `log.json` and `model.json`, so stage 6 raises those stores' versions with a migration each, tested from every earlier shape ([data-and-migrations.md](../plan_v4/data-and-migrations.md)).

## What stays

The Work tab, which becomes the app's list of everything; every source; the readings with their steps, next step and summary; the chat, Felix's memory, notes and reminders; photos of work; the timer (D-112); the check-in; the website's Work page; the server, its commands and its copies.

## What's new

### Deadlines (A-3, A-4)

Work shows each dated task with its due day and its start-by day: the due day less the days its effort needs at your pace, a rule in `:core` with no day capacity in it. A task past its start-by day and untouched is the one a morning's message names.

The calendar's events are all-day, written by the phone as slot events were, each tagged as the app's own (`CUSTOM_APP_PACKAGE` and a URI) so that a copy Google's sync brings back isn't taken for yours. A task finished, deleted or re-dated moves or removes its events.

### Focus sessions (A-2)

A session is the timer with blocking on while it runs: started from a task or a step, or from Felix's offer. It ends at its time, when you end it, or when the task is done. There's no credit, nothing earned and nothing guarded: ending a session is always allowed, so device admin, the watchdog and the settings' waits lose their reason and go with the stage that builds this.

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

Not yet known, and stage 0's to find out:

- whether the nightly increments decrypt the same way: if not, the backup is up to six days late and the screen reader carries more;
- whether the app can read `Android/media/com.whatsapp/WhatsApp/Databases` with all-files access. The shell can; the app's own user, without the permission, sees the folder as empty.

The key stays on the phone, in the app's encrypted settings, and the phone sends up only what the server lacks. The server says which is the newest message it holds from a backup, the provisional rows left out: they reach it through the day and are newer than any backup, so counting them would have the phone send nothing and the day's messages dropped with nothing in their place. The phone sends every message after that from the backup it has read, back to as far as the server keeps them. So a server that has lost its messages, or been rebuilt without them, is sent them all again at the phone's next read, with no cursor of the phone's own to move back.

A linked device (the server joining the account as WhatsApp Web does) would see everything live. It isn't used: WhatsApp's help centre says linking to an unofficial client "may result in a temporary or permanent ban", and the number is your own. Exporting each chat by driving WhatsApp's screen was weighed too (Q175) and isn't used: one chat at a time, its whole history each time, and minutes of the phone taken.

### Where the work runs (A-9, A-10)

The server keeps a queue of jobs. The PC's worker, a paired client, says it's there each minute and takes what's waiting; a job that needs thought (a deep read of the mail, research for a task) runs there under Claude Code. With the PC away the server runs the same job itself, through `ModelGateway` and under the cap, so nothing waits. Only a job that needs the school's mail waits for the PC, and says so.

A job run on the PC makes no call to the API: it runs under Claude Code's own sign-in, so it costs nothing a call and the cap doesn't count it. It's put on record all the same. The worker reports each job's kind, length and outcome to the server, which keeps them beside the calls `model.json` records. D-142 is amended to that: the API is called from the server only (an unpaired phone still asking by itself, D-143), and the PC's jobs are the one piece of Claude's work outside `ModelGateway`.

The app and the website show whether the PC is there. On the PC, a tray icon shows the worker idle, working ("don't close the lid") or unable to reach the server.

### Felix (A-8, A-11, A-12)

Today Felix answers in one structured reply, with at most two further rounds when he asks for more (`ChatRounds.MAX_ROUNDS`), and a web search is a call of its own. His tools are built the same way, as calls of their own beside the chat's schema, which is already near the size the API will compile: search the mail, read a conversation, search the messages, read the calendar, read a task in full. None writes.

What makes him speak changes from slots to events: a deadline's start-by day reached, a deadline moved, something new that needs you, a reminder of yours, the morning. An event is put to him only if a plain rule passes it (not a chat you've muted, not a sender you've told him to leave, not a second time for the same item in a day), and he may answer that it isn't worth a message. Each message is counted by its reason, shown in Stats, and rated as now.

## The stages

Each is a release, used before the next is started. Stage 1 alone removes what made the app unused, and it's the one that can be taken back: the planner's code stays where it is until stage 6.

A merge deploys the server, and the phone and the server run the same rules, so a stage's build is installed on the phone before its merge wherever it changes what both run (stages 1, 2, 5 and 6) or a store (stages 3, 4 and 6; D-138). That's every stage after 0.

| Stage | What | On the phone |
|---|---|---|
| 0 | The unknowns: the backup's increments, the app's reach to the backup folder, WhatsApp's screen as the service sees it, a draft put into Gmail by IMAP, a PC paired as a client | a test build, nothing kept |
| 1 | The cut: no messages about slots, no work in the calendar (what was written is removed), no blocking by itself; Day hidden | installed before the merge; checked: silence where the nudges were, the calendar clean, nothing blocked |
| 2 | Start-by days, the all-day events, focus sessions; protection gone | installed before the merge; checked: events in the calendar, a session blocking and ending |
| 3 | The queue, the PC's worker and its icon; all of Gmail; "Needs you"; drafts | installed before the merge; checked: an item appearing and closing, a draft in Gmail |
| 4 | WhatsApp's three readers and the messages' own storage | installed before the merge; checked: a message from each reader, a backup taking their place, and the server's messages cleared and filled again from the phone |
| 5 | Felix's tools, help starting, and what he says unasked | installed before the merge; checked: a look-up, a start, a day's count |
| 6 | The planner, the slotter and Day deleted; the stores migrated; the decisions and specs rewritten | installed before the merge; checked: every store read after its migration |

## What could go wrong

- **It becomes the work.** A change this size can be what's done instead of the work the app is for. Stage 1 is small on purpose, and each stage waits on the one before being used.
- **More noise, not less.** With no ceiling (Q179), every email and message is a chance to speak. The gate, the count and the ratings are how it's seen early; a ceiling is one line to add if they show it.
- **Cost.** A tool makes several calls where one was made. No monthly cap is set by default (D-91): one is set before stage 5, and a job the server runs because the PC is away is counted like any other. The PC's jobs cost nothing a call and aren't under the cap, so they're recorded apart (above), not left unseen.
- **Other people's words.** WhatsApp messages and mail are other people's. They're held on the phone and the server, never in a log, a test or this repository (D-79). The server keeps a message for 90 days (a default of the plan's), and for that to be so of its copies too, the messages are kept out of them: the nightly file in B2 is never deleted by the server ([hosting.md](../spec/hosting.md) §The copies), so a message in it would be kept for good. The messages are a copy of what the phone's backup holds, sent again whenever the server holds fewer than it should (above), so they need none. A "Needs you" item does hold a line of someone's words, as a task from a starred email does today, and is copied as the stores are. [privacy.md](../spec/privacy.md) is rewritten in the stage that first stores them.
- **The screen reader.** It reads another app's layout, which changes. It fails without a word, and it must never take the accessibility service down: Android drops a service that crashes as it connects.
- **The messages don't fit a JSON store.** The app's stores are written whole; tens of thousands of messages aren't. Stage 4 gives them a database of their own on the server, outside Litestream and the nightly file (above), and a small store on the phone for the provisional rows and the last backup read, which the backups take in; the resets clear both.
- **Two places a job can run.** The PC's worker and the server must do the same job from the same words, or what Felix knows depends on whether the PC was on. A job's prompt lives in this repository, and the worker fetches it.

## The questions

- **Q174, blocking without a plan**: *focus sessions*: blocking only in a session you start or accept (A-2).
- **Q175, how WhatsApp is read**: you asked for two routes weighed: every chat exported while the Teams sync has the phone, or the notifications and the nightly backup with the screen watched for what you send. The second (A-6); why not the first is above.
- **Q176, when the screen reader is built**: *all three from the start*, against the plan's advice to add it last.
- **Q177, where the thinking runs**: "Never wait for the PC to be on: run heavy jobs on it when on but otherwise use the server. Add an icon in the taskbar or somewhere to tell me that Decrastination is working and I should not close the lid. Outlook through Chrome will still have to happen just through this computer." (A-9).
- **Q178, the mail brief** (your word, unasked): it "mainly just repeats other emails as 'tasks' when those emails already exist", its summary "gets clogged with things that are already done", and its drafts "are often not very helpful"; so: "merge mailbrief into Decrastination, making Decrastination the user-focused one", with drafts written by Decrastination, into Gmail or into the school's mail through a queue, and the app knowing whether the computer is on (A-10).
- **Q179, how often Felix speaks unasked**: *no fixed cap*: "Let's try this first with the other changes and because I believe it will not be nagging as the nagging stems from not doing planned tasks on time." (A-11).

## Still open

To be asked, or settled in building, before the stage that needs each:

- Weekly work (D-124) without a planner to place it: a week's total as a task that returns each week, or gone (stage 1).
- What the widget's headline is with no slot to show (stage 1).
- What the week's review and Stats are made of once slots aren't the record: completions, sessions and check-ins (stage 2).
- Whether pace is still learned, from sessions and the "harder or easier" answers alone (stage 6).
- How long the server keeps a message, and whether the phone keeps the whole history for Felix to search (stage 4).
