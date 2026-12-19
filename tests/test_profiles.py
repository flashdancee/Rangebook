import io
from email.message import Message
import json
from pathlib import Path
import sqlite3
import tempfile
import unittest
from unittest.mock import patch

import server
from engine import store


class Profiles(unittest.TestCase):
    def setUp(self):
        tmp=tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        source=patch.object(server,'DATA',Path(tmp.name))
        source.start()
        self.addCleanup(source.stop)
        db=server.connect()
        self.addCleanup(db.close)
        self.db=db
        self.cid='a'*32
        self.original={"rounds":{"shots":[{"clip":{"id":self.cid}}]},"tests":[]}
        # An old library, including a linked video older than the orphan cleanup threshold.
        db.execute("CREATE TABLE library (id INTEGER PRIMARY KEY, rev INTEGER, content TEXT)")
        db.execute("INSERT INTO library VALUES(1,4,?)",(json.dumps(self.original),))
        db.execute("CREATE TABLE clips (id TEXT UNIQUE,mime TEXT,media BLOB,created INTEGER)")
        db.execute("INSERT INTO clips VALUES(?,'video/webm',X'00',0)",(self.cid,))
        db.commit()
        server.initialize()
        self.handler=object.__new__(server.Handler)
        self.handler.headers={'Host':'127.0.0.1','X-Rangebook':'local'}
        self.handler.reply=self.reply
        self.handler.send_error=lambda code:self.reply(None,status=code)
        self.handler.connection=type('Connection',(),{'settimeout':lambda *_:None})()

    def reply(self,payload,status=200):
        self.response=status,payload

    def request(self,route,body=None):
        h=self.handler
        h.path=route
        if body is None:
            h.do_GET()
        else:
            raw=json.dumps(body).encode()
            h.rfile=io.BytesIO(raw)
            h.headers['Content-Length']=str(len(raw))
            h.do_POST()
        return self.response

    def create(self):
        status,data=self.request('/api/p/1/profile',dict(action='create',name='Other',hand='LH'))
        self.assertEqual((status,data['id']),(200,2))

    def test_uploaded_size_matches_stored_clip(self):
        h=self.handler
        h.path='/api/p/1/clips'
        payload=b'x'*(130*1024)
        h.rfile=io.BytesIO(payload)
        headers=Message()
        for name,value in h.headers.items():
            headers[name]=value
        headers['Content-Length']=str(len(payload))
        headers['Content-Type']='video/webm'
        h.headers=headers
        h.do_POST()
        status,result=self.response
        self.assertEqual((status,result["size"]),(201,len(payload)))
        self.assertEqual(self.request('/api/storage')[1]['videoBytes'],len(payload)+1)

    def test_upgrade_and_edit(self):
        self.create()
        server.initialize()
        first=self.request('/api/library')[1]
        self.assertEqual(first['state'],self.original)
        self.assertEqual(first['rev'],4)
        self.assertEqual(self.db.execute("SELECT owner FROM clips").fetchone(),(1,))
        other=self.request('/api/p/2/library')[1]
        self.assertEqual(other['state'],dict(tests=[],rounds=None))
        self.assertEqual(other['profiles'][1]['hand'],'LH')
        self.assertEqual(self.request('/api/p/1/profile',dict(action='edit',name='other',hand='RH'))[0],409)
        self.assertEqual(self.request('/api/p/1/profile',dict(action='edit',name='Alex',hand='LH'))[0],200)
        self.assertEqual(self.request('/api/p/1/library')[1]['profiles'][0]['name'],'Alex')
        self.assertEqual(self.request('/api/p/1/library')[1]['state'],self.original)

    def test_other_profile_cannot_claim_clip_or_job(self):
        self.create()
        with self.db:
            store.enqueue(self.db,self.cid)
        for route in ['analysis/','clips/']:
            self.assertEqual(self.request('/api/p/2/'+route+self.cid)[0],404)
        self.assertFalse(self.request('/api/p/2/engine')[1]['jobs'])
        self.assertIn(self.cid,self.request('/api/p/1/engine')[1]['jobs'])
        self.assertEqual(self.request('/api/p/2/library',dict(rev=0,state=self.original))[0],400)
        state={"rounds":None,"tests":[{"shots":[]}]}
        self.assertEqual(self.request('/api/p/2/library',dict(rev=0,state=state))[0],200)
        self.assertEqual(self.request('/api/p/2/library',dict(rev=0,state=state))[0],409)
        self.assertEqual(self.request('/api/p/1/library')[1]['state'],self.original)
        self.assertEqual(self.request('/api/p/2/library')[1]['state'],state)
        self.assertEqual(self.request('/api/p/99/library')[0],404)
