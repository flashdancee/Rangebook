# Rangebook for Android

[Download the APK](https://github.com/flashdancee/Rangebook/releases/latest/download/Rangebook.apk) · [All guides](../docs/README.md) · [Build from source](BUILD.md)

Use Android 12 or newer. You can practice with just a phone. A Square Home Edition launch monitor adds automatic saving and shot measurements. Studio and ChatGPT are optional.

## Set up your library

Open the downloaded APK and approve installation. If Android asks, allow installation from the browser or file manager you used to open it. If Rangebook is already installed, choose **Update**. Uninstalling erases the phone library.

| First launch option | What happens |
| --- | --- |
| **Get started on this phone** | Create your first golfer and choose a playing hand. |
| **Copy Studio golfers** | Copy names and playing hands if the previous app cached the roster. Results, recordings and reviews stay in Studio. |
| **Restore a phone backup** | Import a Rangebook ZIP into an empty phone library. |
| **Connect to Studio** | Work in an existing server library over HTTPS. |

Add and edit household golfers in **Settings**. Each golfer has separate shots and goals. Anyone who can open the app can switch golfers. Stop recording before switching.

## Record a swing

Choose a golfer, the actual club and the camera angle. Place the phone on a stable stand in bright, steady light. Check that the frame includes your feet, the ball and the top of the club throughout the swing.

| Setup | How to capture |
| --- | --- |
| Camera only | Select **Lens & frame rate → Start camera**. Press a volume key or tap **Save manually** just after the swing. |
| Square and camera | Close other Square apps. Tap **Connect Square**, allow Nearby devices and choose the monitor. When it says Ready, start the camera. Each reported shot triggers a save. |
| Square only | Connect Square and leave the camera off. Readings advance training without using video slots. |

Keep the app open until each save finishes. You can move between Practice, Train, Swings and Coach while recording. **Stop camera** waits for a pending save. **Stop now** ends it early.

### Camera and clip settings

- **Frame rate.** Lens numbers are Android camera identifiers. Use the focal length and preview to choose a lens. The app lists compatible camera and encoder modes. Check the measured frame rate in the viewfinder.
- **Timing.** Square clips normally include about three seconds before and after the trigger, plus an allowance for reporting delay and the preceding keyframe. **Settings → Long Square clips** extends this to ten seconds on each side. Manual saves use up to ten seconds each side.
- **Audio.** Video clips are silent. **Speak Square shots** can read the numbers aloud with an installed offline English voice.

## Replay and compare

Enable **Auto replay after saving** on Practice to see the last swing at half speed. Tap the player to keep watching. Automatic replay can skip late or overlapping saves, recent touch input or a change of screen.

Open **Swings** to replay a recording or select two swings to compare. Use **Expand** for a larger view. Frame steps use the average frame rate.

Square reports a shot slightly after impact. Check the estimated frame, pause and tap **Mark impact here** to adjust it. For two clips, mark A and B so both players reach impact together. Your changes apply to the current replay and its coaching preview.

## Train with a goal

1. In **Train → Today → Profile**, choose a goal, practice days and minutes per session. Add a short swing cue if useful.
2. Open **Drills** and start a routine, game or Combine. Pick your actual club. Gapping and wedge calibration only count shots with the selected club.
3. Square advances the session automatically. Without a monitor, use **Add shot** for known carry and distance left or right. Video alone cannot measure ball flight. Nine windows requires full launch data.
4. Review **History** for scores, **Bag** for distances and **Stats** for dispersion and consistency. A launch-based landing is an estimate. The [training guide](../docs/training.md) explains the calculations.

**Coach** compares similar groups of shots and suggests what to practice next. Local feedback uses measurements such as speed, launch direction, spin axis and carry. It works offline without body tracking.

## Optional ChatGPT review

1. Open **Coach → Continue with ChatGPT**. If the phone has a screen lock, unlock account settings. Sign in through the system browser and return to Rangebook. An eligible plan and internet access are required.
2. On a replay, choose **Analyse swing with AI** or **Compare with AI**. Check club, hand, camera angle and focus. Previous advice and training context are separate opt-ins.
3. Preview the six stills per swing, launch numbers, timing, focus and selected context. If impact timing is unavailable, frames are spaced across the clip. Get permission from everyone pictured and check for identifying details in the frame or text.
4. **Send to ChatGPT** confirms one request using your plan. The complete video stays on the phone. The preview expires after three minutes. Check **Coach** for the result before retrying an interrupted request.

All golfers on this installation share one connection. Manage the model, usage and sign-out under **Settings → Manage ChatGPT**. The phone sign-in is independent of Studio. See the [technical notes](BUILD.md#chatgpt-connection) for provider details.

## Storage and backups

**Settings → Keep newest 100 videos** sets the limit across all golfers on this phone. Choose between 1 and 10,000. At the default limit, saving video 101 removes the oldest video and keeps the reading, score and saved coaching. Lowering the limit below the current count asks for confirmation.

In **Swings**, open **•••** on a shot or **Select** several. **Remove video only** keeps the numbers. **Delete swing** also removes the reading and related reviews. Check the golfer and shots before confirming.

**To move phones**, use **Settings → Export phone library**. Store the unencrypted ZIP somewhere private. It includes every phone golfer, retained video, training record and saved review. Credentials are excluded. Restore into an empty library and sign in again. Verify the restored library before clearing the old phone.

## Update from GitHub

1. Open **Settings → App updates → Check GitHub for updates**. From 4.0 or earlier, first install the [latest APK](https://github.com/flashdancee/Rangebook/releases/latest/download/Rangebook.apk) over the existing app.
2. Stop camera capture, disconnect Square and select **Download**. Rangebook checks the file digest, package name, version and signing certificate. If the certificate differs, keep your current app and check who built it.
3. If prompted, allow Rangebook to install apps from this source in Android settings. Return to Rangebook and confirm **Update** in the Android installer. You can revoke the permission afterward.

**Check daily when I open Rangebook** is off by default. When enabled, a newer release adds an **Update** button to the header. The app checks the [latest stable release](https://docs.github.com/en/rest/releases/releases#get-the-latest-release) while in use. GitHub receives normal network information such as your IP address. Checks send no credentials, profiles, video or shot data.

## Connect to Studio

Choose **Settings → Switch to Studio** and enter your [Studio](../docs/studio.md) HTTPS address. Studio mode saves new clips to the selected server. Tap the upload status to retry pending files. If an earlier version has queued uploads, use the original address to finish them.

Stop capture and choose **Settings → Switch to phone library** to return. Switching leaves each library intact. There is no automatic sync. Phone backups and rolling video limits exclude Studio files and pending Studio uploads.
