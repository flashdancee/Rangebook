#!/usr/bin/env python3
"""Lightweight background shot collector for the GSPro Windows Sim PC.

Zero third-party dependencies (Python 3.9+ stdlib only).
Reads GSPro's local files strictly read-only:
  - %LOCALAPPDATA%\\..\\LocalLow\\GSPro\\GSPro\\GSPro.db
      * DrivingRangeShot (captured before GSPro restarts and wipes it!)
      * LastShot         (all 27 ball + club delivery fields in plaintext JSON)
      * CourseRepoCourse (maps CourseFolder -> readable Course Name)
      * Round            (maps RoundID -> round start timestamp)
  - %LOCALAPPDATA%\\..\\LocalLow\\GSPro\\GSPro\\currentRound.dat
      * Exact PlayerName (including multiplayer!), ShotID UUID, Hole, ShotNumber

Appends each captured shot to a local daily JSONL file under %USERPROFILE%\\gspro_collector\\outbox\\
and atomically mirrors outbox files to the NAS inbox (\\\\192.168.1.132\\nas-root\\apps\\gspro_stats\\inbox\\).
"""

from __future__ import annotations

import argparse
import datetime as dt
import hashlib
import json
import math
import os
import shutil
import socket
import sqlite3
import sys
import threading
import time
from pathlib import Path
from typing import Any, Callable, Optional

DEFAULT_GSPRO_DIR = Path.home() / "AppData" / "LocalLow" / "GSPro" / "GSPro"
DEFAULT_CONNECT_LOG = Path(r"C:\GSProV1\Core\GSPC\ConnectDebug.txt")
DEFAULT_LOCAL_DIR = Path.home() / "gspro_collector"
DEFAULT_NAS_DIR = Path(r"\\192.168.1.132\nas-root\apps\gspro_stats")
RANGEBOOK_TCP_PORT = 9210
RANGEBOOK_UDP_PORT = 9211


def parse_connect_debug_ball_line(line: str) -> Optional[dict]:
    """Parse an instant SquareForm ball array line from GSPro ConnectDebug.txt.

    Format logged ~0.3s after impact (10s before GSPro.db writes after ball roll stops):
      ... VGPconnect.SquareForm ... - [speed_mph, vla, hla, side_spin, total_spin, back_spin, spin_axis, 0.0]
    """
    if "SquareForm" not in line:
        return None
    idx = line.rfind(" - [")
    if idx < 0:
        return None
    bracket = line[idx + 3 :].strip()
    if not (bracket.startswith("[") and bracket.endswith("]")):
        return None
    try:
        vals = json.loads(bracket)
    except Exception:
        return None
    if not isinstance(vals, list) or len(vals) < 7:
        return None
    try:
        speed = float(vals[0])
        vla = float(vals[1])
        hla = float(vals[2])
        side_spin = float(vals[3])
        total_spin = float(vals[4])
        back_spin = float(vals[5])
        spin_axis = float(vals[6])
    except (TypeError, ValueError):
        return None
    if speed <= 0 or speed > 250:
        return None
    return {
        "ball_speed_mph": round(speed, 2),
        "vla_deg": round(vla, 2),
        "hla_deg": round(hla, 2),
        "side_spin_rpm": int(round(side_spin)),
        "total_spin_rpm": int(round(total_spin)),
        "back_spin_rpm": int(round(back_spin)),
        "spin_axis_deg": round(spin_axis, 2),
    }


class ConnectDebugTailer:
    """Tails GSPro ConnectDebug.txt for instant (<0.5s) ball impact relay to Rangebook."""

    def __init__(self, log_path: Path) -> None:
        self.log_path = log_path
        self._offset = 0
        self._last_sig = ""
        self._last_at = 0.0
        self._recent_speeds: list[tuple[float, float]] = []
        if log_path.exists():
            try:
                self._offset = log_path.stat().st_size
            except OSError:
                self._offset = 0

    def poll_new_shots(self) -> list[dict]:
        if not self.log_path.exists():
            return []
        try:
            size = self.log_path.stat().st_size
        except OSError:
            return []
        if size < self._offset:
            self._offset = 0  # log rotated
        if size == self._offset:
            return []
        try:
            with self.log_path.open("r", encoding="utf-8", errors="replace") as f:
                f.seek(self._offset)
                chunk = f.read()
                self._offset = f.tell()
        except OSError:
            return []
        shots: list[dict] = []
        now = time.time()
        for line in chunk.splitlines():
            rec = parse_connect_debug_ball_line(line)
            if rec is None:
                continue
            sig = f"{rec['ball_speed_mph']}|{rec['vla_deg']}|{rec['total_spin_rpm']}"
            if sig == self._last_sig and (now - self._last_at) < 4.0:
                continue  # Square logs every BLE packet twice ~50ms apart
            self._last_sig = sig
            self._last_at = now
            self._recent_speeds.append((now, rec["ball_speed_mph"]))
            self._recent_speeds = [(t, s) for t, s in self._recent_speeds if now - t < 45.0]
            shots.append(rec)
        return shots

    def recently_relayed(self, speed_mph: Optional[float]) -> bool:
        """True if this shot was already relayed instantaneously from ConnectDebug.txt."""
        if speed_mph is None:
            return False
        now = time.time()
        self._recent_speeds = [(t, s) for t, s in self._recent_speeds if now - t < 45.0]
        return any(abs(s - speed_mph) < 0.25 for _, s in self._recent_speeds)


def shot_to_open_connect(record: dict) -> Optional[dict]:
    """Convert a GSProCollector shot record into a standard GSPro Open Connect v1 JSON packet."""
    speed = record.get("ball_speed_mph")
    vla = record.get("vla_deg") if record.get("vla_deg") is not None else record.get("vla")
    if speed is None or vla is None or speed <= 0:
        return None
    hla = record.get("hla_deg") if record.get("hla_deg") is not None else record.get("hla")
    spin_axis = record.get("spin_axis_deg") if record.get("spin_axis_deg") is not None else record.get("spin_axis")
    total_spin = record.get("total_spin_rpm") if record.get("total_spin_rpm") is not None else record.get("total_spin")
    back_spin = record.get("back_spin_rpm") if record.get("back_spin_rpm") is not None else record.get("back_spin")
    side_spin = record.get("side_spin_rpm") if record.get("side_spin_rpm") is not None else record.get("side_spin")
    payload: dict[str, Any] = {
        "DeviceID": "GSPro PC",
        "Units": "Yards",
        "ShotNumber": int(record.get("shot_number") or 1),
        "APIversion": "1",
        "Club": str(record.get("club") or ""),
        "BallData": {
            "Speed": round(float(speed), 2),
            "SpinAxis": round(float(spin_axis or 0.0), 2),
            "TotalSpin": int(round(float(total_spin or 0))),
            "BackSpin": int(round(float(back_spin or 0))),
            "SideSpin": int(round(float(side_spin or 0))),
            "HLA": round(float(hla or 0.0), 2),
            "VLA": round(float(vla), 2),
        },
        "ShotDataOptions": {
            "ContainsBallData": True,
            "ContainsClubData": False,
            "LaunchMonitorIsReady": True,
            "LaunchMonitorBallDetected": True,
            "IsHeartBeat": False,
        },
    }
    club: dict[str, Any] = {}
    if record.get("club_speed_mph"):
        club["Speed"] = round(float(record["club_speed_mph"]), 2)
    aoa = record.get("club_aoa_deg") if record.get("club_aoa_deg") is not None else record.get("aoa_deg")
    if aoa is not None:
        club["AngleOfAttack"] = round(float(aoa), 2)
    if record.get("club_path_deg") is not None:
        club["Path"] = round(float(record["club_path_deg"]), 2)
    if record.get("face_to_target_deg") is not None:
        club["FaceToTarget"] = round(float(record["face_to_target_deg"]), 2)
    loft = record.get("club_loft_deg") if record.get("club_loft_deg") is not None else record.get("dynamic_loft_deg")
    if loft is not None:
        club["Loft"] = round(float(loft), 2)
    if club:
        payload["ClubData"] = club
        payload["ShotDataOptions"]["ContainsClubData"] = True
    return payload


class RangebookRelay:
    """Firewall-friendly LAN relay: discovers Rangebook via outbound UDP probe and pushes shots over TCP :9210."""

    def __init__(
        self,
        relay_host: Optional[str] = None,
        tcp_port: int = RANGEBOOK_TCP_PORT,
        udp_port: int = RANGEBOOK_UDP_PORT,
        log_fn: Optional[Callable[[str], None]] = None,
    ) -> None:
        self.fixed_host = (relay_host or "").strip() or None
        self.tcp_port = tcp_port
        self.udp_port = udp_port
        self.log = log_fn or (lambda msg: None)
        self._lock = threading.Lock()
        self._sock: Optional[socket.socket] = None
        self._peer: Optional[tuple[str, int]] = None
        self._stop = threading.Event()
        self._thread: Optional[threading.Thread] = None

    def start(self) -> None:
        self._thread = threading.Thread(target=self._loop, name="rangebook-relay", daemon=True)
        self._thread.start()

    def stop(self) -> None:
        self._stop.set()
        self._close_sock()

    def _close_sock(self) -> None:
        with self._lock:
            if self._sock is not None:
                try:
                    self._sock.close()
                except OSError:
                    pass
                self._sock = None

    def _discover_phone(self) -> Optional[tuple[str, int]]:
        if self.fixed_host:
            return (self.fixed_host, self.tcp_port)
        try:
            with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
                s.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
                s.settimeout(1.2)
                s.sendto(b"RANGEBOOK_DISCOVER", ("255.255.255.255", self.udp_port))
                data, addr = s.recvfrom(256)
                text = data.decode("utf-8", errors="ignore").strip()
                if text.startswith("RANGEBOOK_OK"):
                    parts = text.split(":")
                    port = int(parts[1]) if len(parts) > 1 and parts[1].isdigit() else self.tcp_port
                    return (addr[0], port)
        except OSError:
            pass
        return None

    def _connect(self, target: tuple[str, int]) -> bool:
        try:
            s = socket.create_connection(target, timeout=2.0)
            s.settimeout(1.0)
            with self._lock:
                self._sock = s
                self._peer = target
            self.log(f"Rangebook relay connected -> {target[0]}:{target[1]}")
            return True
        except OSError:
            return False

    def _send_json(self, payload: dict) -> bool:
        raw = (json.dumps(payload, separators=(",", ":")) + "\n").encode("utf-8")
        with self._lock:
            s = self._sock
        if s is None:
            return False
        try:
            s.sendall(raw)
            try:
                s.recv(512)  # drain Rangebook 200 OK ack if ready
            except socket.timeout:
                pass
            return True
        except OSError:
            self._close_sock()
            return False

    def send_shot(self, record: dict) -> bool:
        pkt = shot_to_open_connect(record)
        if pkt is None:
            return False
        if self._send_json(pkt):
            self.log(f"Relayed shot to Rangebook ({pkt['BallData']['Speed']} mph, club={pkt.get('Club') or '?'})")
            return True
        # One quick reconnect attempt if phone was already known
        target = self._peer or self._discover_phone()
        if target and self._connect(target) and self._send_json(pkt):
            self.log(f"Relayed shot to Rangebook ({pkt['BallData']['Speed']} mph)")
            return True
        return False

    def _loop(self) -> None:
        hb = {
            "DeviceID": "GSPro PC",
            "Units": "Yards",
            "APIversion": "1",
            "ShotDataOptions": {
                "ContainsBallData": False,
                "ContainsClubData": False,
                "LaunchMonitorIsReady": True,
                "LaunchMonitorBallDetected": False,
                "IsHeartBeat": True,
            },
        }
        last_hb = 0.0
        while not self._stop.is_set():
            with self._lock:
                connected = self._sock is not None
            if not connected:
                target = self._discover_phone()
                if target:
                    self._connect(target)
                    last_hb = time.time()
                self._stop.wait(2.5)
            else:
                now = time.time()
                if now - last_hb >= 10.0:
                    if not self._send_json(hb):
                        self.log("Rangebook relay disconnected; scanning LAN...")
                    last_hb = now
                self._stop.wait(1.0)


def round_opt(val: Any, ndigits: int = 2) -> Optional[float]:
    if val is None:
        return None
    try:
        f = float(val)
    except (TypeError, ValueError):
        return None
    if not math.isfinite(f):
        return None
    return round(f, ndigits)


def nonzero_opt(val: Any, ndigits: int = 2) -> Optional[float]:
    f = round_opt(val, ndigits)
    return None if f is None or f == 0.0 else f


def normalize_timestamp(raw: Optional[str]) -> str:
    s = (raw or "").strip()
    if not s:
        return dt.datetime.now().isoformat(timespec="seconds")
    for fmt in (
        "%Y-%m-%d %H:%M:%S.%f",
        "%Y-%m-%d %H:%M:%S",
        "%m/%d/%Y %I:%M:%S %p",
        "%m/%d/%Y %H:%M:%S",
    ):
        try:
            return dt.datetime.strptime(s, fmt).isoformat(timespec="seconds")
        except ValueError:
            continue
    try:
        return dt.datetime.fromisoformat(s).isoformat(timespec="seconds")
    except ValueError:
        return s.replace(" ", "T")


def parse_handedness(sd: dict) -> Optional[str]:
    for key in ("Handedness", "handedness", "PlayerHand", "hand", "Hand", "Dexterity", "dexterity"):
        val = sd.get(key)
        if val is None:
            continue
        if isinstance(val, str):
            u = val.strip().upper()
            if u in ("LH", "L", "LEFT", "LEFTY"):
                return "LH"
            if u in ("RH", "R", "RIGHT", "RIGHTY"):
                return "RH"
        elif isinstance(val, (int, float)):
            # Unity/GSPro enum convention: 0=RH, 1=LH (only if explicitly named Handedness)
            if int(val) == 1:
                return "LH"
            if int(val) == 0:
                return "RH"
    for key in ("IsLeftHanded", "isLeftHanded", "isLefty"):
        if key in sd and isinstance(sd[key], bool):
            return "LH" if sd[key] else "RH"
    return None


def parse_shot_data_json(sd: dict) -> dict:
    ball_speed = round_opt(sd.get("BallSpeed"), 2)
    carry = round_opt(sd.get("Carry"), 2)
    total = round_opt(sd.get("TotalDistance"), 2)
    offline = round_opt(sd.get("Offline"), 2)
    # GSPro LastShot / DrivingRangeShot PeakHeight is in feet; convert to yards
    peak_ft = round_opt(sd.get("PeakHeight"), 2)
    peak_yd = round(peak_ft / 3.0, 2) if peak_ft is not None else None
    desc = round_opt(sd.get("Decent") if sd.get("Decent") is not None else sd.get("Descent"), 2)
    hla = round_opt(sd.get("HLA"), 2)
    vla = round_opt(sd.get("VLA"), 2)

    back_raw = round_opt(sd.get("BackSpin"), 1)
    side_raw = round_opt(sd.get("SideSpin"), 1)
    back_spin = int(round(back_raw)) if back_raw is not None else None
    side_spin = int(round(side_raw)) if side_raw is not None else None

    total_spin: Optional[int] = None
    spin_axis: Optional[float] = None
    if back_raw is not None or side_raw is not None:
        b = back_raw or 0.0
        s = side_raw or 0.0
        mag = math.hypot(b, s)
        total_spin = int(round(mag))
        if mag > 1.0:
            spin_axis = round(math.degrees(math.atan2(s, b)), 2)
        else:
            spin_axis = round_opt(sd.get("rawSpinAxis"), 2) or 0.0

    club_speed = nonzero_opt(sd.get("ClubSpeed"), 2)
    smash = nonzero_opt(sd.get("SmashFactor"), 2)

    aoa = round_opt(sd.get("AoA"), 2)
    path = round_opt(sd.get("Path"), 2)
    ftp = round_opt(sd.get("FaceToPath"), 2)
    ftt = round_opt(sd.get("FaceToTarget"), 2)
    lie = round_opt(sd.get("Lie"), 2)
    loft = round_opt(sd.get("DynamicLoft") if sd.get("DynamicLoft") not in (None, 0, 0.0) else sd.get("Loft"), 2)
    hi = round_opt(sd.get("HI"), 2)
    vi = round_opt(sd.get("VI"), 2)
    cr = round_opt(sd.get("CR"), 2)

    club_vals = [aoa, path, ftp, ftt, lie, loft, hi, vi, cr]
    has_club = 1 if any(v is not None and v != 0.0 for v in club_vals) else 0
    if not has_club:
        aoa = path = ftp = ftt = lie = loft = hi = vi = cr = None
    else:
        lie = nonzero_opt(lie, 2)
        hi = nonzero_opt(hi, 2)
        vi = nonzero_opt(vi, 2)
        cr = nonzero_opt(cr, 2)

    return {
        "handedness": parse_handedness(sd),
        "club": str(sd.get("club") or "").strip(),
        "club_speed_mph": club_speed,
        "ball_speed_mph": ball_speed,
        "smash_factor": smash,
        "carry_yd": carry,
        "total_yd": total,
        "offline_yd": offline,
        "peak_height_yd": peak_yd,
        "desc_angle_deg": desc,
        "hla_deg": hla,
        "vla_deg": vla,
        "back_spin_rpm": back_spin,
        "total_spin_rpm": total_spin,
        "spin_axis_deg": spin_axis,
        "side_spin_rpm": side_spin,
        "has_club_data": has_club,
        "club_aoa_deg": aoa,
        "club_path_deg": path,
        "face_to_path_deg": ftp,
        "face_to_target_deg": ftt,
        "club_lie_deg": lie,
        "club_loft_deg": loft,
        "speed_at_impact_mph": None,
        "vertical_impact_mm": vi,
        "horizontal_impact_mm": hi,
        "closure_rate_dps": cr,
        "distance_to_pin_m": round_opt(sd.get("DistanceToPin"), 3),
    }


def make_deterministic_key(prefix: str, shot_at: str, counter: Any, metrics: dict) -> str:
    payload = "|".join(
        [
            prefix,
            str(shot_at),
            str(counter),
            str(metrics.get("ball_speed_mph")),
            str(metrics.get("vla_deg")),
            str(metrics.get("hla_deg")),
            str(metrics.get("back_spin_rpm")),
            str(metrics.get("side_spin_rpm")),
            str(metrics.get("carry_yd")),
        ]
    )
    return f"{prefix}_{hashlib.sha256(payload.encode('utf-8')).hexdigest()[:24]}"


def make_session_id(mode: str, course_name: str, started_at: str, player: str) -> str:
    base = f"{mode}|{player.strip().lower()}|{course_name.strip()}|{started_at}"
    digest = hashlib.sha1(base.encode("utf-8")).hexdigest()[:12]
    return f"{mode}_{started_at[:10]}_{digest}"


class GSProCollector:
    def __init__(
        self,
        gspro_dir: Path,
        local_dir: Path,
        nas_dir: Optional[Path],
        default_player: str = "Miles",
        range_gap_minutes: int = 45,
    ) -> None:
        self.gspro_dir = gspro_dir
        self.db_path = gspro_dir / "GSPro.db"
        self.round_path = gspro_dir / "currentRound.dat"
        self.local_dir = local_dir
        self.outbox_dir = local_dir / "outbox"
        self.state_path = local_dir / "state.json"
        self.nas_dir = nas_dir
        self.default_player = default_player
        self.range_gap_minutes = range_gap_minutes
        self.on_shot: Optional[Callable[[dict], None]] = None

        self.outbox_dir.mkdir(parents=True, exist_ok=True)
        self.state = self._load_state()
        self._course_map: dict[str, str] = {}
        self._course_meta: dict[str, dict] = {}
        self._course_map_loaded_at = 0.0
        self._round_cache: list[dict] = []
        self._round_mtime = 0.0
        self._last_db_sig: Optional[tuple[int, int, int]] = None
        self._last_nas_sync_at = 0.0

    def _load_state(self) -> dict:
        if self.state_path.exists():
            try:
                data = json.loads(self.state_path.read_text(encoding="utf-8"))
                data.setdefault("seen_keys", [])
                data.setdefault("last_shot_sig", "")
                data.setdefault("range_session_id", "")
                data.setdefault("range_last_at", "")
                data.setdefault("last_hcp_id", 0)
                data.setdefault("last_skills_id", 0)
                data.setdefault("guid_players", {})
                return data
            except Exception:
                pass
        return {
            "seen_keys": [],
            "last_shot_sig": "",
            "range_session_id": "",
            "range_last_at": "",
            "last_hcp_id": 0,
            "last_skills_id": 0,
            "guid_players": {},
        }

    def _save_state(self) -> None:
        # Keep recent 5000 keys in state to bound file size (SQLite deduplicates permanently too)
        if len(self.state["seen_keys"]) > 5000:
            self.state["seen_keys"] = self.state["seen_keys"][-5000:]
        tmp = self.state_path.with_suffix(".json.tmp")
        tmp.write_text(json.dumps(self.state, indent=2), encoding="utf-8")
        tmp.replace(self.state_path)

    def _open_gspro_db_ro(self) -> Optional[sqlite3.Connection]:
        if not self.db_path.exists():
            return None
        uri = self.db_path.resolve().as_uri() + "?mode=ro"
        conn = sqlite3.connect(uri, uri=True, timeout=2.0)
        conn.row_factory = sqlite3.Row
        return conn

    def _refresh_course_map(self, conn: sqlite3.Connection) -> None:
        now = time.time()
        if self._course_map and (now - self._course_map_loaded_at) < 300:
            return
        try:
            cols = {r[1] for r in conn.execute("PRAGMA table_info(CourseRepoCourse)").fetchall()}
            has_par = "Par" in cols
            has_diff = "Difficulty" in cols
            sel = "CourseFolder, CourseKey, Name"
            if has_par:
                sel += ", Par"
            if has_diff:
                sel += ", Difficulty"
            rows = conn.execute(f"SELECT {sel} FROM CourseRepoCourse").fetchall()
            cmap = {}
            cmeta = {}
            for r in rows:
                name = (r["Name"] or "").strip()
                if not name:
                    continue
                meta = {
                    "name": name,
                    "par": r["Par"] if has_par else None,
                    "difficulty": r["Difficulty"] if has_diff else None,
                }
                if r["CourseFolder"]:
                    key = r["CourseFolder"].strip().lower()
                    cmap[key] = name
                    cmeta[key] = meta
                if r["CourseKey"]:
                    key = r["CourseKey"].strip().lower()
                    cmap[key] = name
                    cmeta[key] = meta
            self._course_map = cmap
            self._course_meta = cmeta
            self._course_map_loaded_at = now
        except sqlite3.Error:
            pass

    def _resolve_course_name(self, course_key: str) -> str:
        raw = (course_key or "").strip()
        if not raw:
            return ""
        return self._course_map.get(raw.lower(), raw)

    def _resolve_course_meta(self, course_key: str) -> dict:
        raw = (course_key or "").strip()
        if not raw:
            return {"name": "", "par": None, "difficulty": None}
        return self._course_meta.get(raw.lower(), {"name": raw, "par": None, "difficulty": None})

    def _refresh_guid_players(self, conn: sqlite3.Connection) -> dict[str, str]:
        gmap: dict[str, str] = dict(self.state.get("guid_players") or {})
        changed = False
        # 1. Exact mappings from currentRound.dat
        for item in self._read_current_round():
            if not isinstance(item, dict):
                continue
            ug = str(item.get("UserGuid") or "").strip().lower()
            pn = str(item.get("PlayerName") or "").strip()
            if ug and pn and gmap.get(ug) != pn:
                gmap[ug] = pn
                changed = True
        # 2. Single-player rounds in PlayerGSPHCv1 JOIN Round
        try:
            rcols = {r[1] for r in conn.execute("PRAGMA table_info(Round)").fetchall()}
            if "NumberOfPlayers" in rcols:
                rows = conn.execute(
                    """
                    SELECT h.UserGuid, r.PlayerName, COUNT(*) AS cnt
                    FROM PlayerGSPHCv1 h
                    JOIN Round r ON r.ID = h.RoundID
                    WHERE r.NumberOfPlayers = 1 AND r.PlayerName IS NOT NULL AND TRIM(r.PlayerName) != ''
                    GROUP BY LOWER(h.UserGuid), r.PlayerName
                    ORDER BY cnt DESC
                    """
                ).fetchall()
            else:
                rows = conn.execute(
                    """
                    SELECT h.UserGuid, r.PlayerName, COUNT(*) AS cnt
                    FROM PlayerGSPHCv1 h
                    JOIN Round r ON r.ID = h.RoundID
                    WHERE r.PlayerName IS NOT NULL AND TRIM(r.PlayerName) != ''
                    GROUP BY LOWER(h.UserGuid), r.PlayerName
                    ORDER BY cnt DESC
                    """
                ).fetchall()
            for r in rows:
                ug = str(r["UserGuid"] or "").strip().lower()
                pn = str(r["PlayerName"] or "").strip()
                if ug and pn and ug not in gmap:
                    gmap[ug] = pn
                    changed = True
            # 3. Multiplayer-only GUIDs: pick a Round.PlayerName not already owned by another GUID
            owned_names = {v.lower() for v in gmap.values()}
            mp_rows = conn.execute(
                """
                SELECT LOWER(h.UserGuid) AS ug, r.PlayerName, COUNT(*) AS cnt
                FROM PlayerGSPHCv1 h
                JOIN Round r ON r.ID = h.RoundID
                WHERE r.PlayerName IS NOT NULL AND TRIM(r.PlayerName) != ''
                GROUP BY LOWER(h.UserGuid), r.PlayerName
                ORDER BY cnt DESC
                """
            ).fetchall()
            for r in mp_rows:
                ug = str(r["ug"] or "").strip().lower()
                pn = str(r["PlayerName"] or "").strip()
                if ug and pn and ug not in gmap and pn.lower() not in owned_names:
                    gmap[ug] = pn
                    owned_names.add(pn.lower())
                    changed = True
        except sqlite3.Error:
            pass
        if changed:
            self.state["guid_players"] = gmap
            self._save_state()
        return gmap

    def _emit_aux_record(self, filename: str, record: dict) -> None:
        out_file = self.outbox_dir / filename
        with out_file.open("a", encoding="utf-8", newline="\n") as f:
            f.write(json.dumps(record, separators=(",", ":")) + "\n")

    def _poll_handicaps_and_skills(self, conn: sqlite3.Connection) -> int:
        emitted = 0
        gmap = self._refresh_guid_players(conn)

        # A. PlayerGSPHCv1 + Round + CourseRepoCourse
        last_hcp_id = int(self.state.get("last_hcp_id") or 0)
        try:
            rcols = {r[1] for r in conn.execute("PRAGMA table_info(Round)").fetchall()}
            extra_r = []
            for col in ("NumberOfPlayers", "ActiveHole", "RoundStatus"):
                extra_r.append(f"r.{col}" if col in rcols else f"NULL AS {col}")
            rows = conn.execute(
                f"""
                SELECT h.ID, h.UserGuid, h.RoundID, h.CreatedDate,
                       h.RoundHandicap, h.CalculatedHandicap,
                       r.PlayerName, r.CourseName, {", ".join(extra_r)}
                FROM PlayerGSPHCv1 h
                LEFT JOIN Round r ON r.ID = h.RoundID
                WHERE h.ID > ?
                ORDER BY h.ID ASC
                """,
                (last_hcp_id,),
            ).fetchall()
            max_id = last_hcp_id
            for r in rows:
                ug = str(r["UserGuid"] or "").strip().lower()
                player = gmap.get(ug) or str(r["PlayerName"] or self.default_player).strip() or self.default_player
                course_code = str(r["CourseName"] or "").strip()
                cmeta = self._resolve_course_meta(course_code)
                rec = {
                    "schema": 2,
                    "record_type": "round_handicap",
                    "hcp_id": int(r["ID"]),
                    "user_guid": ug,
                    "player": player,
                    "round_id": r["RoundID"],
                    "created_at": normalize_timestamp(r["CreatedDate"]),
                    "course_code": course_code,
                    "course_name": cmeta["name"] or course_code,
                    "course_par": cmeta["par"],
                    "course_difficulty": cmeta["difficulty"],
                    "round_handicap": round_opt(r["RoundHandicap"], 2),
                    "calculated_handicap": round_opt(r["CalculatedHandicap"], 2),
                    "number_of_players": r["NumberOfPlayers"],
                    "active_hole": r["ActiveHole"],
                    "round_status": r["RoundStatus"],
                }
                self._emit_aux_record("simpc_handicaps.jsonl", rec)
                max_id = max(max_id, int(r["ID"]))
                emitted += 1
            if max_id > last_hcp_id:
                self.state["last_hcp_id"] = max_id
                self._save_state()
        except sqlite3.Error:
            pass

        # B. SkillsTestApproachSessionDataDatabasePrepped
        last_skills_id = int(self.state.get("last_skills_id") or 0)
        try:
            srows = conn.execute(
                """
                SELECT ID, PlayerName, date, hcp, Metric, score, TargetData
                FROM SkillsTestApproachSessionDataDatabasePrepped
                WHERE ID > ?
                ORDER BY ID ASC
                """,
                (last_skills_id,),
            ).fetchall()
            max_sid = last_skills_id
            for r in srows:
                rec = {
                    "schema": 2,
                    "record_type": "skills_test",
                    "skills_id": int(r["ID"]),
                    "player": str(r["PlayerName"] or self.default_player).strip() or self.default_player,
                    "session_at": normalize_timestamp(r["date"]),
                    "hcp": round_opt(r["hcp"], 2),
                    "metric": r["Metric"],
                    "score": round_opt(r["score"], 2),
                    "target_data": r["TargetData"],
                }
                self._emit_aux_record("simpc_skills.jsonl", rec)
                max_sid = max(max_sid, int(r["ID"]))
                emitted += 1
            if max_sid > last_skills_id:
                self.state["last_skills_id"] = max_sid
                self._save_state()
        except sqlite3.Error:
            pass

        return emitted

    def _read_current_round(self) -> list[dict]:
        if not self.round_path.exists():
            return []
        try:
            st = self.round_path.stat()
            if st.st_mtime != self._round_mtime:
                data = json.loads(self.round_path.read_text(encoding="utf-8", errors="replace"))
                if isinstance(data, list):
                    self._round_cache = data
                    self._round_mtime = st.st_mtime
        except Exception:
            pass
        return self._round_cache

    def _range_session_for(self, shot_at: str) -> str:
        prev_at = self.state.get("range_last_at") or ""
        prev_id = self.state.get("range_session_id") or ""
        try:
            cur_dt = dt.datetime.fromisoformat(shot_at)
            prev_dt = dt.datetime.fromisoformat(prev_at) if prev_at else None
        except ValueError:
            cur_dt = None
            prev_dt = None

        if prev_id and cur_dt and prev_dt and abs((cur_dt - prev_dt).total_seconds()) <= self.range_gap_minutes * 60:
            self.state["range_last_at"] = shot_at
            return prev_id

        new_id = make_session_id("range", "Driving Range", shot_at, self.default_player)
        self.state["range_session_id"] = new_id
        self.state["range_last_at"] = shot_at
        return new_id

    def _emit_shot(self, record: dict) -> bool:
        key = record["shot_key"]
        if key in self.state["seen_keys"]:
            return False

        day = (record.get("shot_at") or dt.datetime.now().isoformat())[:10]
        if len(day) != 10:
            day = dt.date.today().isoformat()
        out_file = self.outbox_dir / f"simpc_{day}.jsonl"
        with out_file.open("a", encoding="utf-8", newline="\n") as f:
            f.write(json.dumps(record, separators=(",", ":")) + "\n")

        self.state["seen_keys"].append(key)
        self._save_state()
        if self.on_shot is not None:
            try:
                self.on_shot(record)
            except Exception:
                pass
        return True

    def _lookup_round_start(self, conn: sqlite3.Connection, round_id: Any) -> Optional[str]:
        if round_id is None:
            return None
        try:
            r = conn.execute("SELECT DateCreated FROM Round WHERE ID = ?", (round_id,)).fetchone()
            if r and r["DateCreated"]:
                return normalize_timestamp(r["DateCreated"])
        except sqlite3.Error:
            pass
        return None

    def poll_once(self) -> int:
        if not self.db_path.exists():
            return 0
        try:
            st = self.db_path.stat()
            wal = self.db_path.with_name(self.db_path.name + "-wal")
            wal_m = wal.stat().st_mtime_ns if wal.exists() else 0
            sig = (st.st_mtime_ns, st.st_size, wal_m)
            if sig == self._last_db_sig:
                return 0
            self._last_db_sig = sig
        except OSError:
            pass
        emitted = 0
        try:
            conn = self._open_gspro_db_ro()
        except sqlite3.Error:
            return 0
        if conn is None:
            return 0

        try:
            self._refresh_course_map(conn)

            # 1. Capture any new DrivingRangeShot rows BEFORE GSPro restarts and wipes them!
            dr_sigs: set[tuple] = set()
            try:
                dr_rows = conn.execute(
                    "SELECT ID, DateCreated, ShotData, ShotCounter FROM DrivingRangeShot ORDER BY ID ASC"
                ).fetchall()
            except sqlite3.Error:
                dr_rows = []

            for row in dr_rows:
                try:
                    sd = json.loads(row["ShotData"] or "{}")
                except json.JSONDecodeError:
                    continue
                shot_at = normalize_timestamp(row["DateCreated"])
                metrics = parse_shot_data_json(sd)
                if not metrics.get("ball_speed_mph"):
                    continue
                dr_sigs.add((shot_at, metrics["ball_speed_mph"], metrics["carry_yd"]))
                shot_key = make_deterministic_key("dr", shot_at, row["ShotCounter"], metrics)
                if shot_key in self.state["seen_keys"]:
                    continue
                session_id = self._range_session_for(shot_at)
                rec = {
                    "schema": 1,
                    "shot_key": shot_key,
                    "session_id": session_id,
                    "mode": "range",
                    "source": "gspro_driving_range",
                    "player": self.default_player,
                    "player_source": "default",
                    "course_name": "Driving Range",
                    "round_started_at": session_id.split("_")[1] if "_" in session_id else shot_at,
                    "shot_at": shot_at,
                    "hole": None,
                    "shot_number": row["ShotCounter"],
                    "global_shot_number": row["ID"],
                    **metrics,
                }
                if self._emit_shot(rec):
                    emitted += 1

            # 2. Check LastShot (updated on every Course shot AND Driving Range / Practice shot)
            try:
                ls = conn.execute(
                    "SELECT DateCreated, ShotData, ShotCounter FROM LastShot ORDER BY ID DESC LIMIT 1"
                ).fetchone()
            except sqlite3.Error:
                ls = None

            if ls and ls["ShotData"]:
                shot_at = normalize_timestamp(ls["DateCreated"])
                sig = f"{shot_at}|{ls['ShotCounter']}|{hashlib.sha1(ls['ShotData'].encode('utf-8')).hexdigest()[:12]}"
                if sig != self.state.get("last_shot_sig"):
                    try:
                        sd = json.loads(ls["ShotData"])
                    except json.JSONDecodeError:
                        sd = {}
                    metrics = parse_shot_data_json(sd)
                    if metrics.get("ball_speed_mph"):
                        # Skip if already captured from DrivingRangeShot
                        if (shot_at, metrics["ball_speed_mph"], metrics["carry_yd"]) not in dr_sigs:
                            cr = self._read_current_round()
                            matched_cr = None
                            if cr:
                                latest = cr[-1]
                                cr_speed = round_opt(latest.get("BallSpeed"), 2)
                                cr_pin = round_opt(latest.get("DistanceToPin"), 3)
                                ls_pin = metrics.get("distance_to_pin_m")
                                pin_match = (
                                    cr_pin is not None
                                    and ls_pin is not None
                                    and abs(cr_pin - ls_pin) < 0.05
                                )
                                speed_match = (
                                    cr_speed is not None
                                    and metrics["ball_speed_mph"] is not None
                                    and abs(cr_speed - metrics["ball_speed_mph"]) < 0.25
                                )
                                if pin_match or speed_match:
                                    matched_cr = latest

                            if matched_cr is not None:
                                player = str(matched_cr.get("PlayerName") or self.default_player).strip() or self.default_player
                                course_name = self._resolve_course_name(matched_cr.get("CourseKey") or "")
                                round_id = matched_cr.get("RoundID")
                                round_started_at = self._lookup_round_start(conn, round_id) or shot_at
                                shot_key = str(matched_cr.get("ShotID") or "").strip() or make_deterministic_key(
                                    "cr", shot_at, ls["ShotCounter"], metrics
                                )
                                hole_raw = matched_cr.get("Hole")
                                hole_num = (int(hole_raw) + 1) if isinstance(hole_raw, int) else None
                                active_shot = matched_cr.get("activeShot") if isinstance(matched_cr.get("activeShot"), dict) else {}
                                active_sd = active_shot.get("sd") if isinstance(active_shot.get("sd"), dict) else {}
                                if metrics.get("distance_to_pin_m") is None and matched_cr.get("DistanceToPin") is not None:
                                    metrics["distance_to_pin_m"] = round_opt(matched_cr.get("DistanceToPin"), 3)
                                rec = {
                                    "schema": 2,
                                    "record_type": "shot",
                                    "shot_key": shot_key,
                                    "session_id": make_session_id("course", course_name, round_started_at, player),
                                    "mode": "course",
                                    "source": "gspro_live",
                                    "player": player,
                                    "player_source": "explicit",
                                    "user_guid": str(matched_cr.get("UserGuid") or "").strip().lower() or None,
                                    "course_name": course_name,
                                    "round_id": round_id,
                                    "round_started_at": round_started_at,
                                    "shot_at": shot_at,
                                    "hole": hole_num,
                                    "hole_par": matched_cr.get("HolePar"),
                                    "hole_result": matched_cr.get("HoleResult"),
                                    "shot_result": matched_cr.get("ShotResult"),
                                    "starting_surface": matched_cr.get("StartingSurface"),
                                    "ending_surface": matched_cr.get("EndingSurface"),
                                    "is_putt": 1 if active_sd.get("isPutt") else 0,
                                    "is_gimme": 1 if active_sd.get("isGimme") else 0,
                                    "is_holed": 1 if active_sd.get("isHoled") else 0,
                                    "water_hit": 1 if active_sd.get("waterhit") else 0,
                                    "leaves_hit": 1 if active_sd.get("leavesHit") else 0,
                                    "hit_flag": 1 if active_shot.get("HitTheFlag") else 0,
                                    "shot_number": matched_cr.get("HoleShot"),
                                    "global_shot_number": matched_cr.get("GlobalShotNumber"),
                                    **metrics,
                                }
                            else:
                                session_id = self._range_session_for(shot_at)
                                shot_key = make_deterministic_key("ls", shot_at, ls["ShotCounter"], metrics)
                                rec = {
                                    "schema": 1,
                                    "shot_key": shot_key,
                                    "session_id": session_id,
                                    "mode": "range",
                                    "source": "gspro_lastshot",
                                    "player": self.default_player,
                                    "player_source": "default",
                                    "course_name": "Driving Range",
                                    "round_started_at": shot_at,
                                    "shot_at": shot_at,
                                    "hole": None,
                                    "shot_number": ls["ShotCounter"],
                                    "global_shot_number": None,
                                    **metrics,
                                }

                            if self._emit_shot(rec):
                                emitted += 1
                    self.state["last_shot_sig"] = sig
                    self._save_state()

            # 3. Capture new round handicaps (PlayerGSPHCv1) & Skills Test sessions
            emitted += self._poll_handicaps_and_skills(conn)
        finally:
            conn.close()

        return emitted

    def sync_to_nas(self, force: bool = False) -> dict:
        if self.nas_dir is None:
            return {"synced": 0, "available": False}
        now = time.time()
        if not force and (now - self._last_nas_sync_at) < 20:
            return {"synced": 0, "available": True, "throttled": True}
        self._last_nas_sync_at = now

        inbox = self.nas_dir / "inbox"
        try:
            inbox.mkdir(parents=True, exist_ok=True)
        except OSError as exc:
            return {"synced": 0, "available": False, "error": str(exc)}

        synced = 0
        for local_file in sorted(self.outbox_dir.glob("*.jsonl")):
            dest = inbox / local_file.name
            try:
                if dest.exists() and dest.stat().st_size == local_file.stat().st_size:
                    continue
                tmp = dest.with_suffix(".jsonl.tmp")
                shutil.copyfile(local_file, tmp)
                os.replace(tmp, dest)
                synced += 1
            except OSError:
                continue

        # Write small status heartbeat
        try:
            status = {
                "host": socket.gethostname(),
                "default_player": self.default_player,
                "last_heartbeat": dt.datetime.now(dt.timezone.utc).isoformat(timespec="seconds"),
                "outbox_files": len(list(self.outbox_dir.glob("*.jsonl"))),
            }
            st_tmp = inbox / "_collector_status.json.tmp"
            st_tmp.write_text(json.dumps(status, indent=2), encoding="utf-8")
            os.replace(st_tmp, inbox / "_collector_status.json")
        except OSError:
            pass

        return {"synced": synced, "available": True}


def main(argv: Optional[list[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="Live GSPro shot collector -> local JSONL -> NAS inbox")
    parser.add_argument("--gspro-dir", type=Path, default=DEFAULT_GSPRO_DIR)
    parser.add_argument("--connect-log", type=Path, default=DEFAULT_CONNECT_LOG)
    parser.add_argument("--local-dir", type=Path, default=DEFAULT_LOCAL_DIR)
    parser.add_argument("--nas-dir", type=Path, default=DEFAULT_NAS_DIR)
    parser.add_argument("--default-player", default="Miles")
    parser.add_argument("--interval", type=float, default=0.2, help="Poll interval in seconds")
    parser.add_argument("--relay-host", default="", help="Optional fixed Rangebook phone IP (auto-discovers LAN if empty)")
    parser.add_argument("--no-relay", action="store_true", help="Disable live LAN relay to Rangebook")
    parser.add_argument("--once", action="store_true", help="Run one poll + NAS sync and exit")
    args = parser.parse_args(argv)

    collector = GSProCollector(
        gspro_dir=args.gspro_dir,
        local_dir=args.local_dir,
        nas_dir=args.nas_dir,
        default_player=args.default_player,
    )
    log_path = args.local_dir / "collector.log"

    def log(msg: str) -> None:
        line = f"[{dt.datetime.now().strftime('%Y-%m-%d %H:%M:%S')}] {msg}"
        try:
            print(line, flush=True)
        except Exception:
            pass
        try:
            with log_path.open("a", encoding="utf-8") as lf:
                lf.write(line + "\n")
        except OSError:
            pass

    if args.once:
        n = collector.poll_once()
        sync = collector.sync_to_nas(force=True)
        log(f"One-shot run: captured {n} shot(s); NAS sync={sync}")
        return 0

    log(f"GSPro Collector started | watching={args.gspro_dir} | nas={args.nas_dir} | default_player={args.default_player}")
    # Initial backfill poll BEFORE enabling live Rangebook relay so historical shots are not replayed
    collector.poll_once()
    init_sync = collector.sync_to_nas(force=True)
    log(f"Initial NAS sync: {init_sync}")

    relay: Optional[RangebookRelay] = None
    tailer: Optional[ConnectDebugTailer] = None
    if not args.no_relay:
        relay = RangebookRelay(relay_host=args.relay_host or None, log_fn=log)
        relay.start()
        tailer = ConnectDebugTailer(args.connect_log)

        def relay_from_db_if_needed(rec: dict) -> None:
            if tailer and tailer.recently_relayed(rec.get("ball_speed_mph")):
                return  # Already triggered Rangebook instantaneously at impact!
            if relay:
                relay.send_shot(rec)

        collector.on_shot = relay_from_db_if_needed
        log(f"Rangebook live LAN relay enabled (instant tail={args.connect_log} + GSPro.db fallback)")

    while True:
        try:
            if tailer and relay:
                for instant_rec in tailer.poll_new_shots():
                    relay.send_shot(instant_rec)
            n = collector.poll_once()
            if n > 0:
                sync = collector.sync_to_nas(force=True)
                log(f"+{n} shot(s) captured | NAS sync: {sync}")
            else:
                collector.sync_to_nas(force=False)
        except KeyboardInterrupt:
            if relay:
                relay.stop()
            log("Collector stopped.")
            return 0
        except Exception as exc:
            log(f"Warning: {exc}")
        time.sleep(args.interval)


if __name__ == "__main__":
    sys.exit(main())
