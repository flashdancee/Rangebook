import io
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import owner
from coach import service


class Owner(unittest.TestCase):
    def setUp(self):
        temp=tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root=Path(temp.name)
        self.enterContext(patch.object(owner,"ROOT",self.root))

    def test_pair_once_replace_and_expire(self):
        code=owner.issue()
        self.assertNotIn(code.replace("-",""),(self.root/"owner-pair").read_text())
        self.assertIsNone(owner.pair("incorrect"))
        cookie=owner.pair(code)
        self.assertIsNone(owner.pair(code))
        for control in ("HttpOnly","Secure","SameSite=Strict","__Host-"):
            self.assertIn(control,cookie)
        headers={"Cookie":cookie.split(";")[0]}
        self.assertTrue(owner.paired(headers))
        with patch("owner.time.time",return_value=1e11):
            self.assertFalse(owner.paired(headers))
        owner.pair(owner.issue())
        self.assertFalse(owner.paired(headers))
        code=owner.issue()
        with patch("owner.time.time",return_value=1e11):
            self.assertIsNone(owner.pair(code))

    def test_codex_device_output_is_filtered(self):
        with patch.object(service,'LOGIN',None),patch("subprocess.Popen") as start:
            for url,success in [('https://example.invalid',False),('https://auth.openai.com/codex/device',True)]:
                start.return_value.stdout=io.StringIO("private CLI diagnostics\n"+url+"\nABCD-EFGHJ\n")
                value=service.device_signin()
                self.assertNotIn("diagnostics",str(value))
                self.assertEqual('deviceCode' in value,success)

    def test_api_only_deployments_reject_dashboard_login(self):
        with patch.object(service,"MANAGED",False),patch("subprocess.Popen") as start:
            self.assertIn("error",service.manage('login',None))
            start.assert_not_called()

    def test_cannot_replace_an_account_without_disconnect(self):
        with patch.object(service,"MANAGED",True),patch.object(service,"signed_in",return_value=True), \
                patch("subprocess.Popen") as start:
            self.assertIn("error",service.manage('login',None))
            start.assert_not_called()

    def test_claude_key_private_and_removed_on_disconnect(self):
        file=self.root/"claude"
        with patch.object(service,"LOCAL_KEY",file),patch.object(service,"MANAGED",True), \
                patch.object(service,"PROVIDER","codex"),patch.object(service,"signed_in",return_value=False), \
                patch("http.client.HTTPSConnection") as client:
            key="sk-ant-"+"x"*25
            client.return_value.getresponse.return_value.status=401
            self.assertIn("error",service.manage('claude',key))
            self.assertFalse(file.exists())
            client.return_value.getresponse.return_value.status=200
            self.assertEqual(service.manage('claude',key),{"connected":True})
            self.assertEqual(file.stat().st_mode&0o777,0o600)
            self.assertEqual(service.api_key(),key)
            self.assertNotIn(key,str(service.respond({"op":"status"})))
            self.assertEqual(service.manage('logout',None),{"disconnected":True})
            self.assertFalse(file.exists())
