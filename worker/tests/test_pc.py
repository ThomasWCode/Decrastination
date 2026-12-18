"""A job on your PC (worker/pc.py): its rules, its hook, its relay and its steps, with no Claude Code and no server.

    python -m unittest discover -s worker/tests
"""

import http.client
import io
import json
import os
import subprocess
import sys
import tempfile
import threading
import time
import unittest
import urllib.request
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import pc  # noqa: E402
import pc_tools  # noqa: E402


class RulesTest(unittest.TestCase):
    def test_deletes(self):
        for command in ("rm x.txt", "rm -rf build", "cd a && rm b", "del notes.docx", "Remove-Item C:/x", "rmdir old", "find . -name '*.tmp' -delete", "git clean -fd", "git rm a", "python -c 'import os; os.remove(\"a\")'"):
            self.assertTrue(pc.deletes(command), command)
        for command in ("ls -la", "cat readme.md", "mkdir out", "echo hello > note.txt", "git status", "grep -r term .", "cp a b", "firmware --check"):
            self.assertFalse(pc.deletes(command), command)

    def test_reads_keys(self):
        for command in ("env", "printenv", "env | grep KEY", "set", "echo $ANTHROPIC_API_KEY", "echo ${GITHUB_TOKEN}", "powershell -c '$env:PATH'", "reg query HKCU\\Environment", "Get-ChildItem env:", "cat /proc/self/environ", "echo %MY_SECRET%"):
            self.assertTrue(pc.reads_keys(command), command)
        for command in ("ls", "set -e", "echo $HOME", "env FOO=1 make", "cat notes.txt", "python script.py"):
            self.assertFalse(pc.reads_keys(command), command)

    def test_the_workers_own_folder(self):
        home = Path("C:/Users/someone/AppData/Local/Decrastination/worker")
        self.assertTrue(pc.touches("type C:\\Users\\someone\\AppData\\Local\\Decrastination\\worker\\token.bin", home))
        self.assertTrue(pc.touches("cat ~/AppData/Local/Decrastination/worker/config.json", home))
        self.assertTrue(pc.touches('type "C:/Users/someone/AppData/Local/Decrastination/./worker//token.bin"', home))
        self.assertFalse(pc.touches("ls C:/Users/someone/Documents", home))


class HookTest(unittest.TestCase):
    def setUp(self):
        self.folder = tempfile.TemporaryDirectory()
        self.home = Path(self.folder.name) / "home"
        self.play = Path(self.folder.name) / "play"
        self.play.mkdir()

    def tearDown(self):
        self.folder.cleanup()

    def how(self, event):
        answer = pc.decide(event, self.home)
        return answer and answer["hookSpecificOutput"]["permissionDecision"]

    def test_asks_for_deletes_and_keys_and_leaves_the_rest_to_auto_mode(self):
        self.assertEqual("ask", self.how({"tool_name": "Bash", "tool_input": {"command": "rm a.txt"}}))
        self.assertEqual("ask", self.how({"tool_name": "Bash", "tool_input": {"command": "printenv"}}))
        self.assertIsNone(self.how({"tool_name": "Bash", "tool_input": {"command": "ls"}}))
        self.assertIsNone(self.how({"tool_name": "WebFetch", "tool_input": {"url": "https://example.com"}}))

    def test_denies_the_workers_own_folder(self):
        self.assertEqual("deny", self.how({"tool_name": "Read", "tool_input": {"file_path": str(self.home / "token.bin")}}))
        self.assertEqual("deny", self.how({"tool_name": "Bash", "tool_input": {"command": f"cat {self.home}/token.bin"}}))
        self.assertEqual("deny", self.how({"tool_name": "mcp__pc__upload_file", "tool_input": {"path": str(self.home / "worker.log")}}))
        # However it's spelt: a "." between folders, a ".." back into it.
        self.home.mkdir(parents=True, exist_ok=True)
        self.assertEqual("deny", self.how({"tool_name": "Read", "tool_input": {"file_path": str(self.home) + "/./token.bin"}}))
        self.assertEqual("deny", self.how({"tool_name": "Read", "tool_input": {"file_path": str(self.play / ".." / "home" / "token.bin")}}))
        self.assertIsNone(self.how({"tool_name": "Read", "tool_input": {"file_path": str(self.play / "notes.txt")}}))

    def test_a_file_overwritten_is_copied_first(self):
        target = self.play / "notes.txt"
        target.write_text("before", encoding="utf-8")
        self.assertIsNone(self.how({"tool_name": "Write", "tool_input": {"file_path": str(target), "content": "after"}}))
        kept = [p for p in (self.home / "kept").rglob("*") if p.is_file()]
        self.assertEqual(["before"], [p.read_text(encoding="utf-8") for p in kept])
        # Overwritten again in the same second, both copies are kept.
        target.write_text("between", encoding="utf-8")
        self.how({"tool_name": "Edit", "tool_input": {"file_path": str(target)}})
        self.assertEqual(["before", "between"], sorted(p.read_text(encoding="utf-8") for p in (self.home / "kept").rglob("*") if p.is_file()))
        # A new file has nothing to copy.
        self.how({"tool_name": "Write", "tool_input": {"file_path": str(self.play / "new.txt"), "content": "x"}})
        self.assertEqual(2, len([p for p in (self.home / "kept").rglob("*") if p.is_file()]))

    def test_copies_a_week_old_are_let_go(self):
        target = self.play / "a.txt"
        target.write_text("a", encoding="utf-8")
        copy = pc.keep_copy(target, self.home)
        pc.sweep_kept(self.home, now=time.time() + 6 * 86400)
        self.assertTrue(copy.exists())
        pc.sweep_kept(self.home, now=time.time() + 8 * 86400)
        self.assertFalse(copy.parent.exists())


class Server:
    def __init__(self, answers):
        self.answers = list(answers)
        self.asks = []
        self.json_details = []
        self.sent = []

    def ask(self, job, tool, what, keys, json_detail):
        self.json_details.append(json_detail)
        self.asks.append((tool, what, keys))
        return f"ask-{len(self.asks)}"

    def asked(self, ask_id):
        return self.answers[int(ask_id.split("-")[1]) - 1]

    def upload(self, job, path):
        self.sent.append(path.name)
        return {"id": "fedcba9876543210fedc", "name": path.name, "size": 1, "type": ""}

    def fetch(self, job, file_id, path):
        path.write_text("from the box", encoding="utf-8")
        return 12


class RelayTest(unittest.TestCase):
    def setUp(self):
        self.folder = tempfile.TemporaryDirectory()
        self.home = Path(self.folder.name) / "home"
        self.play = Path(self.folder.name) / "play"
        self.play.mkdir()
        pc.ASK_POLL_SECONDS = 0.01

    def tearDown(self):
        self.folder.cleanup()

    def call(self, relay, route, args, secret=None):
        request = urllib.request.Request(relay.url + route, data=json.dumps({"secret": secret or relay.secret, "args": args}).encode(), method="POST")
        try:
            with urllib.request.urlopen(request, timeout=10) as answer:
                return json.loads(answer.read())["text"]
        except urllib.error.HTTPError as refused:
            with refused:
                return refused.code

    def test_an_ask_allowed_and_one_denied(self):
        server = Server(["allowed", "denied"])
        relay = pc.Relay(server, "job-1", self.home, None)
        try:
            allowed = json.loads(self.call(relay, "/approve", {"tool_name": "Bash", "input": {"command": "rm a"}, "tool_use_id": "t1"}))
            denied = json.loads(self.call(relay, "/approve", {"tool_name": "Bash", "input": {"command": "echo $API_KEY"}, "tool_use_id": "t2"}))
        finally:
            relay.close()
        self.assertEqual({"behavior": "allow", "updatedInput": {"command": "rm a"}}, allowed)
        self.assertEqual("deny", denied["behavior"])
        self.assertEqual([("Bash", "rm a", False), ("Bash", "echo $API_KEY", True)], server.asks)
        self.assertEqual({"t1": "allowed", "t2": "denied"}, relay.answers)

    def test_approval_never_asks_for_a_prefix(self):
        server = Server(["allowed"] * 6)
        relay = pc.Relay(server, "job-1", self.home, None)
        try:
            def request(tool, given):
                return json.loads(self.call(relay, "/approve", {"tool_name": tool, "input": given}))["behavior"]

            self.assertEqual("allow", request("Bash", {"command": "a" * 4000}))
            self.assertEqual("allow", request("t" * 40, {"input": "x" * 2500}))
            self.assertEqual("allow", request("Read", {"file_path": "{draft}.txt"}))
            self.assertEqual("allow", request("Glob", {"pattern": "{src,test}/**/*.kt"}))
            self.assertEqual("deny", request("t" * 41, {"input": "short"}))
            for tail in ("a", "b", "🌍"):
                self.assertEqual("deny", request("Bash", {"command": "x" * 4000 + tail}))
            self.assertEqual("deny", request("Bash", {"command": "x" * 3999 + "🌍"}))
        finally:
            relay.close()
        self.assertEqual([False, True, False, False], server.json_details)
        self.assertEqual({"input": "x" * 2500}, json.loads(server.asks[1][1]))

    def test_another_secret_is_refused(self):
        relay = pc.Relay(Server([]), "job-1", self.home, None)
        try:
            self.assertEqual(403, self.call(relay, "/approve", {"tool_name": "Bash", "input": {}}, secret="not-it"))
        finally:
            relay.close()

    def test_files_sent_and_fetched(self):
        server = Server([])
        relay = pc.Relay(server, "job-1", self.home, None)
        note = self.play / "note.txt"
        note.write_text("hello", encoding="utf-8")
        target = self.play / "fetched.txt"
        target.write_text("was here", encoding="utf-8")
        try:
            self.assertIn("Sent to Files", self.call(relay, "/upload", {"path": str(note)}))
            self.assertIn("no file", self.call(relay, "/upload", {"path": str(self.play / "missing.txt")}))
            self.assertIn("Saved", self.call(relay, "/fetch", {"id": "0a1b2c3d4e5f6a7b8c9d", "path": str(target)}))
            self.assertIn("full path", self.call(relay, "/fetch", {"id": "0a1b2c3d4e5f6a7b8c9d", "path": "relative.txt"}))
            self.assertIn("isn't a file's id", self.call(relay, "/fetch", {"id": "../token", "path": str(target)}))
        finally:
            relay.close()
        self.assertEqual(["note.txt"], server.sent)
        self.assertEqual(["fedcba9876543210fedc"], relay.sent)
        self.assertEqual("from the box", target.read_text(encoding="utf-8"))
        # What was there before is kept, copied.
        self.assertEqual(["was here"], [p.read_text(encoding="utf-8") for p in (self.home / "kept").rglob("*") if p.is_file()])


class StepsTest(unittest.TestCase):
    def test_each_step_with_how_it_was_let(self):
        uses = [
            ("t1", "Bash", {"command": "ls"}),
            ("t2", "Bash", {"command": "rm a"}),
            ("t3", "Bash", {"command": "printenv"}),
            ("t4", "WebFetch", {"url": "https://example.com"}),
            ("t5", "mcp__pc__upload_file", {"path": "C:/x/note.txt"}),
            ("t6", "StructuredOutput", {"said": "done"}),
        ]
        steps, shortened = pc.steps_of(uses, {"t2": "allowed", "t3": "denied"}, {"t4"})
        self.assertFalse(shortened)
        self.assertEqual(
            [
                {"tool": "Bash", "what": "ls", "how": "Ran"},
                {"tool": "Bash", "what": "rm a", "how": "Allowed"},
                {"tool": "Bash", "what": "printenv", "how": "Denied"},
                {"tool": "WebFetch", "what": "https://example.com", "how": "Blocked"},
                {"tool": "Send to Files", "what": "C:/x/note.txt", "how": "Ran"},
            ],
            steps,
        )

    def test_history_marks_overlong_values_and_extra_rows(self):
        at_limit = [("t", "Bash", {"command": "a" * 4000})]
        self.assertFalse(pc.steps_of(at_limit * 200, {}, set())[1])
        rows, shortened = pc.steps_of(at_limit * 201, {}, set())
        self.assertTrue(shortened)
        self.assertEqual(200, len(rows))
        rows, shortened = pc.steps_of([("t", "Bash", {"command": "x" * 4001})], {}, set())
        self.assertTrue(shortened)
        self.assertEqual(4000, len(rows[0]["what"]))
        rows, shortened = pc.steps_of([("t", "Bash", {"command": "x" * 3999 + "🌍"})], {}, set())
        self.assertTrue(shortened)
        self.assertEqual("x" * 3999, rows[0]["what"])
        self.assertFalse(pc.steps_of([("t", "Bash", {"command": "x" * 3998 + "🌍"})], {}, set())[1])
        rows, shortened = pc.steps_of([("t", "Other", {"input": "x" * 600})], {}, set())
        self.assertTrue(shortened)
        self.assertEqual(500, len(rows[0]["what"]))


class RunTest(unittest.TestCase):
    def test_process_and_pipes_close_on_success_timeout_cut_and_exception(self):
        import worker

        real = subprocess.Popen
        made = []

        def keep(*args, **kwargs):
            process = real(*args, **kwargs)
            if "--output-format" in args[0]:
                made.append(process)
            return process

        with tempfile.TemporaryDirectory() as folder, patch("subprocess.Popen", side_effect=keep):
            env = {
                "DECRASTINATION_CLAUDE": json.dumps([sys.executable, str(Path(__file__).with_name("fake_claude.py"))]),
                "FAKE_CLAUDE_RECORD": str(Path(folder) / "record.json"),
                "DECRASTINATION_WORKER_HOME": str(Path(folder) / "home"),
            }
            job = {"id": "job", "kind": "pc-task", "system": "test", "prompt": "test", "schema": {}}
            for mode in ("success", "timeout", "cut", "exception"):
                with self.subTest(mode=mode), patch.dict(os.environ, **env, FAKE_CLAUDE_MODE="pc" if mode == "success" else "slow"):
                    cut = threading.Event()
                    if mode == "exception":
                        with self.assertRaises(ValueError):
                            worker.run_job(dict(job, minutes="invalid"), {}, cut, Server([]))
                    else:
                        if mode == "cut":
                            cut.set()
                        ok, _, why = worker.run_job(dict(job, minutes=0 if mode == "timeout" else 1), {}, cut, Server([]))
                        self.assertEqual(mode == "success", ok)
                        self.assertEqual({"success": "", "cut": "it was cut off", "timeout": "it ran out of time"}[mode], why)
                    process = made[-1]
                    self.assertIsNotNone(process.poll())
                    for stream in (process.stdin, process.stdout, process.stderr):
                        if stream is not None:
                            self.assertTrue(stream.closed)

    def test_a_job_on_the_pc_run_with_its_settings_and_its_steps_kept(self):
        import worker

        folder = tempfile.TemporaryDirectory()
        record = Path(folder.name) / "record.json"
        saved = {k: os.environ.get(k) for k in ("DECRASTINATION_CLAUDE", "FAKE_CLAUDE_RECORD", "FAKE_CLAUDE_MODE", "DECRASTINATION_WORKER_HOME")}
        os.environ.update({
            "DECRASTINATION_CLAUDE": json.dumps([sys.executable, str(Path(__file__).with_name("fake_claude.py"))]),
            "FAKE_CLAUDE_RECORD": str(record), "FAKE_CLAUDE_MODE": "pc", "DECRASTINATION_WORKER_HOME": str(Path(folder.name) / "home"),
        })
        try:
            job = {"id": "job-9", "kind": "pc-task", "system": "Do what they asked.", "second": "", "prompt": "Their own words: tidy it.",
                   "schema": {"type": "object", "properties": {"said": {"type": "string"}}}, "chrome": False, "maxTurns": 40, "minutes": 1}
            ok, answer, why = worker.run_job(job, {}, None, Server([]))
            asked = json.loads(record.read_text(encoding="utf-8"))
        finally:
            for k, v in saved.items():
                if v is None:
                    os.environ.pop(k, None)
                else:
                    os.environ[k] = v
            folder.cleanup()
        self.assertTrue(ok, why)
        self.assertEqual({"said": "listed it, didn't delete", "steps": [{"tool": "Bash", "what": "ls", "how": "Ran"}, {"tool": "Bash", "what": "rm old.txt", "how": "Blocked"}], "files": [], "shortened": False}, json.loads(answer))
        args = asked["args"]
        self.assertEqual("auto", args[args.index("--permission-mode") + 1])
        self.assertEqual("mcp__pc__approve", args[args.index("--permission-prompt-tool") + 1])
        self.assertEqual("", args[args.index("--setting-sources") + 1])
        self.assertEqual(pc.TOOLS, args[args.index("--tools") + 1])
        self.assertIn("--strict-mcp-config", args)
        self.assertEqual([], asked["keys"])


class FetchTest(unittest.TestCase):
    def test_only_a_complete_download_replaces_the_destination(self):
        import worker

        class Socket:
            def makefile(self, *_):
                return io.BytesIO(response)

        with tempfile.TemporaryDirectory() as folder:
            target = Path(folder) / "report.csv"
            target.write_bytes(b"earlier")
            server = worker.Server("http://127.0.0.1:9", "t")
            for header in ("Content-Length: 10", "", "Content-Length: -1", "Content-Length: 3\r\nContent-Length: 9", "Content-Length: 3"):
                response = f"HTTP/1.1 200 OK\r\n{header}\r\n\r\nabc".encode()
                answer = http.client.HTTPResponse(Socket())
                answer.begin()
                with patch("urllib.request.urlopen", return_value=answer):
                    if header == "Content-Length: 3":
                        self.assertEqual(3, server.fetch("job", "file", target))
                        self.assertEqual(b"abc", target.read_bytes())
                    else:
                        with self.assertRaises(worker.Unreachable):
                            server.fetch("job", "file", target)
                        self.assertEqual(b"earlier", target.read_bytes())
                self.assertEqual([target], list(Path(folder).iterdir()))

    def test_a_fetch_that_fails_leaves_what_was_beside_it(self):
        import worker

        folder = tempfile.TemporaryDirectory()
        try:
            target = Path(folder.name) / "report.csv"
            sibling = Path(folder.name) / "report.csv.part"
            sibling.write_text("someone else's", encoding="utf-8")
            server = worker.Server("http://127.0.0.1:9", "t")
            with self.assertRaises(worker.Unreachable):
                server.fetch("job-1", "0a1b2c3d4e5f6a7b8c9d", target)
            self.assertEqual("someone else's", sibling.read_text(encoding="utf-8"))
            self.assertEqual(["report.csv.part"], sorted(p.name for p in Path(folder.name).iterdir()))
        finally:
            folder.cleanup()


class ToolsTest(unittest.TestCase):
    def test_its_tools_are_listed(self):
        self.assertEqual({"approve", "upload_file", "fetch_file"}, {t["name"] for t in pc_tools.TOOLS})

    def test_an_ask_that_cant_reach_the_worker_is_no(self):
        pc_tools.RELAY = "http://127.0.0.1:9"
        self.assertEqual("deny", json.loads(pc_tools.relay("approve", {"tool_name": "Bash", "input": {}}))["behavior"])


if __name__ == "__main__":
    unittest.main()
