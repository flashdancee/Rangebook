"""Serve the private Docker app on loopback so the simulator browser can use a camera."""
import argparse
import asyncio
import http.client
import ipaddress
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import threading
import webbrowser


class Window(ThreadingHTTPServer):
    request_queue_size = 64


class LocalView(BaseHTTPRequestHandler):
    def log_request(self, *args):
        pass

    def forward(self):
        host = f"127.0.0.1:{self.server.server_port}"
        if (self.headers.get("Host") != host or not self.path.startswith("/")
                or self.path.startswith("//") or self.headers.get("Transfer-Encoding")
                or self.headers.get("Origin") not in (None, "http://" + host)
                or self.headers.get("Sec-Fetch-Site") in ("cross-site", "same-site")
                or (self.command == "POST" and self.headers.get("X-Rangebook") != "local")):
            self.send_error(403)
            return
        try:
            length = int(self.headers.get("Content-Length", 0))
            if not 0 <= length <= 256 * 1024 * 1024:
                raise ValueError
        except ValueError:
            self.send_error(400)
            return
        upstream = http.client.HTTPConnection(self.server.target, 8787, timeout=60)
        sent = False
        try:
            self.connection.settimeout(60)
            upstream.putrequest(self.command, self.path)
            for key in ("X-Rangebook", "X-Recording", "Range", "Content-Type"):
                if key in self.headers:
                    upstream.putheader(key, self.headers[key])
            upstream.putheader("Content-Length", str(length))
            upstream.endheaders()
            while length:
                buf = self.rfile.read(min(length, 131072))
                if not buf:
                    return
                upstream.send(buf)
                length -= len(buf)
            response = upstream.getresponse()
            self.send_response(response.status)
            for key, value in response.getheaders():
                if key.lower() not in ("server", "date", "connection", "transfer-encoding"):
                    self.send_header(key, value)
            self.end_headers()
            sent = True
            while block := response.read1(131072):
                self.wfile.write(block)
        except (http.client.HTTPException, OSError):
            if not sent:
                self.send_error(502, "Cannot reach Rangebook on the home LAN")
        finally:
            upstream.close()

    do_POST = do_GET = forward


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--server", help="Private IPv4 address of the Docker guest")
    parser.add_argument("--port", type=int, default=8787)
    parser.add_argument("--gspro-port", type=int, default=921)
    parser.add_argument("--address", default="")
    parser.add_argument("--no-browser", action="store_true")
    parser.add_argument("--camera-only", action="store_true")
    args = parser.parse_args()
    target = ipaddress.IPv4Address(args.server or Path(__file__).with_name("server.txt").read_text().strip())
    if not any(target in ipaddress.ip_network(n) for n in ("192.168.0.0/16","10.0.0.0/8","172.16.0.0/12")):
        parser.error("Use the private IPv4 address of the Rangebook guest.")
    with Window(("127.0.0.1", args.port), LocalView) as httpd:
        httpd.target = str(target)
        args.port = httpd.server_port
        url = f"http://127.0.0.1:{args.port}/"
        print(f"Rangebook at {url} via {target}. Leave this window open. Ctrl+C to stop.", flush=True)
        threading.Thread(target=httpd.serve_forever, daemon=True).start()
        try:
            if not args.no_browser:
                webbrowser.open(url)
            if args.camera_only:
                threading.Event().wait()
            else:
                import bleak
                import rangebook_connector
                asyncio.run(rangebook_connector.run(args))
        except KeyboardInterrupt:
            pass
        finally:
            httpd.shutdown()


if __name__ == "__main__":
    main()
