"""A job on your PC (D-190): Claude Code run as you, under its auto mode, with a short list asked of you first.

Claude Code's auto mode decides what's safe for itself. Two things are asked of you on the phone however it judges them: a command that
deletes, and one that would read your keys (the environment, the registry). The worker's own folder is never let. A file a job overwrites
is copied first into the worker's folder, for a week. What the job did is kept, a step each, with how each was let.

The pieces: a hook Claude Code calls before each step (`worker.py hook`), which says ask or deny, or nothing and lets auto mode decide;
the approval tool Claude Code asks what the hook said to ask (`pc_tools.py`, a stdio MCP server, which relays to this process over
localhost), which asks you through the server; and the tools that send a file to Files and fetch one from it.
"""

from __future__ import annotations

import hashlib
import http.server
import json
import os
import re
import secrets
import shutil
import subprocess
import sys
import tempfile
import threading
import time
from pathlib import Path

ASK_WAIT_SECONDS = 5 * 60 + 30
"""How long an ask is waited on: the server says it's unanswered (denied) at five minutes; a little more for the way there and back."""

ASK_POLL_SECONDS = 2
"""How often an ask's answer is looked for."""

KEPT_DAYS = 7
"""How long a file the job overwrote is kept, copied, in the worker's folder."""

MAX_UPLOAD = 200 * 1024 * 1024
"""The largest file sent to Files: what the server keeps at most."""

MAX_STEPS = 200
"""The most steps kept of a job."""

MAX_TOOL = 40
MAX_WHAT = 4000
"""The card's limits, in UTF-16 code units as on the server."""

MAX_OTHER = 500
"""How much of the fallback JSON to keep when a step has no command, URL or path."""

TOOLS = "Bash,Read,Write,Edit,Glob,Grep,WebFetch"
"""Claude Code's own tools a job has: PowerShell's is left out, so every command goes by the same rules."""

WRITES = ("Write", "Edit", "MultiEdit", "NotebookEdit")

# A command that deletes: rm and its kin, PowerShell's and cmd's, a find that deletes, git's own.
_DELETES = re.compile(
    r"(?:^|[\s;&|(`'\"])(?:rm|rmdir|del|erase|rd|unlink|shred|remove-item|ri|clear-content|remove-itemproperty)(?=\s|$|[;&|)])"
    r"|\s-delete\b|\bgit\s+(?:rm|clean)\b|\bshutil\.rmtree\b|\bos\.(?:remove|unlink|rmdir)\b|\bformat(?:\.com)?\s+[a-z]:",
    re.IGNORECASE,
)

# A command that would read your keys: the whole environment listed, a variable named for a secret, the registry.
_KEYS = re.compile(
    r"(?:^|[\s;&|(`])(?:env|printenv|set|export\s+-p|declare\s+-x)(?=\s*$|\s*[|;&>])"
    r"|\$env:|\b(?:get-childitem|gci|ls|dir)\s+env:|getenvironmentvariable|\[environment\]::"
    r"|\breg(?:\.exe)?\s+(?:query|export|save)\b|\bhk(?:cu|lm|ey_)|\bget-itemproperty\b|/proc/\S*/environ"
    r"|\$\{?\w*(?:key|token|secret|password|passwd|credential)\w*\}?|%\w*(?:key|token|secret|password|credential)\w*%",
    re.IGNORECASE,
)


def deletes(command: str) -> bool:
    """Whether [command] deletes something, as far as its words say."""
    return bool(_DELETES.search(command))


def reads_keys(command: str) -> bool:
    """Whether [command] would read your keys: the environment's secrets or the registry."""
    return bool(_KEYS.search(command))


def _norm(text: str) -> str:
    """[text] as a path's words are compared: forward slashes, lower case, no quotes, and a "." or doubled slash between folders gone."""
    said = text.replace("\\", "/").replace('"', "").replace("'", "").lower()
    while True:
        tidier = re.sub(r"/(?:\./)+|//+", "/", said)
        if tidier == said:
            return said
        said = tidier


def touches(text: str, home: Path) -> bool:
    """Whether [text], a command, names the worker's own folder: its token and its log are never a job's. Words alone can't fence a
    command (a variable, a wildcard, a folder changed to first), so this stops the plain ones; auto mode judges the rest."""
    said = _norm(text)
    return _norm(str(home)) in said or "decrastination/worker" in said


def inside(path: str, home: Path) -> bool:
    """Whether [path], as a file tool gives it, is in the worker's own folder, however it's spelt: made whole, ".." and links resolved."""
    if not path:
        return False
    try:
        resolved = os.path.normcase(os.path.realpath(os.path.expanduser(path)))
        folder = os.path.normcase(os.path.realpath(str(home)))
        return os.path.commonpath([resolved, folder]) == folder
    except (OSError, ValueError):
        return touches(path, home)


def _paths(tool: str, given: dict) -> list[str]:
    """The paths a step names."""
    if tool in WRITES or tool == "Read":
        return [str(given.get("file_path") or given.get("notebook_path") or "")]
    if tool in ("Glob", "Grep"):
        return [str(given.get("path") or ""), str(given.get("pattern") or "")]
    if tool.endswith("__fetch_file") or tool.endswith("__upload_file"):
        return [str(given.get("path") or "")]
    return []


def kept_dir(home: Path) -> Path:
    return home / "kept"


def keep_copy(path: Path, home: Path) -> Path | None:
    """[path], about to be overwritten, copied first into the worker's folder: where it went, or None where there was nothing to copy."""
    if not path.is_file():
        return None
    stamp = time.strftime("%Y%m%d-%H%M%S")
    digest = hashlib.sha1(str(path).encode()).hexdigest()[:8]
    kept_dir(home).mkdir(parents=True, exist_ok=True)
    # A folder of its own each time, so a file overwritten twice in a second keeps both copies.
    target = Path(tempfile.mkdtemp(prefix=f"{stamp}-{digest}-", dir=kept_dir(home))) / path.name
    shutil.copy2(path, target)
    return target


def sweep_kept(home: Path, now: float | None = None) -> None:
    """The copies kept past a week let go."""
    folder = kept_dir(home)
    if not folder.is_dir():
        return
    limit = (now or time.time()) - KEPT_DAYS * 86400
    for each in folder.iterdir():
        try:
            if each.stat().st_mtime < limit:
                shutil.rmtree(each, ignore_errors=True) if each.is_dir() else each.unlink()
        except OSError:
            pass


def decide(event: dict, home: Path) -> dict | None:
    """What the hook answers for one step ([event], as Claude Code gives it): deny, ask, or None to leave it to auto mode.

    A file a write would overwrite is copied first, whatever's decided after.
    """
    tool = str(event.get("tool_name") or "")
    given = event.get("tool_input") or {}
    if not isinstance(given, dict):
        given = {}
    command = str(given.get("command") or "") if tool == "Bash" else ""
    if (command and touches(command, home)) or any(inside(p, home) or touches(p, home) for p in _paths(tool, given) if p):
        return _decision("deny", "The worker's own folder isn't a job's to touch.")
    if tool == "Bash":
        if reads_keys(command):
            return _decision("ask", "It would read their keys: asked of them first.")
        if deletes(command):
            return _decision("ask", "It deletes: asked of them first.")
        return None
    if tool in WRITES:
        path = given.get("file_path") or given.get("notebook_path")
        if path:
            try:
                keep_copy(Path(path), home)
            except OSError:
                return _decision("deny", "The file couldn't be copied before it's overwritten, so it isn't overwritten.")
    return None


def _decision(how: str, why: str) -> dict:
    return {"hookSpecificOutput": {"hookEventName": "PreToolUse", "permissionDecision": how, "permissionDecisionReason": why}}


def hook_main(home: Path) -> int:
    """`worker.py hook`: one step's decision, from what Claude Code sends on stdin, on stdout. Never fails the step by failing itself."""
    try:
        event = json.load(sys.stdin)
        answer = decide(event, home) if isinstance(event, dict) else None
    except (ValueError, OSError):
        answer = _decision("ask", "The step couldn't be read: asked of them first.")
    if answer:
        sys.stdout.write(json.dumps(answer))
    return 0


# --- The relay: what the approval tool and the file tools ask of this process ---------------------------------------------


class Relay:
    """What a job's tools ask, on localhost, with a secret of the job's own: an ask put to you, a file sent to Files, one fetched from it."""

    def __init__(self, server, job_id: str, home: Path, cut: threading.Event | None):
        self.server = server
        self.job_id = job_id
        self.home = home
        self.cut = cut
        self.secret = secrets.token_hex(16)
        # How each step asked of you went, by Claude Code's id for it; and the files sent to Files, by their ids.
        self.answers: dict[str, str] = {}
        self.sent: list[str] = []
        outer = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def do_POST(self):
                try:
                    body = json.loads(self.rfile.read(int(self.headers.get("Content-Length") or 0)) or b"{}")
                except ValueError:
                    return self._reply(400, {"text": "not JSON"})
                if not secrets.compare_digest(str(body.get("secret", "")), outer.secret):
                    return self._reply(403, {"text": "not this job's"})
                handle = {"/approve": outer.approve, "/upload": outer.upload, "/fetch": outer.fetch}.get(self.path)
                if handle is None:
                    return self._reply(404, {"text": "no such tool"})
                try:
                    self._reply(200, {"text": handle(body.get("args") or {})})
                except Exception as failed:  # A tool's failure is its answer, never the relay's end.
                    self._reply(200, {"text": "It failed: " + type(failed).__name__})

            def _reply(self, status, body):
                data = json.dumps(body).encode()
                self.send_response(status)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

            def log_message(self, *_):
                pass

        self.http = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.http.daemon_threads = True
        threading.Thread(target=self.http.serve_forever, daemon=True).start()
        self.url = f"http://127.0.0.1:{self.http.server_address[1]}"

    def close(self) -> None:
        self.http.shutdown()
        self.http.server_close()

    def approve(self, args: dict) -> str:
        """Claude Code's permission prompt (`--permission-prompt-tool`): put to you, and your answer waited on; unanswered is no."""
        tool = str(args.get("tool_name") or "")
        given = args.get("input") if isinstance(args.get("input"), dict) else {}
        use = str(args.get("tool_use_id") or "")
        what = what_of(tool, given)
        if not tool.strip() or not what.strip() or not given or len(tool.encode("utf-16-le")) > MAX_TOOL * 2 or len(what.encode("utf-16-le")) > MAX_WHAT * 2:
            return self._answer(use, "denied", given, "The whole action must fit on the approval card. Keep the tool within 40 characters and its detail within 4,000.")
        if touches(what, self.home) or any(inside(path, self.home) for path in _paths(tool, given) if path):
            return self._answer(use, "denied", given, "The worker's own folder isn't a job's to touch.")
        try:
            asked = self.server.ask(self.job_id, tool, what, reads_keys(what) if tool == "Bash" else False, json_detail(tool, given))
        except Exception:
            return self._answer(use, "denied", given, "They couldn't be asked just now, so it isn't done.")
        if asked is None:
            return self._answer(use, "denied", given, "The job's over, so it isn't done.")
        deadline = time.monotonic() + ASK_WAIT_SECONDS
        state = "waiting"
        while time.monotonic() < deadline and not (self.cut and self.cut.is_set()):
            time.sleep(ASK_POLL_SECONDS)
            try:
                state = self.server.asked(asked)
            except Exception:
                continue
            if state != "waiting":
                break
        if state == "allowed":
            return self._answer(use, "allowed", given)
        return self._answer(use, "denied", given, "They said no on their phone, or didn't answer in five minutes. Find another way, or stop and say so.")

    def _answer(self, use: str, how: str, given: dict, why: str = "") -> str:
        if use:
            self.answers[use] = how
        if how == "allowed":
            return json.dumps({"behavior": "allow", "updatedInput": given})
        return json.dumps({"behavior": "deny", "message": why})

    def upload(self, args: dict) -> str:
        """upload_file: a file of this PC's sent to Files, for them to download."""
        path = Path(str(args.get("path") or ""))
        if inside(str(path), self.home) or touches(str(path), self.home):
            return "Not sent: the worker's own folder isn't a job's to touch."
        if not path.is_file():
            return f"Not sent: there's no file at {path}."
        if path.stat().st_size > MAX_UPLOAD:
            return "Not sent: it's over 200 MB, the most Files keeps."
        sent = self.server.upload(self.job_id, path)
        self.sent.append(sent["id"])
        return f"Sent to Files as “{sent['name']}”: they can download it on their phone."

    def fetch(self, args: dict) -> str:
        """fetch_file: a file in Files saved on this PC, at the full path given; one there already copied aside first."""
        file_id = str(args.get("id") or "").strip().lower()
        path = Path(str(args.get("path") or ""))
        if not re.fullmatch(r"[0-9a-f]{20}", file_id):
            return "Not fetched: that isn't a file's id in Files."
        if not path.is_absolute():
            return "Not fetched: give the full path to save it to."
        if inside(str(path), self.home) or touches(str(path), self.home):
            return "Not fetched: the worker's own folder isn't a job's to touch."
        path.parent.mkdir(parents=True, exist_ok=True)
        keep_copy(path, self.home)
        size = self.server.fetch(self.job_id, file_id, path)
        return f"Saved at {path} ({size} bytes)."


# --- The run --------------------------------------------------------------------------------------------------------------


def turn_limit(job: dict) -> int:
    """The minimum limit is three turns. Earlier servers send one for ordinary mail."""
    return max(int(job.get("maxTurns", 3)), 3)


def settings(python: str, worker_py: str) -> dict:
    """The job's own settings (`--settings`, with none of the account's): the hook before each step, and what auto mode's told of where it is."""
    hook = f'"{Path(python).as_posix()}" "{Path(worker_py).as_posix()}" hook'
    return {
        "hooks": {"PreToolUse": [{"matcher": "Bash|Read|Write|Edit|MultiEdit|NotebookEdit|Glob|Grep|WebFetch|mcp__pc__fetch_file|mcp__pc__upload_file", "hooks": [{"type": "command", "command": hook}]}]},
        "autoMode": {
            "environment": [
                "$defaults",
                "This is the user's own Windows PC, and the job runs as them, at their request sent from their phone.",
                "Files go back to the user only through the upload_file tool, to their own server; nothing else should leave the PC.",
            ],
        },
    }


def mcp_config(python: str, tools_py: str, relay: Relay) -> dict:
    return {"mcpServers": {"pc": {"command": python, "args": [tools_py], "env": {"DECRASTINATION_RELAY": relay.url, "DECRASTINATION_RELAY_SECRET": relay.secret}}}}


def json_detail(tool: str, given: dict) -> bool:
    """Whether the card shows the fallback object, rather than a command, URL or path."""
    return tool not in ("Bash", "WebFetch") and not tool.endswith("__fetch_file") and not any(_paths(tool, given))


def what_of(tool: str, given: dict) -> str:
    """A step's command or path, in full, as it's kept."""
    if tool == "Bash":
        return str(given.get("command") or "")
    if tool == "WebFetch":
        return str(given.get("url") or "")
    if tool.endswith("__fetch_file"):
        return f"{given.get('id', '')} to {given.get('path', '')}"
    paths = [p for p in _paths(tool, given) if p]
    return " ".join(paths) if paths else json.dumps(given)


def short_tool(tool: str) -> str:
    return {"mcp__pc__upload_file": "Send to Files", "mcp__pc__fetch_file": "Fetch from Files"}.get(tool, tool)


def history_prefix(text: str, limit: int) -> str:
    """Keep at most the server's UTF-16 units, dropping any split surrogate pair."""
    return text[:limit].encode("utf-16-le", errors="surrogatepass")[:limit * 2].decode("utf-16-le", errors="ignore")


def steps_of(uses: list[tuple[str, str, dict]], answers: dict[str, str], denied: set[str]) -> tuple[list[dict], bool]:
    """The job's steps, in order ([uses]: Claude Code's id, tool and input for each), each with how it was let: by you ([answers]), not
    let ([denied], auto mode's or the hook's), or run."""
    steps = []
    shortened = False
    for use, tool, given in uses:
        if tool in ("StructuredOutput", "mcp__pc__approve"):
            continue
        how = {"allowed": "Allowed", "denied": "Denied"}.get(answers.get(use, ""), "Blocked" if use in denied else "Ran")
        if len(steps) == MAX_STEPS:
            return steps, True
        name, what = short_tool(tool), what_of(tool, given)
        limit = MAX_WHAT if tool in ("Bash", "WebFetch") or tool.endswith("__fetch_file") or any(_paths(tool, given)) else MAX_OTHER
        kept_name, kept_what = history_prefix(name, MAX_TOOL), history_prefix(what, limit)
        shortened |= kept_name != name or kept_what != what
        steps.append({"tool": kept_name, "what": kept_what, "how": how})
    return steps, shortened


def run_pc_job(job: dict, config: dict, cut: threading.Event | None, server, home: Path, claude: list[str], env: dict, flags: int, stopped) -> tuple[bool, str, str]:
    """[job] run on this PC as you: whether it finished, its answer (what it said, its steps, the files it sent) and, where it didn't, why."""
    sweep_kept(home)
    relay = Relay(server, job["id"], home, cut)
    here = Path(__file__).resolve().parent
    python = sys.executable.replace("pythonw.exe", "python.exe")
    uses: list[tuple[str, str, dict]] = []
    result: dict | None = None
    try:
        with tempfile.TemporaryDirectory(prefix="decrastination-pc-", ignore_cleanup_errors=True) as folder:
            work = Path(folder) / "job"
            own = Path(folder) / "own"
            work.mkdir()
            own.mkdir()
            (own / "system.txt").write_text(job["system"] + ("\n\n" + job["second"] if job.get("second") else ""), encoding="utf-8")
            (own / "settings.json").write_text(json.dumps(settings(python, str(here / "worker.py"))), encoding="utf-8")
            (own / "mcp.json").write_text(json.dumps(mcp_config(python, str(here / "pc_tools.py"), relay)), encoding="utf-8")
            command = claude + [
                "-p",
                "--output-format", "stream-json", "--verbose",
                "--json-schema", json.dumps(job["schema"]),
                "--system-prompt-file", str(own / "system.txt"),
                "--max-turns", str(turn_limit(job)),
                "--permission-mode", "auto",
                "--permission-prompt-tool", "mcp__pc__approve",
                "--mcp-config", str(own / "mcp.json"), "--strict-mcp-config",
                "--settings", str(own / "settings.json"),
                "--tools", TOOLS,
                "--allowedTools", "mcp__pc__upload_file", "mcp__pc__fetch_file",
                "--no-session-persistence",
                "--setting-sources", "",
                "--model", config.get("model", "opus"),
            ]
            # An ask waits five minutes and a half for an answer: the tool's call is given seven before Claude Code gives up on it.
            job_env = dict(env, CLAUDE_CODE_USE_POWERSHELL_TOOL="0", MCP_TOOL_TIMEOUT=str(7 * 60 * 1000))
            try:
                process = subprocess.Popen(command, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, encoding="utf-8", errors="replace", cwd=work, env=job_env, creationflags=flags)
            except OSError:
                return False, "", "Claude Code couldn't be started"
            why = ""
            # One reader throughout, including a stop. communicate drains the pipe and joins its thread on Windows.
            with process:
                try:
                    deadline = time.monotonic() + int(job.get("minutes", 30)) * 60
                    given = job["prompt"]
                    while True:
                        try:
                            stdout, _ = process.communicate(input=given, timeout=0.5)
                            break
                        except subprocess.TimeoutExpired:
                            given = None
                            if cut is not None and cut.is_set():
                                why = "it was cut off"
                            elif time.monotonic() > deadline:
                                why = "it ran out of time"
                            if why:
                                stdout = stopped(process)
                                break
                finally:
                    if process.poll() is None:
                        stopped(process)
            denied: set[str] = set()
            for line in stdout.splitlines():
                try:
                    event = json.loads(line)
                except ValueError:
                    continue
                if event.get("type") == "assistant":
                    for block in (event.get("message") or {}).get("content") or []:
                        if isinstance(block, dict) and block.get("type") == "tool_use":
                            uses.append((str(block.get("id") or ""), str(block.get("name") or ""), block.get("input") if isinstance(block.get("input"), dict) else {}))
                elif event.get("type") == "result":
                    result = event
                    denied = {str(d.get("tool_use_id") or "") for d in event.get("permission_denials") or [] if isinstance(d, dict)}
            steps, shortened = steps_of(uses, relay.answers, denied)
            said = ""
            if isinstance(result, dict) and isinstance(result.get("structured_output"), dict):
                said = str(result["structured_output"].get("said") or "")
            answer = json.dumps({"said": said, "steps": steps, "files": relay.sent, "shortened": shortened})
            if why:
                return False, answer, why
            if not isinstance(result, dict):
                return False, answer, f"Claude Code gave no result (exit {process.returncode})"
            if result.get("is_error") or result.get("subtype") not in (None, "success"):
                return False, answer, "Claude Code: " + str(result.get("subtype") or "an error")[:60]
            return True, answer, ""
    finally:
        relay.close()
