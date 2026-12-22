# Square Home Edition, Windows and GSPro

[Rangebook](../README.md) · [All guides](README.md)

For direct Android capture, use [Connect Square on the phone](../android/README.md#record-a-swing). No PC or GSPro is needed.

For Studio, choose one connection method. Close the other Square apps first. See [network setup](network.md) before accessing Studio from another machine.

| Choose under Live | Connections |
| --- | --- |
| Camera only | Manual save or optional sound trigger, no Bluetooth |
| Square · Browser Bluetooth | Direct Square HE connection in a supported secure browser |
| Square · Connector | Square HE via the Windows package or standalone Python connector |
| GSPro Companion | One Square BLE connection, local journal and GSPro Open Connect v1 over TCP |

## Windows simulator on a trusted LAN

Open the server address on port 8787 directly for profiles, uploaded videos, analysis, the journal and replay. The server can also capture a configured network camera. The browser on a plain HTTP LAN address cannot directly use the PC's webcam. The Windows package connects that computer's Bluetooth radio to Square and opens the app on [localhost](http://127.0.0.1:8787/), which meets [browser camera requirements](https://developer.mozilla.org/en-US/docs/Web/API/MediaDevices/getUserMedia).

### Standalone practice

1. On the Windows x64 simulator PC, select **Download for Windows x64** from the dashboard. Choose **Extract All** once. The ZIP includes the Python runtime, Bleak and its Windows dependencies. The simulator PC needs no separate Python installation, package downloads, SSH or GSPro.
2. Enable Bluetooth, turn on Square and close any other Square clients. Open **Start Rangebook.cmd** in the extracted folder. Minimize the connector window and leave it running. You can bookmark the local address while it's running. Opening the same script a second time reopens the dashboard.
3. Confirm your golfer and choose **Live**. The Windows connection defaults to **Square · Connector**. Pick the club, hand and camera, or select **Shot data only**. Press **Start session** and wait for **Ready**. When using a camera, allow seven seconds for the buffer. Keep the tab visible.
4. Hit one shot. Confirm the readings and, with a camera, check the replay. Stop the session before closing the windows. The server stores the shots and videos. There is no simulator socket in Square practice.

**Optional GSPro mode** — Start GSPro with **Open API** selected, leave SQG GSPro Connect closed and select **Live → GSPro Companion**. This mode also forwards shots to the game.

## Square Home Edition and GSPro Companion

The [standalone connector](../connector/rangebook_connector.py) runs on the Bluetooth-equipped PC by the hitting area. Only that PC needs Bluetooth. Rangebook and its CPU worker can run on a separate Docker host. The Windows LAN launcher above already runs this connector. If using the default loopback deployment remotely, first open the SSH tunnel described below on the simulator PC. Both the browser and the connector use the forwarded loopback address.

### Manual connector setup for other installations

Skip this section when using the Windows package.

1. Power up Square. Close Square Golf, SQG GSPro Connect, the previous simulator bridge and any other app controlling the device. Companion acts as the Open Connect client itself. You still need a working GSPro installation and entitlement to play. For Companion, start GSPro, sign in and select **Open API**. See [Square's vendor workflow](https://squaregolf.com/pages/software-3ps-gspro) for the standard alternative with SQG.
2. Select **Live → Square · Connector** or **GSPro Companion → Set up connector**. Download the Python file from Rangebook or use the copy in this repository. With Python 3.11+ installed, run these commands in its folder. On Windows, `py` can replace `python`. On Linux, use a virtual environment.

```sh
python -m pip install bleak==2.0.0
python rangebook_connector.py
```

3. Keep the connector terminal open. It waits for Rangebook to start a session before scanning. The defaults are Rangebook on 127.0.0.1 port 8787 and GSPro on 127.0.0.1 port 921. Optional flags are `--address` for a specific Square Bluetooth device, `--port` for the Rangebook end of the tunnel and `--gspro-port` for a different local GSPro endpoint.
4. Check the golfer, club, handedness and camera view. Choose the webcam, network camera or **Shot data only**. Press **Start session**. Let the buffer fill for seven seconds. Check Square shows **Ready** and, in Companion, wait for GSPro to respond. Recognized GSPro club and handedness messages update the device. Check the selection before hitting, especially after changing clubs or switching players. Supported clubs are driver, 3/5/7 wood, 4–9 iron, pitching/sand/lob wedge and putter. For unsupported selections, set a supported club manually.
5. Hit one shot and wait for Ready again. With a camera, the shot triggers a recording after the follow-through. The microphone trigger is disabled in monitor mode. Practice shows the latest swing and plays a muted half-speed replay. The setup button reopens the camera preview without interrupting capture. The launch values also appear in the journal. Without video you can still log shots and attach footage later.
6. Keep Rangebook visible. If playing GSPro, a second display works well. Hiding its tab stops capture and ends the control session. Select **Stop session** on the session bar to release the monitor. If browser polling stops, the server expires the session after 12 seconds. Stop the connector with Ctrl+C when finished.

### Data and validation

The adapter decodes Square HE ball speed in metres per second, vertical and horizontal launch, spin, spin axis, backspin and sidespin from Bluetooth notifications. The dashboard converts speed to mph. Square putts keep missing spin in the journal. The [GSPro Open Connect v1](https://gsprogolf.com/GSProConnectV1.html) message carries numeric zeros for missing putt spin. The connection does not return actual carry or offline results. Practice displays an estimate of airborne distance only. Reviewed live shots use ball speed and launch angle in correlations, grouped by source, club, handedness and camera view.

**Sent to GSPro** means written to the socket. It does not confirm the game accepted a stroke. Connectivity and errors appear separately. If GSPro is offline, the connector keeps logging for Rangebook and retries the connection. It never resends a previously hit ball to the simulator. During a short web outage the connector holds unsaved shots in memory. Keep the terminal running until it reconnects. The server holds received shots in SQLite until the corresponding journal save succeeds. Use **Recover unsaved shots** in Live to pick up interrupted saves. Older readings skip automatic camera matching.

The connector was tested using simulated Square notifications, a virtual camera, and a local mock GSPro server. Verify ball speed, spin signs, putts, club switching and one-stroke delivery in a GSPro practice session with the actual device. This is an independent integration. No Square hardware, GSPro instance or Proxmox host is configured by installing the Docker app.
