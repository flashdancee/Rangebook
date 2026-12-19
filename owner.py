"""An installation owner pairs one browser from a private Docker terminal."""
import hashlib
import hmac
from http.cookies import SimpleCookie, CookieError
import json
import os
from pathlib import Path
import secrets
import threading
import time

COOKIE="__Host-rangebook-owner"
LIFE=30*86400
LOCK=threading.Lock()
ROOT=Path(os.getenv("RANGEBOOK_DATA", "/data"))


def digest(value):
    return hashlib.sha256(value.encode()).hexdigest()


def save(name, token, lifetime):
    tmp=ROOT/(name+".tmp")
    with tmp.open("w") as f:
        os.fchmod(f.fileno(),0o600)
        json.dump([digest(token),time.time()+lifetime],f)
    tmp.replace(ROOT/name)


def valid(name,value):
    try:
        expected,expires=json.loads((ROOT/name).read_text())
        return time.time()<expires and hmac.compare_digest(digest(value),expected)
    except (OSError,ValueError,TypeError):
        return False


def paired(headers):
    cookies=SimpleCookie()
    try:
        cookies.load(headers.get("Cookie",""))
    except CookieError:
        return False
    return COOKIE in cookies and valid("owner-session",cookies[COOKIE].value)


def issue():
    token=secrets.token_hex(8).upper()
    save("owner-pair",token,600)
    return "-".join(token[i:i+4] for i in range(0,16,4))


def pair(code):
    with LOCK:
        if not isinstance(code,str) or not valid("owner-pair",code.strip().upper().replace("-","")):
            return None
        (ROOT/"owner-pair").unlink()
        token=secrets.token_urlsafe(32)
        save("owner-session",token,LIFE)
        return cookie(token)


def cookie(token):
    return f"{COOKIE}={token}; Path=/; Max-Age={LIFE if token else 0}; Secure; HttpOnly; SameSite=Strict"


if __name__=="__main__":
    os.umask(0o077)
    print("Rangebook owner pairing • enter this only in your own Rangebook dashboard")
    print(issue())
    print("Valid once for 10 minutes. Pairing replaces any previous owner browser.")
