"""Run the Kotlin and browser checks together. Install web dependencies once first, or use --install on CI."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import os
from pathlib import Path
import subprocess
import time

ROOT = Path(__file__).resolve().parents[1]
WEB = ROOT / "web"
GRADLE = str(ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew"))
NPM = "npm.cmd" if os.name == "nt" else "npm"
NPX = "npx.cmd" if os.name == "nt" else "npx"


def run(*command, cwd=ROOT):
    start = time.monotonic()
    subprocess.run(command, cwd=cwd, check=True)
    print(f"{' '.join(command[1:])} passed in {time.monotonic() - start:.1f}s", flush=True)


def browser(install, jar):
    if install:
        run(NPM, "ci", cwd=WEB)
        run(NPX, "playwright", "install", "--with-deps", "--only-shell", "chromium", cwd=WEB)
    for target in ("lint", "test:unit", "build"):
        run(NPM, "run", target, cwd=WEB)
    # A previous build's JAR can still exist when this build failed.
    jar.result()
    run(NPM, "run", "test:e2e", cwd=WEB)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--install", action="store_true", help="Run npm ci and install Chromium with its OS dependencies")
    parser.add_argument("--website-only", action="store_true", help="Only build the JAR and check the website")
    parser.add_argument("--max-workers", type=int, help="Limit Gradle workers on a shared machine")
    args = parser.parse_args()
    flags = ["--console=plain"]
    if args.max_workers:
        flags.append(f"--max-workers={args.max_workers}")
    # Only one Gradle invocation at a time. Each database belongs to just one Playwright project.
    with ThreadPoolExecutor(max_workers=2) as pool:
        jar = pool.submit(run, GRADLE, ":server:buildFatJar", *flags)
        web = pool.submit(browser, args.install, jar)
        jar.result()
        if not args.website_only:
            run(GRADLE, "testDebugUnitTest", "lintDebug", "assembleDebug", *flags)
        web.result()


if __name__ == "__main__":
    main()
