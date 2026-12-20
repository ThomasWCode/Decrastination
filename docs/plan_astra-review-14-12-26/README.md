# December Astra reviews · implementation plan

[Release evidence and remaining risks](results.md) tracks all 130 findings. The stages below describe the original plan and estimates.

**Protect the newest recoverable copy first.** Start with the restore procedure and the phone's revision check. A perfectly valid old database can still destroy newer work. Fix reset and retry together before relying on either in a recovery drill.

The first milestone takes **2 h 45 min to 4 h 10 min** of active work for stages 0–2. Allow **14 h 25 min to 22 h** for the whole plan, including isolated work on signing and backup permissions. These are estimates for one agent. Waiting for access, decisions, devices, reviews and deployments adds elapsed time.

## Scope

Both reviews cover 7.10.3 at `8de4b86d019f`. The two work lists below assign every entry to one stage. A row can cover several reports of the same failure. Keep the IDs separate when checking the result.

| Local review under `docs/` | Identifiers in this plan | Entries | P1 |
|---|---|---:|---:|
| `astra-review-14-12-26-bugs-security` | `state/Dnn`, A, O, S, W | 64 | 19 |
| `astra-review-14-12-26-docs-unused-code` | `docs/Dnn`, B, U | 66 | 12 |
| Total | [Stages 0–6 and X](protection.md) · [Stages 7–13](completion.md) | 130 | 31 |

The identifiers refer to the local reports. Hyphenated numbers such as D-181 refer to [project decisions](../decisions.md). The import CSV supplies evidence for one cleanup entry. The 31 P1 entries include overlaps and known risks. They do not establish 31 incidents.

## Order and time

Each row is a work package. Split it into separate PRs wherever deployment, rollback or testing differs. The order below assumes one agent. The third column gives the earliest start if work overlaps.

| Stage | Result required | Start after | Active minutes |
|---|---|---|---:|
| [0](protection.md#0) | Trust the browser fixtures and type checks | Now | 30–45 |
| [1](protection.md#1) | Fence off restored databases and preserve command receipts | Now, alongside 0 | 75–110 |
| [2](protection.md#2) | Refused resets stay refused and copies restore | 1 for command changes | 60–95 |
| [3](protection.md#3) | Files survive failed saves on all clients | Now, use 0 for browser proof | 55–85 |
| [4](protection.md#4) | Approve exactly one action and confirm cancellation | Now, coordinate queue changes with 5 | 75–110 |
| [5](protection.md#5) | Protect message history and restrict private inputs | Now, agree the queue format with 4 | 75–110 |
| [6](protection.md#6) | Preserve work across import, undo and concurrent edits | 2 for import, 0 for forms | 75–110 |
| [7](completion.md#7) | Target the right timer and preserve form values | 6 for shared task edits | 60–90 |
| [8](completion.md#8) | Keep chats, sessions and navigation consistent | 0 and 4 | 55–80 |
| [9](completion.md#9) | Verify running services, backups and paired releases | 1, design the release check immediately | 65–100 |
| [10](completion.md#10) | Align source reads, model costs and learning | 5 for shared readers | 55–85 |
| [11](completion.md#11) | Make release checks and current instructions reproducible | 0, finish after behaviour changes | 40–65 |
| [12](completion.md#12) | Remove only proven dead code | 7–11 on the rebased tree | 50–80 |
| [13](completion.md#13) | Rehearse recovery and account for every finding | 1–12, include available X evidence | 35–55 |
| [X](protection.md#x) | Verify backup authority and rehearse signing separately | Start with 0 | 60–100 |

- **Through stage 6** allow 7 h 25 min to 11 h 5 min. This covers all P1 entries except the two trust decisions in X. Bring forward the browser delete safeguard and oversized approval refusal as independent changes.
- **Stages 7–13** add 6 h to 9 h 15 min. X adds 1 h to 1 h 40 min for investigation and rehearsal. A production signing migration needs its own estimate once feasibility is known.
- Estimates include coding, focused tests, local checks, spec changes and recording evidence. They assume warm builds and disposable environments ready to use. The last eight successful PR runs of [CI](../../.github/workflows/ci.yml) sampled on 14 December took roughly 8–12 minutes each. Overlap those waits with the next independent change. Reforecast after stage 2 using measured time and the actual number of PRs.
- Keep stacks short. Serialise changes to `Command`, `Replica`, `WorkQueue` and shared store shapes. Use independent branches for the browser, deployment and Android work. Move stage 9's image pairing ahead of any rollout that cannot tolerate mixed server and web versions.

## First PRs

| Change | Can ship when |
|---|---|
| Restore safeguard and recovery instructions | An interrupted rebuild stays isolated on its next start. Ship this independently of the phone. |
| Browser test baseline | The current fixture loads before migration and CI checks the test code. |
| Browser file deletion and PC approval refusal, one PR each | The browser keeps the original on failure. The server refuses an incomplete approval even from an older worker. |
| Replay receipts and server revision checks | Previous clients still work and a repeated destructive request cannot run again. |
| Phone sync and reset changes | The new phone runs safely against the current server. Activate changes requiring new server support only after verifying that support. |

## Decisions that affect scope

Keep working on independent cases while each choice is open. Record approved policy changes in [decisions](../decisions.md).

- **Before import and file changes**, agree whether restoring settings may change spending controls and whether file reads need an explicit request. Prefer a separate confirmation for control changes. Keep file access within the existing agreed scope.
- **Before changing retained data**, distinguish raw messages from derived quotations. Decide which may survive in backups. Do not delete historical data to implement a new rule.
- **Before changing sleep and learning**, settle what maintenance may continue during sleep and whether late answers should reorder learning. Preserve the current learning order unless a migration is agreed.
- **Before live trust changes**, require the provider checks and two-app rehearsal in X. Schedule them independently so an unavailable spare device does not hold up unrelated fixes.

## Before the first fix

- Keep the server original until the downloaded file opens and has the expected contents. Leave automatic deletion off.
- Treat a refused reset with a queued entry as unresolved. Preserve the outbox and both copies before investigating. Do not retry it blindly.
- Keep a restored database isolated. Do not start normal traffic, background jobs or replication until reconciliation succeeds.
- Treat a cut PC job as potentially still running until the worker confirms it stopped. Check its effects before giving any replacement instruction.

## Shipping each change

1. Recheck the finding on the current branch. Reproduce it with synthetic inputs or a controlled failure. Record a passing control as well. If already fixed, cite the test and commit. A review suggestion alone is insufficient evidence for deletion or a policy change.
2. Keep each change with its regression test and relevant [spec](../spec/). Separate mechanical moves, behaviour changes and dependency removal. Choose the next free release version when branching. Follow [development](../development.md) for the full checks and review rules.
3. For a stored shape, follow [data and migrations](../plan_v4/data-and-migrations.md) and D-94. Update version pins and synthetic fixtures. Test every earlier shape, a second load, partial backup imports and queued actions. Rehearse on a private copy. Test SQL upgrades with the previous database too.
4. Add compatible readers before switching writers. Exercise current and previous protocol clients under D-138. Fail safely on unsupported destructive actions. Back up the installed APK and data before each install. Check the final phone build before merging device changes. Install store or protocol changes before the server deploys. Stage commands-mode examples on a disposable server because a pull replaces phone-only edits.
5. After deployment verify both image identities, protocol, sync and one representative view. Keep any branch image pinned until the main image job succeeds. If checks fail, pause rollout and preserve the database and outbox. Revert the image pair only if both can read the current data. Otherwise repair forwards or use the isolated recovery procedure.

Record each row's PR, test or drill, outcome and remaining risk in [results.md](results.md) as work lands. Split a row if one ID needs a different outcome. Leave an unverified provider setting or device path open. Keep real data and drill output private.
