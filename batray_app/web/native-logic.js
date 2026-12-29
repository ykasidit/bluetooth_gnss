// BatRay by ClearEvo.com - what the Android app says about itself, in the page's own terms (pure, tested)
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

// The Android app (bluetooth_gnss/batray_app) shows this same page. Its service holds the Bluetooth links, the history,
// the share and the alerts, so they go on with the screen off; the page asks it for its state twice a second. These
// functions turn that state into what the page already works with: a pack's connection state, a share's state, the
// setup checklist.

import { GAP_MS, STOP_MS, DIS_A, IDLE_A, DROP, STANDBY_A, cutTol } from './cutoff-logic.js';

/** One battery's link as a pack's connection state (conn-logic.js connState): what the page reads of it. */
export function connOf(p) {
  if (p.phase === 'reading') return { phase: 'connected', attempt: 0, count: 0 };
  if (p.phase === 'connecting') return { phase: 'connecting', attempt: p.attempt || 1, count: 0 };
  if (p.phase === 'waiting' && typeof p.next_s === 'number') return { phase: 'countdown', attempt: 0, count: p.next_s };
  return { phase: 'idle', attempt: 0, count: 0 };                // not watched, left for another app, or not reconnecting by itself
}
/** What a tap means for a battery the service watches: the calls to make, in order. */
export function connCalls(cmd, id, p, watch) {
  if (cmd === 'connect' || cmd === 'known' || cmd === 'now') {
    const l = [];
    if (p && p.off) l.push(['pack_on', { id, on: true }]);
    if (!watch) l.push(['watch', {}]);
    l.push(['now', { id }]);
    return l;
  }
  return cmd === 'cancel' || cmd === 'disconnect' ? [['pack_on', { id, on: false }]] : [];
}
/** The service's share as the page's publisher state (live.js). */
export function shareOf(s) {
  const st = s && s.state;
  return {
    live: st === 'live', viewers: st === 'live' ? s.viewers || 0 : 0, net: true, sig: true, retryIn: null,
    error: st === 'retry' || st === 'replaced' || st === 'off' ? s.why || st : null, sent: 0, dropped: 0,
  };
}
/** Makers with a switch of their own that stops an app in the background, whatever Android's settings say. Nothing tells
 *  an app how it stands, so the person confirms it. Where it is: dontkillmyapp.com, samsung.com (looked up 2026-12-29). */
const MAKERS = { vivo: 'vivo', iqoo: 'vivo', xiaomi: 'xiaomi', redmi: 'xiaomi', poco: 'xiaomi', oppo: 'oppo', realme: 'realme', oneplus: 'oneplus', huawei: 'huawei', honor: 'huawei', samsung: 'samsung' };
export function makerOf(brand) { const b = String(brand || '').toLowerCase(); return Object.hasOwn(MAKERS, b) ? MAKERS[b] : null; }
/** @param {any} list @param {string|null} maker @param {string[]} done @returns {any[]}
 *  The checklist's rows from what the phone says; a row that is not in order can be tapped (`fix`). */
export function setupOf(list, maker = null, done = []) {
  /** @type {any[]} */ const rows = (Array.isArray(list) ? list : []).map((i) => ({ id: i.id, state: i.state, manual: false, fix: i.state !== 'ok' }));
  if (rows.length && maker) rows.push({ id: 'app_maker', state: done.includes('app_maker') ? 'done' : 'todo', manual: true, fix: false, maker });
  return rows;
}
/** Which page of Android's a checklist row opens. */
export const FIX = { app_near: 'permissions', app_bluetooth: 'bluetooth', app_location: 'location', app_notify: 'notify', app_battery: 'battery', app_unused: 'unused', app_lock: 'lock' };
/** Bluetooth signal in words' keys: the figure moves all the time, the word seldom. */
export function signalWord(rssi) { return rssi >= -65 ? 'strong' : rssi >= -80 ? 'fair' : 'weak'; }
/** The found batteries, JK first as the app sorts them, without the ones already in the list being shown twice. */
export function foundRows(list) {
  return (Array.isArray(list) ? list : []).filter((x) => x && typeof x.addr === 'string').map((x) => ({ id: x.addr, name: String(x.name || ''), jk: !!x.jk, signal: signalWord(x.rssi), last: x.addr.slice(-5) }));
}
/** The arguments of the store's cutDays: the page's constants, one copy (history-sql.js binds the same in Chrome). */
export function cutArgs(volts) { return [GAP_MS, DIS_A, IDLE_A, DROP, STANDBY_A, STOP_MS, volts + cutTol(volts), volts - 2 * cutTol(volts)]; }
/** The answer of a store call, or the error the page's history code knows. */
export function storeAnswer(r) {
  if (r && r.ok !== undefined && r.ok !== false) return r.ok;
  const e = new Error((r && r.error) || 'the store gave no answer');
  if (r && r.corrupt) throw Object.assign(e, { name: 'CorruptError', day: r.corrupt });
  throw e;
}
/** What the phone says of its search for TVs and of the TV that plays: the app's {list, ready, why, dev, player, idle, t, n}. */
export function castOf(c) {
  const o = c && typeof c === 'object' ? c : {}, s = (v) => (typeof v === 'string' ? v : '');
  return {
    list: (Array.isArray(o.list) ? o.list : []).filter((x) => x && typeof x.id === 'string').map((x) => ({ id: x.id, name: s(x.name) || 'TV' })),
    ready: !!o.ready, why: s(o.why), dev: s(o.dev), player: s(o.player), idle: s(o.idle), t: Number.isFinite(o.t) ? o.t : 0, n: Number.isInteger(o.n) ? o.n : 0,
  };
}
/** What the page keeps for itself in a browser and the app's service needs too: page key -> [the app's call, its value]. */
export function settingsCalls(get) {
  const parse = (t) => { try { return JSON.parse(t); } catch { return null; } };
  const pct = get('batray_cutoff_pct'), v = get('batray_cutoff_v'), a = parse(get('batray_alerts') || 'null');
  return [
    ['alerts', { v: a && typeof a === 'object' ? a : { channels: { chrome: true } } }],   // none kept (Reset settings): as a new install, notifications on
    ['cut', { v: { mode: get('batray_cutoff_mode') === 'v' ? 'v' : 'pct', pct: pct === null || pct === '' ? 10 : +pct, v: v === null || v === '' ? null : +v } }],
  ];
}
/** The app's saved settings as the page's own keys (the app is where they are kept: 0.1.x had them there already). */
export function pageKeys(saved) {
  const out = { batray_alerts: JSON.stringify(saved.alerts) }, c = saved.cut;
  if (c && typeof c === 'object') {
    out.batray_cutoff_mode = c.mode === 'v' ? 'v' : 'pct';
    out.batray_cutoff_pct = String(typeof c.pct === 'number' ? c.pct : 10);
    if (typeof c.v === 'number') out.batray_cutoff_v = String(c.v);
  }
  return out;
}
