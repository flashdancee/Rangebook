# Rangebook Studio

[Rangebook](../README.md) · [All guides](README.md)

Studio is an optional Docker app for a browser and a shared practice library. To practice on Android alone, use the [phone guide](../android/README.md).

## Start on one computer

Install Docker with the Compose plugin. From a terminal, clone the project and enter its folder.

```sh
git clone https://github.com/flashdancee/Rangebook.git
cd Rangebook
```

For a web dashboard and webcam replay, run the basic service.

```sh
docker compose up -d --build --wait
```

For pose tracking and local video analysis, use this command instead.

```sh
docker compose -f compose.yaml -f compose.ai.yaml up -d --build --wait
```

Open [Rangebook on localhost](http://127.0.0.1:8787/) in a current Chromium browser. The default port listens only on this computer. Use [network setup](network.md) for a separate PC or Android device. Do not expose Studio to the public internet.

The first build downloads the container layers and dependencies. The analysis image also downloads the checksum-pinned [MediaPipe Pose Landmarker Lite](https://developers.google.com/edge/mediapipe/solutions/vision/pose_landmarker) model. After the build, the worker has no network access. It shares only the local data volume with the web app. No AI agent or language model is required. Use one worker per library.

Use the same set of `-f` flags for subsequent Compose commands. To change configurations, run `down` with the old configuration first, then start the new one from the same folder. Keep the same Compose project name to retain the volume. Avoid `down -v` on your real library.

## Choose a setup

| Goal | Guide |
| --- | --- |
| Film a session with a webcam or a network camera | [Capture and replay](web-practice.md) |
| Pair a Square monitor or use GSPro Companion | [Square and Windows](square.md) |
| Use an Android phone with a shared library | [Connect to Studio](../android/README.md#connect-to-studio) |
| Use a trusted LAN or HTTPS proxy | [Network setup](network.md) |
| Configure a shared coaching account | [Optional AI review](studio-ai.md) |

## Golfer profiles and dashboard

Use the golfer name in the header to open the profile list. **Edit current golfer** lets you rename the initial **Golfer 1** and set handedness. **New golfer** creates an empty journal with independent course history, clips, references and launch readings. The first profile retains the pre-upgrade library. Choose the golfer before starting a session. Stop Live before switching. In a multiplayer GSPro round, GSPro's handedness and club messages do not identify players. Change Rangebook profiles manually between golfers.

Profiles are for trusted users of the same installation. Anyone with access can switch profiles. They share the Docker volume and analysis hardware. There are no passwords, access roles or cloud identities. Use one editing tab per golfer and one active monitor session for the household. The portable report remains separate and single-user.

Choose a shot at the top. For a recording, select one of six frames to seek, or **Review** to correct marker timing. For a shot without video, **Review** opens the shot so you can attach a clip. The line on the illustrated course is a visual cue using launch and direction, with lateral distance when available. It is not a measured flight or a ballistics calculation.

## Training

Select a golfer and open **Training** on a laptop or **Train** on Android. Set your weekly goal, start a drill, play one of seven games or establish a baseline with the 30-shot Rangebook Combine. In Studio mode, the server keeps the active session synchronized. Phone sessions stay on the device. Connect Square on one device. For phone capture with laptop playback, open the laptop’s **Replay station** under the same golfer.

Use the virtual bag and wedge matrix to calibrate distances. Monitor-based landing positions are estimates. Android compares shot groups using launch data. On the web, choose three comparable reference swings for video consistency scoring with the analysis worker. See the [training guide and API](training.md) for scoring, shared sessions, replay and coaching privacy.

## Android capture

The optional [native Android app](../android/README.md) uses Camera2, a rolling video buffer and direct Square Home Bluetooth. Choose a golfer and a lens, then check the measured frame rate on the viewfinder. It offers 120 or 240 fps when the selected camera reports compatible high-speed modes. Use **Live → Android camera** in the HTTPS web app to install a published APK or see a framing preview. In the Android app, Square saves three seconds before and after the trigger, plus reporting delay and keyframe allowance. **Settings → Long Square clips** restores the longer window. Camera-only manual or volume-button saves still use ten seconds each side.

Keep the app open to maintain live capture while using **Last shot**, **Swings** or **Coach**. Use **Expand** for a larger replay with speed controls, frame steps and impact marking. On the web, choose **Expand** in Dashboard or Swing review to keep the overlay with your video. Choose two saved swings to compare them.

Use **Swings → •••** for one clip or **Select** for several. **Remove video only** keeps shot readings and scores. **Delete swing** removes a practice shot from the log and statistics. Course shots are protected. In Studio mode, the last link removes the studio video, local tracking and associated coaching including comparisons. Check the golfer and shot details before confirming. Files outside the studio are unaffected. If another device updates the library, refresh and select again.

## Data and maintenance

The container uses Python, FFmpeg and a local SQLite database in the Docker volume mounted at `/data`. Saved clips, imported course records and practice tests persist when the container is replaced. The synthetic interactive example stays temporary. Work in one editing tab. A stale tab will be asked to reload if another tab changed the library. The metadata limit is 16 MB per profile, excluding videos. The storage model is intended for a personal library.

**Journal → Export JSON** exports practice records only. To back up the practice library, stop all services that write to it before copying the database. Keep a separate backup of any deployment configuration and provider credentials. Keep this backup private as it includes videos and landmarks. The example is for the analysis configuration. For the basic app omit both `-f` flags.

```sh
mkdir -p private
docker compose -f compose.yaml -f compose.ai.yaml stop
docker compose -f compose.yaml -f compose.ai.yaml cp rangebook:/data/rangebook.sqlite3 private/rangebook-backup.sqlite3
docker compose -f compose.yaml -f compose.ai.yaml start
```

The dashboard separates space available to the app, filesystem reserves, recorded video across all profiles and other used storage. The video percentage uses occupied bytes only. Other storage includes Docker layers, OS files, SQLite overhead and analysis data. Live shows free space on the same disk. They refresh every minute while visible and after a live save. An alert appears at 10% free or 3 GiB remaining, whichever comes first. Check the Proxmox thin pool separately. The indicator never purges clips.

## Hardware and performance

Open **Swings → Local analysis**. The dashboard shows worker status, processor, worker process memory and core use, job counts and the last clip's end-to-end processing rate. CPU and memory readings exclude the separate FFmpeg process. The default worker is limited to four CPUs and 4 GiB in Compose.

**Run benchmark** exercises the landmark network from the same model bundle through [OpenVINO](https://docs.openvino.ai/2026/openvino-workflow/model-preparation/convert-model-tensorflow-lite.html) on each detected CPU and GPU. It uses a synthetic input, three warm-up runs and 20 measured runs per device, then reports median and p95 latency. It excludes detection, decoding, pose tracking and rendering. Normal analysis continues to use MediaPipe on CPU. The benchmark does not switch the processing backend.

For a Proxmox guest, start with the CPU configuration. If the Intel render device is already available **inside the Linux Docker host**, check its group and start with the optional override.

```sh
ls -l /dev/dri/renderD128
export RANGEBOOK_RENDER_GID="$(stat -c '%g' /dev/dri/renderD128)"
docker compose -f compose.yaml -f compose.ai.yaml -f compose.intel.yaml up -d --build --wait
```

The override maps only that render device. It does not change Proxmox configuration. If the render node is absent, the device is inaccessible or the driver does not expose a GPU, use CPU mode. Benchmark a representative clip on the target machine before deciding whether GPU work is worthwhile.
