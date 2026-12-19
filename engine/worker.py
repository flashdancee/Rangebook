"""Single offline analysis worker. The web service owns all writes to the golf journal."""
import json
import math
import os
import platform
import sqlite3
import statistics
import subprocess
import tempfile
import threading
import time
from contextlib import closing
from fractions import Fraction
from pathlib import Path

import mediapipe as mp
import numpy as np
import openvino as ov

import store
from geometry import detect, measure, usable

DB=Path(os.environ.get("RANGEBOOK_DATA","/data"))/"rangebook.sqlite3"
HERE=Path(__file__).resolve().parent
MODEL=HERE/"lite.task"
VISION=mp.tasks.vision
LIMIT=24  # Include pre-roll keyframe alignment and Square notification latency.


def connect():
    return sqlite3.connect(DB,timeout=15)


def probe(path):
    cmd=["ffprobe","-v","error","-protocol_whitelist","file","-select_streams","v:0",
         "-show_entries","stream=width,height,avg_frame_rate,duration:stream_side_data=rotation:format=duration",
         "-of","json",str(path)]
    meta=json.loads(subprocess.check_output(cmd,timeout=10))
    if not meta.get("streams"):
        raise ValueError("No video stream. Use an MP4 or WebM swing clip.")
    stream=meta["streams"][0]
    width,height=stream["width"],stream["height"]
    if not (min(width,height)>=64 and max(width,height)<=8192):
        raise ValueError("Unsupported frame dimensions.")
    if any(abs(data.get("rotation",0))%180==90 for data in stream.get("side_data_list",[])):
        width,height=height,width
    scale=min(1,768/max(width,height))
    try:
        fps=float(Fraction(stream["avg_frame_rate"]))
    except (KeyError,ZeroDivisionError,ValueError):
        fps=30
    duration=float(stream.get("duration") or meta.get("format",{}).get("duration") or 0)
    if duration>LIMIT+.05:
        raise ValueError(f"Trim to one swing of {LIMIT} seconds or less and upload the shorter clip.")
    return round(width*scale),round(height*scale),min(30,max(1,round(fps or 30))),duration


def analyze(path,progress=lambda p:None,cue=None):
    start=time.monotonic()
    w,h,fps,duration=probe(path)
    options=VISION.PoseLandmarkerOptions(
        base_options=mp.tasks.BaseOptions(model_asset_path=str(MODEL)),
        running_mode=VISION.RunningMode.VIDEO,num_poses=1,
        min_pose_detection_confidence=.5,min_pose_presence_confidence=.5,
        min_tracking_confidence=.5,output_segmentation_masks=False)
    # Let FFmpeg resample by presentation time, including variable-frame-rate phones.
    cmd=["ffmpeg","-v","error","-nostdin","-protocol_whitelist","file","-threads","2",
         "-i",str(path),"-map","0:v:0","-an","-vf",f"fps={fps},scale={w}:{h}",
         "-frames:v",str(LIMIT*fps+1),"-threads","1","-pix_fmt","rgb24","-f","rawvideo","-"]
    frames=[]
    with VISION.PoseLandmarker.create_from_options(options) as tracker:
        with subprocess.Popen(cmd,stdout=subprocess.PIPE) as decoder:
            timer=threading.Timer(90,decoder.kill)
            timer.start()
            try:
                while raw:=decoder.stdout.read(w*h*3):
                    if len(raw)!=w*h*3:
                        raise ValueError("Incomplete frame in video.")
                    t=round(1000*len(frames)/fps)
                    rgb=np.frombuffer(raw,dtype=np.uint8).reshape(h,w,3)
                    image=mp.Image(image_format=mp.ImageFormat.SRGB,data=rgb)
                    poses=tracker.detect_for_video(image,t).pose_landmarks
                    landmarks=None
                    if poses:
                        landmarks=[[round(p.x,4),round(p.y,4),round(min(p.visibility,p.presence),2)]
                                   if all(map(math.isfinite,(p.x,p.y,p.visibility,p.presence))) else None
                                   for p in poses[0]]
                    frames.append([t/1000,landmarks,measure(landmarks,w/h) if landmarks else None])
                    if len(frames)%fps==0:
                        progress(min(99,int(100*len(frames)/(fps*(duration or LIMIT)))))
                if decoder.wait()!=0:
                    raise ValueError("Video decoding failed. Try a shorter MP4 or WebM.")
            finally:
                timer.cancel()
                if decoder.poll() is None:
                    decoder.kill()
    if len(frames)>LIMIT*fps:
        raise ValueError(f"Trim this video to {LIMIT} seconds or less.")
    if len(frames)<3:
        raise ValueError("Not enough video frames to analyze.")
    elapsed=time.monotonic()-start
    found=sum(f[1] is not None for f in frames)
    reliable=usable(frames,w/h)
    summary={"frames":len(frames),"tracked":found,"usable":reliable,"seconds":round(elapsed,3),"fps":fps,
             "throughput":round(len(frames)/elapsed,1),"aspect":w/h,
             "events":detect(frames,w/h,fps,cue) if reliable else None}
    return summary,frames


def benchmark(core):
    """Time the landmark network alone. The full tracked pipeline is measured separately."""
    result={}
    for device in core.available_devices:
        if not device.startswith(("CPU","GPU")):
            continue
        try:
            settings={"PERFORMANCE_HINT":"LATENCY"}
            if device=="CPU":
                settings["INFERENCE_NUM_THREADS"]=2
            compiled=core.compile_model(str(HERE/"models"/"pose_landmarks_detector.tflite"),device,settings)
            x=np.random.default_rng(42).random(tuple(compiled.input().shape),dtype=np.float32)
            for _ in range(3):
                compiled([x])
            times=[]
            for _ in range(20):
                started=time.perf_counter()
                compiled([x])
                times.append(1000*(time.perf_counter()-started))
            result[device]={"medianMs":round(statistics.median(times),2),
                            "p95Ms":round(sorted(times)[18],2),"runs":len(times)}
        except Exception as e:
            print(f"Benchmark {device}: {str(e)[:420]}",flush=True)
            result[device]={"error":"Cannot compile or execute the landmark graph on this device."}
    return result


def heartbeat(devices):
    last_time,last_cpu=time.monotonic(),time.process_time()
    cpu=platform.processor() or platform.machine()
    for line in Path("/proc/cpuinfo").read_text().splitlines():
        if line.startswith("model name"):
            cpu=line.split(":",1)[1].strip()
            break
    while True:
        time.sleep(1)
        now,used=time.monotonic(),time.process_time()
        rss=int(Path("/proc/self/statm").read_text().split()[1])*os.sysconf("SC_PAGE_SIZE")
        stats={"devices":devices,"cpu":cpu,"rssMiB":round(rss/1048576),
               "cores":round((used-last_cpu)/(now-last_time),2),
               "mediaPipe":mp.__version__,"openvino":ov.__version__.split('-')[0]}
        last_time,last_cpu=now,used
        try:
            with closing(connect()) as db,db:
                db.execute("UPDATE engine_state SET heartbeat=unixepoch(),stats=? WHERE id=1",(json.dumps(stats),))
        except sqlite3.Error:
            continue
        time.sleep(2)


def run_one(db,cid):
    try:
        with tempfile.TemporaryDirectory() as root:
            path=Path(root)/"input"
            row=db.execute("SELECT c.rowid,l.content FROM clips c JOIN library l ON l.id=c.owner WHERE c.id=?",(cid,)).fetchone()
            if not row:
                return
            with db.blobopen("clips","media",row[0],readonly=True) as src,path.open("wb") as dst:
                while chunk:=src.read(1024*1024):
                    dst.write(chunk)
            def progress(p):
                with db:
                    db.execute("UPDATE pose_jobs SET progress=? WHERE clip=?",(p,cid))
            cue=None
            for group in json.loads(row[1]).get("tests",[]):
                for shot in group["shots"]:
                    clip=shot.get("clip") or {}
                    lead=clip.get("triggerAt")
                    if (clip.get("id")==cid and shot.get("monitor") and
                            type(lead) in (int,float) and .45<lead<15):
                        cue=lead-.45
            summary,frames=analyze(path,progress,cue)
        with db:
            store.write_result(db,cid,summary,frames)
    except Exception as exc:
        msg=str(exc) if type(exc) is ValueError else "Could not analyze this clip. Try a short MP4 or WebM."
        print("Analysis failed:",type(exc).__name__,flush=True)
        with db:
            db.execute("UPDATE pose_jobs SET status='failed',error=?,changed=unixepoch() WHERE clip=?",(msg,cid))


def main():
    core=ov.Core()
    devices={d:core.get_property(d,"FULL_DEVICE_NAME") for d in core.available_devices}
    print("Local pose worker ready",devices)
    threading.Thread(target=heartbeat,args=(devices,),daemon=True).start()
    with closing(connect()) as db:
        # One worker per database. Restart interrupted work after a container restart.
        with db:
            db.execute("UPDATE pose_jobs SET status='queued',progress=0 WHERE status='running'")
        while True:
            if db.execute("SELECT requested FROM engine_state WHERE id=1").fetchone()[0]:
                results=benchmark(core)
                with db:
                    db.execute("UPDATE engine_state SET requested=0,benchmark=? WHERE id=1",
                               (json.dumps(results),))
                continue
            row=db.execute("SELECT clip FROM pose_jobs WHERE status='queued' ORDER BY changed,rowid LIMIT 1").fetchone()
            if row:
                with db:
                    claimed=db.execute("UPDATE pose_jobs SET status='running' WHERE clip=? AND status='queued'",row).rowcount
                if claimed:
                    run_one(db,row[0])
            else:
                time.sleep(.6)


if __name__=="__main__":
    main()
