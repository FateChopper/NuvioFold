#!/usr/bin/env python3
"""Pretends to be an indexer and a news server, for trying Usenet out without an account.

    dev/usenet.py [PORT] [NEWS_PORT]

In Settings under Usenet add the indexer http://127.0.0.1:7070 with the key "good", and the news server 127.0.0.1 with
the port 7071, without encryption, with the name "me" and the password "secret". Every title has a release that plays
dev/sample.mp4, one for another title, and one whose parts are gone.
"""
import re
import socketserver
import sys
import threading
import zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlsplit
from xml.sax.saxutils import escape

PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 7070
NEWS_PORT = int(sys.argv[2]) if len(sys.argv) > 2 else 7071
HERE = f"http://127.0.0.1:{PORT}"
SAMPLE = Path(__file__).with_name("sample.mp4").read_bytes()
PART = 400_000
PARTS = [SAMPLE[at:at + PART] for at in range(0, len(SAMPLE), PART)]
CAPS = """<?xml version="1.0"?><caps><limits max="100" default="100"/><searching>
<search available="yes" supportedParams="q"/><tv-search available="yes" supportedParams="q,imdbid,season,ep"/>
<movie-search available="yes" supportedParams="q,imdbid"/></searching></caps>"""


def encode(number):
    """A part as news servers hold it, in yEnc."""
    data, at = PARTS[number], number * PART
    lines, line = [], bytearray()
    for byte in data:
        code = (byte + 42) % 256
        if code in (0, 10, 13, 61) or (code == 46 and not line):
            line += bytes([61, (code + 64) % 256])
        else:
            line.append(code)
        if len(line) >= 128:
            lines.append(bytes(line))
            line = bytearray()
    if line:
        lines.append(bytes(line))
    head = f"=ybegin part={number + 1} total={len(PARTS)} line=128 size={len(SAMPLE)} name=film.mp4"
    head += f"\r\n=ypart begin={at + 1} end={at + len(data)}\r\n"
    end = f"\r\n=yend size={len(data)} part={number + 1} pcrc32={zlib.crc32(data):08x}\r\n"
    return head.encode() + b"\r\n".join(lines) + end.encode()


ENCODED = [encode(number) for number in range(len(PARTS))]


def nzb(kind):
    segments = "".join(
        f'<segment bytes="{len(ENCODED[number])}" number="{number + 1}">{kind}-{number}@pretend</segment>'
        for number in range(len(PARTS)))
    return f"""<?xml version="1.0"?><nzb xmlns="http://www.newzbin.com/DTD/2003/nzb"><file poster="me" date="1700000000"
 subject="&quot;film.mp4&quot; yEnc (1/{len(PARTS)})"><groups><group>alt.pretend</group></groups>
 <segments>{segments}</segments></file></nzb>"""


class Indexer(BaseHTTPRequestHandler):
    def do_GET(self):
        url = urlsplit(self.path)
        asked = {name: values[0] for name, values in parse_qs(url.query).items()}
        print({**asked, "path": url.path}, flush=True)
        if url.path.startswith("/get/"):
            return self.give(nzb(url.path.rsplit("/", 1)[-1]))
        if asked.get("t") == "caps":
            return self.give(CAPS)
        if asked.get("apikey") != "good":
            return self.give('<error code="100" description="Incorrect user credentials"/>')
        episode = f".S{int(asked['season']):02}E{int(asked.get('ep', 1)):02}" if "season" in asked else ""
        name = re.sub(r"\W+", ".", asked.get("q", "x7f9a2b1"))
        names = [(f"{name}{episode}.1080p.WEB.x264-GOOD", "good"), (f"{name}{episode}.2160p.REMUX-GONE", "gone")]
        if episode:
            names.append((f"{name}.S09E09.720p-OTHER", "good"))
        items = "".join(
            f"""<item><title>{escape(title)}</title><pubDate>Fri, 25 Dec 2020 10:00:00 +0000</pubDate>
            <enclosure url="{HERE}/get/{kind}" length="{len(SAMPLE)}" type="application/x-nzb"/></item>"""
            for title, kind in names)
        self.give(f'<rss xmlns:newznab="x"><channel><newznab:response total="{len(names)}"/>{items}</channel></rss>')

    def give(self, text):
        self.send_response(200)
        self.send_header("Content-Length", str(len(text.encode())))
        self.end_headers()
        self.wfile.write(text.encode())

    def log_message(self, *_):
        pass


class News(socketserver.StreamRequestHandler):
    def handle(self):
        def say(text):
            self.wfile.write(text.encode() + b"\r\n")

        say("200 Pretend news server")
        user, known = "", False
        for line in self.rfile:
            words = line.decode("latin-1").split()
            order = words[0].upper() if words else ""
            if order == "AUTHINFO" and words[1].upper() == "USER":
                user = words[2]
                say("381 Password")
            elif order == "AUTHINFO":
                known = (user, words[2]) == ("me", "secret")
                say("281 Welcome" if known else "481 Wrong")
            elif order == "QUIT":
                return say("205 Bye")
            elif not known:
                say("480 Sign in first")
            elif order == "DATE":
                say("111 20261226120000")
            elif order in ("BODY", "ARTICLE", "STAT", "HEAD"):
                kind, number = words[1].strip("<>").split("@")[0].split("-")
                if kind != "good":
                    say("430 No such article")
                    continue
                say(f"{ {'BODY': 222, 'ARTICLE': 220, 'STAT': 223, 'HEAD': 221}[order]} 0 {words[1]}")
                if order in ("ARTICLE", "HEAD"):
                    say(f"Message-ID: {words[1]}")
                if order == "ARTICLE":
                    say("")
                if order in ("ARTICLE", "BODY"):
                    self.wfile.write(ENCODED[int(number)])
                if order != "STAT":
                    say(".")
            else:
                say("500 What?")


class NewsServer(socketserver.ThreadingTCPServer):
    allow_reuse_address = daemon_threads = True


if __name__ == "__main__":
    news = NewsServer(("127.0.0.1", NEWS_PORT), News)
    threading.Thread(target=news.serve_forever, daemon=True).start()
    print(f"Add the indexer {HERE} and the news server 127.0.0.1:{NEWS_PORT}", flush=True)
    ThreadingHTTPServer(("127.0.0.1", PORT), Indexer).serve_forever()
