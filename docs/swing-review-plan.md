# Swing review improvements

Review checklist for Android 2.0, the website and the shared server. Use a temporary studio with synthetic recordings and a mock coaching provider. See the [mobile API](mobile-api.md) for request and response details.

Run `python3 -m unittest discover -s tests`, `node --test tests/*.test.js` and `tests/android/run.sh` from the project root. With Playwright, Chromium and FFmpeg installed, run `node tests/browser-replay.cjs`, `node tests/browser-phone.cjs` and `node tests/browser-square.cjs`. Physical camera rates and Bluetooth timing need a separate device check.

## 1. Keep the skeleton visible in fullscreen

**Web** — Test Swing review and Dashboard replay together. The video and pose canvas are siblings in `#stage` and `#miniStage`. The browser's video-only fullscreen control excludes the canvas. A Chromium check with a synthetic clip confirmed that requesting fullscreen on the containing element includes both.

- Make **Expand** the obvious control on each player. Expand the video, overlay and playback controls together. Suppress the native video-only shortcut where supported. Provide an expanded in-page view when element fullscreen is unavailable.
- Redraw the pose using the displayed video rectangle on resize, rotation and fullscreen changes, including while paused. Preserve playback position, speed, play/pause state and layer choices. Keep the skeleton toggle, scrubber and frame steps accessible in expanded review.
- **Android** — Use a single replay surface for the video and pose overlay. Expand that surface in place. Keep the live camera session and Square connection active.
- **Check** — Use portrait and landscape clips with side bars or letterboxing. Pause at impact, expand, rotate, step one frame, toggle the overlay and exit. Joints should stay on the golfer. Clips without tracking still play.

## 2. Remove an unwanted swing from Swings

**Web and Android** — Add a separate **⋯** menu per swing in the gallery. Opening it must not start playback. Give the menu an accessible label with the shot time. Keep the same actions in review.

| Selection | Expected behavior |
| --- | --- |
| Standalone practice video | **Delete swing** removes the individual entry and its video link. |
| Practice swing with launch data | Offer **Remove video only** to keep the numbers, or **Delete swing** to remove the practice shot and its readings from statistics. |
| Clip attached to a course shot | Offer **Remove video only** here. Preserve the course score and hole. |

For deletion, show the golfer, club, time and exact consequence before confirming. Make **Cancel** the safe default. Keep other shots, session notes and original files on the user's device. If a replay is shared, explain that other linked shots keep the video. After success, clear the old selection and update the gallery, log, comparisons, baselines, totals and storage. Return to the latest remaining swings or show an empty state.

**Server** — Use one profile-scoped mutation for both clients. Identify the specific shot independently of the clip, which may be paired more than once. Require a current library revision. A stale request must refresh without losing a newly uploaded shot. Apply the existing reference and pose cleanup rules in a transaction. A retry must not remove a neighboring swing or recreate a deleted capture. Keep Android uploads awaiting sync distinct from saved library shots.

**Check** — Test cancellation, two golfers, the last swing, one clip linked twice, a new shot arriving during confirmation, loss of Wi-Fi, duplicate requests and a pending AI preview. A removed swing must not be sent using an old preview ticket.

## 3. Coach for the next five shots and the next few sessions

**Shared coach** — Revise the existing training instructions in `coach/service.py`. Reuse the same instructions for web and Android. Keep the existing image safety, uncertainty, comparison and data handling rules. Preserve the preview and explicit confirmation before any external request.

### Coaching guidelines

> Coach a recreational golfer in everyday language. Keep the review under 130 words. Give one priority the golfer can remember at the ball. Use these three headings.
>
> **What I see** — Describe one specific observation and where to look in the swing. Mention a strength when supported. For two swings, compare the same phase and name the most useful visible difference.
>
> **Next five shots** — Give one simple cue, one drill and an observable success check. Explain any golf term you need.
>
> **Over the next few sessions** — Build on that same cue. Give one repeatable practice habit and one way to check progress against a reference swing or a group of shots.
>
> Respect the golfer's handedness, club, camera view and selected goal. Distinguish measured ball flight from your interpretation. A single swing cannot establish a recurring fault. If the evidence is unclear, say what is missing and how to improve the next recording. Never invent a diagnosis or a trend.

### Context and safeguards

- The preview can include six frames per swing, their timing, hand, club, view and selected launch readings. Older recordings may lack capture details. Leave unknown fields blank.
- Use capture-time hand, club and camera angle when available. Allow corrections in the preview. Omit unknowns. Keep the club and hand consistent with the selected swing even if the golfer later changes profile settings.
- Offer one optional focus choice, defaulting to **General improvement**. Other examples are **Contact**, **Direction**, **Balance** and **Tempo**. Show the selected goal and the actual outgoing data in the preview. Leave names, personal notes, credentials and unselected history out.
- Preserve the distinction between estimates and measurements. Avoid guessing exact contact, weight distribution, club path or face angle from still frames. Use familiar units when quoting readings.
- **Check** — Use synthetic left- and right-handed examples, missing launch numbers, poor visibility and a two-swing comparison. Confirm one actionable priority, separate immediate and longer-term advice, and no invented evidence. Verify cancel, expired preview and deleted swing with a mock provider.
