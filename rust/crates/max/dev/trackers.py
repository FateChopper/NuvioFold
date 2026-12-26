#!/usr/bin/env python3
"""A pretend Trakt and Simkl, for trying the app without an account.

    python3 trackers.py [PORT]

Build the app with NUVIO_MAX_TRACKERS=http://127.0.0.1:PORT. Any keys of 16 letters or more will do, except ones
that begin with "wrong". A code is agreed to by itself after some seconds. Titles have the numbers that addon.py
gives with ADDON_IMDB=1. It writes down what the app sends. To change something as if on their website:

    curl -d '{"watched": ["tt0000006"], "unwatched": [], "saved": [], "unsaved": []}' http://127.0.0.1:PORT/website/trakt

TRACKERS_SHORT=1 lets every access end at once, so that each call needs a new one.
TRACKERS_DOWN=1 answers everything but signing in and reading with an error.
"""
import json
import os
import sys
import time
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit

PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 7090
SHORT, DOWN = os.environ.get("TRACKERS_SHORT"), os.environ.get("TRACKERS_DOWN")
SHOWS = {"tt0000001": "The Tabletop Society", "tt0000004": "Seams", "tt0000007": "Hinge"}
FILMS = {"tt0000000": "Undertow Signal", "tt0000002": "Cover Screen", "tt0000003": "Halfway", "tt0000005": "The Crease", "tt0000006": "Harbor Lights Out"}


def now():
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%S.%f")[:-3] + "Z"


class Account:
    """What one of the two holds. A place is the id of a film, or id, season and number of an episode."""

    def __init__(self):
        self.watched = {("tt0000002",): "2026-01-02T20:00:00.000Z", ("tt0000001", 1, 1): "2026-02-03T20:00:00.000Z"}
        self.saved = {"tt0000005": now(), "tt0000004": now()}
        self.changed, self.removed = now(), now()
        self.asked, self.access, self.refresh, self.count = 0, None, None, 0

    def tokens(self):
        self.count += 1
        self.access, self.refresh = f"access-{self.count}", f"refresh-{self.count}"
        return {"access_token": self.access, "refresh_token": self.refresh, "expires_in": 5 if SHORT else 604800}

    def touch(self, removed=False):
        time.sleep(0.002)
        self.changed = now()
        if removed:
            self.removed = self.changed


ACCOUNTS = {"trakt": Account(), "simkl": Account()}


def media(ident):
    return {"title": SHOWS.get(ident) or FILMS.get(ident) or "Something else", "year": 2020, "ids": {"imdb": ident}}


def seasons(account, ident, when):
    found = {}
    for place, time_ in account.watched.items():
        if place[0] == ident and len(place) == 3:
            found.setdefault(place[1], []).append({"number": place[2], when: time_})
    return [{"number": number, "episodes": episodes} for number, episodes in found.items()]


def places(body):
    for film in body.get("movies", []):
        yield (film["ids"].get("imdb"),)
    for show in body.get("shows", []):
        for season in show.get("seasons", []):
            for episode in season["episodes"]:
                yield (show["ids"].get("imdb"), season["number"], episode["number"])


def simkl_items(account, since):
    rows = {"shows": [], "movies": [], "anime": []}
    for ident in {place[0] for place in account.watched} | set(account.saved):
        film = ident not in SHOWS
        seen = seasons(account, ident, "watched_at")
        dates = [date for place, date in account.watched.items() if place[0] == ident]
        if since and max([*dates, account.saved.get(ident, "")]) <= since:
            continue
        row = {"status": "completed" if film and dates else "watching" if dates else "plantowatch", "movie" if film else "show": media(ident)}
        if dates:
            row["last_watched_at"] = max(dates)
        if seen:
            row["seasons"] = seen
        rows["movies" if film else "shows"].append(row)
    return rows if any(rows.values()) else None


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *_):
        pass

    def send(self, value, status=200, **headers):
        body = json.dumps(value).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        for name, text in headers.items():
            self.send_header(name.replace("_", "-"), str(text))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        self.answer({})

    def do_POST(self):
        text = self.rfile.read(int(self.headers.get("Content-Length", 0))).decode()
        form = "urlencoded" in self.headers.get("Content-Type", "") and not text.startswith("{")
        self.answer({name: values[0] for name, values in parse_qs(text).items()} if form else json.loads(text or "{}"))

    def answer(self, body):
        url = urlsplit(self.path)
        query = {name: values[0] for name, values in parse_qs(url.query).items()}
        _, name, path = url.path.split("/", 2)
        if name == "website":
            return self.website(ACCOUNTS[path], body)
        account, trakt = ACCOUNTS[name], name == "trakt"
        shown = {key: value for key, value in body.items() if "secret" not in key and "token" not in key}
        print(time.strftime("%H:%M:%S"), name, self.command, path, json.dumps(shown) if body else url.query, flush=True)
        key = self.headers.get("trakt-api-key") if trakt else query.get("client_id")
        if not key or key.startswith("wrong"):
            return self.send({"error": "invalid_client"}, 403 if trakt else 401)
        if trakt and self.headers.get("trakt-api-version") != "2" or not trakt and not ("app-name" in query and "app-version" in query):
            return self.send({"error": "headers"}, 412)
        if path in ("oauth/device/code", "oauth2/device"):
            account.asked = 0
            page = {"verification_url": "https://trakt.tv/activate"} if trakt else {"verification_uri": "https://simkl.com/pin", "verification_uri_complete": "https://simkl.com/pin/PRE123"}
            return self.send({"device_code": "device", "user_code": "PRE123", "expires_in": 600, "interval": 2, **page})
        if path in ("oauth/device/token", "oauth2/token", "oauth/token"):
            if body.get("grant_type") == "refresh_token":
                good = body.get("refresh_token") == account.refresh
                return self.send(account.tokens() if good else {"error": "invalid_grant"}, 200 if good else 400)
            account.asked += 1
            if account.asked < 4:
                return self.send({} if trakt else {"error": "authorization_pending"}, 400)
            return self.send(account.tokens())
        if self.headers.get("Authorization") != f"Bearer {account.access}":
            return self.send({"error": "invalid_token"}, 401)
        if path in ("oauth/revoke", "oauth2/revoke"):
            account.access = account.refresh = None
            return self.send({})
        if DOWN and self.command == "POST":
            return self.send({"error": "down"}, 503)
        if path.startswith("scrobble/"):
            return self.scrobble(account, path.split("/")[1], body)
        if self.command == "POST":
            return self.change(account, path, body)
        if path == "sync/last_activities":
            return self.send({"all": account.changed})
        if path == "sync/activities":
            part = {"all": account.changed, "removed_from_list": account.removed}
            return self.send({"all": account.changed, "tv_shows": part, "movies": part, "anime": part})
        if path == "sync/watched/movies":
            return self.page([{"last_watched_at": date, "movie": media(place[0])} for place, date in account.watched.items() if len(place) == 1], query)
        if path == "sync/watched/shows":
            idents = sorted({place[0] for place in account.watched if len(place) == 3})
            return self.page([{"show": media(ident), "seasons": seasons(account, ident, "last_watched_at")} for ident in idents], query)
        if path == "sync/watchlist":
            return self.page([{"type": kind, kind: media(ident)} for ident in account.saved for kind in ["show" if ident in SHOWS else "movie"]], query)
        if path.startswith("sync/all-items"):
            rows = simkl_items(account, query.get("date_from"))
            if "/" in path[5:] and rows:
                rows = {path.rsplit("/", 1)[1]: rows[path.rsplit("/", 1)[1]]}
            return self.send(rows)
        self.send({"error": "unknown"}, 404)

    def page(self, rows, query):
        # One on each page, so that the app has to turn them.
        at = int(query.get("page", 1)) - 1
        self.send(rows[at:at + 1], x_pagination_page_count=max(1, len(rows)))

    def scrobble(self, account, what, body):
        episode, item = body.get("episode"), body.get("movie") or body.get("show") or body.get("anime")
        place = (item["ids"].get("imdb"), episode["season"], episode["number"]) if episode else (item["ids"].get("imdb"),)
        done = what == "stop" and body["progress"] >= 80
        if done:
            account.watched[place] = now()
            account.saved.pop(place[0], None)
            account.touch()
        self.send({"action": "scrobble" if done else what, **body}, 201)

    def change(self, account, path, body):
        items = [item["ids"].get("imdb") for item in body.get("movies", []) + body.get("shows", [])]
        if path == "sync/history":
            account.watched.update({place: now() for place in places(body)})
        elif path in ("sync/watchlist", "sync/add-to-list"):
            account.saved.update({ident: now() for ident in items})
        elif path == "sync/watchlist/remove":
            for ident in items:
                account.saved.pop(ident, None)
        elif path == "sync/history/remove":
            for place in places(body):
                account.watched.pop(place, None)
            for ident in items:
                account.saved.pop(ident, None)
        else:
            return self.send({"error": "unknown"}, 404)
        account.touch(removed="remove" in path)
        self.send({"added": {}}, 201)

    def website(self, account, body):
        """An entry is an id, or id, season and number with colons between them."""
        def place(text):
            ident, *rest = text.split(":")
            return (ident, *map(int, rest))
        account.watched.update({place(text): now() for text in body.get("watched", [])})
        account.saved.update({ident: now() for ident in body.get("saved", [])})
        for text in body.get("unwatched", []):
            account.watched.pop(place(text), None)
        for ident in body.get("unsaved", []):
            account.saved.pop(ident, None)
        account.touch(removed=bool(body.get("unwatched") or body.get("unsaved")))
        self.send({"watched": [":".join(map(str, place)) for place in account.watched], "saved": list(account.saved)})


print(f"Pretend Trakt and Simkl at http://127.0.0.1:{PORT}", flush=True)
ThreadingHTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
