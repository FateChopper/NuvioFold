"""The pretend account server's watch parties, with one more member called Sam, who does what he is told:

    GET /sam?do=join&code=ABCDEF, then do=ready, loading, leave, play, pause, seek&to=SECONDS, say&text=...,
    media&episode=N, stream&url=..., and end or remove, which the host would do.
GET /party shows the party and what was sent.
"""
import base64
import hashlib
import json
import struct
import threading
import time

LOCK = threading.RLock()
LINES = []
PARTY = {}
LOG = []
SAM = "member-sam"


def now():
    return int(time.time() * 1000)


def key(media):
    return "|".join([media["meta_type"].lower(), media["meta_id"], *("" if media.get(name) is None else str(media[name]) for name in ("season", "episode"))])


def snapshot(me=None):
    inside = {name: PARTY[name] for name in ("id", "code", "host_member_id", "host_only", "media", "playback", "max_members")}
    return {"party": inside, "members": PARTY["members"], "member_id": me, "server_time_ms": now()}


def cast(event, payload, other_than=None):
    LOG.append([event, payload])
    text = {"topic": f"realtime:watch-party:{PARTY.get('id')}", "event": "broadcast", "payload": {"type": "broadcast", "event": event, "payload": payload}, "ref": None}
    for line in list(LINES):
        if line is not other_than:
            line.send(text)


def presence(event, payload):
    for line in list(LINES):
        line.send({"topic": f"realtime:watch-party:{PARTY.get('id')}", "event": event, "payload": payload, "ref": None})


def member(body):
    return {"id": f"member-{body['p_device_id'][-6:]}", "display_name": body["p_display_name"], "avatar_url": body["p_avatar_url"], "avatar_color": body["p_avatar_color"]}


def rpc(name, body):
    with LOCK:
        if name == "watch_party_clock":
            return now()
        if name == "watch_party_enabled":
            return True
        if name == "watch_party_create":
            me = member(body)
            PARTY.clear()
            PARTY.update({"id": f"party-{now()}", "code": "K7M2PQ", "host_member_id": me["id"], "host_only": False, "media": body["p_media"], "playback": None, "max_members": 10, "members": [me], "said": []})
            return snapshot(me["id"])
        if not PARTY or (name == "watch_party_join" and body["p_code"] != PARTY["code"]):
            return {"error": "party_not_found"}
        if name == "watch_party_join":
            me = member(body)
            if all(known["id"] != me["id"] for known in PARTY["members"]):
                PARTY["members"].append(me)
                cast("member_joined", {"member_id": me["id"]})
            return snapshot(me["id"])
        me = f"member-{body['p_device_id'][-6:]}"
        if all(known["id"] != me for known in PARTY["members"]):
            return {"error": "not_member"}
        if name == "watch_party_send_message":
            return {"message": say(me, body["p_body"], body["p_client_id"]) | {"mine": True}}
        if name == "watch_party_list_messages":
            return {"messages": [said for said in PARTY["said"] if said["id"] > body.get("p_after", 0)]}
        if name == "watch_party_update":
            if body.get("p_playback"):
                PARTY["playback"] = body["p_playback"]
            if body.get("p_media"):
                PARTY["media"] = body["p_media"]
                cast("media", {"media": body["p_media"], "playback": body.get("p_playback")})
        elif name == "watch_party_set_host_only":
            PARTY["host_only"] = body["p_host_only"]
            cast("control", {"host_only": body["p_host_only"]})
        elif name == "watch_party_leave":
            leave(me, "left")
            return {"ok": True}
        elif name == "watch_party_end":
            cast("ended", {"reason": "host"})
            PARTY.clear()
            return {"ok": True}
        return snapshot(me)


def leave(who, reason):
    PARTY["members"] = [known for known in PARTY["members"] if known["id"] != who]
    if PARTY["host_member_id"] == who and PARTY["members"]:
        PARTY["host_member_id"] = PARTY["members"][0]["id"]
    cast("member_left", {"member_id": who, "reason": reason, "host_member_id": PARTY["host_member_id"]})


def say(who, text, client=None):
    name = next(known["display_name"] for known in PARTY["members"] if known["id"] == who)
    said = {"id": len(PARTY["said"]) + 1, "member_id": who, "name": name, "body": text, "client_id": client, "sent_at": now(), "mine": False}
    PARTY["said"].append(said)
    cast("chat", said)
    return said


def sam(do, words):
    with LOCK:
        if do == "join":
            PARTY["members"].append({"id": SAM, "display_name": "Sam"})
            cast("member_joined", {"member_id": SAM})
            presence("presence_diff", {"joins": {SAM: {"metas": [{"member_id": SAM, "status": "browsing"}]}}, "leaves": {}})
        elif do in ("ready", "loading", "browsing", "behind"):
            cast("status", {"member_id": SAM, "status": do, "media_key": key(PARTY["media"])})
        elif do in ("play", "pause", "seek"):
            old = last_state()
            at = old["position_ms"] + (0 if old["paused"] else now() - old["at"])
            paused = {"play": False, "pause": True}.get(do, old["paused"])
            cast("state", {**old, "seq": old["seq"] + 1, "member_id": SAM, "paused": paused, "waiting": False, "at": now(), "position_ms": int(float(words["to"]) * 1000) if do == "seek" else at})
        elif do == "say":
            say(SAM, words["text"])
        elif do == "media":
            media = {**PARTY["media"], "episode": int(words["episode"]), "video_id": f"{PARTY['media']['meta_id']}:1:{words['episode']}"}
            PARTY["media"], PARTY["playback"] = media, None
            cast("media", {"media": media, "playback": None})
        elif do == "host":
            PARTY["host_member_id"] = SAM
            cast("member_joined", {"member_id": SAM})
        elif do == "rule":
            PARTY["host_only"] = words["only"] == "1"
            cast("control", {"host_only": PARTY["host_only"]})
        elif do == "stream":
            cast("stream", {"member_id": SAM, "stream": {"media_key": key(PARTY["media"]), "url": words["url"], "name": "Sam's"}})
        elif do == "leave":
            presence("presence_diff", {"joins": {}, "leaves": {SAM: {"metas": [{}]}}})
            leave(SAM, "left")
        elif do == "remove":
            leave(words["who"], "removed")
        elif do == "end":
            cast("ended", {"reason": "host"})
        elif do == "cut":
            for line in list(LINES):
                line.close()
        return {"ok": True}


def last_state():
    return next((payload for event, payload in reversed(LOG) if event == "state"), PARTY["playback"])


class Line:
    """One websocket."""

    def __init__(self, handler):
        self.handler, self.lock, self.id = handler, threading.Lock(), None

    def send(self, message, code=0x81):
        data = message if isinstance(message, bytes) else json.dumps(message).encode()
        head = bytes([code]) + (bytes([len(data)]) if len(data) < 126 else b"\x7e" + struct.pack(">H", len(data)))
        try:
            with self.lock:
                self.handler.wfile.write(head + data)
                self.handler.wfile.flush()
        except OSError:
            pass

    def close(self):
        self.send(b"", 0x88)

    def read(self):
        def take(count):
            data = self.handler.rfile.read(count)
            if len(data) < count:
                raise EOFError
            return data
        first, second = take(2)
        length = second & 127
        if length == 126:
            length = struct.unpack(">H", take(2))[0]
        elif length == 127:
            length = struct.unpack(">Q", take(8))[0]
        mask, data = take(4), take(length)
        return first & 15, bytes(byte ^ mask[at % 4] for at, byte in enumerate(data))

    def run(self):
        accept = base64.b64encode(hashlib.sha1((self.handler.headers["Sec-WebSocket-Key"] + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encode()).digest()).decode()
        self.handler.send_response(101)
        for name, value in (("Upgrade", "websocket"), ("Connection", "Upgrade"), ("Sec-WebSocket-Accept", accept)):
            self.handler.send_header(name, value)
        self.handler.end_headers()
        self.handler.close_connection = True
        try:
            while True:
                code, data = self.read()
                if code == 8:
                    break
                if code == 1:
                    self.hear(json.loads(data))
        except (EOFError, OSError):
            pass
        with LOCK:
            if self in LINES:
                LINES.remove(self)
                presence("presence_diff", {"joins": {}, "leaves": {self.id: {"metas": [{}]}}})

    def hear(self, message):
        event, payload = message["event"], message["payload"]
        reply = {"topic": message["topic"], "event": "phx_reply", "ref": message["ref"], "payload": {"status": "ok", "response": {}}}
        with LOCK:
            if event == "phx_join":
                config = payload["config"]
                good = config["private"] and payload["access_token"].startswith("access-") and message["topic"] == f"realtime:watch-party:{PARTY.get('id')}"
                reply["payload"]["status"] = "ok" if good else "error"
                self.send(reply)
                if good:
                    self.id = config["presence"]["key"]
                    self.send({"topic": message["topic"], "event": "presence_state", "ref": None, "payload": {line.id: {"metas": [getattr(line, "state", {})]} for line in LINES}})
                    LINES.append(self)
            elif event == "presence":
                self.state = payload["payload"]
                presence("presence_diff", {"joins": {self.id: {"metas": [self.state]}}, "leaves": {}})
            elif event == "broadcast":
                cast(payload["event"], payload["payload"], self)
            elif event == "heartbeat":
                self.send(reply)
