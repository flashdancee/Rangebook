# Rangebook

A local golf practice app for webcam replay, swing comparison and launch monitor data. No account, cloud AI or model download. The Docker app is the full version. The [portable sample](web/index.html) is useful for trying the interface without installing anything.

## Open the app

From this folder, start the app with `docker compose up -d --build --wait`. The first build downloads Python and FFmpeg. Open [Rangebook on localhost](http://127.0.0.1:8787/) in a current Chromium browser. Use `docker compose ps` to check its status and `docker compose down` to stop it without removing the data volume.

### Record a live swing

1. Select **Live** in the header. Choose laptop or USB camera. Leave audio unchecked for silent capture, or enable the microphone if you want sound search later.
2. Set the club and camera angle. Select **Start camera** and allow browser access. If only the default camera appears before permission, start and stop once, then choose the desired camera by name.
3. Fit your head, feet, ball and club in view. Keep the camera steady. The grid is visible only during setup and capture. Wait for at least seven seconds of buffer before your first swing.
4. Swing and press **Space** or **Save last swing** promptly after the finish. The app retains roughly 7–14 seconds in overlapping recordings once warmed up. Immediately after a save or startup there may be less available. Check the on-screen buffered time. No automatic impact trigger is enabled.
5. Repeat without stopping the camera. Select **Stop & review latest swing** or close the dialog and open **Swings**. Closing the dialog, hiding the tab or stopping the camera discards unsaved footage. Keep the tab foregrounded while recording.

Webcam capture requests up to a preferred 1280 × 720 at 60 fps. The actual resolution and frame rate depend on the camera and browser. Use high-frame-rate original footage for finer timing. The browser's [MediaRecorder](https://developer.mozilla.org/en-US/docs/Web/API/MediaRecorder) creates the clips. The server rewrites WebM container metadata for seeking without re-encoding the video.

### Use a laptop when Docker runs on another computer

The browser uses the camera connected to the device displaying the page. Docker needs no direct access to USB hardware. The service binds to loopback and expects one trusted user. If the laptop is separate and has SSH access to the Docker host, run the following on the laptop after replacing the login and host.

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

Run `docker compose up -d --wait` after editing the file and refresh the page. Select **Live → Network camera → Start camera**. To disable, remove the setting and run the same command. No camera is contacted on app startup.

The server uses [FFmpeg's RTSP-over-TCP or HTTP input](https://www.ffmpeg.org/ffmpeg-protocols.html) to create a local motion JPEG preview. HTTP input expects a multipart MJPEG feed. A normal web page or a video sharing link will not work. Preview and capture are video-only, capped at 20 fps and 1280 pixels wide. One network preview is allowed at a time. Check for camera lag and verify movement in the preview. Use a low-latency substream when available. A stalled network feed may appear as a still frame.

Keep camera credentials out of version control and avoid sharing Compose output or system process listings with a configured secret. The URL can be visible to administrators on the Docker host. This single-user app has no account system. Keep its loopback binding intact.

## Review, compare and pair

- **Swings → Add swings** takes up to ten individual clips per batch. Pick a club, date and camera angle. The Docker library accepts browser-playable WebM, MP4, QuickTime, Ogg and M4V video types up to 256 MB per clip. Codec support varies. Prefer MP4 with H.264 or WebM with VP8/VP9. Use one real-time swing per file.
- **Course review** lets you pick a point or row, then choose **View swing**. Attach a video file or use **Pair with this shot** to link a previously saved video session or live capture. The selected time for live clips is the local save time, not a measured impact time. Match carefully. The paired shot receives its own copy of the timing marks. The library keeps a single copy of the video while it has any links.
- **Swing review** can scan visual motion or find a sharp audio transient. Pause at takeaway, top and impact. Mark each time to calculate backswing duration divided by downswing duration. The 10 ms buttons seek by time and do not promise exact frames. The server saves confirmed marks automatically. Source footage that has already been slowed down will distort durations.
- **Compare two swings** accepts another clip from the library or a temporary file. Set impact separately on both, scrub the shared timeline, jump to impact or play at quarter speed. Mark adjustments in the comparison dialog last only for that comparison.
- Motion scanning compares brightness between up to 145 samples over 0.4–20 seconds. Lighting, camera shake and background motion affect the graph. Sound search uses the first decoded audio channel up to 64 MB and 60 seconds. A mat, net or neighboring bay can trigger it. Verify impact visually. Neither method infers body joints, clubface or mechanics.

## Import and practice

**Import CSV** accepts a yards-format GSPro PlayerShots file with the supplied column names. It handles quoted timestamps and left/right suffixes. Subsequent files add shots by unique shot key. Filter by course session or club. The symbols show launch direction and the strip shows an adjustable lateral window. The axes have different scales. A point is an exported result, not a reconstructed trajectory. All-zero club fields are treated as unavailable. Confirm the club label and intent. The software cannot determine the fairway boundaries or whether the golfer meant to curve the ball.

Choose **Start a fairway test** to carry over your club and lateral window. **New test** also offers approach scoring. A fairway test counts absolute offline distance only. An approach test approximates distance from the pin using carry error and offline distance as perpendicular axes. Both include the boundary. Choose a single target. **A** is your usual swing and **B** is one change. Include ordinary mishits. Review accuracy and carry together.

Use **Add shot** to log shots manually, with left negative and right positive. Leave both distances blank for video-only shots. For bulk entry try [the synthetic range example](examples/range.csv) with an approach target of 150 yards and a 10-yard radius. This yields 4/10 stock hits and 8/10 with the change. For other exports, map carry, offline, optional club and optional A/B group. Explicit L/R suffixes take priority over the selected sign convention. Rows without a group column default to A and can be edited. Use UTF-8, one header, no thousands separators, at most 2 MB, 5,000 rows and 100 columns. Native Square Home range files need validation against an actual export. Live launch monitor readings are not connected.

**Journal** tracks notes, achievements and saved tests. Use **Repeat this setup** to rerun a test. Matching club, target, scoring width, cue and source produce comparable progress bars. A single result is descriptive, not proof of a causal swing fix.

## Data and maintenance

The container uses Python, FFmpeg and a local SQLite database in the Docker volume mounted at `/data`. Saved clips, imported course records and practice tests persist when the container is replaced. The synthetic interactive example stays temporary. Work in one editing tab. A stale tab will be asked to reload if another tab changed the library. The metadata limit is 16 MB, excluding videos. The storage model is intended for a personal library.

**Journal → Export JSON** exports practice records only. For a full backup, stop the app before copying the database. Keep this backup private as it includes the videos.

```sh
mkdir -p private
docker compose stop
docker compose cp rangebook:/data/rangebook.sqlite3 private/rangebook-backup.sqlite3
docker compose start
```

The portable HTML version keeps clips and marks in memory. Practice records use browser storage and can be lost if site data is cleared. A self-contained report embeds selected shot fields, omitting shot identifiers. It is separate from the live Docker library. Use Docker for persistent webcam clips and network feeds.

### Developer checks

```sh
node tests/lab.test.js
docker compose config -q
node report.js /path/to/PlayerShots.csv
```

The report command writes to `private/` and replaces the previous report for that basename. The personal folder and .env file are outside the Docker build context. Browser checks used Chromium, a GSPro PlayerShots file, synthetic practice data, a virtual webcam and an isolated HTTP MJPEG feed. Real cameras, physical swing footage and RTSP hardware still need testing.
