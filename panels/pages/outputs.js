// Settings > Output to other apps (WP6, WP17; lib/output_settings.dart OutputSettings + lib/output_extra.dart
// UdpBtOutputSettings / NtripServerSettings) and its sub-page Output status (outputs/status, OutputStatusPage: polls
// nmea_out_status every 2 s, one call at a time, stops when the page goes). The rules are output-logic.js.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { callOr } from '../bridge.js';
import { tr } from '../lang.js';
import { pref, watchPrefs } from '../prefs.js';
import { sleep } from '../sync.js';
import { button, card, choiceRow, el, switchRow, textRow } from '../ui.js';
import {
	CASTER_DEFAULT_MOUNT, NMEA_OUT_KINDS, OUTPUT_POLL_MS, UDP_OUT_DEFAULT_HOST, expAllowedOf, extrasRows, nmeaOutKindPref,
	ntripSrvMissing, outExtraArgs, outExtraStatusRows, outputStatusRows, validateNmeaOutHost, validateNmeaOutPort,
	validateNtripSrvHost, validateNtripSrvMount, validateNtripSrvPort,
} from '../output-logic.js';

const get = (k) => pref(k, null);
const on = (k) => pref(k) === true;
const LAN_WARN = "Anyone on the same network can then read your position at this phone's address. There is no password.";
const EXP_OFF_HINT = 'Experimental, turned off. Turn it on in Settings > Experimental features.';
const note = (text, id) => el('p', { class: 'dim', id }, text);
const warn = (text, id) => el('p', { class: 'err', id }, text);
const allowed = (id) => expAllowedOf(pref('exp_on'), pref(`exp_${id}`));
const t = (en, a) => tr(en, a);

// what rebuilds the page (a switch that shows or hides rows); texts only update their own notes
const STRUCTURE = new Set(['nmea_out_server', 'nmea_out_client', 'udp_out_on', 'bt_out_on', 'ntrip_srv_on', 'ntrip_srv_version', 'caster_on',
	'exp_on', 'exp_out_udp_bt', 'exp_ntrip_server', ...NMEA_OUT_KINDS.map(([k]) => nmeaOutKindPref(k))]);

function udpBtSection() {
	const ok = allowed('out_udp_bt');
	const udp = on('udp_out_on');
	return [
		note(tr('Experimental, not yet tested by the developer with real devices. The same sentences as the TCP output (Sentences to send, below).')),
		ok ? null : note(tr(EXP_OFF_HINT), 'exp_out_udp_bt_off'),
		switchRow('udp_out_on', tr('NMEA UDP output'), tr('One datagram per read to the host and port below. 127.0.0.1 = apps on this phone only; an address ending in .255 = every device on the local network.'), { disabled: !ok }),
		udp && ok ? textRow('udp_out_host', tr('Host'), { placeholder: UDP_OUT_DEFAULT_HOST, inputmode: 'url', check: (v) => validateNtripSrvHost(v, t) }) : null,
		udp && ok ? textRow('udp_out_port', tr('Port'), { placeholder: '10110', inputmode: 'numeric', check: (v) => validateNmeaOutPort(v, t) }) : null,
		switchRow('bt_out_on', tr('NMEA Bluetooth output'), tr('A paired device (a PC, a data logger) connects to this phone\'s Bluetooth serial port and reads the sentences. Up to 8 at once. Anyone paired with this phone can connect.'), { disabled: !ok }),
	];
}

function ntripServerSection(missing) {
	const ok = allowed('ntrip_server');
	const srv = on('ntrip_srv_on');
	const v1 = String(pref('ntrip_srv_version', '2')) === '1';
	const caster = on('caster_on');
	return [
		note(tr("Experimental, not yet tested by the developer with a real base receiver or caster. The receiver's own RTCM 3 frames (checked with their CRC) are sent; set the receiver up as a base first.")),
		ok ? null : note(tr(EXP_OFF_HINT), 'exp_ntrip_server_off'),
		switchRow('ntrip_srv_on', tr('NTRIP server'), tr("Sends the receiver's RTCM corrections to an NTRIP caster, as a base station."), { disabled: !ok }),
		...(srv && ok ? [
			textRow('ntrip_srv_host', tr('Caster host'), { inputmode: 'url', check: (v) => validateNtripSrvHost(v, t) }),
			textRow('ntrip_srv_port', tr('Caster port'), { placeholder: '2101', inputmode: 'numeric', check: (v) => validateNtripSrvPort(v, t) }),
			textRow('ntrip_srv_mount', tr('Mountpoint'), { check: (v) => validateNtripSrvMount(v, t) }),
			choiceRow('ntrip_srv_version', tr('NTRIP version'), [['2', tr('2.0 (user and password)')], ['1', tr('1.0 (password only)')]]),
			v1 ? null : textRow('ntrip_srv_user', tr('User')),
			textRow('ntrip_srv_pass', tr('Password'), { secret: true }),
			switchRow('ntrip_srv_tls', tr('TLS (encrypted connection)')),
			missing,
			note(tr('After a failure it tries again after 5, 10, 20, 40, then every 60 seconds.')),
		] : []),
		switchRow('caster_on', tr('Local NTRIP caster'), tr("NTRIP clients (a rover app on this phone, or on the network if allowed below) get the receiver's RTCM from this phone. Up to 8 at once."), { disabled: !ok }),
		...(caster && ok ? [
			textRow('caster_port', tr('Caster port'), { placeholder: '2101', inputmode: 'numeric', check: (v) => validateNmeaOutPort(v, t) }),
			textRow('caster_mount', tr('Mountpoint'), { placeholder: CASTER_DEFAULT_MOUNT, check: (v) => validateNtripSrvMount(v, t) }),
			switchRow('caster_lan', tr('Allow other devices on the network'), tr(LAN_WARN)),
		] : []),
	];
}

function renderSettings(root, view, go) {
	const server = on('nmea_out_server');
	const client = on('nmea_out_client');
	const other = on('udp_out_on') || on('bt_out_on');
	const noHost = warn(tr('No host entered: the client stays off until you enter one.'), 'nmea_out_client_nohost');
	const missing = note('', 'ntrip_srv_missing');
	const notes = () => {
		noHost.hidden = String(pref('nmea_out_client_host', '') ?? '').trim() !== '';
		const m = on('ntrip_srv_on') ? ntripSrvMissing(outExtraArgs(get), t) : [];
		missing.textContent = m.length ? tr('Not started until set: {what}', { what: m.join(', ') }) : '';
		missing.hidden = !m.length;
	};
	const anyOut = server || client || other;
	const noSentence = !NMEA_OUT_KINDS.some(([k]) => pref(nmeaOutKindPref(k)) !== false);
	const sentences = el('details', { id: 'nmea_out_sentences', open: view.sentencesOpen }, el('summary', null, tr('Sentences to send')),
		...NMEA_OUT_KINDS.map(([k, label]) => switchRow(nmeaOutKindPref(k), tr(label))));
	sentences.addEventListener('toggle', () => {
		view.sentencesOpen = /** @type {HTMLDetailsElement} */ (sentences).open;
	});
	root.replaceChildren(card('',
		note(tr("The receiver's own NMEA sentences, as they arrive, for apps that read NMEA over TCP. Test offsets are not applied; binary data (UBX, RTCM) is not sent. Every position sent to Android also carries extras for GIS apps (DOP, accuracy, RTK status, satellites).")),
		switchRow('nmea_out_server', tr('NMEA TCP server'), tr('Apps on this phone connect to localhost (127.0.0.1) at the port below. Up to 8 at once.')),
		server ? textRow('nmea_out_port', tr('Server port'), { placeholder: '10110', inputmode: 'numeric', check: (v) => validateNmeaOutPort(v, t) }) : null,
		server ? switchRow('nmea_out_lan', tr('Allow other devices on the network'), tr(LAN_WARN)) : null,
		switchRow('nmea_out_client', tr('NMEA TCP client'), tr('Sends the sentences to an app or device that listens on a host and port.')),
		client ? textRow('nmea_out_client_host', tr('Host'), { placeholder: '192.168.1.20', inputmode: 'url', check: (v) => validateNmeaOutHost(v, t) }) : null,
		client ? noHost : null,
		client ? textRow('nmea_out_client_port', tr('Port'), { placeholder: '10110', inputmode: 'numeric', check: (v) => validateNmeaOutPort(v, t) }) : null,
		...udpBtSection(),
		anyOut ? sentences : null,
		anyOut && noSentence ? warn(tr('No sentence is chosen: nothing is sent.'), 'nmea_out_no_sentence') : null,
		...ntripServerSection(missing),
		note(tr('These apply from the next connection. A DEMO replay is sent only when Send DEMO positions to other apps is on.')),
		el('div', { class: 'row' }, el('div', { class: 'grow' }, el('div', { class: 'rt' }, tr('Output status')),
			el('div', { class: 'rs' }, tr('Apps connected and the extras of the last position'))),
		button(tr('Output status'), () => go('outputs', ['status']), { id: 'output_status' }))));
	notes();
	return notes;
}

function renderStatus(box, s) {
	const rows = [...outputStatusRows(s, t), ...outExtraStatusRows(s && s.extra, t)];
	const ex = extrasRows(s && s.extras);
	const row = ([l, v]) => el('div', { class: 'row' }, el('div', { class: 'grow rs' }, l), el('div', { class: 'rt' }, v));
	box.replaceChildren(card('', ...rows.map(row)),
		card(tr('Location extras of the last position'),
			note(tr("Key names as other GNSS receiver apps publish them; apps read them from the Location's extras. A value the receiver did not send is left out.")),
			...(ex.length ? ex : [[tr('Extras'), '-']]).map(row)));
}

async function statusPage(root, signal) {
	const box = el('div', { id: 'output_status_rows' });
	root.append(box);
	renderStatus(box, {});
	for (;;) {
		const s = await callOr('nmea_out_status', null, null, { signal });
		if (signal.aborted)
			return;
		if (s && typeof s === 'object')
			renderStatus(box, s);
		await sleep(OUTPUT_POLL_MS, signal);
	}
}

export const page = {
	id: 'outputs',
	title: 'Output to other apps',
	menu: null,
	async mount(root, { signal, sub, go }) {
		if (sub[0] === 'status') {
			root.append(el('h2', null, tr('Output status')));
			try {
				await statusPage(root, signal);
			} catch (e) {
				if (!signal.aborted)
					throw e;
			}
			return;
		}
		const view = { sentencesOpen: false };
		let notes = renderSettings(root, view, go);
		const stop = watchPrefs((key) => {
			if (STRUCTURE.has(key))
				notes = renderSettings(root, view, go);
			else
				notes();
		});
		signal.addEventListener('abort', stop, { once: true });
	},
};
