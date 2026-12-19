# Rangebook 2.0 for Android

Android 12 or newer. Use the matching Rangebook server for Swings and Coach. The app uses Android's camera, H.264 encoder, MP4 muxer, Bluetooth stack and HTTPS client directly. There are no additional runtime downloads or Play Store dependencies.

## Practice

1. On the same trusted network, open your Rangebook HTTPS dashboard, tap **Download Android app**, open the download and approve installation. Android may ask for permission to install apps from your browser. Only install builds from your own server. Use **Studio** to check or change the server origin.
2. Select the golfer, club and view. Handedness comes from the golfer profile. Each profile uses the same access model as the website. Changing golfer during recording stops that recording session.
3. Choose **Lens & frame rate** before starting. The camera IDs are assigned by Android. Focal length helps distinguish lenses. The default favors a rear 120 fps mode if available. High-speed recording requires a compatible size, encoder, and fixed Camera2 high-speed rate. Try a lower setting if the combination fails to start.
4. Tap **Start camera** and allow camera access. Hold the device upright or sideways in its final position for the whole swing. The viewfinder displays an estimate from encoded timestamps. The files play at normal speed. Choose 1×, ½×, ¼× or ⅛× in the app. A frame step uses the clip's average interval, so dropped frames can affect stepping.
5. For a view from behind the phone, enable **Share preview**. On another screen, choose the same golfer and open **Live → Android camera**. The server keeps one JPEG in RAM for up to four seconds, replacing it about once per second. Anyone on the trusted installation can switch to that golfer. Turn sharing off after framing.
6. For hands-free saving, close other Square connections, tap **Connect Square**, allow Nearby devices access and choose your unit. Wait for the camera to say **Ready** and the monitor to say **Square ready**. When **Square auto-save on** appears, each reported shot triggers a clip. The app disables the manual button and volume shortcuts while connected. A rehearsal without a Square reading needs camera-only mode. In that mode use **Save manually** or a volume key soon after the swing.
7. Leave the app open through the countdown. Each Square clip includes three seconds either side of the trigger, plus 0.6 seconds of extra lead for processing and up to a preceding keyframe. **Studio → Long Square clips** changes future Square saves to ten seconds each side. Manual saves always use ten seconds each side. Another Square reading during a countdown can start its own clip. Hitting during warm-up or leaving the app early can shorten a clip. **Stop camera** during the countdown waits for the last save. **Stop now** ends it early. Audio is never recorded.
8. Phone storage holds unsent swings privately. Tap the status line to retry, or reopen the app on Wi-Fi. A retry keeps the original server and golfer. Clearing app data or uninstalling discards pending swings.
9. Open **Last shot → Replay** once the swing syncs. Switch among **Practice**, **Swings** and **Coach** without stopping the camera, Square or shared preview. Leaving Rangebook or switching golfers stops capture. For optional spoken ball speed and launch angle, turn on **Studio → Speak Square shots** and save. This requires an installed offline English voice.

Enable plenty of steady light for high frame rates. Rapid capture can increase heat and storage use. A 21-second clip at 31 Mb/s is about 81 MB. Only triggered clips upload to the studio. Sharing preview also sends temporary JPEGs to the studio.

## Replay and compare

- **Swings** shows the selected golfer’s synced clips, newest first. Tap a row to replay or open **•••** for actions. **Refresh** checks the studio for new recordings. Unsent phone recordings stay outside this list.
- Use **Expand** to view video and tracking together. Rotate the phone or use **Shrink** to return. The controls scroll on smaller displays. Tap the video to play or pause. Toggle **Skeleton** and **Head trail** independently. Local tracking samples up to 30 fps and may miss fast motion. When tracking is unavailable the clip still plays. Saved markers and available estimates enable **Takeaway**, **Top**, **Impact** and **Finish** jumps.
- Choose **Select**, tap two different videos in A/B order and tap **Compare**, or use **••• → Compare**. When both impacts are available, the player aligns them and limits playback to the overlap. Otherwise the clips start together. Scrub, then use **Use current frame as impact** to adjust a missing or incorrect cue. This affects this replay and its AI preview only. The shared phase controls and frame step follow A. Playback relies on Android codec support, the studio connection and available decoder resources.
- Use **•••** on a swing or **Select → Manage** for several. **Remove video only** preserves launch readings and course shots. **Delete swing** removes practice shots and their readings. Course shots cannot be deleted here. Select standalone videos separately from course shots. Check the golfer, club, time, impact cue and shared links before confirming. Removing the last link also deletes the studio video, tracking and related coaching, including comparisons. A changed library requires a fresh selection.

## Coach history and practice progress

The **Local practice** card uses the studio’s recorded readings, including shots without video. It shows median ball speed and spin axis for the latest club and hand with five readings, alongside the previous five when available. Each monitor reading counts once. **L** and **R** indicate axis direction. A dash means no value is available. This snapshot does not use AI.

A saved single-swing review offers **Compare with latest swing** when there is a newer clip with the same club, handedness and camera view. The reviewed swing plays as A and the latest match as B. This opens replay without requesting another AI review.

## Optional AI coaching

1. If the studio enables coaching, choose **Analyse swing with AI** or **Compare with AI**. Select a focus. Check the club, hand and camera angle for each swing, correcting or omitting values as needed. These choices only affect the request. A previous review is included only if you select one.
2. **Preview frames** prepares six stills per clip at the studio. Tap a sheet to enlarge it. Check the timing, launch data, focus, any previous text, destination, model and billing type. Get permission from everyone pictured. Cancel to go back without sending. The preview expires in three minutes.
3. **Send to …** authorizes one review using the studio’s subscription or API account. The provider receives the displayed frames and details with the studio’s coaching instructions. The full video stays at the studio. Keep practising while the server runs the review. Open **Coach** for pending, failed or saved reviews and linked replays. If Wi-Fi drops after confirming, check Coach before submitting again. Switching screens does not cancel a confirmed job.

## Build and update

Use a JDK with `javac`, `jar` and `keytool`, Python 3, Bash, and the Android SDK with `platforms;android-36` and `build-tools;36.0.0`. Set `ANDROID_HOME` to the SDK root. From the repository root:

```sh
android/build.sh --init-key
RANGEBOOK_URL=https://rangebook.example.org android/build.sh
```

Run the first line **once per installation**. Protect and back up **both** files in `private/android-signing/` together outside the repository. Restoring that key allows Android to recognize future builds as updates. Never distribute it. The optional build URL is visible inside the APK. Omit it for builds that should prompt for a server. Only HTTPS with a certificate trusted by Android is supported.

Deploy the current web and pose worker images with the usual Compose files. Transfer just the signed `private/android-release/Rangebook-3.apk` to the same relative path on the Compose host. In the project directory there, with the installation's Compose configuration selected, run

```sh
android/publish.sh 3
```

This verifies the transfer into the running container and atomically publishes the APK in the persistent data volume. It never copies signing keys. The highest build number is served at `/Rangebook.apk`. Future app releases need a higher `android:versionCode` and an updated `android:versionName` in `android/AndroidManifest.xml`. Build with the same key and publish with the new number. The app checks `/api/phone` on resume and when refreshing the status line. **Update** opens the latest download in a browser. Open it and confirm the update in Android. No uninstall or reconfiguration is needed. Website-only changes do not require a new APK.

## Checks

From the project root, run `python3 -m unittest discover -s tests` and, with Playwright and Chromium available, `node tests/browser-phone.cjs`. Use a throwaway server and a simulated camera for emulator tests. Check orientation with physical sensor rotation, save while disconnected, restore the connection, and confirm the profile gets one playable MP4 per trigger. The emulator cannot verify high-speed sensor support or real Square timing. Test those on the target hardware before relying on automatic capture.

Run `tests/android/run.sh` from the project root for synthetic 30, 120 and 240 fps buffers, short and long Square windows, manual capture, comparison alignment, frame stepping and aspect fitting.

With a throwaway server and mock coach, test a shared clip and course shot, a changed revision during confirmation, a cancelled preview, an expired ticket and a completed background comparison. Verify the other golfer’s history stays separate. Check paused portrait and landscape replays with letterboxing, expanded tracking, rotation and disabled tracking. Keep the camera running through all tabs, then verify the next saved clip and any active shared preview.
