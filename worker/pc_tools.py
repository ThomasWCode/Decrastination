"""The tools a job on your PC has beside Claude Code's own (D-190, D-191): a stdio MCP server Claude Code starts for the job, each
call passed on to the worker over localhost, with the job's own secret, and its answer passed back.

    approve      Claude Code's permission prompt (--permission-prompt-tool): what the worker's hook said to ask, put to you.
    upload_file  a file of this PC's sent to Files, for you to download.
    fetch_file   a file in Files saved on this PC.

It holds no token of the worker's: what it can do is what the job can, through the worker.
"""

import json
import os
import sys
import threading
import urllib.request

RELAY = os.environ.get("DECRASTINATION_RELAY", "")
SECRET = os.environ.get("DECRASTINATION_RELAY_SECRET", "")

TOOLS = [
    {
        "name": "approve",
        "description": "Decides whether a step of the job may run: asks the owner on their phone.",
        "inputSchema": {"type": "object", "properties": {"tool_name": {"type": "string"}, "input": {"type": "object"}, "tool_use_id": {"type": "string"}}, "required": ["tool_name", "input"]},
    },
    {
        "name": "upload_file",
        "description": "Sends a file on this PC to the owner's Files, for them to download on their phone. Give its full path.",
        "inputSchema": {"type": "object", "properties": {"path": {"type": "string", "description": "The file's full path on this PC"}}, "required": ["path"]},
    },
    {
        "name": "fetch_file",
        "description": "Saves a file from the owner's Files on this PC: its id in Files, and the full path to save it to.",
        "inputSchema": {"type": "object", "properties": {"id": {"type": "string", "description": "The file's id in Files"}, "path": {"type": "string", "description": "The full path to save it to"}}, "required": ["id", "path"]},
    },
]

ROUTES = {"approve": "/approve", "upload_file": "/upload", "fetch_file": "/fetch"}

_writing = threading.Lock()


def relay(tool: str, args: dict) -> str:
    """[tool]'s call passed to the worker: its answer's text. Waits as long as an ask can, and a little more."""
    request = urllib.request.Request(RELAY + ROUTES[tool], data=json.dumps({"secret": SECRET, "args": args}).encode(), method="POST")
    request.add_header("Content-Type", "application/json")
    try:
        with urllib.request.urlopen(request, timeout=420) as answer:
            return str(json.loads(answer.read()).get("text", ""))
    except Exception as failed:
        if tool == "approve":
            return json.dumps({"behavior": "deny", "message": "The owner couldn't be asked, so it isn't done."})
        return "It failed: " + type(failed).__name__


def send(message: dict) -> None:
    with _writing:
        sys.stdout.write(json.dumps(message) + "\n")
        sys.stdout.flush()


def call(message: dict) -> None:
    """One tool's call answered: on a thread of its own, as an ask can wait minutes and another step's mustn't wait behind it."""
    params = message.get("params") or {}
    name = params.get("name")
    if name not in ROUTES:
        send({"jsonrpc": "2.0", "id": message["id"], "error": {"code": -32602, "message": "No such tool"}})
        return
    text = relay(name, params.get("arguments") or {})
    send({"jsonrpc": "2.0", "id": message["id"], "result": {"content": [{"type": "text", "text": text}]}})


def main() -> None:
    for raw in sys.stdin:
        raw = raw.strip()
        if not raw:
            continue
        try:
            message = json.loads(raw)
        except ValueError:
            continue
        method = message.get("method")
        if "id" not in message:
            continue  # A notification: nothing's answered.
        if method == "initialize":
            version = (message.get("params") or {}).get("protocolVersion", "2025-06-18")
            send({"jsonrpc": "2.0", "id": message["id"], "result": {"protocolVersion": version, "capabilities": {"tools": {}}, "serverInfo": {"name": "decrastination-pc", "version": "1"}}})
        elif method == "tools/list":
            send({"jsonrpc": "2.0", "id": message["id"], "result": {"tools": TOOLS}})
        elif method == "tools/call":
            threading.Thread(target=call, args=(message,), daemon=True).start()
        else:
            send({"jsonrpc": "2.0", "id": message["id"], "result": {}})


if __name__ == "__main__":
    main()
