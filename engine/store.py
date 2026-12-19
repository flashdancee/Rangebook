"""Local queue shared by the Rangebook API and one offline worker."""
import json
import time
import zlib


def initialize(db):
    db.executescript("""
        CREATE TABLE IF NOT EXISTS pose_jobs(
          clip TEXT PRIMARY KEY, status TEXT NOT NULL, progress INTEGER DEFAULT 0,
          summary TEXT, result BLOB, error TEXT, changed INTEGER DEFAULT(unixepoch())
        );
        CREATE TRIGGER IF NOT EXISTS clean_pose AFTER DELETE ON clips
          BEGIN DELETE FROM pose_jobs WHERE clip=old.id; END;
        CREATE TABLE IF NOT EXISTS engine_state(
          id INTEGER PRIMARY KEY, heartbeat INTEGER, stats TEXT, benchmark TEXT,
          requested INTEGER NOT NULL DEFAULT 0
        );
        INSERT OR IGNORE INTO engine_state(id) VALUES(1);
    """)


def enqueue(db, cid, replace=False):
    if replace:
        db.execute("""UPDATE pose_jobs SET status='queued',progress=0,error=NULL,
                   summary=NULL,result=NULL,changed=unixepoch()
                   WHERE clip=? AND status IN ('failed','ready')""", (cid,))
    db.execute("""INSERT OR IGNORE INTO pose_jobs(clip,status)
                SELECT id,'queued' FROM clips WHERE id=?""",(cid,))
    return db.execute("SELECT status FROM pose_jobs WHERE clip=?", (cid,)).fetchone()


def write_result(db, cid, summary, frames):
    payload = zlib.compress(json.dumps(frames, separators=(',',':'), allow_nan=False).encode(), 4)
    db.execute("""UPDATE pose_jobs SET status='ready',progress=100,summary=?,result=?,
                changed=unixepoch() WHERE clip=?""",
               (json.dumps(summary,allow_nan=False),payload,cid))


def retrieve(db, cid):
    row = db.execute("SELECT status,progress,summary,result,error FROM pose_jobs WHERE clip=?",(cid,)).fetchone()
    if not row:
        return {"status":"idle"}
    status,percent,summary,result,error=row
    return {"status":status,"progress":percent,"error":error,
            "summary":json.loads(summary) if summary else None,
            "frames":json.loads(zlib.decompress(result)) if result else []}


def dashboard(db, enabled, owner=None):
    hb,stats,bench,requested=db.execute(
        "SELECT heartbeat,stats,benchmark,requested FROM engine_state WHERE id=1").fetchone()
    jobs={}
    query="SELECT clip,status,progress,error,summary FROM pose_jobs"
    if owner is not None:
        query+=" WHERE clip IN (SELECT id FROM clips WHERE owner=?)"
    for key,status,progress,err,info in db.execute(query+" ORDER BY changed DESC", () if owner is None else (owner,)):
        jobs[key]={"status":status,"progress":progress,"error":err,
                   "summary":json.loads(info) if info else None}
    return {"enabled":enabled,"online":bool(enabled and hb and time.time()-hb<20),
            "stats":json.loads(stats or '{}'),"jobs":jobs,"benchmark":json.loads(bench or '{}'),
            "benchmarkPending":bool(requested)}
