// Settings > Output to other apps (WP6, WP17; lib/output_settings.dart OutputSettings + lib/output_extra.dart
// UdpBtOutputSettings / NtripServerSettings) and its sub-page Output status (outputs/status, OutputStatusPage: polls
// nmea_out_status every 2 s, one call at a time, stops when the page goes). The rules are output-logic.js.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { callOr } from '../bridge.js';
import { tr } from '../lang.js';
import { pref, watchPrefs } from '../prefs.js';
import { sleep } from '../sync.js';
import { brief, button, card, chev, choiceRow, el, lead, switchRow, syncChildren, textRow } from '../ui.js';
import {
	CASTER_DEFAULT_MOUNT, NMEA_OUT_KINDS, OUTPUT_POLL_MS, UDP_OUT_DEFAULT_HOST, expAllowedOf, extrasRows, nmeaOutKindPref,
	ntripSrvMissing, outExtraArgs, outExtraStatusRows, outputStatusRows, validateNmeaOutHost, validateNmeaOutPort,
	validateNtripSrvHost, validateNtripSrvMount, validateNtripSrvPort,
} from '../output-logic.js';
import { expOffHint } from '../experimental-logic.js';

const get = (k) => pref(k, null);
const on = (k) => pref(k) === true;
const LAN_WARN = "Anyone on the same network can then read your position at this phone's address. There is no password.";
const note = (text, id) => el('p', { class: 'dim', id }, text);
const warn = (text, id) => el('p', { class: 'err', id }, text);
const allowed = (id) => expAllowedOf(pref('exp_on'), pref(`exp_${id}`), id);
const t = (en, a) => tr(en, a);

/** One node per key for the page's life: a redraw (a switch that shows or hides rows) moves the rows that stay,
 *  never builds them again (a tap or the focus that spans the redraw stays on its row). @param {Map<string, Node>} memo */
const keeper = (memo) => (key, make) => {
	let n = memo.get(key);
	if (!n) {
		n = make();
		memo.set(key, n);
	}
	return n;
};

function udpBtSection(k) {
	const ok = allowed('out_udp_bt');
	const udp = on('udp_out_on');
	return [
		k('udpbt_note', () => note(tr('Experimental, not yet tested by the developer with real devices. The same sentences as the TCP output (Sentences to send, below).'))),
		ok ? null : k('udpbt_off', () => note(expOffHint(tr), 'exp_out_udp_bt_off')),
		k(`udp_out_on/${ok}`, () => switchRow('udp_out_on', tr('NMEA UDP output'), brief('To the host and port below. 127.0.0.1 = apps on this phone only.', 'One datagram per read to the host and port below. 127.0.0.1 = apps on this phone only; an address ending in .255 = every device on the local network.'), { disabled: !ok })),
		udp && ok ? k('udp_out_host', () => textRow('udp_out_host', tr('Host'), { placeholder: UDP_OUT_DEFAULT_HOST, inputmode: 'url', check: (v) => validateNtripSrvHost(v, t) })) : null,
		udp && ok ? k('udp_out_port', () => textRow('udp_out_port', tr('Port'), { placeholder: '10110', inputmode: 'numeric', check: (v) => validateNmeaOutPort(v, t) })) : null,
		k(`bt_out_on/${ok}`, () => switchRow('bt_out_on', tr('NMEA Bluetooth output'), { short: tr('A paired device reads the sentences. Anyone paired with this phone can connect.'), more: tr('Over this phone\'s Bluetooth serial port, for example a PC or a data logger. Up to 8 at once.') }, { disabled: !ok })),
	];
}

function ntripServerSection(k, missing) {
	const ok = allowed('ntrip_server');
	const srv = on('ntrip_srv_on');
	const v1 = String(pref('ntrip_srv_version', '2')) === '1';
	const caster = on('caster_on');
	return [
		k('srv_note', () => lead(brief('Experimental, not tested with a real base or caster. Set the receiver up as a base first.', "Experimental, not yet tested by the developer with a real base receiver or caster. The receiver's own RTCM 3 frames (checked with their CRC) are sent; set the receiver up as a base first."), tr('NTRIP server'))),
		ok ? null : k('srv_off', () => note(expOffHint(tr), 'exp_ntrip_server_off')),
		k(`ntrip_srv_on/${ok}`, () => switchRow('ntrip_srv_on', tr('NTRIP server'), tr("Sends the receiver's RTCM corrections to an NTRIP caster, as a base station."), { disabled: !ok })),
		...(srv && ok ? [
			k('ntrip_srv_host', () => textRow('ntrip_srv_host', tr('Caster host'), { inputmode: 'url', check: (v) => validateNtripSrvHost(v, t) })),
			k('ntrip_srv_port', () => textRow('ntrip_srv_port', tr('Caster port'), { placeholder: '2101', inputmode: 'numeric', check: (v) => validateNtripSrvPort(v, t) })),
			k('ntrip_srv_mount', () => textRow('ntrip_srv_mount', tr('Mountpoint'), { check: (v) => validateNtripSrvMount(v, t) })),
			k('ntrip_srv_version', () => choiceRow('ntrip_srv_version', tr('NTRIP version'), [['2', tr('2.0 (user and password)')], ['1', tr('1.0 (password only)')]])),
			v1 ? null : k('ntrip_srv_user', () => textRow('ntrip_srv_user', tr('User'))),
			k('ntrip_srv_pass', () => textRow('ntrip_srv_pass', tr('Password'), { secret: true })),
			k('ntrip_srv_tls', () => switchRow('ntrip_srv_tls', tr('TLS (encrypted connection)'))),
			missing,
			k('srv_retry', () => note(tr('After a failure it tries again after 5, 10, 20, 40, then every 60 seconds.'))),
		] : []),
		k(`caster_on/${ok}`, () => switchRow('caster_on', tr('Local NTRIP caster'), brief("NTRIP clients get the receiver's RTCM from this phone.", "NTRIP clients (a rover app on this phone, or on the network if allowed below) get the receiver's RTCM from this phone. Up to 8 at once."), { disabled: !ok })),
		...(caster && ok ? [
			k('caster_port', () => textRow('caster_port', tr('Caster port'), { placeholder: '2101', inputmode: 'numeric', check: (v) => validateNmeaOutPort(v, t) })),
			k('caster_mount', () => textRow('caster_mount', tr('Mountpoint'), { placeholder: CASTER_DEFAULT_MOUNT, check: (v) => validateNtripSrvMount(v, t) })),
			k('caster_lan', () => switchRow('caster_lan', tr('Allow other devices on the network'), { short: tr(LAN_WARN), more: '', warn: true })),
		] : []),
	];
}

/** Draws the settings into box (a card made once), in place. @param {Map<string, Node>} memo */
function renderSettings(memo, box, go) {
	const k = keeper(memo);
	const server = on('nmea_out_server');
	const client = on('nmea_out_client');
	const other = on('udp_out_on') || on('bt_out_on');
	const noHost = k('nohost', () => warn(tr('No host entered: the client stays off until you enter one.'), 'nmea_out_client_nohost'));
	const missing = k('missing', () => note('', 'ntrip_srv_missing'));
	const anyOut = server || client || other;
	const noSentence = !NMEA_OUT_KINDS.some(([kk]) => pref(nmeaOutKindPref(kk)) !== false);
	const sentences = k('sentences', () => el('details', { id: 'nmea_out_sentences', class: 'fold' }, el('summary', null, el('span', null, tr('Sentences to send')), chev()),
		...NMEA_OUT_KINDS.map(([kk, label]) => switchRow(nmeaOutKindPref(kk), tr(label)))));
	const kids = [
		k('intro', () => lead(brief("The receiver's NMEA sentences as they arrive. No test offset, no UBX or RTCM.", "The receiver's own NMEA sentences, as they arrive, for apps that read NMEA over TCP. Test offsets are not applied; binary data (UBX, RTCM) is not sent. Every position sent to Android also carries extras for GIS apps (DOP, accuracy, RTK status, satellites)."), tr('Output to other apps'))),
		k('nmea_out_server', () => switchRow('nmea_out_server', tr('NMEA TCP server'), tr('Apps on this phone connect to localhost (127.0.0.1) at the port below. Up to 8 at once.'))),
		server ? k('nmea_out_port', () => textRow('nmea_out_port', tr('Server port'), { placeholder: '10110', inputmode: 'numeric', check: (v) => validateNmeaOutPort(v, t) })) : null,
		server ? k('nmea_out_lan', () => switchRow('nmea_out_lan', tr('Allow other devices on the network'), { short: tr(LAN_WARN), more: '', warn: true })) : null,
		k('nmea_out_client', () => switchRow('nmea_out_client', tr('NMEA TCP client'), tr('Sends the sentences to an app or device that listens on a host and port.'))),
		client ? k('nmea_out_client_host', () => textRow('nmea_out_client_host', tr('Host'), { placeholder: '192.168.1.20', inputmode: 'url', check: (v) => validateNmeaOutHost(v, t) })) : null,
		client ? noHost : null,
		client ? k('nmea_out_client_port', () => textRow('nmea_out_client_port', tr('Port'), { placeholder: '10110', inputmode: 'numeric', check: (v) => validateNmeaOutPort(v, t) })) : null,
		...udpBtSection(k),
		anyOut ? sentences : null,
		anyOut && noSentence ? k('nosentence', () => warn(tr('No sentence is chosen: nothing is sent.'), 'nmea_out_no_sentence')) : null,
		...ntripServerSection(k, missing),
		k('applies', () => note(tr('These apply from the next connection. A DEMO replay is sent only when Send DEMO positions to other apps is on.'))),
		k('status', () => el('div', { class: 'row' }, el('div', { class: 'grow' }, el('div', { class: 'rt' }, tr('Output status')),
			el('div', { class: 'rs' }, tr('Apps connected and the extras of the last position'))),
		button(tr('Output status'), () => go('outputs', ['status']), { id: 'output_status', icon: 'info' }))),
	];
	syncChildren(box, kids.filter((x) => x !== null));
	noHost.hidden = String(pref('nmea_out_client_host', '') ?? '').trim() !== '';
	const m = on('ntrip_srv_on') ? ntripSrvMissing(outExtraArgs(get), t) : [];
	missing.textContent = m.length ? tr('Not started until set: {what}', { what: m.join(', ') }) : '';
	missing.hidden = !m.length;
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
	icon: 'output',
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
		const memo = new Map();
		const box = card('');
		root.replaceChildren(box); // once: every redraw is in place (renderSettings)
		renderSettings(memo, box, go);
		const stop = watchPrefs(() => renderSettings(memo, box, go)); // the rows already shown are kept; only notes and shown rows change
		signal.addEventListener('abort', stop, { once: true });
	},
};
