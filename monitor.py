"""One local connector and one browser control lease. SQLite owns the shot inbox."""
import json
import math
import re
import threading
import time

CLUBS = "DR 3W 5W 7W 4I 5I 6I 7I 8I 9I PW SW LW PT".split()
MODES = ("square", "gspro")
HANDS = ("LH", "RH")
VIEWS = ("Down the line", "Face on", "Other")
LEASE = 12
ONLINE = 5


def initialize(db):
    db.execute("""CREATE TABLE IF NOT EXISTS monitor_shots(
        id TEXT PRIMARY KEY, arrived REAL NOT NULL, payload TEXT, owner INTEGER NOT NULL)""")


def identifier(value):
    if not isinstance(value, str) or not re.fullmatch(r"[0-9a-f]{32}", value):
        raise ValueError("Invalid ID")
    return value


def choice(value, options):
    if value not in options:
        raise ValueError("Invalid setting")
    return value


def number(value, low, high):
    if type(value) not in (int, float) or not low <= value <= high or not math.isfinite(value):
        raise ValueError("Invalid reading")
    return value


def settings(obj):
    return dict(session=identifier(obj["session"]), mode=choice(obj["mode"], MODES),
                club=choice(obj["club"], CLUBS), hand=choice(obj["hand"], HANDS),
                view=choice(obj["view"], VIEWS))


def reading(obj):
    result = settings(obj)
    putt = choice(obj["kind"], ("full", "putt")) == "putt"
    result.update(id=identifier(obj["id"]), kind=obj["kind"],
                  time=number(obj["time"], 1, 4102444800),
                  speed=number(obj["speed"], .01, 15 if putt else 110),
                  vla=number(obj["vla"], -90, 90), hla=number(obj["hla"], -90, 90),
                  delivery=choice(obj["delivery"], ("practice", "sent", "offline", "uncertain")))
    if not putt:
        result.update(spin=number(obj["spin"], 0, 20000), axis=number(obj["axis"], -180, 180),
                      back=number(obj["back"], -32768, 32767), side=number(obj["side"], -32768, 32767))
    return result


def acknowledge(db, state, owner):
    # Same transaction as saving the journal. Retain only opaque IDs for retry deduplication.
    for group in state["tests"]:
        if group.get("monitor"):
            db.executemany("UPDATE monitor_shots SET payload=NULL WHERE id=? AND owner=? AND payload IS NOT NULL",
                           [(identifier(s["monitor"]["id"]),owner) for s in group["shots"] if s.get("monitor")])


def store_shot(db, shot, delay, profile):
    with db:
        if type(profile) is not int or not db.execute("SELECT 1 FROM golfers WHERE id=?",(profile,)).fetchone():
            raise ValueError("Unknown golfer")
        db.execute("INSERT OR IGNORE INTO monitor_shots VALUES(?,?,?,?)",
                   (shot["id"], time.time()-delay, json.dumps(shot, allow_nan=False), profile))
    return shot["id"]


class Monitor:
    def __init__(self):
        self.lock = threading.Lock()
        self.controller = self.device = None
        self.deadline = self.last_seen = 0
        self.status = {}

    def handle(self, db, route, body, profile=1):
        if not isinstance(body, dict):
            raise ValueError("Object expected")
        with self.lock:
            now = time.monotonic()
            if now >= self.deadline:
                self.controller = None
            if route == "device":
                return self.exchange(db, body, now)
            operation = choice(body["op"], ("start", "pulse", "stop", "peek", "reading"))
            owner = identifier(body["session"])
            busy = bool(self.controller and (self.controller["session"] != owner or self.controller["profile"] != profile))
            if operation == "reading":
                if busy or not self.controller or not self.controller.get("direct"):
                    raise ValueError("No active browser session")
                # Attribute the shot to the lease, even if the golfer just changed club.
                shot = reading(dict(body["shot"],session=owner,view=self.controller["view"],
                                    mode="square",delivery="practice"))
                return {"received": store_shot(db,shot,number(body["delay"],0,1e9),profile)}
            if not busy:
                if operation == "start" or (operation == "pulse" and self.controller):
                    config = dict(settings(body), profile=profile)
                    if body.get("direct") is True:
                        if config["mode"] != "square":
                            raise ValueError("Browser Bluetooth is for Square practice")
                        config["direct"]=True
                    if operation=="pulse" and self.controller.get("direct")!=config.get("direct"):
                        raise ValueError("Transport changed")
                    self.controller = config
                    self.deadline = now + LEASE
                elif operation == "stop":
                    self.controller = None
            online = self.device is not None and now - self.last_seen < ONLINE
            rows = db.execute("""SELECT payload,arrived FROM monitor_shots
                              WHERE owner=? AND payload IS NOT NULL ORDER BY rowid LIMIT 100""",(profile,)).fetchall()
            shots = [dict(json.loads(raw), age=max(0, time.time()-arrival)) for raw, arrival in rows]
            return dict(busy=busy, active=bool(self.controller and not busy), online=online,
                        device=self.status if online and not busy else {}, pending=shots if not busy else [])

    def exchange(self, db, body, now):
        peer = identifier(body["peer"])
        if self.device and peer != self.device and now-self.last_seen < ONLINE:
            return {"busy": True, "control": None}
        self.device = peer
        self.last_seen = now
        self.status = {k: str(body.get(k, ""))[:96] for k in ("square", "gspro", "club", "hand", "session")}
        # A running Windows helper must never race a browser for the same device.
        response = {"control": None if self.controller and self.controller.get("direct") else self.controller}
        if body.get("shot") is not None:
            shot = reading(body["shot"])
            delay = number(body["delay"], 0, 1e9)
            response["received"] = store_shot(db,shot,delay,body["shot"]["profile"])
        return response


monitor = Monitor()
