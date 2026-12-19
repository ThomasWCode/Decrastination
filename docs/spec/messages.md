# WhatsApp's messages

The phone reads WhatsApp (D-180). The server holds the history (D-181), lets Felix look up messages (D-182) and uses selected chats for [Needs you](needs.md) (D-183).

Nothing's ever sent, and nothing in WhatsApp is changed. No linked device is used.

## At a glance

| | Its notifications | Its screen | Its nightly backup |
|---|---|---|---|
| Read by | `WhatsAppListener`, a notification listener | `WhatsAppScreen`, through the focus service | `BackupReader`, from WhatsApp's own folder |
| What it has | what others send, as it arrives | the chat open in front: what you send, and what arrives with it open | everything, both ways |
| What it hasn't | a muted chat's, and what you send | any chat not opened | today's |
| What it needs | access to notifications | the focus service on | access to all files, and the backup's 64-digit key |
| It's | provisional | provisional | what's kept |

Settings → Sources → WhatsApp (and Setup) switches the three on or off together, and says what each needs and has. Switched off, nothing's heard or read and nothing of it stays on the phone; what the server holds stays till it's reset.
The notification listener checks the switch before extracting a sender or text. Turning reading off or resetting Messages cancels delayed screen reads and forgets the last open conversation. A result from before the change cannot repopulate the phone.

## What's read and what isn't

- **Chats**: those of two, by the other's number or WhatsApp's own id for them, and groups. Locked chats are read like any other (Q202).
- **Left out**: channels, statuses and broadcast lists; a group's or a chat's own notices (someone joined, the messages are encrypted); an album's cover, as its photos are messages of their own.
- **A message** (`WhatsAppMessage`) is its chat, WhatsApp's id for it, whether it's yours, who wrote it in a group, when it was sent, its kind (text, photo, video, voice, document, sticker, place, contact, poll, call, deleted, other) and its words: a photo's caption, a document's file name and caption, a poll's question. A photo or a recording itself is never read.
- **Names** aren't in the backup, which has only numbers, but for a group's. They come from your contacts, read on the phone; a name goes to the server only beside a chat or a sender of WhatsApp's. A number missing from your contacts can be the local name. For Needs you and Felix a stable neutral label replaces that number, including a group sender's. This doesn't remove numbers from what someone writes.

## The live readers

Both give `Messages` what they hear, kept in `messages.json` and sent to the server within a minute (`MessagesWorker`), or at the next 15-minute sync.

**Notifications.** A chat's notification lists its unread messages (Android's `MessagingStyle`), each with its sender and time. It carries a tag, the SHA-256 of the chat's id in base64 (`HeardRules.tag`), which says exactly which chat it's of once a backup has named them; before that, or with a tag not known, the chat's name does, where only one has it. Android gives a listener every app's notifications: any but WhatsApp's is left unread.

**The screen.** `FocusService` hears WhatsApp's window change, and `WhatsAppScreen` reads the chat open at most every second and a half, off the main thread: its name, and each row's words, time, ticks (on yours alone), sender's name and the day over it, by the ids WhatsApp gives its views. One you've just sent has no ticks for a moment: a row at the right without them is left till the next look. An edited message is heard again as it then reads, the two held till the next backup. A row says its time and not its day (`ScreenRules`):

- a row under a day's divider in sight has that day, *Today* or *Yesterday*; an older day's is left, as a backup has it;
- with no divider in sight, the rows' day is that of one of them heard already, or today where the chat is at its end and its last row is within five minutes of now;
- otherwise the rows are left for the night's backup.

Nothing older than the last backup's newest message is taken off the screen, so scrolling back hears nothing twice.

**One message heard twice** is one: the same chat, side, kind and words within three minutes, whichever reader (`HeardRules.same`). The first heard stands. Two of the same words that close together are taken for one too, which can be wrong till the next backup and no longer. The other way about, a photo or a recording heard by both can be held twice till then, as its notification says it in WhatsApp's words and the screen's row in none.

WhatsApp can change its notifications or its views without a word. A reader then hears less, never something wrong by design, and the backup still has it all.

## The backup

WhatsApp writes its backup each night to `Android/media/com.whatsapp/WhatsApp/Databases`, end-to-end encrypted (`.crypt15`) with the 64 digits it gave when that was switched on. The phone reads it there, at the first 15-minute sync after it's written (`Messages.step`):

1. **The files** (`BackupReader.current`): the newest whole database, `msgstore.db.crypt15`, written about every six days, and each `msgstore-increment-N.db.crypt15` since, in order. Those of older backups have dates in their names. A file written in the last two minutes may not be finished, so it waits.
2. **Opened** (`Crypt15`): a length byte, a features byte, a protobuf holding the IV, the AES-GCM ciphertext, an MD5. Its key is made from the 64 digits by two HMACs. Inside, deflated, is a SQLite database, or for an increment a zip.
3. **Read**: the database's `message`, `chat`, `jid`, `jid_map` and `message_media` tables, with Android's SQLite, from a copy unpacked into the app's cache and deleted as it's read. An increment is **the changes since the one before it**, not since the whole: its `messages.bin`, one or more length-prefixed chunks of WhatsApp's history-sync protobuf, and the rows deleted. Each replaces, adds or deletes by the row's number in the database, so an edited message replaces the one it was.
4. **One person, one id**: WhatsApp writes some people by an id of its own (`@lid`) in some places and by number in others; `jid_map` says which is whose, and the number's is used.
5. **Checked** (`BackupReader.read`). The increments must run from 1 without gaps. Each increment must give the right total row count, including those rows that aren't messages. A missing increment, even a previously read final one for the same database, or a bad count stops the upload. Settings reports the problem. The next sync tries again without changing the last good backup or removing provisional messages.

WhatsApp publishes none of this. It's read as the files on the phone were found to hold it (`MadeUpBackup` makes the same shapes for the tests), so a change of WhatsApp's is said in Settings (*WhatsApp's backup couldn't be read*) and changes nothing that's held.

## The server's copy

`messages.db` lives beside the server's state database (`server/MessageStore.kt`). `messages`, `days`, `chats` and `people` hold the backed-up history and its names. `heard` holds provisional messages. `live` records when each chat was last seen or notified. Litestream copies only the state database. If `messages.db` can't be opened the phone supplies the history again.

Every message is kept, with none aged out (Q184).

**Kept the same, day by day** (Q201; `WhatsAppDays`). A complete backup with at least half the messages the server holds replaces its history. Each day's messages, by UTC, have a digest, made alike on the phone and the server. After reading a backup the phone asks for the server's days and sends each that differs, whole, in place of what was held of it:

- a message that came late, was edited, or was taken back changes its day, so the day's sent again;
- one deleted in WhatsApp, by you or for everyone, goes from the server the next night;
- a day with nothing left is sent as an empty one.

A backup with less than half the messages the server holds may come from a fresh installation. Each changed day goes to `/messages/merge`, including days with fewer messages. Matching keys update in place. Other keys, names missing from this backup and provisional messages stay. Settings flags the smaller backup. An older server that refuses the merge leaves it to retry after the update.

**Filled again by itself.** At each sync the phone asks what the server holds: a count and one digest of all its days. A server that's been cleared, or made afresh, says another digest than it did when it last took the backup, so the phone reads the backup again and sends what's missing, and all it has heard since.

**The backup takes the provisional rows' place.** Once a complete replacement has reached the server, what was heard before it goes, on the phone and the server alike (`HeardRules.covered`): a message older than the backup's newest by three minutes, and heard before the backup was written. One inside the three minutes waits for the next night's, and so does one that reached the phone after the backup was written, as the backup can't have it. What a backup has stood for isn't heard again, though WhatsApp says a chat's unread messages afresh with each new one, over several nights if it stays unread (`MessagesState.covered`, the latest five thousand). What was heard by a chat's name is put under the chat once the backup names it (`HeardRules.placed`). Where no backup comes, what's heard is kept a fortnight, five thousand messages at most, on the phone (looked at each sync) and on the server (daily, beside its other tidying).

## On the way

Six routes, the phone's alone ([server.md](server.md) §The API), and no commands: a command is kept 90 days and streamed to R2 with the database, which these mustn't be.

| Route | Does |
|---|---|
| `GET /messages` | what's held: the count, the digest, the newest message's time, how many heard |
| `GET /messages/days` | each day's count and digest |
| `POST /messages/days` | some days, each in place of what was held of it; with the last, the names and how far the backup stands |
| `POST /messages/merge` | each part added by message key, names updated, no days cleared or provisional rows retired |
| `POST /messages/heard` | what the live readers heard |
| `POST /messages/clear` | all of it let go, at a reset on the phone |

A part is two thousand messages at most and well inside the 16 MB the server takes (`MessagesWire.ROOM`). A day goes in one part; one too long for that goes over several, each after the first adding to it (`MessageDay.more`), and one stopped between them has another digest than the backup's, so it's sent again. No log line on either side holds a word, a name or a number: counts, times and the kind of a failure.

## What they're used for

The server supplies the messages for these reads (D-182, D-183). A reading for Needs you can run on the PC or through the server's API call.
- **Felix's looks** ([felix.md](felix.md) §What he can look in): `MessageStore.search` (every word of his in a message, the newest 25), `named` and `last` (a chat by its name, its newest 40 messages, or a day's), and `chats` with each one's newest 12 for what's newest in them all, over four days. A message heard live and not yet in a backup is marked so, and he's told never to say from those alone that someone hasn't been answered.
- **What needs you** ([needs.md](needs.md) §WhatsApp's chats): the chats left a few hours, read for something to do or worth knowing.

## Resets and backups

- **Raw history and prompts** (D-201). WhatsApp's own backup restores the history. The replicated queue holds hashed chat keys and message times. Either runner gets the prompt made in memory at execution. Old snapshots can still hold past prompts.
- **Derived words**. Needs you summaries and their short source quotes are in the replicated state, outside the export, nightly file and reset copies. A quote deliberately put in chat can travel with chat in all those copies.
- *Settings → Reset → WhatsApp's messages* and *Everything learned* clear the server's WhatsApp history without a copy. In commands mode the phone waits for the server to confirm the reset. It then clears its local copy, keeping messages heard after the request. It sends no second clear. While mirroring, the phone clears locally and asks the server to clear before sending anything else (`MessagesState.clearing`). A website reset clears the server's copy. The phone keeps messages heard since the last backup. While reading is on, the next sync fills the server again. Switch reading off first to keep it empty.

## From a PC

`whatsapp-read` [`--ez again true`] sends what's been heard and reads the backup now, the same as the sync does; `whatsapp-state` says what's held. Both log counts and times alone ([storage-and-backups.md](storage-and-backups.md) §Commands from a PC). The key can be loaded with the other credentials, as `DECRASTINATION_WHATSAPP_KEY` (`scripts/load_credentials.py`).
