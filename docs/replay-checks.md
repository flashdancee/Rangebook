# Swing review test checklist

[Rangebook](../README.md) · [All guides](README.md)

Use a test profile with synthetic recordings and a mock coaching provider. Start with the [automated checks](development.md#automated-checks). Verify camera frame rates and Bluetooth timing separately on a physical device.

## Expand and compare

- On Android, play a portrait clip and a landscape clip, expand each and try frame stepping. Check that the camera and Square session remain active. Mark each impact and verify that synchronized playback lines up the selected moments.
- On the web, expand a tracked clip from Dashboard and Swing review. The video and pose canvas should stay together. Pause at impact, rotate the display and toggle the overlay. Check that a clip without tracking plays too.
- In phone mode, verify playback without an internet connection. In Studio mode, check the [mobile API](mobile-api.md) for range requests and stale library revisions.

## Remove an unwanted swing from Swings

Open the **•••** menu on a gallery entry. Verify that opening it leaves playback paused. Repeat from the replay screen.

| Selection | Expected behavior |
| --- | --- |
| Standalone practice video | **Delete swing** removes the individual entry and its video link. |
| Practice swing with launch data | Offer **Remove video only** to keep the numbers, or **Delete swing** to remove the practice shot and its readings from statistics. |
| Clip attached to a course shot | Offer **Remove video only** here. Preserve the course score and hole. |

For deletion, show the golfer, club, time and exact consequence before confirming. Make **Cancel** the safe default. Keep other shots, session notes and original files on the user's device. If a replay is shared, explain that other linked shots keep the video. After success, clear the old selection and update the gallery, log, comparisons, baselines, totals and storage. Return to the latest remaining swings or show an empty state.

**Server** — Use one profile-scoped mutation for both clients. Identify the specific shot independently of the clip, which may be paired more than once. Require a current library revision. A stale request must refresh without losing a newly uploaded shot. Apply the existing reference and pose cleanup rules in a transaction. A retry must not remove a neighboring swing or recreate a deleted capture. Keep Android uploads awaiting sync distinct from saved library shots.

**Check** — Test cancellation, two golfers, the last swing, one clip linked twice, a new shot arriving during confirmation, loss of Wi-Fi, duplicate requests and a pending AI preview. A removed swing must not be sent using an old preview ticket.

## Coach for the next five shots and the next few sessions

Review [Studio coaching](../coach/service.py) and the [phone coach](../android/src/com/rangebook/camera/PhoneCoach.java). Keep the existing image safety, uncertainty, comparison and data handling rules. Preserve the preview and explicit confirmation before any external request.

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
