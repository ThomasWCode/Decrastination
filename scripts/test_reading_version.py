"""Exercise the committed golden check on a private, disposable branch with no remote."""
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

from check_reading_version import GOLDENS, PROMPTS


class ReadingVersion(unittest.TestCase):
    def test_changed_new_and_removed_goldens(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)

            def git(*args):
                return subprocess.check_output(["git", *args], cwd=root, text=True).strip()

            def commit(path, text):
                file = root / path
                file.parent.mkdir(parents=True, exist_ok=True)
                if text is None:
                    file.unlink()
                else:
                    file.write_text(text, encoding="utf-8")
                git("add", "--", path)
                git("-c", "commit.gpgsign=false", "commit", "-qm", "Test input")

            def check(base, expected):
                result = subprocess.run([sys.executable, Path(__file__).with_name("check_reading_version.py").resolve(), base],
                                        capture_output=True, text=True, cwd=root)
                self.assertEqual(result.returncode, expected, result.stderr)
                if expected:
                    self.assertIn("Raise ReadingPrompts.VERSION", result.stderr)

            git("init", "-q", "-b", "test")
            git("config", "user.name", "Test")
            git("config", "user.email", "test.invalid")
            commit(PROMPTS, "const val VERSION = 1")
            commit(f"{GOLDENS}/profile.txt", "initial")
            base = git("rev-parse", "HEAD")
            commit(f"{GOLDENS}/profile-felix.txt", "unrelated")
            check(base, 0)
            commit(f"{GOLDENS}/profile.txt", "changed")
            check(base, 1)
            commit(PROMPTS, "const val VERSION = 2")
            check(base, 0)
            base = git("rev-parse", "HEAD")
            commit(f"{GOLDENS}/enrich-new.txt", "new")
            check(base, 1)
            base = git("rev-parse", "HEAD")
            commit(f"{GOLDENS}/enrich-new.txt", None)
            check(base, 1)


if __name__ == "__main__":
    unittest.main()
