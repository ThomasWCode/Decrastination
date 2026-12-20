# The PC's worker

`worker.py` runs the server's heavy work on the PC while the PC is on (D-177; [docs/spec/server.md](../docs/spec/server.md) §The queue). Each minute it tells the server it's there and takes the oldest job waiting; it runs the job with Claude Code, headless, under the subscription this PC is signed in to, and sends the answer back. With the PC off, the server runs the same jobs itself. The PC's own browser reads school mail, searches it and writes drafts ([docs/spec/needs.md](../docs/spec/needs.md)). The worker never sends these drafts. One other job is the PC's alone: what you ask Felix to do on this PC (D-190, [docs/spec/felix.md](../docs/spec/felix.md) §Your PC), run as you (below, *A job on your PC*).

It holds no prompt: a job carries the words it's run from. Its only rules are a job on your PC's checks (`pc.py`).

## What it needs

- Windows, Python 3.10 or later. It uses the standard library alone, but for the tray icon:

  ```
  pip install pystray pillow
  ```

  Without those two it runs with no icon, and says what it's doing on the console.
- Claude Code, signed in: run `claude`, then `/login`. No API key is needed, and none is used: the worker leaves `ANTHROPIC_API_KEY` out of what it starts, so a job never bills the API.
- For school mail: the Claude in Chrome extension, and Outlook signed in in Chrome.

## Pairing

1. If the worker is running, wait for its current job to finish and stop it. On the website, open the Phone page and press *Show a PC code* under *Pair the PC*. The code works once, for five minutes.
2. On the PC:

   ```
   python worker/worker.py pair --server https://your.server --chrome-device <id>
   ```

   Replace `<id>` with this PC's Claude in Chrome browser ID. Type the pairing code when asked. Reading, searching and drafting replies in school mail require that browser, signed in to Outlook. Where Chrome is shut, the worker starts it minimised before such a job, in the profile chosen for it (step 3). The worker never picks a different connected browser (D-199).

   - Omit `--chrome-device` to pair a new worker without a browser. On repeat pairing, omitting it keeps the saved choice.
   - Use `--clear-chrome-device` instead to remove the saved choice when pairing. School mail jobs then stay unavailable.
   - The worker shows the saved choice after pairing and with `python worker/worker.py status`. This is the local setting. It does not prove Chrome is connected.

3. If Chrome has more than one profile, choose the one that browser ID belongs to, by a name Chrome shows for it (the profile's own or its account's) or its folder's:

   ```
   python worker/worker.py chrome-profile "<name>"
   ```

   Without a choice, a Chrome the worker starts stops at Chrome's own picker, and school mail isn't read until you pick a profile there. The choice is kept as the folder's name. A profile later removed from Chrome is no longer used, and the worker's log says so. `chrome-profile` alone shows it, and `--clear` removes it. This needs no pairing code.

4. Start the worker again after pairing, or after choosing a profile.

A worker's token opens the queue's routes (`/api/worker/`) and nothing else. Revoke it on the Phone page.

## Running

```
pythonw worker/worker.py run          the loop, with the tray icon and no console
python worker/worker.py status        what it's paired with, and whether the server answers
python worker/worker.py chrome-profile the Chrome profile the worker starts Chrome in: a name chooses it, --clear removes it
python worker/worker.py once          at most one job, polling until it finishes
python worker/worker.py selftest      a live Claude Code check, with no result sent to the box
python worker/worker.py autostart     start it at sign-in (this account's Run key, no administrator needed)
python worker/worker.py no-autostart  take that away
python worker/worker.py hook          what Claude Code calls before each step of a job on your PC: never run by hand
```

For the six worker routes and the jobs they carry see [the queue](../docs/spec/server.md#the-queue). `selftest` uses the configured Claude Code runner, which can make a real call under your subscription. Use the stand-in tests below for an offline check.

The tray and one-shot modes take the same Windows lock. Both poll every ten seconds while busy. A lost connection can delay a stop. The worker acknowledges it only once the process ends. An explicit PC task never runs again automatically. It can leave changes behind, and some of its steps may be missing.

After a crash, restart the worker to send any waiting result. If a stop is still pending, run `python worker/worker.py status`. Check that the job and its children have ended and inspect their effects. Only then, with the tray worker closed, run `python worker/worker.py confirm-stopped --job <id>` using the exact ID shown. This checks for a pending stop and confirms it without running any work.

If the tray says to check `pending.bin`, the worker has paused before taking more work. Quit it and keep both `pending.bin` and any `pending.bin.part` in a private backup. Retry under the original Windows account with the correct pairing. If that fails, check the job, its child processes and any changes it made. Check whether the chat already received its result. Only after settling that job, move the damaged files out of the worker folder and restart. Never rerun a PC task just to recover the reply.

## The tray icon

| Colour | Means |
|---|---|
| Lilac | Nothing running |
| Amber, with a white dot | A job is running: keep the lid open. The PC isn't let go to sleep by itself meanwhile |
| Grey | The server can't be reached, or the worker is paused |
| Red | This PC isn't paired any more: pair it again |

Its menu has *Pause (take no jobs)*, *Open the log* and *Quit*. Paused, it stops telling the server it's there, so within three minutes the server runs what it can itself; the school's mail waits till it's resumed.

## Its files

Under `%LOCALAPPDATA%\Decrastination\worker`:

- `config.json`: the server's address, this device's id there, and the browser's id.
- `token.bin`: the device's token, encrypted for this Windows account (DPAPI).
- `pending.bin` holds an explicit PC result, a stop acknowledgement or an ordinary reply deferred by a sleeping server. Windows encrypts it for this account. Only the same server and pairing can receive it. Resolve a pending result before changing the pairing.
- `worker.log`: each job's kind, how long it took and how it went. Never a word of a prompt or an answer, and no token.
- `kept/`: what a job on your PC overwrote with the file tools (Write, Edit, `fetch_file`), each copied just before (not what a Bash command overwrites; the job is told not to), in a folder of its own; one a week old is let go as the next such job starts.

A job runs in an empty folder of its own, deleted as it ends, with none of this account's Claude Code settings (`--setting-sources ""`), so its `CLAUDE.md` and output style don't colour an answer. A job with no browser is given no tools; one with the browser, the browser's alone; a job on your PC, those below.

The lowest turn limit for any job is three. Earlier servers may ask for one, which the worker treats as three. Higher limits go through unchanged. A job can finish before its limit.

## A job on your PC

A job of kind `pc-task` (D-190) is what you asked Felix to do on this PC, run once at most (`pc.py`): `claude -p`, as you, from an empty folder of its own.

- **Auto mode** (`--permission-mode auto`): Claude Code decides for itself what's safe to run.
- **Its own settings, and none of the account's** (`--settings`, `--setting-sources ""`, `--strict-mcp-config`, no session kept): the hook below, and what auto mode's told of where it runs.
- **Its tools**: Bash, Read, Write, Edit, Glob, Grep and WebFetch (`--tools`), PowerShell's tool off (`CLAUDE_CODE_USE_POWERSHELL_TOOL=0`), so every command goes by the same checks; and its own three, below. Opus, unless `config.json` names another `model`; 100 turns and 30 minutes, then it's stopped; its output as stream-json, read for each step it took.
- **The hook** (`python worker.py hook`, a PreToolUse hook, before each step): the worker's own folder (its token, its log, `kept/`) is always denied; a command that deletes (rm, del, rmdir, Remove-Item, `find -delete`, `git rm`, `git clean` and their kin) or that would read your keys (env, printenv, set, `$env:`, a variable named for a key, token, secret or password, the registry) is asked of you; a file about to be overwritten is copied into `kept/` first, and isn't overwritten where it can't be. A step it can't read is asked. Everything else is auto mode's to judge: the checks go by a command's words, so one that deletes some other way isn't caught by them.
- **The approval tool** (`--permission-prompt-tool mcp__pc__approve`): what's to be asked goes to `pc_tools.py`, a stdio MCP server Claude Code starts for the job, which passes it to the worker over localhost with a secret of the job's own, so the worker's token never leaves it. The worker puts it to you through the server (`/api/worker/asks`), on the phone and the website, and looks every two seconds for your answer. The worker and server both refuse an approval unless its tool and detail fit in full, up to 40 and 4,000 UTF-16 code units respectively. Allowed, it runs; denied, unanswered in five minutes, or with the server out of reach, it doesn't, and the job's told to find another way, or stop and say so.
- **Files** (D-191): `upload_file` sends a file of this PC's to Files for you, 200 MB at most; `fetch_file` saves one from Files at the full path given, a file there already copied into `kept/` first. The worker closes its temporary download and checks the byte count against the advertised length before replacing the destination. Both through the worker, by its routes for that job alone (`/api/worker/files`).
- **Its answer**: `{said, steps, files, shortened}`: what it did, in Felix's voice, written by this PC's Claude, so no API call is made; up to 200 steps, each with its tool and the recorded command or path, with how it was let (ran, allowed, denied, not let); and the ids of the files it sent. The limits are 40 characters for a tool and 4,000 for its detail, or 500 for fallback JSON. The worker flags any step or detail shortened to fit the limits so the message can warn you. A job that fails, runs out of time or is cut off sends what it has, and isn't run again.

## Tests

For the PC job's process and pipes, run `python -X tracemalloc=6 -W always::ResourceWarning -m unittest discover -s worker/tests -p test_pc.py -k RunTest` from the repository root. Check for warnings as well as failures. The worker collects the process output on success and after a stop, discards standard error and closes the pipes on every exit.

```
python -m unittest discover -s worker/tests
```

Against a stand-in server and a stand-in Claude Code (`tests/fake_claude.py`): nothing is asked of Claude. `tests/test_pc.py` holds a job on your PC's: the hook's checks and its copies, the asks and the files through the worker, `pc_tools.py`'s tools, and a job run with its settings and its steps. CI runs them.
