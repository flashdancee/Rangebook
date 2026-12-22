# Build and release Rangebook for Android

[Phone guide](README.md) · [Development and testing](../docs/development.md)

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

## ChatGPT connection

The [OpenAI local-client sign-in flow](https://developers.openai.com/siwc/token-sharing-open-source/sign-in) uses the system browser, PKCE and a temporary loopback listener. Rangebook verifies the ID token and checks plan access. Android Keystore protects credentials. The app uses the account model catalog and [streaming Responses API](https://developers.openai.com/siwc/token-sharing-open-source/models-and-inference) with storage disabled. Availability depends on OpenAI and the account. Phone sign-in is independent of the existing Studio provider. Review [eligibility](https://developers.openai.com/siwc/token-sharing-open-source) before commercial distribution.
