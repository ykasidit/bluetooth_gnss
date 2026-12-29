// BatRay by ClearEvo.com - the reader's status for its viewers and its own next start (pure, tested)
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
// Owner ask 2026-10-06, after the h46 reader went offline with the screen off and its tab gone, and nothing anywhere
// said when or how: "keep some last status in server and chrome storage ... show that last ts datetime from reader and
// how many minutes / days ago, how much soc ... phone soc, charging, mem state, sqlite storage state, chrome ver, each
// api available or not, for debugging".
//
// The reader sends a status envelope every STATUS_EVERY_MS, at once when something that matters changes, and as
// "last words" when the page is hidden, frozen or unloaded. It travels encrypted like a reading; the room keeps the
// newest one, so a viewer that opens the link while the reader is gone still learns what the reader last said. The
// relay adds only what it saw of the connection itself (when the reader's socket ended and its close code). The same
// snapshot goes into the reader's own last-run record, so its next start logs it.


import { core, CORE } from './core.js';

export const STATUS_EVERY_MS = CORE.status.STATUS_EVERY_MS;
export const { LINK_WINDOW_MS, LINK_WEAK_DROPS, LINK_MAX_EVENTS } = CORE.status;   // link quality: the last hour; weak from 3 drops (below)

/** The status as plain facts. Every input is optional: a missing API gives null, never a guess.
 *  @param {any} [o] */
export function statusSnapshot(o = {}) { return core('status', o); }   // the fields and what each means: rust/batray_core/src/status.rs

/** What changing is worth sending at once (the rest waits for the minute): visibility, charging, a 10 % battery
 *  step, a pack connecting or dropping, the history store falling back to memory, the network, the wake lock. */
export function statusChanged(a, b) { return core('status_changed', a, b); }
/** Send now? Always for last words and the first one; on a change; else once a minute. */
export function statusDue(o) { return core('status_due', o); }

/** How the reader went away, from what it said last and how the relay saw its socket end:
 *  'closed'     the page was closed, reloaded or navigated away (last words 'pagehide', or close code 1001)
 *  'frozen'     Chrome froze the page (last words 'freeze') and it never came back
 *  'hidden'     the page went to the background or the screen went off, then nothing more: Chrome or Android
 *               stopped it, or its network went with the screen
 *  'unanswered' the reader closed its own socket after its pings went unanswered, and never came back: its network
 *  'vanished'   the socket just dropped (1006) with the page in front: the app or phone was killed, or the network
 *  'unknown'    none of the above */
export function endReason({ code = null, lastWhy = null, lastVis = null } = {}) {
  if (lastWhy === 'pagehide' || code === 1001) return 'closed';
  if (lastWhy === 'freeze' || code === 4004) return 'frozen';              // 4004: the reader closed its socket as Chrome froze it
  if (lastWhy === 'hidden' || lastVis === false) return 'hidden';
  if (code === 4001) return 'unanswered';
  if (code === 1006) return 'vanished';
  return 'unknown';
}

/** The viewer's picture of an absent reader: when it was last heard from (the relay's word when it has one, else the
 *  last status), how it ended, and what it last said. `status` = the last status envelope's value, `statusAt` = when it
 *  was sent (local clock estimate), `gone` = { at, code, reason } from the relay (local clock estimate). */
export function offlineModel({ status = null, statusAt = null, gone = null, now }) {
  if (!status && !gone) return null;
  const since = gone && gone.at ? gone.at : statusAt;
  const lastReading = status ? Math.max(0, ...status.packs.map((p) => p.at || 0)) || null : null;
  return {
    since, agoMs: since ? Math.max(0, now - since) : null,
    reason: endReason({ code: gone ? gone.code : null, lastWhy: status ? status.why : null, lastVis: status ? status.vis : null }),
    code: gone ? gone.code : null,
    packs: status ? status.packs : [], lastReading,
    bat: status ? status.bat : null, br: status ? status.br : '', hist: status ? status.hist : null, ver: status ? status.ver : '',
    statusAt, why: status ? status.why : null,
  };
}

/** One compact line for a log: everything in the snapshot, short. */
/** One log line of a status. A viewer reads statuses from a reader of any version, so a missing field reads '?'. */
export function statusLine(s) {
  if (!s) return '-';
  const packs = (Array.isArray(s.packs) ? s.packs : []).map((p) => `${p.name} ${p.conn ? 'on' : 'off'}${p.drops ? ` drops/h=${p.drops}` : ''}${p.fails ? ` fails/h=${p.fails}` : ''}${p.soc !== null ? ` ${p.soc}%` : ''}${p.v !== null ? ` ${p.v}V` : ''}${p.a !== null ? ` ${p.a}A` : ''}${p.at ? ` @${new Date(p.at).toISOString().slice(11, 19)}` : ''}`).join('; ') || 'no pack';
  return [
    `why=${s.why}`, `vis=${s.vis ? 'yes' : 'no'}`, `up=${s.up ?? '?'}s`,
    `phone=${s.bat ? `${s.bat.pct}%${s.bat.chg ? ' charging' : ' not charging'}` : '?'}`,
    `mem=${s.mem ? `${s.mem.used ?? '?'}/${s.mem.limit ?? '?'}MB` : '?'}`,
    `storage=${s.sto ? `${s.sto.used ?? '?'}/${s.sto.quota ?? '?'}` : '?/?'}MB`,
    `hist=${s.hist ? `${s.hist.backend}/${s.hist.days}d/${s.hist.rows}r/${s.hist.pend}pend${s.hist.fails ? `/${s.hist.fails}fail` : ''}` : '?'}`,
    `log=${s.log ? (s.log.on ? `${s.log.files}f/${s.log.kb}KB` : 'off') : '?'}`,
    `${s.br || '?'}${s.os ? ` ${s.os}` : ''}`, `missing=${Array.isArray(s.miss) && s.miss.length ? s.miss.join(',') : 'none'}`,
    `wake=${s.wake ? 'held' : 'no'}`, `tone=${s.tone || '?'}`, `share=${s.sharing ? 'on' : 'off'}`,
    `net=${s.net ? `${s.net.on ? 'online' : 'OFFLINE'}${s.net.type ? ' ' + s.net.type : ''}` : '?'}`,
    `setup=${s.setup ? `${s.setup.ready}/${s.setup.total}${(s.setup.missing || []).length ? ` missing:${s.setup.missing.join(',')}` : ''}${(s.setup.todo || []).length ? ` todo:${s.setup.todo.join(',')}` : ''}` : '?'}`,
    `v${s.ver}`, `sid=${s.sid}`, `packs: ${packs}`,
  ].join(' ');
}

// ---- the reader PHONE's own battery, as a viewer sees it (0.9.80, owner 2026-10-06: the seahut reader phone went off
// because its battery ran out - its charger was not connected). Chrome on Android gives a page the level and whether a
// charger is connected (navigator.getBattery); the reader sends both in its status, at once when charging changes.
export const PHONE_LOW_PCT = CORE.status.PHONE_LOW_PCT;
export function phonePowerState() { return { seen: false, chg: null, low: false }; }
/** A fresh reader status: 'low' (not charging and at or under PHONE_LOW_PCT, once per dip), 'unplugged' (was charging,
 *  now not), 'plugged' (was not, now is), else null. The first status a viewer sees raises no plug event (it says
 *  what the phone does now, not a change), only 'low'. */
export function phonePowerEvent(ps, bat) { const r = core('phone_power', ps, bat); Object.assign(ps, r.ps); return r.ev; }
/** The warning line on a viewer: shown while the reader phone is not charging; null when it charges or nobody knows. */
export function phoneWarn(bat) { return bat && typeof bat.pct === 'number' && !bat.chg ? { pct: bat.pct, low: bat.pct <= PHONE_LOW_PCT } : null; }

// A Bluetooth link that fell: how long it was up and what the pack was doing at its last reading, in one log line,
// so the uploaded logs can tell a pattern (charging current, heat) from chance (2026-11-27: n11 dropped 74 times
// in two days, mostly in the solar-charging hours; the logs had no reading next to the drop).
const DROP_WHY = new Map([['down', 'link fell'], ['stalled', 'went quiet'], ['gap', 'time gap']]);
function num(x, dec) { return typeof x === 'number' && Number.isFinite(x) ? x.toFixed(dec) : '-'; }
function span(s) { return s >= 3600 ? `${Math.floor(s / 3600)} h ${Math.floor((s % 3600) / 60)} m` : s >= 60 ? `${Math.floor(s / 60)} m ${s % 60} s` : `${s} s`; }
/** The drop line, or null for an end that is not a drop (a disconnect the person asked for, a new pick). */
export function dropContext({ how, now, connectedAt = null, frames = 0, lastFrameAt = null, lastRxAt = null, data = null }) {
  const why = DROP_WHY.get(how);
  if (!why) return null;
  const parts = [`up ${typeof connectedAt === 'number' && connectedAt <= now ? span(Math.round((now - connectedAt) / 1000)) : '-'}`, `${frames > 0 ? Math.floor(frames) : 0} frames`];
  const up = typeof connectedAt === 'number' ? connectedAt : -Infinity;
  const mine = typeof lastFrameAt === 'number' && lastFrameAt >= up;    // the Pack keeps the previous link's reading
  parts.push(mine ? `last reading ${num((now - lastFrameAt) / 1000, 1)} s before` : 'no reading on this link');
  if (typeof lastRxAt === 'number' && lastRxAt >= up) parts.push(`last notification ${num((now - lastRxAt) / 1000, 1)} s before`);
  if (mine && data && typeof data === 'object') {
    const mv = typeof data.cellDelta === 'number' && Number.isFinite(data.cellDelta) ? Math.round(data.cellDelta * 1000) : null;
    parts.push(`soc ${num(data.soc, 0)}% ${num(data.packV, 2)} V ${num(data.current, 2)} A`, `MOS ${num(data.tempMos, 1)} T1 ${num(data.temp1, 1)} T2 ${num(data.temp2, 1)} C`, `cell delta ${mv === null ? '-' : mv} mV`);
  }
  return `drop (${why}): ${parts.join(', ')}`;
}

// ---- Bluetooth link quality (owner 2026-12-03, after the n11 sea hut logs: 55 drops and 313 failed connects in a
// day, seen only by reading logs): drops and failed reconnects in the last hour, per pack, shown on the reader and
// sent to viewers in the status. Web Bluetooth gives no signal strength for a connected device, so counts are the
// measure. Times are a monotonic clock on the reader; only the counts travel.
export function linkQualityState() { return { drops: [], fails: [] }; }
function linkPrune(list, now) { list.splice(0, list.length, ...core('last_hour', list, now)); }
/** A drop ('drops') or a failed reconnect round ('fails') at now. */
export function linkEvent(lq, kind, now) {
  const list = lq[kind];
  if (!Array.isArray(list)) return;
  list.push(now); linkPrune(list, now);
}
/** The last hour: { drops, fails, weak }. weak = LINK_WEAK_DROPS or more drops. */
export function linkQuality(lq, now) {
  linkPrune(lq.drops, now); linkPrune(lq.fails, now);
  return { drops: lq.drops.length, fails: lq.fails.length, weak: lq.drops.length >= LINK_WEAK_DROPS };
}
/** The line to show for a pack, from the reader's own counts or a status's pack entry (any version: missing = none). */
export function linkWarn(q) {
  const drops = q && Number.isFinite(q.drops) ? q.drops : 0, fails = q && Number.isFinite(q.fails) ? q.fails : 0;
  return drops >= LINK_WEAK_DROPS ? { drops, fails } : null;
}
