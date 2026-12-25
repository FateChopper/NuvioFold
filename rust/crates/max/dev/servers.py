#!/usr/bin/env python3
"""A pretend Jellyfin server and a pretend Plex with its account, for trying the app without one.

    python3 servers.py ART_FOLDER VIDEO [JELLYFIN_PORT PLEX_PORT]

The user is "viewer" with the password "popcorn". The Plex code counts as typed after six seconds;
build the app with NUVIO_MAX_PLEX=http://127.0.0.1:PLEX_PORT for it.
"""
import json
import os
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, unquote, urlsplit

ART, VIDEO = map(os.path.abspath, sys.argv[1:3])
PORTS = [int(port) for port in sys.argv[3:5]] or [7050, 7051]
HOST = os.environ.get("ADDON_HOST", "127.0.0.1")
TOKEN = "pretend-token"
# Id, kind, name, year, IMDb id, picture.
TITLES = [
    ("a1", "movie", "Undertow Signal", 2020, "tt0000000", "undertow"),
    ("a2", "movie", "Harbor Lights Out", 2018, None, "harbor"),
    ("a3", "movie", "Nine Lanterns", 2017, "tt0000009", "lanterns"),
    ("b1", "series", "The Tabletop Society", 2023, "tt0000001", "tabletop"),
    ("b2", "series", "Hinge", 2025, None, "hinge"),
]
started = {}


def pick(kind, query):
    word = (query.get("searchTerm") or query.get("title") or [""])[0].lower()
    return [title for title in TITLES if title[1] == kind and word in title[2].lower()]


def jellyfin(title):
    ident, kind, name, year, imdb, art = title
    return {
        "Id": ident, "Name": name, "Type": "Movie" if kind == "movie" else "Series", "ProductionYear": year,
        "Overview": f"{name}, from the pretend server.", "RunTimeTicks": 5400 * 10**7, "CommunityRating": 7.5,
        "Genres": ["Drama"], "ProviderIds": {"Imdb": imdb} if imdb else {}, "ImageTags": {"Primary": art},
        "BackdropImageTags": [art], "People": [{"Name": "Ada Example", "Type": "Actor"}],
        "MediaSources": [{
            "Id": ident, "Path": f"/films/{name}.mkv", "Size": os.path.getsize(VIDEO), "MediaStreams": [
                {"Type": "Video", "Width": 3840, "Height": 1600, "DisplayTitle": "4K HEVC HDR10"},
                {"Type": "Audio", "DisplayTitle": "English - Dolby Digital+ - 5.1"},
                {"Type": "Subtitle", "Index": 3, "IsExternal": True, "Codec": "subrip", "Language": "eng", "DisplayTitle": "English"},
            ]}],
    }


def plex(title):
    ident, kind, name, year, imdb, art = title
    return {
        "ratingKey": ident, "type": "movie" if kind == "movie" else "show", "title": name, "year": year,
        "summary": f"{name}, from the pretend Plex.", "duration": 5400000, "audienceRating": 8.1,
        "Genre": [{"tag": "Drama"}], "Guid": [{"id": f"imdb://{imdb}"}] if imdb else [], "thumb": f"/art/{art}",
        "art": f"/art/{art}", "Role": [{"tag": "Ada Example"}],
        "Media": [{"videoResolution": "1080", "Part": [{
            "key": f"/library/parts/{ident}/file.mkv", "file": f"/films/{name}.mkv", "size": os.path.getsize(VIDEO),
            "Stream": [{"streamType": 1, "displayTitle": "1080p (H.264)"}, {"streamType": 2, "displayTitle": "English (AAC Stereo)"}],
        }]}],
    }


def episodes(series, plex_way):
    title = next(title for title in TITLES if title[0] == series)
    for number in range(1, 7):
        entry = {**(plex if plex_way else jellyfin)(title)}
        if plex_way:
            entry.update(ratingKey=f"{series}e{number}", type="episode", title=f"Part {number}", parentIndex=1, index=number)
        else:
            entry.update(Id=f"{series}e{number}", Type="Episode", Name=f"Part {number}", ParentIndexNumber=1, IndexNumber=number)
        yield entry


def item(ident, plex_way):
    if "e" in ident:
        return next(entry for entry in episodes(ident.split("e")[0], plex_way) if ident in entry.values())
    return (plex if plex_way else jellyfin)(next(title for title in TITLES if title[0] == ident))


class Server(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *_):
        pass

    def say(self, value, status=200):
        self.file(json.dumps(value).encode(), "application/json", status)

    def file(self, body, kind, status=200):
        self.send_response(status)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def picture(self, name):
        with open(f"{ART}/{os.path.basename(name)}.png", "rb") as file:
            self.file(file.read(), "image/png")

    def video(self):
        size = os.path.getsize(VIDEO)
        first, _, last = self.headers.get("Range", "bytes=0-").removeprefix("bytes=").partition("-")
        first, last = int(first or 0), int(last or size - 1)
        self.send_response(206 if "Range" in self.headers else 200)
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Range", f"bytes {first}-{last}/{size}")
        self.send_header("Content-Length", str(last - first + 1))
        self.end_headers()
        with open(VIDEO, "rb") as file:
            file.seek(first)
            left = last - first + 1
            while left > 0 and (piece := file.read(min(left, 1 << 18))):
                self.wfile.write(piece)
                left -= len(piece)

    def do_POST(self):
        self.do_GET()

    def do_GET(self):
        body = self.rfile.read(int(self.headers.get("Content-Length") or 0))
        url = urlsplit(self.path)
        path, query = unquote(url.path), parse_qs(url.query)
        allowed = TOKEN in str(self.headers) or TOKEN in url.query
        if "/Playing" in path or "timeline" in path:
            print(self.server.server_port, path, url.query, body.decode(), flush=True)
        try:
            (self.plex if self.server.server_port == PORTS[1] else self.jellyfin)(path.strip("/").split("/"), query, body, allowed)
        except (StopIteration, FileNotFoundError):
            self.say({}, 404)
        except (BrokenPipeError, ConnectionResetError):
            pass

    def jellyfin(self, parts, query, body, allowed):
        if parts[:2] == ["System", "Info"]:
            return self.say({"Id": "s1", "ServerName": "Attic", "ProductName": "Jellyfin Server", "Version": "10.11.4"})
        if parts[-1] == "AuthenticateByName":
            if json.loads(body) != {"Username": "viewer", "Pw": "popcorn"}:
                return self.say({}, 401)
            return self.say({"User": {"Id": "u1", "Name": "viewer"}, "AccessToken": TOKEN})
        if "Images" in parts:
            return self.picture(query["tag"][0])
        if not allowed:
            return self.say({}, 401)
        if parts[0] == "UserViews":
            views = [("m", "Movies", "movies"), ("t", "Shows", "tvshows"), ("x", "Music", "music")]
            return self.say({"Items": [{"Id": i, "Name": n, "CollectionType": c} for i, n, c in views]})
        if parts == ["Items"]:
            kind = "series" if query["includeItemTypes"] == ["Series"] else "movie"
            start = int(query["startIndex"][0])
            return self.say({"Items": [jellyfin(title) for title in pick(kind, query)][start:]})
        if parts[0] == "Items":
            return self.say(item(parts[1], False))
        if parts[0] == "Shows":
            return self.say({"Items": list(episodes(parts[1], False))})
        if "Subtitles" in parts:
            return self.file(b"1\n00:00:01,000 --> 00:01:00,000\nFrom the server\n", "text/plain")
        if parts[0] == "Videos":
            return self.video()
        self.file(b"", "text/plain", 204 if parts[0] == "Sessions" else 404)

    def plex(self, parts, query, body, allowed):
        me = self.headers.get("X-Plex-Client-Identifier")
        if parts[:3] == ["api", "v2", "pins"]:
            if self.command == "POST":
                started[me] = time.time()
                return self.say({"id": 77, "code": "WX4K", "expiresIn": 900, "authToken": None})
            done = time.time() - started.get(me, 9e9) > 6
            return self.say({"id": 77, "code": "WX4K", "authToken": TOKEN if done else None})
        if parts == ["identity"]:
            return self.say({"MediaContainer": {"machineIdentifier": "machine"}})
        if not allowed:
            return self.say({}, 401)
        if parts[-1] == "resources":
            near = {"address": HOST, "port": PORTS[1], "uri": "https://nowhere.invalid:1", "local": True, "relay": False}
            return self.say([{"name": "Basement", "provides": "server", "clientIdentifier": "machine", "owned": True, "accessToken": TOKEN, "connections": [near]}])
        if parts[0] == "photo":
            return self.picture(query["url"][0])
        if parts == ["library", "sections"]:
            shelves = [{"key": "1", "title": "Films", "type": "movie"}, {"key": "2", "title": "Shows", "type": "show"}]
            return self.say({"MediaContainer": {"Directory": shelves}})
        if parts[-1] == "all":
            start = int(query["X-Plex-Container-Start"][0])
            found = pick("series" if query["type"] == ["2"] else "movie", query)
            return self.say({"MediaContainer": {"Metadata": [plex(title) for title in found][start:]}})
        if parts[-1] == "allLeaves":
            return self.say({"MediaContainer": {"Metadata": list(episodes(parts[2], True))}})
        if parts[:2] == ["library", "metadata"]:
            return self.say({"MediaContainer": {"Metadata": [item(parts[2], True)]}})
        if parts[:2] == ["library", "parts"]:
            return self.video()
        self.file(b"", "text/plain", 200 if parts[0] == ":" else 404)


servers = [ThreadingHTTPServer(("0.0.0.0", port), Server) for port in PORTS]
threading.Thread(target=servers[0].serve_forever, daemon=True).start()
print(f"Jellyfin at http://{HOST}:{PORTS[0]}, Plex at http://{HOST}:{PORTS[1]}", flush=True)
servers[1].serve_forever()
