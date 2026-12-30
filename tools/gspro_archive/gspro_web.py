#!/usr/bin/env python3
"""Local Web GUI for the GSPro SQLite Shot Archive.

Zero third-party dependencies (Python 3 stdlib only). Works on Linux and Windows.
Run:
    python3 tools/gspro_archive/gspro_web.py
Then open http://127.0.0.1:8765 in your browser.
"""

from __future__ import annotations

import argparse
import json
import sys
import threading
import webbrowser
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlparse

SCRIPT_DIR = Path(__file__).resolve().parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

import gspro_shots as gs

DB_LOCK = threading.Lock()

HTML_PAGE = r"""<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Rangebook · GSPro Shot Archive</title>
<style>
  :root {
    color-scheme: dark;
    --paper: #0b1411;
    --surface: #12201b;
    --surface2: #192c25;
    --emerald: #163829;
    --border: #254437;
    --lime: #c8f558;
    --amber: #f3b54a;
    --warn: #f07462;
    --ink: #ebf4ee;
    --muted: #8ea69a;
    --radius: 12px;
  }
  * { box-sizing: border-box; }
  body {
    margin: 0;
    background: var(--paper);
    color: var(--ink);
    font: 14px/1.45 system-ui, -apple-system, Segoe UI, Roboto, sans-serif;
  }
  .wrap { max-width: 1240px; margin: 0 auto; padding: 20px; }
  header {
    display: flex; flex-wrap: wrap; gap: 12px; align-items: center; justify-content: space-between;
    padding-bottom: 16px; border-bottom: 1px solid var(--border); margin-bottom: 18px;
  }
  h1 { margin: 0; font-size: 20px; letter-spacing: -0.01em; display: flex; align-items: center; gap: 10px; }
  .dot { width: 10px; height: 10px; border-radius: 99px; background: var(--lime); display: inline-block; }
  .sub { color: var(--muted); font-size: 12px; margin-top: 2px; }
  .btn {
    background: var(--surface2); color: var(--ink); border: 1px solid var(--border);
    border-radius: 9px; padding: 8px 14px; font-weight: 600; cursor: pointer; font-size: 13px;
    text-decoration: none; display: inline-flex; align-items: center; gap: 6px;
  }
  .btn:hover { background: var(--emerald); border-color: var(--lime); }
  .btn.primary { background: var(--lime); color: #0a1410; border-color: var(--lime); }
  .btn.primary:hover { filter: brightness(0.93); }
  .btn.sm { padding: 5px 10px; font-size: 12px; }
  .grid { display: grid; gap: 14px; }
  .stats-row { grid-template-columns: repeat(auto-fit, minmax(170px, 1fr)); margin-bottom: 18px; }
  .card {
    background: var(--surface); border: 1px solid var(--border); border-radius: var(--radius);
    padding: 16px;
  }
  .kpi-label { color: var(--muted); font-size: 11px; text-transform: uppercase; letter-spacing: 0.06em; }
  .kpi-val { font-size: 26px; font-weight: 700; font-variant-numeric: tabular-nums; margin-top: 4px; color: var(--lime); }
  .kpi-sub { color: var(--muted); font-size: 12px; margin-top: 2px; }

  .import-panel { margin-bottom: 18px; }
  .import-controls { display: flex; flex-wrap: wrap; gap: 10px; align-items: end; margin-bottom: 12px; }
  label.field { display: flex; flex-direction: column; gap: 4px; font-size: 12px; color: var(--muted); }
  input[type="text"], input[type="date"], input[type="number"], select {
    background: var(--paper); color: var(--ink); border: 1px solid var(--border);
    border-radius: 8px; padding: 7px 10px; font-size: 13px; min-height: 35px;
  }
  input[type="number"] { width: 92px; }
  input[type="checkbox"] { width: 16px; height: 16px; accent-color: var(--lime); cursor: pointer; }
  .shot-bar {
    display: flex; flex-wrap: wrap; gap: 10px; align-items: center; justify-content: space-between;
    padding: 12px 14px; background: var(--surface2); border-bottom: 1px solid var(--border);
  }
  .shot-bar-group { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; }
  .pill {
    display: inline-flex; align-items: center; gap: 6px; padding: 4px 10px;
    border-radius: 99px; background: var(--emerald); border: 1px solid var(--lime);
    color: var(--lime); font-size: 12px; font-weight: 600;
  }
  .pill button {
    background: none; border: none; color: var(--ink); cursor: pointer; font-weight: 700; padding: 0 2px;
  }
  .bulk-bar {
    display: flex; flex-wrap: wrap; gap: 8px; align-items: center;
    padding: 6px 10px; border-radius: 9px; background: var(--emerald); border: 1px solid var(--lime);
  }
  tr.selected td { background: rgba(200, 245, 88, 0.11); }
  select:focus, input:focus { outline: 2px solid var(--lime); outline-offset: 1px; }
  .dropzone {
    border: 2px dashed var(--border); border-radius: 10px; padding: 20px; text-align: center;
    background: var(--paper); cursor: pointer; transition: border-color 0.15s, background 0.15s;
  }
  .dropzone.drag { border-color: var(--lime); background: var(--emerald); }
  .dropzone strong { color: var(--lime); }
  .status { margin-top: 10px; font-size: 13px; padding: 10px 12px; border-radius: 8px; display: none; white-space: pre-line; }
  .status.ok { display: block; background: var(--emerald); border: 1px solid var(--lime); color: var(--ink); }
  .status.err { display: block; background: #331918; border: 1px solid var(--warn); color: #ffd7d2; }

  .toolbar {
    display: flex; flex-wrap: wrap; gap: 10px; align-items: center; justify-content: space-between;
    margin-bottom: 12px;
  }
  .tabs { display: flex; gap: 6px; flex-wrap: wrap; }
  .tab {
    background: var(--surface); color: var(--muted); border: 1px solid var(--border);
    border-radius: 9px; padding: 7px 14px; font-weight: 600; cursor: pointer;
  }
  .tab.active { background: var(--emerald); color: var(--lime); border-color: var(--lime); }
  .filters { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; }

  .table-wrap { overflow-x: auto; border: 1px solid var(--border); border-radius: var(--radius); background: var(--surface); }
  table { width: 100%; border-collapse: collapse; font-variant-numeric: tabular-nums; }
  th, td { padding: 9px 11px; text-align: left; border-bottom: 1px solid #1b3128; white-space: nowrap; }
  th {
    background: var(--surface2); color: var(--muted); font-size: 11px;
    text-transform: uppercase; letter-spacing: 0.05em; position: sticky; top: 0;
  }
  tr:hover td { background: rgba(200, 245, 88, 0.04); }
  .num { text-align: right; }
  .badge {
    display: inline-block; padding: 2px 8px; border-radius: 99px; font-size: 11px; font-weight: 600;
  }
  .badge.course { background: #19382b; color: #9be8b8; }
  .badge.range { background: #3b2d15; color: var(--amber); }
  .badge.default { background: #332714; color: var(--amber); }
  .badge.reassigned { background: #1c3142; color: #8ad0ff; }
  .badge.explicit { background: #1c2e26; color: var(--muted); }
  .badge.glitch { background: #3b1c19; color: var(--warn); }
  .section-head {
    padding: 12px 14px; background: var(--surface2); border-bottom: 1px solid var(--border);
    font-weight: 600; display: flex; justify-content: space-between; align-items: center; gap: 8px;
  }
  .inline-form { display: inline-flex; gap: 6px; align-items: center; }
  .hidden { display: none !important; }
  .muted { color: var(--muted); }
  .empty { padding: 32px; text-align: center; color: var(--muted); }
</style>
</head>
<body>
<div class="wrap">
  <header>
    <div>
      <h1><span class="dot"></span>Rangebook · GSPro Shot Archive</h1>
      <div class="sub" id="dbInfo">Loading database...</div>
    </div>
    <div style="display:flex; gap:8px; flex-wrap:wrap;">
      <button class="btn" id="syncNasBtn" type="button">Sync NAS Inbox</button>
      <button class="btn" id="addPlayerBtn" type="button">+ Add Golfer</button>
      <a class="btn primary" id="downloadCsvBtn" href="/api/export.csv">Download Clean CSV</a>
    </div>
  </header>

  <section class="grid stats-row">
    <div class="card"><div class="kpi-label">Total Shots</div><div class="kpi-val" id="kpiShots">0</div><div class="kpi-sub" id="kpiDateRange">-</div></div>
    <div class="card"><div class="kpi-label">Rounds &amp; Sessions</div><div class="kpi-val" id="kpiSessions">0</div><div class="kpi-sub" id="kpiModeSplit">-</div></div>
    <div class="card"><div class="kpi-label">Golfers</div><div class="kpi-val" id="kpiPlayers">0</div><div class="kpi-sub" id="kpiPlayerList">-</div></div>
    <div class="card"><div class="kpi-label">Club Sticker Shots</div><div class="kpi-val" id="kpiClubShots">0</div><div class="kpi-sub">AoA · Path · Face</div></div>
    <div class="card"><div class="kpi-label">Sim Handicap (WHS)</div><div class="kpi-val" id="kpiHandicap">—</div><div class="kpi-sub" id="kpiHandicapSub">Best 8 of 20 clean</div></div>
  </section>

  <section class="card import-panel">
    <div style="display:flex; justify-content:space-between; align-items:center; margin-bottom:10px; gap:10px; flex-wrap:wrap;">
      <strong>Import GSPro Portal CSVs</strong>
      <span class="muted" style="font-size:12px;">Duplicates are automatically skipped by Shot Key</span>
    </div>
    <div class="import-controls">
      <label class="field">
        Golfer for this file
        <select id="importPlayer"></select>
      </label>
      <label class="field hidden" id="newPlayerWrap">
        New golfer name
        <input type="text" id="newPlayerName" placeholder="e.g. Miles">
      </label>
      <label class="field">
        Handedness
        <select id="importHand">
          <option value="">Keep / Unset</option>
          <option value="LH">LH (Left)</option>
          <option value="RH">RH (Right)</option>
        </select>
      </label>
      <label class="field">
        Session Mode
        <select id="importMode">
          <option value="">Auto-detect</option>
          <option value="course">Course</option>
          <option value="range">Driving Range</option>
        </select>
      </label>
    </div>
    <div class="dropzone" id="dropzone" tabindex="0" role="button" aria-label="Drop GSPro CSV files or click to select">
      <strong>Drop GSPro CSV files here</strong> or click to browse<br>
      <span class="muted" style="font-size:12px;">Supports multiple files at once · Auto-refreshes clean CSV on disk</span>
      <input type="file" id="fileInput" accept=".csv,text/csv" multiple class="hidden">
    </div>
    <div class="status" id="importStatus" role="status" aria-live="polite"></div>
  </section>

  <div class="toolbar">
    <div class="tabs" role="tablist">
      <button class="tab active" data-tab="stats" type="button" role="tab">Club Gapping &amp; Stats</button>
      <button class="tab" data-tab="handicap" type="button" role="tab">Handicap &amp; Rounds</button>
      <button class="tab" data-tab="sessions" type="button" role="tab">Sessions &amp; Reassign</button>
      <button class="tab" data-tab="shots" type="button" role="tab">Recent Shots</button>
    </div>
    <div class="filters">
      <select id="filterPlayer" aria-label="Filter by golfer"></select>
      <select id="filterMode" aria-label="Filter by mode">
        <option value="">All Modes</option>
        <option value="course">Course Only</option>
        <option value="range">Driving Range Only</option>
      </select>
      <select id="filterDatePreset" aria-label="Date range preset">
        <option value="">All Dates</option>
        <option value="7">Last 7 Days</option>
        <option value="14">Last 14 Days</option>
        <option value="30">Last 30 Days</option>
        <option value="90">Last 90 Days</option>
        <option value="ytd">This Year</option>
        <option value="custom">Custom Range</option>
      </select>
      <input type="date" id="filterFrom" aria-label="From date" title="From date">
      <span class="muted">to</span>
      <input type="date" id="filterTo" aria-label="To date" title="To date">
      <button class="btn sm hidden" id="clearDatesBtn" type="button">Reset Dates</button>
    </div>
  </div>

  <section id="panel-stats" class="table-wrap"></section>
  <section id="panel-handicap" class="table-wrap hidden"></section>
  <section id="panel-sessions" class="table-wrap hidden"></section>
  <section id="panel-shots" class="table-wrap hidden"></section>
</div>

<script>
const state = {
  players: [],
  activeTab: "stats",
  filterPlayer: "",
  filterMode: "",
  filterFrom: "",
  filterTo: "",
  shotSessionId: "",
  shotSessionLabel: "",
  shotClub: "",
  shotHand: "",
  shotSticker: "",
  shotAoa: "",
  shotMinBall: "",
  shotMaxBall: "",
  selectedKeys: new Set(),
  lastCheckedIdx: -1,
  visibleShots: [],
  suggestions: {},
};

const $ = (id) => document.getElementById(id);

function el(tag, attrs = {}, children = []) {
  const node = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs)) {
    if (k === "className") node.className = v;
    else if (k === "text") node.textContent = v;
    else if (k.startsWith("on") && typeof v === "function") node.addEventListener(k.slice(2).toLowerCase(), v);
    else node.setAttribute(k, v);
  }
  for (const child of children) {
    if (child == null) continue;
    node.appendChild(typeof child === "string" ? document.createTextNode(child) : child);
  }
  return node;
}

function fmt(v, digits = 1, suffix = "") {
  if (v === null || v === undefined || v === "") return "—";
  const n = Number(v);
  if (!Number.isFinite(n)) return String(v);
  return n.toFixed(digits) + suffix;
}

function fmtDir(v, neg, pos, suffix = "") {
  if (v === null || v === undefined) return "—";
  const n = Number(v);
  if (!Number.isFinite(n)) return "—";
  if (Math.abs(n) < 0.05) return "0.0" + suffix;
  return `${Math.abs(n).toFixed(1)}${suffix} ${n < 0 ? neg : pos}`;
}

function showStatus(msg, isError = false) {
  const box = $("importStatus");
  box.textContent = msg;
  box.className = "status " + (isError ? "err" : "ok");
}

function buildFilterParams(includeShotFilters = false) {
  const params = new URLSearchParams();
  if (state.filterPlayer) params.set("player", state.filterPlayer);
  if (state.filterMode) params.set("mode", state.filterMode);
  if (state.filterFrom) params.set("date_from", state.filterFrom);
  if (state.filterTo) params.set("date_to", state.filterTo);
  if (includeShotFilters) {
    if (state.shotSessionId) params.set("session_id", state.shotSessionId);
    if (state.shotClub) params.set("club", state.shotClub);
    if (state.shotHand) params.set("hand", state.shotHand);
    if (state.shotSticker !== "") params.set("sticker", state.shotSticker);
    if (state.shotAoa === "up") params.set("min_aoa", "1.5");
    if (state.shotAoa === "down") params.set("max_aoa", "-0.5");
    if (state.shotMinBall !== "") params.set("min_ball", state.shotMinBall);
    if (state.shotMaxBall !== "") params.set("max_ball", state.shotMaxBall);
  }
  return params;
}

function updateExportLink() {
  const params = buildFilterParams();
  const qs = params.toString();
  const btn = $("downloadCsvBtn");
  btn.href = "/api/export.csv" + (qs ? "?" + qs : "");
  btn.textContent = qs ? "Download Filtered CSV" : "Download Clean CSV";
  $("clearDatesBtn").classList.toggle("hidden", !state.filterFrom && !state.filterTo);
}

function isoDateOffset(daysAgo) {
  const d = new Date();
  d.setDate(d.getDate() - daysAgo);
  const pad = (n) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
}

function syncPlayerDropdowns() {
  const names = state.players.map((p) => p.name);
  const ensure = ["Miles", "Guest", "Excluded"];
  const importNames = [...new Set([...names, ...ensure])];

  const prevImport = $("importPlayer").value;
  $("importPlayer").replaceChildren(
    ...importNames.map((n) => el("option", { value: n, text: n })),
    el("option", { value: "__new__", text: "+ New golfer..." })
  );
  if (prevImport && [...$("importPlayer").options].some((o) => o.value === prevImport)) {
    $("importPlayer").value = prevImport;
  }

  const prevFilter = state.filterPlayer;
  $("filterPlayer").replaceChildren(
    el("option", { value: "", text: "All Golfers" }),
    ...names.map((n) => el("option", { value: n, text: n }))
  );
  if (prevFilter && names.includes(prevFilter)) $("filterPlayer").value = prevFilter;
  else state.filterPlayer = "";
  updateExportLink();
}

async function loadAll() {
  const params = buildFilterParams(true);
  const res = await fetch("/api/summary?" + params.toString());
  const data = await res.json();

  state.players = data.players || [];
  syncPlayerDropdowns();

  $("dbInfo").textContent =
    `SQLite DB: ${data.db_path}  ·  NAS: ${data.nas_dir || "not configured"} (${data.nas_available ? "connected" : "offline"})`;
  if (data.last_sync && data.last_sync.inserted > 0) {
    showStatus(`Auto-synced +${data.last_sync.inserted} new shots from NAS inbox (${data.last_sync.files_synced} file(s)). Clean CSV refreshed.`);
  }
  $("kpiShots").textContent = (data.totals.shots || 0).toLocaleString();
  $("kpiDateRange").textContent = data.totals.min_date
    ? `${data.totals.min_date.slice(0, 10)} → ${data.totals.max_date.slice(0, 10)}`
    : "No shots imported yet";
  $("kpiSessions").textContent = (data.totals.sessions || 0).toLocaleString();
  $("kpiModeSplit").textContent = `${data.totals.course_shots || 0} course · ${data.totals.range_shots || 0} range`;
  $("kpiPlayers").textContent = String(state.players.length);
  $("kpiPlayerList").textContent = state.players.map((p) => `${p.name} (${p.shot_count})`).join(" · ") || "None yet";
  $("kpiClubShots").textContent = (data.totals.club_shots || 0).toLocaleString();
  const hcpData = data.handicap || { players: [], rounds: [] };
  const primaryHcp = hcpData.players && hcpData.players.length ? hcpData.players[0] : null;
  if (primaryHcp && primaryHcp.clean_whs_index != null) {
    $("kpiHandicap").textContent = fmt(primaryHcp.clean_whs_index, 1);
    $("kpiHandicapSub").textContent =
      `${primaryHcp.player} · Best ${fmt(primaryHcp.best_diff, 1)} (${primaryHcp.clean_rounds} rds)`;
  } else {
    $("kpiHandicap").textContent = "—";
    $("kpiHandicapSub").textContent = "No handicap rounds yet";
  }

  renderStats(data.club_stats || []);
  renderHandicap(hcpData, data.skills_tests || []);
  renderSessions(data.sessions || []);
  renderShots(data.recent_shots || []);
}

function renderStats(rows) {
  const wrap = $("panel-stats");
  if (!rows.length) {
    wrap.replaceChildren(el("div", { className: "empty", text: "No shots yet. Drop a GSPro CSV above to get started." }));
    return;
  }
  const head = el("thead", {}, [
    el("tr", {}, [
      el("th", { text: "Club" }),
      el("th", { className: "num", text: "Shots" }),
      el("th", { className: "num", text: "Med Carry" }),
      el("th", { className: "num", text: "Avg Carry" }),
      el("th", { className: "num", text: "Avg Total" }),
      el("th", { className: "num", text: "Ball mph" }),
      el("th", { className: "num", text: "Avg Offline" }),
      el("th", { className: "num", text: "Avg Spin" }),
      el("th", { className: "num", text: "Sticker N" }),
      el("th", { className: "num", text: "Avg Path" }),
      el("th", { className: "num", text: "Face/Path" }),
      el("th", { className: "num", text: "Avg AoA" }),
    ]),
  ]);
  const body = el("tbody", {}, rows.map((r) => el("tr", {}, [
    el("td", {}, [el("strong", { text: r.club })]),
    el("td", { className: "num", text: String(r.shots) }),
    el("td", { className: "num", text: fmt(r.med_carry, 1, " yd") }),
    el("td", { className: "num", text: fmt(r.avg_carry, 1, " yd") }),
    el("td", { className: "num", text: fmt(r.avg_total, 1, " yd") }),
    el("td", { className: "num", text: fmt(r.avg_ball_mph, 1) }),
    el("td", { className: "num", text: fmtDir(r.avg_offline, "L", "R", " yd") }),
    el("td", { className: "num", text: r.avg_spin == null ? "—" : Math.round(r.avg_spin).toLocaleString() }),
    el("td", { className: "num", text: String(r.club_shots) }),
    el("td", { className: "num", text: fmtDir(r.avg_path, "O-I", "I-O", "°") }),
    el("td", { className: "num", text: fmtDir(r.avg_ftp, "C", "O", "°") }),
    el("td", { className: "num", text: fmtDir(r.avg_aoa, "D", "U", "°") }),
  ])));
  wrap.replaceChildren(el("table", {}, [head, body]));
}

function renderHandicap(hcpData, skillsTests) {
  const wrap = $("panel-handicap");
  const players = hcpData.players || [];
  const rounds = hcpData.rounds || [];
  if (!players.length && !rounds.length && !skillsTests.length) {
    wrap.replaceChildren(el("div", { className: "empty", text: "No GSPro round handicaps synced yet. Click Sync NAS Inbox once the Sim PC collector runs." }));
    return;
  }
  const nodes = [];
  if (players.length) {
    nodes.push(el("div", { className: "section-head" }, [
      el("span", { text: "Clean WHS Handicap Index (Glitched Rounds Filtered)" }),
      el("span", { className: "muted", text: "Best 8 of last 20 clean differentials" }),
    ]));
    const pHead = el("thead", {}, [
      el("tr", {}, [
        el("th", { text: "Golfer" }),
        el("th", { className: "num", text: "Clean WHS Index" }),
        el("th", { className: "num", text: "Avg Diff (20)" }),
        el("th", { className: "num", text: "Best Diff" }),
        el("th", { text: "Best Course" }),
        el("th", { className: "num", text: "GSPro Raw" }),
        el("th", { className: "num", text: "Clean Rds" }),
        el("th", { className: "num", text: "Glitches" }),
      ]),
    ]);
    const pBody = el("tbody", {}, players.map((p) => el("tr", {}, [
      el("td", {}, [el("strong", { text: p.player })]),
      el("td", { className: "num", text: fmt(p.clean_whs_index, 1) }),
      el("td", { className: "num", text: fmt(p.avg_diff_20, 1) }),
      el("td", { className: "num", text: fmt(p.best_diff, 1) }),
      el("td", { text: p.best_course ? `${p.best_course} (${p.best_date || ""})` : "—" }),
      el("td", { className: "num muted", text: fmt(p.gspro_raw_index, 1) }),
      el("td", { className: "num", text: String(p.clean_rounds) }),
      el("td", { className: "num", text: String(p.glitch_rounds) }),
    ])));
    nodes.push(el("table", {}, [pHead, pBody]));
  }

  if (rounds.length) {
    nodes.push(el("div", { className: "section-head" }, [
      el("span", { text: `Completed Rounds (${rounds.length} shown)` }),
      el("span", { className: "muted", text: "Source: GSPro PlayerGSPHCv1 + Round" }),
    ]));
    const rHead = el("thead", {}, [
      el("tr", {}, [
        el("th", { text: "Date" }),
        el("th", { text: "Golfer" }),
        el("th", { text: "Course" }),
        el("th", { className: "num", text: "Par" }),
        el("th", { className: "num", text: "Round Diff" }),
        el("th", { className: "num", text: "GSPro Raw" }),
        el("th", { text: "Status" }),
      ]),
    ]);
    const rBody = el("tbody", {}, rounds.map((r) => el("tr", {}, [
      el("td", { text: (r.created_at || "").slice(0, 10) || "—" }),
      el("td", { text: r.player || "—" }),
      el("td", { text: r.course_name || r.course_code || "—" }),
      el("td", { className: "num", text: r.course_par ? String(r.course_par) : "—" }),
      el("td", { className: "num", text: fmt(r.round_handicap, 1) }),
      el("td", { className: "num muted", text: fmt(r.calculated_handicap, 1) }),
      el("td", {}, [
        el("span", {
          className: "badge " + (r.is_glitch ? "glitch" : "course"),
          text: r.is_glitch ? "GLITCH" : "CLEAN",
        }),
      ]),
    ])));
    nodes.push(el("table", {}, [rHead, rBody]));
  }

  if (skillsTests.length) {
    nodes.push(el("div", { className: "section-head" }, [
      el("span", { text: `Skills Test / Combine Sessions (${skillsTests.length})` }),
    ]));
    const sHead = el("thead", {}, [
      el("tr", {}, [
        el("th", { text: "Date" }),
        el("th", { text: "Golfer" }),
        el("th", { className: "num", text: "Score" }),
        el("th", { className: "num", text: "HCP" }),
      ]),
    ]);
    const sBody = el("tbody", {}, skillsTests.map((s) => el("tr", {}, [
      el("td", { text: (s.session_at || "").slice(0, 10) || "—" }),
      el("td", { text: s.player || "—" }),
      el("td", { className: "num", text: fmt(s.score, 1) }),
      el("td", { className: "num", text: fmt(s.hcp, 1) }),
    ])));
    nodes.push(el("table", {}, [sHead, sBody]));
  }

  wrap.replaceChildren(...nodes);
}

function renderSessions(rows) {
  const wrap = $("panel-sessions");
  if (!rows.length) {
    wrap.replaceChildren(el("div", { className: "empty", text: "No sessions recorded yet." }));
    return;
  }
  const playerChoices = [...new Set([...state.players.map((p) => p.name), "Miles", "Guest", "Excluded"])];
  const head = el("thead", {}, [
    el("tr", {}, [
      el("th", { text: "Started" }),
      el("th", { text: "Mode" }),
      el("th", { text: "Course / Range" }),
      el("th", { className: "num", text: "Shots" }),
      el("th", { text: "Golfers" }),
      el("th", { text: "Attribution" }),
      el("th", { text: "Assign Whole Session" }),
      el("th", { text: "Split / Inspect" }),
    ]),
  ]);
  const body = el("tbody", {}, rows.map((r) => {
    const sel = el("select", { "aria-label": `Golfer for ${r.course_name || r.session_id}` },
      playerChoices.map((p) => {
        const opt = el("option", { value: p, text: p });
        if (p.toLowerCase() === (r.player || "").toLowerCase()) opt.selected = true;
        return opt;
      })
    );
    const saveBtn = el("button", {
      className: "btn sm",
      type: "button",
      text: "Save",
      onClick: async () => {
        saveBtn.disabled = true;
        try {
          const resp = await fetch("/api/reassign", {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({ session_id: r.session_id, player: sel.value }),
          });
          const out = await resp.json();
          if (!resp.ok) throw new Error(out.error || "Failed to reassign");
          showStatus(`Reassigned ${out.updated} shots in "${r.course_name || r.session_id}" → ${sel.value}. Clean CSV refreshed.`);
          await loadAll();
        } catch (err) {
          showStatus(err.message, true);
        } finally {
          saveBtn.disabled = false;
        }
      },
    });
    const viewBtn = el("button", {
      className: "btn sm",
      type: "button",
      text: "View Shots →",
      onClick: () => {
        state.shotSessionId = r.session_id;
        state.shotSessionLabel = `${r.course_name || r.mode} (${(r.started_at || r.first_shot || "").replace("T", " ").slice(0, 16)})`;
        state.selectedKeys.clear();
        state.lastCheckedIdx = -1;
        switchTab("shots");
        loadAll();
      },
    });
    return el("tr", {}, [
      el("td", { text: (r.started_at || r.first_shot || "").replace("T", " ").slice(0, 16) }),
      el("td", {}, [el("span", { className: `badge ${r.mode}`, text: r.mode })]),
      el("td", { text: r.course_name || "(Unnamed)" }),
      el("td", { className: "num", text: String(r.shot_count) }),
      el("td", { text: r.players_in_session || r.player || "" }),
      el("td", {}, [el("span", { className: `badge ${r.player_source}`, text: r.player_source })]),
      el("td", {}, [el("div", { className: "inline-form" }, [sel, saveBtn])]),
      el("td", {}, [viewBtn]),
    ]);
  }));
  wrap.replaceChildren(el("table", {}, [head, body]));
}

function renderShots(rows) {
  const wrap = $("panel-shots");
  state.visibleShots = rows;
  const visibleKeySet = new Set(rows.map((r) => r.shot_key));
  for (const k of [...state.selectedKeys]) {
    if (!visibleKeySet.has(k)) state.selectedKeys.delete(k);
  }

  const playerChoices = [...new Set([...state.players.map((p) => p.name), "Miles", "Kimberly", "Guest", "Excluded"])];
  const clubsInData = ["DR", "W3", "W5", "H3", "H4", "I3", "I4", "I5", "I6", "I7", "I8", "I9", "PW", "GW", "SW", "LW"];
  const extraClubs = [...new Set(rows.map((r) => r.club).filter(Boolean))];
  const clubOptions = [...new Set([...clubsInData, ...extraClubs])];

  const clubSel = el("select", { "aria-label": "Filter shots by club" }, [
    el("option", { value: "", text: "All Clubs" }),
    ...clubOptions.map((c) => {
      const opt = el("option", { value: c, text: c });
      if (c === state.shotClub) opt.selected = true;
      return opt;
    }),
  ]);
  clubSel.addEventListener("change", (e) => { state.shotClub = e.target.value; state.selectedKeys.clear(); loadAll(); });

  const handSel = el("select", { "aria-label": "Filter shots by handedness" }, [
    el("option", { value: "", text: "All Hands" }),
    el("option", { value: "LH", text: "LH (Left)" }),
    el("option", { value: "RH", text: "RH (Right)" }),
    el("option", { value: "UNSET", text: "Hand Unset" }),
  ]);
  handSel.value = state.shotHand;
  handSel.addEventListener("change", (e) => { state.shotHand = e.target.value; state.selectedKeys.clear(); loadAll(); });

  const stickerSel = el("select", { "aria-label": "Filter shots by club sticker data" }, [
    el("option", { value: "", text: "All Stickers" }),
    el("option", { value: "1", text: "Has Club Sticker" }),
    el("option", { value: "0", text: "No Sticker (e.g. Nolan)" }),
  ]);
  stickerSel.value = state.shotSticker;
  stickerSel.addEventListener("change", (e) => { state.shotSticker = e.target.value; state.selectedKeys.clear(); loadAll(); });

  const aoaSel = el("select", { "aria-label": "Filter shots by Angle of Attack" }, [
    el("option", { value: "", text: "All AoA" }),
    el("option", { value: "up", text: "High Upward AoA (≥ +1.5°)" }),
    el("option", { value: "down", text: "Downward AoA (≤ -0.5°)" }),
  ]);
  aoaSel.value = state.shotAoa;
  aoaSel.addEventListener("change", (e) => { state.shotAoa = e.target.value; state.selectedKeys.clear(); loadAll(); });

  const minBall = el("input", { type: "number", placeholder: "Min mph", step: "1", value: state.shotMinBall, "aria-label": "Min ball speed mph" });
  const maxBall = el("input", { type: "number", placeholder: "Max mph", step: "1", value: state.shotMaxBall, "aria-label": "Max ball speed mph" });
  const applySpeedBtn = el("button", {
    className: "btn sm",
    type: "button",
    text: "Filter Speed",
    onClick: () => {
      state.shotMinBall = minBall.value.trim();
      state.shotMaxBall = maxBall.value.trim();
      state.selectedKeys.clear();
      loadAll();
    },
  });
  const resetShotFiltersBtn = el("button", {
    className: "btn sm",
    type: "button",
    text: "Clear Filters",
    onClick: () => {
      state.shotSessionId = "";
      state.shotSessionLabel = "";
      state.shotClub = "";
      state.shotHand = "";
      state.shotSticker = "";
      state.shotAoa = "";
      state.shotMinBall = "";
      state.shotMaxBall = "";
      state.selectedKeys.clear();
      state.suggestions = {};
      loadAll();
    },
  });

  const leftGroup = el("div", { className: "shot-bar-group" }, [
    state.shotSessionId
      ? el("span", { className: "pill" }, [
          `Session: ${state.shotSessionLabel || state.shotSessionId}`,
          el("button", {
            type: "button",
            title: "Clear session filter",
            text: "×",
            onClick: () => { state.shotSessionId = ""; state.shotSessionLabel = ""; state.selectedKeys.clear(); state.suggestions = {}; loadAll(); },
          }),
        ])
      : null,
    clubSel,
    stickerSel,
    aoaSel,
    handSel,
    minBall,
    maxBall,
    applySpeedBtn,
    (state.shotClub || state.shotHand || state.shotSticker !== "" || state.shotAoa !== "" || state.shotMinBall !== "" || state.shotMaxBall !== "" || state.shotSessionId)
      ? resetShotFiltersBtn
      : null,
  ]);

  const suggestedChanges = rows.filter((r) => {
    const s = state.suggestions[r.shot_key];
    return s && s.suggested_player && s.suggested_player.toLowerCase() !== (r.player || "").toLowerCase();
  });

  const suggestBtn = el("button", {
    className: "btn sm",
    type: "button",
    text: "Smart Sort",
    title: "Suggest golfers using ball speed, club sticker, and AoA rules",
    onClick: async () => {
      if (!rows.length) return;
      suggestBtn.disabled = true;
      try {
        const resp = await fetch("/api/suggest-shots", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ shot_keys: rows.map((r) => r.shot_key) }),
        });
        const out = await resp.json();
        if (!resp.ok) throw new Error(out.error || "Smart sort failed");
        state.suggestions = {};
        let changes = 0;
        for (const item of out.suggestions || []) {
          state.suggestions[item.shot_key] = item;
          if (item.suggested_player && item.suggested_player.toLowerCase() !== (item.current_player || "").toLowerCase()) {
            changes++;
          }
        }
        showStatus(
          changes > 0
            ? `Smart Sort found ${changes} suggested reassignment(s). Review the Suggested column and click "Apply Suggestions" (or edit with checkboxes).`
            : "Smart Sort: all visible shots already match their suggested golfer."
        );
        renderShots(rows);
      } catch (err) {
        showStatus(err.message, true);
      } finally {
        suggestBtn.disabled = false;
      }
    },
  });

  const applySuggestBtn = suggestedChanges.length
    ? el("button", {
        className: "btn primary sm",
        type: "button",
        text: `Apply ${suggestedChanges.length} Suggestion(s)`,
        onClick: async () => {
          applySuggestBtn.disabled = true;
          try {
            const assignments = suggestedChanges.map((r) => ({
              shot_key: r.shot_key,
              player: state.suggestions[r.shot_key].suggested_player,
            }));
            const resp = await fetch("/api/apply-suggestions", {
              method: "POST",
              headers: { "Content-Type": "application/json" },
              body: JSON.stringify({ assignments }),
            });
            const out = await resp.json();
            if (!resp.ok) throw new Error(out.error || "Failed to apply suggestions");
            state.suggestions = {};
            state.selectedKeys.clear();
            showStatus(`Applied ${out.updated} Smart Sort reassignment(s). Clean CSV refreshed.`);
            await loadAll();
          } catch (err) {
            showStatus(err.message, true);
          } finally {
            applySuggestBtn.disabled = false;
          }
        },
      })
    : null;

  const bulkPlayerSel = el("select", { "aria-label": "Reassign selected shots to golfer" },
    playerChoices.map((p) => el("option", { value: p, text: p }))
  );
  const bulkCountSpan = el("strong", { text: `${state.selectedKeys.size} selected` });
  const bulkBtn = el("button", {
    className: "btn primary sm",
    type: "button",
    text: "Reassign Selected",
    onClick: async () => {
      const keys = [...state.selectedKeys];
      if (!keys.length) return;
      bulkBtn.disabled = true;
      try {
        const resp = await fetch("/api/reassign-shots", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ shot_keys: keys, player: bulkPlayerSel.value }),
        });
        const out = await resp.json();
        if (!resp.ok) throw new Error(out.error || "Failed to reassign shots");
        state.selectedKeys.clear();
        state.lastCheckedIdx = -1;
        showStatus(`Reassigned ${out.updated} selected shot(s) → ${bulkPlayerSel.value}. Clean CSV refreshed.`);
        await loadAll();
      } catch (err) {
        showStatus(err.message, true);
      } finally {
        bulkBtn.disabled = false;
      }
    },
  });
  const bulkWrap = el("div", { className: "bulk-bar" + (state.selectedKeys.size ? "" : " hidden"), id: "bulkBar" }, [
    bulkCountSpan,
    el("span", { className: "muted", text: "→" }),
    bulkPlayerSel,
    bulkBtn,
  ]);
  const tipSpan = el("span", {
    className: "muted" + (state.selectedKeys.size ? " hidden" : ""),
    id: "bulkTip",
    style: "font-size:12px;",
    text: "Check shots (Shift+click for range) to split a shared session",
  });

  const bar = el("div", { className: "shot-bar" }, [
    leftGroup,
    el("div", { className: "shot-bar-group" }, [suggestBtn, applySuggestBtn, tipSpan, bulkWrap]),
  ]);

  if (!rows.length) {
    wrap.replaceChildren(bar, el("div", { className: "empty", text: "No shots match the current filter." }));
    return;
  }

  const hasAnySuggestions = Object.keys(state.suggestions).length > 0;

  const selectAllCb = el("input", { type: "checkbox", "aria-label": "Select all visible shots" });
  const syncSelectionUI = () => {
    const n = state.selectedKeys.size;
    bulkCountSpan.textContent = `${n} selected`;
    bulkWrap.classList.toggle("hidden", n === 0);
    tipSpan.classList.toggle("hidden", n > 0);
    selectAllCb.checked = rows.length > 0 && n === rows.length;
    selectAllCb.indeterminate = n > 0 && n < rows.length;
    wrap.querySelectorAll("tbody tr[data-key]").forEach((tr) => {
      const checked = state.selectedKeys.has(tr.dataset.key);
      tr.classList.toggle("selected", checked);
      const cb = tr.querySelector("input[type='checkbox']");
      if (cb) cb.checked = checked;
    });
  };
  selectAllCb.addEventListener("change", () => {
    if (selectAllCb.checked) rows.forEach((r) => state.selectedKeys.add(r.shot_key));
    else state.selectedKeys.clear();
    syncSelectionUI();
  });

  const head = el("thead", {}, [
    el("tr", {}, [
      el("th", {}, [selectAllCb]),
      el("th", { text: "Time" }),
      el("th", { text: "Golfer" }),
      hasAnySuggestions ? el("th", { text: "Suggested" }) : null,
      el("th", { text: "Hand" }),
      el("th", { text: "Course / Mode" }),
      el("th", { className: "num", text: "Hole" }),
      el("th", { text: "Club" }),
      el("th", { className: "num", text: "Ball" }),
      el("th", { className: "num", text: "Carry" }),
      el("th", { className: "num", text: "Total" }),
      el("th", { className: "num", text: "Offline" }),
      el("th", { className: "num", text: "VLA" }),
      el("th", { className: "num", text: "Spin" }),
      el("th", { className: "num", text: "Path" }),
      el("th", { className: "num", text: "Face/Path" }),
      el("th", { className: "num", text: "AoA" }),
    ]),
  ]);

  const body = el("tbody", {}, rows.map((r, idx) => {
    const cb = el("input", { type: "checkbox", "aria-label": `Select shot ${r.shot_at || idx}` });
    cb.checked = state.selectedKeys.has(r.shot_key);
    cb.addEventListener("click", (ev) => {
      const wantChecked = cb.checked;
      if (ev.shiftKey && state.lastCheckedIdx >= 0) {
        const lo = Math.min(state.lastCheckedIdx, idx);
        const hi = Math.max(state.lastCheckedIdx, idx);
        for (let i = lo; i <= hi; i++) {
          if (wantChecked) state.selectedKeys.add(rows[i].shot_key);
          else state.selectedKeys.delete(rows[i].shot_key);
        }
      } else {
        if (wantChecked) state.selectedKeys.add(r.shot_key);
        else state.selectedKeys.delete(r.shot_key);
      }
      state.lastCheckedIdx = idx;
      syncSelectionUI();
    });
    const sug = state.suggestions[r.shot_key];
    const isDiff = sug && sug.suggested_player && sug.suggested_player.toLowerCase() !== (r.player || "").toLowerCase();
    const sugCell = hasAnySuggestions
      ? el("td", {}, isDiff
          ? [el("span", { className: "badge range", title: sug.reason || "", text: `→ ${sug.suggested_player}` }), " ", el("span", { className: "muted", style: "font-size:11px;", text: sug.reason || "" })]
          : [el("span", { className: "muted", style: "font-size:11px;", text: sug ? "✓ OK" : "—" })])
      : null;

    const tr = el("tr", { "data-key": r.shot_key, className: state.selectedKeys.has(r.shot_key) ? "selected" : "" }, [
      el("td", {}, [cb]),
      el("td", { text: (r.shot_at || "").replace("T", " ").slice(0, 19) }),
      el("td", { text: r.player }),
      sugCell,
      el("td", { text: r.handedness || "—" }),
      el("td", { text: r.course_name || r.mode || "" }),
      el("td", { className: "num", text: r.hole == null ? "—" : `${r.hole}.${r.shot_number ?? ""}` }),
      el("td", {}, [el("strong", { text: r.club || "—" })]),
      el("td", { className: "num", text: fmt(r.ball_speed_mph, 1) }),
      el("td", { className: "num", text: fmt(r.carry_yd, 1) }),
      el("td", { className: "num", text: fmt(r.total_yd, 1) }),
      el("td", { className: "num", text: fmtDir(r.offline_yd, "L", "R") }),
      el("td", { className: "num", text: fmt(r.vla_deg, 1, "°") }),
      el("td", { className: "num", text: r.total_spin_rpm == null ? "—" : r.total_spin_rpm.toLocaleString() }),
      el("td", { className: "num", text: fmtDir(r.club_path_deg, "O-I", "I-O", "°") }),
      el("td", { className: "num", text: fmtDir(r.face_to_path_deg, "C", "O", "°") }),
      el("td", { className: "num", text: fmtDir(r.club_aoa_deg, "D", "U", "°") }),
    ]);
    return tr;
  }));

  wrap.replaceChildren(bar, el("table", {}, [head, body]));
  syncSelectionUI();
}

async function importFiles(fileList) {
  const files = [...fileList].filter((f) => f.name.toLowerCase().endsWith(".csv"));
  if (!files.length) { showStatus("Please pick at least one .csv file.", true); return; }

  let player = $("importPlayer").value;
  if (player === "__new__") {
    player = $("newPlayerName").value.trim();
    if (!player) { showStatus("Enter a name for the new golfer first.", true); return; }
  }
  const hand = $("importHand").value || null;
  const mode = $("importMode").value || null;

  showStatus(`Importing ${files.length} file(s) for ${player}...`);
  const lines = [];
  for (const file of files) {
    const text = await file.text();
    const resp = await fetch("/api/import", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ filename: file.name, content: text, player, hand, mode }),
    });
    const out = await resp.json();
    if (!resp.ok) {
      showStatus(`Error importing ${file.name}: ${out.error || "Unknown error"}`, true);
      return;
    }
    lines.push(`${file.name}: +${out.inserted} new, ${out.skipped_duplicates} duplicates skipped (${out.courses} courses)`);
  }
  lines.push("Clean CSV refreshed automatically.");
  showStatus(lines.join("\n"));
  $("newPlayerName").value = "";
  $("newPlayerWrap").classList.add("hidden");
  await loadAll();
  $("importPlayer").value = player;
}

$("importPlayer").addEventListener("change", (e) => {
  $("newPlayerWrap").classList.toggle("hidden", e.target.value !== "__new__");
});

const dz = $("dropzone");
dz.addEventListener("click", () => $("fileInput").click());
dz.addEventListener("keydown", (e) => { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); $("fileInput").click(); } });
dz.addEventListener("dragover", (e) => { e.preventDefault(); dz.classList.add("drag"); });
dz.addEventListener("dragleave", () => dz.classList.remove("drag"));
dz.addEventListener("drop", (e) => { e.preventDefault(); dz.classList.remove("drag"); importFiles(e.dataTransfer.files); });
$("fileInput").addEventListener("change", (e) => { importFiles(e.target.files); e.target.value = ""; });

$("filterPlayer").addEventListener("change", (e) => { state.filterPlayer = e.target.value; updateExportLink(); loadAll(); });
$("filterMode").addEventListener("change", (e) => { state.filterMode = e.target.value; updateExportLink(); loadAll(); });
$("filterDatePreset").addEventListener("change", (e) => {
  const v = e.target.value;
  if (!v) {
    state.filterFrom = "";
    state.filterTo = "";
  } else if (v === "ytd") {
    state.filterFrom = `${new Date().getFullYear()}-01-01`;
    state.filterTo = isoDateOffset(0);
  } else if (v !== "custom") {
    state.filterFrom = isoDateOffset(Number(v) - 1);
    state.filterTo = isoDateOffset(0);
  }
  $("filterFrom").value = state.filterFrom;
  $("filterTo").value = state.filterTo;
  updateExportLink();
  if (v !== "custom") loadAll();
});
$("filterFrom").addEventListener("change", (e) => {
  state.filterFrom = e.target.value;
  $("filterDatePreset").value = (state.filterFrom || state.filterTo) ? "custom" : "";
  updateExportLink();
  loadAll();
});
$("filterTo").addEventListener("change", (e) => {
  state.filterTo = e.target.value;
  $("filterDatePreset").value = (state.filterFrom || state.filterTo) ? "custom" : "";
  updateExportLink();
  loadAll();
});
$("clearDatesBtn").addEventListener("click", () => {
  state.filterFrom = "";
  state.filterTo = "";
  $("filterFrom").value = "";
  $("filterTo").value = "";
  $("filterDatePreset").value = "";
  updateExportLink();
  loadAll();
});

$("syncNasBtn").addEventListener("click", async () => {
  const btn = $("syncNasBtn");
  btn.disabled = true;
  try {
    const resp = await fetch("/api/sync-nas", { method: "POST" });
    const out = await resp.json();
    if (!resp.ok) throw new Error(out.error || "NAS sync failed");
    if (!out.available) {
      showStatus(`NAS folder not reachable: ${out.nas_dir}`, true);
    } else {
      showStatus(`NAS sync complete: +${out.inserted} new shots (${out.files_checked} inbox file(s) checked, ${out.skipped} duplicates skipped).`);
      await loadAll();
    }
  } catch (err) {
    showStatus(err.message, true);
  } finally {
    btn.disabled = false;
  }
});

$("addPlayerBtn").addEventListener("click", async () => {
  const name = prompt("New golfer name (e.g. Miles, Dad, Guest):");
  if (!name || !name.trim()) return;
  const handRaw = prompt("Handedness (LH, RH, or leave blank):") || "";
  const hand = ["LH", "RH"].includes(handRaw.trim().toUpperCase()) ? handRaw.trim().toUpperCase() : null;
  const resp = await fetch("/api/players", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ name: name.trim(), hand }),
  });
  if (resp.ok) {
    showStatus(`Saved golfer "${name.trim()}".`);
    await loadAll();
  }
});

function switchTab(tab) {
  state.activeTab = tab;
  document.querySelectorAll(".tab").forEach((b) => b.classList.toggle("active", b.dataset.tab === tab));
  ["stats", "handicap", "sessions", "shots"].forEach((t) => {
    $("panel-" + t).classList.toggle("hidden", t !== state.activeTab);
  });
}

document.querySelectorAll(".tab").forEach((btn) => {
  btn.addEventListener("click", () => switchTab(btn.dataset.tab));
});

// Sync filter state with any browser-restored input values after soft reload
state.filterMode = $("filterMode").value || "";
state.filterFrom = $("filterFrom").value || "";
state.filterTo = $("filterTo").value || "";
updateExportLink();
loadAll();
</script>
</body>
</html>
"""


def make_handler(db_path: Path, nas_dir: Path | None = None):
    csv_path = db_path.with_suffix(".csv")

    def refresh_exports(conn) -> None:
        gs.export_clean_csv(conn, csv_path)
        if nas_dir and nas_dir.exists():
            gs.export_clean_csv(conn, nas_dir / "exports" / "gspro_shots.csv")

    class Handler(BaseHTTPRequestHandler):
        def log_message(self, format: str, *args) -> None:  # noqa: A002
            pass

        def _send_json(self, payload: dict, status: int = 200) -> None:
            raw = json.dumps(payload).encode("utf-8")
            self.send_response(status)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)

        def _read_json(self) -> dict:
            length = int(self.headers.get("Content-Length", "0"))
            body = self.rfile.read(length) if length > 0 else b"{}"
            return json.loads(body.decode("utf-8"))

        def do_GET(self) -> None:  # noqa: N802
            parsed = urlparse(self.path)
            qs = parse_qs(parsed.query)
            player = (qs.get("player", [""])[0] or "").strip() or None
            mode = (qs.get("mode", [""])[0] or "").strip() or None
            date_from = (qs.get("date_from", [""])[0] or "").strip()[:10] or None
            date_to = (qs.get("date_to", [""])[0] or "").strip()[:10] or None
            session_id = (qs.get("session_id", [""])[0] or "").strip() or None
            club = (qs.get("club", [""])[0] or "").strip() or None
            hand = (qs.get("hand", [""])[0] or "").strip() or None

            def opt_float(name: str) -> float | None:
                raw = (qs.get(name, [""])[0] or "").strip()
                if not raw:
                    return None
                try:
                    return float(raw)
                except ValueError:
                    return None

            min_ball = opt_float("min_ball")
            max_ball = opt_float("max_ball")
            min_aoa = opt_float("min_aoa")
            max_aoa = opt_float("max_aoa")
            sticker_raw = (qs.get("sticker", [""])[0] or "").strip()
            has_club_data = int(sticker_raw) if sticker_raw in ("0", "1") else None

            if parsed.path == "/":
                raw = HTML_PAGE.encode("utf-8")
                self.send_response(HTTPStatus.OK)
                self.send_header("Content-Type", "text/html; charset=utf-8")
                self.send_header("Content-Length", str(len(raw)))
                self.end_headers()
                self.wfile.write(raw)
                return

            if parsed.path == "/api/summary":
                with DB_LOCK:
                    conn = gs.open_db(db_path)
                    try:
                        last_sync = None
                        if nas_dir and nas_dir.exists():
                            last_sync = gs.sync_nas_inbox(conn, nas_dir, local_csv=csv_path)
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
                            params.append(date_from)
                        if date_to:
                            clauses.append("substr(shot_at, 1, 10) <= ?")
                            params.append(date_to)
                        where = f"WHERE {' AND '.join(clauses)}" if clauses else ""
                        row = conn.execute(
                            f"""
                            SELECT COUNT(*) AS shots,
                                   COUNT(DISTINCT session_id) AS sessions,
                                   SUM(CASE WHEN mode = 'course' THEN 1 ELSE 0 END) AS course_shots,
                                   SUM(CASE WHEN mode = 'range' THEN 1 ELSE 0 END) AS range_shots,
                                   SUM(CASE WHEN has_club_data = 1 THEN 1 ELSE 0 END) AS club_shots,
                                   MIN(shot_at) AS min_date,
                                   MAX(shot_at) AS max_date
                            FROM shots {where}
                            """,
                            params,
                        ).fetchone()
                        payload = {
                            "db_path": str(db_path),
                            "csv_path": str(csv_path),
                            "nas_dir": str(nas_dir) if nas_dir else None,
                            "nas_available": bool(nas_dir and nas_dir.exists()),
                            "last_sync": last_sync,
                            "totals": dict(row) if row else {},
                            "players": gs.list_players(conn),
                            "club_stats": gs.club_stats(conn, player=player, mode=mode, date_from=date_from, date_to=date_to),
                            "handicap": gs.handicap_summary(conn, player=player, date_from=date_from, date_to=date_to),
                            "skills_tests": gs.list_skills_tests(conn, player=player),
                            "sessions": [dict(r) for r in gs.list_sessions(conn, player=player, mode=mode, date_from=date_from, date_to=date_to, limit=100)],
                            "recent_shots": gs.recent_shots(
                                conn,
                                player=player,
                                mode=mode,
                                club=club,
                                session_id=session_id,
                                handedness=hand,
                                has_club_data=has_club_data,
                                min_aoa=min_aoa,
                                max_aoa=max_aoa,
                                min_ball_speed=min_ball,
                                max_ball_speed=max_ball,
                                date_from=date_from,
                                date_to=date_to,
                                limit=500 if session_id else 200,
                            ),
                        }
                    finally:
                        conn.close()
                self._send_json(payload)
                return

            if parsed.path == "/api/export.csv":
                with DB_LOCK:
                    conn = gs.open_db(db_path)
                    try:
                        text, _ = gs.export_clean_csv_text(
                            conn, player=player, mode=mode, date_from=date_from, date_to=date_to
                        )
                    finally:
                        conn.close()
                raw = text.encode("utf-8")
                fname = "gspro_shots"
                if player:
                    fname += f"_{player.lower().replace(' ', '_')}"
                if mode:
                    fname += f"_{mode}"
                if date_from and date_to:
                    fname += f"_{date_from}_to_{date_to}"
                elif date_from:
                    fname += f"_from_{date_from}"
                elif date_to:
                    fname += f"_to_{date_to}"
                self.send_response(HTTPStatus.OK)
                self.send_header("Content-Type", "text/csv; charset=utf-8")
                self.send_header("Content-Disposition", f'attachment; filename="{fname}.csv"')
                self.send_header("Content-Length", str(len(raw)))
                self.end_headers()
                self.wfile.write(raw)
                return

            self.send_error(HTTPStatus.NOT_FOUND)

        def do_POST(self) -> None:  # noqa: N802
            parsed = urlparse(self.path)
            if parsed.path == "/api/sync-nas":
                if not nas_dir:
                    self._send_json({"available": False, "nas_dir": None, "inserted": 0, "skipped": 0, "files_checked": 0})
                    return
                with DB_LOCK:
                    conn = gs.open_db(db_path)
                    try:
                        res = gs.sync_nas_inbox(conn, nas_dir, local_csv=csv_path)
                    finally:
                        conn.close()
                self._send_json(res)
                return

            try:
                body = self._read_json()
            except Exception as exc:
                self._send_json({"error": f"Invalid JSON: {exc}"}, status=400)
                return

            if parsed.path == "/api/import":
                player = (body.get("player") or "").strip()
                content = body.get("content") or ""
                filename = (body.get("filename") or "upload.csv").strip()
                hand = body.get("hand") or None
                mode = body.get("mode") or None
                if not player or not content:
                    self._send_json({"error": "player and CSV content are required"}, status=400)
                    return
                with DB_LOCK:
                    conn = gs.open_db(db_path)
                    try:
                        res = gs.import_portal_csv_text(
                            conn,
                            content,
                            source_name=filename,
                            player=player,
                            hand=hand,
                            explicit_mode=mode,
                        )
                        refresh_exports(conn)
                    except Exception as exc:
                        self._send_json({"error": str(exc)}, status=400)
                        return
                    finally:
                        conn.close()
                self._send_json(res)
                return

            if parsed.path == "/api/reassign":
                session_id = (body.get("session_id") or "").strip()
                player = (body.get("player") or "").strip()
                if not session_id or not player:
                    self._send_json({"error": "session_id and player are required"}, status=400)
                    return
                with DB_LOCK:
                    conn = gs.open_db(db_path)
                    try:
                        updated = gs.reassign_session(conn, session_id, player)
                        refresh_exports(conn)
                    finally:
                        conn.close()
                self._send_json({"session_id": session_id, "player": player, "updated": updated})
                return

            if parsed.path == "/api/reassign-shots":
                shot_keys = body.get("shot_keys") or []
                player = (body.get("player") or "").strip()
                if not isinstance(shot_keys, list) or not shot_keys or not player:
                    self._send_json({"error": "shot_keys (non-empty list) and player are required"}, status=400)
                    return
                with DB_LOCK:
                    conn = gs.open_db(db_path)
                    try:
                        updated = gs.reassign_shots(conn, shot_keys, player)
                        refresh_exports(conn)
                    finally:
                        conn.close()
                self._send_json({"player": player, "updated": updated})
                return

            if parsed.path == "/api/suggest-shots":
                shot_keys = body.get("shot_keys") or []
                if not isinstance(shot_keys, list):
                    self._send_json({"error": "shot_keys list is required"}, status=400)
                    return
                with DB_LOCK:
                    conn = gs.open_db(db_path)
                    try:
                        suggestions = gs.suggest_range_golfers(conn, shot_keys)
                    finally:
                        conn.close()
                self._send_json({"suggestions": suggestions})
                return

            if parsed.path == "/api/apply-suggestions":
                assignments = body.get("assignments") or []
                if not isinstance(assignments, list) or not assignments:
                    self._send_json({"error": "assignments list is required"}, status=400)
                    return
                with DB_LOCK:
                    conn = gs.open_db(db_path)
                    try:
                        updated = gs.apply_shot_assignments(conn, assignments)
                        refresh_exports(conn)
                    finally:
                        conn.close()
                self._send_json({"updated": updated})
                return

            if parsed.path == "/api/players":
                name = (body.get("name") or "").strip()
                hand = body.get("hand") or None
                if not name:
                    self._send_json({"error": "name is required"}, status=400)
                    return
                with DB_LOCK:
                    conn = gs.open_db(db_path)
                    try:
                        with conn:
                            gs.upsert_player(conn, name, hand)
                    finally:
                        conn.close()
                self._send_json({"name": name, "hand": hand})
                return

            self.send_error(HTTPStatus.NOT_FOUND)

    return Handler


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Local Web GUI for GSPro Shot Archive")
    parser.add_argument("--db", type=Path, default=gs.DEFAULT_DB, help=f"SQLite DB path (default: {gs.DEFAULT_DB})")
    parser.add_argument("--nas", type=Path, default=gs.DEFAULT_NAS_DIR, help=f"NAS folder (default: {gs.DEFAULT_NAS_DIR})")
    parser.add_argument("--host", default="127.0.0.1", help="Bind address (use 0.0.0.0 for LAN access)")
    parser.add_argument("--port", type=int, default=8765, help="HTTP port (default: 8765)")
    parser.add_argument("--open", action="store_true", help="Open browser automatically")
    args = parser.parse_args(argv)

    gs.open_db(args.db).close()
    server = ThreadingHTTPServer((args.host, args.port), make_handler(args.db, nas_dir=args.nas))
    url = f"http://{args.host}:{args.port}"
    print(f"GSPro Shot Archive GUI running at {url}")
    print(f"Database: {args.db}")
    print(f"NAS sync dir: {args.nas} ({'connected' if args.nas.exists() else 'not mounted'})")
    print("Press Ctrl+C to stop.")
    if args.open:
        threading.Timer(0.4, lambda: webbrowser.open(url)).start()
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nStopped.")
    finally:
        server.server_close()
    return 0


if __name__ == "__main__":
    sys.exit(main())
