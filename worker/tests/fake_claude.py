"""Claude Code, faked for the worker's tests: prints a result as `claude -p --output-format json` does, and keeps what it was asked."""

import json
import os
import sys

args = sys.argv[1:]
record = os.environ["FAKE_CLAUDE_RECORD"]
system = open(args[args.index("--system-prompt-file") + 1], encoding="utf-8").read()
with open(record, "w", encoding="utf-8") as out:
    json.dump({"args": args, "prompt": sys.stdin.read(), "system": system, "cwd": os.getcwd(), "keys": sorted(k for k in os.environ if k.startswith("ANTHROPIC_"))}, out)
mode = os.environ.get("FAKE_CLAUDE_MODE", "structured")
if mode == "slow":
    # A job that runs on till it's stopped.
    import time
    time.sleep(60)
if mode == "structured":
    print(json.dumps({"type": "result", "subtype": "success", "is_error": False, "result": "done", "structured_output": {"body": "Yes."}}))
elif mode == "text":
    print(json.dumps({"type": "result", "subtype": "success", "is_error": False, "result": ' {"body": "Yes."} '}))
elif mode == "turns":
    print(json.dumps({"type": "result", "subtype": "error_max_turns", "is_error": True, "result": "the secret text of the job"}))
elif mode == "prose":
    print(json.dumps({"type": "result", "subtype": "success", "is_error": False, "result": "Here you go"}))
else:
    sys.exit(3)
