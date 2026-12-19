import io
import ipaddress
from pathlib import Path
import sqlite3
import tempfile
import unittest
import zipfile
from unittest.mock import patch

import server


class LanTest(unittest.TestCase):
    def setUp(self):
        settings=patch.multiple(server, LAN_IP="10.1.2.3", LAN=ipaddress.ip_network("192.168.50.0/24"))
        settings.start()
        self.addCleanup(settings.stop)
        self.h=object.__new__(server.Handler)
        self.h.path="/api/library"
        self.h.headers={"Host":"10.1.2.3:8787"}
        self.h.client_address=("192.168.50.25",54231)
        self.h.send_error=lambda code:self.assertEqual(code,403)

    def test_source_address_and_host_are_both_checked(self):
        self.assertTrue(self.h.allowed())
        self.h.headers["Host"]="localhost:8787"
        self.assertFalse(self.h.allowed())
        self.h.headers["Host"]="10.1.2.3:8787"
        self.h.headers["X-Forwarded-For"]="192.168.50.25"
        self.h.client_address=("10.1.2.17",54231)
        self.assertFalse(self.h.allowed())
        self.h.client_address=("127.0.0.1",54231)
        self.h.headers["Host"]="127.0.0.1:8080"
        self.assertTrue(self.h.allowed())

    def test_origin_and_write_guards_remain(self):
        self.assertFalse(self.h.allowed(True))
        self.h.headers["X-Rangebook"]="local"
        self.h.headers["Origin"]="http://10.1.2.3:8787"
        self.assertTrue(self.h.allowed(True))
        self.h.headers["Origin"]="https://example.org"
        self.assertFalse(self.h.allowed(True))

    @patch.multiple(server,PROXY="10.1.2.4",HTTPS_HOST="rangebook.home.arpa")
    def test_only_private_proxy_can_assert_secure_origin_and_client(self):
        h=self.h
        h.headers={"Host":"rangebook.home.arpa","Origin":"https://rangebook.home.arpa",
                   "X-Forwarded-Proto":"https","X-Forwarded-For":"192.168.50.14","X-Rangebook":"local"}
        self.assertFalse(h.allowed(True))
        h.client_address=("10.1.2.4",5000)
        self.assertTrue(h.allowed(True))
        for key,value in (("Host","10.1.2.3:8787"),("Origin","http://rangebook.home.arpa"),
                          ("X-Forwarded-Proto","http"),("X-Forwarded-For","10.0.1.102"),
                          ("X-Forwarded-For","192.168.50.14, 192.168.50.15"),("X-Forwarded-For","")):
            with patch.dict(h.headers,{key:value}):
                self.assertFalse(h.allowed(True))

    def test_simulator_download_is_self_contained(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            folder = root / "connector"
            folder.mkdir()
            for name in ("rangebook_sim.py","rangebook_connector.py","start_windows.cmd"):
                (folder/name).write_bytes((server.BASE/"connector"/name).read_bytes())
            with zipfile.ZipFile(folder/"runtime.zip","w") as runtime:
                runtime.writestr("runtime/python.exe",b"mock interpreter")
                runtime.writestr("runtime/bleak/__init__.py",b"")
            with patch.object(server,"BASE",root):
                data = server.windows_bundle.__wrapped__()
        with zipfile.ZipFile(io.BytesIO(data)) as package:
            self.assertIsNone(package.testzip())
            self.assertEqual(package.read("server.txt").strip(), b"10.1.2.3")
            self.assertIn("runtime/python.exe",package.namelist())
            self.assertIn("runtime/bleak/__init__.py",package.namelist())
            cmd = package.read("Start Rangebook.cmd").decode()
            self.assertIn(r"runtime\python.exe",cmd)
            self.assertNotIn("pip install",cmd)
            self.assertIn("Square practice",package.read("Instructions.txt").decode())
            for name in ("runtime/rangebook_sim.py","runtime/rangebook_connector.py"):
                compile(package.read(name),name,"exec")

    def test_shared_library_storage_and_alert(self):
        db=sqlite3.connect(":memory:")
        self.addCleanup(db.close)
        db.execute("CREATE TABLE clips(owner INTEGER, media BLOB)")
        disk = server.shutil.disk_usage(server.BASE)
        with patch("server.shutil.disk_usage",return_value=disk._replace(total=32<<30, used=6<<30, free=24<<30)) as usage:
            empty=server.storage_summary(db)
            self.assertFalse(empty["low"])
            self.assertEqual(empty["videoBytes"],0)
            self.assertEqual((empty["used"],empty["reserved"]),(6<<30,2<<30))
            db.execute("INSERT INTO clips VALUES(1,zeroblob(123)),(2,zeroblob(456))")
            for total, free in ((32,3),(100,9),(12,2)):
                usage.return_value=disk._replace(total=total<<30,free=free<<30)
                stats=server.storage_summary(db)
                self.assertTrue(stats["low"])
                self.assertEqual((stats["clips"],stats["videoBytes"]),(2,579))
