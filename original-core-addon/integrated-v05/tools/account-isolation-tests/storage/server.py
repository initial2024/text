#!/usr/bin/env python3
"""One ephemeral, IPv4 loopback-only fixture. No file serving or request logs."""
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from secrets import token_hex
from threading import Lock

ASSETS = Path(__file__).resolve().parent
ROLES = ("A", "B", "G")


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def reply(self, data="", status=200, mime="text/plain", cache="no-store", cookie=None):
        payload = data.encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", mime + "; charset=utf-8")
        self.send_header("Content-Length", str(len(payload)))
        self.send_header("Cache-Control", cache)
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Referrer-Policy", "same-origin")
        ancestors = "self" if self.path == self.server.prefix + "worker/control" else "none"
        self.send_header("Content-Security-Policy", "default-src 'none'; script-src 'self'; "
                         "style-src 'self'; worker-src 'self'; connect-src 'self'; "
                         f"base-uri 'none'; form-action 'none'; frame-src 'self'; frame-ancestors '{ancestors}'")
        if cookie:
            self.send_header("Set-Cookie", cookie)
        self.end_headers()
        self.wfile.write(payload)

    def do_GET(self):
        self.serve_fixture(False)

    def do_POST(self):
        self.serve_fixture(True)

    def serve_fixture(self, post):
        lab = self.server
        if (self.headers.get_all("Host") != [lab.authority]
                or self.headers.get("Origin", lab.origin) != lab.origin
                or self.headers.get("Sec-Fetch-Site", "none") not in {"none", "same-origin"}
                or not self.path.startswith(lab.prefix)):
            return self.reply(status=403)
        path = self.path[len(lab.prefix):]
        key = "probe_" + lab.run_id
        if post:
            role = self.headers.get("X-Probe-Seed")
            if (self.headers.get("Origin") != lab.origin or path != "cookie"
                    or role not in ROLES or self.headers.get("Content-Length") != "0"):
                return self.reply(status=403)
            return self.reply("ok", cookie=f"{key}={role}; Path={lab.prefix}cookie; "
                              "HttpOnly; SameSite=Strict; Max-Age=86400")
        if path == "cookie":
            # Only return a fixed label for this run. Never echo a header.
            for item in self.headers.get("Cookie", "").split(";"):
                name, _, value = item.strip().partition("=")
                if name == key:
                    return self.reply(value if value in ROLES else "invalid")
            return self.reply("empty")
        if path == "worker/control":
            return self.reply("<!doctype html><title>Control</title>", mime="text/html")
        if path == "count":
            with lab.lock:
                count = lab.http_count
            return self.reply(str(count))
        if path == "http-item":
            with lab.lock:
                lab.http_count += 1
            # Deliberately identical URL without Vary across all roles. A read
            # that reaches the server can never return an existing marker.
            role = self.headers.get("X-Probe-Seed")
            if role in ROLES:
                return self.reply(role, cache="private, max-age=86400, immutable" if lab.cacheable else "no-store")
            return self.reply("empty")
        if path in ("", "probe.js", "screen.css"):
            mime = {"": "text/html", "probe.js": "text/javascript", "screen.css": "text/css"}[path]
            return self.reply((ASSETS / (path or "index.html")).read_text(encoding="utf8"), mime=mime)
        if path in ["worker.js?" + role for role in ROLES]:
            return self.reply((ASSETS / "worker.js").read_text(encoding="utf8"), mime="text/javascript")
        return self.reply(status=404)


class Lab(ThreadingHTTPServer):
    def __init__(self):
        super().__init__(("127.0.0.1", 0), Handler)
        self.lock = Lock()
        self.http_count = 0
        self.cacheable = True
        self.run_id = token_hex(12)
        self.prefix = f"/lab/{self.run_id}/"
        self.authority = f"127.0.0.1:{self.server_port}"
        self.origin = "http://" + self.authority
        self.url = self.origin + self.prefix

    def handle_error(self, request, client_address):
        # Closing the test page may disconnect an outstanding local fetch.
        pass


if __name__ == "__main__":
    with Lab() as lab:
        print("Open only in disposable test profiles. Keep this process running.", flush=True)
        print(lab.url, flush=True)
        try:
            lab.serve_forever()
        except KeyboardInterrupt:
            pass
