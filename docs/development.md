# Development and testing

[Rangebook](../README.md) · [All guides](README.md)

Run commands from the project root. Use synthetic recordings and disposable profiles. Keep local builds, keys, backups and real shot logs under the ignored `private/` directory. Check the staged diff before pushing.

## Project map

| Area | Start here |
| --- | --- |
| Android | [Build and test](../android/BUILD.md) · [Java sources](../android/src/com/rangebook/camera/) |
| Browser | [Web client](../web/) · [Studio server](../server.py) |
| Training | [Scoring](training.md) · [Training API](training-api.md) |
| Replay and coaching | [Mobile API](mobile-api.md) · [Replay checks](replay-checks.md) |
| Hardware | [Square connector](../connector/) · [Studio analysis worker](../engine/) |
| Visual design | [Links Almanac](concepts/links-almanac.png) · [Night Range](concepts/night-range.png) |

## Automated checks

Use Python 3, Node.js and Docker Compose. The browser integration checks also require Playwright, Chromium and FFmpeg.

```sh
node tests/lab.test.js
node tests/insights.test.js
node tests/square.test.js
python3 -m unittest discover -s tests
docker compose config -q
docker compose -f compose.yaml -f compose.ai.yaml config -q
```

Run the Android-only checks in the [build guide](../android/BUILD.md#checks). For browser integration tests, use an isolated local machine with free loopback ports.

```sh
node tests/browser-training.cjs
node tests/browser-replay.cjs
node tests/browser-phone.cjs
node tests/browser-square.cjs
```

## Portable reports

For a local, standalone report from a GSPro export, pass the CSV path as an argument.

```sh
node report.js /path/to/PlayerShots.csv
```

The report command writes to `private/` and replaces the previous report with the same basename. Treat the generated HTML as personal data.

The portable HTML version keeps clips and marks in memory. Practice records use browser storage and can be lost if site data is cleared. A self-contained report embeds selected shot fields, omitting shot identifiers. It is separate from the live Docker library. Use Docker for persistent webcam clips and network feeds.
