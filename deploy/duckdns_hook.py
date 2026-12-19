#!/usr/bin/python3
"""Certbot DNS-01 hook for one hostname below a DuckDNS account label."""
from concurrent.futures import ThreadPoolExecutor
from http.client import HTTPSConnection
import os
from pathlib import Path
import re
import stat
import sys
import time
from urllib.parse import urlencode

CONFIG = Path("/etc/letsencrypt/rangebook")
API = "www.duckdns.org"


class CheckFailed(Exception):
    pass


def settings():
    host = (CONFIG / "hostname").read_text().strip()
    match = re.fullmatch(r"[a-z0-9-]+\.([a-z0-9-]+)\.duckdns\.org", host)
    requested = os.environ.get("CERTBOT_IDENTIFIER") or os.environ.get("CERTBOT_DOMAIN")
    if not match or host != requested:
        raise CheckFailed("Host does not match the configured Rangebook name.")
    validation = os.environ.get("CERTBOT_VALIDATION", "")
    if not re.fullmatch(r"[A-Za-z0-9_-]{43}", validation):
        raise CheckFailed("Invalid DNS-01 validation value.")
    return host, match.group(1), validation


def update(label, value, clear=False):
    # The TXT argument must be present even when clearing a record. The other
    # DuckDNS endpoint updates addresses. Do not log the URL or follow redirects.
    token_file = CONFIG / "token"
    info = token_file.lstat()
    if not stat.S_ISREG(info.st_mode) or info.st_uid != 0 or info.st_mode & 0o077:
        raise CheckFailed("Use a root-owned, private DuckDNS credential file.")
    token = token_file.read_text().strip()
    if not re.fullmatch(r"[a-zA-Z0-9_-]{16,128}", token) or not value:
        raise CheckFailed("Invalid DuckDNS input.")
    params = dict(domains=label, token=token, txt=value)
    if clear:
        params["clear"] = "true"
    client = HTTPSConnection(API, timeout=25)
    try:
        client.request("GET", "/update?" + urlencode(params))
        response = client.getresponse()
        if response.status != 200 or response.read(128).strip() != b"OK":
            raise CheckFailed("DuckDNS rejected the TXT update.")
    finally:
        client.close()


def authoritative(host):
    import dns.flags
    import dns.message
    import dns.query
    import dns.resolver
    import dns.rdatatype
    import dns.exception

    resolver = dns.resolver.Resolver()
    servers = [str(a) for a in resolver.resolve("duckdns.org", "NS", lifetime=8)]

    def ask(name):
        try:
            address = str(resolver.resolve(name, "A", lifetime=4)[0])
            q = dns.message.make_query("_acme-challenge." + host, "TXT")
            q.flags &= ~dns.flags.RD
            r = dns.query.udp(q, address, timeout=4)
            if not r.flags & dns.flags.AA or r.rcode() != 0:
                return None
            return {b"".join(record.strings).decode("ascii") for rr in r.answer
                    if rr.rdtype == dns.rdatatype.TXT for record in rr} or {""}
        except (OSError, dns.exception.DNSException):
            return None

    with ThreadPoolExecutor(max_workers=10) as pool:
        answers = [a for a in pool.map(ask, servers) if a is not None]
    if len(answers) < max(3, len(servers)//2 + 1):
        raise CheckFailed("Insufficient authoritative DNS responses. No further changes.")
    return set.union(*answers)


def run(action):
    host, label, value = settings()
    records = authoritative(host)
    # DuckDNS shares one TXT slot across ALL descendants of this label.
    # There is no conditional update API. Check again before cleanup.
    if action == "cleanup":
        if records == {value}:
            update(label, value, clear=True)
        elif records != {""}:
            raise CheckFailed("Shared TXT slot changed. Leaving it untouched.")
        return
    if action != "auth":
        raise CheckFailed("Expected auth or cleanup.")
    if records == {""}:
        update(label, value)
    elif records != {value}:
        raise CheckFailed("Shared TXT slot is occupied. Leaving it untouched.")
    start = time.monotonic()
    while time.monotonic() - start < 180:
        time.sleep(5)
        records = authoritative(host)
        if records - {"", value}:
            raise CheckFailed("A concurrent DNS update was detected. Stopping.")
        if records == {value}:
            # DuckDNS serves a 60 second TTL, including for an empty TXT slot.
            time.sleep(65)
            if authoritative(host) == {value}:
                return
            raise CheckFailed("The shared TXT slot changed during validation.")
    raise CheckFailed("Timed out waiting for TXT propagation.")


if __name__ == "__main__":
    try:
        run(sys.argv[1])
    except CheckFailed as error:
        sys.exit(str(error))
    except Exception as error:
        # Network exceptions can include the URL with its account credential.
        sys.exit("DNS hook failed (" + type(error).__name__ + ").")
