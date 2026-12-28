// Settings (batray_merge phase 4, WP-P1a; the port of lib/settings_screen.dart): the receiver and its reach, DEMO
// replay, accuracy, the USB radio, Advanced (secure link, test offsets) on this page; the big groups are sub-pages:
// settings/look, settings/mock (Sent to Android), settings/recording, settings/alarms, settings/experimental (in
// settings-*.js); Corrections, Output to other apps and Settings file are pages of their own (ntrip, outputs,
// settingsfile). Stored keys, words and Java calls as the Dart page's.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { callOr } from '../bridge.js';
import { tr, trFrom } from '../lang.js';
import { pref, setPref } from '../prefs.js';
import { brief, button, card, chev, choiceRow, confirmDialog, dialog, el, iconCard, notice, switchRow, textRow } from '../ui.js';
import { alarmArgs, alarmsOn, alarmsOnText } from '../alarm-logic.js';
import { P_EXP_ON, expAllowed, expOffHint } from '../experimental-logic.js';
import { OFFSET_KEYS, P_SEND, mockSendOf, testOffsetsHint } from '../mock-options-logic.js';
import {
	ASK_GSV_FAMILIES, ASK_GSV_GROUP_TITLE, ASK_GSV_NOTE, ASK_GSV_PREF, CORR_RADIO, CORR_SRC, DEFAULT_RADIO_BAUD, GIVE_UP_CHOICES, RADIO_KEYS,
	RECONNECT_INTERVALS, USB_BAUDS, askGsvFamiliesOn, askGsvFamilyPref, demoMockWarning, demoName, giveUpLabel, giveUpOf, radioLabel,
	receiverSummary, reconnectSecsOf, reconnectSubtitle, sourceOf, usbDeviceSubtitle, validateDouble, validateDoublePositive,
} from '../settings-logic.js';
import { actionRow, flowChoiceRow, followSections, get, linkRow, phraseText, pickDialog, runQuiet, section } from './settings-ui.js';
import { pushLiveArgs } from '../live-push.js';
import { mountLook } from './settings-look.js';
import { mountMock } from './settings-mock.js';
import { mountAlarms } from './settings-alarms.js';
import { mountExperimental } from './settings-experimental.js';
import { mountRecording } from './settings-recording.js';

/** This page's own sub-pages. */
const SUBS = { look: 'Look and language', mock: 'Sent to Android', alarms: 'Alarms', experimental: 'Experimental features', recording: 'Recording' };

async function mountSub(sub, root, ctx) {
	if (sub === 'look')
		await mountLook(root, ctx);
	else if (sub === 'mock')
		await mountMock(root, ctx);
	else if (sub === 'alarms')
		await mountAlarms(root, ctx);
	else if (sub === 'experimental')
		await mountExperimental(root, ctx);
	else
		await mountRecording(root, ctx);
}

function reachRows(ctx) {
	const s = (k) => get(k);
	const gsvOn = s(ASK_GSV_PREF) !== false;
	const fam = el('details', { class: 'row col fold', 'data-key': 'ask_gsv_families' },
		el('summary', null, el('span', { class: 'grow' }, el('div', { class: 'rt' }, tr(ASK_GSV_GROUP_TITLE)),
			el('div', { class: 'rs' }, gsvOn ? tr('{n} of {total} ticked', { n: askGsvFamiliesOn(s), total: ASK_GSV_FAMILIES.length }) : tr('Not used while the request above is off'))), chev()),
		...ASK_GSV_FAMILIES.map(([id, name, note]) => switchRow(askGsvFamilyPref(id), name, GSV_SHORT[id] ? brief(GSV_SHORT[id], note) : tr(note), { disabled: !gsvOn })));
	return [
		switchRow('reconnect', phraseText('Reconnect if the link drops'), reconnectSubtitle(tr, reconnectSecsOf(s('reconnect_interval_secs')), giveUpOf(s('reconnect_max_tries')))),
		...(s('reconnect') !== true ? [] : [choiceRow('reconnect_interval_secs', tr('Try again every'), RECONNECT_INTERVALS.map((n) => [n, tr('{n} seconds', { n })])),
		choiceRow('reconnect_max_tries', tr('Give up'), GIVE_UP_CHOICES.map((n) => [n, giveUpLabel(tr, n)]))]),
		openAppRow(ctx),
		switchRow(ASK_GSV_PREF, phraseText('Ask the receiver for satellite data when it sends none'), brief('Once per connection. Never sends a save or reset command.', ASK_GSV_NOTE)),
		fam,
	];
}

const KEPT_BATTERY = 'Asks for GSV only. The receiver may keep it while its backup battery lasts.';
/** The families whose receiver keeps the change, or whose command changes more: said in the row itself. */
const GSV_SHORT = { mtk: 'Sets the whole sentence list: may also turn on GLL, VTG, ZDA. The receiver may keep it.', sirf: 'Asks for GSV only. The receiver keeps it after power-off.',
	garmin: 'Asks for GSV only. The receiver may keep it after power-off.', airoha: KEPT_BATTERY, skytraq: KEPT_BATTERY };

function openAppRow(ctx) {
	const pkg = String(get('open_app') || '');
	const label = String(get('open_app_label') || '');
	const sub = pkg === ''
		? brief('None. Opens once when your connection comes up.', 'None. Opens the app you choose once, when a connection you started comes up (not after a reconnect). If Bluetooth GNSS is not on screen then, Android does not allow it: a notification offers the app instead.')
		: { short: label === '' ? pkg : label, more: tr('{label}. Opened once when a connection you started comes up; if Bluetooth GNSS is not on screen then, a notification offers it.', { label: label === '' ? pkg : label }) };
	return actionRow(phraseText('Open an app after connecting'), sub, tr('Choose'), () => chooseApp(ctx), { key: 'open_app', signal: ctx.signal });
}

async function chooseApp({ signal }) {
	const l = await callOr('list_launchable_apps', null, [], { signal, ms: 60000 });
	const apps = Array.isArray(l) ? l.filter((a) => a && typeof a === 'object' && typeof a.package === 'string') : [];
	const items = [['', tr('None')], ...apps.map((a) => [a.package, String(a.label || a.package)])];
	const picked = await pickDialog(tr('Open an app after connecting'), items, String(get('open_app') || ''), { signal }, apps.length === 0 ? tr('No apps found.') : null);
	if (picked === null)
		return;
	const a = apps.find((x) => x.package === picked);
	await setPref('open_app', picked);
	await setPref('open_app_label', a ? String(a.label || '') : '');
}

const RECEIVER_KEYS = /^(source|demo_uri|demo_name|target_bdaddr|ble_scan_addr|ble_scan_name|usb_.*|tcp_.*|serial_.*)$/;

async function receiverRow({ signal }, row) {
	const bd = await callOr('get_bd_map', null, {}, { signal });
	if (signal.aborted)
		return;
	const sub = row.querySelector('.rs');
	if (sub)
		sub.textContent = trFrom(receiverSummary(tr, get, bd && typeof bd === 'object' ? bd : {}));
}

function demoRows(ctx) {
	const mock = get('demo_mock') === true;
	return [
		actionRow(tr('DEMO track'), tr('{demo_name}. Try the app without a receiver: choose DEMO in the receiver list.', { demo_name: demoName(tr, get('demo_uri'), get('demo_name')) }),
			tr('Change'), () => chooseDemo(ctx), { key: 'demo_uri', signal: ctx.signal }),
		switchRow('demo_mock', tr('Send DEMO positions to other apps'),
			mock ? tr('On: other apps get the recorded positions as your location while the DEMO runs.') : tr('Off: the DEMO is shown in Bluetooth GNSS only.'),
			{ confirm: (v) => confirmDemoMock(v, ctx.signal) }),
	];
}

async function confirmDemoMock(on, signal) {
	if (!on)
		return true;
	return confirmDialog(tr('Send DEMO positions to other apps?'), demoMockWarning(tr), tr('Send them'), null, { signal });
}

async function chooseDemo({ signal }) {
	const which = await pickDialog(tr('DEMO track'), [['bundled', tr('The bundled track (made up, not recorded)')], ['file', tr('An NMEA file on this device...')]],
		String(get('demo_uri') || '') === '' ? 'bundled' : 'file', { signal });
	if (which === 'bundled') {
		await setPref('demo_uri', '');
		await setPref('demo_name', '');
	} else if (which === 'file') {
		const m = await callOr('pick_demo_file', null, null, { signal, ms: 600000 });
		if (m && typeof m.uri === 'string' && m.uri !== '') {
			await setPref('demo_uri', m.uri);
			await setPref('demo_name', String(m.name || ''));
		}
	}
}

function radioRows(ctx) {
	if (!expAllowed('usb_radio', get))
		return [el('div', { class: 'row off', 'data-key': 'usb_radio_off' }, el('div', { class: 'grow' }, el('div', { class: 'rt' }, tr('Corrections from a USB serial radio')), el('div', { class: 'rs' }, expOffHint(tr))))];
	const on = String(get(CORR_SRC) || '') === CORR_RADIO;
	const box = el('input', { type: 'checkbox', role: 'switch', id: 'usb_radio_on' });
	box.checked = on;
	box.addEventListener('change', () => void setPref(CORR_SRC, box.checked ? CORR_RADIO : 'ntrip'));
	const rows = [el('div', { class: 'row', 'data-key': CORR_SRC }, el('label', { for: 'usb_radio_on', class: 'grow' }, el('div', { class: 'rt' }, tr('Corrections from a USB serial radio')),
		el('div', { class: 'rs' }, tr('RTCM from a radio modem on a second USB port goes to the receiver. NTRIP is not used while this is on. Experimental: not yet tested by the developer with a real radio.'))), box)];
	if (on) {
		const label = radioLabel(tr, get);
		rows.push(
			actionRow(label === '' ? tr('Choose the radio') : label, label === '' ? tr('No radio chosen yet: corrections will not start') : tr('Tap to choose another'), tr('Change'), () => chooseRadio(ctx), { key: 'usb_radio_choose', signal: ctx.signal }),
			flowChoiceRow(tr('Baud rate'), tr('From the radio\'s manual'), USB_BAUDS.map((n) => [String(n), String(n)]),
				USB_BAUDS.map(String).includes(String(get(RADIO_KEYS.baud))) ? String(get(RADIO_KEYS.baud)) : String(DEFAULT_RADIO_BAUD),
				(v) => storeChoice(RADIO_KEYS.baud, v), { key: RADIO_KEYS.baud, signal: ctx.signal }),
			el('div', { class: 'row rs' }, tr('Applies from the next connection.')));
	}
	return rows;
}

async function storeChoice(key, v) {
	try {
		await setPref(key, v);
		return true;
	} catch {
		notice(tr('The setting could not be saved.'));
		return false;
	}
}

async function chooseRadio({ signal }) {
	const rx = sourceOf(get('source')) === 'usb' ? String(get('usb_device_name') || '') : '';
	for (;;) {
		const l = await callOr('list_usb_devices', null, [], { signal });
		const devs = Array.isArray(l) ? l.filter((d) => d && typeof d === 'object') : [];
		const items = devs.map((d, i) => {
			const isRx = rx !== '' && String(d.name || '') === rx;
			const prod = typeof d.product_name === 'string' && d.product_name.trim() !== '' ? d.product_name.trim() : tr('USB device');
			return [isRx ? -1 - i : i, prod, isRx ? `${usbDeviceSubtitle(tr, d)}\n${tr('This is the receiver')}` : usbDeviceSubtitle(tr, d)];
		});
		const body = devs.length === 0
			? [el('p', null, tr('No USB device found')), el('p', { class: 'dim' }, tr('Plug the radio in (a USB hub may be needed beside the receiver), then refresh.'))]
			: [];
		const pick = devs.length === 0
			? await dialog(tr('Choose the radio'), body, [[null, tr('Cancel')], ['refresh', tr('Refresh the list'), { main: true }]], { signal })
			: await pickDialog(tr('Choose the radio'), [...items, ['refresh', tr('Refresh the list')]], null, { signal });
		if (pick === 'refresh')
			continue;
		if (pick === null || typeof pick !== 'number' || pick < 0)
			return; // cancelled, or the receiver itself (it cannot be chosen)
		const d = devs[pick];
		const name = String(d.name || '');
		if (d.has_permission !== true && (await callOr('request_usb_permission', { name }, false, { signal, ms: 70000 })) !== true) {
			notice(tr('Android did not allow access to this device.'));
			return;
		}
		const prod = typeof d.product_name === 'string' && d.product_name.trim() !== '' ? d.product_name.trim() : tr('USB radio');
		await setPref(RADIO_KEYS.name, name);
		await setPref(RADIO_KEYS.vid, String(d.vendor_id ?? ''));
		await setPref(RADIO_KEYS.pid, String(d.product_id ?? ''));
		await setPref(RADIO_KEYS.product, prod);
		await setPref(RADIO_KEYS.port, '0');
		return;
	}
}

async function clearOffset(key, signal) {
	await setPref(key, '0.0');
	await pushLiveArgs(signal);
}

/** lib/banners.dart removeOffsets: the position offsets (not the time offset) back to 0. */
async function removeOffsets(signal) {
	for (const k of ['mock_lat_offset_meters', 'mock_lon_offset_meters', 'mock_alt_offset_meters'])
		await setPref(k, '0.0');
	await pushLiveArgs(signal);
}

function advancedRows(ctx) {
	const fields = [
		['mock_timestamp_offset_secs', tr('Time offset (seconds)'), tr('Example: -1.5')],
		['mock_lat_offset_meters', tr('Latitude offset (meters)'), tr('Example: -2.5')],
		['mock_lon_offset_meters', tr('Longitude offset (meters)'), tr('Example: 3.5')],
		['mock_alt_offset_meters', tr('Altitude offset (meters)'), tr('Example: -10.5')],
	];
	const rows = fields.map(([key, label, hint]) => {
		const r = textRow(key, label, { check: (t) => validateDouble(tr, t), inputmode: 'decimal', placeholder: hint, onChange: () => pushLiveArgs() });
		r.append(button(tr('Clear'), () => clearOffset(key, ctx.signal)));
		return r;
	});
	return [
		switchRow('secure', tr('Secure Bluetooth connection'), tr('Turn off only if an old receiver will not connect')),
		el('div', { class: 'row col', 'data-key': 'test_offsets' }, el('div', { class: 'rt' }, tr('Test offsets')), el('div', { class: 'rs', id: 'offsets_hint' }, testOffsetsHint(tr, get(P_SEND)))),
		...rows,
		el('div', { class: 'row' }, button(tr('Reset all position offsets'), () => removeOffsets(ctx.signal))),
	];
}

/** An offset changed outside its field (Clear, Reset): the field shows the stored text, unless it is being typed in;
 *  the hint follows the send switch. */
function offsetsFollow(node) {
	for (const k of OFFSET_KEYS) {
		const inp = /** @type {HTMLInputElement} */ (node.querySelector(`[data-key="${k}"] input`));
		if (inp && document.activeElement !== inp) {
			inp.value = String(pref(k, '0.0') ?? '');
			const err = /** @type {HTMLElement|null} */ (node.querySelector(`[data-key="${k}"] .err`));
			if (err) { // the stored value is shown: an error about an earlier text is gone (P46-F4)
				err.textContent = '';
				err.hidden = true;
			}
		}
	}
	const h = node.querySelector('#offsets_hint');
	if (h)
		h.textContent = testOffsetsHint(tr, get(P_SEND));
}

async function mountMain(root, ctx) {
	// a sub-page of this page, or [page id] for a page of its own
	const linkCard = (title, sub, to, ids) => linkRow(phraseText(title), sub,
		() => (Array.isArray(to) ? ctx.go(to[0]) : ctx.go('settings', [to])), ids);
	const recvRow = actionRow(tr('Receiver'), '-', tr('Change'), () => ctx.go('picker', [], { from: 'settings' }), { key: 'source', signal: ctx.signal });
	const reach = section((k) => /^(reconnect|open_app|ask_gsv)/.test(k), () => reachRows(ctx));
	const demo = section(['demo_uri', 'demo_name', 'demo_mock'], () => demoRows(ctx));
	const radio = section((k) => k === CORR_SRC || k.startsWith('usb_radio') || k.startsWith('exp_'), () => radioRows(ctx));
	const links = section((k) => k.startsWith('alarm_') || k === P_EXP_ON || k === P_SEND || k === 'log_bt_rx' || k === 'use_ntrip' || k === 'len_unit', () => [
		linkCard('Look and language', null, 'look', { id: 'go_look', icon: 'translate' }),
		linkCard('Sent to Android', mockSendOf(get(P_SEND)) ? tr('Apps that use Android\'s location get the receiver\'s position.') : tr('Off: apps that use Android\'s location do not get the receiver\'s position. It is still shown here, recorded if recording is on, and sent by the NMEA output if that is on (it has its own switch).'), 'mock', { id: 'go_mock', icon: 'mobile_share' }),
	]);
	const later = section((k) => k.startsWith('alarm_') || k === P_EXP_ON || k === 'log_bt_rx' || k === 'use_ntrip', () => [
		linkCard('Recording', tr('{title}: {value}', { title: tr('Save a log of positions and receiver data'), value: get('log_bt_rx') === true ? tr('On') : tr('Off') }), 'recording', { id: 'go_recording', icon: 'save' }),
		linkCard('Output to other apps', null, ['outputs'], { id: 'go_outputs', icon: 'output' }),
		linkCard('Alarms', alarmsOnText(tr, alarmsOn(alarmArgs(get))), 'alarms', { id: 'go_alarms', icon: 'notifications_active' }),
		linkCard('Experimental features', get(P_EXP_ON) === true ? tr('On') : tr('Off'), 'experimental', { id: 'go_experimental', icon: 'science' }),
		linkCard('Settings file', null, ['settingsfile'], { id: 'go_file', icon: 'swap_vert' }),
	]);
	const adv = section([], () => advancedRows(ctx));
	const corr = section(['use_ntrip'], () => [
		linkRow(tr('Use RTK corrections (NTRIP)'), get('use_ntrip') === true ? tr('On') : tr('Off'), () => ctx.go('ntrip'), { id: 'go_ntrip', icon: 'cell_tower' }),
	]);
	root.append(
		card('', links.node, later.node),
		iconCard('satellite_alt', tr('Receiver'), recvRow, reach.node, switchRow('autostart', phraseText('Connect when the device starts'),
			tr('Android 14+ may refuse: a notification then offers Tap to connect.'))),
		iconCard('play_circle', tr('DEMO replay'), demo.node),
		iconCard('target', tr('Accuracy shown to apps'), textRow('device_cep', tr('Receiver accuracy, CEP (m)'), {
			sub: tr('From the receiver\'s spec sheet. Used with HDOP when the receiver does not report its accuracy (NMEA GST or u-blox PUBX).'),
			check: (t) => validateDoublePositive(tr, t), inputmode: 'decimal', placeholder: tr('Example: 5'),
		})),
		iconCard('cell_tower', tr('Corrections (RTK / NTRIP)'), el('div', { class: 'rs' }, tr('Only for receivers that accept RTK corrections, such as u-blox F9P based ones.')), corr.node, radio.node),
		iconCard('tune', tr('Advanced'), el('details', { class: 'fold' }, el('summary', null, el('span', { class: 'grow' }, tr('Advanced settings')), chev()), adv.node)),
	);
	void runQuiet(() => receiverRow(ctx, recvRow), ctx.signal);
	const offs = { keys: [...OFFSET_KEYS, P_SEND], update: () => offsetsFollow(adv.node) };
	// the Receiver row follows every key its summary reads (P46-F3: DEMO track > Change kept the old file's name)
	const recv = { keys: (k) => RECEIVER_KEYS.test(k), update: () => void runQuiet(() => receiverRow(ctx, recvRow), ctx.signal) };
	await followSections([reach, demo, radio, links, later, corr, offs, recv], ctx.signal);
}

export const page = {
	id: 'settings',
	title: 'Settings',
	menu: 40,
	icon: 'settings',
	async mount(root, ctx) {
		const sub = ctx.sub[0];
		if (sub === undefined) {
			await mountMain(root, ctx);
			return;
		}
		if (Object.prototype.hasOwnProperty.call(SUBS, sub)) {
			ctx.title(phraseText(SUBS[sub]));
			await mountSub(sub, root, ctx);
			return;
		}
		root.append(el('p', { class: 'err' }, tr('This page could not be opened.')));
	},
};
