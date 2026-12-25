"""Serves this folder on 127.0.0.1:7010 for the package checks.

Python's own `http.server` command looks up the computer's name first, and macOS holds that back with a question.
"""
import functools
import http.server
import pathlib
import socketserver


class Server(socketserver.ThreadingTCPServer):
    allow_reuse_address = True
    daemon_threads = True


folder = str(pathlib.Path(__file__).resolve().parent)
handler = functools.partial(http.server.SimpleHTTPRequestHandler, directory=folder)
Server(("127.0.0.1", 7010), handler).serve_forever()
