# December review results

All 130 entries have a release, test or decision below. The [first work list](protection.md) and [second work list](completion.md) give the individual cases. Each ID appears once in the table. A row with more than one release names the principal PR.

| Stage | Review IDs | PR | Evidence and limits |
|---|---|---|---|
| 0 | docs/D01, docs/D02 | [#256](https://github.com/ThomasWCode/Decrastination/pull/256) | Browser tests picked the numeric latest version before migration. Both TypeScript projects passed. |
| 1 | O02, B01 | [#259](https://github.com/ThomasWCode/Decrastination/pull/259) | Bootstrap and recovery checks kept interrupted restores isolated. The 7.10.7 handover test also interrupted reconciliation before and after the switch. |
| 1 | S02, B16 | [#260](https://github.com/ThomasWCode/Decrastination/pull/260) | Receipt replay, pruning, erasure and SQL upgrade passed. A private copy reopened twice with matching receipts. |
| 1 | state/D02, state/D10 | [#261](https://github.com/ThomasWCode/Decrastination/pull/261) | The sync harness refused an older revision and retried bounded UTF-8 batches. The upgraded phone synced with the previous server. |
| 2 | state/D07, state/D08, state/D04, S09 | [#261](https://github.com/ThomasWCode/Decrastination/pull/261) | Long sessions, date limits, simultaneous copy names, archive interruptions and read retries passed in backup tests. |
| 2 | S01 | [#261](https://github.com/ThomasWCode/Decrastination/pull/261) | A failed local copy prevented queueing. Restart and lost acknowledgement tests preserved the original outcome. |
| 2 | B02, A12, docs/D17, docs/D18 | [#261](https://github.com/ThomasWCode/Decrastination/pull/261) | Backup views, reset descriptions, missing stores and browser confirmations were checked. Live reset and export were deliberately avoided. |
| 2 | W04 | [#261](https://github.com/ThomasWCode/Decrastination/pull/261) | Import and stale preview checks preserved active controls. The browser covered a running job. See D-200. |
| 3 | W01, S05 | [#260](https://github.com/ThomasWCode/Decrastination/pull/260) | The browser picker simulation and worker tests preserved originals on refusal, short responses and interrupted saves. |
| 3 | S03, B09, docs/D08 | [#260](https://github.com/ThomasWCode/Decrastination/pull/260) | File metadata tests and both proxy log paths passed with synthetic filenames. D-202 covers relevant files. |
| 3 | A02, A03, A06 | [#261](https://github.com/ThomasWCode/Decrastination/pull/261) | JVM and emulator checks covered same-name downloads, interruption, content URIs, media types and readback. The current Android path also wrote backup rows. |
| 3 | A08, A09 | [#261](https://github.com/ThomasWCode/Decrastination/pull/261) | The unknown-length stream test stopped one byte past the limit. Reviewed the serial picker loop and separate file errors. A live multi-select failure remains unverified. |
| 4 | B03, S10, B26 | [#260](https://github.com/ThomasWCode/Decrastination/pull/260) | Approval limits, earlier workers and shortened history were checked. Windows child-process and resource checks passed. |
| 4 | A01, A04, A10, B15 | [#261](https://github.com/ThomasWCode/Decrastination/pull/261) | Android 9 retained distinct actions, opened the requested cards and refused an expired approval. Server tests covered late delivery. |
| 4 | S04, S06, B05, B04, S07, docs/D20 | [#261](https://github.com/ThomasWCode/Decrastination/pull/261) | Queue, stop, retry and recovery tests passed. A revoked worker needs a separate owner check. Windows enforced the single worker lock and retried an encrypted result once. |
| 5 | state/D05, state/D09 | [#261](https://github.com/ThomasWCode/Decrastination/pull/261) | Incomplete sequences and reduced history merged safely across the client and server tests. |
| 5 | B06, A07 | [#261](https://github.com/ThomasWCode/Decrastination/pull/261) | Fake readers covered idle focus, deferred callbacks and disabling or resetting message reads. |
| 5 | B07, B12, B08, docs/D09, docs/D19 | [#261](https://github.com/ThomasWCode/Decrastination/pull/261) | Queue snapshots, model stand-ins, export, reset and push checks covered the agreed boundaries. D-201 keeps short source quotations with summaries. |
| 6 | state/D01, state/D13 | [#261](https://github.com/ThomasWCode/Decrastination/pull/261) | Weekly imports preserved edits and deletion markers. Repeat import and rollover passed. |
| 6 | W03, B10, B11 | [#261](https://github.com/ThomasWCode/Decrastination/pull/261) | Owner and browser tests covered limits, partial success and newer drafts after lost replies. |
| 6 | state/D06, docs/D15 | [#261](https://github.com/ThomasWCode/Decrastination/pull/261) | A fake calendar reproduced the old false match. A changed description now protects the event. |
| 6 | state/D03, W02 | [#262](https://github.com/ThomasWCode/Decrastination/pull/262) | Stable step IDs, edit conflicts, late Undo and lost acknowledgements were checked. Unconfirmed older saves without a receipt become reviewable drafts. |
| 7 | W09, A11, B14 | [#262](https://github.com/ThomasWCode/Decrastination/pull/262) | Widget, task and command tests identified the displayed session and rejected stale starts and stops. |
| 7 | W08, W12 | [#261](https://github.com/ThomasWCode/Decrastination/pull/261) | Browser edits preserved exact instants in two time zones. Event duration and work estimates stayed separate. |
| 7 | W10, B19 | [#260](https://github.com/ThomasWCode/Decrastination/pull/260) | The settings tests preserved later changes during saves and enforced the shared limits. |
| 7 | B24, A13, docs/D16 | [#261](https://github.com/ThomasWCode/Decrastination/pull/261) | Progress notifications survived cancellation in both orders on Android 9. The current timer controls and wording are in 7.10.7. |
| 8 | A05 | [#261](https://github.com/ThomasWCode/Decrastination/pull/261) | The Android send paths clear pending state on exit. Revoking a live picker grant mid-send remains a device check. |
| 8 | W06, W07, W05, W14, W20 | [#260](https://github.com/ThomasWCode/Decrastination/pull/260) | The browser tests covered in-flight photos, distinct drafts, interrupted sends, sign-out and expired pairing codes. Android pairing is in 7.10.6. |
| 8 | W13, W17, B17, W18, B18, W15, W16, W19 | [#260](https://github.com/ThomasWCode/Decrastination/pull/260) | The browser checked explanations, mirror ratings, completion counts, narrow pages, keyboard focus and navigation. |
| 8 | B20 | [#261](https://github.com/ThomasWCode/Decrastination/pull/261) | Worker pairing tests covered omission, explicit selection and clearing the browser. |
| 9 | O06 | [#262](https://github.com/ThomasWCode/Decrastination/pull/262) | The release harness covered interrupted promotion, mismatched and mislabelled pairs, preflight failure and rollback. An isolated pair on the host served Work. |
| 9 | S08, O05 | [#262](https://github.com/ThomasWCode/Decrastination/pull/262) | Scheduler and backup tests covered read failures, recovery, cancellation and separate destination outcomes. |
| 9 | W11 | [#260](https://github.com/ThomasWCode/Decrastination/pull/260) | Delayed and out-of-order switch reads were tested across two clients. |
| 9 | O04, O07, docs/D21, B25 | [#262](https://github.com/ThomasWCode/Decrastination/pull/262) | Timer and server tests covered deployment holds, replication drift, counter resets, sleep and expiry on wake. |
| 9 | O08 | [#262](https://github.com/ThomasWCode/Decrastination/pull/262) | The server heartbeat is configured and active. The owner declined a separate website monitor. Recipient and alert delivery remain unverified. |
| 10 | state/D11, docs/D24, state/D12, docs/D14 | [#262](https://github.com/ThomasWCode/Decrastination/pull/262) | Timetable tests, the offline source probe and cache tests covered reassignment, an empty timetable, two accounts and linked tasks. |
| 10 | B13, B21, B22, docs/D11 | [#262](https://github.com/ThomasWCode/Decrastination/pull/262) | Mode-specific credentials, final media limits and repair accounting were checked with stand-ins. |
| 10 | docs/D10, docs/D12, B23, docs/D13 | [#262](https://github.com/ThomasWCode/Decrastination/pull/262) | Golden prompts, generated guidance and learning tests checked triggers, late assessments in completion order and recorded counts. |
| 11 | B27, B28 | [#257](https://github.com/ThomasWCode/Decrastination/pull/257) | Fake device failures preserved the previous capture and produced a failed calendar check. The live phone check ran read-only. |
| 11 | docs/D03, docs/D04 | [#258](https://github.com/ThomasWCode/Decrastination/pull/258) | The route map, optional screenshots and a temporary PR comparison covered the previous gaps. |
| 11 | docs/D05, docs/D07, docs/D06, docs/D22, docs/D23, U11 | [#262](https://github.com/ThomasWCode/Decrastination/pull/262) | The offline Claude stub, fixture ordering, Python checks and workflow comparison covered current instructions and review triggers. |
| 12 | U01 | [#262](https://github.com/ThomasWCode/Decrastination/pull/262) | Of 192 import candidates, 186 were removed in one commit. One was already gone. Three callers and two documentation links still use theirs. |
| 12 | U02, U03, U14 | [#262](https://github.com/ThomasWCode/Decrastination/pull/262) | Ten deliberate regressions failed their replacement tests. All 347 focused checks and six dependency comparisons passed. The app still uses coroutine tests. |
| 12 | U04, U05, U07 | [#262](https://github.com/ThomasWCode/Decrastination/pull/262) | Checked setup scripts and manifest consumers. Removed unused requests, click events and presentation code. Narrow browser checks covered both themes. |
| 12 | U06, U08, U09, U10 | [#262](https://github.com/ThomasWCode/Decrastination/pull/262) | View compatibility, field-level Undo, queue states, turn limits and archive months have focused tests. |
| 12 | U12, U13 | [#262](https://github.com/ThomasWCode/Decrastination/pull/262) | Legacy contract tests covered old records, replay time, held notifications, reserved numbers and calendar payloads. |
| X | O01 | [#262](https://github.com/ThomasWCode/Decrastination/pull/262) | A phased two-app update with disposable keys passed on Android 17 after direct removal of the old permission failed. No production signing change. |
| X | O03 | [#262](https://github.com/ThomasWCode/Decrastination/pull/262) | A separate key recovered an unretained nightly copy. The owner accepted live uploader permissions and declined disposable bucket tests. |

## 13. Recovery and release checks

- **R2**. The isolated restore passed SQLite integrity and credential authentication. All 18 store rows held valid JSON. Against a later live read, 17 hashes matched and one revision had advanced. No unexplained difference appeared. The new server code also opened a copy twice. It retained the same task and chat IDs and command receipts. The restored database never served traffic, scheduled work or replicated.
- **B2**. A separate read-only key retrieved a nightly copy. Its byte length matched. No independent checksum was available. An isolated import, reopen and export preserved the expected own tasks and chat. Nightly copies exclude raw message history and file bodies. Changes made after the copy need separate reconciliation.
- **Handover**. A temporary server exercised both website modes and an older protocol client. A newer phone refused the older revision. An interrupted switch, a lost reply and a restart still produced one job. No live restore or deletion was attempted.
- **Phone**. The 7.10.6 install followed a private migration rehearsal, an APK and data backup and an empty queue check. The installed build matched the local APK. All enabled accessibility services were bound after upgrade. Sync worked with the previous server. No crash or stray app calendar entry appeared. The 7.10.7 rehearsal preserved all 59 existing lists and added one empty draft list.
- **Android variants**. Android 9 ran the approval actions through retained notification intents with synthetic chat. The first activity launch, returning from Stats and an expired request all opened the intended card. The Android 17 emulator used the same application bytes with uncompressed DEX for the storage check. System notification shade taps, a completely terminated process, third-party viewers and real lock-screen presentation remain unverified. The phone hides private notification content in its current settings.
- **Release checks**. See each PR for the build and release evidence. The paired updater checks an isolated HTTP preview before changing the live site. Verify the public HTTPS site, JavaScript, both running images, replication and phone sync separately after promotion. The deployment check belongs to the release because publishing requires a merge.

## Decisions and remaining risks

- O01 and O03 have separate [rehearsal evidence](protection.md#x). Production signers and backup authority are unchanged. A compromised uploader can still delete backups or change lifecycle rules. The public signing identity remains in use. Either switch needs separate owner approval.
- R2 console settings were checked by the owner. Independent API inspection and token scope remain unverified. The server heartbeat does not cover a website-only outage.
- Real calendar deletion, changes to other apps and a live PC job were excluded from the drills. Use disposable inputs for the remaining device paths. No paid job or destructive action is required to verify an install.
- The separate dependency queue includes the Vite advisory `GHSA-p4f5-76q4-ffq7` and the minimatch advisories `GHSA-g3hv-75wg-m249` and `GHSA-c859-jr93-m5j4`. These sit outside the two December reviews.
