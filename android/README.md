# Rangebook for Android

Android 12 or newer. The app uses Android's camera, H.264 encoder, MP4 muxer, Bluetooth stack and HTTPS client directly. There are no additional runtime downloads or Play Store dependencies.

## Practice

1. On the same trusted network, open your Rangebook HTTPS site, tap **Live → Android camera → Download APK**, open the download and approve installation. Android may ask for permission to install apps from your browser. Only install builds from your own server. Use **Studio** to check or change the server origin.
2. Select the golfer, club and view. Handedness comes from the golfer profile. Each profile uses the same access model as the website. Changing golfer during recording stops that recording session.
3. Choose **Lens & frame rate** before starting. The camera IDs are assigned by Android. Focal length helps distinguish lenses. The default favors a rear 120 fps mode if available. High-speed recording requires a compatible size, encoder, and fixed Camera2 high-speed rate. Try a lower setting if the combination fails to start.
4. Tap **Start camera** and allow camera access. Hold the device upright or sideways in its final position for the whole swing. The viewfinder displays an estimate from encoded timestamps. The files play at normal speed. Review at ¼× or ⅛× on the website. A frame step uses the clip's average interval, so dropped frames can affect stepping.
5. For a view from behind the phone, enable **Share preview**. On another screen, choose the same golfer and open **Live → Android camera**. The server keeps one JPEG in RAM for up to four seconds, replacing it about once per second. Anyone on the trusted installation can switch to that golfer. Turn sharing off after framing.
6. After **Ready**, use **Save swing** or either volume key just after a swing. For automatic capture, close other Square connections, tap **Connect Square**, allow Nearby devices access and choose your unit. Wait for Square to report ready. Keep the app in the foreground through the follow-through. Switching apps stops capture and Bluetooth. Connecting through the phone does not require GSPro.
7. Saved swings include roughly 3.5 seconds before the trigger plus the preceding keyframe, and about 1.4 seconds after. A short warm-up may have less footage. There is no audio. Phone storage holds unsent swings privately. Tap the status line to retry, or reopen the app on Wi-Fi. A retry keeps the original server and golfer. Clearing app data or uninstalling discards pending swings.
8. Use **Reload swings** in the preview dialog or refresh the website and open **Swings**. Finish edits before capturing on another device to avoid stale library conflicts. Local pose analysis samples up to 30 fps. The original clip and timing for the optional confirmed AI review retain higher precision.

Enable plenty of steady light for high frame rates. Rapid capture can increase heat and storage use. A 5.5-second clip at 24 Mb/s is about 16.5 MB. Only triggered clips upload. The app does not upload to an external analysis provider.

## Build and update

Use a JDK with `javac`, `jar` and `keytool`, Python 3, Bash, and the Android SDK with `platforms;android-36` and `build-tools;36.0.0`. Set `ANDROID_HOME` to the SDK root. From the repository root:

```sh
android/build.sh --init-key
RANGEBOOK_URL=https://rangebook.example.org android/build.sh
```

Run the first line **once per installation**. Protect and back up **both** files in `private/android-signing/` together outside the repository. Restoring that key allows Android to recognize future builds as updates. Never distribute it. The optional build URL is visible inside the APK. Omit it for builds that should prompt for a server. Only HTTPS with a certificate trusted by Android is supported.

Build the web image with the current source and deploy it with the usual Compose files. Transfer just the signed `private/android-release/Rangebook-1.apk` to the same relative path on the Compose host. In the project directory there, with the installation's Compose configuration selected, run

```sh
android/publish.sh 1
```

This verifies the transfer into the running container and atomically publishes the APK in the persistent data volume. It never copies signing keys. The highest build number is served at `/Rangebook.apk`. Future app releases need a higher `android:versionCode` and an updated `android:versionName` in `android/AndroidManifest.xml`. Build with the same key and publish with the new number. The app checks `/api/phone` on resume and when refreshing the status line. **Update** opens the latest download in a browser. Open it and confirm the update in Android. No uninstall or reconfiguration is needed. Website-only changes do not require a new APK.

## Checks

From the project root, run `python3 -m unittest discover -s tests` and, with Playwright and Chromium available, `node tests/browser-phone.cjs`. Use a throwaway server and a simulated camera for emulator tests. Check orientation with physical sensor rotation, save while disconnected, restore the connection, and confirm the profile gets one playable MP4 per trigger. The emulator cannot verify high-speed sensor support or real Square timing. Test those on the target hardware before relying on automatic capture.
