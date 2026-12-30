// BatRay by ClearEvo.com - Share live: one WebSocket per side through the relay room, encrypted end to end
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

// BatRay live share, 0.9.60 (owner decision 2026-10-01: "ws only, no more ICE
// and SFU / TURN / UDP").
//
// One transport: a WebSocket from each side to the relay's room object. The
// publisher sends every envelope AES-GCM encrypted with the key that lives
// only in the share link's URL fragment; the room fans the ciphertext out to
// the viewers and keeps the newest message of each slot (the hello, the pack
// list, each pack's info / settings / data) for a viewer that joins later,
// stamped with its age in the relay's clock. The relay cannot read a reading.
//
// Each side is ONE loop (house rule): open the socket, serve it until it dies
// (messages, a ping every SIG_PING_MS, dead after SIG_DEAD_MS of silence),
// count down, again. The socket callbacks only set a flag or push a channel.
import { makeKeyB64, shareLink, importKey, encrypt, decrypt, validEnvelope, slotOf, staleEnvelope, sigDecision, readerPresent, reqGateState, reqAdmit, reqDropLog, failsAfter, retryAfterS, FRESH_MS, SIG_PING_MS, SIG_DEAD_MS } from './live-logic.js';
import { Flag, Channel, sleep, select, isAbort, abortError, deadline } from './sync.js';

const API = '/batray/api';
const RETRY_S = 4;             // reopen countdown after the socket dies: the first one (retryAfterS)
// A socket that ends within this long of the tab coming back reopens at once: the resume and the socket's close race
// (a freeze closes it 4004, Android drops it in the background) and a resume spent on pinging the dead socket left the
// full countdown to sit out - 3-4 s of "reconnecting" on every return (owner, 2026-11-28).
export const RESUME_FAST_MS = 10000;
const OPEN_MS = 10000;         // a socket that has not opened by then is given up
const SEND_MAX = 256 * 1024;   // bytes queued on the socket before an envelope is dropped instead of queued

// A share that starts on a Wi-Fi link that is up but not answering must not hang (the resume waits on it).
export const START_MS = 10000;
async function j(path, init = {}) {
  const r = await fetch(`${API}/${path}`, { headers: { 'Content-Type': 'application/json' }, ...init });
  const body = await r.json().catch(() => ({}));
  if (!r.ok) { /** @type {any} */ const e = new Error(`${path}: ${r.status} ${body.error || JSON.stringify(body).slice(0, 160)}`); e.status = r.status; e.body = body; throw e; }
  return body;
}
const b64 = (bytes) => { let s = ''; for (let i = 0; i < bytes.length; i += 0x8000) s += String.fromCharCode.apply(null, bytes.subarray(i, i + 0x8000)); return btoa(s); };
const unb64 = (str) => Uint8Array.from(atob(str), (c) => c.charCodeAt(0));

/** One WebSocket as the loop sees it: the callbacks set two flags and push one channel, nothing else. */
class Sock {
  constructor(url) {
    this.ws = new WebSocket(url);
    this.msgs = new Channel(); this.opened = new Flag(false); this.closed = new Flag(false); this.closeInfo = null;
    this.ws.onopen = () => this.opened.set(true);
    this.ws.onmessage = (e) => this.msgs.push(e.data);
    this.ws.onclose = (e) => { this.closeInfo = { code: e.code, reason: e.reason || '', clean: e.wasClean }; this.closed.set(true); };
    this.ws.onerror = () => {};                                 // the close that follows says it
  }
  get backlog() { return this.ws.readyState === 1 ? this.ws.bufferedAmount : 0; }
  get open() { return this.ws.readyState === 1; }
  send(obj) { if (this.ws.readyState === 1) this.ws.send(JSON.stringify(obj)); }
  close(code = 1000, reason = 'bye') { try { this.ws.close(code, reason); } catch { /* already closing */ } }
}
/** Open a socket or throw: resolves once it is open, gives up on close or after OPEN_MS, aborts with the signal. */
async function openSock(url, signal, onSock = null) {
  const sock = new Sock(url);
  if (onSock) onSock(sock);                                                 // the caller can close it while it opens (a freeze)
  let r;
  try { r = await select(signal, { open: (s) => sock.opened.wait(true, { signal: s }), closed: (s) => sock.closed.wait(true, { signal: s }), timeout: (s) => sleep(OPEN_MS, s) }); }
  catch (e) { sock.close(4002, 'aborted'); throw e; }
  if (r.key === 'open') return sock;
  sock.close(4002, 'no open');
  throw new Error(r.key === 'timeout' ? `socket not open in ${Math.round(OPEN_MS / 1000)} s` : `socket closed before opening (code ${sock.closeInfo ? sock.closeInfo.code : '?'})`);
}
/** Serve an open socket until it dies: each message to onMsg, a ping when due, a reopen after SIG_DEAD_MS of
 *  silence (a half-open socket after a Wi-Fi change, 2026-09-22), onTick every 2 s. Returns why it ended. */
async function serve(sock, signal, { onMsg, onTick, onSlept, log, now, resumed }) {
  let lastMsgAt = now(), lastPingAt = now(), lastTurn = now();
  let owedSince = null;                // the ping sent at a wake from the page's own sleep, while nothing has answered it
  for (;;) {
    // channel arms only wait (ready); the item is taken once the arm has won, so a message never vanishes in a turn
    // the tick or the close won (0.9.84)
    const r = await select(signal, { msg: (s) => sock.msgs.ready({ signal: s }), closed: (s) => sock.closed.wait(true, { signal: s }), tick: (s) => sleep(2000, s), resume: (s) => resumed.ready({ signal: s }) });
    const t = now(), gap = t - lastTurn; lastTurn = t;
    if (r.key === 'closed') { const c = sock.closeInfo || {}; return `closed code=${c.code} reason="${c.reason}" clean=${c.clean}`; }
    if (r.key === 'msg') {
      lastMsgAt = t; owedSince = null;
      const raw = sock.msgs.take();
      let m; try { m = JSON.parse(raw); } catch { log('signal: unparsable message'); continue; }
      if (m.type !== 'pong') await onMsg(m);
      continue;
    }
    if (r.key === 'resume') {
      resumed.take();
      // a socket already closing (the freeze closed it, or the OS dropped it) is not waited for: its close handshake with
      // the relay was half of the second a return still took (live measurement, 2026-11-28)
      if (!sock.open) return 'closing (tab resumed)';
    }
    // The page itself slept (Android froze the tab, or Chrome ran its timers once a minute): the socket's silence is
    // ours, not the relay's - ask before judging it, or a healthy socket is torn down and the relay records the
    // reader as unanswered (share review 2026-11-01).
    // A hidden page that Chrome throttles to one timer run a minute has a long gap on EVERY turn: only the first counts
    // as sleep, and the ping sent then is owed an answer - nothing at all for SIG_DEAD_MS and the socket is dead
    // (review round 1: a half-open share socket was never reopened while the reader stayed hidden).
    if (gap > 2 * SIG_PING_MS) {
      if (owedSince !== null && t - owedSince > SIG_DEAD_MS) { log(`signal: nothing has answered the ping sent ${Math.round((t - owedSince) / 1000)} s ago at a wake - the socket is dead, reopening`); sock.close(4001, 'no pong'); return 'dead'; }
      if (owedSince === null) { log(`signal: the page slept ${Math.round(gap / 1000)} s - asking the relay before judging the socket`); owedSince = t; lastMsgAt = t; if (onSlept) onSlept(); }
      lastPingAt = t; sock.send({ type: 'ping' }); if (onTick) onTick(); continue;
    }
    const d = sigDecision({ lastMsgAt, lastPingAt, now: t });
    if (d.action === 'reopen') { log(`signal: no answer for ${d.silentS} s - the socket is dead, reopening`); sock.close(4001, 'no pong'); return 'dead'; }
    if (d.action === 'ping' || r.key === 'resume') { lastPingAt = now(); sock.send({ type: 'ping' }); }   // a resumed tab asks at once
    if (onTick) onTick();
  }
}

/** Track the device's own internet state into state.net, a display field the loops never read (navigator.onLine is
 *  a coarse signal - false is reliable, true only means "not known offline"). */
function watchNet(self) {
  self.state.net = navigator.onLine !== false;
  self.netHandler = () => { const v = navigator.onLine !== false; if (v !== self.state.net) { self.state.net = v; self.emit(); if (v) self.nudge('the network is back'); } };
  window.addEventListener('online', self.netHandler); window.addEventListener('offline', self.netHandler);
}
function unwatchNet(self) { if (self.netHandler) { window.removeEventListener('online', self.netHandler); window.removeEventListener('offline', self.netHandler); self.netHandler = null; } }
const wsUrl = (room, role, token) => `${location.protocol === 'https:' ? 'wss' : 'ws'}://${location.host}${API}/room/${room}/ws?role=${role}${token ? `&token=${token}` : ''}`;

/** The loop for good: a throw that is not the stop is logged and the loop starts again after the retry wait - a
 *  share on a 24/7 reader must not end on one bad message or one failed hook (long-run review 2026-11-05). */
async function supervise(self, what, signal) {
  for (;;) {
    try { await self.run(signal); return; }
    catch (e) {
      if (isAbort(e) || signal.aborted) return;
      self.log(`live: ${what} loop failed (${e && e.message ? e.message : e}) - starting it again`);
      if (self.sock) { try { self.sock.close(4003, 'loop restart'); } catch { /* gone */ } self.sock = null; }   // the failed run's socket goes with it (a viewer's would keep queueing every message: long-run review 2026-11-05)
      self.state.sig = false; self.state.live = false; self.emit();
      const ms = (self.retryS || RETRY_S) * 1000;
      try { await sleep(ms, signal); } catch { return; }
    }
  }
}
export class Publisher {
  /** opts: { log(msg), onState(state), onRequest(msg), retryS } - state: { viewers, live, retryIn, error, sent, dropped, sig, net };
   *  onRequest gets a viewer's `hist-req` ({ from, have }) */
  constructor(opts) {
    this.log = opts.log || (() => {}); this.onState = opts.onState || (() => {}); this.onRequest = opts.onRequest || (() => {}); this.onLogRequest = opts.onLogRequest || (() => {});
    this.onTvRequest = opts.onTvRequest || (() => {}); this.reqGate = reqGateState();                      // a viewer's encrypted "make the TV stream" (0.9.110)
    this.room = null; this.pubToken = null; this.keyB64 = null; this.key = null; this.link = null;
    this.sock = null; this.opening = null; this.lastWords = null; this.slots = new Map();   // pack id -> a short slot index: the relay retains per slot and never learns a pack id
    // live: our socket is up (the room fans out from it); sig: the same thing, kept for the chip; net: this device has internet
    this.state = { viewers: 0, live: false, retryIn: null, error: null, sent: 0, dropped: 0, sig: null, net: true };   // sig null = not tried yet
    this.stopped = false; this.reused = false; this.lastStatusKey = null;
    this.retryS = opts.retryS || RETRY_S;
    this.now = () => Date.now(); this.mono = () => performance.now();
    this.resumed = new Channel(); this.kickAt = null; this.kickWhy = ''; this.fails = 0;     // the tab came back: a countdown ends early, a serving socket is pinged now
    this.ac = null; this.task = null;
  }
  /** The app's paint hook: a throw in it is logged, never the end of the loop (long-run review 2026-11-05). */
  emit() { try { this.onState({ ...this.state }); } catch (e) { this.log(`live: the state hook failed: ${e && e.message ? e.message : e}`); } }

  /** existing: { room, pub, key } from an earlier share - the same link keeps
   *  working for viewers who bookmarked it. Falls back to a new room only when
   *  the relay says it no longer knows the old one. */
  async start(existing = null) {
    if (this.task !== null) return this.link;
    // stopped while starting (Cancel on the busy button): end here, or the loop below would start for a share nobody
    // owns and its socket would fight the next share for the room (share review 2026-11-01)
    const own = () => { if (this.stopped) throw abortError(); };
    let room = null, pub = null;
    this.reused = false;
    if (existing && existing.room && existing.pub && existing.key) {
      try {
        const r = await fetch(`${API}/room/${existing.room}`, { signal: AbortSignal.timeout(START_MS) });
        if (r.ok) { room = existing.room; pub = existing.pub; this.keyB64 = existing.key; this.reused = true; }
        else this.log(`live: earlier room ${existing.room} is gone (${r.status}) - making a new one`);
      } catch (e) { room = existing.room; pub = existing.pub; this.keyB64 = existing.key; this.reused = true; this.log(`live: could not check the earlier room (${e.message}) - keeping it: the relay remembers rooms, only a 404 means gone`); }
    }
    own();
    if (!room) { ({ room, pub } = await j('room', { method: 'POST', signal: AbortSignal.timeout(START_MS) })); this.keyB64 = makeKeyB64(); }
    own();
    this.room = room; this.pubToken = pub;
    this.key = await importKey(this.keyB64);
    own();
    this.link = shareLink(location.origin, room, this.keyB64);
    this.log(`live share room ${room} ${this.reused ? 'reused' : 'created'}`);
    watchNet(this);
    this.ac = new AbortController();
    this.task = supervise(this, 'publisher', this.ac.signal);
    return this.link;
  }

  /** The one owner of the socket: open, serve until it dies, count down, again. */
  async run(signal) {
    for (;;) {
      this.state.retryIn = null; this.state.error = null; this.emit();
      const t0 = Date.now();
      let sock;
      try { sock = await openSock(wsUrl(this.room, 'pub', this.pubToken), signal, (s) => { this.opening = s; }); } catch (e) {
        this.opening = null;
        if (isAbort(e)) throw e;
        this.state.sig = false; this.state.error = e.message; this.emit();
        const s = this.nextTry(0);
        this.log(`live: ${e.message} - trying again in ${s} s`);
        await this.retryWait(s, signal);
        continue;
      }
      this.opening = null; this.sock = sock; this.state.sig = true; this.state.live = true; this.emit();
      this.log(`signal: socket open (pub) in ${Date.now() - t0} ms - publishing`);
      const up0 = this.mono(), why = await serve(sock, signal, { onMsg: (m) => this.onMsg(m), log: this.log, now: this.now, resumed: this.resumed });
      this.sock = null; sock.close();
      this.state.sig = false; this.state.live = false; this.emit();
      const s = this.nextTry(this.mono() - up0);
      this.log(`signal: socket ${why} - reopening ${this.fastNow() ? `now (${this.kickWhy})` : `in ${s} s`}`);
      await this.retryWait(s, signal);
    }
  }
  /** The seconds until the next try, after a socket that was up for upMs. */
  nextTry(upMs) { this.fails = failsAfter(this.fails, upMs); return retryAfterS(this.retryS, this.fails); }
  /** The countdown on the chip; the tab resuming (nudge) ends it early. */
  async retryWait(seconds, signal) {
    if (this.fastNow()) {   // the tab just came back: no countdown
      this.kickAt = null; this.resumed.clear(); this.log(`live: ${this.kickWhy}, reconnecting now`);
      this.state.retryIn = null; this.emit(); return;
    }
    const dl = deadline(seconds * 1000);                                    // a throttled tab is not owed the missed seconds, a clock set back adds none
    for (;;) {
      const left = Math.ceil(dl.left() / 1000);
      if (left <= 0) break;
      this.state.retryIn = left; this.emit();
      const step = Math.min(1000, dl.left());
      const r = await select(signal, { tick: (s) => sleep(step, s), resume: (s) => this.resumed.ready({ signal: s }) });
      if (r.key === 'resume') { this.resumed.take(); this.kickAt = null; this.log(`live: ${this.kickWhy}, reconnecting now`); break; }
    }
    this.state.retryIn = null; this.emit();
  }
  onMsg(m) {
    if (m.type === 'status') {
      const key = `${m.viewers}|${m.live}`;
      if (key !== this.lastStatusKey) { this.lastStatusKey = key; this.log(`status: viewers=${m.viewers} live=${m.live}`); }
      this.state.viewers = m.viewers; this.emit();
    } else if (m.type === 'log-req') { try { this.onLogRequest(m); } catch (e) { this.log(`live: the log request hook failed: ${e && e.message ? e.message : e}`); } }   // a viewer uploading its log asks for ours (0.9.89)
    else if (m.type === 'hist-req') { try { this.onRequest(m); } catch (e) { this.log(`live: the history request hook failed: ${e && e.message ? e.message : e}`); } }           // a viewer lists the day files it has; the app answers over publish(env, m.from)
    else if (m.type === 'req') void this.onReq(m);                          // a viewer's request, encrypted with the room key (0.9.110)
  }
  /** A viewer's encrypted request: only someone holding the room key can make one. */
  async onReq(m) {
    if (!this.key || typeof m.b !== 'string' || typeof m.from !== 'string') return;
    const now = performance.now(), drop = (what) => { const l = reqDropLog(this.reqGate, what, now); if (l) this.log(l); };
    if (!reqAdmit(this.reqGate, m.from, now)) { drop('came too soon after others from the same viewer'); return; }   // before the decrypt: a flood costs a counter
    let env;
    try { env = await decrypt(this.key, unb64(m.b)); } catch { drop('could not be decrypted'); return; }
    if (!env || env.k !== 'tv-req') { drop('was of an unknown kind'); return; }
    try { this.onTvRequest(env.v, m.from); } catch (e) { this.log(`live: the TV request hook failed: ${e && e.message ? e.message : e}`); }
  }

  get credentials() { return { room: this.room, pub: this.pubToken, key: this.keyB64, at: Date.now() }; }
  /** Bytes still queued on the socket: a big transfer waits while this is high instead of dropping. */
  backlog() { return this.sock ? this.sock.backlog : 0; }
  /** The retain slot of an envelope: the relay keeps the newest per slot for late viewers. History chunks have none. */
  slotOf(env) {
    if (env.p && env.p.id !== '*' && !this.slots.has(env.p.id)) this.slots.set(env.p.id, this.slots.size);
    return slotOf(env, env.p ? this.slots.get(env.p.id) : null);
  }
  /** Encrypt and send; `to` addresses one viewer (its id from a hist-req), else every viewer gets it. */
  async publish(env, to = null) {
    if (!this.key) { this.state.dropped++; return; }        // start() has not imported the key yet (a BMS event can land first)
    const bytes = await encrypt(this.key, env);
    const sock = this.sock;
    if (!sock || sock.backlog > SEND_MAX) { this.state.dropped++; return; }
    const m = { type: 'd', b: b64(bytes) };
    const slot = this.slotOf(env); if (slot) m.slot = slot;
    if (to) m.to = to;
    sock.send(m); this.state.sent++;
  }
  /** The tab just came back: end a countdown now, ping a serving socket now. */
  nudge(why = 'tab resumed') { if (this.stopped) return; this.kickAt = this.now(); this.kickWhy = why; this.fails = 0; this.resumed.push(1); }
  fastNow() { return this.kickAt !== null && this.now() - this.kickAt <= RESUME_FAST_MS; }
  /** The page is about to be frozen (Chrome Android, about a minute after it is hidden): close the socket with a code
   *  the relay keeps (4004 'frozen'), so viewers and the "reader stopped" push learn it now instead of never - a
   *  frozen page's socket stayed in the room, answered by the relay itself (review round 1). The loop reopens it on resume. */
  suspend() {
    const sock = this.sock;
    if (sock && this.lastWords) { sock.send({ type: 'd', b: this.lastWords.b, slot: this.lastWords.slot }); this.state.sent++; }   // sent before the close, synchronously
    this.sock = null;                                                       // a publish still encrypting is dropped (and counted so), not sent into a closing socket
    if (sock) sock.close(4004, 'frozen');
    if (this.opening) this.opening.close(4004, 'frozen');                  // one still opening too: it would join the room for the frozen page (review round 2)
  }
  /** Last words made ahead (review round 2): encryption is async and nothing async runs once a page is being frozen, so
   *  the status the freeze should send is encrypted at every status tick and sent as it stands by suspend(). */
  async prepareLastWords(env) {
    if (!this.key) return;
    const bytes = await encrypt(this.key, env);
    this.lastWords = { b: b64(bytes), slot: this.slotOf(env) };
  }

  async stop() {
    this.stopped = true;
    if (this.ac) this.ac.abort();
    if (this.sock) { this.sock.close(); this.sock = null; }
    unwatchNet(this);
    this.state.live = false; this.state.sig = false; this.state.retryIn = null; this.emit();
    this.log('live share stopped');
  }
}

export class Viewer {
  /** opts: { room, keyB64, log(msg), onState(state), onEnvelope(env), retryS } - state: { viewers, live, reader, retryIn, error,
   *  received, stale, sig, net }. An envelope from the room's retained set carries retained=true and ageS (its age in
   *  the relay's clock): the app paints it as "N s ago", never as "just now". */
  constructor(opts) {
    this.room = opts.room; this.keyB64 = opts.keyB64;
    this.log = opts.log || (() => {}); this.onState = opts.onState || (() => {}); this.onEnvelope = opts.onEnvelope || (() => {});
    this.key = null; this.sock = null; this.opening = null;
    // sig: our socket is up; reader: the reader is there (its socket is in the room, or its readings still arrive);
    // live: both; net: this device has internet
    // gone: how the reader's socket ended, while it is away ({ at (this clock), code, reason }, from the relay, 0.9.71)
    this.state = { viewers: 0, live: false, reader: null, retryIn: null, error: null, received: 0, stale: 0, sig: null, net: true, gone: null, step: null };   // null = not known yet
    this.lastRxAt = null; this.serverLive = null; this.lastStatusKey = null;
    this.now = () => Date.now(); this.mono = () => performance.now();
    this.stopped = false;
    this.retryS = opts.retryS || RETRY_S;
    this.resumed = new Channel(); this.kickAt = null; this.kickWhy = ''; this.fails = 0;
    this.ac = null; this.task = null;
  }
  /** The app's paint hook: a throw in it is logged, never the end of the loop (long-run review 2026-11-05). */
  emit() { try { this.onState({ ...this.state }); } catch (e) { this.log(`live: the state hook failed: ${e && e.message ? e.message : e}`); } }

  async start() {
    if (this.task !== null) return;
    this.key = await importKey(this.keyB64);
    if (this.stopped) return;                                            // stopped while the key was imported
    watchNet(this);
    this.ac = new AbortController();
    this.task = supervise(this, 'viewer', this.ac.signal);
  }

  /** The one owner of the socket: open, serve until it dies, count down, again. The retained messages arrive first. */
  async run(signal) {
    for (;;) {
      this.state.retryIn = null; this.state.error = null; this.setStep('open', OPEN_MS); this.emit();
      const t0 = Date.now();
      let sock;
      try { sock = await openSock(wsUrl(this.room, 'view', null), signal, (s) => { this.opening = s; }); } catch (e) {
        this.opening = null;
        if (isAbort(e)) throw e;
        this.state.sig = false; this.state.error = e.message; this.emit();
        const s = this.nextTry(0);
        this.log(`live: ${e.message} - trying again in ${s} s`);
        await this.retryWait(s, signal);
        continue;
      }
      this.opening = null; this.sock = sock; this.state.sig = true; this.openAt = this.now(); this.setStep('data', FRESH_MS); this.emit();
      this.log(`signal: socket open (view) in ${Date.now() - t0} ms`);
      // the page's own sleep is not the reader's silence: the watch starts again at the wake (viewer log 2026-11-21: a
      // 44 s background sleep fired "Reader offline" then "Reader online" 4 s later)
      const up0 = this.mono(), why = await serve(sock, signal, { onMsg: (m) => this.onMsg(m), onTick: () => this.judgeReader(), onSlept: () => { this.openAt = this.now(); }, log: this.log, now: this.now, resumed: this.resumed });
      this.sock = null; sock.close();
      this.state.sig = false; this.state.live = false; this.emit();
      const s = this.nextTry(this.mono() - up0);
      this.log(`signal: socket ${why} - reopening ${this.fastNow() ? `now (${this.kickWhy})` : `in ${s} s`}`);
      await this.retryWait(s, signal);
    }
  }
  /** The seconds until the next try, after a socket that was up for upMs. */
  nextTry(upMs) { this.fails = failsAfter(this.fails, upMs); return retryAfterS(this.retryS, this.fails); }
  /** The countdown on the chip; the tab resuming ends it early. */
  async retryWait(seconds, signal) {
    if (this.fastNow()) {   // the tab just came back: no countdown
      this.kickAt = null; this.resumed.clear(); this.log(`live: ${this.kickWhy}, reconnecting now`);
      this.state.retryIn = null; this.emit(); return;
    }
    this.setStep('wait', seconds * 1000);
    const dl = deadline(seconds * 1000);                                    // a throttled tab is not owed the missed seconds, a clock set back adds none
    for (;;) {
      const left = Math.ceil(dl.left() / 1000);
      if (left <= 0) break;
      this.state.retryIn = left; this.emit();
      const step = Math.min(1000, dl.left());
      const r = await select(signal, { tick: (s) => sleep(step, s), resume: (s) => this.resumed.ready({ signal: s }) });
      if (r.key === 'resume') { this.resumed.take(); this.kickAt = null; this.log(`live: ${this.kickWhy}, reconnecting now`); break; }
    }
    this.state.retryIn = null; this.emit();
  }
  /** Where a reconnect is (0.9.102): { phase: 'wait' | 'open' | 'data', at, ms } on the state for the app's
   *  percentage; null once live. reconnectFrom = the start of this outage, for the "back after N ms" log line. */
  setStep(phase, ms) {
    if (!this.state.step) this.reconnectFrom = this.now();
    this.state.step = { phase, at: this.now(), ms };
  }
  async onMsg(m) {
    if (m.type === 'status') { this.onStatus(m); return; }
    if (m.type === 'd' && typeof m.b === 'string') await this.onData(m);
  }
  onStatus(m) {
    const g = m.gone && typeof m.gone.ago === 'number' ? m.gone : null;
    const key = `${m.viewers}|${m.live}|${g ? g.code : '-'}`;
    if (key !== this.lastStatusKey) { this.lastStatusKey = key; this.log(`status: viewers=${m.viewers} live=${m.live} lastRx=${this.lastRxAt ? Math.round((this.now() - this.lastRxAt) / 1000) + 's' : '-'}${g ? ` reader socket ended ${Math.round(g.ago / 1000)} s ago code=${g.code}${g.reason ? ` "${g.reason}"` : ''}` : ''}`); }
    this.state.viewers = m.viewers; this.serverLive = !!m.live;
    this.state.gone = g ? { at: this.now() - g.ago, code: g.code, reason: String(g.reason || '') } : null;
    this.judgeReader(true);
  }
  /** Freshness first: readings still arriving prove the reader is there, whatever the room says (2026-09-17); once
   *  they stop, the room's word decides. Re-judged on every status and every 2 s tick. */
  judgeReader(force = false) {
    const reader = readerPresent({ serverLive: this.serverLive, lastRxAt: this.lastRxAt, openAt: this.sock ? this.openAt : null, lastAnyAt: this.lastAnyAt, now: this.now() });
    const live = reader === true && this.state.sig === true;
    if (live && this.state.step) { this.log(`live: back after ${this.now() - this.reconnectFrom} ms`); this.state.step = null; }   // the time a return took, in the log
    if (!force && reader === this.state.reader && live === this.state.live) return;
    if (this.state.reader !== false && reader === false) this.log(this.serverLive ? `live: the reader's socket is in the room but nothing has come from it for ${Math.round((this.now() - Math.max(this.openAt || 0, this.lastRxAt || 0, this.lastAnyAt || 0)) / 1000)} s - reader offline (frozen or hung)` : 'live: the reader is not in the room and nothing has arrived for a while - reader offline');
    this.state.reader = reader; this.state.live = live; this.emit();
  }
  async onData(m) {
    let env;
    try { env = await decrypt(this.key, unb64(m.b)); }
    catch { if (!this.state.error) this.log('live: a message could not be decrypted (wrong or missing key)'); this.state.error = 'cannot decrypt: wrong or missing key'; this.emit(); return; }
    if (!validEnvelope(env)) return;
    this.state.received++;
    if (typeof m.ago !== 'number') this.lastAnyAt = this.now();            // something came from the reader now (fresh or stale): it is not frozen
    if (typeof m.ago === 'number') {                                         // from the room's retained set: its age is the relay's measure
      env.retained = true; env.ageS = Math.round(m.ago / 1000); env.stale = m.ago > FRESH_MS;
    } else env.stale = staleEnvelope(env, this.now());                       // a frozen tab gets the whole queue on resume: old ones are stored, not painted
    if (env.stale) this.state.stale++;
    else { this.lastRxAt = this.now() - (env.retained ? m.ago : 0); this.judgeReader(); }   // fresh data beats the room's word; a retained one is as old as the relay says
    // the app's own handler errors are its own (they had been reported as "could not be decrypted", share review 2026-11-01)
    try { this.onEnvelope(env); } catch (e) { this.log(`live: the app could not handle a ${env.k} message: ${e && e.message}`); }
  }
  /** Ask the reader for the history this device lacks (0.9.30); `have` = this device's day listing. */
  request(have) { if (!this.sock) return false; this.sock.send({ type: 'hist-req', have }); return true; }
  /** Ask the reader for its TV stream (0.9.110): { act: 'start' | 'stop', nonce }, encrypted with the room key; the
   *  answer is the reader's `tv` message carrying the nonce. */
  async askTv(v) {
    if (!this.sock || !this.key) return false;
    const bytes = await encrypt(this.key, { k: 'tv-req', p: { id: '*', name: '*' }, t: Date.now(), v });
    const sock = this.sock;                                                 // the socket may have gone while encrypting
    if (!sock) return false;
    sock.send({ type: 'req', b: b64(bytes) }); return true;
  }
  /** Ask the reader to upload its debug log now (0.9.89); its answer is a `log-id` envelope with this nonce. */
  askLog(nonce) { if (!this.sock) return false; this.sock.send({ type: 'log-req', nonce }); return true; }
  /** The tab just came back: end a countdown now, ping a serving socket now. */
  nudge(why = 'tab resumed') { if (this.stopped) return; this.kickAt = this.now(); this.kickWhy = why; this.fails = 0; this.resumed.push(1); }
  fastNow() { return this.kickAt !== null && this.now() - this.kickAt <= RESUME_FAST_MS; }
  /** The page is about to be frozen: leave the room now (review round 2: a frozen viewer tab still counted as a viewer,
   *  so the reader kept publishing every frame for it, and the relay queued them to a socket nobody read). The loop
   *  reopens it on resume. */
  suspend() { if (this.sock) this.sock.close(4004, 'frozen'); if (this.opening) this.opening.close(4004, 'frozen'); }   // one still opening too: it would join the room for the frozen page (review round 2)
  stop() {
    this.stopped = true;
    if (this.ac) this.ac.abort();
    if (this.sock) { this.sock.close(); this.sock = null; }
    unwatchNet(this);
    this.state.live = false; this.state.sig = false; this.state.retryIn = null; this.state.step = null; this.emit();
  }
}
