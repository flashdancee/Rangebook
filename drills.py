"""Rangebook's local practice rules. Yards, mph and positive-right offsets."""
from datetime import datetime, timedelta, timezone
from random import Random
from statistics import mean, median
import math

CLUBS = {"DR":"Driver", "3W":"3 wood", "5W":"5 wood", "7W":"7 wood",
         "3H":"3 hybrid", "4H":"4 hybrid", "5H":"5 hybrid",
         **{str(i)+"I":f"{i} iron" for i in range(3,10)},
         "PW":"Pitching wedge","GW":"Gap wedge","SW":"Sand wedge","LW":"Lob wedge"}
WEDGES = ("PW","GW","SW","LW")
LENGTHS = ("Hip","Shoulder","Three-quarter","Full")
GOALS = {"All-round game":"iron","Driving accuracy":"driver","Iron consistency":"iron",
         "Wedge control":"wedge","Distance control":"gapping","Reduce curvature":"curve",
         "Pressure play":"pressure","Contact and tempo":"tempo"}
DEFAULT = dict(goal=next(iter(GOALS)), days=3, minutes=30, focus="", cue="", handicap=None, target=None)
CATALOG = {}


def drill(key, name, description, count, club="", target=0, category="Practice", custom=False):
    CATALOG[key] = dict(id=key,name=name,description=description,count=count,club=club,
                        target=target,type=category,custom=custom)


drill("warm","Warm up","Build from short pitches to your stock swing.",9)
drill("driver","Driving accuracy","Find a 30 yd fairway, then narrow the landing zone.",10,"DR",220,custom=True)
drill("iron","Iron consistency","Measure a baseline, rehearse one change and retest.",15,"7I",150,custom=True)
drill("curve","Control the curve","Start on line and reduce your finish error.",12,"7I",140,custom=True)
drill("tempo","Contact and tempo","Use one rhythm and repeat a balanced finish.",9,"8I",130,custom=True)
drill("gapping","Club gapping","Hit five stock shots to measure your typical carry.",5,"7I",150,custom=True)
drill("wedge","Wedge matrix","Repeat one swing length with one wedge for five shots.",5,"SW",60,custom=True)
drill("pin","Closest to the pin","Five shots to 100 yd. Finish as close as possible.",5,"PW",100,"Game")
drill("fairway","Fairway finder","Ten drives. Carry 160 yd and stay within 15 yd either side.",10,"DR",160,"Game")
drill("darts","Golf darts","Ten shots to 80 yd. Score 100, 75, 50 or 25 inside 2, 5, 10 or 15 yd.",10,"SW",80,"Game")
drill("ladder","Distance ladder","Climb from 40 to 160 yd in 20 yd steps. A miss repeats the rung. Limit 15 shots.",15,category="Game")
drill("pressure","Three in a row","Land three in a row within 12 yd of 140. A miss resets your streak. Limit 12.",12,"7I",140,"Game")
drill("shuffle","Random approach","Choose a club for each of nine surprise yardages.",9,category="Game")
drill("nine","Nine windows","Match low, mid and high shots with draws, straight shots and fades. Requires launch data.",9,"7I",150,"Game")
drill("combine","Rangebook Combine","A standard 30-shot test of wedge control, approaches, long shots and driving.",30,category="Assessment")


def stage(title, tip, target, radius, club="", length="Full", mode="pin", **extra):
    return dict(title=title,tip=tip,target=target,radius=radius,club=club,length=length,mode=mode,**extra)


def itinerary(config):
    key, club, yd = config["drill"], config["club"], config["target"]
    n = CATALOG[key]["count"]
    if key == "combine":
        steps = []
        for distance, radius, name in [(40,6,"Wedges"),(60,7,"Wedges"),(80,8,"Wedges"),
                                       (100,10,"Short irons"),(125,12,"Short irons"),
                                       (150,15,"Mid irons"),(175,18,"Long irons"),(200,20,"Long clubs")]:
            steps += [stage(name,"Pick a club and commit to the landing spot.",distance,radius)]*3
        return steps + [stage("Driving","Carry at least 180 yd inside the 30 yd fairway.",180,15,"DR",mode="lane")]*6
    if key == "warm":
        return [stage(title,tip,dist,r,c) for title,tip,dist,r,c in [
            ("Pitch","Start with short, easy swings.",40,10,"SW"),
            ("Half swing","Make a smooth turn through the ball.",80,12,"PW"),
            ("Stock swing","Find a comfortable pace. Hold your finish.",130,16,"8I")] for _ in range(3)]
    if key == "driver":
        return [stage(label,"Pick a start line. Carry at least the target distance inside the fairway.",
                      yd,width,club,mode="lane") for label,width in [("Find the fairway",15),("Narrow the lane",10)] for _ in range(5)]
    if key in ("iron","tempo","curve"):
        labels = {"iron":("Use your normal setup.","Aim at a small spot and hold the finish.","Reset your stance between shots."),
                  "tempo":("Make an easy stock swing.","Count one, two, three back, then through.","Keep that rhythm without counting."),
                  "curve":("Note your usual starting line.","Pick a spot just ahead of the ball. Start over it.","Repeat the same start line at normal speed.")}
        return [stage(label,tip,yd,max(6,round(.08*yd)),club)
                for label,tip in zip(("Baseline","Rehearse","Retest"),labels[key]) for _ in range(n//3)]
    if key == "wedge":
        length=config["length"]
        return [stage(length+" · "+CLUBS[club],"Use the same backswing length each time. Aim for carry, excluding roll.",
                      yd,max(5,round(.1*yd)),club,length)]*n
    if key == "gapping":
        return [stage("Stock carry","Use the same club. Make five normal swings, including misses.",yd,12,club,mode="gap")]*n
    if key == "ladder":
        return [stage("Rung "+str(i+1),"Land inside the ring to advance.",40+20*i,10) for i in range(7)]
    if key == "shuffle":
        targets=Random(config["id"]).sample(range(50,181,5),n)
        return [stage("Random approach","Pick the club you would use on the course.",d,max(6,round(d*.09))) for d in targets]
    if key == "nine":
        return [stage(f"{height} {shape.lower()}","Launch below 14°, 14–20° or above 20°. ±3° spin axis counts as straight.",
                      yd,20,club,mode="window",height=height,shape=shape)
                for height in ("Low","Mid","High") for shape in ("Draw","Straight","Fade")]
    mode = {"fairway":"lane","darts":"darts"}.get(key,"pin")
    return [stage(CATALOG[key]["name"],CATALOG[key]["description"],yd,
                  {"fairway":15,"pressure":12,"pin":10}.get(key,5),club,mode=mode)]*n


def result(p, step):
    target, radius, mode = step["target"],step["radius"],step["mode"]
    miss = math.hypot(p["carry"]-target,p["side"])
    if mode=="lane":
        miss=math.hypot(max(0,target-p["carry"]),p["side"])
    hit=miss<=radius and (mode!="lane" or p["carry"]>=target)
    score=max(0,round(100*(1-miss/(radius*3))))
    if mode=="darts":
        score=next((points for r,points in [(2,100),(5,75),(10,50),(15,25)] if miss<=r),0)
    if mode=="window":
        launch=p["launch"]
        height="Low" if launch<14 else "High" if launch>20 else "Mid"
        hit=height==step["height"] and p["curve"]==step["shape"]
        score=100 if hit else 0
    return dict(p,score=score,hit=hit,target=0 if mode=="gap" else target,miss=round(miss,1),length=step["length"],
                radius=radius,title=step["title"],lane=mode=="lane")


def summarize(config, raw, ended=False):
    key=config["drill"]
    spec=CATALOG[key]
    steps=itinerary(config)
    points, grouped = [], {}
    total=spec["count"]
    rung=streak=best=0
    for point in raw:
        step=steps[rung if key=="ladder" else len(points)]
        p=result(point,step)
        if key=="fairway":
            p["score"]=100 if p["hit"] else 0
        points.append(p)
        if p["hit"]:
            rung+=1
            streak+=1
            best=max(best,streak)
        else:
            streak=0
        if (key=="ladder" and rung==7) or (key=="pressure" and streak==3) or len(points)==total:
            break
    n=len(points)
    complete=n==total or (key=="ladder" and rung==7) or (key=="pressure" and best==3)
    info=f"{rung} of {n} on target" if n else spec["description"]
    value=round(mean(p["score"] for p in points)) if points else None
    if key=="ladder":
        info=f"{rung} of 7 rungs cleared · {n} attempts"
        value=round(100*rung/7)
    elif key=="pressure":
        info=f"Streak {streak} of 3 · Best {best}"
        value=round(100*best/3)
    elif key=="pin" and points:
        closest=min(p["miss"] for p in points)
        info=f"Closest {closest:g} yd · {info}"
        value=max(0,round(100-closest*4))
    elif key=="gapping" and points:
        center=median(p["carry"] for p in points)
        info=f"Median carry {center:g} yd"
        for p in points:
            p["miss"]=round(abs(p["carry"]-center),1)
            p["hit"]=p["miss"]<=10
            p["score"]=max(0,round(100-4*p["miss"]))
        value=round(mean(p["score"] for p in points))
    if key!="ladder":
        for step in steps:
            grouped.setdefault(step["title"],[] )
        for p in points:
            grouped[p["title"]].append(p["score"])
    blocks=[dict(title=k,count=len(v),total=sum(t["title"]==k for t in steps),
                 score=round(mean(v)) if v else None) for k,v in grouped.items()]
    status="ended" if ended else "complete" if complete else "active"
    return dict(id=config["id"],name=spec["name"],drill=key,created=config["created"],
                count=n,total=total,status=status,score=value,summary=info,
                step=steps[rung if key=="ladder" else n] if status=="active" else None,
                blocks=blocks,points=points)


def weekly(profile, history, now):
    """Build one stable week from the prior week's results and today's chosen goal."""
    today=datetime.fromtimestamp(now,timezone.utc)
    start=(today-timedelta(days=today.weekday())).replace(hour=0,minute=0,second=0,microsecond=0).timestamp()
    past=[s for s in history if s["status"]=="complete" and s["created"]<start]
    done=[s["drill"] for s in history if s["status"]=="complete" and s["created"]>=start]
    primary=GOALS[profile["goal"]]
    secondary="tempo"
    why="Build a repeatable rhythm before your next test."
    test=next((s for s in past if s["drill"]=="combine"),None)
    if test:
        weakest=min(test["blocks"],key=lambda b:b["score"])
        secondary={"Driving":"driver","Wedges":"wedge","Long clubs":"gapping"}.get(weakest["title"],"iron")
        why=f"Last Combine · {weakest['title']} scored {weakest['score']}/100."
    elif past:
        weakest=min(past[:5],key=lambda s:s["score"])
        secondary=weakest["drill"]
        why=f"Revisit {weakest['name']} after a {weakest['score']}/100."
    minutes=profile["minutes"]
    keys=[primary,secondary,primary,"ladder","gapping","pressure","pin"][:profile["days"]]
    if len(keys)>=3:
        keys[-1]="combine" if minutes>=30 else "pin"
    plan=[]
    for i,key in enumerate(keys):
        day=1+round(i*6/max(1,len(keys)-1))
        reason=why if i==1 else ("Measure progress under the same rules." if key=="combine"
               else profile["cue"] or "Work toward "+profile["goal"].lower()+".")
        if key=="combine" and minutes<30:
            key="pin"
        finished=key in done
        if finished:
            done.remove(key)
        plan.append(dict(day=day,title=CATALOG[key]["name"],minutes=minutes,drill=key,why=reason,done=finished))
    return plan
