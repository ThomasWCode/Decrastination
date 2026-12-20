"""The PC's worker against a stand-in server and a stand-in Claude Code: python -m unittest discover -s worker/tests"""

import http.server
import io
import json
import os
import sys
import tempfile
import threading
import time
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import worker  # noqa: E402

JOB = {
    "id": "job-1", "kind": "mail-draft", "system": "The instructions.", "second": "How they write: short.", "prompt": "The conversation.",
    "schema": {"type": "object", "properties": {"body": {"type": "string"}}, "required": ["body"], "additionalProperties": False}, "chrome": False, "maxTurns": 1, "minutes": 1,
}


class FakeServer:
    """The server's three routes the worker uses: what it was sent, and what it answers."""

    def __init__(self):
        self.polls, self.answers, self.claims, self.jobs, self.status, self.stops = [], [], [], [], 200, []
        outer = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def do_POST(self):
                body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
                token = self.headers.get("Authorization")
                if self.path == "/api/devices/claim":
                    outer.claims.append(body)
                    return self.reply(200, {"id": "pc-1", "token": "the-token"}) if body["code"] == "123456" else self.reply(403, {})
                if outer.status != 200:
                    return self.reply(outer.status, {})
                if token != "Bearer the-token":
                    return self.reply(401, {})
                if self.path == "/api/worker/poll":
                    outer.polls.append(body)
                    return self.reply(200, {"job": outer.jobs.pop(0) if outer.jobs and not body["busy"] else None, "stop": outer.stops.pop(0) if outer.stops else None})
                if self.path.startswith("/api/worker/jobs/"):
                    outer.answers.append((self.path.rsplit("/", 1)[1], body))
                    return self.reply(204, None)
                self.reply(404, {})

            def reply(self, status, body):
                data = b"" if body is None else json.dumps(body).encode()
                self.send_response(status)
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

            def log_message(self, *_):
                pass

        self.http = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        threading.Thread(target=self.http.serve_forever, daemon=True).start()
        self.url = f"http://127.0.0.1:{self.http.server_address[1]}"

    def close(self):
        self.http.shutdown()
        self.http.server_close()


class WorkerTest(unittest.TestCase):
    def setUp(self):
        self.folder = tempfile.TemporaryDirectory()
        self.record = str(Path(self.folder.name) / "asked.json")
        self.env = {
            "DECRASTINATION_WORKER_HOME": str(Path(self.folder.name) / "home"),
            "DECRASTINATION_CLAUDE": json.dumps([sys.executable, str(Path(__file__).with_name("fake_claude.py"))]),
            "FAKE_CLAUDE_RECORD": self.record, "FAKE_CLAUDE_MODE": "structured", "ANTHROPIC_API_KEY": "a made-up key",
        }
        self.before = {name: os.environ.get(name) for name in self.env}
        os.environ.update(self.env)
        self.server = FakeServer()
        self.shown = []
        # No test starts a real Chrome: one found shut stays shut unless the test says it opens.
        self.opened = []
        before = self.real_open_browser = worker.open_browser
        worker.open_browser = lambda profile="": bool(self.opened.append(profile))
        self.addCleanup(setattr, worker, "open_browser", before)

    def tearDown(self):
        self.server.close()
        for handler in list(worker.logger().handlers):
            handler.close()
            worker.logger().removeHandler(handler)
        for name, value in self.before.items():
            os.environ.pop(name, None) if value is None else os.environ.__setitem__(name, value)
        self.folder.cleanup()

    def asked(self):
        return json.loads(Path(self.record).read_text(encoding="utf-8"))

    def browser(self, is_open, opens=False):
        """Chrome taken as open or shut on this PC, for this test alone, and whether the worker's start of it [opens] it."""
        before, before_open = worker.browser_open, worker.open_browser
        worker.browser_open = lambda: is_open
        worker.open_browser = lambda profile="": self.opened.append(profile) or opens
        self.addCleanup(setattr, worker, "browser_open", before)
        self.addCleanup(setattr, worker, "open_browser", before_open)

    def made(self, **config):
        return worker.Worker(worker.Server(self.server.url, "the-token"), config, show=lambda state, text: self.shown.append((state, text)), sleep=lambda seconds: None)

    def test_pairing_keeps_the_token_and_where_the_server_is(self):
        self.assertEqual(0, worker.main(["pair", "--server", self.server.url + "/", "--code", "123456", "--chrome-device", "a-made-up-device"]))
        self.assertEqual([{"code": "123456", "name": "PC"}], self.server.claims)
        self.assertEqual("the-token", worker.load_token())
        self.assertEqual({"server": self.server.url, "device": "pc-1", "chrome_device": "a-made-up-device"}, worker.load_config())
        # The token isn't in the config, and on Windows isn't on disk as it is.
        self.assertNotIn("the-token", (worker.home() / "config.json").read_text())
        if os.name == "nt":
            self.assertNotIn(b"the-token", (worker.home() / "token.bin").read_bytes())
        self.assertEqual(0, worker.main(["status"]))
        with self.assertRaises(worker.Unreachable):
            worker.Server(self.server.url, None).claim("000000", "PC")

    def test_pairing_shows_preserves_changes_and_explicitly_clears_the_browser_on_this_pc_only(self):
        def pair(*options):
            out = io.StringIO()
            with redirect_stdout(out):
                self.assertEqual(0, worker.main(["pair", "--server", self.server.url, "--code", "123456", *options]))
            return out.getvalue()

        self.assertIn("No browser chosen", pair())
        self.assertNotIn("chrome_device", worker.load_config())
        self.assertIn("made-up-choice", pair("--chrome-device", "made-up-choice"))
        self.assertIn("made-up-choice", pair())
        self.assertEqual("made-up-choice", worker.load_config()["chrome_device"])
        out = io.StringIO()
        with redirect_stdout(out):
            self.assertEqual(0, worker.main(["status"]))
        self.assertIn("made-up-choice", out.getvalue())
        self.assertIn("second-choice", pair("--chrome-device", "second-choice"))
        self.assertEqual("second-choice", worker.load_config()["chrome_device"])
        self.assertIn("No browser chosen", pair("--clear-chrome-device"))
        self.assertNotIn("chrome_device", worker.load_config())
        self.assertEqual([{"code": "123456", "name": "PC"}] * 5, self.server.claims)
        self.assertEqual([{"busy": True}], self.server.polls)

    def test_ambiguous_browser_options_do_not_consume_a_pairing_code(self):
        for options in (["--chrome-device", "  "], ["--chrome-device", "choice", "--clear-chrome-device"]):
            with self.subTest(options=options), redirect_stderr(io.StringIO()), self.assertRaises(SystemExit):
                worker.main(["pair", "--server", self.server.url, "--code", "123456", *options])
        self.assertEqual([], self.server.claims)

    def test_a_job_is_run_with_no_tools_under_the_subscription_and_its_answer_sent(self):
        self.server.jobs.append(dict(JOB))
        made = self.made()
        # A job begun, it asks again sooner, so a cut reaches it in seconds; with none, each minute.
        self.assertEqual(worker.BUSY_POLL_SECONDS, made.step())
        made.job.join()
        self.assertEqual(worker.POLL_SECONDS, made.step())
        (job_id, answer), = self.server.answers
        self.assertEqual("job-1", job_id)
        self.assertTrue(answer["ok"])
        self.assertEqual({"body": "Yes."}, json.loads(answer["answer"]))
        asked = self.asked()
        self.assertEqual("The conversation.", asked["prompt"])
        self.assertEqual("The instructions.\n\nHow they write: short.", asked["system"])
        args = asked["args"]
        self.assertEqual(JOB["schema"], json.loads(args[args.index("--json-schema") + 1]))
        self.assertEqual("", args[args.index("--tools") + 1])
        self.assertEqual("", args[args.index("--setting-sources") + 1])
        self.assertIn("--strict-mcp-config", args)
        self.assertIn("--no-session-persistence", args)
        self.assertNotIn("--chrome", args)
        # The API's key is never handed on: the subscription's used. And it ran in a folder of its own, gone since.
        self.assertEqual([], asked["keys"])
        self.assertFalse(Path(asked["cwd"]).exists())
        self.assertEqual(worker.WORKING, self.shown[0][0])
        self.assertIn("keep the lid open", self.shown[0][1])
        self.assertEqual(worker.IDLE, self.shown[-1][0])
        # The log says what ran and how it went, and nothing of what it held.
        log = (worker.home() / "worker.log").read_text(encoding="utf-8")
        self.assertIn("mail-draft", log)
        self.assertNotIn("conversation", log)
        self.assertNotIn("Yes.", log)

    def test_a_job_cut_off_on_the_server_is_acknowledged_after_it_stops(self):
        os.environ["FAKE_CLAUDE_MODE"] = "slow"
        self.server.jobs.append(dict(JOB, minutes=5))
        made = self.made()
        made.step()
        self.assertTrue(made.busy())
        # Another job's stop isn't this one's.
        self.server.stops.append("job-other")
        made.step()
        made.job.join(timeout=3)
        self.assertTrue(made.busy())
        self.server.stops.append("job-1")
        started = time.monotonic()
        made.step()
        made.job.join(timeout=20)
        self.assertFalse(made.busy())
        self.assertLess(time.monotonic() - started, 20)
        self.assertEqual("job-1", self.server.polls[-1]["current"])
        self.assertEqual(["job-1"], [job for job, _ in self.server.answers])
        self.assertTrue(self.server.answers[0][1]["ended"])
        self.assertEqual(worker.CUT_OFF, self.server.answers[0][1]["why"])
        self.assertIn("it was cut off", (worker.home() / "worker.log").read_text(encoding="utf-8"))

    def test_once_and_run_take_the_same_lock_before_polling(self):
        made = self.made()
        with patch.object(worker, "paired", return_value=(made.server, {})), patch.object(worker, "single_instance", side_effect=SystemExit("busy")):
            for mode in ("once", "run"):
                with self.assertRaisesRegex(SystemExit, "busy"):
                    worker.main([mode])
        self.assertEqual([], self.server.polls)

    def test_an_unverified_process_tree_does_not_send_a_stop_acknowledgement(self):
        made = self.made()
        def failed(*_):
            raise worker.StopUnconfirmed()

        made.run = failed
        made.work(dict(JOB, kind=worker.PC_JOB))
        self.assertTrue(made.stop.is_set())
        self.assertEqual([], self.server.answers)
        self.assertFalse((worker.home() / "pending.bin").exists())

    def test_manual_confirmation_only_matches_a_stop_for_that_job(self):
        made = self.made()
        self.server.stops = ["another", "waiting"]
        with patch.object(worker, "paired", return_value=(made.server, {})), patch.object(worker, "single_instance"):
            with self.assertRaisesRegex(SystemExit, "No pending stop"):
                worker.main(["confirm-stopped", "--job", "waiting"])
            self.assertEqual([], self.server.answers)
            self.assertEqual(0, worker.main(["confirm-stopped", "--job", "waiting"]))
        self.assertEqual(["waiting"], [job for job, _ in self.server.answers])
        self.assertTrue(all(row["busy"] for row in self.server.polls))

    def test_once_polls_while_busy_but_never_takes_a_second_job(self):
        os.environ["FAKE_CLAUDE_MODE"] = "slow"
        self.server.jobs.extend([dict(JOB), dict(JOB, id="job-2")])
        self.server.stops.extend([None, "job-1"])
        made = self.made()
        with patch.object(worker, "paired", return_value=(made.server, {})), patch.object(worker, "single_instance"), patch.object(worker, "BUSY_POLL_SECONDS", 0.1):
            self.assertEqual(0, worker.main(["once"]))
        self.assertEqual(1, sum(not poll["busy"] for poll in self.server.polls))
        self.assertTrue(any(poll.get("current") == "job-1" for poll in self.server.polls))
        self.assertEqual("job-2", self.server.jobs[0]["id"])
        self.assertEqual(worker.CUT_OFF, self.server.answers[0][1]["why"])

    def test_sleep_defers_an_ordinary_reply_until_wake_without_running_the_job_again(self):
        made = self.made()
        made.run = lambda *_: (True, "ordinary result", "")
        self.server.status = 503
        made.work(dict(JOB, claim="first"))
        self.assertEqual(worker.RETRY_SECONDS, made.step())
        self.assertEqual([], self.server.answers)
        self.server.status = 200
        restarted = self.made()
        restarted.step()
        self.assertIsNone(restarted.job)
        (job_id, saved), = self.server.answers
        self.assertEqual("job-1", job_id)
        self.assertEqual("first", saved["claim"])
        self.assertEqual("ordinary result", saved["answer"])
        self.assertFalse((worker.home() / "pending.bin").exists())

    def test_unreadable_local_answer_blocks_polling_and_is_never_discarded(self):
        pending = worker.home() / "pending.bin"
        made = self.made()
        for contents in (b"broken", b"{}", b"[]", b'{"id":"job","pairing":"old","body":null}'):
            data = worker._dpapi(contents, protect=True) if os.name == "nt" else contents
            pending.write_bytes(data)
            self.assertEqual(worker.RETRY_SECONDS, made.step())
            self.assertIn("pending.bin", self.shown[-1][1])
            self.assertEqual(data, pending.read_bytes())
        self.assertEqual([], self.server.polls)
        self.assertEqual([], self.server.answers)

    def test_after_a_restart_only_the_saved_pc_answer_is_retried_on_its_own_server(self):
        job = dict(JOB, kind=worker.PC_JOB, claim="first")
        made = self.made()
        made.run = lambda *_: (False, "partial result", worker.CUT_OFF)
        self.server.status = 503
        made.work(job)
        pending = worker.home() / "pending.bin"
        self.assertTrue(pending.is_file())
        if os.name == "nt":
            self.assertNotIn(b"partial result", pending.read_bytes())
        self.server.status = 200
        wrong = self.made()
        wrong.server.token = "different"
        self.assertEqual(worker.RETRY_SECONDS, wrong.step())
        self.assertTrue(pending.is_file())
        self.assertEqual([], self.server.answers)
        resumed = self.made()
        resumed.step()
        self.assertIsNone(resumed.job)
        self.assertFalse(pending.exists())
        (job_id, saved), = self.server.answers
        self.assertEqual("job-1", job_id)
        self.assertEqual("first", saved["claim"])
        self.assertEqual("partial result", saved["answer"])
        self.assertTrue(saved["ended"])

    def test_old_and_current_turn_limits_reach_both_commands(self):
        for kind, mode in ((JOB["kind"], "structured"), (worker.PC_JOB, "pc")):
            os.environ["FAKE_CLAUDE_MODE"] = mode
            for turns, expected in ((1, "3"), (3, "3"), (40, "40")):
                with self.subTest(kind=kind, turns=turns):
                    ok, _, why = worker.run_job(dict(JOB, kind=kind, maxTurns=turns), {}, server=self.made().server)
                    self.assertTrue(ok, why)
                    args = self.asked()["args"]
                    self.assertEqual(expected, args[args.index("--max-turns") + 1])

    def test_a_browser_job_starts_chrome_where_its_shut_and_goes_on_in_this_pcs_own(self):
        self.browser(False, opens=True)
        self.server.jobs.append(dict(JOB, kind="school-mail", chrome=True, maxTurns=120))
        made = self.made(chrome_device="a-made-up-device", chrome_profile="Profile 7")
        made.step()
        made.job.join()
        self.assertTrue(self.server.answers[-1][1]["ok"])
        # Once, and in the profile chosen for the worker.
        self.assertEqual(["Profile 7"], self.opened)
        # Still by its id alone: a Chrome just started is no leave to take whichever browser is connected (D-199).
        self.assertTrue(self.asked()["prompt"].endswith("The browser's deviceId: a-made-up-device"))
        # One that's open already isn't started again, and a job with no browser starts none.
        self.opened.clear()
        self.browser(True)
        self.server.jobs.append(dict(JOB, kind="school-mail", chrome=True, maxTurns=120))
        self.server.jobs.append(dict(JOB))
        for _ in range(2):
            made = self.made(chrome_device="a-made-up-device")
            made.step()
            made.job.join()
        self.assertEqual([], self.opened)

    def test_chrome_is_started_minimised_and_given_time_to_come_up(self):
        calls, slept = [], []
        started = patch.object(os, "startfile", lambda name, show_cmd=1: calls.append((name, show_cmd)), create=True)  # no profile, so no arguments
        with started, patch.object(worker.time, "sleep", slept.append), patch.object(worker, "browser_open", lambda: True):
            self.assertTrue(self.real_open_browser())
        self.assertEqual([("chrome.exe", 7)], calls)
        self.assertEqual([worker.CHROME_SETTLE_S], slept)
        # One that can't be started is shut still, with no wait.
        slept.clear()

        def refused(name, show_cmd=1):
            raise OSError("no Chrome on this PC")

        with patch.object(os, "startfile", refused, create=True), patch.object(worker.time, "sleep", slept.append):
            self.assertFalse(self.real_open_browser())
        self.assertEqual([], slept)

    def test_chrome_is_started_in_the_profile_chosen_for_the_worker(self):
        calls = []

        def started(name, arguments=None, show_cmd=1):
            calls.append((name, arguments, show_cmd))

        listed = {"Profile 7": ["Homework"]}
        with patch.object(os, "startfile", started, create=True), patch.object(worker.time, "sleep", lambda seconds: None), patch.object(worker, "browser_open", lambda: True), \
                patch.object(worker, "chrome_profiles", lambda: listed):
            self.assertTrue(self.real_open_browser("Profile 7"))
            self.assertTrue(self.real_open_browser())
            # One since removed from Chrome isn't named, as Chrome would make a new, empty profile in its folder.
            self.assertTrue(self.real_open_browser("Profile 9"))
            # A list that can't be read says nothing either way: the choice stands.
            listed.clear()
            self.assertTrue(self.real_open_browser("Profile 9"))
        # Named, Chrome opens in it and not at its picker; with none chosen it's started as it was.
        self.assertEqual(
            [("chrome.exe", '--profile-directory="Profile 7"', 7), ("chrome.exe", None, 7), ("chrome.exe", None, 7), ("chrome.exe", '--profile-directory="Profile 9"', 7)], calls,
        )

    def test_the_profile_is_chosen_by_its_name_in_chrome_or_its_folders_and_kept(self):
        profiles = {"Default": ["A Made-up Name", "Made-up", "Made-up Person"], "Profile 7": ["Homework"], "Profile 8": ["Twin"], "Profile 9": ["twin"], "Profile 10": []}
        self.addCleanup(setattr, worker, "chrome_profiles", worker.chrome_profiles)
        worker.chrome_profiles = lambda: profiles

        def choose(*options):
            out = io.StringIO()
            with redirect_stdout(out):
                self.assertEqual(0, worker.main(["chrome-profile", *options]))
            return out.getvalue()

        self.assertIn("No Chrome profile chosen", choose())
        self.assertNotIn("chrome_profile", worker.load_config())
        # By the name Chrome shows, whatever its case, and it's the folder's name that's kept.
        self.assertIn("Default", choose("a made-up name"))
        self.assertEqual("Default", worker.load_config()["chrome_profile"])
        # By the account's name too, which Chrome shows for a profile left with its first name.
        choose("--clear")
        self.assertIn("Default", choose("made-up person"))
        self.assertEqual("Default", worker.load_config()["chrome_profile"])
        # By its folder's name, in any case, kept as the folder has it.
        self.assertIn("Profile 7", choose("profile 7"))
        self.assertEqual("Profile 7", worker.load_config()["chrome_profile"])
        self.assertIn("Profile 7", choose())
        # A name no profile has, one two have, a blank one, and a name beside --clear: refused, the choice as it was.
        for options in (["Nobody"], ["Twin"], ["  "], ["Homework", "--clear"]):
            with self.subTest(options=options), redirect_stderr(io.StringIO()), self.assertRaises(SystemExit) as refused:
                worker.main(["chrome-profile", *options])
            self.assertNotEqual(0, refused.exception.code)
            self.assertEqual("Profile 7", worker.load_config()["chrome_profile"])
        self.assertIn("No Chrome profile chosen", choose("--clear"))
        self.assertNotIn("chrome_profile", worker.load_config())
        # Choosing one asks nothing of the server.
        self.assertEqual([], self.server.claims)

    def test_chromes_profiles_are_read_from_its_own_list_and_none_where_it_cant_be_read(self):
        data = Path(self.folder.name) / "local"
        state = data / "Google" / "Chrome" / "User Data" / "Local State"
        with patch.dict(os.environ, {"LOCALAPPDATA": str(data)}):
            self.assertEqual({}, worker.chrome_profiles())
            state.parent.mkdir(parents=True)
            cache = {"Default": {"name": "A Made-up Name", "gaia_given_name": "Made-up", "gaia_name": "Made-up Person"}, "Profile 7": {}, "Profile 8": {"name": "Same", "gaia_name": "Same"}}
            state.write_text(json.dumps({"profile": {"info_cache": cache}}), encoding="utf-8")
            # Its own name, then its account's, each once.
            self.assertEqual({"Default": ["A Made-up Name", "Made-up", "Made-up Person"], "Profile 7": [], "Profile 8": ["Same"]}, worker.chrome_profiles())
            state.write_text("not JSON", encoding="utf-8")
            self.assertEqual({}, worker.chrome_profiles())

    def test_a_browser_job_gets_the_browsers_tools_alone_and_its_device(self):
        self.server.jobs.append(dict(JOB, kind="school-mail", chrome=True, maxTurns=120))
        made = self.made(chrome_device="a-made-up-device")
        self.browser(True)
        made.step()
        made.job.join()
        asked = self.asked()
        args = asked["args"]
        self.assertIn("--chrome", args)
        self.assertEqual("mcp__claude-in-chrome__*", args[args.index("--allowedTools") + 1])
        # Nothing that finds or changes to another browser (D-199).
        self.assertEqual(
            "mcp__claude-in-chrome__list_connected_browsers,mcp__claude-in-chrome__switch_browser", args[args.index("--disallowedTools") + 1],
        )
        self.assertNotIn("--tools", args)
        self.assertEqual("120", args[args.index("--max-turns") + 1])
        self.assertTrue(asked["prompt"].endswith("The browser's deviceId: a-made-up-device"))

    def test_a_browser_job_never_starts_without_this_pcs_own_browser(self):
        # With no browser chosen, or Chrome shut and not to be started, the only browser a job could reach is somebody else's (D-199).
        for config, why, tried in (({}, worker.NO_BROWSER, 0), ({"chrome_device": "a-made-up-device"}, worker.BROWSER_SHUT, 1)):
            self.opened.clear()
            self.browser(False)
            self.server.jobs.append(dict(JOB, kind="school-mail", chrome=True, maxTurns=120))
            made = self.made(**config)
            made.step()
            made.job.join()
            self.assertEqual(why, self.server.answers[-1][1]["why"])
            self.assertFalse(self.server.answers[-1][1]["ok"])
            self.assertFalse(Path(self.record).exists())
            # Chrome is started only for a browser that's been chosen, and with no profile chosen in none.
            self.assertEqual([""] * tried, self.opened)
        # A job with no browser isn't held by either.
        self.server.jobs.append(dict(JOB))
        made = self.made()
        made.step()
        made.job.join()
        self.assertTrue(self.server.answers[-1][1]["ok"])

    def test_an_answer_in_the_results_text_is_taken_and_a_failure_says_why_without_the_jobs_words(self):
        os.environ["FAKE_CLAUDE_MODE"] = "text"
        self.assertEqual((True, '{"body": "Yes."}', ""), worker.run_job(JOB, {}))
        os.environ["FAKE_CLAUDE_MODE"] = "turns"
        self.assertEqual((False, "", "Claude Code: error_max_turns"), worker.run_job(JOB, {}))
        os.environ["FAKE_CLAUDE_MODE"] = "prose"
        self.assertEqual((False, "", "Claude Code's answer wasn't in the job's shape"), worker.run_job(JOB, {}))
        os.environ["FAKE_CLAUDE_MODE"] = "crash"
        self.assertEqual((False, "", "Claude Code gave no result (exit 3)"), worker.run_job(JOB, {}))
        os.environ["DECRASTINATION_CLAUDE"] = json.dumps([str(Path(self.folder.name) / "no-such-program")])
        self.assertEqual((False, "", "Claude Code couldn't be started"), worker.run_job(JOB, {}))
        # A failed job is still answered, so the server tries it again or gives it up.
        self.server.jobs.append(dict(JOB))
        made = self.made()
        made.step()
        made.job.join()
        self.assertEqual({"ok": False, "answer": "", "why": "Claude Code couldn't be started", "ended": True}, {k: v for k, v in self.server.answers[0][1].items() if k != "seconds"})

    def test_paused_it_isnt_there_so_the_server_doesnt_wait_for_it(self):
        made = self.made()
        made.paused = True
        self.server.jobs.append(dict(JOB))
        made.step()
        self.assertIsNone(made.job)
        self.assertEqual([], self.server.polls)
        self.assertEqual(worker.PAUSED, self.shown[-1][0])
        made.paused = False
        made.step()
        made.job.join()
        self.assertEqual([{"busy": False}], self.server.polls)
        self.assertEqual(1, len(self.server.answers))

    def test_a_server_out_of_reach_is_tried_again_sooner_and_one_that_forgot_it_stops_the_loop(self):
        gone = worker.Worker(worker.Server("http://127.0.0.1:9", "the-token"), {}, show=lambda state, text: self.shown.append((state, text)), sleep=lambda seconds: None)
        self.assertEqual(worker.RETRY_SECONDS, gone.step())
        self.assertEqual(worker.OFFLINE, self.shown[-1][0])
        self.server.status = 500
        self.assertEqual(worker.RETRY_SECONDS, self.made().step())
        self.server.status = 401
        revoked = self.made()
        revoked.step()
        self.assertTrue(revoked.stop.is_set())
        self.assertEqual(worker.UNPAIRED, self.shown[-1][0])


if __name__ == "__main__":
    unittest.main()
