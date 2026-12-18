"""Check a PR's committed reading goldens, including additions and removals, without calling the API."""
import re
import subprocess
import sys


GOLDENS = "engine/src/test/resources/prompts"
PROMPTS = "engine/src/main/kotlin/com/thomaswcode/decrastination/enrich/ReadingPrompts.kt"


def git(*args):
    return subprocess.check_output(["git", *args], encoding="utf-8")


def version(ref):
    source = git("show", f"{ref}:{PROMPTS}")
    match = re.search(r"^\s*const val VERSION = (\d+)\s*$", source, re.MULTILINE)
    if not match:
        raise SystemExit(f"Could not read ReadingPrompts.VERSION at {ref}")
    return int(match[1])


def check(base):
    changed = git("diff", "--name-only", "--no-renames", base, "HEAD", "--", f"{GOLDENS}/enrich-*", f"{GOLDENS}/profile.txt")
    if changed and version("HEAD") <= version(base):
        raise SystemExit(f"Raise ReadingPrompts.VERSION for these changed reading goldens:\n{changed}")


if __name__ == "__main__":
    check(sys.argv[1])
