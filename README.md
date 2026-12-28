<p align="center">
  <img src="docs/images/rangebook.jpg" alt="Rangebook — AI Golf Training for Android: slow-mo swing camera, multi-brand launch monitors, and Gemini AI coaching" width="100%">
</p>

<p align="center">
  <a href="https://github.com/flashdancee/Rangebook/releases/latest/download/Rangebook.apk"><img src="docs/images/download.svg" width="244" alt="Download Latest Rangebook APK for Android"></a>
</p>

<p align="center">
  <strong>Android 12+</strong> &nbsp;·&nbsp;
  <strong>Offline-First</strong> &nbsp;·&nbsp;
  <strong>Pure Java / Zero Dependencies</strong> &nbsp;·&nbsp;
  <a href="android/README.md">Setup Guide</a> &nbsp;·&nbsp;
  <a href="https://github.com/flashdancee/Rangebook/releases/latest">Releases</a> &nbsp;·&nbsp;
  <a href="docs/README.md">All Docs</a>
</p>

---

**Rangebook** turns your Android phone into an offline-first **120/240 fps slow-motion swing studio**, **multi-brand launch monitor hub**, and **voice-guided Gemini AI golf coach**—designed in a high-contrast **Tour Sim Dark** interface built for indoor simulator bays and outdoor ranges alike.

## Inside Rangebook

<table>
  <tr>
    <td align="center" width="33%">
      <a href="docs/images/coach.png"><img src="docs/images/coach.png" alt="Active Coach Session with 4-tile telemetry grid, voice-to-text feel capture, and Gemini AI analysis" width="100%"></a><br>
      <sub><b>Active AI Coach Session</b><br>Live telemetry grid, fairway window, hands-free voice feel &amp; Gemini video coaching.</sub>
    </td>
    <td align="center" width="33%">
      <a href="docs/images/dispersion.png"><img src="docs/images/dispersion.png" alt="Shot dispersion chart in Tour Sim Dark with standard-deviation ellipse and shot-shape filters" width="100%"></a><br>
      <sub><b>Shot Dispersion &amp; Shapes</b><br>Equal-scale carry/offline scatter, 1σ ellipse &amp; popup swing replay on tap.</sub>
    </td>
    <td align="center" width="33%">
      <a href="docs/images/consistency.png"><img src="docs/images/consistency.png" alt="Latest 5 vs Previous 5 launch and club delivery consistency metrics" width="100%"></a><br>
      <sub><b>Club Delivery &amp; Consistency</b><br>Latest 5 vs. previous 5 medians for ball speed, path, face-to-path, AoA &amp; smash.</sub>
    </td>
  </tr>
</table>

## Key Highlights

- **120 / 240 fps Slow-Motion Swing Studio** — Step frame-by-frame through impact, compare two swings side-by-side, draw **swing-plane lines & head-reference circles**, and pop open replays right inside Coach or Dispersion without losing your place.
- **Voice + Video Active AI Coach (Google Gemini)** — Hit a 5- or 10-shot block, tap **🎤 Speak how it felt** with your glove on, and send launch stats + club delivery + a crisp 6-frame swing strip to **Google Gemini** (`gemini-4-hydrogen`, `gemini-3.8-flash`, and more). Get one actionable cue for your next block and ask voice/text follow-up questions.
- **Multi-Brand Launch Monitor Support** — Connect over direct Bluetooth or local Wi-Fi, or train **camera-only** with zero hardware required.
- **Drills, Games, Bag Gapping & Wedge Matrix** — 15 built-in drills & games including the [30-shot Rangebook Combine](docs/training.md#rangebook-combine), 4-swing-length Wedge Matrix, and automatic carry-gap detection.
- **1-Tap `★` Favorites & Optional Google Drive Archive** — Everything lives locally on your phone (100 rolling unstarred clips by default). Tap **`★`** to pin favorite swings permanently on-device, and optionally connect **Google Drive** (`drive.file` scope) to back up your archive and restore older videos on demand.

## Supported Launch Monitors

Configure your launch monitor once under **Settings → Connectivity** (or tap the **`○ LM`** pill in the top bar). Your monitor stays connected across golfer switches and short app switches.

| Launch Monitor | Connection | Telemetry Supported |
| --- | --- | --- |
| **Phone Camera Only** | Built-in (`Volume key` or manual save) | 120/240 fps slow-mo video, swing overlays, drills, 6-frame AI video coaching |
| **Square Golf (Home Edition & Omni)** | Direct Android **Bluetooth (BLE)** | Ball launch + **club-sticker delivery** (path, face, face-to-path, AoA, loft, club speed, smash), live battery %, 1-tap reconnect, auto LH/RH |
| **Garmin Approach R10** | Direct Android **Bluetooth (BLE)** | Ball launch + **club delivery** (club speed, path, face, face-to-path, AoA, smash), auto-arm |
| **Rapsodo MLM2PRO, FlightScope Mevo+, Bushnell LP / GC3, SkyTrak / SkyTrak+, Uneekor, Swing Caddie SC4** | Built-in **Open Connect v1 (Wi-Fi TCP `:9210`)** | Ball launch + club delivery from any standard GSPro Open Connect v1 connector pointed at your phone's local Wi-Fi IP |

## Quick Start

1. **Install & create a golfer profile.** Open `Rangebook.apk`, tap **Get started on this phone**, and choose your name and handedness (`RH` / `LH`). Each golfer keeps a separate shot log, bag, and AI coaching history.
2. **Connect camera and/or launch monitor.** On **Practice**, tap **Start camera** (120/240 fps where supported) or connect your launch monitor in **Settings → Connectivity**.
3. **Start a session.** Use **Coach → Start active session** for voice + video + data blocks, **Train** for scored drills and dispersion tracking, or **Swings** to compare clips and pin `★` favorites.

## Updates & Development

- **In-app updates:** Open **Settings → Backups & App Updates → Check GitHub for updates** (or enable the optional daily check). Installing an update preserves your entire local library.
- **Build from source:** Pure Java 11 with zero Gradle and zero third-party runtime dependencies. See [Build an APK](android/BUILD.md) and [Development](docs/development.md).
