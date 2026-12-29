// BatRay by ClearEvo.com - Share live pure logic: keys, links, envelopes, encryption, path tiers (tested)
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

// Pure helpers for BatRay live share: share links, end-to-end encryption of
// frames, the wire envelope, and the "which path" label. No DOM, no WebRTC,
// so node --test covers it. Uses WebCrypto (globalThis.crypto).

import { core, CORE } from './core.js';

const B64 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_';
export function toB64url(bytes) {
  let s = '', acc = 0, bits = 0;
  for (const b of bytes) { acc = (acc << 8) | b; bits += 8; while (bits >= 6) { bits -= 6; s += B64[(acc >> bits) & 63]; } }
  if (bits > 0) s += B64[(acc << (6 - bits)) & 63];
  return s;
}
export function fromB64url(s) {
  const out = []; let acc = 0, bits = 0;
  for (const ch of s) { const v = B64.indexOf(ch); if (v < 0) throw new Error('bad base64url'); acc = (acc << 6) | v; bits += 6; if (bits >= 8) { bits -= 8; out.push((acc >> bits) & 255); } }
  return new Uint8Array(out);
}

/** 128-bit random key, base64url (22 chars). Lives only in the share link fragment. */
export function makeKeyB64() {
  const b = new Uint8Array(16); globalThis.crypto.getRandomValues(b); return toB64url(b);
}
export const validKey = (s) => typeof s === 'string' && /^[A-Za-z0-9_-]{22}$/.test(s);
export const validRoom = validKey;

/** Viewer link. The key rides in the fragment, which browsers never send to any server. */
export function shareLink(origin, room, keyB64) {
  return `${origin}/batray/?view=${room}#k=${keyB64}`;
}
/** Parse a viewer link (or the current location) into { room, key } or null. */
export function parseShare(href) {
  try {
    const u = new URL(href);
    const room = u.searchParams.get('view');
    const key = new URLSearchParams(u.hash.replace(/^#/, '')).get('k');
    return validRoom(room) && validKey(key) ? { room, key } : null;
  } catch { return null; }
}

export async function importKey(keyB64) {
  return globalThis.crypto.subtle.importKey('raw', fromB64url(keyB64), { name: 'AES-GCM' }, false, ['encrypt', 'decrypt']);
}
const te = new TextEncoder(), td = new TextDecoder();
/** AES-GCM: 12-byte IV || ciphertext, as one Uint8Array (sent as a binary message). */
export async function encrypt(key, obj) {
  const iv = new Uint8Array(12); globalThis.crypto.getRandomValues(iv);
  const ct = new Uint8Array(await globalThis.crypto.subtle.encrypt({ name: 'AES-GCM', iv }, key, te.encode(JSON.stringify(obj))));
  const out = new Uint8Array(12 + ct.length); out.set(iv, 0); out.set(ct, 12); return out;
}
export async function decrypt(key, bytes) {
  const b = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes);
  if (b.length < 13) throw new Error('short message');
  const pt = await globalThis.crypto.subtle.decrypt({ name: 'AES-GCM', iv: b.slice(0, 12) }, key, b.slice(12));
  return JSON.parse(td.decode(pt));
}

/** Wire envelope: kind = data | info | settings | packs | hello; pack = { id, name }. */
export function envelope(kind, pack, v, extra = null) {
  return { k: kind, p: { id: pack.id, name: pack.label || pack.name }, v, t: Date.now(), ...(extra || {}) };   // extra: { r: the stored row } on a live reading
}
export function validEnvelope(m) {
  return !!m && typeof m === 'object' && ['data', 'info', 'settings', 'packs', 'hello', 'hist-file', 'status', 'log-id', 'tv'].includes(m.k)
    && m.p && typeof m.p.id === 'string' && m.p.id.length <= 64 && typeof m.t === 'number';
}

// 2026-09-17: "reader offline" over a screen that was updating every 3 s.
// Rule, same as for the Bluetooth link: freshness decides. Data that arrived
// within FRESH_MS proves the reader is there whatever the server says.
export const FRESH_MS = CORE.share.FRESH_MS;          // a JK BMS is read every 3 s; five misses is a real gap

/** Has a reading arrived recently enough to prove the reader is alive? */
// The signalling socket needs a heartbeat of its own (reader log 2026-09-22: the relay had dropped the reader's
// socket, wiped its session and told viewers "no reader", while the reader's socket looked open for hours - a
// half-open TCP link after a Wi-Fi change gets no close event, and with no viewers nothing is ever sent on it).
export const SIG_PING_MS = CORE.share.SIG_PING_MS;        // send {type:'ping'} this often; the relay answers {type:'pong'} without waking (owner: 10 s)
export const SIG_DEAD_MS = CORE.share.SIG_DEAD_MS;        // no message of any kind for this long = the socket is dead at either end or at the relay: close and reopen (owner: 30 s)
/** What the signalling socket should do now. */
export function sigDecision({ lastMsgAt, lastPingAt, now }) { return core('socket', lastMsgAt, lastPingAt, now); }
/** An envelope older than FRESH_MS when it arrives came out of a queue (a frozen tab, a stalled link), not from now. */
export function staleEnvelope(env, now = Date.now(), freshMs = FRESH_MS) { return typeof env.t === 'number' && now - env.t > freshMs; }
export function dataFlowing(lastRxAt, now = Date.now(), freshMs = FRESH_MS) {
  return lastRxAt !== null && lastRxAt !== undefined && now - lastRxAt < freshMs;
}

/**
 * The reader presence to show: null = not known yet, true = present, false =
 * gone. serverLive is the relay's word (session registered); it is overridden
 * by fresh data, never the other way round.
 */
export const SILENT_MS = 35000;          // a sharing reader sends its hello every 10 s: this much silence with its socket in the room = frozen or hung
export function readerPresent({ serverLive, lastRxAt, openAt = null, lastAnyAt = null, now = Date.now(), freshMs = FRESH_MS, silentMs = SILENT_MS }) {
  if (dataFlowing(lastRxAt, now, freshMs)) return true;
  if (serverLive === null || serverLive === undefined) return null;
  // The room's "live" only means a reader socket exists. Android froze the reader tab with its socket up: the relay
  // answers its pings by itself, so the room said live for hours with nothing arriving (share review 2026-11-01).
  // A sharing reader sends at least its hello every 10 s; nothing for silentMs since this viewer's socket opened (and
  // since the last thing received - stale or not: a reader phone whose clock is off still sends) = not there.
  if (serverLive && openAt !== null && now - Math.max(openAt, lastRxAt || 0, lastAnyAt || 0) > silentMs) return false;
  return !!serverLive;
}

// ---- channel name (shown above the QR and at the top of the viewer) ----
export const CAT_NAMES = ['Mochi', 'Whiskers', 'Biscuit', 'Tabby', 'Luna', 'Simba', 'Nala', 'Pumpkin', 'Oreo', 'Salem', 'Cleo', 'Milo', 'Tigger', 'Ginger', 'Smokey', 'Pepper', 'Muffin', 'Noodle', 'Peanut', 'Waffles', 'Purrito', 'Catnip', 'Snowball', 'Boots', 'Felix', 'Kitkat', 'Sushi', 'Mittens', 'Shadow', 'Pickles'];
export const MAX_CHANNEL_NAME = 40;

/** Prefill for the share name: the saved one, else the BMS's own name, else a cat. */
export function suggestChannelName({ saved, deviceName, rand = Math.random }) {
  const clean = (v) => (typeof v === 'string' ? v.trim().slice(0, MAX_CHANNEL_NAME) : '');
  if (clean(saved)) return clean(saved);
  const dn = clean(deviceName);
  if (dn && !/^(DEMO|BMS \d+)$/i.test(dn)) return dn;
  return CAT_NAMES[Math.min(CAT_NAMES.length - 1, Math.floor(rand() * CAT_NAMES.length))];
}

/** The saved share credentials, if the stored shape is sane. */
export function parseSavedShare(raw) {
  try {
    const o = JSON.parse(raw);
    if (o && typeof o.room === 'string' && typeof o.pub === 'string' && validKey(o.key) && Number.isFinite(o.at)) return o;
  } catch { /* */ }
  return null;
}

// ---- viewer requests to the reader (0.9.110 review F4): a socket in the room needs only the room id, not the key,
// so the reader takes at most REQ_BURST requests per sender per REQ_WINDOW_MS (before any decrypt) and logs the
// first REQ_LOG_FIRST refusals, then one count a minute. ----
export const { REQ_BURST, REQ_WINDOW_MS, REQ_SENDERS_MAX } = CORE.share, REQ_LOG_FIRST = 3, REQ_LOG_EVERY_MS = 60000;
export function reqGateState() { return { from: new Map(), logged: 0, held: 0, heldAt: 0 }; }
/** May this sender's request be read? now = a monotonic clock. */
export function reqAdmit(g, from, now) {
  const r = core('admit', Object.fromEntries(g.from), from, now);
  g.from = new Map(Object.entries(r.g)); return r.ok;
}
/** A refused or unreadable request; returns the line to log or ''. what = why it was dropped. */
export function reqDropLog(g, what, now, tag = 'live', verb = 'ignored', why = 'too many, or not readable with the room key') {
  if (g.logged < REQ_LOG_FIRST) { g.logged++; g.heldAt = now; return `${tag}: a viewer request ${what}${verb === 'ignored' ? ' - ignored' : ''}`; }   // an answered one already says what it got
  g.held++;
  if (now - g.heldAt < REQ_LOG_EVERY_MS && now >= g.heldAt) return '';
  const line = `${tag}: ${g.held} more viewer requests ${verb} in the last ${Math.max(1, Math.round((now - g.heldAt) / 60000))} min (${why})`;
  g.held = 0; g.heldAt = now;
  return line;
}
