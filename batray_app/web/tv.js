// BatRay by ClearEvo.com - Show on TV: draws frames, encodes them in the browser (WebCodecs), muxes fMP4 and uploads an HLS window to the relay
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

import { Muxer, StreamTarget } from './mp4-muxer.js';
import { BoxSplitter, takeSegments, tvLink, tvMp4Link, frameClock, frameClockRebuilt, frameStep, frameDelayMs, openSegmentS, lateLine, segLogState, segLog, tvYieldDecision, tvErrKind, TV_DROP_RECENT_MS } from './tv-logic.js';
import { drawTvFrame } from './tv-draw.js';
import { Channel, select, sleep, every, isAbort, abortError, deadline } from './sync.js';

const API = '/batray/api';
// H.264 first (what a Chromecast / Android TV / smart-TV player expects in HLS);
// VP9 stays as the fallback for browsers built without H.264.
export const TV_CODECS = ['avc1.42E01E', 'avc1.4D401F', 'avc1.640028', 'vp09.00.10.08'];
// The stream is three loops under one stop signal (house rule, 0.9.84): frames (draw + encode, 1 / fps), the status
// poll (5 s) and the uploader (one PUT at a time from a queue). An upload that hangs ends after UPLOAD_MS instead of
// holding every later segment; a queue longer than QUEUE_MAX (an uplink slower than the stream) drops its oldest
// segments - a live picture never needs an old one - instead of growing for as long as the phone runs.
export const UPLOAD_MS = 15000, QUEUE_MAX = 20, STOP_DRAIN_MS = 15000;
// A WebCodecs encoder can die under the page (Chrome reclaims a hardware codec, MediaCodec fails) or wedge with its
// queue full: the frame loop builds a new one (a new init segment goes first, as in a revival), at most REBUILD_MAX
// times an hour; after that the stream stops and says so instead of sitting "live" on a frozen picture.
export const REBUILD_MAX = 5, BUSY_MS = 10000, RELAY_MS = 15000;
const REVIVE_BACKOFF_MS = [5000, 15000, 60000];                            // a relay that will not take the stream back is asked again this slowly
const MIN_SLEEP_MS = 5;                                                 // the loop never spins: an early wake sleeps at least this
const END = Symbol('end');
/** The muxer the stream uses (exported so a test builds exactly this one): fragmented MP4, one fragment per segment,
 *  and `live` - the vendored muxer then keeps no list of finished fragments (they were kept for an index a live
 *  stream never writes: ~34 MB a day of 1 s fragments, long-run review 2026-11-05).
 *  @param {{ codec: string, width: number, height: number, segS: number }} o @param {any} target */
export function muxerOptions(o, target) {
  // one fragment per key frame (minFragmentDuration 0): the frame clock decides where a segment ends and the muxer
  // follows, so a short segment after a late wake cannot shift every later duration by one (review 2026-12-02, F10);
  // "permissive" (a BatRay patch of the muxer): an encoder rebuilt mid-stream goes on with the stream's timeline (F3)
  return { target, video: { codec: o.codec.startsWith('avc') ? 'avc' : 'vp9', width: o.width, height: o.height }, fastStart: 'fragmented', minFragmentDuration: 0, firstTimestampBehavior: 'permissive', live: true };
}

async function j(path, init = {}) {
  const r = await fetch(`${API}/${path}`, init);
  const body = await r.json().catch(() => ({}));
  if (!r.ok) { const e = new Error(`${path.split('?')[0]}: ${r.status} ${body.error || ''}`.trim()); e.status = r.status; throw e; }   // never the query: it holds the stream's token (round 11, U1)
  return body;
}

export class TvStream {
  /** opts: { width, height, fps, segS, bitrate, model(), log, onState, codecs, texts, uploadMs, queueMax } */
  constructor(o) {
    this.width = o.width || 1920; this.height = o.height || 1080; this.fps = o.fps || 1; this.segS = o.segS || 1;   // 1 s segments: a player needs 3 before it starts, so the first picture is ~3-4 s out
    this.bitrate = o.bitrate || Math.round(this.width * this.height * 0.25);   // ~500 kbps at 1080p: a near-static picture needs far less
    this.model = o.model || (() => ({ waiting: true })); this.log = o.log || (() => {}); this.onState = o.onState || (() => {});
    this.codecs = o.codecs || TV_CODECS;
    this.state = { live: false, url: null, mp4Url: null, id: null, codec: null, segs: 0, bytes: 0, hits: 0, pullAgeS: null, subs: 0, error: null, uploading: 0, dropped: 0, droppedRecent: 0 };
    this.onFrame = o.onFrame || (() => {});
    this.state = { ...this.state, episodes: 0 };
    this.frame = 0; this.n = 0; this.tick = 0; this.fc = frameClock(); this.pendingDurs = []; this.segLog = segLogState();
    this.now = o.now || (() => performance.now());                       // the frame clock: monotonic, a hidden tab's late wakes included
    this.initSent = false; this.initBytes = null; this.reviving = false; this.unconfirmed = false; this.reviveFails = 0; this.reviveAt = 0;
    this.errs = { upload: { last: null, repeat: 0 }, status: { last: null, repeat: 0 } };   // one dedupe per caller: an upload and a status error alternating must not defeat it (T1)
    this.uploadMs = o.uploadMs || UPLOAD_MS; this.queueMax = o.queueMax || QUEUE_MAX;
    this.yieldTo = o.yieldTo || null;                                    // the reader: bytes still queued on the share socket - the live readings go first (0.9.110)
    this.q = new Channel(); this.ac = new AbortController(); this.task = null; this.startTask = null; this.sendTask = null; this.stopped = false; this.dropped = 0; this.dropTimes = [];
    this.encErr = null; this.busySince = null; this.rebuilds = []; this.died = false;
  }
  emit() { this.recentDrops(); this.onState({ ...this.state }); }
  /** A dropped segment: the total for the log, the last minute's for the card (G7: one drop said "slow upload" for hours). */
  noteDrop() { this.dropped++; this.state.dropped = this.dropped; this.dropTimes.push(this.now()); this.recentDrops(); }
  recentDrops() {
    const now = this.now();
    while (this.dropTimes.length && (now - this.dropTimes[0] > TV_DROP_RECENT_MS || this.dropTimes.length > 120)) this.dropTimes.shift();
    this.state.droppedRecent = this.dropTimes.length;
  }

  /** One start per stream: a second call gets the first one's promise (never a second relay stream). */
  start() { if (this.startTask === null) this.startTask = this.begin(); return this.startTask; }
  async begin() {
    if (typeof VideoEncoder === 'undefined' || typeof VideoFrame === 'undefined') { const e = new Error('no WebCodecs'); e.code = 'nocodec'; throw e; }
    const probeBy = deadline(RELAY_MS);                                    // all probes together: bounded and stoppable (G8)
    for (const c of this.codecs) {
      const cfg = this.encoderConfig(c);
      if (probeBy.left() <= 0) { this.log(`tv: codec ${c} not probed - the probes took over ${RELAY_MS / 1000} s`); continue; }
      try {                                                                // a probe that never answers counts as "not supported"
        const r = await select(this.ac.signal, { probe: () => VideoEncoder.isConfigSupported(cfg), late: (s) => sleep(probeBy.left(), s) });
        if (r.key === 'late') { this.log(`tv: codec ${c} probe gave no answer`); continue; }
        this.log(`tv: codec ${c} ${r.value.supported ? 'supported' : 'not supported'}`); if (r.value.supported) { this.codec = c; break; }
      } catch (e) { if (isAbort(e)) throw e; this.log(`tv: codec ${c} probe failed: ${e.message}`); }
    }
    if (!this.codec) { const e = new Error('no supported video encoder'); e.code = 'nocodec'; throw e; }
    this.own();                                                           // stopped while the codecs were probed
    const signal = this.ac.signal;
    const r = await select(signal, {
      post: (s) => j('tv', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ codecs: this.codec, target: this.segS + 1 }), signal: s }),
      late: (s) => sleep(RELAY_MS, s),
    });
    if (r.key === 'late') throw new Error(`the relay did not answer in ${RELAY_MS / 1000} s`);
    const { tv, token } = r.value;
    this.id = tv; this.token = token;
    this.own();
    this.state.id = tv; this.state.url = tvLink(location.origin, tv); this.state.mp4Url = tvMp4Link(location.origin, tv); this.state.codec = this.codec;
    this.canvas = document.createElement('canvas'); this.canvas.width = this.width; this.canvas.height = this.height;
    this.ctx = this.canvas.getContext('2d', { alpha: false });
    this.makeEncoder();
    this.log(`tv: ${this.width}x${this.height} ${this.codec} ${Math.round(this.bitrate / 1000)} kbps, ${this.segS} s segments -> ${this.state.url}`);
    this.state.live = true; this.emit();
    const died = (what) => (e) => {
      if (isAbort(e)) return;
      this.fail(new Error(`${what} loop died: ${e.message}`));
      if (what === 'frame') this.die(`the picture stopped (${e.message})`, 'picture');    // no frames: the stream must not sit "live" (F9)
    };
    this.task = this.frames(signal).catch(died('frame'));
    void every(5000, () => this.poll(), { signal, onError: (e) => this.uploadFailed(`status: ${e.message}`, 'status') }).catch(died('status'));
    this.sendTask = this.sender().catch(died('upload'));                 // not on the stop signal: stop() drains it first
    return this.state.url;
  }
  /** Stopped meanwhile: end start() here (an encoder made after a stop would never be closed). */
  own() { if (this.stopped) throw abortError(); }
  /** A fresh splitter, muxer and encoder: at start, and when the old encoder died. Its first fragment carries a new
   *  init segment, sent before its segments (the queue keeps the order). */
  makeEncoder() {
    this.splitter = new BoxSplitter();
    this.muxer = new Muxer(muxerOptions(this, new StreamTarget({ onData: (d, pos) => this.splitter.push(d, pos) })));
    this.encoder = new VideoEncoder({
      output: (chunk, meta) => {
        try { this.muxer.addVideoChunk(chunk, meta); if (chunk.type === 'key') this.harvest(); } catch (e) { this.encErr = this.encErr || e; }
      },
      error: (e) => { this.encErr = this.encErr || e; },                // the boundary only notes it; the frame loop recovers
    });
    this.encoder.configure(this.encoderConfig(this.codec));
    frameClockRebuilt(this.fc); this.pendingDurs = []; this.initSent = false; this.busySince = null;   // the same timeline: the new encoder starts with a key frame where the last one stopped
  }
  /** The encoder died or wedged: a new one, or - past REBUILD_MAX an hour - the stream stops and says so. */
  recover() {
    const e = this.encErr, now = this.now(); this.encErr = null;
    this.rebuilds = this.rebuilds.filter((t) => now - t < 3600e3);
    if (this.rebuilds.length >= REBUILD_MAX) {
      this.log(`tv: the encoder failed again (${e.message}) - ${REBUILD_MAX} new ones within an hour, the stream stops`);
      this.die(`the video encoder keeps failing (${e.message})`, 'encoder');         // the uploader ends after what is queued, stopped or not
      return;
    }
    this.rebuilds.push(now);
    this.log(`tv: the encoder failed (${e.message}) - building a new one (${this.rebuilds.length} in the last hour)`);
    try { if (this.encoder.state !== 'closed') this.encoder.close(); } catch { /* already gone */ }
    this.makeEncoder();
    this.state.episodes++; this.emit();
  }
  encoderConfig(codec) {
    const cfg = { codec, width: this.width, height: this.height, bitrate: this.bitrate, framerate: this.fps, latencyMode: 'realtime' };
    if (codec.startsWith('avc')) cfg.avc = { format: 'avc' };
    return cfg;
  }
  /** Draw and encode one frame per slot of 1 / fps on the real clock (frameStep: a late wake skips slots, the stream
   *  keeps real time). A frame that throws is reported and the loop goes on. */
  async frames(signal) {
    for (;;) {
      if (this.encErr) {
        try { this.recover(); } catch (e) { this.encErr = e; this.log(`tv: building a new encoder failed (${e.message})`); await sleep(1000 / this.fps, signal); continue; }   // counted as a rebuild: REBUILD_MAX ends it (F9)
      }
      if (this.died) return;
      try { this.tickFrame(); } catch (e) { this.encErr = this.encErr || e; }
      // an encoder that is busy or not ready: wait a frame period, never a 5 ms poll (F4) - judged from the encoder
      const enc = this.encoder, held = !enc || enc.state !== 'configured' || enc.encodeQueueSize > 2;
      await sleep(held ? 1000 / this.fps : Math.max(MIN_SLEEP_MS, frameDelayMs(this.fc, this.now(), this.fps)), signal);
    }
  }
  tickFrame() {
    if (this.stopped || !this.encoder) return 'skip';
    if (this.encoder.state === 'closed') { this.encErr = this.encErr || new Error('the encoder was closed'); return 'skip'; }
    if (this.encoder.state !== 'configured') return 'skip';
    if (this.encoder.encodeQueueSize > 2) {                                // busy: skip the frame; wedged for BUSY_MS: a new encoder
      const now = this.now();                                             // monotonic: a wall clock set forward is not a wedge
      if (this.busySince === null) { this.busySince = now; this.log('tv: encoder busy, frames skipped'); }
      else if (now - this.busySince > BUSY_MS) this.encErr = new Error(`the encoder has been busy for ${Math.round(BUSY_MS / 1000)} s`);
      return 'skip';
    }
    this.busySince = null;
    const f = frameStep(this.fc, this.now(), this.fps, this.segS);
    if (!f) return 'early';                                               // an early wake: this slot has its frame
    const late = lateLine(this.fc, f.skipped); if (late) this.log(late);
    this.tick++;
    let m; try { m = this.model(); } catch (e) { m = { waiting: true, waitingTxt: e.message }; }
    drawTvFrame(this.ctx, this.width, this.height, { tick: this.tick, ...m });
    try { this.onFrame(this.canvas); } catch { /* the preview is optional */ }
    if (f.closedS !== null) this.pendingDurs.push(f.closedS);
    const vf = new VideoFrame(this.canvas, { timestamp: f.timestampUs, duration: Math.round(1e6 / this.fps) });
    try { this.encoder.encode(vf, { keyFrame: f.key }); } finally { vf.close(); }
    this.frame++;
    return 'ok';
  }
  /** Called right after the muxer closed a fragment: everything buffered is final. */
  harvest() {
    const { init, segments } = takeSegments(this.splitter);
    if (init) this.initBytes = init;
    if (init && !this.initSent) { this.initSent = true; this.upload('init.mp4', init); }
    for (const seg of segments) { const dur = this.pendingDurs.length ? this.pendingDurs.shift() : openSegmentS(this.fc, this.fps); this.upload('seg', seg, `&dur=${dur.toFixed(3)}`); }   // numbered when sent: a dropped segment leaves no gap in the playlist
  }
  /** Queue an upload; the uploader loop sends them in order. */
  upload(path, bytes, extra = '') {
    if (path.startsWith('seg')) {
      while (this.q.size >= this.queueMax) {
        const old = this.q.remove((x) => x !== END && x.path.startsWith('seg'));
        if (!old) break;
        this.state.uploading--; this.noteDrop();
        if (this.dropped === 1 || this.dropped % 50 === 0) this.log(`tv: the uplink is behind - dropped ${this.dropped} old segment${this.dropped > 1 ? 's' : ''} so far (queue ${this.queueMax})`);
      }
    }
    this.state.uploading++;
    this.q.push({ path, bytes, extra });
  }
  /** One PUT at a time until stop() queues END. */
  async sender() {
    for (;;) {
      const job = await this.q.next();
      if (job === END) return;
      try { await this.put(job); } finally { this.state.uploading--; this.emit(); }
    }
  }
  async put({ path: queued, bytes, extra }) {
    if (queued === 'seg' && this.yieldTo && !(await this.yielded())) return;   // before it is numbered: a dropped one leaves no gap
    const path = queued === 'seg' ? `seg/${this.n++}` : queued;
    if (this.stopped && !path.startsWith('seg')) return;
    if (this.reviving && path.startsWith('seg')) return;                    // queued before the init goes again: the relay would refuse them
    if (path === 'init.mp4') this.reviving = false;
    const t0 = Date.now();
    try {
      const r = await select(null, {
        put: (s) => fetch(`${API}/tv/${this.id}/${path}?token=${this.token}${extra}`, { method: 'PUT', body: bytes, signal: s }),
        late: (s) => sleep(this.uploadMs, s),
      });
      if (r.key === 'late') throw new Error(`${path}: no answer in ${this.uploadMs / 1000} s`);
      const res = r.value;
      if ((res.status === 404 || res.status === 409) && path.startsWith('seg')) { this.revive(`${path}: ${res.status}`); return; }
      if (res.status === 404 && path === 'init.mp4') { this.log('tv: the relay no longer has this stream (404 on the init segment)'); this.die('the relay no longer has this stream', 'relay'); return; }
      if (!res.ok) throw new Error(`${path}: ${res.status}`);
      this.state.bytes += bytes.length; if (path.startsWith('seg')) { this.state.segs++; this.unconfirmed = false; }
      this.uploadOk();
      const line = path.startsWith('seg') ? segLog(this.segLog, path, bytes.length, Date.now() - t0) : `tv: ${path} ${Math.round(bytes.length / 1024)} KB in ${Date.now() - t0} ms`;
      if (line) this.log(line);
    } catch (e) { this.uploadFailed(e.message); }
  }
  /** The live readings first (owner 2026-12-02: the TV must never stall the data stream): while the share socket has
   *  more than TV_YIELD_BYTES queued, a segment waits (up to TV_YIELD_MS), then it is dropped - a live picture never
   *  needs an old one. Returns whether to send. */
  async yielded() {
    const t0 = this.now();
    for (;;) {
      const d = tvYieldDecision(this.yieldTo(), this.now() - t0);
      if (d === 'send') return true;
      if (d === 'drop') {
        this.noteDrop();
        if (this.dropped === 1 || this.dropped % 50 === 0) this.log(`tv: the live readings are using the uplink - dropped ${this.dropped} segment${this.dropped > 1 ? 's' : ''} so far`);
        return false;
      }
      try { await sleep(200, this.ac.signal); } catch { return false; }       // stopped meanwhile
    }
  }
  /** The relay forgot the segments (no upload for 2 min: a Wi-Fi gap) but kept the token, so the init segment
   *  sent again revives the same stream and the link stays valid. The reader used to PUT into a deleted stream
   *  for hours, two log lines a second (owner's log 2026-09-29). */
  revive(why) {
    if (!this.initBytes) { this.uploadFailed(`${why} and no init segment to send again`); return; }
    const now = this.now();
    if (this.unconfirmed) {                                                 // the last revival got no segment through: back off, count, no new episode (U2)
      this.reviveFails++;
      this.uploadFailed(`${why} - the relay did not take the stream back`);
      if (now < this.reviveAt) return;
    } else {
      this.state.episodes++; this.reviveFails = 0;
      this.log(`tv: the relay dropped the stream (${why}) - sending the init segment again, same link (revival ${this.state.episodes})`);
    }
    this.reviveAt = now + REVIVE_BACKOFF_MS[Math.min(this.reviveFails, REVIVE_BACKOFF_MS.length - 1)];
    this.unconfirmed = true; this.reviving = true; this.initSent = true; this.state.segs = 0;
    this.upload('init.mp4', this.initBytes);
  }
  /** Errors are logged when they change, plus one line with the repeat count when they stop. */
  /** A failure, logged when its kind changes (the segment number is not part of the kind: T1b), else counted. */
  uploadFailed(msg, who = 'upload') {
    const kind = tvErrKind(msg), e = this.errs[who];
    this.state.error = kind;
    if (kind === e.last) { e.repeat++; return; }
    this.flushRepeat(who); e.last = kind; this.log(`tv: ${who === 'status' ? 'status check' : 'upload'} failed: ${msg}`);
  }
  uploadOk(who = 'upload') {
    const e = this.errs[who];
    if (who === 'upload') this.state.error = this.errs.status.last;
    else if (!this.errs.upload.last) this.state.error = null;
    if (e.last) { this.flushRepeat(who); this.log(`tv: ${who === 'status' ? 'status checks' : 'uploads'} ok again`); e.last = null; }
  }
  flushRepeat(who = 'upload') { const e = this.errs[who]; if (e.repeat) { this.log(`tv: (that ${who === 'status' ? 'status' : 'upload'} error repeated ${e.repeat} more times)`); e.repeat = 0; } }
  async poll() {
    if (!this.id || this.stopped) return;
    try {
      const r = await select(this.ac.signal, { s: (sg) => j(`tv/${this.id}/status?token=${this.token}`, { signal: sg }), late: (sg) => sleep(RELAY_MS, sg) });
      if (r.key === 'late') throw new Error(`no answer in ${RELAY_MS / 1000} s`);
      const s = r.value;
      this.uploadOk('status');
      this.state.hits = s.hits; this.state.subs = typeof s.subs === 'number' ? s.subs : 0; this.state.pullAgeS = s.pullAgeS === null || s.pullAgeS === undefined ? null : Math.round(s.pullAgeS);
      this.emit();
    } catch (e) { if (!isAbort(e)) this.uploadFailed(`status: ${e.message}`, 'status'); }
  }
  /** The stream cannot go on: it says so, the loops end, the uploader sends what is queued. */
  /** kind: encoder | picture | relay - why it ended, in a word the app can say truthfully (V2). */
  die(why, kind = 'encoder') {
    if (this.died) return;
    this.died = true; this.diedKind = kind; this.state.live = false; this.state.error = why;
    this.ac.abort(); this.q.push(END); this.emit();
  }
  fail(e) {
    this.log(`tv: ${e.message}`); this.state.error = e.message; this.emit();
  }
  async stop() {
    if (this.stopped) return;
    this.stopped = true;
    this.ac.abort();                                                      // frames, the status poll and a start still running end here
    try { if (this.encoder && this.encoder.state === 'configured') await select(null, { f: () => this.encoder.flush(), late: (s) => sleep(5000, s) }); } catch { /* a wedged encoder: closed below */ }
    try { if (this.muxer) { this.muxer.finalize(); this.harvest(); } } catch { /* the last partial fragment is optional */ }
    try { if (this.encoder) this.encoder.close(); } catch { /* */ }
    this.q.push(END);                                                     // the uploader sends what is queued, then ends
    if (this.sendTask !== null) { const r = await select(null, { done: () => this.sendTask, late: (s) => sleep(STOP_DRAIN_MS, s) }); if (r.key === 'late') this.log(`tv: uploads still pending after ${STOP_DRAIN_MS / 1000} s - leaving them`); }
    this.flushRepeat();
    if (this.id) { try { await select(null, { d: (s) => fetch(`${API}/tv/${this.id}?token=${this.token}`, { method: 'DELETE', signal: s }), late: (s) => sleep(5000, s) }); } catch { /* the relay forgets it in 2 min anyway */ } }
    this.state.live = false; this.emit();
    this.log('tv: stopped');
  }
}
