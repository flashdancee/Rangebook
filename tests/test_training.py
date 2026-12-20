"""Exercise identical training rules through manual, browser and phone updates."""
from datetime import datetime, timezone
import io
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import time
import unittest
from unittest.mock import patch
import uuid

import drills
from engine import store
import performance
import phone
import server
import swings
import training


def reading(**kwargs):
    return dict(dict(kind="full", id=uuid.uuid4().hex, hand="RH", club="7I", time=time.time(),
                     speed=52, spin=4300, hla=0, vla=16, axis=0, back=4300, side=0), **kwargs)


class Practice(unittest.TestCase):
    def setUp(self):
        folder = self.enterContext(TemporaryDirectory())
        self.enterContext(patch.object(server, 'DATA', Path(folder)))
        server.initialize()
        self.db = server.connect()
        self.addCleanup(self.db.close)
        with self.db:
            self.db.execute("INSERT INTO golfers VALUES(2,'Other','LH')")
            self.db.execute("INSERT INTO library SELECT 2,0,content FROM library WHERE id=1")

    def change(self, op, **fields):
        training.mutate(self.db, 1, dict(op=op, **fields))

    def manual(self, carry, club='7I', side=0):
        config, shots = training.active(self.db, 1)
        action = dict(index=len(shots), session=config['id'], token=uuid.uuid4().hex,
                      club=club, carry=carry, side=side)
        self.change('manual', **action)
        return action

    def shot(self, club='7I', stamp=None, cid=None, **kwargs):
        stamp = stamp or time.time()
        m = reading(club=club, **kwargs)
        meta = dict(id=cid or m['id'], session="c"*32, club=club, hand='RH', view='Face on',
                    at=datetime.fromtimestamp(stamp, timezone.utc).isoformat(), fps=120, lead=2, tail=1.5,
                    reading=m)
        return phone.receive(self.db, 1, meta, io.BytesIO(b"0000ftyp"), 8, True, server.MAX_STATE)

    def snap(self):
        return training.snapshot(self.db, 1)

    def test_stale_form_retry_and_golfer_boundaries(self):
        self.change('profile', profile=dict(goal="Wedge control", days=4, cue='Stay balanced', target=12))
        self.change('start', drill='pressure')
        with self.assertRaises(training.Conflict):
            self.change('start', drill='iron')
        first = self.manual(140)
        self.change('manual', **first)
        with self.assertRaises(training.Conflict):
            self.change('manual', **dict(first, token='x'*32))
        self.assertEqual(self.snap()['active']['count'], 1)
        self.manual(140)
        final = self.manual(140)
        self.change('manual', **final)
        self.assertEqual(self.snap()['history'][0]['score'], 100)
        self.assertEqual(len(self.snap()['plan']), 4)
        self.assertIn('Stay balanced', training.coach_context(self.db, 1))
        self.assertIn('Three in a row', training.coach_context(self.db, 1))
        self.assertNotIn('Stay balanced', training.coach_context(self.db, 2))
        other = training.snapshot(self.db, 2)
        self.assertFalse(other['points'] or other['history'] or other['active'])
        self.assertEqual(len(other['leaderboard']), 1)
        self.assertNotIn('points', other['leaderboard'][0])

    def test_monitor_timestamps_retry_detach_and_delete(self):
        self.change('start', drill='pin')
        self.shot(stamp=time.time()-1200)
        cid = self.shot()
        self.shot(cid=cid)
        self.assertEqual(self.snap()['active']['count'], 1)
        for _ in range(4):
            self.shot()
        self.assertTrue(self.snap()['leaderboard'])
        with self.db:
            listing = swings.listing(self.db, 1, True)
        a, b = listing['swings'][:2]
        swings.mutate(self.db, 1, dict(action='detach', rev=listing['rev'], keys=[a['key']]))
        s = self.snap()
        self.assertTrue(s['leaderboard'])
        self.assertFalse(next(p for p in s['points'] if p['id']==a['id'])['clip'])
        swings.mutate(self.db, 1, dict(action='delete', rev=s['rev'], keys=[b['key']]))
        self.shot(cid=b['id'])
        s = self.snap()
        self.assertEqual(s['history'][0]['count'], 4)
        self.assertEqual(s['history'][0]['status'], 'ended')
        self.assertFalse(s['active'] or s['leaderboard'])
        self.assertEqual(len(s['points']), 5)

    def test_calibrations_and_equipment(self):
        self.change('bag', club='SW', label='Sand', loft=56)
        self.change('start', drill='wedge', club='SW', length='Hip')
        self.shot('7I')
        with self.assertRaises(ValueError):
            self.manual(15, 'PW')
        for n in (51,49,50,51,20):
            self.manual(n, 'SW')
        for club, carry in [('SW',85),('PW',110),('9I',115)]:
            self.change('start', drill='gapping', club=club)
            for _ in range(5):
                self.manual(carry, club)
        s = self.snap()
        bag = {r['code']:r for r in s['bag']}
        self.assertEqual(s['matrix'],[dict(club='SW', n=5, carry=50, length='Hip')])
        self.assertEqual(bag['SW']['n'], 5)
        self.assertEqual(bag['SW']['loft'], 56)
        self.assertEqual(bag['SW']['flag'], 'Wide gap')
        self.assertEqual(bag['PW']['flag'], 'Overlap')
        self.change('removeClub',club='SW')
        self.assertEqual(len(training.snapshot(self.db,1,'SW')['points']),10)

    def test_custom_targets_and_fixed_combine(self):
        self.change('start',drill='gapping',club='7I')
        for _ in range(5):
            self.manual(164)
        targets = {d['id']:d['target'] for d in self.snap()['drills']}
        self.assertEqual(targets['iron'],164)
        self.assertEqual(targets['pressure'],140)
        self.change('start',drill='combine',target=200)
        self.assertEqual(self.snap()['active']['step']['target'],40)

    def test_browser_save_attach_and_metadata_edit(self):
        self.change('start', drill='iron')
        state = training.library(self.db,1)
        m = reading()
        changed = dict(tests=[dict(id='api',shots=[dict(monitor=m)])])
        with self.db:
            training.sync(self.db,1,state,changed)
            updated = json.loads(json.dumps(changed))
            updated['tests'][0]['notes'] = 'Set up'
            training.sync(self.db,1,changed,updated)
            self.db.execute("UPDATE library SET content=? WHERE id=1",(json.dumps(updated),))
        self.assertEqual(len(self.snap()['points']),1)
        self.assertEqual(self.snap()['active']['count'],1)

    def test_references_require_three_other_comparable_swings(self):
        ids = [self.shot() for _ in range(4)]
        driver = self.shot('DR')
        with self.db:
            for cid in ids+[driver]:
                frames = [[i/10, [[.5,.4,.9]], [15]] for i in range(20)]
                store.write_result(self.db,cid,dict(usable=True,events={'times':[0,.9,1.2]},
                                                    fps=10,aspect=1.5),frames)
        for cid in ids[:3]:
            self.change('reference', clip=cid, enabled=True)
        scores = {s['clip']:s for s in self.snap()['scores']}
        self.assertEqual(scores[ids[-1]]['score'], 100)
        self.assertIsNone(scores[ids[0]]['score'])
        self.assertIsNone(scores[driver]['score'])
        with self.assertRaises(ValueError):
            training.mutate(self.db,2,dict(op='reference', clip=ids[-1],enabled=True))

    def test_pulse_uses_clip_metadata_index_and_ignores_unlinked_uploads(self):
        cid = self.shot()
        with self.db:
            self.db.execute("INSERT INTO clips(id,media,owner) VALUES(?,zeroblob(500000),1)", ('0'*32,))
        queries = []
        self.db.set_trace_callback(queries.append)
        state = training.pulse(self.db, 1)
        self.db.set_trace_callback(None)
        self.assertEqual(state['latest'],cid)
        plan = [row[-1] for row in self.db.execute("EXPLAIN QUERY PLAN "+queries[-1])]
        self.assertTrue(any('COVERING INDEX clips_by_golfer' in row for row in plan), plan)
        self.assertFalse(any('SCAN c ' in row and 'INDEX' not in row for row in plan),plan)

    def test_validation(self):
        for action in [dict(op='start',drill='bad'),dict(op='profile',profile={'days':True}),
                       dict(op='start',drill='wedge',club='DR'),dict(op='bag',club='GW',loft=float('nan'))]:
            with self.assertRaises(ValueError):
                training.mutate(self.db,1,action)
        self.change('start',drill='nine')
        with self.assertRaises(ValueError):
            self.manual(100)
        self.shot(vla=10,axis=-5)
        self.assertTrue(self.snap()['active']['points'][0]['hit'])


class Rules(unittest.TestCase):
    def test_flight_and_handedness(self):
        straight = performance.monitor_point(reading())
        self.assertGreater(straight['carry'],100)
        self.assertEqual(straight['side'],0)
        right = performance.monitor_point(reading(axis=7))
        left = performance.monitor_point(reading(axis=-7))
        self.assertGreater(right['side'],0)
        self.assertEqual(left['side'],-right['side'])
        self.assertEqual(performance.monitor_point(reading(hand='LH',axis=7))['shape'],'Draw')
        self.assertIsNone(performance.monitor_point(reading(kind='putt')))
        self.assertIsNone(performance.monitor_point(reading(time=float('nan'))))

    def test_every_drill_and_combine_plan(self):
        for key, spec in drills.CATALOG.items():
            cfg = dict(spec, drill=key, length='Full', created=1700000000)
            shots = []
            for _ in range(spec['count']):
                s = drills.summarize(cfg, shots)
                if s['status']=='complete':
                    break
                step = s['step']
                shots.append(dict(carry=step['target'],side=0,curve=step.get('shape'),
                                  launch={'Low':10,'Mid':17,'High':25}.get(step.get('height'))))
            result = drills.summarize(cfg,shots)
            self.assertEqual((result['status'],result['score']),('complete',100),key)
            if key=='combine':
                self.assertEqual(len(shots),30)
                for p in shots[-6:]:
                    p['side']=90
                history = [drills.summarize(cfg,shots)]
                plan = drills.weekly(drills.DEFAULT,history,1701200000)
                self.assertEqual(plan[1]['drill'],'driver')
                self.assertEqual(plan[-1]['drill'],'combine')
