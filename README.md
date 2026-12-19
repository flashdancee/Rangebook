# Rangebook

A local golf practice app for webcam replay, swing comparison, personal baselines and launch monitor data. It runs without an account or cloud API. The optional analysis worker processes saved videos on your machine. The default app also works on its own without downloading a model.

## Open the app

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

## Review a swing with local analysis

1. Select **Swings → Add swings** or save a live recording. Use a fixed camera, one visible golfer and one swing per clip. Include a quiet address and the complete follow-through. Choose face-on or down-the-line and keep the framing consistent across sessions.
2. New saved clips enter the queue automatically. For an older clip, choose **Analyze swing**. The worker accepts up to 20 seconds and samples up to 30 frames per second at a maximum long edge of 768 pixels. Longer recordings are still available for manual review. The interactive sample session and portable HTML use temporary clips and skip the worker.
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
3. Fit your head, feet, ball and club in view. Keep the camera steady. The grid is visible only during setup and capture. Wait for at least seven seconds of buffer before your first swing.
4. Swing and press **Space** or **Save last swing** promptly after the finish. The app retains roughly 7–14 seconds in overlapping recordings once warmed up. Immediately after a save or startup there may be less available. Check the on-screen buffered time.
5. Repeat without stopping the camera. Select **Stop & review latest swing** or close the dialog and open **Swings**. Closing the dialog, hiding the tab or stopping the camera discards unsaved footage. Keep the tab foregrounded while recording.

For hands-free webcam capture, enable **Include microphone audio → Save after a sharp sound** before starting. This experimental trigger arms after five seconds, waits 1.7 seconds for the follow-through and pauses for six seconds after saving. It can miss soft impacts or save unrelated sounds. It saves audio with the video and resets when you close Live. Use Space as a backup. Network video has no audio trigger.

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

Repeat your chosen startup command after editing the file and refresh the page. Select **Live → Network camera → Start camera**. To disable, remove the setting and run the same command. No camera is contacted on app startup.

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
python3 -m unittest discover -s tests
docker compose config -q
docker compose -f compose.yaml -f compose.ai.yaml config -q
node report.js /path/to/PlayerShots.csv
```

The report command writes to `private/` and replaces the previous report for that basename. The personal folder and .env file are outside the Docker build context. Browser checks used Chromium, a GSPro PlayerShots file, synthetic practice data, a virtual webcam and microphone, an isolated HTTP MJPEG feed and the [GolfDB test clip](https://github.com/wmcnally/golfdb). No third-party videos or weights are bundled in Git. Real camera hardware, RTSP and Intel GPU performance still need testing.
