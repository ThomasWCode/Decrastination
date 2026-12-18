"""A stand-in for Anthropic's Messages API on the PC, for the phone's plumbing check (`ai-check`, free).

    python scripts/claude_stub.py [port]          # 8089 by default
    adb reverse tcp:8089 tcp:8089
    adb shell am start -n com.thomaswcode.decrastination/.debug.Command --es cmd ai-check --es base http://127.0.0.1:8089

Every POST gets a small message whose text is an empty JSON object. This checks transport.
The phone reports which readers ran and which were skipped. Task readers need a matching task.
Reply, Mail, Draft and LookRound are outside this check. No response schema is validated here.
The stub prints request sizes only. Stop it with Ctrl+C and remove the adb reverse mapping.
"""
import json
import sys
from http.server import BaseHTTPRequestHandler, HTTPServer

ANSWER = {
    "id": "msg_stand_in",
    "type": "message",
    "role": "assistant",
    "model": "claude-opus-5-5",
    "content": [{"type": "text", "text": "{}"}],
    "stop_reason": "end_turn",
    "stop_sequence": None,
    "usage": {"input_tokens": 1, "output_tokens": 1},
}


class StandIn(BaseHTTPRequestHandler):
    def do_POST(self):
        size = int(self.headers.get("Content-Length") or 0)
        self.received = len(self.rfile.read(size))
        body = json.dumps(ANSWER).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, format, *args):
        print(f"{self.command} {getattr(self, 'received', 0)} bytes", flush=True)


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8089
    print(f"A stand-in for the Messages API on http://127.0.0.1:{port}", flush=True)
    HTTPServer(("127.0.0.1", port), StandIn).serve_forever()
