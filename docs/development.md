# Development and testing

[Rangebook](../README.md) · [Android setup](../android/README.md) · [Build and release](../android/BUILD.md)

Rangebook is a standalone, zero-Gradle Android application written in Java 11 against Android SDK 36. Keep local builds, signing keys, backups and real shot logs under the ignored `private/` directory.

## Project map

| Area | Start here |
| --- | --- |
| Android app | [Build and test](../android/BUILD.md) · [Java sources](../android/src/com/rangebook/camera/) |
| Training | [Scoring](training.md) |
| Replay | [Replay checks](replay-checks.md) |
| Hardware | [Square Home Edition](square.md) |
| Visual design | [Links Almanac](concepts/links-almanac.png) · [Night Range](concepts/night-range.png) |

## Automated checks

Run fast pure-JVM checks for the capture ring buffer, replay math, drawing overlays, Google Drive config, coaching physics, and training math:

```sh
bash tests/android/run.sh
```

Build and sign the Android APK:

```sh
bash android/build.sh
```

With an isolated Android emulator selected by `ANDROID_SERIAL`, `adb` on PATH, FFmpeg, and a configured SDK, run the end-to-end instrumentation suite:

```sh
bash tests/android/phone.sh
```
