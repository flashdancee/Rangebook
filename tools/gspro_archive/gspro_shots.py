#!/usr/bin/env python3
"""Local SQLite archive and clean CSV exporter for GSPro shot data.

Zero third-party dependencies (Python 3.9+ stdlib only). Works on Linux and Windows.
Stores shots deduplicated by GSPro's UUID `Shot Key` with clean ISO-8601 timestamps
and signed numeric metrics, while automatically regenerating a clean CSV alongside the DB.
"""

from __future__ import annotations

import argparse
import csv
import datetime as dt
import hashlib
import io
import json
import re
import sqlite3
import statistics
import sys
from pathlib import Path
from typing import Iterable, Optional, TextIO

DEFAULT_DIR = Path.home() / "gspro_archive"
DEFAULT_DB = DEFAULT_DIR / "gspro_shots.db"
DEFAULT_CSV = DEFAULT_DIR / "gspro_shots.csv"
DEFAULT_NAS_DIR = Path("/mnt/nas-root/apps/gspro_stats")

SCHEMA_SQL = """
CREATE TABLE IF NOT EXISTS players (
    name TEXT PRIMARY KEY COLLATE NOCASE,
    hand TEXT CHECK (hand IS NULL OR hand IN ('LH', 'RH')),
    is_default_range INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS sessions (
    session_id TEXT PRIMARY KEY,
    mode TEXT NOT NULL CHECK (mode IN ('course', 'range')),
    course_name TEXT,
    started_at TEXT,
    source TEXT NOT NULL,
    player TEXT NOT NULL,
    player_source TEXT NOT NULL CHECK (player_source IN ('explicit', 'default', 'reassigned')),
    notes TEXT
);

CREATE TABLE IF NOT EXISTS shots (
    shot_key TEXT PRIMARY KEY,
    session_id TEXT NOT NULL,
    player TEXT NOT NULL,
    player_source TEXT NOT NULL CHECK (player_source IN ('explicit', 'default', 'reassigned')),
    handedness TEXT CHECK (handedness IS NULL OR handedness IN ('LH', 'RH')),
    mode TEXT NOT NULL CHECK (mode IN ('course', 'range')),
    source TEXT NOT NULL,
    source_file TEXT,
    course_name TEXT,
    round_started_at TEXT,
    shot_at TEXT,
    hole INTEGER,
    shot_number INTEGER,
    global_shot_number INTEGER,
    club TEXT,
    club_speed_mph REAL,
    ball_speed_mph REAL,
    smash_factor REAL,
    carry_yd REAL,
    total_yd REAL,
    offline_yd REAL,
    peak_height_yd REAL,
    desc_angle_deg REAL,
    hla_deg REAL,
    vla_deg REAL,
    back_spin_rpm INTEGER,
    total_spin_rpm INTEGER,
    spin_axis_deg REAL,
    side_spin_rpm INTEGER,
    has_club_data INTEGER NOT NULL DEFAULT 0,
    club_aoa_deg REAL,
    club_path_deg REAL,
    face_to_path_deg REAL,
    face_to_target_deg REAL,
    club_lie_deg REAL,
    club_loft_deg REAL,
    speed_at_impact_mph REAL,
    vertical_impact_mm REAL,
    horizontal_impact_mm REAL,
    closure_rate_dps REAL,
    round_id INTEGER,
    user_guid TEXT,
    hole_par INTEGER,
    hole_result INTEGER,
    shot_result INTEGER,
    starting_surface INTEGER,
    ending_surface INTEGER,
    distance_to_pin_m REAL,
    is_putt INTEGER,
    is_gimme INTEGER,
    is_holed INTEGER,
    water_hit INTEGER,
    leaves_hit INTEGER,
    hit_flag INTEGER,
    imported_at TEXT NOT NULL,
    FOREIGN KEY (session_id) REFERENCES sessions(session_id)
);

CREATE INDEX IF NOT EXISTS idx_shots_player_time ON shots(player, shot_at);
CREATE INDEX IF NOT EXISTS idx_shots_player_mode_club ON shots(player, mode, club);
CREATE INDEX IF NOT EXISTS idx_shots_session ON shots(session_id);

CREATE TABLE IF NOT EXISTS round_handicaps (
    hcp_id INTEGER PRIMARY KEY,
    user_guid TEXT NOT NULL,
    player TEXT NOT NULL,
    round_id INTEGER,
    created_at TEXT,
    course_code TEXT,
    course_name TEXT,
    course_par INTEGER,
    course_difficulty INTEGER,
    round_handicap REAL,
    calculated_handicap REAL,
    number_of_players INTEGER,
    active_hole INTEGER,
    round_status INTEGER,
    is_glitch INTEGER NOT NULL DEFAULT 0,
    imported_at TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_round_handicaps_player_time ON round_handicaps(player, created_at);

CREATE TABLE IF NOT EXISTS skills_tests (
    skills_id INTEGER PRIMARY KEY,
    player TEXT NOT NULL,
    session_at TEXT,
    hcp REAL,
    metric INTEGER,
    score REAL,
    target_data TEXT,
    imported_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS sync_state (
    file_path TEXT PRIMARY KEY,
    size INTEGER NOT NULL,
    mtime REAL NOT NULL,
    last_synced TEXT NOT NULL
);
"""

EXPORT_COLUMNS = [
    "shot_key",
    "session_id",
    "player",
    "player_source",
    "handedness",
    "mode",
    "source",
    "course_name",
    "round_started_at",
    "shot_at",
    "hole",
    "shot_number",
    "global_shot_number",
    "club",
    "club_speed_mph",
    "ball_speed_mph",
    "smash_factor",
    "carry_yd",
    "total_yd",
    "offline_yd",
    "peak_height_yd",
    "desc_angle_deg",
    "hla_deg",
    "vla_deg",
    "back_spin_rpm",
    "total_spin_rpm",
    "spin_axis_deg",
    "side_spin_rpm",
    "has_club_data",
    "club_aoa_deg",
    "club_path_deg",
    "face_to_path_deg",
    "face_to_target_deg",
    "club_lie_deg",
    "club_loft_deg",
    "speed_at_impact_mph",
    "vertical_impact_mm",
    "horizontal_impact_mm",
    "closure_rate_dps",
    "round_id",
    "user_guid",
    "hole_par",
    "hole_result",
    "shot_result",
    "starting_surface",
    "ending_surface",
    "distance_to_pin_m",
    "is_putt",
    "is_gimme",
    "is_holed",
    "water_hit",
    "leaves_hit",
    "hit_flag",
]

# Matches e.g. "Monday, Dec 28, 2026 (18:25)"
ROUND_DATE_RE = re.compile(
    r"^[A-Za-z]+,\s+([A-Za-z]{3,9}\s+\d{1,2},\s+\d{4})\s+\((\d{1,2}:\d{2})\)$"
)
# Matches Excel-wrapped times like '="19:21:06.432"' or plain "19:21:06.432"
TIME_RE = re.compile(r"(\d{1,2}):(\d{2}):(\d{2})(?:\.(\d+))?")
# Matches numeric value with optional degree sign and direction tag (L, R, U, D, I-O, O-I, O, C)
SIGNED_VAL_RE = re.compile(
    r"^\s*([+-]?\d+(?:\.\d+)?)\s*°?\s*(I-O|O-I|L|R|U|D|O|C)?\s*$",
    re.IGNORECASE,
)

NEGATIVE_TAGS = {"L", "D", "O-I", "C"}
POSITIVE_TAGS = {"R", "U", "I-O", "O"}


def open_db(db_path: Path) -> sqlite3.Connection:
    db_path.parent.mkdir(parents=True, exist_ok=True)
    conn = sqlite3.connect(str(db_path))
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA journal_mode=WAL;")
    conn.execute("PRAGMA foreign_keys=ON;")
    conn.executescript(SCHEMA_SQL)
    cols = {r["name"] for r in conn.execute("PRAGMA table_info(shots)")}
    if "handedness" not in cols:
        conn.execute("ALTER TABLE shots ADD COLUMN handedness TEXT CHECK (handedness IS NULL OR handedness IN ('LH', 'RH'))")
        # Backfill known golfer handedness from players table for existing course shots
        conn.execute(
            """
            UPDATE shots
            SET handedness = (SELECT hand FROM players WHERE LOWER(players.name) = LOWER(shots.player))
            WHERE handedness IS NULL AND player_source = 'explicit'
            """
        )
        conn.commit()
    extra_cols = [
        ("round_id", "INTEGER"),
        ("user_guid", "TEXT"),
        ("hole_par", "INTEGER"),
        ("hole_result", "INTEGER"),
        ("shot_result", "INTEGER"),
        ("starting_surface", "INTEGER"),
        ("ending_surface", "INTEGER"),
        ("distance_to_pin_m", "REAL"),
        ("is_putt", "INTEGER"),
        ("is_gimme", "INTEGER"),
        ("is_holed", "INTEGER"),
        ("water_hit", "INTEGER"),
        ("leaves_hit", "INTEGER"),
        ("hit_flag", "INTEGER"),
    ]
    added_any = False
    for col_name, col_type in extra_cols:
        if col_name not in cols:
            conn.execute(f"ALTER TABLE shots ADD COLUMN {col_name} {col_type}")
            added_any = True
    if added_any:
        conn.commit()
    return conn


def parse_round_date(raw: str) -> Optional[dt.datetime]:
    s = (raw or "").strip()
    if not s:
        return None
    m = ROUND_DATE_RE.match(s)
    if m:
        date_part, hm_part = m.group(1), m.group(2)
        for fmt in ("%b %d, %Y %H:%M", "%B %d, %Y %H:%M"):
            try:
                return dt.datetime.strptime(f"{date_part} {hm_part}", fmt)
            except ValueError:
                continue
    # Fallback ISO format if already normalized
    try:
        return dt.datetime.fromisoformat(s)
    except ValueError:
        return None


def parse_shot_datetime(round_dt: Optional[dt.datetime], raw_time: str) -> Optional[str]:
    m = TIME_RE.search(raw_time or "")
    if not m:
        return round_dt.isoformat() if round_dt else None
    hh, mm, ss = int(m.group(1)), int(m.group(2)), int(m.group(3))
    frac = (m.group(4) or "0")[:6].ljust(6, "0")
    us = int(frac)
    if round_dt is None:
        return f"{hh:02d}:{mm:02d}:{ss:02d}.{us // 1000:03d}"
    shot_dt = dt.datetime(round_dt.year, round_dt.month, round_dt.day, hh, mm, ss, us)
    # Handle late-night round crossing midnight (e.g. round starts 23:40, shot at 00:15)
    if (round_dt - shot_dt).total_seconds() > 2 * 3600:
        shot_dt += dt.timedelta(days=1)
    return shot_dt.isoformat(timespec="milliseconds")


def parse_signed(raw: str) -> Optional[float]:
    s = (raw or "").strip()
    if not s:
        return None
    m = SIGNED_VAL_RE.match(s)
    if not m:
        return None
    val = float(m.group(1))
    tag = (m.group(2) or "").upper()
    if tag in NEGATIVE_TAGS:
        return -abs(val)
    if tag in POSITIVE_TAGS:
        return abs(val)
    return val


def parse_int(raw: str) -> Optional[int]:
    s = (raw or "").strip()
    if not s:
        return None
    try:
        return int(round(float(s)))
    except ValueError:
        return None


def parse_float(raw: str) -> Optional[float]:
    s = (raw or "").strip()
    if not s:
        return None
    try:
        return float(s)
    except ValueError:
        return None


def nonzero_or_none(val: Optional[float]) -> Optional[float]:
    if val is None or val == 0.0:
        return None
    return val


def detect_mode(course_name: str, explicit_mode: Optional[str]) -> str:
    if explicit_mode:
        return explicit_mode
    lower = (course_name or "").strip().lower()
    if not lower or "driving range" in lower or "practice" in lower or lower == "range":
        return "range"
    return "course"


def make_session_id(mode: str, course_name: str, round_started_at: Optional[str], player: str) -> str:
    base = f"{mode}|{player.strip().lower()}|{(course_name or '').strip()}|{round_started_at or ''}"
    digest = hashlib.sha1(base.encode("utf-8")).hexdigest()[:12]
    date_prefix = (round_started_at or "unknown")[:10]
    return f"{mode}_{date_prefix}_{digest}"


def upsert_player(conn: sqlite3.Connection, name: str, hand: Optional[str], default_range: bool = False) -> None:
    if default_range:
        conn.execute("UPDATE players SET is_default_range = 0")
    conn.execute(
        """
        INSERT INTO players(name, hand, is_default_range)
        VALUES(?, ?, ?)
        ON CONFLICT(name) DO UPDATE SET
            hand = COALESCE(excluded.hand, players.hand),
            is_default_range = CASE WHEN excluded.is_default_range = 1 THEN 1 ELSE players.is_default_range END
        """,
        (name, hand, 1 if default_range else 0),
    )


def import_portal_csv(
    conn: sqlite3.Connection,
    csv_path: Path,
    player: str,
    hand: Optional[str] = None,
    explicit_mode: Optional[str] = None,
    player_source: str = "explicit",
    update_player: bool = False,
) -> dict:
    with csv_path.open("r", encoding="utf-8-sig", newline="") as f:
        return import_portal_csv_stream(
            conn,
            f,
            source_name=csv_path.name,
            player=player,
            hand=hand,
            explicit_mode=explicit_mode,
            player_source=player_source,
            update_player=update_player,
        )


def import_portal_csv_text(
    conn: sqlite3.Connection,
    text: str,
    source_name: str,
    player: str,
    hand: Optional[str] = None,
    explicit_mode: Optional[str] = None,
    player_source: str = "explicit",
    update_player: bool = False,
) -> dict:
    cleaned = text.lstrip("\ufeff")
    return import_portal_csv_stream(
        conn,
        io.StringIO(cleaned, newline=""),
        source_name=source_name,
        player=player,
        hand=hand,
        explicit_mode=explicit_mode,
        player_source=player_source,
        update_player=update_player,
    )


def import_portal_csv_stream(
    conn: sqlite3.Connection,
    stream: TextIO,
    source_name: str,
    player: str,
    hand: Optional[str] = None,
    explicit_mode: Optional[str] = None,
    player_source: str = "explicit",
    update_player: bool = False,
) -> dict:
    upsert_player(conn, player, hand)
    now_iso = dt.datetime.now(dt.timezone.utc).isoformat(timespec="seconds")

    inserted = 0
    skipped = 0
    updated = 0
    courses = set()
    min_ts: Optional[str] = None
    max_ts: Optional[str] = None

    reader = csv.DictReader(stream)
    if not reader.fieldnames or "Shot Key" not in reader.fieldnames:
        raise ValueError(f"{source_name} does not look like a GSPro portal shot CSV (missing 'Shot Key' column).")

    with conn:
        for row in reader:
            shot_key = (row.get("Shot Key") or "").strip()
            if not shot_key:
                continue

            course_name = (row.get("Course Name") or "").strip()
            mode = detect_mode(course_name, explicit_mode)
            round_dt = parse_round_date(row.get("Round Date") or "")
            round_started_at = round_dt.isoformat(timespec="seconds") if round_dt else None
            shot_at = parse_shot_datetime(round_dt, row.get("Shot Time") or "")
            session_id = make_session_id(mode, course_name, round_started_at, player)

            conn.execute(
                """
                INSERT OR IGNORE INTO sessions(session_id, mode, course_name, started_at, source, player, player_source)
                VALUES(?, ?, ?, ?, 'portal_csv', ?, ?)
                """,
                (session_id, mode, course_name, round_started_at, player, player_source),
            )

            club_speed = nonzero_or_none(parse_float(row.get("Club Speed (mph)") or ""))
            ball_speed = parse_float(row.get("Ball Speed (mph)") or "")
            smash = nonzero_or_none(parse_float(row.get("Smash Factor") or ""))
            carry = parse_float(row.get("Carry Dist (yd)") or "")
            total = parse_float(row.get("Total Dist (yd)") or "")
            offline = parse_signed(row.get("Offline (yd)") or "")
            peak_height = parse_float(row.get("Peak Height (yd)") or "")
            desc_angle = parse_signed(row.get("Desc Angle") or "")
            hla = parse_signed(row.get("HLA") or "")
            vla = parse_signed(row.get("VLA") or "")
            back_spin = parse_int(row.get("Back Spin") or "")
            total_spin = parse_int(row.get("Total Spin") or "")
            spin_axis = parse_signed(row.get("Spin Axis") or "")
            side_spin = parse_int(row.get("Side Spin") or "")

            aoa = parse_signed(row.get("Club AoA") or "")
            path = parse_signed(row.get("Club Path") or "")
            ftp = parse_signed(row.get("Face to Path") or "")
            ftt = parse_signed(row.get("Face to Target") or "")
            lie = parse_signed(row.get("Club Lie") or "")
            loft = parse_signed(row.get("Club Loft") or "")
            speed_impact = parse_float(row.get("Speed at Impact") or "")
            v_impact = parse_float(row.get("Vertical Impact") or "")
            h_impact = parse_float(row.get("Horizontal Impact") or "")
            closure = parse_float(row.get("Closure Rate") or "")

            club_fields = [aoa, path, ftp, ftt, lie, loft, speed_impact, v_impact, h_impact, closure]
            has_club = 1 if any(v is not None and v != 0.0 for v in club_fields) else 0
            if not has_club:
                aoa = path = ftp = ftt = lie = loft = speed_impact = v_impact = h_impact = closure = None
            else:
                lie = nonzero_or_none(lie)
                speed_impact = nonzero_or_none(speed_impact)
                v_impact = nonzero_or_none(v_impact)
                h_impact = nonzero_or_none(h_impact)
                closure = nonzero_or_none(closure)

            if update_player:
                cur = conn.execute(
                    "UPDATE shots SET player = ?, player_source = ? WHERE shot_key = ?",
                    (player, player_source, shot_key),
                )
                if cur.rowcount > 0:
                    updated += 1
                    continue

            cur = conn.execute(
                """
                INSERT OR IGNORE INTO shots(
                    shot_key, session_id, player, player_source, handedness, mode, source, source_file,
                    course_name, round_started_at, shot_at, hole, shot_number, global_shot_number, club,
                    club_speed_mph, ball_speed_mph, smash_factor, carry_yd, total_yd, offline_yd,
                    peak_height_yd, desc_angle_deg, hla_deg, vla_deg, back_spin_rpm, total_spin_rpm,
                    spin_axis_deg, side_spin_rpm, has_club_data, club_aoa_deg, club_path_deg,
                    face_to_path_deg, face_to_target_deg, club_lie_deg, club_loft_deg,
                    speed_at_impact_mph, vertical_impact_mm, horizontal_impact_mm, closure_rate_dps,
                    imported_at
                ) VALUES (
                    ?, ?, ?, ?, ?, ?, 'portal_csv', ?,
                    ?, ?, ?, ?, ?, ?, ?,
                    ?, ?, ?, ?, ?, ?,
                    ?, ?, ?, ?, ?, ?,
                    ?, ?, ?, ?, ?,
                    ?, ?, ?, ?,
                    ?, ?, ?, ?,
                    ?
                )
                """,
                (
                    shot_key,
                    session_id,
                    player,
                    player_source,
                    hand,
                    mode,
                    source_name,
                    course_name,
                    round_started_at,
                    shot_at,
                    parse_int(row.get("Hole") or ""),
                    parse_int(row.get("Shot Number") or ""),
                    parse_int(row.get("Global Shot Number") or ""),
                    (row.get("Club Name") or "").strip(),
                    club_speed,
                    ball_speed,
                    smash,
                    carry,
                    total,
                    offline,
                    peak_height,
                    desc_angle,
                    hla,
                    vla,
                    back_spin,
                    total_spin,
                    spin_axis,
                    side_spin,
                    has_club,
                    aoa,
                    path,
                    ftp,
                    ftt,
                    lie,
                    loft,
                    speed_impact,
                    v_impact,
                    h_impact,
                    closure,
                    now_iso,
                ),
            )
            if cur.rowcount == 1:
                inserted += 1
            else:
                skipped += 1

            if course_name:
                courses.add(course_name)
            if shot_at:
                if min_ts is None or shot_at < min_ts:
                    min_ts = shot_at
                if max_ts is None or shot_at > max_ts:
                    max_ts = shot_at

    return {
        "file": source_name,
        "player": player,
        "inserted": inserted,
        "skipped_duplicates": skipped,
        "updated": updated,
        "courses": len(courses),
        "min_shot_at": min_ts,
        "max_shot_at": max_ts,
    }


def list_players(conn: sqlite3.Connection) -> list[dict]:
    rows = conn.execute(
        """
        SELECT p.name, p.hand, p.is_default_range, COUNT(s.shot_key) AS shot_count
        FROM players p
        LEFT JOIN shots s ON LOWER(s.player) = LOWER(p.name)
        GROUP BY p.name
        ORDER BY shot_count DESC, p.name ASC
        """
    )
    return [dict(r) for r in rows]


def recent_shots(
    conn: sqlite3.Connection,
    player: Optional[str] = None,
    mode: Optional[str] = None,
    club: Optional[str] = None,
    session_id: Optional[str] = None,
    handedness: Optional[str] = None,
    has_club_data: Optional[int] = None,
    min_aoa: Optional[float] = None,
    max_aoa: Optional[float] = None,
    min_ball_speed: Optional[float] = None,
    max_ball_speed: Optional[float] = None,
    date_from: Optional[str] = None,
    date_to: Optional[str] = None,
    limit: int = 200,
) -> list[dict]:
    clauses = []
    params: list = []
    if player:
        clauses.append("LOWER(player) = LOWER(?)")
        params.append(player)
    if mode:
        clauses.append("mode = ?")
        params.append(mode)
    if club:
        clauses.append("UPPER(club) = UPPER(?)")
        params.append(club)
    if session_id:
        clauses.append("session_id = ?")
        params.append(session_id)
    if handedness:
        h = handedness.strip().upper()
        if h in ("LH", "RH"):
            clauses.append("handedness = ?")
            params.append(h)
        elif h == "UNSET":
            clauses.append("handedness IS NULL")
    if has_club_data in (0, 1):
        clauses.append("has_club_data = ?")
        params.append(has_club_data)
    if min_aoa is not None:
        clauses.append("club_aoa_deg >= ?")
        params.append(min_aoa)
    if max_aoa is not None:
        clauses.append("club_aoa_deg <= ?")
        params.append(max_aoa)
    if min_ball_speed is not None:
        clauses.append("ball_speed_mph >= ?")
        params.append(min_ball_speed)
    if max_ball_speed is not None:
        clauses.append("ball_speed_mph <= ?")
        params.append(max_ball_speed)
    if date_from:
        clauses.append("substr(shot_at, 1, 10) >= ?")
        params.append(date_from[:10])
    if date_to:
        clauses.append("substr(shot_at, 1, 10) <= ?")
        params.append(date_to[:10])
    where = f"WHERE {' AND '.join(clauses)}" if clauses else ""
    sql = f"""
        SELECT shot_key, session_id, player, player_source, handedness, mode, course_name, shot_at,
               hole, shot_number, club, ball_speed_mph, carry_yd, total_yd, offline_yd,
               hla_deg, vla_deg, total_spin_rpm, spin_axis_deg, has_club_data,
               club_aoa_deg, club_path_deg, face_to_path_deg, face_to_target_deg, club_loft_deg
        FROM shots
        {where}
        ORDER BY shot_at DESC, global_shot_number DESC
        LIMIT ?
    """
    params.append(limit)
    return [dict(r) for r in conn.execute(sql, params)]


def classify_range_shot(shot: dict) -> dict:
    """Heuristically suggest golfer for a driving range shot based on club, speed, sticker, and AoA."""
    club = (shot.get("club") or "").strip().upper()
    ball = shot.get("ball_speed_mph")
    has_club = bool(shot.get("has_club_data"))
    aoa = shot.get("club_aoa_deg")
    current = shot.get("player") or "Miles"

    # High-confidence Miles rule: >135 mph ball speed (or >130 mph with stickered driver)
    if ball is not None and ball >= 135.0:
        return {
            "shot_key": shot["shot_key"],
            "current_player": current,
            "suggested_player": "Miles",
            "confidence": "high",
            "reason": f"Ball speed {ball:.1f} mph (>135)",
        }

    # High-confidence Nolan rule: Driver/Wood without club sticker and slower ball speed
    if club in ("DR", "W3", "W5", "H3") and not has_club and ball is not None and ball < 105.0:
        return {
            "shot_key": shot["shot_key"],
            "current_player": current,
            "suggested_player": "Nolan",
            "confidence": "high",
            "reason": f"No {club} sticker + {ball:.1f} mph",
        }

    # High-confidence Kimberly rule: High upward AoA (>= +1.8° U) and ball speed <= 126 mph
    if has_club and aoa is not None and aoa >= 1.8 and (ball is None or ball <= 126.0):
        return {
            "shot_key": shot["shot_key"],
            "current_player": current,
            "suggested_player": "Kimberly",
            "confidence": "high" if aoa >= 2.2 else "medium",
            "reason": f"High upward AoA (+{aoa:.1f}° U, {ball:.1f} mph)" if ball is not None else f"High upward AoA (+{aoa:.1f}° U)",
        }

    # Medium-confidence Miles rule: Stickered downward AoA with mid-to-high ball speed
    if has_club and aoa is not None and aoa <= -0.5 and ball is not None and ball >= 105.0:
        return {
            "shot_key": shot["shot_key"],
            "current_player": current,
            "suggested_player": "Miles",
            "confidence": "medium",
            "reason": f"Stickered downward AoA ({aoa:.1f}° D, {ball:.1f} mph)",
        }

    return {
        "shot_key": shot["shot_key"],
        "current_player": current,
        "suggested_player": current,
        "confidence": "low",
        "reason": "No strong override signal",
    }


def suggest_range_golfers(conn: sqlite3.Connection, shot_keys: list[str]) -> list[dict]:
    keys = [str(k).strip() for k in shot_keys if str(k).strip()]
    if not keys:
        return []
    placeholders = ",".join("?" for _ in keys)
    rows = conn.execute(
        f"""
        SELECT shot_key, player, club, ball_speed_mph, carry_yd, has_club_data, club_aoa_deg, club_path_deg
        FROM shots
        WHERE shot_key IN ({placeholders})
        """,
        keys,
    ).fetchall()
    return [classify_range_shot(dict(r)) for r in rows]


def apply_shot_assignments(conn: sqlite3.Connection, assignments: list[dict]) -> int:
    """Apply per-shot player reassignments: [{'shot_key': ..., 'player': ...}, ...]."""
    by_player: dict[str, list[str]] = {}
    for item in assignments:
        key = str(item.get("shot_key") or "").strip()
        player = str(item.get("player") or "").strip()
        if key and player:
            by_player.setdefault(player, []).append(key)
    total = 0
    for player, keys in by_player.items():
        total += reassign_shots(conn, keys, player)
    return total


def export_clean_csv_text(
    conn: sqlite3.Connection,
    player: Optional[str] = None,
    mode: Optional[str] = None,
    date_from: Optional[str] = None,
    date_to: Optional[str] = None,
) -> tuple[str, int]:
    clauses = []
    params: list = []
    if player:
        clauses.append("LOWER(player) = LOWER(?)")
        params.append(player)
    if mode:
        clauses.append("mode = ?")
        params.append(mode)
    if date_from:
        clauses.append("substr(shot_at, 1, 10) >= ?")
        params.append(date_from[:10])
    if date_to:
        clauses.append("substr(shot_at, 1, 10) <= ?")
        params.append(date_to[:10])
    where = f"WHERE {' AND '.join(clauses)}" if clauses else ""
    sql = f"SELECT {', '.join(EXPORT_COLUMNS)} FROM shots {where} ORDER BY shot_at DESC, global_shot_number DESC"
    buf = io.StringIO(newline="")
    writer = csv.writer(buf)
    writer.writerow(EXPORT_COLUMNS)
    count = 0
    for row in conn.execute(sql, params):
        writer.writerow(["" if row[col] is None else row[col] for col in EXPORT_COLUMNS])
        count += 1
    return buf.getvalue(), count


def export_clean_csv(
    conn: sqlite3.Connection,
    out_path: Path,
    player: Optional[str] = None,
    mode: Optional[str] = None,
    date_from: Optional[str] = None,
    date_to: Optional[str] = None,
) -> int:
    clauses = []
    params: list = []
    if player:
        clauses.append("LOWER(player) = LOWER(?)")
        params.append(player)
    if mode:
        clauses.append("mode = ?")
        params.append(mode)
    if date_from:
        clauses.append("substr(shot_at, 1, 10) >= ?")
        params.append(date_from[:10])
    if date_to:
        clauses.append("substr(shot_at, 1, 10) <= ?")
        params.append(date_to[:10])
    where = f"WHERE {' AND '.join(clauses)}" if clauses else ""
    sql = f"SELECT {', '.join(EXPORT_COLUMNS)} FROM shots {where} ORDER BY shot_at DESC, global_shot_number DESC"

    out_path.parent.mkdir(parents=True, exist_ok=True)
    tmp_path = out_path.with_suffix(out_path.suffix + ".tmp")
    count = 0
    with tmp_path.open("w", encoding="utf-8", newline="") as f:
        writer = csv.writer(f)
        writer.writerow(EXPORT_COLUMNS)
        for row in conn.execute(sql, params):
            writer.writerow(["" if row[col] is None else row[col] for col in EXPORT_COLUMNS])
            count += 1
    tmp_path.replace(out_path)
    return count


def import_jsonl_file(conn: sqlite3.Connection, jsonl_path: Path) -> dict:
    now_iso = dt.datetime.now(dt.timezone.utc).isoformat(timespec="seconds")
    inserted = 0
    skipped = 0
    invalid = 0

    with jsonl_path.open("r", encoding="utf-8", errors="replace") as f:
        with conn:
            for line in f:
                s = line.strip()
                if not s:
                    continue
                try:
                    rec = json.loads(s)
                except json.JSONDecodeError:
                    invalid += 1
                    continue
                rec_type = str(rec.get("record_type") or "shot").strip().lower()

                if rec_type == "round_handicap":
                    hcp_id = rec.get("hcp_id")
                    if hcp_id is None:
                        invalid += 1
                        continue
                    player = str(rec.get("player") or "Miles").strip() or "Miles"
                    upsert_player(conn, player, None)
                    rh = rec.get("round_handicap")
                    is_glitch = 1 if (rh is None or float(rh) < -10.0 or float(rh) > 54.0) else 0
                    cur = conn.execute(
                        """
                        INSERT INTO round_handicaps(
                            hcp_id, user_guid, player, round_id, created_at,
                            course_code, course_name, course_par, course_difficulty,
                            round_handicap, calculated_handicap, number_of_players,
                            active_hole, round_status, is_glitch, imported_at
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT(hcp_id) DO UPDATE SET
                            player = excluded.player,
                            course_name = COALESCE(excluded.course_name, round_handicaps.course_name),
                            course_par = COALESCE(excluded.course_par, round_handicaps.course_par),
                            is_glitch = excluded.is_glitch
                        """,
                        (
                            int(hcp_id),
                            str(rec.get("user_guid") or ""),
                            player,
                            rec.get("round_id"),
                            rec.get("created_at"),
                            rec.get("course_code"),
                            rec.get("course_name"),
                            rec.get("course_par"),
                            rec.get("course_difficulty"),
                            rh,
                            rec.get("calculated_handicap"),
                            rec.get("number_of_players"),
                            rec.get("active_hole"),
                            rec.get("round_status"),
                            is_glitch,
                            now_iso,
                        ),
                    )
                    if cur.rowcount == 1:
                        inserted += 1
                    else:
                        skipped += 1
                    continue

                if rec_type == "skills_test":
                    skills_id = rec.get("skills_id")
                    if skills_id is None:
                        invalid += 1
                        continue
                    player = str(rec.get("player") or "Miles").strip() or "Miles"
                    upsert_player(conn, player, None)
                    cur = conn.execute(
                        """
                        INSERT OR IGNORE INTO skills_tests(
                            skills_id, player, session_at, hcp, metric, score, target_data, imported_at
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                        (
                            int(skills_id),
                            player,
                            rec.get("session_at"),
                            rec.get("hcp"),
                            rec.get("metric"),
                            rec.get("score"),
                            rec.get("target_data"),
                            now_iso,
                        ),
                    )
                    if cur.rowcount == 1:
                        inserted += 1
                    else:
                        skipped += 1
                    continue

                shot_key = str(rec.get("shot_key") or "").strip()
                if not shot_key:
                    invalid += 1
                    continue

                player = str(rec.get("player") or "Miles").strip() or "Miles"
                player_source = str(rec.get("player_source") or "default")
                if player_source not in ("explicit", "default", "reassigned"):
                    player_source = "default"
                mode = str(rec.get("mode") or "range")
                if mode not in ("course", "range"):
                    mode = "range"
                source = str(rec.get("source") or "gspro_live")
                course_name = str(rec.get("course_name") or ("Driving Range" if mode == "range" else "")).strip()
                round_started_at = rec.get("round_started_at")
                shot_at = rec.get("shot_at")
                session_id = str(rec.get("session_id") or "").strip()
                if not session_id:
                    session_id = make_session_id(mode, course_name, round_started_at or (shot_at or "")[:13], player)

                upsert_player(conn, player, rec.get("hand"))
                conn.execute(
                    """
                    INSERT OR IGNORE INTO sessions(session_id, mode, course_name, started_at, source, player, player_source)
                    VALUES(?, ?, ?, ?, ?, ?, ?)
                    """,
                    (session_id, mode, course_name, round_started_at or shot_at, source, player, player_source),
                )

                # If user already reassigned this session in the GUI, respect the session's assigned player!
                sess_row = conn.execute(
                    "SELECT player, player_source FROM sessions WHERE session_id = ?",
                    (session_id,),
                ).fetchone()
                if sess_row and sess_row["player_source"] == "reassigned":
                    player = sess_row["player"]
                    player_source = "reassigned"

                handedness = rec.get("handedness")
                if isinstance(handedness, str):
                    handedness = handedness.strip().upper()
                    if handedness not in ("LH", "RH"):
                        handedness = None
                else:
                    handedness = None

                cur = conn.execute(
                    """
                    INSERT OR IGNORE INTO shots(
                        shot_key, session_id, player, player_source, handedness, mode, source, source_file,
                        course_name, round_started_at, shot_at, hole, shot_number, global_shot_number, club,
                        club_speed_mph, ball_speed_mph, smash_factor, carry_yd, total_yd, offline_yd,
                        peak_height_yd, desc_angle_deg, hla_deg, vla_deg, back_spin_rpm, total_spin_rpm,
                        spin_axis_deg, side_spin_rpm, has_club_data, club_aoa_deg, club_path_deg,
                        face_to_path_deg, face_to_target_deg, club_lie_deg, club_loft_deg,
                        speed_at_impact_mph, vertical_impact_mm, horizontal_impact_mm, closure_rate_dps,
                        round_id, user_guid, hole_par, hole_result, shot_result,
                        starting_surface, ending_surface, distance_to_pin_m,
                        is_putt, is_gimme, is_holed, water_hit, leaves_hit, hit_flag,
                        imported_at
                    ) VALUES (
                        ?, ?, ?, ?, ?, ?, ?, ?,
                        ?, ?, ?, ?, ?, ?, ?,
                        ?, ?, ?, ?, ?, ?,
                        ?, ?, ?, ?, ?, ?,
                        ?, ?, ?, ?, ?,
                        ?, ?, ?, ?,
                        ?, ?, ?, ?,
                        ?, ?, ?, ?, ?,
                        ?, ?, ?,
                        ?, ?, ?, ?, ?, ?,
                        ?
                    )
                    """,
                    (
                        shot_key,
                        session_id,
                        player,
                        player_source,
                        handedness,
                        mode,
                        source,
                        jsonl_path.name,
                        course_name,
                        round_started_at,
                        shot_at,
                        rec.get("hole"),
                        rec.get("shot_number"),
                        rec.get("global_shot_number"),
                        rec.get("club"),
                        rec.get("club_speed_mph"),
                        rec.get("ball_speed_mph"),
                        rec.get("smash_factor"),
                        rec.get("carry_yd"),
                        rec.get("total_yd"),
                        rec.get("offline_yd"),
                        rec.get("peak_height_yd"),
                        rec.get("desc_angle_deg"),
                        rec.get("hla_deg"),
                        rec.get("vla_deg"),
                        rec.get("back_spin_rpm"),
                        rec.get("total_spin_rpm"),
                        rec.get("spin_axis_deg"),
                        rec.get("side_spin_rpm"),
                        1 if rec.get("has_club_data") else 0,
                        rec.get("club_aoa_deg"),
                        rec.get("club_path_deg"),
                        rec.get("face_to_path_deg"),
                        rec.get("face_to_target_deg"),
                        rec.get("club_lie_deg"),
                        rec.get("club_loft_deg"),
                        rec.get("speed_at_impact_mph"),
                        rec.get("vertical_impact_mm"),
                        rec.get("horizontal_impact_mm"),
                        rec.get("closure_rate_dps"),
                        rec.get("round_id"),
                        rec.get("user_guid"),
                        rec.get("hole_par"),
                        rec.get("hole_result"),
                        rec.get("shot_result"),
                        rec.get("starting_surface"),
                        rec.get("ending_surface"),
                        rec.get("distance_to_pin_m"),
                        rec.get("is_putt"),
                        rec.get("is_gimme"),
                        rec.get("is_holed"),
                        rec.get("water_hit"),
                        rec.get("leaves_hit"),
                        rec.get("hit_flag"),
                        now_iso,
                    ),
                )
                if cur.rowcount == 1:
                    inserted += 1
                else:
                    skipped += 1

    return {"file": jsonl_path.name, "inserted": inserted, "skipped": skipped, "invalid": invalid}


def sync_nas_inbox(
    conn: sqlite3.Connection,
    nas_dir: Path,
    local_csv: Optional[Path] = None,
) -> dict:
    inbox = nas_dir / "inbox"
    exports = nas_dir / "exports"
    result = {
        "nas_dir": str(nas_dir),
        "available": nas_dir.exists(),
        "files_checked": 0,
        "files_synced": 0,
        "inserted": 0,
        "skipped": 0,
        "exported_nas_csv": False,
    }
    if not nas_dir.exists():
        return result

    inbox.mkdir(parents=True, exist_ok=True)
    exports.mkdir(parents=True, exist_ok=True)

    now_iso = dt.datetime.now(dt.timezone.utc).isoformat(timespec="seconds")
    jsonl_files = sorted(p for p in inbox.glob("*.jsonl") if p.is_file())
    for jf in jsonl_files:
        result["files_checked"] += 1
        st = jf.stat()
        prev = conn.execute(
            "SELECT size, mtime FROM sync_state WHERE file_path = ?",
            (str(jf),),
        ).fetchone()
        if prev and prev["size"] == st.st_size and abs(prev["mtime"] - st.st_mtime) < 0.001:
            continue
        res = import_jsonl_file(conn, jf)
        result["files_synced"] += 1
        result["inserted"] += res["inserted"]
        result["skipped"] += res["skipped"]
        with conn:
            conn.execute(
                """
                INSERT INTO sync_state(file_path, size, mtime, last_synced)
                VALUES(?, ?, ?, ?)
                ON CONFLICT(file_path) DO UPDATE SET
                    size = excluded.size,
                    mtime = excluded.mtime,
                    last_synced = excluded.last_synced
                """,
                (str(jf), st.st_size, st.st_mtime, now_iso),
            )

    nas_csv = exports / "gspro_shots.csv"
    if result["inserted"] > 0 or not nas_csv.exists():
        export_clean_csv(conn, nas_csv)
        result["exported_nas_csv"] = True
        if local_csv is not None:
            export_clean_csv(conn, local_csv)

    return result


def list_sessions(
    conn: sqlite3.Connection,
    player: Optional[str] = None,
    mode: Optional[str] = None,
    date_from: Optional[str] = None,
    date_to: Optional[str] = None,
    limit: int = 30,
) -> list[sqlite3.Row]:
    clauses = []
    params: list = []
    if player:
        clauses.append("LOWER(sh.player) = LOWER(?)")
        params.append(player)
    if mode:
        clauses.append("s.mode = ?")
        params.append(mode)
    if date_from:
        clauses.append("substr(COALESCE(sh.shot_at, s.started_at), 1, 10) >= ?")
        params.append(date_from[:10])
    if date_to:
        clauses.append("substr(COALESCE(sh.shot_at, s.started_at), 1, 10) <= ?")
        params.append(date_to[:10])
    where = f"WHERE {' AND '.join(clauses)}" if clauses else ""
    sql = f"""
        SELECT s.session_id, s.mode, s.player, s.player_source, s.course_name,
               s.started_at, COUNT(sh.shot_key) AS shot_count,
               GROUP_CONCAT(DISTINCT sh.player) AS players_in_session,
               MIN(sh.shot_at) AS first_shot, MAX(sh.shot_at) AS last_shot
        FROM sessions s
        JOIN shots sh ON sh.session_id = s.session_id
        {where}
        GROUP BY s.session_id
        ORDER BY COALESCE(s.started_at, first_shot) DESC
        LIMIT ?
    """
    params.append(limit)
    return list(conn.execute(sql, params))


def reassign_session(conn: sqlite3.Connection, session_id: str, new_player: str) -> int:
    upsert_player(conn, new_player, None)
    with conn:
        conn.execute(
            "UPDATE sessions SET player = ?, player_source = 'reassigned' WHERE session_id = ?",
            (new_player, session_id),
        )
        cur = conn.execute(
            "UPDATE shots SET player = ?, player_source = 'reassigned' WHERE session_id = ?",
            (new_player, session_id),
        )
    return cur.rowcount


def reassign_shots(conn: sqlite3.Connection, shot_keys: list[str], new_player: str) -> int:
    keys = [str(k).strip() for k in shot_keys if str(k).strip()]
    if not keys:
        return 0
    upsert_player(conn, new_player, None)
    placeholders = ",".join("?" for _ in keys)
    with conn:
        cur = conn.execute(
            f"UPDATE shots SET player = ?, player_source = 'reassigned' WHERE shot_key IN ({placeholders})",
            [new_player, *keys],
        )
        # If every shot in an affected session now belongs to a single player, keep sessions table in sync
        sess_rows = conn.execute(
            f"SELECT DISTINCT session_id FROM shots WHERE shot_key IN ({placeholders})",
            keys,
        ).fetchall()
        for sr in sess_rows:
            sid = sr["session_id"]
            distinct = [
                r["player"]
                for r in conn.execute("SELECT DISTINCT player FROM shots WHERE session_id = ?", (sid,))
            ]
            if len(distinct) == 1:
                conn.execute(
                    "UPDATE sessions SET player = ?, player_source = 'reassigned' WHERE session_id = ?",
                    (distinct[0], sid),
                )
    return cur.rowcount


def club_stats(
    conn: sqlite3.Connection,
    player: Optional[str] = None,
    mode: Optional[str] = None,
    date_from: Optional[str] = None,
    date_to: Optional[str] = None,
) -> list[dict]:
    clauses = ["club IS NOT NULL", "club != ''"]
    params: list = []
    if player:
        clauses.append("LOWER(player) = LOWER(?)")
        params.append(player)
    if mode:
        clauses.append("mode = ?")
        params.append(mode)
    if date_from:
        clauses.append("substr(shot_at, 1, 10) >= ?")
        params.append(date_from[:10])
    if date_to:
        clauses.append("substr(shot_at, 1, 10) <= ?")
        params.append(date_to[:10])
    where = "WHERE " + " AND ".join(clauses)
    rows = list(
        conn.execute(
            f"""
            SELECT club, ball_speed_mph, carry_yd, total_yd, offline_yd,
                   total_spin_rpm, has_club_data, club_aoa_deg, club_path_deg, face_to_path_deg
            FROM shots {where}
            """,
            params,
        )
    )
    by_club: dict[str, list[sqlite3.Row]] = {}
    for r in rows:
        by_club.setdefault(r["club"], []).append(r)

    def avg(vals: Iterable[Optional[float]]) -> Optional[float]:
        clean = [v for v in vals if v is not None]
        return round(sum(clean) / len(clean), 1) if clean else None

    def med(vals: Iterable[Optional[float]]) -> Optional[float]:
        clean = [v for v in vals if v is not None]
        return round(statistics.median(clean), 1) if clean else None

    summary = []
    for club, items in by_club.items():
        club_rows = [x for x in items if x["has_club_data"]]
        summary.append(
            {
                "club": club,
                "shots": len(items),
                "med_carry": med(x["carry_yd"] for x in items),
                "avg_carry": avg(x["carry_yd"] for x in items),
                "avg_total": avg(x["total_yd"] for x in items),
                "avg_ball_mph": avg(x["ball_speed_mph"] for x in items),
                "avg_offline": avg(x["offline_yd"] for x in items),
                "avg_spin": avg(x["total_spin_rpm"] for x in items),
                "club_shots": len(club_rows),
                "avg_path": avg(x["club_path_deg"] for x in club_rows),
                "avg_ftp": avg(x["face_to_path_deg"] for x in club_rows),
                "avg_aoa": avg(x["club_aoa_deg"] for x in club_rows),
            }
        )
    summary.sort(key=lambda d: d["med_carry"] or 0.0, reverse=True)
    return summary


def compute_whs_index(differentials: list[float]) -> Optional[float]:
    """Compute a clean WHS Handicap Index from the most recent up to 20 round differentials."""
    recent = [float(d) for d in differentials[:20] if d is not None]
    n = len(recent)
    if n == 0:
        return None
    # Standard WHS Best-N-of-Last-20 count
    if n >= 20:
        k = 8
    elif n == 19:
        k = 7
    elif n >= 17:
        k = 6
    elif n >= 15:
        k = 5
    elif n >= 12:
        k = 4
    elif n >= 9:
        k = 3
    elif n >= 6:
        k = 2
    else:
        k = 1
    best = sorted(recent)[:k]
    return round(sum(best) / len(best), 1)


def handicap_summary(
    conn: sqlite3.Connection,
    player: Optional[str] = None,
    date_from: Optional[str] = None,
    date_to: Optional[str] = None,
    limit: int = 60,
) -> dict:
    clauses = []
    params: list = []
    if player:
        clauses.append("LOWER(player) = LOWER(?)")
        params.append(player)
    if date_from:
        clauses.append("substr(created_at, 1, 10) >= ?")
        params.append(date_from[:10])
    if date_to:
        clauses.append("substr(created_at, 1, 10) <= ?")
        params.append(date_to[:10])
    where = f"WHERE {' AND '.join(clauses)}" if clauses else ""
    rows = [
        dict(r)
        for r in conn.execute(
            f"""
            SELECT hcp_id, user_guid, player, round_id, created_at,
                   course_code, course_name, course_par, course_difficulty,
                   round_handicap, calculated_handicap, number_of_players,
                   active_hole, round_status, is_glitch
            FROM round_handicaps
            {where}
            ORDER BY created_at DESC, hcp_id DESC
            """,
            params,
        )
    ]
    by_player: dict[str, list[dict]] = {}
    for r in rows:
        by_player.setdefault(r["player"], []).append(r)

    player_summaries = []
    for pname, items in by_player.items():
        clean = [x for x in items if not x["is_glitch"] and x["round_handicap"] is not None]
        glitches = [x for x in items if x["is_glitch"]]
        diffs = [float(x["round_handicap"]) for x in clean]
        recent20 = diffs[:20]
        whs = compute_whs_index(diffs)
        avg20 = round(sum(recent20) / len(recent20), 1) if recent20 else None
        best_row = min(clean, key=lambda x: float(x["round_handicap"])) if clean else None
        player_summaries.append(
            {
                "player": pname,
                "clean_whs_index": whs,
                "avg_diff_20": avg20,
                "best_diff": round(float(best_row["round_handicap"]), 1) if best_row else None,
                "best_course": best_row["course_name"] if best_row else None,
                "best_date": (best_row["created_at"] or "")[:10] if best_row else None,
                "gspro_raw_index": round(float(items[0]["calculated_handicap"]), 1)
                if items and items[0]["calculated_handicap"] is not None
                else None,
                "clean_rounds": len(clean),
                "glitch_rounds": len(glitches),
                "latest_date": (items[0]["created_at"] or "")[:10] if items else None,
            }
        )
    player_summaries.sort(key=lambda d: (-d["clean_rounds"], d["player"]))
    return {
        "players": player_summaries,
        "rounds": rows[:limit],
        "total_rounds": len(rows),
    }


def list_skills_tests(
    conn: sqlite3.Connection,
    player: Optional[str] = None,
    limit: int = 50,
) -> list[dict]:
    clauses = []
    params: list = []
    if player:
        clauses.append("LOWER(player) = LOWER(?)")
        params.append(player)
    where = f"WHERE {' AND '.join(clauses)}" if clauses else ""
    params.append(limit)
    rows = conn.execute(
        f"""
        SELECT skills_id, player, session_at, hcp, metric, score, target_data
        FROM skills_tests
        {where}
        ORDER BY session_at DESC, skills_id DESC
        LIMIT ?
        """,
        params,
    )
    return [dict(r) for r in rows]


def fmt(val: Optional[float], suffix: str = "") -> str:
    return "-" if val is None else f"{val:.1f}{suffix}"


def main(argv: Optional[list[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="GSPro SQLite Shot Archive & Clean CSV Exporter")
    parser.add_argument("--db", type=Path, default=DEFAULT_DB, help=f"SQLite DB path (default: {DEFAULT_DB})")
    sub = parser.add_subparsers(dest="cmd", required=True)

    p_imp = sub.add_parser("import-csv", help="Import one or more GSPro portal CSV files")
    p_imp.add_argument("files", nargs="+", type=Path)
    p_imp.add_argument("--player", required=True, help="Golfer name for these shots (e.g. Miles)")
    p_imp.add_argument("--hand", choices=["LH", "RH"], help="Golfer handedness (optional)")
    p_imp.add_argument("--mode", choices=["course", "range"], help="Force mode (default: auto-detect)")
    p_imp.add_argument("--player-source", choices=["explicit", "default"], default="explicit")
    p_imp.add_argument("--update-player", action="store_true", help="Relabel existing shot_keys to this player")
    p_imp.add_argument("--csv-out", type=Path, help="Clean CSV path to refresh after import")
    p_imp.add_argument("--no-export", action="store_true", help="Skip refreshing the clean CSV")

    p_exp = sub.add_parser("export-csv", help="Export clean CSV from SQLite")
    p_exp.add_argument("--out", type=Path, help="Output CSV path (default: <db-dir>/gspro_shots.csv)")
    p_exp.add_argument("--player", help="Filter by player name")
    p_exp.add_argument("--mode", choices=["course", "range"], help="Filter by mode")

    p_sess = sub.add_parser("sessions", help="List recorded rounds and range sessions")
    p_sess.add_argument("--player", help="Filter by player name")
    p_sess.add_argument("--mode", choices=["course", "range"], help="Filter by mode")
    p_sess.add_argument("--limit", type=int, default=30)

    p_reas = sub.add_parser("reassign", help="Reassign a session (e.g. driving range) to another player")
    p_reas.add_argument("--session", required=True, help="session_id from `sessions` command")
    p_reas.add_argument("--to", required=True, help="New player name (e.g. Guest or Excluded)")
    p_reas.add_argument("--no-export", action="store_true")

    p_stat = sub.add_parser("stats", help="Show per-club summary stats")
    p_stat.add_argument("--player", help="Filter by player name")
    p_stat.add_argument("--mode", choices=["course", "range"], help="Filter by mode")

    p_sync = sub.add_parser("sync-nas", help="Sync live JSONL shot logs from NAS inbox and refresh NAS clean CSV")
    p_sync.add_argument("--nas", type=Path, default=DEFAULT_NAS_DIR, help=f"NAS directory (default: {DEFAULT_NAS_DIR})")

    p_hcp = sub.add_parser("handicap", help="Show WHS Handicap Index & recent round differentials")
    p_hcp.add_argument("--player", help="Filter by player name")
    p_hcp.add_argument("--limit", type=int, default=20)

    args = parser.parse_args(argv)
    conn = open_db(args.db)
    default_csv = args.db.with_suffix(".csv")

    if args.cmd == "sync-nas":
        res = sync_nas_inbox(conn, args.nas, local_csv=default_csv)
        if not res["available"]:
            print(f"NAS path not mounted/available: {res['nas_dir']}")
            return 1
        print(
            f"NAS sync ({res['nas_dir']}): checked {res['files_checked']} files, "
            f"synced {res['files_synced']} changed, +{res['inserted']} new, {res['skipped']} duplicates skipped"
        )
        return 0

    if args.cmd == "import-csv":
        for fpath in args.files:
            res = import_portal_csv(
                conn,
                fpath,
                player=args.player,
                hand=args.hand,
                explicit_mode=args.mode,
                player_source=args.player_source,
                update_player=args.update_player,
            )
            print(
                f"{Path(res['file']).name}: +{res['inserted']} new, "
                f"{res['skipped_duplicates']} duplicates skipped"
                + (f", {res['updated']} updated" if res["updated"] else "")
                + f" | player={res['player']} | {res['courses']} courses "
                + f"({(res['min_shot_at'] or '?')[:10]} -> {(res['max_shot_at'] or '?')[:10]})"
            )
        if not args.no_export:
            out_csv = args.csv_out or default_csv
            total = export_clean_csv(conn, out_csv)
            print(f"Exported {total} total shots -> {out_csv}")
        return 0

    if args.cmd == "export-csv":
        out_csv = args.out or default_csv
        total = export_clean_csv(conn, out_csv, player=args.player, mode=args.mode)
        print(f"Exported {total} shots -> {out_csv}")
        return 0

    if args.cmd == "sessions":
        rows = list_sessions(conn, player=args.player, mode=args.mode, limit=args.limit)
        print(f"{'SESSION_ID':<28} {'MODE':<7} {'PLAYER':<14} {'SRC':<10} {'SHOTS':>5}  {'STARTED':<19}  COURSE")
        for r in rows:
            print(
                f"{r['session_id']:<28} {r['mode']:<7} {r['player']:<14} "
                f"{r['player_source']:<10} {r['shot_count']:>5}  {(r['started_at'] or '')[:19]:<19}  {r['course_name'] or ''}"
            )
        return 0

    if args.cmd == "reassign":
        n = reassign_session(conn, args.session, args.to)
        print(f"Reassigned {n} shots in session {args.session} -> {args.to}")
        if not args.no_export:
            total = export_clean_csv(conn, default_csv)
            print(f"Refreshed {total} shots -> {default_csv}")
        return 0

    if args.cmd == "handicap":
        hsum = handicap_summary(conn, player=args.player, limit=args.limit)
        if not hsum["players"]:
            print("No round handicaps recorded yet.")
            return 0
        print(f"{'PLAYER':<14} {'WHS_IDX':>8} {'AVG20':>7} {'BEST':>7} {'GSPRO_RAW':>10} {'CLEAN':>6} {'GLITCH':>6}")
        for p in hsum["players"]:
            print(
                f"{p['player']:<14} {fmt(p['clean_whs_index']):>8} {fmt(p['avg_diff_20']):>7} "
                f"{fmt(p['best_diff']):>7} {fmt(p['gspro_raw_index']):>10} "
                f"{p['clean_rounds']:>6} {p['glitch_rounds']:>6}"
            )
        print()
        print(f"{'DATE':<10} {'PLAYER':<12} {'DIFF':>6} {'RAW':>6} {'PAR':>4} {'FLAG':<7} COURSE")
        for r in hsum["rounds"]:
            flag = "GLITCH" if r["is_glitch"] else "OK"
            par = str(r["course_par"]) if r["course_par"] else "-"
            print(
                f"{(r['created_at'] or '')[:10]:<10} {r['player']:<12} {fmt(r['round_handicap']):>6} "
                f"{fmt(r['calculated_handicap']):>6} {par:>4} {flag:<7} {r['course_name'] or r['course_code'] or ''}"
            )
        return 0

    if args.cmd == "stats":
        summary = club_stats(conn, player=args.player, mode=args.mode)
        if not summary:
            print("No shots found.")
            return 0
        print(
            f"{'CLUB':<6} {'N':>5} {'MED_C':>7} {'AVG_C':>7} {'TOTAL':>7} "
            f"{'BALL':>6} {'OFF':>7} {'SPIN':>6} {'CLUB_N':>6} {'PATH':>6} {'FTP':>6} {'AOA':>6}"
        )
        for d in summary:
            print(
                f"{d['club']:<6} {d['shots']:>5} {fmt(d['med_carry']):>7} {fmt(d['avg_carry']):>7} "
                f"{fmt(d['avg_total']):>7} {fmt(d['avg_ball_mph']):>6} {fmt(d['avg_offline']):>7} "
                f"{fmt(d['avg_spin']):>6} {d['club_shots']:>6} {fmt(d['avg_path']):>6} "
                f"{fmt(d['avg_ftp']):>6} {fmt(d['avg_aoa']):>6}"
            )
        return 0

    return 1


if __name__ == "__main__":
    sys.exit(main())
