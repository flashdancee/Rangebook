"""Angles use native image proportions. All reported geometry is projected 2D."""
from math import acos, atan2, degrees, dist
from statistics import median


def point(pose, idx, aspect):
    if not pose or pose[idx] is None or pose[idx][2]<0.50:
        return None
    x,y,_=pose[idx]
    return (x*aspect,y) if 0<=x<=1 and 0<=y<=1 else None


def center(a,b):
    if a and b:
        return ((a[0]+b[0])/2,(a[1]+b[1])/2)


def bend(a,b,c):
    if a and b and c and min(dist(a,b),dist(b,c))>0.01:
        dot=sum((a[i]-b[i])*(c[i]-b[i]) for i in range(2))
        return round(degrees(acos(max(-1,min(1,dot/(dist(a,b)*dist(b,c)))))),1)


def tilt(a,b):
    if a and b and dist(a,b)>0.04:
        return round(degrees(atan2(abs(a[1]-b[1]),abs(a[0]-b[0]))),1)


def measure(pose,aspect):
    p=[point(pose,i,aspect) for i in range(33)]
    neck=center(p[11],p[12])
    hip=center(p[23],p[24])
    lean=None
    if neck and hip and neck[1]<hip[1]-0.04:
        lean=round(degrees(atan2(abs(neck[0]-hip[0]),hip[1]-neck[1])),1)
    return [lean,tilt(p[11],p[12]),tilt(p[23],p[24]),
            bend(p[11],p[13],p[15]),bend(p[12],p[14],p[16]),
            bend(p[23],p[25],p[27]),bend(p[24],p[26],p[28])]


def usable(frames,aspect):
    """Reject isolated detections. A review needs sustained torso and hand tracking."""
    run=0
    for _,pose,_ in frames:
        if all(any(point(pose,i,aspect) for i in pair)
               for pair in ((11,12),(23,24),(15,16))):
            run+=1
            if run>=8:
                return True
        else:
            run=0
    return False


def detect(frames,aspect,fps,cue=None):
    """Look for a low-high-low-high sequence of hands relative to the pelvis.

    Reject missing landmarks, a stationary pose or an incomplete follow-through.
    Impact here is a review cue near the low point, never a ball contact sensor.
    """
    raw=[]
    for _,pose,_ in frames:
        p=lambda i:point(pose,i,aspect)
        shoulder=center(p(11),p(12)) or p(11) or p(12)
        hip=center(p(23),p(24)) or p(23) or p(24)
        hand=center(p(15),p(16)) or p(15) or p(16)
        if shoulder and hip and hand and hip[1]-shoulder[1]>.045:
            raw.append((hip[1]-hand[1])/dist(hip,shoulder))
        else:
            raw.append(None)
    n=len(raw)
    if n<10:
        return None
    def smooth(i):
        sample=[v for v in raw[max(0,i-1):i+2] if v is not None]
        return median(sample) if sample else None
    h=[smooth(i) for i in range(n)]
    def indices(left,right):
        return [i for i in range(max(0,left),min(n,right)) if h[i] is not None]
    candidates=[]
    for top in indices(3,n-4):
        if h[top]<.50 or any(h[i]>h[top] for i in indices(top-2,top+3)):
            continue
        prior=indices(top-int(fps*4),top)
        after=indices(top+max(2,int(.09*fps)),top+int(fps*2.0))
        # Overlapping recording windows may contain a second full swing.
        if cue is not None:
            after=[i for i in after if abs(frames[i][0]-cue)<=.65]
        if not prior or not after:
            continue
        low=min(after,key=h.__getitem__)
        if h[low]>.37 or h[top]-h[low]<.55:
            continue
        follow=indices(low+2,low+int(fps*2.8))
        if not follow:
            continue
        finish=max(follow,key=h.__getitem__)
        if h[finish]-h[low]<.64:
            continue
        floor=min(h[i] for i in prior)
        if floor>.34 or h[top]-floor<.65:
            continue
        threshold=floor+min(.28,(h[top]-floor)*.19)
        onset=max(i for i in prior if h[i]<=threshold)
        # Walk back to the quiet address just before the main rise.
        for i in range(onset-1,max(-1,onset-int(.45*fps)),-1):
            if h[i] is None or h[i]>h[onset]+.025:
                break
            onset=i
            if h[i]<floor+.035:
                break
        if top-onset<max(3,.24*fps) or low-top>1.15*(top-onset):
            continue
        coverage=sum(v is not None for v in raw[onset:low+1])/(low-onset+1)
        if coverage<.72:
            continue
        score=coverage*min(h[top]-max(h[low],floor),h[finish]-h[low])
        candidates.append((score,onset,top,low,finish,coverage))
    if not candidates:
        return None
    _,start,top,hit,end,coverage=max(candidates)
    times=[frames[i][0] for i in (start,top,hit,end)]
    return {"times":times,"coverage":round(coverage,3),
            "ratio":round((times[1]-times[0])/(times[2]-times[1]),2)}
