"""Offline protocol tests. These never connect to Bluetooth or a running simulator."""
import io
import json
import sqlite3
import struct
import time
import unittest
from collections import deque
from unittest.mock import patch

from connector import rangebook_connector as link
import monitor

CONFIG = dict(session="a"*32, mode="gspro", club="7I", hand="LH", profile=1, view="Face on")
RAW = b"\x11\x02\x37" + struct.pack("<7h", 5100, 1720, -125, 6100, -400, 6010, -420)


class Wire(unittest.TestCase):
    def test_fields(self):
        shot = link.decode(RAW)
        self.assertEqual(shot, dict(kind="full", speed=51, vla=17.2, hla=-1.25, spin=6100,
                                    axis=4, back=6010, side=-420))
        data = link.packet(4, True, shot)
        self.assertEqual(data["ShotNumber"], 4)
        self.assertEqual(data["BallData"]["Speed"], 114.084)
        self.assertFalse(data["ShotDataOptions"]["IsHeartBeat"])
        self.assertTrue(link.packet(4, False)["ShotDataOptions"]["IsHeartBeat"])
        self.assertIsNone(link.decode(RAW[:14]))
        self.assertIsNone(link.decode(b"\x11\x01\x00\x01\x01"))

    def test_putts(self):
        putt = link.decode(b"\x11\x02\x13"+struct.pack("<3h", 209, 0, -245))
        self.assertEqual(putt["kind"], "putt")
        self.assertNotIn("spin", putt)
        self.assertEqual(link.packet(1, False, putt)["BallData"]["TotalSpin"], 0)
        self.assertIsNone(link.decode(b"\x11\x02\x13"+struct.pack("<3h", 1501, 0, 0)))

    def test_split_concatenated_gspro_reply(self):
        frames = link.Frames()
        msg = '{"Code":201,"Message":"Café","Player":{"Club":"W3","Handed":"RH"}}{"Code":200}\r\n'
        response = [obj for b in msg.encode() for obj in frames.feed(bytes([b]))]
        self.assertEqual(len(response), 2)
        session = link.Session(CONFIG, deque(), [0])
        session.reply(response[0])
        self.assertEqual((session.club,session.hand), ("3W","RH"))
        session.reply({"Code":201,"Player":{"Club":"H7"}})
        self.assertTrue(session.unsupported)
        session.reply({"Code":501})
        self.assertIn("rejected", session.gs)

    def test_duplicate_notification_forwarded_once(self):
        class Sink(io.BytesIO):
            def is_closing(self):
                return False
        s = link.Session(CONFIG, deque(), [0])
        s.writer = Sink()
        s.applied = ("7I","LH")
        s.notify(b"\x11\x01\x00\x01\x01")
        self.assertTrue(s.ready)
        for _ in range(2):
            s.notify(RAW)
        self.assertFalse(s.ready)
        self.assertEqual(len(s.outbox), 1)
        self.assertEqual(json.loads(s.writer.getvalue())["ShotNumber"], 1)
        self.assertEqual(s.outbox[0][0]["delivery"], "sent")
        self.assertGreater(s.rearm_at, time.monotonic())

    def test_offline_keeps_only_local_record(self):
        s = link.Session(CONFIG, deque(), [0])
        s.applied = ("7I","LH")
        s.notify(RAW)
        self.assertEqual(s.outbox[0][0]["delivery"],"offline")

    def test_square_practice_records_once_without_simulator(self):
        session=link.Session(dict(CONFIG,mode="square"),deque(),[0])
        session.applied=("7I","LH")
        with patch.object(session,"send",side_effect=AssertionError("unexpected simulator write")):
            session.notify(RAW)
            session.notify(RAW)
        self.assertEqual(len(session.outbox),1)
        shot=session.outbox[0][0]
        self.assertEqual((shot["delivery"],shot["club"],shot["hand"]),("practice","7I","LH"))
        self.assertEqual(monitor.reading(shot)["speed"],51)


class Inbox(unittest.TestCase):
    def setUp(self):
        self.db=sqlite3.connect(":memory:")
        self.addCleanup(self.db.close)
        self.db.execute("CREATE TABLE golfers(id INTEGER PRIMARY KEY)")
        self.db.executemany("INSERT INTO golfers VALUES(?)",[(1,), (2,)])
        monitor.initialize(self.db)
        self.monitor=monitor.Monitor()
        self.shot=dict(CONFIG, **link.decode(RAW), time=time.time(), delivery="sent", id="b"*32)

    def control(self, op, profile=1):
        return self.monitor.handle(self.db,"control",dict(CONFIG,op=op),profile)

    def test_retries_are_idempotent_and_scoped(self):
        body=dict(peer="d"*32,shot=self.shot,delay=.5)
        for _ in range(2):
            self.monitor.handle(self.db,"device",body)
        self.assertEqual(len(self.control("peek")["pending"]), 1)
        self.assertFalse(self.control("peek",2)["pending"])
        state={"tests":[{"monitor":CONFIG["session"],"shots":[{"monitor":self.shot}]}]}
        monitor.acknowledge(self.db,state,2)
        self.assertEqual(len(self.control("peek")["pending"]), 1)
        monitor.acknowledge(self.db,state,1)
        self.monitor.handle(self.db,"device",body)
        self.assertFalse(self.control("peek")["pending"])

    def test_no_camera_control_after_lease(self):
        self.assertTrue(self.control("start")["active"])
        self.assertTrue(self.control("start",2)["busy"])
        self.assertEqual(self.monitor.handle(self.db,"device",{"peer":"c"*32})["control"],CONFIG)
        self.assertTrue(self.monitor.handle(self.db,"device",{"peer":"e"*32})["busy"])
        with patch.object(monitor.time,"monotonic",return_value=time.monotonic()+30):
            self.assertFalse(self.control("pulse")["active"])
            self.assertTrue(self.control("start",2)["active"])

    def test_browser_lease_scopes_readings_and_keeps_connector_idle(self):
        start=dict(CONFIG,mode="square",direct=True,op="start")
        def send(body,profile=2):
            return self.monitor.handle(self.db,"control",body,profile)
        record=dict(start,op="reading",shot=self.shot,delay=.1)
        with self.assertRaises(ValueError):
            send(record)
        self.assertTrue(send(start)["active"])
        self.assertIsNone(self.monitor.handle(self.db,"device",{"peer":"c"*32})["control"])
        with self.assertRaises(ValueError):
            send(record,1)
        for _ in range(2):
            self.assertEqual(send(record)["received"],self.shot["id"])
        shots=send(dict(start,op="pulse"))["pending"]
        self.assertEqual(len(shots),1)
        self.assertEqual((shots[0]["mode"],shots[0]["delivery"]),("square","practice"))
        self.assertEqual(send(dict(start,op="stop"))["active"],False)
        self.assertFalse(self.control("peek",1)["pending"])
        with self.assertRaises(ValueError):
            send(record)
        with self.assertRaises(ValueError):
            send(dict(start,mode="gspro"))
        self.assertTrue(self.control("start")["active"])
        self.assertEqual(self.monitor.handle(self.db,"device",{"peer":"c"*32})["control"],CONFIG)

    def test_invalid_readings_rejected(self):
        for field,value in [("vla",float('nan')), ("id",""), ("speed",True), ("club","bogus")]:
            with self.assertRaises(ValueError):
                monitor.reading({**self.shot,field:value})
