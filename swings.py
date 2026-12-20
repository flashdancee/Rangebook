"""Profile-scoped replay links. A key identifies one shot in a specific revision."""
from collections import Counter
import json
import re


def initialize(db):
    db.execute("""CREATE TABLE IF NOT EXISTS retired(
        id TEXT PRIMARY KEY, owner INTEGER NOT NULL)""")


def links(owner, state):
    groups = list(enumerate(state["tests"]))
    if state.get("rounds"):
        groups.append((-1, state["rounds"]))
    # Phone groups have random stable IDs. A new group may arrive while a preview is open.
    names = Counter(str(t.get("id", "")) for t in state["tests"])
    for number, group in groups:
        gid = str(group.get("id") or "")
        stable = number >= 0 and re.fullmatch("[a-zA-Z0-9_-]{1,64}", gid) and names[gid] == 1
        label = "g"+gid if stable else str(number)
        for index, shot in enumerate(group["shots"]):
            if shot.get("clip"):
                cid = shot["clip"]["id"]
                yield f"{owner}.{label}.{index}.{cid}", (number, group, index, shot)


def attributes(group, shot):
    monitor = shot.get("monitor") or {}
    clip = shot["clip"]
    return dict(club=monitor.get("club") or shot.get("club") or group.get("club") or "",
                view=(clip.get("review") or {}).get("view") or monitor.get("view") or
                     (group.get("cue") if group.get("cue") in ("Face on","Down the line") else ""),
                hand=monitor.get("hand") or clip.get("hand") or "")


def listing(db, owner, coach):
    # One snapshot for the revision, shared counts, metadata and job summaries.
    if not db.in_transaction:
        db.execute("BEGIN")
    row = db.execute("SELECT rev,content FROM library WHERE id=?", (owner,)).fetchone()
    if not row:
        return None
    rev, raw = row
    import training
    picks = training.settings(db, owner)[2]
    items = dict(links(owner, json.loads(raw)))
    count = Counter(s["clip"]["id"] for _, _, _, s in items.values())
    totals = Counter(cid for ids, in db.execute(
        "SELECT clips FROM coach_reviews WHERE owner=? AND status='ready'", (owner,))
        for cid in json.loads(ids))
    media = {cid: (size, status, json.loads(summary or '{}')) for cid, size, status, summary in db.execute(
        """SELECT c.id,length(c.media),p.status,p.summary FROM clips c
           LEFT JOIN pose_jobs p ON p.clip=c.id WHERE c.owner=?""", (owner,))}
    result = []
    for key, (num, group, index, shot) in items.items():
        clip = shot["clip"]
        cid = clip["id"]
        if cid not in media:
            continue
        size, status, summary = media[cid]
        marks = clip.get("marks") or [None]*3
        phases = (summary.get("events") or {}).get("times")
        hit = marks[2] if len(marks) == 3 else None
        if hit is None:
            cue = clip.get("triggerAt") if clip.get("squareTail") else None
            hit = phases[2] if phases else None
            if isinstance(cue, (float, int)) and cue > .75 and (hit is None or abs(hit-(cue-.45))>.55):
                hit = round(cue-.45, 3)
        meta = attributes(group, shot)
        meta["club"] = shot.get("club") or group.get("club") or meta["club"]
        result.append(dict(key=key, id=cid, **meta, number=index+1,
            date=group.get("date") or shot.get("round") or "",
            time=shot.get("savedAt") or shot.get("time") or "",
            course=num == -1, shared=count[cid], source=group.get("source") or "",
            hasData=bool(num == -1 or shot.get("monitor") or shot.get("carry") is not None or
                         shot.get("side") is not None or not group.get("videoOnly")),
            size=size, fps=clip.get("fps") or summary.get("fps") or 0, marks=marks, impact=hit,
            phases=phases, added=clip.get("added") or 0, monitor=shot.get("monitor"),
            reference=picks.get(cid, bool((clip.get("review") or {}).get("reference"))),
            analysis=status or "idle", historyCount=totals[cid]))
    result.sort(key=lambda x: x["added"], reverse=True)
    return dict(rev=rev, swings=result, coach=coach)


def cleanup(db, owner, removed):
    if not removed:
        return
    # Retain only opaque IDs for idempotent offline phone retries.
    db.executemany("INSERT OR IGNORE INTO retired VALUES(?,?)", [(cid, owner) for cid in removed])
    db.executemany("DELETE FROM clips WHERE id=? AND owner=?", [(cid, owner) for cid in removed])
    affected = [(rid,) for rid, ids in db.execute("SELECT id,clips FROM coach_reviews WHERE owner=?", (owner,))
                if removed.intersection(json.loads(ids))]
    db.executemany("DELETE FROM coach_reviews WHERE id=?", affected)


def mutate(db, owner, body):
    if not isinstance(body, dict) or body.get("action") not in ("delete", "detach"):
        raise ValueError()
    keys = body.get("keys")
    if (not isinstance(keys, list) or not keys or not all(isinstance(k, str) for k in keys)
            or len(keys) != len(set(keys)) or type(body.get("rev")) is not int):
        raise ValueError()
    with db:
        db.execute("BEGIN IMMEDIATE")
        rev, raw = db.execute("SELECT rev,content FROM library WHERE id=?", (owner,)).fetchone()
        if rev != body["rev"]:
            return False
        state = json.loads(raw)
        items = dict(links(owner, state))
        if not set(keys).issubset(items):
            raise ValueError()
        chosen = [items[k] for k in keys]
        delete = body["action"] == "delete"
        if delete and any(num == -1 for num, *_ in chosen):
            raise ValueError()
        candidates = set()
        empty = set()
        for num, group, index, shot in sorted(chosen, key=lambda item: item[2], reverse=True):
            candidates.add(shot.pop("clip")["id"])
            shot.pop("timing", None)
            if delete:
                del group["shots"][index]
                if not group["shots"] and not (group.get("notes") or "").strip():
                    empty.add(num)
        for num in sorted(empty, reverse=True):
            del state["tests"][num]
        remaining = {s["clip"]["id"] for _, (_, _, _, s) in links(owner, state)}
        cleanup(db, owner, candidates - remaining)
        import training
        training.sync(db,owner,json.loads(raw),state)
        db.execute("UPDATE library SET rev=?,content=? WHERE id=?",
                   (rev+1, json.dumps(state, allow_nan=False), owner))
    return True
