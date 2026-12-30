Install **Rangebook.apk** on Android 12 or newer. To upgrade from an earlier build, open **Settings → Backups & App Updates → Check GitHub for updates** (or open the APK and choose **Update**).

- **Club Speed Tracker Lighting & Precision Fix (`v6.4.2`):**
  - Allows overhead-lit half-moon golf balls (where top illumination makes the lit crescent wider than tall, up to `2.35:1` aspect) so the ball detector reliably locks on under bright bay spotlights.
  - Uses a 2-frame pre-impact span when 3 pre-impact orange-sticker frames are detected, halving single-frame jitter and avoiding tee-boundary clipping right at impact.
- **Includes all `v6.4.0`–`v6.4.1` features:** Pure-Java on-device `240 fps` Club Speed & Smash Tracker, instant GSPro PC Mode (`3.6s/3.0s` clips), Square Home Edition club-sticker support, full Swings detail metrics, LM chimes & volume rocker fix, and brand-agnostic lens labels.
