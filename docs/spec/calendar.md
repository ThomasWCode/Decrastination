# The calendar

How your calendar is read and judged (`sync/Sync.kt`'s `refreshCalendar`, `learn/CalendarReader.kt`, `learn/CalendarTime.kt`, `learn/EventJudge.kt`), the calendars picked in Settings → Calendar, the deadlines' all-day events (`calendar/DeadlineEvents.kt`), and how the events earlier releases wrote are taken out (`calendar/CalendarWriter.kt`, `calendar/AppEvents.kt`, through `CalendarProvider`: `calendar/PhoneCalendar.kt` on the phone).
The app writes only each dated task's deadline to the calendar, as three all-day events (D-174), and your own events at their times (D-187); none of the plan's (D-170).

## Reading your calendar

`Sync.refreshCalendar` reads the phone's calendar (`READ_CALENDAR`) from a day back to the end of the 90th day on (`CalendarTime.readUntil`, DX-14).
- Only the calendars ticked in Settings → Calendar (`Settings.calendarsExcluded`, DX-13), never the one picked for the app's events; events you've declined are left out.
- Each event's location and description (its first 500 characters) are read too (DX-12), and its colour.
- It's read at the app's start, when the calendar changes (once quiet 5 seconds) or the calendars picked do, after a sync that changed anything, when an answer about an event is given or your changes are laid again (a backup restored among them), when your instructions' answers about events change (one the server laid and the phone pulled too, as nothing else reads the calendar for it here; `Sync.start`), and at the morning briefing, among others (a time-zone or clock change, the calendar permission granted in Setup or Settings' Calendar page). A failed read judges the last events read again, keeping from when to when that read ran.

What's made of it:
- **Felix and the chat** are told its events: the chat the fortnight's, and further out where he asks ([felix.md](felix.md)); the instruction reader the events as read, so an instruction can be about one.
- **Busy time** (D-44, below): Felix doesn't speak unasked while it runs ([felix.md](felix.md), D-58).
- **Its questions**: an event the rules can't judge is asked about in Felix's name (below).

Once the phone sends commands, the server is told what it read (`ObserveCalendar`, `CalendarRead`), as the calendar is the phone's alone to read, and judges it as the phone does ([sync.md](sync.md)).

## Each event judged (D-44)

`EventJudge.judge` judges each event:
- your answer for events of that name comes first (an instruction's over one given to Felix's question);
- marked free, in a holidays, birthdays, observances or week numbers calendar, or travel (a train, bus, coach, flight, plane, ferry, tube or metro): free;
- a timed event whose description says it's optional or tentative: asked about;
- all day, or four hours or more: asked about;
- anything else: busy, taking its time.

`EventJudge.time` gives what each takes:
- busy: a timed event's own hours as busy time; an all-day one, all of each of its days (`dayLoads`);
- minutes (*A few hours*, 180; *Half of it*, half a timed event under four hours, kept as its minutes; or an instruction's): a timed event's from within it, as busy time, half at its start (rounded down) and the rest at its end, the middle left free; minutes as long as it or longer take all of it and what's over straight after it (`EventJudge.within`, D-152). One across midnight takes its end's part from the next day. An all-day event's are of each of its days at no set time (`dayLoads`);
- to ask, starting within the week: asked once, as Felix's message in the chat, its chips *All of it*, *A few hours* and *None*, *Half of it* in place of *A few hours* on a timed event under four hours (`CalendarTime.answers`); in quiet hours it waits for the morning to be in his notification. It takes all its time till you answer (D-44);
- to ask, further off: its middle answer meanwhile (`EventJudge.middle`): a few hours, of each of its days all day, inside it timed; half of a timed one under four hours.

Of what's judged, only busy time is used, for when Felix keeps quiet. An all-day event's minutes (`dayLoads`) are worked out, but nothing reads them, so an answer about an all-day event changes nothing.

An event to ask about is asked once the calendar's let go, as it goes as a command once the phone sends them. It's on record as asked once its message is (`Sync.eventAsked`: then as its command's applied, which for one made inside another's is once that's closed). So one a stop cut off is asked the next time, and one being asked isn't asked again meanwhile.

Your answer holds for every event of that name (`CalendarState.eventAnswers`, kept by `CalendarWriter.answer`), *Half of it* as the minutes of the event it was given on, so another of that name and a different length takes the same minutes. His question on it is settled, and the calendar's judged again with it.

## The calendars picked

Settings → Calendar (NF-07, DX-13), saved as they're picked:
- **The permission**: reading and writing, asked together.
- **Deadlines in Google Calendar**: the calendar the deadlines' events go in (`Settings.calendarWriteId`), picked from those events can be added to, or *None*. Pick one you made at calendar.google.com: a calendar an app makes stays on the phone (D-42). It's never read for busy time. Another picked, or *None*, has the events in the one before taken out.
- **Read for busy time**: a tick for each other calendar (`Settings.calendarsExcluded`).

Setup's *This phone* asks the permission and offers the same pick.
A backup restored keeps this phone's calendar choices, as their ids are this phone's (`Backups.importedSettings`).

## The deadlines' events (D-174)

`calendar/DeadlineEvents.kt` says what's wanted, pure; `CalendarWriter.writeDeadlines` writes it. It's the phone's alone: the server has no calendar.
- **Which tasks**: every open task on the list with a date, but an event (below): its deadline in force (`TaskItem.deadlineAt`) or its due date. A guessed date, weekly work and the daily cards have them too (Q190).
- **Three a task**, all-day, each on a day of its own so its title never changes: two days before ("DUE 2 DAYS: "), the day before ("DUE TOMORROW: ") and on the day ("DUE TODAY: "), then its title. A deadline before 23:59 has its time after the words ("DUE TODAY 08:30: "). Its description is its source and when it's due ("Teams. Due Fri 11 Dec 08:30."), worded as the app's events are, so a copy is known (below).
- **An event of your own** (a task of yours of kind Event, told to Felix or added with the form; D-187) has one event in place of the three, at its own time (`DeadlineEvents.happening`): its title as given, as long as you or Felix said (kept apart from work's minutes, `OwnTaskRules.EXTRA_LENGTH`, so an event counts none) or an hour, shown busy. It moves and is renamed with its task, and goes with it deleted while it's still to come; once it's over it stays, its task finished or gone from the list. An event of another source's has none.
- **The app's own**: its package (`CUSTOM_APP_PACKAGE`) and a URI of its task and day (`decrastination://due/<task>/<day>`, or `…/event` for an event of yours), all-day as Android keeps them (UTC midnights, `ALL_DAY`) but for an event of yours.
- **Kept as wanted** (`DeadlineEvents.diff`, from the app's events in the calendar, `CalendarProvider.existing`): one missing is written, but only on a day from today on, so a task seen late has only its days to come and one overdue none; one renamed is changed; one no longer wanted (its task done, deleted, hidden or given another date) is deleted, days gone by too; a second of the same is deleted. One you delete by hand on a day to come is written again.
- **When**: at the app's start, and once the tasks, the calendar picked or the calendar itself have been quiet 5 seconds after a change, so a sync's burst of changes is one write (`CalendarWriter.start`). It runs under the same lock as the clearing below. A write is skipped while neither the calendar nor what's wanted has changed since the last.
- **Another calendar picked**: the one before (`CalendarState.deadlinesIn`) is put on the list to clear (below), and cleared before the new one's are written.

## Taking out what earlier releases wrote (D-43)

`CalendarWriter` is `calendar.json`'s owner, built like `Focus`: its store, the clock, the scope, and `CalendarProvider` for the calendar's events (`PhoneCalendar` on the phone). `CalendarWriterTest` drives it on temporary stores, against a calendar in memory. Beside it only `Sync` writes the store, putting the events asked about on record. It's the phone's own store, never sent to the server ([sync.md](sync.md)).

`CalendarState.calendarsToClear` lists the calendars whose events of the app's are still to be taken out. The calendar the plan was last written to is put on it by the store's migration (`NoPlanMigration.CALENDAR`), and the one the deadlines were in when another's picked. `CalendarState.deadlinesIn` names the calendar the deadlines were last written to (`DeadlinesMigration.CALENDAR`: none, at first).
- `CalendarWriter.clearOldCalendars` takes out of each every event with the app's package (`CUSTOM_APP_PACKAGE`, `PhoneCalendar.deleteOwn`), and the copies of them a calendar's sync brought back (below). Then the calendar leaves the list.
- It runs at the app's start and at each change of the calendar, once its write permission is given, till it works (the permission back, the provider well). One run at a time, under a lock.
- The calendar is watched for changes once it may be read (`CalendarWriter.watchCalendar`, `PhoneCalendar.watch`).

## Copies left by a calendar's sync

A calendar's sync, run while the app changed an event it was still sending, can bring the event back as a new one without the app's package and URI.
`AppEvents.isCopy` finds one only by both:
- the app's words in its description (`AppEvents.looksWritten`: a source's name first, "A break outside." or "A busy time of yours: no work then."); and
- a title and times the app wrote to that calendar, as a fingerprint (`AppEvents.version`: the calendar's id, title, start and end, hashed).

The fingerprints are kept in `calendar.json` (`CalendarState.written`), the last 2,000 the app wrote (`AppEvents.MAX_VERSIONS`).
They stay once a calendar's cleared, but copies are looked for only while it's still to clear, and in the deadlines' calendar at each write: a copy a sync brought back elsewhere after that is left.
An event of yours is deleted only if it has both the app's words and the very title and times of an earlier write to that calendar.
