"""Disposable loopback server for browser and emulator checks. No external AI."""
import io
import json
from pathlib import Path
import ssl
import subprocess
import sys
import tempfile
import time

import phone
import review
import server
from engine import store


def mock(payload):
    if payload["op"] == "status":
        return dict(ready=True, account=dict(destination="Test coach", model="Offline", subscription=False))
    assert payload["op"] == "review" and payload["confirmed"] is True
    time.sleep(.4)
    return {"review": "What I see\nSample response for " + payload["sheets"][0]["focus"] +
            "\n\nNext five shots\nCount to three on each backswing.\n\nOver the next few sessions\nCompare tempo with your reference."}


def seed(db):
    for i, size in enumerate(("480x270", "270x480", "270x480"), 1):
        movie = server.DATA / f"test-{i}.mp4"
        subprocess.check_call(["ffmpeg", "-loglevel", "error", "-f", "lavfi", "-i",
            "color=c=0x325c42:size="+size+":rate=120:duration=4", "-vf",
            "drawgrid=width=iw/8:height=ih/8:color=white@0.12,drawbox=x=iw/2-4:y=ih/2-4:w=8:h=8:c=yellow:t=fill",
            "-threads", "2", "-c:v", "libx264", "-preset", "ultrafast", "-g", "60", "-movflags", "+faststart",
            "-pix_fmt", "yuv420p", str(movie)])
        video = movie.read_bytes()
        cid = str(i)*32
        meta = dict(id=cid, session="b"*32, club="7I", hand="LH", view="Face on",
                    at=f"2026-08-04T22:34:5{i}-04:00", fps=120, lead=2.45, tail=1.55)
        if i != 1:
            meta["reading"] = dict(kind="full", speed=50+i, vla=14, hla=2, axis=-6.1, spin=4400, back=4310, side=470)
        phone.receive(db, 1, meta, io.BytesIO(video), len(video), True, server.MAX_STATE)
        summary = dict(events=dict(times=[.6,1.6,2,3.3],ratio=2.5),usable=True,aspect=480/270 if i==1 else 270/480,
                       tracked=120, frames=120, fps=30, seconds=4)
        frames = []
        for j in range(120):
            points = [None]*33
            points[0] = [.47+.06*j/120,.18,1]
            for k, x, y in [(11,.4,.28),(12,.6,.28),(13,.42,.4),(14,.58,.4),(15,.5,.5),(16,.5,.5),
                            (23,.42,.52),(24,.58,.52),(25,.4,.7),(26,.6,.7),(27,.37,.88),(28,.63,.88)]:
                points[k] = [x,y,1]
            frames.append([j/30, points, [10]*7])
        with db:
            store.write_result(db, cid, summary, frames)


if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as folder:
        server.DATA = Path(folder)
        server.LAN = None
        server.ANALYSIS = True
        review.ENABLED = True
        review.bridge = mock
        server.initialize()
        with server.connect() as db:
            seed(db)
            if len(sys.argv) > 1:
                # Supply eight older readings without video for the phone's two groups of five.
                state = json.loads(db.execute("SELECT content FROM library").fetchone()[0])
                shot = state["tests"][0]["shots"][0]
                older = [dict(group="A", monitor=dict(shot["monitor"], id=f"{i:032x}", speed=40+i,
                         time=shot["monitor"]["time"]-20+i, axis=i)) for i in range(8)]
                state["tests"][0]["shots"][:0] = older
                db.execute("UPDATE library SET content=?", (json.dumps(state),))
                db.execute("""INSERT INTO coach_reviews VALUES('mock',1,unixepoch(),'Balance',?,
                    '7I','Face on','Test coach','Offline','ready','Synthetic coaching entry',NULL)""",
                    (json.dumps(["2"*32]),))
        tls = len(sys.argv) > 1
        with server.LocalServer(("127.0.0.1", 19433 if tls else 0), server.Handler) as http:
            if tls:
                context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
                qa = Path(sys.argv[1])
                context.load_cert_chain(qa / "cert.pem", qa / "key.pem")
                http.socket = context.wrap_socket(http.socket, server_side=True)
            print(http.server_port, flush=True)
            http.serve_forever()
