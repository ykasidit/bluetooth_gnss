// BatRay by ClearEvo.com - Share live / viewer pure decisions: one state object each, no DOM, no sockets (tested)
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
// Functional core of the share flow (the reader's side), the viewer's reader
// presence bookkeeping and the internet/server reachability hold. Envelopes,
// keys and `readerPresent` live in the live-logic module; the sockets in the live module.
// House rule 2026-09-20: one plain state object, pure decisions, the app shell acts.
//
// share phases: off | setup | starting | on

import { core, CORE } from './core.js';

export function shareState() { return { phase: 'off', name: '', reuse: false, link: '', reused: false, viewers: 0 }; }

/** The toolbar button: pressed while sharing means stop (with a toast), otherwise open the setup. */
export function shareTapDecision(ss) {
  if (ss.phase === 'on') return { action: 'stop' };
  if (ss.phase === 'starting') { ss.phase = 'off'; return { action: 'cancel' }; }   // the busy button is a cancel
  ss.phase = 'setup'; return { action: 'setup' };
}
/** What the setup card shows. `suggest` is suggestChannelName from live-logic.js. */
export function shareSetupModel({ savedName, deviceName, saved, now, suggest }) {
  return { name: suggest({ saved: savedName || '', deviceName: deviceName || '' }), reuseEnabled: !!saved, reuseChecked: !!saved, savedAgeH: saved ? (now - saved.at) / 3600000 : null };
}
export function shareSetupCancelled(ss) { if (ss.phase === 'setup') ss.phase = 'off'; }
/** Start pressed on the setup card. Returns what to start with, or an ignore. */
export function shareBegin(ss, { typedName, reuseChecked, saved, suggest }) {
  if (ss.phase === 'on' || ss.phase === 'starting') return { action: 'ignore', why: ss.phase };
  ss.name = String(typedName || '').trim().slice(0, 40) || suggest({ saved: '', deviceName: '' });
  ss.reuse = !!(reuseChecked && saved);
  ss.phase = 'starting'; ss.viewers = 0;
  return { action: 'start', name: ss.name, reuse: ss.reuse ? saved : null };
}
export function shareStarted(ss, { link, reused }) {
  ss.phase = 'on'; ss.link = link; ss.reused = !!reused;
  return { toastNewLink: ss.reuse && !reused };        // asked to reuse, but the relay had forgotten the room
}
export function shareFailed(ss) { ss.phase = 'off'; ss.link = ''; }
export function shareStopped(ss) { ss.phase = 'off'; ss.link = ''; ss.viewers = 0; }
/** The toolbar button look: sunk while sharing, pulsing (and tappable, as a cancel) while starting. */
export function shareButton(ss) { return { on: ss.phase === 'on', busy: ss.phase === 'starting', disabled: false }; }
/** A viewer count change worth telling the reader about. */
export function viewersChange(ss, n) {
  if (n === ss.viewers) return null;
  const joined = n > ss.viewers; ss.viewers = n;
  return { joined, viewers: n };
}

/** One line for the live / view chips. s = Publisher or Viewer state, T = strings. */
export function liveText(s, T, fmtChip) {
  if (!s.net) return T.netOffline;                            // this device has no internet: nothing else can be judged
  if (s.sig === false) return T.serverUnreachable;            // internet ok, but the server does not answer (null = first connect in progress)
  if (s.reader === false) return T.readerOffline;             // viewer only: the reader is not in the room and nothing arrives
  if (s.retryIn !== null && s.retryIn !== undefined) return `${s.error ? T.liveError(s.error) + ' · ' : ''}${T.retryIn(s.retryIn)}`;
  if (!s.live) return s.error ? T.liveError(s.error) : T.liveConnecting;
  return fmtChip(s.viewers);
}

// ---- internet / server reachability of THIS device, same on both sides. A
// state must hold REACH_HOLD_MS before it is announced, so a socket reopen is
// not an outage. ----
export const REACH_HOLD_MS = 60000;   // was 10 s: 64 of 71 "Server unreachable" alerts on the sea-hut reader (2026-11-25..27) cleared within 60 s
export function reachOf(s) { return !s.net ? 'net' : (s.sig === false ? 'server' : 'ok'); }
export function reachState() { return { cur: 'ok', pending: null, since: 0 }; }
/** A state update. Returns { hold: ms } when a timer should be armed, { clear: true } when a pending one should be dropped, null otherwise. */
export function reachEvent(rs, s, now) {
  const seen = reachOf(s);
  if (seen === rs.cur) { const blink = !!rs.pending; rs.pending = null; return blink ? { clear: true } : null; }   // back before the hold ran out: forget it
  if (rs.pending) return null;                                 // a hold is already running
  rs.pending = seen; rs.since = now;
  return { hold: REACH_HOLD_MS };
}
/** The hold timer fired. Returns { announce, prev } when the change held, null otherwise. */
export function reachSettle(rs, s, now) {
  rs.pending = null;
  const seen = s ? reachOf(s) : rs.cur;
  if (seen === rs.cur || now - rs.since < REACH_HOLD_MS - 1) return null;
  const prev = rs.cur; rs.cur = seen;
  return { announce: seen, prev };
}

// ---- viewer side: the reader's presence and the channel name ----
export function viewState() { return { readerLive: false, readerSeen: false, channel: '', packIds: null, ignored: [] }; }
/** The reader's pack list arrived: the ids it lists now (owner's log 2026-10-05: a second, never-live "n11" chip). */
export function viewPacks(vs, list) { vs.packIds = Array.isArray(list) ? list.map((x) => x.id) : []; }
/** A pack's info / settings / data arrived. The room keeps the newest message of every slot it ever saw, so a
 *  joining viewer is also replayed slots of packs the reader has since dropped - on a phone whose Chrome forgets
 *  Bluetooth permissions the same BMS comes back under a new id after a restart, and the old id's slot lingers.
 *  'use' a pack we have; 'add' an unknown one when it is live news (the reader's next list confirms or drops it)
 *  or when no list has come yet; 'ignore' a retained message of an id the reader's list does not name. `log` is
 *  true the first time an id is ignored. */
/** Is a viewer's pack live now? The reader's socket and its own word on the pack (connected), AND a reading
 *  that is fresh - or none yet (still waiting for the first). A frozen reader keeps its socket in the room for up
 *  to SILENT_MS: without the freshness test the chip said live over an hours-old retained picture (Fable review
 *  2026-11-01). freshMs is live-logic's FRESH_MS, passed in by the shell. */
export function remoteLiveDecision({ live, readerConnected, lastFrameAt, now, freshMs }) {
  if (!live || readerConnected === false) return false;
  return lastFrameAt === null || lastFrameAt === undefined || now - lastFrameAt <= freshMs;
}
/** What a viewer says about one remote pack. 2026-11-21 viewer log: the reader's Bluetooth link to m-00 had been down
 * for 12 h while the stream and the other pack were live, and the page said "Reconnecting to the live stream" and
 * "viewing m-00 live" at once. The stream, the reader and each pack are three different things. */
/** Whether a BMS reading goes to the relay now (review round 1: every frame was published with nobody watching - about
 *  0.4 GB a day per pack of uplink, an encryption and a relay write per frame). With viewers: every frame. Without:
 *  one per pack per everyMs, so the room's retained reading stays fresh for the next viewer. */
export const IDLE_PUBLISH_MS = CORE.share.IDLE_PUBLISH_MS;
export function dataPublishDue({ viewers, lastAt, now, everyMs = IDLE_PUBLISH_MS }) { return core('data_due', viewers, lastAt, now, everyMs); }
/** How far a viewer's reconnect has got (owner, 2026-11-28: "a percentage with the timeout"). Three steps, each with
 *  its own bound: 'wait' (the reopen countdown), 'open' (the socket to the relay, OPEN_MS), 'data' (a fresh reading,
 *  FRESH_MS). step = { phase, at, ms } from the viewer loop. Returns { pct, leftS, n, of, phase } or null. A step never
 *  shows more than 95 % of its share: 100 % is only "live". */
export const RECONNECT_STEPS = ['wait', 'open', 'data'];
export function reconnectProgress(step, now) {
  if (!step || typeof step !== 'object' || !RECONNECT_STEPS.includes(step.phase)) return null;
  if (typeof step.at !== 'number' || typeof step.ms !== 'number' || !(step.ms > 0) || typeof now !== 'number') return null;
  const i = RECONNECT_STEPS.indexOf(step.phase), of = RECONNECT_STEPS.length;
  const frac = Math.min(0.95, Math.max(0, (now - step.at) / step.ms));
  return { pct: Math.round(((i + frac) / of) * 100), leftS: Math.max(0, Math.ceil((step.at + step.ms - now) / 1000)), n: i + 1, of, phase: step.phase };
}
export function remotePackState({ streamLive, readerGone, packLive, readerConnected }) {
  if (packLive) return 'live';
  if (readerGone) return 'readerOff';
  if (!streamLive) return 'stream';
  return readerConnected === false ? 'packOff' : 'packStale';
}
/** The pack a viewer shows: the person's own pick stands; otherwise move off a pack that is not live to the first
 * that is (the same log: the page opened on the 12 h old pack while the other one was streaming). */
export function viewPackPick(packs, activeId, userPicked) {
  if (userPicked) return activeId;
  const cur = packs.find((p) => p.id === activeId);
  if (cur && cur.live) return activeId;
  const live = packs.find((p) => p.live);
  return live ? live.id : activeId;
}
export function remotePackDecision(vs, { id, known, retained }) {
  if (known) return { action: 'use' };
  if (retained && vs.packIds && !vs.packIds.includes(id)) {
    const log = !vs.ignored.includes(id); if (log) vs.ignored.push(id);
    return { action: 'ignore', log };
  }
  return { action: 'add' };
}
/** A Viewer state update. Returns { readerAlert: 'on' | 'off' } when the reader's presence changed and is worth an alert. */
export function viewerEvent(vs, s) {
  // reader online/offline is the server's word (its session registered or
  // not), judged only while our own socket is up - our internet dropping is
  // reported as that, never as the reader vanishing
  if (!(s.sig && s.reader !== null && s.reader !== undefined && s.reader !== vs.readerLive)) return null;
  vs.readerLive = s.reader;
  const alert = vs.readerSeen ? (vs.readerLive ? 'on' : 'off') : null;
  if (vs.readerLive) vs.readerSeen = true;
  return alert ? { readerAlert: alert } : null;
}
/** A hello envelope. Returns the new channel name when it changed, null otherwise. */
export function viewHello(vs, env) {
  const name = env && env.v && typeof env.v.channel === 'string' ? env.v.channel.slice(0, 40) : '';
  if (name === vs.channel) return null;
  vs.channel = name; return { name, version: env.v && env.v.version ? String(env.v.version) : '' };
}
/** A reading arrived: that proves the reader (the live module already judges freshness before it says reader=false). */
/** A reading arrived. Stale ones (queued while the tab was frozen) are counted and skipped; the first fresh one after
 *  a stale run reports how many were skipped and how old the oldest was, so the log says what the screen did not show. */
export function viewerDataSeen(vs, stale = false, ageS = 0) {
  if (stale) { vs.staleRun = (vs.staleRun || 0) + 1; vs.staleMaxS = Math.max(vs.staleMaxS || 0, ageS); return { action: 'skip', stale: vs.staleRun }; }
  vs.readerSeen = true; vs.readerLive = true;
  if (vs.staleRun) { const r = { action: 'render', droppedStale: vs.staleRun, maxAgeS: vs.staleMaxS }; vs.staleRun = 0; vs.staleMaxS = 0; return r; }
  return { action: 'render' };
}
