# Readings

How Claude reads a task (its "enrichment"): what each job is sent and returns, how an answer is checked, and when a task is read again.
The rules give every task a reading too, and stand in whenever Claude can't. Claude is the model; Felix, who talks to you, is in felix.md.

## What's read

- A reading is an `Enrichment` (`core/Enrichment.kt`), kept on the task and laid over the source's values at every merge (sources.md). It records who made it (`by`: "rules", or the model that answered), from what (`inputHash`), and under which prompts (`promptVersion`).
- Three jobs run on tasks (`Enrichments.jobFor`): **Email** for a Gmail conversation, **Assignment** for a Teams assignment, **Effort** for a Power Planner task.
- Not read: a task of your own, Anki's derived tasks, feedback to read (NF-06), a Power Planner event, a task you've said isn't one, a closed task, and an email whose text isn't yet read as far as reads go (`GmailThreads.textRead`).
- Claude reads only while it's on (`ModelGateway.claudeKey`). On a phone that makes its own calls: the switch in Settings, a key in use (`aiKeyActive`) and the key in the encrypted secrets file. Once the phone sends commands the calls are the server's (D-142): the switch, and the box's own key (`ANTHROPIC_API_KEY`), `aiKeyActive` not asked; the phone's gateway then has no key. These change at once. Off, the rules read everything.
- `RuleEnricher` (`enrich/Enricher.kt`) and `ClaudeEnricher` (`enrich/ClaudeEnricher.kt`) both implement `Enricher`. The prompts and the checks are `ReadingPrompts` and `ReadingAnswers` (`enrich/ReadingPrompts.kt`, `enrich/ReadingAnswers.kt`).

## The three jobs

What a job is sent is `ReadingPrompts.describe`; what it answers is `ReadingPrompts.schema`, every field required, optional ones nullable, every object closed.

**Email**: a starred conversation, always something to do (AI-02).
- Sent: today, when its newest message came, who from ("the student (a note to self)" for one of yours), the subject, how many messages, attachments by name (AI-04), your answers, its blocks as last planned, and the text up to 16 000 characters (`ReadingPrompts.MAX_TEXT`), the rest said to be left out.
- Returns: `kind` (only "Admin"), `actionableFrom`, `deadline`, `deadlineQuoted` (AI-12), `effortMin` (reading included; at least 5 for one only to read and decide), `nextStep` (one concrete action), `question` (AI-10), `reason`, `blocks` and `summary`.
- Blocks only for separate pieces of work with dates of their own, a calendar of deadlines (Q12): each with its minutes, `from` and `due`. One job, however long, has none. A rough window runs from its first day to its last.
- Where what it asks turns on an attachment or an earlier message Claude can't see, its next step says to read that first, naming it, at 10 minutes.

**Assignment**: a Teams assignment.
- Sent: today, its title, class and the source's due time, the Anki decks by topic (DX-10), its reference materials by name and its links (DX-08), your answers, its steps as last planned, and its instructions.
- Returns: `subSteps` (each with title, minutes, `ankiSections`, `where`, `from`, `due`, `anyOrder` and `inLesson`), `effortMin` (their sum), `ankiSections`, `testDate`, `question`, `reason` and `summary`.
- Revising for a test after the hand-in gets no step: its day goes in `testDate`, read as 08:30 that day, which brings the task's date forward when it's earlier than the source's.

**Effort**: a Power Planner task.
- Sent: today, its title, class, due date, its blocks as last planned, and its details. Returns `effortMin`, `blocks` only where its details list pieces of work with dates of their own, and `summary`.
- An appointment isn't work: only the time to prepare for it, at least a minute.

Every job:
- Its prompt (`ReadingPrompts.system`) is its brief, the limits its answer is checked against, from the checks' own values (`ReadingPrompts.limits`, AI-03), and made-up worked examples (`enrich/Examples.kt`, AI-07), each an answer the checks pass whole.
- The schema says what the minutes, the dates, `where`, a step's `ankiSections`, a step's or block's `anyOrder`, `reason` and `summary` are for, with the limits of the minutes, `reason` and `summary` (AI-20); the brief describes the rest. The year group comes from the profile (AI-06).
- `reason` (Email and Assignment) quotes the phrase that gave the date, kind or test date, at most 160 characters (AI-09), shown under the due date on the task's sheet.
- `summary`, last (D-93): for a text over about 600 characters, what it asks of the student from all of it, in at most 400 characters (500 kept): an email's what to do and by when, what to bring, send or pay, and what a later message changed; an assignment's work, parts, needs, dates and hand-in. Empty for a shorter text. Felix is told it in place of a text too long for his room ([felix.md](felix.md)); the readings made before it have none, and his room keeps the text's start and end instead.

## Steps: as few as the work has

The Assignment prompt asks for the steps the student will actually do, as few as the work really has:
- one step, the whole of it, unless the instructions list separate pieces of work (questions and an essay; vocabulary and a reading);
- never one piece split by what's in it (pages, a share of the questions, research then writing): the app can't know how long each part takes, so it's given whole, however long;
- a run of pages, questions or exercises is one step; a few minutes' printing, reading the task, marking, uploading or handing in goes in the title of the step it belongs to;
- dates on a step only where the instructions give them, and none after the hand-in.
- Learning numbered vocabulary is a step of its own, its sections in `ankiSections`: where your Anki deck tasks hold them, its work is theirs (sources.md). A step asking for anything else too keeps no sections (`AnkiRules.vocabularyOnly`).
- **Where** (PL-15): each of an assignment's steps is "home" (the laptop, books or quiet) or "anywhere" (a free period at school), kept with the step. A step without one, an email's or planner item's block included, goes by its task's.
- **In any order**: each step and block says whether it needs the ones before it done first (`anyOrder`): true for a separate piece of work (separate questions or exercises, a reading task beside vocabulary to learn, separate applications), false for one that builds on them, and for the first. Felix is told it with the task's steps ([felix-inputs.md](felix-inputs.md)).
- **Done in a lesson** (D-196): each step of an assignment says whether its text plainly says it's done in a lesson, not before it (`inLesson`): cover work to do in the lesson itself, a test or a practical sat in class. Anything to do before the lesson or to finish at home is false, and so is anything unclear, as homework taken for lesson work would go undone. The phrase that said so is the reading's `reason`. One of the prompt's examples is cover work with homework beside it. A step read so keeps its own place where a long list is folded (`ReadingAnswers.fold`). What comes of it is below, §Work done in its lesson.

Emails' and planner items' blocks follow the same rule: only separately dated pieces, never one job cut up.

## The checks on an answer

`ReadingAnswers.read` checks every answer; what's out of range is dropped, not trusted.
- **A task's dates** (deadline, start, test date): a deadline is `YYYY-MM-DD` or `YYYY-MM-DDTHH:MM`, a date alone being 23:59; a start is read as its day's midnight, and a test date as 08:30 that day. One that can't be read, or is over 400 days ahead, is a complaint; one more than a month gone is left out quietly.
- **A step's or block's dates** out of that range, or unreadable, fail all the steps.
- **Lengths**: a title 80 characters, a next step 120, a question 200, a reason 160. Only sections like "1.2" are kept.
- **An email's kind** must be Admin (an older answer's Event is read as Admin); any other is no answer, and the rules' reading stands.
- **An estimate** is 1 to 600 minutes (`ReadingAnswers.MAX_EFFORT`, ten hours), and so is each step or block.
- **Steps**: at most 12 (`ReadingAnswers.MAX_STEPS`). With more, the first eleven stay and the rest are folded, each run of plain steps into one "The rest: …" step, while vocabulary and dated steps keep their own (`ReadingAnswers.fold`).
- They must add up to `effortMin` within a tenth or 10 minutes, whichever is more, both within 600 minutes. Otherwise the steps are dropped (below), and the task is one piece at Claude's total, or at its own estimate where that total is out of range.
- **Blocks**: at most 30 (`ReadingPrompts.MAX_BLOCKS`), 20 hours in all (`ReadingAnswers.MAX_BLOCKS_EFFORT`), adding up to `effortMin` as steps must. With blocks, the estimate is their total.
- **Dates in order**: a step or block can't start after its own due, nor start or be due after the task's due (or the test; for an instruction or the chat, the due the same answer gives the task, where it gives one), nor start after a later one's due; an email's block can't be due ahead of the email's start.
- Felix's steps have their own rule, AI-19 (below).

**Put back once, then salvaged** (AI-01):
- The first answer is read strictly (`salvage = false`). A failed check becomes a complaint naming the step and what's wrong ("The steps add up to 135 minutes, not the 200 effortMin gives").
- The answer is sent back once, as a call of its own under the cap: the item, Claude's answer as its turn, and "Your answer had a problem: …. Return the whole answer again with only that put right." (`ClaudeEnricher.repair`, `ReadingPrompts.repair`).
- A repair needs 4,000 characters left for the item after the answer, complaint and any photo with its caption. A skipped repair uses no place in the run, daily count or call history.
- Read with salvage, a step whose own dates can't be (a start after its due, or a start or due after the task's) keeps its place and minutes with no dates, going by its task's; the sheet says so (`Enrichment.adjusted`). Whatever still fails is dropped.
- Meanwhile, and if the second answer gives nothing, the first answer read with salvage stands.

**A dropped plan is said.** Steps or blocks not trusted leave `Enrichment.dropped` saying why, and the task is one piece.
- Work tags the task "Claude's plan dropped" and its sheet says why; a notification says so once for that content (`ModelAlerts.dropped`), withdrawn once the task has a plan again or goes. The rules' readings are never dropped.

## Your steps, and Felix's

- Steps you give a task, or Felix gives it with a `Steps` change (`TaskItem.mine.steps`, with who gave them), are laid over the reading's at every merge (`TaskItem.enriched`), their ticks carried by id (`carryMarks`). Taken back, the reading's steps return, ticks kept by name.
- Every step has an id, given as it's stored, and where it came from (`SubStep.origin`: the source, a reading, the rules, you, Felix, your own task's form): a reading's steps are told from yours by it, not by their names. Read again, a step of the same name, at the same place among its name's, keeps its id as well as its tick (`carryMarks`).
- They never pass through a reading: no reading's check or fold touches them, and a reading never replaces them. Your pace doesn't scale them (`TaskItem.yourSteps`, `Calibration.multiplierFor`).
- Felix's steps must add up to the task's minutes, or come with a `Minutes` change for their new total (AI-19, `InstructionAnswers.stepsProblem`); otherwise they're left out, and said. An Anki task's steps are its cards, and can't be given.
- A task with your steps is still read, its reading kept in its `Enrichment`, and your steps stay its steps. Claude is sent them as the task's steps as last planned (`ClaudeEnricher.previous`).
- A task of your own isn't read at all: its steps and minutes are what you gave.

## The rules' reading

`RuleEnricher` reads without a model, always, as the floor; its readings are `by = "rules"`, and never dropped.
- An assignment whose instructions list two or more parts (lines starting "1." or "2)", not a section like "1.2", or a dash or bullet) gets them as steps, sharing its estimate (each at least 5 minutes), titles cut to 60 characters.
- A part that's only learning numbered vocabulary is tagged with its sections.
- An email's kind, estimate, due date and next step come from `EmailRules` at the source (sources.md). A Power Planner task keeps its kind's default estimate.

## When a task is read

`Readings.enrichNow` (`enrich/Readings.kt`). Once the phone sends commands it's the server's alone, the phone's returning at once (`byServer`): run there on its own time after each sync (its quarter-hourly read of Power Planner and Gmail, and each read a phone sends) where any task's reading is out of date, and when a question gets your answer; a rest's end, or Claude switched on or off, waits for the next of those.
On a phone that makes its own calls, `enrich/EnrichWorker.kt` runs it after a sync leaves any task's reading out of date (online, where Claude's to be asked), when Claude is switched on or off, when a question gets your answer, and once Claude can be asked again (its rest over, `EnrichWorker.retryAfter`; a higher cap). A new photo reads its task at once.
- **Out of date** (`Enrichments.stale`): no reading; its content changed (`inputHash`); Claude on and the reading the rules'; Claude off and the reading Claude's (the rules' replaces it); an email read as only to read; or, Claude on, an open task Claude read under older prompts (AC-06).
- **Order** (`Enrichments.NEED`): never read first, then the oldest prompts' readings, each soonest due first. At most 20 calls to Claude a run (`Readings.MAX_MODEL_CALLS`), second asks counted.
- Each task is looked up afresh just ahead of its call, and the reading laid only over the task as read: one that changes during the call is read in the next run. One task is read at a time, whatever's reading it (a sync's run, a rest's retry, the sheet's *Read again*, a photo's): a second run at once waits for the first's answer and finds the task read, so an unchanged task isn't paid for twice; *Read again* still reads it again, as asked.
- **A call that fails** gives the task the rules' reading (one stale by the version alone keeps its own), and leaves Claude alone for the rest of the run; but a request the API won't take leaves only that task to the rules, till its content changes (`ModelState.enrichFailed`).
- **Declined or unreadable** (a refusal, an answer cut off at the token limit, one that still can't be read once put back): the rules' reading is kept under Claude's name and these prompts, so it isn't asked for again till something changes.
- **Read again with Claude** (`Readings.readAgain`) asks for another reading even if the current one is up to date. The task must still be eligible. A remembered bad request for the same input hash prevents another attempt. Changing the source content or another hashed field can make it eligible again. `NoReading` means no replacement was applied and can occur without a call. `NotNow` means Claude is unavailable, resting or at the spending cap. In commands mode the server handles the request and the phone gets the result on a pull.
- A reading that finds new vocabulary sections, or moves a deck task's date, has Anki read again at once where the phone makes the reading; the server's can't reach AnkiDroid, so its deck tasks follow at the phone's next read of Anki.

## The input hash

`Enrichments.inputHash` identifies the source content for deciding when to read again. It uses the first eight bytes of SHA-256 in hex.
- In it: the source; the source's title (not yours, so a rename isn't new content); the text; the class; the source's own deadline (not the overlay's, which would change the hash itself); an email's sender and when its newest message came. A rename alone keeps this identity. The next prompt uses the displayed title, including on a forced reread.
- Only where there are some: attachments, a Teams assignment's links, your answers (AI-10), the photo's hash (AI-23).
- Not in it: your steps, minutes, due date or other overrides, the prompts' version, the time. A change to the decks' topics clears the hash of the assignments it touches (`Syncer`), so they're read again.
- Used for a reading's freshness (`Enrichments.current`), a request the API refused (`enrichFailed`), and whether a total Felix paced still teaches your pace (`TaskItem.pacedTeaches`, learning.md).

## Work done in its lesson (D-196)

A task is lesson work (`TaskItem.inLesson`) where every step still to do was read as done in a lesson (`SubStep.inLesson`), or where you've said so; your word is over the reading's either way (`Mine.inLesson`, D-4). While its date is still ahead (`TaskItem.lessonAhead`):
- **No start-by day** (`StartBy.day`), so it's never late to start and never today's to start (`WeekNote.lateStarts`, `startsToday`), and Felix writes no Start message for it.
- **Felix's lists** leave it out until its day: his morning's "due soon" has it on its day alone, as "done in today's lesson, not homework" (`FelixPrompts.dueSoon`); his note on the week says its day and no day to start by (`WeekNote.ahead`); the chat's list marks it "done in its lesson then, not homework", and his prompt says not to raise it before its day.
- **Work and a task's sheet** say "In class Mon" where a deadline would be (`Format.inClass`); the sheet has a *Lesson work* line with *It's homework*, a quick change of yours with its Undo (`TaskViews.lesson`), on the phone and the website alike.
- **The widget** lists it on its day alone, "in class" where its time would be, and counts it in no day before (`WidgetModel.from`).
- **The calendar** has one event for it, on its day ([calendar.md](calendar.md) §The deadlines' events).

A task with homework among its steps isn't lesson work: it follows the usual rules, the lesson's steps left out of the minutes its start-by day is worked from, each at its share of the task as it stands (`StartBy.lessonLeft`). Its sheet names those steps on the *Lesson work* line, with *It's homework*, so a step read wrongly can be seen and put right.

Steps you or Felix give in place of the reading's are still the lesson's where the reading found every step to be (`TaskItem.enriched`), so lesson work split another way stays lesson work. Where the reading found homework among them, the new steps are homework, as there's no telling which are the lesson's; say so to Felix if some are. Once its date has gone by with it still open, it's overdue like any other.

It's applied as it's read, and said once (`Readings` → `Looks.lessonRead`): a note in the chat in the app's words, about the task, "I've read “…” as work for the lesson on Mon, so it isn't listed as homework before then.", with *It's homework* as its reply. That reply is a turn of the chat, which Felix makes a `Homework` change of. Telling him something else is done in class is an `InLesson` change. Both are changes of an instruction's (`ChangeType`), so Ask Claude takes them too.

A start-by day is also never before the day a task can first be started (`StartBy.canStartFrom`: its source's or its reading's date, yours, or its own), nor after its due day.

## The prompts' version (AC-06)

`ReadingPrompts.VERSION` is 11. Each reading keeps the version of the prompts that made it (`Enrichment.promptVersion`; 1 where none is stored).
- With Claude on, an open task Claude read under an older version is read again once, within the run's 20 calls, the oldest first.
- **Not a task with a step of its reading done** (`partDone`, `core/Enrichment.kt`): newer prompts could give its work as other steps, and a tick goes only to a step of its name, so work done would be listed as still to do. It's read again only when its content changes or you ask.
- Read for such a reason, Claude is told which steps are done: each listed "(N min, done)", to be kept exactly as it is (title and minutes, still in `effortMin`), with only the work left given in the others (AI-08, `ReadingPrompts.describe`).
- If only the prompt version is old, a usable answer replaces the reading. An answered automatic request with no usable replacement keeps the previous reading and stamps it with the current prompt version. A held or failed call, or no call left in this run, leaves the old version for a later eligible run. A forced read with no usable result also leaves the previous reading alone. A remembered bad request still blocks that unchanged input.
- **The version is raised** with any change to a reading's prompt, schema or examples, or to the profile's shape.
- `GoldenPromptsTest` (AR-01) keeps a golden copy of every prompt and schema in `engine/src/test/resources/prompts/`, but the web search's prompt (which `FelixInputsDocTest` holds in [felix-inputs.md](felix-inputs.md)), and fails on any difference, with its diff; `-PupdateGolden=true` writes them again.
- Where an `enrich-*` copy or `profile.txt` differs from HEAD's, the same test fails unless `ReadingPrompts.VERSION` differs from HEAD's too.
- **API schemas.** The API turns a schema into a grammar and refuses one whose grammar is too large. A nullable field adds a union. Unions inside lists weigh most. The chat and instruction readers use empty strings or −1 for missing values there. `SchemaLimitsTest` limits each API schema to 16 unions and two inside a list. `SchemaCompileTest` with `-PcheckSchemas=true` sends those schemas to the API. The PC job schema has a golden copy and separate worker tests ([development.md](../development.md#building-and-testing)).

## Questions (AI-10)

- An Email or Assignment reading may carry the one question that would settle what its text can't (which Friday; whether the test is on the 12th or the 19th), rarely.
- Felix puts it to you when he can (felix.md), and not again within a day for that task (`Looks.queueQuestion`). A newer reading's question takes the place of one waiting; a reading with none takes it away.
- Your reply is read as an instruction on the task, shown the question, and kept with it as its answer (`TaskItem.answers`, the latest five) where it answers it, or where Claude declined it or gave nothing usable, as most replies do answer: one that doesn't is answered in the chat, or, where it made a change, done with as that, and the question waits again (D-19). It's in the input hash, so the task is read again at once, Claude told "The student says: …".

## Quoted deadlines (AI-12)

- The Email job says whether its deadline is the email's own (`deadlineQuoted`): a date it states or clearly implies, or the start of what it's about.
- An email's deadline is real only when quoted, by its reading as it stands: then it's shown as missed once it passes (`TaskItem.realDeadline`, PL-14). A day the email only suggests orders the work but is never overdue: once it has passed, the real deadline behind it holds, or with none the work is undated again (`TaskItem.deadlineAt`). An invite's start is real too, and your own due date always is.
- A quick action with no date of its own (replying, signing up) has none, nor do its blocks: it's undated work.
- A deadline dropped as out of range quotes nothing. The rules' dates are never quoted.

## Photos (AI-23)

- *Add a photo of the work*, on a task Claude reads, keeps one photo with it (`Photos.attachPhoto`: the app's own files, one a task, a new one replacing the last). Its hash is in the input hash, so the task is read again at once. Once the phone sends commands the server reads it, the photo sent there first and kept by its hash (D-148, sync.md §The exchange, *Asked of the server*).
- The photo goes first in the item, Claude told it's the work itself, to estimate and split from, saying in `reason` what it saw (`ReadingPrompts.photo`). Such a reading is `fromPhoto`, and the sheet says "From your photo".
- Photos no task holds are let go when the app starts (`Photos.sweepPhotos`), but for one a chat delete can still undo.
- `Readings` and `Photos` are built like `Focus` (their stores, the clock, the gateway and small callbacks); `ReadingsTest` and `PhotosTest` drive them on temporary stores, Claude's API a stand-in.
- A photo of homework, taken in Work, is read into tasks of your own instead (NF-01, `PhotoTasks`, `PhotoTaskReader`; by the server once the phone sends commands, sync.md §The exchange, *Asked of the server*), at most six from one photo (any past them said under *Left out*), each checked in the form (sources.md) and kept with the photo; or *Attach to an existing task instead* makes it the photo of a task Claude reads, read again with it.

## The request

Each reading is one Messages API call through the Anthropic Java SDK (`ClaudeEnricher.send`):
- model `claude-opus-5-5`, `max_tokens` 16 000 (thinking counts towards it, and a call costs only what it uses), at high effort, as every job is (AC-02, `ModelEffort`);
- two system blocks (`ModelCalls.systemBlocks`): the job's prompt, marked to be cached for an hour (AC-01), then the profile (AI-05, `enrich/Profile.kt`), not cached, as it changes;
- the answer held to the job's schema (`output_config.format`), and the server-side fallback on (`fallbacks: "default"` and its beta header), so a request the model's safety classifiers decline runs on a model the API picks;
- the item cut to 40 000 characters (`Pricing.MAX_INPUT_CHARS`), a 3-minute timeout and two retries.
- A refusal, or an answer cut off at the token limit, is no answer. A fallback's answer is recorded and priced as the model that gave it (BUG-P3-001).
- The profile, whose parts are in [felix-inputs.md](felix-inputs.md) §The profile; its own part at most 2 000 characters, the whole 16 000.

## Web research

Felix's look-ups are a call of their own (`enrich/WebResearcher.kt`, the tool `web_search_20250305`, high effort, no profile sent), never part of the chat's: the search tool beside the chat's answer schema makes a grammar the API refuses as too large. One that searches past its turn isn't carried on, and its answer is kept to 3 000 characters; the rest is in [felix.md](felix.md) §Web research.

## Cost, the cap and rest after failures

`enrich/AiUsage.kt`, `enrich/Failures.kt`, `enrich/ModelHold.kt`, and `enrich/ModelGateway.kt`, which every call goes through (`ModelGateway.call`).
- **Cost** per call from its tokens at list price (`Pricing`): Opus 5.5 at $4 in, $20 out, $0.20 cache reads, and $8 a million written to the cache kept an hour (every system prompt but the web search's, AC-01) or $5 to the five minutes' (a web search's results); an older Opus's $5, $25, $0.50, $10 and $6.25; $0.01 a web search. The writes go by the answer's own breakdown, any it doesn't give at the hour's rate. Counted per calendar month, in US dollars.
- **No cap** unless you set one (`aiMonthlyCapUsd`, D-91). Each API request checks the current month's spend and reserves an estimated $1.35 for itself and each call in flight (`Pricing.WORST_CALL_USD`). A call waits if its reservation would exceed the cap. Media, tools and prices can make actual charges higher. The separate spending alert in D-188 never blocks a call.
- **Input budget.** Task and chat requests allow 40,000 characters including media allowances and captions. A picture reserves 1,100 and a PDF reserves 20,000. Files can take up to three quarters of the budget. This allows one PDF per message. Felix is told which file did not fit and to ask for a separate message. Inline chat photos use at most eight slots within the remaining allowance. The combined files and inline photos can contain up to 20 MiB of raw bytes. The profile, system instructions and schema have separate estimates. Compressed PDF size cannot establish the number of billed tokens.
- **An unusual day is said** (D-188, `core/SpendWatch.kt`): each day's spend and calls are kept 28 days (`ModelState.days`). A day past $3 and three times the middle one of those before it, or 70 calls within an hour, the PC's jobs aside, is said once that day, by the phone's notification and the website's notices. Nothing's held for it.
- A call is counted once it comes back, whatever stopped waiting for it: once sent, it's paid for.
- **Rest after a failure** (AC-04, `Failures.restMs`): busy (429, 529) 5, 15, then 60 minutes as failures come in a row; the server or a timeout 15, then 60; no network none; a request the API won't take none; the key 60; anything else 15.
- A longer `Retry-After` stands, and more than three failures in an hour rest an hour. A failed call sent earlier than one that's gone through brings no rest.
- A rest holds what runs by itself (readings, the morning's message, a reminder's words written ahead, the tidy); what you're waiting for goes through it (the chat, an instruction, a photo of homework), unless the key failed.
- **Key problems** (`KeyProblem`): rejected (401), not allowed (403), no credit (402, a billing error, a 400 about credit). Alerted once a stretch, Setup saying what puts it right; a call that works, or a new key, ends it.
- **The record** (AC-07): the last 100 calls (`ModelState.calls`), each with its job, what it's about, effort, tokens in, out and from the cache, time taken, why it stopped, how it went and its cost; Settings → Claude → *Recent calls*.
- **One client** (`ModelGateway.client`): every reader sends through the one client the key and the endpoint have, made once and again only when either changes, with its job's timeout (`ModelEffort.timeout`: the tidy five minutes; Felix and the morning's look round two; the rest three); `ModelGateway.build` is the one place a client is built.

## Claude's other calls

API jobs go through `ModelGateway.call`. `ModelEffort` sets their timeouts and defaults to high effort. A debug override lasts until restart. The PC worker uses Claude Code under its separate subscription. It selects the configured model and sets no SDK effort.

| Calls | Effort | Spec |
|---|---|---|
| Email, Assignment, Effort | high | this file |
| A photo of homework read as tasks (NF-01) | high | this file, sources.md |
| An instruction | high | felix.md |
| Felix's messages, chat, memory tidy and web research | high | felix.md |
| Mail triage and drafting on the server | high | needs.md |
| The morning's look round (D-197): two calls a morning at most, about 13 cents a morning by three runs on real data | high | felix.md |

## The evaluation set

A small set of your real emails and assignments, each with its right answer, kept in `private/eval/` (git-ignored, never committed). It checks the readings whenever a prompt, a schema or the checks change (IMP-P1-004).
- `EvalSetTest.dump` writes each case's request as the app makes it to `private/eval/prompts/`, addresses redacted. Opus answers them through Claude Code, at no API cost.
- `EvalSetTest.score` puts every answer through `ReadingAnswers.parse`, as the app would, against your labels, into `private/eval/report.md`.
- `EvalRunTest` (AR-02) asks each case of Claude through the real `ClaudeEnricher` instead, a paid call a case, then scores them. It runs only with `-PrunEval=true` and the API key (never printed).
- It stops ahead of a call whose dearest case could pass its budget (`EVAL_BUDGET_USD`, $2 unless set); `-Peffort=` sets the effort for the run.
- The chat has a set of its own (`private/eval-chat/`, never committed): each case a message to Felix on a copy of the phone's state, asked through the Conversation with `FelixHarness` on the real API, rounds included, and scored by its labels (what his rounds brought, words his reply holds, what he made, answered in one call, or just talk). `-PrunEval=chat` runs it, `EVAL_CASES` picks cases by id, and its budget is `EVAL_BUDGET_USD`, $3 unless set, the run stopping once what's left is under twice the dearest case so far.
- Both are skipped where `private/eval/` isn't, so CI never runs them. A case labelled "only to read" is retired, as a starred email never is. The labels are yours to change.
