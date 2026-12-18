"""Exercise the PC's phone checks with a stand-in device, never the attached phone."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


SCRIPTS = Path(__file__).resolve().parent


class PhoneChecks(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)

    def test_calendar(self):
        bash = Path(os.environ.get("ProgramFiles", "/")) / "Git/bin/bash.exe" if os.name == "nt" else "bash"
        stub = """
adb() {
  case "$*" in
    get-state) echo device ;;
    'shell dumpsys package '*) echo versionName=1 ;;
    'shell settings get secure enabled_accessibility_services') echo com.thomaswcode.decrastination/.block.FocusService ;;
    'shell dumpsys accessibility') echo 'Bound services: Service[id=com.thomaswcode.decrastination/.block.FocusService, ]' ;;
    *'cat files/settings.json') printf '%s' "$SETTINGS_TEST"; return "$STATUS_TEST" ;;
    'shell content query '*) echo "$*" > query; echo 'No result found.' ;;
    *'if [ ! -e files/crashes ]'*) echo NONE ;;
    *'ls -l files/*.json') echo 'a b c d 42 files/settings.json' ;;
  esac
}
source "$1"
"""
        cases = [
            ('{"calendarWriteId":17}', 0, "query"),
            ('{ "calendarWriteId" : 17 }', 0, "query"),
            ('{"calendarWriteId":null}', 0, "unset"),
            ('{}', 0, "unset"),
            ('{"calendarWriteId":17', 0, "failed"),
            ('{"calendarWriteId":true}', 0, "failed"),
            ('{"calendarWriteId":"17"}', 0, "failed"),
            ('[]', 0, "failed"),
            ('{}', 1, "failed"),
        ]
        for settings, status, expected in cases:
            with self.subTest(settings=settings, status=status):
                query = self.root / "query"
                query.unlink(missing_ok=True)
                result = subprocess.run(
                    [bash, "-c", stub, "test", (SCRIPTS / "phone-check.sh").as_posix()],
                    cwd=self.root, capture_output=True, text=True,
                    env=dict(os.environ, SETTINGS_TEST=settings, STATUS_TEST=str(status)),
                )
                self.assertEqual(result.returncode, int(expected == "failed"), result.stdout + result.stderr)
                self.assertEqual(query.exists(), expected == "query")
                if query.exists():
                    self.assertIn("calendar_id=17 AND", query.read_text())
                self.assertEqual("no calendar written to" in result.stdout, expected == "unset")
                self.assertEqual("CAN'T READ THE SETTINGS" in result.stdout, expected == "failed")
        result = subprocess.run(
            [bash, "-c", "python() { return 1; }; python3() { return 1; }; " + stub,
             "test", (SCRIPTS / "phone-check.sh").as_posix()],
            cwd=self.root, capture_output=True, text=True,
        )
        self.assertEqual(result.returncode, 1)
        self.assertIn("CAN'T RUN PYTHON", result.stdout)

    @unittest.skipUnless(os.name == "nt", "Windows widget capture")
    def test_publish_only_after_verification(self):
        tools = self.root / "Android/Sdk/build-tools/36"
        tools.mkdir(parents=True)
        (tools / "apksigner.bat").write_text("@exit /b 7\n")
        (self.root / "scripts").mkdir()
        shutil.copy(SCRIPTS / "pull_teams_state.ps1", self.root / "scripts")
        out = self.root / "private/teams_widget_state.json"
        out.parent.mkdir()
        out.write_bytes(b"previous")
        stub = """
function adb {
    $global:LASTEXITCODE = 0
    if ($args[1] -eq "run-as") { '{"assignments":[],"lastSuccessAt":1}' }
    if ($args[1] -eq "pm") { 'package:widget.apk' }
}
./scripts/pull_teams_state.ps1
"""
        result = subprocess.run(
            ["powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-Command", stub],
            cwd=self.root, capture_output=True, text=True,
            env=dict(os.environ, LOCALAPPDATA=str(self.root), TEMP=str(self.root)),
        )
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("apksigner failed", result.stderr)
        self.assertEqual(out.read_bytes(), b"previous")
        fingerprint = "ab" * 32
        (tools / "apksigner.bat").write_text("@echo SHA-256 digest: " + fingerprint + "\n@exit /b 0\n")
        # Use the same stub certificate for the local signing check, without a keystore.
        script = self.root / "scripts/pull_teams_state.ps1"
        source = script.read_text()
        key = next(line for line in source.splitlines() if line.startswith("$keytool = "))
        script.write_text(source.replace(key, "$keytool = { $global:LASTEXITCODE = 0; 'SHA256: " + fingerprint + "' }"))
        result = subprocess.run(
            result.args, cwd=self.root, capture_output=True, text=True,
            env=dict(os.environ, LOCALAPPDATA=str(self.root), TEMP=str(self.root)),
        )
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(out.read_bytes(), b'{"assignments":[],"lastSuccessAt":1}')


if __name__ == "__main__":
    unittest.main()
