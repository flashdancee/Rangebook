# Rangebook for Android

Android 12 or newer. The app uses Android's camera, H.264 encoder, MP4 muxer, Bluetooth stack and HTTPS client directly. There are no additional runtime downloads or Play Store dependencies.

## Practice

1. On the same trusted network, open your Rangebook HTTPS dashboard, tap **Download Android app**, open the download and approve installation. Android may ask for permission to install apps from your browser. Only install builds from your own server. Use **Studio** to check or change the server origin.
2. Select the golfer, club and view. Handedness comes from the golfer profile. Each profile uses the same access model as the website. Changing golfer during recording stops that recording session.
3. Choose **Lens & frame rate** before starting. The camera IDs are assigned by Android. Focal length helps distinguish lenses. The default favors a rear 120 fps mode if available. High-speed recording requires a compatible size, encoder, and fixed Camera2 high-speed rate. Try a lower setting if the combination fails to start.
4. Tap **Start camera** and allow camera access. Hold the device upright or sideways in its final position for the whole swing. The viewfinder displays an estimate from encoded timestamps. The files play at normal speed. Review at ¼× or ⅛× on the website. A frame step uses the clip's average interval, so dropped frames can affect stepping.
5. For a view from behind the phone, enable **Share preview**. On another screen, choose the same golfer and open **Live → Android camera**. The server keeps one JPEG in RAM for up to four seconds, replacing it about once per second. Anyone on the trusted installation can switch to that golfer. Turn sharing off after framing.
6. For hands-free saving, close other Square connections, tap **Connect Square**, allow Nearby devices access and choose your unit. Wait for the camera to say **Ready** and the monitor to say **Square ready**. When **Square auto-save on** appears, each reported shot triggers a clip. The app disables the manual button and volume shortcuts while connected. A rehearsal without a Square reading needs camera-only mode. In that mode use **Save manually** or a volume key soon after the swing.
7. Leave the app open through the ten-second countdown. Another Square reading during that time can start its own clip. Each recording includes ten seconds before and after the trigger, plus a short allowance for the preceding keyframe and Square processing. Hitting during warm-up or leaving the app early can shorten a clip. **Stop camera** during the countdown waits for the last save. **Stop now** ends it early. Audio is never recorded.
8. Phone storage holds unsent swings privately. Tap the status line to retry, or reopen the app on Wi-Fi. A retry keeps the original server and golfer. Clearing app data or uninstalling discards pending swings.
9. Use **Reload swings** or refresh the website and open **Swings**. The dashboard starts replay before the swing and the frame strip lets you jump to impact. Square and manual captures have distinct labels. Finish edits before capturing on another device to avoid stale library conflicts. Local pose analysis samples up to 30 fps. The original clip and timing for the optional confirmed AI review retain higher precision.

Enable plenty of steady light for high frame rates. Rapid capture can increase heat and storage use. A 21-second clip at 31 Mb/s is about 81 MB. Only triggered clips upload. The app does not upload to an external analysis provider.

## Build and update

Use a JDK with `javac`, `jar` and `keytool`, Python 3, Bash, and the Android SDK with `platforms;android-36` and `build-tools;36.0.0`. Set `ANDROID_HOME` to the SDK root. From the repository root:

```sh
android/build.sh --init-key
RANGEBOOK_URL=https://rangebook.example.org android/build.sh
```

Run the first line **once per installation**. Protect and back up **both** files in `private/android-signing/` together outside the repository. Restoring that key allows Android to recognize future builds as updates. Never distribute it. The optional build URL is visible inside the APK. Omit it for builds that should prompt for a server. Only HTTPS with a certificate trusted by Android is supported.

Deploy the current web and pose worker images with the usual Compose files. Transfer just the signed `private/android-release/Rangebook-2.apk` to the same relative path on the Compose host. In the project directory there, with the installation's Compose configuration selected, run

```sh
android/publish.sh 2
```

This verifies the transfer into the running container and atomically publishes the APK in the persistent data volume. It never copies signing keys. The highest build number is served at `/Rangebook.apk`. Future app releases need a higher `android:versionCode` and an updated `android:versionName` in `android/AndroidManifest.xml`. Build with the same key and publish with the new number. The app checks `/api/phone` on resume and when refreshing the status line. **Update** opens the latest download in a browser. Open it and confirm the update in Android. No uninstall or reconfiguration is needed. Website-only changes do not require a new APK.

## Checks

From the project root, run `python3 -m unittest discover -s tests` and, with Playwright and Chromium available, `node tests/browser-phone.cjs`. Use a throwaway server and a simulated camera for emulator tests. Check orientation with physical sensor rotation, save while disconnected, restore the connection, and confirm the profile gets one playable MP4 per trigger. The emulator cannot verify high-speed sensor support or real Square timing. Test those on the target hardware before relying on automatic capture.

To test the rolling buffer on a workstation with synthetic 30, 120 and 240 fps streams, run from the repository root

```sh
javac --release 11 -d private/android/buffer-test android/src/com/rangebook/camera/SwingBuffer.java tests/SwingBufferTest.java
java -ea -Xmx192m -cp private/android/buffer-test com.rangebook.camera.SwingBufferTest
```
