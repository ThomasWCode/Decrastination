# The calendar

How your calendar is read (`sync/Sync.kt`'s `refreshCalendar`, `learn/CalendarReader.kt`, `learn/CalendarTime.kt`, `learn/EventJudge.kt`), the calendars picked in Settings → Calendar, the deadlines' all-day events (`calendar/DeadlineEvents.kt`), and how the events earlier releases wrote are taken out (`calendar/CalendarWriter.kt`, `calendar/AppEvents.kt`, through `CalendarProvider`: `calendar/PhoneCalendar.kt` on the phone).
The app writes upcoming deadline reminders, one event for work done in its lesson and timed events of your own. It leaves events from other sources alone.

## Reading your calendar

`Sync.refreshCalendar` reads the phone's calendar (`READ_CALENDAR`) from 24 hours ago to the end of the 90th day on (`CalendarTime.readUntil`, DX-14).
- Only the calendars ticked in Settings → Calendar (`Settings.calendarsExcluded`, DX-13), never the one picked for the app's events; events you've declined are left out.
- Each event's location and description (its first 500 characters) are read too (DX-12), and its colour. A change to the colour alone counts as a new read. `ObserveCalendar` carries the ARGB value or null.
- It's read at the app's start, when the calendar changes (once quiet 5 seconds) or the calendars picked do, after a sync that changed anything, and at the morning briefing, among others (a time-zone or clock change, the calendar permission granted in Setup or Settings' Calendar page). A failed read keeps the events last read, and from when to when that read ran.

Felix uses the calendar in chat, for the morning look round and to interpret instructions about events. Chat starts with the fortnight ahead and can request later events ([felix.md](felix.md)). Triage can include the coming fortnight alongside open tasks when assessing messages. Events no longer reserve work time, trigger questions about availability or silence Felix (D-193).

Once the phone sends commands, the server is told what it read (`ObserveCalendar`, `CalendarRead`), as the calendar is the phone's alone to read, and tells Felix of it there ([sync.md](sync.md)).

## The calendars picked

Settings → Calendar (NF-07, DX-13), saved as they're picked:
- **The permission**: reading and writing, asked together.
- **Deadlines in Google Calendar**: the calendar the deadlines' events go in (`Settings.calendarWriteId`), picked from those events can be added to, or *None*. Pick one you made at calendar.google.com: a calendar an app makes stays on the phone (D-42). It's never read. Another picked, or *None*, has the events in the one before taken out.
- **Read for Felix**: a tick for each other calendar (`Settings.calendarsExcluded`).

Setup's *This phone* asks the permission and offers the same pick.
A backup restored keeps this phone's calendar choices, as their ids are this phone's (`Backups.importedSettings`).

## The deadlines' events (D-174)

`calendar/DeadlineEvents.kt` says what's wanted, pure; `CalendarWriter.writeDeadlines` writes it. It's the phone's alone: the server has no calendar.
- **Which tasks**: every open task on the list with a date, but an event (below): its deadline in force (`TaskItem.deadlineAt`) or its due date. A guessed date, weekly work and the daily cards have them too (Q190).
- **Three a task**, all-day, each on a day of its own so its title never changes: two days before ("DUE 2 DAYS: "), the day before ("DUE TOMORROW: ") and on the day ("DUE TODAY: "), then its title. A deadline before 23:59 has its time after the words ("DUE TODAY 08:30: "). Its description is its source and when it's due ("Teams. Due Fri 11 Dec 08:30."), worded as the app's events are, so a copy is known (below).
- **Work done in its lesson** (D-196, `TaskItem.lessonAhead`; [readings.md](readings.md) §Work done in its lesson) has one event in place of the three, on its day: "IN LESSON TODAY: " and its title, with no time, its description its source and its day ("Teams. Done in the lesson on Mon 12 Oct."). It keeps the day's own URI, so a task read so after its three were written has that one renamed and the two before deleted, as no longer wanted. One with homework among its steps, or that you've said is homework, has the three.
- **An event of your own** (a task of yours of kind Event, told to Felix or added with the form; D-187) has one event in place of the three, at its own time (`DeadlineEvents.happening`): its title as given, as long as you or Felix said (kept apart from work's minutes, `OwnTaskRules.EXTRA_LENGTH`, so an event counts none) or an hour, shown busy. It moves and is renamed with its task, and goes with it deleted while it's still to come; once it's over it stays, its task finished or gone from the list. An event of another source's has none.
- **The app's own**: its package (`CUSTOM_APP_PACKAGE`) and a URI of its task and day (`decrastination://due/<task>/<day>`, or `…/event` for an event of yours), all-day as Android keeps them (UTC midnights, `ALL_DAY`) but for an event of yours.
- **Kept as wanted** (`DeadlineEvents.diff`, from the app's events in the calendar, `CalendarProvider.existing`): one missing is written, but only on a day from today on, so a task seen late has only its days to come and one overdue none; one renamed is changed; one no longer wanted (its task done, deleted, hidden or given another date) is deleted, days gone by too; a second of the same is deleted. One you delete by hand on a day to come is written again.
- **When**: at the app's start, and once the tasks, the calendar picked or the calendar itself have been quiet 5 seconds after a change, so a sync's burst of changes is one write (`CalendarWriter.start`). It runs under the same lock as the clearing below. A write is skipped while neither the calendar nor what's wanted has changed since the last.
- **Another calendar picked**: the one before (`CalendarState.deadlinesIn`) is put on the list to clear (below), and cleared before the new one's are written.

## Taking out what earlier releases wrote (D-43)

`CalendarWriter` is `calendar.json`'s owner, built like `Focus`: its store, the clock, the scope, and `CalendarProvider` for the calendar's events (`PhoneCalendar` on the phone). `CalendarWriterTest` drives it on temporary stores, against a calendar in memory. Nothing else writes the store. It's the phone's own store, never sent to the server ([sync.md](sync.md)).

`CalendarState.calendarsToClear` lists the calendars whose events of the app's are still to be taken out. The calendar the plan was last written to is put on it by the store's migration (`NoPlanMigration.CALENDAR`), and the one the deadlines were in when another's picked. `CalendarState.deadlinesIn` names the calendar the deadlines were last written to (`DeadlinesMigration.CALENDAR`: none, at first).
- `CalendarWriter.clearOldCalendars` takes out of each every event with the app's package (`CUSTOM_APP_PACKAGE`, `PhoneCalendar.deleteOwn`), and the copies of them a calendar's sync brought back (below). Then the calendar leaves the list.
- It runs at the app's start and at each change of the calendar, once its write permission is given, till it works (the permission back, the provider well). One run at a time, under a lock.
- The calendar is watched for changes once it may be read (`CalendarWriter.watchCalendar`, `PhoneCalendar.watch`).

## Copies left by a calendar's sync

A calendar's sync, run while the app changed an event it was still sending, can bring the event back as a new one without the app's package and URI.
`AppEvents.isCopy` requires both of the following.
- The description uses the app's wording, such as a source name followed by a full stop (`AppEvents.looksWritten`).
- An exact match for the calendar ID, title, complete description, start and end in a fingerprint recorded when the app wrote the event (`AppEvents.version`).

The fingerprints are kept in `calendar.json` (`CalendarState.written`), the last 2,000 the app wrote (`AppEvents.MAX_VERSIONS`).
They stay once a calendar's cleared, but copies are looked for only while it's still to clear, and in the deadlines' calendar at each write: a copy a sync brought back elsewhere after that is left.
Earlier fingerprints without the description cannot prove a match. An added note, an identical event already present before the write, or several identical unmarked rows prevent automatic removal. The provider checks the row again before deleting it. A single exact duplicate made after the original write is still indistinguishable from a sync copy.
