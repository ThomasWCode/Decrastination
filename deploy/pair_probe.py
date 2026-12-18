"""A published pair in a disposable Docker network, or the real server's version before starting the public website."""

import ipaddress
import json
import re
import sys
import time
from http.client import HTTPConnection, HTTPException
from http.cookies import SimpleCookie


def probe(host, port, version, preview):
    def request(path, method="GET", cookie=None):
        connection = HTTPConnection(host, port, timeout=5)
        try:
            connection.request(method, path, headers={"Cookie": cookie} if cookie else {})
            response = connection.getresponse()
            if response.status != 200:
                raise ValueError(f"{path} failed with status {response.status}")
            # Caddy can fall back to index.html with status 200 for a missing asset.
            if path.endswith(".js") and response.headers.get_content_type() not in {"application/javascript", "text/javascript"}:
                raise ValueError("Website script has the wrong content type")
            return response.read(), response.getheader("Set-Cookie")
        finally:
            connection.close()

    deadline = time.monotonic() + 60
    while True:
        try:
            info = json.loads(request("/api/version")[0])
            break
        except (OSError, HTTPException, ValueError):
            if time.monotonic() >= deadline:
                raise
            time.sleep(1)
    if info.get("version") != version or not isinstance(info.get("protocol"), int) or info["protocol"] < 1:
        raise ValueError("Invalid server identity")
    if not preview:
        return
    page = request("/")[0]
    script = re.search(rb'src="(/assets/[^"]+\.js)"', page)
    if not script or b'id="root"' not in page or not request(script[1].decode())[0]:
        raise ValueError("Missing website assets")
    # This endpoint only exists in test mode. The session and all data die with the disposable server.
    # Ktor also sends its X-Enc cookie attribute. Only the first name/value pair goes back to the server.
    cookie = SimpleCookie(request("/api/test/signin", "POST")[1].partition(";")[0])["session"].value
    work = json.loads(request("/api/views/work", cookie="session=" + cookie)[0])
    if not isinstance(work.get("byDue"), list) or not isinstance(work.get("canChange"), bool):
        raise ValueError("Missing Work view")


if __name__ == "__main__":
    _, mode, address, expected = sys.argv
    if mode not in {"preview", "server"} or not ipaddress.ip_address(address).is_private:
        sys.exit("Expected a private container address")
    try:
        probe(address, 80 if mode == "preview" else 8080, expected, mode == "preview")
    except Exception as failed:
        sys.exit("Release check failed: " + type(failed).__name__)
