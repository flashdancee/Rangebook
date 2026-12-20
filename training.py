"""Transactional, per-golfer training for web and Android. No provider calls here."""
import json
import re
import time
import uuid
from statistics import median

from drills import CATALOG, CLUBS, DEFAULT, GOALS, LENGTHS, WEDGES, summarize, weekly
import performance
import swings


class Conflict(ValueError):
    pass


def initialize(db):
    db.executescript("""
    CREATE TABLE IF NOT EXISTS training_settings(
        owner INTEGER PRIMARY KEY, generation INTEGER NOT NULL DEFAULT 0,
        profile TEXT, equipment TEXT, refs TEXT);
    CREATE TABLE IF NOT EXISTS training_runs(
        id TEXT PRIMARY KEY, owner INTEGER NOT NULL, status TEXT NOT NULL,
        config TEXT NOT NULL, points TEXT NOT NULL, score INTEGER, drill TEXT NOT NULL);
    CREATE UNIQUE INDEX IF NOT EXISTS one_active_run ON training_runs(owner) WHERE status='active';
    CREATE INDEX IF NOT EXISTS runs_by_golfer ON training_runs(owner);
    CREATE TABLE IF NOT EXISTS training_tokens(
        owner INTEGER, token TEXT, PRIMARY KEY(owner,token));
    """)


def settings(db, owner):
    row=db.execute("SELECT profile,equipment,refs FROM training_settings WHERE owner=?",(owner,)).fetchone()
    profile,equipment,refs=(json.loads(x) if x else None for x in (row or (None,None,None)))
    default=("DR","3W","5W","4I","5I","6I","7I","8I","9I","PW","GW","SW","LW")
    if equipment is None:
        equipment={k:dict(label="",loft=None) for k in default}
    return profile or DEFAULT.copy(),equipment,refs or {}


def library(db, owner):
    row=db.execute("SELECT content FROM library WHERE id=?",(owner,)).fetchone()
    if not row:
        raise ValueError("Golfer unavailable")
    return json.loads(row[0])


def pulse(db, owner):
    row=db.execute("""SELECT l.rev,coalesce(t.generation,0),
        (SELECT c.id FROM clips c WHERE c.owner=l.id AND
           instr(l.content,c.id)>0 ORDER BY c.rowid DESC LIMIT 1),
        (SELECT count(*) FROM pose_jobs p JOIN clips c ON c.id=p.clip
            WHERE c.owner=l.id AND p.status='ready'),
        (SELECT count(*) FROM training_runs WHERE status='complete')
        FROM library l LEFT JOIN training_settings t ON t.owner=l.id WHERE l.id=?""",(owner,)).fetchone()
    if not row:
        raise ValueError("Golfer unavailable")
    rev,version,latest,ready,results=row
    return dict(seq=f"{rev}.{version}.{ready}.{results}",rev=rev,latest=latest or "")


def save_run(db, owner, config, points, ended=False):
    summary=summarize(config,points,ended)
    db.execute("""INSERT INTO training_runs VALUES(?,?,?,?,?,?,?)
        ON CONFLICT(id) DO UPDATE SET status=excluded.status, points=excluded.points, score=excluded.score""",
        (config["id"],owner,summary["status"],json.dumps(config),json.dumps(points,allow_nan=False),
         summary["score"],config["drill"]))
    return summary


def active(db, owner):
    row=db.execute("SELECT config,points FROM training_runs WHERE owner=? AND status='active'",(owner,)).fetchone()
    return (json.loads(row[0]),json.loads(row[1])) if row else (None,[])


def qualifies(config, p):
    key=config["drill"]
    if key=="nine" and not p["estimated"]:
        return False
    return key not in ("gapping","wedge") or p["club"]==config["club"]


def sync(db, owner, before, after):
    """Run inside the same transaction as a library write. Never score metadata edits."""
    # Keep training picks in sync when a legacy desktop review is changed or removed.
    def saved_reviews(state):
        return {s["clip"]["id"]:s["clip"].get("review") for _,(_,_,_,s) in swings.links(owner,state)}
    previous, current=saved_reviews(before),saved_reviews(after)
    clear={cid for cid in previous if cid not in current or previous[cid]!=current[cid]}
    if clear:
        refs=settings(db,owner)[2]
        if refs.keys() & clear:
            db.execute("UPDATE training_settings SET refs=? WHERE owner=?",
                       (json.dumps({k:v for k,v in refs.items() if k not in clear}),owner))
    old={m["id"]:(m,cid) for m,cid in performance.readings(before)}
    new={m["id"]:(m,cid) for m,cid in performance.readings(after)}
    changed={k for k in old if k not in new or old[k][1]!=new[k][1]}
    if changed:
        for config,raw,status in db.execute("SELECT config,points,status FROM training_runs WHERE owner=?",
                                           (owner,)).fetchall():
            points=json.loads(raw)
            if not any(p["estimated"] and p["id"] in changed for p in points):
                continue
            kept=[]
            for p in points:
                if p["estimated"]:
                    if p["id"] not in new:
                        continue
                    p["clip"]=new[p["id"]][1]
                kept.append(p)
            # Never revive a finished assessment or publish an incomplete one on the leaderboard.
            ended=status=="ended" or (status=="complete" and len(kept)<len(points))
            save_run(db,owner,json.loads(config),kept,ended)
    if new.keys()<=old.keys():
        return
    config,points=active(db,owner)
    if not config:
        return
    eligible=[]
    for cid in new.keys()-old.keys():
        p=performance.monitor_point(*new[cid])
        if p and p["club"] and p["at"]>=config["created"] and qualifies(config,p):
            eligible.append(p)
    for p in sorted(eligible,key=lambda p:p["at"]):
        points.append(p)
        if save_run(db,owner,config,points)["status"]=="complete":
            break


def required(value, low, high, integer=False):
    if type(value) not in ((int,) if integer else (int,float)) or not low<=value<=high:
        raise ValueError(f"Enter a number between {low} and {high}.")
    return value


def clean(value,limit=100):
    if not isinstance(value,str) or len(value)>limit:
        raise ValueError(f"Use up to {limit} characters.")
    return " ".join(value.split())


def choice(value, allowed):
    if not isinstance(value,str) or value not in allowed:
        raise ValueError("Choose an available option.")
    return value


def mutate(db, owner, body):
    if not isinstance(body,dict):
        raise ValueError("Expected a training action.")
    with db:
        db.execute("BEGIN IMMEDIATE")
        profile,bag,refs=settings(db,owner)
        op=body.get("op")
        config,points=active(db,owner)
        if op=="profile":
            edit=body.get("profile")
            if not isinstance(edit,dict):
                raise ValueError("Select training preferences.")
            item={**profile,**edit}
            profile=dict(goal=choice(item["goal"],GOALS),days=required(item["days"],1,7,True),
                         minutes=required(item["minutes"],10,90,True),focus=clean(item["focus"]),cue=clean(item["cue"]))
            for key in ("handicap","target"):
                profile[key]=required(item[key],-10,54) if item[key] is not None else None
        elif op in ("bag","removeClub"):
            club=choice(body.get("club"),CLUBS)
            if op=="bag":
                loft=body.get("loft")
                bag[club]=dict(label=clean(body.get("label",""),60),loft=None if loft is None else required(loft,0,75))
            else:
                bag.pop(club,None)
        elif op=="reference":
            cid=body.get("clip")
            if type(body.get("enabled")) is not bool or not isinstance(cid,str):
                raise ValueError("Select a saved video.")
            row=next((s for s in performance.scores(db,owner,library(db,owner),refs) if s["clip"]==cid),None)
            if not row or (body["enabled"] and len(row["metrics"])<2):
                raise ValueError("Use a tracked video with a known club, view and timing.")
            refs[cid]=body["enabled"]
        elif op=="start":
            if config:
                raise Conflict("A session is already running. Resume or end it first.")
            key=choice(body.get("drill"),CATALOG)
            spec=CATALOG[key]
            club,target,length=spec["club"],spec["target"],"Full"
            if spec["custom"]:
                club=choice(body.get("club",club),WEDGES if key=="wedge" else CLUBS)
                target=required(body.get("target",target),1,400)
                if key=="wedge":
                    length=choice(body.get("length",length),LENGTHS)
            config=dict(id=uuid.uuid4().hex,drill=key,club=club,target=target,length=length,created=time.time())
            save_run(db,owner,config,[])
        elif op in ("end","manual"):
            if op=="manual":
                token=body.get("token")
                if not isinstance(token,str) or not re.fullmatch("[a-zA-Z0-9_-]{12,64}",token):
                    raise ValueError("This shot needs a valid request ID.")
                if db.execute("SELECT 1 FROM training_tokens WHERE owner=? AND token=?",(owner,token)).fetchone():
                    return
            if not config or config["id"]!=body.get("session"):
                raise Conflict("Session changed. Refresh to see the latest shots.")
            if op=="manual":
                if type(body.get("index")) is not int or len(points)!=body["index"]:
                    raise Conflict("Another shot arrived. Check the new target and try again.")
                p=dict(id="manual-"+token,club=choice(body.get("club"),CLUBS),
                       carry=required(body.get("carry"),0,450),side=required(body.get("side"),-250,250),
                       at=time.time(),estimated=False,shape="Entered",axis=None,speed=None,clip="")
                if not qualifies(config,p):
                    raise ValueError("Use the selected club for calibration or connect a launch monitor for Nine windows.")
                db.execute("INSERT INTO training_tokens VALUES(?,?)",(owner,token))
                points.append(p)
            save_run(db,owner,config,points,op=="end")
        else:
            raise ValueError("Unknown training action.")
        db.execute("""INSERT INTO training_settings VALUES(?,1,?,?,?) ON CONFLICT(owner) DO UPDATE SET
            generation=generation+1,profile=excluded.profile,equipment=excluded.equipment,refs=excluded.refs""",
            (owner,json.dumps(profile),json.dumps(bag),json.dumps(refs)))


def sessions(db,owner):
    for config,raw,status in db.execute("""SELECT config,points,status FROM training_runs
            WHERE owner=? ORDER BY rowid DESC""",(owner,)):
        yield summarize(json.loads(config),json.loads(raw),status=="ended")


def standings(db):
    return [dict(golfer=name,drill=key,score=score) for name,key,score in db.execute(
        """SELECT g.name,t.drill,max(t.score) FROM training_runs t JOIN golfers g ON g.id=t.owner
           WHERE t.status='complete' GROUP BY t.drill,t.owner ORDER BY max(t.score) DESC""")
            if CATALOG[key]["type"]!="Practice"]


def snapshot(db, owner, club=None):
    if db.in_transaction:
        return _snapshot(db,owner,club)
    with db:
        db.execute("BEGIN")
        return _snapshot(db,owner,club)


def _snapshot(db, owner, club):
    state=library(db,owner)
    profile,equipment,refs=settings(db,owner)
    all_points=performance.points(state)
    history=[]
    current=None
    for s in sessions(db,owner):
        if s["status"]=="active":
            current=s
        elif s["count"]:
            history.append(s)
        for p in s["points"]:
            p["calibration"]=s["drill"]=="wedge"
            p["partial"]=s["drill"] in ("warm","darts","ladder","pin","shuffle","nine","combine")
            all_points[p["id"]]=p
    ordered=sorted(all_points.values(),key=lambda p:p["at"],reverse=True)
    bag,matrix=performance.bag_stats(equipment,ordered)
    if club:
        club=choice(club,CLUBS)
        ordered=[p for p in ordered if p["club"]==club]
    # Calibrated distances personalize the initial suggestion. Games and the
    # assessment retain the same rules across golfers, equipment and weeks.
    carries={r["code"]:r["carry"] for r in bag if r["n"]>=5 and 1<=r["carry"]<=400}
    drills=[dict(d,target=round(carries[d["club"]]))
            if d["id"] in ("iron","tempo","curve","driver") and d["club"] in carries else d
            for d in CATALOG.values()]
    linked={s["clip"]["id"] for _,(_,_,_,s) in swings.links(owner,state)}
    return dict(**pulse(db,owner),linked=sorted(linked),profile=profile,goals=list(GOALS),lengths=LENGTHS,
                clubs=[dict(code=k,name=v) for k,v in CLUBS.items()],bag=bag,matrix=matrix,
                drills=drills,active=current,history=history[:30],leaderboard=standings(db),
                plan=weekly(profile,history,time.time()),points=ordered[:300],
                scores=performance.scores(db,owner,state,refs))


def coach_context(db, owner):
    profile,_,_=settings(db,owner)
    lines=["Training goal · "+profile["goal"], f"Practice · {profile['days']} days per week, {profile['minutes']} min each"]
    for key,label in [("focus","Priority"),("cue","Swing thought"),("handicap","Handicap"),("target","Target handicap")]:
        if profile[key] is not None and profile[key]!="":
            lines.append(f"{label} · {profile[key]}")
    recent=[s for s in sessions(db,owner) if s["status"]=="complete"][:3]
    for s in recent:
        lines.append(f"{s['name']} · {s['score']}/100 · {s['summary']}")
        if s["drill"]=="combine":
            lines.append("Skills · "+", ".join(f"{b['title']} {b['score']}/100" for b in s['blocks']))
        elif len(s["points"])>=3:
            side=median(p["side"] for p in s["points"])
            source="includes launch estimates" if any(p["estimated"] for p in s["points"]) else "entered"
            lines.append(f"Median lateral finish · {side:+.1f} yd (positive right, {source})")
    return "\n".join(lines)
