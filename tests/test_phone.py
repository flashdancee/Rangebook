import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import phone
import server


class Phone(unittest.TestCase):
    def setUp(self):
        temp=tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        root=patch.object(server,"DATA",Path(temp.name))
        root.start()
        self.addCleanup(root.stop)
        server.initialize()
        self.db=server.connect()
        self.addCleanup(self.db.close)
        with self.db:
            self.db.execute("INSERT INTO golfers VALUES(2,'Golf Test','RH')")
            self.db.execute("INSERT INTO library SELECT 2,0,content FROM library WHERE id=1")
        self.meta=dict(id='a'*32, session='b'*32, club='DR', view='Face on', hand='LH',
                       at='2026-08-04T22:34:56.123456789-04:00', fps=119.9, tail=1.4)
        self.movie=b'\x00\x00\x00\x20ftyp'+b'A'*200000

    def upload(self,owner=2):
        return phone.receive(self.db,owner,self.meta,io.BytesIO(self.movie),len(self.movie),True,server.MAX_STATE)

    def state(self,owner=2):
        rev,raw=self.db.execute("select rev,content from library where id=?",(owner,)).fetchone()
        return rev,json.loads(raw)["tests"]

    def test_retry_ownership_and_queue(self):
        self.assertEqual(self.upload(),self.meta['id'])
        self.upload()
        self.assertEqual(self.state(1),(0,[]))
        with self.assertRaises(ValueError):
            self.upload(1)
        self.meta.update(id='c'*32)
        self.upload()
        rev,tests=self.state()
        self.assertEqual((rev,len(tests),len(tests[0]['shots'])),(2,1,2))
        self.assertEqual(tests[0]['date'],'2026-08-04')
        self.assertEqual(tests[0]['shots'][0]['savedAt'],'22:34:56')
        self.assertEqual(tests[0]['shots'][0]['clip']['fps'],119.9)
        self.assertNotIn('monitor',tests[0])
        self.assertEqual(len(server.references({'tests':tests})),2)
        self.assertEqual(self.db.execute('select count(*) from pose_jobs').fetchone()[0],2)
        self.assertEqual(self.db.execute('select media from clips').fetchone()[0],self.movie)

    def test_square_and_rejection(self):
        self.meta.update(lead=10.9,tail=10.01,reading=dict(kind='full',speed=63.4,vla=10,hla=-2,axis=-6.1,spin=2700,back=2600,side=300))
        self.upload()
        shot=self.state()[1][0]['shots'][0]
        self.assertAlmostEqual(shot['clip']['squareTail'],10.46)
        self.assertAlmostEqual(shot['clip']['triggerAt'],10.9)
        self.assertEqual(shot['monitor']['axis'],-6.1)
        self.assertEqual(shot['monitor']['delivery'],'practice')
        self.assertEqual(shot['monitor']['club'],'DR')
        self.meta.update(id='d'*32)
        self.meta['reading']['speed']=999
        with self.assertRaises(ValueError):
            self.upload()
        self.assertEqual(self.state()[0],1)

    def test_malformed_and_rollback(self):
        with self.assertRaises(ValueError):
            phone.receive(self.db,2,self.meta,io.BytesIO(self.movie),len(self.movie)+1,True,server.MAX_STATE)
        with patch.object(server.store,'enqueue',side_effect=RuntimeError()):
            with self.assertRaises(RuntimeError):
                self.upload()
        self.assertEqual(self.db.execute('select count(*) from clips').fetchone()[0],0)
        self.assertEqual(self.state(),(0,[]))
        self.meta.update(fps=float('nan'))
        with self.assertRaises(ValueError):
            self.upload()

    def test_preview_only_for_selected_profile_and_expires(self):
        jpeg=b'\xff\xd8test\xff\xd9'
        viewer=phone.Viewfinder()
        viewer.put(1,jpeg)
        self.assertEqual(viewer.get(1),jpeg)
        self.assertFalse(viewer.get(2))
        viewer.expires=0
        self.assertFalse(viewer.get(1))
        viewer.clear()
        self.assertIsNone(viewer.frame)

    def test_release_order(self):
        self.assertEqual(phone.release(server.DATA),(0,None))
        directory=server.DATA/'android'
        directory.mkdir()
        for suffix in ['1','8','11','0','abc','12.apk.tmp','09']:
            (directory/('Rangebook-'+suffix+'.apk')).touch()
        self.assertEqual(phone.release(server.DATA),(11,directory/'Rangebook-11.apk'))
