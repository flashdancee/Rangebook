![Rangebook for Android. A slow-motion swing replay on a phone overlooking a coastal golf course.](docs/images/rangebook.jpg)

<p align="center">
  <a href="https://github.com/flashdancee/Rangebook/releases/latest/download/Rangebook.apk"><img src="docs/images/download.svg" width="228" alt="Download the latest Rangebook APK for Android"></a>
</p>
<p align="center">
  Android 12+ &nbsp; · &nbsp; <a href="android/README.md">Setup</a> &nbsp; · &nbsp; <a href="https://github.com/flashdancee/Rangebook/releases/latest">Releases</a> &nbsp; · &nbsp; <a href="docs/README.md">Guides</a>
</p>

**Rangebook** turns your Android phone into a slow-motion swing camera and practice log. Record a swing, step through impact and play two swings side by side. Your videos, shot history and training plan work offline.

## Your first session

1. **Choose a golfer.** Open the APK, select **Get started on this phone** and create a profile. Each golfer keeps a separate history.
2. **Frame the swing.** Set the phone on a stand, choose the club and tap **Start camera**. Compatible cameras offer 120 or 240 fps.
3. **Save and replay.** Press a volume key after the swing. With a **Square Home Edition** connected over Bluetooth, each shot saves automatically with its launch data. Turn on **Auto replay after saving** to watch at half speed.

## What to practice next

<p align="center">
  <a href="docs/images/training.png"><img src="docs/images/training.png" width="32%" alt="Closest to the pin game with three of five shots inside the target"></a>
  <a href="docs/images/dispersion.png"><img src="docs/images/dispersion.png" width="32%" alt="Dispersion chart showing the estimated landings of 36 seven-iron shots"></a>
  <a href="docs/images/wedges.png"><img src="docs/images/wedges.png" width="32%" alt="Wedge matrix showing typical carry for four clubs and four swing lengths"></a>
</p>

*Tap a screen to enlarge it. The examples use sample shots and an AI-generated golfer.*

- **Play a five-shot challenge.** Aim for a 100-yard pin, then try to beat your score. Choose from seven games, seven guided routines and the [30-shot Rangebook Combine](docs/training.md#rangebook-combine).
- **Find your usual miss.** Filter the dispersion chart by club. Compare your last five shots with the previous five to see whether the group tightened. Use Square estimates or enter known landing distances.
- **Choose a wedge.** Hit five shots with one backswing length. The wedge matrix remembers your typical carry, and the bag shows gaps between clubs.

## What stays on your phone (and optional cloud archive)

Practice needs no account or server. By default, Rangebook keeps the newest **100 unpinned videos** across all golfers. **Pin** favorite reference swings to keep them permanently on-device. For long-term storage, connect **Google Drive** in **Settings → Google Drive archive** (`drive.file` scope) to automatically back up swing videos to a private `Rangebook` folder, let older archived videos roll off phone storage first, and download any archived swing back on demand. [Change the limit or export a backup](android/README.md#storage-pinning-and-google-drive-archive) before switching phones.

**Coach** combines offline shot feedback and deterministic ball-flight diagnostics with optional **Google Gemini** coaching—including **Active Coach Sessions** (hit 5–10 shots, speak how they felt with voice-to-text, and get video + launch monitor feedback with follow-up Q&A) and 6-frame swing reviews. The full video stays on the phone.

## Updates and development

Open **Settings → App updates** to [check for updates](android/README.md#update-from-github) or enable the optional daily check. Install updates over your existing copy to keep your library.

For code and build instructions, see [Development](docs/development.md).
