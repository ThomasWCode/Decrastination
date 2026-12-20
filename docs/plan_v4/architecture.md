# The structure, and the conventions

The code's structure, as the 4.x plan left the app's (4.3.2, D-107) and the website's plan added to it (D-125 to D-149) and the assistant plan changed it (D-170 to D-191), and the conventions every change keeps to. Each concern has one home, owns its data, and is tested without a phone; Felix's features are built inside his. How each area behaves is in [spec/](../spec/); how a change is made, reviewed and shipped is in [development.md](../development.md).

## The shape

```
 screens (ui/, Compose)        Android entry points (workers, receivers, the focus service, the widget)
            │ read flows, send actions               │ call functions
            ▼                                        ▼
 ┌──────────────────────────── feature services ────────────────────────────┐
 │ Conversation (felix/)   Sync   Readings   Instructions   OwnTasks   Photos │
 │ Focus      CalendarWriter    Preferences    Learning   Backups              │
 └──────────────────────────────────────────────────────────────────────────┘
            │ own their stores; call each other's functions, never each other's stores
            ▼
 ┌────────────── platform ──────────────┐   ┌──────────────── core (pure) ────────────────┐
 │ Stores (every file, versions,        │   │ Merge, the weekly rules, the deadlines' rules│
 │   migrations)                        │   │ the instructions' fold, the chat's types and │
 │ ModelGateway (Claude)                │   │ acts, memory, notes, reminders, GmailFinish, │
 │ Notifier (ids, channels, policy)     │   │ the calibration's type, the domain types     │
 │ WallClock, ports to Android          │   │ (no Android, no services: the :core module)  │
 └──────────────────────────────────────┘   └─────────────────────────────────────────────┘

 AppGraph: makes the platform, then the services, and wires their flows. Nothing else.
```

Four Gradle modules hold this: `:core` the pure rules and types; `:engine` every line of the app that needs nothing of Android, in the packages it had, what it needs of a platform a port (D-125); `:app` the screens and their state holders, the Android entry points, the device adapters and the ports' Android implementations, with `AppGraph`, and no owner, prompt or migration (`ArchitectureTest`); `:server` the website's server, which runs the same services from a graph of its own ([server.md](../spec/server.md)). So a package can be split across two modules, its Android-free part in `engine/src/main/kotlin` and the rest in `app/src/main/java`; the classes Android holds by name are in `:app`, under the names they always had.

The state is the server's, and the phone and the website are its two clients (D-126):

```
                      decrastination.thomaswhite.me   (Caddy: TLS, one origin)
                      +---------------------------------------------------+
   laptop  --------->  /          web/   React + TypeScript SPA (static)   |
                      |  /api/*   -----> :server  Ktor on JVM 21           |
                      |                    | the owners,                   |
                      |                    | Felix, the readings, the      |
                      |                    | syncs that need no device:    |
                      |                    | :engine + :core               |
                      |                    v                               |
                      |                 SQLite  --> Litestream --> R2      |
                      +---------------------------------------------------+
                           ^  commands                    |  revisions
                           |  (POST, retried in order)    v  (pull; told by push)
                      +---------------------------------------------------+
   phone  :app        |  its own copy: the JsonStore files                 |
                      |  outbox -> the exchange (ReplicaWorker) <- pull    |
                      |  device duties: Teams rows, AnkiDroid counts,      |
                      |  the accessibility service, the calendar,          |
                      |  notifications and alarms, the widget              |
                      +---------------------------------------------------+
                      Claude: the Anthropic SDK, from :server only
```

Everything that decides something (what's due, what Felix says, what a reading makes of a task) runs in Kotlin that both the phone and the server build; the phone applies its own changes through the same owners first, so what it shows offline is what the server will show once they land ([sync.md](../spec/sync.md)). The website holds no rule: it lays out what the server computes (D-137, [website.md](../spec/website.md)). `web/` is npm's, outside Gradle (Vite, React, TypeScript strict, vitest, Playwright); `deploy/` is the box's files ([hosting.md](../spec/hosting.md)).

## The rules

1. **`core` stays pure**: no Android, no stores, no services. It's a module of its own (`:core`, `core/`), so the compiler holds it; a rule or a type that needs neither goes there, tested there. **`:engine` is free of Android** the same way: plain Kotlin, held by its build, which is why code in it can run on the server.
2. **A store is written only by its named writers.** Each store belongs to one service, which calls `update` on it; others read its `StateFlow`, or call the service. Where several services each write their own part of one store (the tasks', the chat's, the log's), `ArchitectureTest` names each with what it writes, so no other can start to. `Stores.replace` is one way round an owner, for a restore or a reset, called by the backup service and nothing else, and `adopt` the other, for what a pull from the server brings, called by `sync/Replica`; the test names both. A single writer for every store isn't planned (D-107).
3. **Services are built like `Focus`**: stores, the clock and small interfaces for Android's effects (notifications, the calendar provider, work, alarms, content resolvers) in the constructor. `AppGraph` passes the real ones; tests pass fakes and stores on temporary files.
4. **Screens act through commands.** A composable may read flows; a change it makes is an action handed to `graph.act` (D-140), never a call on an owner, and it never calls `update` on a store. The largest screens (the chat, Settings, the task sheet) have a state holder, a plain class tested without Compose (`ChatScreenState`, `SettingsScreenState`, `TaskSheetState`); the composables only draw.
5. **No cycles.** A service may call another's functions (the Conversation acts on instructions, your own tasks and the focus); none calls back into one that called it. Where two need each other, the later one takes a callback, as `Focus` takes `onWorked` and `onUnworked` and `Conversation` takes `requestSync`.
6. **`ArchitectureTest`** holds the rules that can be checked by reading the code: only the notifier posts; only the gateway builds a Claude client; `core` imports nothing of Android or the services, and `:engine`'s build names no Android and no module but `:core` (each held by its module's build too); nothing but a store's named writers calls its `update`, no screen calls one, and `:app` holds no owner, prompt or migration, updating a store only where the phone's own state is kept (`PHONE_WRITERS`); a screen's change is an action, never a call on an owner, a debug command's likewise or made only while the phone mirrors, and `AppGraph` makes none round its command; only the backup service replaces a store whole, and only the replica (and the archive, for its months) takes one whole from the server. On the server no route calls an owner or writes a store: a change that's a command goes through `CommandApplier`, and what isn't one is `ServerGraph`'s; that's kept by review, as is the website's holding no rule (D-137), no test reading either.

## `AppGraph`

Makes the stores (through `Stores`), the gateway, the notifier, the services, the commands (`Commands`, with the outbox) and the replica; wires the flows that join them (when the tasks, the reminders or the instructions change: the timer settled, the reminders' alarm, the widget; the instructions' values laid when tasks or instructions change); `get(context)`. It's the phone's `Owners`, what an action reaches. Its members are the services (`graph.conversation`, `graph.sync`, `graph.instructions`, `graph.ownTasks`, …) and `act`, which every screen's change goes through; its few functions of its own join several owners or the server (the switch, a backup taken in, a reset, what only the phone knows sent as commands). 537 lines at 4.3.2 and 900 at 6.11.0, accepted as wiring whatever its length (D-107). The server's is `ServerGraph`, with `ServerOwners` ([server.md](../spec/server.md) §The state).

## The services

| Service | Owns | Called by |
|---|---|---|
| **Conversation** (Felix, `felix/`) | `chat.json` (the window) and the archive (`chat-archive-<yyyy-MM>.json`, a file a month); `memory.json`; `felix.json` (notes and reminders); his state (next check, drafts, retry, questions, completions to ask about, the check-in's draft); the outbox | screens, workers, the notification's receiver, the check and reminder alarms |
| **Focus** (`block/`) | the timer (`session.json`); ticks, finishes and what's done recorded; Anki's watch (`anki.json`) is `AnkiWatch`'s, beside it | the focus service, screens, the widget, the Conversation's ticks |
| **CalendarWriter** (`calendar/`) | `calendar.json`: what earlier releases wrote and where, left to remove (D-43), the calendars to clear, the calendar the deadlines are in | the graph's start, the calendar's and the tasks' changes |
| **Preferences** (`settings/`) | `settings.json`, every setting's change going through it | screens, the Conversation |
| **Instructions** (`tasks/`) | `instructions.json`; the school calendar's days (`school.json`), with the Conversation; your values laid on tasks (`TaskItem.mine`); `Instruction.by` | screens, the Conversation |
| **OwnTasks** (`tasks/`) | your own tasks | screens, the Conversation, the focus |
| **Readings** (`enrich/`) | the readings on tasks | Sync, screens |
| **Sync** (`sync/`: `Syncer` reads the sources, `Sync` runs the phone's jobs and reads the calendar) | `tasks.json`: the tasks as sources give them, the sources' statuses (`Syncer`); `gmail-writes.json` (`GmailFinishes`) and `GmailWriteWorker` | workers, screens, the Conversation's `sync` action, the finish of an email |
| **Photos** (`block/`) | the photos folder | screens |
| **Needs** (`needs/`) | `needs.json`: what's waiting on you in your mail, its drafts' state, how the mail was last read, whether the PC's there (D-178, D-179) | Work's section and the website, by commands; on the server `MailWork`, with what a read found and what a job answered; the Conversation's `sync` of Outlook |
| **Messages** (`messages/`) | `messages.json`: what's been heard from WhatsApp since its last backup, and the last backup read (D-180) | the listener, the focus service's screen reader, the sync's worker, Settings; the messages themselves are the server's `MessageStore` (D-181) |
| **Learning** (`learn/`) | `log.json`, `learning.json` (the calibration) | workers, screens, the Conversation's replies |
| **Backups** (`data/BackupService`) | the backup folder, reset copies | screens, the backup worker |
| **Replica** and **Commands** (`sync/`, `sync/protocol/`) | `sync.json`: the pairing, the mode and what was sent; `outbox.json`: the commands on their way | `graph.act`, `ReplicaWorker`, the push service |

`model.json` (Claude's month) is the gateway's; `runtime.json` has no owner of its own: the notifier, the graph's start, the focus service, the briefing and the daily alarms each write their part.

Each service is a class in the package that holds its concern; `AnkiWatch` and `Briefing`, smaller, are built the same way. All are in `:engine`. Felix's has a package of its own, `felix/`: the service (`Conversation`), his looks (`Looks`), his rules, prompts and caller, the check-in's flow, the chat's prompts, answers, rounds and reader, the outbox and his words (`FelixWords`), the replies' routing (`Replies`), his notification and his port to Android (`FelixPorts`), and the receiver and workers that carry a reply or a look.

## The platform

### `Stores`

Every store is made in one place, `data/Stores.kt`, with its file name, its schema version and its migrations ([data-and-migrations.md](data-and-migrations.md)). It reports the files that couldn't be read whole (`Stores.problems`), says of each store what a backup keeps of it and which resets change it (`Stores.all`), and has `Stores.replace`, a way round a store's owner which the backup service alone calls; `AppGraph` hands each service its stores from it. So a new store can't be left out of a backup or a reset. The chat's archive is the one store that isn't a single file: `ChatArchiveStore`, made in `Stores` as the others are, makes its own `JsonStore` a month as each is first wanted; a backup holds them as one `chat-archive.json` part.

### `ModelGateway`

One class for every call to Claude (`enrich/ModelGateway.kt`): whether Claude can be asked (`hold`, `available`: Claude on, its key, the monthly cap and its rests), `call` with the record of calls and their costs, `worked` and `failed`, the alerts, one `AnthropicClient` for each key and endpoint (made once, remade when either changes), timeouts by job (`ModelEffort.Job` names them all); what's asking Claude now, a chat's answer as one task (`task`, `running`), and, as Claude's switched off, those let finish or cut off (`stopping`, D-189). The readers (`ClaudeEnricher`, `ChatReader`, `FelixCaller`, `InstructionReader`, …) take the client the gateway gives, in their constructor, and are asked through `call`.

### `Notifier`

One object posts every notification: `NoticeId`, the registry of ids with their request-code ranges (no two alike, held by a test); the channels (`Channels`); `NotifyRules`, the policy that holds or sends: the check-in's reminder and Claude's alerts share a daily ceiling, and Felix's messages are never held (D-194); and his one notification, built by the outbox from the chat's unread ([spec/felix.md](../spec/felix.md) §Notifications and replies). Nothing else calls Android's notification manager but `AndroidChannels`, which makes the channels.

### Ports

Small interfaces for what Android does, so services are tested without it:

| Port | What | Real one | In tests |
|---|---|---|---|
| `Notices` | cancel, whether a channel's shown, post what was held (`Posts` adds a notification Android made, on the phone alone) | `Notifier` | a list of what was posted |
| `Log` (`ports/`) | the log, in `android.util.Log`'s calls | `AndroidLog`; the server's writes to stdout | nothing |
| `WallClock` (`core/`) | command time, live time and the current zone | `ReplayClock` over `SystemWallClock` on the phone or `ServerClock` on the server | `FixedClock` |
| `StoreBackend` (`data/`) | where a store's text is kept, with the copies that outlast a change | `FileBackend`, a file a store; `SqliteBackend` on the server, a row | `FileBackend` on a temporary folder |
| `SecretCipher` (`data/`) | seals the secrets' file | `KeystoreCipher`; `MasterKeyCipher` on the server | |
| `Http` (`net/`) | one HTTP request | its own, over `HttpURLConnection` | canned responses |
| `CalendarProvider` | read the calendar's events; write, change and remove the app's own in one batch; watch its changes | `PhoneCalendar` | events in memory |
| `FelixPorts` | his notification, his look's alarm, the work that outlives what asked, a task opened where it lives | `AndroidFelixPorts` | `FelixHarness`'s |
| `SyncPorts` | a sync as a job, the Teams widget asked, watched and its state read, the calendar read, the widget drawn | `AndroidSyncPorts` | `SyncTest`'s |
| `GmailWriter` | the writes a finished email needs | `ImapGmailWriter`, over `ImapWriter`'s commands on the socket | a fake writer, with the commands it was sent |
| `MailReader`, `MailDrafts` (`sources/gmail/`) | all of Gmail read for what's waiting on you, a conversation's text for a draft; a draft put where its mail is | `GmailInbox`, `GmailDrafts`, over IMAP, on the server | a fake mailbox, with the drafts it was given |
| `Messages.Ports`, `SqlFile` | WhatsApp's backup folder, its key, your contacts' names, a SQLite file read; a send set for within the minute | `PhoneWhatsApp`, with Android's SQLite | files in memory, over `sqlite-jdbc` (`MadeUpBackup`) |
| `Reach` | his looks in your mail and messages, the PC's search of the school's and an email's draft (D-182) | the server's (`MailWork.reach`); none on the phone (`Reach.None`) | a map of what each look brings |
| `Needs.Ports` | what a draft asked for and a read of the school's mail asked for set going | the server's queue (`MailWork.ports`); nothing on the phone | counters |

## The data model

- **Your values in one place.** `TaskItem.mine: Mine` holds every value you or Felix set, each wrapped with who set it (`SetBy<T>(value, by)`: `By.You` from the instructions screen or a sheet's quick change, `By.Felix` from the chat), which an `Instruction` records too. `yourMinutes`, `yourSteps`, `pacedMinutes` and `pacedTeaches` are short functions of `mine`.
- **Steps with an id and an origin.** `SubStep.id` (made once, kept through edits) and `SubStep.origin` (`Source`, `Reading`, `Rules`, `Yours`, `Felix`, `OwnTask`); "are these the reading's steps?" asks the origin, not the titles; a tick follows the id. `OwnStep` carries an id too, so laying an instruction again keeps its steps' ticks. A timer is on a task or one of its steps (`TaskTimer.taskId`, `stepIndex`); a Start is held to the step it was shown for by that step's id, or its title where an older step has none (`Focus.timerStepKey`).
- **The conversation**: every message with a kind, who wrote it, what it answers; the read position; his state; the window and the archive. **Notes and reminders**, **memory with an until**, **the Gmail write journal**: each a small versioned store or a field with a default ([data-and-migrations.md](data-and-migrations.md)).

## Conventions

### Names

- **Claude is the model; Felix is who you talk to.** Code about calling the model says Claude (`ModelGateway`, `ClaudeEnricher`); code about the persona and his messages says Felix (`Speaker.Felix`, `felix/Outbox`). The screens say "Claude" where it's the setting or the service (*Claude on*, *Read again with Claude*).
- **A service is named for its concern**: `Conversation`, `Sync`, `Instructions`, `OwnTasks`, `CalendarWriter`, `Preferences`, `Readings`, `Learning`. A pure object in `core/` doesn't share a service's name (`InstructionRules`, `OwnTaskRules`).
- **Prompts and their answers by job**: `ReadingPrompts`/`ReadingAnswers`, beside `ChatPrompts`, `InstructionPrompts`, `FelixPrompts` and `ResearchPrompts`. `WeekNote` builds the weekly summary.
- **Your values are `mine`**, each with `By.You` or `By.Felix`; derived questions read as questions (`yourSteps`, `pacedTeaches`).

### Files

- **One top-level type a file**, named for it, but for a small sealed family or a type's private helpers. **One test class a file**, but for a file of small rule tests grouped by concern (`BlockingTest.kt`, `LearnTest.kt`, `DailyTest.kt`, `WidgetModelTest.kt`).
- **Imports, not inline fully qualified names**, but where a name would be ambiguous (`java.time.Duration` beside `kotlin.time.Duration`).
- **Classes Android holds by their name.** An activity or receiver a notification's tap names (posted, or held to be posted again) and a worker in WorkManager's queue (periodic work's, for good) are named by their class: a move leaves them pointing at nothing, unless the phone holds none under the old name when the build is installed (`private/tools/held_by_name.py` looks first), the old name stays (an `activity-alias`, a forwarding class), or a migration rewrites what names it.
- **A package a concern**: Felix's code in `felix/`; the platform's in `data/` (stores), `enrich/` (the gateway) and `notify/`; services in their concern's package; pure rules in `core/`.

### Code

- **Services are built like `Focus`**: stores, the clock and ports in the constructor; no `AppGraph` inside.
- **A store is written by its named writers**; others read its flow or call its owner.
- **Pure where it can be**: rules and calculations in `core/`, tested directly; services hold the effects. A feature's rules (`ChatSummary`, `Replies.route`, `Reminders`, `Memories.expired`, `GmailFinish`, `WeeklyRules`) land first, with their tests, then the code that uses them.
- **State holders for the largest screens**: plain classes holding a screen's state and actions, tested without Compose; the composables only draw.
- **Stored types**: `@Serializable` with defaults, a version, migrations for any change of shape. A field kept only so old files read is migrated away and deleted, not kept with a "from before" note.
- **Errors**: a failed effect logged (`Log.w`) and the rest carried on; a store's `update` never throws away what it couldn't write.

### Comments

- **What and why, in the present.** A comment says what the code does and why it must; how it came to be is git's and the PRs'.
- **Requirement ids stay** (PL-14, AI-19, AI-14): they tie the code to the spec ([spec/requirement-ids.md](../spec/requirement-ids.md)).
- **Your decisions are referenced, not retold**: "(D-14)", pointing to `docs/decisions.md`, in place of "your call, 17 Oct" and a paraphrase.
- **No review history**: "#48's second review" and "since 3.1.2" go; the PR that made a change is in `git blame`. A "since" that explains a rule still needed (an older file's shape a migration reads) stays.
- **The voice stays**: plain British English, short sentences.

### The website and the box

- **`web/`**: TypeScript strict, ESLint's flat config, vitest for units, Playwright against a test server; made-up fixtures, no personal data (D-79); comments in the same plain present tense. It holds no rule about a task or a day (D-137).
- **The queue** (`server/WorkQueue.kt`, `server/MailWork.kt`; D-177): jobs that need thought, each holding the words it's run from, so the PC's worker and the server run the same one. A job's prompts and its answer's parser are `:engine`'s (`needs/NeedsPrompts.kt`, `NeedsAnswers.kt`), with golden copies; the queue is a table of the server's, not a store ([server.md](../spec/server.md) §The queue).
- **WhatsApp's messages** (`server/MessageStore.kt`; D-181): a SQLite database of their own beside the state's, not a store, in no copy, filled by the phone on routes of its own and not by commands ([messages.md](../spec/messages.md)).
- **`worker/`**: `worker.py` polls the [queue](../spec/server.md#the-queue), runs jobs and returns results. `pc.py` handles the hook, permission checks, file copies and local relay. `pc_tools.py` exposes approval and file transfer tools to Claude Code. The tray uses `pystray` and Pillow. Everything else uses the Python standard library. `worker/tests` uses a stand-in server and runner.
- **`deploy/`**: `compose.yaml`, `Caddyfile`, `bootstrap.sh`, the update timer and `env.production.example`, which lists every name with no secret's value.

### Tests

- **Fixtures are made up**: no task, event, person or address from your data, ever. A test that needs real data's shape uses the rehearsal (`private/`, never committed).
- **Regenerate deliberately.** `GoldenPromptsTest` accepts `-PupdateGolden=true` and `FelixInputsDocTest` accepts `-PupdateDocs=true`. Review the diff in the PR.
- **`ArchitectureTest`** guards the rules above that can be checked by reading the code.
- **Every service has its own tests**, built on stores in a temporary folder, as `FocusTest` does; every feature's flows are tested there too (`FelixHarness` for Felix's).
- **Schemas**: `SchemaLimitsTest` as the tripwire, `SchemaCompileTest -PcheckSchemas=true` by the API before any schema change merges.

## How a change is shown to work

A cleanup PR claims to keep behaviour, and shows it three ways: every test passes, none removed but by a stated reason; the goldens are unchanged; the phone check passes after the install (`scripts/phone-check.sh`: the version, the accessibility services enabled and bound, the calendar written to with no stray copies, no crash, what's in front, the stores' sizes), with the PR's own checks after it. A feature PR says what changes, and its tests show it: the pure rules first, the flows on temporary stores, the goldens rewritten on purpose with their diff in the PR, the schemas compiled by the API where one changed, a migration rehearsed on a copy of the phone's data ([data-and-migrations.md](data-and-migrations.md) §On the real data). Reviews and the merge checklist are in [development.md](../development.md) §Changes, pull requests and reviews.

## The docs

| Where | What |
|---|---|
| `README.md` | what the app is, how to build and install it, where everything else is |
| `docs/spec/` | how the app works now, one area a file: `sources.md`, `readings.md`, `calendar.md`, `blocking.md`, `felix.md` (with `felix-inputs.md`, everything Felix is sent, written by a test), `learning.md`, `storage-and-backups.md`, `privacy.md`, `needs.md` (what's waiting on you in your mail, and drafts), `messages.md` (WhatsApp's messages), `sync.md`, `server.md`, `website.md`, `hosting.md`; and `requirement-ids.md`, what each id the code cites asks of the app |
| `docs/decisions.md` | your decisions, numbered (D-1…), dated, each with what it means for the code and where it applies; and what's still open for you |
| `docs/development.md` | how changes are made, reviewed, checked on the phone and shipped; the public repository's rules |
| `docs/plan_v4/` | the 4.x plan's record: this file, the plan's README, the stores and migrations, the questions answered |
| `docs/plan_web/README.md` | The website's plan, decisions and questions |
| `docs/plan_assistant/README.md` | The assistant plan and its numbered decisions |
| `docs/plan_astra-review-14-12-26/README.md` | The December reviews, dependencies and checks |
| `docs/astra-review-4.3.13/`, `docs/astra-review-29-10-26/` | the reviews of 4.3.13 and 4.9.1, and what became of each finding |
| `docs/felix-feedback/` | Felix's rated messages, as the app stores them, read to tune his prompts (D-120) |

The table lists the main references. Git tags and pull request descriptions record individual releases.

**Writing the spec:** current behaviour only, no "since" or "was" (a change is a PR, and the spec is edited to match); short paragraphs, one idea each; requirement ids and decision numbers where they apply, so the code and the spec point at each other; kept in step, a PR that changes behaviour changing its spec file in the same PR, `felix-inputs.md` regenerated by its test (`FelixInputsDocTest -PupdateDocs=true`), a decision numbered in `decisions.md` by the PR that applies it.

**Privacy in the docs:** the repository is public (D-79). The old `data-sources.md` once named the Gmail account's address in a heading; it left the docs with that file, and git's history keeps it as it is (C-Q8, D-81). `scripts/scan-public.sh` is the scan done before each push: email addresses, phone numbers, and any word listed in the git-ignored `private/scan-words.txt`.
