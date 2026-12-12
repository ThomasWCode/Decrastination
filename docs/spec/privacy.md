# Privacy

What leaves the phone, what's kept on it and for how long, how secrets are kept, what the activity log holds, and the rules for the public repository.
Until it's paired with the website, the app runs on the phone and talks to Claude and to the sources' own services, and, built with the Firebase project's file, to Firebase Cloud Messaging, paired or not (below); it talks to nothing else. Paired and sending commands (D-141), the state is held by the owner's own server and the phone keeps a copy ([server.md](server.md), [sync.md](sync.md)): the server calls Claude, reads Power Planner and Gmail and writes to Gmail, and the phone reads only what's on it (Teams, AnkiDroid, the calendar, WhatsApp) and sends that on. The PC builds and tests it, and, paired as the server's worker (D-177), runs the server's heavy work while it's on and reads the school's mail (below, *The PC's worker*).

## What leaves the phone

**The owner's server.** Paired, the phone keeps in step with the server over TLS with a token of its own ([sync.md](sync.md)). While it mirrors it sends the stores `Stores.MIRRORED` names, whole, and the calendar as last read; once it sends commands, each change as a command, what Teams, AnkiDroid and the calendar hold as they change, the photos of work and of the chat, and a backup you import. Either way the server then holds tasks and their readings, settings, the timer, the chat and what Felix remembers, the log, Claude's month, and Gmail's journal of writes (each email's subject, which its task holds already, and Gmail's ids for its conversation's messages), as the server makes the writes. None of the secrets goes; `runtime.json`, `calendar.json`, `messages.json` and `sync.json` never go as stores, though the id Firebase reaches the phone by, which `sync.json` holds, goes on its own (below). The server has sign-ins of its own: the Power Planner login and the Gmail address and app password are typed into the website (D-143) and kept sealed under a key held outside the database (`MASTER_KEY`), and Claude's key is in the box's environment ([hosting.md](hosting.md) §Secrets). On the box they're plain JSON in SQLite, readable only there, behind the owner's GitHub sign-in or a device's token; a copy streams to a private R2 bucket (D-131), which holds them as the database does, and each night a backup, plain JSON as the phone's is and never the credentials, goes to a private Backblaze B2 bucket (D-144), as a reset's copy does. Each store's earlier texts are kept 30 days, whole for a day and then one an hour (D-151), R2's snapshots 14 days (D-154), the commands on record 90 days, and a nightly backup till B2's rule lets it go (hidden 60 days after it's written, deleted 60 after that), so what's cleared on the phone is gone from the website at once and from the server's copies after that. Sessions and device tokens are kept hashed. Nothing there is shared with anyone, and no log line holds a store's content, a credential or a header.

**WhatsApp's messages** ([messages.md](messages.md), D-180, D-181). These are other people's words as much as yours. While *Read WhatsApp* is on, the phone sends the owner's server every message of every chat of two and every group, locked ones among them: its words, its time, who wrote it, by number and by the name your contacts give them, and what kind of message it is; never a photo, a recording or a file. They're kept there with none aged out, plain in a database of their own, which nothing copies off the box: not R2, not B2, not a backup or a reset's copy. What's deleted in WhatsApp goes from the server the night after. They go to nobody else: no call to Claude holds one. The backup's key never leaves the phone, and your contacts go only as the names beside WhatsApp's chats and senders. No log, on the phone or the server, holds a word, a name or a number of them.

**Firebase Cloud Messaging** ([sync.md](sync.md) §Told at once). Built with the Firebase project's file (D-145), the app registers with Firebase at its starts, as Firebase's library does by itself, paired or not. The end-user data Firebase names for Cloud Messaging is this copy of the app's installation id, which it keeps until it's deleted (https://firebase.google.com/support/privacy). The messages come through Google Play services, as every Cloud Messaging message does on Android, under the phone's own registration with it, and Firebase's libraries say their versions with what they send. Paired, that id goes to the owner's server too, kept with the phone's device, so the server can tell the phone of a change. A message from the server says only a revision number: what changed comes by the phone's own pull, over TLS with its token, so nothing of the state goes through Google. No analytics library is in the app.

**Claude.** The Anthropic API, through its Java SDK, is called only while Claude is on and its key in use (`ModelGateway.claudeKey`), every call through `ModelGateway.call` ([readings.md](readings.md)). Once the phone sends commands the calls are the server's, with its own key (D-142): the phone's gateway is given none then, and what each job sends is the same.
Every call sends its job's instructions and, but for the web search, your profile (AI-05, AI-06, `enrich/Profile.kt`):
- your year group (none in the chat's and Felix's own calls, which say only "A UK sixth-form student", D-120), and your subjects (Settings' map of your class codes to subjects, or the codes as they are);
- the school day's lessons, from the first start to the last end in the timetable's week, the next days off with their names, and the Anki textbook;
- the lines you wrote about yourself, Felix's standing instructions, and what he remembers, one held for a while saying how long (its date, or its task's title).

Each call's text is cut to 40 000 characters, the profile to 16 000. What else each job sends:

| Job | What it sends besides |
|---|---|
| An email's reading | The starred conversation, oldest first: who sent each message and when, the subject, its text (up to 16 000 characters), attachments by name; your answers to its question; its steps as planned |
| An assignment's or an item's reading | Today's date; the task's title, class, due date and instructions (an assignment's with its attachments' names, its links and the decks' topics); your answers to its question; its steps as planned |
| A photo with a task (AI-23) | The photo of the work, with its reading |
| A photo of homework (NF-01) | The photo, and today's date |
| The chat | Your photos with your newest message (four a message), any kept from one within ten minutes before it, and those Felix asks to see again; the conversation's last 12 messages and his last two nudges with your replies; your reminders still to come, their words and when; the open tasks with their steps, their classes and subjects, and the notes on them, yours and his (standing ones, and those on finished tasks, too); the fortnight's calendar events (titles and times), each class's next lessons from Power Planner's timetable, your changes, your own tasks finished lately, Felix's settings, your pace, and a timer running; each open task's own text (instructions, an email's conversation, notes: 600 characters each), with its attachments' names, links, an email's sender and the whole text's length; the whole text (8 000) of the task a message is about, and of up to three he asks to read; where he asks, the week's numbers (this week so far and last: work finished and deadlines met, by subject) and the calendar past the fortnight (the four weeks after it, or a month: titles and times); an event's place and description, for a message about it; and his story of today (the work finished today and what was said, yours and his) and his diary (the last seven days, the week before, the week's check-in in your words), D-120 |
| Felix's messages | The reason and the time, the task it's about and a timer running, work its source confirmed, his story of today (the work finished today and what was said, yours and his, his feelings noted), his diary (the last seven days, the week before, the week's check-in in your words), his texts before today with your replies, a reading's question; the task's own text (1 500 characters), with its attachments' names and links, and the notes kept with it; a reminder's words (the one coming, or in the morning today's); in the morning, the open tasks due by the end of tomorrow or overdue |
| An instruction | Your words; what they're about (a task's title, sender, class, due date, minutes and details); the open tasks and the fortnight's events; for a reply to his question about a reading, that question |
| The memory tidy | The facts Felix remembers with neither an until nor a task, with the day of each, beside a profile without the facts |
| What's waiting on you (`mail-triage`, D-178) | Today's date, and up to eight Gmail conversations that may be waiting on you (in the inbox, not starred, someone else's the newest message, not a list's or a machine's): for each, who its newest message is from with their address, its subject, when it came, and the text of its newest four messages, 3,000 characters each at most. No other mail's text is fetched at all |
| A reply's draft (`mail-draft`, D-179) | Today's date, which account it's from, who it's to, the conversation's subject and what they want of you, the conversation's newest eight messages, and your notes on how you write (*How you write emails*, up to 12,000 characters) |

**The web search** (`enrich/WebResearcher.kt`): what to look up, your message's words and today's date go to Claude, with your year group in its instructions and your time zone given to the search tool, but no profile. Claude's web search tool then searches the web (at most three searches, located in the UK) and reads the pages it finds.
It runs only while Felix may search (`felixSearches`), and only when a message needs facts neither you nor the app have given ([felix.md](felix.md)).

**The PC's worker** (D-177, [server.md](server.md) §The queue). While the PC is on and paired, a job of the two above is run there in place of the server's call: the same words go to Claude through Claude Code, headless, under the subscription the PC is signed in to, never the API's key, which the worker leaves out of what it starts. Claude Code adds what it tells every session of its own (the folder it runs in, an empty one made for the job; the system; the date; the account it's signed in with); the worker starts it with none of the account's own settings, so no instructions or memory of that account's go with a job. Two jobs are the PC's alone, as only its browser is signed in to the school's mail: reading it, where Claude Code drives the browser (the Claude in Chrome extension) through Outlook's inbox, opening what may want something of you, and answers each conversation's sender, subject, time and whether it's waiting on you; and writing a reply into it as a draft, from your notes on how you write. Those tools are given only to those jobs; the others have none. What the worker sends the server is each job's answer, how long it took and how it went.

**Drafts are never sent** (D-179). A draft is appended to Gmail's Drafts by IMAP, which can't send, or typed into Outlook by the PC and left there: yours to open, edit and send.

**The sources** ([sources.md](sources.md)):
- Power Planner's web API, with your login (`sources/powerplanner/PowerPlannerApi.kt`);
- Gmail over IMAP with an app password, read with `EXAMINE` and `BODY.PEEK` (`sources/gmail/Imap.kt`), so a read changes nothing in the mailbox; its two writes are an email finished here unstarred and archived (D-106, `ImapWriter`), which changes those two and nothing else, and a draft appended to Drafts (D-179), each logged by command, never a subject, an address or a word of a draft;
- all of Gmail, on the server alone, for what's waiting on you (D-178, `GmailInbox`): every message of the last 21 days by its flags and labels, and the text only of the conversations in the row above;
- Teams (through the Teams widget app's provider), AnkiDroid and the calendar are read on the phone, and so is WhatsApp (above): its notifications, every other app's left unread; the chat open on its screen; and its own nightly backup.
- Once the phone sends commands, Power Planner and Gmail are read, and Gmail written, by the server with its own sign-ins (`Source.SERVERS`, D-133); what the phone reads of Teams, AnkiDroid and the calendar goes to the server as it changes (`ObserveSources`, `ObserveCalendar`).

**The calendar**: the app writes only the deadlines' all-day events, to the calendar you pick, each with its task's title, source and due time; a Google calendar's sync sends them to your Google account. It deletes only its own events, those earlier releases wrote included, and a sync deletes them there too ([calendar.md](calendar.md)).

**What you send yourself**: the record (Stats' export, CSV files, PL-11) and a backup (Export) go wherever you share or save them.

**The website's own.** Its sign-in goes through GitHub, which learns that the owner signed in and nothing of the state (D-128). A browser that's asked to be told with its tab closed is told through its own push service, each message sealed for that browser (RFC 8291), so the service carries it and can't read it ([website.md](website.md) §What's told).

**Cloudflare's analytics**: once a day the server asks it what R2's bucket holds and how many requests it took this month, naming the account and the bucket, with a token that reads analytics alone; sizes and counts come back, kept on the box a month. Nothing of the stores goes.

Nothing else: no analytics, no crash reports (crashes are written down on the phone), and no Android cloud backup. From a PC, `ai-endpoint` sends Claude's calls to a stand-in server instead, till the app restarts; `ai-check` sends one task of each reading's job, and made-up words for the other jobs, to the stand-in it names, with a dummy key, outside the gateway; and `ai-prompts` and `chat-context` write what would be sent into the app's files ([storage-and-backups.md](storage-and-backups.md)).

## What's kept on the phone

| What | Where | How long |
|---|---|---|
| Tasks, their text and readings | `tasks.json` | A finished task while its source still lists it, or a fortnight from its finish where that's longer; one its source stops listing is finished then; your own till you delete it. A fortnight after it's finished, its text, reading, answers, photo and attachments' list go, its record kept (C-Q3) |
| The activity log | `log.json` | 120 days; each week's totals two years |
| The chat | `chat.json`, `chat-archive-<yyyy-MM>.json` | Every message, Felix's among them, till you clear it: the newest 200 or 14 days' in `chat.json`, the rest in the archive, a file a month |
| A photo sent in the chat | `photos/chat-<hash>.jpg`, on the phone and the server, never in a store, a backup or R2 | Till Felix has answered its message, or 14 days from when it was sent with *Delete after use* unticked; a chat reset takes it at once. His line of it stays with the message |
| What Felix remembers | `memory.json` | Facts within 6 000 characters, the oldest out first; up to 20 standing instructions; till you delete them, or, one held for a while, till it runs out: its date gone by, a fortnight after its task finished, or its task gone for good (D-103) |
| Felix's notes and your reminders | `felix.json` | A note till it, or the task of yours it's on, is deleted (kept while that Undo stands), or, on a source's task, till that task has left the task list (a fortnight after it's finished, longer while its source lists it as finished) and its source has been read since the note was made (the morning's prune); a reminder a month after it's sent, done or let go, a cancelled one while its Undo stands |
| Your changes | `instructions.json` | Till you take them back |
| Claude's calls | `model.json` | The last 100: job, what it's about, tokens, time, outcome, cost |
| Photos of work | `files/photos/` | While a task holds one |
| Crashes | `files/crashes/` | The last three |
| Daily backups | `Documents/Decrastination` | The newest 14; a reset's copy till you delete it |
| Copies of unreadable files | `files/` | The newest three of each |
| The file a migration came from | `files/` (`<name>.v<n>`) | A week from the migration, then let go at the next start |
| What's waiting on you in your mail | `needs.json`, on the phone and the server | Each conversation's sender's name, its subject, what they want in a line, a sentence of theirs, and a draft's words once one's saved: while it's open, then 30 days; which conversations have been judged, by Gmail's ids or a hash, while a read still reaches them. In no backup; no reset clears it |
| What's been heard from WhatsApp since its last backup | `messages.json`, on the phone; `messages.db` on the server | Each message's words, sender and time, till the night's backup takes its place, or a fortnight; the chats' names and numbers, till the next backup or *Read WhatsApp* is switched off. In no backup |
| WhatsApp's messages | `messages.db`, on the server alone; the phone holds one unpacked in its cache while it reads the night's backup, a few seconds | Every one, while WhatsApp's own backup has it; *Reset → WhatsApp's messages* clears them all |
| Writes to Gmail for emails finished here | `gmail-writes.json` | Each with its email's subject and Gmail's ids: till it's made; its receipt a month, or till a read finds the email starred again; one given up till *It's sorted*. No reset clears it |
| Your answers about calendar events | `calendar.json` | By each event's name, till you change them |
| Days off school and half-days | `school.json` | Till you take them away |
| The record exported from Stats | the app's cache | The day's copy, till Android clears the cache |

A backup is plain JSON in the phone's shared `Documents` folder, holding the chat and its earlier messages, what Felix remembers, his notes and your reminders, your changes, your own tasks, the school calendar's days off and half-days, the weeks of weekly work you've deleted, the pairs you've said aren't the same work, your answers about calendar events (by the events' names), the receipts of writes to Gmail (each with its email's subject), the log, what's learned, Claude's month and the settings.
Apps with access to all files (a file manager, a sync app) can read it, and so can a PC over USB.

## Secrets

`data/SecretStore.kt` keeps the credentials and keys (`Secret`) in `secrets.bin`, encrypted with AES-256-GCM under a key that never leaves the Android Keystore (`KeystoreCipher`).
- It holds the Power Planner login and its session, the Gmail address and app password, Claude's API key, the 64 digits WhatsApp's backup is opened with, and, paired, the website's device token. A parent code's authenticator secret an earlier release set stays in it, read by nothing.
- Values are never logged, shown or exported: screens and the `state` command show only which are set, and backups never hold them.
- They're typed into Setup, or loaded from the PC's user environment by `scripts/load_credentials.py` through a file the app imports and deletes (`import-credentials`).

The PC's worker keeps its own device token under `%LOCALAPPDATA%\Decrastination\worker`, encrypted for the Windows account (DPAPI), with the server's address and the browser's id beside it in plain; its log holds each job's kind, time and outcome, never a word of a prompt or an answer. On the server a job's words are in the queue's table only till it's done or given up, then let go ([server.md](server.md) §The queue); nothing of the mail is logged there either. The table is in the server's database, so what was in it is also in the database's copies for as long as those are kept, as every store's past is ([hosting.md](hosting.md) §Litestream): a row emptied isn't emptied from a copy already made. The nightly file holds no queue.

Two keys are in the code, neither of them yours: Power Planner's web API is called with the development key its open-source web app uses, and every build is signed with the committed debug keystore that the Teams widget app shares, which grants its signature-level permission.

## The activity log

`log.json` (`ActivityLog`) is the record the stats, the calibration, the week's record and Felix read:
- each finished task (title, kind, class, estimate, minutes worked, due and done times, your answer to how it went);
- the check-ins, in your words; each week's record, with its tidy of what Felix remembers; each week's totals.

It's trimmed at each change: 120 days. It goes in every backup; Stats' export shares it as CSV, with Felix's own messages from the chat and your replies; Settings → Reset → Stats clears it, and Reset → "The chat and Felix's history" clears the chat ([storage-and-backups.md](storage-and-backups.md)).
Android's own log (`adb logcat -s Decrastination`) gets the app's notes too: the debug commands log task titles, never a secret's value.

## The public repository

The repository is public: code, tests, docs, commit messages and pull requests are world-readable. [development.md](../development.md) has the working rules.
- No personal data in anything committed: no email addresses, names of people, calendar event names, real task or email titles, addresses, phone numbers, personal dates, school details or device identifiers. Such things are described generically.
- Test fixtures are made up. A test that needs the shape of real data uses a copy in `private/`, never committed.
- `private/` is git-ignored and holds the real data: the evaluation set (`private/eval/`), the phone's data copied ahead of each install, the probes' output, the debug commands' files, earlier APKs, and the phone's helper scripts.
- Ahead of every push, `scripts/scan-public.sh` scans the lines a diff adds for email addresses, phone numbers, and the names, places and identifiers listed in the git-ignored `private/scan-words.txt`; names and dates in prose still want a read.
- Credentials for the PC's tools live in the user environment, never in the repository.
