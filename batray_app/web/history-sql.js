// BatRay by ClearEvo.com - stored history: the SQL over one SQLite day database (pure over a db handle, tested in node)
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
// One SQLite database per UTC day, the live day included (owner decision
// 2026-09-24: "no more ndjson, no more gz"). Every function here takes an
// open sqlite3 oo1 DB handle and plain values, so the same code runs in the
// history worker (OPFS) and in node tests (in-memory). Nothing here touches
// a timer, the network or the DOM.
//
// Table readings: id (dense per day: the reader hands ids out, a viewer's
// copy keeps the reader's ids), t ms UTC, p pack label, the reading's
// numbers, c = cell millivolts as a little-endian u16 blob. The unique
// (p, t) index is also the range index every chart query walks.

import { CORE } from './core.js';
import { cutTol, GAP_MS, STOP_MS, DIS_A, IDLE_A, DROP, STANDBY_A } from './cutoff-logic.js';

// every statement and the schema: rust/batray_core/src/sql.rs, the same text the Android app runs
const SQL = CORE.sql;
export const COLS = SQL.COLS;
const NUM = new Set(['soc', 'v', 'i', 'w', 'ah', 'tm', 't1', 't2']);
const INT = new Set(['ch', 'ds', 'bal', 'err']);

export function ensureSchema(db) { db.exec(SQL.SCHEMA); }

/** Cell millivolts -> u16 little-endian blob (32 cells = 64 bytes); null/empty -> null. */
export function cellsToBlob(cells) {
  if (!cells || !cells.length) return null;
  const b = new Uint8Array(cells.length * 2);
  for (let i = 0; i < cells.length; i++) { const v = Math.max(0, Math.min(65535, Math.round(cells[i] || 0))); b[i * 2] = v & 0xff; b[i * 2 + 1] = v >> 8; }
  return b;
}
export function blobToCells(blob) {
  if (!blob || !blob.length) return null;
  const out = new Array(blob.length >> 1);
  for (let i = 0; i < out.length; i++) out[i] = blob[i * 2] | (blob[i * 2 + 1] << 8);
  return out;
}

const num = (x) => (x === undefined || x === null || Number.isNaN(x) ? null : Number(x));
const int = (x) => (x === undefined || x === null ? null : Number(x) ? 1 : 0);

/** Insert rows (objects with t, p, the numbers, c = cells array; id optional). INSERT OR IGNORE: a duplicate id or
 *  (p, t) is skipped, so the same rows can arrive twice (a viewer's live row and the reader's catch-up) without harm.
 *  One transaction. Returns { inserted, ignored, maxId }. */
export function insertRows(db, rows) {
  let inserted = 0, ignored = 0;
  if (!rows.length) return { inserted, ignored, maxId: maxId(db) };
  const st = db.prepare(SQL.INSERT);
  try {
    db.transaction(() => {
      for (const r of rows) {
        if (typeof r.t !== 'number' || !r.p) { ignored++; continue; }
        const vals = [r.id === undefined || r.id === null ? null : Math.round(r.id), Math.round(r.t), String(r.p)];
        for (const k of COLS.slice(2)) vals.push(NUM.has(k) ? num(r[k]) : INT.has(k) ? int(r[k]) : num(r[k]));
        vals.push(Array.isArray(r.c) ? cellsToBlob(r.c) : (r.c instanceof Uint8Array ? r.c : null));
        st.bind(vals).stepReset();
        if (db.changes() > 0) inserted++; else ignored++;
      }
    });
  } finally { st.finalize(); }
  return { inserted, ignored, maxId: maxId(db) };
}

export function maxId(db) { return db.selectValue(SQL.MAX_ID); }
export function rowCount(db) { return db.selectValue(SQL.COUNT); }

/** The largest id such that every id 1..contig is present (0 when the first row is missing or the table is empty):
 *  a viewer's copy is complete up to here; it asks the reader for the rows after it. */
export function contigId(db) {
  const min = db.selectValue(SQL.MIN_ID);
  if (min === null || min === undefined) return 0;
  if (min > 1) return 0;
  return db.selectValue(SQL.FIRST_HOLE);
}

function rowOf(o) {
  const r = { id: o.id, t: o.t, p: o.p };
  for (const k of COLS.slice(2)) if (o[k] !== null && o[k] !== undefined) r[k] = o[k];
  const c = blobToCells(o.c); if (c) r.c = c;
  return r;
}
/** Rows with id > after, ascending, at most limit (objects like the ones inserted, cells as an array). */
export function rowsAfter(db, after, limit = 5000) {
  return db.selectObjects(SQL.ROWS_AFTER, [after, limit]).map(rowOf);
}
/** The newest n rows of a pack, ascending. */
export function lastRows(db, p, n = 1) {
  return db.selectObjects(SQL.LAST_ROWS, [p, n]).map(rowOf).reverse();
}

/** Time buckets for a chart: rows of pack p with from <= t <= to grouped into stepMs buckets. Columns as arrays
 *  (uPlot style): t = bucket start (ms), the mean of every reading column (soc v i w ah tm t1 t2), wmin / wmax, n
 *  rows. A bucket holds only the numbers, never rows, so a 30 d chart costs the same memory as a 1 h one. */
const BUCKET_COLS = SQL.BUCKET_COLS;
export function buckets(db, { p, from, to, stepMs }) {
  const step = Math.max(1, Math.round(stepMs));
  const rows = db.selectObjects(SQL.BUCKETS, [step, p, Math.round(from), Math.round(to)]);
  const out = { t: [], wmin: [], wmax: [], n: [] }; for (const c of BUCKET_COLS) out[c] = [];
  for (const r of rows) { out.t.push(r.b * step); out.wmin.push(r.wmin); out.wmax.push(r.wmax); out.n.push(r.n); for (const c of BUCKET_COLS) out[c].push(r[c]); }
  return out;
}

/** One day's facts for the learned voltage cut-off over SQLite: the same as cutDayFromRows in cutoff-logic.js (a cut
 *  = a discharge row at or near the voltage whose next row, within STOP_MS, no longer discharges). */
export function cutDay(db, p, volts) {
  const top = volts + cutTol(volts);
  const agg = db.selectObject(SQL.CUT_HOURS, [p, GAP_MS]);
  const ends = db.selectObjects(SQL.CUT_ENDS, [p, DIS_A, IDLE_A, DROP, STANDBY_A, STOP_MS, top, volts - 2 * cutTol(volts)]);
  const first = db.selectObject(SQL.CUT_FIRST, [p]);
  const last = db.selectObject(SQL.CUT_LAST, [p]);
  const low = db.selectObject(SQL.CUT_LOW, [p, DIS_A]);
  const plain = (o) => (o ? { ...o } : null);
  return { n: agg ? agg.n : 0, ms: agg ? agg.ms : 0, ends: ends.map(plain), first: plain(first), last: plain(last), low: plain(low) };
}

/** Charged / discharged watt-hours of pack p between from and to: each row's power over the time since the row
 *  before it, capped at maxGapMs (a gap in the log is not energy). */
export function energyWh(db, { p, from, to, maxGapMs = 60000 }) {
  const r = db.selectObject(SQL.ENERGY, [Math.round(maxGapMs), p, Math.round(from), Math.round(to)]);
  return { charged: r ? r.charged : 0, discharged: r ? r.discharged : 0 };
}

/** First and last t and the row count of pack p from `since` on (for "how much is stored" decisions). */
export function span(db, p, since = 0) {
  const r = db.selectObject(SQL.SPAN, [p, Math.round(since)]);
  return { first: r && r.n ? r.first : null, last: r && r.n ? r.last : null, n: r ? r.n : 0 };
}

/** What a day holds: rows, ids, time range, packs. */
export function dayInfo(db) {
  const r = db.selectObject(SQL.DAY_INFO);
  const packs = db.selectValues(SQL.PACKS);
  return { rows: r.rows, maxId: r.maxId, minT: r.minT, maxT: r.maxT, packs, contig: contigId(db) };
}
/** What the day listing needs: the row count and the highest id - one light query (dayInfo's contiguity scan and
 *  pack list are for one day at a time). */
export function dayCount(db) { const r = db.selectObject(SQL.DAY_COUNT); return { rows: r.rows, maxId: r.maxId }; }
/** The database's size on disk in bytes (pages x page size). */
export function dbBytes(db) { return db.selectValue(SQL.BYTES); }

/** Merge every reading of an attached database (schema name `other`) into this one; ids are not kept (a restore
 *  into a day that already has rows). Returns the number added. */
/** Rows of the attached database `other` into this one. */
export function mergeFrom(db) {
  const before = rowCount(db);
  db.exec(SQL.MERGE);
  return rowCount(db) - before;
}

/** Does this look like a BatRay day database? (a restored or received file is checked before it is kept) */
export function looksLikeDayDb(db) {
  try {
    const t = db.selectValue(SQL.HAS_TABLE);
    if (!t) return false;
    const cols = db.selectValues(SQL.TABLE_COLS, ['readings']);
    return ['id', 't', 'p', 'w', 'soc'].every((c) => cols.includes(c));
  } catch { return false; }
}
