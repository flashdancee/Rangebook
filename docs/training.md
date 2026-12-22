# Training and scoring

[Rangebook](../README.md) · [All guides](README.md)

Open **Train** on [Android](../android/README.md) or **Training** in [Studio](studio.md). Practice results stay in the library you select. Connect Square to one device at a time.

## Try a 15-shot iron session

1. In **Today → Profile**, choose **Iron consistency** and set the time available this week.
2. Open **Drills** and start **Iron consistency**. Select the club you actually have in hand, even if the drill suggests another.
3. Hit the first group as you normally would. Work on one change in the middle group, then repeat the first test. Keep the target and camera position the same.
4. Check **History** for the result. In **Stats → Dispersion**, select the same club to see where the balls finished relative to the aim line.

A golfer can have one active session per library. You can close the app and return later. Ending early keeps the shots but skips the leaderboard. Completed games and assessments share each golfer's best score with other profiles in the same library.

## What counts as a shot

- Square readings count automatically. In Studio, GSPro Companion practice readings also count.
- Without a monitor, choose **Add shot** and enter known carry and distance left or right. Wait for any queued recording before adding a shot manually.
- Video alone, putts and course rounds do not advance training. **Nine windows** requires a monitor.
- To watch each swing on the phone, turn on **Auto replay after saving** in Practice. In Studio, **Replay station** on the laptop can show every swing, every fifth swing, misses or manual playback. Keep the capture app open.

## Read your results

### Dispersion and consistency

The chart shows carry vertically and distance left or right of aim horizontally, both in yards. The dashed ellipse summarizes the spread along the group's two principal axes. Its outline represents one standard deviation along each axis. It cannot predict where an individual shot will land.

Square measures launch conditions. Rangebook estimates the landing from speed, launch angle, start direction, spin and spin axis. It assumes a level landing area and still air, and excludes roll. Keep the monitor aligned and compare like setups.

On Android, **Consistency** compares the latest five shots with the preceding five under comparable conditions. Look at the typical distance from the middle of each group. A tight group well right of the target tells you something different from a large group centered on the target.

### Club gapping

The display uses the median of up to 30 recent stock shots per club. A club needs five shots to participate in gaps and suggested distances. Gaps below 7 yd and above 20 yd flag a possible retest. Short-shot challenges, warm-ups, assessments and partial wedge swings stay out of stock distances. Editing a club label keeps the slot's history. Some bag slots, including GW and hybrids, require manual scoring because the current direct Square selector has fewer club codes.

### Wedge matrix

Choose PW, GW, SW or LW and a hip, shoulder, three-quarter or full backswing. Each calibration uses five shots with that club. A cell shows median carry and sample count across its calibration sessions, including partial sessions. Empty cells need data.

### Weekly plan

The week starts Monday at 00:00 UTC. Your goal sets the first drill. The second uses the weakest section of a previous week's most recent Combine, or the weakest of five earlier completed sessions. Without results the second drill works on tempo. A plan with at least three days ends in a Combine for 30+ minute sessions or a short game for shorter sessions. A completed session checks off one matching slot. New results inform the following week.

### Video consistency in Studio

Pick at least three reference videos with matching club, handedness, view and stable framing. The current swing never counts as its own reference. Compare backswing to downswing time, maximum nose travel as a percentage of frame height and torso lean at setup. For each metric with three usable references, divide the absolute difference from its median by 0.8 tempo units, 8 percentage points or 20 degrees respectively. Cap each penalty at 1. The score is 100 times one minus the mean penalty. Two comparable metrics are required. This is a repeatability score. Verify automatic timing and keep framing consistent. Scores cover the latest 60 eligible clips plus older references.

## Rangebook Combine

Use the same setup and distance source when comparing attempts. The Combine is an in-app benchmark, separate from official handicaps.

| Shots | Task | Allowed miss in yards |
| --- | --- | --- |
| 1–9 | Three each to 40, 60 and 80 yd | 6, 7, 8 |
| 10–15 | Three each to 100 and 125 yd | 10, 12 |
| 16–24 | Three each to 150, 175 and 200 yd | 15, 18, 20 |
| 25–30 | Six drives carrying at least 180 yd | 15 either side |

For a pin, the miss is the straight-line distance from the target. For drives, use lateral distance and any carry shortfall. A drive counts as a hit only if it reaches the minimum and stays in the lane. Each shot earns up to 100 points, falling linearly to zero at three times the allowed miss. The overall score is the rounded mean of all 30 shot scores. Each section has its own mean. Only completed tests qualify for household bests. Removing a scored shot invalidates that result. Removing just the recording keeps the reading.

## Optional coaching context

When previewing a swing, you can include your goal, practice time, focus, swing cue, handicap values and up to three completed results. Previous advice is a separate choice. Review the exact text and stills before confirming. Changing context requires a fresh preview.

See [Android coaching](../android/README.md#optional-chatgpt-review) or [Studio coaching](studio-ai.md). Plans, scoring, games and replay work without an AI account.
