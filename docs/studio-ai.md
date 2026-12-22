# Optional AI coaching in Studio

[Rangebook](../README.md) · [All guides](README.md)

These settings apply to the server. For an independent phone account, see [ChatGPT on Android](../android/README.md#optional-chatgpt-review). Run Compose commands from the project root.

The default configuration makes no external AI calls. Pick one override per installation. The [Compose settings example](../.env.example) contains only configuration names and placeholders. Keep your own credentials outside the checkout. Anyone on your trusted network who can open Rangebook can select profiles and use the configured AI account. Keep the site private.

| Review account | Compose override | Setup |
| --- | --- | --- |
| Local analysis only | `compose.ai.yaml` | No external sign-in |
| Shared dashboard connection | `compose.coach.yaml` | Sign in with ChatGPT for Codex, or connect a Claude API key |
| Anthropic Claude API | `compose.api.yaml` | `RANGEBOOK_AI_PROVIDER=claude` and key file |
| OpenAI Responses API | `compose.api.yaml` | `RANGEBOOK_AI_PROVIDER=openai` and key file |

Both AI overrides work with or without `compose.ai.yaml`. Never combine the two AI account overrides. Only use your own provider account. Switching providers requires a new preview. To manage the whole deployment with `docker compose`, set `COMPOSE_FILE` in an ignored `.env` file. On Linux, append the desired override to your existing colon-separated list.

## Dashboard sign-in and owner pairing

With `compose.coach.yaml` enabled, **Dashboard → AI account** shows the connection status to everyone in the installation. The button shows the active provider once connected. One owner browser can manage the shared account. Switching golfer profiles does not change who owns that browser. Use trusted HTTPS for the dashboard, or localhost with the local-only configuration.

1. On the server, run `docker compose exec rangebook python owner.py` in the project directory. If you use explicit Compose overrides, include the same `-f` arguments you used to start Rangebook.
2. In a browser only you control, open the dashboard account panel and enter the one-time code. Never post it in chat or Git. The code expires after ten minutes. Pairing a different browser revokes the previous one. The secure HTTP-only owner cookie lasts 30 days. Rangebook stores only hashes of the pairing and owner tokens.
3. Choose **Sign in with ChatGPT**, then open the official OpenAI link and use the device code there. Leave the dialog open while completing login. Alternatively, **Connect Claude API** verifies a developer API key against the configured model. It uses [Anthropic API billing](https://platform.claude.com/docs/en/api/authentication). A Claude.ai subscription login does not supply API credentials for this integration. Dashboard credentials persist only in the private review account volume. The web server forwards submissions to the local service without storing the key in the golfer library.
4. To change the shared connection, select **Disconnect shared account** and confirm. This removes the stored login or dashboard key and invalidates pending review previews. To unpair your browser without disconnecting AI, use **Remove owner access from this browser**. Pair from the server again to recover owner access.

Anyone using the paired browser can administer the installation's AI connection. Never pair a shared simulator kiosk. Protect the Docker host, server terminal, private network between the proxy and app, and credential volume. The optional `compose.api.yaml` configuration uses a Docker-managed secret instead and disables dashboard account changes.

## Codex subscription from the terminal

The normal app, including comparison and the local worker, works without Codex. To enable on-demand review on Linux x86-64, append `compose.coach.yaml` to the active Compose file list. Keep all your other overrides. For a fresh local deployment run the following from the project directory.

```sh
docker compose -f compose.yaml -f compose.coach.yaml up -d --build --wait
docker compose -f compose.yaml -f compose.coach.yaml exec coach codex login --device-auth
```

Use [OpenAI device sign-in](https://developers.openai.com/codex/auth) on a private terminal. If the Compose file list is set in `.env`, omit the explicit `-f` flags. Disconnect an existing Claude account from the dashboard before signing in from a terminal. Check with `docker compose exec coach codex login status` or disconnect with `docker compose exec coach codex logout`. The isolated service keeps its own sign-in in the `codex-account` volume. A Claude key entered through the dashboard also uses this volume while connected. Keep it out of exports and source control. It has outbound connectivity, no published port and no library mount. The web server can reach only the review socket. When an HTTPS host is configured, the review endpoint requires the proxy.

## Claude or OpenAI API

Use a dedicated provider API key with your own billing and spend limits. The API container has no Codex binary, login volume or library mount. The Claude adapter uses the [Anthropic Messages API with image inputs](https://platform.claude.com/docs/en/build-with-claude/vision) and Claude Haiku 5.5. The OpenAI adapter uses [Responses](https://developers.openai.com/api/reference/resources/responses/methods/create) with GPT-6.2 Sol, low reasoning effort and `store=false`. Only the selected provider receives the confirmed request. There is no automatic fallback.

Save the key alone on one line in a private file outside the checkout. In rootful Linux Docker the review process runs as UID 10001. Grant that UID read access to this file only. The following Bash example uses a private parent directory and an interactive prompt that keeps the key out of command history. Use a new filename for each provider.

```bash
install -d -m 700 "$HOME/.config/rangebook"
keyfile="$HOME/.config/rangebook/claude_api_key"
read -rsp 'Provider API key ' key
printf '\n'
(umask 077 && set -o noclobber && printf '%s\n' "$key" > "$keyfile")
unset key
sudo chown 10001:10001 "$keyfile"
sudo chmod 400 "$keyfile"
export RANGEBOOK_AI_PROVIDER=claude
export RANGEBOOK_AI_KEY_FILE="$keyfile"
docker compose -f compose.yaml -f compose.api.yaml up -d --build --wait
```

For OpenAI use `openai` and a separate key file. You can put the provider name and absolute file path in `.env`. [Compose secrets](https://docs.docker.com/compose/how-tos/use-secrets/) expose the file at `/run/secrets/review_api_key` inside the review service. Never put the key value in the YAML, Git, build arguments or environment. The Claude and OpenAI API adapters limit responses to 750 and 1,200 tokens respectively. The API tests use mock responses.

## Review a swing

1. Open a saved swing in Practice and click **Analyse swing with AI**, or align two saved clips and click **Compare with AI**. Temporary reference files stay in the browser and cannot be sent. Use a clip between 0.65 and 120 seconds.
2. Select a focus and check the club, hand and camera angle. Optionally select a previous review or include the displayed training profile and recent results. Leave identifying details out of your training focus and swing cue. Review the six stills per swing, the listed readings and any included advice. Preview generation runs locally. Without an impact estimate it samples the whole clip. Check framing and get permission from everyone pictured. Close the preview to cancel. Previews expire after three minutes.
3. **Send to …** confirms one request to the displayed provider and model. It consumes subscription usage or incurs an API charge. The service sends the displayed contact sheets, readings, relative frame times, focus, explicitly selected previous feedback or training details and coaching instructions. The full clip, audio, golfer name fields, personal notes and library identifiers are excluded. Visible bystanders, signs and identifying details in the stills are visible to the model. The studio queues the confirmed request. Close the dialog or continue practice. Find the saved result under **Swings → Coaching history** on the web or **Coach** on Android. A server restart interrupts unfinished reviews. Check status before retrying.

The review asks for one visible observation, a drill for the next five shots and a check for the next few sessions. Compare a saved review with a newer matching swing when available. The practice snapshot uses local medians for ball speed and spin axis from the latest five and previous five readings with the same club and hand. The snapshot stays local.

In subscription mode the service uses an ephemeral [Codex CLI](https://developers.openai.com/codex/cli/reference) session with `gpt-6.2-sol` at low reasoning effort. All providers use one request at a time and default to 12 attempts per rolling hour across the household. Set `RANGEBOOK_AI_HOURLY_LIMIT` to an integer from 1 to 500 to adjust it. The counter resets on service restart. This is a request limit, not a token cap. Account limits and data settings apply. Closing an already submitted review does not restore usage.
