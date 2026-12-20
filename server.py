"""Rangebook profiles for a trusted household on a loopback Docker port."""
from contextlib import closing
from functools import lru_cache
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import io
import ipaddress
import zipfile
import os
from pathlib import Path
import re
import shutil
import sqlite3
import subprocess
import tempfile
from threading import BoundedSemaphore
from urllib.parse import urlsplit
import sys
import uuid
from engine import store
import monitor
import review
import swings
import training
import owner
import phone

BASE = Path(__file__).resolve().parent
WEB = BASE / "web"
DATA = Path(os.environ.get("RANGEBOOK_DATA", BASE / "private" / "library"))
STATIC = {"/" + p.name: p for p in WEB.iterdir() if p.is_file() and p.suffix in {".css", ".js", ".html", ".png", ".svg"}}
STATIC["/"] = WEB / "index.html"
TYPES = {".css": "text/css", ".js": "text/javascript", ".html": "text/html", ".png": "image/png", ".svg": "image/svg+xml"}
MOVIES = {"video/mp4", "video/webm", "video/quicktime", "video/ogg", "video/x-m4v"}
MAX_CLIP = 256 * 1024 * 1024
MAX_STATE = 16 * 1024 * 1024
CAMERA = os.environ.get("RANGEBOOK_CAMERA_URL","").strip()
CAMERA_SLOT = BoundedSemaphore(1)
ANALYSIS = os.environ.get("RANGEBOOK_ANALYSIS")=="1"
LAN_IP = os.environ.get("RANGEBOOK_LAN_IP","")
LAN = ipaddress.IPv4Network(os.environ["RANGEBOOK_SUBNET"]) if LAN_IP else None
PROXY = os.environ.get("RANGEBOOK_PROXY_IP","")
HTTPS_HOST = os.environ.get("RANGEBOOK_HTTPS_HOST","")
PUBLIC_CA = Path("/run/Rangebook-Root.cer")
if PROXY or HTTPS_HOST:
    if (not LAN or not ipaddress.IPv4Address(PROXY).is_private
            or not re.fullmatch(r"[a-z0-9-]+(?:\.[a-z0-9-]+)+",HTTPS_HOST)):
        raise ValueError("Configure a private reverse proxy and an internal hostname.")
if LAN and (not LAN.is_private or not ipaddress.IPv4Address(LAN_IP).is_private):
    raise ValueError("Use a private address and private network for LAN access.")


@lru_cache(maxsize=1)
def windows_bundle():
    files = BASE / "connector"
    # The interpreter and wheels are verified at image build time. The only
    # machine-specific setting is the guest address, known at container startup.
    out = io.BytesIO((files/"runtime.zip").read_bytes())
    with zipfile.ZipFile(out,"a",zipfile.ZIP_DEFLATED) as bundle:
        for name in ("rangebook_connector.py","rangebook_sim.py"):
            bundle.write(files/name,"runtime/"+name)
        bundle.writestr("Start Rangebook.cmd",(files/"start_windows.cmd").read_text().replace("\n","\r\n"))
        bundle.writestr("server.txt",LAN_IP+"\r\n")
        bundle.writestr("Instructions.txt",
            "Rangebook for Windows x64  |  Square Home Edition\r\n\r\n"
            "1. Extract All and open Start Rangebook.cmd. Everything is included.\r\n"
            "2. Turn on Square and Bluetooth. Close apps that use Square. Leave GSPro closed.\r\n"
            "3. In the browser, confirm your golfer and choose Live > Square practice.\r\n"
            "4. Choose your club, hand, and camera or Shot data only. Click Start session.\r\n"
            "5. Wait for Ready and, with a camera, at least seven seconds of buffer.\r\n"
            "6. Keep the browser visible. You can minimize the connector window.\r\n"
            "7. Stop the session and wait for saves to finish before closing both windows.\r\n\r\n"
            "Only select GSPro Companion if you want to forward shots to an open game.\r\n")
    return out.getvalue()

def storage_summary(db):
    disk = shutil.disk_usage(DATA)
    clips, size = db.execute("SELECT count(*), coalesce(sum(length(media)),0) FROM clips").fetchone()
    return {"free": disk.free, "used": disk.used, "total": disk.total,
            "reserved": max(0, disk.total - disk.free - disk.used),
            "clips": clips, "videoBytes": size,
            "low": disk.free <= max(3 * 1024**3, disk.total // 10)}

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
        db.execute("CREATE TABLE IF NOT EXISTS golfers(id INTEGER PRIMARY KEY, name TEXT UNIQUE COLLATE NOCASE, hand TEXT NOT NULL)")
        db.execute("INSERT OR IGNORE INTO golfers VALUES(1,'Golfer 1','RH')")
        if 'owner' not in {row[1] for row in db.execute("PRAGMA table_info(clips)")}:
            db.execute("ALTER TABLE clips ADD COLUMN owner INTEGER NOT NULL DEFAULT 1")
        # Cover high-frequency training polls without traversing SQLite's video BLOB pages.
        db.execute("CREATE INDEX IF NOT EXISTS clips_by_golfer ON clips(owner,id)")
        store.initialize(db)
        monitor.initialize(db)
        swings.initialize(db)
        review.initialize(db)
        training.initialize(db)
        # Pending uploads can outlive an interrupted save. Only discard unlinked originals after a day.
        linked = set()
        for raw, in db.execute("SELECT content FROM library"):
            linked.update(references(json.loads(raw)))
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

class LocalServer(ThreadingHTTPServer):
    # Browser asset bursts can coincide with video seeks and connector polls.
    request_queue_size = 64


class Handler(BaseHTTPRequestHandler):
    def log_request(self, code="-", size="-"):
        if code in (200,204) and self.path in ("/api/monitor/control","/api/monitor/device","/api/phone/preview"):
            return
        super().log_request(code,size)

    def end_headers(self):
        self.send_header("Cache-Control","no-store")
        self.send_header("Cross-Origin-Resource-Policy","same-origin")
        self.send_header("X-Content-Type-Options","nosniff")
        self.send_header("Content-Security-Policy","default-src 'self'; object-src 'none'; frame-ancestors 'none'; base-uri 'none'; style-src 'self' 'unsafe-inline'; media-src 'self' blob:; img-src 'self' data: blob:")
        super().end_headers()

    def allowed(self, write=False):
        self.owner=1
        match=re.fullmatch(r"/api/p/([1-9][0-9]{0,8})/(.+)",self.path)
        if match:
            self.owner=int(match[1])
            self.path="/api/"+match[2]
        host = self.headers.get("Host","")
        origin = self.headers.get("Origin")
        scheme = "http"
        valid_host=bool(re.fullmatch(r"(localhost|127\.0\.0\.1)(:\d{1,5})?",host))
        if LAN and not ipaddress.ip_address(self.client_address[0]).is_loopback:
            if PROXY and self.client_address[0]==PROXY:
                scheme = "https"
                try:
                    forwarded = ipaddress.IPv4Address(self.headers.get("X-Forwarded-For",""))
                except ValueError:
                    forwarded = None
                valid_host = (host == HTTPS_HOST and self.headers.get("X-Forwarded-Proto")=="https"
                              and forwarded is not None and forwarded in LAN)
            else:
                valid_host=host==LAN_IP+":8787" and ipaddress.ip_address(self.client_address[0]) in LAN
        if (not valid_host
                or origin not in (None,scheme+"://"+host)
                or self.headers.get("Sec-Fetch-Site") in ("cross-site","same-site")
                or (write and self.headers.get("X-Rangebook")!="local")):
            self.send_error(403)
            return False
        return True

    def reply(self,data,kind="application/json",status=200,cookie=None):
        if not isinstance(data,bytes):
            data=json.dumps(data,ensure_ascii=False).encode()
        self.send_response(status)
        if cookie:
            self.send_header("Set-Cookie",cookie)
        if kind=="application/vnd.android.package-archive":
            self.send_header("Content-Disposition",'attachment; filename="Rangebook.apk"')
        self.send_header("Content-Type",kind+("; charset=utf-8" if kind.startswith("text/") or kind=="application/json" else ""))
        self.send_header("Content-Length",str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def provider_account(self,action=None):
        host=self.headers.get("Host")
        trusted=(self.client_address[0]==PROXY and host==HTTPS_HOST and bool(HTTPS_HOST)) or (
            not LAN and re.fullmatch(r"(localhost|127\.0\.0\.1)(:\d+)?",host))
        if not trusted or not review.ENABLED:
            self.send_error(403)
            return
        admin=owner.paired(self.headers)
        if action is None:
            try:
                result=review.bridge({"op":"status"})
            except (OSError,ValueError):
                self.reply({"error":"Review service unavailable."},status=503)
                return
            self.reply({**result,"owner":admin})
            return
        if not isinstance(action,dict) or not self.headers.get("Origin"):
            self.send_error(403)
            return
        op=action.get("action")
        if op=="pair":
            cookie=owner.pair(action.get("code"))
            if not cookie:
                self.reply({"error":"Invalid or expired owner code."},status=403)
            else:
                self.reply({"paired":True},cookie=cookie)
        elif not admin:
            self.reply({"error":"Pair this browser as the installation owner first."},status=403)
        elif op=="forget":
            (owner.ROOT/"owner-session").unlink(missing_ok=True)
            self.reply({"paired":False},cookie=owner.cookie(""))
        elif op in ("login","cancel","claude","logout"):
            self.reply(review.bridge({"op":"manage","action":op,"key":action.get("key") if op=="claude" else None}))
        else:
            self.send_error(400)

    def do_GET(self):
        if not self.allowed():
            return
        if self.path in STATIC:
            page=STATIC[self.path]
            self.reply(page.read_bytes(),TYPES[page.suffix])
        elif self.path in ("/api/phone","/api/phone/preview","/Rangebook.apk"):
            if HTTPS_HOST and self.headers.get("Host")!=HTTPS_HOST:
                self.send_error(403)
            elif self.path=="/api/phone/preview":
                jpeg=phone.preview.get(self.owner)
                self.reply(jpeg,"image/jpeg",200 if jpeg else 204)
            elif self.path=="/Rangebook.apk":
                _,apk=phone.release(DATA)
                if apk:
                    self.reply(apk.read_bytes(),"application/vnd.android.package-archive")
                else:
                    self.send_error(404)
            else:
                with closing(connect()) as db:
                    profiles=[dict(id=i,name=n,hand=h) for i,n,h in db.execute("SELECT id,name,hand FROM golfers ORDER BY id")]
                    self.reply({"versionCode":phone.release(DATA)[0],"profiles":profiles})
        elif self.path=="/Rangebook-Root.cer" and PROXY and PUBLIC_CA.is_file():
            self.reply(PUBLIC_CA.read_bytes(),"application/pkix-cert")
        elif self.path=="/Rangebook-Windows.zip" and LAN and (BASE/"connector"/"runtime.zip").is_file():
            self.reply(windows_bundle(),"application/zip")
        elif self.path=="/rangebook_connector.py":
            self.reply((BASE / "connector" / "rangebook_connector.py").read_bytes(),"application/octet-stream")
        elif self.path=="/health":
            self.reply({"ok":True})
        elif self.path=="/api/coach/account":
            self.provider_account()
        elif self.path=="/api/storage":
            with closing(connect()) as db:
                self.reply(storage_summary(db))
        elif self.path=="/api/engine":
            with closing(connect()) as db:
                self.reply(store.dashboard(db,ANALYSIS,self.owner))
        elif re.fullmatch("/api/analysis/[0-9a-f]{32}",self.path):
            with closing(connect()) as db:
                cid=self.path.rsplit("/",1)[-1]
                if self.owns(db,cid):
                    self.reply(store.retrieve(db,cid))
                else:
                    self.send_error(404)
        elif re.fullmatch(r"/api/training(?:/pulse|\?club=[0-9A-Za-z]+)?",self.path):
            with closing(connect()) as db:
                try:
                    if self.path.endswith("/pulse"):
                        self.reply(training.pulse(db,self.owner))
                    else:
                        self.reply(training.snapshot(db,self.owner,self.path.partition("?club=")[2]))
                except ValueError as e:
                    self.reply({"error":str(e)},status=400)
        elif self.path in ("/api/swings","/api/coach/history"):
            secure = not HTTPS_HOST or self.headers.get("Host")==HTTPS_HOST
            with closing(connect()) as db:
                if self.path=="/api/swings":
                    result=swings.listing(db,self.owner,review.ENABLED and secure)
                    if result is None:
                        self.send_error(404)
                    else:
                        self.reply(result)
                elif not secure:
                    self.send_error(403)
                else:
                    self.reply(review.history(db,self.owner))
        elif self.path=="/api/library":
            with closing(connect()) as db:
                row=db.execute("SELECT rev,content FROM library WHERE id=?",(self.owner,)).fetchone()
                if not row:
                    self.send_error(404)
                    return
                profiles=[dict(id=i,name=n,hand=h) for i,n,h in db.execute("SELECT id,name,hand FROM golfers ORDER BY id")]
                self.reply({"rev":row[0],"state":json.loads(row[1]),"camera":bool(CAMERA),
                            "profiles":profiles,"httpsHost":HTTPS_HOST,"coach":review.ENABLED})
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
            row=db.execute("SELECT rowid,mime,length(media) FROM clips WHERE id=? AND owner=?",(cid,self.owner)).fetchone()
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

    def owns(self,db,cid):
        return db.execute("SELECT 1 FROM clips WHERE id=? AND owner=?",(cid,self.owner)).fetchone()

    def profile(self,db,body):
        name,hand=body["name"],body["hand"]
        if (not isinstance(name,str) or not 1<=len(name.strip())<=32 or not name.isprintable()
                or hand not in ("LH","RH")):
            raise ValueError("Invalid profile")
        try:
            with db:
                if body["action"]=="create":
                    pid=db.execute("INSERT INTO golfers(name,hand) VALUES(?,?)",(name.strip(),hand)).lastrowid
                    db.execute("INSERT INTO library VALUES(?,0,?)",(pid,'{"tests":[],"rounds":null}'))
                elif body["action"]=="edit":
                    pid=self.owner
                    db.execute("UPDATE golfers SET name=?, hand=? WHERE id=?",(name.strip(),hand,pid))
                else:
                    raise ValueError("Unknown action")
        except sqlite3.IntegrityError:
            self.reply({"error":"Choose a different golfer name."},status=409)
            return
        self.reply({"id":pid})

    def do_POST(self):
        if not self.allowed(True):
            return
        try:
            size=int(self.headers.get("Content-Length","0"))
            self.connection.settimeout(45)
            if self.path=="/api/coach/account":
                if not 0<size<=2048:
                    raise ValueError()
                self.provider_account(json.loads(self.rfile.read(size)))
                return
            with closing(connect()) as db:
                if not db.execute("SELECT 1 FROM golfers WHERE id=?",(self.owner,)).fetchone():
                    self.send_error(404)
                    return
                if self.path in ("/api/phone","/api/phone/preview"):
                    if HTTPS_HOST and self.headers.get("Host")!=HTTPS_HOST:
                        self.send_error(403)
                        return
                    if self.path.endswith("/preview"):
                        if not 0<size<=160000 or self.headers.get_content_type()!="image/jpeg":
                            raise ValueError()
                        phone.preview.put(self.owner,self.rfile.read(size))
                        self.reply({"ok":True})
                    else:
                        raw=self.headers.get("X-Rangebook-Shot","")
                        if len(raw)>2048 or not 8<=size<=MAX_CLIP or self.headers.get_content_type()!="video/mp4":
                            raise ValueError()
                        cid=phone.receive(db,self.owner,json.loads(raw),self.rfile,size,ANALYSIS,MAX_STATE)
                        self.reply({"id":cid},status=201)
                elif self.path=="/api/profile":
                    if not 0<size<=2048:
                        raise ValueError("Invalid profile")
                    self.profile(db,json.loads(self.rfile.read(size)))
                elif self.path=="/api/training":
                    if not 0<size<=4096:
                        raise ValueError()
                    try:
                        training.mutate(db,self.owner,json.loads(self.rfile.read(size)))
                        self.reply(training.snapshot(db,self.owner))
                    except training.Conflict as e:
                        self.reply({"error":str(e)},status=409)
                    except ValueError as e:
                        self.reply({"error":str(e)},status=400)
                elif self.path=="/api/swings":
                    if not 0<size<=MAX_STATE:
                        raise ValueError()
                    if swings.mutate(db,self.owner,json.loads(self.rfile.read(size))):
                        secure = not HTTPS_HOST or self.headers.get("Host")==HTTPS_HOST
                        self.reply(swings.listing(db,self.owner,review.ENABLED and secure))
                    else:
                        self.reply({"error":"Swings changed. Refresh and select again."},status=409)
                elif self.path=="/api/coach" and review.ENABLED:
                    if not 0<size<=2048 or (HTTPS_HOST and self.headers.get("Host")!=HTTPS_HOST):
                        self.send_error(403)
                        return
                    self.reply(review.handle(db,self.owner,json.loads(self.rfile.read(size)),connect))
                elif self.path in ("/api/monitor/device","/api/monitor/control"):
                    if not 0<size<=8192:
                        self.send_error(413)
                        return
                    result=monitor.monitor.handle(db,self.path.rsplit("/",1)[-1],json.loads(self.rfile.read(size)),self.owner)
                    self.reply(result)
                elif self.path=="/api/benchmark" and ANALYSIS:
                    with db:
                        db.execute("UPDATE engine_state SET requested=1 WHERE id=1")
                    self.reply({"queued":True},status=202)
                elif ANALYSIS and re.fullmatch("/api/analysis/[0-9a-f]{32}",self.path):
                    cid=self.path.rsplit("/",1)[-1]
                    with db:
                        row=store.enqueue(db,cid,replace=True) if self.owns(db,cid) else None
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
                        rev,raw=db.execute("SELECT rev,content FROM library WHERE id=?",(self.owner,)).fetchone()
                        if envelope["rev"]!=rev:
                            self.reply({"error":"Library changed in another tab. Reload before editing."},status=409)
                            return
                        if new_ids-set(r[0] for r in db.execute("SELECT id FROM clips WHERE owner=?",(self.owner,))):
                            raise ValueError("Missing video")
                        previous=references(json.loads(raw))
                        removed=previous-new_ids
                        swings.cleanup(db,self.owner,removed)
                        if ANALYSIS:
                            for cid in sorted(new_ids-previous):
                                store.enqueue(db,cid)
                        monitor.acknowledge(db,state,self.owner)
                        training.sync(db,self.owner,json.loads(raw),state)
                        db.execute("UPDATE library SET rev=?,content=? WHERE id=?",(rev+1,json.dumps(state,allow_nan=False),self.owner))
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
                        rowid=db.execute("INSERT INTO clips(id,mime,media,owner) VALUES(?,?,zeroblob(?),?)",(cid,mime,size,self.owner)).lastrowid
                        with db.blobopen("clips","media",rowid) as blob:
                            remaining=size
                            while remaining:
                                chunk=reader.read(min(128*1024,remaining))
                                if not chunk:
                                    raise ValueError("Short upload")
                                blob.write(chunk)
                                remaining-=len(chunk)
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
    LocalServer(address,Handler).serve_forever()
