// Choose your receiver (batray_merge phase 4, WP-P2; lib/receiver_picker.dart): the sources as chips (Bluetooth, USB,
// Network, Serial port; the experimental ones greyed while off), the paired Bluetooth devices (likely receivers
// first), pairing in Android's settings, the Bluetooth LE scan, the DEMO, attached USB devices with Android's
// permission, a network address, a serial port. The choice is stored with the Flutter screen's keys; opened from
// "Choose receiver and connect" (then=connect) the main screen connects once the setup is ready.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { callOr } from '../bridge.js';
import { tr } from '../lang.js';
import { icon } from '../icons.js';
import { pref, setPref } from '../prefs.js';
import { button, card, dialog, el, fill, keepFocus, tapAction } from '../ui.js';
import { every } from '../sync.js';
import * as A from '../connect-args-logic.js';
import { pairedOf, receiverKey, shortAddr, sortPaired } from '../connect-logic.js';
import { bleScanResult, sourceAllowed, startSource, usbDeviceSubtitle, usbName } from './picker-logic.js';
import { isConnected, pickedThenConnect, pickedThenSwitch } from '../main-connect.js';

const PAIRED_MS = 2000; // as the main screen's check
const get = (k) => pref(k, null);
const T = (en, a) => tr(en, a);
const SOURCE_ICONS = { bt: 'bluetooth', usb: 'usb', tcp: 'lan', serial: 'cable' };
const LABELS = { bt: () => tr('Bluetooth'), usb: () => 'USB', tcp: () => tr('Network'), serial: () => tr('Serial port') };

async function pairedList(signal) {
	const l = await callOr('get_bd_list', null, null, { signal });
	if (Array.isArray(l))
		return l.map(pairedOf).filter((d) => d !== null);
	const m = await callOr('get_bd_map', null, {}, { signal });
	return m && typeof m === 'object' ? Object.entries(m).map(([addr, name]) => ({ addr, name: String(name), majorClass: -1, spp: false, type: 0 })) : [];
}

/** The choice is made: tell the trace (no address), back to where the picker was opened, connect when asked to. */
async function chosen({ params, back, was }) {
	void callOr('dlog', { msg: `receiver chosen, source ${A.sourceOf(get('source'))}` }, null);
	if (params.from === 'settings') { // Settings > Receiver > Change: back to its row, as Dart's sheet over Settings
		back();
		return;
	}
	location.replace(location.pathname + location.search + '#/');
	if (params.then === 'connect')
		await pickedThenConnect();
	else if (params.then === 'switch')
		await pickedThenSwitch(was);
}

function tile(ic, title, sub, onPick, off) {
	const b = el('button', { type: 'button', class: 'tile pick', disabled: off }, icon(ic), el('span', { class: 'grow' }, el('div', { class: 'rt' }, title), sub ? el('div', { class: 'rs pre' }, sub) : null));
	b.addEventListener('click', () => void tapAction(b, onPick)); // a scan or pick the page was left in ends quietly
	return b;
}

const titleOf = (b) => /** @type {HTMLElement} */ (b.querySelector('.rt'));

/** The Bluetooth part; ps.again (page state) looks at the paired list again: a receiver paired in Android's settings
 *  meanwhile appears by itself, as in the Dart screen. A scan's results and the focus stay. */
async function btPart(box, ctx, ps) {
	const all = await pairedList(ctx.signal);
	if (ctx.signal.aborted)
		return;
	const paired = el('div');
	let shown = JSON.stringify(all);
	const last = String(get('target_bdaddr') ?? '');
	const inUse = ctx.params.then === 'switch' && A.sourceOf(get('source')) === 'bt';
	const bleOn = A.expAllowed('ble', get), raceOn = A.expAllowed('racebox', get);
	async function pick(addr) {
		await setPref('source', 'bt');
		await setPref('target_bdaddr', addr);
		await chosen(ctx);
	}
	async function pickDemo() {
		await setPref('source', A.DEMO_SOURCE);
		await chosen(ctx);
	}
	const dev = (d) => {
		const mine = inUse && isConnected() && d.addr === last; // the running session's: a tap on it changes nothing
		const addr = mine ? tr('In use - {addr}', { addr: shortAddr(d.addr) }) : d.addr === last ? tr('Last used - {addr}', { addr: shortAddr(d.addr) }) : shortAddr(d.addr);
		const bleOff = !bleOn && A.usesBle(d.name, d.type, false);
		const raceOff = !raceOn && A.isRaceBoxName(d.name);
		const why = bleOff ? tr('Bluetooth LE: experimental, turned off. Turn it on in Settings > Experimental features.')
			: tr('RaceBox: experimental, turned off. Turn it on in Settings > Experimental features.');
		const t = tile('bluetooth', d.name, bleOff || raceOff ? addr + '\n' + why : addr, () => pick(d.addr), bleOff || raceOff);
		if (mine)
			t.setAttribute('aria-current', 'true');
		return t;
	};
	function showPaired(l) {
		const [likely, other] = sortPaired(l, last);
		keepFocus(paired, () => fill(paired,
			l.length === 0 ? el('p', null, tr("No paired Bluetooth devices yet. Switch the receiver on, then pair it in Android's Bluetooth settings.")) : null,
			likely.length ? el('h2', null, tr('Likely GPS receivers')) : null, ...likely.map(dev),
			other.length ? el('h2', null, tr('Other paired devices')) : null, ...other.map(dev)));
	}
	async function again() {
		const l = await pairedList(ctx.signal);
		const key = JSON.stringify(l);
		if (ctx.signal.aborted || key === shown)
			return;
		shown = key;
		showPaired(l);
	}
	ps.again = again;
	showPaired(all);
	fill(box, paired,
		tile('add', tr('Not listed? Pair a new receiver'), tr("Opens Android's Bluetooth settings. Come back here when it is paired."), () => callOr('open_phone_blueooth_settings', null, false)),
		tile('refresh', tr('Refresh the list'), '', () => btPart(box, ctx, ps)),
		bleOn ? bleScan(all.map((d) => d.addr), ctx) : tile('bluetooth_searching', tr('Scan for Bluetooth LE receivers'), tr('Experimental, turned off. Turn it on in Settings > Experimental features.'), () => null, true),
		tile('play_circle', tr('Try a DEMO (no receiver)'), tr('Replays a recorded track, labelled DEMO. Not sent to other apps unless you turn that on in Settings.'), pickDemo));
}

function bleScan(pairedAddrs, ctx) {
	const box = el('div', { class: 'blescan' });
	const list = el('div');
	async function pickFound(d) {
		await setPref('ble_scan_addr', d.addr);
		await setPref('ble_scan_name', d.name);
		await setPref('source', 'bt');
		await setPref('target_bdaddr', d.addr);
		await chosen(ctx);
	}
	async function run() {
		head.disabled = true;
		titleOf(head).textContent = tr('Scanning for 10 seconds...');
		const r = await callOr('ble_scan', { ms: 10000 }, null, { ms: 30000, signal: ctx.signal });
		if (ctx.signal.aborted)
			return;
		const [found, problem] = bleScanResult(r, pairedAddrs, T);
		void callOr('dlog', { msg: `ble scan: ${found.length} likely receivers${problem === null ? '' : ', with a problem'}` }, null);
		head.disabled = false;
		titleOf(head).textContent = tr('Scan for Bluetooth LE receivers');
		const raceOn = A.expAllowed('racebox', get);
		fill(list, problem ? el('p', null, problem) : null,
			found.length === 0 ? el('p', null, tr('No Bluetooth LE receiver found. Switch it on, keep it close, and scan again.')) : null,
			...found.map((d) => {
				const line = tr('Bluetooth LE{service} - {addr}', { service: d.nus ? tr(', UART service') : '', addr: shortAddr(d.addr) });
				const off = A.isRaceBoxName(d.name) && !raceOn;
				return tile('bluetooth', d.name, off ? line + '\n' + tr('RaceBox: experimental, turned off. Turn it on in Settings > Experimental features.') : line, () => pickFound(d), off);
			}));
	}
	const head = tile('bluetooth_searching', tr('Scan for Bluetooth LE receivers'), tr('For receivers that connect without pairing (Bluetooth LE).'), run, false);
	titleOf(head).classList.add('scanl');
	box.append(head, list);
	return box;
}

function bauds(list, cur, def) {
	const s = el('select', { 'aria-label': tr('Baud rate') });
	const pickv = list.map(String).includes(cur) ? cur : String(def);
	for (const b of list)
		s.append(el('option', { value: String(b), selected: String(b) === pickv }, String(b)));
	return s;
}

async function usbPart(box, ctx) {
	const baud = bauds(A.USB_BAUDS, String(get('usb_baud') ?? A.DEFAULT_USB_BAUD), A.DEFAULT_USB_BAUD);
	const msg = el('p', { role: 'status' });
	const list = el('div', null, el('p', null, tr('Looking for USB devices...')));
	async function choose(d) {
		const name = String(d.name ?? '');
		const ports = Number.isInteger(d.ports) ? d.ports : 1;
		let port = 0;
		if (ports > 1) {
			const lastp = A.intTryParse(String(get('usb_port') ?? '')) ?? 0;
			const opts = [];
			for (let i = 0; i < ports; i++)
				opts.push([i, tr('Port {i}{used}', { i: i + 1, used: i === lastp ? tr(' (last used)') : '' })]);
			const p = await dialog(tr('Which port sends the NMEA data?'), [], opts, { signal: ctx.signal });
			if (p === null)
				return;
			port = p;
		}
		if (d.has_permission !== true) {
			msg.textContent = tr("Allow access in Android's dialog...");
			const ok = (await callOr('request_usb_permission', { name }, false, { ms: 70000, signal: ctx.signal })) === true;
			if (!ok) {
				msg.textContent = tr('Android did not allow access to this device.');
				return;
			}
		}
		await setPref('source', 'usb');
		await setPref('usb_device_name', name);
		await setPref('usb_vendor_id', String(d.vendor_id ?? ''));
		await setPref('usb_product_id', String(d.product_id ?? ''));
		await setPref('usb_product_name', usbName(d, T));
		await setPref('usb_baud', /** @type {HTMLSelectElement} */ (baud).value);
		await setPref('usb_port', String(port));
		await chosen(ctx);
	}
	async function refresh() {
		const l = await callOr('list_usb_devices', null, [], { signal: ctx.signal });
		if (ctx.signal.aborted)
			return;
		const devs = Array.isArray(l) ? l.filter((d) => d && typeof d === 'object') : [];
		fill(list, devs.length === 0 ? tile('usb', tr('No USB device found'), tr('Plug the receiver in (a USB OTG adapter may be needed), then refresh.'), () => null, true) : null,
			...devs.map((d) => tile('usb', usbName(d, T), usbDeviceSubtitle(d, T), () => choose(d), false)));
	}
	fill(box, el('label', { class: 'row col' }, el('div', { class: 'rt' }, tr('Baud rate')), el('div', { class: 'rs' }, tr("From the receiver's manual (often 9600 or 115200)")), baud),
		list, msg, tile('refresh', tr('Refresh the list'), '', refresh, false));
	await refresh();
}

function tcpPart(box, ctx) {
	const host = el('input', { type: 'url', inputmode: 'url', autocomplete: 'off', spellcheck: 'false', placeholder: '192.168.4.1', id: 'tcphost' });
	host.value = String(get('tcp_host') ?? '');
	const port = el('input', { type: 'text', inputmode: 'numeric', id: 'tcpport' });
	port.value = String(get('tcp_port') ?? '');
	const err = el('div', { class: 'err', role: 'alert' });
	async function use() {
		const e = A.tcpError(T, host.value, port.value);
		err.textContent = e || '';
		if (e)
			return;
		await setPref('source', 'tcp');
		await setPref('tcp_host', A.dartTrim(host.value));
		await setPref('tcp_port', A.dartTrim(port.value));
		await chosen(ctx);
	}
	fill(box, el('p', null, tr('A receiver or bridge that sends NMEA over TCP on your network.')),
		el('div', { class: 'row col' }, el('label', { for: 'tcphost' }, tr('Address')), host),
		el('div', { class: 'row col' }, el('label', { for: 'tcpport' }, tr('Port')), port, err),
		el('div', { class: 'brow' }, button(tr('Use this receiver'), use, { main: true, id: 'tcpuse' })));
}

async function serialPart(box, ctx) {
	const path = el('input', { type: 'url', autocomplete: 'off', spellcheck: 'false', placeholder: '/dev/ttyS1', id: 'serialpath' });
	path.value = String(get('serial_path') ?? '');
	const baud = bauds(A.SERIAL_BAUDS, String(get('serial_baud') ?? A.DEFAULT_SERIAL_BAUD), A.DEFAULT_SERIAL_BAUD);
	const err = el('div', { class: 'err', role: 'alert' });
	const ports = el('div', null, el('p', null, tr('Looking for serial ports...')));
	async function use() {
		const p = path.value.trim();
		if (!A.serialPathOk(p)) {
			err.textContent = tr('Enter a port such as /dev/ttyS1 (letters, digits, _ - . only)');
			return;
		}
		await setPref('source', 'serial');
		await setPref('serial_path', p);
		await setPref('serial_baud', /** @type {HTMLSelectElement} */ (baud).value);
		await chosen(ctx);
	}
	async function refresh() {
		const l = await callOr('list_serial_ports', null, [], { signal: ctx.signal });
		if (ctx.signal.aborted)
			return;
		const ds = Array.isArray(l) ? l.filter((d) => d && typeof d === 'object') : [];
		fill(ports, ds.length === 0 ? el('p', null, tr('No serial port found on this device.')) : null,
			...ds.map((d) => tile('cable', String(d.path ?? ''), d.open_to_apps === true ? tr('Apps may open it') : tr('Not open to apps on this device'), () => {
				path.value = String(d.path ?? '');
				err.textContent = '';
			}, false)));
	}
	fill(box, el('p', null, tr("A receiver wired to a serial port of this device, such as a car head unit's GPS port. Most phones and tablets do not let apps open a serial port: then connecting says why.")),
		ports, el('div', { class: 'row col' }, el('label', { for: 'serialpath' }, tr('Serial port')), path, err),
		el('label', { class: 'row col' }, el('div', { class: 'rt' }, tr('Baud rate')), el('div', { class: 'rs' }, tr("From the receiver's manual (often 9600 or 115200)")), baud),
		el('div', { class: 'brow' }, button(tr('Refresh the list'), refresh), button(tr('Use this receiver'), use, { main: true, id: 'serialuse' })));
	await refresh();
}

export const page = {
	id: 'picker',
	title: 'Choose your receiver',
	menu: null,
	icon: 'bluetooth_searching',
	async mount(root, given) {
		const ctx = { ...given, was: receiverKey(get, T) }; // before the choice: the same receiver again ends nothing
		let source = startSource(get);
		const chips = el('div', { class: 'chips', role: 'group', 'aria-label': tr('Choose your receiver') });
		const body = el('div');
		const offLine = A.SOURCE_IDS.every((id) => sourceAllowed(id, get)) ? null
			: el('p', { class: 'rs', 'data-id': 'exp_sources_off' }, tr('USB, Network and Serial port receivers are experimental. Turn them on in Settings > Experimental features.'));
		const beta = el('p', { class: 'rs' }, tr('Beta: new in this version and not yet tested with many receivers. If it does not work with yours, please report it (Menu > Report a problem).'));
		const ps = { again: /** @type {(() => Promise<void>)|null} */ (null) };
		async function draw() {
			const part = el('div'); // this source's own box: a list that answers after another source was chosen fills nothing shown
			const kids = A.SOURCE_IDS.map((id) => {
				const c = el('button', { type: 'button', class: 'chip', 'data-source': id, 'aria-pressed': String(id === source), disabled: !sourceAllowed(id, get) }, icon(SOURCE_ICONS[id]),
					LABELS[id](), A.BETA_SOURCES.includes(id) ? el('span', { class: 'betatag' }, tr('BETA')) : null);
				c.addEventListener('click', () => {
					source = id;
					void draw();
				});
				return c;
			});
			keepFocus(chips, () => fill(chips, ...kids));
			ps.again = null;
			beta.hidden = source === 'bt';
			fill(body, part);
			if (source === 'bt')
				await btPart(part, ctx, ps);
			else if (source === 'usb')
				await usbPart(part, ctx);
			else if (source === 'serial')
				await serialPart(part, ctx);
			else
				tcpPart(part, ctx);
		}
		if (given.params.then === 'switch')
			root.append(el('p', { class: 'dim' }, tr('Choosing another receiver ends this connection and connects to the new one.')));
		root.append(card('', chips, offLine, beta, body));
		await draw();
		await every(PAIRED_MS, () => (ps.again ? ps.again() : Promise.resolve()), { signal: ctx.signal });
	},
};
