# The phone and the server

How the phone and the server keep one state (`sync/Replica.kt`, `data/SyncState.kt`, `sync/ReplicaWorker.kt`; D-126). Since the switch (6.0.0, 4 Nov 2026) the two keep in step by commands: each change is sent as it's made, and the server's stores are pulled (§The exchange). Before it, and again after a restore, the phone mirrors: it's the only writer, and sends its stores whole (§What's sent). Unpaired, the phone does all it did before; paired and offline, it works from its own copy (§Offline).

## Pairing

Settings → The website, or the same row on Setup. The website's Phone page shows a six-digit code, which works once, for five minutes; the phone gives it back and is handed a token, kept in the encrypted secrets (`Secret.DeviceToken`) and never written anywhere else. Unpairing lets the token go and forgets what's been sent, so pairing again sends everything; its line stays on the Phone page, to revoke there, though nothing holds its token any more. A store's content stays where it is either way.

## What's sent

WhatsApp's messages are kept in step their own way, by day, and never as a store or a command ([messages.md](messages.md)). The stores the two share are `Stores.MIRRORED`, sent whole as their files hold them while the phone mirrors, and pulled whole once it sends commands (§The exchange): tasks, settings, session, model, anki, learning, log, instructions, chat, school, memory, felix, Gmail's journal (`gmail-writes.json`), its writes still to come among it, so the server takes them over at the switch ([sources.md](sources.md) §Gmail), and what's waiting on you in your mail (`needs.json`, 7.2.0), which the server makes and the phone only pulls ([needs.md](needs.md)). With them:

- each month of the chat's archive, once one has changed, and a month that's gone sent empty, so a chat cleared here is cleared there;
- `calendar-read.json`: the calendar as last read, which the server can't read for itself (`CalendarRead`, from `Sync.calendarRead`).

What's the phone's alone is never sent: the secrets, `runtime.json`, `calendar.json`, `sync.json`, `outbox.json` and `messages.json` (what this phone keeps of WhatsApp, [messages.md](messages.md)).

While mirroring, only what the server doesn't hold goes. Each answer says what it holds, every store by its SHA-256, and `sync.json` keeps that: a store whose hash matches stays home, and a server restored to an older copy is sent what it's lost in the same send. Nothing changed still sends an empty batch, so the server knows the phone is there and the website can say how fresh it is. Each batch says the phone's time zone, as a day is the owner's wherever they are, and its build.

## When

- While mirroring, within a minute of any change to a store the server keeps: a run of changes is one send (`ReplicaWorker.soon`).
- Sending commands, at once as a change is made (`ReplicaWorker.again`), so the website has it in about a second.
- As the app comes to the front (`ReplicaWorker.now`).
- At the end of each 15-minute sync.
- When the server says it's changed, through Firebase (§Told at once): once it applies commands, or when the phone asks to be told.

Each send is WorkManager work, with a network constraint, as Android 15 cuts an app's network seconds after it leaves the screen.

## Offline

Paired and sending commands, the phone works with no network, to an extent (D-127):

- **Reads**: every screen and the widget read the phone's own stores.
- **The timer and the alarms** run from them.
- **Writes**: a task added or finished, a step ticked, the timer started, a setting changed, a check-in answered, each applied here through its owner and kept in the outbox till it can go (§The exchange). A message to Felix waits there too, and is answered once it's gone.
- **Felix and the sources the server reads** need a connection: Claude is asked by the server alone (D-142), and Power Planner and Gmail are read there (D-133). The authenticated state response and Setup view report three optional `keys` flags. They say whether each sign-in is configured. The phone keeps these flags in memory for this pairing and refreshes them on pull or opening Setup. A missing report leaves the server configuration unknown. The phone never substitutes its local key.
- What's waited three hours to go, or a week with no exchange, is said by the bar's mark (§The exchange, *Held up*).

A store is pulled whole, never as a difference: the largest is a few hundred kilobytes, compressed on the way, and only those changed since the last pull come.

## Told at once

W-18 (the server's half in [server.md](server.md) §Devices): the server tells this phone of a change it didn't make, through Firebase Cloud Messaging, and the phone pulls it in seconds rather than at its next 15-minute sync. Only in a build made with the Firebase project's file (D-145): one without it hears at its sync, as before. While the server mirrors it tells nothing, but a phone that asks.

- **Its id.** Firebase registers this phone by its installation id (`sync/PushService.kt`, `onRegistered`), as it does at a start now and then and whenever the id changes; the manifest asks for that (`firebase_messaging_installation_id_enabled`), as Firebase now calls the registration token deprecated. It's kept in `sync.json` (`SyncState.pushId`, version 3) and sent (`POST /api/devices/push`) with the first upload of each process that goes through, and once a pairing, and when it changes, by a send after any on its way (`ReplicaWorker.again`), as one under way may be past it, so a server restored without it hears it again at the next start. One the server doesn't take goes at the next upload, and says nothing on Setup. Unpairing keeps it, as it's this phone's, and pairing again sends it.
- **The word.** An ordinary change sends only `revision`. What's done with it is work of its own (`ReplicaWorker.told`): expedited, as a high-priority message lets a job start at once, and after any exchange on its way, which may have pulled before the change. It exchanges, unless what it said is here already with nothing waiting to go, as a phone that made the change pulled it in the same exchange (`Replica.told`).
- **Other pushes** (`PhonePushes`, `PushService`). `read` gives comma-separated source names for an immediate sync. `storage` and `spend` carry the words of the corresponding alert. These messages never carry a store.
- **Foreground progress**. Before Android 12 an expedited source read and a server sync can overlap. WorkManager uses separate notifications for reading tasks and sending to the website, so either can finish first.
- **From a PC.** `sync-push-test` uploads, the id with it, then asks the server to tell this phone now, and logs what came of it; the message is logged as it's heard ("The server says it's at revision …"); `sync-state` says whether an id is held.

## When it doesn't work

Nothing's lost: what wasn't accepted stays unsent, and goes next time. Setup says why, in `SyncState.lastError`:

- the server can't be reached;
- a 401: it doesn't know this phone, which should pair again;
- a 409: the server needs a newer app (D-138);
- a 503: the box is asleep (D-189), and what wasn't sent waits on the phone till it's woken.

**A store the server refuses.** A store of a newer version than the server can read is left out of the batch's commit, and said in `refused`, and Setup says the server is behind this app; it goes again until it's taken. A release that raises a store's version is installed on the phone before its merge deploys the server, so this lasts only as long as the deploy (D-138).

## Commands

A screen's change is a command (D-140): an action, one owner's operation with its arguments as data (`sync/protocol/Actions.kt`), with an id and the moment it was done (`Command`). `graph.act(FinishOwnTask(id))` makes one and applies it through its owner; no screen calls an owner's change itself, which `ArchitectureTest` holds to. While mirroring that's all it does: what's changed goes to the server whole. Sending commands, the same action is put in the outbox first, and sent (§The exchange).

So that the same command does the same on the phone and the server, each is applied inside a `Replay` of it (`core/Ids.kt`):

- The owners read its moment, not the time it's applied (`ReplayClock`), so one that arrives late says when it happened.
- Every id made on the way is drawn from its own (`Ids.next`, `newStepId`), so both ends make the same ones, and a later command can name them.
- What a change to the settings carries is the fields it touched (`SettingsChanges.changed`), laid over whatever's there when it lands, so a change made elsewhere to any other field stands. `Commands.changeSettings` makes one from a change as a screen writes it.
- `SaveOwnTask` carries the original task's fingerprint for an edit. The owner checks it before replacing that task. Progress follows stable step ids. A missing base permits only creation. Positions serve as consistency checks, never as the source of a tick or timed work.
- Setup marks rejected task drafts for attention. **Review as new** opens the saved fields in a fresh task. Saving adds a separate task and removes just that draft. A retry uses the same new task ID. Cancelling or failing to save leaves the draft in Setup. **Discard draft** requires confirmation. Clearing the list of change notices leaves those drafts intact.
- The phone checks a task save before writing it to the outbox, under the same lock used for pulls and upload snapshots. The owner checks again when writing the task. A locally refused edit stays in the open form.

What's waiting on you is the server's to make, so its commands (`DismissNeed`, `ReopenNeed`, `AskDraft`, `ReadSchoolMail`, 7.2.0) change the phone's copy alone as they're made here, the tap showing at once, and set nothing going: the draft's job and the school's read are queued by the server as it applies them, and what comes of them is pulled ([needs.md](needs.md)). While mirroring, nothing makes or answers one.

What isn't a command, and why: a change that's only of this phone (its pairing, what `calendar.json` holds), one that starts a job rather than changes the state (a sync, a reading), housekeeping that runs by itself (what Felix remembers past its date let go as its page opens), and what asks Claude at your word, which is a route of the server's (§The exchange, *Asked of the server*). What a sync or the focus service finds is a command (§Observations).

## Observations

What only the phone can know (W-24; `sync/protocol/Observations.kt`, 5.13.0), sent as commands of their own kinds once the two keep in step by commands, as a pull takes the server's stores whole and would take back anything the phone wrote outside one. Each is applied on both sides through the same owner, so the phone's screens have it at once, and the server's copy, and the website, have it too. While mirroring, none is made: the stores carry them, whole, as before.

| Command | What the phone saw | Its owner |
|---|---|---|
| `ObserveSources` | Teams and Anki as read, one command a source, Teams' applied before Anki's is read (its homework decks come from Teams' assignments); a read the same as the last sent (once its command's on record) as its status alone, so the record doesn't fill with copies; a failed read's reason. Power Planner and Gmail aren't read on the phone: the server reads them (`Source.SERVERS`) | `Syncer.observe`, then what follows a sync: on the server inside the command, its Claude work on its own time; on the phone once the sync's commands have closed, as some of it waits on what can wait for the command gate |
| `NoteSource` | the Teams widget refusing to sync, where its status shows it | `Syncer.note` |
| `ObserveCalendar` | the calendar as read, as it changes: the server tells Felix of it and can't read it. One that says nothing more than the last sent, by its events and how far it reaches, isn't sent again: when its read began moves with every read, so each read sent the whole calendar, nearly all of the commands on record (6.3.3, `CalendarRead.news`); how far it reaches moves each midnight, so it goes at least once a day, and again after a start, as what was sent is held in the process. Only once it's been read in this process, or can't be read at all (no permission): the nothing a start has before its first read, or a first read that failed, would take the server's last from it (`Sync.calendarKnown`) | the server keeps it (`calendar-read.json`) |
| `AnkiCame`, `AnkiWent`, `AnkiReset` | AnkiDroid come to the front and gone, the decks as read then: the stretch's time as work on the decks' tasks | `AnkiWatch.came`, `went`: the decks are read on the phone, the rest made on both sides |
| `TimerOver` | the timer's zero, heard by its alarm: told once, not again at each pull | `Focus.timerOver` |
| `AttachPhoto` | a photo of a task's work kept with it, the file this phone's | `Photos.keep` |
| `SendMessage`'s `files` (7.6.0) | a message's files by their ids in Files, each sent to `POST /api/files` as it's picked (`BoxFiles.upload`), never through the exchange | `Conversation.send` |
| `AnswerPcAsk` (7.6.0) | your Allow or Deny to what a job on your PC asks, from the chat's card or its notification (D-190): kept only while the ask still waits | `Conversation.answerPcAsk` |
| `SendMessage`'s `photos` (6.8.0) | a message's photos by their hashes, each file sent to `POST /api/chat-photos/<hash>` ahead of it in the same exchange (`Replica.sendChatPhoto`), as a task's photo is; one sent from the website fetched by the phone for its bubble (`Replica.fetchChatPhoto`) | `Conversation.send` |

A chat photo Felix keeps with a task (`keepPhoto`, 6.8.0) is kept by the server, where his answers are made, by its hash: no copy comes down to the phone, which needs none while it sends commands, as the server reads the task. A phone mirroring again would read the task without it, as it holds no file of it; nothing says so.

A command made while another's being applied is made once that closes, as one of its own: the gate it would wait for is that one's.

## The exchange, once the server applies commands

How the two keep in step since the switch (D-141). The server says it applies commands by answering a seed with a 409, and `GET /api/version` by its `mode`; the phone keeps in step this way from its next upload (`SyncState.mode`). The server's half of going over is in [server.md](server.md) §The modes: the phone's last whole seed, the mode set in its transaction and its answer kept under its id.

**The switch** (6.0.0, D-141), the phone's half, made at the owner's word from a PC (`sync-switch`, `AppGraph.switchOver`; there's no button for it): Gmail's worker stopped, and, a minute at most, no write to Gmail, no read of a source, no answer of the chat's, no review, and no task's or instruction's reading under way or begun (`GmailFinishes.quiet`, `Syncer.quiet`, `Conversation.quiet`, `Learning.quiet`, `Readings.quiet`, `Instructions.quiet`, in that order, as a read's own work answers the chat and reads the instructions inside it), as each writes the stores unqueued while mirroring, those that waited going as commands once it's made, or finding the answer, the review or the reading the server's; this phone in step with a server that says it's mirroring; the tasks' photos sent to the box, as one attached while mirroring has no command to take it there; a copy of everything saved first, as a reset's is (`BackupService.switchCopy`, `switch-<date>-<time>-<id>.json`, listed with a reset's copies in Settings → Backup, W-26); then, under the commands' gate, with none let begin unqueued, as mirroring makes them, and those under way finished (one begun meanwhile waits, then is made as things are after it), the phone goes over (`Commands.switching`), so each change from then is a command, and every store's read whole into the last seed (`SwitchSeed`), with when the phone last said its morning and made its review, as each alarm notes its run ahead of it, and when it last ran the check-in's reminder, as its alarm ran it, but one with a try still to come, which the server then runs (`Daily.ranBeforeSwitch`). So that the drain holds every change made while mirroring, each that has a command is made through `Commands` whatever the mode, unqueued while mirroring (a finish of Gmail's and its Undo, the timer's zero, a photo kept, a source's note, a reset); an Import or a reset's copy restored, which has none, holds the sources' lock as the switch does, so the two never meet. A switch once begun is made whole, however long it takes, so what it says is what it did. The seed's kept in `switch-seed.json` (`SyncState.switching`, `sync.json` version 6) till it's answered, so it goes again the same, under its id, before anything else, whatever stops the process (`Replica.switchAgain`), whichever exchange comes first (an upload's, or an Import's, Try again's or Read again's, each of which sends what's waiting first); a task's photo not yet on the box goes ahead of it (one attached as the photos went is in the seed), and one that can't go holds it back till the next sync. Answered, the phone's at the answer's revision, with no pull of everything, and what was made meanwhile goes. A server that can't take it (a store it can't read: deploy it first) leaves the phone mirroring, nothing lost; one gone over already makes the next pull a first one. However the phone comes back to mirroring, then or later, what's its own again is set going (`Replica`'s `mirroringAgain`: Gmail's writes waiting in the journal).

**A first pull** (W-26): a phone that finds the server gone over without its switch (a seed answered 409, the server saying `commands`) keeps what it last sent (`SyncState.firstPull`), and its first pull is refused where it would cost anything (`Replica.firstPullRefused`): a server behind this phone's last seed (`seedRevision`), restored from before it; or a store here that's neither as it was last sent (by its hash) nor as the server has it now (by its JSON), a change the server never took. Refused, nothing's taken, the phone goes on as it is, and Setup says so, with the two ways on, each at your word: the server's copy taken (`Replica.takeServersCopy`, through `AppGraph.takeServersCopy`, a copy of everything here saved first, as a reset's is, to go back to, as a phone that never made the switch saved none; nothing's taken where it can't be, and Setup says so; how a phone installed afresh takes the server's stores too), or back to mirroring once the server is, by its restore steps (`Replica.mirrorAgain`), so the switch can be made again. Only what a pull takes is checked: not the calendar as read, which is the phone's; the chat's archive months are, as one changes here too (a rating of a message in it).

- **A change** is recorded in `outbox.json` before it's applied (`Commands.act`), so it's sent whatever stops the process, and the screens show it at once. It isn't applied a second time at a start: a process stopped part-way may have made some of it, or all, with nothing to say which. The server applies it once, and the pull after a start with commands waiting is of everything, so whatever was left of it goes.
- **A reset** saves and validates any required copy under the command gate before entering the queue. A refusal leaves no command. The queue records the reset and its prepared id together. The phone sends that id in `X-Prepared-Reset`. The server checks its own copy and decides. Until then the phone keeps its data. Settings shows the pending reset or the answer, even after a restart. A reset queued without evidence of local preparation stays put until you check the server receipt and both copies.
- **An upload** sends the queue in order to `POST /api/commands/checked`. Any batch containing `SaveOwnTask`, `UndoProposal`, `StartTimer`, `StopTimer`, `StartSession` or `StopSession` uses `/api/commands/checked-tasks`. A save queued before task fingerprints could be an edit of a deleted task. The phone marks its base unknown. The server can still return the original receipt. Otherwise Setup keeps the draft, even for an apparent creation. An earlier timer button cannot identify the session. The phone keeps the entire batch until the server supports these checks. It never retries through the ordinary route. Each batch fits 32 MiB as sent, including its envelope and separators in UTF-8. Only an answer matching every id in order releases that batch. A failure leaves this batch and the rest queued. A single change too large to send stays first. Setup identifies it for a decision. Check whether it reached the server before letting it go.
- **The minimum revision** (`X-Min-Revision`) covers the last accepted pull, seed and acknowledged commands. It is checked before the server applies a command and again before the phone takes a pull. A server without the checked route leaves commands waiting. An interrupted change, a refusal or a drop asks for everything (`fullPull`, `since=0`) without lowering the minimum. Setup lists dropped changes until cleared.
- **Then a pull**: `GET /api/state?since=` for every store changed since the last, each taken whole (`JsonStore.adopt`). Only with nothing waiting (`Commands.replacing`): a command made since the upload began is already in the stores, and applying it again on top would make it twice, so it goes first, and the pull's asked for again after it. No command is applied while the stores are replaced. A month of the chat's archive that comes empty is a chat cleared elsewhere, and goes here with its copies (`ChatArchiveStore.adopt`). The pull says too which stores a clear or a reset made elsewhere let go of the copies of (`PulledState.letGo`, 5.12.0), each by the revision that let them go: the copies kept here of those go with it (D-94), what's reset being kept in no copy. Once each: `sync.json` keeps the newest acted on (`SyncState.letGoSeen`, version 4), as a pull of everything says every one there's been, and a copy made here since is what a migration that fails is put right from. Going back to mirroring starts it again from none, as a restored server's revisions start again below it.
- A pull follows only an answer. With none, what's waiting may already be on the server, and it mustn't be applied twice over.
- A store newer than this build can read stops the pull whole, and Setup says to install: the stores change together, and half of them new is worse than all of them old.
- A server behind this phone's revision cannot replace anything on the phone. A restored server that passed that revision cannot be distinguished by its number, so keep the restore isolated ([hosting.md](hosting.md)). A switch back to mirroring needs explicit confirmation. Back up both sides, reconcile each pending id and only then select **Back to mirroring** or use `sync-mirror-again`. It requires an empty outbox and confirmation that the server is mirroring. An older commands file with no known revision also waits for a decision. **Take the server's copy** saves a copy first and requires an empty queue.
- A command that throws part-way here is half made as a stopped process's is, and the next pull is of everything (`Replica.pullEverything`).
- The phone's time zone goes with each exchange (`Protocol.ZONE_HEADER`), a command waiting or none, as a seed says it in its body.
- **Held up** (5.14.0): a change waiting three hours or more (`SetupPage.HELD_MS`), by the oldest in the outbox, holds up what's after it and every pull, whatever the cause (a fault, a release's bug, a command nothing can apply, the server gone). The bar's mark says so, and opens Setup (`SetupPage.syncLine`, `attention`); a week with no exchange is said the same way, what's changed on the website not here (`ADRIFT_MS`). Setup shows the change, when it was made and the last try's error, with a way out at your word: *Let it go*, asked first, says it among those the server didn't apply ("Let go at your word") and takes it out of the outbox, and the next pull is of everything, so what it did here goes, as for one the server dropped (`Replica.letGo`).
- **Felix heard as he's pulled** (5.14.0): what he says on the server reaches this phone's chat by a pull, and his notification with it: the messages a pull brings that weren't here before are handed to the outbox (`Replica`'s `heard`, `Outbox.heard`), which sounds for the newest of his that hasn't sounded here, and makes his notification again from the chat either way, so what's been read on the website goes from it. One said here sounded as it was said, and the server's copy of it, the same id from the same command, doesn't again.
- **Asked of the server** (5.14.0): what the phone did itself while mirroring and the server does now. An Import, or a reset's copy restored, goes to `POST /api/backup/import/keep-controls`, after what's waiting has gone, and the pull after is of everything (`Replica.importOnServer`). A reset is a command (`ResetData`), prepared here and decided by the server. The chat's Try again is `POST /api/chat/try-again` (`Replica.askAgainOnServer`), as Claude's the server's (D-142), and a photo of homework taken in Work is read by `POST /api/photos/tasks` (`Replica.readPhotoOnServer`, D-148), what it read checked in the form as the phone's own reading is, its answer waited for as long as Claude's call there may take and a minute over (`Replica.PHOTO_WAIT_MS`, a wire of its own); a refusal says why in the server's words. Each is made off the thread that asks, a screen's being the main one. From 5.16.0 (D-148): a task's photo goes to `POST /api/task-photos/<hash>` ahead of the waiting `AttachPhoto` that keeps it, in the same exchange (`Replica.sendTaskPhoto`), so the server's reading of the task has it, kept there by its hash and read by it (`ClaudeEnricher.photoFile`), one that can't go holding the commands back, said on Setup, and one whose file here has another photo in it since not sent; *Read again with Claude* is `POST /api/tasks/<id>/read-again` (`Replica.readAgainOnServer`), after what's waiting has gone, so the server reads the task as the sheet shows it, begun there on its own time, its reading coming as it's pulled, the button there whenever Claude can be asked, here or by the server (`AppGraph.claudeAskable`); and Felix's `sync` act, his answers being the server's, reads there what the server reads, and asks the phone, through Firebase (a `read` message of its own, `PhonePushes.askToRead`), for what only it reads, the phone reading it at once (`PushService`), and the Teams widget asked to sync where its chat's on screen; where no phone can be reached, his line says it wasn't asked.

An answer lost on the way does no harm: the retry's id is one the server's seen, and it answers as it did the first time, applying nothing, but for what only the first answer carried (`Outcome.undo`, `Outcome.said`).

## Stale commands

The server applies commands in the order they arrive, and the owners are the conflict policy, as they are when a sync and a tap race on the phone (D-140). A command that can't apply to the state as it now is, is dropped, with its reason (`Action.stale`), and nothing of it is applied.

| Command | Stale when | Said |
|---|---|---|
| `FinishOwnTask`, `ReopenOwnTask`, `DeleteOwnTask`, `TickBlock`, `AddNote`, `AttachPhoto` | its task has gone | That task had gone |
| `StartTimer`, `StopTimer` | an old command with no way to identify the session | An earlier Start couldn't identify the session. Check the timer and start it again if needed. (a Stop's likewise) |
| `AddOwnChange` | the task it's about has gone, or a due or start change has no date | That task had gone, or That needs a date |
| `StartSession`, `StopSession` | the session shown has changed, or the task to start has gone | The timer, task or step has changed. Check it before trying again. (or That task had gone) |
| `SaveOwnTask` | invalid fields, missing base for an edit, task changed or removed, or inconsistent step ids | the form's error or a request to review the task. The phone keeps rejected offline drafts in its outbox |
| `ChangeSettings` | a value the screen wouldn't take (`SettingsLimits`), or the settings' `version` | what's wrong with it |
| `RecordCheckIn` | a feeling off the scale, or a week that can't be read, as one in a backup would stop every backup after it | what's wrong with it |
| `ForgetCalibration` | it isn't one that can be forgotten now | That's nothing it's learned now |
| any other | never: its owner takes a stale call as it does today, doing nothing | |

A client that hears only the outcome is told what takes a command back, where only its owner's answer can say (`Action.undoing`, `Outcome.undo`): Mark answered's Undo needs the moment the server marked it, which the website has no other way to know. It's told what came of one that went through in the same way (`Action.said`, `Outcome.said`): a tidy's Undo says whether what's remembered went back, and a reset says where its copy is.

A retry with the same id gets the original state and revision, even after the server prunes the command. The result text goes with the command after 90 days. Mark answered's Undo on a retry lasts only for the rest of its original six seconds (`undoForMs`). Clearing history removes the corresponding details. A queued phone command over 90 days old with no receipt needs reconciliation before it can leave the queue. All three command routes refuse it. Older phones may report that an update is needed. Preserve the outbox and check the original effect before releasing it with a phone that supports reconciliation. The server stamps website actions with its own time.

A command that ran and came to nothing is `refused`, by what its owner answered (`Action.refused`), not dropped: whatever it did stands, and it isn't a change lost, so Setup doesn't list it, your screen having said what came of it, but for a task's save, whose draft it keeps (§Commands). The pull after one is of everything all the same, as it may have gone otherwise on the phone:

| Command | Said |
|---|---|
| `AddNote`, `UndoAct`, `UndoMemory`, `ResetData` | what its owner said |
| `TickBlock` | That step has changed |
| `StartSession`, `StopSession` | The timer, task or step has changed. Check it before trying again. |
| `RecordCheckIn` | That week's check-in is done |
| `ApplyInstruction` | It couldn't be applied |
| `FinishGmail` | That email can't be finished now |
| `DismissNeed` | That's no longer waiting on you |
| `ReopenNeed` | That can't be brought back now |
| `AskDraft` | A draft can't be written for that now |
| `SaveOwnTask` | This task changed or was removed. Your draft is still here. Check the latest task before editing again. |
| `RereadInstruction`, `Remember` | what its owner said |
| `AnswerPcAsk` | That request is no longer waiting |

A command's moment is the server's where a client's clock would decide something (`CommandApplier.stamped`): the website's is always the moment it lands, as it has no queue to send late and a browser can say anything, and a phone's may be earlier but never later, so neither can say a moment that hasn't come.

## Testing

`ReplicaTest`, on temporary stores and a stand-in server, the id Firebase reaches the phone by among it; `SyncHarnessTest` in `:server`, a real applier over a real database and two phones on stores of their own, a wire between them that can be cut or lose an answer; `CommandApplierTest`. From a PC, on the phone (`adb reverse`, then these debug commands): `sync-server` with `url`, a test server's address (`http://127.0.0.1:<port>`, the one address `res/xml/network_security.xml` allows in plain HTTP), `sync-pair` with `code`, `sync-send`, `sync-state` and `sync-push-test`.
