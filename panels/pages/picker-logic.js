// The receiver chooser's rules (batray_merge phase 4, WP-P2; lib/receiver_picker.dart, connection_reach.dart): which
// sources may be chosen, the Bluetooth LE scan's list, the USB device lines. Pure.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { SOURCE_IDS, expAllowed, expFeatureOfSource, sourceOf } from '../connect-args-logic.js';
import { looksLikeReceiver } from '../connect-logic.js';

/** A source the person may pick now (its experimental switch on, or none needed). */
export function sourceAllowed(id, get) {
	const f = expFeatureOfSource(id);
	return f === null || expAllowed(f, get);
}

/** The source the chooser opens on: the stored one, Bluetooth when that is off. */
export function startSource(get) {
	const s = sourceOf(get('source'));
	return SOURCE_IDS.includes(s) && sourceAllowed(s, get) ? s : 'bt';
}

/** The scan's receivers: named, not paired, offering the UART service or named like a receiver; UART first, then
 *  strongest. Returns [list, problem | null]. */
export function bleScanResult(r, paired, T) {
	if (!r || typeof r !== 'object')
		return [[], T('The scan gave no answer.')];
	const out = [];
	for (const d of Array.isArray(r.devices) ? r.devices : []) {
		if (!d || typeof d !== 'object')
			continue;
		const a = d.addr, n = d.name;
		if (typeof a !== 'string' || a === '' || typeof n !== 'string' || n.trim() === '' || paired.includes(a))
			continue;
		const nus = d.nus === true;
		if (!nus && !looksLikeReceiver({ addr: a, name: n.trim(), majorClass: -1, spp: false, type: 0 }))
			continue;
		out.push({ addr: a, name: n.trim(), nus, rssi: Number.isInteger(d.rssi) ? d.rssi : -127 });
	}
	out.sort((x, y) => (x.nus !== y.nus ? (x.nus ? -1 : 1) : y.rssi - x.rssi));
	return [out, typeof r.problem === 'string' && r.problem !== '' ? r.problem : null];
}

const CHIPS = Object.freeze({ cdc: 'standard CDC', ftdi: 'FTDI', cp210x: 'Silicon Labs CP210x', pl2303: 'Prolific PL2303', ch34x: 'WCH CH340/CH341' });

/** The line under a USB device: its chip, and its port count when it has several. */
export function usbDeviceSubtitle(d, T) {
	const chip = String(d.chip ?? (d.cdc === true ? 'cdc' : 'generic'));
	const ports = Number.isInteger(d.ports) ? d.ports : 1;
	const name = Object.prototype.hasOwnProperty.call(CHIPS, chip) ? CHIPS[chip] : null;
	if (name === null)
		return ports === 0 ? T('Not a USB serial device Bluetooth GNSS can drive') : T('USB serial, may not work: not a standard CDC device or a known chip');
	return T('USB serial ({name}){ports}', { name, ports: ports > 1 ? T(', {n} ports', { n: ports }) : '' });
}

/** A USB device's name in the list. */
export function usbName(d, T) {
	return typeof d.product_name === 'string' && d.product_name.trim() !== '' ? d.product_name.trim() : T('USB device');
}
