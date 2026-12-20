# Storage and backups

How the app keeps its state: JSON files in its own storage, one a concern, and the secrets in one encrypted file. What happens to a file that can't be read, the daily backup and restoring it, the resets, and the commands for testing from a PC.
Off the phone is, once paired, the owner's server, which holds the state once the phone sends commands, the phone's files then a copy of it ([sync.md](sync.md)); the server's own copies are its stream to R2 and its nightly file in B2 ([hosting.md](hosting.md) §The copies).

## The stores

`data/JsonStore.kt` is one piece of the app's state kept in a JSON file and shared as a `StateFlow` by everything in the app's one process: the sync, the focus service, the widget and the screens. `data/Stores.kt` makes one of each, and the secrets, and `AppGraph` makes it first.
- `JsonStore.update` makes changes one at a time and writes only when something changed: to `<name>.tmp`, then renamed over the file, so a crash mid-write can't leave half a file (`FileBackend`, §The store backend; a row on the server).
- Each store is written whole at every change.
- Unknown keys are ignored and defaults written (`JsonStore.json`).
- **Every store has a version** (its state's `version`, D-94; a file without one is version 1), and a change to its shape is a migration (`data/Migration.kt`): run on the file's JSON as the store loads, before it's decoded, one version a step, the new shape then written. The file it came from is kept beside it as `<name>.v<from>`, let go a week later at a start that gets that far (`Stores.letGoOfOldShapes`); a chat archive's month's too. *Clear the chat* takes the copies kept of what it clears, older shapes' and unreadable ones' alike: the window's and the archive months' (`ChatArchiveStore.clear`). Each reset takes those of every store it clears whole, as `Stores.all` lists them (`Kept.clears`, `Stores.letGoOfCopies`): not `settings.json`'s, as a memory reset clears only what they say about you, and its copies hold the rest. A copy that can't be deleted is emptied (`JsonStore.letGoOfCopies`, D-94).
- A file of a newer version than the build, which it can't read, is set aside as one that can't be read (below); what reads of it is kept in this build's shape.
- Fields that move from one store's file to another's are moved by `Stores` at start, before any store is read (`Move`, `Stores.MOVES`): the new file written first, then the old trimmed. Four have (Felix's records into the chat, 4.0.0; your values onto the tasks, and the runtime split by owner, 4.0.13; the pairs that aren't the same work, 4.13.0), and the chat archive's split from one file into a file a month runs with them (`ChatArchiveStore.SPLIT`, below), each in [data-and-migrations.md](../plan_v4/data-and-migrations.md) §The shapes, release by release. Each writes the new file first, leaves one a start before wrote as it is, and sets aside, never writes over, a file it can't read.
- Two files no store reads now, `protection.json` and `device.json`, are deleted with their copies at the start that finds either holding anything (`Stores.GONE`). The server keeps a deleted store as `{}`, so a start after lets nothing go and takes no revision for them.
- `Stores.all` says, store by store, what a backup keeps of it (or why nothing) and which resets change it, so none can be added and left out of either; `Stores.replace`, called by the backup service alone, is one way round a store's owner, and a pull from the server (`JsonStore.adopt`, by `sync/Replica`) the other.
- A failed write is logged; the app carries on.

## The store backend

`JsonStore` keeps its text through a `StoreBackend` (`data/StoreBackend.kt`): a store's text read and written whole, with its version, the stores listed, and the copies that outlast a change (an older shape's text kept, a copy set aside as unreadable, the copies let go, the old shapes let go). `FileBackend` is the phone's, the files as this page has them (`.tmp` and a rename, `.v<n>`, `.unreadable-<when>`). `SqliteBackend` is the server's ([server.md](server.md) §The state): it writes `stores` and `store_history` in the transaction it's in, and a row of `store_history` is its copy, so keeping a shape writes nothing more, as the row before the migration's is there; setting one aside adds a row with the cause `unreadable`; letting go deletes the store's rows, which a clear or a reset asks for (D-94). Everything above the backend (the `StateFlow`, the version check, the migrations run on the text before it's decoded) is the same on both, so a store has one shape, one version and one set of migrations wherever it's held.

## The files

Under the app's `files/` folder:

| File | What it holds |
|---|---|
| `tasks.json` | `TaskState`: the weeks of weekly work you've deleted (`weeksDeleted`, D-124, kept in a backup too, from either side on a restore), and the pairs you've said aren't the same work (`notSame`, in a backup likewise; version 5, `data/NotSameMigration.kt`, 4.13.0); an empty timetable held back while the last one is kept (`emptyTimetable`, D-165, not in a backup, as the timetable isn't; version 6, `data/EmptyTimetableMigration.kt`, 6.11.0); every task, open or finished (one its source stops listing, a fortnight once it's finished; yours till you delete it), with its text, steps (each with an id and where it came from) and readings, and your values over it, each with who set it (`TaskItem.mine`); one finished a fortnight ago keeps its record alone (`Merge.trimmed`, C-Q3); each source's last read; the day's Anki quota deck and the decks' topics; completions not yet recorded; Power Planner's timetable; version 9 assigns distinct ids to legacy rows with missing or duplicate step ids (`TaskEditMigration`). |
| `settings.json` | `Settings`: your profile and classes, how you write emails (`mailVoice`, D-179), Felix and who he leaves alone (`felixLeaves`, D-184), Claude, the sources (Anki's textbook, Teams' syncs, Gmail's finishes), calendars, the blocklists, and the briefing's and check-in's times; version 10 |
| `runtime.json` | `RuntimeState`: what has no owner of its own: the day's notification counts, held notifications, when each daily job last ran and its retries, the Teams sync's state, when the last backup was made, and the files that couldn't be read |
| `session.json` | `SessionState`, Focus's: the timer on a task or a step (D-112), running or stopped by hand; not backed up, as a running timer is this phone's moment; version 7 with an ID for each session |
| `outbox.json` | `OutboxState` version 8 holds waiting commands including session controls, the id of a prepared reset, the latest reset result and rejected task drafts on this phone. In no backup, cleared by no reset. |
| `sync.json` | `SyncState` version 7. The phone's pairing, server address, Firebase id, accepted hashes and revisions, full pull request, pending reconciliation and last result. The switch's seed stays beside it in `switch-seed.json` until answered. `parentCodeSent` preserves an older local marker across saves. Pairing again or returning to mirror mode clears it. The marker stays on this phone. In no backup, cleared by no reset. |
| `model.json` | `ModelState`, the gateway's: Claude's month and last 100 calls, the readings the API refused, the alerts already given; each day's spend and calls for 28 days, and the last alert of an unusual one (D-188); version 3 |
| `anki.json` | `AnkiState`, the Anki watch's (`block/AnkiWatch.kt`): AnkiDroid's readings, and since when it's been in front |
| `learning.json` | `LearningState`: the calibration ([learning.md](learning.md)) |
| `log.json` | `ActivityLog`: completions; focus sessions' minutes (D-175); what you've told Felix of your pace (`paces`, D-186); check-ins; each week's record, with the week's tidy of what Felix remembers; each week's totals ([privacy.md](privacy.md)); version 7 |
| `instructions.json` | `InstructionState`: your changes, each with its words, what it's about, its reading and its state, a rule of weekly work among them (D-124) |
| `memory.json` | `MemoryState`: what Felix remembers ([felix.md](felix.md)); version 2 (`data/MemoryMigration.kt`: a fact's and a rule's until and a fact's task, a file from before read as it is), which stepped `chat.json`, the archive's months and `log.json` on with it, as their memory edits and tidies hold them; what's run out let go of where it's read and each morning ([felix.md](felix.md)) |
| `felix.json` | `FelixStore`, the Conversation's (4.1.0): Felix's notes, on a task or standing for every task a scope matches, and your reminders, each with what's become of it (sent, snoozed, done, cancelled) and his words written ahead for it; a deleted note and a cancelled reminder kept while their act's Undo can bring them back, the rest a month once done, pruned each morning ([felix.md](felix.md)); version 5 |
| `gmail-writes.json` | `GmailWriteStore`, `GmailFinishes`' (4.3.0, D-106): each write to Gmail an email finished here makes, journaled before it's made, with which of the conversation was starred and in the inbox before it (by Gmail's message ids) and each command's success; and its Undo's, after the grace. Kept as a receipt while its Undo can stand (30 days, or till a read finds its email starred again), one given up till it's sorted, taken back or finished again, and one an Undo still to make takes back till that's made. The receipts of writes made go in a backup; a write still to make doesn't (this hour's, made where the journal's kept: restored later it would be made again), nor one given up (this phone's to sort); no reset clears it |
| `needs.json` | `NeedsState`, `Needs`' (7.2.0, D-178): what's waiting on you in your mail and your WhatsApp chats (D-183), a conversation an item, open or closed within 30 days, a draft's words with its item; which conversations have been judged; how Gmail, the school's mail and the chats were last read; whether the PC's worker is there ([needs.md](needs.md)). The server makes it and the phone pulls it. In no backup, as it's read again from the mail, as a source's tasks are; cleared by no reset; the dates a reading found in your mail (`dates`, D-198); version 3 (`data/MailDatesMigration.kt`, 7.10.1, nothing migrated) |
| `messages.json` | `MessagesState`, `Messages`' (7.3.0, D-180): whether WhatsApp's read; what this phone has heard from it that no backup has yet; the chats by name and their notifications' tags; the last backup read, and what the server said it holds ([messages.md](messages.md)). This phone's alone. In no backup, as WhatsApp's own gives it back (Q203); cleared by its own reset and by *Everything learned* |
| `chat.json` | `ChatState`: the chat's live window (every message of yours and Felix's, the newest 200 or those of the last 14 days, whichever keeps more, and every one of his unread), where you'd read up to, and Felix's state (his next check, what waits to be asked, the check-in's answers so far, what's come for him to say, and what the PC found for him in the school's mail); a message's files on the box by their IDs, names, sizes and media types (D-191), and what a job on your PC asked and did (D-190); version 22 holds the task fingerprint for Undo, the archive's months at 21; each version before is in [data-and-migrations.md](../plan_v4/data-and-migrations.md) §The shapes, release by release |
| `chat-archive-<yyyy-MM>.json` | `ChatArchive`, a month's each (`ChatArchiveStore`, by each message's time in UTC): the chat's messages past its window, oldest first, kept for you; none is sent to him but one a reply of yours quotes (its first 300 characters). Each month's file is read only when it's wanted, never at start: the window's move into it, scrolling back (the newest months, as far as the pages go), a reply to one of its messages, a backup, a restore, a reset and the export. As a whole it's `chat-archive.json` still, one part of a backup. 4.0.0 to 4.0.3 kept it in that one file, split into its months at 4.0.4's first start, in the shape its months have then (`ChatArchiveStore.SPLIT`; one that can't be read is set aside and said as any store's file, what can be kept of it split); a move made again after a stop keeps the window's copy, the newer; a clear waits for a month being read, as a month's first read can write it again in this build's shape ([felix.md](felix.md)) |
| `school.json` | `SchoolCalendar`: days with no school, and half-days |
| `calendar.json` | `CalendarState`, CalendarWriter's: fingerprints of the event versions the app wrote to the calendar, the last 2 000, so a stray copy is told from an event of yours; the calendar the deadlines are in; and the calendars whose events of the app's are still to be taken out ([calendar.md](calendar.md)); not backed up, as what this phone wrote to its calendars means nothing to another's; version 5 |
| `secrets.bin` | The credentials and keys, encrypted (`data/SecretStore.kt`, [privacy.md](privacy.md)) |

Beside them:
- `photos/`: a photo of the work for a task, one a task, let go once no task holds it (AI-23); a photo sent in the chat (`chat-<hash>.jpg`), let go once its message is answered, or 14 days from when it was sent where it's kept, or as its message goes; never backed up, as only its hash is in `chat.json`;
- `crashes/`: the last three crashes (`data/Crashes.kt`, AR-06), the newest in Settings → Claude;
- `backups/`: a reset's copy, or the switch's (`switch-<date>-<time>-<id>.json`, 6.0.0, W-26), where `Documents` can't be written;
- `switch-seed.json`: the switch's last seed, every store whole, from going over till the server's answer, sent again the same till then;
- `<name>.unreadable-<when>`: copies of files that couldn't be read (below);
- `<name>.v<n>`: the file a migration came from, kept a week (above), a month of the chat's archive's among them (`chat-archive-<yyyy-MM>.json.v<n>`);
- the debug commands' files: `credentials.import` (only until it's imported), `ai-prompts.json`, `chat-context.txt` and `chat-turns.txt`.

The cache holds the record exported from Stats to share (PL-11) and WhatsApp's backup while it's read (`whatsapp/`, [messages.md](messages.md)), the camera's last shot of each kind (`photos/`), and the photos waiting to go with your next message (`chat-draft/`). Where the picker gives no size, `files/BoxFiles.kt` stages the file in the cache so the server knows the length before the upload starts. Reading stops at the first byte past 200 MB. Chat and Files share a limit of two concurrent uploads. Files sends a selection in order. A list refresh leaves a transfer error visible until dismissed.

## A file that can't be read

A store's file that can't be read whole (IMP-P1-003, `JsonStore.load`):
- keeps each top-level field that still reads on its own, the rest from its defaults, so an update that can't read one field loses only that field (`JsonStore.salvage`);
- is copied aside as `<name>.unreadable-<yyyyMMdd-HHmmss>`, the newest three of each kept, the one just made always among them (`JsonStore.setAside`);
- sets `JsonStore.problem`.

`AppGraph` puts every problem `Stores` reports on record (`RuntimeState.unreadable`) ahead of anything else, and only then has each store write what it kept over the bad file (`Stores.keepRecovered`). A file that's migrated and then doesn't read whole is recovered from its new shape. A start cut short in between finds the file again, and says so again.
Setup and Settings → Backup say what happened, and where the copy is while it's there (a clear or a reset takes the copies of what it clears, and a file set aside again keeps only its newest three: `Unreadable.says`, `Stores.holds`), until you tap *Got it* (`AppGraph.forgetUnreadable`).

Secrets that can't be decrypted are told apart from none saved (`SecretStore`): the keystore is tried three times, and the file is left where it is with a copy beside it, so a keystore that comes back reads it all at the next start. Meanwhile Setup asks for the credentials again.

## Backups

`data/Backup.kt` (`Backup`, format 12, `Backups.encode`) holds what the sources can't give back, with the version of each store its parts come from (`Backup.versions`):
- the settings, the activity log, the calibration, and Claude's month;
- your changes in use, your own tasks, the school calendar, what Felix remembers, the chat with Felix's state, and his notes and reminders; the receipts of writes made to Gmail, merged back by id in the order they were made; the weeks of weekly work you've deleted; and the pairs you've said aren't the same work, a pair said on either side standing;
- the chat's earlier messages, while the backup fits what Import reads (8 MB): past that, the oldest are left out first, as many as it takes, and Settings → Backup says how many (`Backups.fitted`).

Never the passwords or keys, nor the sources' tasks, which the next sync reads again; nor what only this phone knows of them (their steps' ticks, the minutes worked, your answers to Felix's questions), so restored onto an empty phone they come back from their sources without it. Keeping that by each task's id, laid on it when its source lists it again (never the task whole, which the next sync would close as gone), is planned for later ([plan_v4/README.md](../plan_v4/README.md) §After the plan).

A backup that's more than Import reads even with all the chat's earlier messages left out couldn't be restored, so it isn't kept as one (`BackupService.tooBig`): the nightly isn't written (nor tried again that day, as it would be as big) and the older ones stay, Settings → Backup says so, and Export refuses it, the empty file the picker made for it deleted. The nightly is refused the same way where Import would refuse it (`BackupService.unrestorable`, checked as Import checks it): neither written nor pruned for, and said. Export still saves such a file, saying Import would refuse it as it stands and why, so what the app keeps can still leave the phone should Import's check be wrong.

A quick change to a task accepts the same dates when edited and restored. Interpreted instructions keep their reading limits of 730 days before and 400 days after the instruction. The backup date does not move those limits. Task estimates stop at 3,600 minutes. Accumulated timer and step minutes can exceed the estimate. Negative totals and totals that could overflow with another session are refused.

**Each day** (AR-07): `data/BackupWorker.kt`, a daily job, writes all of it to `Documents/Decrastination/decrastination-<date>.json` (`data/BackupService.kt`, `BackupService.backupNow`).
- It goes through MediaStore (`data/BackupFolder.kt`, Android 10 and later), with no folder to pick and no permission, and outlasts clearing the app's data.
- It publishes one new row and checks the bytes read back against those sent before retiring that day's previous file. If renaming fails, the verified copy stays under its numbered name. Only a verified backup under the expected name advances the time in Settings → Backup and prunes to the newest 14. A failed write is retried up to three times. A backup too big to restore, or one Import would refuse, isn't written.

**Export** writes the same to a file you choose, and **Import** reads one back (Settings → Backup, or Setup).
Off the phone, the server writes the same file each night to B2 ([server.md](server.md) §Jobs); beyond that a copy is yours to make: a sync app mirroring the folder, or Export. Android's own backup is off (`allowBackup` false; the extraction rules exclude everything).

## Restoring

`BackupService.importBackup` restores nothing from a file that isn't one of this app's, is a newer format, carries a store newer than this build's (a store it doesn't carry, as `anki.json`, may be newer), has a part its store's migrations can't bring to this build's shape (a step missing, or a migration failing on it), is over 8 MB, or holds what the app never writes (`Backups.problem`: a setting out of the screen's range, negative minutes, a review's week that can't be read, a learned figure out of bounds, a write to Gmail by ids that aren't Gmail's, and so on). A backup's parts from a store of an older version are brought to this build's shape first, by that store's migrations (`Backups.decode`). Otherwise:
- The settings keep the current Claude switch, monthly spending cap, key choice and calendar ids. If the saved switch or cap differs, review both values after importing. **Keep current** leaves both alone. **Restore both** applies the pair through the normal switches, asking about any work in progress before stopping Claude (D-200). This applies to reset copies too.
- your changes in use come back as applying each here would (one that would make tasks wait for each other in a circle stays unclear, saying so), and those not in use (a reset's copy holds them: one being read, or left unclear) as they were, one being read read when Claude can be asked; your own tasks not here are added, with your changes laid over them again;
- the school calendar is merged; what's remembered is merged by topic and words, this phone's winning, after the chat (below), what's run out on either side let go of first (D-103); the chat comes back whole only where this phone's is empty, its earlier messages and Felix's state with it; into a chat that isn't, his own messages it hasn't come back by id, with your replies to them, as the log's records of them were merged before 4.0.0, those read there read here as far as that goes without passing one of his unread here; into either, none of your messages still waiting for an answer, or for its Try again: either would be sent, words from then, as the chat opens or with your next words (his turn takes yours that come one after another together), so they're left out, the restore saying how many, the backup file still holding them;
- Felix's state otherwise comes back where this phone has none; his notes and reminders it hasn't come back by id, this phone's winning, within what the app keeps (50 reminders still to come, ten notes a task, twenty standing), the rest left out and said; one still to come whose time has gone by comes at once, late (`Backups.mergedFelix`); one on a source's task not read yet (a restore before the first sync) waits for that source's read rather than being let go, and a note on one stays (`TaskItem.goneSince`);
- a backup from before the chat held Felix's messages (format 6) has his records and state moved into its chat as it's read, as the phone's files were;
- the log is merged with nothing doubled, this phone's winning; the calibration is the backup's; Claude's month takes the higher of each count;
- a week deleted on either side stays gone. A deletion that conflicts with edits, recorded work or a current timer stops the import for review. A week already here keeps its edits even with no minutes worked. Only an untouched week made by this import's rules can give way to the saved task. Pairs marked as different work stand from either side.
- the reminders' alarms are set again, and the calendar read again.

It then says what came back, and what was left out.

**On the server** the same service, the same file. The website's Backup page downloads one (`GET /backup`), read between commands and seeds so neither is half in it, and once the server applies commands takes one in (`POST /backup/import/keep-controls`): all of it or none, one revision, no command let in between (`CommandApplier.alone`), which the phone's Import, a store at a time, isn't. Each store's text from before is in `store_history` for 30 days, every one for a day and then one an hour (D-151). The receipts of writes to Gmail are the server's from 5.15.0, as its journal's mirrored and its writes the server's once the phone sends commands.

**The phone's Import once it sends commands** (5.14.0, D-146): an Import here alone would go at the next pull, so the phone's Import, and a reset's copy restored from Settings → Backup, go to the server (`POST /backup/import/keep-controls`), after what's waiting has gone, and the pull after is of everything. A reset is a command (`ResetData`), prepared here before the server decides, as below.

## Resets

Settings → Reset (LR-08, `BackupService.reset`) clears one part, after saving a copy of everything but WhatsApp's messages as `reset-<date>-<time>-<id>.json` in `Documents/Decrastination` (in the app's own `backups/` where that can't be written, which Settings → Backup restores from). Where the chat goes and that copy has no room for its earliest messages (past 8 MB), they're kept whole beside it as `chat-archive-<date>-<time>-<id>.json`, so none is lost; it isn't a backup to import. Restored, a copy leaves out your messages still waiting for an answer, as any restore does (above): the copy holds them, but one kept in the app's own files can't be opened on the phone. A copy over 8 MB even without them couldn't be read back, so then nothing is reset; nor where Import would refuse the copy (something in it the app never writes), checked as Import checks it.

Each reset and switch uses a fresh random id shared with its archive. The archive is saved before the file Import reads. Only complete files appear in the restore list. Older names without the id still restore.

In commands mode the phone prepares its copy first. The server must also save its own copy before accepting the reset. Settings → Reset shows the request as pending until the server answers and reports a refusal. An older unverified reset is held in Setup for reconciliation. While mirroring, the phone decides locally.
Nothing goes until its copy is saved. What the copy holds is what goes: what lands while it's made and saved (an answer of Felix's to a call in flight, a completion, a note, a fact) is in no copy, so it stays, record by record (a week's totals by their week, as they're rewritten in place), rather than being erased unrecoverably. None touches Claude's key or the sources.

| Reset | What goes |
|---|---|
| Stats | The record (completions, focus sessions' minutes, what you've told Felix of your pace, the weeks' records, check-ins and the weeks' totals), and the whole calibration; Felix's messages stay |
| What the app has learned | The calibration, learned afresh from now; the decks' seconds a card from AnkiDroid's last readings, at its next visit |
| What Felix remembers | His facts and standing instructions, and your profile lines |
| The chat and Felix's history | The chat and its earlier messages, Felix's among them, what he's waiting to say, and his notes and reminders (Q12: A) |
| Your changes | Every change, in use or not (one still being read or left unclear among them); the copy saved first holds every one, and its restore brings back those not in use as they were |
| WhatsApp's messages | Every message the server holds and, reset on the phone, what's heard there; no copy is saved first, as WhatsApp's own backup has them. While the phone reads WhatsApp they're filled in again at its next sync ([messages.md](messages.md)) |
| Everything learned | All of these |

Each asks first, naming what goes, your changes listed. A reset's copy is never pruned: import it to undo the reset.

On the server a reset is a command (`ResetData`, sent from the Backup page), so a retry resets once, it's all of it or none, and it takes a review out at the time with it (LR-08), as on the phone. The copy goes to `reset-copies/` beside the database, which the Backup page restores from, and on to B2 on its own time, as a send can take minutes that a reset mustn't wait: there it's let go by the bucket's lifecycle rule, as the nightly files are. On the box it's never pruned, but `reset-copies/` isn't in Litestream's stream.

## Commands from a PC

`debug/CommandActivity.kt` runs commands for setting up and testing over adb, each logged to `adb logcat -s Decrastination`:

```
adb shell am start -n com.thomaswcode.decrastination/.debug.Command --es cmd <name> [--es|--ei|--ez <key> <value> …]
```

The alias `.debug.Command` needs the `DUMP` permission, which the adb shell holds and no ordinary app can; the activity itself isn't exported.
On a debug build the menu's *Debug* page (AR-03) has a button for each command that takes nothing (`CommandActivity.PLAIN`: `sync`, `enrich`, `briefing`, `review`, `calendar`, `backup-now`).

**Setting up and reading**
- `import-credentials`: moves `files/credentials.import` (written there by `scripts/load_credentials.py`) into the encrypted store, then deletes it; values are never logged.
- `sync` [`--es sources teams,gmail`]; `state` (each source's status, every task, which secrets are set and the journal of writes to Gmail); `anki-counts`; `open --es task <id>`.

**The calendar**
- `calendar` refreshes the read and reports the event count, latest start day and read permission. Other calendar commands are `calendar-written` (the app's events still in the calendar picked); `calendar-sync`; `calendar-pick --es name <calendar>`.

**Test hooks**
- `offer-teams-sync` (the countdown banner now, whatever the rules).
- `clean-up`: this app's notifications, a delayed Teams sync, and reviews run at any time but Sunday evening.

**Claude and readings**
- `enrich`; `enrich-task --es task <id>`; `ai-prompts --ei count <n>` writes approximate previews to `files/ai-prompts.json`. It uses the default year and omits the profile, previous steps, deck topics, photos and final size limits. The file may contain real task text. Keep any pull in `private/` and delete the phone copy.
- `ai-check --es base http://127.0.0.1:8089` checks transport with a dummy key. Run `python scripts/claude_stub.py` on the PC and `adb reverse tcp:8089 tcp:8089` first. Keep this endpoint local because the client can send real task text. The log names attempted and skipped readers. Email, Assignment and Effort each need a matching task. Chat, Felix, Instruction, Tidy, PhotoToTask and Research use examples. Reply, Mail, Draft and LookRound are outside this check. The stub returns `{}` as the model's text. A successful exchange does not validate a schema or a useful answer. Stop the stub and run `adb reverse --remove tcp:8089` afterwards. Test the stub with `python -m unittest discover -s scripts -p test_claude_stub.py`.
- `ai-endpoint --es base <url>` and `ai-effort --es job <job> --es level <low|medium|high|none>`, both till the app restarts. The debug command still accepts `Reply`, a job name in old call records. No current call uses it. Settings lists only active jobs.

**The chat, Felix and instructions**
- `chat-ask --es text "<words>"` (a paid call; with `--es replyTo <message id>`, a reply to that message, routed as any reply is: a question of his answered as one, with no call but a reading's question's, an instruction Claude reads, a paid call too); `chat-context` (writes `files/chat-context.txt`, and the turns your newest message was sent with, a reply's quote among them, to `files/chat-turns.txt`); `chat-card --es do <apply|undo>`; `chat-clear`.
- `felix` (his state, his last messages, and his notes and reminders); `felix-check`; `felix-say --es reason <reason>` (a paid call); `memory`; `memory-tidy` (a paid call).
- `instruction --es text "<words>"` [`--es task <id>`, `--es event <key>` or `--es day <YYYY-MM-DD>`]; `instructions`; `instruction-discard --es id <id|all>`; `instruction-delete --es id <id>` (one applied taken back, as *Take back* does; one not applied discarded).

**Tasks, settings and the week**
- `own-add --es title "<name>"` [`--es due <YYYY-MM-DDTHH:MM>`, `--ei minutes <n>`, `--es kind <kind>`]; `own-done`, `own-reopen` and `own-delete --es task <id>`.
- `forget-task --es task own:<id>` (a test's task of your own, with its completions and its "how was it?" questions); `quick-minutes --es task <id> --ei minutes <n>` (0 takes it back).
- `setting --es name <field> --es value <value>` (one Felix may change); `gmail-finishes --ez on <true|false>` (finishing emails in Gmail, as Settings → Sources → Gmail's switch); `briefing`; `check-in`; `review`; `assess --es task <id>`; `backup-now`.

**The server** ([sync.md](sync.md))
- `whatsapp-read` [`--ez again true`] (what's been heard sent and WhatsApp's backup read, as the sync does; again, whatever's known of it); `whatsapp-state`. Counts and times alone ([messages.md](messages.md)).
- `sync-server` [`--es url <address>`]; `sync-pair --es code <code>`; `sync-forget` (unpaired, the address the real server's again); `sync-send`; `sync-state`.
- `sync-switch` switches to commands. `sync-take-servers-copy` saves a local copy before allowing replacement. During isolated recovery, back up both sides and check each waiting change first. `sync-reconciled --es id <id>` releases only that oldest id when the server confirms mirror mode. `sync-mirror-again` requires mirror mode there and no waiting changes. `sync-push-test` checks push delivery.

Those that ask Claude are paid calls: `chat-ask`, `felix-say`, `memory-tidy` and `instruction`, and `enrich`, `enrich-task`, `felix-check`, `briefing` and `review` while Claude is on; a `sync` too, as what it finds new or changed is read after it. `ai-check` reaches only the stand-in.

A command that changes what the server holds goes through the commands, as the app's own changes do (D-140): `own-add`, `own-done`, `own-reopen`, `own-delete`, `quick-minutes`, `instruction-discard`, `instruction-delete`, `chat-ask`, `chat-clear`, `chat-card`, `setting`, `gmail-finishes` and `calendar-pick`. So once the phone sends commands (D-141) the server applies it, and answers a `chat-ask` itself, and the phone takes what came of it as it pulls; `enrich-task` asks the server to read the task again then, as the sheet's *Read again* does. Those with no command are made only while the phone mirrors, and refused once it sends commands, saying what to use instead, as a store changed here and not by a command would be the phone's alone and the server's copy would come back at its next pull: `instruction` (written in the chat instead), `forget-task` and `memory-tidy`; and `clean-up` leaves the reviews, which are the server's then, as `import-credentials` leaves the record of Claude's key, as the server calls Claude with its own. `enrich`, `felix-check` and `review` do nothing here then, and `briefing` posts notices held overnight, reads the calendar and opens a 90-minute opportunity for the morning Teams sync. The server handles the rest. None of these makes a paid call from the phone. `ArchitectureTest` holds each such change to the commands or to `whileMirroring`.

The files `ai-prompts` and `chat-context` write hold your tasks' text: pull them into the git-ignored `private/`, then delete them from the phone.

## The server's storage (6.10.0)

Settings' *Storage* page, on the phone (`ui/StorageSection.kt`, fetched from the server as it opens) and the website, shows what the box, R2 and B2 hold, each beside its free allowance, when it was read and the date an allowance would be passed at the last week's rate (D-161). The server reads it once a day ([server.md](server.md) §Jobs) and keeps a month of readings in a file of its own, never a store. At 80% of an allowance, and again at 95%, once each a month, the phone has a notification of its own (`NoticeId.Storage`, the *Storage* channel), its tap opening that page, and the website a line beside its bell.

## Files on the box (7.6.0)

Before deleting a download from Files, the phone checks the expected byte count and compares SHA-256 digests of the received and saved bytes. On Android 10 and later, publishing the pending Downloads row must update exactly one row. Android 8 and 9 use a temporary file in the app's Downloads folder and move it to an unused name. **Open** grants the viewer temporary read access to the content URI with the file's media type. Without a viewer the saved copy stays in place.

Files (D-191) are the box's, never the phone's: what your PC, an email or you put there, kept in the server's data folder's `files/` and never in its database, so never in Litestream's stream to R2, the nightly file in B2, a backup or a reset's copy ([server.md](server.md) §Files). Each is kept a week from when it came, or till it's deleted (by hand, or by a download that asks), 2 GB in all at most, the oldest going first past that. No reset takes one, nor clearing the chat. A message keeps only each file's id, name, size and type (`ChatMessage.files`), so a backup restores that metadata, never the file. On the phone nothing of them is kept but the cache's copy of one being sent (above) and what you download, saved in shared Downloads through MediaStore on Android 10 or later. Android 8 and 9 use the app's external Downloads directory. An interrupted save must leave the server original available.
