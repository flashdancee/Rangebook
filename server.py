"""Single-user Rangebook library for a loopback Docker port. Standard library only."""
from contextlib import closing
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
import re
import sqlite3
import subprocess
import tempfile
from threading import BoundedSemaphore
from urllib.parse import urlsplit
import sys
import uuid
from engine import store

BASE = Path(__file__).resolve().parent
WEB = BASE / "web"
DATA = Path(os.environ.get("RANGEBOOK_DATA", BASE / "private" / "library"))
STATIC = {"/" + p.name: p for p in WEB.iterdir() if p.is_file() and p.suffix in {".css", ".js", ".html"}}
STATIC["/"] = WEB / "index.html"
TYPES = {".css": "text/css", ".js": "text/javascript", ".html": "text/html"}
MOVIES = {"video/mp4", "video/webm", "video/quicktime", "video/ogg", "video/x-m4v"}
MAX_CLIP = 256 * 1024 * 1024
MAX_STATE = 16 * 1024 * 1024
CAMERA = os.environ.get("RANGEBOOK_CAMERA_URL","").strip()
CAMERA_SLOT = BoundedSemaphore(1)
ANALYSIS = os.environ.get("RANGEBOOK_ANALYSIS")=="1"

def camera_command(url):
    scheme=urlsplit(url).scheme
    if scheme not in {"rtsp","http","https"}:
        raise ValueError("Use RTSP or an HTTP MJPEG feed")
    cmd=["ffmpeg","-nostdin","-loglevel","error","-protocol_whitelist","rtsp,tcp,http,https,tls"]
    if scheme=="rtsp":
        cmd+=["-rtsp_transport","tcp","-allowed_media_types","video","-timeout","8000000"]
    else:
        cmd+=["-rw_timeout","8000000","-f","mpjpeg"]
    return cmd+["-i",url,"-an","-vf","fps=20,scale=min(1280\\,iw):-2","-threads","2",
                "-c:v","mjpeg","-q:v","5","-f","mpjpeg","-boundary_tag","rangeframe","pipe:1"]

def connect():
    return sqlite3.connect(DATA / "rangebook.sqlite3", timeout=20)

def initialize():
    DATA.mkdir(mode=0o700, parents=True, exist_ok=True)
    with closing(connect()) as db, db:
        db.execute("CREATE TABLE IF NOT EXISTS library (id INTEGER PRIMARY KEY, rev INTEGER, content TEXT)")
        db.execute("INSERT OR IGNORE INTO library VALUES(1,0,?)", ('{"tests":[],"rounds":null}',))
        db.execute("CREATE TABLE IF NOT EXISTS clips (id TEXT UNIQUE, mime TEXT, media BLOB, created INTEGER DEFAULT(unixepoch()))")
        store.initialize(db)
        # Pending uploads can outlive an interrupted save. Only discard unlinked originals after a day.
        linked = references(json.loads(db.execute("SELECT content FROM library WHERE id=1").fetchone()[0]))
        expired = db.execute("SELECT id FROM clips WHERE created < unixepoch()-86400").fetchall()
        db.executemany("DELETE FROM clips WHERE id=?", [r for r in expired if r[0] not in linked])

def references(state):
    if not isinstance(state, dict) or not isinstance(state.get("tests"), list):
        raise ValueError("Invalid library")
    groups = state["tests"] + ([state["rounds"]] if state.get("rounds") is not None else [])
    ids = set()
    for group in groups:
        if not isinstance(group, dict) or not isinstance(group.get("shots"), list):
            raise ValueError("Invalid shots")
        for shot in group["shots"]:
            if not isinstance(shot, dict):
                raise ValueError("Invalid shot")
            if shot.get("clip"):
                cid = shot["clip"]["id"]
                if not re.fullmatch("[0-9a-f]{32}",cid):
                    raise ValueError("Invalid clip")
                ids.add(cid)
    return ids

class Handler(BaseHTTPRequestHandler):
    def end_headers(self):
        self.send_header("Cache-Control","no-store")
        self.send_header("Cross-Origin-Resource-Policy","same-origin")
        self.send_header("X-Content-Type-Options","nosniff")
        self.send_header("Content-Security-Policy","default-src 'self'; object-src 'none'; frame-ancestors 'none'; base-uri 'none'; style-src 'self' 'unsafe-inline'; media-src 'self' blob:; img-src 'self' data:")
        super().end_headers()

    def allowed(self, write=False):
        host = self.headers.get("Host","")
        origin = self.headers.get("Origin")
        if (not re.fullmatch(r"(localhost|127\.0\.0\.1)(:\d{1,5})?",host)
                or origin not in (None,"http://"+host)
                or self.headers.get("Sec-Fetch-Site") in ("cross-site","same-site")
                or (write and self.headers.get("X-Rangebook")!="local")):
            self.send_error(403)
            return False
        return True

    def reply(self,data,kind="application/json",status=200):
        if not isinstance(data,bytes):
            data=json.dumps(data,ensure_ascii=False).encode()
        self.send_response(status)
        self.send_header("Content-Type",kind+"; charset=utf-8")
        self.send_header("Content-Length",str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        if not self.allowed():
            return
        if self.path in STATIC:
            page=STATIC[self.path]
            self.reply(page.read_bytes(),TYPES[page.suffix])
        elif self.path=="/health":
            self.reply({"ok":True})
        elif self.path=="/api/engine":
            with closing(connect()) as db:
                self.reply(store.dashboard(db,ANALYSIS))
        elif re.fullmatch("/api/analysis/[0-9a-f]{32}",self.path):
            with closing(connect()) as db:
                self.reply(store.retrieve(db,self.path.rsplit("/",1)[-1]))
        elif self.path=="/api/library":
            with closing(connect()) as db:
                rev, content=db.execute("SELECT rev,content FROM library WHERE id=1").fetchone()
                self.reply({"rev":rev,"state":json.loads(content),"camera":bool(CAMERA)})
        elif self.path=="/api/camera.mjpg" and CAMERA:
            self.stream_camera()
        elif re.fullmatch("/api/clips/[0-9a-f]{32}",self.path):
            try:
                self.video(self.path.rsplit("/",1)[-1])
            except (ConnectionResetError,BrokenPipeError):
                pass  # Browser seeks routinely cancel outstanding reads.
        else:
            self.send_error(404)

    def stream_camera(self):
        # Only the host sets the camera URL. Do not accept browser-supplied URLs.
        if not CAMERA_SLOT.acquire(blocking=False):
            self.send_error(409)
            return
        try:
            proc=subprocess.Popen(camera_command(CAMERA),stdout=subprocess.PIPE,stderr=subprocess.DEVNULL)
            try:
                self.send_response(200)
                self.send_header("Content-Type","multipart/x-mixed-replace; boundary=rangeframe")
                self.end_headers()
                self.connection.settimeout(10)
                while chunk:=proc.stdout.read1(65536):
                    self.wfile.write(chunk)
            finally:
                proc.kill()
                proc.wait()
                proc.stdout.close()
        except (BrokenPipeError,ConnectionResetError,TimeoutError):
            pass
        except (ValueError,FileNotFoundError):
            self.send_error(503)
        finally:
            CAMERA_SLOT.release()

    def video(self,cid):
        with closing(connect()) as db:
            row=db.execute("SELECT rowid,mime,length(media) FROM clips WHERE id=?",(cid,)).fetchone()
            if not row:
                self.send_error(404)
                return
            rowid,mime,size=row
            start,end=0,size-1
            header=self.headers.get("Range")
            if header:
                parts=re.fullmatch(r"bytes=(\d{0,12})-(\d{0,12})",header)
                if not parts or not any(parts.groups()):
                    self.send_error(416)
                    return
                left,right=parts.groups()
                if not left:
                    start=max(0,size-int(right))
                else:
                    start=int(left)
                    if right:
                        end=min(int(right),size-1)
                if start>end:
                    self.send_response(416)
                    self.send_header("Content-Range",f"bytes */{size}")
                    self.end_headers()
                    return
            self.send_response(206 if header else 200)
            if header:
                self.send_header("Content-Range",f"bytes {start}-{end}/{size}")
            self.send_header("Accept-Ranges","bytes")
            self.send_header("Content-Type",mime)
            self.send_header("Content-Length",str(end-start+1))
            self.end_headers()
            with db.blobopen("clips","media",rowid,readonly=True) as blob:
                blob.seek(start)
                left=end-start+1
                while left>0:
                    block=blob.read(min(128*1024,left))
                    if not block:
                        break
                    self.wfile.write(block)
                    left-=len(block)

    def do_POST(self):
        if not self.allowed(True):
            return
        try:
            size=int(self.headers.get("Content-Length","0"))
            self.connection.settimeout(45)
            with closing(connect()) as db:
                if self.path=="/api/benchmark" and ANALYSIS:
                    with db:
                        db.execute("UPDATE engine_state SET requested=1 WHERE id=1")
                    self.reply({"queued":True},status=202)
                elif ANALYSIS and re.fullmatch("/api/analysis/[0-9a-f]{32}",self.path):
                    cid=self.path.rsplit("/",1)[-1]
                    with db:
                        row=store.enqueue(db,cid,replace=True)
                    if row:
                        self.reply({"status":row[0]},status=202)
                    else:
                        self.send_error(404)
                elif self.path=="/api/library":
                    if not 0<size<=MAX_STATE:
                        self.send_error(413)
                        return
                    envelope=json.loads(self.rfile.read(size))
                    state=envelope["state"]
                    new_ids=references(state)
                    with db:
                        db.execute("BEGIN IMMEDIATE")
                        rev,raw=db.execute("SELECT rev,content FROM library WHERE id=1").fetchone()
                        if envelope["rev"]!=rev:
                            self.reply({"error":"Library changed in another tab. Reload before editing."},status=409)
                            return
                        if new_ids-set(r[0] for r in db.execute("SELECT id FROM clips")):
                            raise ValueError("Missing video")
                        previous=references(json.loads(raw))
                        removed=previous-new_ids
                        db.executemany("DELETE FROM clips WHERE id=?",[(i,) for i in removed])
                        if ANALYSIS:
                            for cid in sorted(new_ids-previous):
                                store.enqueue(db,cid)
                        db.execute("UPDATE library SET rev=?,content=? WHERE id=1",(rev+1,json.dumps(state,allow_nan=False)))
                    self.reply({"rev":rev+1})
                elif self.path=="/api/clips":
                    mime=self.headers.get_content_type()
                    if mime not in MOVIES or not 0<size<=MAX_CLIP:
                        self.send_error(415 if mime not in MOVIES else 413)
                        return
                    cid=uuid.uuid4().hex
                    reader=self.rfile
                    if self.headers.get("X-Recording")=="webm" and mime=="video/webm":
                        # MediaRecorder typically omits duration and seek cues.
                        # Remux each bounded browser recording without re-encoding.
                        if size>48*1024*1024:
                            self.send_error(413)
                            return
                        with tempfile.TemporaryDirectory() as tmp:
                            out=Path(tmp)/"capture.webm"
                            result=subprocess.run(["ffmpeg","-loglevel","error","-protocol_whitelist","pipe",
                                "-f","matroska","-i","pipe:0","-map","0:v:0","-map","0:a?","-c","copy",str(out)],
                                input=self.rfile.read(size),stderr=subprocess.DEVNULL,timeout=20)
                            if result.returncode:
                                self.send_error(422)
                                return
                            reader=out.open("rb")
                            size=out.stat().st_size
                    with db:
                        rowid=db.execute("INSERT INTO clips(id,mime,media) VALUES(?,?,zeroblob(?))",(cid,mime,size)).lastrowid
                        with db.blobopen("clips","media",rowid) as blob:
                            while size:
                                chunk=reader.read(min(128*1024,size))
                                if not chunk:
                                    raise ValueError("Short upload")
                                blob.write(chunk)
                                size-=len(chunk)
                    if reader is not self.rfile:
                        reader.close()
                    self.reply({"id":cid,"size":size},status=201)
                else:
                    self.send_error(404)
        except (ValueError,TypeError,KeyError,RecursionError):
            self.send_error(400)
        except (sqlite3.Error,OSError,subprocess.TimeoutExpired):
            self.send_error(503)

if __name__=="__main__":
    os.umask(0o077)
    initialize()
    address=("0.0.0.0",8080) if "--container" in sys.argv else ("127.0.0.1",8787)
    ThreadingHTTPServer(address,Handler).serve_forever()
