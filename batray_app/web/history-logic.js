// BatRay by ClearEvo.com - stored history decisions (pure, tested in node)
// Copyright (C) 2026 Kasidit Yusuf
//
// This program is free software; you can redistribute it and/or modify it
// under the terms of the GNU General Public License as published by the Free
// Software Foundation; either version 2 of the License, or (at your option)
// any later version.
//
// This program is distributed in the hope that it will be useful, but WITHOUT
// ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
// FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for
// more details: https://www.gnu.org/licenses/old-licenses/gpl-2.0.html
// Source: https://github.com/ykasidit/clearevo_online_tools
//
// The decisions of the stored history: which rows to keep, which day they
// belong to, how a viewer's copy follows the reader's ids, what to send, what
// to delete, how a chart window is bucketed, and the bookkeeping of every
// store call (timeouts, failures, read/write statistics). Storage is SQLite,
// one database per UTC day, the live day included (owner decision
// 2026-09-24); the SQL itself is in its own module and the worker does the
// I/O. `historyState()` is the one state object the app owns.

import { core, CORE } from './core.js';

export const HISTORY_FLUSH_MS = CORE.history.HISTORY_FLUSH_MS;          // rows are buffered and inserted together (one transaction)
export const HEADROOM_BYTES = CORE.history.HEADROOM_BYTES;    // free space kept: a day of two packs is ~7 MB, settings and the log a few KB
export const XFER_CHUNK = CORE.history.XFER_CHUNK;            // gz bytes per envelope (16 KB of base64 after encryption: well under any data channel limit)
export const XFER_ROWS = CORE.history.XFER_ROWS;                  // rows per transfer file (a viewer gets a day in a few files, each verified on its own)
export const XFER_MAX_ROWS = CORE.history.XFER_MAX_ROWS;            // per request, newest days first
export const XFER_BACKLOG = CORE.history.XFER_BACKLOG;         // send the next chunk only when the channels have less queued than this
export const XFER_BACKLOG_TV = 16 * 1024;       // ... while the reader makes a TV stream: below its yield line (tv-logic TV_YIELD_BYTES), or no segment ever goes (0.9.110 review G3)
/** The transfer's pacing line: a bulk transfer must not park the socket where the TV stream always yields. */
export function xferBacklog(tvRunning) { return tvRunning ? XFER_BACKLOG_TV : XFER_BACKLOG; }
export const HIST_REQ_MS = CORE.history.HIST_REQ_MS;           // a viewer asks again this often (it asks at once when the link comes up)
export const GAP_REQ_MS = CORE.history.GAP_REQ_MS;                 // ... and this soon after a live row shows a hole in its copy of today
export const GAP_ASKS_MAX = CORE.history.GAP_ASKS_MAX;                  // unanswered 5 s gap requests before falling back to the 10 min rhythm (2026-09-22 log: asked every 5 s for 5 h)
export const MIN_ROW_MS = CORE.history.MIN_ROW_MS;                 // one stored row per pack per 3 s: a BMS that pushes frames every second is shown, not logged, faster
// ---- the chart's lines (owner ask 2026-10-02: pick the readings, up to four at a time) ----
// Every column a bucket averages; a line is one of them. `scale` groups lines that share a y axis (the three
// temperatures), `dec` the digits shown, the colours are fixed per reading so a line is recognisable across sessions.
export const PARAMS = {
  soc: { col: 'soc', unit: '%', dec: 0, color: '#4aa9e0', scale: 'pct' },
  v: { col: 'v', unit: 'V', dec: 2, color: '#ffb74d', scale: 'v' },
  i: { col: 'i', unit: 'A', dec: 1, color: '#5fd39a', scale: 'i' },
  w: { col: 'w', unit: 'W', dec: 0, color: '#c792ea', scale: 'w' },
  tm: { col: 'tm', unit: '°C', dec: 1, color: '#ff8a80', scale: 'c' },
  t1: { col: 't1', unit: '°C', dec: 1, color: '#f78c6c', scale: 'c' },
  t2: { col: 't2', unit: '°C', dec: 1, color: '#ffcb6b', scale: 'c' },
  ah: { col: 'ah', unit: 'Ah', dec: 1, color: '#89ddff', scale: 'ah' },
};
export const PARAM_KEYS = Object.keys(PARAMS);
export const BUCKET_COLS = PARAM_KEYS.map((k) => PARAMS[k].col);
export const DEFAULT_PARAMS = ['soc', 'i'];                 // battery % and current (owner 2026-10-05: two lines draw fast on a 7-day window; the rest are a tap away)
export const MAX_PARAMS = 4;
/** The saved selection (localStorage JSON), or the default when it is missing, malformed, or names nothing known. */
export function parseParams(raw) {
  try {
    const a = JSON.parse(raw);
    const keys = Array.isArray(a) ? [...new Set(a.filter((k) => PARAMS[k]))].slice(0, MAX_PARAMS) : [];
    return keys.length ? keys : DEFAULT_PARAMS.slice();
  } catch { return DEFAULT_PARAMS.slice(); }
}
/** A tap on a line's chip: off when it is on (never the last one), on when there is room, else 'full'. */
export function paramTap(params, key) {
  if (!PARAMS[key]) return { action: 'ignore', params };
  if (params.includes(key)) {
    if (params.length === 1) return { action: 'last', params };
    return { action: 'off', params: params.filter((k) => k !== key) };
  }
  if (params.length >= MAX_PARAMS) return { action: 'full', params };
  return { action: 'on', params: [...params, key] };
}
/** The chips' values: at the cursor index when the pointer is on the chart, else the newest reading of each line.
 *  Returns { key, on, text } for every known reading; text is '' without data. */
export function paramChips(series, params, idx = null) {
  return PARAM_KEYS.map((key) => {
    const p = PARAMS[key], col = series ? series[p.col] : null;
    let v = null;
    if (col && col.length) {
      if (idx !== null && idx !== undefined && idx >= 0 && idx < col.length) v = col[idx];
      else for (let k = col.length - 1; k >= 0; k--) if (col[k] !== null && col[k] !== undefined) { v = col[k]; break; }
    }
    return { key, on: params.includes(key), text: v === null || v === undefined ? '' : `${v.toFixed(p.dec)} ${p.unit}` };
  });
}
export const CHART_MAX_POINTS = 800;            // buckets per chart window (a phone screen is narrower than that)
export const RANGES = { '1h': 3600e3, '6h': 6 * 3600e3, '24h': 24 * 3600e3, '7d': 7 * 86400e3, all: 0 };
export const TREND_REFRESH_MS = 10000;          // a live chart is re-queried this often (right after the flush) ...
/** ... but never more often than half a bucket: a 7-day window has 12-minute buckets, so re-querying 370k rows every
 *  10 s only drew the same picture again and made the chart lag (owner, 2026-10-05). */
export function trendRefreshMs(stepMs) { return Math.max(TREND_REFRESH_MS, Math.round((stepMs || 0) / 2)); }
// Every store call has a deadline (owner rule 2026-09-24: "no block forever"): a stuck worker or a stuck
// OPFS handle must never freeze the page. The store rejects at the deadline, logs it, and after
// STUCK_RESTART timeouts in a row restarts the worker.
export const OP_TIMEOUT_MS = { ping: 25000, insert: 8000, query: 15000, rows: 15000, days: 8000, remove: 15000, clear: 30000, export: 60000, import: 60000, log: 8000, other: 15000 };
export const STUCK_RESTART = 3;
export const STATS_LOG_MS = 60000;              // the read/write statistics line

export function historyState() {
  return {
    day: null, todayRows: 0, nextId: 1, contig: 0, days: [], backend: 'none', persistent: null, range: '6h', usage: 0, quota: 0,
    reqAt: 0, wasLive: false, gapAsks: 0, xfer: null, rx: null, gap: null, spanFirst: null, spanLast: null,
    params: DEFAULT_PARAMS.slice(),
  };
}

/** UTC calendar day of a time, YYYY-MM-DD (owner rule 2026-09-21: every stored date is GMT; only the drawing adds
 *  the browser's offset). A day database is the same day on the reader, its viewers and any later analysis. */
export function dayKey(tMs) { return core('day_key', tMs); }
/** Start of a UTC day key in ms. */
export function dayStartMs(dayKeyStr) { return core('day_start_ms', dayKeyStr); }
/** Which UTC days a window touches, oldest first. */
export function daysInRange(from, to) { return core('days_in_range', from, to); }

/** Is it time to store another row of this pack? (one per MIN_ROW_MS; the meters still paint every frame) */
/** One stored row per pack per minMs; a clock set back (NTP, by hand) is a new start, not minutes of silence. */
export function rowDue(lastRowAt, t, minMs = MIN_ROW_MS) { return core('row_due', lastRowAt, t, minMs); }

/** One reading -> one row. Short keys, cells as millivolts. The id is given by the reader when it queues the row. */
export function rowFromReading(label, d, t) { return core('row', label, d, t); }

/** Day change: the first row starts the day, a later row on a new day switches to it (ids restart at 1 in the
 *  new day's database), the same day is a noop. */
export function rolloverDecision(hs, nowDay) {
  if (hs.day === nowDay) return { action: 'noop' };
  const prev = hs.day; hs.day = nowDay; hs.todayRows = 0; hs.nextId = 1; hs.contig = 0; hs.gap = null;
  return prev ? { action: 'rollover', day: nowDay, prev } : { action: 'start', day: nowDay };
}

/** The reader hands out ids: dense per day, so a viewer's copy can tell a hole from the end. */
export function nextRowId(hs) { const id = hs.nextId; hs.nextId = id + 1; hs.todayRows++; return id; }

/** A live row on a viewer against its copy of today (ids are the reader's): 'append' when it is the next id (or
 *  a re-send of one already there), 'gap' when ids are missing before it (the row is stored anyway; the reader is
 *  asked for the rows after `contig`), 'old' when it is from a day that is not today. */
export function replicaDecision(hs, row, today) {
  const r = core('replica', hs.contig, row.id, row.t, today);
  if (r.contig !== undefined) { hs.contig = r.contig; delete r.contig; }
  return r;
}

/** A viewer's today after a received file (review round 6): the reader sends the rows it has above `after`, so a
 *  file whose `after` is within the viewer's complete run makes the copy complete to its last id - whatever ids the
 *  reader lost (a wiped or renewed file goes on numbering above the lost ones). Else the run is unchanged. */
export function receivedContig(contig, dbContig, after, lastId) {
  return core('received_contig', contig || 0, dbContig || 0, after, lastId);
}

/** The reader's id mark (round 7): today's next id, kept beside the store, so a delete, a Clear, a renewed or wiped
 *  file or a reload never numbers today from 1 again - viewers hold today's earlier rows under those ids. */
export function idMark(raw, today) { return core('id_mark', raw, today); }
/** Ids reserved ahead (round 8, F8-1): the stored mark must cover every id already handed out (a row goes to viewers
 *  the moment it is read, its flush comes up to 10 s later, and a killed page writes neither). When the next id passes
 *  the mark, reserve a block: one small write per ID_BLOCK rows; a restart skips at most ID_BLOCK unused ids. */
export const ID_BLOCK = CORE.history.ID_BLOCK;
export function idReserve(nextId, mark, block = ID_BLOCK) { return core('id_reserve', nextId, mark, block); }
/** A viewer's closed runs per day (round 7): {day: id}, from received files (receivedContig). Parsed defensively. */
export function parseRuns(raw) {
  return core('runs', raw || '');
}
/** Only the days still on disk whose file still reaches the mark: a deleted, wiped or renewed file never looks
 *  complete because of a mark it no longer backs. */
export function pruneRuns(done, days) {
  return core('runs_kept', done || {}, days || []);
}
/** The run a viewer reports for a day: its file's own run from id 1, or the closed run when the file reaches it. */
export function haveContig(dbContig, dbMaxId, done) {
  return core('have_contig', dbContig || 0, dbMaxId || 0, done);
}

/** From a listing of day databases, what to delete: the oldest past days, until the browser's free space is at
 *  least `headroom` (no day limit, owner decision 2026-09-21). */
export function retentionDecision(days, today, { usage = 0, quota = 0, headroom = HEADROOM_BYTES } = {}) {
  const go = new Set(core('retention', days, today, usage, quota, headroom));
  return { delete: days.filter((d) => go.has(d.day)).sort((x, y) => (x.day < y.day ? -1 : 1)) };
}
/** The write hit the quota: drop the oldest past day and try again, once per day. */
export function quotaDecision(days, today) { return core('quota', days, today); }
export function historySummary(days, todayRows, { usage = 0, quota = 0, headroom = HEADROOM_BYTES, today = null } = {}) {
  return core('hist_summary', days, todayRows, { usage, quota, headroom, today });
}

/** What a viewer should be sent, newest day first: for each day the rows after the id the viewer has (its `have`
 *  = [{day, maxId, contig}]; a day it lacks starts at 0; its contiguous prefix decides, so a hole is refilled).
 *  Capped at maxRows in total. */
export function transferPlan(readerDays, have, maxRows = XFER_MAX_ROWS) { return core('transfer_plan', readerDays, have, maxRows); }

/** A viewer's new plan into the running transfer's queue (review round 1: a viewer that reconnected during a transfer
 *  added another full plan under its new socket id, and plans for ids long gone stayed queued - 108k rows for one
 *  viewer). The asker's own items are replaced; items of at most keepIds socket ids are kept, the newest askers'. */
/** How long the reader waits before planning a socket's ask: at most one answered ask per socket per HIST_ASK_GAP_MS
 *  (review round 1: 60 asks from one socket in a second cost 60 flushes and day listings). A viewer's own asks come
 *  GAP_REQ_MS or more apart, so it never waits; a later ask in the window replaces the waiting one, none is dropped. */
export const HIST_ASK_GAP_MS = CORE.history.HIST_ASK_GAP_MS;
export function askDelayMs(lastAt, now, gapMs = HIST_ASK_GAP_MS) { return core('ask_delay_ms', lastAt, now, gapMs); }
export function queueMerge(queue, plan, from, keepIds = 1) { return core('queue_merge', queue, plan, from, keepIds); }

/** When to ask the reader: at once when the link comes up (`wasLive` tracks it, so a flap is not four asks in one
 *  ms), within GAP_REQ_MS after a hole in today's copy (GAP_ASKS_MAX unanswered asks, then the rhythm), and
 *  every HIST_REQ_MS while live. */
export function histReqDecision(hs, { live, now, gap = false }) {
  const r = core('hist_ask', { wasLive: hs.wasLive, reqAt: hs.reqAt, gapAsks: hs.gapAsks, rx: !!hs.rx, rxAt: hs.rxAt }, { live, now, gap });
  Object.assign(hs, r.st); return r.why ? { action: 'request', why: r.why } : { action: 'noop' };
}
/** Base64 chunks of a file for the wire. */
export function chunkB64(b64, size = Math.ceil(XFER_CHUNK * 4 / 3)) {
  const out = []; for (let i = 0; i < b64.length; i += size) out.push(b64.slice(i, i + size)); return out;
}
/** A received chunk into the viewer's assembly (one file at a time, in order; a lost chunk voids the file and the
 *  next request fetches it again). Returns the complete file {day, after, b64} when the last chunk lands. `now` marks
 *  when a chunk last arrived (no gap ask while an answer is still coming). */
export function rxChunk(hs, c, now = null) {
  if (typeof now === 'number') hs.rxAt = now;
  // a chunk 0 always starts a fresh assembly: the same file sent again after a link drop would otherwise land on the
  // half-finished parts of the first try and be dropped for a whole request round (share review 2026-11-01)
  const r = core('piece', hs.rx && { key: hs.rx.key, next: hs.rx.next, of: hs.rx.of }, { day: c.day, after: c.after || 0, of: c.of, n: c.n });
  const parts = r.fresh || !hs.rx ? [] : hs.rx.parts;                       // the bytes stay here
  hs.rx = null;
  if (r.action === 'drop') return { action: 'drop', why: `chunk ${c.n} of ${c.of} out of order` };
  parts.push(c.b64);
  if (r.action === 'file') return { action: 'file', file: { day: c.day, after: c.after || 0, b64: parts.join('') } };
  hs.rx = { ...r.rx, day: c.day, after: c.after || 0, parts };
  return { action: 'wait', have: r.rx.next, of: c.of };
}

/** The visible window for a range button; `first` = the oldest stored time (for "all"). */
export function chartRange(rangeKey, nowMs, first = null) {
  const span = RANGES[rangeKey] === undefined ? RANGES['6h'] : RANGES[rangeKey];
  const to = nowMs;
  const from = span ? to - span : (first !== null && first !== undefined ? first : to - 3600e3);
  return { from, to };
}
/** Bucket size for a window so a chart gets at most `points` buckets, never finer than a stored row. */
export function bucketStep(from, to, points = CHART_MAX_POINTS, minMs = MIN_ROW_MS) {
  return Math.max(minMs, Math.ceil(Math.max(1, to - from) / Math.max(1, points)));
}
/** Merge per-day bucket results (same step, ascending days) into one series: t in seconds (uPlot) and one column
 *  per reading in BUCKET_COLS (bucket means; a bucket without the reading is null). */
export function seriesFromBuckets(parts) {
  const out = { t: [] }; for (const c of BUCKET_COLS) out[c] = [];
  for (const b of parts) {
    for (let i = 0; i < b.t.length; i++) {
      out.t.push(b.t[i] / 1000);
      for (const c of BUCKET_COLS) { const x = b[c] ? b[c][i] : null; out[c].push(x === null || x === undefined ? null : x); }
    }
  }
  return out;
}
/** Buckets from plain rows (the memory-only backend and tests): the same columns the SQL gives. */
export function bucketsFromRows(rows, { p, from, to, stepMs }) {
  const step = Math.max(1, Math.round(stepMs)); const m = new Map();
  for (const r of rows) {
    if (r.p !== p || r.t < from || r.t > to) continue;
    const b = Math.floor(r.t / step); let a = m.get(b); if (!a) { a = { n: 0, wmin: null, wmax: null, sum: {}, cnt: {} }; m.set(b, a); }
    a.n++;
    if (r.w !== null && r.w !== undefined) { a.wmin = a.wmin === null ? r.w : Math.min(a.wmin, r.w); a.wmax = a.wmax === null ? r.w : Math.max(a.wmax, r.w); }
    for (const c of BUCKET_COLS) if (r[c] !== null && r[c] !== undefined) { a.sum[c] = (a.sum[c] || 0) + r[c]; a.cnt[c] = (a.cnt[c] || 0) + 1; }
  }
  const out = { t: [], wmin: [], wmax: [], n: [] }; for (const c of BUCKET_COLS) out[c] = [];
  for (const b of [...m.keys()].sort((x, y) => x - y)) {
    const a = m.get(b); out.t.push(b * step); out.wmin.push(a.wmin); out.wmax.push(a.wmax); out.n.push(a.n);
    for (const c of BUCKET_COLS) out[c].push(a.cnt[c] ? a.sum[c] / a.cnt[c] : null);
  }
  return out;
}
/** Energy from plain rows, the SQL's rule: each row's power over the time since the row before, gaps capped. */
export function energyFromRows(rows, { p, from, to, maxGapMs = 60000 }) {
  let charged = 0, discharged = 0, prev = null;
  for (const r of rows) {
    if (r.p !== p || r.t < from || r.t > to) continue;
    if (prev !== null && r.w !== null && r.w !== undefined) { const dt = Math.min(r.t - prev, maxGapMs); if (r.w > 0) charged += r.w * dt; else discharged += -r.w * dt; }
    prev = r.t;
  }
  return { charged: charged / 3600000, discharged: discharged / 3600000 };
}
/** Which stored days a window needs (today included). */
export function daysNeeded(days, from, to) {
  const want = new Set(daysInRange(from, to));
  return days.map((d) => d.day).filter((d) => want.has(d)).sort();
}

// ---- store call bookkeeping: timeouts, failures, statistics (owner ask 2026-09-24) ----
// ---- a corrupt day database (owner rule 2026-09-24): no repair at this stage. The worker names the day and
// raises; the caller decides - the live writer deletes today's file and starts a new one, a history reader deletes
// the file. Whole files only: rows are never removed by SQL and a file is never compacted in place - one file per
// day is the space rule (a node test greps the sources for it). ----
/** Does this SQLite error mean the file itself is damaged (as opposed to full, busy, or a bad statement)? */
export function isCorruptError(e) { return core('is_corrupt', String((e && e.message) || e || '')); }
/** What to do with a corrupt day: today's file is renewed (deleted, a new one starts), a past day is dropped. */
export function corruptDecision(day, today) { return { action: day === today ? 'renew' : 'drop', live: day === today }; }

export function opTimeoutMs(op) { return OP_TIMEOUT_MS[op] || OP_TIMEOUT_MS.other; }
export function statsState() { return { since: 0, ops: {}, timeouts: 0, fails: 0, restarts: 0, timeoutsInRow: 0 }; }
/** Record one store call: kind, duration, outcome ('ok' | 'fail' | 'timeout'), rows or bytes moved. */
export function statsAdd(st, kind, ms, outcome = 'ok', n = 0) {
  const o = st.ops[kind] || (st.ops[kind] = { n: 0, ok: 0, fail: 0, timeout: 0, ms: 0, max: 0, rows: 0 });
  o.n++; o.ms += ms; if (ms > o.max) o.max = ms; o.rows += n || 0;
  if (outcome === 'ok') { o.ok++; st.timeoutsInRow = 0; }
  else if (outcome === 'timeout') { o.timeout++; st.timeouts++; st.timeoutsInRow++; }
  else { o.fail++; st.fails++; st.timeoutsInRow = 0; }
  return o;
}
/** Does the worker look stuck? (timeouts in a row) */
export function stuckDecision(st, limit = STUCK_RESTART) { return st.timeoutsInRow >= limit ? { action: 'restart' } : { action: 'noop' }; }
/** One log line of the statistics: per kind n/ok/fail/timeout, mean and max ms, rows. */
export function statsLine(st) {
  const parts = Object.entries(st.ops).map(([k, o]) => `${k}=${o.n}(${o.ok}ok${o.fail ? `/${o.fail}fail` : ''}${o.timeout ? `/${o.timeout}timeout` : ''}) ${o.n ? Math.round(o.ms / o.n) : 0}/${o.max}ms${o.rows ? ` ${o.rows}rows` : ''}`);
  return `history stats: ${parts.length ? parts.join(' · ') : 'no calls yet'}${st.restarts ? ` · restarts=${st.restarts}` : ''}`;
}
/** Reset the counters (a new statistics window). */
export function statsReset(st, now) { st.ops = {}; st.since = now; }
