#!/usr/bin/env python3
"""A pretend MDBList (NUVIO_MAX_MDBLIST=http://127.0.0.1:PORT/mdblist), TorBox, Premiumize and Real-Debrid, and an add-on with torrents, for trying the app without an account.

    python3 debrid.py VIDEO [PORT]

The key is "pretend-key" for all three. Build the app with NUVIO_MAX_DEBRID=http://127.0.0.1:PORT and add
http://127.0.0.1:PORT/manifest.json. TorBox holds the first torrent, Premiumize the second, Real-Debrid both.
Each has a pack, a film and something still on its way in its cloud. TorBox and Premiumize add what is saved.
"""
import json
import os
import re
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit

VIDEO = os.path.abspath(sys.argv[1])
PORT = int(sys.argv[2]) if len(sys.argv) > 2 else 7060
HERE = f"http://{os.environ.get('ADDON_HOST', '127.0.0.1')}:{PORT}"
KEY = "pretend-key"
FIRST, SECOND, THIRD = ("a" * 40, "b" * 40, "c" * 40)
HOLDS = {"TorBox": [FIRST], "Premiumize": [SECOND], "RealDebrid": [FIRST, SECOND]}
FILES = [("Pack/Sample.mkv", 10), ("Pack/Show.S01E01.mkv", 500), ("Pack/Show.S01E02.mkv", 400)]
chosen = {}
saved = []
PACK = [("Show.S01E02.mkv", 1_400_000_000), ("Show.S01E01.mkv", 1_300_000_000), ("info.nfo", 900)]
FILM = ("Cover.Screen.2024.1080p.mkv", 6_200_000_000)


def streams():
    return {"streams": [
        {"name": "Torrents\n1080p", "description": f"{name} release 👤 {seeds} 💾 2.1 GB", "infoHash": found}
        for name, seeds, found in [("Third", 90, THIRD), ("First", 40, FIRST), ("Second", 12, SECOND)]]}


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *_):
        pass

    def send(self, value, status=200):
        body = json.dumps(value).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def video(self):
        size = os.path.getsize(VIDEO)
        found = re.match(r"bytes=(\d+)-(\d*)", self.headers.get("Range", ""))
        first = int(found[1]) if found else 0
        last = int(found[2]) if found and found[2] else size - 1
        self.send_response(206 if found else 200)
        self.send_header("Content-Type", "video/x-matroska")
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Length", str(last - first + 1))
        if found:
            self.send_header("Content-Range", f"bytes {first}-{last}/{size}")
        self.end_headers()
        with open(VIDEO, "rb") as file:
            file.seek(first)
            try:
                self.wfile.write(file.read(last - first + 1))
            except OSError:
                pass

    def answer(self):
        parts = urlsplit(self.path)
        body = self.rfile.read(int(self.headers.get("Content-Length") or 0)).decode()
        print(self.command, self.path.replace(KEY, "…"), body.replace("\r\n", " ")[:200], flush=True)
        if parts.path == "/manifest.json":
            return self.send({"id": "pretend.torrents", "name": "Torrents", "version": "1.0.0", "description": "",
                              "resources": ["stream"], "types": ["movie", "series"], "catalogs": []})
        if parts.path.startswith("/stream/"):
            return self.send(streams())
        if parts.path.startswith("/video/"):
            return self.video()
        if parts.path.startswith("/mdblist/"):
            if parse_qs(parts.query).get("apikey") != [KEY]:
                return self.send({}, 401)
            names = [("imdb", 7.8, 78), ("metacritic", 74, 74), ("tomatoes", 91, 91), ("popcorn", 84, 84),
                     ("letterboxd", 3.9, 78), ("tmdb", 77, 77), ("trakt", 80, 80)]
            return self.send({"ratings": [{"source": name, "value": value, "score": score} for name, value, score in names]})
        _, service, path = parts.path.split("/", 2)
        if self.headers.get("Authorization") != f"Bearer {KEY}":
            return self.send({"success": False, "detail": "Bad token"}, 403)
        held = next((known for known in HOLDS[service] if known in body), None)
        query = parse_qs(parts.query)
        getattr(self, service)(path, query, body, held)

    do_GET = do_POST = do_DELETE = answer

    def TorBox(self, path, query, body, held):
        if path == "torrents/checkcached":
            asked = json.loads(body)["hashes"]
            return self.send({"success": True, "data": {one: {"name": "x"} for one in asked if one in HOLDS["TorBox"]}})
        if path == "torrents/createtorrent":
            if "add_only_if_cached" not in body:
                saved.append("TorBox")
                return self.send({"success": True, "data": {"torrent_id": 9}})
            if not held:
                return self.send({"success": False, "detail": "Torrent is not cached.", "data": None}, 400)
            return self.send({"success": True, "data": {"torrent_id": 7}})
        if path.endswith("/mylist") and "id" not in query:
            if path == "usenet/mylist":
                return self.send({"success": False, "detail": "Your plan has no Usenet.", "data": None}, 400)
            if path == "webdl/mylist":
                return self.send({"success": True, "data": []})
            pack = [{"id": index, "short_name": name, "size": size} for index, (name, size) in enumerate(PACK)]
            film = [{"id": 0, "short_name": FILM[0], "size": FILM[1]}]
            running = [{"id": 30 + index, "name": f"Saved torrent {index + 1}", "download_finished": False, "progress": 0.12, "files": []}
                       for index in range(saved.count("TorBox"))]
            return self.send({"success": True, "data": running + [
                {"id": 21, "name": "Show S01 1080p", "size": 2_700_000_900, "download_finished": True, "files": pack},
                {"id": 22, "name": "A Film", "size": FILM[1], "download_finished": True, "files": film},
                {"id": 23, "name": "Another film", "download_finished": False, "progress": 0.456, "files": []}]})
        if path == "torrents/mylist":
            files = [{"id": index, "name": name, "size": size} for index, (name, size) in enumerate(FILES)]
            return self.send({"success": True, "data": {"id": 7, "files": files}})
        if path == "torrents/requestdl":
            return self.send({"success": True, "data": f"{HERE}/video/torbox-{query['file_id'][0]}.mkv"})
        self.send({"success": True, "data": {"id": 1}})

    def Premiumize(self, path, query, body, held):
        if path == "cache/check":
            asked = parse_qs(body)["items[]"]
            return self.send({"status": "success", "response": [one in HOLDS["Premiumize"] for one in asked]})
        if path == "transfer/create":
            saved.append("Premiumize")
            return self.send({"status": "success", "id": "new"})
        if path == "transfer/list":
            return self.send({"status": "success", "transfers": [
                {"id": f"t{index}", "name": f"Saved transfer {index + 1}", "status": "running", "progress": 0.3}
                for index in range(1 + saved.count("Premiumize"))]})
        if path == "item/listall":
            files = [("Series/" + name, name, size) for name, size in PACK] + [(FILM[0], *FILM)]
            return self.send({"status": "success", "files": [
                {"id": f"f{index}", "path": path, "name": name, "size": size} for index, (path, name, size) in enumerate(files)]})
        if path == "item/details":
            return self.send({"id": query["id"][0], "link": f"{HERE}/video/premiumize-{query['id'][0]}.mkv"})
        if path == "transfer/directdl":
            if not held:
                return self.send({"status": "error", "message": "Not cached"})
            return self.send({"status": "success", "content": [
                {"path": name, "size": size, "link": f"{HERE}/video/premiumize-{index}.mkv"}
                for index, (name, size) in enumerate(FILES)]})
        self.send({"status": "success", "customer_id": 1})

    def RealDebrid(self, path, query, body, held):
        if path == "torrents/addMagnet":
            return self.send({"id": "HELD" if held else "WAITS"}, 201)
        if path == "torrents":
            return self.send([
                {"id": "PACK", "filename": "Show S02", "status": "downloaded", "bytes": 2_700_000_000,
                 "links": ["https://real-debrid.com/d/P1", "https://real-debrid.com/d/P2"]},
                {"id": "FILM", "filename": FILM[0], "status": "downloaded", "bytes": FILM[1], "links": ["https://real-debrid.com/d/F"]},
                {"id": "WAITS", "filename": "On its way", "status": "downloading", "progress": 42, "links": []}])
        if path == "torrents/info/PACK":
            files = [{"id": index + 1, "path": f"/Show S02/{name}", "bytes": size, "selected": int(name.endswith("mkv"))}
                     for index, (name, size) in enumerate(PACK)]
            return self.send({"id": "PACK", "status": "downloaded", "files": files,
                              "links": ["https://real-debrid.com/d/P1", "https://real-debrid.com/d/P2"]})
        if path.startswith("torrents/info/"):
            ident = path.rsplit("/", 1)[1]
            files = [{"id": index + 1, "path": f"/{name}", "bytes": size, "selected": int(chosen.get(ident) == str(index + 1))}
                     for index, (name, size) in enumerate(FILES)]
            picked = ident in chosen
            status = "waiting_files_selection" if not picked else "downloaded" if ident == "HELD" else "downloading"
            return self.send({"id": ident, "status": status, "files": files,
                              "links": ["https://real-debrid.com/d/X"] if picked and ident == "HELD" else []})
        if path.startswith("torrents/selectFiles/"):
            chosen[path.rsplit("/", 1)[1]] = parse_qs(body)["files"][0]
            return self.send(None)
        if path.startswith("torrents/delete/"):
            chosen.pop(path.rsplit("/", 1)[1], None)
            return self.send(None)
        if path == "unrestrict/link":
            return self.send({"download": f"{HERE}/video/real-debrid-{chosen.get('HELD')}.mkv"})
        self.send({"id": 1, "premium": 1000})


ThreadingHTTPServer(("0.0.0.0", PORT), Handler).serve_forever()
