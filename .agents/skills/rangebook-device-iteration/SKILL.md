---
name: rangebook-device-iteration
description: >-
  Fast iteration workflow for Rangebook and GSPro using a real Android phone
  (Wireless ADB), Google Drive swing archive (gdrive CLI), and Windows Sim PC collector.
  Use when debugging live phone camera/240fps behavior, pulling real Rangebook swing videos
  for analysis, deploying quick dev APKs to a phone over Wi-Fi, or updating the Sim PC collector.
---

# Rangebook Device & Data Iteration Runbook

Use this workflow to iterate quickly against real hardware without manual MP4 uploads or waiting on GitHub Releases for every test tweak. For machine-local IPs, emails, folder IDs, and device names, consult the user's global `rangebook-homelab-devices` skill (kept outside git).

## 1. Pulling Live Rangebook Swing Videos from Google Drive (`gdrive`)

Rangebook auto-backs up recorded clips (`golfer-<owner>-<32hex>.mp4`) into its configured Google Drive folder (`Rangebook` by default).

1. List recent backed-up swings (runs inside sandbox with `gdrive` plugin auth):
   ```bash
   gdrive readonly search --name-contains "Rangebook"
   gdrive readonly ls <RANGEBOOK_FOLDER_ID> --max 20
   ```
2. Download a clip into the conversation scratch directory and verify real capture FPS:
   ```bash
   gdrive readonly download <FILE_ID> --out <scratch>/swing.mp4
   ffprobe -v error -select_streams v:0 \
     -show_entries stream=width,height,r_frame_rate,avg_frame_rate,nb_frames,duration,bit_rate \
     -of default=noprint_wrappers=1 <scratch>/swing.mp4
   ```
3. **Validation check:** Compare `avg_frame_rate` vs `r_frame_rate`. If `r_frame_rate=240/1` while `avg_frame_rate≈60`, Camera2 was using a variable FPS range (`[30, 240]`) that Auto-Exposure throttled indoors.

## 2. Fast Phone Iteration via Wireless ADB

`adb` requires `BypassSandbox: true` (network access + `~/.android`).

- **Pairing gotcha:** Android immediately closes the **Pair device with pairing code** port/code if the user leaves the popup to take a screenshot. Ask the user to keep the pairing popup open on the phone screen while typing `IP:port` and the 6-digit code from the computer (or plug USB-C once and run `adb tcpip 5555`).
- Pair and connect:
  ```bash
  adb pair <PHONE_IP>:<PAIR_PORT> <6_DIGIT_CODE>
  adb connect <PHONE_IP>:<CONNECT_PORT>
  ```
- Inspect exact Camera2 locked high-speed `240`/`120` fps configurations per lens:
  ```bash
  adb -s <PHONE_IP>:<PORT> shell dumpsys media.camera | grep -E "Camera [0-9]|availableHighSpeedVideoConfigurations|physicalCameraIds" -A 4
  ```
- Fast dev APK install loop (reserve GitHub Releases for verified milestones):
  ```bash
  bash tests/android/run.sh && bash android/build.sh
  adb -s <PHONE_IP>:<PORT> install -r private/android-release/Rangebook.apk
  ```
- Inspect live Rangebook logs:
  ```bash
  adb -s <PHONE_IP>:<PORT> logcat -d | grep -iE "rangebook|CameraDevice|MediaCodec|DriveArchive" | tail -n 80
  ```

## 3. Windows Sim PC Collector & NAS Sync

- **Offline-first assumption:** The Sim PC may only be powered on while playing golf. Always read historical and synced data from the mounted NAS share and local SQLite DB rather than requiring the Sim PC to be online.
- **Windows OpenSSH key gotcha:** For Windows Administrator accounts, OpenSSH ignores `~\.ssh\authorized_keys` and requires the public key in `C:\ProgramData\ssh\administrators_authorized_keys` with strict `icacls` (`Administrators:F`, `SYSTEM:F`, inheritance disabled).
- **Windows SMB double-hop gotcha:** Non-interactive SSH sessions cannot access Windows Credential Manager SMB shares. Run `gspro_collector.py` via a Scheduled Task registered with `-LogonType Interactive` so it inherits the logged-in desktop session's NAS credentials.
- **Verify NAS sync & local Web GUI:**
  ```bash
  python3 tools/gspro_archive/gspro_shots.py sync-nas --nas <NAS_MOUNT_PATH>
  python3 tools/gspro_archive/gspro_web.py --host 127.0.0.1 --port 8765 --nas <NAS_MOUNT_PATH> --open
  ```

## 4. Video Club-Speed Tuning Checks

- Confirm Face-On landscape framing leaves ~1–2 ft unobstructed on the target side of the ball (watch out for floor launch monitors sitting in front of the ball's initial launch window).
- Subtract a clean top-of-backswing frame before thresholding the moving toe sticker (chroma) and white ball streak (luminance), so stationary orange tees and shadows cancel out cleanly.
