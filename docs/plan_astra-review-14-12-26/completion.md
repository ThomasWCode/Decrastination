# Client behaviour, operations and cleanup

[Timeline and release rules](README.md) · [Recovery, data and approvals](protection.md)

<a id="7"></a>

## 7. Change only what the owner selected

**W09, A11, B14 · Timers**. `FocusTest` and `CommandApplierTest` replay late starts and stops, including a restart at the same clock time. `StoresTest` reads earlier actions and a running timer twice. `WidgetModelTest` checks the action shown, and `TaskViewTest` covers hidden work and a total split across two steps. The browser tests hold Stop while another tab starts a session.

**W08, W12 · Task times**. The browser tests rename a task in two time zones, then change its start. They also switch between work and an event, rename an event and clear its duration. `OwnTaskFormTest` checks the phone's drafts and `CalendarWriterTest` checks their calendar lengths.

| Review IDs | Change | Acceptance test |
|---|---|---|
| W09, A11, B14 | Send explicit Start or Stop from the widget. Match the displayed session atomically at the owner, including website Stop. Share eligibility and duration rules between `Focus`, `TaskSheet` and `TaskView`. | Replay stale Start and Stop after a remote change, including a new session on the same task. Two 30-minute steps with a 120-minute override show and time 60 each. Hidden work cannot start, but an active timer can stop. |
| W08, W12 | Preserve the original instant unless the start changes. Separate an unspecified event duration from a work estimate. Default to one hour under D-187. | Rename across zones, switch kind after typing minutes and edit an event with an explicit length. Both clients keep the intended time and duration. |
| W10, B19 | Track submitted and dirty values separately. Expose and enforce line count and per-line length in the shared settings view. | Delay a save, edit the same field and another one. The reply leaves both newer values dirty. Test one long line and too many short lines separately. |
| B24, A13, docs/D16 | Verify overlapping foreground workers on older Android and reserve distinct notification IDs where required. Align form, restore, timer, widget, blocking and navigation wording with manual focus and deadlines. Use stage 2's recovery text. | Exercise both completion orders before Android 12. Check launcher description, hidden tasks, Undo, Files, onboarding, browser selection, Back and picture-in-picture against the current screens. |

**B24, A13 and docs/D16.** Source and replica workers use different notification IDs. `NoticeIdTest` models both completion orders. An Android 9 emulator also checked both orders with the notification manager. Both import screens use the shared spending controls explanation. The hidden task confirmation points to Your changes in chat.

**W10, B19 · Settings**. The browser tests delay a settings or sign-in reply and edit the same field and another. They also change a value back before a fresh view arrives. `SettingsViewTest` checks each list's two limits. Playwright checks the first invalid line and both boundaries without truncating the draft.

<a id="8"></a>

## 8. Preserve drafts and clear signed-out sessions

| Review IDs | Change | Acceptance test |
|---|---|---|
| A05, W06, W07 | Protect Android preparation and upload with guaranteed cleanup. On web reserve photo slots immediately and block both send paths while decoding. Retain failed messages with their original ID, reply, subject and attachments separately from the next draft. | Revoke file access, delay hashing and lose a reply after server acceptance. The next send works, the new draft stays intact and retry produces exactly one message and action. |
| W05, W14, W20 | Propagate logout to other tabs, clear private views and drafts on logout or 401, and recheck on return. Allow sign-out while asleep. Expire phone and worker codes by the supplied deadline. | Use two tabs, a hidden tab, an expired session and a push subscription. No stale content or live-looking expired code. Sign-out leaves the server asleep. |
| W13, W17, B17, W18, B18 | Render explanations and questions independently of photo results. Make mirror ratings read-only, including after a mode change. Label Stats bars as completed tasks in visual and accessible text. | Try empty and fully rejected suggestions, rated and unrated rows, a timer-only day and a completion-only day. |
| W15, W16, W19 | Wrap narrow navigation, make the Work URL authoritative and restore visible focus to attachment controls. | At 320, 375 and 768 px check every page with both warnings. Test keyboard traversal in both themes and close, reopen, reload, Back and Forward for two tasks. |
| B20 | Explain which worker jobs need a browser. Show the selected browser, preserve it on omission when pairing again and provide an explicit clear option. Follow D-199. | `test_worker.py` checks fresh pairing, replacement, repeat pairing, explicit clearing and status with a stand-in server. The server receives no browser ID. The Phone page explains the options. A saved choice does not establish that Chrome is running or school mail is signed in. |

**7.10.5 · Browser checks**

- **W05, W14, W20**. Playwright checks two tabs, a refused send, a returning tab with an expired session, sign-out while asleep with a test push subscription, and both pairing deadlines.
- **W15, W16, W19**. Playwright checks the bar on every route with both notices at 320, 375 and 768 pixels. It checks task navigation from a chat card, reload and both history directions, and keyboard focus on Photo and File in both colour schemes.
- **W13**. A stand-in supplies three photo readings without an editable task. The page shows a question, a rejected suggestion or an empty result.
- **W17, B17**. A mirror shows a rating as text. A simulated switch to mirror closes the form and the editor stays closed on returning to commands.
- **W18, B18**. A completion on one day draws a full bar. A 90-minute timer on another draws none. The visible and accessible heading names completed tasks.

**W06, W07 · Website**. The chat tests delay decoding and hashing, remove pending pictures and lose a response both before and after acceptance. They check the original command, a separate new draft, an interrupted photo upload across reload, and multiple unconfirmed messages at logout.

<a id="9"></a>

## 9. Prove what is running and what is backed up

Split deployment, scheduler and switch changes so failures can be isolated. Keep the [hosting instructions](../spec/hosting.md) with the scripts.

**O06.** `bash deploy/test-release.sh` checks an interrupted publication, mismatched images, failed preflight, failed handover and compatible rollback with stand-ins. `python deploy/test_pair_probe.py` checks both probe modes. Local Compose resolved the digest pins. The probe passed against a local test JAR and Vite preview. An isolated Docker pair also served the Work view on the host. Record the production checks on the release PR.

| Review IDs | Change | Acceptance test |
|---|---|---|
| O06 | Publish immutable server and web image identities. Promote a single release manifest only after both exist. Check identities and a representative view before switching traffic. | Interrupt the second publication. The previous pair remains available. Rehearse a compatible rollback. Until promotion is atomic, require backwards-compatible releases and verify both running versions. |
| S08, O05 | Guard the entire scheduled turn including metadata reads. Propagate cancellation, back off and record the last successful turn. Track nightly uploads separately from reset copies. Distinguish disabled, missing, failed and accepted destinations. | Recover from a read failure without restart. With replication off, lose and restore the nightly destination. A reset upload cannot satisfy the nightly check. Alert and retry a missed window. |
| O04, O07, W11, docs/D21 | Enforce the replication choice on boot and independently of deployment holds. Report requested and observed status, alert on divergence and refresh switches on tab return and periodically. Record last proven progress across counter resets. Describe delays and coverage gaps accurately. | Hold updates, fail a stop and reboot. Reset the metric and then omit it. Only new progress clears the stall. A second client's switch and job completion appear without stale replies overwriting local changes. |
| B25 | **Decision before changing sleep semantics.** List permitted actions in asleep and mirror modes separately. Recommend pausing routine writes during sleep under D-189. Keep wake, sign-out, heartbeat and pending stop acknowledgements available. Agree how expiry catches up. | With a short-lived file and pending PC request, inspect watchers, tidy, presence, expiry and wake. No new paid work while asleep. An expired approval cannot become valid on wake. |
| O08 | Check for existing independent monitoring first. If absent, propose a low-frequency public homepage and harmless status check with a confirmed alert destination. | Take down only the disposable frontend. Show an alert while the server heartbeat remains healthy, then prove recovery. Keep credentials and content out of probes. |

**O08.** The owner wants alerts for a stopped box or server and declined an independent website monitor. The running service has its heartbeat configured and recorded a recent beat. See [monitoring](../spec/hosting.md#monitoring). A web-only outage can still go unnoticed. The provider’s delivery settings and recipient were not verified.

**W11 · Switches**. The browser tests change R2, Claude and sleep from another client. A delayed read finishes after a local change. A stand-in job finishes while the page stays open. These tests cover the displayed settings. Deployment and replication need their own checks. A repeated wake test also caught the last task finishing while its list was being sorted. `ModelGatewayTest` reads the switches during 10,000 task starts and completions. It reproduced the exception before the fix.

**O04, O07 and docs/D21.** `bash deploy/test-replication.sh` exercises a held update, failed stop, changed request, lost inspection, simulated restart and recovery isolation. `StreamWatchTest` covers missing observations, drift in either direction and SQLite reopen through a stalled, zero and increasing counter. `ApiTest` checks the switch response. Verify the host timer and its fresh observation at handover.

**S08.** `ServerJobsTest` makes the SQLite metadata table unavailable, then restores it. The same loop backs off, retains its last completion time and recovers. It propagates cancellation during a due check and during work. `StorageWatchTest` denies an atomic replace and verifies the old record and a successful retry after reopening.

**O05.** `NightlyBackupTest`, `ServerJobsTest` and `ServerBackupTest` cover disabled, missing, rejected and accepted destinations. They check a missed window with R2 off, hourly retries, restart, midnight catch-up and an independent reset upload. All uploads use synthetic destinations.

**B25.** `ServerJobsTest` checks paused observers and the expiry of a synthetic file after two sleeps. `ApiTest` and `PcRecoveryTest` check stop acknowledgements, unchanged presence, sign-out, deferred replies and wake. `PcWorkTest` distinguishes an ordinary late poll from deadlines missed during sleep, including a second sleep. `ModelGatewayTest` blocks additional paid calls. `python -m unittest discover -s worker/tests -p test_worker.py` covers a reply deferred across a worker restart.

<a id="10"></a>

## 10. Make source, model and learning rules consistent

| Review IDs | Change | Acceptance test |
|---|---|---|
| state/D11, docs/D24 | Resolve the effective timetable before deriving class-relative deadlines. Recompute on accepting an empty timetable. Separate the exploratory Power Planner probe from a strict app-compatible pass. | Keep then accept a missing timetable with a fixed-time control and matching class IDs. Alternate property names and malformed timestamps cannot pass as app-compatible. `SyncerTest` checks matching class ids, lesson boundaries, events and fixed times. `python -m unittest discover -s scripts/tests` exercises strict and exploratory modes without a login. |
| state/D12, docs/D14 | Scope envelope and thread caches by account. Explain cross-source deduplication, trimming, invalidation and the distinction between attachment names and links. | Simulate two mailboxes sharing UID and validity with different content. No stale thread or body survives. Check a single-source sync with old attachments and linked tasks. `ImapTest` checks overlapping mailbox ids and untagged rows. `SyncerTest` checks attachment names, retained links and missing duplicate targets. |
| B13, B21, B22, docs/D11 | Show credentials for the current mode. Check final text, task photos, inline images and file media against the budget before accounting. Distinguish skipped repairs from attempted calls. Describe actual effort, profile exceptions, optional cap and non-blocking alert. | Use fake transports for local mode, missing or working server keys, just-insufficient repair room and largest supported combinations. Compare requests, allowance, counters and history. Qualify any unprovable cost bound. |
| docs/D10, docs/D12 | Align current triggers, follow-up tools, prompt identity and retry prose. Keep historical feedback intact. Edit only prose outside generated sections. | Test source versus display title after rename, forced reread, remembered bad input, failed or held request and a usable answer. Verify golden and generated sections. `ReadingsTest` covers renamed tasks, remembered requests, temporary holds, failures and usable responses. `GoldenPromptsTest` and `FelixInputsDocTest` guard generated content. |
| B23, docs/D13 | Recommend retaining completion order and labelling recorded assessments accurately. If answer order is required, agree a timestamp migration and a fallback for old records first. Explain mixed-deck rates separately from timer credit. | Answer late across a pace change. Check two qualifying decks, the last ten qualifying samples within 50 readings, and actual task minutes when the timer ends. |

**B21, B22 and docs/D11.** `ReadingsTest` checks the repair boundary, twenty-request allowance, monthly and daily counts and history. `ClaudeEnricherTest` inspects synthetic requests for a task photo, inline photos, a Files image and a PDF. These checks cover the local estimate. They cannot establish the final provider charge.

**B23 and docs/D13.** Assessments keep completion order. `CalibratorTest` checks a late answer across a class pace change. `StatsTest` checks recorded counts beside an older pace. `AnkiProgressTest` checks a shared rate and the ten qualifying samples in the retained window. `FocusTest` checks timer credit on one deck.

**B13.** `ReplicaTest` checks optional key availability on an authenticated pull and Setup refresh, then discards it on unpairing. `SetupPageTest`, `BackupViewTest` and `ServerBackupTest` exercise local, unknown, missing, working and rejected keys. No test sends credentials to a real provider.

<a id="11"></a>

## 11. Bring checks and instructions into line

Make the test changes early where another stage depends on them. Do the final documentation pass after behaviour settles.

| Review IDs | Change | Acceptance test |
|---|---|---|
| B27, B28 | In `pull_teams_state.ps1` publish only a verified capture. In `phone-check.sh` parse settings as JSON and report read failures separately from an unset calendar. | With a fake device, preserve previous output after failed verification. Test compact, spaced, null, missing and truncated settings. |
| docs/D03, docs/D04 | Map browser routes and modes explicitly, including Week. Correct test names for storage and repeated stops. Compare reading golden changes against the PR base as well as local changes. Distinguish worker goldens from API schema checks. | A committed changed or new reading golden without its required version bump fails on a disposable branch. Verify the correct bump passes. Keep this check offline. Report which pages each mode actually exercises. |
| docs/D05, docs/D07 | Correct calendar flags, approximate previews, stub coverage and briefing side effects. Replace retired fixture and test instructions. Require synthetic examples and numeric ordering. | Follow commands on disposable data. Match output to the debug handler. Confirm named test classes actually ran, including `WeeklyRulesTest`. |
| docs/D06, docs/D22, docs/D23, U11 | Update current repository introductions, worker map, Python checks, review triggers, callbacks and comments on tasks, reminders, chat and command outcomes. Distinguish historical decisions. Remove ignored snapshot flags and unused workflow setup after checking consumers. Keep active golden and generated-doc flags. | Compare the live instructions with workflows and source, including refused commands. Validate workflow syntax, links and examples. Preserve historical plans and the global instructions file. |

**docs/D03**. The mirror layout sweep includes Files and checks its route list against the bar. The optional screenshots include This week. The [website spec](../spec/website.md#testing) lists coverage by mode. The server tests name the storage check in mirror mode and repeated stop delivery while busy.

**docs/D04**. `python scripts/test_reading_version.py` tests the PR check on a disposable branch. A changed profile, a new reading golden and a removed golden failed without a version increase. A higher version and an unrelated profile change passed. The check runs offline.

**B27 and B28 evidence**. `python scripts/test_phone_checks.py` reproduced a replaced capture after a failed signer check and five incorrect calendar results. The stand-in now verifies failed and successful publication, both ID formats, missing and null IDs, invalid types, incomplete JSON and a failed adb read.

**docs/D05 and docs/D07.** The loopback test in `scripts/test_claude_stub.py` checks the empty answer and size-only logging. The debug handler names each reader it attempts and lists the rest. `ArchitectureTest` checks command routing. `WeeklyRulesTest` covers weekly tasks. `StoresDecodeTest`, `MdBlocksCasesTest` and `mdBlocks.test.ts` exercise the documented fixtures.

**docs/D06, docs/D22 and docs/D23.** The live instructions match the repository map, checks and review triggers. Historical plans keep their context. The server spec distinguishes applied, refused and dropped commands. The 400-day warning in `ReadingAnswers.checkedTime` goes to Claude on a repair. Its wording stays unchanged because a new reading version can trigger paid rereads.

**U11.** Both workflow files parse as YAML. A comparison of the reviewer workflow confirms its triggers and permissions are unchanged. There is no root Python or R dependency file. Gradle reads `updateGolden` and `updateDocs`. No build script reads `updateSnapshots`.

<a id="12"></a>

## 12. Remove dead code in small, reversible changes

**U01, U04 and U05**. The audit matched the original 192 path and import pairs against the integrated code. The import-only commit removes 186 across 59 files. One went with a retired clock. Three have current callers and two resolve documentation links. The app and setup scripts no longer use the removed permission requests. The accessibility handler ignores click events. The widget and photo selectors still use the shared controls. Old periodic work still has a cancellation path.

**U14 · Current behaviour**. Nine new tests caught nine deliberate regressions and passed after each change was undone. They cover widget contrast, picker minutes, notification rollover, weekly work, check-in selection, calibration rows, task edits, quick Undo and browser blocking. The old memory-format tests, service observations, database rollback checks and shutdown hooks stay in place.

**U02 · Watcher**. Removed seventeen unused declarations. U12 covers the two clock helpers and the old sync code. The phone still settles timers, checks reminders and updates the widget after two quiet seconds. The server still settles timers on task changes. `ChangeWatcherTest` catches an early run and checks ordering, failure handling and cancellation.

**U03 · Android dependencies**. Compared compile and runtime classpaths for debug, release and debug unit tests. ZXing is absent from all six. No source uses `@Preview`. Compose preview still resolves through debug tooling and is absent from release. Both test classpaths still resolve MockWebServer through the engine fixtures. `ScreenReadsTest` uses the app's direct coroutine test dependency.

**U02, U03 and U14 · Focused checks**. All 347 tests in 26 classes passed with no skips. The reports show 31 core, 162 engine, 91 server and 63 Android unit tests. Run the watcher check with `./gradlew :engine:test --tests '*ChangeWatcherTest'`.

The original review compiled a subset of removals on a separate copy. Recheck references after the fixes. The counts below describe the original candidates. A new caller is a reason to keep the code.

| Review IDs | Change | Acceptance test |
|---|---|---|
| U01 | Recompute unused imports against the CSV's 192 candidates in 60 files. Match by path and import text. Commit imports alone. | No unrelated edits. Compile production and tests in all four modules. Preserve implicit operators and delegates. |
| U02, U03 | Recheck the 20 declarations, including watcher triggers. Remove the four direct Android dependencies separately if still redundant. Check ZXing, coroutines-test, MockWebServer and preview tooling independently. | Confirm watcher order and debounce. Compare dependency graphs, debug and release builds, IDE preview needs and test fixtures. Keep dependencies used by other modules. |
| U04, U05, U07 | Check external setup before dropping permissions, unused click events and the icon. Simplify fixed chooser, time and photo arguments. Remove only retired Day, move and photo-check presentation. | Lint, upgrade and verify Teams, Anki, browser and message handling. Keep old work cancellation. Check Week, live photo flows, shared selectors and task links on narrow screens in both themes. |
| U06, U08, U09, U10 | Remove unused internal view and worker arguments. Resolve the worker turn minimum versus advertised maximum. Return accurate queue states. Keep the SQL routing column. Share one archive-month predicate. | Test 1, 3 and higher turn limits, claim through timeout, plain and extended years, old archives and recovery filenames. Retire response fields only after client compatibility tests. Keep field-level Undo and row-level errors. |
| U12, U13 | Treat clock interfaces, parent-code state, secret enum names, held notifications, model labels and calendar colour as separate compatibility checks. Preserve migration names and reserved numeric IDs. | Replay old commands, decode prior stores and call records, test held rows on upgrade and compare payload equality. Keep any contract without a proven migration. Do not remove live elapsed-time checks. |
| U14 | Move test coverage to current contrast, picker conversion, rollover, check-in, calibration and edit paths before removing test-only helpers. | Each replacement test fails under a deliberate local regression and passes after reverting it. Preserve intentional old-format tests. Check actual executed classes and counts. |

**U06 · Website responses**. `ViewCompatibilityTest` checks the earlier defaults for task buttons and chat lines. Browser tests read responses with those extra fields, clear a task deadline and exercise Undo under a chat warning. `SettingsViewTest` checks that ordinary text fields carry strings.

**U07 · Website presentation**. Browser tests open This week and a linked task at 375 pixels in both themes. They check the shared style of an editable field and task notes. The photo cases exercise both chat attachments and creating tasks from a photo.

**U08 and U09.** The fake Claude Code run checks both worker paths with limits of 1, 3 and 40 turns. They pass 3, 3 and 40. `MailWorkTest` checks the default at dispatch. `WorkQueueTest` follows a claim, release, stop and timeout. SQL still routes PC-only work. `PcWorkTest` and `PcRecoveryTest` check that a retry delivers the result without running the task again.

**U10.** `ChatArchiveStore.isMonth` identifies live months for migration, cleanup, sync and recovery. `ChatArchiveStoreTest` covers a whole archive from an older backup, separate exports, plain and extended years and recovery files. `RecoveryTest` checks which files a seed and a confirmed clear can change.

**U12, U13 · Compatibility**. `LegacyContractsTest` rewrites an old secret map and pairing marker, replays a surviving command and reopens a `Reply` call record. `CommandsTest` distinguishes replay time from live deadlines. `CalendarReadTest` compares observations with and without colour. `NoticeIdTest` pins every number. `NotifierTest` checks the tray and held rows across startup, including a briefing that starts first. The phone's focus checks still use Android's elapsed time.

<a id="13"></a>

## 13. Prove recovery and close the register

1. **Restore twice in isolation.** Use separate environments for an R2 point-in-time restore and a recent B2 import. Suppress jobs, outbound integrations and production replication. Check key continuity, integrity, readable stores, counts and newest expected edits for each format. Compare exclusions for WhatsApp history and file bodies. Record any gap between the recovered point and the latest known write.
2. **Exercise the handover.** Reconcile a newer phone copy with a pending action and a lost acknowledgement. Interrupt once before the switch and once afterwards. Prove one effect, no backwards pull and no duplicate job. Check an older supported client and both web modes.
3. **Check the final builds.** Run the local checks below and the image jobs in CI. Verify the device paths on the appropriate Android versions. Check accessibility services remain enabled and bound, inspect crashes and remove test leftovers. Check lock-screen disclosure, export destinations and PC permissions. Keep any untested variant visible.
4. **Close by evidence.** Reconcile the original 64 and 66 entries with the rows here. Record the release and test, a disproving case, or an explicit decision to retain a risk. Track blocked items separately. A passing suite alone cannot close a provider, signing or restore check. Record remaining dependency advisory work separately from these two reviews.

**Handover in isolation.** `./gradlew :server:test --tests '*HandoverTest*'` uses a disposable SQLite snapshot and synthetic phone stores. It checks both website modes and the previous phone protocol. The phone refuses a stale pull, reconciles an unacknowledged change against an offline copy and seeds the restored server. The test interrupts the switch before dispatch and after commit. It loses a job acknowledgement, completes the job with a stand-in worker and checks replay after restart. R2 and B2 restores need separate evidence.

### Local checks

Use JDK 17, the repository Gradle wrapper, Android SDK 36, Python 3.10 or later and Node 24. The wrapper resolves JVM dependencies. Worker tests use the standard library. Install browser dependencies once per clean checkout. Run in PowerShell from the repository root.

```powershell
Push-Location web
npm ci
npx playwright install chromium
Pop-Location
```

While editing, compile first and run the affected test classes. Before pushing, run the full checks on the stack's top branch. Stop on the first failure.

```powershell
python -m py_compile (Get-ChildItem scripts/*.py,scripts/tests/*.py,worker/*.py,worker/tests/*.py).FullName &&
python scripts/check_reading_version.py origin/main &&
python scripts/test_reading_version.py &&
python scripts/test_phone_checks.py &&
python -m unittest discover -s scripts/tests &&
python scripts/test_claude_stub.py &&
python -m unittest discover -s worker/tests &&
& 'C:/Program Files/Git/bin/bash.exe' deploy/test-recovery.sh &&
& 'C:/Program Files/Git/bin/bash.exe' deploy/test-release.sh &&
& 'C:/Program Files/Git/bin/bash.exe' deploy/test-replication.sh &&
python deploy/test_pair_probe.py &&
python scripts/check_build.py
```

Run `python -X tracemalloc=6 -W always::ResourceWarning -m unittest discover -s worker/tests -p test_pc.py -k RunTest` for pipe cleanup. Check the output for warnings even on success. Run `./gradlew --stop` when session builds finish.

For changed prompts, inspect golden diffs and the reading version. For changed API schemas, run the real schema compilation check deliberately before merge. Use the worker contract tests for worker-only schemas. Use private labelled cases through the app parser when a prompt changes. Keep credentials, real inputs and live drill evidence out of public artefacts.
