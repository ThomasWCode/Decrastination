# Learning

What the app learns from how the work goes: your pace for each kind of work, from your answers to "How was it?" (D-68) and what you tell Felix of it (D-186), and AnkiDroid's seconds a card.
Every figure is bounded; the pace is shown in Stats and worked out afresh from the record, so the same record always teaches the same values.
`learn/Learning.kt` does what's done with the record: the week's record, a figure forgotten, a tidy put back, and the check-in and a completion's answer kept (the chat's and the form's go through it). It's built like `Focus`, its pure parts `Review`'s, `Calibrator`'s and `Stats`'; `LearningTest` drives it on temporary stores.

## The record

`ActivityLog` (`log.json`, kept 120 days) is what everything here reads:
- `CompletionRecord`: each task confirmed done;
- `PaceWord`: what you've told Felix of your pace (`paces`, D-186): the task you said it of, its kind and class, when, and how many times as long;
- the check-ins, the weeks' records (`WeeklyReview`), and each recorded week's totals (`WeekRollup`, two years). Felix's messages are the chat's ([felix.md](felix.md)).

A completion's record is made as it's confirmed (`Focus.onCompleted`):
- `estimateMin`: the estimate it's measured against (yours, the app's, or for a paced total the app's it came from), before any pace, for what's left of it when first seen, less the vocabulary its decks hold;
- `workedMin`: the minutes the timer counted on it (D-112), which teach nothing; `byHand`: some of it ticked off by hand;
- `yourEstimate`: its minutes are your own reckoning; `hardDeadline`: its date is a real deadline (PL-14); and your answer to "How was it?".

## Calibration

`Calibration` (`core/Calibration.kt`, kept in `learning.json`, `LearningState.calibration`) is learned by `Calibrator.learn` at each week's record, and at once when you tell Felix something of your pace; it's used as soon as it's learned:
- `multipliers`, with `timed`: the pace, per kind (`Kind|`), and per kind and class (`Kind|class`) where a class has its own;
- `ankiSecondsPerCard`, with `ankiStretches`: learned as AnkiDroid is used, not at the week's record;
- `forgotten` and `learnFrom`: what *Forget* and *Reset* leave out (LR-06, LR-08).

A calibration without its counts (`Calibration.counted` false) has its multipliers made again from the record at the next start, or as a backup is restored (`Calibrator.upgraded`).

## The pace

Each multiplier starts at 1 and moves only by what you say, worked out afresh from the record (`Calibrator.multipliers`), with answers ordered by when the work was completed (`doneAt`) and changes told to Felix ordered by when you said them. Even a late assessment of earlier work sorts before a later pace change. For each answer, *harder* multiplies it by 1.1, *easier* by 0.9, and *as expected* changes nothing. It's kept within 0.5 and 3.0.
- An answer teaches its kind's figure.
- A class's own figure would count once it rests on three timed pieces (`Calibrator.MIN_CLASS_TIMED`, IMP-P2-016), and no piece is timed: the timer's minutes are your word you're on it, not a measure (D-112). So its kind's figure stands for every class you've said nothing of.
- **What you tell Felix** (D-186, `Learning.sayPace`): "longer" or "shorter" of a task's work, with a figure or none (1.1 or 0.9 then), moves its kind and class's figure by it at once. A class's own starts from where its kind's stands, and from then each answer to "How was it?" about that class moves it as well as its kind's. Of a task with no class, the kind's figure moves. Undo under his answer takes the word off the record and works the pace out without it (`takeBackPace`).
- The pace stretches only the app's own estimates (`Calibration.multiplierFor`): a timer's minutes, the widget's, the task's sheet ("About 1 h at your pace"), a task's start-by day (D-173, `StartBy.day`) and what Felix is told ([felix.md](felix.md) §Minutes he sets, and your pace).

## What a completion teaches

- **Your own reckoning teaches nothing.** A task you gave minutes (a Minutes change), or one of your own, is recorded `yourEstimate` and left out, answer and all: the pace corrects the app's estimates, not yours.
- **A total Felix works out at your pace still teaches** (`TaskItem.pacedMinutes`). When he sizes a task's steps to your pace he gives it a new total, marked paced (his answer's `paced`, which the app reads into `Change.pacedFrom` and `Change.pacedHash`, kept on the task as `mine.minutes.paced`, its `from` and `contentHash`; D-69).
- It's kept as given, like any minutes of yours, but its completion is recorded against the app's estimate it came from (`mine.minutes.paced.from`), not against the new total.
- It teaches only while the task's content stays as it is when Felix paces it (`TaskItem.pacedTeaches`: its content hash, `Enrichments.inputHash`, unchanged).
- Read again for newer prompts, or with *Read again with Claude*, its content stays the same, so it still teaches, whatever the new estimate.
- A change to the task's own text (an assignment's instructions, a new email in its thread), your answers to its question, or a photo of the work changes its content: it then teaches nothing, as the work may be different.
- Only the chat's totals are paced: the instructions screen reads your own words.
- **Steps you or Felix gave with no new total** are kept at their own minutes, but the task's minutes are still the app's estimate, so its answer teaches.

## How was it?

After homework or revision is confirmed done, by its source or by you, the app asks how it went: *harder*, *about right* (kept as *as expected*) or *easier* (`learn/Assessment.kt`, `FelixWords.chip`).
- With Claude on, Felix asks instead, from 19:00, once an evening, his replies the three answers (LR-05, [felix.md](felix.md)); with Claude off, a message of his in the app's words asks about each, its chips the three answers.
- The answer goes on the completion's record, and the week's record learns the pace from it.

## AnkiDroid's seconds a card (DX-11)

While AnkiDroid is in front, the decks' counts are read as it comes and goes (`block/AnkiWatch.kt`, `learn/AnkiProgress.kt`). A drop in card counts records activity. The split of a visit's minutes across decks is an estimate for the log. `Focus` credits worked minutes to a task when its timer ends.
- Each visit gives one rate, its seconds divided by all cards studied. Every deck with at least five cards studied gets that same rate. Within the last 50 entry and exit readings, a deck's figure is the median of its last ten qualifying visits, limited to 1–600 seconds (`AnkiProgress.secondsPerCard`).
- They're updated at the end of each visit; the week's record keeps them as they stand.
- The quota's and the deck tasks' minutes go by them ([sources.md](sources.md) §AnkiDroid); Settings → Sources → Anki lists each deck with the stretches it rests on.

## Forget and Reset

**Forget** (LR-06): Stats lists what's been learned, in words (`Stats.calibrationRows`). A class's own figure, where one's kept, has *Forget*: asked first, it goes at once (`Learning.forgetCalibration`), what you'd told Felix of it with it, and its kind's stands in. That class's work from before then teaches nothing at the weeks' records after, its kind's figure included (`Calibration.forgotten`, `Calibrator.remembered`). A kind's figure has no *Forget*.

**Reset** (LR-08, Settings → Reset): Stats (the record, and what's learned from it), what the app has learned (learned afresh from now: `Calibration.learnFrom`), what Felix remembers, the chat and Felix's history, your changes, WhatsApp's messages ([messages.md](messages.md) §Resets and backups), or everything learned.
Each is asked first, and a copy of all the app keeps is saved first (`reset-<date>-<time>.json`), but for WhatsApp's messages, cleared with no copy, as WhatsApp's own backup gives them back; a week's record still being made when the record is reset isn't kept.

## The Sunday check-in

At `Settings.checkInMin` (19:30) on Sundays, Felix asks the week's five questions in the chat, one at a time, in fixed words with no model call (LR-02, `felix/CheckInFlow.kt`, `felix/FelixWords.kt`; the answers so far in `ChatState.felix.checkInDraft`), each answered from his notification or his chips:
- how the week felt, 1 to 5; what you avoided and why; what got in the way; what you'd change; when you had most energy.

Where his notifications can't be shown, a reminder opens the form instead (`Conversation.remindCheckIn`), which takes all five at once, keeping what's typed through a turn of the phone till it's saved (*Save*), a new week's starting empty; he asks in the chat all the same (D-95), so it's seen there too. A week before's questions never finished are settled as a new check-in starts, so an answer to one can't be taken as this week's. The answers are kept by the week's Monday (`CheckIn`).

## The week's record

`Learning.review` runs 90 minutes after the check-in's time (21:00), answered or not, or as soon as the check-in's last answer is in, in the chat or by the form's *Save*; once a week (`Review.reviewed`). One made before the week's Sunday (a check-in saved on the Saturday) is of the week so far, and Sunday's still comes: the week's own is the one made on its Sunday or after (D-123).
It runs as a job (`ReviewWorker`), which waits for a connection while Claude is on, as the tidy below is a call. One runs at a time: a second, from a check-in just as the evening's starts, waits and finds the week has had it.

It does four things:
- the pace learned afresh from the record, and put in use at once;
- what changed, in words ("Homework, any class takes ×1.10 its estimate (was ×1.00)"), or "Nothing to change this week: the estimates held.";
- what's run out of what Felix remembers let go of, and the facts with neither an until nor a task tidied once they're past 70 % of the room the rest leave them (AI-21, `MemoryTidy.due`, [felix.md](felix.md)), said in a line of its own ("Felix tidied what he remembers: 12 facts into 8.");
- the week's totals kept (`Stats.rollup`, PL-10), those of the weeks the record still holds whole made again with them.

It changes no setting. Once it's kept, Felix writes his note on the week (D-176, `Looks.week`): a message of his own (kind `Week`), told what was finished in the week of the record (`WeekNote.finished`: on time, late, or with no deadline; a record made after midnight is still the week before's) and what's due the week after with the day to start each by (`WeekNote.ahead`), in two texts within 480 characters. Where he can't (Claude off, no answer), the same comes in the app's words, five lines at most (`WeekNote.appWords`). Once the phone sends commands, it's the server's.
The Reviews page (LR-01) lists each week's record, newest first: its lines, its tidy with *Undo* while what's remembered is as the tidy left it (`Learning.undoTidy`), and the week's check-in in a sentence (`ReviewPage.cards`). The check-in's screen (*This week*) shows the newest record under its questions.

## Stats

`learn/Stats.kt`, on the Stats tab, over two weeks, six, or this term (`Stats.termStart`: from the day after the last run of five or more days without school):
- each day's completions, and two tiles (`StatsPage.tiles`): *Finished*, the period's total with how many were on time and how many late, counting real deadlines only, and *Claude this month*;
- by subject (PL-08, `Stats.bySubject`): work finished and deadlines met;
- focus sessions by subject (D-175, `Stats.sessionsBySubject`): each subject's minutes and how many sessions, from the sessions' record (`ActivityLog.sessions`, kept as a session's minutes are counted, `Focus.count`);
- Felix's messages by why he wrote (`Stats.felixByReason`, A-11): those with words, the chat's with the archive's newest 3,000;
- each recorded week's totals (PL-10), read for what's older than the record's 120 days;
- the current pace to two places, alongside the harder and easier assessments still recorded and the pace changes told to Felix. A new assessment can appear before the next recalculation. A class's own figure has *Forget* (`Stats.calibrationRows`).
- *Export the record as CSV* (PL-11, `learn/Export.kt`): completions, Felix's messages (the archive's with the chat's) and the calibration, zipped to share.

`Stats.weekLines` gives this week so far and last in figures (work finished and deadlines met), by subject, as Felix is told them when he asks (G6, [felix.md](felix.md)).

What the Stats, check-in and Reviews pages say is in `ui/StatsPage.kt` and `ui/ReviewPage.kt`, the website's as well as the phone's ([website.md](website.md)).

## The daily jobs

Once the phone sends commands (D-141, D-142), the server runs all three (`ServerJobs`' `morning`, `check-in` and `review`, [server.md](server.md) §Jobs), by the same `Briefing`, `Conversation` and `Learning`: Felix's morning message, the check-in's questions and the week's record are made there and reach the phone as it pulls. The phone's alarms still ring: its briefing still posts the routine notifications held back past the day's four (LR-07, D-73), reads the calendar and offers the Teams sync, and its record's job does nothing (`Learning.review`, `byServer`). What follows is how each runs, wherever it runs.

`learn/DailyAlarms.kt` keeps three alarms at the times `learn/Daily.kt` works out, each set again once it has run: one that ran today stands for today, and one that failed is tried again 10 minutes later, up to three times (`Daily.failed`).
- **The morning briefing** (`learn/Briefing.kt`): 07:00 on a school day by the school calendar, 08:30 on any other, a weekday off included (`briefingWeekdayMin`, `briefingWeekendMin`; D-74); set again when the school calendar changes. A change that moves today's time to one already gone by, its briefing not yet run (a day off taken out after 07:15 and before its 08:30, or the time set earlier in Settings), leaves today without one: the next is tomorrow's; one gone by within the last quarter of an hour runs at once (`Daily.from`, D-104).
  What's run out of what Felix remembers is let go of first (`Conversation.forgetExpired`, D-103) and a new week's weekly work is made (D-124); then it posts the routine notifications held back past the day's four (LR-07, D-73), reads the calendar, offers the morning's Teams sync for 90 minutes, then sends Felix's message or the list of what's due, with what's past its start-by day untouched (D-173); after it, Felix's notes and reminders no longer wanted are let go (`Conversation.pruneFelix`).
- **The check-in**, on Sundays at `checkInMin`, above.
- **The week's record**, 90 minutes after it, above.

Completions are recorded as they're confirmed, after each sync and at your *Done* (`Focus.recordCompletions`).
