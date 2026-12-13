#!/usr/bin/env python3
"""Private loopback-only BOOM log relay. Terminate TLS at a trusted private reverse proxy."""
import argparse
import hashlib
import hmac
import http.server
import os
from pathlib import Path
import secrets
import sqlite3
import sys
import time

MAX_BYTES = 160_000

def store(db, digest, payload):
    with sqlite3.connect(db, timeout=10) as conn:
        conn.execute("PRAGMA synchronous=FULL")
        conn.execute("CREATE TABLE IF NOT EXISTS batches (digest TEXT PRIMARY KEY, received INTEGER NOT NULL, payload BLOB NOT NULL)")
        conn.execute("INSERT OR IGNORE INTO batches VALUES (?, ?, ?)", (digest, int(time.time()), payload))
        stored = conn.execute("SELECT payload FROM batches WHERE digest=?", (digest,)).fetchone()
        if stored is None or stored[0] != payload:
            raise ValueError("digest conflict")
        conn.commit()  # acknowledge only after commit
    return ("BOOM_STORED_V1 " + digest + "\n").encode("ascii")

def make_handler(db, token):
    class Handler(http.server.BaseHTTPRequestHandler):
        def log_message(self, *_):
            pass  # no credentials, IP addresses or body in stdout
        def reply(self, code, body=b""):
            self.send_response(code)
            self.send_header("Content-Type", "text/plain; charset=utf-8")
            self.send_header("Cache-Control", "no-store")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        def do_POST(self):
            self.connection.settimeout(12)
            if self.path != "/v1/batches":
                return self.reply(404)
            auth = self.headers.get("Authorization", "")
            if not hmac.compare_digest(auth.encode(), ("Bearer " + token).encode()):
                return self.reply(401)
            try:
                n = int(self.headers.get("Content-Length", "0"))
                if not 0 < n <= MAX_BYTES or self.headers.get("Transfer-Encoding"):
                    return self.reply(413)
                payload = self.rfile.read(n)
                digest = hashlib.sha256(payload).hexdigest()
                if len(payload) != n or not hmac.compare_digest(digest, self.headers.get("X-BOOM-Batch", "")):
                    return self.reply(400)
                if not payload.startswith(b"BOOM_BATTERY_LOG_V1\n"):
                    return self.reply(400)
                payload.decode("utf-8")
                ack = store(db, digest, payload)
            except (ValueError, UnicodeError):
                return self.reply(400)
            except (OSError, sqlite3.Error):
                return self.reply(503)
            self.reply(200, ack)
    return Handler

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("action", choices=["serve", "pair", "export"])
    parser.add_argument("--directory", default=str(Path.home()/".boom-battery-relay"))
    parser.add_argument("--port", type=int, default=8765)
    parser.add_argument("--url", help="Private HTTPS endpoint, ending /v1/batches")
    parser.add_argument("--since", type=int, default=0, help="Export batches received since Unix time")
    args = parser.parse_args()
    os.umask(0o077)
    directory = Path(args.directory)
    directory.mkdir(mode=0o700, parents=True, exist_ok=True)
    token_path = directory/"token"
    db = directory/"inbox.sqlite3"
    if args.action == "export":
        if db.exists():
            with sqlite3.connect(db) as conn:
                for digest, received, payload in conn.execute("SELECT digest,received,payload FROM batches WHERE received>=? ORDER BY received,digest", (args.since,)):
                    print("BOOM_RELAY_BATCH", digest, received)
                    print(payload.decode("utf-8"))
        return
    if not token_path.exists():
        try:
            with token_path.open("x") as f:
                f.write(secrets.token_urlsafe(36))
        except FileExistsError:
            pass
    token = token_path.read_text().strip()
    if args.action == "pair":
        if not args.url or not args.url.startswith("https://") or not args.url.endswith("/v1/batches"):
            parser.error("--url requires an HTTPS /v1/batches endpoint")
        print(args.url)
        print(token)
        return
    server = http.server.ThreadingHTTPServer(("127.0.0.1", args.port), make_handler(db, token))
    print("Private BOOM relay listening on loopback port", args.port, flush=True)
    server.serve_forever()

if __name__ == "__main__":
    main()
