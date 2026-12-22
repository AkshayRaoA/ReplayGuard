"""Independent, read-only synthetic library API written in Python.

Two isolated processes run the same contract. The candidate can deliberately
substitute one availability field to demonstrate regression detection.
No real library data or external network is required.
"""
import json
import os
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlsplit

VARIANT = os.environ.get("LIBRARY_VARIANT", "clean")
if VARIANT not in {"clean", "availability-regression"}:
    raise ValueError("Invalid library variant")

BOOK = {"id": "BK001", "title": "Practical Distributed Systems", "category": "engineering"}

class LibraryServer(ThreadingHTTPServer):
    # Accommodate bounded replay bursts without dropping new connections.
    request_queue_size = 128


class LibraryHandler(BaseHTTPRequestHandler):
    # Reuse TCP connections for sequential requests on each client connection.
    protocol_version = "HTTP/1.1"
    disable_nagle_algorithm = True
    timeout = 30

    def respond(self, status, body):
        raw = json.dumps(body, separators=(",", ":")).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def do_GET(self):
        path = urlsplit(self.path).path
        if path == "/health":
            self.respond(200, {"status": "UP"})
        elif path == "/api/v1/catalog":
            self.respond(200, {"books": [BOOK], "total": 1})
        elif path == "/api/v1/catalog/BK001":
            self.respond(200, BOOK)
        elif path == "/api/v1/availability/BK001":
            self.respond(200, {"bookId": "BK001", "availableCopies": 0 if VARIANT == "availability-regression" else 4})
        elif path == "/api/v1/security-probe":
            # Return presence only; never echo the credential.
            self.respond(200, {"controlKeyForwarded": self.headers.get("X-ReplayGuard-Key") is not None})
        else:
            self.respond(404, {"error": "BOOK_NOT_FOUND"})

    def log_message(self, format, *args):
        # Do not log request URLs or query strings.
        pass

if __name__ == "__main__":
    LibraryServer(("0.0.0.0", 8080), LibraryHandler).serve_forever()
