# Website and shared behaviour

- This part covers the React pages and their service worker, the matching server views and commands, and shared Android behaviour where the same defect reaches the phone. Findings follow the code at `8de4b86d019f`. The examples use invented data.
- Test cases below describe how to check each fix. The [verification record](verification.md) distinguishes local reproductions from source findings. No live user sessions were used for the browser tests.

<a id="w01"></a>

## P1 · W01 · Delete after downloading can remove the only copy before the browser saves it

- Tick **Delete after downloading** for a file held only on the box. Cancel the save dialogue or let the local write fail. The box can already have deleted the file, leaving no durable copy.
- [Files.tsx:11–34](../../web/src/Files.tsx#L11-L34) checks that the browser received the expected number of bytes, clicks a temporary link and immediately asks the server to delete. [MDN on downloads](https://developer.mozilla.org/en-US/docs/Web/API/HTMLAnchorElement/download) explains why the link cannot confirm a download. [FileStore.kt:85–92](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/FileStore.kt#L85-L92) removes the bytes and metadata. [D-191](../decisions.md#L131) excludes these files from backups. The handoff matches the [website specification](../spec/website.md#L14), so the design itself needs changing.
- Wait for a successful local write and close where the browser supports that. Otherwise ask the owner to confirm the saved copy before deleting. Extend [writes.spec.ts:759–767](../../web/e2e/writes.spec.ts#L759-L767) with cancellation, refused download and failed write. Each case must leave the server copy available.

<a id="w02"></a>

## P1 · W02 · Saving an old task form can move progress to the wrong steps

- Open an edit form for steps A, B and C with A ticked and B still open. Move B before A on the phone. Change only the title in the old web form and save. The old order returns, B inherits A’s tick and A loses it. A step added elsewhere can disappear entirely.
- [NewTask.tsx:32–40](../../web/src/NewTask.tsx#L32-L40) and [NewTask.tsx:47–85](../../web/src/NewTask.tsx#L47-L85) retain the original fields and positions. [OwnTaskForm.kt:269–285](../../app/src/main/java/com/thomaswcode/decrastination/ui/OwnTaskForm.kt#L269-L285) also tracks the previous positions. [Actions.kt:36–42](../../engine/src/main/kotlin/com/thomaswcode/decrastination/sync/protocol/Actions.kt#L36-L42) validates the draft, then [OwnTasks.kt:52–63](../../engine/src/main/kotlin/com/thomaswcode/decrastination/tasks/OwnTasks.kt#L52-L63) applies it to the current task. [OwnTasks.kt:269–305](../../core/src/main/kotlin/com/thomaswcode/decrastination/core/OwnTasks.kt#L269-L305) reads completion and timed minutes from the current occupant of each old position, even where a step carries a distinct ID. The command order in [D-140](../decisions.md#L166) does not resolve this mismatch.
- Compare the form’s original task with the current task before applying a replacement. Merge untouched fields or show a conflict. Match progress by stable step ID and handle legacy rows explicitly. Test two clients reordering, inserting and deleting steps during a title edit, including repeated titles and timed work.

<a id="w03"></a>

## P1 · W03 · Task notes silently lose text beyond 300 characters

- Enter a 301-character note in Work and press **Keep**. The operation succeeds but the last character is missing. A full task or a failed request loses the entire draft.
- [TaskSheet.tsx:247–260](../../web/src/TaskSheet.tsx#L247-L260) accepts an unrestricted string and [TaskSheet.tsx:143–148](../../web/src/TaskSheet.tsx#L143-L148) clears it before any reply. [Conversation.kt:1484–1493](../../engine/src/main/kotlin/com/thomaswcode/decrastination/felix/Conversation.kt#L1484-L1493) cuts the text to [Notes.kt:36–41](../../core/src/main/kotlin/com/thomaswcode/decrastination/core/Notes.kt#L36-L41)’s 300-character limit, reports success for the shortened note and refuses an eleventh note. The saved note and the cleared form both omit the tail. For a request that reached the server the original text may remain temporarily in the [command journal](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/CommandApplier.kt#L114-L128), outside the normal note UI.
- Show the server’s limit in the form, reject excess text visibly and clear only the acknowledged draft. Check 300 and 301 characters, ten existing notes and an interrupted request. Keep the full text available for correction on every failure.

<a id="w04"></a>

## P2 · W04 · Restoring a backup can silently change Claude’s switch and spending cap

- Turn Claude off and set a lower cap. Restore a valid earlier backup made with Claude enabled and no cap. With the box awake and a usable key, subsequent calls can run under the restored settings. Restoring the opposite way while work runs skips the usual question about stopping it.
- [Backup.tsx:9–18](../../web/src/Backup.tsx#L9-L18) submits a chosen file immediately. [BackupService.kt:115–118](../../engine/src/main/kotlin/com/thomaswcode/decrastination/data/BackupService.kt#L115-L118) exports the settings and [BackupService.kt:181–185](../../engine/src/main/kotlin/com/thomaswcode/decrastination/data/BackupService.kt#L181-L185) imports them. [Backup.kt:484–487](../../engine/src/main/kotlin/com/thomaswcode/decrastination/data/Backup.kt#L484-L487) preserves the key flag and calendar choices but imports both values in [Settings.kt:62–74](../../core/src/main/kotlin/com/thomaswcode/decrastination/core/Settings.kt#L62-L74). [ServerOwners.kt:297–300](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/ServerOwners.kt#L297-L300) applies them directly, outside [ServerGraph.kt:564–583](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/ServerGraph.kt#L564-L583). [ModelGateway.kt:118–122](../../engine/src/main/kotlin/com/thomaswcode/decrastination/enrich/ModelGateway.kt#L118-L122) reads the resulting switch. Restoring settings is documented in [storage and backups](../spec/storage-and-backups.md#L96-L97). The risk comes from changing the controls in [D-189](../decisions.md#L191) without an explicit choice.
- Preserve the current operating switch and spending cap by default, or preview and confirm their changes through the existing switch logic. Test imports and reset copies in both directions with a standing job and a fake model client.

<a id="w05"></a>

## P2 · W05 · A second tab keeps private information on screen after sign-out

- Open Chat in one tab and sign out from a second. The first tab can still display messages and its own draft when revisited, even after the server rejects a refresh. This matters when handing the browser to somebody else.
- [App.tsx:131–160](../../web/src/App.tsx#L131-L160) checks sign-in on mount and clears only the current tab’s session storage. [api.ts:18–22](../../web/src/api.ts#L18-L22) has no sign-out handling for a 401. [live.ts:39–58](../../web/src/live.ts#L39-L58) keeps the previous value on failure, and [Chat.tsx:869](../../web/src/Chat.tsx#L869) continues to render it. [Api.kt:199–210](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/Api.kt#L199-L210) and [Api.kt:336–345](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/Api.kt#L336-L345) still enforce session expiry and logout. This finding concerns previously downloaded content.
- Broadcast logout to other tabs, clear private views and tab-local drafts on that signal or a 401, and recheck the session on return. Extend [chat.spec.ts:438–449](../../web/e2e/chat.spec.ts#L438-L449) to two tabs and check an expired session separately.

<a id="w06"></a>

## P2 · W06 · A failed chat send can swallow the next draft or repeat an action

- Send 2,000 characters, type a second message before the first request fails, then press Enter to retry. The restored draft contains both messages. The newer words fall beyond the server limit. If the first message was delivered and only its reply was lost, the changed text also gives the retry a fresh ID.
- [Chat.tsx:641–671](../../web/src/Chat.tsx#L641-L671) clears the draft before sending, then prepends failed text to new input and combines the attachments. [Chat.tsx:674–679](../../web/src/Chat.tsx#L674-L679) sends this state directly. The limit on the [textarea](../../web/src/Chat.tsx#L747) cannot prevent a programmatic merge. [Conversation.kt:526–542](../../engine/src/main/kotlin/com/thomaswcode/decrastination/felix/Conversation.kt#L526-L542) truncates to [ChatPrompts.kt:63](../../engine/src/main/kotlin/com/thomaswcode/decrastination/felix/ChatPrompts.kt#L63)’s limit and checks for duplicates by ID.
- Keep each failed message separate with its original ID, reply, subject, files and photo choices. Leave the new draft alone. Extend [chat.spec.ts:389–411](../../web/e2e/chat.spec.ts#L389-L411) with new typing during the delay, both before and after server acceptance. Verify exactly one copy of each message and each intended action.

<a id="w07"></a>

## P2 · W07 · A slow photo can attach to the following chat message

- Type a message, choose a large photo and press Enter while it is being resized. The first message can go without its picture. When conversion finishes, the picture appears on the next draft and can be sent with an unrelated request.
- [Chat.tsx:578–606](../../web/src/Chat.tsx#L578-L606) appends photos only after decoding, resizing and hashing finish. [Chat.tsx:628–646](../../web/src/Chat.tsx#L628-L646) and [Chat.tsx:749–760](../../web/src/Chat.tsx#L749-L760) block sending while files upload but count no pending photos. The [existing photo test](../../web/e2e/chat.spec.ts#L74-L83) waits for a preview before sending.
- Reserve each photo in its draft immediately. Hold both Enter and Send until all selected photos finish or are explicitly removed. Delay decoding and hashing in tests, then verify that a late result cannot cross drafts.

<a id="w08"></a>

## P2 · W08 · A title edit resets an exact start time to midnight

- Use Felix to give a personal task a start time of 15:30. Edit only its title in the browser. Saving changes the start restriction to midnight in the browser’s time zone. The [Work page](../../engine/src/main/kotlin/com/thomaswcode/decrastination/views/WorkView.kt#L125-L141) can lose its Starts label hours early.
- [InstructionAnswers.kt:115](../../engine/src/main/kotlin/com/thomaswcode/decrastination/enrich/InstructionAnswers.kt#L115) accepts a time and [OwnTasks.kt:247–251](../../core/src/main/kotlin/com/thomaswcode/decrastination/core/OwnTasks.kt#L247-L251) keeps it. The [task draft](../../core/src/main/kotlin/com/thomaswcode/decrastination/core/OwnTasks.kt#L120-L129) includes the full instant. [NewTask.tsx:54–56](../../web/src/NewTask.tsx#L54-L56) takes only the date and [NewTask.tsx:67–75](../../web/src/NewTask.tsx#L67-L75) rebuilds the instant at midnight on every save.
- Keep the original instant unless the user changes the start field. Allow a time where the stored value includes one. Verify that a title-only edit preserves the exact timestamp with matching and different browser and phone time zones.

<a id="w09"></a>

## P2 · W09 · A stale Stop button can end a different focus session

- Leave task A’s sheet open while its timer runs. Start a session on B from the phone, then press A’s still-visible **Stop** before the sheet refreshes. B stops, cutting short the new session and ending its blocking.
- [TaskView.kt:215–217](../../engine/src/main/kotlin/com/thomaswcode/decrastination/views/TaskView.kt#L215-L217) shows a label for a particular timer but sends the unqualified [Actions.kt:176–182](../../engine/src/main/kotlin/com/thomaswcode/decrastination/sync/protocol/Actions.kt#L176-L182) command. [Focus.kt:226–245](../../engine/src/main/kotlin/com/thomaswcode/decrastination/block/Focus.kt#L226-L245) replaces a timer on Start and stops whichever one is running on receipt. The same risk applies to a delayed phone stop. Session behaviour is specified in [D-175](../decisions.md#L70).
- Include a unique session identifier on a targeted stop and compare it atomically at the point of change. Test two clients interleaving Start A, Start B and delayed Stop A, including a second session on the same task.

<a id="w10"></a>

## P2 · W10 · An earlier save can erase newer edits and report success

- Save one setting, then continue writing in the email style field while the request is in flight. When the first save succeeds the newer text disappears and **Saved** appears. The sign-in form can discard an additional field in the same way.
- [Settings.tsx:112–156](../../web/src/Settings.tsx#L112-L156) submits a snapshot, keeps inputs enabled and clears all edits on success. [Settings.tsx:296–342](../../web/src/Settings.tsx#L296-L342) clears every typed sign-in on the first acknowledgement. Only changes made after submission are at risk in this case.
- Keep newer edits dirty and clear only submitted values that still match, or lock controls until acknowledgement. Delay the first reply and change both the same field and a second field. Verify that unsaved text survives and the status reflects it.

<a id="w11"></a>

## P2 · W11 · The switches can keep showing old R2 and Claude states

- Leave Settings → Switches open, then turn off R2 from the phone. The checkbox can continue to say copies are enabled for as long as the page stays open. Running jobs and Claude’s state can also be out of date.
- [Switches.tsx:33–56](../../web/src/Switches.tsx#L33-L56) fetches once on mount and again after local changes. Although [Settings.tsx:406–438](../../web/src/Settings.tsx#L406-L438) refreshes settings, the mounted child owns its separate state. While the box sleeps, [Switches.tsx:136–148](../../web/src/Switches.tsx#L136-L148) checks only whether to reload on waking. This is a display fault. The switch alone does not establish the health of replication.
- Refresh the active switches view regularly and on tab return. Prevent old responses overwriting local changes. Test a second client changing R2 and Claude, then let a running job finish without remounting the page.

<a id="w12"></a>

## P3 · W12 · Events added without a duration occupy 40 minutes instead of an hour

- Create an event from a blank form on either client. No duration field is shown for an event, but the form passes through the homework default. The calendar blocks 40 minutes, 20 fewer than [D-187](../decisions.md#L61) promises.
- [Task.kt:36–38](../../core/src/main/kotlin/com/thomaswcode/decrastination/core/Task.kt#L36-L38), [WorkView.kt:91–95](../../engine/src/main/kotlin/com/thomaswcode/decrastination/views/WorkView.kt#L91-L95) and [NewTask.tsx:54–75](../../web/src/NewTask.tsx#L54-L75) supply 40 minutes. [NewTask.tsx:122–133](../../web/src/NewTask.tsx#L122-L133) hides the field. Android also initialises a blank [OwnTaskForm.kt:72–81](../../app/src/main/java/com/thomaswcode/decrastination/ui/OwnTaskForm.kt#L72-L81) from [OwnTasks.kt:13–21](../../core/src/main/kotlin/com/thomaswcode/decrastination/core/OwnTasks.kt#L13-L21) and keeps that duration in [OwnTaskForm.kt:95–109](../../app/src/main/java/com/thomaswcode/decrastination/ui/OwnTaskForm.kt#L95-L109). [OwnTasks.kt:306–310](../../core/src/main/kotlin/com/thomaswcode/decrastination/core/OwnTasks.kt#L306-L310) treats the value as explicit, so [DeadlineEvents.kt:56–62](../../engine/src/main/kotlin/com/thomaswcode/decrastination/calendar/DeadlineEvents.kt#L56-L62) never uses its [60-minute default](../../engine/src/main/kotlin/com/thomaswcode/decrastination/calendar/DeadlineEvents.kt#L29).
- Represent an unspecified event length explicitly and offer an editable duration. Test new events on both clients, switching kind after typing a work estimate, and preserving a deliberately chosen event length on edit.

<a id="w13"></a>

## P3 · W13 · An empty photo reading conceals the reason and any question

- Choose a homework photo whose suggested tasks all fail validation. A paid reading can finish with no feedback, inviting another paid attempt.
- [PhotoTasks.kt:100–106](../../engine/src/main/kotlin/com/thomaswcode/decrastination/enrich/PhotoTasks.kt#L100-L106) returns explanations and an optional question even when there are no valid tasks. [Photos.kt:91–95](../../engine/src/main/kotlin/com/thomaswcode/decrastination/block/Photos.kt#L91-L95) treats that result as a successful reading. [ServerGraph.kt:866–871](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/ServerGraph.kt#L866-L871) passes those fields through. [PhotoTasks.tsx:35–47](../../web/src/PhotoTasks.tsx#L35-L47) and [PhotoTasks.tsx:54–67](../../web/src/PhotoTasks.tsx#L54-L67) show them only when there is a current task.
- Show the explanation, omissions and question independently of the editable task. Test a successful empty response with a question, all suggestions rejected and a genuinely empty reading using the stand-in.

<a id="w14"></a>

## P3 · W14 · Signing out disappears while the box sleeps

- Put the box to sleep from a signed-in browser. The only visible way to get the normal sign-out button back is to wake the box, which can resume work the owner wanted paused.
- [App.tsx:153–164](../../web/src/App.tsx#L153-L164) replaces the entire bar with [Switches.tsx:150–156](../../web/src/Switches.tsx#L150-L156). The server already handles logout [outside the signed-in routes](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/Api.kt#L336-L350). Limiting the page to switches follows the sleep design in [D-189](../decisions.md#L191) but removes a session control unnecessarily.
- Keep a sign-out action available in the sleep view. Test signing out while asleep with a push subscription and verify the box remains asleep and the session ends.

<a id="w15"></a>

## P3 · W15 · The navigation bar forces narrow screens to scroll sideways

- On a phone-width viewport the end of the bar, including **Sign out**, can sit off screen. The chat has a narrow layout but the surrounding header still sets a wider minimum.
- [App.tsx:48–59](../../web/src/App.tsx#L48-L59) supplies ten links. [styles.css:137–184](../../web/src/styles.css#L137-L184) gives them nine 20-pixel gaps, an extra 20-pixel group margin and a surrounding bar with 48 pixels of padding and at least three 28-pixel gaps. This is 332 pixels before the text or bell. Wrapping is enabled only after a failed sign-out. [pages.spec.ts:245–266](../../web/e2e/pages.spec.ts#L245-L266) checks 1,024 and 1,366 pixels and skips Files.
- Wrap or collapse the navigation at narrower widths. Check 320, 375 and 768 pixels, with storage and spending warnings together, on every page including Files. Verify keyboard access to all links and no document overflow.

<a id="w16"></a>

## P3 · W16 · The Work address can reopen a different task

- Follow a chat card to task A, close the sheet and open B. Reload or copy the address. The URL still names A, so the sheet returns to A.
- [Chat.tsx:189–191](../../web/src/Chat.tsx#L189-L191) includes the task in the link. [Work.tsx:135–143](../../web/src/Work.tsx#L135-L143) reads it only at initialisation, then [Work.tsx:178–188](../../web/src/Work.tsx#L178-L188) changes only component state. The router’s [App.tsx:17–28](../../web/src/App.tsx#L17-L28) history listener cannot update the local selection while Work stays mounted.
- Drive the selected task from the URL and remove the query parameter on close. Test a card link, closing, opening another task, refresh, Back and Forward.

<a id="w17"></a>

## P3 · W17 · The website offers to change ratings while the server is mirroring

- In mirror mode open a message that already has a rating. Ordinary thumbs are hidden but **Rated … change** still opens the form. Save and Remove both fail and the page reports a connection problem.
- [ChatView.kt:340–349](../../engine/src/main/kotlin/com/thomaswcode/decrastination/views/ChatView.kt#L340-L349) returns the existing rating and separately disables rating changes. [Chat.tsx:331–353](../../web/src/Chat.tsx#L331-L353) gates only the fresh thumbs. [Api.kt:456–460](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/Api.kt#L456-L460) refuses commands with 409, which [api.ts:103–110](../../web/src/api.ts#L103-L110) reduces to the generic network message.
- Render the old rating as text when changes are disabled and close an open editor on a mode change. Extend [pages.spec.ts:3–13](../../web/e2e/pages.spec.ts#L3-L13) with a rated message in mirror mode.

<a id="w18"></a>

## P4 · W18 · The Stats legend names the wrong measure

- A day with several finished tasks and no timer use can show the tallest bar beneath a **focus time** legend. [Stats.tsx:59–65](../../web/src/Stats.tsx#L59-L65) labels the chart, while [StatsView.kt:110–120](../../engine/src/main/kotlin/com/thomaswcode/decrastination/views/StatsView.kt#L110-L120) scales each bar by completions.
- Label the bars as completed tasks. Test one day with many completions and no focus time against a day with a long session and no completions.

<a id="w19"></a>

## P4 · W19 · Keyboard focus disappears on the chat attachment controls

- Tab from the message box into **Photo** and **File**. Both inputs can receive keyboard focus, but [styles.css:926–931](../../web/src/styles.css#L926-L931) makes them transparent. [styles.css:2110–2114](../../web/src/styles.css#L2110-L2114) outlines only labels with the `button` class. The chat labels use `quiet photo-button` in [Chat.tsx:749–756](../../web/src/Chat.tsx#L749-L756).
- Apply the same visible focus treatment to the chat labels. Check both controls with Tab and Shift+Tab in the light and dark schemes.

<a id="w20"></a>

## P4 · W20 · Expired pairing codes remain on display

- Leave the pairing page open for more than five minutes. The code still looks usable and a later attempt fails. [types.ts:124–127](../../web/src/types.ts#L124-L127) includes the expiry, but [Phone.tsx:14–36](../../web/src/Phone.tsx#L14-L36) and [Phone.tsx:51–74](../../web/src/Phone.tsx#L51-L74) retain the code until another is made or the page closes. [Accounts.kt:157–179](../../server/src/main/kotlin/com/thomaswcode/decrastination/server/Accounts.kt#L157-L179) enforces expiry, so there is no extension of access.
- Clear the code or mark it expired at the supplied time and when the tab returns. Test both phone and worker codes using a controlled clock, including a tab hidden across expiry.
