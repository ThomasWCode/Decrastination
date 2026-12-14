# Verification record

- **Scope.** Local `main`, commit `8de4b86d019f2c9861301be50aa53dc79b29c1a5`, 14 December 2026. Source, configuration, current specifications and relevant tests were compared. The reviewed package targets Android 36 and supports API 26 and later. Live observations and the limits of each are in [operations.md](operations.md).
- **Method.** Follow a normal operation through its caller, state transition, durable writes and recovery path. Look for controls that prevent the proposed outcome. Recheck the highest-impact cases in isolated harnesses. Source-only entries describe a reachable scenario and give a check for a future fix. An example is not an assertion that a production incident occurred.
- **Safety.** No background repository scan, PR reviewer, production mutation, real assistant job, third-party inbox access, paid model call, personal backup download or live failure injection. Local browser tests used made-up stores and the existing model stand-in. The temporary server entry point bound only to loopback. Only the requested report files were added to the project by this review.
- **Existing tests.** 520 passed. The additional local probes below intentionally demonstrate current behaviour and are excluded from that total. A passing baseline does not cover an untested failure path.

| Existing check | Passed | What it exercised |
|---|---:|---|
| Core Kotlin | 32 | Weekly rules, message-day comparison and provisional messages |
| Shared engine | 137 | Backups, task editing, command handling, replica and message processing |
| Android JVM tests | 9 | Personal task forms and task sheet state |
| Server | 265 | API contracts, jobs, queue, switches, sync, backup, storage, file handling and messages |
| Web unit tests | 49 | Eight Vitest files covering API behaviour, chat, live updates, Markdown, photos, service worker and visits |
| Worker | 23 | Local HTTP and process stand-ins, file tools, pairing, polling, cancellation and result handling |
| Chromium writing tests | 5 | Task edit, note, sign-out, backup round trip and normal delete-after-download |
| **Total** | **520** | **No failed tests in this selection** |

- The local TypeScript check and Vite production build succeeded. The installed web dependencies resolved with `npm ls --depth=0`. A temporary build initially omitted the tracked Markdown fixture. Copying that fixture into the isolated test tree fixed the setup and the build passed. Python emitted the warnings recorded in S10. Gradle also warned about SDK metadata versions and JVM native access for SQLite. Neither warning failed the run.
- The source inventory included 87 main Kotlin files under the app, 36 in core, 195 in the engine and 23 on the server. These are inventory counts. Reviewing every line, historical migration, fixture, prompt and scheduling interleaving was beyond the evidence collected. The web review covered production TypeScript and React modules, service worker and relevant styles. The deployment review covered the tracked host scripts, containers, configuration and image promotion path. No independent binary provenance or dependency advisory certification was performed.

## Additional local results

| ID | Scenario and observed result |
|---|---|
| [D01](state.md#d01), [D13](state.md#d13) | Export a marked weekly task with no progress. Import after editing its detail using the complete backup service. The detail reverted. Import again with the task absent and a matching deletion marker. Both the restored task and the deletion marker were present. Rollover logic was checked separately by inspection. |
| [D02](state.md#d02) | Extend the [existing rollback example](../../server/src/test/kotlin/com/thomaswcode/decrastination/server/SyncHarnessTest.kt#L288-L300) with one queued action and a newly constructed replica on the same phone stores. With the previous accepted revision set to 1,000 the exchange returned success at 2. The older title returned and the queued task survived. |
| [D04](state.md#d04) | Freeze the clock, then reset Calibration and Stats through the backup service. Both reported the same successful path. The list contained one reset copy. |
| [D05](state.md#d05) | Put 98 synthetic messages on the previous day and two on the current day. Compare with two different current-day IDs. The planner flagged shrinkage and selected that day. Applying the selected day to temporary SQLite left only the new pair on that day. |
| [D07](state.md#d07), [D08](state.md#d08) | Validate identical backup objects with a source deadline at 400 then 401 days. Repeat with measured minutes of 3,600 then 3,601. The first of each pair passed. The second returned an invalid instruction or task. The UI and timer paths into these states were inspected separately. |
| [W01](web.md#w01) | In a Chromium context with local download acceptance disabled, upload a synthetic text file, tick deletion and download. The download reported failure. The row disappeared and remained absent on reload. The regular accepted-download test passed. |
| [W02](web.md#w02) | Apply a stale A, B, C draft with stable IDs after B and A exchanged places. A’s tick and 12 timed minutes moved to B. This exercised the shared editing rule directly. |
| [W03](web.md#w03) | Save a note of 300 identical characters plus one distinct final character in Chromium. The first 300 were present and the final character was absent. |
| [W05](web.md#w05) | Open two tabs with one synthetic session. Sign out in the first, foreground the second and read the sign-in state. Session status was false while the second tab still displayed a seeded message. |
| [W15](web.md#w15) | At a 360 × 740 CSS-pixel viewport the measured document widths were 974 on Files, 973 on Work and 888 on Chat. Each placed the right edge of Sign out beyond the viewport. |
| [S01](server-worker.md#s01) | A one-byte local backup limit forced refusal before a calibration reset. The pending count was one. Upload changed the server’s calibration timestamp. |
| [S02](server-worker.md#s02) | Send a chat reset, append a new message and retry with the original ID. One message remained. Simulate expiry by advancing the pruning cutoff on the isolated database. The same command then removed the message. |
| [S03](server-worker.md#s03) | Damage only the metadata of a new three-byte test file. Two cleanup passes removed the valid body. No actual I/O fault was needed. |
| [S04](server-worker.md#s04), [S06](server-worker.md#s06) | Assign two dummy PC jobs to one worker identity, then cut running jobs. Both had been claimed. Exactly one ID matched the pending stop. Reconstructing the server graph over the same database lost the remaining stop. No PC action executed. |
| [S05](server-worker.md#s05) | Give the worker an in-memory HTTP response declaring ten bytes and ending after three. The worker published a three-byte file and returned three as a success. |
| [S07](server-worker.md#s07) | Inject a failed chat write after a synthetic result was accepted for processing. Retrying the same job’s answer through the server returned false. |
| [S10](server-worker.md#s10) | The worker suite reported two unclosed text streams in the PC job path. This is direct warning evidence, without a sustained leak measurement. |
| [O05](operations.md#o05) | Run the server’s nightly function through a temporary scheduler job with no B2 destination. The success timestamp advanced. |
| [O07](operations.md#o07) | Return a PUT counter of 23, wait 16 simulated minutes with the same value and then return zero. The watch reported healthy, failed, healthy. |

## Running the checks

- The standard commands below run from the repository root in PowerShell. The extra examples above were temporary instrumentation of the existing harnesses and three additional browser cases. They describe the inputs and outputs needed to repeat the checks. No test source files or dependencies were added to the checkout. Running the unchanged suites alone exercises the baseline only.
- Install JDK 17, Android SDK Platform 36 and its command-line tools, Node.js 24 with npm and Python 3.10 or newer. Set `JAVA_HOME` and `ANDROID_HOME` for the installed tools. The Gradle wrapper resolves the Kotlin, Android and server libraries. The worker tests use the standard library. The optional desktop tray needs `python -m pip install pystray pillow`. No tray or real Claude login is required for tests.
- On a clean machine install the web dependencies and Chromium, then build the server test JAR. The first Gradle run needs access to its configured dependency repositories. Omit `--offline` from the targeted command if the test dependencies are not cached.

```powershell
.\gradlew.bat :server:buildFatJar
Push-Location web
npm ci
npx playwright install chromium
Pop-Location
```

- Run the targeted checks with the repository’s own test scripts. Use a disposable checkout for browser tests. They create local state and use ports 4175, 4176, 8090, 8091 and 8092. The reviewed browser run used an isolated copy with local fixture data, the freshly compiled classes ahead of the fat JAR and a loopback-only binding. The stock browser harness starts its own test servers.

```powershell
.\gradlew.bat --offline --console=plain `
    :core:test --tests '*WeeklyRulesTest' --tests '*MessagesRulesTest' `
    :engine:test --tests '*BackupServiceTest' --tests '*BackupTest' --tests '*ReplicaTest' --tests '*OwnTaskRulesTest' --tests '*OwnTasksTest' --tests '*MessagesTest' --tests '*CommandsTest' `
    :app:testDebugUnitTest --tests '*OwnTaskFormTest' --tests '*TaskSheetStateTest' `
    :server:test --tests '*ServerJobsTest' --tests '*ServerBackupTest' --tests '*StreamWatchTest' --tests '*StorageWatchTest' --tests '*NightlyBackupTest' --tests '*SwitchTest' --tests '*WorkQueueTest' --tests '*SyncHarnessTest' --tests '*MessageStoreTest' --tests '*FileStoreTest' --tests '*CommandApplierTest' --tests '*MailWorkTest' --tests '*PcWorkTest' --tests '*ApiTest'
python -m unittest discover -s worker/tests
Push-Location web
npm ls --depth=0
npm run test:unit
npm run build
npm run test:e2e -- --project=writing --grep "a file downloaded|a backup comes down|a note is kept|signing out stops|a task of your own is edited"
Pop-Location
```

## What still needs separate verification

- An isolated real recovery drill, including B2 import and R2 point-in-time recovery, current Object Lock and lifecycle evidence, Cloudflare public access configuration, cloud IAM, device signing migration and notification timing on supported Android versions.
- Actual screen-reader behaviour, provider-specific MediaStore failures, physical-device background scheduling, a live mail or Teams sync, real authorisation prompts and messaging delivery. Reading production conversations or triggering external changes was unnecessary for the local cases.
- A complete dependency advisory review, application of patches and regression runs after fixes. No assumptions about hidden credentials, provider settings, the absence of compromise or the absence of further defects are warranted.
