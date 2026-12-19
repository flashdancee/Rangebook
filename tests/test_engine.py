"""Deterministic tests, no model downloads or personal data required."""
import sqlite3
import unittest

from engine import geometry, store


def pose(hand):
    p=[None]*33
    for idx,x,y in [(0,.5,.18),(11,.4,.32),(12,.6,.32),(13,.4,.46),
                    (15,.4,hand),(16,.6,hand),(23,.42,.60),(24,.58,.60),
                    (25,.42,.74),(27,.42,.94)]:
        p[idx]=[x,y,.9]
    return p


class Geometry(unittest.TestCase):
    def test_2d_angles(self):
        p=pose(.6)
        self.assertEqual(geometry.measure(p,2),[0,0,0,180,None,180,None])
        p[15][2]=.3
        self.assertIsNone(geometry.measure(p,2)[3])
        p[12][1]=.52
        self.assertAlmostEqual(geometry.measure(p,1)[1],45)
        self.assertAlmostEqual(geometry.measure(p,2)[1],26.6)

    def test_four_events(self):
        heights=([.65]*10+[.65-.5*i/24 for i in range(1,25)]
                 +[.15+.5*i/9 for i in range(1,10)]
                 +[.65-.5*i/12 for i in range(1,13)]+[.15]*6)
        frames=[(i/30,pose(y),None) for i,y in enumerate(heights)]
        self.assertTrue(geometry.usable(frames,1))
        result=geometry.detect(frames,1,30)
        self.assertIsNotNone(result)
        start,top,impact,end=result['times']
        self.assertTrue(start<top<impact<end)
        self.assertAlmostEqual(impact,42/30,delta=.07)
        self.assertGreater(result['ratio'],1)
        self.assertIsNone(geometry.detect(frames[:44],1,30))
        twice=frames+[(t+5,p,None) for t,p,_ in frames]
        for cue in [impact,impact+5]:
            self.assertAlmostEqual(geometry.detect(twice,1,30,cue)['times'][2],cue,delta=.08)
        self.assertIsNone(geometry.detect(twice,1,30,3.5))

    def test_missing_or_static_swing(self):
        frames=[(i/30,pose(.65),None) for i in range(60)]
        self.assertIsNone(geometry.detect(frames,1,30))
        for i in range(1,60):
            frames[i]=(i/30,None,None)
        self.assertFalse(geometry.usable(frames,1))
        self.assertIsNone(geometry.detect(frames,1,30))


class Queue(unittest.TestCase):
    def setUp(self):
        self.db=sqlite3.connect(':memory:')
        self.addCleanup(self.db.close)
        self.db.execute('CREATE TABLE clips(id TEXT UNIQUE, media BLOB)')
        self.db.execute("INSERT INTO clips VALUES ('a', X'00')")
        store.initialize(self.db)
        store.initialize(self.db)

    def test_unique_work_and_cleanup(self):
        self.assertIsNone(store.enqueue(self.db,'missing'))
        for _ in range(2):
            self.assertEqual(store.enqueue(self.db,'a'),('queued',))
        self.assertEqual(len(store.dashboard(self.db,True)['jobs']),1)
        frames=[[0,pose(.65),None]]
        store.write_result(self.db,'a',{'frames':1},frames)
        self.assertEqual(store.retrieve(self.db,'a')['frames'],frames)
        self.assertEqual(store.enqueue(self.db,'a'),('ready',))
        self.assertNotIn('frames',store.dashboard(self.db,True)['jobs']['a'])
        self.db.execute('DELETE FROM clips')
        store.write_result(self.db,'a',{},frames)
        self.assertEqual(store.retrieve(self.db,'a')['status'],'idle')

    def test_retries_and_heartbeat(self):
        store.enqueue(self.db,'a')
        self.db.execute("UPDATE pose_jobs SET status='running'")
        self.assertEqual(store.enqueue(self.db,'a',True),('running',))
        self.db.execute("UPDATE pose_jobs SET status='failed',error='error'")
        self.assertEqual(store.enqueue(self.db,'a',True),('queued',))
        self.assertIsNone(store.retrieve(self.db,'a')['error'])
        self.db.execute('UPDATE engine_state SET heartbeat=unixepoch()')
        self.assertTrue(store.dashboard(self.db,True)['online'])
        self.assertFalse(store.dashboard(self.db,False)['online'])
        self.db.execute('UPDATE engine_state SET heartbeat=unixepoch()-60')
        self.assertFalse(store.dashboard(self.db,True)['online'])
