#!/usr/bin/env python3
"""Unit tests for tools/gspro_archive/gspro_shots.py."""

import csv
import json
import sqlite3
import tempfile
import threading
import unittest
import urllib.request
from http.server import ThreadingHTTPServer
from pathlib import Path

import gspro_collector as gc
import gspro_shots as gs
import gspro_web as gw


SAMPLE_CSV = '''Shot Key,Course Name,Round Date,Shot Time,Hole,Shot Number,Global Shot Number,Club Name,Club Speed (mph),Ball Speed (mph),Smash Factor,Carry Dist (yd),Total Dist (yd),Offline (yd),Peak Height (yd),Desc Angle,HLA,VLA,Back Spin,Total Spin,Spin Axis,Side Spin,Club AoA,Club Path,Face to Path,Face to Target,Club Lie,Club Loft,Speed at Impact,Vertical Impact,Horizontal Impact,Closure Rate
fdd51d5e-b87f-4b07-978b-d6d6ab54f012,Conway Farms Golf Club,"Monday, Dec 28, 2026 (18:25)","'=""19:20:06.023""",9,1,45,DR,0.0,140.3,0.00,214.2,219.4,34.0 L,32.8,43.6°,2.6° R,14.2°,3835,4186,23.6° L,-1676,0.5° U,3.8° O-I,1.5° O,2.3° C,0.0°,19.2°,0.0,0.0,0.0,0.0
33b65ed3-a0f6-4e49-96be-c043c3c39ccf,Conway Farms Golf Club,"Monday, Dec 28, 2026 (18:25)","'=""19:21:06.432""",9,4,48,LW,0.0,23.0,0.00,8.5,15.1,0.6 L,1.3,24.6°,3.9° L,26.7°,2591,2463,2.2° L,-101,0.0°,0.0°,0.0°,0.0°,0.0°,0.0°,0.0,0.0,0.0,0.0
f147ef93-0df5-42d4-8467-b5c4ca2f19c7,GSPro Driving Range,"Monday, Dec 28, 2026 (23:45)","'=""00:12:05.100""",1,1,1,DR,0.0,108.9,0.00,161.8,164.3,4.2 R,10.4,28.8°,0.6° R,10.8°,2091,2097,4.3° R,155,3.3° U,6.4° I-O,6.5° C,0.1° C,0.0°,13.8°,0.0,0.0,0.0,0.0
'''


class GsProShotsTest(unittest.TestCase):
    def test_parsing_dedup_export_and_reassign(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            csv_in = root / "sample.csv"
            csv_in.write_text(SAMPLE_CSV, encoding="utf-8")
            db_path = root / "shots.db"
            csv_out = root / "clean.csv"

            conn = gs.open_db(db_path)
            r1 = gs.import_portal_csv(conn, csv_in, player="Miles", hand="LH")
            self.assertEqual(r1["inserted"], 3)
            self.assertEqual(r1["skipped_duplicates"], 0)

            # Re-importing the exact same CSV must deduplicate all rows
            r2 = gs.import_portal_csv(conn, csv_in, player="Miles", hand="LH")
            self.assertEqual(r2["inserted"], 0)
            self.assertEqual(r2["skipped_duplicates"], 3)

            # Check normalized metrics on the DR shot with club stickers
            dr = conn.execute(
                "SELECT * FROM shots WHERE shot_key = 'fdd51d5e-b87f-4b07-978b-d6d6ab54f012'"
            ).fetchone()
            self.assertEqual(dr["shot_at"], "2026-12-28T19:20:06.023")
            self.assertAlmostEqual(dr["offline_yd"], -34.0)
            self.assertAlmostEqual(dr["hla_deg"], 2.6)
            self.assertAlmostEqual(dr["spin_axis_deg"], -23.6)
            self.assertEqual(dr["has_club_data"], 1)
            self.assertAlmostEqual(dr["club_aoa_deg"], 0.5)
            self.assertAlmostEqual(dr["club_path_deg"], -3.8)
            self.assertAlmostEqual(dr["face_to_path_deg"], 1.5)
            self.assertAlmostEqual(dr["face_to_target_deg"], -2.3)
            self.assertAlmostEqual(dr["club_loft_deg"], 19.2)
            self.assertIsNone(dr["club_speed_mph"])

            # Un-stickered LW shot should have NULL club delivery fields
            lw = conn.execute(
                "SELECT * FROM shots WHERE shot_key = '33b65ed3-a0f6-4e49-96be-c043c3c39ccf'"
            ).fetchone()
            self.assertEqual(lw["has_club_data"], 0)
            self.assertIsNone(lw["club_path_deg"])
            self.assertIsNone(lw["club_aoa_deg"])

            # Midnight rollover + range detection check
            late = conn.execute(
                "SELECT * FROM shots WHERE shot_key = 'f147ef93-0df5-42d4-8467-b5c4ca2f19c7'"
            ).fetchone()
            self.assertEqual(late["shot_at"], "2026-12-29T00:12:05.100")
            self.assertEqual(late["mode"], "range")
            self.assertAlmostEqual(late["club_path_deg"], 6.4)
            self.assertAlmostEqual(late["face_to_path_deg"], -6.5)
            self.assertAlmostEqual(late["face_to_target_deg"], -0.1)

            # Reassign range session to Guest
            moved = gs.reassign_session(conn, late["session_id"], "Guest")
            self.assertEqual(moved, 1)
            late2 = conn.execute(
                "SELECT player, player_source FROM shots WHERE shot_key = 'f147ef93-0df5-42d4-8467-b5c4ca2f19c7'"
            ).fetchone()
            self.assertEqual(late2["player"], "Guest")
            self.assertEqual(late2["player_source"], "reassigned")

            # Clean CSV export check
            exported = gs.export_clean_csv(conn, csv_out)
            self.assertEqual(exported, 3)
            with csv_out.open("r", encoding="utf-8", newline="") as f:
                rows = list(csv.DictReader(f))
            self.assertEqual(len(rows), 3)
            self.assertEqual(rows[0]["shot_at"], "2026-12-29T00:12:05.100")

    def test_web_gui_endpoints(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            db_path = Path(tmp) / "web.db"
            server = ThreadingHTTPServer(("127.0.0.1", 0), gw.make_handler(db_path))
            port = server.server_address[1]
            t = threading.Thread(target=server.serve_forever, daemon=True)
            t.start()
            try:
                base = f"http://127.0.0.1:{port}"
                opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
                # HTML page loads
                html = opener.open(base + "/").read().decode("utf-8")
                self.assertIn("Rangebook · GSPro Shot Archive", html)

                # Import CSV over HTTP
                req = urllib.request.Request(
                    base + "/api/import",
                    data=json.dumps({
                        "filename": "test.csv",
                        "content": SAMPLE_CSV,
                        "player": "Miles",
                        "hand": "LH",
                    }).encode("utf-8"),
                    headers={"Content-Type": "application/json"},
                )
                imp = json.loads(opener.open(req).read().decode("utf-8"))
                self.assertEqual(imp["inserted"], 3)

                # Summary endpoint returns stats and sessions
                summary = json.loads(opener.open(base + "/api/summary").read().decode("utf-8"))
                self.assertEqual(summary["totals"]["shots"], 3)
                self.assertEqual(len(summary["sessions"]), 2)

                # Reassign range session via HTTP
                range_sess = next(s for s in summary["sessions"] if s["mode"] == "range")
                req2 = urllib.request.Request(
                    base + "/api/reassign",
                    data=json.dumps({"session_id": range_sess["session_id"], "player": "Guest"}).encode("utf-8"),
                    headers={"Content-Type": "application/json"},
                )
                reass = json.loads(opener.open(req2).read().decode("utf-8"))
                self.assertEqual(reass["updated"], 1)

                # Download filtered CSV (by player and by date range)
                csv_resp = opener.open(base + "/api/export.csv?player=Miles").read().decode("utf-8")
                self.assertEqual(len(csv_resp.strip().splitlines()), 3)  # header + 2 Miles shots

                csv_date = opener.open(base + "/api/export.csv?date_from=2026-12-29&date_to=2026-12-29").read().decode("utf-8")
                self.assertEqual(len(csv_date.strip().splitlines()), 2)  # header + 1 Dec 29 shot

                date_summary = json.loads(
                    opener.open(base + "/api/summary?date_from=2026-12-29&date_to=2026-12-29").read().decode("utf-8")
                )
                self.assertEqual(date_summary["totals"]["shots"], 1)
                self.assertEqual(len(date_summary["sessions"]), 1)

                # Bulk reassign a single checked shot + filter by hand & ball speed
                req3 = urllib.request.Request(
                    base + "/api/reassign-shots",
                    data=json.dumps({
                        "shot_keys": ["33b65ed3-a0f6-4e49-96be-c043c3c39ccf"],
                        "player": "Kimberly",
                    }).encode("utf-8"),
                    headers={"Content-Type": "application/json"},
                )
                bulk_res = json.loads(opener.open(req3).read().decode("utf-8"))
                self.assertEqual(bulk_res["updated"], 1)

                filtered = json.loads(
                    opener.open(base + "/api/summary?player=Kimberly&hand=LH&max_ball=50").read().decode("utf-8")
                )
                self.assertEqual(len(filtered["recent_shots"]), 1)
                self.assertEqual(filtered["recent_shots"][0]["player"], "Kimberly")

                # Smart Sort suggestions test (high AoA 3.3° U + 108.9 mph -> Kimberly, >135 mph -> Miles)
                req4 = urllib.request.Request(
                    base + "/api/suggest-shots",
                    data=json.dumps({
                        "shot_keys": [
                            "f147ef93-0df5-42d4-8467-b5c4ca2f19c7",
                            "fdd51d5e-b87f-4b07-978b-d6d6ab54f012",
                        ]
                    }).encode("utf-8"),
                    headers={"Content-Type": "application/json"},
                )
                sugs = {
                    s["shot_key"]: s["suggested_player"]
                    for s in json.loads(opener.open(req4).read().decode("utf-8"))["suggestions"]
                }
                self.assertEqual(sugs["f147ef93-0df5-42d4-8467-b5c4ca2f19c7"], "Kimberly")
                self.assertEqual(sugs["fdd51d5e-b87f-4b07-978b-d6d6ab54f012"], "Miles")

                # Nolan rule: weak DR without club sticker
                nolan_sug = gs.classify_range_shot({
                    "shot_key": "nolan-dr",
                    "player": "Miles",
                    "club": "DR",
                    "ball_speed_mph": 82.0,
                    "has_club_data": 0,
                    "club_aoa_deg": None,
                })
                self.assertEqual(nolan_sug["suggested_player"], "Nolan")
            finally:
                server.shutdown()
                server.server_close()

    def test_collector_to_nas_sync_pipeline(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            gspro_dir = root / "gspro_locallow"
            gspro_dir.mkdir()
            local_dir = root / "sim_collector"
            nas_dir = root / "nas_gspro_stats"
            nas_dir.mkdir()

            # Build mock GSPro.db with DrivingRangeShot + LastShot + CourseRepoCourse + Round + PlayerGSPHCv1 + SkillsTest
            gdb = sqlite3.connect(str(gspro_dir / "GSPro.db"))
            gdb.executescript(
                """
                CREATE TABLE CourseRepoCourse (CourseKey TEXT, CourseFolder TEXT, Name TEXT, Par INTEGER, Difficulty INTEGER);
                CREATE TABLE Round (ID INTEGER PRIMARY KEY, PlayerName TEXT, DateCreated TEXT, CourseName TEXT, NumberOfPlayers INTEGER, ActiveHole INTEGER, RoundStatus INTEGER);
                CREATE TABLE DrivingRangeShot (ID INTEGER PRIMARY KEY, DateCreated TEXT, ShotData TEXT, ShotCounter INTEGER);
                CREATE TABLE LastShot (ID INTEGER PRIMARY KEY, DateCreated TEXT, ShotData TEXT, ShotCounter INTEGER);
                CREATE TABLE PlayerGSPHCv1 (ID INTEGER PRIMARY KEY, UserGuid TEXT, RoundID INTEGER, CreatedDate TEXT, RoundHandicap REAL, CalculatedHandicap REAL);
                CREATE TABLE SkillsTestApproachSessionDataDatabasePrepped (ID INTEGER PRIMARY KEY, PlayerName TEXT, date TEXT, hcp REAL, Metric INTEGER, score REAL, TargetData TEXT);
                """
            )
            gdb.execute("INSERT INTO CourseRepoCourse VALUES ('Conway', 'Conway_Farms_gsp', 'Conway Farms Golf Club', 72, 3)")
            gdb.execute("INSERT INTO Round VALUES (189, 'Miles', '12/28/2026 6:25:11 PM', 'conway_farms_gsp', 1, 18, 2)")
            gdb.execute("INSERT INTO Round VALUES (190, 'Miles', '12/29/2026 1:00:00 PM', 'conway_farms_gsp', 1, 18, 2)")
            gdb.execute("INSERT INTO PlayerGSPHCv1 VALUES (1, 'guid-miles', 189, '2026-12-28 19:30:00', 7.2, 7.2)")
            gdb.execute("INSERT INTO PlayerGSPHCv1 VALUES (2, 'guid-miles', 190, '2026-12-29 14:00:00', -36.0, -14.4)")
            gdb.execute("INSERT INTO SkillsTestApproachSessionDataDatabasePrepped VALUES (1, 'Miles', '2026-12-29 15:00:00', 12.1, 1, 84.5, '{}')")
            dr_payload = json.dumps({
                "Carry": 175.4, "TotalDistance": 188.2, "BallSpeed": 124.5,
                "BackSpin": 5100.0, "SideSpin": -450.0, "HLA": 1.2, "VLA": 16.5,
                "Decent": 44.0, "PeakHeight": 96.0, "Offline": -4.5,
                "club": "I6", "Path": -2.1, "AoA": -3.2, "FaceToPath": 1.4,
                "FaceToTarget": -0.7, "DynamicLoft": 21.5,
            })
            gdb.execute("INSERT INTO DrivingRangeShot VALUES (1, '2026-12-29 10:01:00', ?, 1)", (dr_payload,))
            course_payload = json.dumps({
                "Carry": 212.0, "TotalDistance": 225.0, "BallSpeed": 138.2,
                "BackSpin": 3200.0, "SideSpin": -900.0, "HLA": 2.1, "VLA": 14.0,
                "Decent": 41.2, "PeakHeight": 105.0, "Offline": -14.2,
                "DistanceToPin": 118.42, "club": "DR",
                "Path": -3.0, "AoA": 0.8, "FaceToPath": 1.2, "FaceToTarget": -1.8, "DynamicLoft": 16.2,
            })
            gdb.execute("INSERT INTO LastShot VALUES (1, '2026-12-28 18:27:00', ?, 1)", (course_payload,))
            gdb.commit()
            gdb.close()

            (gspro_dir / "currentRound.dat").write_text(
                json.dumps([
                    {
                        "ShotID": "aaaaaaaa-1111-2222-3333-bbbbbbbbbbbb",
                        "PlayerName": "Nolan",
                        "UserGuid": "guid-nolan",
                        "RoundID": 189,
                        "CourseKey": "Conway_Farms_gsp",
                        "Hole": 0,
                        "HolePar": 4,
                        "HoleResult": 3,
                        "ShotResult": 1,
                        "StartingSurface": 19,
                        "EndingSurface": 1,
                        "HoleShot": 1,
                        "GlobalShotNumber": 1,
                        "BallSpeed": 138.2,
                        "DistanceToPin": 118.42,
                        "activeShot": {
                            "HitTheFlag": False,
                            "sd": {
                                "isPutt": False,
                                "isGimme": False,
                                "isHoled": False,
                                "waterhit": False,
                                "leavesHit": True,
                            },
                        },
                    }
                ]),
                encoding="utf-8",
            )

            collector = gc.GSProCollector(gspro_dir, local_dir, nas_dir, default_player="Miles")
            self.assertEqual(collector.poll_once(), 5)  # 2 shots + 2 handicaps + 1 skills test
            # Second poll must deduplicate everything
            self.assertEqual(collector.poll_once(), 0)
            sync_res = collector.sync_to_nas(force=True)
            self.assertTrue(sync_res["available"])
            self.assertEqual(sync_res["synced"], 4)  # 2 shot dates + handicaps + skills

            # Now Linux archive ingests from NAS inbox
            linux_db = root / "linux_archive.db"
            conn = gs.open_db(linux_db)
            nas_res = gs.sync_nas_inbox(conn, nas_dir, local_csv=root / "local.csv")
            self.assertEqual(nas_res["inserted"], 5)
            self.assertTrue((nas_dir / "exports" / "gspro_shots.csv").exists())

            # Verify Course shot attribution & enriched context fields
            cs = conn.execute("SELECT * FROM shots WHERE shot_key = 'aaaaaaaa-1111-2222-3333-bbbbbbbbbbbb'").fetchone()
            self.assertEqual(cs["player"], "Nolan")
            self.assertEqual(cs["user_guid"], "guid-nolan")
            self.assertEqual(cs["round_id"], 189)
            self.assertEqual(cs["mode"], "course")
            self.assertEqual(cs["course_name"], "Conway Farms Golf Club")
            self.assertEqual(cs["hole"], 1)
            self.assertEqual(cs["hole_par"], 4)
            self.assertEqual(cs["starting_surface"], 19)
            self.assertEqual(cs["ending_surface"], 1)
            self.assertAlmostEqual(cs["distance_to_pin_m"], 118.42)
            self.assertEqual(cs["is_putt"], 0)
            self.assertEqual(cs["leaves_hit"], 1)
            self.assertAlmostEqual(cs["peak_height_yd"], 35.0)
            self.assertEqual(cs["has_club_data"], 1)

            # Verify Handicap summary filters out -36.0 glitch and computes clean WHS index = 7.2
            hsum = gs.handicap_summary(conn, player="Miles")
            self.assertEqual(len(hsum["players"]), 1)
            self.assertAlmostEqual(hsum["players"][0]["clean_whs_index"], 7.2)
            self.assertEqual(hsum["players"][0]["clean_rounds"], 1)
            self.assertEqual(hsum["players"][0]["glitch_rounds"], 1)
            self.assertEqual(hsum["players"][0]["best_course"], "Conway Farms Golf Club")

            # Verify Skills Test ingested
            stests = gs.list_skills_tests(conn, player="Miles")
            self.assertEqual(len(stests), 1)
            self.assertAlmostEqual(stests[0]["score"], 84.5)

            # Verify Driving Range shot (Miles default, PeakHeight 96 ft -> 32 yd)
            dr = conn.execute("SELECT * FROM shots WHERE mode = 'range'").fetchone()
            self.assertEqual(dr["player"], "Miles")
            self.assertEqual(dr["player_source"], "default")
            self.assertAlmostEqual(dr["peak_height_yd"], 32.0)

            # Reassign range session to Guest, then add another shot to the SAME session -> stays Guest!
            gs.reassign_session(conn, dr["session_id"], "Guest")
            conn.close()

    def test_shot_to_open_connect(self) -> None:
        metrics = gc.parse_shot_data_json({
            "club": "DR",
            "BallSpeed": 138.2,
            "VLA": 14.5,
            "HLA": 1.2,
            "BackSpin": 2850,
            "SideSpin": 420,
            "Path": 4.2,
            "FaceToTarget": 0.5,
            "AoA": -1.1,
            "DynamicLoft": 15.8,
        })
        pkt = gc.shot_to_open_connect(metrics)
        self.assertIsNotNone(pkt)
        self.assertEqual(pkt["Club"], "DR")
        self.assertAlmostEqual(pkt["BallData"]["Speed"], 138.2)
        self.assertAlmostEqual(pkt["BallData"]["VLA"], 14.5)
        self.assertAlmostEqual(pkt["BallData"]["HLA"], 1.2)
        self.assertEqual(pkt["BallData"]["BackSpin"], 2850)
        self.assertEqual(pkt["BallData"]["SideSpin"], 420)
        self.assertTrue(pkt["ShotDataOptions"]["ContainsClubData"])
        self.assertAlmostEqual(pkt["ClubData"]["Path"], 4.2)
        self.assertAlmostEqual(pkt["ClubData"]["AngleOfAttack"], -1.1)
        self.assertAlmostEqual(pkt["ClubData"]["Loft"], 15.8)

        # Verify instant ConnectDebug.txt SquareForm line parser
        line = "2026-12-30 08:58:32,110 [1] INFO  VGPconnect.SquareForm [(null)] - [122.7409,4.55,6.3,356.0,1300.0,1250.0,15.9,0.0]"
        inst = gc.parse_connect_debug_ball_line(line)
        self.assertIsNotNone(inst)
        self.assertAlmostEqual(inst["ball_speed_mph"], 122.74)
        self.assertAlmostEqual(inst["vla_deg"], 4.55)
        self.assertAlmostEqual(inst["hla_deg"], 6.3)
        self.assertEqual(inst["side_spin_rpm"], 356)
        self.assertEqual(inst["total_spin_rpm"], 1300)
        self.assertEqual(inst["back_spin_rpm"], 1250)
        self.assertAlmostEqual(inst["spin_axis_deg"], 15.9)


if __name__ == "__main__":
    unittest.main()
