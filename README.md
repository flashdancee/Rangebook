# Rangebook

Practice with a Square launch monitor, replay high-speed swing video and track your progress. Rangebook runs on Android without a server, account or subscription. The optional self-hosted Studio adds a web dashboard, shared storage and webcam capture.

## Start on Android

**[Download Rangebook.apk](https://github.com/flashdancee/Rangebook/releases/latest/download/Rangebook.apk)** · [Release notes](https://github.com/flashdancee/Rangebook/releases/latest) · [Android guide](android/README.md)

Install the signed APK on Android 12 or newer and choose **Get started on this phone**. Local profiles, Square Bluetooth, recording, replay, training and statistical coaching run offline. The optional ChatGPT connection runs directly from the phone after sign-in. A rolling video limit defaults to 100 per phone. Export a backup before uninstalling. Choose Studio only if you want to use an existing server library.

For updates, go to **Settings → App updates → Check GitHub for updates**. Optional daily checks show an **Update** button when a newer release is available. Downloads and installs require your approval.

## Open the web app

Open [Rangebook on localhost](http://127.0.0.1:8787/) in a current Chromium browser after starting one of these configurations from the project folder.

**With local swing analysis**

```sh
docker compose -f compose.yaml -f compose.ai.yaml up -d --build --wait
```

**Without the worker**

```sh
docker compose up -d --build --wait
```

The first build downloads the container layers and dependencies. The analysis image also downloads the checksum-pinned [MediaPipe Pose Landmarker Lite](https://developers.google.com/edge/mediapipe/solutions/vision/pose_landmarker) model. After the build, the worker has no network access. It shares only the local data volume with the web app. No AI agent or language model is required. Use one worker per library.

Use the same set of `-f` flags for subsequent Compose commands. To change configurations, run `down` with the old configuration first, then start the new one from the same folder. Keep the same Compose project name to retain the volume. Avoid `down -v` on your real library.

## Golfer profiles and dashboard

Use the golfer name in the header to open the profile list. **Edit current golfer** lets you rename the initial **Golfer 1** and set handedness. **New golfer** creates an empty journal with independent course history, clips, references and launch readings. The first profile retains the pre-upgrade library. Choose the golfer before starting a session. Stop Live before switching. In a multiplayer GSPro round, GSPro's handedness and club messages do not identify players. Change Rangebook profiles manually between golfers.

Profiles are for trusted users of the same installation. Anyone with access can switch profiles. They share the Docker volume and analysis hardware. There are no passwords, access roles or cloud identities. Use one editing tab per golfer and one active monitor session for the household. The portable report remains separate and single-user.

The dashboard combines the paper and forest palette of [Links Almanac](concepts/links-almanac.png) with the replay layout of [Night Range](concepts/night-range.png). Choose a shot at the top. For a recording, select one of six frames to seek, or **Review** to correct marker timing. For a shot without video, **Review** opens the shot so you can attach a clip. The line on the illustrated course is a visual cue using launch and direction, with lateral distance when available. It is not a measured flight or a ballistics calculation.

## Training

Select a golfer and open **Training** on a laptop or **Train** on Android. Set your weekly goal, start a drill, play one of seven games or establish a baseline with the 30-shot Rangebook Combine. In Studio mode, the server keeps the active session synchronized. Phone sessions stay on the device. Connect Square on one device. For phone capture with laptop playback, open the laptop’s **Replay station** under the same golfer.

Use the virtual bag and wedge matrix to calibrate distances. Monitor-based landing positions are estimates. Android compares shot groups using launch data. On the web, choose three comparable reference swings for video consistency scoring with the analysis worker. See the [training guide and API](docs/training-api.md) for scoring, shared sessions, replay and coaching privacy.

## Android camera

The optional [native Android app](android/README.md) uses Camera2, a rolling video buffer and direct Square Home Bluetooth. Choose a golfer and a lens, then check the measured frame rate on the viewfinder. It offers 120 or 240 fps when the selected camera reports compatible high-speed modes. Use **Live → Android camera** in the HTTPS web app to install a published APK or see a framing preview. In the Android app, Square saves three seconds before and after the trigger, plus reporting delay and keyframe allowance. **Settings → Long Square clips** restores the longer window. Camera-only manual or volume-button saves still use ten seconds each side.

Keep the app open to maintain live capture while using **Last shot**, **Swings** or **Coach**. Use **Expand** for a larger replay with speed controls, frame steps and impact marking. On the web, choose **Expand** in Dashboard or Swing review to keep the overlay with your video. Choose two saved swings to compare them.

Use **Swings → •••** for one clip or **Select** for several. **Remove video only** keeps shot readings and scores. **Delete swing** removes a practice shot from the log and statistics. Course shots are protected. In Studio mode, the last link removes the studio video, local tracking and associated coaching including comparisons. Check the golfer and shot details before confirming. Files outside the studio are unaffected. If another device updates the library, refresh and select again.

## Direct webcam and Square capture over HTTPS

On a Windows PC with Bluetooth, open the trusted HTTPS site in desktop Chrome. Choose **Live → Square · Browser Bluetooth**, confirm your golfer, hand and club, and select a camera or **Shot data only**. Turn on the Square Home Edition and close other software connected to it. Click **Connect Square**, pick the monitor in Chrome and grant camera access if prompted. Wait for **Ready** and seven seconds of video buffer before swinging. Keep the tab visible. If the connection drops, click **Connect Square** again. **Camera only** also works without a monitor.

The PC talks directly to Square. The browser transfers readings to the golfer's server inbox, then saves the journal and attaches the recorded swing. No Windows package or GSPro session is required. The [Bluetooth device picker](https://developer.chrome.com/docs/capabilities/bluetooth) needs a user action. The service ID follows the [allsquare protocol](https://docs.rs/crate/allsquare/0.6.0), with wire fields matched to the existing Windows connector. Physical firmware and Bluetooth support can vary. If direct mode is unavailable, use the Windows connector below. The GSPro companion still uses the connector.

### Internal HTTPS proxy with Let's Encrypt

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


## Windows simulator on a trusted LAN

Open the server address on port 8787 directly for profiles, uploaded videos, analysis, the journal and replay. The server can also capture a configured network camera. The browser on a plain HTTP LAN address cannot directly use the PC's webcam. The Windows package connects that computer's Bluetooth radio to Square and opens the app on [localhost](http://127.0.0.1:8787/), which meets [browser camera requirements](https://developer.mozilla.org/en-US/docs/Web/API/MediaDevices/getUserMedia).

### Standalone practice

1. On the Windows x64 simulator PC, select **Download for Windows x64** from the dashboard. Choose **Extract All** once. The ZIP includes the Python runtime, Bleak and its Windows dependencies. The simulator PC needs no separate Python installation, package downloads, SSH or GSPro.
2. Enable Bluetooth, turn on Square and close any other Square clients. Open **Start Rangebook.cmd** in the extracted folder. Minimize the connector window and leave it running. You can bookmark the local address while it's running. Opening the same script a second time reopens the dashboard.
3. Confirm your golfer and choose **Live**. The Windows connection defaults to **Square · Connector**. Pick the club, hand and camera, or select **Shot data only**. Press **Start session** and wait for **Ready**. When using a camera, allow seven seconds for the buffer. Keep the tab visible.
4. Hit one shot. Confirm the readings and, with a camera, check the replay. Stop the session before closing the windows. The server stores the shots and videos. There is no simulator socket in Square practice.

**Optional GSPro mode** — Start GSPro with **Open API** selected, leave SQG GSPro Connect closed and select **Live → GSPro Companion**. This mode also forwards shots to the game.

### Storage and deployment

The dashboard separates space available to the app, filesystem reserves, recorded video across all profiles and other used storage. The video percentage uses occupied bytes only. Other storage includes Docker layers, OS files, SQLite overhead and analysis data. Live shows free space on the same disk. They refresh every minute while visible and after a live save. An alert appears at 10% free or 3 GiB remaining, whichever comes first. Check the Proxmox thin pool separately. The indicator never purges clips.

Direct access on port 8787 uses plain HTTP. Prefer the internal HTTPS proxy for browser capture. All clients on the chosen subnet can read and edit all profiles. Use only a trusted private network. Do not publish this port to the internet.

To reproduce this deployment, set `RANGEBOOK_LAN_IP` to the guest's stable private IPv4 address and `RANGEBOOK_SUBNET` to the trusted IPv4 CIDR in the untracked `.env` file. Configure the guest firewall to admit TCP 8787 only from that subnet before Docker port translation. This setup was tested with Compose 2.26.1 and its [port override](https://docs.docker.com/reference/compose-file/merge/) support.

```sh
docker compose -f compose.yaml -f compose.ai.yaml -f compose.lan.yaml up -d --build --wait
```

The LAN Compose override enables the Windows download at image build time. The [builder](connector/build_windows.py) verifies the [pinned downloads](connector/windows.lock) before combining the [embedded interpreter](https://docs.python.org/3.14/using/windows.html#the-embeddable-package) with Windows x64 wheels. The web service adds the configured LAN address and Rangebook scripts to the ZIP. Local-only builds skip these downloads.

The Intel device override below is optional. Reserve the address in DHCP for reliable restarts. If the guest changes address, update `.env`, recreate the web service and download the new launcher or update the extracted `server.txt`. When moving an existing installation, use SQLite backup and verify it before starting the new stack. The source and destination volumes remain independent.

## Square Home Edition and GSPro Companion

The [standalone connector](connector/rangebook_connector.py) runs on the Bluetooth-equipped PC by the hitting area. Only that PC needs Bluetooth. Rangebook and its CPU worker can run on a separate Docker host. The Windows LAN launcher above already runs this connector. If using the default loopback deployment remotely, first open the SSH tunnel described below on the simulator PC. Both the browser and the connector use the forwarded loopback address.

| Choose under Live | Connections |
| --- | --- |
| Camera only | Manual save or optional sound trigger, no Bluetooth |
| Square · Browser Bluetooth | Direct Square HE connection in a supported secure browser |
| Square · Connector | Square HE via the Windows package or standalone Python connector |
| GSPro Companion | One Square BLE connection, local journal and GSPro Open Connect v1 over TCP |

### Manual connector setup for other installations

Skip this section when using the Windows package.

1. Power up Square. Close Square Golf, SQG GSPro Connect, the previous simulator bridge and any other app controlling the device. Companion acts as the Open Connect client itself. You still need a working GSPro installation and entitlement to play. For Companion, start GSPro, sign in and select **Open API**. See [Square's vendor workflow](https://squaregolf.com/pages/software-3ps-gspro) for the standard alternative with SQG.
2. Select **Live → Square · Connector** or **GSPro Companion → Set up connector**. Download the Python file from Rangebook or use the copy in this repository. With Python 3.11+ installed, run these commands in its folder. On Windows, `py` can replace `python`. On Linux, use a virtual environment.

```sh
python -m pip install bleak==2.0.0
python rangebook_connector.py
```

3. Keep the connector terminal open. It waits for Rangebook to start a session before scanning. The defaults are Rangebook on 127.0.0.1 port 8787 and GSPro on 127.0.0.1 port 921. Optional flags are `--address` for a specific Square Bluetooth device, `--port` for the Rangebook end of the tunnel and `--gspro-port` for a different local GSPro endpoint.
4. Check the golfer, club, handedness and camera view. Choose the webcam, network camera or **Shot data only**. Press **Start session**. Let the buffer fill for seven seconds. Check Square shows **Ready** and, in Companion, wait for GSPro to respond. Recognized GSPro club and handedness messages update the device. Check the selection before hitting, especially after changing clubs or switching players. Supported clubs are driver, 3/5/7 wood, 4–9 iron, pitching/sand/lob wedge and putter. For unsupported selections, set a supported club manually.
5. Hit one shot and wait for Ready again. With a camera, the shot triggers a recording after the follow-through. The microphone trigger is disabled in monitor mode. Practice shows the latest swing and plays a muted half-speed replay. The setup button reopens the camera preview without interrupting capture. The launch values also appear in the journal. Without video you can still log shots and attach footage later.
6. Keep Rangebook visible. If playing GSPro, a second display works well. Hiding its tab stops capture and ends the control session. Select **Stop session** on the session bar to release the monitor. If browser polling stops, the server expires the session after 12 seconds. Stop the connector with Ctrl+C when finished.

### Data and validation

The adapter decodes Square HE ball speed in metres per second, vertical and horizontal launch, spin, spin axis, backspin and sidespin from Bluetooth notifications. The dashboard converts speed to mph. Square putts keep missing spin in the journal. The [GSPro Open Connect v1](https://gsprogolf.com/GSProConnectV1.html) message carries numeric zeros for missing putt spin. The connection does not return actual carry or offline results. Practice displays an estimate of airborne distance only. Reviewed live shots use ball speed and launch angle in correlations, grouped by source, club, handedness and camera view.

**Sent to GSPro** means written to the socket. It does not confirm the game accepted a stroke. Connectivity and errors appear separately. If GSPro is offline, the connector keeps logging for Rangebook and retries the connection. It never resends a previously hit ball to the simulator. During a short web outage the connector holds unsaved shots in memory. Keep the terminal running until it reconnects. The server holds received shots in SQLite until the corresponding journal save succeeds. Use **Recover unsaved shots** in Live to pick up interrupted saves. Older readings skip automatic camera matching.

The connector was tested using simulated Square notifications, a virtual camera, and a local mock GSPro server. Verify ball speed, spin signs, putts, club switching and one-stroke delivery in a GSPro practice session with the actual device. This is an independent integration. No Square hardware, GSPro instance or Proxmox host is configured by installing the Docker app.


## Review a swing with local analysis

1. Select **Swings → Add swings** or save a live recording. Use a fixed camera, one visible golfer and one swing per clip. Include a quiet address and the complete follow-through. Choose face-on or down-the-line and keep the framing consistent across sessions.
2. New saved clips enter the queue automatically. For an older clip, choose **Analyze swing**. The worker accepts up to 24 seconds and samples up to 30 frames per second at a maximum long edge of 768 pixels. Longer recordings are still available for manual review. The interactive sample session and portable HTML use temporary clips and skip the worker.
3. Play or scrub the clip. The lime skeleton and blue nose path can be toggled independently. Angle readouts include torso lean from vertical, shoulder and hip line tilt from horizontal, and elbow and knee angles. All are projected onto the video plane. Occlusion and foreshortening can change the readings. The view cannot measure true 3D rotation, club path or clubface orientation.
4. Tap **Takeaway**, **Top**, **Impact** and **Finish** in the estimate panel. These events come from a low-high-low-high hand movement relative to the torso. Impact is a low-point estimate. Verify it on video or with sound. Choose **Use estimated timing** to copy the first three events into the editable markers. Adjust them by pausing and pressing the relevant manual marker. Tempo is backswing time divided by downswing time.
5. In **Personal baseline**, verify the camera view. Select **Use as a reference** for solid strikes and press **Save review**. A timing edit clears the review for that pairing. Re-save it after checking the new timing.

### How to interpret the results

The worker requires eight consecutive frames with a visible shoulder, hip and wrist. Individual coordinates below 0.5 visibility or presence, or outside the frame, are omitted from measurements. No reliable phase sequence means manual timing remains available. Head travel is maximum nose displacement from takeaway through impact divided by image height. It requires a visible start and at least 70% of samples. Head rotation and camera motion can also move the nose.

The baseline uses the median of at least three **other** reviewed reference clips per metric, with the same club and camera view. The similarity score needs two or more available metrics. Each absolute difference is divided by a scale (0.8 for tempo ratio, 8 percentage points for head travel, 20° for torso lean), then capped at 1. The score is 100 times one minus the mean of those values, rounded. These scales are product heuristics. A high score means similarity to your references and makes no judgment about swing quality. The practice cue uses the largest scaled deviation.

To see **Launch monitor links**, select a practice or course shot, pair a swing, then check its review. A paired copy can keep independent timing. Each clip ID counts at most once. Clips linked to multiple measured shots are omitted from correlations. Keep distinct swings in separate files and avoid re-uploading the same swing. Pearson correlations require at least eight usable pairs and variation in both measures. The app groups by club, view, source and target, keeping course shots separate. It compares tempo and head travel with carry and absolute offline distance. A small sample, changing targets or a different camera can distort associations. Treat them as ideas for the next practice test.

### Measure your own Docker host

Open **Swings → Local analysis**. The dashboard shows worker status, processor, worker process memory and core use, job counts and the last clip's end-to-end processing rate. CPU and memory readings exclude the separate FFmpeg process. The default worker is limited to four CPUs and 4 GiB in Compose.

**Run benchmark** exercises the landmark network from the same model bundle through [OpenVINO](https://docs.openvino.ai/2026/openvino-workflow/model-preparation/convert-model-tensorflow-lite.html) on each detected CPU and GPU. It uses a synthetic input, three warm-up runs and 20 measured runs per device, then reports median and p95 latency. It excludes detection, decoding, pose tracking and rendering. Normal analysis continues to use MediaPipe on CPU. The benchmark does not switch the processing backend.

For a Proxmox guest, start with the CPU configuration. If the Intel render device is already available **inside the Linux Docker host**, check its group and start with the optional override.

```sh
ls -l /dev/dri/renderD128
export RANGEBOOK_RENDER_GID="$(stat -c '%g' /dev/dri/renderD128)"
docker compose -f compose.yaml -f compose.ai.yaml -f compose.intel.yaml up -d --build --wait
```

The override maps only that render device. It does not change Proxmox configuration. If the render node is absent, the device is inaccessible or the driver does not expose a GPU, use CPU mode. Benchmark a representative clip on the target machine before deciding whether GPU work is worthwhile.

### Record a live swing

1. Select **Live** in the header. Choose laptop or USB camera. Leave audio unchecked for silent capture, or enable the microphone if you want sound search later.
2. Set the club and camera angle. Select **Start camera** and allow browser access. If only the default camera appears before permission, start and stop once, then choose the desired camera by name.
3. Practice opens when connected. Use **Setup** to check your camera grid. Fit your head, feet, ball and club in view. Keep the camera steady. Close setup to continue recording. Wait for at least seven seconds of buffer before your first swing.
4. Swing and press **Space** or **Save last swing** promptly after the finish. The app retains roughly 7–14 seconds in overlapping recordings once warmed up. Immediately after a save or startup there may be less available. Check the on-screen buffered time.
5. Check the latest clip in **Swing review** and select earlier shots in the newest-first swing log. Keep the tab visible. **Stop session** or hiding the tab ends capture and discards the unsaved buffer. Complete pending saves before closing the browser.

For hands-free webcam capture, enable **Include microphone audio → Save after a sharp sound** before starting. This experimental trigger arms after five seconds, waits 1.7 seconds for the follow-through and pauses for six seconds after saving. It can miss soft impacts or save unrelated sounds. It saves audio with the video and resets when you end the session. Use Space as a backup. Network video has no audio trigger.

Webcam capture requests up to a preferred 1280 × 720 at 60 fps. The actual resolution and frame rate depend on the camera and browser. Use high-frame-rate original footage for finer timing. The browser's [MediaRecorder](https://developer.mozilla.org/en-US/docs/Web/API/MediaRecorder) creates the clips. The server rewrites WebM container metadata for seeking without re-encoding the video.

### Use a laptop when Docker runs on another computer

The browser uses the camera connected to the device displaying the page. Docker needs no direct access to USB hardware. The service binds to loopback for a trusted household. If the laptop is separate and has SSH access to the Docker host, run the following on the laptop after replacing the login and host.

```sh
ssh -N -L 127.0.0.1:8787:127.0.0.1:8787 user@docker-host
```

Leave that terminal open. Open [Rangebook on the laptop](http://127.0.0.1:8787/). The browser sees a local page and saved clips travel to the Docker host. See [OpenSSH local forwarding](https://man.openbsd.org/ssh.1#L) and [browser camera permissions](https://developer.mozilla.org/en-US/docs/Web/API/MediaDevices/getUserMedia). No SSH setup or network exposure is configured by this project.

### Use a network camera

Use a camera feed you control that the Docker host can reach. Configure **one source** by creating a local `.env` file next to `compose.yaml`. Use one of these example formats with the camera's actual stream path.

```dotenv
RANGEBOOK_CAMERA_URL='rtsp://camera-host:554/stream'
```

```dotenv
RANGEBOOK_CAMERA_URL='http://camera-host:8080/video.mjpg'
```

Repeat your chosen startup command after editing the file and refresh the page. Select **Live → Network camera → Start camera**. To disable, remove the setting and run the same command. No camera is contacted on app startup.

The server uses [FFmpeg's RTSP-over-TCP or HTTP input](https://www.ffmpeg.org/ffmpeg-protocols.html) to create a local motion JPEG preview. HTTP input expects a multipart MJPEG feed. A normal web page or a video sharing link will not work. Preview and capture are video-only, capped at 20 fps and 1280 pixels wide. One network preview is allowed at a time. Check for camera lag and verify movement in the preview. Use a low-latency substream when available. A stalled network feed may appear as a still frame.

Keep camera credentials out of version control and avoid sharing Compose output or system process listings with a configured secret. The URL can be visible to administrators on the Docker host. Profiles are local and have no passwords. Keep its loopback binding intact.

## Review, compare and pair

- **Swings → Add swings** takes up to ten individual clips per batch. Pick a club, date and camera angle. The Docker library accepts browser-playable WebM, MP4, QuickTime, Ogg and M4V video types up to 256 MB per clip. Codec support varies. Prefer MP4 with H.264 or WebM with VP8/VP9. Use one real-time swing per file.
- **Course** lets you pick a point or row, then choose **View swing**. Attach a video file or use **Pair with this shot** to link a previously saved video session or live capture. The selected time for live clips is the local save time, not a measured impact time. Match carefully. The paired shot receives its own copy of the timing marks. The library keeps a single copy of the video while it has any links.
- **Swing review** can scan visual motion or find a sharp audio transient. Pause at takeaway, top and impact. Mark each time to calculate backswing duration divided by downswing duration. The 10 ms buttons seek by time and do not promise exact frames. The server saves confirmed marks automatically. Source footage that has already been slowed down will distort durations.
- **Compare two swings** accepts another clip from the library or a temporary file. The timeline uses impact as a common zero. A saved marker takes priority. Rangebook uses pose timing when available. Live clips also use the Square notification and an approximate reporting lag, looking near this cue for the hands dropping and rising. Older recordings saved immediately after a reading use a starting point 1.9 seconds before the end. These are estimates. Scrub to contact and mark either side to refine it. The two status labels show the source and timestamp. Both times enable quarter-speed synchronized playback. Adjustments in the comparison dialog last only for that comparison.
- Motion scanning compares brightness between up to 145 samples over 0.4–24 seconds. Lighting, camera shake and background motion affect the graph. Sound search uses the first decoded audio channel up to 64 MB and 60 seconds. A mat, net or neighboring bay can trigger it. Verify impact visually. Neither method infers body joints, clubface or mechanics.

## Optional AI swing review

The default configuration makes no external AI calls. Pick one override per installation. The [Compose settings example](.env.example) contains only configuration names and placeholders. Keep your own credentials outside the checkout. Anyone on your trusted network who can open Rangebook can select profiles and use the configured AI account. Keep the site private.

| Review account | Compose override | Setup |
| --- | --- | --- |
| Local analysis only | `compose.ai.yaml` | No external sign-in |
| Shared dashboard connection | `compose.coach.yaml` | Sign in with ChatGPT for Codex, or connect a Claude API key |
| Anthropic Claude API | `compose.api.yaml` | `RANGEBOOK_AI_PROVIDER=claude` and key file |
| OpenAI Responses API | `compose.api.yaml` | `RANGEBOOK_AI_PROVIDER=openai` and key file |

Both AI overrides work with or without `compose.ai.yaml`. Never combine the two AI account overrides. Only use your own provider account. Switching providers requires a new preview. To manage the whole deployment with `docker compose`, set `COMPOSE_FILE` in an ignored `.env` file. On Linux, append the desired override to your existing colon-separated list.

### Dashboard sign-in and owner pairing

With `compose.coach.yaml` enabled, **Dashboard → AI account** shows the connection status to everyone in the installation. The button shows the active provider once connected. One owner browser can manage the shared account. Switching golfer profiles does not change who owns that browser. Use trusted HTTPS for the dashboard, or localhost with the local-only configuration.

1. On the server, run `docker compose exec rangebook python owner.py` in the project directory. If you use explicit Compose overrides, include the same `-f` arguments you used to start Rangebook.
2. In a browser only you control, open the dashboard account panel and enter the one-time code. Never post it in chat or Git. The code expires after ten minutes. Pairing a different browser revokes the previous one. The secure HTTP-only owner cookie lasts 30 days. Rangebook stores only hashes of the pairing and owner tokens.
3. Choose **Sign in with ChatGPT**, then open the official OpenAI link and use the device code there. Leave the dialog open while completing login. Alternatively, **Connect Claude API** verifies a developer API key against the configured model. It uses [Anthropic API billing](https://platform.claude.com/docs/en/api/authentication). A Claude.ai subscription login does not supply API credentials for this integration. Dashboard credentials persist only in the private review account volume. The web server forwards submissions to the local service without storing the key in the golfer library.
4. To change the shared connection, select **Disconnect shared account** and confirm. This removes the stored login or dashboard key and invalidates pending review previews. To unpair your browser without disconnecting AI, use **Remove owner access from this browser**. Pair from the server again to recover owner access.

Anyone using the paired browser can administer the installation's AI connection. Never pair a shared simulator kiosk. Protect the Docker host, server terminal, private network between the proxy and app, and credential volume. The optional `compose.api.yaml` configuration uses a Docker-managed secret instead and disables dashboard account changes.

### Codex subscription from the terminal

The normal app, including comparison and the local worker, works without Codex. To enable on-demand review on Linux x86-64, append `compose.coach.yaml` to the active Compose file list. Keep all your other overrides. For a fresh local deployment run the following from the project directory.

```sh
docker compose -f compose.yaml -f compose.coach.yaml up -d --build --wait
docker compose -f compose.yaml -f compose.coach.yaml exec coach codex login --device-auth
```

Use [OpenAI device sign-in](https://developers.openai.com/codex/auth) on a private terminal. If the Compose file list is set in `.env`, omit the explicit `-f` flags. Disconnect an existing Claude account from the dashboard before signing in from a terminal. Check with `docker compose exec coach codex login status` or disconnect with `docker compose exec coach codex logout`. The isolated service keeps its own sign-in in the `codex-account` volume. A Claude key entered through the dashboard also uses this volume while connected. Keep it out of exports and source control. It has outbound connectivity, no published port and no library mount. The web server can reach only the review socket. When an HTTPS host is configured, the review endpoint requires the proxy.

### Claude or OpenAI API

Use a dedicated provider API key with your own billing and spend limits. The API container has no Codex binary, login volume or library mount. The Claude adapter uses the [Anthropic Messages API with image inputs](https://platform.claude.com/docs/en/build-with-claude/vision) and Claude Haiku 5.5. The OpenAI adapter uses [Responses](https://developers.openai.com/api/reference/resources/responses/methods/create) with GPT-6.2 Sol, low reasoning effort and `store=false`. Only the selected provider receives the confirmed request. There is no automatic fallback.

Save the key alone on one line in a private file outside the checkout. In rootful Linux Docker the review process runs as UID 10001. Grant that UID read access to this file only. The following Bash example uses a private parent directory and an interactive prompt that keeps the key out of command history. Use a new filename for each provider.

```bash
install -d -m 700 "$HOME/.config/rangebook"
keyfile="$HOME/.config/rangebook/claude_api_key"
read -rsp 'Provider API key ' key
printf '\n'
(umask 077 && set -o noclobber && printf '%s\n' "$key" > "$keyfile")
unset key
sudo chown 10001:10001 "$keyfile"
sudo chmod 400 "$keyfile"
export RANGEBOOK_AI_PROVIDER=claude
export RANGEBOOK_AI_KEY_FILE="$keyfile"
docker compose -f compose.yaml -f compose.api.yaml up -d --build --wait
```

For OpenAI use `openai` and a separate key file. You can put the provider name and absolute file path in `.env`. [Compose secrets](https://docs.docker.com/compose/how-tos/use-secrets/) expose the file at `/run/secrets/review_api_key` inside the review service. Never put the key value in the YAML, Git, build arguments or environment. The Claude and OpenAI API adapters limit responses to 750 and 1,200 tokens respectively. The API tests use mock responses.

### Review a swing

1. Open a saved swing in Practice and click **Analyse swing with AI**, or align two saved clips and click **Compare with AI**. Temporary reference files stay in the browser and cannot be sent. Use a clip between 0.65 and 120 seconds.
2. Select a focus and check the club, hand and camera angle. Optionally select a previous review or include the displayed training profile and recent results. Leave identifying details out of your training focus and swing cue. Review the six stills per swing, the listed readings and any included advice. Preview generation runs locally. Without an impact estimate it samples the whole clip. Check framing and get permission from everyone pictured. Close the preview to cancel. Previews expire after three minutes.
3. **Send to …** confirms one request to the displayed provider and model. It consumes subscription usage or incurs an API charge. The service sends the displayed contact sheets, readings, relative frame times, focus, explicitly selected previous feedback or training details and coaching instructions. The full clip, audio, golfer name fields, personal notes and library identifiers are excluded. Visible bystanders, signs and identifying details in the stills are visible to the model. The studio queues the confirmed request. Close the dialog or continue practice. Find the saved result under **Swings → Coaching history** on the web or **Coach** on Android. A server restart interrupts unfinished reviews. Check status before retrying.

The review asks for one visible observation, a drill for the next five shots and a check for the next few sessions. Compare a saved review with a newer matching swing when available. The practice snapshot uses local medians for ball speed and spin axis from the latest five and previous five readings with the same club and hand. The snapshot stays local.

In subscription mode the service uses an ephemeral [Codex CLI](https://developers.openai.com/codex/cli/reference) session with `gpt-6.2-sol` at low reasoning effort. All providers use one request at a time and default to 12 attempts per rolling hour across the household. Set `RANGEBOOK_AI_HOURLY_LIMIT` to an integer from 1 to 500 to adjust it. The counter resets on service restart. This is a request limit, not a token cap. Account limits and data settings apply. Closing an already submitted review does not restore usage.

## Practice and shot history

The app logs live readings and keeps existing Course records. Course appears only in profiles with course history. The separate portable report command below still accepts PlayerShots files.

Practice shows signed spin axis and estimated carry in yards for full readings with positive speed, launch and spin. Very low or downward launches, putts and incomplete readings may show a dash. The estimate integrates vertical motion and forward speed in still air on level ground. It uses a spin-dependent drag and lift approximation adapted from [golf ball trajectory equations 8–10](https://hkie.org.hk/hkietransactions/upload/2019-09-27/0040_final.pdf#page=3), with a bounded spin ratio, approximate spin decay and tilt-adjusted lift. Wind, altitude, lateral curve and roll are excluded. These estimates are for practice and never replace measured carry or affect scoring.

Choose **Start a fairway test** to carry over your club and lateral window. **New test** also offers approach scoring. A fairway test counts absolute offline distance only. An approach test approximates distance from the pin using carry error and offline distance as perpendicular axes. Both include the boundary. Choose a single target. **A** is your usual swing and **B** is one change. Include ordinary mishits. Review accuracy and carry together.

Use **Add shot** to log shots manually, with left negative and right positive. Leave both distances blank for video-only shots.

**Journal** tracks notes, achievements and saved tests. Use **Repeat this setup** to rerun a test. Matching club, target, scoring width, cue and source produce comparable progress bars. A single result is descriptive, not proof of a causal swing fix.

## Data and maintenance

The container uses Python, FFmpeg and a local SQLite database in the Docker volume mounted at `/data`. Saved clips, imported course records and practice tests persist when the container is replaced. The synthetic interactive example stays temporary. Work in one editing tab. A stale tab will be asked to reload if another tab changed the library. The metadata limit is 16 MB per profile, excluding videos. The storage model is intended for a personal library.

**Journal → Export JSON** exports practice records only. For a full backup, stop both services before copying the database. Keep this backup private as it includes videos and landmarks. The example is for the analysis configuration. For the basic app omit both `-f` flags.

```sh
mkdir -p private
docker compose -f compose.yaml -f compose.ai.yaml stop
docker compose -f compose.yaml -f compose.ai.yaml cp rangebook:/data/rangebook.sqlite3 private/rangebook-backup.sqlite3
docker compose -f compose.yaml -f compose.ai.yaml start
```

The portable HTML version keeps clips and marks in memory. Practice records use browser storage and can be lost if site data is cleared. A self-contained report embeds selected shot fields, omitting shot identifiers. It is separate from the live Docker library. Use Docker for persistent webcam clips and network feeds.

### Developer checks

```sh
node tests/lab.test.js
node tests/insights.test.js
node tests/square.test.js
python3 -m unittest discover -s tests
docker compose config -q
docker compose -f compose.yaml -f compose.ai.yaml config -q
node report.js /path/to/PlayerShots.csv
```

Run `node tests/browser-training.cjs` to exercise two-client training and automatic replay. Run `tests/android/run.sh` to check the Android training logic and capture timing. Run `node tests/browser-square.cjs` with Playwright, Chromium and FFmpeg installed for a separate integration test. It uses Chrome’s Bluetooth emulator, synthetic camera and notification data, a simulated GSPro connector, a mock Codex response and an isolated temporary database. Set `CHROMIUM` to override the browser executable path.

The report command writes to `private/` and replaces the previous report for that basename. The personal folder and .env file are outside the Docker build context. Browser checks used Chromium, a GSPro PlayerShots file, synthetic practice data, a virtual webcam and microphone, an isolated HTTP MJPEG feed and the [GolfDB test clip](https://github.com/wmcnally/golfdb). No third-party videos or weights are bundled in Git. Real camera hardware, RTSP and Intel GPU performance still need testing.
