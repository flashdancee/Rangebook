# Square Home Edition & Omni (Android Bluetooth)

[Rangebook](../README.md) · [All guides](README.md)

Rangebook connects directly to your **Square Home Edition** or **Square Omni** launch monitor over Android Bluetooth Low Energy (BLE). No PC, Docker host, or GSPro bridge is required.

## Connecting & 1-Tap Reconnect

1. Turn on your Square launch monitor and close any other Square apps on your phone.
2. Open **Settings → Connectivity** (or tap the **○ Square** status pill in the top bar) and tap **Connect Square launch monitor**.
3. Rangebook remembers your paired Square monitor's BLE address. On future sessions, tap **Reconnect** for instant 1-tap pairing without scanning, or choose **Scan for a different monitor** to pair another unit.
4. **Stays connected:** Switching golfer profiles (including RH ↔ LH changes), stopping/starting the camera, or briefly switching apps keeps Square connected. Rangebook automatically sends the updated club and handedness over BLE (`0x82`).

## Supported Clubs

Rangebook supports all 15 Square clubs:
Driver (`DR`), 3 Wood (`3W`), 5 Wood (`5W`), 7 Wood (`7W`), 4 Iron (`4I`) through 9 Iron (`9I`), Pitching Wedge (`PW`), Gap Wedge (`GW`), Sand Wedge (`SW`), Lob Wedge (`LW`), and Putter (`PT`).

## Ball Metrics, Club Stickers & Battery

- **Ball launch data:** Decodes ball speed (m/s → mph), vertical launch angle (VLA), horizontal launch angle (HLA), total spin, backspin, sidespin, and spin axis, and computes estimated carry and offline landing coordinates.
- **Club-sticker advanced delivery (`0x87` → `11 07`):** When Square club-tracking stickers are attached, Rangebook automatically requests and stores **Club Path**, **Face Angle**, **Face-to-Path**, **Attack Angle (AoA)**, **Dynamic Loft**, **Club Speed**, and **Smash Factor**.
  - View per-shot club delivery inside **Swing Replay** (tapping any shot in Swings, Coach, or Dispersion).
  - Track 5-shot rolling **Club Delivery** trends under **Train → Stats → Consistency**.
  - Forward all measured ball + club metrics automatically into **AI Coach** analysis.
- **Battery telemetry (`0x91`):** Displays live Square battery percentage inside **Settings → Connectivity** and highlights the top **● Square** pill in amber when battery drops to 20% or below.
