// The main screen's connect flow (batray_merge phase 4, WP-P2), pure: the port of lib/connect.dart's session state
// (the start grace, held, the session generation, the refusal hold, sessionSeen), the 2 s check's decisions from the
// service's answers, the Setup checklist rows, and the words of the idle, connecting and connected screens
// (connect_screen_*.dart, banners.dart, fix_badge.dart, a11y_text.dart, alarm_logic.dart rows). The shell
// (main-connect.js) asks Java and acts on the decisions. `T(en, args)` is tr(); words are the Dart screen's.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { DEMO_SOURCE, mockSendOf, scannedNameFor, sourceOf, sourcePrefs, streamName } from './connect-args-logic.js';
import { fixQualityText } from './view-text.js';

export const LOADING = 'Loading', PENDING = 'PendingRequirements', READY = 'ReadyToConnect', CONNECTING = 'Connecting', CONNECTED = 'Connected';
const ORDER = [LOADING, PENDING, READY, CONNECTING, CONNECTED];
export const stateIndex = (s) => ORDER.indexOf(s);
const idle = (st) => stateIndex(st) <= stateIndex(READY);

/** Java answers "connect" before the service has its connect thread: 3 checks (6 s) of grace (R6-B1). */
export const START_GRACE_CHECKS = 3;
/** A refused Connect's reason stays this many checks (R8-A1). */
export const REFUSAL_HOLD_CHECKS = 5;
export const LOADING_DEVICE = 'Loading selected device...';

/** The one state object of the flow (connect.dart's notifiers and globals). */
export function connState() {
	return { state: LOADING, status: 'Loading status...', selected: LOADING_DEVICE, receiverName: '', sessionReceiverName: '', sessionSeen: false,
		linkSource: '', sessionMock: null, demoSession: '', gen: 0, startGrace: 0, refusal: '', refusalChecks: 0, refusalFor: '', checklist: [],
		lastEnd: { reason: '', ts: 0 }, idleSend: 'sends', grantedPerm: false, sessionRecording: 'off', audioRetry: false, linkedRecording: 'off',
		recFiles: [], btConnected: false, connecting: false, setupLogged: '' };
}

/** The receiver Connect would use, as the settings name it (compared only, never shown or logged). */
export function receiverKey(get, T) {
	const source = sourceOf(get('source'));
	return source === 'bt' ? 'bt|' + String(get('target_bdaddr') ?? '') : source + '|' + streamName(T, source, sourcePrefs(get));
}

/** connectRefused(): why the tap started nothing; held for REFUSAL_HOLD_CHECKS and for this receiver only. */
export function refused(s, why, key) {
	s.refusal = why;
	s.refusalChecks = REFUSAL_HOLD_CHECKS;
	s.refusalFor = key;
	s.status = why;
}

/** "Ready to connect", or a refusal still held for this receiver (R9-A1). */
export function readyStatus(s, key, T) {
	if (s.refusalChecks > 0 && s.refusalFor !== key)
		s.refusalChecks = 0; // another receiver was chosen since
	return s.refusalChecks > 0 ? s.refusal : T('Ready to connect');
}

/** The shortened address: tells two receivers of one model apart. */
export const shortAddr = (a) => (a.length <= 5 ? a : '...' + a.substring(a.length - 5));

/** getSelectedBdSummary: the line and the name (no address) of the chosen receiver. bdMap = the paired names. */
export function selectedSummary(get, bdMap, T) {
	const source = sourceOf(get('source'));
	if (source !== 'bt') {
		const n = streamName(T, source, sourcePrefs(get));
		return { summary: n === '' ? 'No receiver chosen' : n, name: n, qstarz: false };
	}
	const addr = String(get('target_bdaddr') ?? '');
	const name = Object.prototype.hasOwnProperty.call(bdMap, addr) ? String(bdMap[addr] ?? '') : scannedNameFor(addr, get);
	if (addr === '')
		return { summary: 'No receiver chosen', name: '', qstarz: name.startsWith('QSTARZ') };
	return { summary: name === '' ? `Receiver ${shortAddr(addr)} (not paired)` : name, name, qstarz: name.startsWith('QSTARZ') };
}

// ---- paired devices (ui_logic.dart) ----

const RECEIVER_WORDS = ['gps', 'gnss', 'glo', 'bad elf', 'badelf', 'qstarz', 'xgps', 'holux', 'ecodroid', 'rtk', 'ublox', 'u-blox', 'ardusimple', 'garmin', 'dual',
	'emlid', 'reach', 'trimble', 'geode', 'arrow', 'sxblue', 'f9p', 'um980', 'simplertk', 'sparkfun', 'nmea', 'gns', 'bt-q', 'navilock'];
const NEVER = [0x0200, 0x0400, 0x0100, 0x0500, 0x0700, 0x0800, 0x0900];

/** A paired device as get_bd_list reports it, or null. */
export function pairedOf(m) {
	if (!m || typeof m !== 'object' || typeof m.addr !== 'string' || m.addr === '')
		return null;
	return { addr: m.addr, name: typeof m.name === 'string' && m.name !== '' ? m.name : m.addr, majorClass: Number.isInteger(m.major_class) ? m.major_class : -1,
		spp: m.spp === true, type: Number.isInteger(m.type) ? m.type : 0 };
}

/** Likely a GPS receiver: only used to sort, never to hide. */
export function looksLikeReceiver(d) {
	const n = d.name.toLowerCase();
	return RECEIVER_WORDS.some((w) => n.includes(w)) || (d.spp && !NEVER.includes(d.majorClass));
}

/** [likely receivers, other paired devices], each by name; lastUsed first in its group. */
export function sortPaired(all, lastUsed) {
	const a = [], b = [];
	for (const d of all)
		(looksLikeReceiver(d) || d.addr === lastUsed ? a : b).push(d);
	const lower = (x) => x.name.toLowerCase();
	const cmp = (x, y) => (x.addr === lastUsed ? -1 : y.addr === lastUsed ? 1 : lower(x) < lower(y) ? -1 : lower(x) > lower(y) ? 1 : 0);
	a.sort(cmp);
	b.sort(cmp);
	return [a, b];
}

// ---- the checklist (connect.dart _checkUpdateSelectedDev, _checkMock, _batteryRow) ----

export const PERM_LABELS = Object.freeze({ 'android.permission.BLUETOOTH_CONNECT': 'Nearby devices', 'android.permission.BLUETOOTH_SCAN': 'Nearby devices',
	'android.permission.BLUETOOTH': 'Nearby devices', 'android.permission.BLUETOOTH_ADMIN': 'Nearby devices', 'android.permission.NEARBY_WIFI_DEVICES': 'Nearby devices',
	'android.permission.ACCESS_FINE_LOCATION': 'Location', 'android.permission.ACCESS_COARSE_LOCATION': 'Location',
	'android.permission.ACCESS_BACKGROUND_LOCATION': 'Location', 'android.permission.POST_NOTIFICATIONS': 'Notifications' });

/** One label per kind, in a stable order (ui_logic.dart permissionLabels). */
export function permissionLabels(perms, T) {
	const out = [];
	for (const p of perms) {
		let l;
		if (Object.prototype.hasOwnProperty.call(PERM_LABELS, p))
			l = T(PERM_LABELS[p]);
		else {
			const i = p.lastIndexOf('.');
			l = (i >= 0 ? p.substring(i + 1) : p).replace(/_/g, ' ').toLowerCase();
		}
		if (!out.includes(l))
			out.push(l);
	}
	return out;
}

const row = (id, mark, title, detail = '', blocked = false) => ({ id, mark, title, detail, blocked });

export const batteryTitle = (T) => T('Battery optimization (recommended)');

/** The battery row for what Android answered (null = unknown). */
export function batteryRow(ignored, T) {
	return ignored === true ? row('battery', 'done', T('Battery optimization: off for Bluetooth GNSS'))
		: row('battery', 'todo', batteryTitle(T), T('Android may stop the connection while the screen is off. In the list, show all apps, choose Bluetooth GNSS and turn its optimization off (the words differ between phones). Connect works without it.'));
}

/**
 * The device part of the 2 s check as one decision over what Java answered (asked in Dart's order by the shell,
 * which stops asking where Dart returns). ans: { connected, connecting, reconnecting, info (session_info),
 * perm: { missing, blocked } | null, btOn, paired: [...], mockOn, batteryIgnored }.
 * Returns { state, rows, status, selected?, name?, paired? }.
 */
export function deviceDecide(s, get, ans, T) {
	const rows = [];
	if (ans.connected)
		return { state: CONNECTED, rows, status: 'Connected' };
	if (ans.connecting)
		return { state: CONNECTING, rows, status: 'Connecting...' };
	if (ans.reconnecting)
		return { state: CONNECTING, rows, status: reconnectLostText(ans.reconnectSecs) };
	if (!s.grantedPerm) {
		const p = ans.perm || { missing: [], blocked: false };
		if (p.missing.length) {
			const labels = permissionLabels(p.missing, T);
			rows.push(row('permissions', 'todo', T('Permissions'), T('Needed: {labels}', { labels: labels.join(', ') }), p.blocked));
			const and = labels.join(T(' and '));
			return { state: PENDING, rows, status: p.blocked ? T('Android no longer shows the permission request. Open the app settings and allow {and}.', { and })
				: T('Allow {and} to continue.', { and })};
		}
	}
	s.grantedPerm = true;
	rows.push(row('permissions', 'done', T('Permissions')));
	const source = sourceOf(get('source'));
	const key = receiverKey(get, T);
	const mock = (sel) => {
		const send = mockSendOf(get('mock_send'));
		if (send && ans.mockOn !== true) {
			rows.push(row('mock', 'todo', T('Mock location app'), T('Android must be told to accept positions from Bluetooth GNSS (once per phone).')));
			return { state: PENDING, rows, status: T('Set Bluetooth GNSS as the mock location app.')};
		}
		if (send)
			rows.push(row('mock', 'done', T('Mock location app: Bluetooth GNSS')));
		rows.push(batteryRow(ans.batteryIgnored, T));
		return { state: READY, rows, status: readyStatus(s, key, T), selected: sel};
	};
	if (source !== 'bt') {
		const name = streamName(T, source, sourcePrefs(get));
		const sel = selectedSummary(get, {}, T);
		if (name === '') {
			rows.push(row('receiver', 'todo', T('Receiver'), source === 'usb' ? T('Plug in the receiver and choose it') : T("Enter the receiver's network address")));
			return { state: PENDING, rows, status: T('Choose your receiver.'), selected: sel};
		}
		if (source === DEMO_SOURCE) {
			rows.push(row('receiver', 'done', T('Receiver: {name}', { name })));
			if (get('demo_mock') !== true)
				return { state: READY, rows, status: readyStatus(s, key, T), selected: sel};
			return mock(sel);
		}
		const label = { usb: 'USB', tcp: T('Network'), serial: T('Serial port') }[source];
		rows.push(row('receiver', 'done', T('Receiver: {name} ({source}, beta)', { name, source: label })));
		return mock(sel);
	}
	if (ans.btOn !== true) {
		rows.push(row('bluetooth', 'todo', T('Bluetooth is off')));
		return { state: PENDING, rows, status: T('Turn on Bluetooth to continue.')};
	}
	rows.push(row('bluetooth', 'done', T('Bluetooth on')));
	const paired = ans.paired || [];
	const bdMap = Object.fromEntries(paired.map((d) => [d.addr, d.name]));
	const sel = selectedSummary(get, bdMap, T);
	if (get('ble_gap_scan_mode') === true)
		rows.push(row('receiver', 'done', T('Receiver: EcoDroidGPS broadcast mode')));
	else {
		const addr = String(get('target_bdaddr') ?? '');
		const name = Object.prototype.hasOwnProperty.call(bdMap, addr) ? bdMap[addr] : scannedNameFor(addr, get);
		if (addr === '' || name === '') {
			rows.push(row('receiver', 'todo', T('Receiver'), paired.length === 0 ? T("Nothing is paired yet. Pair your receiver in Android's Bluetooth settings.")
				: addr === '' ? T('Choose your receiver') : T('The chosen receiver is no longer paired. Choose again.'), paired.length === 0));
			return { state: PENDING, rows, status: paired.length === 0 ? T('Pair your receiver to continue.') : T('Choose your receiver.'), selected: sel};
		}
		rows.push(row('receiver', 'done', T('Receiver: {name}', { name })));
	}
	return mock(sel);
}

/** The rows not reached yet, so the list always shows every step (Bluetooth only for Bluetooth; no mock and battery
 *  steps for a DEMO shown here only, no mock step with sending off). */
export function fillRows(rows, get, T) {
	const source = sourceOf(get('source'));
	const noMock = source === DEMO_SOURCE && get('demo_mock') !== true;
	const all = [['permissions', T('Permissions')], ['bluetooth', T('Bluetooth on')], ['receiver', T('Receiver')], ['mock', T('Mock location app')], ['battery', batteryTitle(T)]];
	const out = rows.slice();
	for (const [id, title] of all) {
		if (id === 'bluetooth' && source !== 'bt')
			continue;
		if ((id === 'mock' && (noMock || !mockSendOf(get('mock_send')))) || (id === 'battery' && noMock))
			continue;
		if (!out.some((r) => r.id === id))
			out.push(row(id, 'notYet', title));
	}
	return out;
}

/** The trace line of the checklist: ids and marks only, never a title (L19-D2); null when unchanged. */
export function setupLine(s, rows) {
	const line = rows.map((r) => `${r.id} ${r.mark}${r.blocked ? ' (blocked)' : ''}`).join(', ');
	if (line === s.setupLogged)
		return null;
	s.setupLogged = line;
	return 'setup: ' + line;
}

/** A check's start: the refusal hold counts down; returns the generation the check began with. */
export function checkBegin(s) {
	if (s.refusalChecks > 0)
		s.refusalChecks--;
	return s.gen;
}

/** A Connected check that has not seen this session yet (the service had it, or started it): the name is read
 *  once. Returns true when it was new (the shell then asks demo_session and resets the plot). */
export function seeSession(s, get) {
	if (s.sessionSeen)
		return false;
	s.sessionSeen = true;
	s.linkSource = sourceOf(get('source'));
	s.sessionReceiverName = s.receiverName;
	return true;
}

/** session_info's mock options and source (R15-B2 / B3). */
export function sessionInfo(s, info) {
	const src = info && typeof info === 'object' ? info.source : null;
	if (s.sessionSeen && typeof src === 'string' && sourceOf(src) === src)
		s.linkSource = src;
	const raw = info && typeof info === 'object' ? info.mock : null;
	s.sessionMock = raw && typeof raw === 'object' && !Array.isArray(raw) ? { ...raw } : null;
	s.recFiles = sessionRecFilesOf(info);
}

/** The value of a "Sent to Android" setting for the running session, else the stored one. */
export function sessionOrPref(s, get, key) {
	return s.sessionMock && Object.prototype.hasOwnProperty.call(s.sessionMock, key) ? s.sessionMock[key] : get(key);
}

/** The source the screen's hints are about: the running session's, else the stored one. */
export const sourceShown = (s, get) => (s.sessionSeen && s.linkSource !== '' ? s.linkSource : sourceOf(get('source')));

/** The DEMO state the banners speak of: the running session's, else the one Connect would start. */
export function demoForBanners(s, get) {
	if (s.sessionSeen)
		return s.demoSession;
	const src = sourceOf(get('source'));
	return src !== DEMO_SOURCE ? '' : get('demo_mock') === true ? 'sent' : 'local';
}

/**
 * The end of a check (connect.dart _checkConnectStateOnce after the device part): the grace, the session's name, the
 * held Connecting screen, and whether the new state is written. gen = what checkBegin returned; lastEnd the
 * get_last_end answer of this check (idle states only). Returns { write, clearLastEnd, resetPlot: false }.
 */
export function checkEnd(s, gen, d, lastEnd) {
	let held = false;
	const st = d.state;
	s.status = d.status; // the device part writes its status in every case, as Dart's
	if (idle(st)) {
		if (lastEnd)
			s.lastEnd = lastEnd;
	}
	if (st !== READY)
		s.refusalChecks = 0; // the setup's own instruction, or a session: the refusal is old news
	if (!idle(st))
		s.startGrace = 0; // the service has the session
	else if (gen === s.gen) {
		if (s.lastEnd.reason !== '')
			s.startGrace = 0; // the start was taken up, ended and said why
		if (s.startGrace > 0) {
			s.startGrace--;
			held = s.state === CONNECTING;
		} else {
			s.sessionSeen = false;
			s.linkSource = '';
			s.sessionMock = null;
			s.sessionReceiverName = '';
		}
	}
	if (idle(st))
		s.recFiles = [];
	if (st !== CONNECTING)
		s.sessionRecording = 'off';
	if (st !== CONNECTING)
		s.audioRetry = false;
	if (st !== CONNECTED)
		s.linkedRecording = 'off';
	let clearLastEnd = false;
	if (st === CONNECTED && s.lastEnd.reason !== '') {
		s.lastEnd = { reason: '', ts: 0 }; // linked again: the earlier drop is old news
		clearLastEnd = true;
	}
	if (gen !== s.gen && idle(st))
		return { write: false, clearLastEnd }; // read before the Connect tap (R6-A2)
	if (held)
		return { write: false, clearLastEnd }; // the Connecting screen stays over the start gap (R7-A1)
	s.state = st;
	return { write: true, clearLastEnd };
}

/** The Connect button's tap (connect.dart _onConnectTap): 'none', 'pick' (then check fresh and connect when
 *  ready), 'connect', 'disconnect'. */
export function tapDecision(s) {
	s.refusalChecks = 0; // a new tap: the last refusal is over
	switch (s.state) {
		case PENDING:
			return s.checklist.some((r) => r.id === 'receiver' && r.mark === 'todo') ? 'pick' : 'none';
		case READY: return 'connect';
		case CONNECTING:
		case CONNECTED: return 'disconnect';
		default: return 'none';
	}
}

/** What stops connect() before Java is asked (Dart throws these), or null. */
export function connectPrecheck(s, get, T) {
	if (s.btConnected)
		return 'Already connected...';
	if (s.connecting)
		return 'Already connecting, please wait...';
	const source = sourceOf(get('source'));
	const addr = String(get('target_bdaddr') ?? '');
	if (source === 'bt' && addr === '')
		return 'No receiver chosen';
	if (source !== 'bt' && streamName(T, source, sourcePrefs(get)) === '')
		return 'No receiver chosen';
	return null;
}

/** connect(): the session begins on this tap (before Java answers). */
export function connectStart(s, get) {
	const source = sourceOf(get('source'));
	s.sessionReceiverName = s.receiverName;
	s.sessionSeen = true;
	s.linkSource = source;
	s.sessionMock = null;
	s.gen++;
	s.startGrace = START_GRACE_CHECKS;
	s.demoSession = source !== DEMO_SOURCE ? '' : get('demo_mock') === true ? 'sent' : 'local';
	s.lastEnd = { reason: '', ts: 0 };
}

/** connect()'s end: Java's answer (true, false, or the error's text). Returns the new state written now, if any. */
export function connectAnswered(s, ok, err, key) {
	let status;
	if (ok === true) {
		status = 'Connecting...';
		if (idle(s.state))
			s.state = CONNECTING; // at once: Cancel is on screen, no second Connect (R6-A2)
	} else {
		status = err ? 'Could not start the connection: ' + err : 'Could not start the connection';
		s.startGrace = 0;
	}
	if (s.startGrace === 0 && idle(s.state))
		refused(s, status, key);
	else
		s.status = status;
}

/** The person's Disconnect: the start is over. */
export function disconnectTap(s) {
	s.startGrace = 0;
}

// ---- words of the screens ----

export const reconnectLostText = (secs) => `Link lost. Trying again every ${secs} seconds.`;

/** The idle card's main button label, or null (disabled). */
export function connectLabel(s, T) {
	if (s.state === READY)
		return s.receiverName === '' ? T('Connect') : T('Connect to {name}', { name: s.receiverName });
	if (s.state === PENDING && s.checklist.some((r) => r.id === 'receiver' && r.mark === 'todo'))
		return T('Choose receiver and connect');
	return null;
}

/** The idle line for a session that sends nothing; "" when it sends (R8-A2). */
export function idleNoSendText(kind, T) {
	switch (kind) {
		case 'demo': return T('DEMO replay shown here only: other apps get no position from it.');
		case 'off': return T('Sending to Android is turned off in Settings: other apps get no position from this app.');
		case 'nmea': return T("Sending to Android is turned off in Settings: apps that use Android's location get no position from this app. The NMEA output is on: while connected it sends the receiver's sentences.");
		case 'rtcm': return T("Sending to Android is turned off in Settings: apps that use Android's location get no position from this app. The NTRIP server or local caster is on: while connected it sends the receiver's correction data.");
		default: return '';
	}
}

/** The advice under "Connecting" for this kind of link. */
export function connectingAdvice(source, T) {
	switch (source) {
		case 'usb': return T('Make sure the receiver is switched on and its USB cable is plugged in.');
		case 'tcp': return T('Make sure the receiver is switched on and this device is on its network.');
		case 'serial': return T("Make sure the receiver is switched on and wired to this device's serial port.");
		case DEMO_SOURCE: return T('DEMO: replaying a recorded file, no receiver is needed.');
		default: return T('Make sure the receiver is switched on and near this device.');
	}
}

/** session_info's recording: 'off', 'on', 'paused'. */
export function sessionRecOf(info) {
	if (!info || typeof info !== 'object' || info.recording !== true)
		return 'off';
	return info.rec_paused === true ? 'paused' : 'on';
}

export function sessionRecFilesOf(info) {
	if (!info || typeof info !== 'object' || info.recording !== true || !Array.isArray(info.rec_files))
		return [];
	return info.rec_files.filter((n) => typeof n === 'string' && n !== '');
}

export function connectingRecText(r, T) {
	if (r === 'on')
		return T('Recording is on. Positions are saved again when the receiver is connected.');
	if (r === 'paused')
		return T('Recording is paused.');
	return null;
}

export function recTitle(r, T) {
	return r === 'on' ? T('Recording') : r === 'paused' ? T('Recording paused') : T('Not recording');
}

/** One setup step for a screen reader. */
export function checkRowSpoken(n, title, state, detail, T) {
	const head = T('Step {n}: {title}, {state}.', { n, title, state });
	return detail === '' ? head : head + ' ' + detail;
}

/** "14:03" of a time, from its fields in the shown zone (the shell gives hours and minutes). */
export const two = (n) => String(n).padStart(2, '0');

export const isGarminGlo = (name) => name.toLowerCase().startsWith('garmin glo');

// ---- banners (banners.dart, mock_options_logic.dart, datum_logic.dart) ----

const OFFSET_KEYS = ['mock_lat_offset_meters', 'mock_lon_offset_meters', 'mock_alt_offset_meters'];

/** A test offset is set (any non-zero one). */
export function offsetsActive(getv) {
	for (const k of OFFSET_KEYS) {
		const v = getv(k);
		const t = v === null || v === undefined ? '0' : String(v).trim();
		const d = /^[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?$/.test(t) ? Number(t) : 0;
		if (d !== 0)
			return true;
	}
	return false;
}

export function offsetNotice(send, demo, T) {
	if (demo === 'local')
		return T('A test offset is set. It does not move a DEMO replay shown here only');
	return mockSendOf(send) ? T('A test offset moves the position sent to other apps') : T('A test offset moves the position shown and recorded here');
}

function datumLabel(id, T) {
	switch (id) {
		case 'etrf2020': return 'ETRF2020';
		case 'etrf2014': return 'ETRF2014';
		case 'etrf2000': return 'ETRF2000';
		case 'osgb36': return T('OSGB36 (Great Britain, Helmert only)');
		case 'custom': return T('Custom parameters');
		default: return T('Off: WGS84 as received');
	}
}

/** The mock options banner's lines (mockShiftNotices); getv = the session's value else the setting's; `datum` the
 *  datum id the session or the args say (connect-args-logic mockOptArgs().mock_datum). */
export function mockShiftNotices(getv, demo, datum, T) {
	const out = [];
	const send = mockSendOf(getv('mock_send'));
	const hv = getv('mock_antenna_height_m');
	let h = typeof hv === 'number' ? hv : Number(String(hv ?? '').trim() === '' ? NaN : String(hv).trim());
	if (!Number.isFinite(h) || h < 0 || h > 100)
		h = 0;
	if (h > 0) {
		const a = { h: h.toFixed(2) };
		out.push(demo === 'local' ? T('Antenna height {h} m is set. It is not subtracted in a DEMO replay shown here only', a)
			: send ? T('Antenna height {h} m is subtracted from the altitude sent to other apps', a) : T('Antenna height {h} m is subtracted from the altitude shown and recorded here', a));
	}
	const kv = Number(getv('mock_hold_kmh'));
	const k = [1, 2, 3, 5].includes(kv) ? kv : 0;
	if (k > 0)
		out.push(demo === 'local' ? T('Hold below {k} km/h is set. A DEMO replay shown here only is not held', { k })
			: send ? T('The position sent to other apps is held while slower than {k} km/h', { k }) : T('The position shown and recorded here is held while slower than {k} km/h', { k }));
	if (typeof datum === 'string' && ['etrf2020', 'etrf2014', 'etrf2000', 'osgb36', 'custom'].includes(datum)) {
		const a = { datum: datumLabel(datum, T) };
		out.push(demo === 'local' ? T('Datum transformation to {datum} is set. A DEMO replay shown here only is not transformed', a)
			: send ? T('The position sent to other apps is transformed to {datum}: it is not WGS84. This app shows and records WGS84', a)
				: T('Datum transformation to {datum} is set. Nothing is sent: Send positions to Android is off', a));
	}
	return out;
}

/** The held line while the service holds the position (mock_held_kmh), or null. */
export function heldText(kmh, send, T) {
	const k = [1, 2, 3, 5].includes(kmh) ? kmh : 0;
	if (!(Number(kmh) > 0))
		return null;
	const h = k > 0 ? T(' (below {k} km/h)', { k }) : '';
	return mockSendOf(send) ? T('Held while stopped{h}: other apps get the stop position, not the live one.', { h })
		: T('Held while stopped{h}: the stop position is shown and recorded, not the live one.', { h });
}

/** The status block's detail under the headline (ui_logic.dart sendStateDetail). */
export function sendStateDetail(state, age, source, T) {
	const a = { ageSecs: Number.isFinite(age) ? age.toFixed(0) : '0' };
	switch (state) {
		case 'sending': return age < 1.5 ? T('Last position sent just now') : T('Last position sent {ageSecs} s ago', a);
		case 'stale': return T('Last position sent {ageSecs} s ago', a);
		case 'shownStale': return T('Last position received {ageSecs} s ago', a);
		case 'noFix': return T('Give the receiver a clear view of the sky. A cold start can take a few minutes.');
		case 'notSent': return T('Android did not take the position yet. Check that Bluetooth GNSS is the mock location app.');
		case 'noRmc': return T("Position data (GGA) arrives, but Android needs the RMC sentence. Turn on RMC output in the receiver's settings if it has one.");
		case 'demoLocal': return T('The positions come from a recorded file. Other apps get nothing unless you turn that on in Settings > DEMO replay.');
		case 'off': return T("The receiver is connected and shown here. Apps that use Android's location get nothing until you turn on Settings > Sent to Android > Send positions to Android.");
		default:
			if (source === DEMO_SOURCE && age > 0)
				return T('Nothing the app can show has arrived from the DEMO replay for {ageSecs} s.', a);
			if (source === DEMO_SOURCE)
				return T('If this stays, the DEMO file has no NMEA positions the app can read.');
			return source === 'usb' ? T('If this stays, the receiver may not be sending NMEA data. Check the baud rate (Change > USB).')
				: T('If this stays, the receiver may not be sending NMEA data.');
	}
}

// ---- the fix badge (fix_badge.dart) ----

/** fixIndex: the GGA fix quality as 0..8, -1 unknown (by fixQualityText's words). */
export function fixIndex(q) {
	const w = fixQualityText(q);
	return ['No fix', 'Autonomous', 'DGNSS', 'PPS', 'RTK fixed', 'RTK float', 'Dead reckoning', 'Manual', 'Simulation'].indexOf(w);
}

/** { word, spoken, tone (best | good | bad | none), live } for the title bar. */
export function fixBadgeOf(q, live, T) {
	const i = fixIndex(q);
	const W = [[T('NO FIX'), 'bad'], ['GNSS', 'good'], ['DGNSS', 'good'], ['PPS', 'good'], [T('RTK FIX'), 'best'], [T('FLOAT'), 'good'], [T('DR'), 'bad'],
		[T('MANUAL'), 'bad'], [T('SIM'), 'bad']];
	const [word, tone] = i >= 0 ? W[i] : ['-', 'none'];
	const full = i < 0 ? T('not known yet') : T(fixQualityText(q));
	const spoken = live || i < 0 ? T('Fix: {fix}', { fix: full }) : T('Fix: {fix}, last known, not current', { fix: full });
	return { word, spoken, tone, live };
}

// ---- the alarm row (alarm_logic.dart) ----

/** alarm_status's answer; anything malformed is skipped. */
export function parseAlarmStatus(m) {
	if (!m || typeof m !== 'object')
		return { active: [], silenced: false };
	const out = [];
	for (const e of (Array.isArray(m.active) ? m.active : []).slice(0, 16)) {
		if (!e || typeof e !== 'object' || typeof e.id !== 'string' || typeof e.text !== 'string' || !Number.isInteger(e.since_ms))
			continue;
		out.push({ id: e.id, text: e.text, sinceMs: e.since_ms, flaps: Number.isInteger(e.flaps) ? e.flaps : 0, flapping: e.flapping === true });
	}
	return { active: out, silenced: m.silenced === true && out.length > 0 };
}

/** "since 14:03:10 (2 min 5 s)"; hms = the since time's [hour, minute, second] in the shown zone (the shell). */
export function sinceText(sinceMs, nowMs, hms, utc, T) {
	const sec = Math.min(Math.max(Math.round((nowMs - sinceMs) / 1000), 0), 2 ** 31);
	const dur = sec < 60 ? `${sec} s` : sec < 3600 ? T('{s} min {s2} s', { s: Math.floor(sec / 60), s2: sec % 60 }) : `${Math.floor(sec / 3600)} h ${Math.floor((sec % 3600) / 60)} min`;
	return T('since {hour}:{minute}:{second}{UTC} ({dur})', { hour: two(hms[0]), minute: two(hms[1]), second: two(hms[2]), UTC: utc ? ' UTC' : '', dur });
}

export function alarmDetail(a, since, T) {
	return a.flapping ? T('{since}, comes and goes ({flaps} times)', { since, flaps: a.flaps }) : since;
}

// ---- Receiver details and Sent to Android (connect_screen_connected.dart, utils_ui.dart paramRow) ----

/** Keys the service sends only with a usable fix: drawn as old while no position is being sent. */
export const FIX_ONLY = Object.freeze(['n_sats', 'speed_kmh', 'speed_mph', 'speed_m_s', 'mock_location_gnss_bearing']);

export const DETAIL_ROWS = Object.freeze([['Time from GNSS', 'ANY_rmc_ts'], ['Fix status', 'ANY_status'], ['Fix quality', 'ANY_fix_quality'],
	['GNSS bearing (deg)', 'mock_location_gnss_bearing'], ['Speed (km/h)', 'speed_kmh'], ['Speed (mph)', 'speed_mph'], ['Speed (m/s)', 'speed_m_s'],
	['Orthometric (MSL) Height', 'ANY_alt'], ['Geoidal Height', 'ANY_geoidal_height'], ['Ellipsoidal Height', 'ANY_ellipsoidal_height'], ['HDOP', 'hdop'], ['VDOP', 'vdop'],
	['Satellites used', 'n_sats'], ['Galileo', 'GA_n_sats_used'], ['GPS', 'GP_n_sats_used'], ['GLONASS', 'GL_n_sats_used'], ['BeiDou', 'GB_n_sats_used'],
	['QZSS', 'GQ_n_sats_used'], ['u-blox fix type', 'UBX_POSITION_navStat'], ['Horizontal accuracy (m)', 'UBX_POSITION_hAcc'], ['Vertical accuracy (m)', 'UBX_POSITION_vAcc'],
	['GST RMS (m)', 'gst_rms'], ['GST latitude sigma (m)', 'gst_lat_sd'], ['GST longitude sigma (m)', 'gst_lon_sd'], ['GST altitude sigma (m)', 'gst_alt_sd'],
	['Correction age (s)', 'diff_age_s'], ['Reference station', 'diff_station'], ['Update rate (Hz)', 'rx_rate_hz'], ['Data rate (B/s)', 'rx_bytes_per_s'],
	['Receiver battery (%)', 'rx_battery_pct']]);

export const QSTARZ_ROWS = Object.freeze([['Device time', 'time'], ['Fix status', 'fix_status_matched'], ['Float speed (km/h)', 'float_speed_kmh'],
	['Float height (m)', 'float_height_m'], ['Heading (degrees)', 'heading_degrees'], ['G-sensor X', 'g_sensor_x'], ['G-sensor Y', 'g_sensor_y'], ['G-sensor Z', 'g_sensor_z'],
	['Max SNR', 'max_snr'], ['HDOP', 'hdop'], ['VDOP', 'vdop'], ['N Satellites in view', 'satellite_count_view'], ['N Satellites used', 'satellite_count_used'],
	['Fix quality', 'fix_quality_matched'], ['Battery (%)', 'battery_percent']]);

export const SENT_ROWS = Object.freeze([['System Time at Mock', 'mock_location_system_ts'], ['GNSS Time at Mock', 'mock_location_gnss_ts'],
	['Mock use System Time', 'mock_location_timestamp_use_system_time'], ['Time before the offset', 'mock_location_base_ts'], ['Receiver lat (deg)', 'mock_location_base_lat'],
	['Receiver lon (deg)', 'mock_location_base_lon'], ['Receiver alt (m)', 'mock_location_base_alt'], ['Time Offset (secs)', 'mock_timestamp_offset_secs'],
	['Lat offset (m)', 'mock_lat_offset_meters'], ['Lon offset (m)', 'mock_lon_offset_meters'], ['Alt offset (m)', 'mock_alt_offset_meters'], ['Sent: time', 'mock_location_set_ts'],
	['Sent: lat (deg)', 'mock_location_set_lat'], ['Sent: lon (deg)', 'mock_location_set_lon'], ['Sent: accuracy (m)', 'mock_location_set_accuracy'],
	['Sent: vertical accuracy (m)', 'mock_location_set_vaccuracy'], ['Sent: alt (m)', 'mock_location_set_alt'], ['Sent: bearing (deg)', 'mock_location_set_bearing'],
	['Mock altitude type', 'alt_type'], ['Antenna height subtracted (m)', 'mock_antenna_height_m'], ['Held while stopped', 'mock_held'],
	['Hold below (km/h, 0 = off)', 'mock_hold_kmh'], ['GGA count', 'ALL_GGA_count'], ['RMC count', 'ALL_RMC_count']]);

// values JSON brings as whole numbers that Dart held as doubles (decimals shown), by key
const DOUBLE_PARAM = /(^speed_|_alt$|_height$|^hdop$|^vdop$|bearing|_lat$|_lon$|accuracy|^gst_|^diff_age_s$|^rx_rate_hz$|_offset_|^mock_antenna_height_m$|_hAcc$|_vAcc$|^float_)/;

/** One row's shown value and whether it is drawn as old: (key, value, setTs, valuesLive, T, tsText). tsText(ms) is
 *  the shell's "yyyy-MM-dd HH:mm:ss.SSS" in the phone's zone. */
export function paramCell(key, value, setTs, valuesLive, T, tsText) {
	const sentRow = key.startsWith('mock_location_set_') || key === 'mock_location_system_ts' || key === 'mock_location_gnss_ts';
	if (sentRow && Number.isInteger(setTs) && setTs <= 0)
		return { text: T('Not sent'), old: false };
	let v = value;
	if (v === undefined || v === '' || (typeof v === 'number' && !Number.isFinite(v)))
		v = null;
	if (key.endsWith('_ts') && Number.isInteger(v) && v <= 0)
		v = null; // no time: "No data", never 1970 (R21-C1)
	let text;
	if (v === null)
		text = T('No data');
	else if (typeof v === 'number' && key.endsWith('_ts') && Number.isInteger(v))
		text = tsText(v);
	else if (typeof v === 'number' && key.endsWith('_n_bytes') && Number.isInteger(v))
		text = Math.trunc(v / 1000) + ' kB';
	else if (typeof v === 'number' && (!Number.isInteger(v) || DOUBLE_PARAM.test(key)))
		text = v.toFixed(key.endsWith('_lat') || key.endsWith('_lon') ? 7 : 2);
	else
		text = String(v);
	return { text, old: (FIX_ONLY.includes(key) || sentRow) && !valuesLive };
}

/** "N damaged of M"; "-" before any packet. */
export function packetsText(pkts, bad, T) {
	if (!Number.isInteger(pkts) || pkts <= 0)
		return '-';
	return T('{b} damaged of {pkts}', { b: Number.isInteger(bad) && bad >= 0 ? bad : 0, pkts });
}

/** The receiver's own model / firmware rows that are known. */
export function receiverInfoRows(p, T) {
	const out = [];
	for (const [label, key] of [['Receiver model', 'rx_model'], ['Firmware', 'rx_fw'], ['Hardware version', 'rx_hw'], ['Protocol version', 'rx_protver']]) {
		const x = p[key];
		if (typeof x === 'string' && x.trim() !== '')
			out.push([T(label), x.trim()]);
	}
	return out;
}
