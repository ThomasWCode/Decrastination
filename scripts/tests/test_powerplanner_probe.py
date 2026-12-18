"""Synthetic Power Planner responses. No connection or credentials needed."""

from contextlib import redirect_stdout
from datetime import date
from io import StringIO
import os
import unittest
from unittest.mock import patch

from scripts import powerplanner_probe as probe


class ProbeTest(unittest.TestCase):
    def check_run(self, selected, items, *options):
        transcript = StringIO()
        answers = [{"AccountId": 1, "Session": "local"}, selected, {"MegaItems": items}]
        login = {"DECRASTINATION_PP_USERNAME": "mock", "DECRASTINATION_PP_PASSWORD": "mock"}
        with patch.dict(os.environ, login, clear=True), patch.object(probe, "post", side_effect=answers) as post:
            with patch.object(probe.sys, "argv", ["probe", *options]), redirect_stdout(transcript):
                with self.assertRaises(SystemExit) as exit_code:
                    probe.main()
        self.assertEqual(2, exit_code.exception.code)
        return post.call_count, transcript.getvalue()

    def test_default_stops_before_discovery_and_discovery_never_proves_a_read(self):
        alternate = {"Identifier": "s"}
        count, text = self.check_run(alternate, [])
        self.assertEqual(2, count)
        self.assertIn("No valid SelectedSemesterId", text)
        count, text = self.check_run(alternate, [], "--discover")
        self.assertEqual(3, count)
        self.assertIn("Discovery only", text)
        count, text = self.check_run({"SelectedSemesterId": "s"}, [{"Identifier": "i", "Date": "2026-10-15-broken"}])
        self.assertIn("No agenda was produced", text)

    def test_only_discovery_may_try_alternate_semester_fields(self):
        self.assertEqual("s", probe.selected_semester({"SelectedSemesterId": "s"}))
        for name in ("SemesterIdentifier", "Identifier"):
            self.assertIsNone(probe.selected_semester({name: "s"}))
            self.assertEqual("s", probe.selected_semester({name: "s"}, discover=True))
        self.assertIsNone(probe.selected_semester({"SelectedSemesterId": 12}))
        self.assertIsNone(probe.selected_semester({"SelectedSemesterId": "s", "Error": ""}))

    def test_malformed_dates_do_not_pass_as_an_agenda(self):
        for value in ("2026-10-21", "2026-10-21T99:00:00", "2026-02-29T00:00", "2026-10-21T00:00+01:00", ""):
            with self.assertRaises(ValueError, msg=value):
                probe.on_agenda({"Date": value, "MegaItemType": 0}, date(2026, 10, 15))
        with self.assertRaises(ValueError):
            probe.on_agenda({"Date": "2026-10-21T10:00", "MegaItemType": 1, "EndTime": "bad"}, date(2026, 10, 15))

    def test_local_time_keeps_the_option_and_the_app_agenda_day(self):
        day = date(2026, 10, 15)
        item = {"MegaItemType": 0, "Date": "2026-10-15T09:10:04.123456789Z", "PercentComplete": 1}
        self.assertTrue(probe.on_agenda(item, day))
        self.assertFalse(probe.on_agenda(item, date(2026, 10, 16)))
        self.assertEqual("custom time", probe.time_option(item, "s"))
        self.assertTrue(probe.on_agenda({"MegaItemType": 0}, day))
