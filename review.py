"""Local contact-sheet preview. Only an explicit second request can send it."""
import base64
from contextlib import closing
from concurrent.futures import ThreadPoolExecutor
import sqlite3
from statistics import median
import phone
import swings
import training
from fractions import Fraction
import json
import math
import os
from pathlib import Path
import shutil
import socket
import subprocess
import tempfile
import threading
import time
import uuid

ENABLED = os.getenv("RANGEBOOK_COACH") == "1"
SLOT = threading.Lock()
PENDING = {}
LOCK = threading.Lock()


def bridge(payload):
    with socket.socket(socket.AF_UNIX) as conn:
        conn.settimeout(120 if payload["op"] == "review" else 25)
        conn.connect("/bridge/coach.sock")
        conn.sendall(json.dumps(payload,allow_nan=False).encode()+b"\n")
        with conn.makefile("rb") as reader:
            return json.loads(reader.readline(64000))


def samples(db, rowid, hit):
    # Decode video only. One small chronological contact sheet, no audio or metadata.
    with tempfile.TemporaryDirectory() as folder:
        path=Path(folder)/"clip"
        with db.blobopen("clips","media",rowid,readonly=True) as source, path.open("wb") as dest:
            shutil.copyfileobj(source,dest)
        restrict=["-protocol_whitelist","file","-format_whitelist","mov,mp4,m4a,3gp,3g2,mj2,matroska,webm,ogg"]
        info=subprocess.run(["ffprobe","-v","error",*restrict,"-select_streams","v:0",
                             "-show_entries","stream=avg_frame_rate,width,height:stream_side_data=rotation:format=duration",
                             "-of","json",str(path)],capture_output=True,timeout=6)
        probe=json.loads(info.stdout)
        duration=float(probe.get("format",{}).get("duration","nan"))
        # Preserve high-speed timing near a marked impact. Still send only the six confirmed frames.
        try:
            rate=min(240,max(30,round(Fraction(probe["streams"][0]["avg_frame_rate"]))))
        except (KeyError,IndexError,ZeroDivisionError,ValueError):
            rate=30
        if not math.isfinite(duration) or not .65<=duration<=120 or hit is not None and not 0<=hit<duration:
            raise ValueError()
        # Without a trustworthy timing cue, show a uniform overview for confirmation.
        if hit is None or hit<.35 or duration-hit<.18:
            times=[duration*(i+.35)/6 for i in range(6)]
        else:
            before=min(1.45,hit)
            times=[hit-before*f for f in (1,.53,.22,.08,0)]+[hit+min(.5,(duration-hit)*.65)]
        start=times[0]
        indices=sorted({round((t-start)*rate) for t in times})
        if len(indices)!=6:
            raise ValueError()
        choose="+".join(f"eq(n\\,{n})" for n in indices)
        # Fit the displayed orientation, including Camera2 MP4 display matrices.
        stream = probe["streams"][0]
        width, height = stream["width"], stream["height"]
        if any(abs(s.get("rotation", 0)) % 180 == 90 for s in stream.get("side_data_list", [])):
            width, height = height, width
        cell = "240:426" if width < height else "384:216"
        graph=(f"fps={rate},select={choose},scale={cell}:force_original_aspect_ratio=decrease,"
               f"pad={cell}:(ow-iw)/2:(oh-ih)/2,tile=3x2")
        result=subprocess.run(["ffmpeg","-nostdin","-loglevel","error",*restrict,
            "-threads","2","-ss",str(start),"-i",str(path),"-map","0:v:0","-map_metadata","-1",
            "-vf",graph,"-an","-frames:v","1","-f","image2pipe","-vcodec","mjpeg","-q:v","4","pipe:1"],
            capture_output=True,timeout=15)
        if result.returncode or not result.stdout or len(result.stdout)>900000:
            raise ValueError()
        return {"image":base64.b64encode(result.stdout).decode(),
                "offsets":[round(t-hit,2) for t in times] if hit is not None else None}


FOCUS = ("General improvement", "Contact", "Direction", "Distance and power",
         "Slice or hook", "Balance", "Tempo")
WORKER = ThreadPoolExecutor(max_workers=1, thread_name_prefix="swing-review")


def initialize(db):
    db.execute("""CREATE TABLE IF NOT EXISTS coach_reviews(
        id TEXT PRIMARY KEY, owner INTEGER NOT NULL, created INTEGER NOT NULL,
        focus TEXT, clips TEXT, club TEXT, view TEXT, provider TEXT, model TEXT,
        status TEXT, review TEXT, error TEXT)""")
    # A restart forgets the private in-memory sheets. Never re-submit a paid request.
    db.execute("""UPDATE coach_reviews SET status='failed', error='Server restarted. Check before retrying.'
                  WHERE status IN ('queued','running')""")


def progress(state):
    """Local practice readings, including shots whose videos have been removed."""
    groups, seen = {}, set()
    for group in state["tests"]:
        for shot in group["shots"]:
            m = shot.get("monitor") or {}
            cid, club, hand = m.get("id"), m.get("club"), m.get("hand")
            if (not isinstance(cid, str) or cid in seen or not isinstance(club, str)
                    or club not in phone.clubs or hand not in ("LH", "RH")
                    or type(m.get("time")) not in (float, int)
                    or type(m.get("speed")) not in (float, int)
                    or not 0 < m["speed"] <= 110 or not 0 < m["time"] < 4102444800):
                continue
            seen.add(cid)
            groups.setdefault((club, hand), []).append(m)
    candidates = [(key, rows) for key, rows in groups.items() if len(rows) >= 5]
    if not candidates:
        return None
    (club, hand), rows = max(candidates, key=lambda pair:max(r["time"] for r in pair[1]))
    rows.sort(key=lambda m:m["time"], reverse=True)

    def metrics(batch):
        axes = [m["axis"] for m in batch if type(m.get("axis")) in (float, int) and abs(m["axis"])<=180]
        return dict(speed=round(median(m["speed"] for m in batch)/.44704, 1),
                    axis=round(median(axes), 1) if len(axes)==5 else None)

    return dict(club=phone.clubs[club], hand=hand, recent=metrics(rows[:5]),
                prior=metrics(rows[5:10]) if len(rows)>=10 else None)


def history(db, owner):
    reviews, jobs = [], []
    for rid, created, focus, clips, club, view, provider, model, status, text, error in db.execute(
        """SELECT id,created,focus,clips,club,view,provider,model,status,review,error
           FROM coach_reviews WHERE owner=? ORDER BY created DESC,rowid DESC""", (owner,)):
        item = dict(id=rid, created=created, focus=focus, clips=json.loads(clips), club=club,
                    view=view, provider=provider, model=model)
        if status == 'ready':
            reviews.append(dict(item, review=text))
        else:
            jobs.append(dict(item, status=status, error=error))
    row = db.execute("SELECT content FROM library WHERE id=?", (owner,)).fetchone()
    return dict(reviews=reviews, jobs=jobs, progress=progress(json.loads(row[0])) if row else None)


def previous_text(db, owner, previous):
    if not previous:
        return ""
    if not isinstance(previous, str):
        raise ValueError()
    row = db.execute("""SELECT review FROM coach_reviews
                        WHERE owner=? AND id=? AND status='ready'""", (owner, previous)).fetchone()
    if not row:
        raise ValueError()
    return row[0][:1400]


def inputs(db, owner, choices):
    if not isinstance(choices, list) or not 1 <= len(choices) <= 2:
        raise ValueError()
    state = json.loads(db.execute("SELECT content FROM library WHERE id=?", (owner,)).fetchone()[0])
    links = list(swings.links(owner, state))
    rows = {}
    for choice in choices:
        if not isinstance(choice, dict):
            raise ValueError()
        cid = choice["id"]
        hit = choice.get("impact")
        if not isinstance(cid, str) or cid in rows or (hit is not None and
                (type(hit) not in (int, float) or not math.isfinite(hit) or not 0 <= hit <= 120)):
            raise ValueError()
        matches = [(k, item) for k, item in links if item[3]["clip"]["id"] == cid]
        match = next(((k, item) for k, item in matches if choice.get("key", k) == k), None)
        row = db.execute("SELECT rowid FROM clips WHERE id=? AND owner=?", (cid, owner)).fetchone()
        if not match or not row:
            raise ValueError()
        _, (number, group, index, shot) = match
        monitor = shot.get("monitor") or {}
        readings = {k:round(monitor[k], 2) for k in ("speed", "vla", "hla", "axis", "spin")
                    if type(monitor.get(k)) in (int, float) and abs(monitor[k]) <= 20000}
        meta = swings.attributes(group, shot)
        # Only canonical, known choices may leave the server. Never forward custom strings.
        for key, options in (("view", ("Face on", "Down the line")), ("hand", ("LH", "RH")),
                             ("club", phone.clubs)):
            value = choice.get(key, meta[key])
            if not isinstance(value, str):
                continue
            if key == "club":
                value = next((k for k, label in phone.clubs.items()
                              if value.casefold() in (k.casefold(), label.casefold())), "")
            if value in options:
                readings[key] = value
        # Bind a preview to one link. Appending another group mustn't redirect it to a paired copy.
        identity = (number == -1, group.get("id"), index, len(matches), monitor.get("id"))
        rows[cid] = (row[0], hit, readings, identity)
    return rows


def valid(db, owner, item):
    choices, old, previous, sheets, _ = item
    rows = inputs(db, owner, choices)
    if "training" in sheets[0] and sheets[0]["training"] != training.coach_context(db, owner):
        raise ValueError()
    if rows != old or previous_text(db, owner, previous) != sheets[0].get("previous", ""):
        raise ValueError()


def send(item):
    _, _, _, sheets, account = item
    return bridge(dict(op="review", confirmed=True, sheets=sheets, account=account))


def perform(connect, owner, rid, item):
    with closing(connect()) as db:
        try:
            with db:
                changed = db.execute("""UPDATE coach_reviews SET status='running'
                    WHERE owner=? AND id=? AND status='queued'""", (owner, rid)).rowcount
                if not changed:
                    return
                valid(db, owner, item)
            # No database write lock while waiting on the provider.
            result = send(item)
            text = result.get("review")
            error = None if text else result.get("error") or "No coaching returned."
        except (OSError, ValueError, TypeError, KeyError, sqlite3.Error, subprocess.TimeoutExpired):
            text, error = None, "Review unavailable. Check the swing and connection before retrying."
        with db:
            db.execute("""UPDATE coach_reviews SET status=?,review=?,error=? WHERE id=? AND owner=?""",
                       ("failed" if error else "ready", text, error, rid, owner))


def handle(db, owner, data, connect=None):
    if not isinstance(data, dict):
        raise ValueError()
    if data.get("op") == "confirm" and data.get("confirmed") is True:
        with LOCK:
            pending = PENDING.pop((owner, data["ticket"]), None)
        if not pending or pending[0] < time.monotonic():
            return {"error":"Preview expired. Open the review again."}
        _, item = pending
        if connect is None:
            valid(db, owner, item)
            return send(item)
        _, rows, _, sheets, account = item
        rid = uuid.uuid4().hex
        launch = sheets[0]["launch"]
        with db:
            db.execute("BEGIN IMMEDIATE")
            valid(db, owner, item)
            if db.execute("SELECT count(*) FROM coach_reviews WHERE status IN ('queued','running')").fetchone()[0] >= 6:
                return {"error":"Review queue full. Try again after the current reviews finish."}
            db.execute("""INSERT INTO coach_reviews VALUES(?,?,unixepoch(),?,?,?,?,?,?,'queued',NULL,NULL)""",
                       (rid, owner, sheets[0]["focus"], json.dumps(list(rows)),
                        launch.get("club",""), launch.get("view",""), account["destination"], account["model"]))
        job = WORKER.submit(perform, connect, owner, rid, item)
        if data.get("background") is True:
            return {"job":rid}
        # Compatibility with older web pages expecting a synchronous result.
        job.result()
        row = db.execute("SELECT review,error FROM coach_reviews WHERE id=?", (rid,)).fetchone()
        return {"review":row[0]} if row and row[0] else {"error":row[1] if row else "Swing removed."}
    focus = data.get("focus", FOCUS[0])
    if data.get("op") != "preview" or focus not in FOCUS:
        raise ValueError()
    previous = data.get("previous")
    context = previous_text(db, owner, previous)
    details = training.coach_context(db, owner) if data.get("useProfile") is True else ""
    choices = data["clips"]
    rows = inputs(db, owner, choices)
    if not SLOT.acquire(False):
        return {"error":"Another preview is being prepared. Try again shortly."}
    try:
        status = bridge({"op":"status"})
        account = status["account"]
        if not status["ready"]:
            return {"error":f"Check {account['destination']} sign-in or key file on the server. No frames were sent."}
        sheets = [dict(samples(db, rowid, hit), launch=launch) for rowid, hit, launch, _ in rows.values()]
        sheets[0]["focus"] = focus
        if details:
            sheets[0]["training"] = details
        if context:
            sheets[0]["previous"] = context
        ticket = uuid.uuid4().hex
        key = (owner, ticket)
        with LOCK:
            if len(PENDING) >= 6:
                PENDING.pop(next(iter(PENDING)))
            PENDING[key] = (time.monotonic()+180, (choices, rows, previous, sheets, account))
        def expire():
            with LOCK:
                PENDING.pop(key, None)
        timer = threading.Timer(180, expire)
        timer.daemon = True
        timer.start()
        return {"ticket":ticket, "sheets":sheets, "focus":focus, "context":context, "training":details, **account}
    finally:
        SLOT.release()
