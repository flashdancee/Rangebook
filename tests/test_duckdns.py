"""Offline tests for the optional DNS-01 hook. No real credentials or DNS calls."""
import os
from unittest import TestCase
from unittest.mock import patch
from urllib.parse import parse_qs, urlsplit

from deploy import duckdns_hook as hook


class DuckDNS(TestCase):
    def setUp(self):
        self.host="rangebook.example.duckdns.org"
        self.value="test" + "x"*39
        self.empty={""}
        self.own={self.value}
        self.foreign={"someone-else"}
        self.config=self.enterContext(patch.object(hook,"CONFIG"))
        (self.config / "hostname").read_text.return_value=self.host
        self.enterContext(patch.dict(os.environ,{"CERTBOT_DOMAIN":self.host,
                                                 "CERTBOT_VALIDATION":self.value},clear=True))

    def test_shared_txt_never_replaced_or_cleared(self):
        with patch.object(hook,"update") as write, patch.object(hook,"authoritative") as read:
            for read.return_value in [self.foreign,self.foreign|self.own,self.foreign|self.empty]:
                for action in ("auth","cleanup"):
                    with self.assertRaises(hook.CheckFailed):
                        hook.run(action)
            write.assert_not_called()

    def test_auth_and_cleanup_only_own_value(self):
        replies=[self.empty,self.own,self.own,self.own]
        with patch.object(hook,"update") as write, patch.object(hook,"authoritative",side_effect=replies), patch.object(hook.time,"sleep"):
            hook.run("auth")
            write.assert_called_once_with("example",self.value)
            hook.run("cleanup")
            write.assert_called_with("example",self.value,clear=True)

    def test_bad_host_or_validation_never_posted(self):
        with patch.object(hook,"update") as write:
            for name, value in [("CERTBOT_DOMAIN","other.example.duckdns.org"),("CERTBOT_VALIDATION","")]:
                with patch.dict(os.environ,{name:value}), self.assertRaises(hook.CheckFailed):
                    hook.run("auth")
            write.assert_not_called()

    def test_clear_always_uses_txt_endpoint(self):
        token=self.config / "token"
        token.read_text.return_value="sample-"+"x"*20
        token.lstat.return_value.st_uid=0
        token.lstat.return_value.st_mode=0o100400
        with patch.object(hook,"HTTPSConnection") as client:
            response=client.return_value.getresponse.return_value
            response.status=200
            response.read.return_value=b"OK"
            hook.update("example",self.value,clear=True)
            url=client.return_value.request.call_args.args[1]
            params=parse_qs(urlsplit(url).query)
            self.assertEqual(set(params),{"domains","txt","token","clear"})
            self.assertEqual(params["txt"],[self.value])
            self.assertEqual(params["clear"],["true"])
            token.lstat.return_value.st_mode=0o100644
            with self.assertRaises(hook.CheckFailed):
                hook.update("example",self.value)
            client.assert_called_once()
