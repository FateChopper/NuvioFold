#!/usr/bin/env python3
"""A pretend add-on with invented titles, for trying the app without the internet.

    python3 addon.py ART_FOLDER VIDEO [PORT]

ADDON_WAIT=5 makes streams and the video that many seconds late, to see what the app shows meanwhile.
ADDON_RATE=8 sends that many megabytes each second at most, to watch a download.
ADDON_FAILS=1 makes the best stream missing and the second best break off half way, to see what comes after them.
ADDON_FAILS=silent makes the best stream never answer instead.
ADDON_LOG=1 writes down what the app asks for, and when.
ADDON_SUBTITLES=eng=/a/late.srt,ger=/a/b.srt gives these subtitle files in place of the pretend ones in Greek. "none" gives none.
ART_FOLDER holds PNG pictures named after the titles below. VIDEO is any file the player can open.
"""
import datetime
import json
import os
import sys
import time
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, unquote

ART, VIDEO = map(os.path.abspath, sys.argv[1:3])
PORT = int(sys.argv[3]) if len(sys.argv) > 3 else 7000
HLS = os.environ.get("ADDON_HLS")
FAILS = os.environ.get("ADDON_FAILS")
BEST = "silent" if FAILS == "silent" else "missing"
RATE = float(os.environ.get("ADDON_RATE", 0))
SUBTITLES = os.environ.get("ADDON_SUBTITLES")
SUBTITLES = SUBTITLES and [entry.split("=", 1) for entry in SUBTITLES.split(",") if "=" in entry]
HOST = f"http://{os.environ.get('ADDON_HOST', '127.0.0.1')}:{PORT}"

TITLES = [
    ("undertow", "movie", "Undertow Signal", "2020", "6.6", "Thriller", "1h 41m", "A radio engineer on a storm-cut island hears tomorrow's distress calls tonight, and one of them is in her own voice."),
    ("tabletop", "series", "The Tabletop Society", "2023-", "8.4", "Mystery", "52m", "Six strangers inherit a board game that rearranges their city a little more with every turn."),
    ("cover", "movie", "Cover Screen", "2024", "7.1", "Drama", "1h 58m", "A retired portrait painter takes one last commission: a man who refuses to be recognised."),
    ("halfway", "movie", "Halfway", "2019", "7.4", "Horror", "1h 32m", "The corridor has eleven doors. Yesterday it had ten."),
    ("seams", "series", "Seams", "2021-2024", "8.0", "Science fiction", "47m", "A mountain rescue team finds a staircase that nobody built, and follows it down."),
    ("crease", "movie", "The Crease", "2022", "6.9", "Drama", "1h 49m", "Two brothers share one farm, one road and one unfinished argument."),
    ("harbor", "movie", "Harbor Lights Out", "2018", "7.7", "Crime", "2h 4m", "When the lighthouse goes dark, everyone in the port has an alibi except the keeper."),
    ("hinge", "series", "Hinge", "2025-", "7.9", "Drama", "44m", "A family of locksmiths opens the one door their grandmother told them not to."),
    ("kindling", "movie", "Kindling", "2021", "7.2", "Adventure", "1h 55m", "A smoke jumper walks out of a burning forest with a child nobody reported missing."),
    ("lanterns", "movie", "Nine Lanterns", "2017", "8.1", "Fantasy", "2h 11m", "Each lantern on the river grants a wish. The ninth takes one back."),
    ("orchard", "movie", "Orchard Road", "2023", "6.8", "Comedy", "1h 38m", "A failing cider maker accidentally wins an election."),
    ("rooms", "series", "Rooms by the Hour", "2020-2022", "7.6", "Comedy", "28m", "The night shift at a motel where every guest is hiding from another guest."),
    ("static", "movie", "Static", "2024", "7.0", "Science fiction", "1h 44m", "The last television station on Earth receives a viewer's letter."),
]
WIDE = {"undertow": "undertow", "tabletop": "tt_wide", "seams": "silk"}


def ident(title):
    """ADDON_IMDB=1 gives titles numbers like IMDb's, which the app asks IntroDB about."""
    return f"tt{TITLES.index(title):07}" if os.environ.get("ADDON_IMDB") else f"dev:{title[0]}"


def art(name):
    return f"{HOST}/art/{name}.png"


def preview(title):
    key, kind, name, year, rating, genre, runtime, story = title
    meta = {"id": ident(title), "type": kind, "name": name, "releaseInfo": year, "imdbRating": rating, "genres": [genre], "runtime": runtime, "description": story, "poster": art("tabletop" if key == "tabletop" else key)}
    if key in WIDE:
        meta["background"] = art(WIDE[key])
    return meta


def day(season, number):
    """The last season comes out these weeks."""
    if season < 3:
        return f"202{season}-0{number}-12T00:00:00.000Z"
    return f"{datetime.date.today() + datetime.timedelta(number * 5 - 9)}T00:00:00.000Z"


def details(title):
    meta = preview(title) | {
        "cast": ["Ada Quill", "Ren Osei", "Mira Vance", "Tom Hale", "Ines Calloway", "Juno Park", "Theo Marsh", "Lena Voss", "Omar Reyes"],
        "director": ["Kai Lindqvist"], "writer": ["Noor Haddad", "Eli Stone"], "country": "Norway", "released": "2024-05-03T00:00:00.000Z",
        "awards": "3 wins and 7 nominations", "trailers": [{"source": "aaaaaaaaaaa", "type": "Trailer"}],
    }
    if title[1] == "series":
        names = ["The First Move", "House Rules", "A Piece Is Missing", "Turn Order", "The Long Night", "Checkmate in Rain", "Open Board", "Last Player"]
        meta["videos"] = [
            {"id": f"{ident(title)}:{season}:{number}", "season": season, "episode": number, "title": name, "thumbnail": art("tt_ep1" if number % 2 else "tt_ep2"), "overview": "The board changes overnight, and so does the street outside.", "released": day(season, number)}
            for season in (1, 2, 3)
            for number, name in enumerate(names, 1)
        ]
    return meta


def stream(name, text, group, **more):
    return {"name": name, "description": text, "url": f"{HOST}/video", "behaviorHints": {"bingeGroup": group}} | more


def answer(path):
    parts = [unquote(part) for part in path.removesuffix(".json").strip("/").split("/")]
    extra = {name: values[0] for name, values in parse_qs(parts[3]).items()} if len(parts) > 3 else {}
    match parts:
        case ["manifest"]:
            genres = sorted({title[5].replace("Science fiction", "Sci-Fi") for title in TITLES})
            search = [{"name": "search", "isRequired": False}, {"name": "genre", "options": genres}, {"name": "skip"}]
            return {"id": "dev.nuvio.pretend", "name": "Pretend films", "version": "1.0.0", "description": "Invented titles for testing", "logo": art("ava0"), "types": ["movie", "series"], "idPrefixes": ["dev:", "tt"], "resources": ["catalog", "meta", "stream", "subtitles"], "catalogs": [
                {"type": "movie", "id": "popular", "name": "Popular", "extra": search},
                {"type": "series", "id": "popular", "name": "Popular", "extra": search},
                {"type": "movie", "id": "new", "name": "New"},
            ]}
        case ["catalog", kind, which, *_]:
            titles = [title for title in TITLES if title[1] == kind and extra.get("search", "").lower() in title[2].lower()]
            wanted = extra.get("genre", "").replace("Sci-Fi", "Science fiction")
            titles = [title for title in titles if wanted in title[5]][::-1 if which == "new" else 1]
            return {"metas": [preview(title) for title in titles[int(extra.get("skip", 0)):]]}
        case ["meta", _, name]:
            return {"meta": details(next(title for title in TITLES if ident(title) == name))}
        case ["stream", *_]:
            return {"streams": [
                stream("Pretend\n1080p", "Test.Film.1080p.WEB-DL.x265\n2.1 GB", "web-1080", **({"url": f"{HOST}/cut"} if FAILS else {})),
                stream("Pretend\n4K HDR", "Test.Film.2160p.DV.HDR10.HEVC.Atmos\n14.2 GB", "web-4k", **({"url": f"{HOST}/{BEST}"} if FAILS else {})),
                stream("Pretend\n720p", "Test.Film.720p.x264\n900 MB", "web-720"),
                {"name": "Pretend torrent\n1080p", "title": "Test.Film.1080p.BluRay\n👤 34 💾 8.4 GB", "infoHash": "0" * 40},
                # In pieces: with ADDON_HLS=FOLDER, which holds a list.m3u8.
                *([{"name": "Pretend\n1080p in pieces", "title": "Test.Film.1080p", "url": f"{HOST}/hls/list.m3u8"},
                   {"name": "Pretend\n720p in pieces", "title": "Test.Film.720p", "url": f"{HOST}/hls/list"}] if HLS else []),
            ]}
        case [path] if path.startswith("segments"):
            # As IntroDB answers: build the app with NUVIO_MAX_INTRODB=http://127.0.0.1:PORT.
            return {"intro": {"start_sec": 12, "end_sec": 40}, "recap": {"start_sec": 2, "end_sec": 9}, "outro": {"start_ms": 50000, "end_ms": 58000}}
        case ["subtitles", *_] if SUBTITLES is not None:
            return {"subtitles": [{"id": str(at), "url": f"{HOST}/files/{at}", "lang": language} for at, (language, _) in enumerate(SUBTITLES)]}
        case ["subtitles", *_]:
            return {"subtitles": [{"id": "1", "url": f"{HOST}/subtitles.srt", "lang": "ell"}]}
    raise KeyError(path)


class Handler(SimpleHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def do_GET(self):
        if self.path.startswith("/art/"):
            return self.send_file(os.path.join(ART, os.path.basename(self.path)), "image/png")
        if self.path == "/video" or self.path.startswith("/stream/"):
            time.sleep(float(os.environ.get("ADDON_WAIT", 0)))
        if HLS and self.path.startswith("/hls/"):
            name = os.path.basename(self.path)
            name = "list.m3u8" if name == "list" else name
            return self.send_file(os.path.join(HLS, name), "application/vnd.apple.mpegurl" if name.endswith("m3u8") else "video/mp2t")
        if self.path == "/video":
            return self.send_file(VIDEO, "video/x-matroska")
        if self.path == "/silent":
            return time.sleep(120)
        if self.path == "/cut":
            size = os.path.getsize(VIDEO)
            # Players look at the very end first, for the list of places to seek to.
            start = int(self.headers.get("Range", "bytes=0-").removeprefix("bytes=").split("-")[0])
            if size // 2 <= start < size * 0.98:
                return self.send_error(503)
            return self.send_file(VIDEO, "video/x-matroska", size // 2 if start < size // 2 else None)
        if SUBTITLES and self.path.startswith("/files/"):
            return self.send_file(SUBTITLES[int(self.path.rsplit("/", 1)[1])][1], "application/x-subrip")
        if self.path == "/subtitles.srt":
            clock = lambda at: f"00:{at // 60:02}:{at % 60:02}"
            lines = (f"{at // 4 + 1}\n{clock(at)},500 --> {clock(at + 3)},900\nΔοκιμαστικοί υπότιτλοι {clock(at)}\n" for at in range(0, 600, 4))
            return self.send_bytes("\n".join(lines).encode(), "application/x-subrip")
        try:
            self.send_bytes(json.dumps(answer(self.path)).encode(), "application/json")
        except (KeyError, StopIteration):
            self.send_error(404)

    def send_bytes(self, body, kind):
        self.send_response(200)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def send_file(self, path, kind, most=None):
        if not os.path.isfile(path):
            return self.send_error(404)
        size = os.path.getsize(path)
        wanted = self.headers.get("Range", "").removeprefix("bytes=").split("-")
        start = int(wanted[0]) if wanted[0] else 0
        end = int(wanted[1]) if len(wanted) > 1 and wanted[1] else size - 1
        self.send_response(206 if "Range" in self.headers else 200)
        self.send_header("Content-Type", kind)
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Length", str(end - start + 1))
        if "Range" in self.headers:
            self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
        self.end_headers()
        with open(path, "rb") as file:
            file.seek(start)
            left = end - start + 1 if most is None else min(end + 1, most) - start
            if most is not None:
                self.close_connection = True
            while left > 0 and (chunk := file.read(min(left, 1 << 18))):
                self.wfile.write(chunk)
                left -= len(chunk)
                if RATE:
                    time.sleep(len(chunk) / RATE / 1e6)

    def log_message(self, form, *words):
        if os.environ.get("ADDON_LOG"):
            print(f"{time.time():.2f} {self.headers.get('Range', '') if hasattr(self, 'headers') else ''} {form % words}", flush=True)


print(f"{HOST}/manifest.json", flush=True)
ThreadingHTTPServer(("0.0.0.0", PORT), Handler).serve_forever()
