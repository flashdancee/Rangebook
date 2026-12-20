"""Android companion. Commit a complete swing in one transaction per capture."""
import datetime as dt
import json
import re
import tempfile
import threading
import time
import uuid

from engine import store
import monitor
import training


def release(data):
    files = {int(m[1]): p for p in (data / 'android').glob('Rangebook-*.apk')
             if (m := re.fullmatch(r'Rangebook-([1-9][0-9]{0,8})\.apk', p.name)) and p.is_file()}
    code = max(files, default=0)
    return code, files.get(code)


class Viewfinder:
    """A single in-memory JPEG for framing. Never write the feed to the library."""
    def __init__(self):
        self.lock = threading.Lock()
        self.frame = self.timer = None
        self.expires = 0

    def put(self, owner, jpeg):
        if not jpeg.startswith(b'\xff\xd8') or not jpeg.endswith(b'\xff\xd9'):
            raise ValueError()
        with self.lock:
            if self.timer:
                self.timer.cancel()
            self.frame = (owner, jpeg)
            self.expires = time.monotonic() + 4
            self.timer = threading.Timer(4, self.clear)
            self.timer.daemon = True
            self.timer.start()

    def clear(self):
        with self.lock:
            if self.expires <= time.monotonic():
                self.frame = None

    def get(self, owner):
        with self.lock:
            if self.frame and self.frame[0] == owner and self.expires > time.monotonic():
                return self.frame[1]
        return b''


preview = Viewfinder()
clubs = dict(DR="Driver", PT="Putter", SW="Sand wedge", LW="Lob wedge", PW="Pitching wedge")
clubs.update({c: c[0]+(" iron" if c.endswith('I') else " wood") for c in monitor.CLUBS if c[0].isdigit()})


def receive(db, owner, meta, reader, size, analysis, limit):
    cid = monitor.identifier(meta['id'])
    settings = monitor.settings(dict(session=meta['session'], club=meta['club'], hand=meta['hand'],
                                     view=meta['view'], mode='square'))
    instant = dt.datetime.fromisoformat(meta['at'])
    if not instant.tzinfo or not 2000 <= instant.year < 2100:
        raise ValueError()
    stamp = instant.timestamp()
    date = instant.date().isoformat()
    clip = dict(id=cid, size=size, hand=settings["hand"], added=int(stamp*1000), marks=[None]*3,
                fps=monitor.number(meta['fps'], 1, 500))
    if 'lead' in meta:
        clip['triggerAt'] = monitor.number(meta['lead'], 0, 15)
    shot = dict(group='A', carry=None, side=None, savedAt=instant.strftime('%H:%M:%S'), clip=clip)
    if 'reading' in meta:
        shot['monitor'] = monitor.reading(dict(meta['reading'], **settings, id=cid,
                                               time=stamp, delivery='practice'))
        clip['squareTail'] = monitor.number(meta['tail'], 0, 15) + .45
    fields = dict(club=clubs[settings['club']], cue=settings['view'], date=date,
                  source="Android · Square" if 'monitor' in shot else "Android camera",
                  phoneSession=settings['session'])
    if 'monitor' in shot:
        fields['monitor'] = settings['session']

    # Never hold SQLite's write lock while receiving a large video over Wi-Fi.
    with tempfile.TemporaryFile() as movie:
        remaining = size
        while remaining:
            chunk = reader.read(min(remaining, 131072))
            if not chunk:
                raise ValueError()
            movie.write(chunk)
            remaining -= len(chunk)
        movie.seek(0)
        if movie.read(8)[4:] != b'ftyp':
            raise ValueError()
        movie.seek(0)
        with db:
            db.execute("BEGIN IMMEDIATE")
            previous = db.execute("SELECT owner FROM clips WHERE id=?", (cid,)).fetchone()
            if not previous:
                previous = db.execute("SELECT owner FROM retired WHERE id=?", (cid,)).fetchone()
            if previous:
                if previous != (owner,):
                    raise ValueError()
                return cid
            rev, raw = db.execute("SELECT rev,content FROM library WHERE id=?", (owner,)).fetchone()
            state = json.loads(raw)
            group = next((g for g in state['tests'] if all(g.get(k)==v for k,v in fields.items())), None)
            if not group:
                group = dict(fields, id=uuid.uuid4().hex, videoOnly=True, notes='', shots=[], target=None, radius=20)
                state['tests'].insert(0, group)
            group['shots'].append(shot)
            content = json.dumps(state, allow_nan=False)
            if len(content) > limit:
                raise ValueError()
            row = db.execute("INSERT INTO clips(id,mime,media,owner) VALUES(?,'video/mp4',zeroblob(?),?)",
                             (cid, size, owner)).lastrowid
            with db.blobopen("clips", "media", row) as blob:
                while chunk := movie.read(131072):
                    blob.write(chunk)
            db.execute("UPDATE library SET rev=?,content=? WHERE id=?", (rev+1, content, owner))
            training.sync(db,owner,json.loads(raw),state)
            if analysis:
                store.enqueue(db, cid)
    return cid
