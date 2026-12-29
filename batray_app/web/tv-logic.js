// BatRay by ClearEvo.com - Show on TV pure logic: fMP4 box splitting into HLS segments, links (tested)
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

// The muxer writes one byte stream - ftyp, moov, then moof+mdat pairs - but
// not strictly forward: it seeks back to patch a box header or a moof after
// its samples are written, all synchronously inside the call that closed the
// fragment. So the splitter is a positioned buffer, and the app takes segments
// only after such a call returned (a key chunk was added, or finalize ran).
// HLS wants ftyp+moov as the init segment and each moof+mdat as a media segment.

const ascii = (u8, at) => String.fromCharCode(u8[at], u8[at + 1], u8[at + 2], u8[at + 3]);

export class BoxSplitter {
  constructor() { this.buf = new Uint8Array(1 << 16); this.len = 0; this.base = 0; }
  /** A write at an absolute file position (the muxer's StreamTarget onData). */
  push(u8, position = this.base + this.len) {
    if (!(u8 instanceof Uint8Array)) u8 = new Uint8Array(u8);
    if (position < this.base) throw new Error(`write at ${position} below consumed data (${this.base})`);
    const off = position - this.base, need = off + u8.length;
    if (need > this.buf.length) { const n = new Uint8Array(Math.max(need, this.buf.length * 2)); n.set(this.buf.subarray(0, this.len)); this.buf = n; }
    this.buf.set(u8, off);
    this.len = Math.max(this.len, need);
  }
  /** Complete boxes from the front of the buffer: [{ type, start, end }]. */
  scan() {
    const out = []; let at = 0;
    const dv = new DataView(this.buf.buffer, this.buf.byteOffset, this.buf.byteLength);
    while (at + 8 <= this.len) {
      let size = dv.getUint32(at), head = 8;
      const type = ascii(this.buf, at + 4);
      if (size === 1) { if (at + 16 > this.len) break; size = Number(dv.getBigUint64(at + 8)); head = 16; }
      if (size === 0 || size < head) throw new Error(`bad box size ${size} for ${type}`);
      if (at + size > this.len) break;
      out.push({ type, start: at, end: at + size });
      at += size;
    }
    return out;
  }
  /** Drop the first n bytes (they were handed out). */
  consume(n) {
    this.buf.copyWithin(0, n, this.len); this.len -= n; this.base += n;
  }
}

/** Take whatever complete segments are available: { init, segments[] }.
 *  init = ftyp+moov once (null afterwards); each segment = moof+mdat. Call
 *  only when the muxer is between fragments (see above). */
export function takeSegments(splitter) {
  const out = { init: null, segments: [] };
  for (;;) {
    const boxes = splitter.scan();
    if (!boxes.length) break;
    const b0 = boxes[0];
    if (b0.type === 'ftyp') {
      const i = boxes.findIndex((b) => b.type === 'moov');
      if (i < 0) break;
      out.init = splitter.buf.slice(0, boxes[i].end); splitter.consume(boxes[i].end);
      continue;
    }
    if (b0.type === 'moof') {
      if (boxes.length < 2) break;
      if (boxes[1].type !== 'mdat') throw new Error(`moof followed by ${boxes[1].type}`);
      out.segments.push(splitter.buf.slice(0, boxes[1].end)); splitter.consume(boxes[1].end);
      continue;
    }
    splitter.consume(b0.end);                              // free / mfra / other boxes: not part of a segment
  }
  return out;
}

/** The playlist URL a TV fetches. */
export function tvLink(origin, id) { return `${origin}/batray/api/tv/${id}/index.m3u8`; }
/** The same stream as one growing fragmented MP4 (what a TV's own <video> element plays: Chromecast's default
 *  receiver took a plain MP4 and silently refused the HLS playlist, owner's logs 2026-09-27/28). */
export function tvMp4Link(origin, id) { return `${origin}/batray/api/tv/${id}/stream.mp4`; }

/** Segment boundary rule: frame k starts a new segment (key frame) every segS seconds. */
export function isSegmentStart(frame, fps, segS) { return frame % Math.max(1, Math.round(fps * segS)) === 0; }

// ---- The frame clock (owner's viewer log 2026-12-02: the TV stopped each time the phone came back to the tab). A
// hidden tab's timers fire on whole seconds, so "sleep 1 s after each frame" became one frame every 2 s while the
// page was in the background, each still stamped as 1 s: the stream ran at half speed, the TV's player drained its
// buffer within ~10 s and restarted at t=0. Now a frame's time is the real time since the stream (or its encoder)
// began, on the slot grid of 1 / fps: a late wake skips slots and the previous frame simply lasts longer, so the
// TV always gets as many seconds of video as went by. The loop sleeps until the next slot, not a fixed period. ----
/** One per encoder: t0 is set by the first frame. */
export function frameClock() { return { t0: null, last: -1, keyAt: 0, skipped: 0, lateRun: 0, forceKey: false }; }
/** The largest step between two frames, in slots: a segment never lasts longer than the target duration the stream
 *  gave the relay (segS + 1 s, its EXT-X-TARGETDURATION; the relay refuses over 30 s). A longer gap (a frozen page,
 *  one wake a minute) moves the clock's origin instead: the TV's timeline goes on from the last frame, a little
 *  behind the wall clock, which a live stream that was starved anyway does not mind (review 2026-12-02, F1/F2). */
export function maxStepSlots(fps, segS) { const per = Math.max(1, Math.round(fps * segS)); return Math.max(1, Math.round(fps * (segS + 1)) - (per - 1)); }
/** A new encoder takes over the same timeline: its first frame is a key frame and nothing of the old one's open
 *  segment is counted (its fragment never left the dead encoder). */
export function frameClockRebuilt(fc) { fc.forceKey = true; fc.keyAt = null; }
/** The frame for this moment, or null when this slot already has one (an early wake).
 *  Returns { slot, key, timestampUs, closedS: the segment that ends here (s) or null, skipped: slots missed now }. */
export function frameStep(fc, nowMs, fps, segS) {
  if (fc.t0 === null) fc.t0 = nowMs;
  let slot = Math.max(0, Math.floor(((nowMs - fc.t0) * fps) / 1000 + 1e-9));
  if (slot <= fc.last) return null;
  const skipped = fc.last < 0 ? 0 : slot - fc.last - 1;
  const step = maxStepSlots(fps, segS);
  if (fc.last >= 0 && slot - fc.last > step) { fc.t0 += ((slot - fc.last - step) * 1000) / fps; slot = fc.last + step; }   // a long gap: the timeline goes on from here
  const per = Math.max(1, Math.round(fps * segS));
  const key = fc.forceKey || fc.last < 0 || Math.floor(slot / per) !== Math.floor(fc.last / per);
  let closedS = null;
  if (key) { if (fc.last >= 0 && fc.keyAt !== null) closedS = (slot - fc.keyAt) / fps; fc.keyAt = slot; fc.forceKey = false; }
  fc.last = slot; fc.skipped += skipped;
  return { slot, key, timestampUs: Math.round((slot * 1e6) / fps), closedS, skipped };
}
/** What the open segment lasts so far (the last one, at a stop). */
export function openSegmentS(fc, fps) { return fc.last < 0 || fc.keyAt === null ? 0 : (fc.last + 1 - fc.keyAt) / fps; }
/** How long to sleep until the next slot (0 before the first frame). */
export function frameDelayMs(fc, nowMs, fps) { return fc.t0 === null ? 0 : Math.max(0, fc.t0 + ((fc.last + 1) * 1000) / fps - nowMs); }
/** One log line when frames start coming late (a hidden tab) and one when they are on time again, with the count:
 *  never a line per frame. Returns the line or ''. */
export function lateLine(fc, skipped) {
  if (skipped > 0) { fc.lateRun += skipped; return fc.lateRun === skipped ? `tv: frames are coming late (the tab is in the background?) - each frame lasts longer, the TV keeps real time` : ''; }
  if (fc.lateRun === 0) return '';
  const n = fc.lateRun; fc.lateRun = 0;
  return `tv: frames on time again (${n} late slot${n === 1 ? '' : 's'} meanwhile)`;
}

// ---- Upload lines: the first few in full, then one summary a minute (the 2026-12-02 viewer log had 6,172 "tv:
// seg/N" lines in two hours, which pushed everything else out of the 4,000-line log). ----
export const SEG_LOG_FIRST = 5, SEG_LOG_EVERY = 60;
export function segLogState() { return { n: 0, kb: 0, ms: 0, max: 0, since: 0 }; }
/** One uploaded segment; returns the line to log or ''. */
export function segLog(sl, path, bytes, ms) {
  sl.n++;
  const kb = bytes / 1024;
  if (sl.n <= SEG_LOG_FIRST) return `tv: ${path} ${Math.round(kb)} KB in ${ms} ms`;
  sl.since++; sl.kb += kb; sl.ms += ms; sl.max = Math.max(sl.max, ms);
  if (sl.since < SEG_LOG_EVERY) return '';
  const line = `tv: ${path} - ${sl.since} segments since the last line, ${Math.round(sl.kb / sl.since)} KB and ${Math.round(sl.ms / sl.since)} ms each on average, slowest ${sl.max} ms`;
  sl.since = 0; sl.kb = 0; sl.ms = 0; sl.max = 0;
  return line;
}

// ---- Show on TV UI state (house rule 2026-09-20): the toolbar button is
// sunk while the stream runs; pressing it again, or Close on the card, stops
// the stream (with a toast); the card's own buttons follow the same object. ----
// phases: off | starting | on
export function tvUiState() { return { phase: 'off', panelOpen: false }; }
export function tvTapDecision(ts) {
  if (ts.phase === 'on') return { action: 'stop', why: 'toolbar' };
  if (ts.phase === 'starting') { ts.phase = 'off'; return { action: 'cancel', why: 'starting' }; }   // the busy button is a cancel
  ts.panelOpen = !ts.panelOpen;
  return { action: ts.panelOpen ? 'open-panel' : 'close-panel' };
}
export function tvCloseDecision(ts) {
  ts.panelOpen = false;
  return ts.phase === 'on' ? { action: 'stop', why: 'close' } : { action: 'close-panel' };
}
export function tvStartDecision(ts) {
  if (ts.phase !== 'off') return { action: 'ignore', why: ts.phase };
  ts.phase = 'starting'; return { action: 'start' };
}
export function tvStarted(ts) { ts.phase = 'on'; ts.panelOpen = true; }
export function tvStartFailed(ts) { ts.phase = 'off'; }
export function tvStopped(ts) { ts.phase = 'off'; }
/** What every button and note shows for this state. */
export function tvButtons(ts) {
  const on = ts.phase === 'on', busy = ts.phase === 'starting';
  return { on, busy, startHidden: on, startDisabled: busy, stopHidden: !on, resDisabled: on || busy, liveHidden: !on, noteHidden: !on, panelHidden: !ts.panelOpen && !on };
}
/** A live playlist needs a few segments before a player will start: wait for 3. */
export function tvPreviewWanted(s, canHls, hasSrc) { return !!(canHls && s.segs >= 3 && !hasSrc); }
/** The TV card's own expand/collapse (owner 2026-09-26: collapsed then expanded, the preview stayed dark - the
 *  paused player sat on a position the 30 s live window had left behind): collapsing pauses and unloads the
 *  preview (the phone stops decoding, the TV stream goes on), expanding loads it again at the live edge. */
export function tvPreviewToggle(open, live, hasSrc) {
  if (!live) return 'none';
  if (!open) return hasSrc ? 'unload' : 'none';
  return hasSrc ? 'none' : 'load';
}

// ---- the phone's own preview (owner 2026-09-30: "the local view must not just go blank") ----
// The relay had expired the stream after a Wi-Fi gap and the preview <video> went dark for hours. The locally
// drawn frame is shown whenever the stream player is not actually playing: before it starts, while it
// rebuffers past a short grace, after an error, and in browsers that cannot play HLS at all (desktop).
export const PREVIEW_GRACE_MS = 3000;
export function previewState() { return { playing: false, stalledAt: 0 }; }
export function previewEvent(ps, ev, now = 0) {
  if (ev === 'playing') { ps.playing = true; ps.stalledAt = 0; }
  else if (ev === 'waiting' || ev === 'stalled') { if (ps.playing && !ps.stalledAt) ps.stalledAt = now; }
  else if (ev === 'error' || ev === 'unload' || ev === 'ended' || ev === 'emptied') { ps.playing = false; ps.stalledAt = 0; }
}
export function previewSource(ps, canHls, now = 0, graceMs = PREVIEW_GRACE_MS) {
  if (!canHls || !ps.playing) return 'local';
  if (ps.stalledAt && now - ps.stalledAt >= graceMs) return 'local';
  return 'video';
}

// ---- The reader makes the TV stream (0.9.110, owner 2026-12-02: "even if I press Show on TV on the reader or on a
// viewer, the reader does the job" - a viewer's phone got warm drawing, encoding and uploading the video over 5G, and
// the TV stopped whenever that phone left the tab). A viewer asks the reader over the room (encrypted like the data);
// the reader, on power and usually on Wi-Fi, makes the one stream and tells every viewer where it is (retained, so a
// viewer that opens later sees it). The reader can switch the asking off; a reader that cannot (no encoder, offline,
// switched off) lets the viewer make the stream itself, as before. ----
export const TV_IDLE_MS = 180000;       // a stream a viewer started stops after 3 min without a TV on it
export const TV_PULL_FRESH_S = 120;     // a TV that pulled within this counts as watching
export const TV_ANSWER_MS = 20000;      // a viewer waits this long for the reader's answer, then makes the stream itself
export const TV_INFO_EVERY_MS = 30000;  // the reader repeats its TV message this often while the stream runs
export const TV_INFO_STALE_MS = 75000;  // a viewer takes an older TV message for a stream that is gone (the reader closed)
export const TV_ID_RE = /^[A-Za-z0-9_-]{1,64}$/;
/** A viewer's request, after decryption: { act: 'start' | 'stop', nonce, res?, of? } - res: the resolution the viewer picked
 *  (G9); of (a stop): the nonce of the start it belongs to - only the request that started a stream may stop it (H1). */
export const TV_RES = ['1280x720', '1920x1080'];
export function tvReqValid(v) {
  return !!v && typeof v === 'object' && (v.act === 'start' || v.act === 'stop') && typeof v.nonce === 'string' && /^[A-Za-z0-9]{1,32}$/.test(v.nonce) && (v.res === undefined || TV_RES.includes(v.res)) && (v.of === undefined || (typeof v.of === 'string' && /^[A-Za-z0-9]{1,32}$/.test(v.of))) && (v.pack === undefined || (typeof v.pack === 'string' && v.pack.length >= 1 && v.pack.length <= 64));
}
/** The reader's own facts about its TV stream: who started it, when, when a TV was last on it. Times are a monotonic
 *  clock (performance.now) in the app; a difference below 0 (a clock that went back) counts as elapsed. */
export const TV_REQ_BUDGET = 10, TV_REQ_WINDOW_MS = 10000, TV_REQ_SENDERS = 64, TV_REQ_PER_VIEWER = 3;   // handled per window: all viewers 10 (R2), one viewer 3 (T3: Start, Stop, Start is one person)
export function tvReqState() { return { lastAt: 0, lastAct: '', from: new Map(), win: { at: 0, n: 0 }, by: null, startNonce: '', pack: '', startedAt: 0, tvSeenAt: 0 }; }
/** What the reader does with a viewer's request. act: ignore | answer (with the stream as it is) | wait (the stream is
 *  starting: answer when the start settles) | start | stop | refuse. inp: { v, allowed, running, starting, canEncode,
 *  now (monotonic), from (the viewer's socket) } */
export function tvReqDecision(rs, { v, allowed, running, starting = false, canEncode, now, from = '' }) {
  if (!tvReqValid(v)) return { act: 'ignore', why: 'malformed' };
  // A stop by the request that started the stream always goes through (F6: Stop right after Start). Anything else:
  // TV_REQ_PER_VIEWER handled per viewer and TV_REQ_BUDGET from all viewers per TV_REQ_WINDOW_MS, whatever the act
  // (R2: start/stop alternation); a clock that went back counts as elapsed (F12).
  const ownerStop = v.act === 'stop' && !!v.of && v.of === rs.startNonce && rs.by === 'viewer' && (running || starting);
  if (!ownerStop) {
    let w = rs.from.get(from);
    if (w && (now - w.at >= TV_REQ_WINDOW_MS || now < w.at)) w = null;   // a clock that went back counts as elapsed (F12)
    if (w && w.n >= TV_REQ_PER_VIEWER) return { act: 'ignore', why: 'too soon' };
    if (now - rs.win.at >= TV_REQ_WINDOW_MS || now < rs.win.at) rs.win = { at: now, n: 0 };
    if (rs.win.n >= TV_REQ_BUDGET) return { act: 'ignore', why: 'too many' };
    rs.win.n++;
    if (!w) {
      if (!rs.from.has(from) && rs.from.size >= TV_REQ_SENDERS) for (const [k, x] of rs.from) if (now - x.at >= TV_REQ_WINDOW_MS || now < x.at) rs.from.delete(k);
      w = { at: now, n: 0 }; rs.from.set(from, w);
    }
    w.n++;
  }
  rs.lastAt = now; rs.lastAct = v.act;
  if (v.act === 'start') {
    if (running) return { act: 'answer' };
    if (starting) return { act: 'wait' };
    if (!allowed) return { act: 'refuse', why: 'off' };
    if (!canEncode) return { act: 'refuse', why: 'nocodec' };
    return { act: 'start' };
  }
  if (!running && !starting) return { act: 'answer' };
  if (rs.by !== 'viewer') return { act: 'refuse', why: 'reader' };   // a stream started on the reader is stopped there
  if (!v.of || v.of !== rs.startNonce) return { act: 'refuse', why: 'other' };   // another viewer's stream: its asker stops it (H1)
  return { act: 'stop' };
}
/** A stream started for a viewer ends when no TV has been on it for TV_IDLE_MS (since its start, or since a TV last
 *  was). 'stop' | 'keep'. A stream started on the reader runs until the reader stops it, as before. The phones'
 *  own previews do not count: they ask the playlist with ?preview=1 and the relay leaves pullAgeS alone (F1). */
export function tvIdleDecision(rs, { running, subs, pullAgeS, now }) {
  if (!running || rs.by !== 'viewer') return 'keep';
  const watched = subs > 0 || (typeof pullAgeS === 'number' && pullAgeS <= TV_PULL_FRESH_S);
  const el = now - Math.max(rs.startedAt, rs.tvSeenAt);
  if (watched || el < 0) { rs.tvSeenAt = now; return 'keep'; }
  return el >= TV_IDLE_MS ? 'stop' : 'keep';
}
/** The playlist address the phones' own preview player asks for (not counted as a TV by the relay). */
export function tvPreviewLink(url) { return url + (url.includes('?') ? '&' : '?') + 'preview=1'; }
/** A viewer: the reader's last TV message is older than this (relay age at arrival + time since) = the stream is gone. */
export function tvRemoteGone(ageAtArrivalMs, sinceMs) { return ageAtArrivalMs + Math.max(0, sinceMs) > TV_INFO_STALE_MS; }
/** A viewer's clock on the reader's last TV message counts only time in which a message could have arrived: a tick
 *  gap over TV_TICK_GAP_MS (a frozen or slept page) or a tick while this phone's socket is down moves the arrival
 *  mark forward (G1: back in the tab after 2 min, a stream that never stopped was called ended). */
export const TV_TICK_GAP_MS = 5000;
export function tvHeardAt(at, gapMs, canHear) { return canHear && gapMs >= 0 && gapMs <= TV_TICK_GAP_MS ? at : at + Math.max(0, gapMs); }
/** Why the reader's stream ended, for the off message: the stop's own reason in a word the viewers can show. */
export function tvOffWhy(stopWhy) { return ({ 'no TV watching': 'idle', 'a viewer': 'viewer', 'encoder failed': 'failed', 'picture stopped': 'picture', 'relay dropped it': 'gone' })[stopWhy] || 'reader'; }
/** The stop reason for a stream that ended itself (TvStream.die's kind). */
export function tvDiedWhy(kind) { return ({ relay: 'relay dropped it', picture: 'picture stopped' })[kind] || 'encoder failed'; }
/** A viewer: can the reader make the TV stream? Only 0.9.110 and later answer a request; an older reader page (not
 *  reloaded since) would leave the viewer waiting 20 s for nothing (round 6, M3). Unknown version = ask. */
export const TV_READER_MIN = [0, 9, 110];
export function tvReaderCanMake(version) {
  const m = /^(\d+)\.(\d+)\.(\d+)/.exec(String(version || ''));
  if (!m) return true;
  const v = [+m[1], +m[2], +m[3]];
  if (v[0] === 0 && v[1] < 8) return true;                                // the Android app counts its own versions, from 0.1 (the page shared from 0.9 on): after 0.7 it goes to 1.0
  for (let i = 0; i < 3; i++) if (v[i] !== TV_READER_MIN[i]) return v[i] > TV_READER_MIN[i];
  return true;
}
/** A viewer: does the reader's message settle the ask waiting here? An answer under its nonce does; so does the
 *  broadcast that the stream is on, for a start (the reader broadcasts before it answers, F7), or off, for a stop. */
export function tvAskSettled(ask, info) {
  if (!ask) return false;
  if (info.nonce && info.nonce === ask.nonce) return true;
  return ask.act === 'start' ? info.on : !info.on;
}
/** The reader's message about its TV stream (retained slot 'tv'). Only the stream id goes: a viewer builds the links
 *  on its own origin from it, so a message can never point a TV anywhere else. */
export function tvInfo(st, { by = null, nonce = '', why = '', started = false, pack = '' } = {}) {
  const on = !!(st && st.live && st.id);
  return { on, id: on ? st.id : null, by: on ? by : null, segs: on ? st.segs : 0, queue: on ? Math.max(0, st.uploading || 0) : 0, dropped: on ? (st.droppedRecent ?? st.dropped) || 0 : 0,
    episodes: on ? st.episodes || 0 : 0, error: on && st.error ? tvErrKind(st.error).slice(0, 120) : '', nonce, why, started: on && !!started, pack: on ? String(pack || '').slice(0, 64) : '' };
}
/** A viewer's check of the reader's message: the shape, and an id that is only an id. */
export function tvInfoValid(v) {
  if (!v || typeof v !== 'object' || typeof v.on !== 'boolean') return false;
  if (v.on && !(typeof v.id === 'string' && TV_ID_RE.test(v.id))) return false;
  return ['nonce', 'why', 'error', 'pack'].every((k) => v[k] === undefined || typeof v[k] === 'string') && (v.started === undefined || typeof v.started === 'boolean');
}
/** The reader repeats the message when something a viewer shows changed, or every TV_INFO_EVERY_MS. */
export function tvInfoDue(last, info, now) {
  if (!last) return true;
  const key = (i) => `${i.on}|${i.id}|${i.segs >= 3}|${i.episodes}|${!!i.error}|${i.queue >= 2}|${i.dropped > 0}|${i.by}|${i.pack}`;   // segs >= 3: viewers stop saying "starting" at once (G6)
  const el = now - last.at;
  return key(last.info) !== key(info) || el < 0 || el >= TV_INFO_EVERY_MS;
}
/** The slow-uplink line under the stream (owner: "warn slow upload, how many waiting, drop the old ones"). '' when fine. */
/** The kind of a TV upload / status failure, without the segment number (each segment is not a new error, T1b). */
export function tvErrKind(msg) { return String(msg || '').replace(/\?[^\s:]*/g, '').replace(/token=[^\s&]*/gi, '').replace(/\bseg\/\d+/g, 'seg/N').slice(0, 160); }   // never a query or a token (U1)
export const TV_DROP_RECENT_MS = 60000;  // the card's "dropped" counts the last minute
export function tvUplinkNote({ queue, dropped }, T) { return queue >= 2 || dropped > 0 ? T.tvSlow(queue, dropped) : ''; }
/** Before a segment goes out on the reader: the live readings go first. 'send' | 'wait' | 'drop'. */
export const TV_YIELD_BYTES = 32768, TV_YIELD_MS = 3000;
export function tvYieldDecision(backlog, waitedMs) { return backlog <= TV_YIELD_BYTES ? 'send' : waitedMs >= TV_YIELD_MS ? 'drop' : 'wait'; }
