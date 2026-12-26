#!/usr/bin/env python3
"""Pretend music catalogues, for trying the Music screen without asking the real ones.

    python3 music.py [PORT]
    NUVIO_MAX_MUSIC=http://127.0.0.1:PORT NUVIO_MAX_LYRICS=http://127.0.0.1:PORT/lrclib.net cargo build

A request for https://HOST/PATH arrives here as /HOST/PATH. The songs are made up, and all play the same few tones.
/addon/manifest.json is an add-on for music.
"""
import io
import json
import math
import struct
import sys
import wave
import zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 7070
# How the app reaches this. An emulator says 10.0.2.2.
HERE = f"http://{sys.argv[2] if len(sys.argv) > 2 else '127.0.0.1'}:{PORT}"
SONGS = ["Paper Lanterns", "Slow Tide", "Copper Sky", "Morning Ferry", "Night Harbour", "Low Water", "Signal Fires",
         "A Room Without Clocks", "Salt and Cedar", "The Long Way Round to Everything We Meant to Say", "Ember", "Drift"]
PEOPLE = ["Mira Vale", "The Quiet Pier", "Kestrel", "Low Orbit", "Hana Ito & Strings"]
COLOURS = [(226, 87, 60), (38, 110, 160), (240, 190, 70), (90, 60, 150), (30, 140, 110), (200, 70, 130)]


def sound(seconds):
    """A quiet chord as a WAV file."""
    rate = 8000
    tones = [220, 277.18, 329.63]
    samples = (int(2600 * sum(math.sin(2 * math.pi * tone * i / rate) for tone in tones)) for i in range(rate * 4))
    data = b"".join(struct.pack("<h", sample) for sample in samples) * (seconds // 4)
    file = io.BytesIO()
    with wave.open(file, "wb") as out:
        out.setnchannels(1)
        out.setsampwidth(2)
        out.setframerate(rate)
        out.writeframes(data)
    return file.getvalue()


def picture(number):
    """A cover: two colours and a circle, as a PNG."""
    size, a, b = 300, COLOURS[number % 6], COLOURS[(number * 5 + 2) % 6]
    rows = bytearray()
    for y in range(size):
        rows.append(0)
        for x in range(size):
            share = (x + y) / (2 * size)
            colour = [int(p + (q - p) * share) for p, q in zip(a, b)]
            if (x - 150) ** 2 + (y - 150) ** 2 < (50 + number * 9 % 60) ** 2:
                colour = [min(255, c + 60) for c in colour]
            rows.extend(colour)
    part = lambda kind, data: struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))
    head = struct.pack(">IIBBBBB", size, size, 8, 2, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + part(b"IHDR", head) + part(b"IDAT", zlib.compress(bytes(rows))) + part(b"IEND", b"")


SOUND, PICTURES = sound(60), {}
art = lambda number: f"{HERE}/art/{number}.png"
song = lambda i: SONGS[i % len(SONGS)]
person = lambda i: PEOPLE[i % len(PEOPLE)]


def track(i):
    return {"wrapperType": "track", "kind": "song", "trackId": 100 + i, "collectionId": 200, "trackName": song(i), "artistName": person(i),
            "collectionName": "Harbour Lights", "trackTimeMillis": 60000 + i * 7000, "discNumber": 1, "trackNumber": i + 1, "artworkUrl100": art(i)}


def album(i, kind="collection"):
    return {"wrapperType": kind, "collectionId": 200 + i, "collectionName": song(i + 3), "artistName": person(i), "artworkUrl100": art(i + 2),
            "releaseDate": f"20{10 + i}-01-01"}


def apple(path, asked):
    kind = asked.get("entity") or asked.get("media")
    if path.startswith("us/rss"):
        rows = [{"im:name": {"label": song(i * 3)}, "im:artist": {"label": person(i)}, "im:image": [{"label": art(i)}],
                 "id": {"attributes": {"im:id": str(300 + i)}}} for i in range(12)]
        return {"feed": {"entry": rows}}
    rows = {
        "song": [track(i) for i in range(12)],
        "album": [album(i) for i in range(10)],
        "musicArtist": [{"wrapperType": "artist", "artistId": 400 + i, "artistName": person(i)} for i in range(5)],
        "podcast": [{"wrapperType": "track", "kind": "podcast", "collectionId": 500 + i, "collectionName": f"Talking of {song(i)}",
                     "artistName": person(i), "artworkUrl100": art(i), "feedUrl": f"{HERE}/feed.xml"} for i in range(6)],
        "audiobook": [album(i, "audiobook") for i in range(6)],
    }.get(kind, [])
    return {"results": rows}


def feed():
    items = "".join(f"<item><title>Episode {40 - i}: {song(i)}</title><guid>e{i}</guid><pubDate>Tue, {28 - i} Dec 2026 10:00:00 GMT</pubDate>"
                    f"<itunes:duration>{30 + i}:00</itunes:duration><enclosure url='{HERE}/sound/{i}.wav' type='audio/mpeg'/></item>" for i in range(20))
    return f"<rss xmlns:itunes='http://www.itunes.com/dtds/podcast-1.0.dtd'><channel><title>Talking</title>{items}</channel></rss>".encode()


def addon(path, asked):
    tracks = [{"id": f"t{i}", "title": song(i), "artist": person(i), "duration": 60 + i * 7, "artworkURL": art(i)} for i in range(12)]
    if path == "manifest.json":
        return {"id": "dev.music", "name": "Pretend songs", "description": "Every song here is the same chord", "resources": ["search", "stream"], "types": ["track"]}
    if path == "search":
        words = asked.get("q", "").lower().split()
        found = [row for row in tracks if any(word in f"{row['title']} {row['artist']}".lower() for word in words)]
        return {"tracks": found, "albums": [{"id": "a1", "title": "Harbour Lights", "artist": person(0), "artworkURL": art(4)}]}
    if path.startswith("stream/"):
        return {"url": f"{HERE}/sound/{path[7:]}.wav"}
    return {"tracks": tracks}


def answer(host, path, asked):
    if host == "rss.marketingtools.apple.com":
        return {"feed": {"results": [{"id": str(100 + i), "name": song(i), "artistName": person(i), "artworkUrl100": art(i)} for i in range(20)]}}
    if host == "itunes.apple.com":
        return apple(path, asked)
    if host == "api.audius.co":
        return {"data": [{"id": f"f{i}", "title": song(i), "duration": 60, "user": {"name": person(i)}, "artwork": {"480x480": art(i)}} for i in range(12)]}
    if host == "archive.org" and path.startswith("metadata"):
        return {"result": [{"name": f"{i + 1:02} {song(i)}.mp3", "format": "VBR MP3", "track": str(i + 1), "title": song(i), "length": "60"} for i in range(9)]}
    if host == "archive.org":
        return {"response": {"docs": [{"identifier": f"item{i}", "title": song(i + 5), "creator": person(i)} for i in range(10)]}}
    if "radio-browser" in host:
        rows = [{"stationuuid": f"s{i}", "name": f"Radio {song(i)}", "country": "Norway", "bitrate": 128, "url_resolved": f"https://127.0.0.1/{i}"} for i in range(8)]
        return rows
    if host == "addon":
        return addon(path, asked)
    if host == "lrclib.net" and path == "api/search":
        lines = [f"Line {i + 1} of the song that nobody wrote" + ", and it is long enough to need a second row" * (i % 5 == 3) for i in range(14)]
        timed = "\n".join(f"[00:{2 + i * 4:02}.00]{'' if i == 6 else line}" for i, line in enumerate(lines))
        name, by = asked.get("track_name", ""), asked.get("artist_name", "")
        # Every third song has no times, and every fifth nothing.
        which = sum(map(ord, name))
        if which % 5 == 0:
            return []
        return [{"trackName": name, "artistName": by, "duration": 60, "plainLyrics": "\n".join(lines), "syncedLyrics": None if which % 3 == 0 else timed}]
    return None


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *_):
        pass

    def do_GET(self):
        url = urlparse(self.path)
        host, _, path = url.path.lstrip("/").partition("/")
        asked = {name: values[0] for name, values in parse_qs(url.query).items()}
        if host == "art" or path.startswith("services/img"):
            digits = "".join(letter for letter in path if letter.isdigit())
            number = int(digits or 0) % 40
            body, kind = PICTURES.setdefault(number, None) or picture(number), "image/png"
            PICTURES[number] = body
        elif host == "sound" or path.endswith("/stream") or path.startswith("download"):
            body, kind = SOUND, "audio/wav"
        elif host == "feed.xml":
            body, kind = feed(), "text/xml"
        else:
            found = answer(host, path, asked)
            if found is None:
                return self.send_error(404)
            body, kind = json.dumps(found).encode(), "application/json"
        start, end = 0, len(body) - 1
        wanted = self.headers.get("Range", "")
        if wanted.startswith("bytes="):
            first, _, last = wanted[6:].partition("-")
            start, end = int(first or 0), min(int(last or end), end)
            self.send_response(206)
            self.send_header("Content-Range", f"bytes {start}-{end}/{len(body)}")
        else:
            self.send_response(200)
        self.send_header("Content-Type", kind)
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Length", str(end - start + 1))
        self.end_headers()
        try:
            self.wfile.write(body[start:end + 1])
        except (BrokenPipeError, ConnectionResetError):
            pass


if __name__ == "__main__":
    ThreadingHTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
