import io
import ipaddress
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

    def test_simulator_download_is_self_contained(self):
        with zipfile.ZipFile(io.BytesIO(server.windows_bundle())) as package:
            self.assertIsNone(package.testzip())
            self.assertEqual(package.read("server.txt").strip(), b"10.1.2.3")
            self.assertEqual(set(package.namelist()),{"rangebook_sim.py","rangebook_connector.py",
                                                   "Instructions.txt","Start Rangebook.cmd","server.txt"})
            for name in ("rangebook_sim.py","rangebook_connector.py"):
                compile(package.read(name),name,"exec")
