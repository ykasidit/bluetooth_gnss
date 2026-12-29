// BatRay by ClearEvo.com - stored debug log pure decisions: session files, rolling, retention, what Upload sends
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
// Source: https://github.com/ykasidit/clearevo_online_tools//
// Owner ask 2026-09-23: the debug log lives in the browser's private storage,
// not only in a 4000-line ring buffer that a refresh empties and a busy hour
// fills. One file per session, rolled at LOG_FILE_MAX with a new timestamp
// and the same session id, the newest LOG_FILES_MAX files kept. Every
// decision is here; the history worker writes the files; the app shell wires it.

import { core, CORE } from './core.js';
import { statusLine } from './status-logic.js';

export const LOG_FILE_MAX = 10 * 1048576;
export const LOG_FILES_MAX = 10;
export const LOG_FLUSH_MS = 3000;
export const LOG_UPLOAD_MAX = 4 * 1048576;        // what the relay accepts (log.rs MAX_LOG_BYTES)
export const LOG_KEY = 'batray_debuglog';        // localStorage: '1' = the person ticked it; off until then (0.9.75)
/** Owner 2026-10-06: the debug log is kept only after the person ticks the box - consent first, nothing by default. */
export const logKeepOn = (raw) => raw === '1';

export function logState(on = true, sid = null) {
  return { on: !!on, sid: sid || newSessionId(), file: null, fileBytes: 0, pending: [], pendBytes: 0, files: [], sessionBytes: 0, fileMax: LOG_FILE_MAX, filesMax: LOG_FILES_MAX, backend: 'none' };
}
export function newSessionId() { return Math.random().toString(36).slice(2, 8).padEnd(6, '0'); }
const utf8 = new TextEncoder();
/** log-2026-09-23T01-02-03Z-<sid>.txt: sorts by time, names the session, opens anywhere. */
export function logFileName(startMs, sid) { return `log-${new Date(startMs).toISOString().replace(/\.\d{3}Z$/, 'Z').replace(/:/g, '-')}-${sid}.txt`; }
export function parseLogName(name) {
  const m = /^log-(\d{4}-\d{2}-\d{2})T(\d{2})-(\d{2})-(\d{2})Z-([a-z0-9]{6})\.txt$/.exec(name);
  return m ? { start: Date.parse(`${m[1]}T${m[2]}:${m[3]}:${m[4]}Z`), sid: m[5] } : null;
}
/** A line was logged: queue it for the file (the ring buffer is the caller's). */
export function logQueue(ls, line) {
  if (!ls.on) return false;
  ls.pending.push(line); ls.pendBytes += utf8.encode(line).length + 1;
  return true;
}
/** Where the queued lines go: the current file, or a new one when the current would pass fileMax (or none is open).
 *  A new file starts with the header facts block, so every file is a complete, uploadable log on its own. */
export function flushPlan(ls, now) {
  if (!ls.pending.length) return { action: 'noop' };
  const roll = !ls.file || ls.fileBytes + ls.pendBytes > ls.fileMax;
  return { action: 'write', file: roll ? logFileName(now, ls.sid) : ls.file, roll, bytes: ls.pendBytes, lines: ls.pending.length };
}
/** Take the queued lines out BEFORE the write is awaited (0.9.82): lines logged while a write was in flight went into
 *  the same array and flushDone emptied it after the write - each lost for good (the seahut reader's log 2026-10-29
 *  missed the very lines that told which flow started an attempt). */
export function logTake(ls) {
  const lines = ls.pending, bytes = ls.pendBytes; ls.pending = []; ls.pendBytes = 0;
  return { lines, bytes };
}
/** A write failed: its lines go back in front of what was queued meanwhile, at most maxBytes kept (the newest) - a store
 *  that stays down must not grow the queue without bound (history review 2026-11-01: they had been dropped). */
export const LOG_REQUEUE_MAX = 1048576;
export function logUntake(ls, lines, maxBytes = LOG_REQUEUE_MAX) {
  const all = lines.concat(ls.pending);
  let bytes = 0, from = all.length;
  while (from > 0) { const b = utf8.encode(all[from - 1]).length + 1; if (bytes + b > maxBytes) break; bytes += b; from--; }
  ls.pending = all.slice(from); ls.pendBytes = bytes;
  return all.length - ls.pending.length;
}
/** After the write landed. */
export function flushDone(ls, file, fileBytes, wrote) {
  ls.file = file; ls.fileBytes = fileBytes; ls.sessionBytes += wrote;
}
/** Files beyond the newest `max`, oldest first (names sort by time). */
export function logRetention(files, max = LOG_FILES_MAX) {
  const sorted = [...files].filter((f) => parseLogName(f.name)).sort((a, b) => (a.name < b.name ? -1 : 1));
  return sorted.length > max ? sorted.slice(0, sorted.length - max) : [];
}
export function logSummary(files) { return { files: files.length, bytes: files.reduce((a, f) => a + (f.bytes || 0), 0) }; }
/** What Upload sends: the stored session file when it fits the relay's limit, its tail (after the header) when it does
 *  not, else the ring buffer. `header` = the facts block, `ring` = the buffer text. */
export function uploadBody({ header, ring, stored, limit = LOG_UPLOAD_MAX }) {
  const head = header.join('\n') + '\n---\n';
  if (stored && stored.length) {
    // the relay takes only text that starts with the BatRay header line: a stored file without one gets ours on top
    if (stored.length <= limit) return stored.startsWith('BatRay v') ? { body: stored, source: 'file' } : { body: head + stored, source: 'file' };
    const room = Math.max(0, limit - head.length - 120);
    const cut = stored.length - room;
    return { body: `${head}(stored log is ${stored.length} B: this is its tail from byte ${cut})\n${stored.slice(cut)}`, source: 'file-tail' };
  }
  return { body: head + ring, source: 'ring' };
}
/** Auto upload (0.9.88, owner 2026-11-21: "if debug is enabled, toast that and auto upload every 15 minutes"): while
 *  the debug log is on, the lines logged since the last auto upload go to the relay every AUTO_UPLOAD_MS, under the
 *  device header. `au.sent` = the line number (count of lines logged this page load) the last upload reached; a failed
 *  upload leaves it, so the next one carries the backlog. Lines that left the ring before they were sent are counted. */
export const AUTO_UPLOAD_MS = 15 * 60000;
export function autoUploadState(from = 0) { return { sent: from, n: 0, fails: 0, lastId: null }; }
/** seq = lines logged so far; ring = the newest lines in memory (ring[last] is line seq). Null when nothing is new. */
export function autoUploadPlan(au, { seq, ring, header, sid, limit = LOG_UPLOAD_MAX }) {
  if (seq <= au.sent) return null;
  const first = seq - ring.length;                       // lines before this one left the ring
  const from = Math.max(au.sent, first), lost = from - au.sent, n = au.n + 1;
  const head = header.join('\n') + '\n---\n';
  const mark = (cut) => `(auto upload ${n} of session ${sid}: lines ${from + cut + 1}-${seq}${lost + cut ? `, ${lost + cut} earlier lines not in memory any more (the stored file has them)` : ''})\n`;
  const lines = ring.slice(from - first);
  let cut = 0, size = lines.reduce((a, l) => a + l.length + 1, 0);
  while (cut < lines.length && head.length + mark(cut).length + size > limit) { size -= lines[cut].length + 1; cut++; }   // too big: keep the newest
  return { body: head + mark(cut) + lines.slice(cut).join('\n'), from, to: seq, lost: lost + cut, n };
}
export function autoUploadDone(au, plan, id) {
  if (id) { au.sent = plan.to; au.n = plan.n; au.fails = 0; au.lastId = id; } else au.fails++;
}
/** The reader's log beside a viewer's (0.9.89, owner 2026-11-21: "if reader already debug on, a viewer can try get it
 *  within timeout ... so comes together"). The viewer sends a nonce; the reader uploads now (its auto upload, so only
 *  the lines since the last one) and answers with the id, only when its own debug log is on - a viewer can never switch
 *  it on. A second ask within LOG_REQ_MIN_MS gets the same id instead of another upload. */
export const LOG_REQ_MIN_MS = CORE.share.LOG_REQ_MIN_MS;
export const READER_LOG_WAIT_MS = 20000;
export const logNonceOk = (n) => typeof n === 'string' && /^[A-Za-z0-9]{1,32}$/.test(n);
export function logReqState() { return { lastAt: 0, lastId: null, asks: 0 }; }
export function logReqDecision(rs, { on, now, minMs = LOG_REQ_MIN_MS }) {
  rs.asks++;
  const act = core('log_ask', on, rs.lastId, rs.lastAt, now, minMs);
  return act === 'reuse' ? { act, id: rs.lastId } : { act };
}
export function logReqDone(rs, id, now) { if (id) { rs.lastId = id; rs.lastAt = now; } }
/** The viewer's line about the reader's log: goes into the viewer's own upload. */
export function readerLogLine(reply, waitS) {
  if (!reply) return `log upload: no answer from the reader in ${waitS} s - its log is not part of this upload`;
  if (reply.id) return `log upload: the reader's debug log is id ${reply.id}${reply.sid ? ` (its session ${reply.sid})` : ''}`;
  return reply.why === 'off' ? "log upload: the reader's debug log is off (the bug button on the reader phone), nothing from it" : `log upload: the reader could not upload its log (${reply.why || 'no reason given'})`;
}
/** Copy / Upload while the stored log is off: greyed with a title that says where to turn it on. */
/** The debug controls (0.9.79): the toolbar's bug button shows the choice (pressed = the log is kept), Upload log
 *  shows next to it only while kept, and the Debug card's Copy / Upload are disabled while not. */
export function debugButtons(on) { return { pressed: !!on, upload: !!on, disabled: !on }; }

// ---- the boot trail (0.9.71): index.html's inline script keeps the stages of each page load in BOOT_KEY (and moves
// the one before into BOOT_PREV_KEY) before any module runs; app.js adds 'module' and 'ready'. A load that never
// reached 'ready' is the blank tab the owner met twice on 2026-10-05, which left no other trace.
export const BOOT_KEY = 'batray_boot';
export const BOOT_PREV_KEY = 'batray_boot_prev';
/** Lines about the previous page load: [] when it started normally or there is no record. */
export function bootReport(prev) {
  if (!prev || typeof prev !== 'object' || !Array.isArray(prev.st)) return [];
  const stages = prev.st.map(([name, ms]) => `${name} +${ms} ms`).join(', ');
  const when = typeof prev.t === 'number' ? new Date(prev.t).toISOString() : '?';
  if (prev.st.some(([name]) => name === 'ready') && !prev.err) return [];
  const last = prev.st.length ? prev.st[prev.st.length - 1][0] : '?';
  const out = [`PREVIOUS PAGE LOAD at ${when} ${prev.st.some(([name]) => name === 'ready') ? 'started but logged an error' : `NEVER FINISHED STARTING: it got as far as '${last}'`} (${stages})`];
  if (prev.err) out.push(`  its error: ${prev.err}`);
  if (!prev.st.some(([name]) => name === 'module')) out.push('  the app module never ran: a script that did not load, or a stuck page process (closing every Chrome tab cleared it on 2026-10-05)');
  return out;
}

// ---- the last-run record (owner ask 2026-09-23): Chrome gives a page no tombstone after an "Aw, Snap", so the
// app writes one itself every MEM_LOG_MS into localStorage and marks it clean on pagehide. The next start reads it
// and puts what it says at the top of the new log; the previous session's stored log file is the rest of the story.
export const LASTRUN_KEY = 'batray_lastrun';
export function lastRunRecord({ sid, now, mem, rows, state, file, clean = false, browser = '', status = null }) {
  return { sid, at: now, mem: mem ? { used: mem.used, limit: mem.limit } : null, rows: rows || 0, state: state || '', file: file || null, clean: !!clean, browser: browser || '', status: status || null };
}
/** Lines for the top of a new log about the previous run: null when there was none. */
// `browser` = "chrome 96" (name and version, 0.9.69): a Play Store update of Chrome stops it - the open tab goes with it
// and comes back only when someone opens Chrome - so an unclean end plus a changed version is named as the likely cause.
export function lastRunReport(prev, now, { wasDiscarded = false, navType = '', browser = '' } = {}) {
  if (!prev || typeof prev !== 'object' || typeof prev.at !== 'number') return null;
  const ago = Math.max(0, Math.round((now - prev.at) / 60000));
  const when = `${new Date(prev.at).toISOString()} (${ago} min before this start)`;
  const lines = [];
  if (prev.clean) lines.push(`previous session ${prev.sid || '?'} ended cleanly at ${when}${prev.file ? `; its log file: ${prev.file}` : ''}`);
  else {
    lines.push(`previous session ${prev.sid || '?'} ENDED WITHOUT A CLEAN EXIT (a crash, an "Aw, Snap", a killed tab, or a lost power): last seen ${when}`);
    lines.push(`  last known: state ${prev.state || '?'}; memory ${prev.mem ? `${Math.round(prev.mem.used / 1048576)} MB of ${Math.round(prev.mem.limit / 1048576)} MB` : 'unknown'}; ${prev.rows} rows in memory${prev.file ? `; its log file: ${prev.file} (Browse in the History card)` : ''}`);
  }
  if (prev.browser && browser && prev.browser !== browser) lines.push(`  the browser changed since: ${prev.browser} -> ${browser}${prev.clean ? '' : ' - an update closes the browser and every tab in it, the likely end of that session'}`);
  if (prev.status) lines.push(`  its last status (${Math.max(0, Math.round((now - (prev.status.t || prev.at)) / 1000))} s before this start): ${statusLine(prev.status)}`);
  lines.push(`  this start: ${navType || 'navigate'}${wasDiscarded ? '; Chrome had DISCARDED the tab (memory pressure) and this is its reload' : ''}`);
  return lines;
}
