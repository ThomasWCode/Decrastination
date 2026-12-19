"""The release check against a server with synthetic state, no Docker or registry required."""

import http.server
import threading
import unittest

from pair_probe import probe


class Site(http.server.BaseHTTPRequestHandler):
    def reply(self, text, cookie=False, kind="application/json"):
        self.send_response(200)
        self.send_header("Content-Type", kind)
        if cookie:
            self.send_header("Set-Cookie", "session=test; Path=/; X-Enc=RAW")
        self.end_headers()
        self.wfile.write(text.encode())

    def do_GET(self):
        if self.path == "/api/version":
            self.reply('{"version":"1.2.3","protocol":1}')
        elif self.path == "/" or (self.path == "/assets/index-build.js" and self.server.missing):
            self.reply('<div id="root"></div><script src="/assets/index-build.js"></script>', kind="text/html")
        elif self.path == "/assets/index-build.js":
            self.reply("example", kind="text/javascript; charset=UTF-8")
        elif self.path == "/api/views/work" and self.headers.get("Cookie") == "session=test":
            self.reply(self.server.view)
        else:
            self.send_error(404)

    def do_POST(self):
        if self.path == "/api/test/signin":
            self.reply("{}", cookie=True)
        else:
            self.send_error(404)

    def log_message(self, *_):
        pass


class PairProbeTest(unittest.TestCase):
    def test_real_version_and_disposable_view(self):
        with http.server.HTTPServer(("127.0.0.1", 0), Site) as server:
            thread = threading.Thread(target=server.serve_forever)
            thread.start()
            try:
                server.view = '{"byDue":[],"canChange":false}'
                server.missing = False
                probe(*server.server_address, "1.2.3", True)
                server.missing = True
                with self.assertRaisesRegex(ValueError, "content type"):
                    probe(*server.server_address, "1.2.3", True)
                server.missing = False
                server.view = "{}"
                probe(*server.server_address, "1.2.3", False)
                with self.assertRaises(ValueError):
                    probe(*server.server_address, "1.2.3", True)
                with self.assertRaises(ValueError):
                    probe(*server.server_address, "1.2.4", False)
            finally:
                server.shutdown()
                thread.join()


if __name__ == "__main__":
    unittest.main()
