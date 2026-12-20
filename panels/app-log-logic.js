// What the web screen writes to the trace (lib/app_log.dart, batray_merge phase 4): its errors with their stack, a
// repeating error once in full and then counted, network addresses masked, settings changed with the personal ones
// masked. Pure: pages/../app-log.js sends the lines to Java ("dlog").
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { SECRET_SETTINGS } from './settings-tables.js';

/** The first n frames of a stack, one per line. @param {string|null|undefined} st @param {number} n */
export function stackLines(st, n) {
	if (typeof st !== 'string')
		return '';
	return st.split('\n').filter((l) => l.trim() !== '').slice(0, n).join('\n');
}

/** Web addresses in an error say where the person was (a map tile's z/x/y) or what they typed. Only network schemes;
 *  the page's own source addresses are cut to their file name first (ownErrorText). @param {string} s */
export const maskUrls = (s) => s.replace(/\b(?:https?|wss?|ntrip|tcp|ftp):\/\/[^\s"'<>]+/gi, '(url)');

/** How often each error was seen (by its first line); at most ERROR_KINDS_MAX kinds. */
export const ERROR_KINDS_MAX = 64;
export const errorState = () => ({ seen: new Map() });

/** An error that repeats is written in full the first time, then as one short line at the 10th, 100th, 1000th...
 *  time; null = write nothing. @param {{ seen: Map<string, number> }} s @param {string} text */
export function errorLogText(s, text) {
	const first = text.split('\n')[0].replace(/0x[0-9a-fA-F]+|#[0-9a-f]{5}\b/g, '#').replace(/\d+/g, '#');
	const key = first.length > 200 ? first.slice(0, 200) : first;
	if (!s.seen.has(key) && s.seen.size >= ERROR_KINDS_MAX)
		s.seen.clear();
	const n = (s.seen.get(key) || 0) + 1;
	s.seen.set(key, n);
	if (n === 1)
		return text;
	let p = 10;
	while (p < n)
		p *= 10;
	return p === n ? `${text.split('\n')[0]} (seen ${n} times)` : null;
}

/** A page error for the trace: kind ("WEB ERROR", "WEB UNCAUGHT"), message and the first 8 frames, the page's own
 *  source address (own, e.g. "https://appassets.androidplatform.net/assets/web/") cut to the file name, every other
 *  network address masked. @param {string} kind @param {string} msg @param {string|null|undefined} stack
 *  @param {string} own */
export function webErrorText(kind, msg, stack, own) {
	const st = stackLines(stack, 8);
	let t = `${kind}: ${msg}${st ? '\n' + st : ''}`;
	if (own)
		t = t.split(own).join('');
	return maskUrls(t);
}

/** Keys the app stores beside APP_DEFAULTS' (lib/app_log.dart otherSettings). */
export const OTHER_SETTINGS = [
	'source',
	'target_bdaddr',
	'use_ntrip',
	'ntrip_user',
	'ntrip_pass',
	'ntrip_mountpoint',
	'ref_lat_lon',
	'tcp_host',
	'tcp_port',
	'usb_baud',
	'usb_device_name',
	'usb_product_id',
	'usb_product_name',
	'usb_vendor_id',
	'log_bt_rx_log_uri',
	'usb_port',
	'open_app',
	'open_app_label',
	'demo_uri',
	'demo_name',
	'ble_scan_addr',
	'ble_scan_name',
	'ntrip_profiles',
	'ntrip_profile_active',
	'ntrip_type',
	'ntrip_tls',
	'ntrip_version',
	'ntrip_gga',
	'ntrip_gga_src',
	'ntrip_gga_pos',
	'nmea_out_client_host',
	'ntrip_gga_every',
	'exp_on',
	'exp_ble',
	'exp_usb',
	'exp_tcp',
	'exp_ublox',
	'map_base',
	'map_custom_url',
	'map_custom_credit',
	'map_file_uri',
	'map_file_name',
	'map_last_view',
	'exp_racebox',
	'exp_ubx_only',
	'exp_usb_radio',
	'exp_serial_port',
	'serial_path',
	'serial_baud',
	'corr_src',
	'usb_radio_name',
	'usb_radio_vid',
	'usb_radio_pid',
	'usb_radio_product',
	'usb_radio_baud',
	'usb_radio_port',
	'exp_out_udp_bt',
	'exp_ntrip_server',
	'exp_ublox_base',
	'exp_septentrio',
	'ntrip_srv_host',
	'ntrip_srv_mount',
	'ntrip_srv_user',
	'ntrip_srv_pass',
];

// the typed datum parameters are the person's own numbers: masked like the secret settings (merge of WP-P1c and WP-P3)
const SECRET = new Set([...SECRET_SETTINGS, 'mock_datum_custom']);
/** Settings logged only as set / empty: credentials, a position, a host on the person's network, a file location.
 *  @param {string} key @param {any} value */
export function settingLogText(key, value) {
	if (SECRET.has(key))
		return `setting: ${key} = ${value === null || value === undefined || String(value) === '' ? '(empty)' : '(set)'}`;
	return `setting: ${key} = ${value === null || value === undefined ? 'null' : String(value)}`;
}
