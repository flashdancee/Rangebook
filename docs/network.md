# Studio on a private network

[Rangebook](../README.md) · [All guides](README.md)

Start with [Studio on one computer](studio.md). These instructions are only for a shared library. The Android app can use its own camera and Bluetooth without any server or certificate.

## Allow a trusted network

Direct access on port 8787 uses plain HTTP. Prefer the internal HTTPS proxy for browser capture. All clients on the chosen subnet can read and edit all profiles. Use only a trusted private network. Do not publish this port to the internet.

To reproduce this deployment, set `RANGEBOOK_LAN_IP` to the guest's stable private IPv4 address and `RANGEBOOK_SUBNET` to the trusted IPv4 CIDR in the untracked `.env` file. Configure the guest firewall to admit TCP 8787 only from that subnet before Docker port translation. This setup was tested with Compose 2.26.1 and its [port override](https://docs.docker.com/reference/compose-file/merge/) support.

```sh
docker compose -f compose.yaml -f compose.ai.yaml -f compose.lan.yaml up -d --build --wait
```

The LAN Compose override enables the Windows download at image build time. The [builder](../connector/build_windows.py) verifies the [pinned downloads](../connector/windows.lock) before combining the [embedded interpreter](https://docs.python.org/3.14/using/windows.html#the-embeddable-package) with Windows x64 wheels. The web service adds the configured LAN address and Rangebook scripts to the ZIP. Local-only builds skip these downloads.

Reserve the address in DHCP for reliable restarts. If the guest changes address, update `.env`, recreate the web service and download the new launcher or update the extracted `server.txt`. When moving an existing installation, use SQLite backup and verify it before starting the new stack. The source and destination volumes remain independent.

## Direct webcam and Square capture over HTTPS

On a Windows PC with Bluetooth, open the trusted HTTPS site in desktop Chrome. Choose **Live → Square · Browser Bluetooth**, confirm your golfer, hand and club, and select a camera or **Shot data only**. Turn on the Square Home Edition and close other software connected to it. Click **Connect Square**, pick the monitor in Chrome and grant camera access if prompted. Wait for **Ready** and seven seconds of video buffer before swinging. Keep the tab visible. If the connection drops, click **Connect Square** again. **Camera only** also works without a monitor.

The PC talks directly to Square. The browser transfers readings to the golfer's server inbox, then saves the journal and attaches the recorded swing. No Windows package or GSPro session is required. The [Bluetooth device picker](https://developer.chrome.com/docs/capabilities/bluetooth) needs a user action. The service ID follows the [allsquare protocol](https://docs.rs/crate/allsquare/0.6.0), with wire fields matched to the existing Windows connector. Physical firmware and Bluetooth support can vary. If direct mode is unavailable, use the Windows connector below. The GSPro companion still uses the connector.

## Internal HTTPS proxy with Let's Encrypt

Use a dedicated internal Caddy host. Permit incoming TCP 443 only from the client LAN. For a name like `rangebook.example.duckdns.org` configure local DNS so internal clients receive only the proxy's private address. The public certificate name will appear in [certificate transparency logs](https://letsencrypt.org/docs/ct-logs/). [DNS-01](https://letsencrypt.org/docs/challenge-types/#dns-01-challenge) verifies a public TXT record and needs no incoming WAN port or public reverse proxy route.

Add `compose.https.yaml` after `compose.lan.yaml`. Set `RANGEBOOK_PROXY_IP` to the proxy's private IPv4 address and `RANGEBOOK_HTTPS_HOST` to the exact hostname in the backend's private environment file. Permit the proxy IP on the backend's TCP 8787 ingress filter. The backend checks source address, forwarded client subnet, scheme, host and origin. The proxy-to-application hop uses HTTP within the lab. The direct LAN port remains available for the Windows fallback.

The files under `deploy/` run on the internal Caddy host. For the Debian setup, install Caddy, Certbot, python3-dnspython and OpenSSL. Use root-only mode 0700 for `/etc/letsencrypt/rangebook`. Install the two deploy scripts there with root ownership and mode 0700. Put the exact hostname in `hostname` and the DuckDNS account token in a root-owned `token` file with mode 0400 in the same directory. Keep these files and the DNS token out of Git. The Caddy service only needs to read its own TLS key and certificate.

The [DuckDNS TXT API](https://www.duckdns.org/spec.jsp) shares a TXT slot across a domain's subdomains. The hook checks the authoritative servers, declines to overwrite occupied records and clears only a matching validation record. There is no atomic lock across external DNS clients. Avoid concurrent challenges under the same DuckDNS label. If a renewal fails, check for a competing challenge before retrying.

After reviewing the Let's Encrypt subscriber agreement, run Certbot as root. Use the real name in the hostname file. Certbot will prompt for first-time account settings if needed.

```sh
cd /etc/letsencrypt/rangebook
host=$(cat hostname)
certbot certonly --manual --preferred-challenges dns-01 \
  --manual-auth-hook '/etc/letsencrypt/rangebook/duckdns_hook.py auth' \
  --manual-cleanup-hook '/etc/letsencrypt/rangebook/duckdns_hook.py cleanup' \
  --deploy-hook /etc/letsencrypt/rangebook/caddy_renew.sh \
  --key-type ecdsa --cert-name "$host" -d "$host"
systemctl enable --now certbot.timer
```

Configure Caddy with the resulting files. Replace the sample name, subnet and backend address throughout. This example assumes Caddy directly receives the client connection. Certbot handles certificate renewal. The Caddy systemd unit must reload certificates even when its config text is unchanged (`caddy reload --force`).

```caddyfile
{
    auto_https off
    skip_install_trust
    servers {
        protocols h1 h2
        strict_sni_host on
    }
}

https://rangebook.example.duckdns.org {
    bind 0.0.0.0
    tls /etc/caddy/rangebook-tls/fullchain.pem /etc/caddy/rangebook-tls/privkey.pem
    @home remote_ip 192.168.50.0/24
    handle @home {
        reverse_proxy 10.1.2.3:8787 {
            header_up X-Forwarded-For {remote_host}
            header_up Host rangebook.example.duckdns.org
        }
    }
    respond 403
}
```

Validate the config, reload Caddy, check `/health` with default browser trust and verify `certbot renew --dry-run --cert-name "$host"`. No root certificate installation is needed on the simulator PC. The separate `compose.private-ca.yaml` override is only for older private-CA installations that explicitly choose to serve a public root certificate.

## Use a laptop when Docker runs on another computer

The browser uses the camera connected to the device displaying the page. Docker needs no direct access to USB hardware. The service binds to loopback for a trusted household. If the laptop is separate and has SSH access to the Docker host, run the following on the laptop after replacing the login and host.

```sh
ssh -N -L 127.0.0.1:8787:127.0.0.1:8787 user@docker-host
```

Leave that terminal open. Open [Rangebook on the laptop](http://127.0.0.1:8787/). The browser sees a local page and saved clips travel to the Docker host. See [OpenSSH local forwarding](https://man.openbsd.org/ssh.1#L) and [browser camera permissions](https://developer.mozilla.org/en-US/docs/Web/API/MediaDevices/getUserMedia). No SSH setup or network exposure is configured by this project.

For a Windows PC without a trusted HTTPS URL, see [the Windows connector](square.md).
