# Server, command handling and PC worker

- Examples marked **Reproduced** used temporary local files, simulated responses or SQLite databases with synthetic state. They describe the mechanism and its limits. Every follow-up test below is a proposed regression check.
- Server and worker tests used the repository’s stand-ins. No assistant job ran on the owner’s PC or in a signed-in browser.

<a id="s01"></a>

## P1 · S01 · A reset refused on the phone can still clear server data

- In commands mode, a person can see “Nothing was reset” when the phone cannot make a restorable copy. The reset can still run on the server as soon as the queue is sent. The server may hold different data or have enough space to save the copy. It changes the authoritative state, and the next pull brings that change back to the phone.
- [SettingsActivity.kt:587–594](../../app/src/main/java/com/thomaswcode/decrastination/ui/SettingsActivity.kt#L587-L594) displays the local result from [AppGraph.kt:694–698](../../app/src/main/java/com/thomaswcode/decrastination/AppGraph.kt#L694-L698). [Command.kt:187–198](../../engine/src/main/kotlin/com/thomaswcode/decrastination/sync/protocol/Command.kt#L187-L198) records the command before running it. The ordinary refusal at [BackupService.kt:319–335](../../engine/src/main/kotlin/com/thomaswcode/decrastination/data/BackupService.kt#L319-L335) leaves the command in place. [Actions.kt:392–401](../../engine/src/main/kotlin/com/thomaswcode/decrastination/sync/protocol/Actions.kt#L392-L401) recognises a refusal, but [CommandApplier.kt:74–91](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/CommandApplier.kt#L74-L91) evaluates the server’s own result.
- **Reproduced.** With a one-byte test backup limit on the phone, a calibration reset reported a refusal and left one pending command. The standard server accepted it and changed the calibration timestamp. A server-side reset copy may permit recovery. This is an unexpected destructive action despite an explicit refusal.
- Validate and reserve a recovery copy before committing a reset to the queue. Where the server decides, show a pending state until its answer arrives. Test over-limit copies, unavailable storage, a restart between steps and a server refusal after a local success.

<a id="s02"></a>

## P1 · S02 · A lost acknowledgement can repeat a destructive command after 90 days

- A phone sends a reset. The server commits it, but the response is lost. The phone remains offline while new work accumulates through the website. Once the command record ages out, sending the same ID again clears the new work as well. The first execution and the second execution can each succeed.
- [Replica.kt:302–313](../../engine/src/main/kotlin/com/thomaswcode/decrastination/sync/Replica.kt#L302-L313) removes acknowledged IDs only. [CommandApplier.kt:70–90](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/CommandApplier.kt#L70-L90) and [CommandApplier.kt:107–128](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/CommandApplier.kt#L107-L128) rely on the commands table for deduplication. [ServerGraph.kt:844–848](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/ServerGraph.kt#L844-L848) removes entries using [SqliteBackend.kt:164–171](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/SqliteBackend.kt#L164-L171) and the [90-day limit](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/SqliteBackend.kt#L251-L252). There is no matching age limit on this replay path. The reset acts on current records at [BackupService.kt:345–375](../../engine/src/main/kotlin/com/thomaswcode/decrastination/data/BackupService.kt#L345-L375).
- **Reproduced.** Replaying the same chat reset with its receipt present preserved one new message. After calling the normal pruning function with a simulated future cutoff, replay left zero. The test accelerated retention and did not simulate 90 days of real usage. A successful recovery copy mitigates the damage. An old command can also reuse its original timestamp, relevant to D04.
- Keep minimal durable receipts for destructive commands separately from their large payloads, or require the client to reconcile old unacknowledged actions before replay. Test the same ID under the limit, at expiry and after a long outage.

<a id="s03"></a>

## P1 · S03 · A metadata read failure can lead to permanent deletion of a valid file

- [FileStore.kt:94–106](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/FileStore.kt#L94-L106) removes metadata on a failed read. [FileStore.kt:121–127](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/FileStore.kt#L121-L127) collapses an I/O failure and a decoding error into the same missing result. Once the metadata is gone the body is classified as an orphan and deleted, either on that pass or the next one. [ServerGraph.kt:386–410](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/ServerGraph.kt#L386-L410) runs this at startup and daily.
- **Reproduced.** A freshly uploaded three-byte body with a deliberately damaged metadata file did not survive two sweeps. The body was intact, within quota and less than a week old. A momentary I/O failure reaches the same branch. This is outside the ordinary age and size eviction policy. [Files have no storage backup](../spec/hosting.md#L62-L64).
- Separate unreadable, invalid, absent and expired states. Quarantine a suspect pair, retry with a grace period and expose a recovery warning. Test a read that fails once and succeeds on retry, a malformed record and an interrupted upload.

<a id="s04"></a>

## P1 · S04 · A PC job can continue after the server reports it cut off

- Choosing **Cut it off** records the PC job as over and tells the chat before the worker confirms that it stopped. The instruction to stop is a process-local map. If the box restarts between the decision and the next successful busy poll, the queue remembers the closure and the new process has no stop instruction. An already running local task can keep changing files. New server-mediated requests still have their own checks.
- See [PcWork.kt:147–159](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/PcWork.kt#L147-L159), [ServerGraph.kt:537–544](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/ServerGraph.kt#L537-L544), [ServerGraph.kt:569–578](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/ServerGraph.kt#L569-L578), [Api.kt:383–390](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/Api.kt#L383-L390) and [worker.py:438–449](../../worker/worker.py#L438-L449). The worker only sets its cancellation signal when the returned ID matches. [pc.py:407–418](../../worker/pc.py#L407-L418) waits for that signal or its own time limit. The normal job budget is [30 minutes](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/PcWork.kt#L171-L173).
- **Reproduced at the control boundary.** A stop for a synthetic PC job was available immediately after the switch and absent after reconstructing the server graph over the same database. No real process was instructed to change files. Independently, the documented one-shot mode [joins the job without further polls](../../worker/worker.py#L666-L672), so that mode can miss cancellation even with a healthy server.
- Persist the stop against the job until acknowledgement. Have busy polls report which job is running and reconcile it against the durable state. Show “Stopping” until confirmed. Use the same cancellation loop in one-shot mode. Test a missed answer, server restart, temporary loss of connectivity and one-shot execution with a harmless waiting stand-in.

<a id="s05"></a>

## P2 · S05 · A short download is installed as a complete file on the PC

- [worker.py:222–243](../../worker/worker.py#L222-L243) writes a temporary file, copies until the stream ends and replaces the destination without checking the advertised size. [pc.py:292–305](../../worker/pc.py#L292-L305) tells the job the file was saved. An early end of stream can be accepted even though a response with an explicit length still owes bytes.
- **Reproduced.** With Python’s standard HTTP response reader and an in-memory response declaring ten bytes but ending after three, the destination became three bytes and the function reported success. A network exception follows a different path. The normal PC caller [keeps an existing destination for about a week](../../worker/pc.py#L120-L143), and a valid remote file may still be available. Those protections reduce the risk of permanent loss.
- Compare the completed part with the expected size before replacing anything and report the mismatch. Extend [test_pc.py:237–252](../../worker/tests/test_pc.py#L237-L252) with an early EOF, an existing destination and a complete download.

<a id="s06"></a>

## P2 · S06 · Two runs of the same worker can hold different jobs simultaneously

- One worker per account is the [documented rule](../../worker/README.md#L32-L44). A normal tray process and a one-shot run can overlap because [the instance check](../../worker/worker.py#L585-L592) is only reached by the long-running mode at [worker.py:666–675](../../worker/worker.py#L666-L675). Each process reports only its own busy state.
- [ServerGraph.kt:527–534](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/ServerGraph.kt#L527-L534) and [WorkQueue.kt:95–112](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/WorkQueue.kt#L95-L112) select the next waiting job without checking for another outstanding job for that worker. A single stop ID per worker also means one cancellation can replace another in [ServerGraph.kt:537–544](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/ServerGraph.kt#L537-L544) and [ServerGraph.kt:569–576](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/ServerGraph.kt#L569-L576). Unrelated work can overlap in the same browser or on the same files.
- **Reproduced at the queue boundary.** Two consecutive claims for one synthetic worker returned two different jobs. A single cut left only one matching stop ID for two PC jobs. Each job was claimed once. This does not establish that one job ran twice.
- Acquire the same local mutex for both modes. Enforce one active claim per worker in the queue transaction and track cancellation by job. Test two simultaneous idle polls and a tray process alongside a one-shot invocation.

<a id="s07"></a>

## P2 · S07 · A completed PC job can lose the result intended for chat

- A job finishes while the server is restarting or a store write fails. [PcWork.kt:154–159](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/PcWork.kt#L154-L159) closes the job before settling pending questions, publishing the chat result and recording its outcome. [WorkQueue.kt:219–229](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/WorkQueue.kt#L219-L229) clears the payload in a separate transaction. A retry of the same result no longer qualifies as taken in [ServerGraph.kt:329–340](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/ServerGraph.kt#L329-L340).
- [worker.py:245–252](../../worker/worker.py#L245-L252) treats a missing job as a terminal response. [worker.py:471–484](../../worker/worker.py#L471-L484) logs an unaccepted answer but keeps no durable copy to retry. The user may not know which changes or files the job produced. The separate Files listing may still hold uploaded files. **Reproduced.** A test double threw an I/O exception on the chat write. Retrying the same result through the server returned false. No live job was interrupted.
- Save a bounded result and mark execution finished atomically. Deliver the result to chat idempotently, retrying only that delivery. Simulate failure after queue completion and before the first chat write. Verify one result, one record and no second execution.

<a id="s08"></a>

## P2 · S08 · A transient database read error can stop every scheduled job

- [ServerJobs.kt:46–65](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/ServerJobs.kt#L46-L65) reads each job’s last-run value and evaluates whether it is due before entering the handler that records failures and retries. [Database.kt:283–291](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/Database.kt#L283-L291) makes a real database read there. An exception at that point leaves the loop at [ServerJobs.kt:81–87](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/ServerJobs.kt#L81-L87). There is no second loop or restart in [the graph startup](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/ServerGraph.kt#L742-L750).
- The API can continue serving requests and [the HTTP health check](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/Api.kt#L291-L295) can remain green while the heartbeat, reads, scheduled messages and nightly backups stop. An independently monitored heartbeat should eventually make this visible. This is a failure-path finding, with no evidence of such an outage on the live box.
- Protect the full turn, preserve coroutine cancellation, back off on persistent failures and track the last successful turn. Test a metadata read that fails once, then recovers without a process restart.

<a id="s09"></a>

## P3 · S09 · A failed backup assessment can look like a clean one

- The Backup page needs to know whether chat was omitted or the resulting file is invalid. On any assessment failure [ServerGraph.kt:976–993](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/ServerGraph.kt#L976-L993) substitutes zero omitted messages, a false size warning and no refusal, then caches that answer at the current revision. A transient archive read failure can leave a misleading view until the next revision.
- Nightly backup and reset perform their own checks at [BackupService.kt:156–169](../../engine/src/main/kotlin/com/thomaswcode/decrastination/data/BackupService.kt#L156-L169) and [BackupService.kt:319–330](../../engine/src/main/kotlin/com/thomaswcode/decrastination/data/BackupService.kt#L319-L330). The misleading assessment does not itself bypass these checks.
- Represent assessment failure explicitly, avoid caching it as a success and offer retry. Fail the first archive read in a test, then restore it without changing the revision.

<a id="s10"></a>

## P3 · S10 · Worker processes leave output streams unclosed

- **Observed in tests.** Python emitted two unclosed text stream warnings during the PC worker tests. [pc.py:393–420](../../worker/pc.py#L393-L420) drains two pipes on threads, joins only the standard output reader and does not close both streams before leaving [pc.py:433–446](../../worker/pc.py#L433-L446). The relay has separate cleanup.
- Garbage collection can reclaim the streams. The warnings alone do not prove an indefinitely growing handle count. Drain and join both threads, close the pipes in a guaranteed cleanup block and cover timeout and cancellation. Repeat a stand-in job with resource warnings enabled and check for stable handle counts.
