# Learning

What the app learns from how the work goes: your pace for each kind of work, from your answers to "How was it?" (D-68) and what you tell Felix of it (D-186), and AnkiDroid's seconds a card.
Every figure is bounded; the pace is shown in Stats and worked out afresh from the record, so the same record always teaches the same values.

`learn/Learning.kt` records answers about individual completions and updates the calibration.

## The record

`ActivityLog` (`log.json`, kept 120 days) is what everything here reads:
- `CompletionRecord`: each task confirmed done;
- Session minutes, weekly totals kept for two years, memory tidy history and older check-ins and reviews.
- `PaceWord`: what you've told Felix of your pace (`paces`, D-186): the task you said it of, its kind and class, when, and how many times as long;

A completion's record is made as it's confirmed (`Focus.onCompleted`):
- `estimateMin`: the estimate it's measured against (yours, the app's, or for a paced total the app's it came from), before any pace, for what's left of it when first seen, less the vocabulary its decks hold;
- `workedMin`: the minutes the timer counted on it (D-112), which teach nothing; `byHand`: some of it ticked off by hand;
- `yourEstimate`: its minutes are your own reckoning; `hardDeadline`: its date is a real deadline (PL-14); and your answer to "How was it?".

## Calibration

`Calibration` (`core/Calibration.kt`, kept in `learning.json`, `LearningState.calibration`) is learned by `Calibrator.learn` on Sunday evenings, and at once when you tell Felix something of your pace; it's used as soon as it's learned:
- `multipliers`, with `timed`: the pace, per kind (`Kind|`), and per kind and class (`Kind|class`) where a class has its own;
- `ankiSecondsPerCard`, with `ankiStretches`: learned as AnkiDroid is used;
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

## AnkiDroid's seconds a card (DX-11)

While AnkiDroid is in front, the decks' counts are read as it comes and goes (`block/AnkiWatch.kt`, `learn/AnkiProgress.kt`). A drop in card counts records activity. The split of a visit's minutes across decks is an estimate for the log. `Focus` credits worked minutes to a task when its timer ends.
- Each visit gives one rate, its seconds divided by all cards studied. Every deck with at least five cards studied gets that same rate. Within the last 50 entry and exit readings, a deck's figure is the median of its last ten qualifying visits, limited to 1–600 seconds (`AnkiProgress.secondsPerCard`).
- The quota's and the deck tasks' minutes go by them ([sources.md](sources.md) §AnkiDroid); Settings → Sources → Anki lists each deck with the stretches it rests on.

## Forget and Reset

**Forget** (LR-06): Stats lists what's been learned, in words (`Stats.calibrationRows`). A class's own figure, where one's kept, has *Forget*: asked first, it goes at once (`Learning.forgetCalibration`), what you'd told Felix of it with it, and its kind's stands in. That class's work from before then teaches nothing in later calibrations, its kind's figure included (`Calibration.forgotten`, `Calibrator.remembered`). A kind's figure has no *Forget*.

**Reset** (LR-08, Settings → Reset): Stats (the record, and what's learned from it), what the app has learned (learned afresh from now: `Calibration.learnFrom`), what Felix remembers, the chat and Felix's history, your changes, WhatsApp's messages ([messages.md](messages.md) §Resets and backups), or everything learned.
Each is asked first, and a copy of all the app keeps is saved first (`reset-<date>-<time>.json`), but for WhatsApp's messages, cleared with no copy, as WhatsApp's own backup gives them back; a reset during maintenance discards the pending totals and tidy history.

## Sunday maintenance

At 21:00 local time on Sunday, `Learning.maintain` updates pace estimates and saves the week's totals for Stats.
It refreshes older totals while the log still holds the whole week. A late run uses the most recent Sunday evening.
The week's totals prevent a second run. Felix asks no questions about the week and sends no summary (D-203).

Expired facts are removed first. If permanent facts use more than 70% of their available space, Felix can tidy them in a separate call.
Settings offers **Undo** while the facts still match the result. The log holds the before and after independently of any report.
Older check-ins, reviews and their memory changes stay in the log for its usual 120 days.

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


## The daily jobs

The server runs `morning` and `maintenance` in commands mode. The phone still handles local morning work such as the calendar and Teams. While mirroring, the phone also runs Sunday maintenance through `MaintenanceWorker`.

`learn/DailyAlarms.kt` keeps the alarms at the times `learn/Daily.kt` works out, each set again once it has run: one that ran today stands for today, and one that failed is tried again 10 minutes later, up to three times (`Daily.failed`).
- **The morning briefing** (`learn/Briefing.kt`): 07:00 on a school day by the school calendar, 08:30 on any other, a weekday off included (`briefingWeekdayMin`, `briefingWeekendMin`; D-74); set again when the school calendar changes. A change that moves today's time to one already gone by, its briefing not yet run (a day off taken out after 07:15 and before its 08:30, or the time set earlier in Settings), leaves today without one: the next is tomorrow's; one gone by within the last quarter of an hour runs at once (`Daily.from`, D-104).
  What's run out of what Felix remembers is let go of first (`Conversation.forgetExpired`, D-103) and a new week's weekly work is made (D-124); then it posts the routine notifications held back past the day's four (LR-07, D-73), reads the calendar, offers the morning's Teams sync for 90 minutes, then sends Felix's message or the list of what's due, with what's past its start-by day untouched (D-173); after it, Felix's notes and reminders no longer wanted are let go (`Conversation.pruneFelix`).

Completions are recorded as they're confirmed, after each sync and at your *Done* (`Focus.recordCompletions`).
