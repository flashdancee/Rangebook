# Capture and review in Studio

[Rangebook](../README.md) · [All guides](README.md)

Open [Studio](studio.md) and select a golfer. The instructions here apply to the browser. See the [Android guide](../android/README.md) for practice on your phone.

## Record a live swing

1. Select **Live** in the header. Choose laptop or USB camera. Leave audio unchecked for silent capture, or enable the microphone if you want sound search later.
2. Set the club and camera angle. Select **Start camera** and allow browser access. If only the default camera appears before permission, start and stop once, then choose the desired camera by name.
3. Practice opens when connected. Use **Setup** to check your camera grid. Fit your head, feet, ball and club in view. Keep the camera steady. Close setup to continue recording. Wait for at least seven seconds of buffer before your first swing.
4. Swing and press **Space** or **Save last swing** promptly after the finish. The app retains roughly 7–14 seconds in overlapping recordings once warmed up. Immediately after a save or startup there may be less available. Check the on-screen buffered time.
5. Check the latest clip in **Swing review** and select earlier shots in the newest-first swing log. Keep the tab visible. **Stop session** or hiding the tab ends capture and discards the unsaved buffer. Complete pending saves before closing the browser.

For hands-free webcam capture, enable **Include microphone audio → Save after a sharp sound** before starting. This experimental trigger arms after five seconds, waits 1.7 seconds for the follow-through and pauses for six seconds after saving. It can miss soft impacts or save unrelated sounds. It saves audio with the video and resets when you end the session. Use Space as a backup. Network video has no audio trigger.

Webcam capture requests up to a preferred 1280 × 720 at 60 fps. The actual resolution and frame rate depend on the camera and browser. Use high-frame-rate original footage for finer timing. The browser's [MediaRecorder](https://developer.mozilla.org/en-US/docs/Web/API/MediaRecorder) creates the clips. The server rewrites WebM container metadata for seeking without re-encoding the video.

For a camera on a different computer, use [HTTPS or an SSH tunnel](network.md).

## Use a network camera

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

## Practice and shot history

The app logs live readings and keeps existing Course records. Course appears only in profiles with course history. The [portable report](development.md#portable-reports) still accepts PlayerShots files.

Practice shows signed spin axis and estimated carry in yards for full readings with positive speed, launch and spin. Very low or downward launches, putts and incomplete readings may show a dash. The estimate integrates vertical motion and forward speed in still air on level ground. It uses a spin-dependent drag and lift approximation adapted from [golf ball trajectory equations 8–10](https://hkie.org.hk/hkietransactions/upload/2019-09-27/0040_final.pdf#page=3), with a bounded spin ratio, approximate spin decay and tilt-adjusted lift. Wind, altitude, lateral curve and roll are excluded. Training can use these estimates for scoring. Compare like sources when tracking improvement.

Choose **Start a fairway test** to carry over your club and lateral window. **New test** also offers approach scoring. A fairway test counts absolute offline distance only. An approach test approximates distance from the pin using carry error and offline distance as perpendicular axes. Both include the boundary. Choose a single target. **A** is your usual swing and **B** is one change. Include ordinary mishits. Review accuracy and carry together.

Use **Add shot** to log shots manually, with left negative and right positive. Leave both distances blank for video-only shots.

**Journal** tracks notes, achievements and saved tests. Use **Repeat this setup** to rerun a test. Matching club, target, scoring width, cue and source produce comparable progress bars. A single result is descriptive, not proof of a causal swing fix.

## Review a swing with local analysis

Start [Studio with the analysis worker](studio.md#start-on-one-computer) to use this feature.

1. Select **Swings → Add swings** or save a live recording. Use a fixed camera, one visible golfer and one swing per clip. Include a quiet address and the complete follow-through. Choose face-on or down-the-line and keep the framing consistent across sessions.
2. New saved clips enter the queue automatically. For an older clip, choose **Analyze swing**. The worker accepts up to 24 seconds and samples up to 30 frames per second at a maximum long edge of 768 pixels. Longer recordings are still available for manual review. The interactive sample session and portable HTML use temporary clips and skip the worker.
3. Play or scrub the clip. The lime skeleton and blue nose path can be toggled independently. Angle readouts include torso lean from vertical, shoulder and hip line tilt from horizontal, and elbow and knee angles. All are projected onto the video plane. Occlusion and foreshortening can change the readings. The view cannot measure true 3D rotation, club path or clubface orientation.
4. Tap **Takeaway**, **Top**, **Impact** and **Finish** in the estimate panel. These events come from a low-high-low-high hand movement relative to the torso. Impact is a low-point estimate. Verify it on video or with sound. Choose **Use estimated timing** to copy the first three events into the editable markers. Adjust them by pausing and pressing the relevant manual marker. Tempo is backswing time divided by downswing time.
5. In **Personal baseline**, verify the camera view. Select **Use as a reference** for solid strikes and press **Save review**. A timing edit clears the review for that pairing. Re-save it after checking the new timing.

### How to interpret the results

The worker requires eight consecutive frames with a visible shoulder, hip and wrist. Individual coordinates below 0.5 visibility or presence, or outside the frame, are omitted from measurements. No reliable phase sequence means manual timing remains available. Head travel is maximum nose displacement from takeaway through impact divided by image height. It requires a visible start and at least 70% of samples. Head rotation and camera motion can also move the nose.

The baseline uses the median of at least three **other** reviewed reference clips per metric, with the same club and camera view. The similarity score needs two or more available metrics. Each absolute difference is divided by a scale (0.8 for tempo ratio, 8 percentage points for head travel, 20° for torso lean), then capped at 1. The score is 100 times one minus the mean of those values, rounded. These scales are product heuristics. A high score means similarity to your references and makes no judgment about swing quality. The practice cue uses the largest scaled deviation.

To see **Launch monitor links**, select a practice or course shot, pair a swing, then check its review. A paired copy can keep independent timing. Each clip ID counts at most once. Clips linked to multiple measured shots are omitted from correlations. Keep distinct swings in separate files and avoid re-uploading the same swing. Pearson correlations require at least eight usable pairs and variation in both measures. The app groups by club, view, source and target, keeping course shots separate. It compares tempo and head travel with carry and absolute offline distance. A small sample, changing targets or a different camera can distort associations. Treat them as ideas for the next practice test.


For Intel GPU setup and Docker configuration, see [hardware and performance](studio.md#hardware-and-performance).
