#!/usr/bin/env python3
"""A pretend TMDB, for trying the app without a key: every list has titles, and each question gets others.

    python3 tmdb.py [PORT]

Build the app with NUVIO_MAX_TMDB=http://127.0.0.1:PORT. Any key will do.
"""
import json
import sys
import zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qsl, urlsplit

PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 7073
FIRST = "Silent Paper Northern Glass Hollow Crimson Distant Velvet Broken Golden Winter Electric Quiet Burning".split()
SECOND = "Harbor Signal Orchard Lantern Meridian Garden Station Tide Archive Summit Parade Mirror Atlas Kingdom".split()


def entry(seed, series):
    number = zlib.crc32(seed.encode())
    name = f"{FIRST[number % 14]} {SECOND[number // 14 % 14]}"
    date = f"{1975 + number // 196 % 50}-05-01"
    return {"id": number % 900000, "poster_path": "/x.jpg", "backdrop_path": "/x.jpg", "vote_average": 6 + number % 35 / 10,
            "overview": "An invented story.", **({"name": name, "first_air_date": date} if series else {"title": name, "release_date": date})}


def answer(path, asked):
    if path.startswith("/find/"):
        return {"movie_results": [{"id": 1}], "tv_results": [{"id": 2}]}
    if path.endswith("/external_ids"):
        return {"imdb_id": f"tt{int(path.split('/')[2]):07}"}
    question = path + str(sorted((name, value) for name, value in asked if name != "api_key"))
    return {"results": [entry(f"{question} {number}", "tv" in path.split("/")) for number in range(20)]}


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        url = urlsplit(self.path)
        body = json.dumps(answer(url.path, parse_qsl(url.query))).encode()
        print(url.path, [pair for pair in parse_qsl(url.query) if pair[0] != "api_key"], flush=True)
        self.send_response(200)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *_):
        pass


if __name__ == "__main__":
    ThreadingHTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
