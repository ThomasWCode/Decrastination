# Requirement ids

Every requirement or decision id the code cites in its comments, such as `(PL-14)` or `(Q-31)`, with what it requires of the app now, so those references keep their meaning once the old plans and reviews are gone.
Grouped by prefix and sorted; where a later decision changed an item, its line gives today's rule, not the first version. An id whose subject has gone is listed only while the code still cites it, its line saying it's gone.

## AC: Claude's calls and their cost

- AC-01: Each call sends its job's instructions (with their limits and examples) first, marked to be cached for an hour; the student's profile follows, uncached, as it changes. The web search alone sends its few lines uncached, with no profile.
- AC-02: How hard the model thinks is set per job: high for the readings the lists are made from (emails, assignments, estimates, instructions, a photo of homework read as tasks); medium for answers someone waits for (the chat, replies, Felix, the memory tidy, web searches).
- AC-04: After a failed call, background reading rests for a time set by what failed and how many failed in a row (busy: 5, 15, then 60 minutes; the server or a timeout: 15, then 60; the key: an hour; no network or a refused request: none), at least an hour once more than three fail within an hour; a task whose request the API refuses keeps the rules' reading until it changes; interactive calls go through a rest, unless the key is what failed.
- AC-05: Interactive calls never queue behind background reading: the lock covers only checking and counting, the monthly cap counts calls in flight at their dearest, and overlapping calls never move the record back a month.
- AC-06: Every reading records the prompts' version; open tasks read by older prompts are read again once (unread ones first, then the oldest prompts', soonest due first, within each run's call limit), except a task with a step done; *Read again with Claude* on a sheet does one at once.
- AC-07: The last 100 model calls are kept on record (job, what it was about, effort, tokens in, out and from the cache, latency, stop reason, outcome, cost) and can be read on the phone.
- AC-08: While an answer is awaited the chat shows it's coming and, after 10 seconds, offers a way to stop waiting; a call already sent still comes back and is counted, its answer unused.
- AC-10: A reminder's words are written ahead: Felix's for each reminder due within ten minutes, once for its moment, kept on it unless it changes meanwhile, so they go at its moment; none with Claude off, resting or over the cap, when your own words go.

## AI: what Claude is asked, and how its answers are checked

- AI-01: A reading that fails the app's checks is asked again once, with its own answer and the exact complaint; meanwhile, and if that fails too, the reading stands with only what can be left out (an offending step's dates) left out; one that can't be put right is dropped, said on the task and in an alert.
- AI-02: The Email job treats every starred email as something to do: its only kind is Admin (an older answer's Event is read as Admin), always with a next step, and a starred notification or newsletter becomes "read it and decide".
- AI-03: Each reading's prompt states the limits its answer is checked against, generated from the checks' own values so the two can't drift; Felix's prompts give theirs in their words.
- AI-04: The model is told when it is reading a whole conversation (how many messages) and which attachments it can't see, so it doesn't guess at what they ask.
- AI-05: Every model call but the web search carries the student's profile as a second system block: year group (Felix's and the chat's calls: "A UK sixth-form student", no year, D-120), subjects and class codes, the school day's lessons from the timetable, days off coming, the textbook, the student's own lines, standing instructions and remembered facts: all but the last two within 2,000 characters together, the instructions up to 20, the facts within 6,000 characters, the whole within 16,000.
- AI-06: The student's year group is worked out from a setting and the date, rolling over each September, never written into a prompt.
- AI-07: The readings' system prompts (an email, an assignment, an estimate) carry a few made-up worked examples, an input and the exact answer expected, and the chat's and Felix's carry made-up examples of his answers; never real names or addresses.
- AI-08: A task read again is shown its steps as planned before, so work that hasn't changed keeps its step titles (and their ticks) and a done step is kept as it is.
- AI-09: Each reading quotes the phrase in the text that gave its deadline, kind or test date (at most 160 characters), shown on the task's sheet.
- AI-10: When the text can't settle a reading, the model may ask one question; Felix puts it to the student, and the answer is kept with the task, which is read again with it, as is a reply Claude can't read; a reply that doesn't answer it is answered in the chat instead, or, where it made a change, done with as that, and either way the question waits again (D-19).
- AI-12: Dates the model sets are soft: only an email's own stated deadline, marked as quoted, can be a real deadline; a date it suggests or guesses is a plan (PL-14).
- AI-14: The chat's answer carries actions as well as changes (a step ticked or redone, a task shown with Open or opened where it lives, done, reopened or deleted, a setting set, a source read now, a reminder set, moved or cancelled, a note added or deleted, a photo from the chat kept as a task's), each made at once and said under the answer with its Undo (a task opened and a source read have none), folded behind the answer's chevron till it's opened, but for a task shown, whose card is never folded; a source's task is still done only when its source says so.
- AI-19: A Steps change replaces any task's steps but an Anki deck's (which are its cards): made on a task of the student's own, laid over a source's task, ticks kept by name; a split that doesn't add up to the task's minutes needs a new total with it.
- AI-20: Each schema field's description states what it's for, and a reading's bounded fields their limit, from the same values the checks use.
- AI-21: Felix remembers, on his own, facts (one per topic, the newer replacing the older) and up to 20 standing instructions on how he should behave, from the chat and from replies, each for as long as it's true: till a date or, a fact, with its task, then forgotten silently (D-103); each is shown as a line with its Undo ("Remembered: …" for a fact, "Felix will: …" for an instruction), saying how long it holds; the facts are kept within a budget of about 1,500 tokens, the oldest going first, and tidied at the week's record as Q-51 has it.
- AI-22: Every message the app sends about the work is Felix's, a strict friend whose name and one-line description can be changed in Settings: his own written by Claude, the app's fixed lines in his name with no call (`byApp`, D-95); each answer is a short message, up to three quick replies, when he'll check again, what to remember and the texts he wrote and didn't send (D-120).
- AI-23: A photo of the work can be added to a task Claude reads (`Enrichments.jobFor`): the task is read again with it, the photo kept with the task (one each) and let go when the task goes, and the reading says it came from the photo.
- AI-24: A reply to Felix's notification is a reply in the one chat, as one in the chat is (D-98): to a question of his, answered as one, not a turn of the chat, with no call but a reading's question's, read by Claude as an instruction (D-19), as work of its own; else a turn of the chat, his answer his next message, in his notification while the chat isn't on screen; what he does is made at once, with its Undo.

## AR: architecture and testing

- AR-01: Golden copies of every system prompt and schema, made from fixed inputs, live in the test resources; any difference fails the tests with its diff until they are written again on purpose, the prompts' version raised where a reading's prompt changed; the web search's prompt is in docs/spec/felix-inputs.md instead.
- AR-02: A scored evaluation run asks Claude the private case set exactly as the app asks it, through the API with a key from the environment and a spend cap per run; never in CI, and its data is never committed.
- AR-03: Debug builds have a Debug page: recent calls, a task's prompt as it would be sent, the chat's context, Felix's state, the stores' sizes and ages and each source's last read, each copyable.
- AR-06: Crashes are written down on the phone as they happen (the last few kept), the last shown in Settings with Copy; nothing leaves the phone.
- AR-07: Once a day everything the app keeps that the sources can't give back is saved as a dated JSON file in the phone's Documents/Decrastination folder, a second run that day replacing it and the newest fortnight kept (one too big for Import to read back isn't written, nor older ones let go for it); a backup holds what the app keeps (memories, Felix's state and the chat included), never passwords or keys.
- AR-08: A sync that changes nothing does no more than it must: an Anki deck isn't asked again until its counts or options change.
- AR-09: A focus session is the timer (D-112): it blocks while it runs, till it's stopped or what it's on is done (D-175). Nothing is earned by starting work, and there's no box-length experiment.

## BL: blocking and free time

- BL-02: Gone with blocking by itself (D-171): blocking started at a block-from time, a school day's or a weekend's by the school calendar.

## BUG: fixes from the first repository review

- BUG-P1-003: With Claude off, the rules keep an email that asks for something ("please complete", "return the form by…") as work, whoever sent it, never hiding it as an event or a notification.
- BUG-P2-002: A backup is checked whole before anything is restored, and one holding what the app never writes (negative minutes, a setting or multiplier out of its bounds) is refused whole.
- BUG-P2-004: A reading that gives blocks of work makes its task something to do whatever else it says, so dropping those blocks never hides both the task and its warning.
- BUG-P2-007: A source read that comes back incomplete (a deck's counts unreadable, the agenda's list missing, a row without its key) fails the read, never being taken as work finished.
- BUG-P2-010: An automatic Teams sync checks again when its countdown ends that it may still take the screen: in a call or locked, it's offered again in five minutes; in quiet hours or with automatic syncs switched off, not at all.
- BUG-P2-013: Settings being edited and an instruction being written survive the screen being made again.
- BUG-P2-014: Saving Settings writes only the fields changed, over what is set then, so a change made elsewhere meanwhile stands.
- BUG-P2-015: Every job's input is held to one maximum size, so the dearest possible call bounds them all and a monthly cap is never passed by a call it let through.
- BUG-P2-018: The Anki day turns over at the right local time on the days the clocks change.
- BUG-P2-019: A slow Gmail read keeps what it has: conversations are fetched within a time budget, each whole or not at all, and the rest wait for the reads after.
- BUG-P2-020: A source read that overruns is cancelled and left to wind down, and no other read of that source starts until it has, so a stuck provider holds one read, not one a sync.
- BUG-P2-021: A Gmail connection that fails while being set up closes its socket.
- BUG-P2-022: An email part longer than one read takes is marked as cut short, and the model and the student are told; it is never taken as read whole.
- BUG-P2-023: Setup looks again at the app's permissions on coming back, so one granted in Android's settings shows at once.
- BUG-P2-027: A settings field that doesn't parse keeps its words and its error through scrolling and a turn of the phone, and Save works again once it's put right.
- BUG-P3-001: A reading is credited, and costed, to the model that actually answered, not the one asked for, as the API's fallback is on.

## DX: reading the sources

- DX-01: An email's attachments (name, type, size) are kept with its task, named to the model and shown on the sheet.
- DX-02: A calendar invite in an email gives its task the invite's exact time and place, the email something to see to (Admin) due at the invite's start unless Claude reads work to do by a date the email gives; the sheet shows it with *Add to calendar*.
- DX-03: Only starred Gmail conversations are read: a starred message makes its whole conversation one task, its newest 20 messages read, starred or not, within 16,000 characters (those left out said), the student's own replies included; unstarring finishes it (the star is the state).
- DX-06: In a conversation, each message after the oldest one read has its quotes of earlier messages and its signature cut before the model sees it, and the cut is said; the oldest, a single email among them, is read whole. A forward keeps what it forwards.
- DX-07: A Gmail sync fetches only what's new: a known conversation with nothing new is built from what's stored, and a full read follows when the folder's validity changes.
- DX-08: A Teams assignment's attached files and links (as the Teams widget gives them) are shown on its sheet, links opening in the browser, and named to the model.
- DX-09: Power Planner's timetable is read and kept from its last good read, one with no lessons held back beside it to keep or take (D-165); its lessons give the profile's school day and each class's next lessons (G8).
- DX-10: Anki deck descriptions are read, so homework named by topic finds its deck (one whole-phrase match), and the model is given the decks by topic.
- DX-11: Seconds per card are learned per deck from the counts read around time in AnkiDroid (a median over recent stretches) and used for the decks' minutes in place of the usual figure.
- DX-12: A calendar event's location and description (cut short) are read: one saying it's optional or tentative is asked about, and its sheet says where it is and what it says.
- DX-13: The calendars read for busy time are chosen in Settings; the one written to is never read.
- DX-14: The calendar is read 90 days ahead, each day whole; questions about events keep to the week ahead, and an unanswered long event beyond it counts meanwhile as three hours of each of its days if it's all day, or three hours inside it if it's timed (half of a timed one under four hours).
- DX-15: Open tasks from two sources that look like the same work (same subject, due within a day of each other or both undated, titles sharing most words) are offered as a pair; linked (a SameAs change), one is hidden and kept as the other's, and a pair said to differ isn't asked about again.

## G: what Felix can do in the chat

- G1: Gone with the pieces (D-170): Felix kept a piece done that had no step to tick, and took one back (`keepPiece`, `unkeepPiece`); such acts on record are said by their line alone.
- G2: Felix asks a source to read now, saying so (`sync`; D-101).
- G3: Felix opens a task where it lives: its sheet here, or its source's own page or app (`open` with value `app` or `source`).
- G6: Felix asks for the week's numbers where a message needs them, rather than being sent them every time (`details` with `stats`: this week so far and last, `Stats.weekLines`; D-102).
- G7: Felix asks for the calendar past the fortnight (`details` with `calendar`: the four weeks after it, or a month; `ChatPrompts.calendarBlock`; D-102).
- G8: Felix is told each class's next three lessons, from Power Planner's timetable, looked for up to 90 days ahead (D-101).

## IMP: improvements from the first repository review

- IMP-P1-003: A saved file that can't be read whole keeps every field that reads, is set aside under its own name and shown in Setup until seen; saved secrets that can't be decrypted are told apart from none saved.
- IMP-P1-004: A private evaluation set of real items with their right answers lives only in the git-ignored `private/` folder; the harness that builds the prompts and scores the answers is committed, the data never.
- IMP-P1-007: The app and the widget show when the list is less than the whole picture (a source failing, Teams not synced for a day; in the app, Claude's key too), the widget in a strip of its own over its list.
- IMP-P2-001: A task can be changed without Claude (not a task, can't start before, due on, minutes), kept as a quick change already read and applied at once.
- IMP-P2-009: Settings lists the blocked apps first, then a search over the other installed apps.
- IMP-P2-011: Gone with earned free time (D-171): a silent notification counted free time down while it was spent, and a heads-up came a minute before it ran out.
- IMP-P2-014: A photo is turned upright by its EXIF orientation before it's sent.
- IMP-P2-016: A class's own estimate multiplier is used only from its third timed piece, its kind's until then; nothing is timed now (D-170), so each class uses its kind's, and Stats says what each figure rests on.
- IMP-P2-019: Notifications go on separate channels by purpose, so a routine one can be silenced and a question kept.

## LR: Felix, learning, reviews and notifications

- LR-01: A Reviews page shows each week's record, its check-in, and the memory tidy with its Undo.
- LR-02: Felix asks the Sunday check-in in the chat, a question a message, each reply its answer (1 to 5 first, then what was put off, offered from the week's record); the form stays for answering all at once.
- LR-03: Felix writes unasked only for a reason of his rules (a reading's question, the evening's completions, the morning, the day to start something, a deadline moved, something new that needs the student: D-184), never in quiet hours or a busy event, at the pace he sets himself, with no daily ceiling; the Sunday check-in at the time it's set for, out of quiet hours; and a reminder the student set at its moment, whatever the hour (D-100).
- LR-04: The morning briefing is Felix's message on what's due by the end of tomorrow or overdue, whole (up to 480 characters), with no list under it; without his words, that list as his message in the app's words.
- LR-05: "How did it go?" is Felix's question, once an evening from 19:00, about homework and revision a source says is done, his replies the three answers; with Claude off, a message of his in the app's words for each homework or revision completion.
- LR-06: Stats says what the calibration has learned and what each figure rests on, and a class's figure (or one still coming) can be forgotten, its kind's standing in while it starts afresh.
- LR-07: The app's routine notifications (the check-in's reminder, Claude's) go at most four a day and never in quiet hours, those held back going in the morning; Felix's sit outside that ceiling. Of Felix's messages, a calendar event's question is in the chat at once and in his notification after quiet hours, the morning's briefing (at its own time, D-74) making it again.
- LR-08: Settings → Reset clears, one at a time or all together (*Everything learned*): the record and what was learned from it, what was learned only, what Felix remembers with the profile lines, the chat and Felix's history, and the changes in use; it saves a full copy to Documents/Decrastination first, and never touches the key or the sources.
- LR-09: Your answers to "How was it?" are the learning signal: each *harder* or *easier* on work the app estimated moves its kind's multiplier by 10 %, within 0.5 and 3.0; what you tell Felix of your pace moves its kind and class's at once, by your figure or as *harder* does (D-186); minutes worked teach nothing.

## NF: new features

- NF-01: A photo of homework (a sheet, or the board) is read into tasks of the student's own, each to check before it's kept; the reading is held by the app, so leaving the screen loses nothing.
- NF-03: Time in AnkiDroid counts as work without touching this app: the decks' counts, read as AnkiDroid comes to the front and leaves it, mark the decks studied as worked on, as Felix sees it, and teach what a card takes (DX-11); Anki is read again at once, so Work shows what's left.
- NF-06: Work handed back with feedback becomes a short Admin task to read it, Open going to the assignment, done by its tick, as no source can say it's read, or once the widget no longer lists it; it waits on the Teams widget listing returned work.
- NF-07: The calendar picked in Settings for the app's events is never read as busy time, and holds none of them now (D-170): what earlier releases wrote there is removed, with the copies a sync brought back (D-43).

## PL: the planner and its analysis

- PL-02: Gone with the plan (D-170): the app said when a task's real deadline couldn't be met by the free time before it, with *What gives?* into the chat.
- PL-08: Stats shows each subject's work finished, and its deadlines met of those it had.
- PL-10: Each recorded week's totals are kept as a rollup past the log's retention, so Stats can show longer periods such as a term.
- PL-11: The record can be exported as CSV files (what was finished, Felix's messages, the calibration), in local time, to share.
- PL-12: Gone with the plan (D-170): every piece of work was laid as a slot, a time of its own, in the day's windows.
- PL-14: Only a real deadline can be overdue: a source's own, a due date given in the app (by hand or through Felix), or an email's own quoted date or invite's time; dates the app or Claude set are plans, never shown as overdue: one gone by gives way to the real deadline behind it, if there is one.
- PL-15: Each step, and a task of the student's own, says where it can be done: "home" (the laptop, books or quiet) or "anywhere" (a free period at school too), as its reading or the form gives it; its sheet says so.
- PL-16: A school calendar of days off and half-days, told to Felix or added in Settings: a day off takes the weekend's briefing time (D-74) and has no lessons, a half-day none from its early finish, and the days off coming are in the profile (AI-05).
- PL-17: Work that comes round every week: a rule of a week's total, told to Felix or written as an instruction, makes one task of your own each Monday with the week's total, due on its Sunday, the timer's minutes on it counting towards it; what the week doesn't get done is dropped, its minutes on record, and its Sunday is never a deadline (D-124).

## Q: decisions from the first build's questions (no hyphen)

These come from the questions answered for v1 and 2.0.0; Q31 here is not Q-31 below. An id written with its answer's letter, as "(Q31: A)" or "(Q13: B)", is the 4.x plan's own question, not one of these, and so is any from Q32 on, with its letter or without (these stop at Q31): Q1 to Q31, and Q32 on, asked while the plan was built, are in [plan_v4/answers.md](../plan_v4/answers.md). The cleanup's questions, C-Q1 to C-Q12 in the same file, are cited by number alone, as "(C-Q3)".

- Q6: Sleep is the quiet hours (Settings): Felix keeps quiet, and Teams isn't synced by itself. There are no working hours, as nothing is planned into time (D-170).
- Q7: The phone's calendar is read as busy time, judged event by event, and Felix keeps quiet in a busy event; an event the rules can't judge is asked about, taking all its time until it's answered, and the answer holds for every event of that name; the app writes no events now (NF-07).
- Q8: The blocklists: video and social apps; in browsers whose address bar is read, the same services' sites; the browsers listed as blocked outright; calls, messages, school and study apps, maps, banking, authenticators and health apps never on the default list, though any installed app can be added. They're kept for focus sessions: nothing blocks by itself now (D-171).
- Q12: Claude may split any task (an email, a planner item, an assignment) into blocks of work, each with its own dates where it has them.
- Q13: The morning briefing comes at set times (Settings), earlier on a school day, by the school calendar, than on any other day, a weekday off included (D-74).
- Q17: Gone with protection (D-171): the override was a one-time code from an authenticator app (TOTP), its secret scanned at arming.
- Q18: A current-textbook setting says which textbook's deck a section number means: homework's sections, and a topic a deck's description names (DX-10), are found in the current textbook's decks only; the daily quota walks the current textbook first.
- Q19: Gone with the watchdog (D-171): WRITE_SECURE_SETTINGS, granted once over adb, let the armed watchdog switch the focus service back on itself.
- Q21: Teams syncs come on a tap; at the first unlock after a set evening time and every three hours after, a school day's hours as any other's (D-105); and at the first unlock in the hour and a half after the morning briefing; only while the phone is in use and never in quiet hours; each automatic one first shows a 10-second banner with *Delay 5* and *Skip today*, the second offering none till the next day, a tap on its message starting the sync at once (D-11); and soon after Teams notifies you of assignments, any read of Teams putting off the timed ones for their interval, and dropping one offered before it and put off (D-169).
- Q28: Tasks of the student's own are made in the app, with the form or through Felix; only they have *All of it done*.
- Q29: One chat, Felix, for everything about the work (adding and changing tasks, days off, questions answered from the work as it stands), in place of an Instructions page.
- Q30: The task list (the Work view) is grouped by due date (Overdue, Today, Tomorrow, This week, Later, No due date), each task's source a tag; a tap opens its sheet.

## Q-: decisions from the review v2 questions (with a hyphen)

- Q-31: Felix stays quiet when his rules give him no reason to write (LR-03), and when he names no next check he checks again after a default (20 minutes).
- Q-44: The chat is Felix too, not only the notifications.
- Q-51: What Felix remembers has no hard cap but a budget, and a weekly tidy (once the facts with neither an until nor a task pass 70 % of the room the others leave them) rewrites those into fewer, current lines, shown with Undo, the others kept as they are; pruning is never the student's job.

## UI: the screens and the widget

- UI-01: Times are picked on a clock, and a stretch of the day as its two ends with its length shown, never typed.
- UI-04: Gone with the Day (D-170): a piece was moved by hand to another time or day, dragged on the Day's grid or by the move sheet.
- UI-05: The widget is a list of deadlines (D-170): the open tasks by due day, the overdue first and in red, each with ▶ to start the timer on it (■ to stop the one running on it), and ↻; what's wrong is said first, in a strip of its own; a tap on a task opens it where it lives, and the count over the list opens the app.
- UI-06: Felix offers up to three quick replies under his last message; a tap sends one.
- UI-07: The chat takes speech: the words go into the box to check, not sent.
- UI-09: A task's sheet is in three parts: Do (a timer on it or on each of its steps, its steps, the task where it lives, a photo, one of the student's own all done), About (when it's due, how long, when it can start, what it says, its next step while it's open (the first still to do where it has steps, else its reading's suggestion), its steps and the changes on it) and Change (not a task, Felix, and editing one of the student's own).
- UI-10: The Work view groups by due date or by subject and filters by source; the finished and the hidden are folded at its foot.
- UI-11: There's no Calendar page: Settings → Calendar picks the calendars read and the one written to.
- UI-12: The app is lilac (D-150: lilac on paper by day, graphite with lilac by night), the website, the widget and notifications alike; the launcher icon keeps the logo's pink, and overdue keeps the standard red.
- UI-15: The form for a task of the student's own edits its steps one by one (add, remove, rename, minutes, order, where each can be done), a renamed step keeping its tick.
- UI-16: Felix's chat button, Material's standard 56 dp, is on Work, Stats and Settings, opening the chat about what that screen shows, and wearing the count of his messages unread; *Ask Felix about it* does the same on a task's sheet. The chat, the app's home (D-121), has a Plan button in its bar that opens Work.
- UI-17: The chat first, the app's home (D-121), and over it Work (every open task) and Stats (the record); Work's first-run hint says what it is.
- UI-18: The menu holds only the week's check-in, the Reviews and Settings (and, on a debug build, Debug: AR-03), which gathers Setup, the blocklists, the calendar and Reset, on Work's bar and under the chat's own items; a mark on both bars opens Setup when something there needs the student.
