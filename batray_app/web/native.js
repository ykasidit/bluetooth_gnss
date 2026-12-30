// BatRay by ClearEvo.com - the page inside the Android app: its service instead of the browser's Bluetooth, store and share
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

// The thin shell of native-logic.js. `window.shell` is the app's bridge: call(name, json) answers JSON at once; a slow
// call carries a number and is answered later through window.batrayAnswer(number, answer). One loop asks for the state.

import { Flag, Channel, TIMEOUT, select, sleep } from './sync.js';
import { connState } from './conn-logic.js';
import { cutArgs } from './cutoff-logic.js';
import { makerOf, connOf, connCalls, shareOf, setupOf, storeAnswer, settingsCalls, pageKeys, foundRows, castOf, FIX } from './native-logic.js';

const STATE_MS = 500, ASK_MS = 60000, LINK_MS = 25000;
const TV_ASK_MS = 10000;   // a viewer's TV request waits this long for the page's share
const PAGE_OPS = ['days', 'info', 'rows', 'last', 'query', 'span', 'remove', 'clear'];
const NONE = async () => ({ files: [], stores: [], own: null, removed: 0, bytes: 0, text: '' });   // what the service does by itself

/** The app's side of the page; null in a browser. */
export function nativeApp(shell) {
  if (!shell || typeof shell.call !== 'function') return null;
  const call = (name, args = {}) => { try { return JSON.parse(shell.call(name, JSON.stringify(args))) || {}; } catch { return {}; } };
  const waiting = new Map(); let seq = 0;
  window.batrayAnswer = (n, r) => { const w = waiting.get(n); if (w) { waiting.delete(n); w.r = r; w.done.set(true); } };
  /** A slow call: its answer, or an error after `ms`. */
  async function ask(name, args = {}, ms = ASK_MS) {
    const n = ++seq, w = { done: new Flag(false), r: null };
    waiting.set(n, w);
    call(name, { ...args, n });
    if (await w.done.wait(true, { ms }) === TIMEOUT) { waiting.delete(n); throw Object.assign(new Error(`${name}: no answer in ${Math.round(ms / 1000)} s`), { name: 'TimeoutError' }); }
    return w.r;
  }
  const sql = async (op, args) => storeAnswer(await ask('store', { q: { op, ...args } }));

  // the page's history store over the app's files: the readings are written by the service, the page only reads (and
  // keeps a DEMO's rows, which never reach a file)
  const backend = Object.fromEntries(PAGE_OPS.map((op) => [op, (args) => sql(op, args)]));
  for (const op of ['logList', 'logAppend', 'logRemove', 'logClear', 'logAllGz', 'logRead', 'oldFiles', 'stores', 'dropStore', 'note', 'alive', 'ping']) backend[op] = NONE;
  backend.insert = async ({ day, rows }) => (day === 'demo' ? sql('insert', { day, rows }) : { inserted: 0, ignored: rows.length });
  backend.cutDays = ({ p, volts, days }) => sql('cutDays', { p, days, k: cutArgs(volts) });
  backend.estimate = async () => call('space');

  const saved = call('saved'), kick = new Channel(); let awake = null; const asks = []; let castN = Math.floor(Math.random() * 1e9), shared = false;   // the app outlives the page: a new page's first tap must not be an old one's number
  const told = new Map();                                           // battery id -> what was last handed over
  const conns = new Map();                                          // battery id -> its connection as the page reads it
  const app = {
    version: String(saved.version || ''), android: saved.android || 0, crashed: !!saved.crashed, backend, state: call('state'), sharing: null,
    /** The settings kept in the app into the page's own keys, before the page reads them. */
    loadSettings() { try { for (const [k, v] of Object.entries(pageKeys(saved))) localStorage.setItem(k, v); } catch { /* no storage: the page's defaults */ } },
    pushSettings() { try { for (const [name, a] of settingsCalls((k) => localStorage.getItem(k))) call(name, a); } catch { /* no storage */ } },
    lang(v) { if (v !== saved.lang) { saved.lang = v; call('lang', { v }); } },
    set(name, on) { call(name, { on }); app.look(); },
    log(t) { call('log', { t }); },
    look() { kick.push(true); },
    watch() { call('watch'); app.look(); },
    maker: makerOf(saved.brand),
    setup: (done) => setupOf(app.state.setup, app.maker, done),
    lacks: (id) => (app.state.setup || []).some((i) => i.id === id && i.state === 'missing'),
    fix(id) { if (id === 'app_start') app.set('auto_start', true); else if (FIX[id] === 'permissions') call('permissions'); else if (FIX[id]) call('open', { what: FIX[id] }); },
    find: () => { const r = call('find'); return { rows: foundRows(r.list), why: r.why || '' }; },
    findStop: () => { call('find_stop'); },
    add(name, addr) { const ok = !!call('add', { name, addr }).ok; if (ok) { call('watch'); app.look(); } return ok; },
    rename(id, name) { call('rename', { id, name }); app.look(); },
    /** What a battery taught about the cut-off (null = nothing), for the viewers. */
    learned(id, v) { const t = JSON.stringify(v); if (told.get(id) !== t) { told.set(id, t); call('learned', { id, v }); } },
    remove(id) { call('remove', { id }); app.look(); },
    copy: (t) => { call('copy', { t }); },
    sendLink: () => { call('share_link'); },
    awake: (on) => { if (on !== awake) { awake = on; call('awake', { on }); } },
    /** Cast to TV: the app's own cast library (Chrome's does not run in an app); its state comes with the rest. */
    cast: () => castOf(app.state.cast),
    castLook(on) { call('cast_look', { on }); app.look(); },
    /** Hands a TV the link; the state about this tap carries the number answered here, 0 = refused. */
    castPlay(id, url, title, live) { const n = ++castN; return call('cast_play', { id, url, title, live, n }).ok ? n : 0; },
    castEnd() { call('cast_end'); app.look(); },
    exit: () => { call('exit'); },
    testAlert: () => !!call('test_alert').ok,
    testNtfy: (to) => ask('test_ntfy', { to }, 20000),
    backup: () => ask('backup', {}, 600000),
    restore: () => ask('restore', {}, 1800000),
    logFile: () => ask('log_file'),
    logText: async () => String((await ask('log_text')).text || ''),
    /** Hands a file the page made to another app, or to the phone's files. */
    async save(name, bytes) {
      let s = ''; for (let i = 0; i < bytes.length; i += 0x8000) s += String.fromCharCode.apply(null, bytes.subarray(i, i + 0x8000));
      return ask('save', { name, b64: btoa(s) });
    },
    /** Sends the log now; its id, or an error with the reason. */
    async sendLog() {
      const was = (app.state.log || {}).sent_at || 0;
      if (!call('log_send').ok) throw new Error('BatRay is not running');
      for (let i = 0; i < 120; i++) {
        await sleep(1000);
        const l = app.state.log || {};
        if ((l.sent_at || 0) !== was) return String(l.id || '');
        if (i > 2 && l.why) throw new Error(l.why);
      }
      throw new Error('no answer');
    },
    /** A battery's connection: what conn.js's BleConn is in a browser (`cs` to read, `tell` for a tap). */
    conn(id) {
      const c = { cs: { ...connState(), hasDevice: true }, running: true, stop() {}, tell(cmd) { for (const [name, a] of connCalls(cmd, id, (app.state.packs || []).find((p) => p.id === id), app.state.watch && app.state.running)) call(name, a); app.look(); } };
      conns.set(id, c);
      return c;
    },
    /** Follows the service; true when the phase, the try or the countdown changed. */
    follow(p) {
      const c = conns.get(p.id), n = connOf(p), was = c.cs;
      if (was.phase === n.phase && was.attempt === n.attempt && was.count === n.count) return false;
      if (n.phase === 'connected' && was.phase !== 'connected') was.connectedAt = Date.now();
      Object.assign(was, n);
      return true;
    },
    forget: (id) => { conns.delete(id); told.delete(id); },
    /** The share as the page's publisher (live.js Publisher): the service has the socket, the page shows it. */
    share(hooks) {
      const pub = {
        state: shareOf(app.state.share), link: (app.state.share || {}).link || '', reused: true, credentials: null, room: null, pubToken: null,
        async start(reuse) {
          const old = pub.link;
          if (!reuse && old) call('share_new');
          pub.reused = !!reuse; pub.link = '';
          call('share', { on: true, name: hooks.name });
          app.look();
          for (let left = LINK_MS; left > 0; left -= 250) {              // the loop below asks; a new room takes the server's answer
            await sleep(250);
            if (app.sharing !== pub) return;
            const s = app.state.share || {};
            if (s.on && s.link && (reuse || s.link !== old)) { pub.link = s.link; return; }
          }
          throw new Error((app.state.share || {}).why || 'no answer from the server');
        },
        async stop() { if (app.sharing === pub) app.sharing = null; call('share', { on: false, name: (app.state.share || {}).name || '' }); app.look(); },
        async publish(env, to = null) { if (env.k === 'tv') call('tv', { v: env.v, to: to || '' }); },   // the rest the service sends by itself
        async prepareLastWords() {}, nudge() {}, suspend() {}, backlog: () => 0,
        see(s) { pub.link = s.link || pub.link; pub.state = shareOf(s); hooks.onState(pub.state); },
        tv: hooks.onTvRequest,
      };
      app.sharing = pub; shared = true;
      return pub;
    },
    /** Asks for the state for as long as the page lives; `seen(state)` paints it. */
    async run(seen, onError) {
      for (;;) {
        try {
          const s = call('state');
          if (s.packs) {
            app.state = s;
            if (app.sharing && s.share) app.sharing.see(s.share);
            seen(s);
            asks.push(...(s.tv || []).map((m) => ({ ...m, at: performance.now() })));
            if (app.sharing) for (const m of asks.splice(0)) app.sharing.tv(m.v, m.from);
            else asks.splice(0, asks.length, ...(shared ? [] : asks.filter((m) => performance.now() - m.at < TV_ASK_MS).slice(-8)));   // the page just opened: its share is about to come; after a share was stopped nobody is answered later
          }
        } catch (e) { onError(e); }
        await select(null, { kick: (sg) => kick.ready({ signal: sg }), tick: (sg) => sleep(STATE_MS, sg) });
        kick.clear();
      }
    },
  };
  return app;
}
