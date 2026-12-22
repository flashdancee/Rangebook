# Rangebook mobile API

[Rangebook](../README.md) · [All guides](README.md)

In Studio mode, Android and the website use the same library. Phone mode stores practice data locally. GitHub update checks are independent of the Studio API. Paths below are relative to `/api/p/{golferId}/`. Use the trusted HTTPS origin, disable redirects, and include `X-Rangebook: local` on JSON POSTs. Golfer selection separates records within a trusted household. It does not authenticate a person.

## Saved swings

`GET swings` returns a library revision `rev`, a `coach` availability flag and a `swings` array ordered by newest capture. Each row represents one video link. Pending phone uploads appear after the studio commits them.

| Fields | Meaning |
| --- | --- |
| `key`, `id`, `number` | Opaque shot key valid for this revision, video ID and one-based session ordinal |
| `club`, `view`, `hand`, `source`, `date`, `time`, `added` | Capture metadata and epoch milliseconds. Missing text is empty |
| `course`, `hasData`, `shared` | Course protection, whether the shot has other data, and number of links including this link |
| `fps`, `size`, `analysis` | Frame rate when known, bytes and tracking state |
| `marks`, `impact`, `phases` | Three nullable saved times, saved or estimated impact, and up to four detected times in seconds |
| `monitor`, `reference`, `historyCount` | Optional readings, local reference flag and number of saved coaching results for the video |

`GET clips/{id}` accepts byte ranges. `GET analysis/{id}` returns status, the summary including aspect and phase estimates, and timestamped pose frames. Video playback is independent of tracking availability.

Send one selection in a `POST swings` request.

```json
{"rev":8,"action":"detach","keys":["opaque-key-from-listing"]}
```

- `detach` removes video links and timing while keeping shots. `delete` removes practice shots and their readings. A course shot in a delete request rejects the entire batch.
- Success returns the new listing. On HTTP 409, reload and require a fresh selection and confirmation. After a lost response, refresh before deciding whether to retry.
- The final link removes the studio video, tracking and any saved coaching involving that clip. Opaque capture IDs prevent offline phone retries from recreating deleted videos.

## Coaching

`GET coach/history` returns `reviews`, `jobs` and optional `progress` for this golfer. Reviews and jobs include `id`, `created` in epoch seconds, `focus`, `clips`, `club`, `view`, `provider` and `model`. Reviews contain plain `review` text. A job is `queued`, `running` or `failed` with a possible error. The local progress snapshot groups the latest five and previous five practice readings by club and hand, deduplicating monitor IDs. Snapshot speed is mph and axis is degrees. Raw monitor and preview speed is m/s.

`POST coach` with `op` set to `preview` accepts one or two saved links. Each entry in `clips` includes `id`, `key` and a nullable impact time. Optional hand, club and view overrides apply only to this request. The server filters these to known values. Pass an optional `focus` from the fixed list and an optional `previous` review ID chosen by the golfer.

Show the returned focus, six-frame JPEG sheets, offsets, launch readings, optional context, provider, model and billing mode before enabling confirmation. No review goes to a provider at this step. The preview ticket is single-use, scoped to this golfer and expires after three minutes.

```json
{"op":"confirm","confirmed":true,"ticket":"ticket-from-preview","background":true}
```

Use `POST coach` again only after explicit confirmation. The server returns `job`. Poll history until that ID appears in reviews or the job fails. Closing the app does not cancel a confirmed job. A server restart marks unfinished jobs as failed without sending them again.
