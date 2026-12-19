"""Synthetic data, no network and no user credentials."""
import json
import unittest
from unittest.mock import Mock, patch
from coach import service


class Providers(unittest.TestCase):
    sheets=[dict(image="/9g=",launch={"speed":50,"vla":11})]

    def mock_review(self,provider,body,status=200):
        key="sk-"+("ant-" if provider=="claude" else "")+"testing"
        with patch.object(service,"PROVIDER",provider), patch.object(service,"MANAGED",False), patch.object(service,"KEY_FILE") as secret, \
                patch("http.client.HTTPSConnection") as connection:
            secret.read_text.return_value=key
            connection.return_value.getresponse.return_value=Mock(status=status,read=lambda size:json.dumps(body).encode())
            result=service.review(self.sheets)
            method,path,payload,headers=connection.return_value.request.call_args.args
            self.assertEqual(method,"POST")
            self.assertNotIn(key.encode(),payload)
            self.assertNotIn(key,json.dumps(result))
            self.assertNotIn(key,json.dumps(service.account()))
            return connection.call_args.args[0],path,json.loads(payload),headers,result

    def test_claude(self):
        host,path,body,headers,result=self.mock_review("claude",{"content":[{"type":"text","text":"practice"}]})
        self.assertEqual((host,path,result["review"]),("api.anthropic.com","/v1/messages","practice"))
        self.assertIn("x-api-key",headers)
        self.assertNotIn("Authorization",headers)
        self.assertEqual(body["messages"][0]["content"][0]["source"]["media_type"],"image/jpeg")
        self.assertEqual(body["max_tokens"],750)

    def test_openai(self):
        response={"output":[{"type":"reasoning"},{"type":"message","content":[{"type":"output_text","text":"tempo"}]}]}
        host,path,body,headers,result=self.mock_review("openai",response)
        self.assertEqual((host,path,result["review"]),("api.openai.com","/v1/responses","tempo"))
        self.assertIn("Authorization",headers)
        self.assertNotIn("x-api-key",headers)
        self.assertEqual(body["reasoning"],{"effort":"low"})
        self.assertFalse(body["store"])
        self.assertTrue(body["input"][0]["content"][0]["image_url"].startswith("data:image/jpeg;base64,"))

    def test_wrong_key_type_stays_local(self):
        with patch.object(service,"PROVIDER","claude"),patch.object(service,"MANAGED",False),patch.object(service,"KEY_FILE") as secret, \
                patch("http.client.HTTPSConnection") as connection:
            secret.read_text.return_value="sk-"+"testing"
            self.assertFalse(service.signed_in())
            with self.assertRaises(ValueError):
                service.review(self.sheets)
            connection.assert_not_called()

    def test_provider_error_and_redirect_are_private(self):
        for code in (307,401,429):
            result=self.mock_review("claude",{"error":"private data"},code)[-1]
            self.assertNotIn("private data",result["error"])
            self.assertIn(str(code),result["error"])

    def test_provider_swap_needs_new_consent(self):
        with patch.object(service,"review") as call:
            result=service.respond({"op":"review","confirmed":True,"account":{},"sheets":self.sheets})
            self.assertIn("changed",result["error"])
            call.assert_not_called()

    def test_codex_uses_fixed_model_and_no_tools(self):
        with patch.object(service,"PROVIDER","codex"),patch("subprocess.run") as run:
            run.return_value.returncode=1
            service.review(self.sheets)
            cmd=run.call_args.args[0]
            self.assertEqual(cmd[cmd.index("--model")+1],"gpt-6.2-sol")
            for flag in ('model_reasoning_effort="low"',"--ephemeral","read-only","shell_tool"):
                self.assertIn(flag,cmd)
            self.assertNotIn(self.sheets[0]["image"],run.call_args.kwargs["input"])
