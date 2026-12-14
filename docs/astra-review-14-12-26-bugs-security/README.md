# Decrastination · Bug and security review

**14 December 2026 · Version 7.10.3 · `main` at `8de4b86d019f`**

- **64 findings, including 19 P1s.** The most urgent failures involve resets and recovery. A reset that the phone reported as refused later changed the server, and a restarted phone accepted older state despite having a newer copy. The browser also deleted a file after a refused download. These results came from synthetic data.
- **Live status.** The website and server responded, the six checked deployment files matched source, and R2’s newest upload advanced between checks. B2 reported a private bucket. Public access to R2 and current B2 retention protection remain unverified. There is no evidence from this review that a live account was compromised or that the owner lost data.
- **Quality of evidence.** 520 existing tests passed. Additional local checks supplied direct evidence for 22 findings, including 11 P1s. Other entries explain what the source, platform contracts, configuration or monitoring records establish. The count includes documented design risks. P1 reflects potential harm under the stated conditions. Some P1 triggers are rare.
- **Scope.** This is a defensive review of the current project and selected live controls. The [verification record](verification.md) describes the coverage, outstanding checks and commands. The results cannot certify every execution path, dependency or external permission. The report is the only deliverable. No product change, deployment, key rotation or production data operation was made to fix the issues.

## Where to start

| Area | P1 | P2 | P3 | P4 | Total |
|---|---:|---:|---:|---:|---:|
| [Shared state, backups, sync and data sources](state.md) | 6 | 6 | 1 | 0 | 13 |
| [Server and PC worker](server-worker.md) | 4 | 4 | 2 | 0 | 10 |
| [Website and shared editing behaviour](web.md) | 3 | 8 | 6 | 3 | 20 |
| [Android app and notifications](android.md) | 3 | 3 | 6 | 1 | 13 |
| [Hosting, R2, B2, deployment and signing](operations.md) | 3 | 3 | 2 | 0 | 8 |
| **Total** | **19** | **24** | **17** | **4** | **64** |

## Recommended order of work

1. **Protect the newest state before any restore or reset.** Keep the last accepted revision separate from forced refresh, prevent a refused reset from reaching the queue, preserve receipts for destructive actions and reserve unique recovery files. Make the documented reconciliation step part of restoring the box. See [D02](state.md#d02), [S01](server-worker.md#s01), [S02](server-worker.md#s02), [D04](state.md#d04) and [O02](operations.md#o02).
2. **Keep the original until a save is verified.** Until fixed, leave **Delete after downloading** unticked, open the saved file and check it before manually deleting the server copy. Keep intact file bodies when metadata is unreadable. See [W01](web.md#w01), [A02](android.md#a02), [A03](android.md#a03), [S03](server-worker.md#s03) and [S05](server-worker.md#s05).
3. **Protect approvals and cancellation.** Bind each notification to the exact decision, enforce expiry using the server’s clock and retain PC stop requests until acknowledged. A stop recorded on the box is insufficient evidence that the PC stopped. See [A01](android.md#a01), [A04](android.md#a04), [S04](server-worker.md#s04) and [S06](server-worker.md#s06).
4. **Protect edits made after an earlier snapshot.** Use stable task and step identities, detect intervening edits on undo and import, and preserve messages when a source history unexpectedly shrinks. See [D01](state.md#d01), [D03](state.md#d03), [W02](web.md#w02), [D05](state.md#d05) and [D09](state.md#d09).
5. **Verify recovery independently.** Exercise both backup formats on isolated infrastructure, check public domain and retention controls with the provider, narrow the backup writer and plan the Android signing migration with the widget. Include valid dates and long timers in the drill. See [the live observations](operations.md), [D07](state.md#d07) and [D08](state.md#d08).

## Reading the register

- Each ID opens the relevant source references, conditions, consequence and proposed fix or test. The IDs belong to this report. Historical project decisions and plan references such as D-191 remain separate.
- **Local harness** means the key behaviour was exercised with synthetic state, mocked I/O or a specific internal rule. **Local Chromium** means a real browser exercised the local site. [Verification details](verification.md) specify exactly which step ran. **Source review** means the path was traced without reproducing the complete scenario.
- The same user action can expose distinct defects at different points. For example, O02 concerns restoring the server, D02 concerns accepting its revision, and S02 concerns deduplicating a delayed command. Each needs a separate correction.

## P1 · Data loss, unintended authority or comparable harm

| ID | Finding | Evidence |
|---|---|---|
| [D02](state.md#d02) | A full pull can overwrite the phone with an older server copy | Local harness |
| [S01](server-worker.md#s01) | A reset refused on the phone can still clear server data | Local harness |
| [S02](server-worker.md#s02) | A lost acknowledgement can repeat a destructive command after 90 days | Local harness |
| [D04](state.md#d04) | A second reset can overwrite the first reset's recovery file | Local harness |
| [O02](operations.md#o02) | Automated disaster recovery can expose a rolled-back database before reconciliation | Recovery procedure and code |
| [W01](web.md#w01) | Delete after downloading can remove the only copy before the browser saves it | Local Chromium |
| [S03](server-worker.md#s03) | A metadata read failure can lead to permanent deletion of a valid file | Local harness |
| [A02](android.md#a02) | A second download can destroy the first on Android 8 and 9 | Source · Android 8–9 |
| [A03](android.md#a03) | An unpublished download or backup can count as saved | Android contract · provider dependent |
| [D01](state.md#d01) | Importing a backup can overwrite newer edits to a weekly task | Local harness |
| [D03](state.md#d03) | Undo on a task Felix added can discard subsequent work | Source review |
| [W02](web.md#w02) | Saving an old task form can move progress to the wrong steps | Local harness |
| [W03](web.md#w03) | Task notes silently lose text beyond 300 characters | Local Chromium |
| [D05](state.md#d05) | A much smaller WhatsApp backup can delete existing messages | Local harness |
| [D06](state.md#d06) | Calendar cleanup can delete a personal copy with added notes | Documented design risk |
| [S04](server-worker.md#s04) | A PC job can continue after the server reports it cut off | Local harness |
| [A01](android.md#a01) | A notification button can answer a different PC request | Android contract · timing dependent |
| [O01](operations.md#o01) | The shared Android signing key cannot prove who produced a build | Documented trust decision |
| [O03](operations.md#o03) | The nightly backup writer has authority to remove backup history | Live key metadata · known risk |

## P2 · Major disruption or a significant risk to privacy or recovery

| ID | Finding | Evidence |
|---|---|---|
| [D07](state.md#d07) | A valid date edit can stop nightly backups and most resets | Local harness |
| [D08](state.md#d08) | Timer overruns can make an otherwise valid backup unrestorable | Local harness |
| [D09](state.md#d09) | An incomplete WhatsApp increment chain can replace good history | Source · incomplete history |
| [D10](state.md#d10) | A large offline queue can block every subsequent sync | Source · capacity limit |
| [D11](state.md#d11) | Keeping the previous timetable still moves class deadlines | Source review |
| [D12](state.md#d12) | Changing Gmail accounts can reuse the previous mailbox's cache | Source · account change |
| [A04](android.md#a04) | A delayed phone answer can pass the PC step deadline | Source · timing dependent |
| [A05](android.md#a05) | A failed attachment can disable every chat send | Source review |
| [A06](android.md#a06) | Opening a saved download can crash on Android 8 and 9 | Android contract · Android 8–9 |
| [W04](web.md#w04) | Restoring a backup can silently change Claude’s switch and spending cap | Documented design risk |
| [W05](web.md#w05) | A second tab keeps private information on screen after sign-out | Local Chromium |
| [W06](web.md#w06) | A failed chat send can swallow the next draft or repeat an action | Source review |
| [W07](web.md#w07) | A slow photo can attach to the following chat message | Source review |
| [W08](web.md#w08) | A title edit resets an exact start time to midnight | Source review |
| [W09](web.md#w09) | A stale Stop button can end a different focus session | Source review |
| [W10](web.md#w10) | An earlier save can erase newer edits and report success | Source review |
| [W11](web.md#w11) | The switches can keep showing old R2 and Claude states | Source review |
| [S05](server-worker.md#s05) | A short download is installed as a complete file on the PC | Local harness |
| [S06](server-worker.md#s06) | Two runs of the same worker can hold different jobs simultaneously | Local harness |
| [S07](server-worker.md#s07) | A completed PC job can lose the result intended for chat | Local harness |
| [S08](server-worker.md#s08) | A transient database read error can stop every scheduled job | Source · database fault |
| [O04](operations.md#o04) | Switching R2 off reports intent without confirming that uploads stopped | Deployment code |
| [O05](operations.md#o05) | Losing the B2 destination can count as a successful night | Local harness |
| [O06](operations.md#o06) | Server and website releases can deploy as a mismatched pair | Release workflow |

## P3 · Limited or recoverable impact

| ID | Finding | Evidence |
|---|---|---|
| [D13](state.md#d13) | Restoring an older backup can revive a deleted week | Local harness |
| [A07](android.md#a07) | Switching off WhatsApp still leaves message content in memory | Source review |
| [A08](android.md#a08) | Unknown-size uploads can fill the phone before the size check | Source review |
| [A09](android.md#a09) | A failed upload or deletion can appear to have succeeded | Source review |
| [A10](android.md#a10) | Tapping a PC notification opens Work instead of the question | Source review |
| [A11](android.md#a11) | A stale widget can do the opposite of its timer button | Source review |
| [A12](android.md#a12) | The backup prompt omits private chat content | Source review |
| [W12](web.md#w12) | Events added without a duration occupy 40 minutes instead of an hour | Source review |
| [W13](web.md#w13) | An empty photo reading conceals the reason and any question | Source review |
| [W14](web.md#w14) | Signing out disappears while the box sleeps | Source review |
| [W15](web.md#w15) | The navigation bar forces narrow screens to scroll sideways | Local Chromium |
| [W16](web.md#w16) | The Work address can reopen a different task | Source review |
| [W17](web.md#w17) | The website offers to change ratings while the server is mirroring | Source review |
| [S09](server-worker.md#s09) | A failed backup assessment can look like a clean one | Source · assessment failure |
| [S10](server-worker.md#s10) | Worker processes leave output streams unclosed | Worker test warnings |
| [O07](operations.md#o07) | A reset upload counter can temporarily clear a stalled-stream alert | Local harness |
| [O08](operations.md#o08) | The heartbeat can stay healthy while the public website is unavailable | Documented monitoring gap |

## P4 · Minor presentation or usability issues

| ID | Finding | Evidence |
|---|---|---|
| [A13](android.md#a13) | Two screens describe features removed in version 7 | Source review |
| [W18](web.md#w18) | The Stats legend names the wrong measure | Source review |
| [W19](web.md#w19) | Keyboard focus disappears on the chat attachment controls | Source review |
| [W20](web.md#w20) | Expired pairing codes remain on display | Source review |
