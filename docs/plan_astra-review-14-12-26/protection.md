# Protecting data and decisions

[Timeline and release rules](README.md) · [Remaining work](completion.md)

Each row has one primary stage. Run its failure case before changing the code and again on the proposed build. Use the [sync](../spec/sync.md), [backup](../spec/storage-and-backups.md) and [hosting](../spec/hosting.md) contracts together for the first two releases.

<a id="0"></a>

## 0. Make the test baseline reliable

| Review IDs | Change | Evidence to keep |
|---|---|---|
| docs/D01 | Match `Fixtures.kt` in `web/e2e/global-setup.ts`. Compare dates and numeric version parts. Separate deliberate migration cases from normal browser seeds. | With the same date, 7.10.1 beats 7.9.0. Assert Needs v3 and archive v20 at this baseline **before** migration. Derive future expectations from the current schema. |
| docs/D02 | Include Playwright and configuration files in a separate strict TypeScript project. Type the locator helper for its actual callers. Run both projects in CI. | Reproduce the excluded errors first. Both projects then pass with no suppression. Add Node declarations in `web/` with `npm install --save-dev @types/node@24` and commit the lockfile. |

**Browser baseline evidence**

- **docs/D01**. The name sort picked 7.9.0 and Needs v2. The old setup supplied archive v12. `e2e/fixtures.spec.ts` verifies that 7.10.1 wins on the same day, with Needs v3 and archive v20 before migration. Global setup rejects unexpected folder names and checks each seed against its server's current store versions before sending it. `StoresDecodeTest` keeps 7.9.0 as a migration case.
- **docs/D02**. The separate check reproduced 21 locator errors and 24 missing Node declarations. `npm run build` in `web/` passes both strict projects and runs in CI.

<a id="1"></a>

## 1. Keep restored state isolated and commands safe to retry

Ship the bootstrap safeguard first. Then add server checks and compatible receipts before relying on them in `Replica`. Test the phone against both server versions.

**O02 and B01, 7.10.4.** `bash deploy/test-recovery.sh` exercises fresh provisioning, a healthy rerun and an interrupted restore with stand-in services. `./gradlew :server:test --tests '*RecoveryTest*'` checks a real temporary database, the key, the restricted routes, a complete seed and a lost switch reply across a restart. Both passed locally. See [stage 13](results.md) for the independent R2 restore and the interrupted handover.

| Review IDs | Change | Evidence to keep |
|---|---|---|
| O02, B01 | Split fresh provisioning, ordinary rerun and recovery in `deploy/bootstrap.sh`. Keep a persistent recovery flag across restarts. With updates, jobs, replication and public traffic stopped, check SQLite integrity and the original key. Put a recovered commands database in mirror mode before starting a restricted reconciliation session. | A missing key or interrupted run stays isolated. A rerun preserves an existing healthy database. Seed from the newer phone, reconcile pending IDs, compare stores and explicitly switch back before resuming services. Document any website edits absent from both copies. |
| state/D02 | Separate the last accepted revision from the request for a full pull. Audit every zeroing path in `Replica.kt`. Check the minimum revision before applying a batch on the server and again before adopting the pull. Allow a new baseline only through deliberate recovery or pairing. | Restart at revision 100 with queued work against revision 61. No replay, lost queue or store replacement, even after refusal, drop, forced refresh or interruption. Test an old zero-valued state with unknown history conservatively. Also prove intentional reseeding works. **7.10.5–7.10.6** · `ApiTest`, `SyncHarnessTest` and `StoresTest` cover the minimum revision, interrupted full pulls, older clients and servers, v6 migration and explicit mirror recovery. The phone rehearsal and in-place upgrade passed. |
| S02, B16 | Commit a minimal destructive-action receipt atomically with its effects in `CommandApplier` and SQLite. Separate it from the 90-day payload. Recover permitted result text and Undo data on a retry. Honour erasure and expiry. Require reconciliation for old requests whose outcome cannot be proved. | Lose the response, restart, prune at either side of 90 days and retry the same ID after new edits. The effect occurs once. Replay Mark answered and Undo tidy. Clearing history must not resurrect content or restart an Undo window. **7.10.5** · `CommandApplierTest` covers a restart and prune across a chat reset, a failed receipt, SQL upgrade, Mark answered expiry, erasure and Undo tidy. `ApiTest` covers refusal of an old id without a receipt. |
| state/D10 | Send ordered prefixes within the 32 MiB limit using the final UTF-8 request size. Keep IDs and remove only acknowledged commands. Identify an oversized single item for explicit resolution. | Use a tiny test ceiling, non-ASCII text, a lost middle reply and a large single action. Prove order and eventual pull without dropping anything or overwriting pending edits. **7.10.6** · `SyncHarnessTest` checks exact UTF-8 limits, older servers, partial replies, a lost middle reply and explicit release of an oversized item. |

<a id="2"></a>

## 2. Make reset, export and import agree

First repair the backup writer and validator. Then use their result in the reset command path. Keep the normal write-ahead protection for other commands.

| Review IDs | Change | Evidence to keep |
|---|---|---|
| state/D07, state/D08 | Share the date rule between editing and restore. Accept existing valid dates. Separate estimate limits from accumulated timer and step minutes. Keep overflow and invalid-value checks. | Round-trip edits at 400 and 401 days, 3,601 minutes over several sessions and on a step, open and complete. Exercise export, nightly validation, import and a reset copy. **7.10.6** · `BackupServiceTest` exercises quick dates at 400 and 401 days and a 3,601-minute step across two timer sessions. Export, import, nightly and reset checks pass both before and after completion. |
| state/D04, S09 | Reserve unique, non-overwriting names for each copy and its archive. Publish only complete pairs. Keep old names readable. Return an explicit retryable assessment error. | Two resets under a frozen clock restore their respective prior states. An interrupted write leaves the previous pair intact. A transient archive error clears on retry at the same revision. **7.10.6** · `BackupServiceTest` checks frozen-clock resets, interrupted writes, archive order and old names. `ServerBackupTest` checks a failed read followed by a successful retry at the same revision. |
| S01 | Under the command gate, prepare and validate any required local copy before queueing. Persist pending status across a crash. In commands mode the server independently checks its copy and decides. Reconcile refused actions without losing newer edits. Quarantine ambiguous legacy resets for confirmation. | A one-byte limit or missing destination leaves no runnable command on local refusal. Restart on both sides of enqueue. A server refusal after local preparation preserves the authoritative data. Verify the same ID cannot act twice. **7.10.6** · `BackupServiceTest`, `SyncHarnessTest`, `ApiTest`, `StoresTest` and `MessagesTest` exercise interruption, refusal, retry, a legacy reset and message clearing without a second request. The private rehearsal preserved the existing lists. |
| B02, A12, docs/D17, docs/D18 | Share the reset summary across Setup, Settings and web. List chat, archive and memory before export. Messages has no app copy under D-181. Everything also excludes WhatsApp history from its copy. Explain re-reading and how to keep reading off. Fix unreadable-store guidance, the Felix store table (v5), storage locations and the Android 10 nightly-folder minimum. | Compare each confirmation with actual files and restored categories. Include a full archive, Messages alone, Everything and corrupt settings, credentials, calendar and timer state. Keep historical filenames recognisable. `BackupViewTest` and `StoresTest` check reset descriptions and unreadable-file guidance. Browser backup and reset cases pass. An Android 9 emulator verified both screens and all seven reset descriptions. |
| W04 | **Decision before changing import policy.** Recommend keeping the active Claude switch and spending cap. Offer explicit restoration through the normal switch flow after a preview. | On both clients import in both directions with a running fake job. No silent enablement, lost cap or bypassed stop choice. Include reset copies. **D-200** · `BackupServiceTest` covers both directions and reset copies. `ApiTest` exercises a running PC job and stale preview. `writes.spec.ts` checks preview, dismissal and Let it finish. |

<a id="3"></a>

## 3. Keep file originals until the destination is proven

**S05, 7.10.5.** `python -m unittest discover -s worker/tests -p test_pc.py -k FetchTest` reproduces a short HTTP response. Both tests pass. A complete response replaces the destination. Early EOF, a refused connection and unverifiable lengths leave existing files intact.

| Review IDs | Change | Evidence to keep |
|---|---|---|
| W01, S05 | In `Files.tsx` wait for a verified write and close where supported. Otherwise request confirmation of a saved copy before deletion. On PC check the expected length of the temporary part before replacing a destination. | Refused, cancelled, truncated and failed writes preserve the source and any prior destination. A complete save permits the requested deletion once. |
| A02, A03, A06 | On API 26–28 use unique temporary files and publish without overwriting. Open through a narrowly scoped provider with a read grant. On newer Android require one published row and verify bytes before deletion, pruning or reset. Apply this to backup writers too. | Check duplicate names, interruption, missing viewer and a provider returning zero after writing. Use an API 28 emulator and a current device. No false success. |
| S03, A08, A09 | Separate missing, unreadable, invalid and expired metadata in `FileStore`. Quarantine uncertain pairs within quota and retry. Bound concurrent Android staging and stop at the limit plus one byte. Keep action errors independent of list refresh. | A temporary read fault recovers the original. Malformed metadata and interrupted uploads remain distinguishable. Unknown-size multi-select cleans partial files. Failed upload and delete errors survive a successful listing. |
| B09, docs/D08 | Filter upload names from both proxy log paths. Align archive action guidance, retained file ID, name, size and type, and relevant file reads with D-191. Resolve any conflict over implicit reads before widening access. | Check accepted and rejected synthetic uploads in application and proxy logs. Compare live, archived and mirror actions. Deleting a body leaves only the documented references. |

**W01 · 7.10.5**. A cancelled save reproduced a successful deletion on the test server. `web/e2e/writes.spec.ts` exercises a picker backed by Chromium's private file system. Cancellation, a refused or short response, a failed write or close and a mismatched copy leave the original on the server. A verified save deletes once. The ordinary browser download needs separate confirmation, including when the browser blocks the download. The native system dialogue is simulated.

**B09 and docs/D08**. Caddy 2.11.9 exposed a synthetic filename before the filter change. After it, both upload routes returned 200 from a local stand-in and 502 on a broken connection. Neither the access log nor the error log contained the marker. D-202 confirms the existing relevant-file rule. Chat retains the ID, name, size and media type after the body is deleted.

**S03**. Two sweeps reproduced the deletion of a sound body with damaged metadata. `FileStoreTest` now checks read failures, malformed metadata, a mismatched ID, orphan grace, expiry and interrupted uploads. All six cases and the API tests passed.

**Android download evidence**. Run `./gradlew testDebugUnitTest --tests '*SavedFilesTest*'`. The JVM cases cover same-name downloads, interrupted writes, an unknown-size input, zero or multiple updated rows and mismatched, missing or shortened readback. Device checks for the viewer and the two storage paths are separate.

<a id="4"></a>

## 4. Bind approval, execution and cancellation to one job

Use [D-190](../decisions.md) for explicit PC tasks. Ship the server's rejection of incomplete requests first. Add compatible polling and acknowledgement before showing confirmed cancellation. Update the installed worker as a separate release step.

**B03, 7.10.5.** `PcWorkTest` and `ApiTest` cover the exact limits, two different tails, a request from an older worker and a 201-step history. `python -m unittest discover -s worker/tests -p test_pc.py` covers the worker's own refusal and shortened history. The installed worker passed the single-instance and busy pairing checks. Android notification identity and expiry remain with A01 and A04.

**S10 and B26, 7.10.5.** `python -X tracemalloc=6 -W always::ResourceWarning -m unittest discover -s worker/tests -p test_pc.py -k RunTest` passed without warnings on Windows. The stand-in covers success, timeout, cancellation and an exception. Four runs in one process ended at the same handle count.

**S04, S06, S07, B04, B05 and docs/D20.** `./gradlew :server:test --tests '*PcRecoveryTest*' --tests '*PcWorkTest*' --tests '*WorkQueueTest*' --tests '*ApiTest*' --tests '*MailWorkTest*'` covers concurrent claims, a stop across restarts, pending delivery after a failed write, clearing chat and independent workers. `python -m unittest discover -s worker/tests` checks the shared lock, busy polls and saved replies with stand-ins. Both passed locally. Check both clients' wording and update the installed worker before relying on stop confirmation.

| Review IDs | Change | Evidence to keep |
|---|---|---|
| B03, A01, A04 | Reject requests that cannot show the complete action in `PcWork`. Label shortened history. Give Allow, Deny and Reply distinct Android intent identities per request. Settle atomically against the server clock. | Check 40-character tool and 4,000-character detail boundaries, two different tails and 201 history rows. Retain the first notification token while showing a second. Test delivery after expiry and timely acceptance with a delayed acknowledgement. |
| A10, B15 | Open the exact chat card by ID from a PC notification. | Cold launch, warm launch from Stats and an expired card all display the intended state. Action buttons still target that card alone. |
| S04, S06, B05, B04 | Share the worker lock and busy polling in continuous and one-shot modes. Limit claims atomically to one per worker. Keep stop requests by job until acknowledged. Say “Stopping” while uncertain. Explain partial effects, possible missing history and which ordinary jobs can retry. | Race two polls and both launch modes. Lose a stop response, disconnect and restart the server. A waiting stand-in stops on reconnection. One-shot takes no second job. An explicit job never requeues. |
| S07, S10, B26, docs/D20 | Commit completion and a bounded pending result together. Deliver it to chat once by job ID. Reap processes, drain and join readers and close streams on every exit. Document the six worker routes, hook, relay, tools and live self-test. | Interrupt between completion and chat write. Retry delivery without executing again. Check success, cancellation, timeout and exceptions with Python resource warnings enabled. No warnings or growing handle count. |

**A01, A04, A10 and B15**. Notification actions identify their message in the intent URI. The body opens the matching chat card. A server test reproduced a late approval accepted under the earlier phone timestamp. The same command now returns a refusal. `CommandApplierTest`, `PcWorkTest` and `PcFilesTest` cover expiry, retry, delayed polling and a second answer. Android 9 emulator checks exercised the retained intents, exact cards, both actions and expiry. See [device limits](results.md).

<a id="5"></a>

## 5. Bound message replacement and information sharing

| Review IDs | Change | Evidence to keep |
|---|---|---|
| state/D05, state/D09 | Validate the full backup and each dependent increment before marking coverage or caching success. On a valid history below half the held count, merge by message identity and upsert names. Only a complete non-shrunken history can replace days. | Omit a middle increment, then supply it. Keep provisional rows and retry on inconsistency. Try disjoint same-day IDs at lower, equal and higher daily totals, around the global half threshold. Confirm genuine deletions still propagate on a complete history. `MessagesRulesTest` covers both sides of half. `BackupReaderTest`, `MessagesTest`, `MessageStoreTest` and `ApiTest` cover a missing night, a bad intermediate count, preserved provisional rows, refusal by an old server, retry and same-day merges across all three sizes. |
| B06, A07 | Check focus at the point of reading a browser address. Clear cached matches when it ends. Check the Messages switch before parsing, cancel delayed work and clear cached conversations on disable or reset. | With fake readers, exercise idle, running, full-screen and a queued read across Stop or disable. No idle extraction or stale match. Verify unrelated accessibility duties still work. |
| B07, B12 | Keep private contact identity separate from stable neutral prompt labels. Apply to direct chats, group senders and look-ups. Split by final rendered length including context before handing work to either runner. Keep references and visible chats aligned. | Six busy synthetic chats reach both runners intact within the 40,000-character limit. No fallback numbers reach prompts. A single oversized chat is split or reported explicitly. `MessageStoreTest` covers backed-up and live fallback names. `MailWorkTest` compares three pairs of busy chats from the worker with the server's stub API requests, checks 150 whole messages and covers one oversized job. |
| B08, docs/D09, docs/D19 | Trace raw messages, queued prompts, derived items, deliberate chat quotes and push payloads separately. Prefer references in the replicated queue and reconstruct sensitive text from the separate store at execution. Describe Gmail task and triage scopes, exceptions, dates, WhatsApp items and draft availability. Distinguish revision, read request and alert pushes. | Put distinct synthetic markers in each path. Inspect disposable snapshots while queued and after completion, plus export and reset copies. Check missing source data at execution. Verify each push against its documented fields. `MailWorkTest` checks SQLite snapshots before claim, during execution and after completion, plus export, a reset copy and missing source data. `PhonePushesTest` covers the four push kinds. `SetupPageTest` checks source descriptions. |

**B06 and A07.** `BrowserChecksTest` covers idle, full-screen and deferred reads through a stop. `ScreenReadsTest` checks the delay and the cached conversation across a switch and reset. `MessagesTest` checks late notification delivery across both types of reset.

**Retention decision**. D-201 permits the short source quotation with a Needs you summary in replicated state. Exports and reset copies omit Needs you. Deliberate chat quotations can stay with chat in backups. Keep raw queued message text out of new replicas. Leave historical copies intact.

<a id="6"></a>

## 6. Preserve newer work

| Review IDs | Change | Evidence to keep |
|---|---|---|
| state/D01, state/D13 | Capture pre-import task IDs. Merge deletion markers by weekly rule and week before adding tasks. Replace only placeholders generated during this import. Surface conflicts with subsequent work. | Preserve an edited zero-minute task and respect a deleted week in either import direction. Repeat import and rollover. The next week still generates once. `BackupServiceTest` and `BackupTest` cover generated and edited weeks, repeat imports, both directions of deletion, conflict before any change and next week's rollover. |
| state/D03, W02 | Check the post-create snapshot at the owner before Undo. Compare the editing base before replacing a task. Reject conflicting edits with the draft intact. Use stable step identities for progress and migrate old rows without guessing between duplicates. | Edit notes, tick or time a step before offline Undo. With two clients reorder, add and remove steps with repeated titles during a title edit. No later work disappears or moves to another step. `OwnTaskRulesTest`, `OwnTasksTest`, `ConversationTest`, `TaskEditMigrationTest` and `SyncHarnessTest` cover repeated steps, legacy ids, edits and timers, old servers, late Undo and recovery of a rejected draft after restart. `writes.spec.ts` checks that a live conflict keeps the edit form open. |
| W03, B10, B11 | Validate note and rewrite limits on both clients and server. Report refusals and partial results per item. Clear only accepted input. | Check either side of 300 and 1,000 characters, ten existing notes, rules 20 and 21, an existing rule edit, mixed results and a lost response. Recover the exact draft. |
| state/D06, docs/D15 | Include the full written description in calendar fingerprints. Preserve ambiguous unmarked rows, including legacy matches without enough evidence. Update the read window, lesson exceptions, timed events and context consumers. | In a fake provider distinguish a true sync duplicate, a personal event and an appended note. Check the 24-hour lookback and 90-day horizon. Do not test bulk deletion on a real calendar. |

**D06 and docs/D15.** The old matcher selected an unmarked event with a note added to its description. `AppEventsTest` and `CalendarWriterTest` use a fake calendar for exact copies, identical rows, earlier fingerprints and edits between reading and deletion. The read starts 24 hours ago and ends after the 90th local day ahead. No bulk calendar cleanup is needed on a phone.

**W03, B10, B11 · Drafts**. `NotesAndRemindersTest` and `InstructionsTest` check the boundaries at the owner. `MemoryTest` and `ConversationTest` cover whole and partial refusals, including an existing rule at capacity. The browser tests interrupt a note after the server keeps it, retry the same command and type a newer draft. They also remove a task or instruction during an edit.

<a id="x"></a>

## X. Verify trust decisions separately

Start these checks alongside stage 0. Neither requires a live rotation to establish the risk.

| Review IDs | Proposed work | Condition for a live change |
|---|---|---|
| O03 | Separate upload, recovery and maintenance identities. In a disposable bucket prove the uploader can write, lacks delete and lifecycle authority, and a separate reader can restore. Verify actual B2 retention and Object Lock with an authorised account. | Confirm retention policy and a recoverable copy first. With approval, switch writers, verify a scheduled upload and independent import, then retire surplus authority. Keep a working fallback until verified. |
| O01 | D-6 ties the app and widget through signature permissions. Inventory both release paths and supported Android versions. Rehearse a supported update to privately held signing on a spare device with synthetic data. Preserve both installed apps and the committed keystore. | Require explicit approval across both repositories, verified in-place updates, provider access, retained data and a recovery path. If any fails, keep the existing arrangement and record the residual risk. Never regenerate the key or uninstall to make the test pass. |

Check R2 managed and custom domains, lifecycle, locks and token scope independently. Verify cloud network policy, messaging access, recovery-key custody and alert recipients with provider evidence. A denied configuration read leaves the setting unknown. Record only outcomes in the public repository. Keep missing evidence open through stage 13.

**Signing rehearsal for O01**

Both apps support Android 8 and use the same public signing identity for sideloaded updates. Decrastination holds the widget's signature permission. Keep both production identities unchanged until a separate decision covering both repositories.

- An Android 17 emulator ran both app packages with synthetic signing keys and private test markers. Removing the original signer's permission capability on the first update failed with a duplicate permission error.
- A staged update retained that capability during rotation. The reader updated first, then the widget. Both apps then accepted a lineage without the old permission capability. Both retained their markers. A real query of the widget's state succeeded at each step and after a further update signed for the new identity.
- The [Android v3.1 signing scheme](https://source.android.com/docs/security/features/apksigning/v3-1) supports a separate Android 13 signing threshold. With that threshold, the local verifier selected the old signer for API 28 and the new one for API 37. Older devices still rely on the public identity. A direct downgrade, revocation against a separate legacy caller and the real two-app change have not been tested. Keep an independently recoverable private key and rehearse forward recovery before any live change.

**Recovery evidence for O03 and stage 13**

The first private drill on 1 November 2026 matched all 14 stores in 26 seconds. The earlier `private/tools/restore_drill.py` documents that comparison. Its ordinary server launch is unsuitable for a restored commands database. Use the [isolated procedure](../spec/hosting.md#a-new-box-restoring-rolling-back). The deletion checks on 1 and 3 November (`private/tools/b2_refusals.py`) established the risk in D-144. Do not repeat them on live backups.

- A separate read-only key retrieved a nightly file from the private bucket. Its byte count matched. No SHA-1 or MD5 was available for comparison. The backup service imported it into isolated stores. Reopening preserved the expected task and chat IDs. A new export passed validation.
- Object Lock was enabled without default retention. The sampled file had neither a retention deadline nor a legal hold. The owner accepted the existing uploader's delete and lifecycle permissions under D-144 and declined disposable-bucket permission tests. No production key or policy changed.
- A local R2 point-in-time restore passed SQLite integrity checks. All store rows decoded as JSON. The off-host key authenticated the sealed credentials. The owner confirmed in the console that the public development URL was disabled, no custom domains or locks were configured and only the default multipart abort rule was present. API access to these settings was denied. Token scope remains unverified. The [handover](results.md) used an isolated test server.
