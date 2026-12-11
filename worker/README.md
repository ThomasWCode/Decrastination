# The PC's worker

`worker.py` runs the server's heavy work on the PC while the PC is on (D-177; [docs/spec/server.md](../docs/spec/server.md) §The queue). Each minute it tells the server it's there and takes the oldest job waiting; it runs the job with Claude Code, headless, under the subscription this PC is signed in to, and sends the answer back. With the PC off, the server runs the same jobs itself. Two jobs are the PC's alone, as only its browser is signed in to school mail: reading it, and writing a reply into it as a draft ([docs/spec/needs.md](../docs/spec/needs.md)). Nothing is ever sent.

It holds no prompt and no rule: a job carries the words it's run from.

## What it needs

- Windows, Python 3.10 or later. It uses the standard library alone, but for the tray icon:

  ```
  pip install pystray pillow
  ```

  Without those two it runs with no icon, and says what it's doing on the console.
- Claude Code, signed in: run `claude`, then `/login`. No API key is needed, and none is used: the worker leaves `ANTHROPIC_API_KEY` out of what it starts, so a job never bills the API.
- For school mail: the Claude in Chrome extension, and Outlook signed in in Chrome.

## Pairing

1. On the website, open the Phone page and press *Show a PC code* under *Pair the PC*. The code works once, for five minutes.
2. On the PC:

   ```
   python worker/worker.py pair --server https://your.server --chrome-device <id>
   ```

   and type the code. `--chrome-device` is the Claude in Chrome id of this PC's browser, which school mail's jobs pick it by; leave it out and a job has to find the one browser connected for itself.

A worker's token opens the queue's two routes and nothing else. Revoke it on the Phone page.

## Running

```
pythonw worker/worker.py run          the loop, with the tray icon and no console
python worker/worker.py status        what it's paired with, and whether the server answers
python worker/worker.py once          one poll, and its job if there is one
python worker/worker.py selftest      one small job run here and sent nowhere: is Claude Code usable?
python worker/worker.py autostart     start it at sign-in (this account's Run key, no administrator needed)
python worker/worker.py no-autostart  take that away
```

One worker runs at a time for a Windows account.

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
- `worker.log`: each job's kind, how long it took and how it went. Never a word of a prompt or an answer, and no token.

A job runs in an empty folder of its own, deleted as it ends, with none of this account's Claude Code settings (`--setting-sources ""`), so its `CLAUDE.md` and output style don't colour an answer. A job with no browser is given no tools; one with the browser, the browser's alone.

## Tests

```
python -m unittest discover -s worker/tests
```

Against a stand-in server and a stand-in Claude Code (`tests/fake_claude.py`): nothing is asked of Claude. CI runs them.
