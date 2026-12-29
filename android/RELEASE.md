Install **Rangebook.apk** on Android 12 or newer. To upgrade from an earlier build, open **Settings → Backups & App Updates → Check GitHub for updates** (or open the APK and choose **Update**).

- **Locked High-Speed FPS Fix (`240` / `120 fps`):** Requires true locked high-speed Camera2 ranges (`[240, 240]` / `[120, 120]`) and rejects variable `[30, 240]` ranges that Samsung indoor Auto-Exposure silently throttles down to `60 fps`, while keeping `240 → 120 → 60 → 30` sort priority.
