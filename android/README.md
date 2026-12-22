# Rangebook 4.1 for Android

Use an Android 12 or newer phone. Practice, Square Home Bluetooth, replay, comparison, scoring, weekly plans and statistical coaching work offline. Camera capture uses Android Camera2, a rolling H.264 buffer and MP4 files. No Docker installation or account is required.

## Start on your phone

Open [Rangebook.apk](https://github.com/flashdancee/Rangebook/releases/latest/download/Rangebook.apk) on your phone. If you have an earlier official build, install over it and choose **Update**. Uninstalling erases the phone library. Choose one of the following on first launch.

- **Get started on this phone** creates your first local golfer. Set a name and playing hand. Use the golfer selector or **Settings** to add household golfers. Use **Settings** to rename a golfer or change hands.
- **Copy Studio golfers** appears when the previous version cached a roster. It copies names and playing hands. Videos, results and coach history remain in Studio.
- **Restore a phone backup** reads a Rangebook ZIP into an empty phone library. Moving to another phone requires a backup and a fresh ChatGPT sign-in.
- **Connect to Studio** opens the original server library. If older uploads are pending, use the original Studio address to finish them.

Phone and Studio are separate libraries. Switching modes leaves existing data where it was saved. There is no automatic cross-device sync or background video upload from the phone library. Anyone who can use this installation can switch golfers.

## Practice

1. Select a golfer, actual club and angle. To train without video, tap **Connect Square** while the camera is off. Grant Nearby devices permission and select your unit. Disconnect any other Square clients first. Check for Ready. These readings use no video slots.
2. To record, choose **Lens & frame rate** and **Start camera**. Android assigns the lens IDs. Use the focal length to help distinguish them. The app offers fixed high-speed modes supported by your camera and encoder. The viewfinder shows the measured frame rate. Use bright, steady lighting and keep the phone in its final orientation.
3. With Square connected and the camera running, each reported shot triggers a save. Keep Rangebook open until it finishes. Standard clips include about three seconds on each side, extra lead for reporting delay and up to a preceding keyframe. **Settings → Long Square clips** uses ten seconds each side. Enable **Speak Square shots** to announce data with an installed offline English voice.
4. Without Square, tap **Save manually** or press a volume key soon after the swing. Manual clips include ten seconds each side when available. No audio is recorded. Switching golfer or leaving the app stops capture. During a pending save, **Stop camera** waits for completion and **Stop now** ends it early.
5. Turn on **Auto replay after saving** for a half-speed replay on Practice. Touch the player to keep watching. Automatic replay skips late saves, other screens, recent touch input and overlapping saves. Switching among Practice, Train, Swings and Coach keeps the camera connected while the app stays open.

## Training and coaching

- **Train → Today → Profile** sets your goal, schedule, optional focus, swing cue and handicap values. **Drills** includes seven guided routines, seven games and the standardized 30-shot Combine. Use **History** for completed and ended sessions. See the [training guide](../docs/training-api.md) for the scoring rules.
- Square readings advance the active session. Select your actual club. Wedge and gapping sessions count only that club. Enter known carry and left or right distance using **Add shot** when disconnected. Nine windows needs full launch data. Camera-only clips do not supply launch data.
- **Bag** covers equipment, golf club gapping and wedge calibration. **Stats → Dispersion** plots estimated or entered landings in yards. Both axes share the same scale. **Consistency** groups comparable shots by club, playing hand, swing length, target and source. The latest five and preceding five help you compare groups. Flight and lateral position from launch data are estimates.
- **Coach** offers statistical feedback on this phone. It checks carry, lateral tendency, start, spin axis, speed and shot grouping where available. Suggestions use observed patterns. Android does not run skeletal tracking or diagnose body mechanics from statistics.
- In **Swings**, replay a clip or select two to compare. The app estimates impact from Square reporting time. Pause and choose **Mark impact here** or mark A and B to align both clips. Changes apply to this replay and its coaching preview. Frame steps use average fps.

## Optional ChatGPT review

1. Open **Coach → Continue with ChatGPT**. If a screen lock is configured, Android asks the device owner to unlock account settings. Sign in in your system browser. Return to Rangebook after authorization. An eligible plan and internet are required. The connected account is shared by golfers on this phone. Manage the model, usage or sign out from **Settings → Manage ChatGPT**.
2. On a replay choose **Analyse swing with AI** or **Compare with AI**. Check the club, hand, camera angle and focus. A previous review and training context are separate opt-ins. Preview six stills per clip on the phone. Without a reliable impact cue, frames are spaced across the clip. Check the frames and get permission from everyone pictured.
3. Only **Send to ChatGPT** sends the displayed frames, launch numbers, relative timing, focus and selected context with coaching instructions. The full recording stays on your phone. Visible details and any identifying text you include may be sent. The preview expires in three minutes. A confirmed request uses your ChatGPT plan. Check Coach for the result before trying again after an interruption.

The [OpenAI local-client sign-in flow](https://developers.openai.com/siwc/token-sharing-open-source/sign-in) uses the system browser, PKCE and a temporary loopback listener. Rangebook verifies the ID token and checks plan access. Android Keystore protects credentials. The app uses the account model catalog and [streaming Responses API](https://developers.openai.com/siwc/token-sharing-open-source/models-and-inference) with storage disabled. Availability depends on OpenAI and the account. Phone sign-in is independent of the existing Studio provider. Review [eligibility](https://developers.openai.com/siwc/token-sharing-open-source) before commercial distribution.

## Storage and backups

**Settings → Keep newest 100 videos** sets a rolling limit of 1–10,000 videos shared across phone golfers. Each successful save beyond the limit removes the oldest local recording. Reducing the limit below the current count asks for confirmation. Scores, readings and coaching survive video rotation. A deliberate **Delete swing** removes the reading and related reviews. **Remove video only** keeps them. Studio files and pending Studio uploads are outside this limit.

**Settings → Export phone library** writes a ZIP to the destination you choose. It contains every local golfer, retained video, training record and saved review. Keep the archive private. It is unencrypted. Credentials are excluded. Uninstalling or clearing app data removes the phone library and pending uploads. Back up first.

## Studio compatibility

Use **Settings → Switch to Studio** with a trusted HTTPS server. This mode saves new clips to the selected server and retains its provider, web replay and shared training features. Unsent recordings remain in a private upload queue tied to that server. Tap status to retry. Use **Settings → Switch to phone library** to go back. Switching requires stopped capture. Existing web analysis can continue independently.

## Update from GitHub

1. Open **Settings → App updates → Check GitHub for updates**. You can also enable **Check daily when I open Rangebook**. This is off by default. It checks at most once per day while the app is in use. A newer build adds an **Update** button in the header. Tap it to check again before downloading.
2. Stop camera capture, disconnect Square and select **Download**. Rangebook checks the SHA-256 digest, package name, version and signing certificate before requesting installation. If prompted by Android, open settings for Rangebook, allow installs from this source and return to the app. You can revoke this permission later. Some managed phones restrict installation.
3. Confirm **Update** in the Android installer. If a certificate differs, keep your installed copy and contact the person who built it.

The first upgrade from 4.0 requires downloading the APK once from the release page or Studio. After that, the phone can check [GitHub Releases](https://github.com/flashdancee/Rangebook/releases) directly. Checks use the [latest stable release](https://docs.github.com/en/rest/releases/releases#get-the-latest-release). GitHub receives normal network information such as the IP address. Requests include no account credentials, profiles, media or shot records. Private repositories are unavailable to anonymous checks. No background service runs. Studio also reports builds on the connected server.

## Build your own APK

Use JDK 17 or newer, Python 3, Bash and the Android SDK with `platforms;android-36` and `build-tools;36.0.0`. Set `ANDROID_HOME` to the SDK root. Run the following commands from the repository root.

```sh
# First installation only
android/build.sh --init-key
# Standalone APK
android/build.sh
# Optional private build with a preset Studio URL
RANGEBOOK_URL=https://rangebook.example.org android/build.sh
```

Back up both files in `private/android-signing/` together outside the repository. Never distribute them. Keep the same signing key for updates. Independently signed builds need their own updates and cannot install an official release in place. A configured Studio URL is visible in the APK. For a private Studio download, transfer only `private/android-release/Rangebook-6.apk` to the same relative path on the Compose host. Run `android/publish.sh 6` there. The highest published build is served at `/Rangebook.apk`.

## Publish an official release

1. Increment the manifest version code and version name, update [release notes](RELEASE.md), then build with `RANGEBOOK_URL` unset. Test the signed file and run `android/release.sh 6` with its build number. The local checks verify the public certificate fingerprint, manifest, APK contents and embedded hosts.
2. Push the tested source to `main`. From that clean checkout, run `android/release.sh 6 --publish`. The command creates an Android tag on main and a temporary publishing branch with just the signed APK added. No signing key or GitHub token is needed by the phone.
3. The [release workflow](../.github/workflows/android-release.yml) verifies the APK against the tagged source, publishes `Rangebook.apk` on the latest stable release, then checks the API digest and downloads the file to compare it. After success, use the exact branch cleanup command printed by the script. The tag and main branch contain source only.

Use the tag format `android-v4.1-b6` for version 4.1, build 6. Keep the release asset name and capitalization unchanged. Mark previews as prereleases. The phone expects the repository’s latest stable release to contain an Android build.

## Checks

Run `tests/android/run.sh` for the JVM checks. With an isolated Android emulator selected by `ANDROID_SERIAL`, adb on PATH, FFmpeg and a configured SDK, run `bash tests/android/phone.sh`. The script builds a separate QA package with a temporary signing key and synthetic video. It checks 101-shot retention, local scoring, profiles, replay links, backup, restore a mock ChatGPT lifecycle and simulated GitHub release responses including failed redirects, mismatched downloads and older builds. The emulator cannot validate real Square timing or sustained high-speed recording on physical hardware.
