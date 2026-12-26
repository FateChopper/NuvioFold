"""A pretend friends service on port 7021, with a few people who exist already.

GET /do?what=invite|request|accept|online makes one of them do something, and GET /log shows what the app sent.
"""
import json
import re
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

CODES = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
LOG = []
PEOPLE = {}
TOKENS = {}
FRIENDS, SENT, BLOCKED = set(), set(), set()
INVITES = []


def add(id, name, code, colour, sharing, seen, activity=()):
    PEOPLE[id] = {"id": id, "name": name, "avatar_url": None, "avatar_color": colour, "code": code, "sharing": sharing, "parties": 2 if id == "ada" else 0, "seen": time.time() - seen, "activity": list(activity)}


def media(type, id, title, ago, season=None, episode=None, finished=False):
    return {"type": type, "id": id, "title": title, "poster": None, "season": season, "episode": episode, "finished": finished, "at": time.time() - ago}


add("ada", "Ada", "ADAADAAD", "#d9480f", True, 20, [media("series", "tt0000001", "Seams", 90, 1, 2), media("movie", "tt0000002", "Low tide", 9000, finished=True), media("movie", "tt0000003", "The long way", 200000)])
add("ben", "Ben Okafor", "BENBENBE", "#2b8a3e", True, 7200, [media("movie", "tt0000002", "Low tide", 100000, finished=True), media("series", "tt0000004", "Harbour lights", 5000, 3, 11)])
add("cleo", "Cleo", "CLEQCLEQ", None, False, 900000)
add("dov", "Dov", "DQVDQVDQ", "#5f3dc4", False, 60)
add("eve", "Eve", "EVEEVEEV", "#c2255c", True, 60, [media("movie", "tt0000005", "Glasshouse", 3000)])


def pair(a, b):
    return frozenset((a, b))


def shown(person, friend):
    ago = lambda at: int(time.time() - at)
    known = {name: person[name] for name in ("id", "name", "avatar_url", "avatar_color", "sharing")}
    if friend:
        activity = [{**{k: v for k, v in one.items() if k != "at"}, "ago": ago(one["at"])} for one in person["activity"]] if person["sharing"] else []
        known.update(parties=person["parties"], seen_ago=ago(person["seen"]) if person["sharing"] else None, activity=activity)
    return known


def snapshot(me):
    of = lambda match, friend=False: [shown(person, friend) for id, person in PEOPLE.items() if match(id)]
    return {
        "me": {name: PEOPLE[me][name] for name in ("id", "name", "avatar_url", "avatar_color", "code", "sharing")},
        "friends": of(lambda id: pair(me, id) in FRIENDS, True),
        "received": of(lambda id: (id, me) in SENT),
        "sent": of(lambda id: (me, id) in SENT),
        "blocked": of(lambda id: (me, id) in BLOCKED),
        "invites": [{**invite, "from": shown(PEOPLE[invite["from"]], False)} for invite in INVITES if invite["to"] == me],
    }


def befriend(a, b):
    FRIENDS.add(pair(a, b))
    SENT.difference_update({(a, b), (b, a)})


def part(a, b):
    FRIENDS.discard(pair(a, b))
    SENT.difference_update({(a, b), (b, a)})


def call(name, body):
    token = body.pop("p_token")
    assert re.fullmatch("[0-9a-f]{64}", token)
    if name == "start":
        assert 1 <= len(body["p_name"]) <= 40
        if token not in TOKENS:
            TOKENS[token] = f"me{len(TOKENS)}"
            add(TOKENS[token], "", "K7M2PQRS", None, False, 0)
            for friend in ("ada", "ben", "cleo"):
                befriend(TOKENS[token], friend)
            SENT.add(("dov", TOKENS[token]))
        PEOPLE[TOKENS[token]].update(name=body["p_name"], avatar_url=body["p_avatar_url"], avatar_color=body["p_avatar_color"])
    if token not in TOKENS:
        return {"error": "unknown"}
    me = TOKENS[token]
    PEOPLE[me]["seen"] = time.time()
    if name in ("start", "sync"):
        pass
    elif name == "request":
        other = next((id for id, person in PEOPLE.items() if person["code"] == body["p_code"]), None)
        if other is None:
            return {"error": "not_found"}
        if other == me:
            return {"error": "own_code"}
        if pair(me, other) in FRIENDS:
            return {"error": "already_friends"}
        befriend(me, other) if (other, me) in SENT else SENT.add((me, other))
    elif name == "answer":
        befriend(me, body["p_person"]) if body["p_accept"] else part(me, body["p_person"])
    elif name == "remove":
        part(me, body["p_person"])
    elif name == "block":
        if body["p_blocked"]:
            part(me, body["p_person"])
            BLOCKED.add((me, body["p_person"]))
        else:
            BLOCKED.discard((me, body["p_person"]))
    elif name == "set_sharing":
        PEOPLE[me]["sharing"] = body["p_sharing"]
        PEOPLE[me]["activity"] = PEOPLE[me]["activity"] if body["p_sharing"] else []
    elif name == "new_code":
        PEOPLE[me]["code"] = "NEWCQDEX"
    elif name == "watching":
        one = body["p_media"]
        assert set(one) == {"type", "id", "title", "poster", "season", "episode"}, one
        rest = [known for known in PEOPLE[me]["activity"] if known["id"] != one["id"]]
        PEOPLE[me]["activity"] = [{**one, "finished": body["p_finished"], "at": time.time()}, *rest]
        return {"ok": True}
    elif name == "shared":
        return {"activity": shown(PEOPLE[me], True)["activity"]}
    elif name == "unshare":
        PEOPLE[me]["activity"] = [known for known in PEOPLE[me]["activity"] if known["id"] != body["p_id"]]
        return {"ok": True}
    elif name == "invite":
        assert len(body["p_party_code"]) == 6
        return {"invited": [id for id in body["p_people"] if id != "cleo"]}
    elif name == "invite_answer":
        INVITES[:] = [invite for invite in INVITES if invite["id"] != body["p_invite"]]
    elif name == "delete":
        del PEOPLE[TOKENS.pop(token)]
        return {"ok": True}
    else:
        return {"error": "invalid"}
    return snapshot(me)


def do(what, code):
    me = next(iter(TOKENS.values()))
    if what == "invite":
        INVITES.append({"id": f"invite-{len(LOG)}", "to": me, "from": "ada", "party_code": code, "type": "series", "media_id": "tt0000001", "title": "Seams", "poster": None, "season": 1, "episode": 2})
    if what == "request":
        SENT.add(("eve", me))
    if what == "accept":
        for a, b in [pair for pair in SENT if pair[0] == me]:
            befriend(a, b)
    if what == "online":
        for id in ("ada", "ben"):
            PEOPLE[id]["seen"] = time.time()
        PEOPLE["ada"]["activity"][0]["at"] = time.time()


class Handler(BaseHTTPRequestHandler):
    def answer(self, status, value):
        body = json.dumps(value).encode()
        self.send_response(status)
        self.send_header("content-type", "application/json")
        self.send_header("content-length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers["content-length"])))
        name = self.path.removeprefix("/rest/v1/rpc/friends_")
        try:
            assert self.headers["apikey"]
            LOG.append([name, {key: value for key, value in body.items() if key != "p_token"}])
            self.answer(200, call(name, body))
        except (AssertionError, KeyError) as error:
            LOG.append(["wrong", name, repr(error)])
            self.answer(400, {"message": repr(error)})

    def do_GET(self):
        url = urlparse(self.path)
        asked = {key: values[0] for key, values in parse_qs(url.query).items()}
        if url.path == "/do":
            do(asked.get("what"), asked.get("code", "K7M2PQ"))
        self.answer(200, LOG)

    def log_message(self, *_):
        pass


if __name__ == "__main__":
    ThreadingHTTPServer(("127.0.0.1", 7021), Handler).serve_forever()
