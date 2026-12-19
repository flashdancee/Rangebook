import json
import sqlite3
import unittest
from unittest.mock import patch
import review


class Review(unittest.TestCase):
    def setUp(self):
        db=self.db=sqlite3.connect(':memory:')
        self.addCleanup(db.close)
        db.execute("create table clips(id text, owner integer)")
        db.execute("create table library(id integer, content text)")
        for i in (1,2):
            cid=str(i)*32
            db.execute("insert into clips values(?,?)",(cid,i))
            shot={"clip":{"id":cid},"monitor":{"speed":49.2,"time":100,"hand":"LH",
                  "club":"arbitrary text","session":"secret","view":"Face on"}}
            db.execute("insert into library values(?,?)",(i,json.dumps({"tests":[{"shots":[shot],"notes":"secret"}]})))
        self.choice={"op":"preview","clips":[{"id":"1"*32,"impact":2}]}
        self.account={"destination":"Test service","model":"Mock","subscription":False}
        self.bridge=patch('review.bridge',return_value={"ready":True,"account":self.account})
        self.mock=self.bridge.start()
        self.addCleanup(self.bridge.stop)
        self.addCleanup(review.PENDING.clear)

    def test_preview_only_and_explicit_confirm_once_per_golfer(self):
        with patch('review.samples',return_value={"image":"test"}):
            result=review.handle(self.db,1,self.choice)
        self.mock.assert_called_once_with({"op":"status"})
        self.assertEqual(result["sheets"][0]["launch"],{"speed":49.2,"hand":"LH","view":"Face on"})
        confirm={"op":"confirm","ticket":result["ticket"]}
        with self.assertRaises(ValueError):
            review.handle(self.db,1,confirm)
        confirm["confirmed"]=True
        self.assertIn("error",review.handle(self.db,2,confirm))
        self.assertEqual(self.mock.call_count,1)
        review.handle(self.db,1,confirm)
        self.assertEqual(self.mock.call_args.args[0],dict(op="review",confirmed=True,sheets=result["sheets"],account=self.account))
        self.assertIn("error",review.handle(self.db,1,confirm))
        self.assertEqual(self.mock.call_count,2)

    def test_unlinked_or_wrong_golfer_or_bad_time(self):
        with self.assertRaises(ValueError):
            review.handle(self.db,2,self.choice)
        for invalid in ([],[{"id":"3"*32}],[{"id":"1"*32,"impact":float('nan')}],self.choice['clips']*2):
            with self.assertRaises(ValueError):
                review.handle(self.db,1,dict(op='preview',clips=invalid))
        self.mock.assert_not_called()

    def test_revoked_before_sending(self):
        with patch('review.samples',return_value={"image":"test"}):
            preview=review.handle(self.db,1,self.choice)
        self.db.execute("DELETE FROM clips")
        with self.assertRaises(ValueError):
            review.handle(self.db,1,dict(op="confirm",confirmed=True,ticket=preview["ticket"]))
        self.mock.assert_called_once_with({"op":"status"})
