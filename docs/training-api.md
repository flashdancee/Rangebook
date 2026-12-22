# Studio training API

[Rangebook](../README.md) · [All guides](README.md)

Use the [training guide](training.md) for scoring and practice examples. This interface applies to clients connected to Studio.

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
