"""Run with python -m unittest discover -s scripts -p test_claude_stub.py."""

import contextlib
import http.client
import io
import json
import threading
import unittest
from http.server import HTTPServer

from claude_stub import StandIn


class StubTest(unittest.TestCase):
    def test_returns_an_empty_object_and_logs_only_the_size(self):
        log = io.StringIO()
        with HTTPServer(("127.0.0.1", 0), StandIn) as server, contextlib.redirect_stdout(log):
            server.timeout = 5
            thread = threading.Thread(target=server.handle_request)
            thread.start()
            client = http.client.HTTPConnection(*server.server_address, timeout=5)
            try:
                body = b'{"text":"synthetic"}'
                client.request("POST", "/v1/messages?private=example", body, {"X-Test": "example"})
                response = client.getresponse()
                self.assertEqual(200, response.status)
                self.assertEqual("{}", json.loads(response.read())["content"][0]["text"])
                self.assertEqual(f"POST {len(body)} bytes", log.getvalue().strip())
            finally:
                client.close()
                thread.join()


if __name__ == "__main__":
    unittest.main()
