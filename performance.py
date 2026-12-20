"""Local estimates and repeatability. Raw readings and camera frames stay in the studio."""
from collections import OrderedDict
from functools import lru_cache
from threading import Lock
from math import cos, hypot, log, pi, radians, sin, sqrt
from statistics import median, mean

from engine import store
from drills import CLUBS, LENGTHS, WEDGES
import swings


def numeric(v):
    return type(v) in (float,int) and abs(v)<1e9


def code(value):
    if not isinstance(value,str):
        return ""
    value=value.replace(" ","").upper()
    if value in CLUBS:
        return value
    if len(value)==2 and value[::-1] in CLUBS and value[-1].isdigit():
        return value[::-1]
    return next((k for k,v in CLUBS.items() if v.replace(" ","").upper()==value),"")


@lru_cache(maxsize=8192)
def flight(speed, vla, hla, spin, axis):
    """Extend the web carry model with lateral lift and horizontal launch direction."""
    r=.02135
    k=.5*1.225*pi*r*r/.0459
    dt=.02
    angle=radians(vla)
    direction=radians(hla)
    tilt=radians(axis)
    surface=spin*pi/30*r
    x=y=z=0.
    vx,vy,vz=speed*cos(angle),speed*sin(angle),0.
    for _ in range(800):
        v=hypot(vx,vy,vz)
        if v<.01:
            break
        ratio=max(.04,min(.5,surface/v))
        drag=.1403-.3406*ratio*log(ratio)+.3747*ratio**1.5
        lift=(.3996+.1583*log(ratio)+.0379/sqrt(ratio))*min(1,surface/(.04*v))
        vert,side=lift*cos(tilt),lift*sin(tilt)
        ax=-k*v*(drag*vx+vert*vy+side*vz)
        ay=k*v*(vert*vx-drag*vy)-9.81
        az=k*v*(side*vx-drag*vz)
        dx,dy,dz=(dt*(velocity+a*dt/2) for velocity,a in ((vx,ax),(vy,ay),(vz,az)))
        if y+dy<=0:
            frac=-y/dy if dy<0 else 0
            x+=dx*frac
            z+=dz*frac
            return (round((x*cos(direction)-z*sin(direction))/.9144,1),
                    round((z*cos(direction)+x*sin(direction))/.9144,1))
        x+=dx
        y+=dy
        z+=dz
        vx+=dt*ax
        vy+=dt*ay
        vz+=dt*az
        surface*=.9992
    return None


def monitor_point(m, clip=""):
    fields=[m.get(k) for k in ("speed","vla","hla","spin","axis")]
    if m.get("kind")!="full" or not all(map(numeric,fields)):
        return None
    if type(m.get("time")) not in (int,float) or not 0<m["time"]<=4102444800:
        return None
    speed,vla,hla,spin,axis=fields
    if not (0<speed<=110 and -90<=vla<90 and abs(hla)<=90 and 0<=spin<=20000 and abs(axis)<=180):
        return None
    end=flight(*fields)
    if end is None:
        return None
    hand=-1 if m.get("hand")=="LH" else 1
    start=hla*hand
    turn=axis*hand
    curve="Straight" if abs(turn)<=3 else "Fade" if turn>0 else "Draw"
    shape=curve if abs(turn)<12 else ("Slice" if turn>0 else "Hook")
    if abs(start)>2:
        shape=("Push" if start>0 else "Pull")+(" "+shape.lower() if shape!="Straight" else "")
    return dict(id=m["id"],club=code(m.get("club")),clip=clip,carry=end[0],side=end[1],
                speed=round(speed/.44704,1),axis=axis,launch=vla,start=hla,at=m["time"],
                estimated=True,shape=shape,curve=curve,length="Full",score=None,hit=None,
                target=0,miss=None)


def readings(state):
    for group in state["tests"]:
        for shot in group["shots"]:
            m=shot.get("monitor")
            if isinstance(m,dict) and isinstance(m.get("id"),str) and m["id"]:
                yield m, (shot.get("clip") or {}).get("id","")


def points(state):
    output={}
    for m,clip in readings(state):
        p=monitor_point(m,clip)
        if p and p["club"]:
            output.setdefault(p["id"],p)
    # Include existing measured practice tests. No example shots, putts or course rounds.
    for group in state["tests"]:
        for i,s in enumerate(group["shots"]):
            club=code(s.get("club") or group.get("club"))
            if s.get("monitor") or not club or not numeric(s.get("carry")) or not numeric(s.get("side")):
                continue
            cid=f"practice-{group.get('id')}-{i}"
            c=s.get("clip") or {}
            stamp=c.get("added") or (int(group["id"]) if str(group.get("id","")).isdigit() and len(str(group["id"]))==13 else 0)
            output[cid]=dict(id=cid,clip=c.get("id",""),club=club,carry=s["carry"],side=s["side"],
                             speed=None,axis=None,at=stamp/1000 if type(stamp) in (int,float) else 0,
                             estimated=False,shape="Entered",length="Full",score=None,hit=None,target=0,miss=None)
    return output


def bag_stats(equipment, shots):
    result=[]
    matrix=[]
    for club,name in CLUBS.items():
        items=[p for p in shots if p["club"]==club]
        if club in WEDGES:
            for length in LENGTHS:
                group=[p["carry"] for p in items if p["length"]==length and p.get("calibration")]
                if group:
                    matrix.append(dict(club=club,length=length,n=len(group),carry=round(median(group),1)))
        if club not in equipment:
            continue
        full=[p for p in items if p["length"]=="Full" and not p.get("partial")][:30]
        distances=sorted(p["carry"] for p in full)
        speed=[p["speed"] for p in full if numeric(p["speed"])]
        n=len(full)
        result.append(dict(code=club,label=equipment[club]["label"] or name,loft=equipment[club]["loft"],
            n=n,carry=round(median(distances),1) if n else None,
            low=distances[int((n-1)*.1)] if n else None,
            high=distances[n-1-int((n-1)*.1)] if n else None,
            speed=round(median(speed),1) if speed else None,
            gap=None,flag="Need 5 shots" if n<5 else "",estimated=any(p["estimated"] for p in full)))
    ranked=sorted([r for r in result if r["n"]>=5],key=lambda r:-r["carry"])
    for a,b in zip(ranked,ranked[1:]):
        gap=round(a["carry"]-b["carry"],1)
        b.update(gap=gap,above=a["code"],flag="Overlap" if gap<7 else "Wide gap" if gap>20 else "")
    return result,matrix


def valid_marks(times):
    return (isinstance(times,list) and len(times)>=3 and all(numeric(t) for t in times[:3])
            and 0<=times[0]<times[1]<times[2])


def measured(db, cid, clip):
    review=clip.get("review") or {}
    marks=clip.get("marks")
    if review.get("marks")==marks and valid_marks(marks) and numeric(review.get("ratio")):
        return {k:review[k] for k in ("ratio","head","lean") if numeric(review.get(k))}
    # Polling a phone and laptop should not repeatedly decompress every pose.
    # Cache only three numbers per result, never video, frames or DB handles.
    if not valid_marks(marks):
        marks=None
    key=db.execute("""SELECT changed,length(result),summary FROM pose_jobs
                      WHERE clip=? AND status='ready'""",(cid,)).fetchone()
    if not key:
        return {}
    token=(cid,key,tuple(marks[:3]) if marks else None)
    with _lock:
        if token in _cache:
            _cache.move_to_end(token)
            return _cache[token]
    values=measure_frames(store.retrieve(db,cid), marks)
    with _lock:
        _cache[token]=values
        if len(_cache)>256:
            _cache.popitem(last=False)
    return values


_cache=OrderedDict()
_lock=Lock()


def measure_frames(job, marks):
    summary=job.get("summary") or {}
    if not summary.get("usable"):
        return {}
    frames=job.get("frames") or []
    times=marks if valid_marks(marks) else (summary.get("events") or {}).get("times")
    if not frames or not valid_marks(times) or times[2]>frames[-1][0]+1/summary["fps"]:
        return {}
    a,b,c=times[:3]
    start,stop=[int(t*summary["fps"]+.5) for t in (a,c)]
    span=frames[start:stop+1]
    if len(span)<4:
        return {}
    values=dict(ratio=(b-a)/(c-b))
    lean=[angles[0] for _,_,angles in span[:3] if angles and numeric(angles[0])]
    if lean:
        values["lean"]=median(lean)
    heads=[pose[0] if pose and pose[0] and pose[0][2]>=.5
           and all(0<=v<=1 for v in pose[0][:2]) else None for _,pose,_ in span]
    if heads[0] and sum(h is not None for h in heads)>=.7*len(span):
        x,y=heads[0][:2]
        values["head"]=100*max(hypot((p[0]-x)*summary["aspect"],p[1]-y) for p in heads if p)
    return values


METRICS=[("ratio","Tempo","∶1",.8), ("head","Head travel","%",8), ("lean","Torso lean","°",20)]


def scores(db,owner,state,refs):
    rows={}
    owned={r[0] for r in db.execute("SELECT id FROM clips WHERE owner=?",(owner,))}
    for _,(group_no,group,_,shot) in swings.links(owner,state):
        clip=shot["clip"]
        cid=clip["id"]
        if group_no<0 or cid not in owned:
            continue
        meta=swings.attributes(group,shot)
        club=code(meta["club"])
        if not club or meta["view"] not in ("Face on","Down the line"):
            continue
        if cid in rows and not (clip.get("review") or {}).get("reference"):
            continue
        rows[cid]=dict(clip=cid,club=club,hand=meta["hand"],view=meta["view"],
                       added=clip.get("added") or 0,source=clip,
                       reference=refs.get(cid,bool((clip.get("review") or {}).get("reference"))))
    ordered=sorted(rows.values(),key=lambda r:r["added"],reverse=True)
    # Decode only the current window and explicitly selected references.
    keep=ordered[:60]+[r for r in ordered[60:] if r["reference"]]
    for r in keep:
        r["values"]=measured(db,r["clip"],r.pop("source"))
    for r in keep:
        refs_for_clip=[b for b in keep if b is not r and b["reference"] and len(b["values"])>=2
                       and all(b[key]==r[key] for key in ("club","hand","view"))]
        metrics=[]
        losses=[]
        for key,name,unit,scale in METRICS:
            if key not in r["values"]:
                continue
            value=r["values"][key]
            sample=[b["values"][key] for b in refs_for_clip if key in b["values"]]
            base=median(sample) if len(sample)>=3 else None
            score=None
            if base is not None:
                losses.append(min(1,abs(value-base)/scale))
                score=round(100*(1-losses[-1]))
            metrics.append(dict(key=key,name=name,unit=unit,value=round(value,2),score=score,
                                baseline=round(base,2) if base is not None else None))
        r.update(n=len(refs_for_clip),metrics=metrics,score=round(100*(1-mean(losses))) if len(losses)>=2 else None)
    for r in keep:
        del r["values"]
    return keep
