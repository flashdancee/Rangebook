# Training on Android and the web

Open **Train** on Android or **Training** on a laptop. Android 4.0 uses its own phone library by default. See [phone training, retention and sign-in](../android/README.md). The following shared-session instructions and HTTP API apply to Studio mode. Select the same golfer to use the phone as the Square and camera host with the laptop as a display. Connect Square to only one device. Keep the capture app in the foreground.

## First practice

1. Set a goal, how many days you can practice and the time available per day. Add one priority and a short swing thought if useful. Handicap and target handicap are optional context.
2. Start the nine-shot warm-up, a guided drill, a game or the 30-shot Combine. A golfer can have one open session. It survives closing the app or switching devices.
3. Select your actual club on the capture device before hitting. A suggested club never changes the hardware setting. Square and GSPro Companion practice readings count when saved to the practice library. Putts, course rounds and camera-only recordings do not advance training. Use manual entry for a known carry and distance left or right when a monitor is unavailable. Avoid entering a shot that is still uploading.
4. On the laptop, open **Replay station** while practicing. Choose every swing, every fifth swing, misses or manual playback. The station watches for newly saved videos and can replay captures from the phone. Android offers **Auto replay after upload** on Practice. Keep the camera screen active to use that option.
5. Finishing saves a result. Ending early keeps the shots and skips the leaderboard. Completed games and assessments share each golfer's best score with the household. Other users of the same installation can switch profiles.
6. For coaching, select a swing or pair and request an AI preview. The training checkbox starts unchecked. When selected, it includes the displayed goal, practice time, optional focus, cue, handicap values and up to three completed results with lateral summaries or skill scores. Previous advice is a separate choice. Review the exact text and stills before confirming. Changing included context requires a fresh preview. No model is needed for plans, scores, replay or games.

## Reading the results

- **Dispersion.** The horizontal axis is yards left or right of aim. The vertical axis is carry in yards. The dashed ellipse shows one standard deviation along the group's principal axes. It describes spread and has no guaranteed coverage. Launch-based locations use speed, launch angle, start direction, spin and spin-axis tilt in a simplified flight model. They assume a level landing area and still air. Roll is excluded. The launch monitor does not measure the landing spot. Keep the monitor aligned and compare similar setups. The illustrated flight path is approximate.
- **Bag.** The display uses the median of up to 30 recent stock shots per club. A club needs five shots to participate in gaps and suggested distances. Gaps below 7 yd and above 20 yd flag a possible retest. Short-shot challenges, warm-ups, assessments and partial wedge swings stay out of stock distances. Editing a club label keeps the slot's history. Some bag slots, including GW and hybrids, require manual scoring because the current direct Square selector has fewer club codes.
- **Wedges.** Choose PW, GW, SW or LW and a hip, shoulder, three-quarter or full backswing. Each calibration uses five shots with that club. A cell shows median carry and sample count across its calibration sessions, including partial sessions. Empty cells need data.
- **Video consistency on the web.** Pick at least three reference videos with matching club, handedness, view and stable framing. The current swing never counts as its own reference. Compare backswing to downswing time, maximum nose travel as a percentage of frame height and torso lean at setup. For each metric with three usable references, divide the absolute difference from its median by 0.8 tempo units, 8 percentage points or 20 degrees respectively. Cap each penalty at 1. The score is 100 times one minus the mean penalty. Two comparable metrics are required. This is a repeatability score. Verify automatic timing and keep framing consistent. Scores cover the latest 60 eligible clips plus older references.
- **Weekly plan.** The week starts Monday at 00:00 UTC. Your goal sets the first drill. The second uses the weakest section of a previous week's most recent Combine, or the weakest of five earlier completed sessions. Without results the second drill works on tempo. A plan with at least three days ends in a Combine for 30+ minute sessions or a short game for shorter sessions. A completed session checks off one matching slot. New results inform the following week.

## Rangebook Combine

Use the same setup and distance source when comparing attempts. The Combine is an in-app benchmark, separate from official handicaps.

| Shots | Task | Allowed miss in yards |
| --- | --- | --- |
| 1–9 | Three each to 40, 60 and 80 yd | 6, 7, 8 |
| 10–15 | Three each to 100 and 125 yd | 10, 12 |
| 16–24 | Three each to 150, 175 and 200 yd | 15, 18, 20 |
| 25–30 | Six drives carrying at least 180 yd | 15 either side |

For a pin, the miss is the straight-line distance from the target. For drives, use lateral distance and any carry shortfall. A drive counts as a hit only if it reaches the minimum and stays in the lane. Each shot earns up to 100 points, falling linearly to zero at three times the allowed miss. The overall score is the rounded mean of all 30 shot scores. Each section has its own mean. Only completed tests qualify for household bests. Removing a scored shot invalidates that result. Removing just the recording keeps the reading.

## Local API

Requests use the same origin under `/api/p/{golfer}/`. Send JSON with `X-Rangebook: local` on writes. Data stays in the existing SQLite volume. Start with `GET training`. A successful `POST training` returns the same snapshot structure.

| Request | Purpose |
| --- | --- |
| `GET training/pulse` | Check `seq` for changes, `latest` for the newest linked video and `rev` for the practice library revision. |
| `GET training` | Read profile, goals, clubs, lengths, bag, matrix, drill catalog, plan, active session, history, leaderboard, points and consistency scores. |
| `GET training?club=7I` | Return up to 300 newest points for that club. Unfiltered snapshots contain up to 300 points across clubs. History lists the last 30 nonempty sessions. |
| `POST training` | Send one action from the table below. Invalid settings return 400. A stale session or shot index returns 409. Refresh before retrying. |

| `op` | Fields |
| --- | --- |
| `profile` | `profile` object with one or more of `goal` from goals, `days` 1–7, `minutes` 10–90, `focus` and `cue` up to 100 characters each, `handicap` and `target` from −10 to 54 or null |
| `bag` or `removeClub` | `club` code. For `bag` include `label` up to 60 characters and `loft` from 0 to 75 or null |
| `reference` | `clip` ID and boolean `enabled` |
| `start` | `drill` ID from catalog. Custom drills accept `club` and `target` in yards. Wedges also take `length` from lengths |
| `manual` | `session` ID, zero-based `index` equal to the current count, unique `token` of 12–64 alphanumeric, dash or underscore characters, `club`, `carry` 0–450 and `side` −250 to 250, positive right |
| `end` | Current `session` ID |

A retry with the same manual token is safe. Session points run oldest first. Standalone points and results run newest first. Timestamps use Unix seconds except video `added` in milliseconds. New practice readings are scored once in the library transaction. Capture time must be at or after session start. Keep the clocks synchronized. Calibration requires the selected club. Nine windows requires launch and spin data.

A coaching preview accepts `useProfile: true` to request training context. Display the returned `training` text before confirming the preview ticket. A previous review ID is optional and independent.
