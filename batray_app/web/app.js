// BatRay by ClearEvo.com - JK BMS monitor over Web Bluetooth: DOM, Web Bluetooth, packs, share/view wiring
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

import { castState, tvLogState, tvLogDecision, onCastStateEvent, castTapDecision, castAfterDiscovery, castRequestStarted, castRequestEnded, castErrorDecision, castFlowStart, castFlowPhase, castFlowEnd, castSettle, castProgress, castButtons, castStateUi, castTapAllowed, castTvUpdate, CAST_FLOW_TIMEOUT_MS, CAST_TV_WAIT_MS } from './cast-logic.js';
import { TONE, TONE_KEY, toneOn, toneWav, toneWanted, toneState, toneDecision, toneEvent, toneSet, toneWord } from './tone-logic.js';
import { wakeState, wakeMode, wakeShouldRequest, wakeAcquired, wakeReleased, wakeRefused, wakeRetryDelayMs, wakeVideoWanted, wakeRequestStart } from './wake-logic.js';
import { JkBms, decodeCellInfo, errorLabels, hex, FRAME_CELL_INFO } from './jkbms.js';
import { fmtWhen, stampLines, offlineLines, trendProgress, fmt, fmtWh, fmtSpan as fmtSpanT, fmtRuntime as fmtRuntimeT, socLevel, flowModel, etaModel, chipList as chipListT, cellsStat, ageLabel, buildTvModel, cutNote } from './view-logic.js';
import { learnCut, cutSetting, viewerCut, effectiveCut, cutTold, cutHeard, LEARN_DAYS, MIN_HOURS } from './cutoff-logic.js';
import { detectBrowser, compatCheck, updateHelp, compatLogLine, canTryAnyway, fmtVersion } from './compat-logic.js';
import { statusSnapshot, statusChanged, statusDue, statusLine, offlineModel, phonePowerState, phonePowerEvent, phoneWarn, dropContext, linkQualityState, linkEvent, linkQuality, linkWarn } from './status-logic.js';
import { parseIntent, intentEvent, resumePlan, resumeLine, RESUME_ON_KEY } from './resume-logic.js';
import { checklist, checklistSummary, checklistLine, setupWarn, parseDone, toggleDone, SETUP_DONE_KEY } from './setup-logic.js';
import { pushDecision, pushState, b64uBytes, awayDecision, AWAY_WAIT_MS } from './push-logic.js';
import { connState, connCard, connButton, packChipState, wakeWantedByConn, knownDevice, cancelledError, CONNECT_TRIES } from './conn-logic.js';
import { BleConn } from './conn.js';
import { shareState, shareTapDecision, shareSetupModel, shareSetupCancelled, shareBegin, shareStarted, shareFailed, shareStopped, shareButton, viewersChange, liveText, reachState, reachEvent, reachSettle, viewState, viewerEvent, viewHello, viewerDataSeen, viewPacks, remotePackDecision, remoteLiveDecision, remotePackState, viewPackPick, dataPublishDue, reconnectProgress } from './share-logic.js';
import { uiState, menuSet, sheetOpen, sheetClose, backDecision, lowPowerSet, motionAllowed, sheetModel, backdropDecision } from './ui-logic.js';
import { tvUiState, tvTapDecision, tvCloseDecision, tvStartDecision, tvStarted, tvStartFailed, tvStopped, tvButtons, tvPreviewWanted, tvPreviewToggle, previewState, previewEvent, previewSource, tvLink, tvMp4Link, tvReqState, tvReqDecision, tvIdleDecision, tvInfo, tvInfoValid, tvInfoDue, tvUplinkNote, tvPreviewLink, tvRemoteGone, tvAskSettled, tvHeardAt, tvOffWhy, tvDiedWhy, tvReaderCanMake, TV_ANSWER_MS, TV_INFO_EVERY_MS } from './tv-logic.js';
import { startDemo } from './demo.js';
import { I18N, detectLang } from './i18n.js';
import { Publisher, Viewer } from './live.js';
import { core } from './core.js';
import { parseShare, envelope, suggestChannelName, parseSavedShare, reqGateState, reqDropLog, FRESH_MS } from './live-logic.js';
import { initAlerts } from './alerts.js';
import { Ema } from './trend.js';
import { Flag, Channel, select, sleep, every, isAbort, TIMEOUT, deadline } from './sync.js';
import { TAB_SS, TAB_PREFIX, LEGACY, validTabId, LEGACY_DROP, tabLock, tabKey, metaKey, tabMeta, tabRecords, chooseTab, sameTabFits, orphanDrops, legacyMoves, storeRows } from './tab-logic.js';
import { corruptDecision, historyState, dayKey, dayStartMs, rowFromReading, rowDue, rolloverDecision, nextRowId, replicaDecision, retentionDecision, quotaDecision, historySummary, transferPlan, histReqDecision, chunkB64, rxChunk, chartRange, bucketStep, seriesFromBuckets, daysInRange, parseParams, paramTap, paramChips, PARAMS, PARAM_KEYS, HISTORY_FLUSH_MS, HEADROOM_BYTES, XFER_ROWS, xferBacklog, RANGES, trendRefreshMs, queueMerge, askDelayMs, receivedContig, idMark, idReserve, parseRuns, pruneRuns, haveContig } from './history-logic.js';
import { tarPack, tarParse, backupDays, backupName, BACKUP_DIR, BACKUP_MAX_BYTES } from './backup-logic.js';
import { HistoryStore } from './history.js';
import { settingsSnapshot, settingsBytes, settingsFileName, settingsFile, settingsRestorePlan, storageModel, browseItems, memoryModel, memoryParts, MEM_LOG_MS, MEM_UI_MS, MEM_MEASURE_MS } from './storage-logic.js';
import { logState, logQueue, flushPlan, logTake, logUntake, flushDone, logRetention, logSummary, uploadBody, debugButtons, autoUploadState, autoUploadPlan, autoUploadDone, AUTO_UPLOAD_MS, logReqState, logReqDecision, logReqDone, logNonceOk, readerLogLine, READER_LOG_WAIT_MS, lastRunRecord, lastRunReport, bootReport, LOG_FLUSH_MS, LOG_UPLOAD_MAX, LOG_KEY, logKeepOn } from './log-logic.js';
import { makeChart, drawChart } from './history-chart.js';
import { nativeApp } from './native.js';
import { TvStream } from './tv.js';
import { drawTvFrame } from './tv-draw.js';

export const APP_VERSION = '0.9.116';

// The boot trail (0.9.71): the inline script in index.html wrote stage 'html' before any module loaded; each later
// stage is added here, so the next start can tell a page load that never finished (the owner's two blank tabs of
// 2026-10-05 left no record at all).
const bootMark = (stage) => { try { if (typeof window.__batrayBoot === 'function') window.__batrayBoot(stage); } catch { /* no storage */ } };
window.__batrayStarted = true;
bootMark('module');
const startedAt = Date.now();

// In the Android app this page is the screen of a service that reads the batteries, keeps the history, shares and
// alerts with the screen off (native.js). APP is null in a browser; what a browser page does for itself is skipped there.
const APP = nativeApp(window.shell);
if (APP) APP.loadSettings();
const findS = { rows: [], why: '', perm: false }, appS = { name: '', adopted: false, setup: '', card: '' };   // the app's own sheets and card (startApp)
const SHOWN_VERSION = APP ? `${APP.version}` : APP_VERSION;

/** @returns {any} */
const $ = (id) => document.getElementById(id);
const els = {
  disconnect: $('disconnect'), demoBtn: $('demoBtn'), debugBtn: $('debugBtn'), stat: $('stat'), empty: $('empty'), readouts: $('readouts'),
  updated: $('updated'), layout: $('layout'), cells: $('cells'), secondary: $('secondary'), settings: $('settings'), settingsCard: $('settingsCard'),
  device: $('device'), log: $('log'), debug: $('debug'), packBar: $('packBar'), share: $('share'), liveChip: $('liveChip'), liveTxt: $('liveTxt'),
  liveStop: $('liveStop'), shareLink: $('shareLink'), viewChip: $('viewChip'), viewTxt: $('viewTxt'),
};

// Viewer mode: opened from a share link (?view=ROOM#k=KEY). No Bluetooth here;
// packs arrive over the live channel and are decrypted on this device.
const viewMode = parseShare(location.href);
let alerts = null;

// One store per tab (0.9.77, owner: "remove this history lock, store per tab id"): this page's id is chosen before
// anything reads per-tab state (tab-logic decides; this does the lookups). The page holds its tab lock for life.
/** A promise or TIMEOUT after `ms` (a lookup that hangs must not hold the page's start). */
const within = (p, ms) => Promise.race([p, sleep(ms)]);
function tabEntries() {
  const out = []; try { for (let i = 0; i < localStorage.length; i++) { const k = localStorage.key(i); if (k && k.startsWith(TAB_PREFIX)) out.push([k, localStorage.getItem(k)]); } } catch { /* no storage */ }
  return out;
}
/** Ids whose tab lock another page holds (a live tab). No Web Locks API: none known. */
async function liveTabs() {
  const ids = new Set();
  try {
    const q = navigator.locks ? await within(navigator.locks.query(), 2000) : null;
    if (q && q !== TIMEOUT) for (const l of q.held || []) if (l.name && l.name.startsWith('batray-tab-')) ids.add(l.name.slice('batray-tab-'.length));
  } catch { /* unknown */ }
  return ids;
}
/** Hold this tab's lock for as long as the page lives; false when another page holds it already (waitMs > 0: when it
 *  still holds it after that long). */
const RELOAD_WAIT_MS = 3000;
async function holdTabLock(id, waitMs = 0) {
  if (!navigator.locks) return true;
  const got = new Channel();
  /** @type {LockOptions} */
  const opts = waitMs > 0 ? { mode: 'exclusive', signal: AbortSignal.timeout(waitMs) } : { mode: 'exclusive', ifAvailable: true };
  navigator.locks.request(tabLock(id), opts, (lock) => { got.push(!!lock); return lock ? new Flag().wait(true) : null; }).catch((e) => got.push(!(e && (e.name === 'AbortError' || e.name === 'TimeoutError'))));
  const r = await got.next({ ms: waitMs + 2000 });
  return r === TIMEOUT ? true : r;
}
async function legacyStoreExists() {
  try { const root = await within(navigator.storage.getDirectory(), 2000); if (root === TIMEOUT) return false; await root.getDirectoryHandle('batray-history-db'); return true; } catch { return false; }
}
// Only ONE reader per browser (owner 2026-10-06: "for reader only one can open at a time"): two reader pages would
// both talk to the BMS and both publish into the share room. A reader page holds the Web Lock 'batray-reader' for its
// life; a second reader page does not start: it covers itself with #readerBusy (close the other BatRay tabs), tells
// the running reader over a BroadcastChannel, and takes over by itself (a reload) once the lock is free. The request
// waits up to READER_WAIT_MS so a reload of the reader is never blocked by its own page that is still leaving.
// Viewer pages (?view=): any number, no lock.
const READER_LOCK = 'batray-reader', READER_WAIT_MS = 3000;
function readerBusyShown(on) { $('app').hidden = on; $('readerBusy').hidden = !on; }
/** The reader lock: at once when free; else the message shows at once and the lock is waited for READER_WAIT_MS. */
async function holdReaderLock() {
  if (!navigator.locks) return true;                                         // no Web Locks API: nothing can be enforced
  const got = new Channel();
  const hold = (lock) => { got.push(!!lock); return lock ? new Flag().wait(true) : null; };
  navigator.locks.request(READER_LOCK, { ifAvailable: true }, hold).catch(() => got.push(true));
  let r = await got.next({ ms: 2000 });
  if (r === true || r === TIMEOUT) return true;                              // free, or an API that never answers: never lock the reader out
  readerBusyShown(true);
  navigator.locks.request(READER_LOCK, { signal: AbortSignal.timeout(READER_WAIT_MS) }, hold).catch(() => got.push(false));
  r = await got.next({ ms: READER_WAIT_MS + 2000 });
  if (r === true || r === TIMEOUT) { readerBusyShown(false); return true; }  // it was this tab's own page leaving (a reload)
  return false;
}
if (!viewMode && !APP && !(await holdReaderLock())) {
  window.__batrayStarted = true; bootMark('reader-busy');
  readerBusyShown(true);
  try { new BroadcastChannel('batray').postMessage({ kind: 'reader-busy', at: Date.now() }); } catch { /* no channel: the running reader is not told */ }
  // wait for the reader page to go, then start as the reader (the reload takes the lock in its first READER_WAIT_MS)
  await navigator.locks.request(READER_LOCK, () => { location.reload(); return new Flag().wait(true); });
}
async function pickTab() {
  const role = viewMode ? 'viewer' : 'reader', room = viewMode ? viewMode.room : null;
  let sessionId = null; try { sessionId = sessionStorage.getItem(TAB_SS); } catch { /* no session storage */ }
  const records = tabRecords(tabEntries());
  if (sessionId && !sameTabFits(records, sessionId, role, room)) sessionId = null;   // a reader tab that opened a share link (or back): another store (round 8)
  // A reload: the page it replaces may still hold this tab's lock for a moment while it unloads. Wait for it (a copied
  // tab's original never lets go): before 0.9.82 a reload took that for "a copy of an open tab" and every reload of the
  // reader alternated between two stores - two histories, two share links, two resume plans.
  if (sessionId && validTabId(sessionId) && await holdTabLock(sessionId, RELOAD_WAIT_MS)) {
    try { sessionStorage.setItem(TAB_SS, sessionId); } catch { /* no session storage */ }
    return { id: sessionId, how: 'same', from: null, why: 'this tab, as before', role, room, others: records.filter((r) => r.id !== sessionId) };
  }
  const live = await liveTabs();
  const legacy = role === 'reader' ? await legacyStoreExists() : false;
  for (let i = 0; i < 3; i++) {
    const c = chooseTab({ sessionId, live, role, room, records, legacy });
    if (await holdTabLock(c.id)) {
      try { sessionStorage.setItem(TAB_SS, c.id); } catch { /* no session storage: a reload makes a new tab */ }
      return { ...c, role, room, others: records.filter((r) => r.id !== c.id) };
    }
    live.add(c.id); sessionId = null;                                        // another page took it in between: choose again
  }
  return { ...chooseTab({ live, role, room, records: [] }), role, room, others: records };
}
const TAB = APP ? { id: 'app', how: 'same', from: null, why: 'the Android app', role: 'reader', room: null, others: [] } : await pickTab();
const tk = (name) => tabKey(TAB.id, name);
/** Settle this tab's per-tab state: the legacy keys (taken with the legacy store), the boot trail the inline script
 *  wrote before the id was known, and the tab's record. */
(() => {
  try {
    if (TAB.id === LEGACY && TAB.how === 'legacy' && !TAB.from) {
      for (const [from, to] of legacyMoves(LEGACY)) { const v = localStorage.getItem(from); if (v !== null && localStorage.getItem(to) === null) localStorage.setItem(to, v); localStorage.removeItem(from); }
      for (const k of LEGACY_DROP) localStorage.removeItem(k);
    }
    const inlineKey = window.__batrayBootKey;
    if (inlineKey && inlineKey !== tk('boot')) {
      const rec = localStorage.getItem(inlineKey), before = localStorage.getItem(tk('boot'));
      if (before !== null) localStorage.setItem(tk('boot_prev'), before);          // a taken-over tab: its last page load is "the one before"
      if (rec !== null) localStorage.setItem(tk('boot'), rec);
      if (inlineKey.includes(':new:')) { localStorage.removeItem(inlineKey); localStorage.removeItem(inlineKey + '_prev'); }   // a copied tab's inline key is the live tab's own: leave it
      if (typeof window.__batrayBootMove === 'function') window.__batrayBootMove(tk('boot'));
    }
  } catch { /* no storage */ }
})();
let tabChannel = (() => { try { const m = JSON.parse(localStorage.getItem(metaKey(TAB.id)) || 'null'); return m && m.channel ? String(m.channel) : ''; } catch { return ''; } })();
function writeTabMeta() { try { localStorage.setItem(metaKey(TAB.id), JSON.stringify(tabMeta({ id: TAB.id, role: TAB.role, room: TAB.room, channel: tabChannel, at: Date.now() }))); } catch { /* no storage */ } }
writeTabMeta();
/** Remove another tab's per-tab state (its store was deleted). */
function forgetTab(id) { try { const ks = []; for (let i = 0; i < localStorage.length; i++) { const k = localStorage.key(i); if (k && (k === metaKey(id) || k.startsWith(`${metaKey(id)}:`))) ks.push(k); } for (const k of ks) localStorage.removeItem(k); } catch { /* no storage */ } }

$('titleText').textContent = `BatRay by ClearEvo.com v${SHOWN_VERSION}`;
$('aboutVer').textContent = `v${SHOWN_VERSION}`;
$('sbVer').textContent = `v${SHOWN_VERSION}`;

// The log is meant to debug any device from the log alone - no ADB, no
// remote inspector: a header of facts about the browser and device, every
// state change, every error, and a heartbeat line each minute.
const MAX_LOG_LINES = 4000;
const logLines = [];
let logSeq = 0;                                       // lines logged this page load: the auto upload's cursor
/** The words of a language; the app has its own for what is different there. */
function words(code) { const t = I18N[code] || I18N.en; return APP ? { ...t, ...t.app, alerts: { ...t.alerts, ...t.app.alerts } } : t; }
let T = words('en');
let statusThunk = () => T.ready, statusKind = '';
let logRaf = 0;
function renderLog() {
  if (!$('debug').open) return;                       // rendering 4000 lines is only worth it when someone looks
  els.log.textContent = logLines.join('\n');
  els.log.scrollTop = els.log.scrollHeight;
}
// The stored debug log (owner ask 2026-09-23): every line also goes to a session file in the browser's private
// storage (10 MB per file, rolled with the same session id, the newest 10 files kept), once the person ticks
// "keep debug logs" in the History card (off until then, 0.9.75). Decisions in the log logic module over `logS`; the history worker writes.
let logKeepPref = false; try { logKeepPref = APP ? !!(APP.state.log && APP.state.log.on) : logKeepOn(localStorage.getItem(LOG_KEY)); } catch {}
const logS = logState(logKeepPref);
const autoUp = autoUploadState();                     // the auto upload's cursor and counters (0.9.88)
/** A periodic job's failure: logged once per run, the loop goes on (setInterval used to throw it as UNHANDLED). */
const RELAY_CALL_MS = 10000;                                                 // a relay call that never answers is given up after this
function jobError(what) { return (e) => log(`ERROR ${what}: ${e && e.message ? e.message : e}`); }
/** A control whose handler awaits (a sheet's answer, a file, a store call) - one run at a time per control: a second
 *  tap while it runs is logged and ignored (two runs of one handler had no owner), and a failure is logged instead of
 *  escaping as UNHANDLED. The handler is a named async function (house rule: no async callbacks). */
function onTap(el, what, fn, ev = 'click') {
  let task = null;
  async function run(e) {
    try { await fn(e); } catch (err) { log(`ERROR ${what}: ${err && err.message ? err.message : err}`); } finally { task = null; }
  }
  el.addEventListener(ev, (e) => { if (task !== null) { log(`ui: ${what} still running - ${ev} ignored`); return; } task = run(e); });
}
function log(msg) {
  const line = `${new Date().toISOString().slice(11, 23)}  ${msg}`;
  logLines.push(line); logSeq++;
  if (logLines.length > MAX_LOG_LINES) logLines.shift();
  if (APP) APP.log(msg); else logQueue(logS, line);                          // the app has one log, the service's
  if (!logRaf) logRaf = requestAnimationFrame(() => { logRaf = 0; renderLog(); });
}
$('debug').addEventListener('toggle', renderLog);
const yn = (v) => (v ? 'yes' : 'no');
function safe(fn, dflt = 'n/a') { try { return fn(); } catch { return dflt; } }
/** Facts about this browser and device, first line first: the upload's header. */
function logHeaderLines() {
  const c = navigator.connection || {};
  const uad = navigator.userAgentData;
  const v = document.createElement('video');
  const storageOk = safe(() => { localStorage.setItem('batray_probe', '1'); localStorage.removeItem('batray_probe'); return true; }, false);
  const lsKeys = safe(() => Object.keys(localStorage).filter((k) => k.startsWith('batray')).join(','), 'n/a');
  return [
    `BatRay v${APP_VERSION} · ${new Date().toISOString()} · tz ${safe(() => Intl.DateTimeFormat().resolvedOptions().timeZone)} · ${viewMode ? `viewer of room ${viewMode.room}` : 'reader'} · page ${location.origin}${location.pathname}${location.search}`,
    `ua: ${navigator.userAgent}`,
    `platform: ${navigator.platform} · uaData ${uad ? JSON.stringify({ brands: uad.brands, mobile: uad.mobile, platform: uad.platform }) : 'n/a'} · cores ${navigator.hardwareConcurrency || '?'} · mem ${navigator.deviceMemory || '?'} GB`,
    `screen: ${screen.width}x${screen.height} @${devicePixelRatio} · viewport ${innerWidth}x${innerHeight} · touch ${navigator.maxTouchPoints} · orientation ${safe(() => screen.orientation.type)} · visibility ${document.visibilityState}`,
    `net: online=${navigator.onLine} · type ${c.type || c.effectiveType || '?'} · downlink ${c.downlink ?? '?'} Mbps · rtt ${c.rtt ?? '?'} ms · saveData ${c.saveData ?? '?'}`,
    `lang: ui=${langCode} · browser ${navigator.language} · ${(navigator.languages || []).join(',')}`,
    `features: secure=${yn(isSecureContext)} bluetooth=${yn(!!navigator.bluetooth)} adv=${yn(typeof BluetoothDevice !== 'undefined' && 'watchAdvertisements' in BluetoothDevice.prototype)} getDevices=${yn(!!navigator.bluetooth && typeof navigator.bluetooth.getDevices === 'function')} availability=${yn(navigator.bluetooth && navigator.bluetooth.getAvailability)} wakeLock=${yn('wakeLock' in navigator)} notifications=${typeof Notification === 'undefined' ? 'none' : Notification.permission} sw=${navigator.serviceWorker && navigator.serviceWorker.controller ? 'controlled' : 'none'} webCodecs=${yn(typeof VideoEncoder !== 'undefined')} hls=${v.canPlayType('application/vnd.apple.mpegurl') || 'no'} remotePlayback=${yn('remote' in v)} storage=${yn(storageOk)} clipboard=${yn(!!navigator.clipboard && typeof navigator.clipboard.writeText === 'function')}`,
    `settings: autoReconnect=${$('autoRe').checked} cutoff=${cutDesc(cutSet()).replace(" ", "")} keepAwake=${wakeS.mode} lowPower=${uiS.lowPower} tvRes=${$('tvRes').dataset.value} zoom=${document.body.style.zoom || '100%'} localStorage=[${lsKeys}]`,
  ];
}
// what the header cannot know synchronously: battery, codec support, adapter state
async function logEnvAsync() {
  // each probe on its own: one that never settles (getBattery in some builds) must not hold the others
  void logBattery();
  async function logBattery() { try { if (navigator.getBattery) { const b = await navigator.getBattery(); battNow = b; log(`battery: ${Math.round(b.level * 100)}% charging=${b.charging}`); b.addEventListener('levelchange', () => { log(`battery: ${Math.round(b.level * 100)}%`); }); b.addEventListener('chargingchange', () => { log(`battery: charging=${b.charging}`); statusTick('charging'); onPhoneCharging(b); }); } } catch (e) { log(`battery: ${e.message}`); } }
  if (typeof VideoEncoder !== 'undefined') {
    const out = [];
    for (const codec of ['avc1.42E01E', 'avc1.4D401F', 'vp09.00.10.08']) { try { const r = await VideoEncoder.isConfigSupported({ codec, width: 1280, height: 720, bitrate: 500000, framerate: 1, ...(codec.startsWith('avc') ? { avc: { format: 'avc' } } : {}) }); out.push(`${codec}=${yn(r.supported)}`); } catch (e) { out.push(`${codec}=err`); } }
    log(`codecs: ${out.join(' ')}`);
  }
  try { if (navigator.bluetooth && navigator.bluetooth.getAvailability) log(`bluetooth adapter available: ${await navigator.bluetooth.getAvailability()}`); } catch (e) { log(`bluetooth availability: ${e.message}`); }
}
// errors that would otherwise only show in a remote inspector
window.addEventListener('error', (e) => log(`ERROR ${e.message} @ ${(e.filename || '').split('/').pop()}:${e.lineno}:${e.colno}${e.error && e.error.stack ? '\n' + String(e.error.stack).split('\n').slice(0, 6).join('\n') : ''}`));
window.addEventListener('unhandledrejection', (e) => { const r = e.reason; log(`UNHANDLED ${r && r.message ? r.message : String(r)}${r && r.stack ? '\n' + String(r.stack).split('\n').slice(0, 6).join('\n') : ''}`); });
for (const level of ['error', 'warn']) { const orig = console[level].bind(console); console[level] = (...a) => { try { log(`console.${level}: ${a.map((x) => (x instanceof Error ? x.message : typeof x === 'object' ? JSON.stringify(x).slice(0, 300) : String(x))).join(' ')}`); } catch { /* */ } orig(...a); }; }
document.addEventListener('visibilitychange', () => log(`tab ${document.visibilityState}`));
window.addEventListener('online', () => log('network: online')); window.addEventListener('offline', () => log('network: offline'));
/** What Chrome says this device is on: 'wifi', 'cellular', ... or '' (no Network Information API). */
function netType() { const c = navigator.connection; return c && typeof c.type === 'string' ? c.type : ''; }
if (navigator.connection && typeof navigator.connection.addEventListener === 'function') {
  let lastNet = netType();                                                   // a type change is logged (the 2026-12-02 log said "cellular" only once, at the start)
  navigator.connection.addEventListener('change', () => { const t = netType(); if (t === lastNet) return; log(`network: ${lastNet || '?'} -> ${t || '?'}`); lastNet = t; if (tvNow()) renderTv(); });
}
window.addEventListener('pagehide', () => log('page hidden/unloading'));
let lastStatusKey = '';
let battNow = null;                    // the BatteryManager once getBattery answers (level, charging), for the reader status
let toastTimer = null, btWarned = false;
function toast(msg, ms = 8000) {
  const t = $('toast');
  t.textContent = msg; t.hidden = false;
  if (toastTimer) clearTimeout(toastTimer);
  toastTimer = setTimeout(() => { t.hidden = true; }, ms);
}
// status text is kept as a thunk so a language switch can re-evaluate it
function setStatus(thunk, kind = '') {
  statusThunk = typeof thunk === 'function' ? thunk : () => thunk;
  statusKind = kind;
  const txt = statusThunk();
  els.stat.textContent = txt;
  els.stat.className = kind;
  const key = `${txt.replace(/\d+/g, '#')}|${kind}`;
  if (key !== lastStatusKey) { lastStatusKey = key; log(`status: ${txt}${kind ? ` [${kind}]` : ''}`); }
}
// number / span / runtime formatting and every view model live in view-logic.js (pure, tested); T is bound here
const fmtSpan = (h) => fmtSpanT(h, T), fmtRuntime = (sec) => fmtRuntimeT(sec, T), chipList = (d) => chipListT(d, T);

// ---------------------------------------------------------------------------
// Packs: one JK BMS (or the demo, or a remote pack in viewer mode) each. All
// connected packs are read in parallel; the meters show the active one and the
// pack bar shows every pack's SOC and current at a glance.
// ---------------------------------------------------------------------------
const NO_CONN = Object.freeze(connState());                  // a remote pack's connection state: never connecting
// test hook (only with ?test): ?connsec=N makes one second of the connection loop N ms, so the long-run browser test
// can run a simulated day's drops, refusals and countdowns in a few real seconds; the default is the real 1000 ms
const CONN_OPTS = (() => { const q = new URLSearchParams(location.search), ms = Number(q.get('connsec')); return q.has('test') && ms > 0 ? { secMs: ms, gapMs: Math.round(1.5 * ms) } : {}; })();   // gapMs: the 1.5 s gap between tries, scaled alike
class Pack {
  constructor(id, name, { remote = false, native = false } = {}) {
    this.id = id; this.name = name; this.storeKey = ''; this.remote = remote;
    this.bms = remote ? null : new JkBms();
    this.device = null; this.info = null; this.settings = null; this.data = null; this.lastFrameAt = null;
    this.native = native; this.counts = null;                       // read by the app's service: the drops and failures it counted
    this.conn = remote ? null : native ? APP.conn(id) : new BleConn(this.bms, connHooks(this), CONN_OPTS);   // the connection: one loop per pack (conn.js), started by the first tap
    this.demo = null; this.fresh = false; this.pubAt = null;          // pubAt: the last reading sent to the relay (dataPublishDue)
    this.offlineThunk = null; this.loadThunk = null; this.countThunk = null; this.dumped = false;
    this.remoteLive = false; this.lastRowAt = null;              // last stored row: readings closer than MIN_ROW_MS apart are shown, not stored
    this.iEma = new Ema(60);                                 // smoothed current for the time-to-go; readings go to the stored history
    this.lq = linkQualityState();                            // Bluetooth drops and failed reconnects of the last hour (link quality)
    this.learn = null; this.learnV = null; this.learnAt = 0; this.learnLoading = false; this.cutLogged = null; this.cutCache = null; this.cutCacheV = null; this.cutCacheAt = 0; this.cutDirty = false; this.cutToday = null; this.cutNoteTxt = null;   // the learned voltage cut-off
    if (this.bms) this.wire();
  }
  /** Connected = the loop serves the link (a link still being set up is 'connecting', whatever gatt.connected says). */
  get connected() { return this.remote ? this.remoteLive : this.native ? this.cs.phase === 'connected' : (!!this.demo || (!!this.bms && this.bms.connected && this.cs.phase === 'connected')); }
  /** The connection state the loop writes; read-only here (a remote pack has none). */
  get cs() { return this.conn ? this.conn.cs : NO_CONN; }
  get label() { return this.demo ? 'DEMO' : (this.device && (this.device.name || this.device.id)) || this.name; }
  /** Its readings' name in the store: a battery the person renamed keeps the first one, here and at every viewer. */
  get stored() { return this.storeKey || this.label; }
  get isActive() { return active === this; }
  plog(msg) { log(packs.size > 1 || viewMode ? `[${this.label}] ${msg}` : msg); }

  wire() {
    const b = this.bms;
    b.addEventListener('log', (e) => this.plog(e.detail));
    b.addEventListener('data', (e) => this.onData(e.detail));
    b.addEventListener('device', (e) => {
      this.onInfo(e.detail);
      const key = `${e.detail.model} hw ${e.detail.hwVersion} fw ${e.detail.swVersion}`;
      if (key !== this.infoKey) { this.infoKey = key; this.plog(`device: ${key}`); }   // the BMS repeats its info every 3 s: log it once
    });
    b.addEventListener('settings', (e) => this.onSettings(e.detail));
    b.addEventListener('frame', (e) => {
      const f = e.detail, type = f[4];
      // every frame filled the 4000-line log in 11 minutes (reader log 2026-09-22): the first ten after a connect in
      // full, then one line per 200 frames with the count
      this.frames = (this.frames || 0) + 1;
      if (this.frames <= 10) this.plog(`frame type 0x${type.toString(16).padStart(2, '0')} (${f.length}B) ${hex(f.slice(0, 16))} …`);
      else if (this.frames % 200 === 0) this.plog(`frame #${this.frames} type 0x${type.toString(16).padStart(2, '0')} (${f.length}B) - ${this.frames} frames since connect`);
      if (type === FRAME_CELL_INFO && !this.dumped) {
        // Full dump of the first good cell-info frame, so layout can be checked
        // by hand against a real unit if the auto-detect ever looks wrong.
        this.dumped = true;
        this.plog(`first cell-info frame, full hex:\n${hex(f)}`);
        const d = decodeCellInfo(f, b.info ? b.info.swMajor : null);
        this.plog(d.ok ? `decoded as ${d.variant} (${d.layoutSource}), cells=${d.cells.map((c) => c.v.toFixed(3)).join(',')}` : `decode failed: ${d.reason}`);
      }
    });
  }
  /** at: when the reading was taken as far as this device can know - a viewer passes the relay-measured time of a retained
   *  message, so an hour-old last picture says "1 h ago", never "just now" (owner, 2026-10-01) */
  take(d, rowT = null, remoteRow = null, at = Date.now()) {
    this.data = d; this.lastFrameAt = at;
    this.readerAt = rowT || at; this.localAt = Date.now();         // the reader's clock for the reading, this device's clock on arrival
    this.iEma.push(d.current, this.lastFrameAt);
    return recordRow(this, d, rowT || this.lastFrameAt, remoteRow);   // a viewer gets the reader's stored row itself (remoteRow), so its file is a byte copy
  }
  onData(d) {
    const first = !this.lastFrameAt;
    if (first) this.plog(`first reading ${this.cs.connectedAt ? Math.round((Date.now() - this.cs.connectedAt) + '') + ' ms after connect' : ''}: soc=${d.soc} V=${d.packV} A=${d.current} cells=${d.cells.length} variant=${d.variant}`);
    const row = this.take(d);
    if (this.isActive) scheduleRender(this);
    schedulePackBar();
    // a reading with a stored row never waits: all batteries' rows are one count, and a viewer's copy needs them in order (review 9)
    if (publisher && ((row && publisher.state.viewers > 0) || dataPublishDue({ viewers: publisher.state.viewers, lastAt: this.pubAt, now: Date.now() }))) {
      this.pubAt = Date.now(); void publisher.publish(envelope('data', this, d, row ? { r: row } : null));
    }
    if (first) syncWake();
  }
  onInfo(i) { this.info = i; if (this.isActive) renderDevice(i); if (publisher) void publisher.publish(envelope('info', this, i)); }
  onSettings(s) { this.settings = s; if (this.isActive) renderSettings(s); if (publisher) void publisher.publish(envelope('settings', this, s)); }
}

const packs = new Map();
let active = null;
let packSeq = 0;
let publisher = null, viewer = null, tv = null;     // IO handles (sockets, encoder); their flow state is below
let snapAc = null;                                  // the share's 10 s snapshot loop (hello + pack list), aborted when the share stops
// ---- the state objects (house rule 2026-09-20): one plain object per flow,
// decisions in the *-logic.js modules (functional core), this file acts on
// them (imperative shell) and logs every decision. Per-pack BLE state is p.cs. ----
const shareS = shareState(), tvS = tvUiState(), castS = castState(), viewS = viewState(), reachS = reachState();
const uiS = uiState(viewMode ? 'viewer' : 'reader');
let langCode = 'en';
const wakeS = wakeState('wakeLock' in navigator, !!viewMode);   // a viewer never plays the keep-awake video (owner, 2026-09-22)

/** A viewer's copy of one of the reader's packs; logged, so a chip the person did not expect can be traced. */
function addRemotePack(id, name, why, key) {
  log(`live: pack "${name}" added (${String(id).slice(0, 13)}…, from ${why === 'listed' ? "the reader's pack list" : `a ${why} reading`})`);
  const p = new Pack(id, name, { remote: true });
  if (typeof key === 'string') p.storeKey = key;                            // before it is shown: showing it asks for its history
  return addPack(p);
}
function addPack(pack) { packs.set(pack.id, pack); if (!active) setActive(pack); renderPackBar(); return pack; }
function removePack(pack) {
  packs.delete(pack.id);
  if (active === pack) setActive(packs.values().next().value || null);
  renderPackBar();
}

function setActive(pack) {
  active = pack;
  if (!pack) {
    els.readouts.hidden = true; els.empty.hidden = !!viewMode; els.device.hidden = true; els.settingsCard.hidden = true;
    document.body.classList.remove('offline', 'loading', 'demo');
    setStatus(() => (viewMode ? T.viewWaiting : T.ready));
    renderPackBar(); renderConnButton(); return;
  }
  els.empty.hidden = true; els.readouts.hidden = false;
  document.body.classList.toggle('demo', !!pack.demo);
  if (pack.info) renderDevice(pack.info); else els.device.hidden = true;
  if (pack.settings) renderSettings(pack.settings); else els.settingsCard.hidden = true;
  if (pack.data) render(pack.data, true); else clearReadouts();
  $('oneApp').hidden = !(pack.bms && pack.connected); $('btNote').hidden = !!APP || !(pack.bms && pack.connected); showFrontNote(!!(pack.bms && pack.connected));
  if (pack.demo) setStatus(() => T.demoStatus, 'demo');
  else if (pack.remote) setRemoteStatus(pack);
  else if (pack.connected) setStatus(() => T.connectedTo(pack.label), 'good');
  else setStatus(() => T.disconnectedFrom(pack.label), 'bad');
  refreshCard(); tickAge(); renderPackBar();
}

function clearReadouts() {
  els.layout.innerHTML = ''; els.secondary.innerHTML = ''; els.cells.innerHTML = ''; $('strip').innerHTML = ''; $('cellsStat').textContent = '';
  for (const id of ['fSoc', 'fPower', 'fAmps']) $(id).textContent = '-';
  $('fEta').textContent = ''; $('fSoh').textContent = T.battLbl(null, null);
  $('trendCard').hidden = true; renderTrendWait(null);
}

// The one Bluetooth button in the toolbar changes in place: Connect / Connecting (tap cancels) / Disconnect (sunk).
function renderConnButton() {
  const p = active, ble = p && p.bms && !p.demo ? p : null;
  const db = ble ? connButton(ble.cs, ble.connected) : { on: false, busy: false, disabled: !!(p && p.remote), label: 'connect' };
  const b = els.disconnect;
  b.disabled = db.disabled; b.classList.toggle('on', db.on); b.classList.toggle('busy', db.busy); b.setAttribute('aria-pressed', db.on);
  b.querySelector('.lbl').textContent = { connect: T.btConnect, connecting: T.btConnecting, disconnect: T.disconnect }[db.label];
  b.title = db.label === 'connect' ? T.btConnectTitle : db.label === 'connecting' ? T.connBusyTitle : (b.dataset.title || '');
}
// The offline / loading / reconnect card reflects the ACTIVE pack only.
function refreshCard() {
  const p = active;
  if (!p) return;
  const body = document.body.classList;
  renderConnButton();
  if (p.remote) { body.toggle('offline', !p.remoteLive); body.remove('loading'); $('reState').hidden = true; $('reIdle').hidden = true; $('offlineTxt').textContent = remoteLongText(p); return; }
  if (p.demo) { body.remove('offline', 'loading'); return; }
  const c = connCard(p.cs, { gattConnected: p.connected, hasData: !!p.data });
  body.toggle('offline', c.offline); body.toggle('loading', c.loading);
  if (c.loading && p.loadThunk) $('loadTxt').textContent = p.loadThunk();
  $('offlineTxt').textContent = p.offlineThunk ? p.offlineThunk() : T.disconnectedFrom(p.label);
  $('reState').hidden = !c.countdown; $('reIdle').hidden = !c.idle;
  if (c.countdown) { $('reCount').textContent = p.countThunk ? p.countThunk() : ''; $('reNow').hidden = !c.reNow; }
}

function renderPackBar() {
  const bar = els.packBar;
  const show = packs.size > 0 && !(viewMode && packs.size === 1);   // a lone remote pack is the picture itself
  bar.hidden = !show;
  if (!show) return;
  const chips = [...packs.values()].map((p) => {
    const d = p.data;
    const soc = d ? `${d.soc}%` : '';
    const I = d && d.current !== null ? (d.current > 0.05 ? `+${d.current.toFixed(1)} A` : d.current < -0.05 ? `−${Math.abs(d.current).toFixed(1)} A` : '0 A') : '';
    const cst = p.remote || p.demo ? (p.connected ? (d ? 'live' : 'waiting') : 'offline') : packChipState(p.cs, p.connected, !!d);
    const st = cst === 'live' ? '' : cst === 'waiting' ? ` <span class="pst">${T.packWaiting}</span>` : ` <span class="pst off">${cst === 'connecting' ? T.packConnecting : T.packOffline}</span>`;
    return `<button class="pchip${p === active ? ' on' : ''}${p.connected ? '' : ' off'}" data-pack="${esc(p.id)}" title="${esc(p.label)}"><span class="pn">${p.demo ? 'DEMO' : esc(p.label)}</span>${soc ? ` <span class="ps">${soc}</span>` : ''}${I ? ` <span class="pi">${I}</span>` : ''}${st}</button>`;
  });
  const add = viewMode ? '' : `<button class="pchip add" id="addPack" title="${T.addPackTitle}">${T.addPack}</button>`;
  bar.innerHTML = chips.join('') + add;
  bar.querySelectorAll('.pchip[data-pack]').forEach((b) => b.addEventListener('click', () => { const p = packs.get(b.dataset.pack); if (p) { log(`ui: pack chip ${p.label}`); userPickedPack = true; setActive(p); } }));
  const a = $('addPack'); if (a) a.addEventListener('click', () => { void startConnect(null); });
}

// ---- language (EN / ไทย): static text via data-i18n, live text re-rendered ----
function applyLang(code) {
  T = words(code); if (APP) APP.lang(code);
  document.documentElement.lang = code;
  langCode = code; $('langLbl').textContent = code.toUpperCase();
  $('keepAwake').textContent = T[{ auto: 'keepAwakeAuto', always: 'keepAwakeAlways', never: 'keepAwakeNever' }[wakeS.mode]] || wakeS.mode;
  renderTone();
  document.querySelectorAll('[data-i18n]').forEach((el) => { const v = T[el.dataset.i18n]; if (typeof v === 'string') el.textContent = v; });
  document.querySelectorAll('[data-i18n-html]').forEach((el) => { const v = T[el.dataset.i18nHtml]; if (typeof v === 'string') el.innerHTML = v; });
  if ($('histParams')) buildParamChips();
  document.querySelectorAll('[data-i18n-aria]').forEach((el) => { const v = T[el.dataset.i18nAria]; if (typeof v === 'string') { el.setAttribute('aria-label', v); el.title = v; } });
  renderServerNote(); renderHistOff(); renderDebugButtons();
  $('fSysLbl').textContent = T.system;
  setStatus(statusThunk, statusKind);
  if (active) { if (active.info) renderDevice(active.info); if (active.settings) renderSettings(active.settings); if (active.data) render(active.data, true); }
  refreshCard(); renderPackBar(); renderLiveChip(); renderViewChip(); renderConnButton();
  if (alerts) alerts.rerender();
  if (!navigator.bluetooth && !APP) for (const id of ['connectBig', 'connectAgain']) $(id).textContent = T.noWebBtBtn;
  tickAge();
}

// ---- wake lock: any wanted session keeps the screen (and BLE) awake ----
// Two layers (an old Sony phone let the screen lock after a few hours with
// BatRay in front, 2026-09-19). Layer 1: the Screen Wake Lock API, asked for
// again whenever the phone lets go of it while the tab is still visible, with
// a 2 s .. 30 s back-off and a once-a-minute watchdog in the heartbeat.
// Layer 2: when the API is missing, refuses, or has been dropped twice, a
// tiny near-silent video keeps playing: Chromium's VideoWakeLock holds the
// screen for a playing video that is audible (has an audio track AND volume
// > 0) on a visible page, or visible and >= 20 % of the viewport - so this
// one must NOT be muted and keepawake.webm carries a silent opus track.
// The Notes card sets it to auto (default) / always / never.
// All decisions are in wake-logic.js over the one `wakeS` object. One loop owns it (house rule 2026-10-01):
// `syncWake()` from anywhere, the lock's release and the video's pause only push into `wakeKick`; the loop
// looks again on each push and after its back-off, and is the only writer of the lock, the video and wakeS.
const KEEP_AWAKE_KEY = 'batray_keepawake';
const WAKE_ASK_MS = 10000;                                // a wake lock request or a play() that never answers is given up after this
const VIDEO_RETRY_MS = 5000;                              // a video the browser paused (a call, audio focus) is tried again after this
let wakeLock = null, keepVideo = null, wakeTask = null;
const wakeKick = new Channel();
try { wakeS.mode = wakeMode(localStorage.getItem(KEEP_AWAKE_KEY)); } catch {}
function setKeepAwake(mode) {
  wakeS.mode = wakeMode(mode);
  $('keepAwake').dataset.value = wakeS.mode; $('keepAwake').textContent = T[{ auto: 'keepAwakeAuto', always: 'keepAwakeAlways', never: 'keepAwakeNever' }[wakeS.mode]];
  try { localStorage.setItem(KEEP_AWAKE_KEY, wakeS.mode); } catch {}
  log(`keep-awake video: ${wakeS.mode}`); syncWake();
}
$('keepAwake').dataset.value = wakeS.mode;
onTap($('keepAwake'), 'keep awake', pickKeepAwake);
async function pickKeepAwake() { const m = await openSheet('keepAwake'); if (m) setKeepAwake(m); }
/** Look at the wake lock again (something that wants it changed, the tab came to the front, the minute watchdog). */
function syncWake() {
  if (APP) { APP.awake(tvS.phase === 'on' || tvS.phase === 'starting'); return; }   // the service reads with the screen off; only the TV picture is drawn by this page
  wakeKick.push({ kind: 'sync' });
  if (wakeTask === null) wakeTask = wakeRun();
  syncTone();                                       // the same changes decide the quiet tone
}
async function wakeRun() {
  let lockRetryAt = 0, videoRetryAt = 0;
  for (;;) {
    try {
      wakeS.wanted = ([...packs.values()].some((p) => wakeWantedByConn(p.cs, p.connected)) || shareS.phase === 'on' || shareS.phase === 'starting' || !!(viewer && viewer.state.live) || tvS.phase === 'on');
      if (wakeShouldRequest(wakeS, document.visibilityState === 'visible')) {
        wakeRequestStart(wakeS);
        try {
          const r = await select(null, { lock: () => navigator.wakeLock.request('screen'), late: (s) => sleep(WAKE_ASK_MS, s) });
          if (r.key === 'late') throw new Error(`no answer in ${WAKE_ASK_MS / 1000} s`);
          const lock = r.value;
          wakeLock = lock; wakeAcquired(wakeS); lockRetryAt = 0;
          lock.addEventListener('release', () => wakeKick.push({ kind: 'released', lock }));
          log('screen wake lock acquired');
        } catch (err) {
          const why = wakeRefused(wakeS, document.visibilityState === 'visible' && !/not visible/i.test(err.message));
          log(`screen wake lock refused${why === 'hidden' ? ' while the tab was not in front (not counted)' : ` (${wakeS.refusals})`}: ${err.name} ${err.message}`);
          lockRetryAt = Date.now() + wakeRetryDelayMs(wakeS);
        }
      } else if (!wakeS.wanted && wakeLock) {
        const lock = wakeLock; wakeLock = null; wakeS.held = false;
        try { await lock.release(); } catch { /* already gone */ }
      }
      // eslint-disable-next-line house/ui-after-await -- the wake loop is the one writer of the lock and wakeS; this paints the lock as it stands now
      $('wake').hidden = !wakeLock;
      if (!videoRetryAt || Date.now() >= videoRetryAt) { videoRetryAt = 0; await keepAwakeStep(); }
    } catch (e) { log(`ERROR wake: ${e && e.message ? e.message : e}`); }
    // the next reason to look again: a push, or one of the back-offs
    const due = [lockRetryAt, videoRetryAt].filter((t) => t > 0);
    const arms = { kick: (s) => wakeKick.ready({ signal: s }) };
    if (due.length) arms.due = (s) => sleep(Math.max(0, Math.min(...due) - Date.now()), s);
    const r = await select(null, arms);
    if (r.key === 'due') { if (lockRetryAt && Date.now() >= lockRetryAt) lockRetryAt = 0; continue; }
    while (wakeKick.size) {
      const k = wakeKick.take();
      if (k.kind === 'released' && k.lock === wakeLock) {
        wakeLock = null; $('wake').hidden = true;
        if (wakeReleased(wakeS, document.visibilityState === 'visible') === 'dropped') {
          log(`screen wake lock dropped by the system while in front (${wakeS.drops}) - asking again`);
          lockRetryAt = Date.now() + wakeRetryDelayMs(wakeS);
        } else log('screen wake lock released');
      } else if (k.kind === 'paused' && wakeS.videoOn) {
        wakeS.videoOn = false; $('wakeVideo').hidden = true; log('keep-awake video paused by the browser');
        videoRetryAt = Date.now() + VIDEO_RETRY_MS;
      }
    }
  }
}
/** Layer 2, the near-silent video, as wake-logic decides; called by the wake loop only. */
async function keepAwakeStep() {
  const want = wakeVideoWanted(wakeS);
  if (want && !wakeS.videoOn) {
    if (!keepVideo) {
      keepVideo = $('keepVideo');
      keepVideo.src = 'keepawake.webm';                 // literal name: build.sh hashes it
      keepVideo.muted = false; keepVideo.volume = 0.01; // > 0: audible to Chrome, not to people
      keepVideo.addEventListener('pause', () => wakeKick.push({ kind: 'paused' }));   // paused by the browser (a call, audio focus): the loop tries again
    }
    try {
      const r = await select(null, { play: () => keepVideo.play(), late: (s) => sleep(WAKE_ASK_MS, s) });
      if (r.key === 'late') throw new Error(`play() gave no answer in ${WAKE_ASK_MS / 1000} s`);
      wakeS.videoOn = true;
      log(`keep-awake video playing (${wakeS.mode}, lock=${wakeS.held} drops=${wakeS.drops} refusals=${wakeS.refusals})`);
    } catch (err) { log(`keep-awake video refused: ${err.name} ${err.message}`); }
  } else if (!want && wakeS.videoOn) {
    wakeS.videoOn = false; keepVideo.pause(); log('keep-awake video stopped');
  }
  $('wakeVideo').hidden = !wakeS.videoOn;
}
document.addEventListener('visibilitychange', () => { if (document.visibilityState === 'visible' && wakeS.wanted) syncWake(); });

// ---- the quiet tone (0.9.106, owner 2026-11-30: "if a quiet tone does not freeze, make it on by default"): Chrome
// freezes a hidden page unless it is audible (tone-logic.js says why and how loud). One loop owns the <audio>, the
// setting and toneS, like the wake loop: syncTone(), the box, the media notification and the element's events only
// push into toneKick. Each turn reads whether the element really plays. ----
const toneS = toneState();
let toneOnNow = true, toneEl = null, toneTask = null;
const toneKick = new Channel();
try { toneOnNow = toneOn(localStorage.getItem(TONE_KEY)); } catch {}
/** The reader's own packs: one is read, or one's connection loop is busy getting it back. */
function ownPacks() {
  const own = [...packs.values()].filter((p) => !p.remote && !p.demo);
  return { reading: own.some((p) => p.connected), reconnecting: own.some((p) => !p.connected && p.conn && p.cs.phase !== 'idle') };
}
function toneWantNow() {
  return toneWanted({ on: toneOnNow, viewer: !!viewMode, ...ownPacks(), sharing: shareS.phase === 'on' || shareS.phase === 'starting' });
}
function tonePlaying() { return !!toneEl && !toneEl.paused; }
function toneNow() { return toneWord(toneS, { on: toneOnNow, want: toneWantNow().want, playing: tonePlaying() }); }
function syncTone() {
  if (APP) return;
  toneKick.push({ kind: 'sync' });
  if (toneTask === null) toneTask = toneRun();
}
function renderTone() {
  const w = toneNow();
  $('toneState').textContent = T.toneWord[w];
  $('toneState').className = w === 'tap' || w === 'held' ? 'warn' : '';
  const say = { off: T.frontToneOff, held: T.frontToneHeld, tap: T.frontToneTap }[w];
  $('frontTone').textContent = say || '';
  $('frontTone').hidden = !say || $('frontNote').hidden;
}
/** What Android's media notification shows while the tone plays; its pause / stop hold the tone for this page load.
 *  Cleared when the tone stops, so the page's other media (the TV preview) keeps its own pause. */
function toneSession(on) {
  if (!('mediaSession' in navigator)) return;
  try { navigator.mediaSession.metadata = on ? new MediaMetadata({ title: T.toneMediaTitle, artist: 'BatRay' }) : null; } catch { /* old Chrome */ }
  for (const a of /** @type {MediaSessionAction[]} */ (['pause', 'stop'])) {
    try { navigator.mediaSession.setActionHandler(a, on ? () => toneKick.push({ kind: 'hold', why: a }) : null); } catch { /* action not supported */ }
  }
}
function toneLog(e) { if (e.line) log(e.line); return e; }
async function toneRun() {
  let retry = null;                                    // deadline() of the back-off, wall clock and monotonic
  for (;;) {
    try {
      const w = toneWantNow(), playing = tonePlaying();
      if (!w.want && retry) { retry = null; toneEvent(toneS, 'unwanted'); }
      const act = toneDecision(toneS, { want: w.want, playing, retryLeftMs: retry ? retry.left() : 0 });
      if (act === 'play') {
        retry = null;
        if (!toneEl) {
          // made here, not in the page: a static <audio> stalled at its metadata on its first play() in the browser tests
          toneEl = document.createElement('audio'); toneEl.id = 'toneAudio'; toneEl.setAttribute('aria-hidden', 'true'); document.body.appendChild(toneEl);
          toneEl.src = URL.createObjectURL(new Blob([toneWav(TONE)], { type: 'audio/wav' }));   // kept for the page's life: one 128 KB clip
          toneEl.loop = true; toneEl.muted = false; toneEl.volume = 1;   // the level is in the samples: Chrome must hear it
          toneEl.addEventListener('pause', () => toneKick.push({ kind: 'paused' }));     // a call, another app's media, the system
          toneEl.addEventListener('playing', () => toneKick.push({ kind: 'playing' }));  // ours, or the browser resuming it
        }
        toneEvent(toneS, 'start');
        try {
          const r = await select(null, { play: () => toneEl.play(), late: (s) => sleep(WAKE_ASK_MS, s) });
          if (r.key === 'late') throw Object.assign(new Error(`play() gave no answer in ${WAKE_ASK_MS / 1000} s`), { name: 'TimeoutError' });
          log(`${toneEvent(toneS, 'played').line} - ${w.why}`);
          toneSession(true);
        } catch (err) {
          const e = toneLog(toneEvent(toneS, 'refused', { name: err && err.name, message: err && err.message }));
          if (e.retryMs) retry = deadline(e.retryMs);
        }
      } else if (act === 'stop') {
        log(`${toneEvent(toneS, 'stopped').line} - ${toneS.held ? 'held from the media notification' : w.why}`);
        toneEl.pause(); toneSession(false);
      }
      renderTone();                                   // the loop is the one writer of toneS: this paints it as it stands
    } catch (e) { log(`ERROR tone: ${e && e.message ? e.message : e}`); }
    const arms = { kick: (s) => toneKick.ready({ signal: s }) };
    if (retry && toneWantNow().want) arms.due = (s) => sleep(retry.left(), s);   // never armed while not wanted: no spin
    const r = await select(null, arms);
    if (r.key === 'due') continue;
    while (toneKick.size) {
      const k = toneKick.take();
      if (k.kind === 'paused') {
        const e = toneLog(toneEvent(toneS, 'browser-paused'));
        if (e.retryMs) retry = deadline(e.retryMs);
      } else if (k.kind === 'playing') {
        if (toneLog(toneEvent(toneS, 'browser-played')).line) retry = null;
      } else if (k.kind === 'tap') {
        toneLog(toneEvent(toneS, 'tap'));
      } else if (k.kind === 'hold') {
        toneLog(toneEvent(toneS, 'hold')); $('toneOn').checked = false; toast(T.toneNotifOff);   // unticked on screen, not stored: a tick resumes it
      } else if (k.kind === 'set') {
        toneOnNow = k.on; toneSet(toneS, k.on); retry = null;
        try { localStorage.setItem(TONE_KEY, k.on ? '1' : '0'); } catch {}
        $('toneOn').checked = k.on;
        log(`tone: turned ${k.on ? 'on' : 'off'} (${k.why})`);
      }
    }
  }
}
document.addEventListener('pointerdown', () => { if (toneS.refused === 'NotAllowedError') syncToneTap(); }, { capture: true, passive: true });
function syncToneTap() { toneKick.push({ kind: 'tap' }); if (toneTask === null) toneTask = toneRun(); }
$('toneOn').checked = toneOnNow;
$('toneOn').addEventListener('change', (e) => {
  toneKick.push({ kind: 'set', on: e.target.checked, why: 'Notes' }); syncTone();
  toast(e.target.checked ? T.toneOnToast : T.toneOffToast);
});


// ---- flow picture layout: landscape on wide screens, portrait on phones and
// in full screen when the viewport is taller than wide (owner ask 2026-09-17:
// the picture is the thing people look at - give it half the screen) ----
const FLOW = {
  // battery group: nub 0..12, body 10..160 (120 wide), centre y 85 in group coordinates
  landscape: { vb: '0 0 640 200', batt: 'translate(36,10)', sys: 'translate(448,45)', line: 'M166 95 H444',
    out: 'M262 81 L276 95 L262 109 M312 81 L326 95 L312 109 M362 81 L376 95 L362 109', in: 'M278 81 L264 95 L278 109 M328 81 L314 95 L328 109 M378 81 L364 95 L378 109',
    power: [320, 72], amps: [320, 132], eta: [320, 168], etaMax: 250, upd: [170, 14], updMax: 260 },   // 'updated' clear of the battery nub
  portrait: { vb: '0 0 340 508', batt: 'translate(110,14)', sys: 'translate(90,376)', line: 'M170 206 V236 M170 330 V370',   // gap behind the text block
    // two chevrons, above and below the text block, so no arrow crosses a number
    out: 'M156 214 L170 228 L184 214 M156 343 L170 357 L184 343', in: 'M156 228 L170 214 L184 228 M156 357 L170 343 L184 357',
    power: [170, 262], amps: [170, 290], eta: [170, 316], etaMax: 320, upd: [2, 14], updMax: 103 },   // the battery body starts at x 110 (stroke edge 108): the stamps end at 105
};
let flowMode = '';
let updMax = 260;                                                   // room for the corner text, per layout (FLOW.updMax)
let etaMax = 250;                                                   // room for the time-to-go line: between the battery and the load, or the portrait width
function layoutFlow() {
  const card = $('flowCard'), full = card.classList.contains('full') || document.fullscreenElement === card;
  const w = full ? window.innerWidth : card.clientWidth, h = full ? window.innerHeight : 0;
  const mode = full ? (h > w ? 'portrait' : 'landscape') : (w > 0 && w < 520 ? 'portrait' : 'landscape');
  if (mode === flowMode) return;
  flowMode = mode;
  const L = FLOW[mode], svg = $('flow');
  svg.setAttribute('viewBox', L.vb); svg.classList.toggle('portrait', mode === 'portrait');
  $('gBatt').setAttribute('transform', L.batt); $('gSys').setAttribute('transform', L.sys);
  $('fLine').setAttribute('d', L.line); $('fDash').setAttribute('d', L.line);
  $('fArrOut').firstElementChild.setAttribute('d', L.out); $('fArrIn').firstElementChild.setAttribute('d', L.in);
  const step = mode === 'portrait' ? 14 : 12;                       // the stamp lines sit under 'updated', one per line, smaller
  for (const [id, xy] of [['fPower', L.power], ['fAmps', L.amps], ['fEta', L.eta], ['updated', L.upd], ['updR', [L.upd[0], L.upd[1] + step]], ['updL', [L.upd[0], L.upd[1] + 2 * step]]]) { $(id).setAttribute('x', xy[0]); $(id).setAttribute('y', xy[1]); }
  updMax = L.updMax; for (const id of ['updR', 'updL']) fitCorner($(id), true);
  etaMax = L.etaMax; fitCorner($('fEta'), true, etaMax);
}
layoutFlow();
window.addEventListener('resize', layoutFlow);
(function () {
  const card = $('flowCard'), btn = $('flowFull');
  const sync = () => { const on = document.fullscreenElement === card || card.classList.contains('full'); btn.textContent = on ? '✕' : '⛶'; btn.setAttribute('aria-label', on ? T.exitFull : T.fullScreen); btn.title = btn.getAttribute('aria-label'); layoutFlow(); if (active && active.data) renderFlow(active.data); };
  async function toggleFull() {
    if (document.fullscreenElement === card) { try { await document.exitFullscreen(); } catch {} card.classList.remove('full'); sync(); return; }
    if (card.classList.contains('full')) { card.classList.remove('full'); sync(); return; }
    if (card.requestFullscreen) { try { await card.requestFullscreen(); sync(); return; } catch { /* fall through to the overlay */ } }
    card.classList.add('full'); sync();
  }
  onTap(btn, 'full screen', toggleFull);
  document.addEventListener('fullscreenchange', sync);
  document.addEventListener('keydown', (e) => { if (e.key === 'Escape' && card.classList.contains('full')) { card.classList.remove('full'); sync(); } });
})();

// ---- rendering (active pack) ----
function renderFlow(d) {
  layoutFlow();                                   // the card has a width only once readouts are shown
  const lv = socLevel(d.soc, cutLine(active)), fill = $('fFill');
  fill.setAttribute('y', lv.y); fill.setAttribute('height', lv.h); fill.className.baseVal = lv.cls;
  $('fCut').setAttribute('d', lv.cutPath); $('fCut').setAttribute('display', lv.cutShown ? '' : 'none');
  $('fSoc').textContent = lv.socTxt;
  const m = flowModel(d, active && active.settings, T);
  $('fSoh').textContent = m.battLine;
  const dash = $('fDash'), line = $('fLine');
  dash.setAttribute('stroke-width', m.width); line.setAttribute('stroke-width', m.width);
  dash.setAttribute('stroke-dasharray', m.dashArray);
  dash.setAttribute('class', m.cls); $('fPower').setAttribute('class', m.cls);
  $('fPower').textContent = m.powerTxt; $('fAmps').textContent = m.ampsTxt; $('fSysLbl').textContent = m.sysLbl;
  $('fArrIn').classList.toggle('show', m.dir === 'chg');
  $('fArrOut').classList.toggle('show', m.dir === 'dis');
}

function renderCells(cells) {
  if (!cells.length) { els.cells.innerHTML = '<div id="cellsEmpty">-</div>'; return; }
  const volts = cells.map((c) => c.v);
  const min = Math.min(...volts), max = Math.max(...volts);
  const lo = min - 0.05, hi = max + 0.05;
  els.cells.innerHTML = cells.map((c) => {
    const pct = Math.round(((c.v - lo) / (hi - lo)) * 100);
    const cls = c.v === min ? ' min' : c.v === max ? ' max' : '';
    return `<div class="cell${cls}" title="${c.n}: ${c.v.toFixed(3)} V, ${c.mOhm} mΩ"><div class="mv">${Math.round(c.v * 1000)}</div><div class="bar" style="height:${pct}%"></div><div class="n">${c.n}</div></div>`;
  }).join('');
}

const kv = (rows) => rows.map(([k, v]) => `<div class="kv"><span class="k">${k}</span><span class="v">${v}</span></div>`).join('');

// ---- time to go, status chips, cell line, session trend (benchmark 2026-09-17:
// Victron/Enphase/EcoFlow show a runtime, every BMS app shows MOS + alarm state
// on its first screen, every commercial monitor has a history curve) ----
// The inverter's cut-off: a % of capacity, or (an inverter that does not talk to the BMS) its own pack voltage. A
// voltage is placed on the BMS % scale by what this pack's stored history LEARNED (cutoff-logic.js, 2026-11-27): the %
// it was at each time it discharged to that voltage. The reader's setting goes to viewers in the hello; a viewer
// starts from it and may set its own for that room.
let ownCut = { mode: 'pct', pct: 10, v: null };                  // this device's setting as a reader (global keys)
let helloCut = null, helloLearned = {}, viewOwn = {};              // a viewer: the reader's and what it learned per pack, and its own per room
try {
  const raw = localStorage.getItem('batray_cutoff_pct'), rv = localStorage.getItem('batray_cutoff_v');
  ownCut = cutSetting({ mode: localStorage.getItem('batray_cutoff_mode'), pct: raw === null ? 10 : +raw, v: rv === null ? null : +rv });
  const vo = JSON.parse(localStorage.getItem('batray_cutoff_view') || '{}'); if (vo && typeof vo === 'object') viewOwn = vo;
} catch {}
/** The setting in force here: { mode, pct, v, from: 'self' | 'own' | 'reader' | 'default' }. */
function cutSet() { return viewMode ? viewerCut(viewOwn[viewMode.room], helloCut) : { ...ownCut, from: 'self' }; }
function cutUi() {
  const c = cutSet();
  $('cutoff').value = c.pct; $('cutoffV').value = c.v === null ? '' : c.v;
  $(c.mode === 'v' ? 'cutModeV' : 'cutModePct').checked = true;
  const src = $('cutSrc'), use = $('cutUseReader'), r = cutSetting(helloCut);
  $('cutSrcRow').hidden = !viewMode; src.hidden = !viewMode; use.hidden = !(viewMode && c.from === 'own' && r);
  if (viewMode) src.textContent = c.from === 'own' ? T.cutSrcOwn(r ? cutDesc(r) : null) : c.from === 'reader' ? T.cutSrcReader : T.cutSrcDefault;
}
const cutDesc = (c) => (c.mode === 'v' ? `${c.v === null ? '-' : fmt(c.v, 1)} V` : `${c.pct} %`);
cutUi();
/** What the reader says this pack taught it (a viewer), or null. */
const readerLearned = (p) => (viewMode && p && Object.hasOwn(helloLearned, p.id) ? helloLearned[p.id] : null);
/** This reader's cut-off for its viewers: the setting, and what each battery taught about it. */
const cutForViewers = () => ({ ...ownCut, learned: Object.fromEntries([...packs.values()].filter((p) => !p.remote && p.learnV === ownCut.v).map((p) => [p.id, cutTold(p.learn, p.learnV)]).filter((x) => x[1])) });
/** The cut-off of pack p: { pct (null = not known yet), mode, v, learn, est }. */
function cutFor(p) {
  const c = cutSet();
  return effectiveCut({ mode: c.mode, pct: c.pct, volts: c.v, learn: cutHeard(p && p.learnV === c.v ? p.learn : null, readerLearned(p), c.v) });
}
/** The % the cut-off line is drawn at: never an estimate. */
function cutLine(p) { const c = cutFor(p); return c.est ? null : c.pct; }
/** The person changed the cut-off here: a reader saves its own (and tells viewers in the next hello), a viewer saves
 *  its own for this room. */
function cutChanged(next) {
  const c = cutSetting(next);
  try {
    if (viewMode) { viewOwn[viewMode.room] = c; localStorage.setItem('batray_cutoff_view', JSON.stringify(viewOwn)); }
    else { ownCut = c; localStorage.setItem('batray_cutoff_pct', c.pct); localStorage.setItem('batray_cutoff_mode', c.mode); if (c.v !== null) localStorage.setItem('batray_cutoff_v', c.v); else localStorage.removeItem('batray_cutoff_v'); }
  } catch {}
  if (APP) APP.pushSettings();
  log(`cutoff: ${cutDesc(c)}${viewMode ? ' (this viewer)' : ''}`);
  for (const p of packs.values()) { p.learnAt = 0; p.cutCache = null; p.learn = null; }   // learn again, every stored day, with the setting in force
  cutRefresh();
}
function cutRefresh() {
  cutUi();
  if (active && active.data) { renderFlow(active.data); render(active.data, true); }   // the cut-off line on the battery and on the chart
  renderCutNote();
}
const uiCut = () => ({ mode: $('cutModeV').checked ? 'v' : 'pct', pct: +$('cutoff').value, v: $('cutoffV').value === '' ? null : +$('cutoffV').value });
$('cutoff').addEventListener('change', () => { $('cutModePct').checked = true; cutChanged(uiCut()); });
$('cutoffV').addEventListener('change', () => { $('cutModeV').checked = true; cutChanged(uiCut()); });
for (const id of ['cutModePct', 'cutModeV']) $(id).addEventListener('change', () => cutChanged(uiCut()));
$('cutUseReader').addEventListener('click', () => {
  delete viewOwn[viewMode.room];
  try { localStorage.setItem('batray_cutoff_view', JSON.stringify(viewOwn)); } catch {}
  log('cutoff: back to the reader\'s'); cutRefresh();
});
/** The reader's setting arrived in a hello (a viewer). */
function helloCutSeen(v) {
  const c = cutSetting(v), l = v && v.learned && typeof v.learned === 'object' ? v.learned : {};
  if (JSON.stringify([c, l]) === JSON.stringify([helloCut, helloLearned])) return;
  helloCut = c; helloLearned = l; log(`cutoff: the reader uses ${c ? cutDesc(c) : 'none'}, learned for ${Object.keys(l).length} pack(s)`);
  cutRefresh();
}
function renderCutNote() {
  const p = active, cut = cutFor(p), el = $('cutNote');
  const txt = cutNote(cut, T, { loading: !!(p && p.learnLoading), days: LEARN_DAYS, minHours: MIN_HOURS });
  if (el.textContent !== txt) { el.textContent = txt; el.hidden = !txt; }
  const l = cut.learn, key = `${cut.mode}:${cut.v}:${l ? `${l.ready}:${l.why || ''}:${l.ready ? `${l.soc}/${l.n}` : Math.floor(l.hours || 0)}` : '-'}`;
  if (p && cut.mode === 'v' && l && p.cutLogged !== key) { p.cutLogged = key; p.plog(`cutoff: ${cut.v} V ${l.ready ? `= ${cut.pct} % (median of ${l.n} discharges, ${l.min}..${l.max} %)` : `not learned yet, counting to ${cut.pct} % as an estimate (${l.why}${l.why === 'hours' ? `, ${l.hours.toFixed(1)} h stored` : ''}${l.low ? `, lowest ${l.low.v} V at ${l.low.soc} %` : ''})`}`); }
}
/** Stored days were deleted, cleared, restored or renewed: the learned cut-off reads them all again. */
function cutStale() { for (const p of packs.values()) { p.cutDirty = true; p.learnAt = 0; if (APP && p.native) APP.learned(p.id, null); } }
/** What the pack's stored days say about the cut-off voltage. Past days are read once per voltage and kept (their
 *  rows do not change - a viewer's received history marks them dirty); today is read again every LEARN_MS. */
const LEARN_MS = 10 * 60 * 1000, CUT_CACHE_MS = 6 * 3600 * 1000, CUT_DAYS_PER_CALL = 4;
async function learnFor(p, volts) {
  if (p.learnLoading) return;
  p.learnLoading = true;
  const now = Date.now(), today = dayKey(now), range = daysInRange(now - LEARN_DAYS * 86400000, now);
  // past days kept per voltage, read afresh every CUT_CACHE_MS (anything missed) or when marked dirty (a delete, a
  // clear, a restore); the day that was today at the last read is read once more after midnight (Fable round 2)
  if (!p.cutCache || p.cutCacheV !== volts || p.cutDirty || now - p.cutCacheAt >= CUT_CACHE_MS) { p.cutCache = new Map(); p.cutCacheV = volts; p.cutDirty = false; p.cutCacheAt = now; }
  const map = p.cutCache;
  if (p.cutToday && p.cutToday !== today) map.delete(p.cutToday);
  for (const d of [...map.keys()]) if (!range.includes(d)) map.delete(d);
  const want = range.filter((d) => d === today || !map.has(d));
  try {
    for (let k = 0; k < want.length; k += CUT_DAYS_PER_CALL) {            // a few days per call: each kept as it comes, a slow store still gets there
      const part = want.slice(k, k + CUT_DAYS_PER_CALL), got = await hist.cutDays(p.stored, volts, part);
      if (p.cutCache !== map) { p.learnLoading = false; return; }       // the setting changed meanwhile: the next frame reads afresh
      for (const d of part) map.set(d, null);                            // a day without rows of this pack is known too
      for (const d of got) map.set(d.day, d);
    }
    p.cutToday = today;
    p.learn = learnCut([...map.values()].filter(Boolean), volts);
  } catch (e) {
    p.plog(`cutoff: reading the stored history failed (${e.message}) - again in a minute`);
    if (isCorrupt(e)) void corruptDb(e, 'history read');
    if (p.learnV !== volts) p.learn = null;                                  // never the old voltage's % for the new one
    p.learnAt = Date.now() - LEARN_MS + 60000; p.learnV = volts; p.learnLoading = false;   // no instant retry from the next frame
    return;
  }
  p.learnV = volts; p.learnAt = Date.now(); p.learnLoading = false;
  if (APP && p.native) APP.learned(p.id, cutTold(p.learn, volts));          // the service tells the viewers, also with this page closed
  if (active === p && p.data) { renderEta(p, p.data); renderFlow(p.data); }
}
function learnDue(p) {
  const c = cutSet();
  if (c.mode !== 'v' || c.v === null || !p || p.learnLoading) return;
  if (cutHeard(null, readerLearned(p), c.v)) return;                         // the reader knows: this copy of the history need not be read
  if (p.demo) { if (!p.learn || p.learnV !== c.v) { p.learn = { ready: false, why: 'demo', hours: 0, low: null, floor: null }; p.learnV = c.v; } return; }
  if (!histMem.ready) return;
  if (histS.backend !== 'opfs') { if (p.learnV !== c.v || !p.learn || p.learn.why !== 'store') { p.learn = { ready: false, why: 'store', hours: 0, low: null, floor: null }; p.learnV = c.v; } return; }
  if (p.learnV !== c.v || Date.now() - p.learnAt >= (p.cutDirty ? 60000 : LEARN_MS)) void learnFor(p, c.v);
}

function renderEta(p, d) {
  learnDue(p);
  const cut = cutFor(p);
  const canLearn = cut.est || !(cut.learn && (cut.learn.why === 'store' || cut.learn.why === 'demo'));   // never says "learning" where it cannot
  const e = etaModel({ remainAh: d.remainAh, nominalAh: d.nominalAh, currentA: p && p.iEma.v !== null ? p.iEma.v : d.current, cutoffPct: cut.pct, cutoffV: cut.mode === 'v' && canLearn ? cut.v : null, packV: d.packV, est: cut.est }, T);
  const el = $('fEta');
  el.textContent = e.text; el.setAttribute('fill', e.bad ? '#ff8a80' : '#a7bccf');
  fitCorner(el, false, etaMax);                                     // owner's screenshot 2026-12-01: a long line ran off both sides
  // the choice stays reachable whatever the estimate says; it hides only for a BMS without a capacity (JK04)
  $('etaLine').hidden = !(Number.isFinite(d.remainAh) && Number.isFinite(d.nominalAh) && d.nominalAh > 0);
  if (p === active) renderCutNote();
}
function renderStrip(d) {
  $('strip').innerHTML = chipList(d).map((c) => `<span class="chip${c.cls ? ` ${c.cls}` : ''}">${c.txt}</span>`).join('');
}

function renderCellsStat(d) { $('cellsStat').textContent = cellsStat(d, T); }

// ---- stored history: SQLite, one database per UTC day, the live day included
// (owner decision 2026-09-24: no NDJSON, no gz). Readings are queued and
// inserted every HISTORY_FLUSH_MS in one transaction; nothing stays in memory
// but that queue and the last chart. The history logic module decides, the
// store (history.js) talks to the worker with a deadline on every call and
// counts them, this block queues, flushes, keeps the day's id counter, draws
// from bucket queries and logs what happened. ----
const histS = historyState();
const hist = new HistoryStore(APP ? { log, backend: APP.backend, backendName: 'opfs' } : { log, store: TAB.id });
if (APP) hist.persistent = true;
hist.onBackend = (name) => { histS.backend = name; renderStorage(); if (name === 'memory') dropMemoryRows(); renderHistOff(); if (name === 'opfs') { histMem.ready = false; if (viewer) saveDone({}); void initHistory(); void initLogStore(); } };   // memory-only after a locked pool: the Storage box says so; the store back on a later try: today's counters and the stored log again
const histMem = { ready: false, inflight: null, failAt: 0, dropped: 0, dropLogAt: 0, pending: new Map(), plot: null, plotParams: '', cursorIdx: null, series: null, drawAt: 0, drawing: false, redraw: false, spanAt: 0, demoId: 0 };
const utf8 = new TextEncoder();
function pendingRows() { let n = 0; for (const l of histMem.pending.values()) n += l.length; return n; }
function queueRow(row, day = dayKey(row.t)) { const l = histMem.pending.get(day) || []; l.push(row); histMem.pending.set(day, l); capPending(); }
/** The queue into the store holds at most PENDING_MAX rows over ALL days: a store that refuses inserts for weeks
 *  (a dying flash, a disk full with no past day left) must not keep a day's worth of rows per day the page lives
 *  (long-run review 2026-11-05: 5000 per day, every day, re-posted on every flush). The oldest days go first. */
const PENDING_MAX = 5000;
function capPending() {
  let n = pendingRows(); if (n <= PENDING_MAX) return;
  let dropped = 0;
  for (const day of [...histMem.pending.keys()].sort((a, b) => (a < b ? -1 : a > b ? 1 : 0))) {
    if (n <= PENDING_MAX) break;
    const l = histMem.pending.get(day), cut = Math.min(l.length, n - PENDING_MAX);
    if (cut === l.length) histMem.pending.delete(day); else histMem.pending.set(day, l.slice(cut));
    n -= cut; dropped += cut;
  }
  histMem.dropped += dropped;
  if (Date.now() - histMem.dropLogAt > 600000) { histMem.dropLogAt = Date.now(); log(`history: the store is not taking rows - ${histMem.dropped} queued rows dropped so far (the newest ${PENDING_MAX} are kept)`); }
}
/** Which databases hold a pack's rows: the DEMO pack lives in the worker's in-memory database, never on disk. */
// every day of the window, listed or not: after 00:00 UTC the new day's file exists before any listing knows it, and
// the chart had stopped at midnight until a reload (history review 2026-11-01); the worker skips a day without a file
const daysFor = (p, from, to) => (p.demo ? ['demo'] : daysInRange(from, to));
/** One reading -> one stored row. The reader numbers its rows (dense ids per day); a viewer stores the reader's
 *  row under the reader's id and asks for the ones it missed. DEMO readings and remote readings without a row
 *  (the 10 s snapshot resend) are never stored. */
function recordRow(p, d, t, remoteRow = null) {
  if (p.remote && !remoteRow) return null;
  if (p.demo) {                                                          // a demo trend from every frame, in the worker's memory database: never a file that looks like a real bank
    const row = rowFromReading(p.stored, d, t); row.id = ++histMem.demoId; queueRow(row, 'demo'); return null;
  }
  if (APP) return null;                                                  // the service stores the readings itself
  if (histS.backend === 'memory') return null;                          // no file storage: nothing is kept in RAM either (0.9.74, the card says why)
  const day = dayKey(t);
  if (!histMem.ready) {                                                  // the store is still opening: ids come once today's file says where it stands
    if (p.remote || !rowDue(p.lastRowAt, t)) return null;                // (they were numbered from 1 and dropped as "already stored", history review 2026-11-01)
    p.lastRowAt = t;
    const row = rowFromReading(p.stored, d, t); row.id = null; queueRow(row);
    return null;
  }
  if (!histS.day || day > histS.day) {                                   // a new UTC day: ids start again at 1 in its database
    const ro = rolloverDecision(histS, day);
    log(`history: ${ro.action} ${ro.day}`);
    if (ro.action === 'rollover') void rollover();
  }
  if (p.remote) {
    const row = remoteRow;
    const rd = replicaDecision(histS, row, histS.day);
    if (rd.action === 'old' || rd.action === 'mem') { if (rd.action === 'mem') log(`history: a live row without an id (${rd.why}): not stored`); return null; }
    if (rd.action === 'gap') {
      if (!histS.gap) log(`history: live row ${row.id} arrived but this copy is complete only to ${rd.expected - 1}: stored, asking the reader for the rest`);
      histS.gap = 'gap';
      if (viewer && histReqDecision(histS, { live: viewer.state.live, now: Date.now(), gap: true }).action === 'request') void requestHistory();
    }
    if (!rd.dup) { queueRow(row); histS.todayRows = Math.max(histS.todayRows, row.id); }
    return row;
  }
  // a JK BMS pushes cell frames 2-3 times a second by itself: the meters show every frame, the store keeps one
  // row per pack every MIN_ROW_MS
  if (!rowDue(p.lastRowAt, t)) return null;
  p.lastRowAt = t;
  const row = rowFromReading(p.stored, d, t); row.id = nextRowId(histS); reserveIds();
  queueRow(row);
  return row;
}
let histFlush = null;   // the flush in flight: a promise is a handle, never a boolean (house rule; review 2026-11-01)
/** A full disk: the SQLite pool turns the browser's QuotaExceededError into SQLITE_FULL / SQLITE_IOERR on write
 *  (history review 2026-11-01: the old check never matched, a store full at noon failed every insert to midnight). */
const diskFull = (e) => !!e && (e.name === 'QuotaExceededError' || /SQLITE_FULL|SQLITE_IOERR|quota|disk is full/i.test(String(e.message)));
/** The queue into the day databases, one insert per day. A failed insert keeps its rows for the next flush
 *  (bounded); the store has already logged why. */
/** The day changed: what was queued for yesterday goes into yesterday's file, then the store is tidied. */
async function rollover() { await flushHistory(); await maintainHistory(); }
// round 7: the reader's id mark and a viewer's closed runs, beside the store in this tab's state
const idRes = { day: null, next: 0 };                                       // the mark as stored: ids below it may be in use
function writeIdMark(next) { idRes.day = histS.day; idRes.next = next; try { localStorage.setItem(tk('ids'), JSON.stringify({ day: histS.day, next })); } catch { /* no storage: the file's own highest id still counts */ } }
function saveIdMark() { if (viewer || !histS.day) return; const held = idRes.day === histS.day ? idRes.next : 0; if (histS.nextId > held) writeIdMark(histS.nextId); }
/** After ids were handed out: the stored mark covers them before they leave (F8-1), a block at a time. */
function reserveIds() { if (viewer || !histS.day) return; const m = idReserve(histS.nextId, idRes.day === histS.day ? idRes.next : 0); if (m !== null) writeIdMark(m); }
function loadDone() { try { return parseRuns(localStorage.getItem(tk('done'))); } catch { return {}; } }
function saveDone(m) { try { localStorage.setItem(tk('done'), JSON.stringify(m)); } catch { /* no storage: the next ask may send a day once more */ } }
async function flushHistory() {
  while (histFlush !== null) await histFlush;   // a caller that needs its rows stored (a history request) waits for the flush in flight, then flushes what came since
  if (!histMem.pending.size || !histMem.ready) return;
  histFlush = flushBatch();
  try { await histFlush; } finally { histFlush = null; }
  saveIdMark();
  if (active && !$('trendCard').hidden) scheduleDraw(false);   // the throttle decides (half a bucket at least): a 7-day window is not re-queried every 10 s
}
async function flushBatch() {
  const batch = histMem.pending; histMem.pending = new Map(); histMem.inflight = batch;   // pagehide spills the batch in flight too
  try {
    if (hist.persistent === null) { const ok = await hist.persist(); histS.persistent = ok; log(`history: ${hist.backend}, persistent=${ok}`); }
    for (const [day, rows] of batch) {
      for (let attempt = 0; attempt < 2; attempt++) {
        try {
          const r = await hist.insert(day, rows);
          if (r.ignored && !viewer) log(`history: ${r.ignored} of ${rows.length} rows for ${day} were already stored`);
          break;
        } catch (e) {
          if (isCorrupt(e)) { await corruptDb(e, 'live write', rows); break; }
          if (diskFull(e) && attempt === 0) {                              // full: the oldest past day goes, then one more try
            const q = quotaDecision(await hist.days().catch(() => histS.days), histS.day);
            log(`history: quota exceeded -> ${q.action} ${q.day || ''}`);
            if (q.action === 'delete') { await hist.remove(q.day).catch(() => {}); continue; }
          }
          const l = histMem.pending.get(day) || []; histMem.pending.set(day, rows.concat(l)); capPending(); break;
        }
      }
    }
  } finally { histMem.inflight = null; }
}
void every(HISTORY_FLUSH_MS, flushHistory, { onError: jobError('history flush') });   // a loop: a slow flush never overlaps the next
// Leaving the page (a reload, a navigation, the back/forward cache): everything here is synchronous, because the
// page may be frozen before any await resumes. The rows still queued go to localStorage (a few KB) and are
// inserted at the next start; the worker is stopped at once so its OPFS access handles die with it and the next
// page (or another tab) can take the pool. A page back from the back/forward cache starts a fresh worker on its
// next call. Not SQLite's pauseVfs(): that crashed the renderer under the cache in the sandbox (2026-09-24).
function spillPending() {
  const rows = [];
  for (const m of [histMem.inflight, histMem.pending]) if (m) for (const [day, l] of m) for (const r of l) if (day !== 'demo') rows.push(r);   // the insert in flight may never land: INSERT OR IGNORE makes a second copy harmless
  histMem.pending = new Map();
  if (!rows.length) return 0;
  try { const prev = JSON.parse(localStorage.getItem(tk('spill')) || '[]'); localStorage.setItem(tk('spill'), JSON.stringify(prev.concat(rows).slice(-2000))); } catch { /* no room: those rows are lost */ }
  return rows.length;
}
async function unspill() {
  let rows = []; try { rows = JSON.parse(localStorage.getItem(tk('spill')) || '[]'); localStorage.removeItem(tk('spill')); } catch { /* nothing spilled */ }
  if (!rows.length) return;
  const byDay = new Map(); for (const r of rows) { if (!r || typeof r.t !== 'number') continue; const d = dayKey(r.t); byDay.set(d, (byDay.get(d) || []).concat([r])); }
  let n = 0; for (const [d, rs] of byDay) { try { n += (await hist.insert(d, rs)).inserted; } catch { /* logged by the store */ } }
  log(`history: ${n} of ${rows.length} rows queued when the last page was left are now stored`);
}
window.addEventListener('pagehide', () => { const n = spillPending(); hist.release(); if (n) log(`history: ${n} queued rows kept for the next start`); });
document.addEventListener('visibilitychange', () => { if (document.visibilityState === 'hidden') void flushHistory(); });
/** Delete beyond the free-space headroom, refresh the listing and the summary line. */
/** A corrupt day database (owner rule 2026-09-24, no repair at this stage): the worker closed it, named the day
 *  and raised; here the caller decides. `where` is 'live write' (the flush: today's file is deleted, a new one
 *  starts and the flush's rows go into it) or 'history read' (the file is deleted; today's counters start over). */
const isCorrupt = (e) => !!(e && e.name === 'CorruptError' && e.day);
async function corruptDb(e, where, rows) {
  cutStale();
  const day = e.day, d = corruptDecision(day, histS.day);
  log(`history: ${where}: ${day} database is corrupt -> ${d.action}: ${d.live ? 'deleted, a new live file starts' : 'deleted'}`);
  toast(d.live ? T.histCorruptLive : T.histCorruptDay(day), 10000);
  try { await hist.remove(day); } catch (e2) { log(`history: could not delete ${day}: ${e2.message}`); }
  if (viewer) { const m = loadDone(); delete m[day]; saveDone(m); }
  const keep = histS.nextId;                                                 // the reader's ids go on: viewers hold today up to here under them (F5-1)
  if (d.live) { histS.todayRows = 0; histS.contig = 0; histS.gap = null; if (viewer) histS.nextId = 1; }
  histMem.series = null;
  if (d.live && rows && rows.length) {
    try {
      if (!viewer) {                                                            // the reader numbers on from its counter: the flush's rows, then every row of today still queued (else they collide later and are dropped)
        for (const r of rows) r.id = nextRowId(histS);
        for (const r of histMem.pending.get(day) || []) r.id = nextRowId(histS);
      }
      const r = await hist.insert(day, rows); const info = await hist.info(day);
      histS.todayRows = info.rows; histS.nextId = viewer ? info.maxId + 1 : Math.max(info.maxId + 1, keep); histS.contig = info.contig;
      log(`history: ${r.inserted} rows written into the new ${day}.sqlite${viewer ? '' : `, ids go on from ${keep}`}`);
    } catch (e3) { log(`history: rows for the new ${day}.sqlite failed: ${e3.message}`); }
  }
  try { histS.days = await hist.days(); } catch { histS.days = histS.days.filter((x) => x.day !== day); }
  // eslint-disable-next-line house/ui-after-await -- paints histS as it stands; corruptDb is the only writer of today's counters while it runs
  renderStorage(); if (active) renderTrend(active);
}
/** Closed viewer tabs' copies (0.9.77): freed after 30 days unused, or at once, oldest first, when space is low - before
 *  any day of this tab's own. A reader's store is the original and is never freed here: only Browse deletes one. */
async function dropOrphans(lowSpace) {
  const ids = orphanDrops({ records: tabRecords(tabEntries()), live: await liveTabs(), own: TAB.id, now: Date.now(), lowSpace });
  let n = 0;
  for (const id of ids) {
    try { await hist.dropStore(id); forgetTab(id); n++; log(`tab: freed the store of closed viewer tab ${id} (${lowSpace ? 'space is low' : 'unused for 30 days'})`); }
    catch (e) { log(`tab: could not free store ${id}: ${e.message}`); }
    if (lowSpace) { const e2 = await hist.estimate(); if (e2.quota - e2.usage >= HEADROOM_BYTES) break; }
  }
  return n;
}
async function maintainHistory() {
  if (APP) { await lookHistory(); return; }                                // the service keeps the store in order
  try {
    let est = await hist.estimate();
    if (histS.backend === 'opfs' && await dropOrphans(est.quota > 0 && est.quota - est.usage < HEADROOM_BYTES)) est = await hist.estimate();
    histS.usage = est.usage; histS.quota = est.quota;
    const d = retentionDecision(await hist.days(), dayKey(Date.now()), { usage: est.usage, quota: est.quota });
    for (const f of d.delete) { await hist.remove(f.day); log(`history: deleted ${f.day} (${f.bytes} B): under ${Math.round(HEADROOM_BYTES / 1048576)} MB free`); }
    histS.days = await hist.days();
    if (d.delete.length) { const e2 = await hist.estimate(); histS.usage = e2.usage; histS.quota = e2.quota; }
  } catch (e) { if (isCorrupt(e)) await corruptDb(e, 'history read'); /* else the store logged it */ }
  // eslint-disable-next-line house/ui-after-await -- paints histS as it stands after maintenance (single writer)
  renderHistNote();
}
/** The app: what its store holds now (the service writes it). */
async function lookHistory() {
  try {
    const est = await hist.estimate(); histS.usage = est.usage; histS.quota = est.quota;
    histS.day = dayKey(Date.now()); histS.days = await hist.days();
    const d = histS.days.find((x) => x.day === histS.day); histS.todayRows = d ? d.rows : 0;
  } catch (e) { if (isCorrupt(e)) await corruptDb(e, 'history read'); /* else the store logged it */ }
  // eslint-disable-next-line house/ui-after-await -- paints the listing just read
  renderHistNote();
}
/** Start: today's counters come from its database, so ids continue exactly where the last session stopped. */
/** No file storage (0.9.74, owner: "safer to drop and grey it out with the reason than risk the RAM limit"): the rows
 *  queued so far go, nothing more is kept, the History card says why. The DEMO keeps its short trend (capped). */
function dropMemoryRows() {
  let n = 0; for (const [day, rows] of [...histMem.pending]) if (day !== 'demo') { n += rows.length; histMem.pending.delete(day); }
  log(`history: no file storage in this tab - readings are shown but not kept${n ? ` (${n} queued rows dropped)` : ''}; debug log: the last ${4000} lines in memory only`);
  renderHistOff();
}
function histOffWhy() { return compatCheck('reader', browserInfo, compatFeatures()).why === 'too-old' ? 'old' : 'stuck'; }
function histOff() { return histS.backend === 'memory' && !(active && active.demo); }
function renderHistOff() {
  const off = histOff(), el = $('histOff');
  $('trendCard').classList.toggle('histoff', off);
  el.hidden = !off;
  if (!off) return;
  const why = histOffWhy();
  el.textContent = why === 'old' ? T.histOffOld(`${T.compatName[browserInfo.name] || browserInfo.name} ${fmtVersion(browserInfo.version)}`) : T.histOffStuck;
}
/** One start of the store's counters at a time: a store that opens on a later try calls this again, and a start that
 *  waits for today's counters must not run beside a second one (long-run review 2026-11-05). */
let histInit = null;
async function initHistory() {
  if (histInit !== null) { await histInit; return; }
  histInit = initHistoryOnce();
  try { await histInit; } finally { histInit = null; }
}
async function initHistoryOnce() {
  await hist.ready;
  histS.backend = hist.backend;                                               // the store's backend NOW: a store that opened on a later try is 'opfs' although its first open said 'memory' (Fable review 2026-11-01)
  if (histS.backend === 'memory') dropMemoryRows();
  const now = Date.now(), today = dayKey(now);
  let again = histS.day === today ? histS.nextId : 0;                        // a re-init on the same day (the store started over after a wipe)
  if (!viewer) { try { again = Math.max(again, idMark(localStorage.getItem(tk('ids')), today)); } catch { /* no storage */ } }   // ... or a reload after a delete / renewal (round 7)
  histS.day = today;
  // today's counters first, on their own, until they are read: numbering from 1 over a file that has rows makes every
  // new row a duplicate the store ignores until midnight (long-run review 2026-11-05: a slow listing of a year of day
  // files passed its deadline at start and took today's counters down with it)
  await unspill();                                                          // the rows the last page left go in first: the counters below include them
  let info = null;
  for (let i = 1; !info; i++) {
    try { info = await hist.info(today); }
    catch (e) {
      if (isCorrupt(e)) { await corruptDb(e, 'history read'); info = { rows: 0, maxId: 0, contig: 0 }; }
      else { log(`history: today's counters not read (${e.message}), try ${i} - new readings wait in memory until they are`); await sleep(i < 3 ? 2000 : 60000); }
    }
  }
  histS.todayRows = info.rows; histS.nextId = Math.max(info.maxId + 1, again); histS.contig = info.contig;
  if (viewer) { const done = loadDone(); histS.contig = haveContig(info.contig, info.maxId, done[today]); }
  if (again > info.maxId + 1) log(`history: today's file started over; ids go on from ${again} (viewers hold the ones before as the reader's)`);
  try {
    const old = await hist.oldFiles();                                        // before 0.9.40: NDJSON, not read, not migrated (owner: day 0)
    if (old.files) log(`history: ${old.files} day file${old.files === 1 ? '' : 's'} from before 0.9.40 (${Math.round(old.bytes / 1048576)} MB, NDJSON) are not read any more; Clear stored history removes them`);
    histS.days = await hist.days();
    if (viewer) saveDone(pruneRuns(loadDone(), histS.days));                // marks of deleted / wiped / renewed days go
    let early = 0;
    for (const [day, l] of histMem.pending) for (const r of l) if (r.id === null) { if (day === today) { r.id = nextRowId(histS); early++; } }
    for (const [day, l] of histMem.pending) if (day !== today && day !== 'demo') histMem.pending.set(day, l.filter((r) => r.id !== null));
    if (early) log(`history: ${early} rows read while the store opened are numbered from id ${histS.nextId - early}`);
    reserveIds();
    const sum = historySummary(histS.days, histS.todayRows, { usage: histS.usage, quota: histS.quota, today });
    log(`history: ${histS.backend}, ${sum.days} days, ${Math.round(sum.bytes / 1024)} KB, oldest ${sum.oldest || '-'}, today ${info.rows} rows (highest id ${info.maxId}, complete to ${info.contig})`);
  } catch (e) { if (isCorrupt(e)) await corruptDb(e, 'history read'); else log(`history: load failed: ${e.message}`); }
  histMem.ready = true;
  for (const l of histMem.pending.values()) for (const r of l) if (r.id === null) r.id = nextRowId(histS);   // a failed load: number them anyway
  await maintainHistory();
  if (viewer && viewer.state.live) void requestHistory();   // the link came up while the store was starting: that ask was held back, this is it
  if (active) renderTrend(active);
}
// ---- backup: one .tar of the day databases (7-Zip / Windows 11 / tar open the tar, DB Browser for SQLite, Python
// or DuckDB open each .sqlite); restore merges every day in the archive into this device's copy ----
async function backupHistory() {
  if (APP) { const r = await APP.backup(); if (!r || !r.ok) toast(T.histNothing, 5000); return null; }
  await flushHistory();
  const files = [];
  for (const d of await hist.days()) { const bytes = await hist.exportDay(d.day); if (bytes) files.push({ day: d.day, bytes }); }
  if (!files.length) { toast(T.histNothing, 5000); return null; }
  const tar = tarPack(files.map((f) => ({ name: `${BACKUP_DIR}${f.day}.sqlite`, bytes: f.bytes })));
  if (tar.length > BACKUP_MAX_BYTES) { toast(T.histTooBig(fmtSize(BACKUP_MAX_BYTES)), 9000); log(`history: backup too big (${tar.length} B)`); return null; }
  const name = backupName(dayKey(Date.now()));
  log(`history: backup ${name}: ${files.length} days, ${tar.length} B`);
  offerFile(name, tar, 'application/x-tar');
  return { name, bytes: tar.length, days: files.length };
}
/** A file the page made: a download in a browser, Android's share sheet in the app. */
function offerFile(name, bytes, type) {
  if (APP) { APP.save(name, bytes).catch((e) => log(`save ${name}: ${e.message}`)); return; }
  const url = URL.createObjectURL(new Blob([bytes], { type }));
  const a = document.createElement('a'); a.href = url; a.download = name; document.body.appendChild(a); a.click(); a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 60000);
}
async function restoreHistory(bytes, from = 'file') {
  let days;
  try { days = backupDays(tarParse(bytes)); } catch (e) { toast(T.histRestoreBad, 8000); log(`history: restore (${from}) failed: ${e.message}`); return null; }
  if (!days.length) { toast(T.histRestoreBad, 8000); log(`history: restore (${from}): no day databases in the archive`); return null; }
  await flushHistory();
  let written = 0, failed = 0;
  for (const d of days) {
    try { const r = await hist.importDay(d.day, d.bytes); written++; log(`history: restored ${d.day}: ${r.rows} rows ${r.merged ? 'merged into this device\'s copy' : 'as a new day'}`); }
    catch (e) { failed++; }
  }
  cutStale();                                                            // after the days changed: a read before would cache the old ones
  histS.days = await hist.days();
  const info = await hist.info(histS.day).catch(() => null);
  if (info) { histS.todayRows = info.rows; histS.nextId = Math.max(histS.nextId, info.maxId + 1); histS.contig = info.contig; }
  await maintainHistory();
  toast(T.histRestored(written, failed), 8000);
  histMem.series = null; if (active) renderTrend(active);
  return { written, skipped: 0, failed };
}
$('histBackup').addEventListener('click', () => backupHistory().catch((e) => { log(`history: backup failed: ${e.message}`); toast(T.histRestoreBad, 6000); }));
onTap($('histRestore'), 'history restore', pickHistoryFile);
async function pickHistoryFile() {
  if (!APP) { $('histFile').click(); return; }
  const a = await APP.restore();
  if (a.none) return;                                                      // no file was picked
  const r = a.ok && a.r;
  log(`history: restore: ${r ? `${r.days} days, ${r.rows} rows, ${r.bad} not readable` : 'failed'}`);
  toast(r && r.days ? T.histRestored(r.days, r.bad) : T.histRestoreBad, 8000);
  cutStale(); await lookHistory();
  histMem.series = null; if (active) renderTrend(active);
}
onTap($('histFile'), 'history restore', restoreHistoryFile, 'change');
async function restoreHistoryFile() {
  const f = $('histFile').files[0]; $('histFile').value = '';
  if (!f) return;
  if (f.size > BACKUP_MAX_BYTES) { toast(T.histTooBig(fmtSize(BACKUP_MAX_BYTES)), 9000); return; }
  try { await restoreHistory(new Uint8Array(await f.arrayBuffer()), f.name); } catch (e) { log(`history: restore failed: ${e.message}`); }
}
async function clearHistory() {
  cutStale();
  histMem.pending = new Map();
  try { const r = await hist.clear(); log(`history: cleared (${r.removed} day databases)`); } catch (e) { /* logged by the store */ }
  if (viewer) { histS.nextId = 1; saveDone({}); }                           // the reader's ids go on (round 7): viewers hold today's earlier rows under them
  histS.days = []; histS.todayRows = 0; histS.contig = 0; histS.gap = null; histS.spanFirst = null; histS.spanLast = null; histMem.series = null;
  toast(T.histCleared, 5000);
  if (active) { renderTrend(active); if ($('trendCard').hidden) renderHistNote(); }
}
// ---- stored debug log I/O (the decisions are in the log logic module) ----
let logFlush = null;   // the write in flight: a promise is a handle, never a boolean
async function flushLog() {
  if (logFlush !== null) { await logFlush; return; }                        // a caller that needs the lines written waits for the write in flight
  logFlush = flushLogOnce();
  try { await logFlush; } finally { logFlush = null; }
}
async function flushLogOnce() {
  if (histS.backend === 'none' || APP) return;
  if (histS.backend === 'memory') { logS.pending = []; logS.pendBytes = 0; return; }   // no file storage: the 4000-line ring buffer is all (Copy / Upload send it)
  const plan = flushPlan(logS, Date.now()); if (plan.action !== 'write') return;
  const { lines } = logTake(logS), text = (plan.roll ? logHeaderLines().join('\n') + '\n---\n' : '') + lines.join('\n') + '\n';
  try {
    const r = await hist.logAppend(plan.file, text);
    flushDone(logS, plan.file, r.bytes, text.length);
    // eslint-disable-next-line house/ui-after-await -- paints the file list just read; flushLog is single-flight (logFlush)
    if (plan.roll) { logS.files = await hist.logList(); for (const f of logRetention(logS.files, logS.filesMax)) { await hist.logRemove(f.name); } logS.files = await hist.logList(); renderLogNote(); }
  } catch (e) {
    logUntake(logS, lines);                                                   // the lines describing the failure are the ones worth keeping: back to the front, capped
    if (!logS.failedOnce) { logS.failedOnce = true; console.warn('debug log write failed', e); }
  }
}
void every(LOG_FLUSH_MS, flushLog, { onError: jobError('log flush') });
// no log flush in pagehide: the store has been released by then (a flush would start a fresh worker on a page being left)
window.addEventListener('pageshow', (e) => { if (e.persisted) { log('page shown again from the back/forward cache'); hist.rejoin(); } });
document.addEventListener('visibilitychange', () => { if (document.visibilityState === 'hidden') void flushLog(); });
async function initLogStore() {
  await hist.ready;
  if (APP) { logS.backend = hist.backend; renderLogNote(); renderDebugButtons(); return; }
  logS.backend = hist.backend;
  try { logS.files = await hist.logList(); } catch { logS.files = []; }
  const sum = logSummary(logS.files);
  log(`debug log: ${logS.on ? 'kept on this device' : 'not kept (the Debug log button is off)'}, ${sum.files} files, ${Math.round(sum.bytes / 1024)} KB, session ${logS.sid}`);
  // eslint-disable-next-line house/ui-after-await -- start-up paint of the list just read
  renderLogNote(); renderDebugButtons();
}
// the same choice covers Chrome's crash report: the site sends the Reporting-Endpoints header only when this cookie says 1
function logCookie(on) {
  try { document.cookie = `batray_debuglog=${on ? '1' : '0'}; Path=/batray/; Max-Age=31536000; SameSite=Lax${location.protocol === 'https:' ? '; Secure' : ''}`; } catch { /* no cookies */ }
}
logCookie(logS.on);                                          // a cookie from an older default never outlives the box
/** The Debug log button in the toolbar (0.9.79, owner: "same bug button, pressed means debug on" - it works before
 *  any BMS is connected, so a person who cannot connect can still keep and upload a log). `tapped`: say what changed. */
function setLogKeep(on, tapped = false) {
  logS.on = !!on; if (APP) APP.set('debug', !!on);
  try { localStorage.setItem(LOG_KEY, on ? '1' : '0'); } catch {}
  logCookie(on);
  if (on) autoUp.sent = logSeq;                               // the auto upload starts at the moment of the tap, not before it
  if (!on) { logS.pending = []; logS.pendBytes = 0; }
  log(`debug log: ${on ? `kept on this device and uploaded every ${AUTO_UPLOAD_MS / 60000} min from now on` : 'no longer kept on this device, no more uploads'}`);
  if (on) { logS.file = null; logS.fileBytes = 0; }          // a fresh file for the rest of this session
  renderLogNote(); renderDebugButtons();
  if (tapped) toast(on ? T.debugOnToast : T.debugOffToast, 9000);
}
function renderDebugButtons() {
  const b = debugButtons(logS.on), btn = $('debugBtn');
  btn.classList.toggle('on', b.pressed); btn.setAttribute('aria-pressed', String(b.pressed)); btn.title = b.pressed ? T.debugBtnOn : T.debugBtnOff;
  $('upload').hidden = !b.upload;                                            // Upload log sits next to it, only while the log is kept
  for (const id of ['upload', 'copy2', 'upload2']) { const el = $(id); if (!el) continue; el.disabled = b.disabled; el.title = b.disabled ? T.debugOffTitle : (el.dataset.title || el.title); if (!el.dataset.title && !b.disabled) el.dataset.title = el.title; }
}
async function downloadLogs() {
  if (APP) { await APP.logFile(); return null; }
  await flushLog();
  const files = await hist.logAllGz();
  if (!files.length) { toast(T.logNothing, 5000); return null; }
  const tar = tarPack(files.map((f) => ({ name: `batray-logs/${f.name}`, bytes: f.bytes })));
  const name = `batray-logs-${dayKey(Date.now())}.tar`;
  log(`debug log: download ${name}: ${files.length} files, ${tar.length} B`);
  offerFile(name, tar, 'application/x-tar');
  return { name, files: files.length, bytes: tar.length };
}
async function clearLogs() {
  logS.pending = []; logS.pendBytes = 0; logS.file = null; logS.fileBytes = 0; logS.sessionBytes = 0;
  try { const r = await hist.logClear(); logS.files = []; log(`debug log: deleted (${r.removed} files)`); } catch (e) { log(`debug log: delete failed: ${e.message}`); }
  // eslint-disable-next-line house/ui-after-await -- paints the emptied list
  toast(T.logCleared, 5000); renderLogNote();
}
// ---- memory line + the last-run record (owner ask 2026-09-23): every 15 s the tab's heap use goes to the card, to
// the log, and into localStorage with what the app was doing; pagehide marks it clean. A start that finds an
// unclean record says so at the top of the new log (Chrome gives no tombstone of its own).
function appState() {
  const p = active; const parts = [];
  parts.push(p ? `${p.demo ? 'demo' : p.remote ? 'viewer' : 'reader'} ${p.connected ? 'connected' : 'not connected'}` : 'no pack');
  if (shareS.phase !== 'off') parts.push(`sharing ${shareS.phase}`); if (viewer) parts.push(`viewing live=${viewer.state.live}`); if (tvS.phase !== 'off') parts.push(`tv ${tvS.phase}`);
  return parts.join(', ');
}
// Live only on a cross-origin isolated page (the site sends COOP/COEP for /batray/): there performance.memory is
// precise and measureUserAgentSpecificMemory() gives the whole tab, worker included. Elsewhere Chrome hands out a
// figure refreshed every ~20 min (the owner's phone said 10 MB with 327k rows), and the line says so.
let memMeasured = null;
const memPrecise = () => !!window.crossOriginIsolated;
function memModel() { return memoryModel(performance.memory, { precise: memPrecise(), measured: memMeasured }); }
function renderMemory(m) {
  const el = $('memUse'); if (!el) return;
  const parts = memoryParts(m, { ...T, fmtSize });
  el.textContent = m ? `${T.memUse(fmtSize(m.used), fmtSize(m.limit), m.pct, pendingRows())}${parts ? ` (${parts})` : ''}${m.precise ? '' : ` · ${T.memCoarse}`}${m.near ? ` · ${T.memNear}` : ''}` : T.memNone;
  el.classList.toggle('warn', !!(m && m.near));
}
async function memMeasure() {
  if (!memPrecise() || typeof performance.measureUserAgentSpecificMemory !== 'function') return;
  // eslint-disable-next-line house/ui-after-await -- paints the measurement just taken
  try { const r = await performance.measureUserAgentSpecificMemory(); memMeasured = { bytes: r.bytes, breakdown: r.breakdown, at: Date.now() }; renderMemory(memModel()); }
  catch (e) { log(`mem: measure failed: ${e.message}`); }
}
/** "chrome 96": the browser and its version for the last-run record (a change between runs = an update). Read from
 *  navigator here because the start-up report runs before the gate's browserInfo exists. */
function browserTag() {
  const b = detectBrowser({ ua: navigator.userAgent, uaPlatform: navigator.userAgentData ? navigator.userAgentData.platform : '', brave: !!navigator.brave });
  return `${b.name} ${fmtVersion(b.version)}`;
}
function writeLastRun(clean) {
  const m = memModel();
  writeTabMeta();
  try { localStorage.setItem(tk('lastrun'), JSON.stringify(lastRunRecord({ sid: logS.sid, now: Date.now(), mem: m, rows: pendingRows(), state: appState(), file: logS.file, clean, browser: browserTag(), status: statusS.last }))); } catch { /* no storage */ }
  return m;
}
function memTick() {
  statusTick('tick');                                   // the reader status rides the same 15 s tick (status-logic decides when to send)
  const m = writeLastRun(false);
  renderMemory(m);
  if (m) log(`mem: used=${Math.round(m.used / 1048576)}MB total=${Math.round(m.total / 1048576)}MB limit=${Math.round(m.limit / 1048576)}MB pct=${m.pct}${m.near ? ' NEAR THE LIMIT' : ''} rows=${pendingRows()} log=${logLines.length} precise=${m.precise ? 'yes' : 'no'}${m.parts ? ` measured=${Math.round(m.used / 1048576)}MB(${Object.entries(m.parts).filter(([, v]) => v > 0).map(([k, v]) => `${k} ${Math.round(v / 1048576)}`).join(', ')}MB)` : ''}`);
}
if (!APP) void every(MEM_LOG_MS, memTick, { onError: jobError('memory') });
// once a minute: the store's files are still there (review round 3 - a wiped site storage is otherwise noticed only by
// a failing log write, and inserts into a deleted file answer ok); a vanished storage makes the store start over
const STORE_ALIVE_MS = 60000;
async function storeAlive() {
  if (histS.backend !== 'opfs' || !histMem.ready) return;
  try { await hist.alive(); } catch { /* logged by the store; a vanished storage reopens it (storageGone) */ }
}
void every(STORE_ALIVE_MS, storeAlive, { onError: jobError('store check') });
if (!APP) void every(MEM_UI_MS, () => renderMemory(memModel()), { onError: jobError('memory line') });
if (!APP) void every(MEM_MEASURE_MS, memMeasure, { first: 3000, onError: jobError('memory measure') });   // takes ~10 s: a loop never runs two at once
window.addEventListener('pagehide', () => { if (!(window.__batrayTest && window.__batrayTest.skipLastRun)) writeLastRun(true); });
/** Right after the header lines: what the previous run last reported, then this run's first record. */
function logLastRun() {
  let prev = null; try { prev = JSON.parse(localStorage.getItem(tk('lastrun')) || 'null'); } catch { /* no record */ }
  const nav = performance.getEntriesByType ? (performance.getEntriesByType('navigation')[0] || {}).type : '';
  const report = lastRunReport(prev, Date.now(), { wasDiscarded: !!document.wasDiscarded, navType: nav, browser: browserTag() });
  if (report) for (const line of report) log(line);
  else log(`first start of this tab's store (this start: ${nav || 'navigate'})`);
  let boot = null; try { boot = JSON.parse(localStorage.getItem(tk('boot_prev')) || 'null'); } catch { /* no record */ }
  for (const line of bootReport(boot)) log(line);
  if (prev) statusS.prevRun = { clean: !!prev.clean, at: prev.at };
  writeLastRun(false);
  renderMemory(memModel());
  log(`mem: ${memPrecise() ? 'page is cross-origin isolated: figures are live' : 'page is NOT cross-origin isolated: Chrome refreshes performance.memory only every ~20 min'}`);
}
$('logDownload').addEventListener('click', () => downloadLogs().catch((e) => log(`debug log: download failed: ${e.message}`)));
onTap($('logClear'), 'clear logs', askClearLogs);
async function askClearLogs() { const a = await openSheet('clearLogs'); if (a === 'ok') await clearLogs(); }
function fmtSize(b) { return b >= 1073741824 ? `${(b / 1073741824).toFixed(1)} GB` : b >= 1048576 ? `${(b / 1048576).toFixed(1)} MB` : `${Math.max(1, Math.round(b / 1024))} KB`; }   // hoisted: used by the startup blocks above
function histSum() { return historySummary(histS.days, histS.todayRows, { usage: histS.usage, quota: histS.quota, today: histS.day }); }
function settingsEntries() { const out = []; try { for (let i = 0; i < localStorage.length; i++) { const k = localStorage.key(i); out.push([k, localStorage.getItem(k)]); } } catch { /* no storage */ } return out; }
/** The Storage box under the chart (owner ask 2026-09-23): used of the maximum with a percent, one row per eater. */
function renderStorage() {
  const hs = histSum(), snap = settingsSnapshot(settingsEntries()), ls = logSummary(logS.files);
  const m = storageModel({ usage: histS.usage, quota: histS.quota, backend: histS.backend, hist: { bytes: hs.bytes, days: hs.days, oldest: hs.oldest }, settings: { bytes: settingsBytes(snap), count: Object.keys(snap).length }, logs: { bytes: ls.bytes, files: ls.files, session: logS.sessionBytes + logS.pendBytes, sid: logS.sid } });
  $('stUse').textContent = m.max ? T.stUse(fmtSize(m.used), fmtSize(m.max), m.pct) : T.stUnknown;
  const [h, st, lg] = m.rows;
  $('stHistSize').textContent = !m.stored ? T.histNoStore : h.days ? `${fmtSize(h.bytes)} · ${T.stHistInfo(h.days, h.since)}` : T.stNone;
  $('stSetSize').textContent = st.count ? `${fmtSize(st.bytes)} · ${T.stSetInfo(st.count)}` : T.stNone;
  $('stLogSize').textContent = !m.stored ? T.logNoStore : lg.files ? `${fmtSize(lg.bytes)} · ${T.stLogInfo(lg.files, fmtSize(lg.session), lg.sid)}` : T.stNone;
  $('histBackup').hidden = !h.canBackup; $('histRestore').hidden = !h.canRestore; $('histClear').hidden = !h.canDelete;
  $('setBackup').hidden = !st.canBackup; $('setReset').hidden = !st.canDelete;
  $('logDownload').hidden = !lg.canBackup; $('logClear').hidden = !lg.canDelete;
  if (APP) { const l = APP.state.log || {}; $('stLogSize').textContent = fmtSize(l.bytes || 0); $('logDownload').hidden = false; $('logClear').hidden = true; $('logBrowse').hidden = true; }
  $('histNote').textContent = T.histNote(Math.round(HEADROOM_BYTES / 1048576));
}
const renderHistNote = renderStorage, renderLogNote = renderStorage;
// settings: a small .json out, checked before it goes back in; reset through a sheet; both reload the page
function backupSettings() {
  const snap = settingsSnapshot(settingsEntries());
  if (!Object.keys(snap).length) { toast(T.setNothing, 5000); return null; }
  const name = settingsFileName(dayKey(Date.now()));
  const text = JSON.stringify(settingsFile(snap, APP_VERSION, new Date().toISOString()), null, 1);
  log(`settings: backup ${name}: ${Object.keys(snap).length} values`);
  offerFile(name, utf8.encode(text), 'application/json');
  return { name, count: Object.keys(snap).length };
}
async function restoreSettings(text, from = 'file') {
  let obj = null; try { obj = JSON.parse(text); } catch { /* below */ }
  const plan = settingsRestorePlan(obj);
  if (!plan.ok) { toast(T.setBad, 8000); log(`settings: restore (${from}) refused: ${plan.why}`); return null; }
  try { for (const [k, v] of Object.entries(plan.apply)) localStorage.setItem(k, v); } catch (e) { log(`settings: restore failed: ${e.message}`); return null; }
  const n = Object.keys(plan.apply).length;
  log(`settings: restored ${n} values (${plan.skipped} skipped) - reloading`);
  if (APP) APP.pushSettings();
  toast(T.setRestored(n), 4000);
  if (!window.__batrayTest) setTimeout(() => location.reload(), 1500);
  return { restored: n, skipped: plan.skipped };
}
async function resetSettings() {
  const snap = settingsSnapshot(settingsEntries());
  try { for (const k of Object.keys(snap)) localStorage.removeItem(k); } catch { /* */ }
  log(`settings: reset ${Object.keys(snap).length} values - reloading`);
  if (APP) APP.pushSettings();
  toast(T.setReset, 4000);
  if (!window.__batrayTest) setTimeout(() => location.reload(), 1500);
  return Object.keys(snap).length;
}
// Browse: one engine for the three kinds of storage - the list comes from the store, the sheet shows it, Delete removes one
const browseS = { type: null, items: [], sizeText: '' };
async function browseData(type) {
  if (type === 'hist') {
    try { histS.days = await hist.days(); } catch (e) { if (isCorrupt(e)) await corruptDb(e, 'history read'); }
    // every other tab's store too (0.9.77, owner: "browse can list and delete for all"); one open in another tab cannot go
    const stores = await hist.stores().catch(() => []), live = await liveTabs();
    const others = storeRows({ stores, records: tabRecords(tabEntries()), live, own: TAB.id }).map((r) => ({ id: `store:${r.id}`, name: storeLabel(r), bytes: r.bytes, del: !r.inUse }));
    return browseItems('hist', { days: histS.days, today: histS.day, others });
  }
  if (type === 'set') return browseItems('set', { snapshot: settingsSnapshot(settingsEntries()) });
  const all = await hist.logList(true).catch(() => null), live = await liveTabs();
  if (all) logS.files = all.filter((f) => f.store === TAB.id);
  return browseItems('log', { files: all || logS.files.map((f) => ({ ...f, store: TAB.id })), current: logS.file, own: TAB.id, live });
}
/** One line for another tab's store in Browse: whose it is and whether it is open. */
function storeLabel(r) {
  const who = r.legacy ? T.storeLegacy : r.role === 'reader' ? T.storeReader(r.channel) : r.role === 'viewer' ? T.storeViewer(r.channel || (r.room ? r.room.slice(0, 6) : '')) : T.storeUnknown(r.id);
  return `${who} - ${r.inUse ? T.storeOpen : r.at ? T.storeClosed(fmtWhen(r.at)) : T.storeClosedNoDate}`;
}
async function refreshBrowse() {
  const items = await browseData(browseS.type);
  browseS.items = items.map((i) => ({ ...i, sizeText: fmtSize(i.bytes) })); browseS.sizeText = fmtSize(items.reduce((a, i) => a + i.bytes, 0));
}
async function openBrowse(type) {
  browseS.type = type; await refreshBrowse();
  log(`browse: ${type} (${browseS.items.length} items)`);
  await openSheet('browse');
  // eslint-disable-next-line house/ui-after-await -- the sheet has closed; the Storage box shows what is stored now
  renderStorage();
}
async function browseDelete(id) {
  const t = browseS.type;
  if (t === 'hist' && id.startsWith('store:')) { const sid = id.slice(6); await hist.dropStore(sid); forgetTab(sid); log(`tab: deleted the store of tab ${sid}`); }
  else if (t === 'hist') { await flushHistory(); await hist.remove(id); histMem.series = null; if (viewer) { const m = loadDone(); delete m[id]; saveDone(m); } if (id === histS.day) { histS.todayRows = 0; if (viewer) histS.nextId = 1; histS.contig = 0; histS.gap = null; histMem.pending.delete(id); } }
  else if (t === 'set') { try { localStorage.removeItem(id); } catch { /* */ } }
  else {
    const cut = id.indexOf('/'), store = cut > 0 ? id.slice(0, cut) : TAB.id, name = cut > 0 ? id.slice(cut + 1) : id;
    if (store === TAB.id && name === logS.file) { logS.pending = []; logS.pendBytes = 0; logS.file = null; logS.fileBytes = 0; }
    await hist.logRemove(name, store === TAB.id ? null : store);
  }
  log(`browse: deleted ${t} ${id}`);
  if (t === 'hist') cutStale();                                          // after the file is gone
  // eslint-disable-next-line house/ui-after-await -- updateSheet() re-checks that the open sheet is still the browse sheet
  await refreshBrowse(); updateSheet('browse'); renderStorage();
  if (t === 'hist' && active) renderTrend(active);
}
$('histBrowse').addEventListener('click', () => openBrowse('hist'));
$('setBrowse').addEventListener('click', () => openBrowse('set'));
$('logBrowse').addEventListener('click', () => openBrowse('log'));
$('setBackup').addEventListener('click', () => backupSettings());
$('setRestore').addEventListener('click', () => $('setFile').click());
onTap($('setFile'), 'settings restore', restoreSettingsFile, 'change');
async function restoreSettingsFile() { const f = $('setFile').files[0]; $('setFile').value = ''; if (!f) return; if (f.size > 1048576) { toast(T.setBad, 6000); return; } try { await restoreSettings(await f.text(), f.name); } catch (e) { log(`settings: restore failed: ${e.message}`); } }
onTap($('setReset'), 'settings reset', askResetSettings);
async function askResetSettings() { const a = await openSheet('resetSettings'); log(`settings: reset -> ${a}`); if (a === 'ok') await resetSettings(); }
// past days for the 7 d / all ranges: read once, thinned to a row a minute, cached per day
/** How much of the active pack is stored in the last 24 h (for the "collecting" bar): asked of the store every
 *  5 s while the card waits, plus what is still queued. */
function refreshSpan(p) {
  const now = Date.now(); if (now - histMem.spanAt < 5000 || !p) return; histMem.spanAt = now;
  void readSpan(p.stored, now - 86400e3, p.demo ? ['demo'] : daysInRange(now - 86400e3, now));   // the window's two UTC days, not every stored file every 5 s (long-run review round 3)
}
async function readSpan(label, from, days) {
  try { const r = await hist.span(label, from, days); histS.spanFirst = r.first; histS.spanLast = r.last; }
  catch (e) { if (isCorrupt(e)) await corruptDb(e, 'history read'); }
}
function spanForWait(p) {
  let first = histS.spanFirst, last = histS.spanLast;
  for (const rows of histMem.pending.values()) for (const r of rows) if (r.p === p.stored) { if (first === null || r.t < first) first = r.t; if (last === null || r.t > last) last = r.t; }
  return first === null || last === null ? 0 : last - first;
}
// while the history has too little to draw, say so with a bar instead of a blank History tab (owner, 2026-09-20)
function renderTrendWait(p) {
  if (histOff()) { $('trendWait').hidden = true; $('trendCard').hidden = false; renderHistOff(); return { ready: true, pct: 100 }; }   // the card shows the reason and the settings, greyed
  const pr = trendProgress(p ? spanForWait(p) : 0, !!(p && p.data));
  const w = $('trendWait'); w.hidden = pr.ready;
  if (pr.ready) return pr;
  refreshSpan(p);
  $('trendWaitTxt').textContent = pr.waiting ? T.trendWaitNone : T.trendWait(pr.haveS, pr.needS);
  $('trendWaitBar').style.width = `${pr.pct}%`;
  return pr;
}
let trendRaf = 0;
function renderTrend(p) {
  const card = $('trendCard');
  if (!renderTrendWait(p).ready) { card.hidden = true; return; }
  card.hidden = false;
  if (histOff()) return;                                               // nothing kept: no query, the card shows why
  scheduleDraw(false);
}
function scheduleDraw(force) { if (!trendRaf) trendRaf = requestAnimationFrame(() => { trendRaf = 0; if (active) void drawHistory(active, force); }); }
/** The trend is one bucket query for the window (never rows in memory): after each flush while live, at once on
 *  a range change; a reading in between does not touch the store. */
async function drawHistory(p, force = false) {
  const now = Date.now();
  if (histMem.drawing) { histMem.redraw = histMem.redraw || force; return; }
  if (!force && histMem.series && now - histMem.drawAt < trendRefreshMs(histMem.series.stepMs)) return;
  if (!force && histMem.failAt && now - histMem.failAt < 30000) return;   // a query that failed is not re-run on every frame (2-3 a second fed the timeouts)
  histMem.drawing = true;
  try {
    const first = histS.days[0] ? dayStartMs(histS.days[0].day) : null;
    const { from, to } = chartRange(histS.range, now, first);
    const stepMs = bucketStep(from, to);
    const q = await hist.query({ p: p.stored, from, to, stepMs, days: daysFor(p, from, to) });
    histMem.series = { s: seriesFromBuckets(q.parts), energy: q.energy, from, to, stepMs }; histMem.drawAt = Date.now(); histMem.failAt = 0;
    if (q.first !== null) { histS.spanFirst = q.first; histS.spanLast = q.last; }
    // eslint-disable-next-line house/ui-after-await -- drawHistory is single-flight (histMem.drawing); a range change meanwhile sets histMem.redraw and is drawn right after
    paintHistory();
  } catch (e) { histMem.failAt = Date.now(); if (isCorrupt(e)) await corruptDb(e, 'history read'); /* else the store logged it */ }
  finally { histMem.drawing = false; }
  if (histMem.redraw) { histMem.redraw = false; scheduleDraw(true); }
}
function paintHistory() {
  const s = histMem.series; if (!s || !active) return;
  $('trendEnergy').textContent = T.trendEnergy(fmtSpan((s.to - s.from) / 3600000), fmtWh(s.energy.charged), fmtWh(s.energy.discharged));
  const el = $('trend'), width = Math.max(200, el.clientWidth || el.parentElement.clientWidth);
  const key = histS.params.join(',');
  if (histMem.plot && histMem.plotParams !== key) { histMem.plot.destroy(); histMem.plot = null; }   // a different set of lines = a new chart (axes and scales are built from it)
  if (!histMem.plot) { histMem.plot = makeChart(el, width, histS.params, PARAMS, { getCutoff: () => cutLine(active), onCursor: (idx) => { histMem.cursorIdx = idx; renderParamChips(); } }); histMem.plotParams = key; }
  drawChart(histMem.plot, s.s, histS.params, PARAMS, s.from, s.to, width);
  renderHistNote(); renderParamChips();
  document.querySelectorAll('#histRanges button').forEach((b) => b.classList.toggle('on', b.dataset.range === histS.range));
}
/** The line chips under the range row: one per reading, the chosen ones lit in their line's colour, each showing the
 *  value under the pointer or the newest one. Built once from T (applyLang rebuilds), values refreshed on each draw. */
function buildParamChips() {
  const row = $('histParams'); row.textContent = '';
  for (const key of PARAM_KEYS) {
    const b = document.createElement('button'); b.type = 'button'; b.dataset.param = key; b.style.setProperty('--line', PARAMS[key].color);
    const dot = document.createElement('span'); dot.className = 'dot'; const lbl = document.createElement('span'); lbl.className = 'lbl'; lbl.textContent = T.param[key]; const val = document.createElement('span'); val.className = 'val';
    b.append(dot, lbl, val); row.append(b);
  }
  renderParamChips();
}
function renderParamChips() {
  const chips = paramChips(histMem.series ? histMem.series.s : null, histS.params, histMem.cursorIdx);
  for (const c of chips) { const b = document.querySelector(`#histParams button[data-param="${c.key}"]`); if (!b) continue; b.classList.toggle('on', c.on); b.setAttribute('aria-pressed', String(c.on)); b.querySelector('.val').textContent = c.text; }
}
try { histS.params = parseParams(localStorage.getItem('batray_hist_params')); } catch { /* default */ }
$('histParams').addEventListener('click', (e) => {
  const b = e.target.closest('button[data-param]'); if (!b) return;
  const d = paramTap(histS.params, b.dataset.param);
  log(`history: line ${b.dataset.param} -> ${d.action} [${d.params.join(',')}]`);
  if (d.action === 'full') { toast(T.histMax4, 4000); return; }
  if (d.action === 'last') { toast(T.histMin1, 4000); return; }
  histS.params = d.params; try { localStorage.setItem('batray_hist_params', JSON.stringify(d.params)); } catch {}
  if (histMem.series) paintHistory(); else renderParamChips();
});
try { const r = localStorage.getItem('batray_hist_range'); if (r && RANGES[r] !== undefined) histS.range = r; } catch {}
$('histRanges').addEventListener('click', (e) => {
  const b = e.target.closest('button[data-range]'); if (!b) return;
  histS.range = b.dataset.range; try { localStorage.setItem('batray_hist_range', histS.range); } catch {}
  log(`history: range ${histS.range}`); if (active) scheduleDraw(true);
});
onTap($('histClear'), 'clear history', askClearHistory);
/** Test hook: an empty store numbered from 1, as on a new device (Clear itself keeps the reader's ids, round 7). */
async function freshHistory() { await clearHistory(); try { localStorage.removeItem(tk('ids')); } catch { /* no storage */ } histS.nextId = 1; saveDone({}); }
async function askClearHistory() { const a = await openSheet('clearHist'); log(`history: clear -> ${a}`); if (a === 'ok') await clearHistory(); }
window.addEventListener('resize', () => { if (active && active.data) paintHistory(); });

function render(d, relabelOnly = false) {
  if (!relabelOnly) {
    els.empty.hidden = true; els.readouts.hidden = false;
    document.body.classList.remove('offline', 'loading');
  }
  renderFlow(d);
  renderEta(active, d); renderStrip(d); renderCellsStat(d); renderTrend(active);
  const charging = d.current > 0.05, discharging = d.current < -0.05;
  const flowTxt = charging ? T.charging : discharging ? T.discharging : T.idle;
  const src = d.layoutSource === 'firmware' ? T.srcFw : d.layoutSource === 'float-cells' ? T.srcFloat : T.srcSum;
  els.layout.innerHTML = d.confident
    ? T.layoutOk(d.variant, src, d.variant === 'JK04' ? '' : T.layoutAgree(fmt(d.agreement, 3, ' V')))
    : T.layoutBad(d.variant, fmt(d.agreement, 3, ' V'));
  renderCells(d.cells);
  const R = T.r;
  const t = (v) => (v === null || v === undefined ? '-' : fmt(v, 1, ' °C'));
  const onoff = (b) => (b === undefined ? '-' : b ? R.on : R.off);
  const info = active && active.info;
  const pb14 = !!(info && info.swMajor >= 14);
  const rows = [
    // the headline numbers again, as plain rows: the flow box above is for
    // glancing, this grid is where the exact values live (no big duplicate cards)
    [T.packV, fmt(d.packV, 2, ' V')], [T.cellSumK, `${fmt(d.cellSum, 2, ' V')} · ${d.cells.length}${d.maskCells !== null && d.maskCells !== d.cells.length ? T.maskSays(d.maskCells) : ''}`],
    [T.soc, d.soc === null || d.soc === undefined ? '-' : `${d.soc} %`],
    [T.current, `${fmt(Math.abs(d.current), 2, ' A')} ${flowTxt}`], [T.power, `${fmt(Math.abs(d.power), 0, ' W')} ${flowTxt}`],
    [R.cellMin, fmt(d.cellMin, 3, ' V')], [R.cellMax, fmt(d.cellMax, 3, ' V')], [R.cellDelta, fmt(d.cellDelta, 3, ' V')],
    [R.balance, d.balanceA === null ? '-' : `${fmt(d.balanceA, 3, ' A')}${d.balancing ? d.balancing === 2 ? R.balDis : R.balChg : ''}`],
    [R.remaining, fmt(d.remainAh, 1, ' Ah')], [R.fullCap, fmt(d.nominalAh, 1, ' Ah')],
    [R.cycles, d.cycles === undefined ? '-' : `${d.cycles}`], [R.cycleCap, fmt(d.cycleAh, 0, ' Ah')],
    [R.soh, d.soh === undefined ? '-' : `${d.soh} %`], [R.runtime, fmtRuntime(d.runtimeS)],
    [R.mosTemp, t(d.tempMos)], [R.temp(1), t(d.temp1)], [R.temp(2), t(d.temp2)],
    ...(pb14 && d.temp3 !== null && d.temp3 !== undefined ? [[R.temp(3), t(d.temp3)]] : []),
    ...(pb14 && d.temp4 !== null && d.temp4 !== undefined ? [[R.temp(4), t(d.temp4)]] : []),
    ...(pb14 && d.temp5 !== null && d.temp5 !== undefined ? [[R.temp(5), t(d.temp5)]] : []),
    [R.chgMos, onoff(d.chgMos)], [R.dsgMos, onoff(d.dsgMos)],
    ...(d.heating ? [[R.heating, `${R.on}${d.heatingA ? ` ${fmt(d.heatingA, 2, ' A')}` : ''}`]] : []),
    ...(d.chargeStatus !== null && d.chargeStatus !== undefined && d.variant === 'JK02_32S' && (info ? info.swMajor >= 15 : false)
      ? [[R.chargeStage, `${T.stage[d.chargeStatus] || d.chargeStatus}${d.chargeStatusS ? ` (${d.chargeStatusS} s)` : ''}`]] : []),
    [R.errors, d.errors ? `0x${d.errors.toString(16)} ${errorLabels(d.errors).join(', ')}` : R.none],
  ];
  els.secondary.innerHTML = kv(rows);
}
function renderDevice(i) { els.device.textContent = T.device(i, fmtRuntime(i.uptimeS)); els.device.hidden = false; }
function renderSettings(s) {
  const R = T.r; const onoff = (b) => (b ? R.on : R.off);
  els.settings.innerHTML = kv([
    [R.cellsCfg, `${s.cellCount}`], [R.capSet, fmt(s.capacityAh, 1, ' Ah')],
    [R.ovp, `${fmt(s.cellOvp, 3, ' V')} / ${fmt(s.cellOvpr, 3, ' V')}`], [R.uvp, `${fmt(s.cellUvp, 3, ' V')} / ${fmt(s.cellUvpr, 3, ' V')}`],
    [R.maxI, `${fmt(s.maxChargeA, 0, ' A')} / ${fmt(s.maxDischargeA, 0, ' A')}`], [R.balStart, `${fmt(s.balanceStartV, 3, ' V')} / ${fmt(s.balanceTriggerV, 3, ' V')}`],
    [R.maxBal, fmt(s.maxBalanceA, 2, ' A')], [R.chgOtp, `${fmt(s.chargeOtp, 0, ' °C')} / ${fmt(s.chargeUtp, 0, ' °C')}`],
    [R.dsgOtp, fmt(s.dischargeOtp, 0, ' °C')], [R.mosOtp, fmt(s.mosOtp, 0, ' °C')], [R.powerOff, fmt(s.powerOffV, 2, ' V')],
    [R.chgSw, onoff(s.chargeSwitch)], [R.dsgSw, onoff(s.dischargeSwitch)], [R.balSw, onoff(s.balanceSwitch)],
  ]);
  els.settingsCard.hidden = false;
}
// A burst of frames (a resumed tab flushing, or a fast unit) paints once.
let renderQueued = null, packBarQueued = false;
function scheduleRender(p) {
  renderQueued = p;
  if (scheduleRender.pending) return;
  scheduleRender.pending = true;
  requestAnimationFrame(() => {
    scheduleRender.pending = false;
    const q = renderQueued; renderQueued = null;
    if (q && q.isActive && q.data) render(q.data);
  });
}
function schedulePackBar() {
  if (packBarQueued) return;
  packBarQueued = true;
  requestAnimationFrame(() => { packBarQueued = false; renderPackBar(); });
}

document.addEventListener('visibilitychange', () => {
  if (document.visibilityState !== 'visible') return;
  if (viewer) viewer.nudge();
  if (publisher) publisher.nudge();
});

// The stamp lines under "updated" must end before the battery body: a phone's monospace font can be wider than the one the layout was
// measured with (owner's screenshot 2026-10-05: the stamp ran into the battery's side), so a line longer than the room
// is squeezed to fit (textLength), never drawn over the picture. 'updated' itself sits above the body. The time-to-go
// line uses the same rule with its own room.
function fitCorner(el, force = false, max = updMax) {
  const text = el.textContent;
  if (!force && el.dataset.fit === text) return;
  el.dataset.fit = text;
  el.removeAttribute('textLength'); el.removeAttribute('lengthAdjust');
  const len = text ? el.getComputedTextLength() : 0;
  if (text && len === 0) delete el.dataset.fit;                      // not laid out yet (hidden card): measure again next time
  if (len > max) { el.setAttribute('textLength', String(max)); el.setAttribute('lengthAdjust', 'spacingAndGlyphs'); }
}
function tickAge() {
  if ($('trendCard').hidden) renderTrendWait(active);       // the bar moves every second, not only per reading
  const a = ageLabel(active && active.lastFrameAt ? Math.round((Date.now() - active.lastFrameAt) / 1000) : null, T);
  els.updated.textContent = a.text;
  els.updated.setAttribute('fill', a.stale ? '#ffd24a' : '#6f8aa6');
  const lines = active ? stampLines({ readerAt: active.readerAt, localAt: active.localAt, viewer: !!active.remote }, T) : [];
  $('updR').textContent = lines[0] || ''; $('updL').textContent = lines[1] || '';
  if (viewMode) renderReaderOff(); else renderSetupWarn();
  renderLinkWarn();
  if (viewMode && active && active.remote && remoteState(active) === 'stream') { setRemoteStatus(active); refreshCard(); }   // the reconnect percentage moves
  fitCorner($('updR')); fitCorner($('updL'));
}
void every(1000, tickAge, { onError: jobError('age tick') });

// ---- DEMO: a pack fed by synthetic frames, labelled everywhere ----
function stopDemo() {
  const p = [...packs.values()].find((x) => x.demo);
  if (!p) return;
  p.demo.stop(); p.demo = null;
  removePack(p);
  log('demo stopped');
  setStatus(() => T.demoStopped);
  syncWake();
}
function runDemo() {
  if ([...packs.values()].some((x) => x.demo)) return;
  const p = new Pack(`demo-${++packSeq}`, 'DEMO');
  p.plog('demo started: simulated 16-cell pack, frames are generated, not received');
  p.demo = startDemo((chunk) => p.bms._onNotify(chunk));
  addPack(p); setActive(p);
  syncWake();
}
$('stopDemo').addEventListener('click', stopDemo);
els.demoBtn.addEventListener('click', runDemo);
$('demoAgain').addEventListener('click', runDemo);

// ---- BLE connection shell (0.9.83): each pack's connection is ONE loop in conn.js (the phase is where it is; it is
// the only writer of p.cs). The app tells it what the person tapped (p.conn.tell) and paints what it reports through
// these hooks; nothing here starts a timer or changes the state. ----
function connHooks(p) {
  return {
    log: (m) => p.plog(m),
    autoRe: () => $('autoRe').checked,
    device: () => p.device,
    changed: () => connChanged(p),
    choose: (signal) => runChooser(p, signal),
    fresh: (d) => freshHandle(d),
    attempt: () => showAttempt(p),
    connected: (dev) => onConnected(p, dev),
    failed: (msg, origin) => onConnFailed(p, msg, origin),
    stalled: (ageS) => onStalled(p, ageS),
    down: (stalled, ageS, how, rxAt) => onLinkDown(p, stalled, ageS, how, rxAt),
    stuck: () => onStuck(p),
  };
}
/** The loop changed its state: the card, the button, the pack chip and the wake lock follow it. */
function connChanged(p) {
  const ph = p.cs.phase;
  if (ph === 'countdown') p.countThunk = () => T.reIn(p.label, p.cs.count);
  else if (ph === 'connecting') showAttempt(p);
  else if (ph !== 'stuck') p.countThunk = null;
  $('connectBig').disabled = [...packs.values()].some((x) => x.cs.phase === 'connecting');
  if (p.isActive) refreshCard();
  renderPackBar(); syncWake();
}
function showAttempt(p) {
  const name = p.device ? (p.device.name || p.device.id) : p.label;
  const txt = () => (p.cs.attempt > 1 ? T.connectingRetry(name, p.cs.left, p.cs.attempt, CONNECT_TRIES) : T.connectingTo(name, p.cs.left));
  if (p.isActive) setStatus(txt);
  p.countThunk = txt;
}
function onConnected(p, dev) {
  p.device = dev; p.frames = 0;
  p.plog(`gatt connected: ${p.label} id=${String(dev.id || '').slice(0, 10)}…`);
  if (dev.id) intentNote('connected', { id: dev.id, name: p.label });
  p.loadThunk = () => T.loading(p.label);
  if (p.isActive) { setStatus(() => T.connectedTo(p.label), 'good'); $('oneApp').hidden = false; $('btNote').hidden = false; showFrontNote(true); }
  // Auto-reconnect no longer waits for an adapter-state probe (which this
  // Chrome lacks): the user is told once to keep Bluetooth on instead.
  if (!btWarned) { btWarned = true; toast(`${T.frontToast} ${T.btKeepOn}`, 15000); }
}
// Android's BLE stack often refuses the first GATT connect outright ("Connection attempt failed", status 133) and
// accepts the next one a second later - seen live 2026-09-18: three taps, third one worked. The loop makes up to
// CONNECT_TRIES attempts per tap; this says when a round has failed for good.
function onConnFailed(p, msg, origin) {
  if (p.isActive) setStatus(() => T.disconnectedFromWhy(p.label, msg), 'bad');
  if (!cancelledError(msg) && origin !== 'chooser') { linkEvent(p.lq, 'fails', performance.now()); renderLinkWarn(); }   // a failed reconnect round
  if (!cancelledError(msg)) toast((origin === 'chooser' ? T.couldNot(msg) : T.reFailed(msg)) + T.oneAppToast, 9000);
  p.offlineThunk = () => T.offlineDrop(p.label);
}
// A JK BMS streams cell frames 2-3 times a second, so silence means the link is gone even while Chrome still reports
// the GATT connection up (an hour with the phone locked: "connected", an hour of queued readings replayed, then a
// disconnect two minutes later). The loop that serves the link checks it; this only says so.
function onStalled(p, ageS) {
  p.plog(`no data for ${ageS} s (watchdog) - dropping the link and reconnecting`);
  if (p.isActive) setStatus(() => T.stalled(p.label, ageS), 'bad');
}
function onLinkDown(p, stalled, ageS, how, rxAt) {
  const ctx = dropContext({ how, now: Date.now(), connectedAt: p.cs.connectedAt, frames: p.frames, lastFrameAt: p.lastFrameAt, lastRxAt: rxAt ?? null, data: p.data });
  if (ctx) { p.plog(ctx); linkEvent(p.lq, 'drops', performance.now()); renderLinkWarn(); }   // a drop counts for the link quality line
  p.offlineThunk = () => T.offlineDrop(p.label);
  // a link that went quiet says so, instead of a bare "disconnected"
  if (p.isActive) { setStatus(() => (stalled ? T.stalled(p.label, ageS) : T.disconnectedFrom(p.label)), 'bad'); $('oneApp').hidden = true; $('btNote').hidden = true; showFrontNote(false); }
}
function onStuck(p) {                                                // only closing Chrome completely clears it: say so
  p.countThunk = null; p.offlineThunk = () => T.btStuckShort;
  if (p.isActive) setStatus(() => T.btStuckShort, 'bad');
  void openSheet('btStuck');
}
/** The browser's picker, for the loop's choosing phase: the device, or null (cancelled, refused, already a pack). */
async function runChooser(p, signal) {
  setStatus(() => T.choosing);
  try {
    const device = await p.bms.requestDevice();
    signal.throwIfAborted();
    log(`chooser: picked "${device.name || '(no name)'}" id=${String(device.id || '').slice(0, 10)}…`);
    const dup = [...packs.values()].find((x) => x !== p && x.device && x.device.id === device.id);
    if (dup) { toast(T.alreadyAdded(device.name || device.id)); setActive(dup); if (p.fresh) p.conn.stop(); return null; }
    p.device = device;
    if (p.fresh) { p.fresh = false; p.id = `bt-${device.id}`; addPack(p); setActive(p); }
    rememberDevice(device);
    return device;
  } catch (err) {
    if (isAbort(err)) throw err;
    setStatus(err.message, 'bad');
    log(`connect failed: ${err.message}`);
    if (!/cancelled/i.test(err.message)) toast(T.couldNot(err.message) + T.oneAppToast);
    if (p.fresh) p.conn.stop();                                       // a new pack that never got a device goes with its loop
    return null;
  }
}
// getDevices() with a deadline (review round 1: one that never answers held the whole resume, the share included;
// conn.js gives the same call 2 s). null = no getDevices in this Chrome, or no answer in time.
const GET_DEVICES_MS = 2000;
async function listDevices() { try { return await navigator.bluetooth.getDevices(); } catch { return []; } }
async function devicesWithin(ms = GET_DEVICES_MS) {
  if (!navigator.bluetooth || typeof navigator.bluetooth.getDevices !== 'function') return null;
  const r = await select(null, { list: () => listDevices(), late: (s) => sleep(ms, s) });
  if (r.key === 'late') { log(`bluetooth: getDevices() gave no answer in ${ms} ms - going on without it`); return null; }
  return r.value;
}
async function freshHandle(device) {
  const list = await devicesWithin();                                // not supported, denied or no answer: keep the old handle
  const same = list ? list.find((d) => d.id === device.id) : null;
  return same || device;
}
if (navigator.bluetooth && navigator.bluetooth.addEventListener) {
  navigator.bluetooth.addEventListener('availabilitychanged', (e) => {
    log(`bluetooth adapter ${e.value ? 'available' : 'unavailable'}`);
    if (!e.value) setStatus(() => T.btOff, 'bad');
    else for (const p of packs.values()) if (p.conn && p.conn.running) p.conn.tell('adapter');
  });
}
// ---- the browser gate (owner ask 2026-10-05, after a reader on Chrome 96 ran with no stored history or log and died
// unseen): at a connect tap (reader) and before the live view opens (viewer), a browser that cannot do the job is
// told why and where to update for its platform. compat-logic.js decides; this probes the page and shows the sheet. ----
function compatFeatures() {
  return {
    secure: !!window.isSecureContext, bluetooth: !!(navigator.bluetooth && typeof navigator.bluetooth.requestDevice === 'function'),
    websocket: typeof WebSocket === 'function', subtle: !!(window.crypto && crypto.subtle), worker: typeof Worker === 'function',
    opfs: !!(navigator.storage && typeof navigator.storage.getDirectory === 'function'),
    compression: typeof CompressionStream === 'function' && typeof DecompressionStream === 'function',
  };
}
const browserInfo = detectBrowser({ ua: navigator.userAgent, uaPlatform: navigator.userAgentData ? navigator.userAgentData.platform : '', brave: !!navigator.brave, touchPoints: navigator.maxTouchPoints || 0 });
let compatS = null;                                                  // the failed check the 'compat' sheet explains
const compatAccepted = new Set();                                    // roles the user chose to try anyway, this page load
/** true = go on: the check passed, or the user tapped "Connect anyway" / "Open anyway" (asked once per role per load). */
async function compatGate(role) {
  if (APP) return true;
  const check = compatCheck(role, browserInfo, compatFeatures());
  if (check.ok || compatAccepted.has(role)) return true;
  compatS = { role, browser: browserInfo, check, help: updateHelp(browserInfo, check) };
  log(compatLogLine(role, browserInfo, check));
  const a = await openSheet('compat');
  if (a === 'update' && compatS.help.url) { log(`compat: opening ${compatS.help.url}`); window.open(compatS.help.url, '_blank', 'noopener'); }
  const go = a === 'anyway' && canTryAnyway(check);
  log(`compat: ${role} ${go ? 'going on anyway (the user chose to)' : `stopped (${a || 'closed'})`}`);
  if (go) compatAccepted.add(role);
  return go;
}
// ---- the reader's status (0.9.71, status-logic.js): every minute, on a change that matters, and as last words when
// the page is hidden, frozen or unloaded. It goes to the viewers encrypted (the room keeps the newest), into the log
// when it changes, and into the last-run record for the next start.
const statusS = { last: null, sent: null, sentAt: 0, logged: null, loggedAt: 0, prevRun: null };
const qualityOf = (p) => p.counts || linkQuality(p.lq, performance.now());   // the app's service counts its own
function readerPacks() {
  return [...packs.values()].filter((p) => !p.remote && !p.demo).map((p) => { const q = qualityOf(p), d = p.data; return core('status_pack', { name: p.label, connected: p.connected, at: p.lastFrameAt, d: d && { soc: d.soc, packV: d.packV, current: d.current }, drops: q.drops, fails: q.fails }); });
}
function statusNow(why) {
  const ls = logSummary(logS.files), c = navigator.connection || {};
  return statusSnapshot({
    why, now: Date.now(), startedAt, ver: APP_VERSION, sid: logS.sid, visible: document.visibilityState === 'visible', batt: battNow, mem: memModel(),
    usage: histS.usage, quota: histS.quota, hist: { backend: histS.backend, days: histS.days.length, rows: histS.todayRows, pend: pendingRows(), fails: (hist.stats.fails || 0) + (hist.stats.timeouts || 0) },
    log: { on: logS.on, files: ls.files, bytes: ls.bytes }, browser: { name: browserInfo.name, version: fmtVersion(browserInfo.version), os: browserInfo.os },
    missing: compatCheck('reader', browserInfo, compatFeatures()).missing, wake: !!wakeS.held, net: { online: navigator.onLine, type: c.type || c.effectiveType || '' },
    packs: readerPacks(), prev: statusS.prevRun, sharing: !!publisher, setup: checklistSummary(setupCheck()), tone: toneNow(),
  });
}
/** Build the status; log it when it changed (or as last words, or every 10 min); send it while sharing when due. */
function statusTick(why = 'tick') {
  if (viewMode || APP) return;                                         // the app's service sends its own
  const s = statusNow(why); statusS.last = s;
  if (why !== 'tick' || statusChanged(statusS.logged, s) || s.t - statusS.loggedAt >= 600000) { statusS.logged = s; statusS.loggedAt = s.t; log(`status: ${statusLine(s)}`); }
  if (!publisher) return;
  if (why !== 'freeze') void publisher.prepareLastWords(envelope('status', { id: '*', name: '*' }, { ...s, why: 'freeze' }));   // what suspend() sends at a freeze
  if (!statusDue({ lastSentAt: statusS.sentAt, now: s.t, changed: statusChanged(statusS.sent, s), why })) return;
  statusS.sent = s; statusS.sentAt = s.t;
  void publisher.publish(envelope('status', { id: '*', name: '*' }, s));
}
// last words: the socket is still open when the page goes to the background or freezes; pagehide is best effort
document.addEventListener('visibilitychange', () => statusTick(document.visibilityState === 'hidden' ? 'hidden' : 'visible'));
// Chrome Android freezes a hidden page about a minute after it is hidden and keeps it frozen until someone brings it
// back (review round 1: 1.7 h to 22 h in the logs). A frozen page cannot read or send, so it lets go of both links at
// once instead of holding them for hours: the share socket closes with 4004 'frozen' (the relay records the end, viewers
// say so, the "reader stopped" push can fire) and each Bluetooth link is voided and closed (the BMS's one slot is free,
// and the phone's stack stops queueing notifications for a page that cannot take them). Both loops reconnect on resume.
// Synchronous: nothing awaited here runs before the freeze.
function freezeLinks() {
  if (publisher) { log('freeze: closing the share socket (4004 frozen); it reopens on resume'); publisher.suspend(); }
  if (viewer) { log('freeze: leaving the room (4004 frozen); it comes back on resume'); viewer.suspend(); }
  for (const p of packs.values()) if (p.conn && p.bms && !p.native && p.cs.phase === 'connected') p.bms.drop('the page is being frozen; it reconnects after the resume');
}
// ---- the reader in the background (owner's reader 2026-11-29: a search tab came to the front, Chrome froze BatRay
// 60 s later and the readings stopped for the night). The service worker shows "BatRay is in the background - tap to
// bring it back" 2 s after the hide unless the page came back or was closed; at the freeze it says the readings
// stopped; a tap brings this very tab to the front. A reader page that starts in front clears what an earlier
// document left (a discarded tab, a reload). ----
const awayS = { sw: null, since: null, test: new URLSearchParams(location.search).has('test') };   // the worker holding the notification; when this page went hidden; test pages skip the worker's visibility check
function showFrontNote(on) {
  if (APP) on = false;                              // the readings go on without the page
  // the in-front rule, plus why no notification would come when notifications are off
  $('frontNote').hidden = !on;
  $('frontNotif').hidden = !(on && typeof Notification !== 'undefined' && Notification.permission !== 'granted');
  renderTone();                                     // and whether the quiet tone is off or waiting for a tap
}
async function awayHidden() {
  if (APP) return;
  const { reading, reconnecting } = ownPacks();     // reconnecting: countdown / connecting / choosing - frozen mid-reconnect all the same
  let sw = null;
  try { const r = 'serviceWorker' in navigator ? await navigator.serviceWorker.getRegistration('/batray/') : null; sw = r && r.active ? r.active : null; } catch { /* none */ }
  if (document.visibilityState !== 'hidden') return;                                  // back already
  const d = awayDecision({ viewer: !!viewMode, reading, reconnecting, sharing: !!publisher, permission: typeof Notification === 'undefined' ? 'none' : Notification.permission, sw: !!sw });
  if (!d.notify) { log(`away: in the background (${d.why}) - no notification`); return; }
  awayS.sw = sw; awayS.since = Date.now();
  const quiet = tonePlaying();                       // the tone should keep it from being frozen: say so, and the freeze notice tells if not
  sw.postMessage({ type: 'reader-hidden', waitMs: AWAY_WAIT_MS, title: quiet ? T.awayToneTitle : T.awayTitle, body: quiet ? T.awayToneBody : T.awayBody, test: awayS.test });
  log(`away: in the background while ${d.why} - a notification in ${AWAY_WAIT_MS / 1000} s unless the page comes back`);
}
function awayFrozen() {                       // synchronous: the page stops right after this event
  if (!awayS.sw || awayS.since === null) return;
  awayS.sw.postMessage({ type: 'reader-frozen', title: T.awayFrozenTitle, body: T.awayFrozenBody, test: awayS.test });
}
function awayVisible() {
  if (awayS.since === null) return;
  log(`away: back after ${Math.round((Date.now() - awayS.since) / 1000)} s`);
  if (awayS.sw) awayS.sw.postMessage({ type: 'reader-visible' });
  awayS.since = null; awayS.sw = null;
}
async function awayStartClear() {               // a reader opened in front: the notices of an earlier document are stale
  if (viewMode || document.visibilityState !== 'visible' || !('serviceWorker' in navigator)) return;
  let sw = null;
  try { const r = await navigator.serviceWorker.getRegistration('/batray/'); sw = r && r.active ? r.active : null; } catch { /* none */ }
  if (sw) sw.postMessage({ type: 'reader-visible' });
}
document.addEventListener('visibilitychange', () => { if (document.visibilityState === 'hidden') void awayHidden(); else awayVisible(); });
document.addEventListener('freeze', () => { awayFrozen(); statusTick('freeze'); freezeLinks(); });
document.addEventListener('resume', () => { statusTick('resume'); if (publisher) publisher.nudge(); if (viewer) viewer.nudge(); });
window.addEventListener('pagehide', () => statusTick('pagehide'));

// ---- resume after a reopen (0.9.72, resume-logic.js): the intent is what the person last asked for; a reopened reader
// counts down RESUME_S, then shares again and reconnects what Chrome still allows without a tap.
let intentNow = (() => { try { return parseIntent(localStorage.getItem(tk('resume'))); } catch { return parseIntent(null); } })();
function intentNote(ev, inp = {}) {
  if (viewMode || APP) return;
  intentNow = intentEvent(intentNow, ev, { ...inp, stableIds: !!(navigator.bluetooth && typeof navigator.bluetooth.getDevices === 'function') });
  try { localStorage.setItem(tk('resume'), JSON.stringify(intentNow)); } catch { /* no storage */ }
  log(`resume intent: ${ev}${inp.name ? ` ${inp.name}` : ''} -> share ${intentNow.share ? 'on' : 'off'}, packs ${intentNow.packs.map((x) => x.name || x.id).join(', ') || 'none'}`);
}
const resumeOn = () => { try { return localStorage.getItem(RESUME_ON_KEY) !== '0'; } catch { return true; } };
const resumeS = { plan: null, left: 0 };
/** A sheet's answer into a channel, so a loop can select on it next to its clock. */
async function sheetAnswer(ch, kind) { ch.push(await openSheet(kind)); }
async function startResume() {
  const q = new URLSearchParams(location.search);
  if (q.has('test') && !q.has('resumetest')) return;                 // the browser tests drive their own connects
  const plan = resumePlan({ intent: intentNow, enabled: resumeOn(), viewer: !!viewMode, demo: q.has('demo'), permittedIds: await permittedIds() });
  if (q.has('test') && +q.get('resumetest') > 0) plan.seconds = +q.get('resumetest');   // a short countdown for the browser test
  log(resumeLine(plan));
  if (plan.action === 'countdown') await runResume(plan);
}
/** The countdown: one loop, the clock and the sheet's answer selected each second. */
async function runResume(plan) {
  resumeS.plan = plan; resumeS.left = plan.seconds;
  const answer = new Channel();
  void sheetAnswer(answer, 'resume');
  const ac = new AbortController();
  for (;;) {
    const r = await select(ac.signal, { tick: (sg) => sleep(1000, sg), answer: (sg) => answer.ready({ signal: sg }) });
    if (r.key === 'answer') {
      const a = answer.take();
      if (a === 'now') { log('resume: Now tapped'); break; }
      log(`resume: cancelled (${a || 'dismissed'}) - nothing resumed`); resumeS.plan = null; return;
    }
    resumeS.left--;
    if (resumeS.left <= 0) { log('resume: countdown over'); break; }
    if (uiS.sheet && uiS.sheet.kind === 'resume') updateSheet('resume');
  }
  if (uiS.sheet && uiS.sheet.kind === 'resume') closeSheet('go', 'countdown');
  resumeS.plan = null;
  await doResume(plan);
}
async function resumeShare() {
  const saved = savedShare();
  let name = ''; try { name = localStorage.getItem(tk('share_name')) || ''; } catch { /* no storage */ }
  $('shareName').value = name; $('shareReuse').checked = !!saved;
  log(`resume: sharing again${saved ? ` on room ${saved.room}` : ' (no saved link: a new one)'}`);
  await beginShare();
}
async function doResume(plan) {
  // the share and the Bluetooth reconnect go together: a relay that does not answer must not hold the BMS back
  // (share review 2026-11-01: the reconnect waited on the share's fetches)
  const sharing = plan.share && !publisher ? resumeShare() : null;
  const devs = (await devicesWithin()) || [];
  for (const x of plan.connect) {
    const dev = devs.find((d) => d.id === x.id);
    if (!dev) { log(`resume: ${x.name || x.id} is no longer allowed by Chrome`); continue; }
    if ([...packs.values()].some((q) => q.device && q.device.id === dev.id)) continue;
    const p = new Pack(`bt-${dev.id}`, dev.name || x.name || 'BMS'); p.device = dev; addPack(p); setActive(p);
    log(`resume: reconnecting ${p.label} without the chooser`);
    p.conn.tell('known');
    await sleep(1500);
  }
  if (sharing !== null) await sharing;
  // last, so the share's own toast (the link copied) does not cover it
  if (plan.cannot.length) toast(T.resumeTap(plan.cannot.map((x) => x.name || x.id).join(', ')), 15000);
}

// ---- the reader setup checklist (0.9.72, setup-logic.js): checked on Connect (Continue anyway is always there), and
// behind the warning sign by "updated" while the reader runs with something missing or not confirmed.
const setupS = { done: (() => { try { return parseDone(localStorage.getItem(SETUP_DONE_KEY)); } catch { return []; } })(), ack: false, permitted: null, items: null, line: '', mode: 'view' };
{ const q = new URLSearchParams(location.search); setupS.ack = q.has('test') && !q.has('setupgate'); }   // the browser tests tap Connect without it
function setupCheck() {
  if (APP) { setupS.items = APP.setup(setupS.done); return setupS.items; }
  const saved = savedDevice();
  const items = checklist({
    compatOk: compatCheck('reader', browserInfo, compatFeatures()).ok, bluetooth: !!(navigator.bluetooth && typeof navigator.bluetooth.requestDevice === 'function'),
    getDevices: !!(navigator.bluetooth && typeof navigator.bluetooth.getDevices === 'function'), knownSaved: !!saved,
    knownPermitted: saved && setupS.permitted !== null ? setupS.permitted.includes(saved.id) : null,
    notifications: typeof Notification === 'undefined' ? 'none' : Notification.permission, persisted: hist.persistent, history: histS.backend,
    wakeLock: 'wakeLock' in navigator, charging: battNow ? !!battNow.charging : null, resumeOn: resumeOn(), done: setupS.done, tone: toneNow(),
    push: pushState({ sharing: !!publisher, permission: typeof Notification === 'undefined' ? 'none' : Notification.permission, subscribed: !!(publisher && pushS.room === publisher.room) }),
  });
  const line = checklistLine(items);
  if (line !== setupS.line && !viewMode) { setupS.line = line; log(line); }
  setupS.items = items;
  return items;
}
async function refreshPermitted() {
  setupS.permitted = await permittedIds(); setupCheck();
  // eslint-disable-next-line house/ui-after-await -- the sign reads the state as it is now; showing or hiding it is right whatever happened meanwhile
  renderSetupWarn();
}
async function setupGate() {
  const items = setupCheck();
  if (setupS.ack || checklistSummary(items).ok) return true;
  setupS.mode = 'connect';
  const a = await openSheet('checklist');
  setupS.mode = 'view';
  if (a !== 'go') { log(`setup: connect cancelled at the checklist (${a || 'dismissed'})`); return false; }
  setupS.ack = true; log(`setup: continue anyway - ${checklistLine(setupCheck())}`);
  return true;
}
function setupToggle(id) {
  setupS.done = toggleDone(setupS.done, id);
  try { localStorage.setItem(SETUP_DONE_KEY, JSON.stringify(setupS.done)); } catch { /* no storage */ }
  log(`setup: ${id} ${setupS.done.includes(id) ? 'confirmed done by the user' : 'marked not done'}`);
  setupCheck(); updateSheet('checklist'); renderSetupWarn();
}
function renderSetupWarn() {
  const g = $('setupWarn'); if (!g) return;
  const running = [...packs.values()].some((p) => !p.remote && !p.demo && p.connected) || !!publisher;
  const show = setupWarn({ items: setupS.items || setupCheck(), reader: !viewMode, running });
  g.toggleAttribute('hidden', !show);                                // an SVG element has no .hidden property: the attribute itself
  if (!show) return;
  const u = els.updated, x = +u.getAttribute('x') || 0, y = +u.getAttribute('y') || 0;
  let w = 0; try { w = u.getComputedTextLength(); } catch { /* not laid out */ }
  g.setAttribute('transform', `translate(${Math.round(x + w + 8)},${y})`);
}
function openChecklist() { setupS.mode = 'view'; setupCheck(); void openSheet('checklist'); }
$('setupWarn').addEventListener('click', openChecklist);
$('setupWarn').addEventListener('keydown', (e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); openChecklist(); } });
$('setupOpen').addEventListener('click', openChecklist);
(function () {
  const cb = $('autoResume'); cb.checked = resumeOn();
  cb.addEventListener('change', () => { try { localStorage.setItem(RESUME_ON_KEY, cb.checked ? '1' : '0'); } catch { /* no storage */ } log(`resume after a reopen: ${cb.checked ? 'on' : 'off'}`); setupCheck(); renderSetupWarn(); });
})();

// ---- the "reader stopped" push (0.9.73, push-logic.js): while sharing with notifications allowed, this phone's push
// endpoint goes to the room; if the page stays offline 3 min the relay sends one push with no data and the service
// worker shows the words left here in the cache. A tap opens the reader page, which resumes after its countdown.
const pushS = { room: null, failedAt: 0, lastWhy: '', host: '' };
// One sign-up at a time, each browser step under a deadline (review round 2: a subscribe() that never answers was
// started again at every socket reopen - after every freeze since 0.9.91 - and never logged; the push is what brings
// a frozen reader back).
const PUSH_STEP_MS = 30000;
let pushTask = null;
async function stepWithin(p, what, ms = PUSH_STEP_MS) {
  const r = await select(null, { done: () => p, late: (s) => sleep(ms, s) });
  if (r.key === 'late') { p.catch(() => { /* answered after we gave up */ }); throw new Error(`${what}: no answer in ${ms / 1000} s`); }
  return r.value;
}
function syncPush(why) {
  if (pushTask === null) pushTask = pushRun(why);
  return pushTask;
}
async function pushRun(why) { try { await pushSetup(why); } finally { pushTask = null; } }
async function pushSetup(why) {
  if (viewMode || APP) return;
  const d = pushDecision({ supported: 'serviceWorker' in navigator && typeof PushManager !== 'undefined', permission: typeof Notification === 'undefined' ? 'none' : Notification.permission, sharing: !!(publisher && publisher.room), room: publisher ? publisher.room : null, subscribedRoom: pushS.room, failedAt: pushS.failedAt, now: Date.now() });
  if (d.action !== 'subscribe') { if (d.why !== pushS.lastWhy && d.why !== 'set up') { pushS.lastWhy = d.why; log(`push: not set up (${d.why})`); } return; }
  const pub = publisher;
  try {
    const reg = await stepWithin(navigator.serviceWorker.register('/batray/sw.js'), 'service worker'); await stepWithin(navigator.serviceWorker.ready, 'service worker ready');
    const r = await fetch('/batray/api/push/key', { signal: AbortSignal.timeout(RELAY_CALL_MS) }); const k = await r.json().catch(() => ({}));
    if (!k.key) throw new Error(`no server key (${r.status})`);
    let sub = await stepWithin(reg.pushManager.getSubscription(), 'push subscription');
    if (!sub) sub = await stepWithin(reg.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: b64uBytes(k.key) }), 'push sign-up');
    if (publisher !== pub) return;                                     // the share stopped meanwhile
    const cfg = { title: T.pushTitle(shareS.name), body: T.pushBody, url: '/batray/?from=push' };
    await stepWithin((await stepWithin(caches.open('batray-push'), 'cache')).put('/batray/push-config', new Response(JSON.stringify(cfg), { headers: { 'Content-Type': 'application/json' } })), 'cache write');
    const res = await fetch(`/batray/api/room/${pub.room}/push?token=${pub.pubToken}`, { method: 'PUT', signal: AbortSignal.timeout(RELAY_CALL_MS), headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ endpoint: sub.endpoint }) });
    if (!res.ok) throw new Error(`relay ${res.status}`);
    if (publisher !== pub) return;
    pushS.room = pub.room; pushS.failedAt = 0; pushS.lastWhy = ''; pushS.host = new URL(sub.endpoint).host;
    log(`push: set up (${why}) - if this page stays offline 3 min, ${pushS.host} wakes Chrome here with "${cfg.title}"`);
    setupCheck();
  } catch (e) { pushS.failedAt = Date.now(); log(`push: setup failed (${why}): ${e.message}`); }
}
/** The person stopped sharing: the room forgets this phone's endpoint (no "stopped" push for a deliberate stop). */
function dropPush(room, token) {
  if (!room || pushS.room !== room) return;
  pushS.room = null;
  void fetch(`/batray/api/room/${room}/push?token=${token}`, { method: 'DELETE', signal: AbortSignal.timeout(RELAY_CALL_MS) }).catch(() => {});
  log('push: the room forgets this phone (sharing stopped)');
}
if (new URLSearchParams(location.search).get('from') === 'push') log('start: opened from the "reader stopped" notification');

// Connect a BMS: into `p` (reconnect of a known pack) or a new pack (+ Add BMS).
async function startConnect(p) {
  if (APP) { if (p) p.conn.tell('connect'); else await openFind(); return; }
  if (!(await compatGate('reader'))) return;
  if (!(await setupGate())) return;
  if (!p) { p = new Pack(`bt-${++packSeq}`, `BMS ${packs.size + 1 - (packs.size && [...packs.values()].some((x) => x.demo) ? 1 : 0)}`); p.fresh = true; }
  p.conn.tell('connect');
}
$('connectBig').addEventListener('click', () => { void startConnect(null); });
// The remembered BMS (owner ask 2026-09-21): Chrome gives a page no Bluetooth address, only a per-site id and the
// name, so that pair is kept (localStorage + devices.ndjson in the history store) and, while getDevices() still lists
// the id as permitted, a green "Connect to NAME" button connects without the chooser.
function savedDevice() { try { return JSON.parse(localStorage.getItem(tk('known_dev')) || 'null'); } catch { return null; } }
function rememberDevice(device) {
  const rec = { id: device.id, name: device.name || '', at: Date.now() };
  try { localStorage.setItem(tk('known_dev'), JSON.stringify(rec)); } catch {}
  hist.note('devices.ndjson', JSON.stringify(rec)).catch(() => {});
  log(`known device: remembered "${rec.name}"`);
  void refreshPermitted();                                          // the checklist's 'still allowed' row
}
async function permittedIds() {
  const list = await devicesWithin();
  return list === null ? null : list.map((d) => d.id);
}
async function renderKnown() {
  const k = knownDevice(savedDevice(), await permittedIds());
  const b = $('connectKnown'); b.hidden = !k.show;
  if (k.show) { $('connectKnownTxt').textContent = T.connectKnown(k.name); b.dataset.id = k.id; }
  else if (k.why) log(`known device: button hidden (${k.why})`);
  return k;
}
async function startKnown() {
  if (!(await compatGate('reader'))) return;
  if (!(await setupGate())) return;
  const b = $('connectKnown'); if (!b.dataset.id || !navigator.bluetooth) return;
  const dev = ((await devicesWithin()) || []).find((d) => d.id === b.dataset.id) || null;
  if (!dev) { log('known device: not in getDevices any more, opening the chooser'); b.hidden = true; await startConnect(null); return; }
  const dup = [...packs.values()].find((x) => x.device && x.device.id === dev.id);
  if (dup) { setActive(dup); dup.conn.tell('known'); return; }
  const p = new Pack(`bt-${dev.id}`, dev.name || 'BMS');
  p.device = dev; addPack(p); setActive(p);
  log(`known device: connecting to "${dev.name || dev.id}" without the chooser`);
  p.conn.tell('known');
}
$('connectKnown').addEventListener('click', () => { startKnown().catch((e) => log(`known device: ${e.message}`)); });
if (!viewMode && !APP && navigator.bluetooth) renderKnown().catch(() => {});
$('connectAgain').addEventListener('click', () => { void startConnect(active && !active.remote && !active.demo ? active : null); });
els.disconnect.dataset.title = els.disconnect.title;
els.disconnect.addEventListener('click', () => {
  const p = active && active.bms && !active.demo ? active : null;
  const db = p ? connButton(p.cs, p.connected) : { label: 'connect' };
  if (db.label === 'disconnect') { if (p.device && p.device.id) intentNote('disconnected', { id: p.device.id, name: p.label }); p.conn.tell('disconnect'); return; }
  if (db.label === 'connecting') {                                  // the busy button is a cancel
    p.plog('connect: cancelled from the toolbar');
    p.conn.tell('cancel'); setStatus(() => T.disconnectedFrom(p.label), 'bad'); toast(T.cancelled, 4000); return;
  }
  void startConnect(p);                                             // idle: the same button connects (a known pack, or the chooser for a new one)
});
$('reNow').addEventListener('click', () => { const p = active; if (!p || !p.conn) return; p.plog('reconnect: user tapped Reconnect now'); p.conn.tell('now'); });
$('cancelRe').addEventListener('click', () => { const p = active; if (!p || !p.conn) return; p.plog('reconnect: cancelled by user'); p.conn.tell('cancel'); setStatus(() => T.disconnectedFrom(p.label), 'bad'); });

// ---- Share live (publisher) ----
// One line for both chips: viewers, path (and how many are on direct Wi-Fi),
// server connections against the free cap, or the retry countdown.
// The server count (connections in use / free cap) is shown in every state
// once the relay has reported it, so a full server is never a surprise.
// The relay costs the author money (owner ask 2026-09-22, at ~80 visits a day): the limit and a sponsor link sit
// next to the live chip and in the share setup card. The limit comes from the relay's own status when known.
function renderServerNote() {
  const html = T.serverNote;
  for (const el of document.querySelectorAll('.serverNote')) if (el.innerHTML !== html) el.innerHTML = html;
  $('serverNote').hidden = !(publisher || viewer || shareS.phase !== 'off');   // from the first tap on Share, not only once the room answers
}
function renderLiveChip() {
  renderServerNote();
  const b = shareButton(shareS);
  els.share.classList.toggle('on', b.on); els.share.classList.toggle('busy', b.busy); els.share.setAttribute('aria-pressed', b.on); els.share.disabled = b.disabled;
  els.share.title = b.on ? T.shareOnTitle : b.busy ? T.shareBusyTitle : (els.share.dataset.title || '');
  if (!publisher) { els.liveChip.hidden = true; $('liveNote').hidden = true; return; }
  const s = publisher.state;
  els.liveChip.hidden = false; $('liveNote').hidden = false;
  els.liveTxt.textContent = liveText(s, T, T.liveChip);
  els.shareLink.value = publisher.link || '';
  $('shareSend').hidden = !APP; if (APP) $('shareSend').textContent = T.app.sendLink;
}
async function copyText(t) { if (APP) APP.copy(t); else await navigator.clipboard.writeText(t); }
async function copyShareLink() {
  const link = publisher.link;
  try { await copyText(link); toast(T.linkCopied, 7000); }
  catch { els.shareLink.hidden = false; els.shareLink.select(); toast(T.linkCopyManual, 9000); }
}
// The share link as a QR code, so the other phone just points its camera at
// this screen. Big and open by default; the user can hide it. The QR holds the
// whole link, key included - anyone who scans it can watch, like the link.
function renderQr(text, c = $('qrCanvas')) {
  if (typeof qrcode !== 'function' || !c) return false;
  const qr = qrcode(0, 'M'); qr.addData(text, 'Byte'); qr.make();
  const n = qr.getModuleCount(), scale = 6, quiet = 4, px = (n + quiet * 2) * scale;
  c.width = px; c.height = px;
  const ctx = c.getContext('2d');
  ctx.fillStyle = '#fff'; ctx.fillRect(0, 0, px, px); ctx.fillStyle = '#000';
  for (let r = 0; r < n; r++) for (let col = 0; col < n; col++) if (qr.isDark(r, col)) ctx.fillRect((col + quiet) * scale, (r + quiet) * scale, scale, scale);
  return true;
}
function showQr(show) {
  const ok = show && publisher && renderQr(publisher.link);
  $('qrPanel').hidden = !ok; if (ok) $('qrPanel').open = true;
  $('qrShow').hidden = !publisher || ok;
  $('qrLink').textContent = publisher ? publisher.link : '';
}
if (new URLSearchParams(location.search).has('test')) window.__batrayTest = { renderQr };
// Share setup: a name the viewers see, and whether to keep the earlier link
// (room + key saved on this device, so a restart does not orphan bookmarks).
const savedShare = () => { if (APP) return APP.state.share && APP.state.share.link ? { room: '', pub: '', key: '', at: NaN } : null; try { return parseSavedShare(localStorage.getItem(tk('share_last'))); } catch { return null; } };
function openSharePanel() {
  let savedName = ''; try { savedName = (APP ? (APP.state.share || {}).name : localStorage.getItem(tk('share_name'))) || ''; } catch {}
  const m = shareSetupModel({ savedName, deviceName: active && !active.remote && !active.demo ? active.label : '', saved: savedShare(), now: Date.now(), suggest: suggestChannelName });
  $('shareName').value = m.name;
  const cb = $('shareReuse'); cb.disabled = !m.reuseEnabled; cb.checked = m.reuseChecked;
  $('shareReuseInfo').textContent = m.reuseEnabled ? T.shareReuseFrom(fmtSpan(m.savedAgeH) === '-' ? '' : fmtSpan(m.savedAgeH) + ' ago') : T.shareReuseNone;
  $('sharePanel').hidden = false; $('sharePanel').open = true; $('sharePanel').scrollIntoView({ block: 'start', behavior: 'smooth' });
  $('shareName').focus();
}
function renderChannelName() { $('qrName').textContent = shareS.name; }
// the toolbar button: sunk while sharing, and pressing it then stops the share (toast)
function shareTap() {
  const d = shareTapDecision(shareS);
  log(`share: tap -> ${d.action}${d.why ? ' (' + d.why + ')' : ''}`);
  if (d.action === 'stop') void stopShare('toolbar');
  else if (d.action === 'cancel') cancelShare();
  else if (d.action === 'setup') openSharePanel();
}
async function beginShare(adopt = null) {
  const b = shareBegin(shareS, { typedName: adopt ? adopt.name : $('shareName').value, reuseChecked: adopt ? true : $('shareReuse').checked, saved: savedShare(), suggest: suggestChannelName });
  if (b.action !== 'start') { log(`share: start -> ${b.action} (${b.why})`); return; }
  try { localStorage.setItem(tk('share_name'), b.name); tabChannel = b.name; writeTabMeta(); } catch {}
  log(`share: name "${b.name}", ${b.reuse ? `reusing room ${b.reuse.room}` : 'new room'}`);
  $('sharePanel').hidden = true;
  renderLiveChip(); syncWake();
  let wasLive = false;
  const hooks = { log, onState: (s) => {
    renderLiveChip(); syncWake(); watchReach(s);
    if (s.live && !wasLive) { statusS.sent = null; statusTick('online'); void syncPush('share'); tvInfoLast = null; void publishTv(); }   // a TV stream already running is announced on every socket up   // each time the socket comes up (first open, every reopen): the room gets a fresh status, and the push endpoint
    wasLive = s.live;
    const v = viewersChange(shareS, s.viewers);
    if (v && alerts) alerts.notify('viewers', v.joined ? T.evViewerJoined : T.evViewerLeft, T.evWatching(v.viewers));
  }, onRequest: (m) => histAsk(m), onLogRequest: (m) => { void readerLogRequest(m); }, onTvRequest: (v, from) => { void tvRequest(v, from); } };
  publisher = APP ? APP.share({ ...hooks, name: b.name }) : new Publisher(hooks);
  const pub = publisher;
  if (adopt) { shareStarted(shareS, { link: pub.link, reused: true }); renderChannelName(); renderLiveChip(); return; }   // the app's service was sharing before this page opened
  try {
    await pub.start(b.reuse);
    if (publisher !== pub) { void pub.stop(); return; }               // cancelled from the toolbar meanwhile: a loop started anyway must go
    try { localStorage.setItem(tk('share_last'), JSON.stringify(publisher.credentials)); } catch {}
    const st = shareStarted(shareS, { link: publisher.link, reused: publisher.reused });
    intentNote('share-on');
    if (st.toastNewLink) toast(T.shareNewLink, 9000);
    renderChannelName();
    showQr(true);
    void copyShareLink();
    // the room retains the newest hello / pack list / info / settings / data per pack for late viewers; the pack list
    // (connected flags) is resent every 10 s, the rest goes out when it changes
    if (snapAc) snapAc.abort();
    snapAc = new AbortController();
    if (!APP) void every(10000, sendSnapshots, { first: 0, signal: snapAc.signal, onError: jobError('snapshots') }).catch(() => {});   // ends with the share (abort)
  } catch (err) {
    if (publisher !== pub) return;                                    // cancelled: its own toast already said so
    log(`share failed: ${err.message}`);
    toast(T.shareFailed(err.message), 9000);
    void publisher.stop(); publisher = null; shareFailed(shareS);
  } finally { renderLiveChip(); syncWake(); }
}
// A viewer asked for history (its own day listing came with the request): send the gzipped day files it lacks,
// newest first, in base64 chunks over the encrypted link, paced by the channels' backlog, only while live.
const b64 = (bytes) => { let s = ''; for (let i = 0; i < bytes.length; i += 0x8000) s += String.fromCharCode.apply(null, bytes.subarray(i, i + 0x8000)); return btoa(s); };
const unb64 = (str) => Uint8Array.from(atob(str), (c) => c.charCodeAt(0));
async function gzipBytes(bytes) { return new Uint8Array(await new Response(new Blob([bytes]).stream().pipeThrough(new CompressionStream('gzip'))).arrayBuffer()); }
async function gunzipBytes(bytes) { return new Uint8Array(await new Response(new Blob([bytes]).stream().pipeThrough(new DecompressionStream('gzip'))).arrayBuffer()); }
/** A viewer asked for history (its day listing with ids came with the request): send the rows it lacks, newest day
 *  first, as gzipped JSON files of XFER_ROWS rows in base64 chunks over the encrypted link, paced by the channels'
 *  backlog, only while live. */
// A viewer's history ask (hist-req, relayed with its socket id). Asks are planned one at a time and only the newest
// ask per socket waits (review round 1: every ask ran a flush and a day listing at once - 60 asks, 60 listings - and a
// frozen tab ran its whole backlog on resume; the room id of the live demo is public). A transfer runs on its own; a
// plan made while one runs joins its queue (queueMerge: the asker's items replaced, at most one asker per viewer).
const histAsks = new Map();
let histAskTask = null;
function histAsk(m) {
  const from = String(m.from || '');
  histAsks.delete(from); histAsks.set(from, m);
  if (histAskTask === null) histAskTask = histAskRun();
}
const histAskedAt = new Map();                                          // socket id -> when its last ask was planned
async function histAskRun() {
  try {
    while (histAsks.size) {
      const now = Date.now();
      let pick = null, wait = Infinity;                                    // the ask that may go first
      for (const from of histAsks.keys()) { const w = askDelayMs(histAskedAt.get(from), now); if (w < wait) { wait = w; pick = from; } }
      if (wait > 0) { await sleep(wait); continue; }                       // a newer ask from the same socket may replace it meanwhile
      const m = histAsks.get(pick); histAsks.delete(pick); histAskedAt.set(pick, Date.now());
      if (histAskedAt.size > 200) for (const [k, t] of histAskedAt) if (Date.now() - t > 3600000) histAskedAt.delete(k);   // sockets come and go
      try { await histRequest(m); } catch (e) { log(`history: request failed: ${e && e.message ? e.message : e}`); }
    }
  } finally { histAskTask = null; }
}
async function histRequest(m) {
  if (!publisher || histS.backend === 'memory') { log(`history: request from ${String(m.from || '').slice(0, 6)} ignored (${!publisher ? 'not sharing' : 'nothing stored'})`); return; }
  try { await flushHistory(); histS.days = await hist.days(); }
  catch (e) { log(`history: request not answered, the store failed: ${e.message}`); if (isCorrupt(e)) await corruptDb(e, 'history read'); return; }
  const plan = transferPlan(histS.days, Array.isArray(m.have) ? m.have : []).map((x) => ({ ...x, to: m.from }));   // to the viewer that asked
  log(`history: request from ${String(m.from || '').slice(0, 6)}: viewer has ${Array.isArray(m.have) ? m.have.length : 0} days -> ${plan.length ? plan.map((x) => `${x.day} after id ${x.after} (${x.rows} rows)`).join(', ') : 'nothing to send'}`);
  if (!plan.length) return;
  if (histS.xfer) {                                                     // a transfer is running: the plan joins its queue
    histS.xfer.queue = queueMerge(histS.xfer.queue, plan, m.from, publisher.state.viewers);
    log(`history: a transfer is running, queued for this viewer (${histS.xfer.queue.length} items in the queue)`); return;
  }
  // this transfer's own record: a share stopped and started again meanwhile has its own (an old finally had wiped the
  // new one's state, share review 2026-11-01)
  const x = { queue: plan, sent: 0 };
  histS.xfer = x;
  void histSend(x, publisher);
}
async function histSend(x, pub) {
  try {
    while (histS.xfer === x && x.queue.length && publisher === pub && pub.state.live) {
      const item = x.queue.shift();
      let after = item.after;
      for (;;) {
        const rows = await hist.rows(item.day, after, XFER_ROWS); if (!rows.length) break;
        const gz = await gzipBytes(utf8.encode(JSON.stringify(rows)));
        const chunks = chunkB64(b64(gz));
        log(`history: sending ${item.day} ids ${rows[0].id}..${rows[rows.length - 1].id} (${rows.length} rows, ${gz.length} B gz) in ${chunks.length} chunks`);
        for (let i = 0; i < chunks.length; i++) {
          let waited = 0;
          while (pub.backlog() > xferBacklog(!!(tv && tv.state.live)) && waited < 30000 && publisher === pub) { await sleep(100); waited += 100; }   // under the TV's yield line while a TV stream runs (G3)
          if (publisher !== pub || !pub.state.live) { log('history: transfer stopped (link gone)'); return; }
          await pub.publish(envelope('hist-file', { id: '*', name: '*' }, { day: item.day, after, n: i, of: chunks.length, b64: chunks[i], rows: rows.length, bytes: gz.length }), item.to);
          x.sent += chunks[i].length;
          await sleep(20);
        }
        after = rows[rows.length - 1].id;
        if (rows.length < XFER_ROWS) break;
      }
    }
  } catch (e) { log(`history: transfer failed: ${e.message}`); if (isCorrupt(e)) await corruptDb(e, 'history read'); }
  finally { if (histS.xfer === x) histS.xfer = null; }
}
/** While it shares, a reader learns every battery's cut-off, not only the shown one's: a viewer may look at any. */
void every(60000, () => { if (publisher) for (const p of packs.values()) if (!p.remote) learnDue(p); }, { onError: jobError('cut-off') });
function sendSnapshots() {
  if (!publisher) return;
  void publisher.publish(envelope('hello', { id: '*', name: '*' }, core('hello', shareS.name, APP_VERSION, cutForViewers())));
  const list = core('packs', [...packs.values()].map((p) => ({ id: p.id, name: p.label, demo: p.demo, connected: p.connected })));
  void publisher.publish(envelope('packs', { id: '*', name: '*' }, list));
}
function cancelShare() {
  if (!publisher) return;
  const pub = publisher; publisher = null;
  log('share: cancelled while starting');
  try { pub.stop(); } catch { /* never started */ }
  renderLiveChip(); syncWake(); toast(T.cancelled, 4000);
}
async function stopShare(why = 'chip') {
  if (!publisher) return;
  log(`share: stop (${why})`);
  if (snapAc) { snapAc.abort(); snapAc = null; }
  const pub = publisher; publisher = null; shareStopped(shareS); histS.xfer = null; statusS.sent = null;
  dropPush(pub.room, pub.pubToken);
  intentNote('share-off');   // the next share sends its status at once
  renderLiveChip(); syncWake();
  await pub.stop();
  if (!publisher) { showQr(false); renderLiveChip(); }                   // unless a newer share owns the chip and the QR by now
  toast(T.shareStopped, 5000);
}
els.share.addEventListener('click', shareTap);
$('shareGo').addEventListener('click', () => { beginShare().catch(() => {}); });
$('shareCancel').addEventListener('click', () => { $('sharePanel').hidden = true; shareSetupCancelled(shareS); });
$('shareName').addEventListener('keydown', (e) => { if (e.key === 'Enter') { e.preventDefault(); beginShare().catch(() => {}); } });
$('viewStop').addEventListener('click', () => { if (viewer) { viewer.stop(); setStatus(() => T.viewStopped, 'bad'); $('viewStop').hidden = true; els.viewTxt.textContent = T.viewStopped; } });
els.liveStop.addEventListener('click', () => stopShare('chip'));
$('shareCopy').addEventListener('click', copyShareLink);
$('shareSend').addEventListener('click', () => { if (APP) APP.sendLink(); });
$('qrCopy').addEventListener('click', copyShareLink);
$('qrHide').addEventListener('click', () => showQr(false));
$('qrShow').addEventListener('click', () => showQr(true));

// ---- Viewer mode ----
function renderViewChip() {
  renderServerNote();
  if (!viewer) { els.viewChip.hidden = true; return; }
  const s = viewer.state;
  els.viewChip.hidden = false;
  els.viewTxt.textContent = liveText(s, T, T.viewChip);
  $('viewStop').hidden = !(s.retryIn !== null && s.retryIn !== undefined);
}
// only the server's word counts as "reader offline"; our own socket being down is "reconnecting"
function readerGone() { return !!(viewer && viewer.state.sig && viewer.state.reader === false); }
// one remote pack, three separate things: the stream, the reader, the reader's Bluetooth link to this pack (share-logic.js)
function remoteState(p) { return remotePackState({ streamLive: !!(viewer && viewer.state.live), readerGone: readerGone(), packLive: !!p.remoteLive, readerConnected: p.readerConnected }); }
function lastReadingText(p) {
  if (!p.lastFrameAt) return '';
  const d = new Date(p.lastFrameAt), today = new Date().toDateString() === d.toDateString();
  return d.toLocaleString(langCode === 'th' ? 'th-TH' : 'en-GB', today ? { hour: '2-digit', minute: '2-digit' } : { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' });
}
// the viewer's reconnect as a percentage with its step's time limit (owner, 2026-11-28)
function reconnectNow() { return viewer ? reconnectProgress(viewer.state.step, viewer.now()) : null; }
function setRemoteStatus(p) {
  const st = remoteState(p), t = lastReadingText(p);
  if (st === 'live') setStatus(() => T.viewingPack(p.label), 'good');
  else if (st === 'readerOff') setStatus(() => T.viewOfflineShort, 'bad');
  else if (st === 'stream') setStatus(() => { const r = reconnectNow(); return r ? T.viewReconnectingAt(r.pct, T.reconnectStep[r.phase], r.leftS) : T.viewReconnecting; }, 'bad');
  else setStatus(() => (st === 'packOff' ? T.viewPackOff(p.label, t) : T.viewPackStale(p.label, t)), 'bad');
}
function remoteLongText(p) {
  const st = remoteState(p), t = lastReadingText(p);
  const r = st === 'stream' ? reconnectNow() : null;
  return st === 'readerOff' ? T.viewOffline : st === 'stream' ? (r ? T.viewReconnectingLongAt(r.pct, r.n, r.of, T.reconnectStep[r.phase], r.leftS) : T.viewReconnectingLong) : st === 'packOff' ? T.viewPackOffLong(p.label, t) : st === 'packStale' ? T.viewPackStaleLong(p.label, t) : '';
}
// a viewer opens on a live pack: the person's own chip tap stands (userPickedPack)
let userPickedPack = false;
function pickLivePack() {
  if (!viewMode || !active) return;
  const id = viewPackPick([...packs.values()].map((p) => ({ id: p.id, live: !!p.remoteLive })), active.id, userPickedPack);
  if (id === active.id) return;
  const to = packs.get(id), from = active;
  log(`live: showing ${to.label} (live) instead of ${from.label} (no fresh reading)`);
  setActive(to);
}
// Internet / server reachability of THIS device, same on both sides: share-logic.js
// holds a change for REACH_HOLD_MS before it is announced (a socket reopen is not an outage).
// One loop holds it: watchReach() only queues share-logic's decision; a newer decision restarts the hold.
const reachKick = new Channel();
let reachTask = null;
function watchReach(s) {
  const d = reachEvent(reachS, s, Date.now());
  if (!d) return;
  reachKick.push(d);
  if (reachTask === null) reachTask = reachRun();
}
async function reachRun() {
  let hold = null;                                                           // ms the change in hand is held, null = none
  for (;;) {
    const arms = { kick: (sg) => reachKick.ready({ signal: sg }) };
    if (hold !== null) { const ms = hold; arms.held = (sg) => sleep(ms, sg); }
    const r = await select(null, arms);
    if (r.key === 'kick') { const d = reachKick.take(); hold = d.clear ? null : d.hold; continue; }
    hold = null;
    try {
      const st = viewer ? viewer.state : (publisher ? publisher.state : null);
      const a = reachSettle(reachS, st, Date.now());
      if (!a) continue;
      log(`reach: ${a.prev} -> ${a.announce}`);
      if (!alerts) continue;
      if (a.announce === 'net') alerts.notify('net', T.evNetOff, T.evNetOffBody);
      else if (a.announce === 'server') alerts.notify('net', T.evServerOff, T.evServerOffBody);
      else alerts.notify('net', T.evNetOn, a.prev === 'net' ? T.evNetOnBody : T.evServerOnBody);
    } catch (e) { log(`ERROR reach: ${e && e.message ? e.message : e}`); }
  }
}
// the viewer's own copy: ask the reader for the day files this device lacks (share-logic never sees rows, only files)
// the viewer's own copy: ask the reader for the rows this device lacks, per day by id (share-logic never sees rows)
async function requestHistory() {
  // not before initHistory has read today's counters (contig 0 asked for the whole day on every open - Fable review
  // 2026-11-01), and not without a file store (nothing would be kept); the 10 min rhythm asks again
  if (!viewer || !histMem.ready || histS.backend !== 'opfs') { if (viewer) log(`history: not asking the reader yet (${histMem.ready ? `store ${histS.backend}` : 'history store still starting'})`); return; }
  try { await flushHistory(); histS.days = await hist.days(); } catch (e) { log(`history: asking the reader with the old listing (the store failed: ${e.message})`); }
  const have = [], done = pruneRuns(loadDone(), histS.days); saveDone(done);   // a day deleted since (retention, Browse) loses its mark
  for (const d of histS.days) {
    if (d.day === histS.day) { have.push({ day: d.day, maxId: Math.max(d.maxId || 0, histS.todayRows), contig: histS.contig }); continue; }
    const info = await hist.info(d.day).catch(() => ({ maxId: d.maxId, contig: d.maxId }));
    have.push({ day: d.day, maxId: info.maxId, contig: haveContig(info.contig, info.maxId, done[d.day]), rows: info.rows });
  }
  if (viewer.request(have)) log(`history: asked the reader (this device has ${have.length} days; today complete to id ${histS.contig}, highest ${histS.todayRows}${histS.gap ? ', a hole' : ''})`);
}
// one hist-file chunk from the reader: the payload is env.v; rxChunk assembles the file and only a complete one is
// stored (0.9.65: the 2026-10-04 viewer log showed every chunk handed to the store as the assembly's result object)
function rxHistFile(env) {
  const c = env.v || {};
  if (c.n === 0) log(`history: receiving ${c.day} after id ${c.after} (${c.rows} rows, ${c.bytes} B) in ${c.of} chunks`);
  const r = rxChunk(histS, c, Date.now());
  if (r.action === 'file') storeReceived(r.file).catch((e) => log(`history: storing ${r.file.day} failed: ${e.message}`));
  else if (r.action === 'drop') log(`history: ${c.day} ${r.why} - voided, the next request fetches it again`);
}
async function storeReceived(file) {
  const rows = JSON.parse(new TextDecoder().decode(await gunzipBytes(unb64(file.b64))));
  if (!Array.isArray(rows) || !rows.length || !rows.every((r) => r && typeof r.t === 'number' && typeof r.id === 'number' && r.p)) throw new Error('not a row file');
  await flushHistory();
  const r = await hist.insert(file.day, rows);
  if (r.inserted > 0) histS.gapAsks = 0;                                   // new rows: holes may be asked about again ("0 new" answers do not restart the asks, round 6)
  if (r.inserted > 0) for (const q of packs.values()) { if (q.cutCache) q.cutCache.delete(file.day); if (q.learnAt) q.learnAt = Math.min(q.learnAt, Date.now() - LEARN_MS + 60000); }   // the learned cut-off reads that day again, a minute later
  let note = '';
  const done = loadDone(), dInfo = await hist.info(file.day);
  const run = receivedContig(file.day === histS.day ? histS.contig : haveContig(dInfo.contig, dInfo.maxId, done[file.day]), dInfo.contig, file.after, rows[rows.length - 1].id);
  if (run > dInfo.contig) { done[file.day] = run; saveDone(done); }       // past days too (O7-1): the next ask reports this run, not the file's run from id 1
  if (file.day === histS.day) {
    const info = dInfo;
    histS.contig = run; histS.todayRows = Math.max(histS.todayRows, info.maxId); histS.nextId = info.maxId + 1;
    const hole = histS.contig < info.maxId; note = `; today complete to ${histS.contig} of ${info.maxId}${hole ? ' (still a hole)' : ''}`;
    histS.gap = hole ? 'gap' : null;
    if (hole && viewer && histReqDecision(histS, { live: viewer.state.live, now: Date.now(), gap: true }).action === 'request') void requestHistory();
  }
  log(`history: got ${file.day} ids ${rows[0].id}..${rows[rows.length - 1].id}: ${r.inserted} new, ${r.ignored} already here${note}`);
  histS.days = await hist.days();
  if (active) renderTrend(active); else renderHistNote();                // throttled: a transfer of 100 files is not 100 chart queries
}
// No location (0.9.80, owner: "drop all location stuff - we can do it when we have a map to show it"): BatRay reads no
// position, and the site tells Chrome so (Permissions-Policy: geolocation=() on /batray/). The setting 0.9.74-0.9.78 left goes.
try { localStorage.removeItem('batray_location'); } catch { /* no storage */ }

// ---- the reader as the viewer last heard of it (0.9.71): its status envelope (the room keeps the newest) and the
// relay's record of how its socket ended. Shown in a box while the reader is away, and in the Reader phone sheet.
const readerS = { status: null, at: null, logged: null, loggedAt: 0 };
function rxReaderStatus(env) {
  const v = env.v; if (!v || !Array.isArray(v.packs)) return;
  readerS.status = v; readerS.at = env.retained ? Date.now() - env.ageS * 1000 : Date.now();
  const now = Date.now();
  if (v.why !== 'tick' || statusChanged(readerS.logged, v) || now - readerS.loggedAt >= 600000) {
    readerS.logged = v; readerS.loggedAt = now;
    log(`reader status${env.retained ? ` (kept by the room, ${env.ageS} s old)` : ''}: ${statusLine(v)}`);
  }
  if (!env.stale) {                                                          // a fresh status: did the reader phone's own power change?
    const ev = phonePowerEvent(phoneS, v.bat);
    if (ev) { log(`reader phone: ${ev} (${v.bat.pct} %, ${v.bat.chg ? 'charging' : 'not charging'})`); if (alerts) alerts.notify('reader', T.evPhone[ev], T.evPhoneBody[ev](v.bat.pct)); }
  }
  renderReaderOff();
}
// The reader PHONE's battery (0.9.80, owner 2026-10-06: the seahut reader phone died, its charger was not connected).
const phoneS = phonePowerState();
/** Viewer: a line while the reader phone is not charging (the offline box says it when the reader is away). */
function renderPhoneWarn() {
  const el = $('phoneWarn'); if (!el) return;
  const away = !!(viewer && viewer.state.reader === false);
  const w = viewMode && !away ? phoneWarn(readerS.status && readerS.status.bat) : null;
  el.hidden = !w; el.classList.toggle('low', !!(w && w.low));
  el.textContent = w ? T.phoneWarn(w.pct, w.low) : '';
}
/** The shown pack's Bluetooth link, when weak: the reader from its own counts, a viewer from the reader's status
 *  (owner 2026-12-03: "weak Bluetooth link: 15 drops in the last hour", without anyone reading logs). */
function renderLinkWarn() {
  const el = $('linkWarn'); if (!el) return;
  let w = null;
  if (active && !active.demo) {
    if (!viewMode && !active.remote) w = linkWarn(qualityOf(active));
    else if (viewMode && !(viewer && viewer.state.reader === false)) {
      const st = readerS.status, e = st && Array.isArray(st.packs) ? st.packs.find((x) => x && x.name === active.label) : null;
      w = linkWarn(e);
    }
  }
  el.hidden = !w;
  el.textContent = w ? T.linkWeak(active.label, w.drops, w.fails) : '';
}
/** Reader: this phone was unplugged (or plugged in) - say so here too, and the setup sign follows. */
function onPhoneCharging(b) {
  if (viewMode) return;
  if (!b.charging) toast(T.phoneUnpluggedHere(Math.round(b.level * 100)), 12000);
  setupCheck(); renderSetupWarn();
}
function readerModel() { return offlineModel({ status: readerS.status, statusAt: readerS.at, gone: viewer ? viewer.state.gone : null, now: Date.now() }); }
let readerOffLogged = '';
function renderReaderOff() {
  renderPhoneWarn();
  const el = $('readerOff'); if (!el) return;
  $('readerPhone').hidden = !viewMode;
  const away = !!(viewer && viewer.state.reader === false);
  const lines = away ? offlineLines(readerModel(), T) : null;
  el.hidden = !lines;
  if (!lines) { readerOffLogged = ''; return; }
  const b = document.createElement('b'); b.textContent = lines.head;
  const more = document.createElement('span'); more.className = 'more'; more.textContent = T.readerOffMore;
  /** @type {Node[]} */ const parts = [b];
  for (const t of [lines.how, lines.last, lines.phone]) if (t) parts.push(document.createElement('br'), document.createTextNode(t));
  parts.push(document.createTextNode(' '), more);
  el.replaceChildren(...parts);
  const key = `${lines.how}|${lines.last}`;
  if (key !== readerOffLogged) { readerOffLogged = key; log(`reader offline box: ${lines.head} - ${lines.how}${lines.last ? ' - ' + lines.last : ''}${lines.phone ? ' - ' + lines.phone : ''}`); }
}
$('readerOff').addEventListener('click', () => { void openSheet('reader'); });
$('readerOff').addEventListener('keydown', (e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); void openSheet('reader'); } });
$('readerPhone').addEventListener('click', () => { void openSheet('reader'); });
async function startView() {
  document.body.classList.add('view');
  $('keepAwakeRow').hidden = true;                                   // a viewer never plays the keep-awake video
  $('toneRow').hidden = true;
  $('tvViewersRow').hidden = true;                                           // only the reader decides whether viewers may start its TV stream                                        // nor the quiet tone
  $('titleText').textContent = `BatRay by ClearEvo.com v${APP_VERSION} · ${T.viewTitle}`;
  for (const el of [els.disconnect, $('autoRe').parentElement, els.share, $('menuSetup')]) el.hidden = true;
  els.empty.hidden = true;
  if (!(await compatGate('viewer'))) {
    // eslint-disable-next-line house/ui-after-await -- the gate's sheet was the wait; nothing else runs the view before this answer
    setStatus(() => T.compatViewBlocked, 'bad'); return;
  }
  setStatus(() => T.viewWaiting);
  const packLiveNow = (p, live) => remoteLiveDecision({ live, readerConnected: p.readerConnected, lastFrameAt: p.lastFrameAt, now: Date.now(), freshMs: FRESH_MS });
  viewer = new Viewer({
    room: viewMode.room, keyB64: viewMode.key, log,
    onState: (s) => {
      renderViewChip(); watchReach(s);
      for (const p of packs.values()) p.remoteLive = packLiveNow(p, s.live);   // the reader's own word on each pack stands (a BMS it lost stays offline), and an old reading is not live
      if (histReqDecision(histS, { live: s.live, now: Date.now() }).action === 'request') void requestHistory();
      const ve = viewerEvent(viewS, s);           // the reader's presence: share-logic.js decides what is worth an alert
      if (ve && alerts) alerts.notify('reader', ve.readerAlert === 'on' ? T.evReaderOn : T.evReaderOff, ve.readerAlert === 'on' ? T.evReaderOnBody : T.evReaderOffBody);
      pickLivePack();
      if (active) setRemoteStatus(active);
      refreshCard(); renderPackBar(); syncWake(); renderReaderOff();
    },
    onEnvelope: (env) => {
      if (env.k === 'log-id') { readerLogReply(env.v); return; }
      if (env.k === 'tv') { tvInfoSeen(env); return; }
      if (env.k === 'hello') {
        helloCutSeen(env.v && env.v.cut);
        if (env.v && typeof env.v.version === 'string') readerVersion = env.v.version.slice(0, 20);   // the reader's BatRay: an older one cannot make the TV stream (M3)
        const h = viewHello(viewS, env);
        if (h) { if (h.name && h.name !== tabChannel) { tabChannel = h.name; writeTabMeta(); } $('viewName').textContent = h.name; $('viewName').hidden = !h.name; document.title = h.name ? `${h.name} · BatRay live` : document.title; log(`live: channel "${h.name}"${h.version ? ` (reader v${h.version})` : ''}`); }
        return;
      }
      if (env.k === 'packs') {
        viewPacks(viewS, env.v);
        const ids = new Set(env.v.map((x) => x.id));
        for (const p of [...packs.values()]) if (!ids.has(p.id)) { log(`live: pack "${p.label}" removed (the reader no longer lists it)`); removePack(p); }
        for (const x of env.v) { const p = packs.get(x.id) || addRemotePack(x.id, x.name, 'listed', x.key); p.name = x.name; if (typeof x.key === 'string') p.storeKey = x.key; if (x.demo && !p.demo) p.demo = { stop() {} }; p.readerConnected = !!x.connected; p.remoteLive = packLiveNow(p, viewer.state.live); }
        pickLivePack(); if (active && active.remote) { setRemoteStatus(active); refreshCard(); }
        renderPackBar(); return;
      }
      if (env.k === 'hist-file') { rxHistFile(env); return; }
      if (env.k === 'status') { rxReaderStatus(env); return; }
      let p = packs.get(env.p.id);
      const pd = remotePackDecision(viewS, { id: env.p.id, known: !!p, retained: !!env.retained });
      if (pd.action === 'ignore') {
        if (pd.log) log(`live: an old retained ${env.k} of pack "${env.p.name}" (${String(env.p.id).slice(0, 13)}…, ${env.ageS ?? '?'} s old) ignored - the reader lists only ${(viewS.packIds || []).length} pack(s) now`);
        return;
      }
      if (!p) p = addRemotePack(env.p.id, env.p.name, env.retained ? 'retained' : 'live', env.p.key);
      if (typeof env.p.key === 'string') p.storeKey = env.p.key;
      // a frozen tab gets the whole queue on resume (the 2026-09-22 log: 20 s of replay): a reading older than
      // FRESH_MS is kept for the history but never painted, and does not count as the reader being there
      const seen = viewerDataSeen(viewS, !!env.stale, Math.round((Date.now() - env.t) / 1000));
      if (seen.droppedStale) log(`live: ${seen.droppedStale} queued readings up to ${seen.maxAgeS} s old were stored but not shown`);
      if (!env.stale && !p.remoteLive) { p.remoteLive = true; pickLivePack(); if (p.isActive) setRemoteStatus(p); }
      if (env.retained && env.stale && env.k !== 'data') return;         // an old hello / pack list / info says nothing about now
      if (env.k === 'info') { p.info = env.v; if (p.isActive && !env.stale) renderDevice(env.v); }
      else if (env.k === 'settings') { p.settings = env.v; if (p.isActive && !env.stale) renderSettings(env.v); }
      else if (env.k === 'data') {
        const row = env.r && typeof env.r === 'object' && typeof env.r.t === 'number' ? env.r : null;
        if (env.retained) {                                                 // the room's last picture: painted with its true age, live only if fresh
          if (env.stale) { p.remoteLive = false; log(`live: last reading from the reader is ${env.ageS} s old (retained by the room)`); }
          p.take(env.v, env.t, row, Date.now() - env.ageS * 1000); if (p.isActive) { render(env.v); refreshCard(); } renderPackBar(); return;
        }
        if (env.stale) { recordRow(p, env.v, env.t, row); return; }
        p.take(env.v, env.t, row); if (p.isActive) { render(env.v); refreshCard(); } renderPackBar();
      }
    },
  });
  renderViewChip();
  viewer.start().catch((e) => { log('view failed: ' + e.message); setStatus(e.message, 'bad'); });
}

// ---- Show on TV: the picture as a small HLS video the TV pulls (tv.js) ----
// Not encrypted on this path (a TV cannot hold the link key): the panel and the
// status bar say so while it runs.
let readerVersion = '';                                                     // a viewer: the reader's BatRay version from its hello
/** The TV picture of a pack (the shown one unless a viewer asked for another, M1). */
const packByLabel = (label) => (label ? [...packs.values()].find((x) => x.label === label) || null : null);
function tvModel(p = active) {
  learnDue(p);                                                              // the streamed pack may not be the one on screen: its cut-off is learned too (P1)
  const cut = cutFor(p);
  return buildTvModel({ label: p ? p.label : '', demo: !!(p && p.demo), data: p ? p.data : null, settings: p ? p.settings : null, iEmaV: p && p.iEma ? p.iEma.v : null, lastFrameAt: p ? p.lastFrameAt : null, readerAt: p ? p.readerAt : null, now: Date.now(), cutoffPct: cut.pct, cutoffV: cut.mode === 'v' ? cut.v : null, est: cut.est, T });
}
const previewS = previewState(); let previewEpisode = 0;
const canPlayHls = () => !!$('tvVideo').canPlayType('application/vnd.apple.mpegurl');
// The stream player runs only where the browser plays HLS and, for the reader's stream on a viewer, only after the
// person asked for it on this phone (Start here, or opening the card): a viewer that tapped nothing downloads no
// video (0.9.110 review F11). Otherwise the box shows the picture drawn on this phone.
let tvPreviewArmed = false;
const previewHls = () => canPlayHls() && tvPreviewArmed;                  // also on the reader: a stream a viewer asked for is not decoded back there unless someone taps (H3)
/** Which picture the tvbox shows: the stream player only while it really plays, else the frame drawn here. */
function renderPreview() {
  const src = previewSource(previewS, previewHls(), Date.now());
  $('tvVideo').hidden = src !== 'video'; $('tvLocal').hidden = src !== 'local';
}
// One preview at a time: its listeners and its retries live under one AbortController (0.9.84: every start had added
// ten more listeners to the same <video>, and an old retry could put a stopped stream's URL back).
let previewAc = null;
function unloadPreview(v) { if (previewAc) { previewAc.abort(); previewAc = null; } try { v.pause(); } catch { /* not playing */ } v.removeAttribute('src'); v.load(); previewEvent(previewS, 'unload'); renderPreview(); }
/** The stream the TV card shows and Cast sends: this page's own, or - on a viewer - the one the reader makes. */
function tvNow() {
  if (tv) return { ...tv.state, remote: false, by: tvReqS.by };
  if (tvRemote && tvRemote.on) return { live: true, id: tvRemote.id, url: tvLink(location.origin, tvRemote.id), mp4Url: tvMp4Link(location.origin, tvRemote.id), segs: tvRemote.segs, bytes: 0, uploading: tvRemote.queue, dropped: tvRemote.dropped, episodes: tvRemote.episodes, error: tvRemote.error || null, pullAgeS: null, remote: true, by: tvRemote.by, pack: tvRemote.pack || '' };
  return null;
}
function renderTv() {
  const s = tvNow();
  if (!s || !s.live) return;
  $('tvLink').textContent = s.url;
  const v = $('tvVideo');
  // Chrome on Android plays HLS itself; desktop Chrome does not: there the box shows the locally drawn frame
  // only (0.9.50). Cast is offered everywhere the cast library runs.
  const canHls = previewHls();
  $('tvNoPreview').hidden = canHls;
  $('tvNoPreview').textContent = !canPlayHls() ? (s.remote ? T.tvRemoteNoHls : T.tvNoPreview) : s.remote ? T.tvRemotePreview : T.tvTapToPlay;   // the reader's stream: nothing is encoded here (F9)
  $('tvBg').hidden = s.remote;
  $('tvIdleNote').hidden = s.by !== 'viewer';                            // the 3 min rule, where it applies (G10)                                           // the reader makes it: this tab may leave (F8)
  if (s.episodes !== previewEpisode) { previewEpisode = s.episodes; if (v.getAttribute('src')) { log('tv preview: stream revived - reloading the player'); unloadPreview(v); } }
  if ($('tvPanel').open && tvPreviewWanted(s, canHls, !!v.getAttribute('src'))) startPreview(v, tvPreviewLink(s.url));   // a folded card stays unloaded (Q3)
  renderPreview();
  if (s.remote) drawRemoteFrame();                                         // whenever the drawn picture is what the box shows (M2)
  const pull = s.subs > 0 ? T.tvPlaying(s.subs) : s.pullAgeS === null || s.pullAgeS === undefined ? T.tvNotPulled : T.tvPulled(s.pullAgeS);   // a Cast plays stream.mp4: subs, not pulls (R1)
  const slow = tvUplinkNote({ queue: s.uploading || 0, dropped: (s.droppedRecent ?? s.dropped) || 0 }, T);
  $('tvStat').textContent = (s.error ? T.tvErr(s.error) + ' · ' : '') + (s.remote ? T.tvStatReader(s.segs) : T.tvStat(s.segs, Math.round(s.bytes / 1024), pull)) + (s.segs < 3 ? ' · ' + T.tvWarming : '') + (slow ? ' · ' + slow : '');
  $('tvNet').hidden = netType() !== 'cellular';                          // Cast needs the TV to be found from here (owner 2026-12-02: on 5G)
}
/** A viewer showing the reader's stream without its video: the same picture, drawn here once a second (no encoder). */
let remoteTick = 0;
function drawRemoteFrame() {
  const c = $('tvLocal');
  if (c.hidden || $('tvPanel').hidden || !$('tvPanel').open) return;
  drawTvFrame(c.getContext('2d', { alpha: false }), c.width, c.height, { tick: remoteTick++, ...tvModel((tvRemote && packByLabel(tvRemote.pack)) || active) });   // the pack the TV shows (M1)
}
function startPreview(v, url) {
  if (previewAc) previewAc.abort();
  const ac = new AbortController(), signal = ac.signal, on = { signal };
  previewAc = ac;
  v.src = url;
  let tries = 0;
  const kick = () => v.play().catch((e) => log(`tv preview: play refused: ${e.message}`));
  v.addEventListener('loadedmetadata', () => { log('tv preview: metadata loaded'); kick(); }, on);
  let frames = 0;                                                            // the phone's own HLS player is the nearest witness to what a TV will do with the stream
  const seen = (ev) => { previewEvent(previewS, ev, Date.now()); renderPreview(); };
  v.addEventListener('playing', () => { log(`tv preview: playing (${v.videoWidth}x${v.videoHeight})`); seen('playing'); }, on);
  v.addEventListener('waiting', () => { log('tv preview: waiting for data'); seen('waiting'); }, on);
  v.addEventListener('stalled', () => { log('tv preview: stalled'); seen('stalled'); }, on);
  v.addEventListener('ended', () => seen('ended'), on);
  v.addEventListener('emptied', () => seen('emptied'), on);
  v.addEventListener('timeupdate', () => { if (++frames === 1 || frames === 10 || frames % 60 === 0) log(`tv preview: t=${v.currentTime.toFixed(1)}s (update ${frames})`); }, on);
  v.addEventListener('canplay', kick, { once: true, signal });
  v.addEventListener('error', () => {
    const err = v.error ? `${v.error.code} ${v.error.message || ''}` : '?';
    log(`tv preview: player error ${err} (try ${tries + 1})`); seen('error');
    if (tries++ < 5) void retryPreview(v, url, signal, kick);
  }, on);
  kick();
}
/** The live window has grown meanwhile: load the same stream again, unless this preview was unloaded or replaced. */
async function retryPreview(v, url, signal, kick) {
  try { await sleep(4000, signal); } catch { return; }
  if (v.getAttribute('src') !== url) return;
  v.src = url; v.load(); kick();
}
// ---- Cast to TV: Google's cast sender library with the built-in media
// receiver (no registration, no receiver app of ours). Loaded from Google
// only when the user taps Cast, and the panel says so. Chrome's own remote
// playback for a <video> never marks an HLS source castable (Chromium keeps a
// source "incompatible until proved otherwise" and nothing proves HLS), so
// this is the path every video site uses.
const CAST_SDK = 'https://www.gstatic.com/cv/js/sender/v1/cast_sender.js?loadCastFramework=1';
const CAST_SDK_MS = 15000;
let castWired = false;
// the library's own callbacks (its ready hook, the script tag's error) only set this latch; the flow waits on it
const castSdk = { tried: false, done: new Flag(false), err: null };
async function loadCastSdk(signal) {
  if (window.cast && window.cast.framework) return;
  if (!castSdk.tried) {
    castSdk.tried = true; castSdk.done = new Flag(false); castSdk.err = null;
    const s = castSdk;
    window.__onGCastApiAvailable = (ok, reason) => { s.err = ok ? null : (reason || 'cast not available in this browser'); s.done.set(true); };
    const sc = document.createElement('script'); sc.src = CAST_SDK; sc.async = true;
    sc.onerror = () => { s.err = 'cast library blocked or offline'; s.done.set(true); };
    document.head.appendChild(sc);
    log('cast: loading the cast library');
  }
  const done = castSdk.done;
  const r = await select(signal, { ok: (s) => done.wait(true, { signal: s }), late: (s) => sleep(CAST_SDK_MS, s) });
  if (r.key === 'late' || castSdk.err) { const why = r.key === 'late' ? 'cast library did not load' : castSdk.err; castSdk.tried = false; throw new Error(why); }   // the next tap tries again
}
// the Cast buttons are the standard cast icon (Material Design icon "cast", Apache 2.0); the words live in the hint
// line: "Cast to TV - <state>". Chrome's OWN cast button inside the <video> controls cannot appear for this stream:
// Chromium marks every source incompatible with remote playback until its demuxer proves it (see the README).
function castHint(txt) { $('tvCastHint').textContent = `${T.tvCast} - ${txt}`; }
let castFlowMs = CAST_FLOW_TIMEOUT_MS;                                       // test hook shortens it
/** Both Cast buttons follow castS: greyed with the wait icon while the tap flow runs or a picker request is open. */
function renderCastButtons() {
  const b = castButtons(castS);
  for (const id of ['tvCast', 'tvCastOverlay']) { const el = $(id); el.disabled = b.disabled; el.classList.toggle('busy', b.busy); }
}
let castTvMs = CAST_TV_WAIT_MS;                                              // test hook shortens it
const castBudget = (ph) => (ph === 'waiting' || ph === 'buffering' ? castTvMs : ph === 'loading' || ph === 'looking' ? castFlowMs : 0);
function castSheetCtx() { return { phase: castS.phase, dev: castS.dev, tvT: castS.tvT, ...castProgress(castS, Date.now(), castBudget(castS.phase)) }; }
/** The flow is over; the sheet keeps the result until the user closes it, the buttons come back now. */
function castSettleUi(result, hint) { castSettle(castS, result); castHint(hint); renderCastButtons(); updateSheet('casting'); log(`cast: settled -> ${result}`); }
// Cast picker rules live in cast-logic.js over the one `castS` object (why: a
// picker opened before Chrome finished discovering TVs never settles, and a
// second request while one is pending fails with invalid_parameter until the
// page reloads - both phones, 2026-09-20). The library's events only feed
// latches: `castFlip` (discovery has spoken) and `castTv` (each player state the
// TV reports); the one flow per tap below waits on them.
const castFlip = new Flag(false);
const castTv = new Channel();
let castPlayer = null;
/** Every player state the TV reports, from the RemotePlayer events and the media-session poll alike: queued for the
 *  flow in flight (it decides; a TV state with no flow running only shows in the hint and the log). */
function castTvSeen(playerState, idleReason, t) { if (castRun !== null) castTv.push({ st: playerState, idle: idleReason, t: t || 0 }); }
function wireCastState() {
  if (castWired) return; castWired = true;
  const ctx = cast.framework.CastContext.getInstance();
  ctx.setOptions({ receiverApplicationId: chrome.cast.media.DEFAULT_MEDIA_RECEIVER_APP_ID, autoJoinPolicy: chrome.cast.AutoJoinPolicy.ORIGIN_SCOPED });
  ctx.addEventListener(cast.framework.CastContextEventType.CAST_STATE_CHANGED, (e) => {
    log(`cast: state ${e.castState}`);
    const S = cast.framework.CastState;
    if (onCastStateEvent(castS, e.castState)) castFlip.set(true);           // the library's own level (counters of what it said), then the latch
    if (castStateUi(castS) === 'sheet') { updateSheet('casting'); renderCastButtons(); return; }   // the flow owns the hint and the buttons meanwhile
    if (e.castState === S.NO_DEVICES_AVAILABLE) castHint(T.tvCastNone);
    else if (e.castState === S.NOT_CONNECTED) castHint(T.tvCastReady);
    else if (e.castState === S.CONNECTING) castHint(T.tvCastConnecting);
    else if (e.castState === S.CONNECTED) { const sess = ctx.getCurrentSession(); castHint(T.tvCastConnected(sess ? sess.getCastDevice().friendlyName : '')); }
  });
  ctx.addEventListener(cast.framework.CastContextEventType.SESSION_STATE_CHANGED, (e) => log(`cast: session ${e.sessionState}${e.errorCode ? ' error=' + e.errorCode : ''}`));
  castPlayer = new cast.framework.RemotePlayer();
  const pc = new cast.framework.RemotePlayerController(castPlayer);
  const E = cast.framework.RemotePlayerEventType;
  const rep = tvLogState();
  const report = (why) => {
    const sess = ctx.getCurrentSession(), ms = sess && sess.getMediaSession(), dev = sess ? sess.getCastDevice().friendlyName : '';
    const st = castPlayer.playerState || '-', idle = ms && ms.idleReason ? ms.idleReason : '', t = Math.round(castPlayer.currentTime || 0);
    const url = castPlayer.mediaInfo ? String(castPlayer.mediaInfo.contentId).slice(-40) : '';
    const say = tvLogDecision(rep, { st, idle, loaded: castPlayer.isMediaLoaded, url, t });   // a line when the state changes or the TV's clock jumps back - not every second (3,798 lines on 2026-12-02)
    if (say) log(`cast: ${say === 'restart' ? 'the TV restarted the stream - ' : ''}${why} player=${st}${idle ? ' idle=' + idle : ''} loaded=${castPlayer.isMediaLoaded} t=${t}s${url ? ' url=' + url : ''}`);
    if (castPlayer.isConnected && sess) castHint(idle === 'ERROR' ? T.tvCastTvError(dev) : T.tvCastState(dev, st));
    castTvSeen(castPlayer.playerState, idle, castPlayer.currentTime);
  };
  pc.addEventListener(E.PLAYER_STATE_CHANGED, () => report('player state'));
  pc.addEventListener(E.IS_MEDIA_LOADED_CHANGED, () => report('media loaded change'));
  pc.addEventListener(E.MEDIA_INFO_CHANGED, () => report('media info change'));
}
/** Every status the TV reports for the loaded media. The 2026-09-28 log: the TV's media session appears only
 *  with its FIRST status update, 19 s after the load was accepted (its player buffered the growing MP4 that long
 *  before PLAYING), so "no media session right after the load" is normal, not a failure - the poll waits for it,
 *  and only CAST_NO_MEDIA_MS without one says the TV reported nothing playing. One watcher: the next load ends the
 *  last one. */
let castWatch = null;
async function watchCastMedia(sess) {
  if (castWatch) castWatch.abort();
  const ac = new AbortController(); castWatch = ac;
  const t0 = Date.now(), seen = tvLogState(); let attached = false;
  const line = (why, alive, m) => {
    const t = (m.getEstimatedTime ? m.getEstimatedTime() : m.currentTime) || 0;
    if (m.playerState) castTvSeen(m.playerState, m.idleReason, t);
    const say = tvLogDecision(seen, { st: m.playerState || '-', idle: m.idleReason || '', loaded: alive !== false, url: '', t: Math.round(t) });
    if (!say && why !== 'status') return;                                      // 4,729 "tv update" lines on 2026-12-02: only changes now
    log(`cast: tv ${say === 'restart' ? 'restarted the stream - ' : ''}${why} +${Math.round((Date.now() - t0) / 1000)}s: player=${m.playerState || '-'}${m.idleReason ? ' idle=' + m.idleReason : ''} t=${Math.round(t)}s${alive === false ? ' alive=false' : ''}`);
  };
  try {
    for (;;) {
      const m = sess.getMediaSession && sess.getMediaSession();
      if (m && !attached) {
        attached = true; log(`cast: tv media session ${Math.round((Date.now() - t0) / 1000)} s after the load`);
        try { m.addUpdateListener((alive) => line('update', alive, m)); } catch (e) { log(`cast: no update listener: ${e.message}`); }
        line('status', true, m);
      } else if (m) line('poll', true, m);
      else if (Date.now() - t0 >= castTvMs) { log(`cast: no media session ${Math.round(castTvMs / 1000)} s after the load`); if (castRun === null) castHint(T.tvCastNoMedia); return; }   // a flow in flight settles it itself
      if (Date.now() - t0 > 120000 || !sess.getMediaSession) return;
      await sleep(3000, ac.signal);
    }
  } catch (e) { if (!isAbort(e)) log(`cast: media watch ended: ${e.message}`); }
  finally { if (castWatch === ac) castWatch = null; }
}
// A 6 s H.264 test pattern (baseline profile, progressive MP4) served next to the app: if the TV plays this and not our
// live stream, the stream is the problem, not the TV, the session or the host. Google's sample buckets were not
// reachable from the build sandbox (403), so the file is ours.
const CAST_TEST_URL = new URL('./test-tv.97e49c21.mp4', import.meta.url).href;
/** Every message the TV sends on the media namespace (MEDIA_STATUS, LOAD_FAILED with detailedErrorCode, ...): the
 *  receiver's own words on why a load failed, which the RemotePlayer events never carried (2026-09-27 log). */
function listenCastMedia(sess) {
  if (sess.__batrayMediaListener) return;
  try {
    const raw = sess.getSessionObj ? sess.getSessionObj() : null;
    const add = raw && raw.addMessageListener ? raw.addMessageListener.bind(raw) : sess.addMessageListener ? sess.addMessageListener.bind(sess) : null;
    if (!add) { log('cast: no message listener on this session'); return; }
    add('urn:x-cast:com.google.cast.media', (ns, msg) => log(`cast: tv message ${String(msg).slice(0, 600)}`));
    sess.__batrayMediaListener = true;
  } catch (e) { log(`cast: media message listener refused: ${e.message}`); }
}
// ---- Cast in the Android app: its own cast library finds the TVs and hands one the link; the same sheet, phases and
// budgets as below, read from the app's state ----
let appCastRun = false, appCastSaid = '';
/** Once a second, when no tap's flow runs: the TV card says what the TV does now, also after its session ended. */
function appCastFollow() {
  const c = APP.cast(), said = c.dev ? T.tvCastState(c.dev, c.player || '-') : '';
  if (appCastRun || said === appCastSaid) return;
  appCastSaid = said; castHint(said || T.tvCastLoads);
}
async function appCast(testVideo) {
  if (appCastRun || (!testVideo && !tvNow())) return;
  appCastRun = true; appCastSaid = '?';
  try { await appCastFlow(testVideo); } catch (e) { log(`ERROR cast: ${e && e.message ? e.message : e}`); } finally { appCastRun = false; if (castS.busy) castFlowEnd(castS); APP.castLook(false); }
  // eslint-disable-next-line house/ui-after-await -- the buttons follow castS, the one cast state, whoever ended the flow
  renderCastButtons();
}
async function appCastFlow(testVideo) {
  const left = new AbortController();
  APP.castLook(true); castHint(T.castLooking);
  const pick = openSheet('castPick'); void pick.finally(() => left.abort());
  void every(20000, () => APP.castLook(true), { first: 20000, signal: left.signal, onError: jobError('cast search') }).catch(() => {});   // the app's search ends by itself
  void every(500, () => updateSheet('castPick'), { signal: left.signal, onError: jobError('cast list') }).catch(() => {});
  const id = await pick;
  if (id === 'end') { APP.castEnd(); log('cast: ended by the user'); castHint(T.tvCastReady); return; }
  const now = tvNow();
  if (!id || id === 'cancel') { log('cast: no TV picked'); castHint(T.tvCastCancelled); return; }
  if (!testVideo && !now) { castHint(T.tvCastStreamEnded); toast(T.tvCastStreamEnded, 9000); return; }
  const n = APP.castPlay(id, testVideo ? CAST_TEST_URL : now.mp4Url, testVideo ? 'BatRay TV test pattern (6 s)' : `BatRay · ${shareS.name || (active ? active.label : '')}`, !testVideo);
  castFlowStart(castS, Date.now(), 'sending'); castS.dev = ''; castFlowPhase(castS, 'waiting', Date.now()); renderCastButtons();
  let shut = false; void openSheet('casting').finally(() => { shut = true; });
  for (let told = false; !shut; await sleep(500)) {
    const c = APP.cast();
    if (c.n === n) { castS.dev = c.dev || castS.dev; castS.tvT = c.t; }
    if (told) { updateSheet('casting'); continue; }
    if (!n || (c.n === n && c.why)) { closeSheet('done', 'failed'); const m = T.tvCastFailed(T.app.castWhy[c.why] || T.app.castWhy.refused); castHint(m); toast(m, 9000); return; }
    const v = c.n === n ? castTvUpdate(castS, c.player, c.idle) : 'none';
    if (v === 'playing') { told = true; castSettleUi('playing', T.tvCastState(castS.dev, 'PLAYING')); }
    else if (v === 'error') { told = true; castSettleUi('error', T.tvCastTvError(castS.dev)); }
    else if (castProgress(castS, Date.now(), castTvMs).timedOut) { told = true; castSettleUi('nomedia', T.tvCastNoMedia); }
    else { if (v === 'buffering') castFlowPhase(castS, 'buffering'); castHint(T.tvCastConnected(castS.dev)); updateSheet('casting'); }
  }
}
/** The cast flow in flight, one per tap (a promise is a handle): `stage` 'active' (the sheet follows it),
 *  'detached' (the user cancelled, but Google's library still holds a picker request or a load that cannot be taken
 *  back - its late answer still sends the stream, hint only) or 'settled' (the sheet shows the result until closed). */
let castRun = null;
async function settled(p) { try { return { ok: true, value: await p }; } catch (error) { return { ok: false, error }; } }
function castToTv(opts = {}) {
  if (APP) { void appCast(!!opts.test); return; }
  const testVideo = !!opts.test;
  if (!testVideo && !(tvNow() && tvNow().url)) return;
  if (castRun !== null) {
    if (castRun.stage !== 'settled') { log(`cast: tap -> ${castRun.stage === 'active' ? 'busy' : 'pending (the last request is still open in the cast library)'}`); if (castRun.stage === 'detached') castHint(T.tvCastPending); return; }
    castRun.ac.abort();                                                     // a result on show: the new tap takes over
  }
  if (!castTapAllowed(castS)) { log('cast: tap -> busy'); return; }
  const run = { ac: new AbortController(), stage: 'active', task: null };
  castRun = run;
  run.task = castOwn(run, testVideo);
}
async function castOwn(run, testVideo) {
  try { await castFlow(run, testVideo, run.ac.signal); }
  catch (e) { if (!isAbort(e)) log(`ERROR cast flow: ${e && e.message ? e.message : e}`); }
  // eslint-disable-next-line house/ui-after-await -- the buttons follow castS, the one cast state, whoever ended the flow
  finally { if (castRun === run) castRun = null; renderCastButtons(); }
}
/** One tap, start to end, straight through: load the library, wait for discovery, the picker, the load, the TV's
 *  player, then the result until the sheet is closed. Every wait is one select over the work, the sheet closing and
 *  a 500 ms tick that moves the progress bar and enforces each phase's budget (cast-logic decides). */
async function castFlow(run, testVideo, signal) {
  const loadedBeforeTap = !!(window.cast && window.cast.framework);
  castFlowStart(castS, Date.now(), 'loading'); renderCastButtons(); castHint(T.castLoading);
  castTv.clear();
  const sheet = openSheet('casting');                                        // resolves when the sheet closes: Cancel, Close, tap outside, Back
  async function wait(arm, { budget = true } = {}) {
    for (;;) {
      const r = await select(signal, { done: arm, closed: () => sheet, tick: (s) => sleep(500, s) });
      signal.throwIfAborted();                                               // a newer tap took over while this turn was settling
      if (r.key !== 'tick') return r;
      if (budget && castProgress(castS, Date.now(), castBudget(castS.phase)).timedOut) return { key: 'timeout', value: null };
      updateSheet('casting');
    }
  }
  const phase = (ph, hint, now) => { if (castS.busy) { castFlowPhase(castS, ph, now); updateSheet('casting'); } castHint(hint); };   // a detached flow only writes the hint
  const end = (why, hint) => {
    if (castS.busy) { castFlowEnd(castS); renderCastButtons(); }
    castHint(hint);
    if (uiS.sheet && uiS.sheet.kind === 'casting') closeSheet('done', why);
  };
  /** The sheet closed while Google's library holds the request: the flow ends for the user, the library's answer is
   *  still awaited (hint only). */
  async function outlive(r, p) {
    if (r.key !== 'closed') return r;
    log(`cast: cancelled by the user (${castS.phase})`);
    end('cancel', castS.phase === 'picking' ? T.tvCastStuck : T.tvCastCancelled);
    run.stage = 'detached';
    return select(signal, { done: () => p });
  }
  try {
    const sdk = settled(loadCastSdk(signal));                                // once: wait() re-arms every tick, an arm that starts work would start it again (F12)
    let r = await wait(() => sdk);
    if (r.key === 'closed') { log(`cast: cancelled by the user (${castS.phase})`); end('cancel', T.tvCastCancelled); return; }
    if (r.key === 'timeout') { log(`cast: Google's cast library did not load within ${Math.round(castFlowMs / 1000)} s`); end('timeout', T.tvCastNoLib); return; }
    if (!r.value.ok) throw r.value.error;
    wireCastState();
    const ctx = cast.framework.CastContext.getInstance();
    const inp = () => ({ loadedBeforeTap, hasSession: !!ctx.getCurrentSession(), activationActive: navigator.userActivation ? navigator.userActivation.isActive : undefined, now: Date.now() });
    let d = castTapDecision(castS, inp());
    if (d.action === 'wait-discovery') {
      phase('looking', T.castLooking);
      const flipBy = deadline(d.ms);                                          // one deadline for the whole wait: wait() re-arms every 500 ms tick, and a fresh
      r = await wait((s) => castFlip.wait(true, { signal: s, ms: flipBy.left() }));   // ms per arm never ran out - every first tap hit the 20 s timeout (2026-12-02 log)
      if (r.key === 'closed') { log(`cast: cancelled by the user (${castS.phase})`); end('cancel', T.tvCastCancelled); return; }
      if (r.key === 'timeout') { log(`cast: no TV list within ${Math.round(castFlowMs / 1000)} s (${castS.phase})`); end('timeout', T.tvCastTimeout); return; }
      d = castAfterDiscovery(castS, inp());
    }
    log(`cast: tap -> ${d.action}${d.why ? ' (' + d.why + ')' : ''}${d.ageS !== undefined ? ' ' + d.ageS + ' s' : ''} (events=${castS.events} flipped=${castS.flipped} state=${castS.castState} net=${netType() || '?'})`);
    if (d.action === 'pending') { end('done', T.tvCastPending); return; }
    if (d.action === 'no-devices') { end('done', T.tvCastNone); return; }
    if (d.action === 'tap-again') { end('done', d.why === 'discovery' ? T.tvCastTimeout : T.tvCastTapAgain); return; }
    if (d.action === 'request') {
      phase('picking', T.tvCastPick); const mine = castRequestStarted(castS, Date.now()); renderCastButtons();
      const req = settled(ctx.requestSession());
      try { r = await outlive(await wait(() => req, { budget: false }), req); }
      // eslint-disable-next-line house/ui-after-await -- castS is the one cast state; the buttons follow it after the request ends, whatever happened meanwhile
      finally { castRequestEnded(castS, mine); renderCastButtons(); }
      if (!r.value.ok) throw r.value.error;
    }
    const sess = ctx.getCurrentSession();
    if (!sess) throw new Error('no cast session');
    phase('sending', T.castSending);
    listenCastMedia(sess);
    // The TV gets the stream as one growing MP4 (video/mp4, live), the same path its player took for the test
    // pattern; the HLS playlist stays for TV browsers and VLC (the receiver's HLS player refused it, 2026-09-27/28).
    const now = tvNow();                                                    // the TV list has no time limit: the stream may have ended meanwhile (F10)
    if (!testVideo && !now) { log('cast: the TV stream ended while the TV list was open'); end('done', T.tvCastStreamEnded); toast(T.tvCastStreamEnded, 9000); return; }
    const info = testVideo ? new chrome.cast.media.MediaInfo(CAST_TEST_URL, 'video/mp4') : new chrome.cast.media.MediaInfo(now.mp4Url, 'video/mp4');
    info.streamType = testVideo ? chrome.cast.media.StreamType.BUFFERED : chrome.cast.media.StreamType.LIVE;
    info.metadata = new chrome.cast.media.GenericMediaMetadata(); info.metadata.title = testVideo ? 'BatRay TV test pattern (6 s)' : `BatRay · ${shareS.name || (now && now.remote && now.pack ? now.pack : active ? active.label : '')}`;
    const lreq = new chrome.cast.media.LoadRequest(info); lreq.autoplay = true;
    const load = settled(sess.loadMedia(lreq));
    r = run.stage === 'active' ? await outlive(await wait(() => load, { budget: false }), load) : await select(signal, { done: () => load });
    if (!r.value.ok) throw r.value.error;
    const rc = r.value.value;                                                // CAF resolves with an error code on some failures instead of rejecting
    const dev = sess.getCastDevice ? sess.getCastDevice().friendlyName : '';
    log(`cast: loadMedia(${testVideo ? 'test video' : 'stream mp4'}) resolved with ${rc === undefined || rc === null ? 'no error' : JSON.stringify(rc)} on "${dev}"${testVideo ? '' : ` (${tvNow() ? tvNow().segs : 0} segments on the relay${tvNow() && tvNow().remote ? ', made by the reader' : ''})`} - watching its player state`);
    if (rc) throw new Error(`load refused: ${JSON.stringify(rc)}`);
    castS.dev = dev;
    castTv.clear();                                                          // what the TV said while the load was in flight was about the OLD media (F7); the watcher pushes the current state next
    void watchCastMedia(sess);
    if (run.stage !== 'active') { log('cast: the stream is sent although the user had cancelled - the hint follows the TV, the sheet stays away'); castHint(T.tvCastConnected(dev)); return; }
    phase('waiting', T.tvCastConnected(dev), Date.now());                    // the sheet stays: the TV's player state shows here until it plays (or a minute passes)
    for (;;) {
      r = await wait((s) => castTv.ready({ signal: s }));
      if (r.key === 'closed') { log(`cast: sheet closed by the user while ${castS.phase}`); castFlowEnd(castS); renderCastButtons(); return; }   // the user stops watching; the TV keeps playing
      if (r.key === 'timeout') { log(`cast: the TV showed nothing playing within ${Math.round(castTvMs / 1000)} s`); castSettleUi('nomedia', T.tvCastNoMedia); break; }
      const m = castTv.take(); castS.tvT = Math.round(m.t);
      const v = castTvUpdate(castS, m.st, m.idle);
      if (v === 'playing') { castSettleUi('playing', T.tvCastState(castS.dev, 'PLAYING')); break; }
      if (v === 'error') { castSettleUi('error', T.tvCastTvError(castS.dev)); break; }
      if (v === 'buffering') { if (castS.phase !== 'buffering') log('cast: TV player buffering'); castFlowPhase(castS, 'buffering'); updateSheet('casting'); }
    }
    // settled: the sheet keeps the result (and the TV's playing time) until the user closes it; a new tap takes over
    run.stage = 'settled';
    for (;;) {
      r = await wait((s) => castTv.ready({ signal: s }), { budget: false });
      if (r.key === 'closed') { castFlowEnd(castS); return; }
      castS.tvT = Math.round(castTv.take().t); updateSheet('casting');
    }
  } catch (e) {
    if (isAbort(e)) throw e;
    const msg = e && (e.message || e.code || String(e));
    const kind = castErrorDecision(msg);
    if (kind === 'closed') { log('cast: picker closed without a choice'); end('done', T.tvCastReady); return; }
    log(`cast: ${msg}${e && e.description ? ' - ' + e.description : ''}`);
    if (kind === 'stuck') { end('done', T.tvCastStuck); toast(T.tvCastStuck, 9000); return; }
    end('done', T.tvCastFailed(msg));
    toast(T.tvCastFailed(msg), 9000);
  } finally { if (!signal.aborted && castS.busy) end('done', T.tvCastReady); }
}
// every button and note of the TV card and the toolbar follow tvS (tv-logic.js)
let tvTickAt = performance.now();
void every(1000, () => {
  const t = performance.now(), gap = t - tvTickAt; tvTickAt = t;
  if (tvRemote) tvRemote.at = tvHeardAt(tvRemote.at, gap, !!(viewer && viewer.state.sig));   // time this page could not hear does not count (G1)
  if (tvRemote && tvRemoteGone(tvRemote.ageMs, t - tvRemote.at)) remoteTvOff('no word from the reader for over a minute');   // F2
  if (APP) appCastFollow();
  const s = tvNow();
  if (!s) return;
  renderPreview();
  if (s.remote) drawRemoteFrame();                                         // drawn while the canvas shows: before the player plays, or when it never does (M2)                                                         // the stall grace expires without a player event
}, { onError: jobError('tv preview') });
function renderTvButtons() {
  const b = tvButtons(tvS);
  $('tv').classList.toggle('on', b.on); $('tv').classList.toggle('busy', b.busy); $('tv').setAttribute('aria-pressed', b.on); $('tv').title = b.on ? T.tvOnTitle : b.busy ? T.tvBusyTitle : ($('tv').dataset.title || '');
  $('tvStart').hidden = b.startHidden; $('tvStart').disabled = b.startDisabled; $('tvStop').hidden = b.stopHidden; $('tvRes').disabled = b.resDisabled;
  $('tvLive').hidden = b.liveHidden; $('tvNote').hidden = b.noteHidden;
  $('tvPanel').hidden = b.panelHidden; if (!b.panelHidden) $('tvPanel').open = true;
}
/** A stream's state: painted only while it is THE stream (an old one emits while it drains after a stop); a stream
 *  whose encoder kept failing has stopped itself, and the card follows. */
function tvStateSeen(t, st) {
  if (tv !== t) return;
  renderTv();
  if (t.died) { void stopTv(tvDiedWhy(t.diedKind)); return; }        // the true reason, for the log and the viewers (V2)
  void publishTv();                                                         // viewers follow the reader's stream (throttled: tvInfoDue)
  if (tvIdleDecision(tvReqS, { running: !!st.live, subs: st.subs, pullAgeS: st.pullAgeS, now: performance.now() }) === 'stop') { log('tv: no TV has been on the stream a viewer asked for in 3 min - stopping it'); void stopTv('no TV watching'); }
}
/** @param {{ local?: boolean, test?: boolean, byViewer?: boolean, fallback?: string, res?: string, pack?: string, [k: string]: any }} [opts] */
async function startTv(opts = {}) {
  if (tv) return tv.state.url;
  if (viewMode && !opts.local && !opts.test) return startTvViaReader();      // a viewer asks the reader first (0.9.110)
  if (!opts.byViewer) tvReqS.by = viewMode ? 'self' : 'reader';
  const d = tvStartDecision(tvS);
  log(`tv: start -> ${d.action}${d.why ? ' (' + d.why + ')' : ''}`);
  if (d.action !== 'start') return null;
  renderTvButtons();
  const [w, h] = (opts.res || $('tvRes').dataset.value).split('x').map(Number);
  const local = $('tvLocal'), lctx = local.getContext('2d', { alpha: false });
  const onReader = !viewMode;                                                // the reader shares its uplink with the live readings: they go first, and at most 3 segments wait
  const packLabel = opts.pack && packByLabel(opts.pack) ? opts.pack : '';     // a viewer's request names the pack it looks at (M1)
  tvReqS.pack = packLabel;
  const streamOpts = { ...opts }; delete streamOpts.pack;                    // the stream itself takes no pack
  const t = new TvStream({ width: w, height: h, model: () => tvModel(packByLabel(packLabel) || active), log, onState: (st) => tvStateSeen(t, st), onFrame: (c) => { if (!local.hidden) lctx.drawImage(c, 0, 0, local.width, local.height); },
    ...(onReader ? { queueMax: 3, yieldTo: () => (publisher ? publisher.backlog() : 0) } : {}), ...streamOpts });
  tv = t; tvReqS.startedAt = performance.now(); tvReqS.tvSeenAt = 0;            // before start(): its first state already goes through the idle check
  try {
    const url = await t.start();
    if (tv !== t) return null;                                          // cancelled from the toolbar meanwhile
    tvPreviewArmed = !opts.byViewer; tvStarted(tvS); renderTvButtons(); castHint(T.tvCastLoads); renderTv(); syncWake();
    if (!opts.byViewer) toast(opts.fallback ? T.tvMadeHere(opts.fallback) : T.tvStarting, 9000);
    tvInfoLast = null; void publishTv();
    return url;
  } catch (e) {
    if (tv !== t) return null;                                          // cancelled: its own toast already said so
    log(`tv failed: ${e.message}`); toast(e.code === 'nocodec' ? T.tvNoCodec : T.tvFailed(e.message), 9000);
    tv = null; tvStartFailed(tvS); renderTvButtons(); try { await t.stop(); } catch {}
    throw e;
  }
}
function cancelTv() {
  if (!tv) {
    if (tvAsk) {                                                            // the ask ends at once; the reader is told too (F6b)
      const w = endAsk(); tvStartFailed(tvS); renderTvButtons(); log('tv: cancelled while asking the reader'); toast(T.cancelled, 4000);
      if (w.act === 'start') void tellReaderStop(w.nonce);
    }
    return;
  }
  const t = tv; tv = null; renderTvButtons();
  log('tv: cancelled while starting');
  t.stop().catch(() => {});
  syncWake(); toast(T.cancelled, 4000);
}
async function stopTv(why = 'card') {
  if (!tv) { if (tvRemote) void stopTvViaReader(); return; }               // a viewer: the reader's stream
  const t = tv; tv = null; tvStopped(tvS); renderTvButtons();
  log(`tv: stop (${why})`);
  tvInfoLast = null; void publishTv({ why: tvOffWhy(why) });               // viewers learn at once, and why (G10)                                      // viewers learn at once that the stream is gone
  await t.stop();
  if (!tv) { tvPreviewArmed = false; unloadPreview($('tvVideo')); $('tvQr').hidden = true; }    // unless a newer stream owns the card by now
  // a stream that ended itself says why; a viewer's own stream is not the reader's (V2, W1)
  syncWake(); toast(['no TV watching', 'encoder failed', 'picture stopped', 'relay dropped it'].includes(why) ? (viewMode ? T.tvOwnEnded(tvOffWhy(why)) : T.tvRemoteEnded(tvOffWhy(why))) : T.tvStopped, why === 'card' || why === 'toolbar' ? 5000 : 9000);   // a stream that ended itself says why (V2)
}
// ---- The reader makes the TV stream (0.9.110; decisions in tv-logic.js). The reader: a viewer's request (decrypted
// by the Publisher) starts, answers or stops its stream; its `tv` message (retained) tells every viewer where the
// stream is. A viewer: asks, waits TV_ANSWER_MS for the answer, and makes the stream itself when the reader cannot. ----
const tvReqS = tvReqState();
const tvReqLog = reqGateState(), tvReqAnsLog = reqGateState();                                            // ignored requests: the first few, then a count a minute (F4)
let tvInfoLast = null;                                                      // the reader: what it last told the viewers, and when (monotonic)
let tvRemote = null;                                                        // a viewer: the reader's stream as the reader last described it, + at (arrival, monotonic), ageMs (relay age then)
let tvAsk = null;                                                           // a viewer: the request waiting for its answer { act, nonce, got: Flag, info, cancelled }
let tvDismissed = null;                                                     // a viewer: the reader's stream the person closed here; its repeats leave the card closed (F3)
// A viewer: the reader's stream THIS tab started { id, of: the start's nonce } (G2, H1) - set only from the reader's answer
// that this request started it (`started`), kept for the tab's life; the stop names `of`, and the reader checks it.
let tvMine = (() => { try { const m = JSON.parse(sessionStorage.getItem('batray_tv_mine') || 'null'); return m && typeof m.id === 'string' && typeof m.of === 'string' ? m : null; } catch { return null; } })();
const setMine = (m) => { tvMine = m; try { if (m) sessionStorage.setItem('batray_tv_mine', JSON.stringify(m)); else sessionStorage.removeItem('batray_tv_mine'); } catch { /* private mode */ } };
let tvStartNonce = (() => { try { return sessionStorage.getItem('batray_tv_start') || ''; } catch { return ''; } })();   // a viewer: the nonce of its last start request (kept over a reload: K1)
const setStartNonce = (n) => { tvStartNonce = n; try { sessionStorage.setItem('batray_tv_start', n); } catch { /* private mode */ } };
const TV_ANSWER = (() => { const q = new URLSearchParams(location.search), ms = Number(q.get('tvanswerms')); return q.has('test') && ms > 0 ? ms : TV_ANSWER_MS; })();
const tvViewersOn = () => { try { return localStorage.getItem('batray_tv_viewers') !== '0'; } catch { return true; } };
const TV_LINK_WAIT_MS = 10000;                                              // a viewer's Start waits this long for its own socket before calling the reader offline
const newNonce = () => Math.random().toString(36).slice(2, 12) + Date.now().toString(36);
/** Ends the ask waiting here (Cancel, Stop, a newer ask): its wait wakes at once and does nothing more (F13). */
function endAsk() { const w = tvAsk; tvAsk = null; if (w) { w.cancelled = true; w.got.set(true); } return w; }
/** The reader tells the room about its stream (throttled; extra = the answer to one request). */
async function publishTv(extra = {}, to = null) {
  if (viewMode || !publisher) return;
  const info = tvInfo(tv ? tv.state : null, { by: tvReqS.by, pack: tvReqS.pack || (active ? active.label : ''), ...extra }), now = performance.now();
  if (to) { await publisher.publish({ k: 'tv', p: { id: '*', name: '*' }, t: Date.now(), v: info, once: true }, to); return; }   // an answer for one viewer: not retained, not broadcast (R2)
  if (!extra.nonce && !tvInfoDue(tvInfoLast, info, now)) return;
  tvInfoLast = { info, at: now };
  await publisher.publish({ k: 'tv', p: { id: '*', name: '*' }, t: Date.now(), v: info });
}
void every(TV_INFO_EVERY_MS, () => { if (tv) return publishTv(); return undefined; }, { onError: jobError('tv info') });   // repeated while it runs: a viewer takes a silent one for gone
async function tvRequest(v, from) {
  const now = performance.now(), live = !!(tv && tv.state.live);
  const d = tvReqDecision(tvReqS, { v, allowed: tvViewersOn(), running: live, starting: !!tv && !live, canEncode: typeof VideoEncoder !== 'undefined', now, from: from || '' });
  const what = `to ${v && v.act ? v.act : '?'} the TV stream`;
  if (d.act === 'ignore') { const l = reqDropLog(tvReqLog, `${what} (${d.why})`, now, 'tv'); if (l) log(l); return; }
  if (d.act === 'answer' || d.act === 'refuse') {                          // nothing changes here: a summarised line, an answer to the asker only (R2)
    const l = reqDropLog(tvReqAnsLog, `${what} -> ${d.act}${d.why ? ` (${d.why})` : ''}`, now, 'tv', 'answered', 'the stream as it is, or why not; nothing changed here'); if (l) log(l);
    await publishTv({ nonce: v.nonce, why: d.why || (d.act === 'answer' || live ? '' : 'failed') }, from || null);
    return;
  }
  log(`tv: a viewer asked ${what} -> ${d.act}${d.why ? ` (${d.why})` : ''}`);
  let why = d.why || '';
  let started = false;
  if (d.act === 'start') {
    tvReqS.by = 'viewer'; tvReqS.startNonce = v.nonce;
    try { if (await startTv({ byViewer: true, ...(v.res ? { res: v.res } : {}), ...(v.pack ? { pack: v.pack } : {}) })) { started = true; toast(T.tvStartedForViewer, 9000); } else why = 'cancelled'; } catch (e) { why = e && e.code === 'nocodec' ? 'nocodec' : 'failed'; }
  } else if (d.act === 'wait') {                                            // the stream is starting: answer when it is up (F5)
    const t = tv;
    let failed = false;
    try { await t.start(); } catch { failed = true; }                          // its own start says why
    if (!(tv && tv.state.live)) why = failed ? 'failed' : 'cancelled';
  } else if (d.act === 'stop') await stopTv('a viewer');
  if (v.act === 'start' && !why && !(tv && tv.state.live)) why = 'failed';  // a start is never answered "off" without a reason (F5)
  await publishTv({ nonce: v.nonce, why, started: started && !!(tv && tv.state.live) }, from || null);   // to the asker only: its nonce is what lets it stop the stream (V1); the room heard the plain broadcast
}
/** A viewer: the reader's stream is no longer there (its "off", or no word from the reader for over a minute). said =
 *  the reader's own off message: only then is a card closed here forgotten (G1); its reason is shown (G10). */
function remoteTvOff(why, said = null) {
  const was = tvRemote; tvRemote = null;
  if (said) { tvDismissed = null; setMine(null); }
  if (!was || tv) return;
  log(`tv: the reader's TV stream ended${why ? ` (${why})` : ''}`);
  tvPreviewArmed = false;
  if (tvS.phase === 'on') { tvStopped(tvS); renderTvButtons(); if (said) toast(T.tvRemoteEnded(said.why), 9000); }
  unloadPreview($('tvVideo')); $('tvQr').hidden = true;
}
/** A viewer: the reader's `tv` message. */
function tvInfoSeen(env) {
  const v = env.v;
  if (!tvInfoValid(v)) { log('tv: a malformed TV message from the reader - ignored'); return; }
  const ageMs = Math.max(0, (env.ageS || 0) * 1000), stale = v.on && tvRemoteGone(ageMs, 0);   // an old "off" is still the reader's word (H2)
  if (v.on && v.started && v.nonce && v.nonce === tvStartNonce) setMine({ id: v.id, of: v.nonce });   // the answer: this tab's request started it
  const info = stale ? { ...v, on: false } : v;
  if (tvAskSettled(tvAsk, info)) { tvAsk.info = info; tvAsk.got.set(true); }   // the ask paints the card when it ends (F7)
  if (tv) return;                                                           // this phone makes its own stream: the reader's does not take over the card
  if (!info.on) { remoteTvOff(stale ? 'no word from the reader for over a minute' : info.why || '', stale ? null : info); return; }
  if (tvRemote && tvRemote.id !== info.id) { log(`tv: the reader's TV stream is a new one (${info.id})`); tvPreviewArmed = false; unloadPreview($('tvVideo')); $('tvQr').hidden = true; }   // the old link is dead (H4)
  if (!tvRemote && !tvAsk) tvPreviewArmed = false;                         // a stream this page did not know: no player until a tap (K2)
  tvRemote = { ...info, at: performance.now(), ageMs };
  if (tvAsk || info.id === tvDismissed) return;                             // an ask in flight finishes the card; a card closed here stays closed
  if (tvS.phase !== 'on') { log(`tv: the reader's TV stream is on (${info.by || '?'})`); tvStarted(tvS); renderTvButtons(); castHint(T.tvCastLoads); }
  renderTv();
}
/** A viewer's Step 1: ask the reader; when it cannot, make the stream on this phone. */
async function startTvViaReader() {
  const d = tvStartDecision(tvS);
  log(`tv: start -> ${d.action}${d.why ? ' (' + d.why + ')' : ''}`);
  if (d.action !== 'start') return null;
  tvDismissed = null;
  if (tvRemote) { tvPreviewArmed = true; tvStarted(tvS); renderTvButtons(); renderTv(); castHint(T.tvCastLoads); return tvNow().url; }   // already running: nothing to ask
  if (!viewer) { tvStartFailed(tvS); return startTv({ local: true, fallback: 'offline' }); }
  renderTvButtons(); $('tvLive').hidden = true;
  endAsk();
  const w = { act: 'start', nonce: newNonce(), got: new Flag(false), info: null, cancelled: false };
  tvAsk = w; setStartNonce(w.nonce);
  const note = $('tvAskNote'); note.textContent = viewer.state.live ? T.tvAskingReader : T.tvWaitingLink; note.hidden = false;   // where the person can see it (G4)
  try {
    // This phone's own socket may be reopening (back in the tab, a network blink): wait for the link before
    // calling the reader offline (G5). Cancel ends the wait (endAsk).
    const link = deadline(TV_LINK_WAIT_MS);
    if (!viewer.state.live) log(`tv: waiting up to ${TV_LINK_WAIT_MS / 1000} s for the link to the reader`);
    while (!w.cancelled && !viewer.state.live && link.left() > 0) await sleep(250);
    if (w.cancelled) return null;
    if (!viewer.state.live) { if (tvAsk === w) tvAsk = null; log('tv: the reader is not online - this phone makes the TV stream'); tvStartFailed(tvS); return startTv({ local: true, fallback: 'offline' }); }
    if (!tvReaderCanMake(readerVersion)) { if (tvAsk === w) tvAsk = null; log(`tv: the reader runs BatRay ${readerVersion}, which cannot make the TV stream - this phone makes it`); tvStartFailed(tvS); return startTv({ local: true, fallback: 'old' }); }
    note.textContent = T.tvAskingReader;
    let sent = false;
    const res = $('tvRes').dataset.value;                                    // the resolution picked here goes to the reader (G9)
    const pack = active ? active.label : undefined;                         // ... and the pack looked at here (M1)
    try { sent = await viewer.askTv({ act: 'start', nonce: w.nonce, res, ...(pack ? { pack } : {}) }); } catch (e) { log(`tv: the request could not be sent (${e.message})`); }
    if (sent && !w.cancelled) { log(`tv: asked the reader to make the TV stream at ${res} (waiting up to ${Math.round(TV_ANSWER / 1000)} s)`); await w.got.wait(true, { ms: TV_ANSWER }); }
    if (tvAsk === w) tvAsk = null;
    if (w.cancelled || tvS.phase !== 'starting') return null;              // cancelled or replaced meanwhile: only the ask that is still this one goes on (F13)
    const a = w.info;
    if (a && a.on) {
      if (!tvRemote) tvRemote = { ...a, at: performance.now(), ageMs: 0 };
      if (a.started && a.nonce === w.nonce) setMine({ id: a.id, of: w.nonce });   // this request started it: its Close may stop it (G2, H1)
      else if (!a.nonce && !(tvMine && tvMine.id === a.id && !tvMine.maybe)) setMine({ id: a.id, of: w.nonce, maybe: true });   // settled by the broadcast, the answer not seen (lost on a blink, K1): the reader decides at the stop
      log(`tv: the reader makes the TV stream (${a.id})`); tvPreviewArmed = true; tvStarted(tvS); renderTvButtons(); renderTv(); castHint(T.tvCastLoads); toast(T.tvStartingReader, 9000);
      return tvNow().url;
    }
    const why = !sent ? 'offline' : !a ? 'timeout' : a.why || 'failed';
    if (why === 'timeout') void tellReaderStop(w.nonce);                   // a late start there would run for nobody
    log(`tv: the reader cannot make the TV stream (${why}) - this phone makes it`);
    tvStartFailed(tvS);
    return startTv({ local: true, fallback: why });
  } finally { if (tvAsk === null || tvAsk === w) note.hidden = true; }
}
/** A viewer stops the reader's stream: only one this tab asked for (G2); one started on the reader, or asked for by
 *  another viewer, keeps running and only the card here closes. "Stopped" is said only on the reader's answer (F6). */
async function stopTvViaReader() {
  const was = tvRemote; tvRemote = null; tvPreviewArmed = false; tvStopped(tvS); renderTvButtons(); unloadPreview($('tvVideo')); $('tvQr').hidden = true;
  if (was) tvDismissed = was.id;
  if (was && was.by !== 'viewer') { tvRemote = was; log('tv: this stream was started on the reader - only the card here closes'); toast(T.tvReaderOwned, 8000); return; }   // still known: a Start here re-opens it at once (H1)
  const of = tvMine && was && tvMine.id === was.id ? tvMine.of : tvStartNonce;   // unsure (tvMine.maybe, or a reload during the answer: W2): this tab's last start - the reader decides, 'other' if not its
  if (was && !of) { tvRemote = was; log('tv: another viewer asked for this stream - only the card here closes'); toast(T.tvOtherOwned, 8000); return; }
  if (!viewer) return;
  endAsk();
  const w = { act: 'stop', nonce: newNonce(), got: new Flag(false), info: null, cancelled: false };
  tvAsk = w;
  let sent = false;
  try { sent = await viewer.askTv({ act: 'stop', nonce: w.nonce, of }); } catch (e) { log(`tv: the stop request could not be sent (${e.message})`); }
  if (sent && !w.cancelled) { log('tv: asked the reader to stop the TV stream'); await w.got.wait(true, { ms: TV_ANSWER }); }
  if (tvAsk === w) tvAsk = null;
  if (w.cancelled) return;
  const a = w.info;
  if (a && !a.on) { setMine(null); log('tv: the reader stopped the TV stream'); toast(T.tvStopped, 5000); return; }
  if (a && a.why === 'other') { tvRemote = was; log('tv: the reader says another viewer started this stream - only the card here closes'); toast(T.tvOtherOwned, 8000); return; }
  log(`tv: the reader did not confirm the stop (${!sent ? 'not sent' : a ? a.why || 'still on' : 'no answer'})`); toast(T.tvStopUnconfirmed, 9000);
}
/** Cancel while asking: the reader is told too, so it does not make a stream for nobody (F6b). */
async function tellReaderStop(of) {
  if (!viewer) return;
  try { if (await viewer.askTv({ act: 'stop', nonce: newNonce(), of })) log('tv: told the reader to stop (only a stream this ask started stops)'); else log('tv: the stop request could not be sent (no link)'); } catch (e) { log(`tv: the stop request could not be sent (${e.message})`); }
}
(function () {
  const RES_LABEL = { '1280x720': '720p', '1920x1080': '1080p' };
  const setRes = (r) => { if (!RES_LABEL[r]) return; $('tvRes').dataset.value = r; $('tvRes').textContent = RES_LABEL[r]; try { localStorage.setItem('batray_tv_res', r); } catch {} };
  try { setRes(localStorage.getItem('batray_tv_res')); } catch {}
  onTap($('tvRes'), 'tv resolution', pickTvRes);
  async function pickTvRes() { const r = await openSheet('res'); if (r) { setRes(r); log(`tv: resolution ${r}`); } }
  $('tv').dataset.title = $('tv').title; els.share.dataset.title = els.share.title;
  // the toolbar button: opens the card; sunk while streaming, and pressing it then stops the stream (toast)
  $('tv').addEventListener('click', () => {
    const d = tvTapDecision(tvS);
    log(`tv: tap -> ${d.action}${d.why ? ' (' + d.why + ')' : ''}`);
    if (d.action === 'stop') { void stopTv('toolbar'); return; }
    if (d.action === 'cancel') { cancelTv(); return; }
    renderTvButtons();
    if (d.action === 'open-panel') $('tvPanel').scrollIntoView({ block: 'start', behavior: 'smooth' });
  });
  $('tvLocal').addEventListener('click', () => { const s = tvNow(); if (s && tvS.phase === 'on' && canPlayHls() && !tvPreviewArmed) { tvPreviewArmed = true; log('tv: the stream player asked for on this phone'); renderTv(); } });
  $('tvPanel').querySelector('summary').addEventListener('click', () => { if (!$('tvPanel').open && tvNow() && tvS.phase === 'on') tvPreviewArmed = true; });   // only for a stream that is on (K2)   // the person opens the card: the stream player may load (F11)
  $('tvPanel').addEventListener('toggle', () => {
    const v = $('tvVideo'), open = $('tvPanel').open;
    const d = tvPreviewToggle(open, !!tvNow() && tvS.phase === 'on', !!v.getAttribute('src'));
    log(`tv: card ${open ? 'expanded' : 'collapsed'} -> ${d}`);
    if (d === 'unload') unloadPreview(v);
    else if (d === 'load') renderTv();
  });
  $('tvClose').addEventListener('click', (e) => {
    e.preventDefault(); e.stopPropagation();
    const d = tvCloseDecision(tvS);
    log(`tv: close -> ${d.action}`);
    if (d.action === 'stop') void stopTv('close'); else renderTvButtons();
  });
  $('tvStart').addEventListener('click', () => startTv().catch(() => {}));
  try { $('tvViewers').checked = tvViewersOn(); } catch { /* */ }
  $('tvViewers').addEventListener('change', () => { const on = $('tvViewers').checked; try { localStorage.setItem('batray_tv_viewers', on ? '1' : '0'); } catch { /* */ } log(`tv: viewers may ${on ? '' : 'not '}start the TV stream on this phone`); });
  $('tvStop').addEventListener('click', () => stopTv('card'));
  $('tvCast').addEventListener('click', () => castToTv());
  $('tvCastOverlay').addEventListener('click', () => castToTv());          // the same icon on the preview itself
  $('tvCastTest').addEventListener('click', () => castToTv({ test: true }));
  onTap($('tvCopy'), 'tv copy link', copyTvLink);
  async function copyTvLink() { const n = tvNow(); if (!n) return; try { await copyText(n.url); toast(T.linkCopied, 6000); } catch { toast(T.linkCopyManual, 8000); } }
  $('tvQrBtn').addEventListener('click', () => { const c = $('tvQr'), n = tvNow(); if (!n) return; if (c.hidden) { renderQr(n.url, c); c.hidden = false; } else c.hidden = true; });
  window.addEventListener('pagehide', () => { if (tv) { const t = tv; tv = null; tvStopped(tvS); t.stop(); } });
})();
if (window.__batrayTest) Object.assign(window.__batrayTest, {
  openSharePanel, beginShare, startTv, stopTv, castToTv, tvState: () => (tv ? tv.state : null), logLines: () => logLines.slice(), logHeaderLines, autoUpload, autoUpState: () => ({ ...autoUp }), logSeq: () => logSeq,
  wakeState: () => ({ lock: wakeS.held, drops: wakeS.drops, refusals: wakeS.refusals, video: wakeS.videoOn, mode: wakeS.mode }), castState: () => ({ ...castS }),
  shareState: () => ({ ...shareS }), tvUiState: () => ({ ...tvS }), histState: () => ({ ...histS, pending: pendingRows(), plot: !!histMem.plot, series: histMem.series ? histMem.series.s.t.length : 0 }), logState: () => ({ ...logS, pending: logS.pending.length }), logSet: (k, v) => { logS[k] = v; }, logLine: (m) => log(m), flushLog, setLogKeep, logList: () => hist.logList(), logRead: (n) => hist.logRead(n), downloadLogs, clearLogs, backupSettings, restoreSettings, resetSettings, renderStorage, memTick, appState, openBrowse, browseDelete, browseState: () => ({ ...browseS }), histSeed: async (rows) => { const byDay = new Map(); for (const r of rows) { const d = dayKey(r.t); byDay.set(d, (byDay.get(d) || []).concat([r])); } let n = 0; for (const [d, rs] of byDay) { const info = await hist.info(d); let id = info.maxId; const r = await hist.insert(d, rs.map((x) => ({ ...x, id: x.id || ++id }))); n += r.inserted; if (d === histS.day) { histS.nextId = Math.max(histS.nextId, id + 1); histS.todayRows = Math.max(histS.todayRows, id); histS.contig = (await hist.info(d)).contig; } } histS.days = await hist.days(); histMem.series = null; return n; }, remoteTake: (name, d, t, row) => { const p = packs.get(`r-${name}`) || addPack(new Pack(`r-${name}`, name, { remote: true })); p.remoteLive = true; return p.take(d, t, row); }, flushHistory, backupHistory, restoreHistory, histRequest, requestHistory, storeReceived, renderKnown, tarParse, clearHistory: freshHistory, maintainHistory, histList: () => hist.days(), histInfo: (d) => hist.info(d), histRows: (d, after, limit) => hist.rows(d, after, limit), histQuery: (q) => hist.query(q), histSlow: (ms) => hist.slow(ms), castTimeouts: (ms, tvMs) => { if (ms) castFlowMs = ms; if (tvMs) castTvMs = tvMs; }, castFlow: () => ({ busy: castS.busy, phase: castS.phase, requestAt: castS.requestAt }), renderTv: () => renderTv(), tvInfoSeen, tvRequest, tvNow, tvReq: () => ({ ...tvReqS }), activeLabel: () => (active ? active.label : null), histSpin: (ms) => hist.spin(ms), histCorrupt: (day) => hist.corrupt(day), histRestart: () => hist.b.restart(), histStats: () => hist.statsLine(), histInsert: (d, rows) => hist.insert(d, rows), histTimeouts: (t) => Object.assign(hist.timeouts, t), histStuckSilent: (ms) => { hist.stuckSilentMs = ms; }, histStatsRaw: () => JSON.parse(JSON.stringify(hist.stats)), histExport: (d) => hist.exportDay(d), gzipBytes, packIds: () => [...packs.keys()], cutState: () => { const c = cutFor(active); return { pct: c.pct, mode: c.mode, v: c.v, learn: c.learn, from: cutSet().from, loading: active ? active.learnLoading : false }; }, helloCut: (v) => helloCutSeen(v), tab: () => ({ id: TAB.id, how: TAB.how, why: TAB.why, role: TAB.role }), tabKey: (name) => tk(name), hasStores: async () => hist.stores(), connState: () => (active && active.cs ? { ...active.cs } : null),
  packNames: (id) => { const p = packs.get(id); return p ? [p.label, p.stored] : null; }, uiState: () => ({ ...uiS }), openSheet, closeSheet, setKeepAwake, rxHistFile, compatState: () => compatS, browserInfo: () => browserInfo, histLockOut: () => hist.lockOut(1000, new Error('test')), histOffState: () => ({ off: histOff(), text: $('histOff').textContent, grey: $('trendCard').classList.contains('histoff'), cardShown: !$('trendCard').hidden }), statusState: () => ({ ...statusS }), statusTick, pubLink: () => (publisher ? publisher.link : null), readerState: () => ({ ...readerS, gone: viewer ? viewer.state.gone : null, reader: viewer ? viewer.state.reader : null }), packData: () => (active ? active.data : null),
  tvFrame: (w, h) => { const c = document.createElement('canvas'); c.width = w; c.height = h; drawTvFrame(c.getContext('2d'), w, h, { tick: 3, ...tvModel() }); return c.toDataURL('image/png'); },
});

// ---- UI chrome (UI_GUIDELINES.md): bottom sheet, viewer tabs, Back, low power.
// Decisions in ui-logic.js over uiS; this code paints and talks to the history API. ----
const esc = (v) => String(v).replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
let sheetEnd = null, suppressPop = 0;   // the open sheet's latch {flag, result}: closing it sets the Flag once
/** End the open sheet's wait with `result` (null = dismissed). */
function endSheet(result) { const e = sheetEnd; sheetEnd = null; if (e) { e.result = result; e.flag.set(true); } }
async function sheetResult(e) { await e.flag.wait(true); return e.result; }
function sheetCtx() {
  const p = active;
  return { app: APP ? { version: APP.version, android: APP.android, find: findS, cast: APP.cast(), name: appS.name } : null, resume: resumeS.plan ? { plan: resumeS.plan, left: resumeS.left } : null, setup: { items: setupS.items || setupCheck(), mode: setupS.mode, facts: { browser: `${browserInfo.name} ${fmtVersion(browserInfo.version)} (${browserInfo.engine})`, os: browserInfo.os, getDevices: !!(navigator.bluetooth && typeof navigator.bluetooth.getDevices === 'function'), ver: APP_VERSION } }, reader: viewMode ? { model: readerModel(), status: readerS.status, live: !!(viewer && viewer.state.reader !== false) } : null, compat: compatS, d: p ? p.data : null, settings: p ? p.settings : null, iEmaV: p && p.iEma ? p.iEma.v : null, cutoffPct: cutFor(p).pct, est: cutFor(p).est, cutoffV: cutFor(p).mode === 'v' ? cutFor(p).v : null, upload: uploadS, cast: castSheetCtx(), browse: browseS, logFiles: logSummary(logS.files).files, logSize: fmtSize(logSummary(logS.files).bytes), setCount: Object.keys(settingsSnapshot(settingsEntries())).length, label: p ? p.label : '', lang: langCode, liveText: viewer ? els.viewTxt.textContent : (publisher ? els.liveTxt.textContent : ''), langs: Object.keys(I18N).map((k) => ({ code: k, name: I18N[k].langName })), res: $('tvRes').dataset.value, mode: wakeS.mode, histDays: histSum().days, histSize: fmtSize(histSum().bytes) };
}
/** Opens a sheet; resolves with the chosen option / action id, or null when dismissed. */
/** @returns {Promise<any>} the answer when the sheet closes (null = dismissed) */
let sheetOpenedAt = 0;                                           // a tap outside right after opening is a ghost tap (backdropDecision)
function openSheet(kind) {
  endSheet(null);                                                           // a sheet over a sheet: the first one is dismissed
  const m = sheetModel(kind, sheetCtx(), T), d = sheetOpen(uiS, kind);
  $('sheetTitle').textContent = m.title;
  const lead = $('sheetLead'); lead.textContent = m.lead || ''; lead.className = 'lead' + (m.tone ? ' ' + m.tone : ''); lead.hidden = !m.lead;
  const inp = $('sheetInput'); inp.hidden = m.input === undefined; if (!inp.hidden) { inp.value = m.input; inp.setAttribute('aria-label', m.title); }
  renderSheetProgress(m); renderSheetItems(m);
  $('sheetRows').innerHTML = m.rows.map(([k, v]) => `<div class="k">${esc(k)}</div><div class="v">${esc(v)}</div>`).join('');
  $('sheetOpts').innerHTML = m.options.map((o) => `<button type="button" data-opt="${esc(o.id)}"${o.on ? ' class="on"' : ''}>${esc(o.label)}</button>`).join('');
  $('sheetActs').innerHTML = m.actions.map((x) => `<button type="button" data-act="${esc(x.id)}" class="${x.primary ? 'demobtn' : 'linkbtn'}"${x.primary ? ' style="padding:10px 18px"' : ''}>${esc(x.label)}</button>`).join('');
  $('sheet').hidden = false; $('sheetBox').style.transform = ''; $('sheetBox').scrollTop = 0; sheetOpenedAt = performance.now();
  if (history.state && history.state.menu) { history.replaceState({ sheet: kind }, ''); menuSet(uiS, false); renderMenu(); } else if (!d.replace) history.pushState({ sheet: kind }, '');
  log(`ui: sheet ${kind}`);
  const e = { flag: new Flag(false), result: null }; sheetEnd = e;
  return sheetResult(e);
}
function renderSheetProgress(m) { const p = $('sheetProg'); p.hidden = m.progress === undefined; if (!p.hidden) $('sheetBar').style.width = `${m.progress}%`; }
function renderSheetItems(m) {
  const el = $('sheetItems'); const items = m.items || []; el.hidden = !items.length;
  if (items.length && items[0].kind === 'check') { delete el.dataset.html; renderCheckItems(el, items); return; }
  const html = items.map((i) => `<div class="item"><span class="nm">${esc(i.name)}</span><span class="sz">${esc(i.size)}</span>${i.up ? `<button type="button" class="stBtn" data-up="${esc(i.id)}">${esc(T.browseUpload)}</button>` : ''}${i.del ? `<button type="button" class="stBtn danger" data-del="${esc(i.id)}">${esc(T.browseDel)}</button>` : ''}${i.add ? `<button type="button" class="stBtn" data-add="${esc(i.id)}">${esc(i.addLabel || T.app.findAdd)}</button>` : ''}</div>`).join('');
  if (el.dataset.html !== html) { el.dataset.html = html; el.innerHTML = html; }   // a row drawn anew under a finger loses the tap
}
/** The checklist rows, built as nodes: a mark, the item, its state and how to fix it, and Done for a manual step. */
function renderCheckItems(el, items) {
  const MARK = { ok: '✓', done: '✓', missing: '✗', todo: '○', unknown: '?', off: '–' };
  el.replaceChildren(...items.map((i) => {
    const row = document.createElement('div'); row.className = `item ck ck-${i.state}`;
    const mark = document.createElement('span'); mark.className = 'mk'; mark.textContent = MARK[i.state] || '?';
    const body = document.createElement('div'); body.className = 'cb';
    const nm = document.createElement('div'); nm.className = 'cn'; nm.textContent = `${i.name} - ${i.size}`;
    body.append(nm);
    if (i.hint) { const h = document.createElement('div'); h.className = 'ch'; h.textContent = i.hint; body.append(h); }
    row.append(mark, body);
    if (i.tog) { const b = document.createElement('button'); b.type = 'button'; b.className = 'stBtn'; b.dataset.tog = i.id; b.textContent = i.togLabel; row.append(b); }
    if (i.fix) { const b = document.createElement('button'); b.type = 'button'; b.className = 'stBtn'; b.dataset.fix = i.id; b.textContent = i.fixLabel; row.append(b); }
    return row;
  }));
}
/** Refresh the open sheet's text and bar from the state (a progress sheet), without touching history. */
function updateSheet(kind) {
  if (!uiS.sheet || uiS.sheet.kind !== kind) return;
  const m = sheetModel(kind, sheetCtx(), T);
  const lead = $('sheetLead'); lead.textContent = m.lead || ''; lead.hidden = !m.lead;
  renderSheetProgress(m); renderSheetItems(m);
  const acts = m.actions.map((x) => `<button type="button" data-act="${esc(x.id)}" class="${x.primary ? 'demobtn' : 'linkbtn'}"${x.primary ? ' style="padding:10px 18px"' : ''}>${esc(x.label)}</button>`).join('');
  if ($('sheetActs').innerHTML !== acts) $('sheetActs').innerHTML = acts;       // a phase may add or drop Cancel
}
function closeSheet(result = null, why = 'dismiss') {
  const d = sheetClose(uiS);
  if (d.action !== 'close') return;
  $('sheet').hidden = true;
  endSheet(result);
  log(`ui: sheet ${d.kind} closed (${why}${result !== null ? ': ' + result : ''})`);
  if (history.state && history.state.sheet) { suppressPop++; history.back(); }   // drop the entry the open pushed
}
(function () {
  $('sheetBack').addEventListener('click', () => {
    const kind = uiS.sheet ? uiS.sheet.kind : null, ms = Math.round(performance.now() - sheetOpenedAt);
    if (backdropDecision(kind, ms) === 'ignore') { log(`ui: tap outside the ${kind} sheet ${ms} ms after it opened - ignored`); return; }
    closeSheet(null, 'tap outside');
  });
  $('sheetOpts').addEventListener('click', (e) => { const b = e.target.closest('[data-opt]'); if (b) closeSheet(b.dataset.opt, 'pick'); });
  $('sheetActs').addEventListener('click', (e) => { const b = e.target.closest('[data-act]'); if (b) closeSheet(b.dataset.act, 'action'); });
  $('sheetItems').addEventListener('click', (e) => {
    const b = e.target.closest('[data-del]'); if (b) { browseDelete(b.dataset.del).catch((err) => log(`browse: delete failed: ${err.message}`)); return; }
    const u = e.target.closest('[data-up]'); if (u) { const f = u.getAttribute('data-up'); log(`browse: upload ${f}`); void uploadLog(null, f); return; }   // any stored session, not only this one (0.9.71)
    const g = e.target.closest('[data-tog]'); if (g) setupToggle(g.getAttribute('data-tog'));
    const x = e.target.closest('[data-fix]'); if (x) { log(`setup: open ${x.getAttribute('data-fix')}`); APP.fix(x.getAttribute('data-fix')); }
    const n = e.target.closest('[data-add]'); if (n && uiS.sheet && uiS.sheet.kind === 'castPick') closeSheet(n.getAttribute('data-add'), 'pick'); else if (n) addFound(n.getAttribute('data-add'));
  });
  // drag down to dismiss, like a messenger's sheet
  const box = $('sheetBox'); let y0 = null, dy = 0;
  box.addEventListener('touchstart', (e) => { if (box.scrollTop > 0) return; y0 = e.touches[0].clientY; dy = 0; }, { passive: true });
  box.addEventListener('touchmove', (e) => { if (y0 === null) return; dy = Math.max(0, e.touches[0].clientY - y0); box.style.transform = `translateY(${dy}px)`; }, { passive: true });
  box.addEventListener('touchend', () => { if (y0 === null) return; y0 = null; if (dy > 80) closeSheet(null, 'drag'); else box.style.transform = ''; });
  document.addEventListener('keydown', (e) => { if (e.key === 'Escape' && !$('sheet').hidden) closeSheet(null, 'escape'); });
  window.addEventListener('popstate', () => {
    if (suppressPop > 0) { suppressPop--; return; }
    const d = backDecision(uiS);
    log(`ui: back -> ${d.action}`);
    if (d.action === 'close-sheet') { $('sheet').hidden = true; endSheet(null); }
    else if (d.action === 'close-menu') renderMenu();
  });
  // tappable tiles: the battery, the flow, the chips, the cells
  $('gBatt').addEventListener('click', () => openSheet('soc'));
  for (const id of ['gSys', 'fPower', 'fAmps', 'fEta']) $(id).addEventListener('click', () => openSheet('flow'));
  $('strip').addEventListener('click', () => openSheet('chips'));
  $('cellsStat').addEventListener('click', () => openSheet('cells'));
  $('cells').addEventListener('click', () => openSheet('cells'));
  els.liveTxt.addEventListener('click', () => openSheet('live')); els.viewTxt.addEventListener('click', () => openSheet('live'));
  // low power: no decorative motion (the reader phone runs all day)
  const lp = $('lowPower');
  try { lp.checked = localStorage.getItem('batray_lowpower') === '1'; } catch {}
  const applyLow = () => { document.body.classList.toggle('lowpower', lowPowerSet(uiS, lp.checked)); };
  lp.addEventListener('change', () => { applyLow(); try { localStorage.setItem('batray_lowpower', lp.checked ? '1' : '0'); } catch {} log(`ui: low power ${lp.checked ? 'on' : 'off'}`); });
  applyLow();
})();
// ---- the menu (owner, 2026-12-30: an Android bar with a menu, everything else one page that scrolls, as in Bluetooth
// GNSS): a drawer on a phone, always beside the page from 1000 px. Its history entry makes Back close it ----
const menuWide = window.matchMedia('(min-width:1000px)');
const shownPart = (ids) => ids.split(',').map((id) => $(id)).find((e) => e && e.offsetParent !== null) || null;
function renderMenu() {
  const open = uiS.menu && !menuWide.matches;
  for (const id of ['menu', 'scrim']) $(id).classList.toggle('open', open);
  $('menuBtn').setAttribute('aria-expanded', String(open));
  $('page').inert = open;
  for (const b of /** @type {NodeListOf<HTMLElement>} */ (document.querySelectorAll('[data-go]'))) b.hidden = !shownPart(b.dataset.go);   // only what is on the page now
}
function openMenu() { if (menuWide.matches || uiS.menu) return; menuSet(uiS, true); history.pushState({ menu: true }, ''); renderMenu(); $('menu').scrollTop = 0; log('ui: menu'); }
/** Closes it; its history entry goes too, unless a sheet the tap opened has taken it over (openSheet). */
function closeMenu() {
  if (!uiS.menu) return;
  menuSet(uiS, false); renderMenu();
  if (history.state && history.state.menu) { suppressPop++; history.back(); }
}
function goTo(ids) {
  const e = shownPart(ids); if (!e) return;
  if (e.tagName === 'DETAILS') e.open = true;
  $('main').scrollTo({ top: e.getBoundingClientRect().top - $('main').getBoundingClientRect().top + $('main').scrollTop - 8, behavior: motionAllowed(uiS, { reducedMotion: window.matchMedia('(prefers-reduced-motion:reduce)').matches }) ? 'smooth' : 'auto' });
  log(`ui: menu -> ${e.id}`);
}
$('menuBtn').addEventListener('click', openMenu);
$('scrim').addEventListener('click', closeMenu);
$('menu').addEventListener('click', (e) => {                                 // after the row's own listener: what it opened is known
  const b = e.target.closest('.mi'); if (!b || b.id === 'textSize' || b.classList.contains('chk')) return;
  closeMenu();
  if (b.dataset.go) goTo(b.dataset.go);
});
document.addEventListener('keydown', (e) => { if (e.key === 'Escape' && $('sheet').hidden) closeMenu(); });
menuWide.addEventListener('change', () => { closeMenu(); renderMenu(); });
$('menuSetup').addEventListener('click', openChecklist);
void every(1000, renderMenu, { first: 0, onError: jobError('menu') });

// ---- misc UI ----
async function copyLog(btn) {
  const lbl = btn.querySelector('.lbl');
  try {
    const text = APP ? await APP.logText() : logLines.join('\n');
    await copyText(text);
    lbl.textContent = T.copied; toast(T.copiedLog(text.split('\n').length), 6000);
    setTimeout(() => (lbl.textContent = T.copyLog), 1500);
  } catch { els.debug.open = true; log(T.clipBlocked); }
}
onTap(els.debugBtn, 'debug log', debugTap);
async function debugTap() {
  log(`ui: Debug log button -> ${logS.on ? 'off' : 'on'}`);
  if (APP && !logS.on && (await openSheet('debugOn')) !== 'ok') return;   // the app sends it from then on with the page closed: asked, not only told
  setLogKeep(!logS.on, true);
}
// Upload: the same log to clearevo.com, only after the warning is accepted.
// The relay stores it for 90 days for the owner to read; the id is the handle.
// The upload shows its progress in a sheet with a Cancel (owner ask 2026-09-23): XMLHttpRequest because fetch
// gives no upload progress and no abort of a request body in flight on every Chrome.
const uploadS = { loaded: 0, total: 0, xhr: null };
const UPLOAD_MS = 120000;
async function uploadLog(btn, file = null) {
  if ((await openSheet('upload')) !== 'ok') { log('log upload: declined at the warning'); return; }
  if (APP) {
    toast(T.uploading, 60000);
    try { const id = await APP.sendLog(); if (!id) throw new Error('no answer'); $('uploadId').textContent = T.uploadedId(id); $('uploadId').hidden = false; toast(T.uploadDone(id), 14000); } catch (e) { toast(T.uploadFailed(e.message), 10000); }
    return;
  }
  if (uploadS.xhr) { log('log upload: one is already running'); return; }
  const readerId = file ? null : await askReaderLog();                     // a viewer's own upload carries the reader's id (0.9.89)
  await flushLog();
  let stored = '';
  const cut = file ? file.indexOf('/') : -1, fileStore = cut > 0 ? file.slice(0, cut) : null;     // Browse names a file as <store>/<name> (0.9.77)
  const name = file ? (cut > 0 ? file.slice(cut + 1) : file) : (logS.on ? logS.file : null);
  if (name) { try { stored = await hist.logRead(name, fileStore && fileStore !== TAB.id ? fileStore : null); } catch { stored = ''; } }
  if (file) log(`log upload: the stored file ${file} (${stored.length} B)`);
  const ub = uploadBody({ header: logHeaderLines(), ring: logLines.join('\n'), stored, limit: LOG_UPLOAD_MAX });
  log(`log upload: sending the ${ub.source === 'ring' ? 'last lines in memory' : ub.source === 'file' ? 'stored session file' : 'tail of the stored session file'}`);
  const body = ub.body;
  const bytes = new TextEncoder().encode(body);
  const lbl = btn ? btn.querySelector('.lbl') : null; const was = lbl ? lbl.textContent : '';
  if (lbl) lbl.textContent = T.uploading;
  if (btn) btn.disabled = true;
  uploadS.loaded = 0; uploadS.total = bytes.length;
  const xhr = new XMLHttpRequest(); uploadS.xhr = xhr;
  // the request's events only fill this latch (the first one wins); the upload waits on it and on the sheet
  const end = { flag: new Flag(false), r: null };
  const fin = (res) => { if (end.r) return; end.r = res; end.flag.set(true); };
  xhr.upload.onprogress = (e) => { uploadS.loaded = e.loaded; if (e.lengthComputable) uploadS.total = e.total; updateSheet('uploading'); };
  xhr.onload = () => { let j = {}; try { j = JSON.parse(xhr.responseText || '{}'); } catch { /* not json */ } fin(xhr.status >= 200 && xhr.status < 300 ? { ok: true, j } : { ok: false, error: j.error || `HTTP ${xhr.status}` }); };
  xhr.onerror = () => fin({ ok: false, error: 'network error' });
  xhr.onabort = () => fin({ ok: false, cancelled: true });
  xhr.ontimeout = () => fin({ ok: false, error: `no answer in ${UPLOAD_MS / 60000} min` });
  xhr.timeout = UPLOAD_MS;                                                   // a stalled uplink never holds the button for good
  xhr.open('POST', '/batray/api/log'); xhr.setRequestHeader('Content-Type', 'text/plain; charset=utf-8'); xhr.send(bytes);
  log(`log upload: started, ${bytes.length} B`);
  // the sheet resolves on Cancel (or a tap outside / Back, which cancels too), or when the app closes it on completion
  // eslint-disable-next-line house/ui-after-await -- this upload's own progress dialog, opened once the body is read; the button is disabled until it ends
  const sheet = openSheet('uploading');
  const w = await select(null, { done: (sg) => end.flag.wait(true, { signal: sg }), closed: () => sheet });
  // the sheet closed before the answer: with bytes still to send that is a cancel; with every byte already out the
  // relay has (or is storing) the log, so the upload waits for its answer and reports the id instead of saying
  // "nothing was kept" (the owner's 2026-11-01 log; a sheet the app itself opens over this one closes it too)
  const allSent = uploadS.total > 0 && uploadS.loaded >= uploadS.total;
  if (w.key === 'closed' && !end.r) {
    if (allSent) log(`log upload: the sheet closed after every byte was sent (${uploadS.loaded} B) - waiting for the relay's answer`);
    else { log(`log upload: cancelled by the user (${uploadS.loaded} of ${uploadS.total} B sent)`); xhr.abort(); }
  }
  await end.flag.wait(true, { ms: allSent ? UPLOAD_MS + 5000 : 5000 });      // abort() fires onabort at once; a sent one ends by its answer or the xhr timeout
  const r = end.r || { ok: false, cancelled: true };
  uploadS.xhr = null;
  if (uiS.sheet && uiS.sheet.kind === 'uploading') closeSheet('done', r.ok ? 'uploaded' : r.cancelled ? 'cancelled' : 'failed');
  if (r.ok) {
    log(`log uploaded: id ${r.j.id} (${bytes.length} B)`);
    $('uploadId').textContent = T.uploadedId(r.j.id); $('uploadId').hidden = false;
    toast(readerId ? T.uploadDoneBoth(r.j.id, readerId) : T.uploadDone(r.j.id), 14000);
  } else if (r.cancelled) toast(T.uploadCancelled, 6000);
  else { log(`log upload failed: ${r.error}`); toast(T.uploadFailed(r.error), 10000); }
  if (lbl) lbl.textContent = was; if (btn) btn.disabled = false;
}
// Auto upload (0.9.88): while the debug log is on, the lines since the last one go to the relay every 15 min, quietly
// (a log line, no toast); a failure keeps the lines for the next run. One loop for the page; it checks the switch each run.
const AUTO_UPLOAD_CALL_MS = 60000;
async function autoUpload() {
  if (!logS.on || APP) return null;
  const plan = autoUploadPlan(autoUp, { seq: logSeq, ring: logLines, header: logHeaderLines(), sid: logS.sid, limit: LOG_UPLOAD_MAX / 2 });
  if (!plan) return null;
  let id = null, why = '';
  try {
    const r = await fetch('/batray/api/log', { method: 'POST', headers: { 'Content-Type': 'text/plain; charset=utf-8' }, body: plan.body, signal: AbortSignal.timeout(AUTO_UPLOAD_CALL_MS) });
    const j = await r.json().catch(() => ({}));
    if (r.ok && j.id) id = j.id; else why = j.error || `HTTP ${r.status}`;
  } catch (e) { why = e && e.message ? e.message : String(e); }
  autoUploadDone(autoUp, plan, id);
  if (id) log(`log auto-upload ${plan.n}: id ${id}, lines ${plan.from + 1}-${plan.to}, ${plan.body.length} B${plan.lost ? `, ${plan.lost} earlier lines were no longer in memory` : ''}`);
  else log(`log auto-upload failed (${autoUp.fails} in a row): ${why} - the next one carries these lines`);
  return id;
}
// one upload at a time: the 15 min loop and a viewer's ask (0.9.89) share the run in flight instead of sending the same lines twice
let autoUpTask = null;
async function autoUploadOnce() { try { return await autoUpload(); } finally { autoUpTask = null; } }
function autoUploadNow() { if (autoUpTask === null) autoUpTask = autoUploadOnce(); return autoUpTask; }
{ const q = new URLSearchParams(location.search), ms = Number(q.get('autoup')); void every(q.has('test') && ms > 0 ? ms : AUTO_UPLOAD_MS, autoUploadNow, { onError: jobError('log auto-upload') }); }   // ?test&autoup=<ms>: the browser test's period
// The reader's log beside a viewer's (0.9.89): a viewer uploading its log asks; the reader uploads only when its own
// debug log is on (a viewer cannot switch it on) and answers that one viewer with the id. Decisions in log-logic.js.
const logReqS = logReqState();
async function readerLogRequest(m) {
  if (!logNonceOk(m.nonce) || typeof m.from !== 'string') { log('log request from a viewer: malformed, ignored'); return; }
  const d = logReqDecision(logReqS, { on: logS.on, now: Date.now() });
  log(`log request from a viewer: ${d.act === 'off' ? 'the debug log is off here, nothing sent' : d.act === 'reuse' ? `answered with the upload of ${Math.round((Date.now() - logReqS.lastAt) / 1000)} s ago` : 'uploading now'}`);
  let id = d.act === 'reuse' ? d.id : null;
  if (d.act === 'upload') { id = await autoUploadNow(); logReqDone(logReqS, id, Date.now()); }
  const pub = publisher;
  if (!pub) return;
  await pub.publish({ k: 'log-id', p: { id: '*', name: '*' }, t: Date.now(), v: core('log_answer', d.act, m.nonce, id || '', logS.sid) }, m.from);
}
// the viewer side: one ask at a time, its answer fills the latch
let readerLogWait = null;
function readerLogReply(v) {
  if (!readerLogWait || !v || v.nonce !== readerLogWait.nonce) return;                 // late or someone else's answer
  readerLogWait.reply = { id: typeof v.id === 'string' ? v.id.slice(0, 64) : null, why: typeof v.why === 'string' ? v.why.slice(0, 80) : '', sid: typeof v.sid === 'string' ? v.sid.slice(0, 16) : '' };
  readerLogWait.got.set(true);
}
const READER_LOG_WAIT = (() => { const q = new URLSearchParams(location.search), ms = Number(q.get('readerlogms')); return q.has('test') && ms > 0 ? ms : READER_LOG_WAIT_MS; })();
/** Before a viewer uploads its own log: ask the reader for its log, wait up to READER_LOG_WAIT, log the outcome
 *  (the line goes into this upload). Returns the reader's id or null. */
async function askReaderLog() {
  if (!viewMode || !viewer || !viewer.state.live) return null;
  const nonce = Math.random().toString(36).slice(2, 12) + Date.now().toString(36);
  const w = { nonce, got: new Flag(false), reply: null };
  readerLogWait = w;
  if (!viewer.askLog(nonce)) { readerLogWait = null; return null; }
  log(`log upload: asked the reader for its debug log (waiting up to ${Math.round(READER_LOG_WAIT / 1000)} s)`);
  toast(T.askingReaderLog, READER_LOG_WAIT);
  await w.got.wait(true, { ms: READER_LOG_WAIT });
  if (readerLogWait === w) readerLogWait = null;
  log(readerLogLine(w.reply, Math.round(READER_LOG_WAIT / 1000)));
  return w.reply && w.reply.id ? w.reply.id : null;
}   // ?test&autoup=<ms>: the browser test's period
$('upload').addEventListener('click', () => uploadLog($('upload')));
$('upload2').addEventListener('click', () => uploadLog($('upload2')));
$('copy2').addEventListener('click', () => copyLog($('copy2')));
$('bAbout').addEventListener('click', () => { $('about').style.display = 'flex'; });
$('aboutClose').addEventListener('click', () => { $('about').style.display = 'none'; });
$('about').addEventListener('click', (e) => { if (e.target === $('about')) $('about').style.display = 'none'; });

(function () {
  const cb = $('autoRe');
  try { const v = localStorage.getItem('batray_auto_reconnect'); if (v !== null) cb.checked = v === '1'; } catch {}
  if (APP) cb.checked = !!APP.state.auto_connect;
  cb.addEventListener('change', () => { if (APP) { APP.set('auto_connect', cb.checked); return; } try { localStorage.setItem('batray_auto_reconnect', cb.checked ? '1' : '0'); } catch {} if (!cb.checked) for (const p of packs.values()) if (p.conn && p.conn.running) p.conn.tell('auto-off'); });
})();
(function () {
  let z = +localStorage.getItem('ce_zoom') || 100;
  const apply = () => { document.body.style.zoom = z + '%'; try { localStorage.setItem('ce_zoom', z); } catch {} };
  $('fMinus').onclick = () => { z = Math.max(60, z - 10); apply(); };
  $('fPlus').onclick = () => { z = Math.min(200, z + 10); apply(); };
  apply();
})();

for (const line of logHeaderLines()) log(line);     // typeof-guarded inside: a missing BluetoothDevice global must not abort startup
log(`tab: store ${TAB.id} (${TAB.role}${TAB.room ? ` of room ${TAB.room.slice(0, 6)}…` : ''}) - ${TAB.why}; ${TAB.others.length} other tab record${TAB.others.length === 1 ? '' : 's'} on this device`);
if (!APP) logLastRun();
if (logS.on) toast(T.debugOnStart, 10000);              // the person sees at every start that the log is kept and uploaded
// a second reader page tells this one (it waits until this page closes): say so, it explains a page the person sees
if (!viewMode && typeof BroadcastChannel === 'function') {
  try { new BroadcastChannel('batray').onmessage = (e) => { if (e.data && e.data.kind === 'reader-busy') { log('tab: BatRay was opened as the reader in another tab too; that tab waits until this one closes'); toast(T.readerSecond, 10000); } }; } catch { /* no channel */ }
}
void logEnvAsync();
// one line a minute with everything that matters, so a log of a whole night reads as a timeline
void every(60000, () => {
  if (APP) { void lookHistory(); return; }            // the service has its own minute line
  const p = active;
  const age = p && p.lastFrameAt ? Math.round((Date.now() - p.lastFrameAt) / 1000) : null;
  const pub = publisher ? `pub(live=${publisher.state.live} viewers=${publisher.state.viewers} sent=${publisher.state.sent} dropped=${publisher.state.dropped} sig=${publisher.state.sig})` : '';
  const vw = viewer ? `view(live=${viewer.state.live} reader=${viewer.state.reader} received=${viewer.state.received} stale=${viewer.state.stale} sig=${viewer.state.sig})` : '';
  const tvs = tv ? `tv(segs=${tv.state.segs} kb=${Math.round(tv.state.bytes / 1024)} pull=${tv.state.pullAgeS}s subs=${tv.state.subs || 0} err=${tv.state.error || '-'})` : '';
  const mem = performance.memory ? ` heap=${Math.round(performance.memory.usedJSHeapSize / 1048576)}MB` : '';
  const rate = histS.hbDay === histS.day && histS.hbRows !== undefined ? `${histS.todayRows - histS.hbRows}/min` : '-'; histS.hbDay = histS.day; histS.hbRows = histS.todayRows;
  if (wakeS.wanted && document.visibilityState === 'visible' && (!wakeS.held || (wakeS.videoOn && keepVideo && keepVideo.paused))) syncWake();   // watchdog
  if (viewer && histReqDecision(histS, { live: viewer.state.live, now: Date.now() }).action === 'request') void requestHistory();
  if (publisher && pushS.room !== publisher.room) void syncPush('minute');   // notifications allowed later, or a failed sign-up retried (push-logic paces it)
  log(hist.statsLine()); hist.statsReset(Date.now());
  showFrontNote(!$('frontNote').hidden);          // notifications may have been allowed since
  log(`hb: vis=${document.visibilityState} online=${navigator.onLine} packs=${packs.size} active=${p ? p.label : '-'} connected=${p ? p.connected : '-'} phase=${p && p.cs ? p.cs.phase : '-'} share=${shareS.phase} tv=${tvS.phase} frameAge=${age === null ? '-' : age + 's'} wake=${wakeS.held} keep=${wakeS.videoOn ? wakeS.mode : 'off'} drops=${wakeS.drops}/${wakeS.refusals} tone=${toneNow()} hist=${histS.backend}/${histS.days.length}d/${histS.todayRows}r/${rate}/${histS.contig}c/${pendingRows()}pend${histS.gap ? '/' + histS.gap : ''}/${Math.round(histS.usage / 1048576)}of${Math.round(histS.quota / 1048576)}MB${histS.xfer ? '/xfer' : ''} ${pub} ${vw} ${tvs}${mem}`.replace(/\s+/g, ' '));
}, { onError: jobError('heartbeat') });
onTap($('langBtn'), 'language', pickLang);
async function pickLang() { const code = await openSheet('lang'); if (code && I18N[code]) { try { localStorage.setItem('batray_lang', code); } catch {} log(`language: ${code}`); applyLang(code); } }

// The Connect buttons stay enabled without Web Bluetooth: a tap opens the compat sheet saying why and what to use
// (owner, 2026-10-05) - a disabled button explained nothing.
if (!navigator.bluetooth && !viewMode && !APP) setStatus(() => T.noWebBt, 'bad');
applyLang(detectLang());
// Alerts (thresholds -> Chrome notifications; ntfy and the relay watchdog stay off behind NTFY_ENABLED).
// Started after the language is set so the first render has strings.
void awayStartClear();
alerts = initAlerts({
  app: APP, log, T: () => T, getPacks: () => [...packs.values()], viewMode, toast,
  onStatus: (st) => {
    const el = $('alertNote'); if (!el) return;
    el.hidden = !st.channels.length;
    $('alertTxt').textContent = T.alertNote(st.channels.join(' + ') + (st.watchdog ? ' + ' + T.alertWatch : ''));
  },
});

// ---- the Android app: the service's batteries, share and setup on this page ----
/** The service's view of one battery onto its pack: a new reading, the BMS's facts, the connection. */
function seeBattery(x) {
  let p = packs.get(x.id);
  if (!p) { p = new Pack(x.id, x.name, { native: true }); p.storeKey = x.key || ''; packs.set(p.id, p); }
  p.device = { id: x.id, name: x.name }; p.storeKey = x.key || ''; p.counts = { drops: x.drops, fails: x.fails };
  const changed = APP.follow(x) || p.shownWhy !== x.why || p.shownName !== x.name;
  p.shownWhy = x.why; p.shownName = x.name;
  if (x.info && JSON.stringify(x.info) !== p.infoText) { p.infoText = JSON.stringify(x.info); p.onInfo(x.info); }
  if (x.settings && JSON.stringify(x.settings) !== p.settingsText) { p.settingsText = JSON.stringify(x.settings); p.onSettings(x.settings); }
  if (x.reading && x.at && x.at !== p.seenAt) {
    p.seenAt = x.at; p.take(x.reading, null, null, Date.now() - x.age_ms);
    if (p.isActive) scheduleRender(p);
    schedulePackBar();
  }
  return changed ? p : null;
}
function showBattery(p) {
  const ph = p.cs.phase;
  p.loadThunk = () => T.loading(p.label);
  p.offlineThunk = () => (p.shownWhy ? T.disconnectedFromWhy(p.label, p.shownWhy) : T.disconnectedFrom(p.label));
  connChanged(p);
  if (!p.isActive) return;
  if (ph === 'connected') setStatus(() => T.connectedTo(p.label), 'good');
  else if (ph !== 'connecting') setStatus(p.offlineThunk, 'bad');
  $('oneApp').hidden = ph !== 'connected';
}
/** Every half second: what the service says now. */
function seeState(s) {
  const changed = s.packs.map(seeBattery).filter(Boolean), ids = new Set(s.packs.map((x) => x.id));
  for (const p of [...packs.values()]) if (p.native && !ids.has(p.id)) { APP.forget(p.id); removePack(p); }
  if (!active && s.packs.length) setActive(packs.get((s.packs.find((x) => x.reading && x.phase === 'reading') || s.packs[0]).id));
  for (const p of changed) showBattery(p);
  const h = s.share || {};
  if (h.on && !publisher && shareS.phase === 'off') void beginShare({ name: h.name });
  else if (!h.on && publisher && shareS.phase === 'on') void stopShare('service');
  if (logS.on !== !!(s.log && s.log.on)) { logS.on = !!(s.log && s.log.on); renderDebugButtons(); }
  if ($('autoRe').checked !== !!s.auto_connect) $('autoRe').checked = !!s.auto_connect;
  renderLinkWarn(); renderAppCard(s);
  const setup = JSON.stringify(s.setup);
  if (setup !== appS.setup) { appS.setup = setup; setupCheck(); renderSetupWarn(); updateSheet('checklist'); if (alerts) alerts.permission(); }
}
/** The card of the phone itself; drawn anew only when something on it changed (a control under a finger stays). */
function renderAppCard(s) {
  const h = s.share || {}, todo = checklistSummary(APP.setup(setupS.done)), un = h.on && h.unproven ? T.app.unproven(h.unproven) : '';
  const key = JSON.stringify([langCode, s.packs.map((x) => [x.id, x.name]), s.watch && s.running, un, todo, s.auto_start, s.can_reset, s.bt_reset]);
  if (key === appS.card) return;
  appS.card = key;
  $('appCard').hidden = false; $('appIdle').hidden = !!(s.watch && s.running) || !s.packs.length;
  $('appUnproven').hidden = !un; $('appUnproven').textContent = un;
  $('appAuto').checked = !!s.auto_start; $('appBtRow').hidden = !s.can_reset; $('appBt').checked = !!s.bt_reset;
  $('appSetup').textContent = T.app.setupLine(todo.missing.length + todo.todo.length);
  $('appPacks').hidden = !s.packs.length;
  $('appPacks').replaceChildren(...s.packs.map((x) => {
    const row = document.createElement('div'); row.className = 'stRow';
    const nm = document.createElement('div'); nm.className = 'stName'; nm.textContent = x.name;
    const bs = document.createElement('div'); bs.className = 'stBtns';
    for (const [what, label] of [['rename', T.app.rename], ['remove', T.app.remove]]) {
      const b = document.createElement('button'); b.type = 'button'; b.className = `stBtn${what === 'remove' ? ' danger' : ''}`; b.textContent = label; b.setAttribute('aria-label', `${label}: ${x.name}`);
      onTap(b, `battery ${what}`, () => editBattery(what, x));
      bs.append(b);
    }
    row.append(nm, bs);
    return row;
  }));
}
async function editBattery(what, x) {
  appS.name = x.name;
  if (await openSheet(what === 'rename' ? 'renameBat' : 'removeBat') !== 'ok') return;
  if (what === 'remove') { APP.remove(x.id); return; }
  const n = $('sheetInput').value.trim();
  if (n) APP.rename(x.id, n);
}
/** The search for a battery: this app's device chooser. */
async function openFind() {
  findS.rows = []; findS.why = '';
  findS.perm = APP.lacks('app_near');
  if (findS.perm) {
    if (await openSheet('find') !== 'allow') return;
    APP.fix('app_near');
    for (let i = 0; i < 120 && APP.lacks('app_near'); i++) await sleep(500);   // Android's own question is on the screen
    if (APP.lacks('app_near')) return;
    findS.perm = false;
  }
  const closed = new AbortController(), shut = openSheet('find');
  void shut.finally(() => closed.abort());
  try {
    await every(1000, () => { const f = APP.find(); findS.rows = f.rows; findS.why = f.why; updateSheet('find'); }, { first: 0, signal: closed.signal, onError: jobError('find') });
  } catch (e) { if (!isAbort(e)) throw e; } finally { APP.findStop(); }
}
function addFound(addr) {
  const x = findS.rows.find((f) => f.id === addr); if (!x) return;
  if (!APP.add(x.name || `JK ${x.last}`, addr)) { toast(T.app.findFull, 6000); return; }
  userPickedPack = true; closeSheet('added', 'added');
}
function startApp() {
  for (const id of ['gaNote', 'toneRow', 'keepAwakeRow', 'emptyWhyNone', 'memUse']) { const el = $(id); if (el) el.hidden = true; }
  $('autoResume').closest('label').hidden = true; $('demoBtn').hidden = false; $('emptyWhy').hidden = false;
  $('appAuto').addEventListener('change', () => APP.set('auto_start', $('appAuto').checked));
  $('appBt').addEventListener('change', () => APP.set('bt_reset', $('appBt').checked));
  $('appStart').addEventListener('click', () => APP.watch());
  $('appSetup').addEventListener('click', openChecklist);
  onTap($('appExit'), 'exit', askExit); onTap($('menuExit'), 'exit', askExit); $('menuExit').hidden = false;
  // Android's Back: a sheet or the menu, then out of the app
  window.batrayBack = () => { if (!uiS.sheet && !uiS.menu) return false; history.back(); return true; };
  APP.pushSettings();
  if (APP.state.packs) seeState(APP.state);
  void APP.run(seeState, (e) => log(`ERROR state: ${e.stack || e.message}`));
  if (APP.crashed) void askCrash();
}
async function askExit() { if (await openSheet('exitApp') === 'ok') APP.exit(); }
async function askCrash() {
  if (await openSheet('crashed') !== 'ok') return;
  try { const id = await APP.sendLog(); toast(T.uploadDone(id), 14000); } catch (e) { toast(T.uploadFailed(e.message), 10000); }
}

void startStore();
async function startStore() { await initHistory(); await initLogStore(); }
log(compatLogLine(viewMode ? 'viewer' : 'reader', browserInfo, compatCheck(viewMode ? 'viewer' : 'reader', browserInfo, compatFeatures())));
if (viewMode) void startView();
else if (new URLSearchParams(location.search).has('demo')) runDemo();
statusTick('start');
bootMark('ready');
if (APP) startApp();
else if (!viewMode) { void refreshPermitted(); void startResume(); }
