#!/usr/bin/env python3
"""A pretend Nuvio account server, for trying sign-in and sync without a real account.

    python3 account.py [PORT] [SECONDS_UNTIL_APPROVED]
    NUVIO_MAX_API=http://127.0.0.1:PORT cargo build

GET /state shows what the account has. Profile 2 has the PIN 1234. Watch parties are in party.py.
"""
import json
import struct
import sys
import time
import zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

import party

PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 7020
APPROVED = float(sys.argv[2]) if len(sys.argv) > 2 else 4
NOW = int(time.time() * 1000)


def person():
    return {"library": {}, "progress": {}, "watched": {}, "addons": [], "keys": [], "settings": {}, "cursor": 1}


STATE = {"started": 0, "refresh": 1, "calls": [], "devices": [], "people": {1: person(), 2: person()}}
first = STATE["people"][1]
first["library"] = {"dev:lanterns": {"content_id": "dev:lanterns", "content_type": "movie", "name": "Nine Lanterns", "imdb_rating": 8.1, "genres": ["Fantasy"], "added_at": NOW}}
first["progress"] = {
    "dev:seams_s1e2": {"content_id": "dev:seams", "content_type": "series", "video_id": "dev:seams:1:2", "season": 1, "episode": 2, "position": 2700000, "duration": 2800000, "last_watched": NOW - 60000, "progress_key": "dev:seams_s1e2"},
    "dev:halfway": {"content_id": "dev:halfway", "content_type": "movie", "video_id": "dev:halfway", "season": None, "episode": None, "position": 1500000, "duration": 5500000, "last_watched": NOW - 120000, "progress_key": "dev:halfway"},
}
first["watched"] = {"dev:seams|1|1": {"content_id": "dev:seams", "content_type": "series", "title": "Seams", "season": 1, "episode": 1, "watched_at": NOW - 9000000}}
# What the phone app sends: an empty key for a service without one, and services only it knows.
first["keys"] = [
    {"provider": "tmdb", "credential_json": {"api_key": "tmdb-of-alex"}},
    {"provider": "debrid:torbox", "credential_json": {"api_key": ""}},
    {"provider": "introdb", "credential_json": {"api_key": "introdb-of-alex"}},
]
first["settings"]["nuvio-max"] = {"version": 1, "live_tv": [
    {"kind": "xtream", "name": "From the phone", "server": "http://127.0.0.1:9", "username": "alex", "password": "tv-of-alex", "mac": "", "guide_url": None},
]}
PROFILES = [
    {"profile_index": 1, "name": "Alex", "avatar_color_hex": "#1E88E5", "avatar_id": "sunset", "uses_primary_addons": False, "pin_enabled": False},
    {"profile_index": 2, "name": "Kids", "avatar_color_hex": "#43A047", "uses_primary_addons": True, "pin_enabled": True},
]


def tokens():
    STATE["refresh"] += 1
    return {"access_token": f"access-{STATE['refresh']}", "refresh_token": f"refresh-{STATE['refresh']}", "token_type": "bearer", "expires_in": 3600, "user": {"email": "alex@example.com"}}


def mark(item):
    return item["content_id"] if item.get("season") is None else f"{item['content_id']}|{item['season']}|{item['episode']}"


def rpc(name, body):
    if name.startswith("watch_party_"):
        return party.rpc(name, body)
    if name == "start_device_login_session":
        STATE["started"] = time.time()
        return [{"device_code": "device", "user_code": "ABC123", "verification_uri_complete": "https://nuvio.tv/link?code=ABC123", "poll_interval_seconds": 2}]
    if name == "poll_tv_login_session":
        return [{"status": "approved" if time.time() - STATE["started"] > APPROVED else "pending"}]
    if name == "register_current_device":
        STATE["devices"].append(body)
        return None
    if name == "sync_pull_profiles":
        return PROFILES
    if name == "get_avatar_catalog":
        return [{"id": "sunset", "storage_path": "character/sunset.png"}]
    if name == "verify_profile_pin":
        return [{"unlocked": body["p_pin"] == "1234", "retry_after_seconds": 0}]
    me = STATE["people"][body["p_profile_id"]]
    if name == "sync_pull_provider_credentials":
        return me["keys"]
    if name == "sync_pull_profile_settings_blob":
        kept = me["settings"].get(body["p_platform"])
        return [] if kept is None else [{"profile_id": body["p_profile_id"], "settings_json": kept}]
    if name.startswith("sync_get_"):
        return me["cursor"]
    if name == "sync_pull_library":
        return list(me["library"].values())[body["p_offset"]:][:body["p_limit"]]
    if name == "sync_pull_watch_progress":
        return sorted(me["progress"].values(), key=lambda row: -row["last_watched"])[:body["p_limit"]]
    if name == "sync_pull_watched_items":
        return list(me["watched"].values())[(body["p_page"] - 1) * body["p_page_size"]:][:body["p_page_size"]]
    assert body["p_origin_client_id"].startswith("nuvio-mobile-"), "a change has to name its device"
    me["cursor"] += 1
    if name == "sync_push_library_items":
        me["library"].update({item["content_id"]: item for item in body["p_items"]})
    elif name == "sync_delete_library_items":
        for key in body["p_keys"]:
            me["library"].pop(key["content_id"], None)
    elif name == "sync_push_watch_progress":
        me["progress"].update({row["progress_key"]: row for row in body["p_entries"]})
    elif name == "sync_delete_watch_progress":
        for key in body["p_keys"]:
            me["progress"].pop(key, None)
    elif name == "sync_push_watched_items":
        me["watched"].update({mark(item): item for item in body["p_items"]})
    elif name == "sync_delete_watched_items":
        for key in body["p_keys"]:
            me["watched"].pop(mark(key), None)
    elif name == "sync_push_addons":
        me["addons"] = body["p_addons"]
    elif name == "sync_push_provider_credentials":
        me["keys"] = body["p_credentials"]
    elif name == "sync_push_profile_settings_blob":
        me["settings"][body["p_platform"]] = body["p_settings_json"]
    else:
        raise KeyError(name)
    return None


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def do_GET(self):
        url = urlparse(self.path)
        if url.path == "/storage/v1/object/public/avatars/character/sunset.png":
            return self.picture()
        if url.path == "/state":
            return self.answer(200, STATE)
        words = {name: values[0] for name, values in parse_qs(url.query).items()}
        if url.path == "/party":
            return self.answer(200, {"party": party.PARTY, "log": party.LOG[-30:]})
        if url.path == "/sam":
            return self.answer(200, party.sam(words["do"], words))
        if url.path == "/realtime/v1/websocket":
            return party.Line(self).run()
        if not self.signed():
            return self.answer(401, {"message": "JWT expired"})
        if url.path == "/rest/v1/addons":
            who = int(parse_qs(url.query)["profile_id"][0].removeprefix("eq."))
            return self.answer(200, STATE["people"][who]["addons"])
        self.answer(404, {"message": "not here"})

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0))) or "{}")
        url = urlparse(self.path)
        name = url.path.rsplit("/", 1)[-1]
        STATE["calls"].append(name)
        if name == "token":
            if body["refresh_token"] != f"refresh-{STATE['refresh']}":
                return self.answer(400, {"error": "refresh_token_not_found"})
            return self.answer(200, tokens())
        if name == "tv-logins-exchange":
            return self.answer(200, tokens())
        if name not in ("start_device_login_session", "poll_tv_login_session") and not self.signed():
            return self.answer(401, {"message": "JWT expired"})
        if name == "logout":
            return self.answer(204, None)
        try:
            self.answer(200, rpc(name, body))
        except Exception as error:
            STATE["calls"].append(f"FAILED {error!r}")
            self.answer(400, {"message": repr(error)})

    def signed(self):
        return self.headers.get("Authorization") in (f"Bearer access-{STATE['refresh']}", "Bearer access-friend")

    def answer(self, status, body):
        data = b"" if status == 204 else json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def picture(self):
        """A profile's picture: a yellow sun over a red sky."""
        side, rows = 256, bytearray()
        for y in range(side):
            rows.append(0)
            for x in range(side):
                sun = (x - 128) ** 2 + (y - 150) ** 2 < 60 ** 2
                rows += bytes((255, 214, 92) if sun else (150 + y // 3, 40 + y // 4, 90))
        parts = ((b"IHDR", struct.pack(">IIBBBBB", side, side, 8, 2, 0, 0, 0)), (b"IDAT", zlib.compress(bytes(rows))), (b"IEND", b""))
        data = b"\x89PNG\r\n\x1a\n"
        for name, body in parts:
            data += struct.pack(">I", len(body)) + name + body + struct.pack(">I", zlib.crc32(name + body))
        self.send_response(200)
        self.send_header("Content-Type", "image/png")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def log_message(self, *_):
        pass


ThreadingHTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
