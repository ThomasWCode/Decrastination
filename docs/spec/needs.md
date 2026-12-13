# Needs you

What's waiting on you in your mail (D-178) and your WhatsApp chats (D-183), and the replies drafted for the mail's (D-179): one item for each conversation someone's waiting on you in, at the top of Work on the phone and the website. The server makes the list, as it reads Gmail and holds the queue; the PC reads the school's mail (D-177); the phone pulls it. Where the work runs is in [server.md](server.md) §The queue; the starred conversations that are tasks are in [sources.md](sources.md) §Gmail.

## At a glance

| | Gmail | The school's mail | WhatsApp |
|---|---|---|---|
| Read by | the server, over IMAP (`GmailInbox`), every 15 minutes | the PC's worker, through the browser it's signed in to, every three hours while it's on, and when asked | the server, from the messages it holds ([messages.md](messages.md)), every 15 minutes |
| What's read | every conversation of the last 21 days by its flags; the text of those that may be waiting | the inbox's list; a conversation that may want something opened | a chat left three hours with theirs the newest message, one WhatsApp tells you of |
| Who judges | a reading (`mail-triage`), on the PC or the server | the PC's Claude, as it reads | a reading (`chat-triage`), on the PC or the server |
| A conversation's key | `gmail:` and Gmail's thread id | `school:` and a hash of who it's from and what it's about | `whatsapp:` and a hash of the chat's id |
| A draft | written by a job, appended to Gmail's Drafts by the server | written into Outlook by the PC | none: WhatsApp keeps no drafts |

Nothing is sent, moved, deleted or marked read by any of it, but that opening a message in Outlook may mark it read.

## The items (`core/Needs.kt`)

A `Need` is one conversation: its key, its place (`Place.Gmail`, `Place.School`, `Place.WhatsApp`), who it's from, their address in the mail (`address`) and its subject, what they want of you (`what`, a reading's words, 160 characters at most), the day it's wanted by where the conversation gives one (`by`, `YYYY-MM-DD`, else empty), the sentence of theirs that asks it (`quote`, 300 at most), when their newest message came, which of the conversation's messages it was made from (`version`), whether it's more than a reply (`task`) and what's worth knowing as you answer (`know`, 200 characters at most), both a chat's alone, and, closed, why and when. `NeedRules` is its rules, pure:

- **Worth reading** (`candidate`): someone else wrote last, it's in the inbox, it isn't starred, no open Gmail task is of it, and it hasn't been judged as it now is. A starred conversation is a task ([sources.md](sources.md)), so never an item beside one.
- **Made** (`judged`): a reading that says its sender is waiting, with something wanted, makes the item, in place of any there was for the conversation; its draft is kept only where it's of the same messages. One for messages the conversation no longer holds makes nothing.
- **Closed by a read** (`settled`): your reply is its newest message (`Replied`); it's left the inbox (`Archived`); it's starred, or a task is open for it (`Task`); Gmail's read no longer reaches it, its mail older than 21 days (`Aged`); the school's inbox no longer lists it (`Archived`).
- **Closed by a reading**: a later message of theirs that wants nothing (`Settled`).
- **Closed by you**: *Not waiting on me* (`Dismissed`). It stays put away while the conversation holds the same messages, as those are judged already; a new message of theirs is read afresh and may open it again. *Bring back* undoes it, offered for a week (`NeedsPage.BRING_BACK_MS`).
- **Kept**: an open one till it closes, the newest 100; a closed one 30 days (`pruned`). Listed with those wanted by a day first, the soonest first, then the newest (`listed`).

## Gmail's read (`sources/gmail/GmailInbox.kt`)

The server's `mail` job, every 15 minutes once it applies commands (`MailWork.readGmail`), by the sign-in the starred read uses. With none saved, the page says so.

- All Mail is examined (`EXAMINE`, never `SELECT`) and searched for every message since 21 days ago (`UID SEARCH SINCE`). Each is fetched by its flags and labels alone: `UID`, `INTERNALDATE`, `X-GM-MSGID`, `X-GM-THRID`, `X-GM-LABELS`, `FLAGS`, five hundred a fetch. That places every conversation: whose its newest message is (Gmail's `\Sent`), whether any of it is in the inbox, whether any is starred. A draft is no message of it. For the conversations listed already, their drafts are then searched for by Gmail's label with no limit of date (`GmailThreads.draftsOf`, as a refusal to draft finds them), and each found is asked its own `Message-ID`: so a listed conversation says whether it holds a draft (`MailThread.draft`) and whether that's the one made here (`ownDraft`). Of any other conversation neither is known. A listing that describes fewer messages than the search found fails the read, as a conversation not listed is taken for gone.
- Only for a candidate, the newest 12 a read: its newest message's envelope and four headers (`BODY.PEEK[HEADER.FIELDS (LIST-UNSUBSCRIBE LIST-ID PRECEDENCE AUTO-SUBMITTED)]`). A list's or a machine's mail (`GmailInbox.bulk`, or a no-reply sender or known notification service, `EmailRules.automated`) is judged by rule, not waiting, and its text never fetched. But in a conversation that's listed already (`MailReader.Ask.listed`), a machine's message is read like a person's and goes to a reading: it may have settled what was asked, or changed nothing, and the instructions say a person's question still stands where nothing since has dealt with it.
- For the rest of those, the text of its newest four messages, oldest first, each 3,000 characters at most, read as a starred conversation's is (`MessageTexts.text`, `GmailThreads.conversationText`: quotes and signatures cut after the first). Texts are fetched for a minute at most; what's left waits for the next read.
- No text is fetched while nothing could read it: Claude off or without its key, and no worker paired.
- A read that changes nothing writes nothing, but its time once an hour (`Needs.observed`). A conversation the read no longer reaches is forgotten as judged, so one that comes back is read afresh.

## The readings (`needs/NeedsPrompts.kt`, `NeedsAnswers.kt`)

The conversations to judge go to the queue eight a job at most (`mail-triage`), and fewer where their text together would pass what a call holds (`Pricing.MAX_INPUT_CHARS`, `MailWork.batches`), so none is ever cut short; none while a job still to finish holds it. Its instructions say who's waiting (asked for something only you can give, and would notice not getting it) and who isn't (a newsletter, a receipt, a message that only tells, a thank-you, one to many that asks nothing of you); unclear is not waiting. Each conversation is under its number, with who it's from, its subject, when its last message came and its text; the answer is a list by number: `waiting`, `what`, `by`, `quote`, every field plain. With it goes your profile, as every call's has.

`NeedsAnswers.triage` lays the answer on what was asked: a number it wasn't asked of is dropped, one with no answer is read again, a day that isn't one is left out. An answer can come long after its asking, so it's held against what the last read of Gmail found (`MailWork.asAsked`): a conversation you've replied to since, that's left the inbox, been starred or made a task, or that has a newer message, makes no item, and the newer message is asked of by the next read. With no read made since the server started, only the tasks are held back, and the next read settles the rest. A job given up after two failures has its conversations kept as judged as they are (`Needs.unjudged`), so they aren't asked of again till a new message; an item already listed stays, as nothing was learned of it.

**What's new is put to Felix** (D-184). A reading, or the school's read, that opens an item, or opens one again for a newer message (`NeedRules.opened`), tells his looks (`Looks.needsOpened`), but of a sender or chat under *Who he doesn't message you about unasked* (`NeedRules.left`: its address, its whole name, or words all in the name). *Bring back* tells him nothing.

The same words are run whoever runs the job, the PC's worker under Claude Code or the server through the API (`ModelEffort.Job.Mail`, medium effort): the job holds them. Their golden copies are `mail-triage`, `mail-draft`, `mail-fresh`, `school-mail`, `school-draft`, `school-search` and `chat-triage` in `engine/src/test/resources/prompts/`.

## WhatsApp's chats (`core/ChatNeeds.kt`)

The server's `chats` job, every 15 minutes (`MailWork.readChats`), from the messages it holds. WhatsApp shows which chats are unread, so a chat is an item only where it's more than that (D-183).

- **Worth reading** (`ChatNeeds.candidate`): nobody's written in it for three hours; its newest message is theirs, within three days; it hasn't been judged as it stands; and WhatsApp told you of that message. A muted or archived chat posts no notification, so it's never read. A message read with the chat open has none either, so one counts where the chat's had a notification in the last fortnight. When each chat was last heard by a notification and off the screen is kept beside the messages (`MessageStore`, the table `live`), as what's heard goes once a backup stands for it.
- **The reading** (`NeedsPrompts.CHATS`, `chat-triage`, six chats a job at most): each chat's newest 25 messages, with the fortnight's calendar and your open tasks by title. It makes an item in two cases. A *task*: the chat asks you to do something beyond answering, or you've said you will, and neither it nor your tasks shows it done or listed. Or something *worth knowing*: somebody's waiting for your answer, and a fact in your calendar or tasks bears on it, said in `know` ("You have a driving lesson Fri 18 Dec, 16:00 to 17:00"). That you're free is no reason. Everything else is no item, and so is anything unclear.
- **Held against what's been said since** (`MailWork.chatsAsAsked`): an answer about a chat somebody's written in since makes nothing, and the chat's read again once it's been left. A backup's row of a message heard live, within three minutes of it, isn't a new message (`ChatNeeds.same`).
- **Closed** (`ChatNeeds.settled`): one that only wanted an answer, when you write (`Replied`); one with more to do is read again after your message, and the reading says if it's settled; nothing said for three weeks (`Aged`). *Not waiting on me* as for the mail. *Draft a reply* isn't offered.

## The school's mail

Outlook on the web has no API the app can use, so the PC reads it, in the browser it's signed in to (`school-mail`, a job only the PC can run). `MailWork.schoolDue` queues one where a worker is paired and none waits: every three hours, outside quiet hours, as a read has the PC's browser for some minutes; and at once when it's asked for, quiet hours or not.

- **Asked for**: *Read school mail now* on Work (`ReadSchoolMail`), or Felix's `sync` naming Outlook ([felix.md](felix.md); he calls it Outlook, school mail or school email). With the PC there his line says it's reading; with it away, that it's read as soon as the PC is on. The asking is kept (`school.askedAt`) till a read answers it.
- **The read** (`NeedsPrompts.SCHOOL_READ`): the browser picked by the device id the worker's own config holds, a tab of its own on Outlook, the inbox's list read back three weeks, and a conversation that may want something opened. It's told the open items, so one listed with the same last message isn't opened again. It answers every conversation in the inbox: who it's from, its subject, when its last message came, whether that's yours, and whether its sender is waiting on you, by the same rule as Gmail's reading. It never signs in: a sign-in page is answered as signed out, and the page says so.
- **Taken in** (`NeedsAnswers.school`, `Needs.schoolRead`): a conversation's key is `school:` and the first eight bytes of a SHA-256 of its sender and its subject without a reply's or a forward's prefix, as the page shows no id and a key names no one; its version is its last message's time and whether it's yours. What's open is settled by the list, and only a conversation not judged as it now is makes or changes an item, so one put away stays put away.
- A read that fails says why in the page's words, and what's listed stays.
- **Searched for Felix** (`school-search`, D-182; [felix.md](felix.md) §What he can look in): the PC searches Outlook for his words and answers what the likeliest conversations, four at most, say that bears on your question (`NeedsPrompts.SCHOOL_SEARCH`, `NeedsAnswers.schoolSearch`). One waits for the PC two days at most (`MailWork.oldSearches`). It makes no item.

## Drafts

*Draft a reply* on an item (`AskDraft`, `Needs.askDraft`) marks it asked and, on the server, queues the writing once the command has committed. Not of a closed item, nor while one's being written or is saved.

- **How you write** (`Settings.mailVoice`, *How you write emails* on Settings' About you, on the phone and the website; 12,000 characters at most, `SettingsLimits.MAX_VOICE`): your own notes, sent as the second part of a draft's instructions. With none, the draft is short and plain.
- **The writing** (`NeedsPrompts.DRAFT`, `mail-draft`; `ModelEffort.Job.Draft`): from what's wanted of you and the conversation's newest eight messages, read as the draft is asked for (`GmailInbox.conversation`). Only the body; no fact, date or promise the conversation doesn't support, and no name or address from anywhere but it and your notes; what only you know is written the likeliest way in square brackets.
- **Into Gmail** (`GmailDrafts.reply`, `DraftMessage`, `ImapWriter.append`): the conversation's messages are read again, their newest that isn't yours is the one answered, and the draft is addressed to whoever wrote it (its `Reply-To` if it has one) with everyone else it went to copied, as Reply all would, yours to cut down. `In-Reply-To` and `References` name the message answered, which is what puts the draft in its conversation. Plain text, base64; a header's value can hold no line break, and words beyond ASCII are encoded words. It's appended to the mailbox with the `\Drafts` special use, whatever it's called, flagged `\Draft \Seen`: `APPEND` with a literal, the message sent only once the server says to go on (`ImapClient.sendLiteral`). Each command is logged by its name and the draft's length.
- **Into the school's mail** (`NeedsPrompts.SCHOOL_DRAFT`, `school-draft`, the PC's alone): the PC finds the conversation, clicks Reply, types the reply above the signature, waits for "Draft saved", and leaves the compose by another row of the list. It answers what it typed and whether the page saved it.
- **One draft a conversation** (`DraftThere`, 7.2.1, Q199). Gmail's page shows one draft in a conversation, the newest, so another would hide the one that's there, yours or the mail brief's. A Gmail conversation that holds a draft is found by Gmail's `\Draft` label (`GmailThreads.draftsOf`; [sources.md](sources.md) §Gmail has why the label), twice: as the draft's asked for, before anything is written, and again as it's put there, in case one came meanwhile. Either way nothing is written into Gmail, and the item says there's a draft there already and to send or delete it, then try again (`MailWork.DRAFT_THERE`). A draft is never a message of its conversation, so one is never answered or read as something said. The school's mail isn't checked: Outlook's page shows every draft of a conversation.
- **The item follows Gmail** (`NeedRules.draftsGone`, 7.2.2). What an item says of a draft is taken off once Gmail's read no longer bears it out: a saved one once the draft made here is gone from its conversation, deleted there or written over by an edit of yours, whatever other draft is there (one you've sent closes the item, as your reply); and the refusal for a draft there already once the conversation holds none. The item can then be asked for a draft again. Only a read that began after the draft was saved, or refused, takes it off, as an earlier one can't have seen it; one being written, or one that failed some other way, is left. The school's mail says nothing of drafts, so its items keep theirs.
- **Never sent.** IMAP can't send, and the PC's instructions name what it never clicks (Reply all, Forward, Send, Discard and the rest). A draft is yours to open, edit and send.
- **On the item** (`NeedDraft`): asked, then saved with its words (6,000 characters at most), to read on the page; or not made, with why, and it can be asked for again. Gmail refusing it, the conversation gone, a draft there already, or the job given up after two failures each say so.
- **One asking, one job** (`MailWork.asking`, `asked`): a draft's job carries its item's key and when it was asked. Where a newer message comes, the item's closed or the draft's asked for again before the job's answer, the job's been overtaken: it's let go without being run where nobody's taken it, its words are put nowhere, and its failing fails nothing. An asking made again has a job of its own. Putting an item away while its draft's being written stops the asking (`Needs.dismiss`), so brought back it can be asked for afresh.
- **Asked for through Felix** (D-182, `Reach.draft`): a listed item's draft, with what you want said going with it (`NeedDraft.say`); a reply in a Gmail conversation that isn't listed, which he's found by a search; or a fresh email (`MailDrafts.fresh`, `NeedsPrompts.fresh`, `schoolFresh`), from Gmail to an address or from the school's mail to a person the PC finds. With no item to say what came of it, the chat does: "draft's saved in gmail, in the conversation. yours to check and send:" and its words, or why it wasn't made. The same is said of a listed item's where it was asked for in the chat.

## The store (`data/NeedsState.kt`)

`needs.json`, version 2: the items, open or lately closed; which conversations have been judged, each by its version (`judged`); how each place was last read (`gmail`, `school`, `chats`, each a `PlaceRead`: when, what went wrong, and since when a read of the school's mail has been asked for); and whether the PC's worker is there and since when (`PcSeen`), written as it changes, never each minute.

- **One writer**, `needs/Needs.kt`, held by `ArchitectureTest`. On the server its ports queue a draft and a school read once the command that asked has committed (`MailWork.ports`); on a phone they do nothing.
- **Mirrored** (`Stores.MIRRORED`): the server makes it and the phone pulls it. A phone's own run of a command changes its copy alone, so a tap shows at once; what the server sets going reaches it at the next pull.
- **In no backup**, and cleared by no reset: the mail gives it back, as a source gives its tasks.

## The commands (`sync/protocol/NeedsActions.kt`)

`DismissNeed`, `ReopenNeed`, `AskDraft` and `ReadSchoolMail`, each a command: made through the phone's `Commands` by Work's section, or sent by the website as the server gave it. None is ever stale; the first three are refused where the item has changed under them ([sync.md](sync.md) §Stale commands).

## The page

The words are `ui/NeedsPage.kt`'s, the phone's and the website's alike.

- **The phone** (`ui/NeedsSection.kt`, in Work's list over the tasks, once the server's first read has reached it): a heading that folds, with how many; each item a tile with what's wanted, its subject, where it is, who and how long ago, the day it's wanted by, what's worth knowing as you answer, their words, and what's become of its draft; *Draft a reply* (*Try the draft again* after one that failed), *Read the draft*, *Not waiting on me*. Under them: those put away lately, each with *Bring back*; how Gmail's inbox and the school's mail were last read; whether the PC is on; *Read school mail now*.
- **The website** (`web/src/Needs.tsx`, `NeedsViews.of`): the same, in the view Work is sent (`WorkView.needs`), each button with its label and the action it sends, none where it can't be pressed.
- Gmail can't be opened on one conversation from outside, so an item has no Open: its subject and sender are what to look for.

## What's sent, kept and logged

[privacy.md](privacy.md) has the whole of it. A reading sends the text of a conversation or a chat that may be waiting on you, a chat's with your calendar's fortnight and your tasks' titles; a draft the conversation and your notes on how you write. A job's words are kept in the queue only till it's done. Nothing of the mail is logged, on the server or the PC: a job is logged by its kind, how long it took and how it went.

## Testing

`NeedRulesTest` and `ChatNeedsTest` (`:core`); `NeedsTest` on a temporary store, `NeedsAnswersTest`, `DraftMessageTest`, and `GmailInboxTest` over a scripted IMAP server, the draft's `APPEND` among it (`:engine`); `MailWorkTest` and `WorkQueueTest` in `:server`, Gmail and Claude stand-ins that keep what they're asked, the worker's two routes in `ApiTest`; Felix's Outlook `sync` in `GapsTest`; the worker itself in `worker/tests`.
