#!/usr/bin/env python3
"""A pretend TV provider with invented channels, for trying Live TV without the internet.

    python3 channels.py VIDEO [PORT] [CHANNELS]

The playlist is at /list.m3u and names its guide. The same channels are behind an Xtream login (any name, the
password "right") and a Stalker portal (any MAC address). Every channel plays VIDEO again and again. Needs ffmpeg.
"""
import json
import os
import subprocess
import sys
import time
from html import escape
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

VIDEO = os.path.abspath(sys.argv[1])
PORT = int(sys.argv[2]) if len(sys.argv) > 2 else 7030
MANY = int(sys.argv[3]) if len(sys.argv) > 3 else 400
HOST = f"http://{os.environ.get('ADDON_HOST', '127.0.0.1')}:{PORT}"
GROUPS = ["News", "Sport", "Films", "Series", "Children", "Music", "Nature, travel", "Local"]
NAMES = ["Harbour", "Northlight", "Meridian", "Pine", "Copper", "Lantern", "Orbit", "Tidal", "Summit", "Juniper"]
SHOWS = ["Morning Table", "The Long Coast", "Second Half", "Night Ferry", "Paper Planets", "Kitchen Shift", "Snowline", "Quiet Machines"]
COLOURS = ["e4572e", "2e86ab", "f3a712", "3d9970", "b04a9d", "5f6caf"]


def name(at):
    return f"{NAMES[at % 10]} {GROUPS[at % 8].split(',')[0]}" + (f" {at // 40 + 1}" if at >= 40 else "")


def playlist():
    yield f'#EXTM3U url-tvg="{HOST}/guide.xml"\n'
    for at in range(MANY):
        logo = f' tvg-logo="{HOST}/logo/{at}.png"' if at % 5 else ""
        yield f'#EXTINF:-1 tvg-id="ch{at}" group-title="{GROUPS[at % 8]}"{logo},{name(at)}\n{HOST}/live/{at}.ts\n'


def guide():
    stamp = lambda at: time.strftime("%Y%m%d%H%M%S +0000", time.gmtime(at))
    yield '<?xml version="1.0" encoding="UTF-8"?>\n<tv>\n'
    for at in range(MANY):
        yield f'<channel id="ch{at}"><display-name>{escape(name(at))}</display-name></channel>\n'
    now = int(time.time())
    for at in range(MANY):
        if at % 9 == 8:
            continue
        long = 1800 + at % 4 * 900
        start = now // 1800 * 1800 - long * (at % 2)
        for number in range(10):
            show = SHOWS[(at + number) % 8]
            about = f"<desc>{show} looks at what happens when the weather, the people and the plans all change at once.</desc>"
            yield f'<programme start="{stamp(start)}" stop="{stamp(start + long)}" channel="ch{at}"><title>{show}</title>{about}</programme>\n'
            start += long
    yield "</tv>\n"


def xtream(wants):
    if wants.get("password") != "right":
        return {"user_info": {"auth": 0}}
    match wants.get("action"):
        case "get_live_categories":
            return [{"category_id": str(at), "category_name": name} for at, name in enumerate(GROUPS)]
        case "get_live_streams":
            return [{"stream_id": at, "name": name(at), "epg_channel_id": f"ch{at}", "category_id": str(at % 8), "stream_icon": f"{HOST}/logo/{at}.png"} for at in range(MANY)]
    return {"user_info": {"auth": 1, "allowed_output_formats": ["ts", "m3u8"]}}


def stalker(wants, token):
    if wants["action"] == "handshake":
        return {"token": "box"}
    if token != "Bearer box":
        return {}
    match wants["action"]:
        case "get_genres":
            return [{"id": str(at), "title": name} for at, name in enumerate(GROUPS)]
        case "get_all_channels":
            return {"data": [{"name": name(at), "cmd": f"ffrt http://localhost/ch/{at}", "xmltv_id": f"ch{at}", "tv_genre_id": str(at % 8)} for at in range(MANY)]}
        case "create_link":
            return {"cmd": f"ffmpeg {HOST}/live/{wants['cmd'].rsplit('/', 1)[1]}.ts"}
    return {}


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *_):
        pass

    def do_GET(self):
        kinds = {"/list.m3u": ("audio/x-mpegurl", playlist), "/guide.xml": ("application/xml", guide)}
        if self.path in kinds:
            kind, text = kinds[self.path]
            return self.answer(kind, "".join(text()).encode())
        address = urlparse(self.path)
        wants = {key: values[0] for key, values in parse_qs(address.query).items()}
        if address.path == "/player_api.php":
            return self.answer("application/json", json.dumps(xtream(wants)).encode())
        if address.path == "/portal.php":
            return self.answer("text/javascript", json.dumps({"js": stalker(wants, self.headers.get("Authorization"))}).encode())
        if address.path == "/xmltv.php":
            return self.answer("application/xml", "".join(guide()).encode())
        if self.path.startswith("/logo/"):
            at = int(self.path[6:].split(".")[0])
            words = ["ffmpeg", "-loglevel", "error", "-f", "lavfi", "-i"]
            words += [f"color=0x{COLOURS[at % 6]}:s=160x{160 if at % 2 else 90}", "-frames:v", "1", "-f", "image2pipe", "-c:v", "png", "-"]
            return self.answer("image/png", subprocess.run(words, capture_output=True).stdout)
        if self.path.startswith("/live/"):  # /live/3.ts, or /live/user/password/3.ts
            self.send_response(200)
            self.send_header("Content-Type", "video/mp2t")
            self.end_headers()
            words = ["ffmpeg", "-loglevel", "error", "-re", "-stream_loop", "-1", "-i", VIDEO, "-map", "0:v:0", "-map", "0:a:0?"]
            stream = subprocess.Popen(words + ["-c", "copy", "-f", "mpegts", "-"], stdout=subprocess.PIPE)
            try:
                while data := stream.stdout.read(8192):
                    self.wfile.write(data)
            except OSError:
                pass
            return stream.kill()
        self.send_error(404)

    def answer(self, kind, body):
        self.send_response(200)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


ThreadingHTTPServer(("", PORT), Handler).serve_forever()
