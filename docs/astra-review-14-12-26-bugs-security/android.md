# Android app

- This review follows the phone’s normal actions into the shared engine, server and PC worker where those decide the outcome. It covers file transfers, approvals, notification routing, local backup and reset, chat, WhatsApp, focus, calendars, device sources, synchronisation and widget behaviour.
- The evidence below comes from source and platform contracts. The tests describe how to check a fix using synthetic records and test doubles. The only live phone check in this report read the installed package version. The Android findings use no private messages, live jobs or external accounts. The review did not exercise vendor-specific notification timing, storage providers, accessibility windows or actual WorkManager scheduling. It does not certify every screen or Android version.

<a id="a01"></a>

## P1 · A01 · A notification button can answer a different PC request

- When a second question replaces the first, the app reuses the same request code, broadcast action and component for each Allow button. It puts the question ID only in the extras. Deny has the same problem. See [AppGraph.kt:593–597](../../app/src/main/java/com/thomaswcode/decrastination/AppGraph.kt#L593-L597) and [PcAskNotice.kt:50–60](../../app/src/main/java/com/thomaswcode/decrastination/notify/PcAskNotice.kt#L50-L60).
- [Notify.kt:26](../../app/src/main/java/com/thomaswcode/decrastination/notify/Notify.kt#L26) and [Notify.kt:39–41](../../app/src/main/java/com/thomaswcode/decrastination/notify/Notify.kt#L39-L41) use `FLAG_UPDATE_CURRENT`. [Android’s PendingIntent contract](https://developer.android.com/reference/android/app/PendingIntent#FLAG_UPDATE_CURRENT) allows the creator to replace extras even on an immutable token. A tap on the old control during replacement can therefore answer the newer question. [PcAskNotice.kt:68–81](../../app/src/main/java/com/thomaswcode/decrastination/notify/PcAskNotice.kt#L68-L81) forwards whichever ID the token now contains. The new request can be valid and waiting, so its normal validity check cannot distinguish this mistake.
- The token reuse follows from the code. The risk of acting without the intended approval depends on notification timing. No unintended approval was observed. Felix’s ordinary replies also use a fixed code with the message ID in extras in [FelixNotifications.kt:41–46](../../app/src/main/java/com/thomaswcode/decrastination/felix/FelixNotifications.kt#L41-L46) and [Notify.kt:53–57](../../app/src/main/java/com/thomaswcode/decrastination/notify/Notify.kt#L53-L57).
- Make the ID part of each intent’s identity, for example through a per-message data URI. In an Android test with a fake receiver, retain the first token, render a second question and check that invoking the first token can only address the first question or fail closed. Repeat for Deny and Reply.

<a id="a02"></a>

## P1 · A02 · A second download can destroy the first on Android 8 and 9

- On supported API levels 26–28, [build.gradle.kts:17–18](../../app/build.gradle.kts#L17-L18) and [BoxFiles.kt:125–131](../../app/src/main/java/com/thomaswcode/decrastination/files/BoxFiles.kt#L125-L131) show that the app writes directly to a file named after the download. Different files on the box have separate IDs but can share a display name, as shown in [FileStore.kt:53–57](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/FileStore.kt#L53-L57) and [FileStore.kt:156–157](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/FileStore.kt#L156-L157).
- Save the first file and select deletion from Files in [ChatFiles.kt:149–169](../../app/src/main/java/com/thomaswcode/decrastination/ui/ChatFiles.kt#L149-L169). A later download with the same name truncates that local copy even if the second transfer fails. The first file might then have no remaining copy. Files is excluded from backups under [D-191](../decisions.md#L131). Android 10 and later use a separate path.
- Write to a temporary file, check its length, then publish it under a unique name without replacing existing downloads. Test two same-name files with different contents and an interrupted second transfer. The first file must survive both cases.

<a id="a03"></a>

## P1 · A03 · An unpublished download or backup can count as saved

- On Android 10 and later, [BoxFiles.kt:139–147](../../app/src/main/java/com/thomaswcode/decrastination/files/BoxFiles.kt#L139-L147) writes a pending Downloads row. It ignores the result of clearing `IS_PENDING` and returns a successful URI. With delete-after-download selected, [BoxFiles.kt:100–111](../../app/src/main/java/com/thomaswcode/decrastination/files/BoxFiles.kt#L100-L111) then requests deletion from Files. [ContentResolver.update](https://developer.android.com/reference/android/content/ContentResolver#update(android.net.Uri,%20android.content.ContentValues,%20java.lang.String,%20java.lang.String%5B%5D)) returns the number of rows updated. Zero does not establish that a file was published.
- The backup writer also returns success without checking publication in [BackupFolder.kt:32–55](../../app/src/main/java/com/thomaswcode/decrastination/data/BackupFolder.kt#L32-L55). A reset relies on that result before clearing the copied state in [BackupService.kt:330–359](../../engine/src/main/kotlin/com/thomaswcode/decrastination/data/BackupService.kt#L330-L359) and [BackupService.kt:402–409](../../engine/src/main/kotlin/com/thomaswcode/decrastination/data/BackupService.kt#L402-L409). A nightly write can start pruning and advance the last-backup time at [BackupService.kt:163–169](../../engine/src/main/kotlin/com/thomaswcode/decrastination/data/BackupService.kt#L163-L169).
- This requires a provider returning zero, for instance when the row has disappeared. A thrown I/O exception follows a separate failure path. Require one updated row and verify the saved length or read back the copy before deleting an original, pruning or resetting. Test a fake provider that accepts the bytes but returns zero for publication. The source must survive unless another verified backup succeeds.

<a id="a04"></a>

## P2 · A04 · A delayed phone answer can pass the PC step deadline

- A phone answer made before expiry can arrive after five minutes while the server still sees the question as waiting. [CommandApplier.kt:98–105](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/CommandApplier.kt#L98-L105) keeps the earlier phone timestamp. [Command.kt:263–265](../../engine/src/main/kotlin/com/thomaswcode/decrastination/sync/protocol/Command.kt#L263-L265) and [Ids.kt:26–29](../../core/src/main/kotlin/com/thomaswcode/decrastination/core/Ids.kt#L26-L29) make it the time seen by [Conversation.kt:774–794](../../engine/src/main/kotlin/com/thomaswcode/decrastination/felix/Conversation.kt#L774-L794). The server passes this clock into the conversation through [ServerGraph.kt:192–195](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/ServerGraph.kt#L192-L195), [ServerGraph.kt:249–252](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/ServerGraph.kt#L249-L252) and [ServerOwners.kt:234–235](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/ServerOwners.kt#L234-L235).
- [PcWork.kt:123–132](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/PcWork.kt#L123-L132) expires only a still-waiting question. Once the late Allow has changed its state, the next poll can return it as allowed. The worker allows 330 seconds for a response in [pc.py:28–32](../../worker/pc.py#L28-L32) and [pc.py:258–270](../../worker/pc.py#L258-L270). A poll that already closed the question prevents this case. It requires an actual answer, but breaks the stated time limit.
- Validate expiry at settlement using the live server clock. Keep the phone timestamp for the record. With fake clocks, queue a response just before expiry, deliver it just after expiry and before the next poll, and require the result to be unanswered. Also check an on-time answer whose acknowledgement was delayed.

<a id="a05"></a>

## P2 · A05 · A failed attachment can disable every chat send

- [ChatFiles.kt:71–95](../../app/src/main/java/com/thomaswcode/decrastination/ui/ChatFiles.kt#L71-L95) adds a transfer to a process-wide list before upload and removes it only on normal return. [BoxFiles.kt:56–73](../../app/src/main/java/com/thomaswcode/decrastination/files/BoxFiles.kt#L56-L73) obtains the type and creates a temporary file for unknown lengths before the I/O handler begins. A full cache can make that creation throw. A document provider can also withdraw access.
- The application scope logs uncaught failures in [AppGraph.kt:134–135](../../app/src/main/java/com/thomaswcode/decrastination/AppGraph.kt#L134-L135). The stale transfer continues to disable Send even for plain text in [AskActivity.kt:601–620](../../app/src/main/java/com/thomaswcode/decrastination/ui/AskActivity.kt#L601-L620) and [AskActivity.kt:1683](../../app/src/main/java/com/thomaswcode/decrastination/ui/AskActivity.kt#L1683). Rotating or reopening the screen leaves the same list. The standalone Files screen also decrements its counter only on normal completion at [ChatFiles.kt:262–271](../../app/src/main/java/com/thomaswcode/decrastination/ui/ChatFiles.kt#L262-L271).
- Enclose preparation and transfer in the same failure handling. Release the sending entry in a `finally` block and deliver feedback on the UI thread. Simulate failed temporary-file creation and revoked document permission. Assert that the draft survives and the next message can go immediately.

<a id="a06"></a>

## P2 · A06 · Opening a saved download can crash on Android 8 and 9

- [BoxFiles.kt:125–131](../../app/src/main/java/com/thomaswcode/decrastination/files/BoxFiles.kt#L125-L131) returns a `file://` URI on API levels 26–28. The Open action in [ChatFiles.kt:141–145](../../app/src/main/java/com/thomaswcode/decrastination/ui/ChatFiles.kt#L141-L145) and [ChatFiles.kt:176–182](../../app/src/main/java/com/thomaswcode/decrastination/ui/ChatFiles.kt#L176-L182) passes it outside the app and catches only `ActivityNotFoundException`. The app targets API 36 in [build.gradle.kts:17–18](../../app/build.gradle.kts#L17-L18). Android can raise [FileUriExposedException](https://developer.android.com/reference/android/os/FileUriExposedException) when the URI leaves the app. Platform enforcement varies.
- Return a scoped content URI through a file provider, including the MIME type and temporary read grant. [The current provider paths](../../app/src/main/res/xml/photo_paths.xml) only cover cache directories. Test Open on API 28 with a viewer installed and with no suitable viewer.

<a id="a07"></a>

## P3 · A07 · Switching off WhatsApp still leaves message content in memory

- [The switch description](../spec/messages.md#L17) says all three readers stop and nothing remains on the phone. With Android notification access still granted, [WhatsAppListener.kt:18–34](../../app/src/main/java/com/thomaswcode/decrastination/messages/WhatsAppListener.kt#L18-L34) and [WhatsAppListener.kt:43–54](../../app/src/main/java/com/thomaswcode/decrastination/messages/WhatsAppListener.kt#L43-L54) extract message text and names before [Messages.kt:68–75](../../engine/src/main/kotlin/com/thomaswcode/decrastination/messages/Messages.kt#L68-L75) checks the setting.
- [FocusService.kt:190–194](../../app/src/main/java/com/thomaswcode/decrastination/block/FocusService.kt#L190-L194) checks the setting before scheduling a screen read. [WhatsAppScreen.kt:26–44](../../app/src/main/java/com/thomaswcode/decrastination/messages/WhatsAppScreen.kt#L26-L44) can still complete a delayed read and retains the last visible conversation in memory. Clearing the stored state at [Messages.kt:63–66](../../engine/src/main/kotlin/com/thomaswcode/decrastination/messages/Messages.kt#L63-L66) or [Messages.kt:241–249](../../engine/src/main/kotlin/com/thomaswcode/decrastination/messages/Messages.kt#L241-L249) leaves that cache intact. The later guard at [Messages.kt:100–106](../../engine/src/main/kotlin/com/thomaswcode/decrastination/messages/Messages.kt#L100-L106) prevents normal persistence while disabled. This finding concerns local processing and retention. It does not demonstrate an upload while disabled.
- Check the switch before extracting any content, cancel delayed reads and clear the cached conversation on disable or reset. With synthetic notifications and a fake screen reader, switch off during the delay and verify that no new text is parsed and no previous conversation remains cached.

<a id="a08"></a>

## P3 · A08 · Unknown-size uploads can fill the phone before the size check

- A cloud document that reports no length is copied in full into the cache before comparison with the 200 MB limit in [BoxFiles.kt:64–73](../../app/src/main/java/com/thomaswcode/decrastination/files/BoxFiles.kt#L64-L73). The Files screen starts a separate coroutine for every document picked in [ChatFiles.kt:262–271](../../app/src/main/java/com/thomaswcode/decrastination/ui/ChatFiles.kt#L262-L271). A large selection can consume the remaining space and interrupt other writes. The temporary file is normally removed in [BoxFiles.kt:85–90](../../app/src/main/java/com/thomaswcode/decrastination/files/BoxFiles.kt#L85-L90), after the space has already been used.
- Stop reading after the limit plus one byte, bound concurrent staging and remove partial files on failure. Test an unknown-size source larger than the limit and a multi-selection. Check the maximum cached bytes, cleanup and the size error.

<a id="a09"></a>

## P3 · A09 · A failed upload or deletion can appear to have succeeded

- [ChatFiles.kt:257–270](../../app/src/main/java/com/thomaswcode/decrastination/ui/ChatFiles.kt#L257-L270) and [ChatFiles.kt:302–309](../../app/src/main/java/com/thomaswcode/decrastination/ui/ChatFiles.kt#L302-L309) put transfer errors into the same state as list-loading errors. They immediately request a refresh. A successful list request replaces the operation error with null, even if the upload or delete failed. For example, a rejected oversized file followed by a successful refresh leaves no explanation.
- Keep operation errors separate from the list status until the user dismisses them or the operation succeeds. Test failed upload and delete calls followed by a successful list response. The error should remain visible.

<a id="a10"></a>

## P3 · A10 · Tapping a PC notification opens Work instead of the question

- The notification shows a short preview and directs its body tap to `MainActivity` without the message ID in [PcAskNotice.kt:39–54](../../app/src/main/java/com/thomaswcode/decrastination/notify/PcAskNotice.kt#L39-L54). The non-launcher intent stays on Work or the current tab through [MainActivity.kt:68–79](../../app/src/main/java/com/thomaswcode/decrastination/ui/MainActivity.kt#L68-L79), [MainActivity.kt:103–115](../../app/src/main/java/com/thomaswcode/decrastination/ui/MainActivity.kt#L103-L115) and [Home.kt:13–16](../../engine/src/main/kotlin/com/thomaswcode/decrastination/ui/Home.kt#L13-L16). This adds navigation when the user needs to read the full request before it expires.
- Open the exact chat card using the message ID, following [FelixNotifications.kt:41](../../app/src/main/java/com/thomaswcode/decrastination/felix/FelixNotifications.kt#L41) and [AskActivity.kt:753–763](../../app/src/main/java/com/thomaswcode/decrastination/ui/AskActivity.kt#L753-L763). Test a cold start and a tap while Stats is open. Both should show the matching card and its current state.

<a id="a11"></a>

## P3 · A11 · A stale widget can do the opposite of its timer button

- [NextWidget.kt:182–190](../../app/src/main/java/com/thomaswcode/decrastination/widget/NextWidget.kt#L182-L190) displays Start or Stop but passes just a task and step. [NextWidget.kt:234–244](../../app/src/main/java/com/thomaswcode/decrastination/widget/NextWidget.kt#L234-L244) decides which operation to run from the current timer. If the website stops a timer before the widget redraws, pressing the still-visible Stop starts a new focus session. A visible Start can likewise stop a session that just began. Changes are deliberately debounced in [AppGraph.kt:648–653](../../app/src/main/java/com/thomaswcode/decrastination/AppGraph.kt#L648-L653).
- Pass the intended action and, for Stop, the displayed timer identity. Refresh without changing a newer session when the expected state has changed. Test an old Stop after a remote stop or timer replacement, and an old Start after a remote start.

<a id="a12"></a>

## P3 · A12 · The backup prompt omits private chat content

- The export description and success message in [BackupPage.kt:6–10](../../engine/src/main/kotlin/com/thomaswcode/decrastination/ui/BackupPage.kt#L6-L10) and [SetupScreen.kt:117–137](../../app/src/main/java/com/thomaswcode/decrastination/ui/SetupScreen.kt#L117-L137) list settings, the log, learning, calendar answers and instructions. [BackupService.kt:114–135](../../engine/src/main/kotlin/com/thomaswcode/decrastination/data/BackupService.kt#L114-L135) also includes personal tasks, memories, the Felix conversation and as much of its archive as fits. The phone writes JSON directly to the chosen destination. The same description reaches the website through [BackupView.kt:48–53](../../engine/src/main/kotlin/com/thomaswcode/decrastination/views/BackupView.kt#L48-L53).
- A user choosing a shared folder can disclose a conversation they did not expect to export. There is no evidence that a real backup was shared. State what personal content the file carries before opening the picker. Distinguish Felix chat from WhatsApp history, which is excluded. Check the displayed categories against a synthetic export on both clients.

<a id="a13"></a>

## P4 · A13 · Two screens describe features removed in version 7

- [OwnTaskForm.kt:216–220](../../app/src/main/java/com/thomaswcode/decrastination/ui/OwnTaskForm.kt#L216-L220) still tells users that scheduled slots earn free time. The shared restore explanation in [BackupPage.kt:8–9](../../engine/src/main/kotlin/com/thomaswcode/decrastination/ui/BackupPage.kt#L8-L9) and [SetupScreen.kt:211–215](../../app/src/main/java/com/thomaswcode/decrastination/ui/SetupScreen.kt#L211-L215) still describes a waiting period under armed protection. [D-170](../decisions.md#L47) and [D-171](../decisions.md#L69) removed those features.
- Update the form to explain starting a focus session and the restore prompt to describe current behaviour. Check the task form and both clients’ restore prompts against the current rules.
