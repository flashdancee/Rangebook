"""Rangebook • local Square HE / optional GSPro Open Connect v1 companion.

Run on the simulator PC with Python 3.11+ and bleak==2.0.0 installed.
This standalone file talks only to loopback and the selected BLE device.
Wire fields follow the owner's GolfSim_Software/bridge/square_bridge.py.
"""
import argparse
import asyncio
import codecs
import contextlib
import http.client
import json
import struct
import time
import uuid
from collections import deque

COMMAND = "86602101-6b7e-439a-bdd1-489a3213e9bb"
NOTIFY = "86602102-6b7e-439a-bdd1-489a3213e9bb"
CLUBS = {"DR": (2, 4), "PT": (1, 7), "PW": (10, 6), "LW": (11, 6), "SW": (12, 6)}
CLUBS.update({f"{n}W": (n, 5) for n in (3, 5, 7)})
CLUBS.update({f"{n}I": (n, 6) for n in range(4, 10)})


def decode(data):
    if len(data) < 9 or data[:2] != b"\x11\x02":
        return None
    marker = data[2]
    speed, vla, hla = struct.unpack_from("<hhh", data, 3)
    if not (0 < speed <= 11000 and abs(vla) <= 9000 and abs(hla) <= 9000):
        return None
    shot = dict(speed=speed / 100, vla=vla / 100, hla=hla / 100)
    if marker == 0x13 and speed <= 1500:
        return dict(shot, kind="putt")
    if marker == 0x37 and len(data) >= 17:
        spin, axis, back, side = struct.unpack_from("<hhhh", data, 9)
        if 0 <= spin <= 20000 and abs(axis) <= 18000:
            return dict(shot, kind="full", spin=spin, axis=-axis / 100, back=back, side=side)
    return None


def gs_club(name):
    key = str(name).upper()
    if len(key) == 2 and key[0] in "IW" and key[1].isdigit():
        key = key[::-1]
    return key if key in CLUBS else None


def packet(number, ready, shot=None):
    # Open Connect v1 requires numeric spin fields. Square putts omit spin.
    ball = {}
    if shot:
        ball = dict(Speed=round(shot["speed"] / .44704, 3), VLA=shot["vla"],
                    HLA=shot["hla"], TotalSpin=shot.get("spin", 0), SpinAxis=shot.get("axis", 0))
        if shot["kind"] == "full":
            ball.update(BackSpin=shot["back"], SideSpin=shot["side"])
    return dict(DeviceID="Rangebook Square HE", Units="Yards", APIversion="1",
                ShotNumber=number, BallData=ball,
                ShotDataOptions=dict(ContainsBallData=bool(shot), ContainsClubData=False,
                                     LaunchMonitorIsReady=ready, LaunchMonitorBallDetected=ready,
                                     IsHeartBeat=not shot))


class Frames:
    """GSPro may fragment or concatenate JSON replies without delimiters."""
    def __init__(self):
        self.utf8 = codecs.getincrementaldecoder("utf-8-sig")()
        self.decoder = json.JSONDecoder()
        self.buf = ""

    def feed(self, chunk):
        self.buf += self.utf8.decode(chunk)
        self.buf = self.buf.lstrip("\x00 \r\n\t")
        while self.buf:
            if len(self.buf) > 65536 or self.buf[0] != "{":
                raise ValueError("Invalid GSPro stream")
            try:
                obj, end = self.decoder.raw_decode(self.buf)
            except json.JSONDecodeError:
                return
            yield obj
            self.buf = self.buf[end:].lstrip("\x00 \r\n\t")


class Session:
    def __init__(self, config, outbox, sequence):
        self.config = config
        self.outbox = outbox
        self.sequence = sequence
        self.square = "Finding Square"
        self.gs = "Connecting" if config["mode"] == "gspro" else "Off"
        self.club, self.hand = config["club"], config["hand"]
        self.applied = None
        self.ready = False
        self.writer = None
        self.wake = asyncio.Event()
        self.last_raw = None
        self.last_time = 0
        self.rearm_at = None
        self.unsupported = False

    def update(self, config):
        # Manual changes override the last received GSPro selection.
        if self.config["club"] != config["club"]:
            self.club = config["club"]
            self.unsupported = False
        if self.config["hand"] != config["hand"]:
            self.hand = config["hand"]
        self.config = config

    def reply(self, message):
        code = str(message.get("Code", ""))
        if code == "201" and isinstance(message.get("Player"), dict):
            player = message["Player"]
            if player.get("Handed") in ("LH", "RH"):
                self.hand = player["Handed"]
            if player.get("Club"):
                club = gs_club(player["Club"])
                self.unsupported = club is None
                if club:
                    self.club = club
        elif code.startswith("5"):
            self.gs = "GSPro rejected a message · check simulator"
        elif code == "200" and self.gs == "Connected":
            self.gs = "Responding"

    def send(self, shot=None):
        if not self.writer or self.writer.is_closing():
            return "offline"
        body = packet(self.sequence[0], self.ready, shot)
        try:
            self.writer.write(json.dumps(body, separators=(",", ":")).encode() + b"\n")
            return "sent"
        except (OSError, RuntimeError):
            self.writer.close()
            return "uncertain"

    def status(self, label):
        if self.ready != (label == "Ready"):
            self.ready = label == "Ready"
            self.wake.set()
        self.square = label

    def notify(self, data):
        now = time.monotonic()
        if not self.applied:
            return
        if data[:2] == b"\x11\x01" and len(data) >= 5:
            if self.rearm_at is None:
                self.status("Ready" if data[3] in (1, 2) and data[4] == 1 else "Waiting for ball")
            return
        shot = decode(data)
        if not shot or (self.last_raw == data and now-self.last_time < 3):
            return
        self.last_raw, self.last_time = data, now
        club, hand = self.applied
        self.sequence[0] += 1
        delivery = self.send(shot) if self.config["mode"] == "gspro" else "practice"
        record = dict(self.config, **shot, id=uuid.uuid4().hex, time=time.time(),
                      club=club, hand=hand, delivery=delivery)
        self.outbox.append((record, now))
        self.rearm_at = now + 3
        self.status("Rearming")
        print(f"Shot {self.sequence[0]} · {club} · {shot['speed']/.44704:.1f} mph · {delivery}", flush=True)

    async def heartbeat(self):
        while True:
            self.wake.clear()
            if self.send() != "sent":
                raise ConnectionError("GSPro unavailable")
            await asyncio.wait_for(self.writer.drain(), 3)
            with contextlib.suppress(TimeoutError):
                await asyncio.wait_for(self.wake.wait(), 3)

    async def responses(self, reader):
        frames = Frames()
        while chunk := await reader.read(4096):
            for message in frames.feed(chunk):
                self.reply(message)
        raise ConnectionError("GSPro closed")

    async def companion(self, port):
        while True:
            try:
                reader, writer = await asyncio.wait_for(asyncio.open_connection("127.0.0.1", port), 4)
                self.writer = writer
                self.gs = "Connected"
                async with asyncio.TaskGroup() as group:
                    group.create_task(self.heartbeat())
                    group.create_task(self.responses(reader))
            except Exception:
                self.gs = "Offline · shots stay in Rangebook"
            finally:
                if self.writer:
                    self.writer.close()
                    self.writer = None
            await asyncio.sleep(2)

    async def bluetooth(self, address):
        from bleak import BleakClient, BleakScanner

        while True:
            try:
                self.status("Finding Square")
                found = await BleakScanner.discover(timeout=6, return_adv=True)
                candidates = []
                for device, ad in found.values():
                    name = (ad.local_name or device.name or "").lower()
                    if (device.address.lower() == address.lower() if address else
                            "square" in name or "bluez" in name):
                        candidates.append(device)
                if len(candidates) != 1:
                    self.status("Choose --address" if candidates else "Square not found · retrying")
                else:
                    self.status("Connecting")
                    async with BleakClient(candidates[0]) as client:
                        await self.drive(client)
            except Exception as exc:
                self.status(f"Bluetooth error · {type(exc).__name__} · retrying")
                print(self.square, flush=True)
            finally:
                self.applied = None
                self.rearm_at = None
            await asyncio.sleep(3)

    async def drive(self, client):
        seq = 0

        async def write(op, body):
            nonlocal seq
            header = bytes((17, op, seq))
            seq = (seq + 1) % 256
            await asyncio.wait_for(client.write_gatt_char(COMMAND, header + body, response=True), 4)

        async def arm(flag):
            await write(0x81, bytes((int(flag), 0x11, 0, 0, 0, 0)))

        await client.start_notify(NOTIFY, lambda _, data: self.notify(bytes(data)))
        try:
            await write(0x83, bytes(5))
            await asyncio.sleep(2)
            heartbeat = time.monotonic() + 5
            first = True
            while client.is_connected:
                now = time.monotonic()
                if now >= heartbeat:
                    await write(0x83, bytes(5))
                    heartbeat = now + 5
                wanted = self.club, self.hand
                if self.applied != wanted:
                    self.status("Setting club")
                    await arm(False)
                    self.applied = None
                    self.rearm_at = None
                    await write(0x82, bytes((*CLUBS[wanted[0]], int(wanted[1] == "LH"), 0, 0, 0)))
                    await asyncio.sleep(3 if first else .5)
                    first = False
                    if wanted != (self.club, self.hand):
                        continue
                    self.applied = wanted
                    self.status("Waiting for ball")
                    await arm(True)
                elif self.rearm_at is not None and now >= self.rearm_at:
                    self.rearm_at = None
                    self.status("Waiting for ball")
                    await arm(True)
                await asyncio.sleep(.15)
        finally:
            self.applied = None
            self.status("Disconnected")
            if client.is_connected:
                with contextlib.suppress(Exception):
                    await arm(False)


def post(port, payload):
    conn = http.client.HTTPConnection("127.0.0.1", port, timeout=2)
    try:
        conn.request("POST", "/api/monitor/device", json.dumps(payload),
                     {"Content-Type": "application/json", "X-Rangebook": "local"})
        res = conn.getresponse()
        if res.status != 200:
            raise ConnectionError(f"HTTP {res.status}")
        return json.load(res)
    finally:
        conn.close()


async def run(args):
    peer = uuid.uuid4().hex
    outbox, sequence = deque(), [0]
    current, tasks = None, []
    last_contact, message = 0, ""

    async def stop():
        for task in tasks:
            task.cancel()
        await asyncio.gather(*tasks, return_exceptions=True)
        tasks.clear()

    try:
        while True:
            body = dict(peer=peer, square="Standby")
            if current:
                body.update(session=current.config["session"], square=current.square,
                            club=current.club, hand=current.hand,
                            gspro="Unsupported GSPro club · check selection" if current.unsupported else current.gs)
            if outbox:
                body.update(shot=outbox[0][0], delay=time.monotonic()-outbox[0][1])
            try:
                answer = await asyncio.to_thread(post, args.port, body)
                last_contact = time.monotonic()
                if outbox and answer.get("received") == outbox[0][0]["id"]:
                    outbox.popleft()
                config = answer.get("control")
                label = "Another connector is active" if answer.get("busy") else "Waiting for Live in Rangebook"
                if current and (not config or current.config["session"] != config["session"]
                                or current.config["mode"] != config["mode"]):
                    await stop()
                    current = None
                if config and not current:
                    current = Session(config, outbox, sequence)
                    tasks.append(asyncio.create_task(current.bluetooth(args.address)))
                    if config["mode"] == "gspro":
                        tasks.append(asyncio.create_task(current.companion(args.gspro_port)))
                if config:
                    current.update(config)
                    label = f"{current.square} · {current.club} {current.hand}"
                    if config["mode"] == "gspro":
                        label += f" · GSPro {current.gs}"
            except (OSError, http.client.HTTPException, ValueError):
                label = "Rangebook unavailable · retrying"
                if current and time.monotonic()-last_contact > 6:
                    await stop()
                    current = None
            if label != message:
                print(label, flush=True)
                message = label
            await asyncio.sleep(.4)
    finally:
        await stop()
        if outbox:
            print(f"{len(outbox)} unsaved shot(s) at shutdown.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=8787, help="Local Rangebook web port")
    parser.add_argument("--gspro-port", type=int, default=921)
    parser.add_argument("--address", default="", help="Specific Square Bluetooth address")
    options = parser.parse_args()
    try:
        import bleak
    except ImportError:
        parser.error("Install Bleak first with python -m pip install bleak==2.0.0")
    try:
        asyncio.run(run(options))
    except KeyboardInterrupt:
        print("Connector stopped.")
