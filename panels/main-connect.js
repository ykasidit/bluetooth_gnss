// The main screen's connect flow and the connected screen's extra sections (batray_merge phase 4, WP-P2): the shell
// over connect-logic.js. One supervised loop runs the 2 s check (lib/connect.dart checkConnectState, single flight by
// construction: a fresh check asked for waits for the one in flight, then runs its own); the Connect tap, connect()
// and disconnect() are the Dart screen's calls with the same args (connect-args-logic.js). It draws the idle card
// and Setup checklist, the Connecting screen, the alarm row, the banners, the status block's detail, Receiver
// details, Sent to Android, the recording summary and the fix badge. The map loop of app.js is not touched.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { Channel, Flag, select, sleep } from './sync.js';
import { call, callOr, isViewer, on as onShell, post } from './bridge.js';
import { onLang, phrases, tr, trFrom } from './lang.js';
import { pref, prefsLoaded, setPref, watchPrefs } from './prefs.js';
import { button, chev, el, fill, notice, syncKeyed, syncRows } from './ui.js';
import { icon, setIcon, setLabel } from './icons.js';
import { holdCompass } from './main-view.js';
import * as C from './connect-logic.js';
import * as A from './connect-args-logic.js';
import { fixQualityOf } from './view-text.js';
import { mountCorrections } from './corrections.js';
import { onLiveArgs, pushLiveArgs } from './live-push.js';
import { screenOnWanted } from './settings-logic.js';
import { hashOf } from './router-logic.js';
import { arrive, settle } from './motion.js';
import { appReady } from './app-start.js';
import { mountRecordingCard } from './recording-card.js';
import { mountUbloxCard } from './ublox-card.js';
import { expFeature } from './experimental-logic.js';
import { pickedRefusal } from './track-layers-logic.js';
import { shareButton, shareModel, shareOnText } from './share-logic.js';
import { DEFAULT_VIEW, PREF_MAP_LAST_VIEW, lastViewText } from './map-logic.js';
import { TRIP_NOTE, tripRows } from './trip-logic.js';

const CHECK_MS = 2000;
const SWITCH_WAIT_MS = 6000;
const SWITCH_LOOK_MS = 250;
const FRESH_WAIT_MS = 20000;
const $ = (id) => document.getElementById(id);
const s = C.connState();
const kick = new Channel(); // { done: Flag } a fresh check asked for
const life = new AbortController();
let view = null; // the newest Rust view state
let alarms = { active: [], silenced: false };
let alarmNow = 0;
let logDir = null;
let screenOn = null;
let drawn = false; // the first check is on the screen
let ntripStatus = {};
let langGen = 0; // a node built in another language is built again (the keyed rows' signatures carry it)
const idleKeep = new Map(), checkKeep = new Map(), alarmKeep = new Map(), bannerKeep = new Map(); // keyed rows, one node each

/** The corrections status the last check read (corrections.js reads it). */
export const ntripStatusNow = () => ntripStatus;

const get = (k) => pref(k, null);
const T = (en, a) => tr(en, a);
const dlog = (msg) => void callOr('dlog', { msg }, null);

// ---- the 2 s check ----

async function pairedNow(signal) {
	const l = await callOr('get_bd_list', null, null, { signal });
	if (Array.isArray(l))
		return l.map(C.pairedOf).filter((d) => d !== null);
	const m = await callOr('get_bd_map', null, {}, { signal });
	return m && typeof m === 'object' ? Object.entries(m).map(([addr, name]) => ({ addr, name: String(name), majorClass: -1, spp: false, type: 0 })) : [];
}

async function permsNow(signal) {
	const m = await callOr('permissions_state', null, null, { signal });
	if (m && typeof m === 'object')
		return { missing: Array.isArray(m.missing) ? m.missing.filter((x) => typeof x === 'string') : [], blocked: m.blocked === true };
	const l = await callOr('check_permissions_not_granted', null, ['failed_to_list_ungranted_permissions'], { signal });
	return { missing: Array.isArray(l) ? l.filter((x) => typeof x === 'string') : [], blocked: false };
}

async function idleAnswers(signal, ans) {
	if (!s.grantedPerm) {
		ans.perm = await permsNow(signal);
		if (ans.perm.missing.length)
			return;
	}
	if (A.sourceOf(get('source')) === 'bt') {
		ans.btOn = (await callOr('is_bluetooth_on', null, false, { signal })) === true;
		if (!ans.btOn)
			return;
		ans.paired = await pairedNow(signal);
	}
	// the mock and battery steps only when the receiver step passed (asked as Dart asks them)
	const probe = C.deviceDecide({ ...s, checklist: [] }, get, { ...ans, mockOn: true }, T);
	if (!probe.rows.some((r) => r.id === 'battery' || r.id === 'mock'))
		return;
	if (A.mockSendOf(get('mock_send')))
		ans.mockOn = (await callOr('is_mock_location_enabled', null, false, { signal })) === true;
	if (ans.mockOn !== false || !A.mockSendOf(get('mock_send'))) {
		const b = await callOr('battery_optimization_ignored', null, null, { signal });
		ans.batteryIgnored = typeof b === 'boolean' ? b : null;
	}
}

async function summaryNow(signal) {
	const bd = A.sourceOf(get('source')) === 'bt' ? await callOr('get_bd_map', null, {}, { signal }) : {};
	const sel = C.selectedSummary(get, bd && typeof bd === 'object' ? bd : {}, T);
	s.selected = sel.summary;
	s.receiverName = sel.name;
}

/** A track file another app opened us with or shared to us (lib/map_layers.dart TrackImportListener): the full-screen
 *  map opens with it as a layer. The name is the person's: on screen only. @param {any} imp take_track_import's answer */
function trackImport(imp) {
	if (!imp || typeof imp !== 'object')
		return;
	const no = pickedRefusal(imp);
	if (no !== null) {
		notice(tr(no));
		return;
	}
	const name = imp.path.split('/').pop() || '';
	location.hash = hashOf('fullmap', [], { layer: name, dir: 'track_layers', label: typeof imp.name === 'string' && imp.name !== '' ? imp.name : tr('A file you chose') });
}

async function checkOnce(signal) {
	const gen = C.checkBegin(s);
	alarms = C.parseAlarmStatus(await callOr('alarm_status', null, null, { signal }));
	if (alarms.active.length)
		alarmNow = Date.now();
	const ans = { connected: (await callOr('is_bt_connected', null, false, { signal })) === true };
	s.btConnected = ans.connected;
	ntripStatus = await callOr('ntrip_status', null, {}, { signal }) || {};
	trackImport(await callOr('take_track_import', null, null, { signal })); // lib/connect.dart _pollNtrip: pollTrackImport
	sharing = shareModel(await callOr('share_status', null, null, { signal })).on;
	const want = screenOnWanted(ans.connected, get('keep_screen_on'));
	if (want !== screenOn) {
		screenOn = want;
		await callOr('keep_screen_on', { on: want }, null, { signal });
	}
	if (ans.connected) {
		if (s.selected === C.LOADING_DEVICE)
			await summaryNow(signal); // the app opened on a session the service already had
		if (C.seeSession(s, get)) {
			const demo = await callOr('demo_session', null, null, { signal });
			s.demoSession = typeof demo === 'string' ? demo : A.demoSessionOf(A.sourceOf(get('source')), get('demo_mock'));
		}
		const info = await callOr('session_info', null, null, { signal });
		C.sessionInfo(s, info);
		s.linkedRecording = C.sessionRecOf(info);
	} else {
		ans.connecting = (await callOr('is_conn_thread_alive', null, false, { signal })) === true;
		s.connecting = ans.connecting;
		if (ans.connecting || (ans.reconnecting = (await callOr('is_auto_reconnecting', null, false, { signal })) === true)) {
			const info = await callOr('session_info', null, null, { signal });
			C.sessionInfo(s, info);
			s.sessionRecording = C.sessionRecOf(info);
			s.audioRetry = !!info && typeof info === 'object' && info.bt_audio_retry === true;
			ans.reconnectSecs = A.sessionReconnectSecs(info, get('reconnect_interval_secs'));
		} else
			await idleAnswers(signal, ans);
	}
	const d = C.deviceDecide(s, get, ans, T);
	if (d.selected) {
		s.selected = d.selected.summary;
		s.receiverName = d.selected.name;
	}
	let lastEnd = null;
	if (C.stateIndex(d.state) <= C.stateIndex(C.READY)) {
		s.checklist = C.fillRows(d.rows, get, T);
		const line = C.setupLine(s, s.checklist);
		if (line)
			dlog(line);
		const m = await callOr('get_last_end', null, null, { signal });
		lastEnd = { reason: m && typeof m.reason === 'string' ? m.reason : '', ts: m && Number.isInteger(m.ts) ? m.ts : 0 };
		s.idleSend = A.idleSendNow(get);
	}
	signal.throwIfAborted();
	const was = s.state;
	const r = C.checkEnd(s, gen, d, lastEnd);
	if (r.clearLastEnd)
		await callOr('clear_last_end', null, null, { signal });
	if (was !== s.state)
		dlog(`ui state: ${was} -> ${s.state}`);
	signal.throwIfAborted();
	render();
	if (!drawn) {
		drawn = true;
		if (isViewer())
			post({ k: 'drawn' }); // the screen is whole: viewer-bridge.js
	}
}

async function checkLoop(signal) {
	for (;;) {
		// every fresh check asked for before this one starts is answered by it (it began after their call)
		const askers = [];
		while (kick.size > 0)
			askers.push(kick.take());
		try {
			await checkOnce(signal);
		} finally {
			for (const w of askers)
				w.done.set(true);
		}
		await select(signal, { t: (x) => sleep(CHECK_MS, x), k: (x) => kick.ready({ signal: x }) });
	}
}

/** The check loop, supervised: a throw is logged once by kind and the loop starts again. */
async function checkSupervise(signal) {
	for (;;) {
		try {
			await checkLoop(signal);
		} catch (e) {
			if (signal.aborted)
				return;
			dlog('connect check failed: ' + String(e && e.name || 'Error'));
			await sleep(CHECK_MS, signal);
		}
	}
}

/** A check that starts after this call (checkConnectStateFresh). */
async function fresh() {
	const done = new Flag(false);
	kick.push({ done });
	await done.wait(true, { ms: FRESH_WAIT_MS, signal: life.signal });
}

// ---- the person's taps ----

async function expOffNow() {
	const source = A.sourceOf(get('source'));
	const allowed = (id) => A.expAllowed(id, get);
	if (source === 'bt') {
		const addr = String(get('target_bdaddr') ?? '');
		const scanned = A.scannedNameFor(addr, get);
		const d = (await pairedNow(life.signal)).find((x) => x.addr === addr);
		const name = d ? d.name : scanned;
		return A.expOffForBt(name, A.usesBle(name, d ? d.type : 0, !d && scanned !== ''), allowed);
	}
	const f = A.expFeatureOfSource(source);
	return f !== null && !allowed(f) ? f : null;
}

async function usbDevices() {
	const l = await callOr('list_usb_devices', null, [], { signal: life.signal });
	return Array.isArray(l) ? l.filter((d) => d && typeof d === 'object') : [];
}

async function usbAllowed(name) {
	return (await callOr('request_usb_permission', { name }, false, { ms: 70000, signal: life.signal })) === true;
}

/** connect(): throws the Dart texts that stop it before the call. */
async function connectNow() {
	dlog('connect: start');
	if (get('ble_gap_scan_mode') === true && (await callOr('is_coarse_location_enabled', null, false, { signal: life.signal })) !== true)
		throw new Error('Location permission required for BLE GAP mode');
	const pre = C.connectPrecheck(s, get, T);
	if (pre)
		throw new Error(pre);
	if ((await callOr('is_conn_thread_alive', null, false, { signal: life.signal })) === true)
		throw new Error('Already connecting, please wait...');
	const source = A.sourceOf(get('source'));
	const off = await expOffNow();
	if (off !== null) {
		dlog(`connect: experimental feature ${off} is turned off`);
		throw new Error(A.expRefusalText(off));
	}
	if (source === 'usb') {
		const d = A.findUsbDevice(await usbDevices(), A.sourcePrefs(get));
		if (d === null)
			throw new Error('The USB receiver is not plugged in.');
		const name = String(d.name ?? '');
		if (d.has_permission !== true && !(await usbAllowed(name)))
			throw new Error('Android did not allow access to the USB receiver.');
		await setPref('usb_device_name', name);
	}
	if (A.radioChosen(get) && A.expAllowed('usb_radio', get)) {
		const rx = source === 'usb' ? String(get('usb_device_name') ?? '') : '';
		const r = A.findRadioDevice(await usbDevices(), get, rx);
		if (r !== null) {
			const name = String(r.name ?? '');
			if (r.has_permission === true || (await usbAllowed(name)))
				await setPref('usb_radio_name', name);
			else
				dlog('connect: usb radio not allowed by Android');
		}
	}
	await summaryNow(life.signal);
	C.connectStart(s, get);
	const bdMap = source === 'bt' ? await callOr('get_bd_map', null, {}, { signal: life.signal }) : {};
	const btScan = source === 'bt' ? A.btScanArgs(String(get('target_bdaddr') ?? ''), bdMap && typeof bdMap === 'object' ? bdMap : {}, get) : {};
	await callOr('clear_last_end', null, null, { signal: life.signal });
	if (logDir === null) {
		const d = await callOr('get_log_dir', null, '', { signal: life.signal });
		logDir = typeof d === 'string' ? d : '';
	}
	let ok = false, err = null;
	try {
		ok = (await call('connect', A.connectArgs(get, { logDir, btScan }), { signal: life.signal })) === true;
		dlog(`connect: service answered ${ok ? 'connecting' : 'refused'} (source ${source})`);
	} catch (e) {
		err = String(e && e.message || e).split('\n')[0];
		dlog('connect: could not start the connection');
	}
	C.connectAnswered(s, ok, err, C.receiverKey(get, T));
	life.signal.throwIfAborted();
	render();
}

/** The big button on an open Setup step: do that step. @returns {boolean} whether there was one */
function stepTap() {
	const step = nextStep();
	if (!step)
		return false;
	void step.act(); // the 2 s check shows what came of it
	return true;
}

async function connectTap() {
	try {
		if (stepTap())
			return;
		const d = C.tapDecision(s);
		if (d === 'pick')
			location.hash = '#/picker?then=connect';
		else if (d === 'connect')
			await connectNow();
		else if (d === 'disconnect')
			await disconnect();
	} catch (e) {
		const why = String(e && e.message || e);
		dlog('connect tap: refused');
		C.refused(s, why, C.receiverKey(get, T));
		life.signal.throwIfAborted();
		render();
	}
}

/** The receiver picker chose one after a "Choose receiver and connect" tap: check, then connect when ready. */
export async function pickedThenConnect() {
	await fresh();
	if (s.state === C.READY)
		await connectTap();
}

/** The picker chose another receiver while one is connected or connecting: end that, then connect to the new one. The
 *  same one again changes nothing. @param {string} was C.receiverKey before the choice */
export async function pickedThenSwitch(was) {
	if (C.receiverKey(get, T) === was)
		return;
	if (s.state !== C.CONNECTED && s.state !== C.CONNECTING) {
		await pickedThenConnect();
		return;
	}
	const mine = disconnects + 1; // this switch's own Disconnect
	switching = mine;
	try {
		await disconnect();
		await switchWhenEnded(mine);
	} finally {
		if (switching === mine) // else a newer switch owns it
			switching = 0;
	}
	if (!life.signal.aborted)
		render();
}

/** @param {number} mine this switch's count of Disconnect taps: another tap ends it */
async function switchWhenEnded(mine) {
	// the old link's thread lives on for a moment after Disconnect (a close in flight waits up to a second): a Connect
	// before it ended is refused
	const until = performance.now() + SWITCH_WAIT_MS;
	while (C.stateIndex(s.state) > C.stateIndex(C.READY) && performance.now() < until) {
		await sleep(SWITCH_LOOK_MS, life.signal);
		await fresh();
		if (disconnects !== mine)
			return; // the person tapped Cancel meanwhile
	}
	if (C.stateIndex(s.state) > C.stateIndex(C.READY))
		notice(tr('The old connection has not ended yet. The Connect button comes back when it has.'), 8000);
	else {
		switching = 0;
		await pickedThenConnect();
	}
}

let switching = 0; // > 0: a switch waits for the old connection to end (the screen names neither receiver)
/** @returns {boolean} */
export const isConnected = () => s.state === C.CONNECTED;
let disconnects = 0; // taps on Disconnect / Cancel: a switch that waits gives way to one
async function disconnect() {
	disconnects++;
	C.disconnectTap(s);
	await callOr('disconnect', null, null, { signal: life.signal });
	await fresh(); // now, not at the next check (R8-A3)
}

async function openSystem(method) {
	return (await callOr(method, null, false, { signal: life.signal })) === true;
}

async function turnOnBluetooth() {
	if (!(await openSystem('request_enable_bluetooth')))
		await openSystem('open_phone_blueooth_settings');
}

async function silenceAlarms() {
	await callOr('alarm_silence', null, null, { signal: life.signal });
	alarms = C.parseAlarmStatus(await callOr('alarm_status', null, null, { signal: life.signal }));
	life.signal.throwIfAborted();
	renderAlarms();
}

// ---- drawing ----

const show = (id, on) => {
	$(id).hidden = !on;
};

/** The one thing the first open Setup step asks for: the big button does it (null: Connect itself is on it).
 *  @returns {{ id: string, label: string, icon: string, act: () => any }|null} */
function nextStep() {
	const r = s.checklist.find((x) => x.mark === 'todo');
	if (!r || C.connectLabel(s, T) !== null)
		return null;
	switch (r.id) {
		case 'permissions':
			return r.blocked ? { id: r.id, label: tr('Open app settings'), icon: 'settings', act: () => openSystem('open_app_settings') }
				: { id: r.id, label: tr('Allow'), icon: 'check_circle', act: () => callOr('request_permissions', null, null) };
		case 'bluetooth':
			return { id: r.id, label: tr('Turn on'), icon: 'bluetooth_connected', act: turnOnBluetooth };
		case 'mock':
			return { id: r.id, label: tr('Show me how'), icon: 'menu_book', act: () => {
				location.hash = '#/guide';
			} };
		default:
			return null;
	}
}

/** A step's own buttons: the ones the big button above does not have. */
function rowActions(r) {
	const bt = A.sourceOf(get('source')) === 'bt';
	const above = nextStep();
	if (r.mark === 'todo')
		switch (r.id) {
			case 'permissions':
				if (above && above.id === r.id)
					return r.blocked ? [] : [button(tr('Open app settings'), () => openSystem('open_app_settings'))];
				return [r.blocked ? null : button(tr('Allow'), () => callOr('request_permissions', null, null)),
					button(tr('Open app settings'), () => openSystem('open_app_settings'))];
			case 'bluetooth':
				return [above && above.id === r.id ? null : button(tr('Turn on'), turnOnBluetooth), button(tr('Use USB or network'), () => {
					location.hash = '#/picker';
				})];
			case 'receiver':
				return [button(tr('Choose'), () => {
					location.hash = '#/picker';
				}), bt ? button(tr('Pair a receiver'), () => openSystem('open_phone_blueooth_settings')) : null];
			case 'mock':
				return above && above.id === r.id ? [] : [button(tr('Show me how'), () => {
					location.hash = '#/guide';
				})];
			case 'battery':
				return [button(tr('Open battery settings'), () => openSystem('open_battery_optimization_settings'))];
			default:
				return [];
		}
	return [];
}

const MARK = { done: 'check_circle', todo: 'error', notYet: 'radio_button_unchecked' };
const WORD = { done: 'done', todo: 'to do', notYet: 'not yet' };

function checkRow(r, i) {
	const word = tr(WORD[r.mark]);
	const title = phrases(r.title);
	return el('li', { class: 'check ' + r.mark, 'data-id': r.id }, icon(MARK[r.mark]),
		el('div', { role: 'group', 'aria-label': C.checkRowSpoken(i + 1, r.title, word, r.detail, T) },
			el('div', { class: 'ct', 'aria-hidden': 'true' }, el('span', { class: 'mark sr' }, word + ' '), `${i + 1}. ${title ? title.join('') : r.title}`),
			r.detail ? el('div', { class: 'rs', 'aria-hidden': 'true' }, r.detail) : null),
		r.id === 'permissions' && r.mark === 'todo' ? el('details', { class: 'why2' }, el('summary', null, el('span', { class: 'why' }, tr('Why?')), chev()), el('div', { class: 'rs pre' }, tr("• Nearby devices: to talk to a Bluetooth receiver.\n• Location: Android requires it for an app that provides location to other apps. This app reads your phone's own position only if you choose \"The phone's position\" as the position sent to a corrections caster.\n• Notifications (optional): to show the connection status."))) : null,
		el('div', { class: 'brow left' }, ...rowActions(r)));
}

/** The Setup list, one node per step: a step is built again only when what it shows changed (final 2 F1: a
 *  press on its button that spans the 2 s check still clicks). */
function renderChecklist() {
	const bt = A.sourceOf(get('source')) === 'bt';
	const step = nextStep(), above = step && step.id;
	syncKeyed($('checkrows'), checkKeep, s.checklist.map((r, i) => [r.id,
		JSON.stringify([langGen, i, r.mark, r.title, r.detail, r.blocked === true, bt, above === r.id]), () => checkRow(r, i)]));
	show('checklist', s.checklist.length > 0);
}

function renderIdle() {
	const label = C.connectLabel(s, T);
	const b = $('connect');
	const step = nextStep();
	const words = label || (step && step.label);
	setLabel(b, words || tr('Connect'));
	const ic = step ? step.icon : 'bluetooth_connected';
	if (b.dataset.shown !== ic) {
		b.dataset.shown = ic;
		setIcon(b, ic);
	}
	b.disabled = !words;
	b.hidden = !words;
	$('istatus').textContent = trFrom(s.status);
	setLabel($('ichange'), tr('Change receiver'));
	show('ichange', C.receiverChosen(s, get));
	// kept while it says the same (final 2 F1): an opened "Why?" stays open over the 2 s check
	const line = s.state === C.READY ? C.idleNoSendText(s.idleSend, T) : null;
	syncKeyed($('idlesend'), idleKeep, line === null ? [] : line !== '' ? [['line', JSON.stringify([langGen, line]), () => el('p', { class: 'rs' }, line)]]
		: [['why', String(langGen), () => el('details', null, el('summary', null, el('span', { class: 'rs' }, tr('Other apps get a position only while this app is connected.'), ' ', el('span', { class: 'why' }, tr('Why?'))), chev()),
			el('p', { class: 'rs pre' }, tr("• While Bluetooth GNSS is the mock location app, most apps get location only while it is connected to your receiver.\n• When disconnected, the internal GPS won't work for most apps.\n• To restore normal GPS, open Developer options > Select mock location app > None.")),
			button(tr('Open Developer options'), () => openSystem('open_phone_developer_settings')))]]);
	renderChecklist();
	show('glo', C.isGarminGlo(s.receiverName));
}

function renderConnecting() {
	if (switching > 0) {
		$('cname').textContent = tr('Changing receiver...');
		$('clines').replaceChildren(el('p', null, tr('Ending the old connection first.')));
		return;
	}
	const name = s.sessionReceiverName;
	$('cname').textContent = name === '' ? tr('Connecting to your receiver...') : tr('Connecting to {name}...', { name });
	const lines = [];
	if (s.status.startsWith('Link lost'))
		lines.push(trFrom(s.status));
	const rec = C.connectingRecText(s.sessionRecording, T);
	if (rec)
		lines.push(rec);
	if (s.audioRetry)
		lines.push(tr('Bluetooth audio is connected - trying longer, it can make connecting slow'));
	if (ntripStatus && Number.isInteger(ntripStatus.kept_away_s))
		lines.push(tr('Corrections: the caster stays connected for up to 10 min while the receiver is away.'));
	lines.push(C.connectingAdvice(C.sourceShown(s, get), T));
	$('clines').replaceChildren(...lines.map((t) => el('p', null, t)));
}

function clock(ms) {
	const d = new Date(ms);
	return C.two(d.getHours()) + ':' + C.two(d.getMinutes());
}

function renderLastEnd() {
	const r = s.lastEnd.reason;
	show('lastend', r !== '' && C.stateIndex(s.state) <= C.stateIndex(C.READY));
	if (r !== '')
		fill($('lastend'), el('div', { class: 'rt' }, trFrom(r)), s.lastEnd.ts > 0 ? el('div', { class: 'rs' }, tr('at {time}', { time: clock(s.lastEnd.ts) })) : null);
}

function renderAlarms() {
	const box = $('alarms');
	show('alarms', alarms.active.length > 0);
	if (!alarms.active.length)
		return;
	const utc = get('time_ref') !== 'local';
	// one node per alarm and one Silence button, kept while unchanged (final 2 F1)
	const details = [];
	const items = alarms.active.map((a, i) => {
		const d = new Date(a.sinceMs);
		const hms = utc ? [d.getUTCHours(), d.getUTCMinutes(), d.getUTCSeconds()] : [d.getHours(), d.getMinutes(), d.getSeconds()];
		const head = tr('ALARM - {text}', { text: trFrom(a.text) });
		const detail = C.alarmDetail(a, C.sinceText(a.sinceMs, alarmNow || a.sinceMs, hms, utc, T), T);
		details.push(detail);
		return /** @type {[string, string, () => Node]} */ ([`a${i}`, head, () => el('div', { class: 'alarm' }, el('div', { class: 'rt' }, head), el('div', { class: 'rs', 'aria-live': 'off' }, detail))]);
	});
	items.push(alarms.silenced ? ['silenced', String(langGen), () => el('p', null, tr('Silenced until a new alarm starts'))]
		: ['silence', String(langGen), () => button(tr('Silence'), silenceAlarms, { id: 'silence', icon: 'notifications_active', main: true })]);
	syncKeyed(box, alarmKeep, items);
	// how long it has lasted ticks in place and is not read out (TalkBack hears an alarm once)
	box.querySelectorAll('.alarm .rs').forEach((n, i) => {
		if (n.textContent !== details[i])
			n.textContent = details[i];
	});
}

const sess = (k) => C.sessionOrPref(s, get, k);

async function removeOffsets() {
	for (const k of ['mock_lat_offset_meters', 'mock_lon_offset_meters', 'mock_alt_offset_meters'])
		await setPref(k, '0.0');
	await liveArgsNow();
}

async function liveArgsNow() {
	await pushLiveArgs(life.signal);
	life.signal.throwIfAborted();
	render();
}

// any page's setLiveArgs: the session now runs as the settings say (lib/connect.dart setLiveArgs sessionMock = null)
onLiveArgs(() => {
	s.sessionMock = null;
});

async function turnOffMockOptions() {
	await setPref('mock_antenna_height_m', '0.0');
	await setPref('mock_hold_kmh', 0);
	await setPref('mock_datum', 'off');
	await liveArgsNow();
}

let sharing = false; // the newest share_status (written by checkOnce)

function renderShare() {
	const b = $('sshare'), on = sharing && C.demoForBanners(s, get) !== 'local'; // a DEMO replay shown here only is not shared
	setLabel(b, tr(shareButton(on)));
	b.setAttribute('aria-pressed', String(on)); // lit while a share runs
}

function renderBanners() {
	renderShare();
	const demo = C.demoForBanners(s, get);
	const out = [];
	if (sharing) // a share goes on without a receiver and under other pages: it is never on unseen
		out.push(['sharing', JSON.stringify([langGen, demo]), () => el('div', { class: 'banner', 'data-banner': 'sharing' }, el('div', null, tr(shareOnText(demo))), button(tr('Share live'), () => {
			location.hash = hashOf('share');
		}))]);
	if (C.offsetsActive(sess)) {
		const t = C.offsetNotice(sess('mock_send'), demo, T);
		out.push(['offset', JSON.stringify([langGen, t]), () => el('div', { class: 'banner', 'data-banner': 'offset' }, el('div', null, t), button(tr('Remove offset'), removeOffsets, { icon: 'close' }))]);
	}
	const datum = s.sessionMock && typeof s.sessionMock.mock_datum === 'string' ? s.sessionMock.mock_datum : A.mockOptArgs(get).mock_datum;
	const lines = C.mockShiftNotices(sess, demo, datum, T);
	if (lines.length) {
		const t = lines.join('\n');
		out.push(['mock', JSON.stringify([langGen, t]), () => el('div', { class: 'banner', 'data-banner': 'mock' }, el('div', { class: 'pre' }, t), button(tr('Turn off'), turnOffMockOptions, { icon: 'close' }))]);
	}
	syncKeyed($('banners'), bannerKeep, /** @type {[string, string, () => Node][]} */ (out));
}

function tsText(ms) {
	const d = new Date(ms);
	const p = (n, w = 2) => String(n).padStart(w, '0');
	return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}.${p(d.getMilliseconds(), 3)}`;
}

function paramRows(rows, p, live) {
	return rows.map(([title, key]) => {
		const c = C.paramCell(key, p[key], p.mock_location_set_ts, live, T, tsText);
		return { key, label: tr(title), value: c.text, cls: c.old ? 'old' : '' };
	});
}

/** @type {HTMLElement[]} */
let tripEls = [];

/** The Trip section (lib/trip_view.dart) from the view state's trip figures; rows kept, only changed text written. */
function renderTrip(trip) {
	const rows = tripRows(trip, { speedUnit: get('speed_unit'), lenUnit: get('len_unit'), country: phoneCountry() }, T);
	if (tripEls.length !== rows.length) {
		tripEls = rows.map(() => el('div', { class: 'prow' }, el('span'), el('span', { class: 'pv' })));
		$('triprows').replaceChildren(...tripEls.slice(0, 2)); // distance and session time; the rest one tap away
		$('triprows2').replaceChildren(...tripEls.slice(2));
	}
	rows.forEach(([label, value, unit], i) => {
		const r = tripEls[i];
		const text = unit ? `${value} ${unit}` : value;
		if (r.children[0].textContent !== label)
			r.children[0].textContent = label;
		if (r.children[1].textContent !== text)
			r.children[1].textContent = text;
	});
}

/** The phone's region for the "Automatic" speed unit (lib/connect_screen_connected.dart deviceCountry). */
function phoneCountry() {
	for (const l of navigator.languages || [navigator.language || '']) {
		const m = /^[a-z]{2,3}[-_]([A-Za-z]{2})\b/.exec(l);
		if (m)
			return m[1].toUpperCase();
	}
	return '';
}

function renderConnected() {
	const v = view || {};
	const p = v.params && typeof v.params === 'object' ? v.params : {};
	const send = v.send || {};
	const live = send.values_live === true;
	const age = typeof send.age_s === 'number' ? send.age_s : 0;
	$('sdetail').textContent = send.state === 'noRmc' && typeof send.pvt_off === 'string' && send.pvt_off !== ''
		? tr('The receiver sends its position only as binary messages. To use them, turn on "{name}" in Settings > Experimental features.', { name: tr((expFeature(send.pvt_off) || { name: send.pvt_off }).name) })
		: send.state === 'sending' ? '' : C.sendStateDetail(send.state, age, C.sourceShown(s, get), T); // sending: the line above has its age
	const held = C.heldText(v.held_kmh, sess('mock_send'), T);
	$('held').textContent = held || '';
	show('held', held !== null);
	$('connto').textContent = s.sessionReceiverName === '' ? tr('Connected') : tr('Connected to {name}', { name: s.sessionReceiverName });
	const qstarz = typeof p.fix_status_matched !== 'undefined' || s.selected.startsWith('QSTARZ');
	// rows kept by key, only a changed text written (final 2 FR2-O3: TalkBack's focus and a selection stay)
	const info = C.receiverInfoRows(p, T).map(([l, x], i) => ({ key: `info${i}:${l}`, label: l, value: x }));
	syncRows($('drows'), [...(qstarz ? [] : info), ...paramRows(qstarz ? C.QSTARZ_ROWS : C.DETAIL_ROWS, p, live),
		...(qstarz ? [] : [{ key: 'packets', label: tr('Packets'), value: C.packetsText(p.rx_pkts, p.rx_bad, T) }])]);
	syncRows($('srows'), paramRows(C.SENT_ROWS, p, live));
	const real = s.demoSession === ''; // a replay has no receiver to walk away with, and is not one to connect at each start
	show('follow', real && !['off', 'demoLocal', 'shownStale'].includes(send.state));
	renderTrip(v.trip);
	show('autooffer', real && send.state === 'sending' && get('auto_offer_done') !== true);
	const b = C.fixBadgeOf(fixQualityOf(p), send.fix_word_live === true, T);
	const fb = $('fixbadge');
	fb.textContent = b.word;
	fb.setAttribute('aria-label', b.spoken);
	fb.className = 'fix ' + (b.live ? b.tone : 'none');
}

/** lib/connection_reach.dart DemoBanner: first on the status block and over the map while a DEMO replay is the
 *  session (final 2 F7). @param {boolean} connected */
function renderDemo(connected) {
	const d = connected ? s.demoSession : '';
	const text = d === '' ? '' : d === 'sent' && sess('mock_send') === false ? tr('DEMO - positions from a recorded file')
		: d === 'sent' ? tr('DEMO - positions from a recorded file, SENT to other apps') : tr('DEMO - positions from a recorded file, shown here only');
	for (const id of ['demobanner', 'mapdemo']) {
		const n = $(id);
		if (n.textContent !== text)
			n.textContent = text;
		n.hidden = text === '';
	}
}

/** The session that was up: when a check last saw it, and what kind it was; ended: it is over (0 = goes on). */
const up = { seen: 0, demo: false, ended: 0 };

/** What the screen says of a session that is over: the connected cards are gone, so it says why the screen is short. */
function renderEnded(idle) {
	const say = idle && up.ended > 0 && switching === 0 && s.lastEnd.reason === '';
	show('iended', say);
	if (say)
		$('iended').textContent = C.endedText(up.ended, up.seen, up.demo, clock(up.ended), T);
}

/** Before the cards of the new state are shown: 'end' the session is over, 'gap' its link went and it is retried or
 *  still closing (the old link's thread answers for a moment after a Disconnect), '' neither. */
function sessionStep(st) {
	const now = Date.now();
	if (st === C.CONNECTED) {
		up.seen = now;
		up.demo = s.demoSession !== '';
		up.ended = 0;
		return '';
	}
	if (up.ended > 0) {
		if (st === C.CONNECTING)
			up.seen = up.ended = 0; // a new start: the last session is old news
		return '';
	}
	if (up.seen === 0)
		return '';
	if (st === C.CONNECTING)
		return $('connecting').hidden ? 'gap' : '';
	up.ended = now;
	return 'end';
}

function render() {
	const st = s.state;
	const went = sessionStep(st);
	const idle = st === C.PENDING || st === C.READY;
	show('loading', st === C.LOADING);
	show('idle', idle);
	if (!idle)
		show('checklist', false);
	show('glo', false);
	const cameUp = st === C.CONNECTED && !$('connecting').hidden;
	show('connecting', st === C.CONNECTING);
	for (const e of document.querySelectorAll('#page-main .conn'))
		/** @type {HTMLElement} */ (e).hidden = st !== C.CONNECTED;
	show('disconnect', st === C.CONNECTING || st === C.CONNECTED);
	show('fixbadge', st === C.CONNECTED);
	document.documentElement.classList.toggle('linked', st === C.CONNECTED); // a page's title leaves the badge its room
	renderDemo(st === C.CONNECTED);
	holdCompass(); // the Sky view may have been hidden or shown: the compass follows (final 2 F4)
	renderAlarms();
	renderLastEnd();
	renderBanners();
	if (idle)
		renderIdle();
	if (st === C.CONNECTING)
		renderConnecting();
	if (st === C.CONNECTED)
		renderConnected();
	renderEnded(idle);
	if (cameUp)
		arrive($('sticon'));
	if (went === 'end' || (went === 'gap' && !$('page-main').hidden)) { // a short gap behind another page keeps the place
		window.dispatchEvent(new Event('maintop')); // nav.js
		settle($(idle ? 'idle' : 'connecting'));
	}
}

function staticWords() {
	$('loading').textContent = tr('Loading status...');
	$('hsetup').textContent = tr('Setup');
	$('glo').replaceChildren(el('h2', null, tr('Garmin GLO tips')), el('p', { class: 'pre' }, tr("• Blue light flashing slowly: waiting for this device. Solid blue: connected.\n• Green light flashing: searching for satellites. Solid green: position fix.\n• The GLO switches itself off after several minutes without a connection. Switch it on just before you tap Connect.\n(From Garmin's GLO 2 manual.)")));
	setLabel($('ccancel'), tr('Cancel'));
	setLabel($('cchange'), tr('Change receiver'));
	setLabel($('schange'), tr('Change receiver'));
	setLabel($('disconnect'), tr('Disconnect'));
	setLabel($('morebtn'), tr('More options'));
	setLabel($('sdisconnect'), tr('Disconnect'));
	renderShare();
	setLabel($('hposmore'), tr('All position values'));
	setLabel($('htripmore'), tr('All trip values'));
	$('hdetails').textContent = tr('Receiver details');
	$('hsent').textContent = tr('Sent to Android (advanced)');
	$('hfollow').textContent = tr('Check that your map app follows');
	$('pfollow').textContent = tr('Leave this phone or tablet here with your map app open and walk away with the receiver: the position must move with you. If it stays, that app is not using the mock location.');
	$('hpos').textContent = tr('Position');
	$('hsky').textContent = tr('Sky view');
	$('hbars').textContent = tr('Signal levels');
	$('hmap').textContent = tr('Map');
	$('hoff').textContent = tr('Offline maps');
	$('htrip').textContent = tr('Trip');
	setLabel($('tripreset'), tr('Reset'));
	$('tripreset').setAttribute('aria-label', tr('Start the trip figures again'));
	$('tripnote').textContent = tr(TRIP_NOTE);
	$('glancesec').setAttribute('aria-label', tr('At a glance'));
	$('hauto').textContent = tr('It works. Connect automatically next time?');
	$('autodone').textContent = tr('Done');
	$('autoreconnect').replaceChildren(el('div', { class: 'rt' }, tr('Reconnect if the link drops')));
	$('autostartl').replaceChildren(el('div', { class: 'rt' }, tr('Connect when the device starts')), el('div', { class: 'rs' }, tr('Android 14+ may refuse: a notification then offers Tap to connect.')));
	$('ar').checked = get('reconnect') === true;
	$('as').checked = get('autostart') === true;
}

async function autoSwitch(key, box) {
	try {
		await setPref(key, box.checked);
	} catch {
		box.checked = !box.checked;
		notice(tr('The setting could not be saved.'));
	}
}

onShell('session', () => { // the live viewer: what the session is called was told later (viewer-logic.js)
	s.sessionSeen = false;
	s.selected = C.LOADING_DEVICE;
	kick.push({ done: new Flag(false) });
});
onShell('view', (o) => {
	if (o && o.view && typeof o.view === 'object' && o.view.view_v === 1) {
		view = o.view;
		if (s.state === C.CONNECTED)
			renderConnected();
	}
});

const tapState = { busy: false };
async function tapOnce() {
	if (tapState.busy)
		return; // one tap at a time (a double tap must not connect twice)
	tapState.busy = true;
	try {
		await connectTap();
	} finally {
		tapState.busy = false;
	}
}
$('connect').addEventListener('click', () => void tapOnce());
$('disconnect').addEventListener('click', () => void disconnect());
// the last known position is where a map starts next time, before a fix (not a DEMO's)
document.addEventListener('visibilitychange', () => {
	const m = view && view.pos && view.pos.marker;
	if (document.hidden && s.state === C.CONNECTED && s.demoSession === '' && Array.isArray(m) && m.every(Number.isFinite))
		void setPref(PREF_MAP_LAST_VIEW, lastViewText(m[0], m[1], DEFAULT_VIEW.zoom));
});
$('sdisconnect').addEventListener('click', () => void disconnect());
$('sshare').addEventListener('click', () => {
	location.hash = '#/share';
});
for (const [id, then] of [['ichange', ''], ['cchange', '?then=switch'], ['schange', '?then=switch']])
	$(id).addEventListener('click', () => {
		location.hash = '#/picker' + then;
	});
$('ccancel').addEventListener('click', () => void disconnect());
$('tripreset').addEventListener('click', () => void callOr('view_clear_trip', null, null));
$('autodone').addEventListener('click', () => void setPref('auto_offer_done', true));
$('ar').addEventListener('change', () => void autoSwitch('reconnect', /** @type {HTMLInputElement} */ ($('ar'))));
$('as').addEventListener('change', () => void autoSwitch('autostart', /** @type {HTMLInputElement} */ ($('as'))));
onLang(() => {
	langGen++;
	staticWords();
	render();
});
watchPrefs((k) => {
	// the auto-connect offer's switches follow a change made in Settings (final 2)
	if (k === 'reconnect')
		/** @type {HTMLInputElement} */ ($('ar')).checked = get('reconnect') === true;
	if (k === 'autostart')
		/** @type {HTMLInputElement} */ ($('as')).checked = get('autostart') === true;
	render();
});

async function start(signal) {
	// the settings and the start steps come with the page frame (nav.js, app-start.js): the first check waits for them
	// up to 10 s for the start steps; never on settings that were not read (nav.js says so and tries again: FR1-F7)
	do {
		await appReady.wait(true, { ms: 10000, signal });
		signal.throwIfAborted();
	} while (!appReady.v && !prefsLoaded());
	staticWords();
	render();
	// the connected screen's cards in lib/connect_screen_connected.dart's order: RecordingCard after At a glance, the
	// Corrections section (and its line in the status block), then the u-blox card
	void mountRecordingCard(/** @type {HTMLElement} */ ($('reccard')), signal);
	void mountCorrections(/** @type {HTMLElement} */ ($('corrections')), signal, { line: $('corrline') });
	mountUbloxCard(/** @type {HTMLElement} */ ($('ubloxcard')), signal);
	await checkSupervise(signal);
}
void start(life.signal);
