"""Local contact-sheet preview. Only an explicit second request can send it."""
import base64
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
                             "-show_entries","stream=avg_frame_rate:format=duration",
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
        graph=(f"fps={rate},select={choose},scale=384:216:force_original_aspect_ratio=decrease,"
               "pad=384:216:(ow-iw)/2:(oh-ih)/2,tile=3x2")
        result=subprocess.run(["ffmpeg","-nostdin","-loglevel","error",*restrict,
            "-threads","2","-ss",str(start),"-i",str(path),"-map","0:v:0","-map_metadata","-1",
            "-vf",graph,"-an","-frames:v","1","-f","image2pipe","-vcodec","mjpeg","-q:v","4","pipe:1"],
            capture_output=True,timeout=15)
        if result.returncode or not result.stdout or len(result.stdout)>900000:
            raise ValueError()
        return {"image":base64.b64encode(result.stdout).decode(),
                "offsets":[round(t-hit,2) for t in times] if hit is not None else None}


def inputs(db,owner,choices):
    if not isinstance(choices,list) or not 1<=len(choices)<=2:
        raise ValueError()
    state=json.loads(db.execute("SELECT content FROM library WHERE id=?",(owner,)).fetchone()[0])
    by_id={}
    for group in [*state["tests"],state.get("rounds") or {"shots":[]}]:
        for shot in group["shots"]:
            if shot.get("clip"):
                by_id.setdefault(shot["clip"]["id"],shot)
    rows={}
    for choice in choices:
        if not isinstance(choice,dict):
            raise ValueError()
        cid=choice["id"]
        hit=choice.get("impact")
        if cid not in by_id or cid in rows or (hit is not None and
            (type(hit) not in (int,float) or not math.isfinite(hit) or not 0<=hit<=120)):
            raise ValueError()
        row=db.execute("SELECT rowid FROM clips WHERE id=? AND owner=?",(cid,owner)).fetchone()
        if not row:
            raise ValueError()
        shot=by_id[cid]
        monitor=shot.get("monitor") or {}
        # Explicit allow-list. No free text, names, dates, IDs or notes in Codex input.
        readings={k:round(monitor[k],2) for k in ("speed","vla","hla","axis","spin")
                  if type(monitor.get(k)) in (int,float) and abs(monitor[k])<=20000}
        for key, options in (("view",("Face on","Down the line")),("hand",("LH","RH")),
                             ("club",("DR","3W","5W","7W","4I","5I","6I","7I","8I","9I","PW","SW","LW","PT"))):
            if monitor.get(key) in options:
                readings[key]=monitor[key]
        rows[cid]=(row[0],hit,readings)
    return rows


def handle(db,owner,data):
    if not isinstance(data,dict):
        raise ValueError()
    if data.get("op")=="confirm" and data.get("confirmed") is True:
        with LOCK:
            item=PENDING.pop((owner,data["ticket"]),None)
        if not item or item[0]<time.monotonic():
            return {"error":"Preview expired. Open the review again."}
        _,choices,sheets,account=item
        inputs(db,owner,choices)  # Revoked clip or changed golfer?
        return bridge({"op":"review","confirmed":True,"sheets":sheets,"account":account})
    if data.get("op")!="preview":
        raise ValueError()
    choices=data["clips"]
    rows=inputs(db,owner,choices)
    if not SLOT.acquire(False):
        return {"error":"Another preview is being prepared. Try again shortly."}
    try:
        status=bridge({"op":"status"})
        account=status["account"]
        if not status["ready"]:
            return {"error":f"Check {account['destination']} sign-in or key file on the server. No frames were sent."}
        sheets=[dict(samples(db,rowid,hit),launch=launch) for rowid,hit,launch in rows.values()]
        ticket=uuid.uuid4().hex
        key=(owner,ticket)
        with LOCK:
            if len(PENDING)>=6:
                PENDING.pop(next(iter(PENDING)))
            PENDING[key]=(time.monotonic()+180,choices,sheets,account)
        def expire():
            with LOCK:
                PENDING.pop(key,None)
        timer=threading.Timer(180,expire)
        timer.daemon=True
        timer.start()
        return {"ticket":ticket,"sheets":sheets,**account}
    finally:
        SLOT.release()
