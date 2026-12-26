"""Pretends to be a repository of plugins, for trying them out. Usage: dev/plugins.py [port]

Then add http://127.0.0.1:7060 in Add-ons. The first plugin plays dev/sample.mp4 for every title. The second reads a
page as a real one would, has settings, and gives nothing without a key.
"""
import json
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 7060
HERE = f"http://127.0.0.1:{PORT}"
SAMPLE = Path(__file__).with_name("sample.mp4").read_bytes()
MANIFEST = {
    "name": "Pretend plugins", "version": "1.0.0", "scrapers": [
        {"id": "plain", "name": "Plain", "version": "1.0.0", "filename": "plain.js", "description": "Finds a sample"},
        {"id": "page", "name": "Page reader", "version": "2.1.0", "filename": "page.js", "hasSettings": True,
         "description": "Reads a page, and needs a key", "supportedTypes": ["movie", "series"]},
        {"id": "broken", "name": "Broken", "version": "0.1.0", "filename": "broken.js"},
        {"id": "paused", "name": "Paused", "version": "0.1.0", "filename": "plain.js", "enabled": False},
    ],
}
PAGES = {
    "/plain.js": """module.exports.getStreams = async (id, media, season, episode) => [
        { name: `Sample for ${media} ${id} ${season || ''} ${episode || ''}`, url: 'HERE/sample.mp4', quality: '1080p',
          size: '1.2 GB', headers: { Referer: 'HERE/' } }];""",
    "/page.js": """const cheerio = require('cheerio');
        module.exports.onSettings = async () => [
            { type: 'header', label: 'The page reader' },
            { type: 'text', key: 'key', label: 'Key', description: 'Any word will do', isPassword: true },
            { type: 'select', key: 'server', label: 'Server', defaultValue: 'a',
              options: [{ value: 'a', label: 'First' }, { value: 'b', label: 'Second' }] },
            { type: 'toggle', key: 'small', label: 'Small files too', defaultValue: true }];
        module.exports.getStreams = async (id, media) => {
            if (!SCRAPER_SETTINGS.key) return [];
            const $ = cheerio.load(await (await fetch('HERE/list')).text());
            return $('li a').map((i, link) => ({ name: $(link).text() + ' ' + (SCRAPER_SETTINGS.server || 'a') + ' ' + media,
                url: 'HERE' + $(link).attr('href'), quality: '720p' })).get();
        };""",
    "/broken.js": "module.exports.getStreams = () => { throw new Error('This plugin is broken on purpose') };",
    "/list": "<ul><li><a href='/sample.mp4?1'>From a page</a></li><li><a href='/sample.mp4?2'>Another</a></li></ul>",
}


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        path = self.path.split("?")[0]
        body, kind = None, "text/plain; charset=utf-8"
        if path == "/manifest.json":
            body, kind = json.dumps(MANIFEST).encode(), "application/json"
        elif path in PAGES:
            body = PAGES[path].replace("HERE", HERE).encode()
        elif path == "/sample.mp4":
            body, kind = SAMPLE, "video/mp4"
        self.send_response(200 if body else 404)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(body or b"")))
        self.end_headers()
        self.wfile.write(body or b"")

    def log_message(self, form, *values):
        print(self.path, dict(self.headers).get("Referer", ""), flush=True)


print(f"Add {HERE} in Add-ons", flush=True)
ThreadingHTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
