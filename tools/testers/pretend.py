#!/usr/bin/env python3
"""A pretend add-on with invented titles and one short film. It notes what the app asks for.

What was asked is how the testers know that a search or a film really worked, the same way on every system.

    python3 pretend.py [PORT]
"""
import json
import pathlib
import socket
import struct
import sys
import threading
import zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import unquote

FILM = pathlib.Path(__file__).with_name("film.mp4")
TITLES = {
    "halfway": "Halfway",
    "undertow": "Undertow Signal",
    "crease": "The Crease",
    "kindling": "Kindling",
    "lanterns": "Nine Lanterns",
    "orchard": "Orchard Road",
}
asked = []


def poster(key):
    """A gradient in the title's own colours, as a PNG."""
    width, height = 200, 300
    red, green, blue = zlib.crc32(key.encode()).to_bytes(4, "big")[:3]
    rows = bytearray()
    for y in range(height):
        rows += b"\0" + bytes((red * y // height, 90 + green * (height - y) // height // 2, 60 + blue * 3 // 4)) * width

    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))

    header = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(bytes(rows))) + chunk(b"IEND", b"")


def subtitles():
    """As many lines as a long film has, because the app compares them all with the sound."""
    def clock(second):
        return f"{second // 3600:02}:{second // 60 % 60:02}:{second % 60:02},000"

    return "\n".join(f"{line + 1}\n{clock(line * 5 + 1)} --> {clock(line * 5 + 4)}\nLine {line + 1} of an invented film\n" for line in range(1400))


def answer(path, host):
    """The JSON for `path`, or None."""

    def meta(key):
        return {
            "id": f"test:{key}", "type": "movie", "name": TITLES[key], "releaseInfo": "2024", "runtime": "1h 32m",
            "genres": ["Drama"], "poster": f"{host}/poster/{key}.png", "background": f"{host}/poster/{key}.png",
            "description": "An invented film, for testing.",
        }

    match [unquote(part) for part in path.removesuffix(".json").strip("/").split("/")]:
        case ["manifest"]:
            return {
                "id": "org.nuviomax.testers", "name": "Testers", "version": "1.0.0", "description": "Invented films",
                "types": ["movie"], "idPrefixes": ["test:"], "resources": ["catalog", "meta", "stream"],
                "catalogs": [{"type": "movie", "id": "films", "name": "Films", "extra": [{"name": "search"}, {"name": "skip"}]}],
            }
        case ["catalog", "movie", "films", *extra]:
            wanted = dict(pair.split("=", 1) for pair in "".join(extra).split("&") if "=" in pair)
            if int(wanted.get("skip") or 0):
                return {"metas": []}
            return {"metas": [meta(key) for key, name in TITLES.items() if wanted.get("search", "").lower() in name.lower()]}
        case ["meta", "movie", name] if name.removeprefix("test:") in TITLES:
            return {"meta": meta(name.removeprefix("test:"))}
        case ["stream", "movie", _]:
            return {"streams": [{"name": "Testers\n1080p", "description": "Test.Film.1080p.WEB-DL.x264", "url": f"{host}/film.mp4",
                "subtitles": [{"id": "1", "url": f"{host}/subtitles.srt", "lang": "eng"}]}]}
    return None


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def do_HEAD(self):
        self.do_GET()

    def do_GET(self):
        asked.append(unquote(self.path))
        if self.path == "/film.mp4":
            return self.film()
        if self.path == "/subtitles.srt":
            return self.reply(subtitles().encode(), "application/x-subrip")
        if self.path.startswith("/poster/"):
            return self.reply(poster(self.path), "image/png")
        # Links have to use the address the app reached this computer at. An emulator's is not 127.0.0.1.
        found = answer(self.path, f"http://{self.headers.get('Host', '127.0.0.1')}")
        if found is None:
            return self.reply(b"", "text/plain", 404)
        return self.reply(json.dumps(found).encode(), "application/json")

    def film(self):
        data = FILM.read_bytes()
        first, _, last = self.headers.get("Range", "").removeprefix("bytes=").partition("-")
        if not first:
            return self.reply(data, "video/mp4")
        start, end = int(first), min(int(last or len(data) - 1), len(data) - 1)
        if start > end:
            return self.reply(b"", "video/mp4", 416, {"Content-Range": f"bytes */{len(data)}"})
        return self.reply(data[start : end + 1], "video/mp4", 206, {"Content-Range": f"bytes {start}-{end}/{len(data)}"})

    def reply(self, body, kind, status=200, headers={}):
        try:
            self.send_response(status)
            for name, value in {"Content-Type": kind, "Content-Length": str(len(body)), "Accept-Ranges": "bytes", **headers}.items():
                self.send_header(name, value)
            self.end_headers()
            if self.command != "HEAD":
                self.wfile.write(body)
        except ConnectionError:
            # Players hang up when they have enough.
            self.close_connection = True

    def log_message(self, *_):
        pass


class Server(ThreadingHTTPServer):
    daemon_threads = True

    def server_bind(self):
        # HTTPServer looks up the computer's name here, and macOS holds that back with a question.
        self.socket.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        self.socket.bind(self.server_address)
        self.server_name, self.server_port = self.server_address


def start(port=7000, everywhere=False):
    server = Server(("0.0.0.0" if everywhere else "127.0.0.1", port), Handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()


if __name__ == "__main__":
    Server(("127.0.0.1", int(sys.argv[1]) if len(sys.argv) > 1 else 7000), Handler).serve_forever()
