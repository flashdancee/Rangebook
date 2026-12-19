import io
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import time
import unittest
from unittest.mock import patch

import phone
import review
import server
import swings


class Swings(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.enterContext(patch.object(server, 'DATA', Path(temp.name)))
        server.initialize()
        self.db = server.connect()
        self.addCleanup(self.db.close)
        self.addCleanup(review.PENDING.clear)
        self.upload('a')
        self.upload('b')

    def upload(self, letter):
        meta = dict(id=letter*32, session='c'*32, at='2026-08-04T22:34:56-04:00',
                    hand='LH', view='Face on', club='DR', fps=120)
        phone.receive(self.db, 1, meta, io.BytesIO(b'0000ftyp'), 8, True, server.MAX_STATE)

    def rows(self):
        with self.db:
            return swings.listing(self.db, 1, True)['swings']

    def pair(self):
        state = json.loads(self.db.execute('select content from library').fetchone()[0])
        group = state['tests'][0]
        group['notes'] = 'never send'
        shot = group['shots'][0]
        shot['monitor'] = dict(clip='private', speed=57, axis=-2)
        state['rounds'] = dict(shots=[dict(shot, course='Test', hole=5)])
        with self.db:
            self.db.execute('update library set content=?', (json.dumps(state),))

    def test_shared_course_and_atomic_batch(self):
        self.pair()
        one, two, course = self.rows()
        self.assertEqual((one['shared'],course['shared']), (2,2))
        self.assertTrue(course['course'])
        batch = dict(rev=2, keys=[one['key'], course['key']], action='delete')
        with self.assertRaises(ValueError):
            swings.mutate(self.db,1,batch)
        self.assertEqual(self.rows(), [one,two,course])
        self.assertTrue(swings.mutate(self.db,1,dict(batch,keys=[one['key'],two['key']])))
        self.assertFalse(swings.mutate(self.db,1,batch))
        self.assertEqual(self.rows()[0]['shared'],1)
        self.assertEqual(self.db.execute('select clip from pose_jobs').fetchall(), [('a'*32,)])
        swings.mutate(self.db,1,dict(rev=3,keys=[course['key']],action='detach'))
        self.upload('b')
        self.assertEqual(self.rows(), [])
        self.assertEqual(self.db.execute('select count(*) from pose_jobs').fetchone(), (0,))
        state = json.loads(self.db.execute('select content from library').fetchone()[0])
        self.assertEqual(state['tests'][0]['notes'],'never send')
        shot = state['rounds']['shots'][0]
        self.assertEqual((shot['hole'], shot['monitor']['speed']), (5,57))
        self.assertNotIn('clip',shot)

    def test_upload_between_selection_and_confirm(self):
        old = self.rows()[0]
        self.upload('d')
        self.assertFalse(swings.mutate(self.db,1,dict(rev=2,keys=[old['key']],action='delete')))
        self.assertEqual(len(self.rows()),3)
        for keys in [[],[old['key']]*2,['2'+old['key'][1:]]]:
            with self.assertRaises(ValueError):
                swings.mutate(self.db,1,dict(rev=3,keys=keys,action='delete'))

    def fake(self):
        self.enterContext(patch('review.samples',return_value=dict(image='frames')))
        def bridge(data):
            if data['op']=='status':
                return dict(ready=True,account=dict(destination='Mock',model='Test'))
            return {'review':'One cue'}
        return self.enterContext(patch('review.bridge',side_effect=bridge))

    def test_shared_unlink_invalidates_preview(self):
        self.pair()
        bridge = self.fake()
        s = self.rows()[0]
        ticket = review.handle(self.db,1,dict(op='preview',clips=[s]))['ticket']
        swings.mutate(self.db,1,dict(rev=2,keys=[s['key']],action='delete'))
        with self.assertRaises(ValueError):
            review.handle(self.db,1,dict(op='confirm',confirmed=True,ticket=ticket), server.connect)
        bridge.assert_called_once_with({'op':'status'})

    def test_history_background_context_and_deletion(self):
        bridge = self.fake()
        s = self.rows()[0]
        choices = [dict(id=s['id'],key=s['key'])]
        body = dict(op='preview',focus='Contact',clips=choices)
        result = review.handle(self.db,1,body)
        self.assertEqual(result['sheets'][0]['launch'],dict(hand='LH',view='Face on',club='DR'))
        self.assertEqual(result['context'],'')
        job = review.handle(self.db,1,dict(op='confirm',confirmed=True,ticket=result['ticket'],background=True),
                            server.connect)['job']
        for _ in range(100):
            history = review.history(self.db,1)
            if history['reviews']:
                break
            time.sleep(.01)
        self.assertEqual(history['reviews'][0]['id'],job)
        self.assertFalse(review.history(self.db,2)['reviews'])
        self.assertEqual(bridge.call_count,2)
        self.assertEqual(review.handle(self.db,1,body)['context'],'')
        result = review.handle(self.db,1,dict(body,previous=job,clips=[dict(choices[0],hand='RH',club='7I',view='')]))
        self.assertEqual(result['context'],'One cue')
        self.assertEqual(result['sheets'][0]['launch'],dict(hand='RH',club='7I'))
        with self.assertRaises(ValueError):
            review.handle(self.db,1,dict(body,focus='free text'))
        with patch('review.time.monotonic',return_value=time.monotonic()+190):
            self.assertIn('error',review.handle(self.db,1,dict(op='confirm',ticket=result['ticket'],confirmed=True)))
        swings.mutate(self.db,1,dict(rev=2,keys=[s['key']],action='delete'))
        self.assertEqual(review.history(self.db,1),{'reviews':[],'jobs':[],'progress':None})


    def test_progress_deduplicates_and_separates_hands(self):
        def sample(i, hand='RH'):
            return dict(monitor=dict(id=f'{hand}{i}', club='DR', hand=hand, time=i+1, speed=40+i, axis=i-5))
        shots = [sample(i) for i in range(10)] + [sample(9), sample(12, 'LH')]
        state = dict(tests=[dict(shots=shots)])
        result = review.progress(state)
        self.assertEqual((result['hand'],result['club']), ('RH','Driver'))
        self.assertEqual(result['recent'], dict(speed=round(47/.44704,1),axis=2))
        self.assertEqual(result['prior']['axis'], -3)
        shots.pop(1)
        self.assertIsNone(review.progress(state)['prior'])
