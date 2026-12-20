"""The PC's worker for Decrastination (docs/spec/server.md, The queue; D-177).

While the PC is on it says so to the server each minute, takes the queue's jobs one at a time and runs each with Claude Code,
headless, under the subscription this PC is signed in to; its answer goes back to the server, which takes it in exactly as it
would its own. A job that drives the browser (the school's mail) is the PC's alone, as is a job you asked Felix to do on your PC
(D-190, `pc.py`): run as you, under Claude Code's auto mode, a delete or a read of your keys asked of you on the phone first. An
icon in the taskbar's tray says when a job is running, so the lid isn't closed on it.

    python worker/worker.py pair --server https://your.server    type the code the website's Phone page shows for the PC
        --chrome-device <id>                                    choose this PC's browser for reading, searching and drafting school mail
        --clear-chrome-device                                   remove the choice. Omit both options to keep the current choice.
    python worker/worker.py chrome-profile <name> | --clear      the Chrome profile the worker starts Chrome in, by its name in Chrome or its folder's
    python worker/worker.py run                                  the loop, with the tray icon (pythonw for no console)
    python worker/worker.py once                                 one job at most, polling for a stop until it ends
    python worker/worker.py status                               what's paired, and whether the server answers
    python worker/worker.py selftest                             run the configured Claude Code runner live, without sending the result to the server
    python worker/worker.py autostart | no-autostart             started at sign-in (this account's Run key), or not
    python worker/worker.py hook                                 what Claude Code calls before each step of a job on your PC

Needs Python 3.10+, Claude Code signed in (`claude`, then /login) and, for the tray icon, `pip install pystray pillow`; without
those two it runs with no icon. The school's mail also needs the Claude in Chrome extension and Outlook signed in in Chrome.

The log has each job's kind, how long it took and how it went, never a word of a prompt or an answer, and no token. The token
and a PC result still to send are kept encrypted for this Windows account (DPAPI).
"""

from __future__ import annotations

import argparse
import ctypes
import hashlib
import http.client
import json
import logging
import logging.handlers
import os
import shutil
import subprocess
import sys
import tempfile
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from contextlib import contextmanager
from pathlib import Path

import pc

POLL_SECONDS = 60
"""How often the worker says it's there. The server takes it for gone after three minutes of nothing."""

BUSY_POLL_SECONDS = 10
"""How often it asks while a job runs: a job cut off as Claude's switched off is stopped within this (D-189, Q219)."""

RETRY_SECONDS = 20
"""How soon it asks again after the server couldn't be reached."""

RUN_KEY = r"Software\Microsoft\Windows\CurrentVersion\Run"
RUN_NAME = "DecrastinationWorker"
"""Where Windows keeps what an account starts at its sign-in, and the worker's name there."""

NO_KEYS = ("ANTHROPIC_API_KEY", "ANTHROPIC_AUTH_TOKEN")
"""Left out of Claude Code's environment: with one set it would bill the API's key, not use the subscription."""


def home() -> Path:
    """Where the worker keeps its own: this account's local app data, or a folder a test names."""
    named = os.environ.get("DECRASTINATION_WORKER_HOME")
    if named:
        return Path(named)
    base = os.environ.get("LOCALAPPDATA") or str(Path.home() / ".local" / "share")
    return Path(base) / "Decrastination" / "worker"


# --- The token, kept for this account alone -----------------------------------------------------------------------------


class _Blob(ctypes.Structure):
    _fields_ = [("cbData", ctypes.c_uint32), ("pbData", ctypes.POINTER(ctypes.c_char))]


def _dpapi(data: bytes, protect: bool) -> bytes:
    """[data] encrypted, or decrypted, by Windows for the account signed in (DPAPI): no key of the worker's own to keep."""
    crypt32 = ctypes.windll.crypt32  # type: ignore[attr-defined]
    kernel32 = ctypes.windll.kernel32  # type: ignore[attr-defined]
    buffer = ctypes.create_string_buffer(data, len(data))
    given = _Blob(len(data), ctypes.cast(buffer, ctypes.POINTER(ctypes.c_char)))
    made = _Blob()
    call = crypt32.CryptProtectData if protect else crypt32.CryptUnprotectData
    if not call(ctypes.byref(given), None, None, None, None, 0, ctypes.byref(made)):
        raise OSError("Windows couldn't " + ("encrypt" if protect else "decrypt") + " the worker's token")
    try:
        return ctypes.string_at(made.pbData, made.cbData)
    finally:
        kernel32.LocalFree(made.pbData)


def save_token(token: str) -> None:
    path = home() / "token.bin"
    path.parent.mkdir(parents=True, exist_ok=True)
    if os.name == "nt":
        path.write_bytes(_dpapi(token.encode(), protect=True))
    else:
        # No DPAPI off Windows (a test's run): the file is this user's alone.
        path.write_bytes(token.encode())
        path.chmod(0o600)


def load_token() -> str | None:
    path = home() / "token.bin"
    if not path.is_file():
        return None
    data = path.read_bytes()
    return (_dpapi(data, protect=False) if os.name == "nt" else data).decode()


def load_config() -> dict:
    path = home() / "config.json"
    return json.loads(path.read_text(encoding="utf-8")) if path.is_file() else {}


def save_config(config: dict) -> None:
    path = home() / "config.json"
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(config, indent=2), encoding="utf-8")


def logger() -> logging.Logger:
    log = logging.getLogger("decrastination-worker")
    if not log.handlers:
        home().mkdir(parents=True, exist_ok=True)
        handler = logging.handlers.RotatingFileHandler(home() / "worker.log", maxBytes=500_000, backupCount=2, encoding="utf-8")
        handler.setFormatter(logging.Formatter("%(asctime)s %(message)s", "%Y-%m-%d %H:%M:%S"))
        log.addHandler(handler)
        log.setLevel(logging.INFO)
    return log


# --- The server -----------------------------------------------------------------------------------------------------------


class Unreachable(Exception):
    """The server gave no answer, or one that wasn't its own."""


class DeferredAnswer(Unreachable):
    """The box can accept this result once it wakes."""


class Unpaired(Exception):
    """The server no longer knows this worker's token: revoked on the Phone page, so pair again."""


class PendingElsewhere(Exception):
    """A reply belongs to the previous pairing."""


class PendingUnreadable(Exception):
    """A local reply needs checking before this worker can take another job."""


class Server:
    def __init__(self, url: str, token: str | None):
        self.url = url.rstrip("/")
        self.token = token
        # The job the server last said to stop (D-189), if any.
        self.stopping: str | None = None
        self.stop_claim: str | None = None

    def _post(self, path: str, body: dict, timeout: float = 30) -> tuple[int, bytes]:
        request = urllib.request.Request(self.url + path, data=json.dumps(body).encode(), method="POST")
        request.add_header("Content-Type", "application/json")
        if self.token:
            request.add_header("Authorization", "Bearer " + self.token)
        try:
            with urllib.request.urlopen(request, timeout=timeout) as answer:
                return answer.status, answer.read()
        except urllib.error.HTTPError as refused:
            with refused:
                return refused.code, refused.read()
        except (urllib.error.URLError, OSError, TimeoutError, http.client.HTTPException) as failed:
            raise Unreachable(type(failed).__name__) from None

    def claim(self, code: str, name: str) -> dict:
        status, body = self._post("/api/devices/claim", {"code": code, "name": name})
        if status != 200:
            raise Unreachable(f"the server refused the code ({status}): is it the PC's code, and under five minutes old?")
        return json.loads(body)

    def poll(self, busy: bool, current: str | None = None) -> dict | None:
        """Says the worker's there; the job to run, if it's free and one waits. The job it's to stop, cut off as Claude was
        switched off (D-189), is kept in `stopping`."""
        status, body = self._post("/api/worker/poll", {"busy": busy, **({"current": current} if current else {})})
        if status in (401, 403):
            raise Unpaired()
        if status != 200:
            raise Unreachable(f"HTTP {status}")
        try:
            answer = json.loads(body)
            self.stopping = answer.get("stop")
            self.stop_claim = answer.get("stopClaim")
            return answer.get("job")
        except (ValueError, AttributeError):
            raise Unreachable("not the server's answer") from None

    def ask(self, job_id: str, tool: str, what: str, keys: bool, json_detail: bool) -> str | None:
        """A step of a job on your PC put to you (D-190): the ask's id, which its answer's looked for by; None where the job's no longer this worker's."""
        status, body = self._post("/api/worker/asks", {"job": job_id, "tool": tool, "what": what, "keys": keys, "jsonDetail": json_detail})
        if status == 404:
            return None
        if status != 200:
            raise Unreachable(f"HTTP {status}")
        return json.loads(body)["id"]

    def asked(self, ask_id: str) -> str:
        """How ask [ask_id] stands: waiting, allowed, denied or unanswered."""
        status, body = self._post(f"/api/worker/asks/{ask_id}", {})
        if status != 200:
            raise Unreachable(f"HTTP {status}")
        return str(json.loads(body).get("state", "unanswered"))

    def upload(self, job_id: str, path: Path) -> dict:
        """[path] sent to Files from job [job_id] (D-191): the file as Files names it."""
        size = path.stat().st_size
        url = f"{self.url}/api/worker/files?job={urllib.parse.quote(job_id)}&name={urllib.parse.quote(path.name)}"
        with path.open("rb") as data:
            request = urllib.request.Request(url, data=data, method="POST")
            request.add_header("Content-Type", "application/octet-stream")
            request.add_header("Content-Length", str(size))
            request.add_header("Authorization", "Bearer " + str(self.token))
            try:
                with urllib.request.urlopen(request, timeout=600) as answer:
                    return json.loads(answer.read())
            except urllib.error.HTTPError as refused:
                with refused:
                    raise Unreachable(f"HTTP {refused.code}") from None
            except (urllib.error.URLError, OSError) as failed:
                raise Unreachable(type(failed).__name__) from None

    def fetch(self, job_id: str, file_id: str, path: Path) -> int:
        """File [file_id] in Files saved at [path] for job [job_id] (D-191), through a part file of its own beside it (never a file that's
        there already), so a fetch cut short leaves nothing half there: its size."""
        request = urllib.request.Request(f"{self.url}/api/worker/files/{file_id}?job={urllib.parse.quote(job_id)}")
        request.add_header("Authorization", "Bearer " + str(self.token))
        handle, name = tempfile.mkstemp(prefix=path.name + ".", suffix=".part", dir=path.parent)
        part = Path(name)
        try:
            with urllib.request.urlopen(request, timeout=600) as answer, os.fdopen(handle, "wb") as out:
                handle = -1
                lengths = answer.headers.get_all("Content-Length", [])
                if answer.status != 200 or len(lengths) != 1 or "Transfer-Encoding" in answer.headers:
                    raise Unreachable("the download has no reliable size")
                given = lengths[0].strip()
                if not given.isascii() or not given.isdigit() or len(given) > 10 or int(given) > pc.MAX_UPLOAD:
                    raise Unreachable("the download size isn't valid")
                shutil.copyfileobj(answer, out)
            size = part.stat().st_size
            if size != int(given):
                raise Unreachable("the download ended before the file was complete")
            os.replace(part, path)
            return size
        except urllib.error.HTTPError as refused:
            with refused:
                raise Unreachable("it isn't in Files any more" if refused.code == 404 else f"HTTP {refused.code}") from None
        except (urllib.error.URLError, OSError, http.client.HTTPException) as failed:
            raise Unreachable(type(failed).__name__) from None
        finally:
            if handle != -1:
                os.close(handle)
            part.unlink(missing_ok=True)

    def answer(self, job_id: str, body: dict) -> bool:
        """An answer sent only after the process ended. A cut is acknowledged here too."""
        status, _ = self._post(f"/api/worker/jobs/{job_id}", body, timeout=60)
        if status in (401, 403):
            raise Unpaired()
        if status == 503:
            raise DeferredAnswer()
        if status not in (204, 404):
            raise Unreachable(f"HTTP {status}")
        return status == 204

    def pairing(self) -> str:
        """A saved reply can only go back to the same box, under the same pairing."""
        return hashlib.sha256(json.dumps([self.url, self.token]).encode()).hexdigest()

    def remember(self, job_id: str, body: dict) -> None:
        """Keep the reply before sending. A crash after the send retries the same id and never the job."""
        data = json.dumps({"pairing": self.pairing(), "id": job_id, "body": body}).encode()
        if os.name == "nt":
            data = _dpapi(data, protect=True)
        part = home() / "pending.bin.part"
        with part.open("wb") as out:
            if os.name != "nt":
                part.chmod(0o600)
            out.write(data)
            out.flush()
            os.fsync(out.fileno())
        os.replace(part, home() / "pending.bin")

    def retry(self) -> None:
        path = home() / "pending.bin"
        # A stop after the flush and before the rename leaves the part. Never discard a damaged answer or claim more work over it.
        part = home() / "pending.bin.part"
        try:
            try:
                data = path.read_bytes()
            except FileNotFoundError:
                try:
                    os.replace(part, path)
                except FileNotFoundError:
                    return
                data = path.read_bytes()
            saved = json.loads(_dpapi(data, protect=False) if os.name == "nt" else data)
            if not isinstance(saved, dict) or not isinstance(saved.get("body"), dict):
                raise PendingUnreadable()
            if not all(isinstance(saved.get(field), str) and saved[field] for field in ("pairing", "id")):
                raise PendingUnreadable()
        except (OSError, ValueError) as error:
            raise PendingUnreadable() from error
        if saved["pairing"] != self.pairing():
            raise PendingElsewhere()
        self.answer(saved["id"], saved["body"])
        try:
            path.unlink()
        except OSError as error:
            raise PendingUnreadable() from error


# --- A job, run with Claude Code ------------------------------------------------------------------------------------------


def claude_command(config: dict) -> list[str]:
    """How Claude Code is started: a test's stand-in, what the config names, or `claude` where it's installed."""
    named = os.environ.get("DECRASTINATION_CLAUDE")
    if named:
        return json.loads(named)
    if config.get("claude"):
        return list(config["claude"])
    found = shutil.which("claude") or str(Path.home() / ".local" / "bin" / ("claude.exe" if os.name == "nt" else "claude"))
    return [found]


CUT_OFF = "it was cut off"


class StopUnconfirmed(Exception):
    """The runner ended but its child processes may still be active."""


def stopped(process: subprocess.Popen) -> str:
    """Stop the tree and collect what the process wrote before it stopped, including any steps it reported."""
    confirmed = True
    if os.name == "nt" and process.poll() is None:
        try:
            killed = subprocess.run(["taskkill", "/T", "/F", "/PID", str(process.pid)], capture_output=True, timeout=10, creationflags=subprocess.CREATE_NO_WINDOW)  # type: ignore[attr-defined]
            confirmed = killed.returncode == 0
        except (OSError, subprocess.TimeoutExpired):
            confirmed = False
    if process.poll() is None:
        process.kill()
    try:
        stdout, _ = process.communicate(timeout=10)
        if not confirmed:
            raise StopUnconfirmed()
        return stdout or ""
    except subprocess.TimeoutExpired:
        process.wait()
        raise StopUnconfirmed() from None


NO_BROWSER = "no browser is chosen for the PC's worker"
BROWSER_SHUT = "the PC's Chrome isn't open"
# What finds or changes to another browser: a browser job is given neither (D-199), whatever its words come to.
OTHER_BROWSERS = "mcp__claude-in-chrome__list_connected_browsers,mcp__claude-in-chrome__switch_browser"


def browser_open() -> bool:
    """Whether Chrome is running on this PC: with it shut, a browser job could only reach somebody else's browser (D-199).

    Told on Windows alone, where the worker runs; elsewhere it's taken as open, and the job's own words still stop it.
    Where it can't be told there, it's taken as shut: the job waits for its next time rather than run in a browser unknown.
    """
    if os.name != "nt":
        return True
    try:
        listed = subprocess.run(
            ["tasklist", "/FI", "IMAGENAME eq chrome.exe", "/FO", "CSV", "/NH"], capture_output=True, text=True, timeout=20,
            creationflags=subprocess.CREATE_NO_WINDOW,  # type: ignore[attr-defined]
        )
    except (OSError, subprocess.SubprocessError):
        return False
    return "chrome.exe" in listed.stdout.lower()


CHROME_SETTLE_S = 10
"""How long a Chrome the worker has just started is given to come up, its extension with it, before the job goes on."""


PROFILE_NAMES = ("name", "gaia_given_name", "gaia_name")
"""Where Chrome keeps the names it may show for a profile: its own, then its account's given and whole names."""


def chrome_profiles() -> dict[str, list[str]]:
    """Chrome's profiles on this PC, each folder's name with the names Chrome may show for it: none where they can't be read."""
    try:
        state = json.loads((Path(os.environ["LOCALAPPDATA"]) / "Google" / "Chrome" / "User Data" / "Local State").read_text(encoding="utf-8"))
        return {
            folder: list(dict.fromkeys(str(profile[key]) for key in PROFILE_NAMES if profile.get(key)))
            for folder, profile in state["profile"]["info_cache"].items()
        }
    except (KeyError, OSError, ValueError, AttributeError, TypeError):
        return {}


def profile_folder(given: str, profiles: dict[str, list[str]]) -> str | None:
    """The folder of the one profile [given] names, by its folder's name or a name Chrome shows for it, in any case: none where it names no one profile."""
    wanted = given.casefold()
    for folder in profiles:
        if folder.casefold() == wanted:
            return folder
    named = [folder for folder, names in profiles.items() if any(name.casefold() == wanted for name in names)]
    return named[0] if len(named) == 1 else None


def open_browser(profile: str = "") -> bool:
    """Chrome started on this PC, minimised, where it's shut: whether it's running [CHROME_SETTLE_S] on.

    Started in [profile], the folder's name of the one chosen for the worker, where there is one: a Chrome with several
    profiles otherwise stops at its picker, with no profile open and no extension to answer. The job still picks the
    browser by the id the config holds, and stops where that one isn't connected, so starting this PC's own Chrome
    reaches nobody else's (D-199). Where it can't be started it's shut still, and the job waits.
    """
    # A profile since removed from Chrome isn't named: Chrome would make a new, empty one in its folder. A list that
    # can't be read says nothing either way, and the choice stands.
    if profile and (listed := chrome_profiles()) and profile not in listed:
        logger().warning("Chrome has no profile %s any more: started with none named", profile)
        profile = ""
    named = {"arguments": f'--profile-directory="{profile}"'} if profile else {}
    try:
        os.startfile("chrome.exe", show_cmd=7, **named)  # type: ignore[attr-defined]  # minimised, and what's in front left there
    except (OSError, AttributeError):
        return False
    time.sleep(CHROME_SETTLE_S)
    return browser_open()


def run_job(job: dict, config: dict, cut: threading.Event | None = None, server: "Server | None" = None) -> tuple[bool, str, str]:
    """[job] run headless: whether it worked, its answer (the JSON its schema asks for) and, where it didn't, why in a few words.

    The words are the job's own, so the same job gives the same kind of answer here as on the server. A job with no browser
    gets no tools at all; one with the browser gets the browser's alone; a job on your PC, Bash and the file tools under auto mode
    (D-190), through [server] for what it asks of you and the files it sends and fetches. [cut], set, stops it there (D-189).
    """
    if job.get("kind") == PC_JOB:
        if server is None:
            return False, "", "the worker has no server to ask"
        env = {name: value for name, value in os.environ.items() if name not in NO_KEYS}
        flags = subprocess.CREATE_NO_WINDOW if os.name == "nt" else 0  # type: ignore[attr-defined]
        return pc.run_pc_job(job, config, cut, server, home(), claude_command(config), env, flags, stopped)
    # A browser job runs in this PC's own browser or not at all (D-199): never in whichever one happens to be connected.
    # With Chrome shut the worker starts it, in the profile chosen for it, and the job goes on only once it's running.
    if job.get("chrome"):
        if not config.get("chrome_device"):
            return False, "", NO_BROWSER
        if not browser_open() and not open_browser(config.get("chrome_profile", "")):
            return False, "", BROWSER_SHUT
    # A process just stopped can hold its folder a moment on Windows: one left behind is the temp folder's to clear.
    with tempfile.TemporaryDirectory(prefix="decrastination-job-", ignore_cleanup_errors=True) as folder:
        system = job["system"] + ("\n\n" + job["second"] if job.get("second") else "")
        system_file = Path(folder) / "system.txt"
        system_file.write_text(system, encoding="utf-8")
        prompt = job["prompt"]
        command = claude_command(config) + [
            "-p",
            "--output-format", "json",
            "--json-schema", json.dumps(job["schema"]),
            "--system-prompt-file", str(system_file),
            "--max-turns", str(pc.turn_limit(job)),
            "--permission-mode", "dontAsk",
            "--no-session-persistence",
            # None of this account's own settings: its CLAUDE.md, output style and hooks are for its own sessions, and
            # would colour a job's answer (a draft's voice above all).
            "--setting-sources", "",
            "--model", config.get("model", "opus"),
        ]
        if job.get("chrome"):
            command += ["--chrome", "--allowedTools", "mcp__claude-in-chrome__*", "--disallowedTools", OTHER_BROWSERS]
            prompt += "\n\nThe browser's deviceId: " + config["chrome_device"]
        else:
            command += ["--tools", "", "--strict-mcp-config"]
        env = {name: value for name, value in os.environ.items() if name not in NO_KEYS}
        flags = subprocess.CREATE_NO_WINDOW if os.name == "nt" else 0  # type: ignore[attr-defined]
        try:
            # In the job's own empty folder: no project's instructions or settings are found from there.
            process = subprocess.Popen(
                command, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, encoding="utf-8", errors="replace",
                cwd=folder, env=env, creationflags=flags,
            )
        except OSError:
            return False, "", "Claude Code couldn't be started"
        with process:
            try:
                deadline = time.monotonic() + int(job.get("minutes", 5)) * 60
                given = prompt
                while True:
                    try:
                        stdout, _ = process.communicate(input=given, timeout=1)
                        break
                    except subprocess.TimeoutExpired:
                        given = None
                        if cut is not None and cut.is_set():
                            return False, "", CUT_OFF
                        if time.monotonic() > deadline:
                            return False, "", "it ran out of time"
            finally:
                if process.poll() is None:
                    stopped(process)
    return read_result(process.returncode, stdout)


def read_result(code: int, stdout: str) -> tuple[bool, str, str]:
    """Claude Code's printed result as a job's answer: the structured output, or the result's text where it's the JSON itself."""
    try:
        result = json.loads(stdout.strip().splitlines()[-1]) if stdout.strip() else None
    except ValueError:
        result = None
    if not isinstance(result, dict):
        return False, "", f"Claude Code gave no result (exit {code})"
    if result.get("is_error") or result.get("subtype") not in (None, "success"):
        # Its own word for what went wrong ("error_max_turns"), never the text of what it was doing.
        return False, "", "Claude Code: " + str(result.get("subtype") or "an error")[:60]
    structured = result.get("structured_output")
    if isinstance(structured, dict):
        return True, json.dumps(structured), ""
    text = result.get("result")
    if isinstance(text, str) and text.strip().startswith("{"):
        return True, text.strip(), ""
    return False, "", "Claude Code's answer wasn't in the job's shape"


# --- The loop -------------------------------------------------------------------------------------------------------------

IDLE, WORKING, OFFLINE, UNPAIRED, PAUSED = "idle", "working", "offline", "unpaired", "paused"

PC_JOB = "pc-task"
"""A job you asked Felix to do on your PC (D-190)."""

KINDS = {"mail-triage": "reading what's waiting on you", "mail-draft": "writing a reply's draft", "school-mail": "reading school mail", "school-draft": "writing a draft in school mail",
         "school-search": "searching school mail", "chat-triage": "reading chats for what needs you", PC_JOB: "doing a job you asked for"}


class Worker:
    """The loop: a poll a minute, a job at a time on a thread of its own, and what it's doing said to whatever shows it."""

    def __init__(self, server: Server, config: dict, show=lambda state, text: None, run=None, sleep=None):
        self.server = server
        self.config = config
        self.show = show
        self.run = run or (lambda job, config, cut: run_job(job, config, cut, server))
        self.stop = threading.Event()
        self.paused = False
        self.job: threading.Thread | None = None
        # The job under way's id, and what cuts it off (D-189).
        self.current: str | None = None
        self.cut = threading.Event()
        self.sleep = sleep or (lambda seconds: self.stop.wait(seconds))
        # Set as a job ends, so the next is asked for at once.
        self.wake = threading.Event()
        self.log = logger()

    def busy(self) -> bool:
        return self.job is not None and self.job.is_alive()

    def step(self, busy_only: bool = False) -> float:
        """One poll, and a job begun if one's given: how long to wait before the next."""
        if self.paused and not self.busy():
            # Paused, it isn't there: saying so would have the server wait for it.
            self.show(PAUSED, "Decrastination: paused")
            return POLL_SECONDS
        try:
            busy = self.busy()
            if not busy and not busy_only:
                self.server.retry()
            job = self.server.poll(busy=busy or busy_only, current=self.current if busy else None)
            # An answer can be lost. Honour only the stop that names this job.
            if self.busy() and self.server.stopping is not None and self.server.stopping == self.current:
                self.cut.set()
        except PendingUnreadable:
            self.log.error("Check pending.bin and pending.bin.part before taking more work. See worker/README.md.")
            self.show(OFFLINE, "Decrastination: check the saved PC answer in pending.bin. See worker/README.md.")
            return RETRY_SECONDS
        except PendingElsewhere:
            self.show(OFFLINE, "Decrastination: restore the pairing for the pending answer")
            return RETRY_SECONDS
        except (Unreachable, OSError, ValueError, KeyError):
            if not self.busy():
                self.show(OFFLINE, "Decrastination: can't reach the server")
            return RETRY_SECONDS
        except Unpaired:
            self.show(UNPAIRED, "Decrastination: this PC isn't paired any more")
            self.stop.set()
            return 0
        if job and not busy_only and not self.busy():
            self.current, self.cut = job.get("id"), threading.Event()
            self.job = threading.Thread(target=self.work, args=(job,), daemon=True)
            self.job.start()
            return BUSY_POLL_SECONDS
        if not self.busy():
            self.show(IDLE, "Decrastination: nothing running")
            return POLL_SECONDS
        return BUSY_POLL_SECONDS

    def work(self, job: dict) -> None:
        kind = str(job.get("kind"))
        self.show(WORKING, f"Decrastination is {KINDS.get(kind, 'working')}: keep the lid open")
        started = time.monotonic()
        with awake():
            try:
                ok, answer, why = self.run(job, self.config, self.cut)
            except StopUnconfirmed:
                self.log.error("The process tree could not be confirmed stopped. Check it before confirming the stop.")
                self.show(OFFLINE, "Decrastination: check the PC job and its child processes")
                self.stop.set()
                return
            except Exception as failed:  # A job must never take the loop down with it.
                ok, answer, why = False, "", "the worker failed: " + type(failed).__name__
        seconds = int(time.monotonic() - started)
        taken = None
        body = {"ok": ok, "answer": answer, "seconds": seconds, "why": why, "ended": True}
        if job.get("claim"):
            body["claim"] = job["claim"]
        keep = kind == PC_JOB or why == CUT_OFF
        if keep:
            # The box accepts at most 2 MiB, including JSON escaping. Bound the reply before saving it for retries.
            if kind == PC_JOB and len(json.dumps(body)) > 2 * 1024 * 1024:
                result = json.loads(answer)
                result["shortened"] = True
                result["said"] = result.get("said", "")[:2000]
                result["files"] = result.get("files", [])[:pc.MAX_STEPS]
                body["answer"] = json.dumps(result)
                while result.get("steps") and len(json.dumps(body)) > 2 * 1024 * 1024:
                    result["steps"] = result["steps"][:len(result["steps"]) // 2]
                    body["answer"] = json.dumps(result)
            try:
                self.server.remember(job["id"], body)
            except OSError:
                self.log.error("Couldn't keep the pending answer. Trying to send it now.")
        for _ in range(3):
            try:
                taken = self.server.answer(job["id"], body)
                if keep:
                    (home() / "pending.bin").unlink(missing_ok=True)
                break
            except DeferredAnswer:
                # Ordinary work let finish can outlast the box's wake period too. Retry its reply before polling again.
                if not keep and len(json.dumps(body)) <= 2 * 1024 * 1024:
                    try:
                        self.server.remember(job["id"], body)
                    except OSError:
                        self.log.error("Couldn't keep a deferred answer.")
                break
            except (Unreachable, OSError):
                self.sleep(RETRY_SECONDS)
            except Unpaired:
                break
        self.log.info("%s %ss %s%s", kind, seconds, "ok" if ok else "failed: " + why, "" if taken else " (answer not taken)")
        self.show(IDLE, "Decrastination: nothing running")
        # Straight on to the next, if one waits, rather than a minute from now.
        self.wake.set()

    def once(self) -> None:
        self.step()
        while self.busy():
            self.job.join(timeout=BUSY_POLL_SECONDS)
            if self.busy():
                self.step(busy_only=True)

    def loop(self) -> None:
        while not self.stop.is_set():
            wait = self.step()
            self.wake.clear()
            # Woken early by a job's end, or by a stop.
            deadline = time.monotonic() + wait
            while not self.stop.is_set() and not self.wake.is_set() and time.monotonic() < deadline:
                self.sleep(min(1.0, deadline - time.monotonic()))


class awake:
    """While a job runs the PC isn't let go to sleep by itself (the lid's still yours to keep open)."""

    CONTINUOUS, SYSTEM_REQUIRED = 0x80000000, 0x00000001

    def __enter__(self):
        if os.name == "nt":
            ctypes.windll.kernel32.SetThreadExecutionState(self.CONTINUOUS | self.SYSTEM_REQUIRED)  # type: ignore[attr-defined]

    def __exit__(self, *_):
        if os.name == "nt":
            ctypes.windll.kernel32.SetThreadExecutionState(self.CONTINUOUS)  # type: ignore[attr-defined]


# --- The tray icon --------------------------------------------------------------------------------------------------------

COLOURS = {IDLE: (124, 110, 168), WORKING: (240, 160, 32), OFFLINE: (140, 140, 146), UNPAIRED: (190, 60, 50), PAUSED: (140, 140, 146)}


def picture(state: str):
    """The icon for [state]: a disc in its colour, with a white dot while a job is running."""
    from PIL import Image, ImageDraw

    image = Image.new("RGBA", (64, 64), (0, 0, 0, 0))
    draw = ImageDraw.Draw(image)
    draw.ellipse((4, 4, 60, 60), fill=COLOURS.get(state, COLOURS[IDLE]) + (255,))
    if state == WORKING:
        draw.ellipse((22, 22, 42, 42), fill=(255, 255, 255, 255))
    return image


def run_with_tray(worker: Worker) -> None:
    """The loop behind a tray icon; with no pystray or Pillow, the loop alone, saying what it's doing on the console."""
    try:
        import pystray
    except ImportError:
        print("No tray icon: pip install pystray pillow. Running without one; Ctrl+C stops it.")
        worker.show = lambda state, text: print(time.strftime("%H:%M:%S"), text, flush=True)
        try:
            worker.loop()
        except KeyboardInterrupt:
            pass
        return

    def quit_(icon, _item):
        worker.stop.set()
        icon.stop()

    def pause(_icon, _item):
        worker.paused = not worker.paused
        worker.wake.set()

    def open_log(_icon, _item):
        if os.name == "nt":
            os.startfile(home() / "worker.log")  # type: ignore[attr-defined]

    menu = pystray.Menu(
        pystray.MenuItem(lambda _: icon.title, None, enabled=False),
        pystray.MenuItem("Pause (take no jobs)", pause, checked=lambda _: worker.paused),
        pystray.MenuItem("Open the log", open_log),
        pystray.MenuItem("Quit", quit_),
    )
    icon = pystray.Icon("decrastination-worker", picture(IDLE), "Decrastination: starting", menu)

    def show(state: str, text: str) -> None:
        icon.icon = picture(state)
        icon.title = text[:120]

    worker.show = show

    def started(icon) -> None:
        icon.visible = True
        worker.loop()
        icon.stop()

    icon.run(started)


# --- The commands ---------------------------------------------------------------------------------------------------------


def paired() -> tuple[Server, dict]:
    config = load_config()
    token = load_token()
    if not config.get("server") or not token:
        sys.exit("This PC isn't paired: python worker/worker.py pair --server https://your.server")
    return Server(config["server"], token), config


@contextmanager
def single_instance():
    """One worker at a time for this account: a second would take jobs the first is there for."""
    if os.name != "nt":
        yield
        return
    kernel = ctypes.WinDLL("kernel32", use_last_error=True)
    kernel.CreateMutexW.restype = ctypes.c_void_p
    handle = kernel.CreateMutexW(None, False, r"Local\DecrastinationWorker")
    if not handle:
        sys.exit("The worker couldn't get its lock.")
    try:
        if ctypes.get_last_error() == 183:
            sys.exit("The worker is already running (look in the taskbar's tray).")
        yield
    finally:
        kernel.CloseHandle(ctypes.c_void_p(handle))


def chosen_browser(config: dict) -> str:
    """The local choice, shown at pairing and on request. A saved choice says nothing about whether Chrome is open."""
    if config.get("chrome_device"):
        return f"Browser chosen for school mail: {config['chrome_device']}"
    return "No browser chosen. Reading, searching and drafting school mail need --chrome-device."


def chosen_profile(config: dict) -> str:
    """The profile the worker starts Chrome in, as the config holds it: shown on request and as it's chosen."""
    if config.get("chrome_profile"):
        return f"Chrome profile the worker starts Chrome in: {config['chrome_profile']}"
    return "No Chrome profile chosen. Where Chrome has several, the worker's start of it stops at Chrome's own picker: choose one with chrome-profile."


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="The PC's worker for Decrastination.")
    commands = parser.add_subparsers(dest="command", required=True)
    pair = commands.add_parser("pair", help="pair this PC with the server, by the code the website's Phone page shows for the PC")
    pair.add_argument("--server", help="the server's address, https://…")
    pair.add_argument("--code", help="the six-digit code (asked for if not given)")
    browser = pair.add_mutually_exclusive_group()
    browser.add_argument("--chrome-device", help="choose this PC's Claude in Chrome deviceId for school mail, omitted to keep any existing choice")
    browser.add_argument("--clear-chrome-device", action="store_true", help="remove the choice and disable school mail jobs")
    profile = commands.add_parser("chrome-profile", help="choose the Chrome profile the worker starts Chrome in, or show the choice")
    profile.add_argument("name", nargs="?", help="the profile's name as Chrome shows it, or its folder's (Default, Profile 1, …); omitted to show the choice")
    profile.add_argument("--clear", action="store_true", help="remove the choice")
    confirm = commands.add_parser("confirm-stopped", help="confirm a stopped job only after checking its process and effects")
    confirm.add_argument("--job", required=True, help="the exact job id from status")
    for name, text in (("run", "the loop, with the tray icon"), ("once", "one job at most, polling while it runs"), ("status", "what's paired, and whether the server answers"),
                       ("selftest", "live Claude Code check without sending the result to the server"), ("autostart", "start at sign-in"), ("no-autostart", "don't start at sign-in"),
                       ("hook", "what Claude Code calls before each step of a job on your PC")):
        commands.add_parser(name, help=text)
    args = parser.parse_args(argv)

    if args.command == "hook":
        return pc.hook_main(home())

    if args.command == "pair":
        if (home() / "pending.bin").exists() or (home() / "pending.bin.part").exists():
            sys.exit("Restart the worker to send its pending answer before changing the pairing.")
        config = load_config()
        if args.chrome_device is not None and not args.chrome_device.strip():
            pair.error("Give this PC's browser ID or use --clear-chrome-device.")
        server = args.server or config.get("server") or input("The server's address (https://…): ").strip()
        code = args.code or input("The code on the website's Phone page, under Pair the PC: ").strip()
        answer = Server(server, None).claim(code, "PC")
        save_token(answer["token"])
        config.update({"server": server.rstrip("/"), "device": answer["id"]})
        if args.clear_chrome_device:
            config.pop("chrome_device", None)
        elif args.chrome_device:
            config["chrome_device"] = args.chrome_device.strip()
        save_config(config)
        print(chosen_browser(config))
        print("Paired. Start it with: python worker/worker.py run")
        return 0

    if args.command == "chrome-profile":
        given = (args.name or "").strip()
        if (args.clear and given) or (args.name is not None and not given):
            profile.error("Give a profile's name or use --clear.")
        config = load_config()
        if args.clear:
            config.pop("chrome_profile", None)
        elif given:
            profiles = chrome_profiles()
            folder = profile_folder(given, profiles)
            if folder is None:
                listed = ", ".join(f"{' / '.join(names) or 'no name'} ({each})" for each, names in profiles.items()) or "none found"
                sys.exit(f"Chrome has no one profile of that name on this PC. Its profiles, each with its folder: {listed}.")
            config["chrome_profile"] = folder
        if args.clear or given:
            save_config(config)
        print(chosen_profile(config))
        if args.clear or given:
            print("A worker that's running takes it up when it's next started.")
        return 0

    if args.command == "status":
        server, config = paired()
        print(chosen_browser(config))
        print(chosen_profile(config))
        try:
            server.poll(busy=True)
            print(f"Paired with {config['server']}; the server answers.")
            if server.stopping:
                print(f"Check the actual process before confirming a stop for job {server.stopping}.")
        except Unpaired:
            print("The server no longer knows this PC: pair it again.")
            return 1
        except Unreachable as failed:
            print(f"Paired with {config['server']}, which can't be reached now ({failed}).")
            return 1
        return 0

    if args.command == "selftest":
        job = {
            "system": "You sort messages. Answer in the shape asked.", "second": "", "prompt": "Message: 'Can you confirm by Friday?' Is someone waiting on a reply?",
            "schema": {"type": "object", "properties": {"waiting": {"type": "boolean"}}, "required": ["waiting"], "additionalProperties": False}, "chrome": False, "maxTurns": 3, "minutes": 3,
        }
        started = time.monotonic()
        ok, answer, why = run_job(job, load_config())
        print(f"{'OK' if ok else 'FAILED'} in {int(time.monotonic() - started)} s: {answer if ok else why}")
        return 0 if ok else 1

    if args.command in ("autostart", "no-autostart"):
        if os.name != "nt":
            sys.exit("Windows only.")
        import winreg

        # This account's own Run key: started at its sign-in, with no administrator's rights asked (a sign-in task needs them).
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, RUN_KEY, 0, winreg.KEY_SET_VALUE) as key:
            if args.command == "autostart":
                python = Path(sys.executable).with_name("pythonw.exe")
                winreg.SetValueEx(key, RUN_NAME, 0, winreg.REG_SZ, f'"{python if python.is_file() else sys.executable}" "{Path(__file__).resolve()}" run')
                print("The worker starts when you sign in to Windows.")
            else:
                try:
                    winreg.DeleteValue(key, RUN_NAME)
                except FileNotFoundError:
                    pass
                print("The worker no longer starts by itself.")
        return 0

    server, config = paired()
    with single_instance():
        if args.command == "confirm-stopped":
            server.retry()
            server.poll(busy=True, current=args.job)
            if server.stopping != args.job:
                sys.exit("No pending stop for that job.")
            if not server.answer(args.job, {"ok": False, "why": CUT_OFF, "ended": True, "claim": server.stop_claim}):
                sys.exit("That stop wasn't accepted. Check status.")
            return 0
        worker = Worker(server, config)
        try:
            if args.command == "once":
                worker.show = lambda state, text: print(text, flush=True)
                worker.once()
            else:
                run_with_tray(worker)
        finally:
            if worker.busy():
                worker.cut.set()
                worker.job.join()
    return 0


if __name__ == "__main__":
    sys.exit(main())
