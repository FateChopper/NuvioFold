# SPDX-License-Identifier: GPL-3.0-only
"""Expose only the emulator APK's chaptered sample on runner loopback."""
from contextlib import contextmanager
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import re
from threading import Event, Thread
from zipfile import ZipFile


class MovieHandler(BaseHTTPRequestHandler):
    def do_HEAD(self):
        self.serve(False)

    def do_GET(self):
        self.serve(True)

    def serve(self, body):
        if self.path != '/moonrise.mkv':
            return self.send_error(404)
        data = self.server.movie
        size = len(data)
        start, end = 0, size - 1
        span = self.headers.get('Range')
        if span is not None:
            match = re.fullmatch(r'bytes=(\d{0,19})-(\d{0,19})', span)
            if not match or not any(match.groups()):
                return self.send_error(400)
            first, last = match.groups()
            if first:
                start = int(first)
                if last:
                    end = min(end, int(last))
            else:
                start = max(0, size - int(last))
            if start > end:
                self.send_response(416)
                self.send_header('Content-Range', f'bytes */{size}')
                self.end_headers()
                return
        self.send_response(206 if span else 200)
        self.send_header('Content-Type', 'video/x-matroska')
        self.send_header('Accept-Ranges', 'bytes')
        self.send_header('Content-Length', str(end - start + 1))
        if span:
            self.send_header('Content-Range', f'bytes {start}-{end}/{size}')
        self.end_headers()
        if body:
            try:
                self.wfile.write(memoryview(data)[start:end + 1])
                if span:
                    self.server.ranged.set()
            except (BrokenPipeError, ConnectionResetError):
                pass  # ExoPlayer can cancel a read on seek.


@contextmanager
def chapter_movie(adb):
    port = 'tcp:19861'
    with ThreadingHTTPServer(('127.0.0.1', 19861), MovieHandler) as server:
        with ZipFile('test/smoke.apk') as apk:
            server.movie = apk.read('assets/moonrise.mkv')
        server.ranged = Event()
        adb('reverse', port, port)
        worker = Thread(target=server.serve_forever, daemon=True)
        worker.start()
        try:
            yield server.ranged
        finally:
            server.shutdown()
            worker.join()
            adb('reverse', '--remove', port)
