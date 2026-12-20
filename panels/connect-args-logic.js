// What a Connect tap gives the service (batray_merge phase 4, WP-P2): the Flutter screen's connect args, built from
// the stored settings exactly as lib/connect.dart connect() builds them (sourceArgs, btScanArgs, reachArgs, recArgs,
// outputArgs + outExtraArgs, alarmArgs, ntripArgs, corrArgs, mockOptArgs, the offsets), the live pushes (setLiveArgs,
// set_alarms, set_experimental) and the saved connect settings (lib/saved_args.dart settingsConnectArgs). The
// contract is test/golden/connect_args.txt (test/connect_args_logic.test.mjs rebuilds every scenario). Also the
// receiver choice's pure rules (lib/ui_logic.dart sources, usb_radio_logic.dart, experimental.dart gates). Pure:
// `get(key)` is the stored setting (null when none).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { dartIntParse } from './view-text.js';

// ---- Dart semantics the args depend on ----

const DART_BLANK = '[\\t\\n\\v\\f\\r \\u0085\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]';
const DART_TRIM = new RegExp('^' + DART_BLANK + '+|' + DART_BLANK + '+$', 'g');

/** Dart's String.trim (its blanks, U+0085 included). @param {string} s */
export const dartTrim = (s) => s.replace(DART_TRIM, '');

/** Dart's "$v" for a stored value: null is "null", a whole double keeps ".0" only in Dart (stored settings are
 *  strings, ints and bools: the cases that occur). @param {any} v */
export function dartStr(v) {
	if (v === null || v === undefined)
		return 'null';
	return String(v);
}

/** Dart's `v ?? d`. */
const or = (v, d) => (v === null || v === undefined ? d : v);

/** int.tryParse as a JS number, or null (a value past 2^53 is out of every list here: null). @param {string} s */
export function intTryParse(s) {
	const b = dartIntParse(s);
	if (b === null)
		return null;
	const n = Number(b);
	return Number.isSafeInteger(n) ? n : null;
}

const DOUBLE_RE = /^[+-]?(?:NaN|Infinity|(?:\d+\.?\d*|\.\d+)(?:[eE][+-]?\d+)?)$/;

/** Dart's double.tryParse: Dart's blanks around, decimal or exponent, NaN, Infinity; else null. @param {string} s */
export function doubleTryParse(s) {
	const t = dartTrim(String(s));
	if (!DOUBLE_RE.test(t))
		return null;
	const u = t.replace(/^\+/, '');
	if (/NaN$/.test(u))
		return NaN;
	return Number(u);
}

/** Dart's double.parse: throws a FormatException's words, as connect() then says "Could not start the connection:
 *  FormatException: ...". @param {string} s */
export function doubleParse(s) {
	const d = doubleTryParse(s);
	if (d === null)
		throw new Error('FormatException: Invalid double\n' + s);
	return d;
}

/** Dart's `v is int ? v : int.tryParse("${v ?? ""}")` (the lists' pick). */
function intOrParse(v) {
	if (Number.isInteger(v))
		return v;
	if (typeof v === 'number')
		return null; // a fraction: "2.5" parses to nothing
	return intTryParse(v === null || v === undefined ? '' : dartStr(v));
}

const pick = (v, offered) => {
	const n = intOrParse(v);
	return n !== null && offered.includes(n) ? n : 0;
};

/** The keys whose value the service reads as a double (Dart sends a double; JSON writes 0 for 0.0, so the shell's
 *  JSON reader must take a whole number for these: Java arg_double). */
export const DOUBLE_KEYS = Object.freeze(['alarm_acc_m', 'mock_antenna_height_m', 'mock_alt_offset_meters', 'mock_lat_offset_meters',
	'mock_lon_offset_meters', 'mock_timestamp_offset_secs']);

// ---- sources (lib/ui_logic.dart) ----

export const SOURCE_IDS = Object.freeze(['bt', 'usb', 'tcp', 'serial']);
export const BETA_SOURCES = Object.freeze(['usb', 'tcp', 'serial']);
export const DEMO_SOURCE = 'demo';
export const USB_BAUDS = Object.freeze([4800, 9600, 19200, 38400, 57600, 115200, 230400, 460800, 921600]);
export const SERIAL_BAUDS = Object.freeze([1200, 2400, 4800, 9600, 19200, 38400, 57600, 115200, 230400, 460800, 921600]);
export const DEFAULT_USB_BAUD = 9600;
export const DEFAULT_SERIAL_BAUD = 9600;
export const SOURCE_PREF_KEYS = Object.freeze(['usb_device_name', 'usb_vendor_id', 'usb_product_id', 'usb_product_name', 'usb_baud', 'usb_port',
	'tcp_host', 'tcp_port', 'demo_uri', 'demo_name', 'demo_mock', 'serial_path', 'serial_baud']);

/** @param {any} pref */
export const sourceOf = (pref) => (typeof pref === 'string' && (SOURCE_IDS.includes(pref) || pref === DEMO_SOURCE) ? pref : 'bt');

/** The source prefs as plain values (connect.dart sourcePrefs). @param {(k: string) => any} get */
export function sourcePrefs(get) {
	const o = {};
	for (const k of SOURCE_PREF_KEYS)
		o[k] = get(k);
	return o;
}

const s = (p, k) => dartTrim(dartStr(or(p[k], '')));

/** The service's serial port rule (Java serial_port.path_ok). @param {string} p */
export function serialPathOk(p) {
	return p.length <= 64 && p.length > '/dev/tty'.length && p.startsWith('/dev/tty') && !p.includes('..') && /^[A-Za-z0-9_.-]+$/.test(p.substring(5));
}

/** The DEMO's name on every screen. @param {(en: string, a?: any) => string} T @param {any} uri @param {any} name */
export function demoName(T, uri, name) {
	const u = dartTrim(dartStr(or(uri, '')));
	if (u === '')
		return T('DEMO replay (bundled track)');
	const n = dartTrim(dartStr(or(name, '')));
	return n === '' ? T('DEMO replay (a file you chose)') : T('DEMO replay ({n})', { n });
}

/** Null when host and port are usable, else why not (ui_logic.dart tcpError). @param {(en: string, a?: any) => string} T */
export function tcpError(T, host, port) {
	const h = dartTrim(host);
	if (h === '')
		return T("Enter the receiver's address");
	if (h.includes(' ') || h.includes('/') || (h.includes(':') && !h.includes('::') && h.split(':').length === 2))
		return T('Enter the address without a port or path');
	const p = intTryParse(dartTrim(port));
	if (p === null || p < 1 || p > 65535)
		return T('Port must be 1 to 65535');
	return null;
}

/** What the main button and the status call the chosen USB / TCP / serial / DEMO receiver ("" = none chosen). */
export function streamName(T, source, p) {
	switch (source) {
		case 'usb':
			if (s(p, 'usb_device_name') === '' && s(p, 'usb_vendor_id') === '')
				return '';
			return s(p, 'usb_product_name') !== '' ? s(p, 'usb_product_name') : T('USB receiver');
		case 'tcp':
			return tcpError(T, s(p, 'tcp_host'), s(p, 'tcp_port')) === null ? `${s(p, 'tcp_host')}:${s(p, 'tcp_port')}` : '';
		case 'serial':
			return serialPathOk(s(p, 'serial_path')) ? s(p, 'serial_path') : '';
		case DEMO_SOURCE:
			return demoName(T, p.demo_uri, p.demo_name);
		default:
			return '';
	}
}

/** The source part of the connect args. */
export function sourceArgs(source, p) {
	switch (source) {
		case 'usb':
			return { source: 'usb', usb_device_name: s(p, 'usb_device_name'), usb_vendor_id: s(p, 'usb_vendor_id'), usb_product_id: s(p, 'usb_product_id'),
				usb_baud: s(p, 'usb_baud') === '' ? String(DEFAULT_USB_BAUD) : s(p, 'usb_baud'), usb_port: s(p, 'usb_port') === '' ? '0' : s(p, 'usb_port') };
		case 'tcp':
			return { source: 'tcp', tcp_host: s(p, 'tcp_host'), tcp_port: s(p, 'tcp_port') };
		case 'serial':
			return { source: 'serial', serial_path: s(p, 'serial_path'), serial_baud: s(p, 'serial_baud') === '' ? String(DEFAULT_SERIAL_BAUD) : s(p, 'serial_baud') };
		case DEMO_SOURCE:
			return { source: DEMO_SOURCE, demo_uri: s(p, 'demo_uri'), demo_mock: p.demo_mock === true };
		default:
			return { source: 'bt' };
	}
}

const usbId = (v) => {
	const t = dartStr(or(v, '')).trim().toLowerCase();
	if (t.startsWith('0x')) {
		const h = t.substring(2);
		return /^[0-9a-f]+$/.test(h) ? parseInt(h, 16) : null;
	}
	const n = doubleTryParse(t);
	return n === null || !Number.isFinite(n) ? null : Math.trunc(n);
};

/** The attached USB device that is the saved receiver (ui_logic.dart findUsbDevice): same vendor and product, the
 *  bus name only picks between two of one model; else the same name; else the only device when nothing was named. */
export function findUsbDevice(devs, p) {
	const name = s(p, 'usb_device_name');
	const vid = usbId(p.usb_vendor_id), pid = usbId(p.usb_product_id);
	if (vid !== null && pid !== null) {
		const same = devs.filter((d) => usbId(d.vendor_id) === vid && usbId(d.product_id) === pid);
		if (same.length === 0)
			return null;
		return same.find((d) => dartStr(or(d.name, '')).trim() === name) || same[0];
	}
	if (name !== '')
		return devs.find((d) => dartStr(or(d.name, '')).trim() === name) || null;
	return devs.length === 1 ? devs[0] : null;
}

// ---- the USB radio (usb_radio_logic.dart) ----

const r = (get, k) => dartTrim(dartStr(or(get(k), '')));
const radioId = (v) => {
	const t = dartTrim(dartStr(or(v, ''))).toLowerCase();
	if (t.startsWith('0x')) {
		const h = t.substring(2);
		return /^[0-9a-f]+$/.test(h) ? parseInt(h, 16) : null;
	}
	return intTryParse(t);
};

export function radioChosen(get) {
	return r(get, 'corr_src') === 'usb_radio' && (r(get, 'usb_radio_name') !== '' || r(get, 'usb_radio_vid') !== '');
}

/** The corrections-source part of the connect args: nothing unless the radio is chosen. */
export function corrArgs(get) {
	if (r(get, 'corr_src') !== 'usb_radio')
		return {};
	return { corr_src: 'usb_radio', usb_radio_name: r(get, 'usb_radio_name'), usb_radio_vid: r(get, 'usb_radio_vid'), usb_radio_pid: r(get, 'usb_radio_pid'),
		usb_radio_baud: r(get, 'usb_radio_baud') === '' ? '9600' : r(get, 'usb_radio_baud'), usb_radio_port: r(get, 'usb_radio_port') === '' ? '0' : r(get, 'usb_radio_port') };
}

/** The attached radio, never the receiver's own USB device (usb_radio_logic.dart findRadioDevice). */
export function findRadioDevice(devs, get, receiverDev) {
	const sd = (d) => dartTrim(dartStr(or(d.name, '')));
	const others = devs.filter((d) => receiverDev === '' || sd(d) !== receiverDev);
	const name = r(get, 'usb_radio_name');
	const vid = radioId(get('usb_radio_vid')), pid = radioId(get('usb_radio_pid'));
	if (vid !== null && pid !== null) {
		const same = others.filter((d) => radioId(d.vendor_id) === vid && radioId(d.product_id) === pid);
		if (same.length === 0)
			return null;
		return same.find((d) => sd(d) === name) || same[0];
	}
	if (name === '')
		return null;
	return others.find((d) => sd(d) === name) || null;
}

// ---- experimental features (experimental.dart; the same table as experimental.java) ----

/** [id, built, tested] of every registered feature. */
const EXP = Object.freeze([['ble', true, false], ['usb', true, false], ['tcp', true, false], ['ublox', true, false], ['racebox', true, false],
	['ubx_only', true, false], ['usb_radio', true, false], ['serial_port', true, false], ['pointperfect', false, false], ['out_udp_bt', true, false],
	['ntrip_server', true, false], ['ublox_base', true, false], ['septentrio', true, false]]);
const EXP_NAMES = Object.freeze({ ble: 'Bluetooth LE receivers', usb: 'USB receivers', tcp: 'Network (TCP) receivers', ublox: 'u-blox receiver settings',
	racebox: 'RaceBox receivers', ubx_only: 'u-blox receivers without NMEA', usb_radio: 'Corrections from a USB serial radio',
	serial_port: 'Device serial ports', pointperfect: 'u-blox PointPerfect corrections', out_udp_bt: 'UDP and Bluetooth output',
	ntrip_server: 'NTRIP server and local caster', ublox_base: 'u-blox base station setup', septentrio: 'Septentrio receiver setup' });

/** A feature may be used: not registered, confirmed, or both switches on (anything but true is off). */
export function expAllowed(id, get) {
	const f = EXP.find((x) => x[0] === id);
	if (!f || f[2])
		return true;
	return get('exp_on') === true && get('exp_' + id) === true;
}

/** The ids switched on (what set_experimental tells the service). */
export function expOnIds(get) {
	if (get('exp_on') !== true)
		return [];
	return EXP.filter((f) => f[1] && !f[2] && get('exp_' + f[0]) === true).map((f) => f[0]);
}

/** The experimental feature a non-Bluetooth source needs (experimental.dart expFeatureOfSource). */
export function expFeatureOfSource(source, ble = false) {
	switch (source) {
		case 'usb': return 'usb';
		case 'tcp': return 'tcp';
		case 'serial': return 'serial_port';
		case 'bt': return ble ? 'ble' : null;
		default: return null;
	}
}

export const usesBle = (name, btType, scanned) => scanned || btType === 2 || name.startsWith('QSTARZ');
export const isRaceBoxName = (name) => dartTrim(name).toLowerCase().startsWith('racebox');

/** The features a Bluetooth receiver needs that are off, first one first; null when it may connect. */
export function expOffForBt(name, ble, allowed) {
	if (ble && !allowed('ble'))
		return 'ble';
	if (isRaceBoxName(name) && !allowed('racebox'))
		return 'racebox';
	return null;
}

/** Why the service did not connect: the words of experimental.java refusal_text (English: shown through trFrom). */
export const expRefusalText = (id) => `Not connected: this receiver needs an experimental feature that is turned off (${EXP_NAMES[id] || id}). Turn it on in Settings > Experimental features.`;

// ---- the Bluetooth LE scan's receiver (connection_reach.dart) ----

/** The name of the chosen Bluetooth receiver when it came from the scan and is not paired. */
export function scannedNameFor(addr, get) {
	if (addr === '' || get('ble_scan_addr') !== addr)
		return '';
	return dartTrim(dartStr(or(get('ble_scan_name'), '')));
}

/** Connect args for a receiver found by the scan and not paired: Bluetooth LE, with its name. */
export function btScanArgs(addr, bdMap, get) {
	const n = scannedNameFor(addr, get);
	if (Object.prototype.hasOwnProperty.call(bdMap, addr) || n === '')
		return { bt_le: false };
	return { bt_le: true, bt_name: n };
}

// ---- reach, recording, output, alarms, NTRIP, mock options ----

export const RECONNECT_INTERVALS = Object.freeze([5, 15, 30, 60]);
export const GIVE_UP_CHOICES = Object.freeze([0, 3, 10, 30, 100]);
export const ASK_GSV_FAMILIES = Object.freeze(['ublox', 'hemisphere', 'quectel', 'unicore', 'mtk', 'sirf', 'garmin', 'airoha', 'skytraq', 'casic', 'st']);

const intOf = (v) => {
	if (Number.isInteger(v))
		return v;
	if (typeof v === 'number')
		return Math.trunc(v);
	const n = intTryParse(dartTrim(dartStr(or(v, ''))));
	return n === null ? -1 : n;
};
export const reconnectSecsOf = (v) => (RECONNECT_INTERVALS.includes(intOf(v)) ? intOf(v) : 15);
export const giveUpOf = (v) => (GIVE_UP_CHOICES.includes(intOf(v)) ? intOf(v) : 0);

/** The running session's interval (session_info reconnect_secs), else the setting's. */
export function sessionReconnectSecs(info, pref) {
	const v = info && typeof info === 'object' ? info.reconnect_secs : null;
	return Number.isInteger(v) && RECONNECT_INTERVALS.includes(v) ? v : reconnectSecsOf(pref);
}

export function reachArgs(get) {
	const app = dartTrim(dartStr(or(get('open_app'), '')));
	const o = { reconnect_interval_secs: reconnectSecsOf(get('reconnect_interval_secs')), reconnect_max_tries: giveUpOf(get('reconnect_max_tries')),
		ask_gsv: get('ask_gsv') !== false };
	for (const f of ASK_GSV_FAMILIES)
		o['ask_gsv_' + f] = get('ask_gsv_' + f) !== false;
	if (app !== '')
		o.open_app = app;
	return o;
}

const REC_TYPES = Object.freeze({ rec_csv: true, rec_raw: true, rec_gpx: false, rec_geojson: false, rec_kml: false, rec_nmea: false });
const GATE_FIXES = Object.freeze(['any', 'dgnss', 'float', 'fixed']);

export function recArgs(get) {
	const o = { rec_interval_s: pick(get('rec_interval_s'), [0, 1, 2, 5, 10, 30, 60]), rec_min_speed_kmh: pick(get('rec_min_speed_kmh'), [0, 2, 5, 10, 20, 50]),
		rec_max_file_mb: pick(get('rec_max_file_mb'), [0, 10, 50, 100, 500, 1000]), rec_space_mb: pick(get('rec_space_mb'), [0, 200, 500, 1000, 2000, 5000, 10000]) };
	for (const [k, d] of Object.entries(REC_TYPES))
		o[k] = typeof get(k) === 'boolean' ? get(k) : d;
	o.track_speed = get('track_speed') !== false;
	o.track_accuracy = get('track_accuracy') !== false;
	o.rec_gate_acc_cm = pick(get('rec_gate_acc_cm'), [0, 2, 5, 10, 50, 100, 200, 500, 1000]);
	o.rec_gate_fix = typeof get('rec_gate_fix') === 'string' && GATE_FIXES.includes(get('rec_gate_fix')) ? get('rec_gate_fix') : 'any';
	o.rec_gate_age_s = pick(get('rec_gate_age_s'), [0, 1, 2, 5, 10, 30, 60]);
	return o;
}

const NMEA_KINDS = Object.freeze(['GGA', 'RMC', 'VTG', 'GSA', 'GSV', 'GLL', 'OTHER']);
const tstr = (get, k, d) => dartTrim(dartStr(or(get(k), d)));

export function outExtraArgs(get) {
	const on = (k) => get(k) === true;
	return { ntrip_srv_on: on('ntrip_srv_on'), ntrip_srv_host: tstr(get, 'ntrip_srv_host', ''), ntrip_srv_port: tstr(get, 'ntrip_srv_port', 2101),
		ntrip_srv_mount: tstr(get, 'ntrip_srv_mount', ''), ntrip_srv_user: dartStr(or(get('ntrip_srv_user'), '')), ntrip_srv_pass: dartStr(or(get('ntrip_srv_pass'), '')),
		ntrip_srv_version: tstr(get, 'ntrip_srv_version', '2') === '1' ? '1' : '2', ntrip_srv_tls: on('ntrip_srv_tls'), caster_on: on('caster_on'),
		caster_port: tstr(get, 'caster_port', 2101), caster_lan: on('caster_lan'), caster_mount: tstr(get, 'caster_mount', 'BTGNSS'),
		udp_out_on: on('udp_out_on'), udp_out_host: tstr(get, 'udp_out_host', '127.0.0.1'), udp_out_port: tstr(get, 'udp_out_port', 10110), bt_out_on: on('bt_out_on') };
}

export function outputArgs(get) {
	const on = (k) => get(k) === true;
	return { nmea_out_server: on('nmea_out_server'), nmea_out_lan: on('nmea_out_lan'), nmea_out_port: tstr(get, 'nmea_out_port', 10110),
		nmea_out_client: on('nmea_out_client'), nmea_out_client_host: tstr(get, 'nmea_out_client_host', ''), nmea_out_client_port: tstr(get, 'nmea_out_client_port', 10110),
		nmea_out_sentences: NMEA_KINDS.filter((k) => get('nmea_out_s_' + k.toLowerCase()) !== false).join(','), ...outExtraArgs(get) };
}

const ALARM_LISTS = Object.freeze({ nofix: [0, 5, 10, 30, 60, 120], rtk: [0, 30, 60, 120, 300, 600], down: [0, 10, 30, 60, 120, 300], age: [0, 5, 10, 30, 60],
	acc: [0, 2, 5, 10, 30, 50, 100, 200, 500, 1000], pdop: [0, 2, 3, 4, 6, 10], sats: [0, 4, 5, 6, 8, 10, 12] });
const lenUnitPref = (v) => (['feet', 'ft_in', 'us_ft'].includes(v) ? v : 'metric');
const onOr = (v, d) => (typeof v === 'boolean' ? v : d);

/** connect and set_alarms (Java alarm_rules.from_args); anything not offered is off. */
export function alarmArgs(get) {
	const L = ALARM_LISTS;
	return { alarm_link: onOr(get('alarm_link'), false), alarm_nofix_s: pick(get('alarm_nofix_s'), L.nofix), alarm_rtk_lost: onOr(get('alarm_rtk_lost'), false),
		alarm_rtk_notfixed_s: pick(get('alarm_rtk_notfixed_s'), L.rtk), alarm_ntrip_down_s: pick(get('alarm_ntrip_down_s'), L.down),
		alarm_corr_age_s: pick(get('alarm_corr_age_s'), L.age), alarm_acc_m: pick(get('alarm_acc_cm'), L.acc) / 100.0, alarm_pdop: pick(get('alarm_pdop'), L.pdop),
		alarm_sats_min: pick(get('alarm_sats_min'), L.sats), alarm_sound: onOr(get('alarm_sound'), true), alarm_vibrate: onOr(get('alarm_vibrate'), true),
		alarm_notify: onOr(get('alarm_notify'), true), alarm_repeat: onOr(get('alarm_repeat'), false), alarm_feet: lenUnitPref(get('len_unit')) !== 'metric',
		alarm_len_unit: lenUnitPref(get('len_unit')) };
}

/** "lat,lon" with both in range, else null (ntrip_profiles.dart posOf). */
export function posOf(t) {
	const p = t.split(',');
	if (p.length !== 2)
		return null;
	const lat = doubleTryParse(p[0]), lon = doubleTryParse(p[1]);
	if (lat === null || lon === null || !Number.isFinite(lat) || !Number.isFinite(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180)
		return null;
	return [lat, lon];
}

/** Dart's double toString for a parsed position part (the shortest round trip, ".0" for a whole number). */
function dartDouble(d) {
	if (Number.isInteger(d))
		return (Object.is(d, -0) ? '-0' : String(d)) + '.0';
	const t = String(d);
	return t.includes('e') ? t.replace(/e\+?/, 'e') : t;
}

/** The connect args of the active NTRIP profile (ntrip_profiles.dart ntripArgs over profileFromPrefs). */
export function ntripArgs(get) {
	const sv = (k, d) => {
		const v = get(k);
		return v === null || v === undefined ? d : dartStr(v);
	};
	const port = dartTrim(sv('ntrip_port', '2101'));
	const b = get('ntrip_tls'), g = get('ntrip_gga');
	const version = ['auto', '1', '2'].includes(sv('ntrip_version', '1')) ? sv('ntrip_version', '1') : '1';
	const src = ['receiver', 'fixed', 'phone'].includes(sv('ntrip_gga_src', 'receiver')) ? sv('ntrip_gga_src', 'receiver') : 'receiver';
	const ev = get('ntrip_gga_every');
	const every = Number.isInteger(ev) ? ev : intTryParse(dartTrim(dartStr(or(ev, ''))));
	const typed = sv('ntrip_gga_pos', '');
	const pos = posOf(typed);
	return { ntrip_host: dartTrim(sv('ntrip_host', '')), ntrip_port: port, ntrip_mountpoint: sv('ntrip_mountpoint', ''), ntrip_user: sv('ntrip_user', ''),
		ntrip_pass: sv('ntrip_pass', ''), ntrip_type: sv('ntrip_type', 'ntrip') === 'tcp' ? 'tcp' : 'ntrip',
		ntrip_tls: String(typeof b === 'boolean' ? b : port === '443'), ntrip_version: version, ntrip_gga: String(typeof g === 'boolean' ? g : true),
		ntrip_gga_src: src, ntrip_gga_pos: pos === null ? typed : `${dartDouble(pos[0])},${dartDouble(pos[1])}`,
		ntrip_gga_every: String(every !== null && [1, 5, 10, 29].includes(every) ? every : 29) };
}

const DATUM_PRESETS = Object.freeze(['etrf2020', 'etrf2014', 'etrf2000', 'osgb36']);
const DATUM_ELLIPSOIDS = Object.freeze(['grs80', 'wgs84', 'airy', 'bessel', 'clarke1866', 'intl1924', 'krassowsky']);

/** Java's String.trim: only characters up to U+0020. @param {string} t */
export function javaTrim(t) {
	let a = 0, b = t.length;
	while (a < b && t.charCodeAt(a) <= 0x20)
		a++;
	while (b > a && t.charCodeAt(b - 1) <= 0x20)
		b--;
	return t.substring(a, b);
}

/** The custom datum text parses with Java's rules (datum_logic.dart datumCustomOf). */
export function datumCustomOk(v) {
	if (typeof v !== 'string')
		return false;
	const f = v.split(',');
	if (f.length !== 9)
		return false;
	const n = [];
	for (const x of f.slice(0, 7)) {
		const t = javaTrim(x);
		if (!/^[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?$/.test(t) || !Number.isFinite(Number(t)))
			return false;
		n.push(Number(t));
	}
	for (let i = 0; i < 3; i++)
		if (Math.abs(n[i]) > 10000 || Math.abs(n[3 + i]) > 100)
			return false;
	if (Math.abs(n[6]) > 1000)
		return false;
	return ['pv', 'cf'].includes(javaTrim(f[7])) && DATUM_ELLIPSOIDS.includes(javaTrim(f[8]));
}

export const mockSendOf = (v) => (typeof v === 'boolean' ? v : true);

/** mock_options_logic.dart mockOptArgs (with datumArgs). */
export function mockOptArgs(get) {
	const alt = get('mock_alt_ref');
	const ah = get('mock_antenna_height_m');
	let h = typeof ah === 'number' ? ah : doubleTryParse(dartStr(or(ah, '')));
	if (h === null || Number.isNaN(h) || !Number.isFinite(h) || h < 0 || h > 100)
		h = 0;
	const hk = get('mock_hold_kmh');
	const hn = typeof hk === 'number' ? hk : doubleTryParse(dartStr(or(hk, '')));
	const cf = get('mock_course_filter');
	const cn = typeof cf === 'number' ? cf : doubleTryParse(dartStr(or(cf, '')));
	let datum = typeof get('mock_datum') === 'string' && (DATUM_PRESETS.includes(get('mock_datum')) || get('mock_datum') === 'custom') ? get('mock_datum') : 'off';
	const custom = get('mock_datum_custom');
	if (datum === 'custom' && !datumCustomOk(custom))
		datum = 'off';
	const st = get('mock_timestamp_use_system_time');
	return { mock_send: mockSendOf(get('mock_send')), mock_alt_ref: alt === 'msl' || alt === 'geoid_model' ? alt : 'ellipsoidal', mock_antenna_height_m: h,
		mock_hold_kmh: hn !== null && [0, 1, 2, 3, 5].includes(hn) ? Math.trunc(hn) : 0, mock_compass_bearing: get('mock_compass_bearing') === true,
		mock_timestamp_use_system_time: typeof st === 'boolean' ? st : true, mock_datum: datum, mock_datum_custom: typeof custom === 'string' ? custom : '',
		mock_course_filter: cn !== null && Number.isInteger(cn) && [0, 1, 2, 3, 4, 5].includes(cn) ? cn : 0 };
}

/** The four test offsets as connect() and setLiveArgs() send them: double.parse(pref ?? "0.0"); throws as Dart. */
export function offsetArgs(get) {
	const o = {};
	for (const k of ['mock_timestamp_offset_secs', 'mock_lat_offset_meters', 'mock_lon_offset_meters', 'mock_alt_offset_meters'])
		o[k] = doubleParse(dartStr(or(get(k), '0.0')));
	return o;
}

/** setLiveArgs: "Sent to Android" and the offsets. */
export const liveArgs = (get) => ({ ...mockOptArgs(get), ...offsetArgs(get) });

/** set_experimental. */
export const experimentalArgs = (get) => ({ on: get('exp_on') === true, ids: expOnIds(get) });

/** The whole connect() call's args, in Dart's order (later keys win). `bdaddr` the stored target_bdaddr, `btScan` from
 *  btScanArgs for a Bluetooth source ({} otherwise), `logDir` get_log_dir's answer. Throws when an offset is no
 *  number (Dart: the call is never made, "Could not start the connection: ..."). */
export function connectArgs(get, { logDir = '', btScan = {} } = {}) {
	const source = sourceOf(get('source'));
	return { bdaddr: dartStr(or(get('target_bdaddr'), '')), ...sourceArgs(source, sourcePrefs(get)), ...btScan, ...reachArgs(get), ...recArgs(get),
		ntrip_rec: get('ntrip_rec') === true, ...outputArgs(get), ...alarmArgs(get), secure: or(get('secure'), true), device_cep: or(get('device_cep'), '5.0'),
		reconnect: or(get('reconnect'), false), ble_gap_scan_mode: or(get('ble_gap_scan_mode'), false), log_bt_rx_log_uri: or(get('log_bt_rx'), false) ? logDir : '',
		disable_ntrip: or(get('disable_ntrip'), false), ...ntripArgs(get), ...(expAllowed('usb_radio', get) ? corrArgs(get) : {}), autostart: or(get('autostart'), false),
		...mockOptArgs(get), ...offsetArgs(get) };
}

/** saved_args.dart settingsConnectArgs: what follows Settings into the saved connect settings (settings_args). */
export function settingsConnectArgs(get, logDir) {
	const corr = expAllowed('usb_radio', get) ? corrArgs(get) : {};
	const o = { ...reachArgs(get), ...recArgs(get), ntrip_rec: get('ntrip_rec') === true, ...outputArgs(get), secure: or(get('secure'), true),
		device_cep: or(get('device_cep'), '5.0'), reconnect: or(get('reconnect'), false), log_bt_rx_log_uri: get('log_bt_rx') === true ? logDir : '',
		disable_ntrip: or(get('disable_ntrip'), false), ...ntripArgs(get), ...(Object.keys(corr).length === 0 ? { corr_src: 'ntrip' } : corr),
		autostart: or(get('autostart'), false), demo_mock: get('demo_mock') === true };
	delete o.open_app;
	return o;
}

// ---- what the idle line says the session would give other apps (mock_options_logic.dart, output_settings.dart) ----

const portOk = (v, min) => {
	const t = dartTrim(dartStr(or(v, '')));
	const n = Number.isInteger(v) ? v : /^[+-]?[0-9]+$/.test(t) ? intTryParse(t) : null;
	return n !== null && n >= min && n <= 65535;
};
export const nmeaOutHostOk = (h) => h.length > 0 && h.length <= 253 && ![...h].some((c) => c.codePointAt(0) <= 0x20 || c.codePointAt(0) >= 0x7f || c === '/' || c === '@');

/** output_settings.dart nmeaOutWanted (with udpBtWanted). */
export function nmeaOutWanted(a, udpBt = false) {
	const s0 = a.nmea_out_sentences;
	const any = s0 === null || s0 === undefined || dartStr(s0).split(',').some((k) => NMEA_KINDS.includes(dartTrim(k).toUpperCase()));
	const server = a.nmea_out_server === true && portOk(or(a.nmea_out_port, 10110), 1024);
	const client = a.nmea_out_client === true && portOk(or(a.nmea_out_client_port, 10110), 1024) && typeof a.nmea_out_client_host === 'string'
		&& nmeaOutHostOk(dartTrim(a.nmea_out_client_host));
	let ub = false;
	if (udpBt && any) {
		const h = dartTrim(dartStr(or(a.udp_out_host, '')));
		ub = (a.udp_out_on === true && portOk(or(a.udp_out_port, 10110), 1024) && nmeaOutHostOk(h === '' ? '127.0.0.1' : h)) || a.bt_out_on === true;
	}
	return ((server || client) && any) || ub;
}

const srvPortOk = (v) => {
	const t = dartTrim(dartStr(or(v, '')));
	if (t === '' || t.length > 5 || !/^[0-9]+$/.test(t))
		return false;
	const n = Number(t);
	return n >= 1 && n <= 65535;
};
const secretOk = (t, noBlank) => t.length <= 128 && ![...t].some((c) => c.codePointAt(0) < 0x20 || c.codePointAt(0) >= 0x7f || (noBlank && c === ' '));

/** output_extra.dart rtcmOutWanted (with ntripSrvMissing). */
export function rtcmOutWanted(a, allowed) {
	if (!allowed)
		return false;
	const v1 = a.ntrip_srv_version === '1';
	const host = dartTrim(dartStr(or(a.ntrip_srv_host, '')));
	const pass = dartStr(or(a.ntrip_srv_pass, ''));
	const user = dartStr(or(a.ntrip_srv_user, ''));
	const mount = dartTrim(dartStr(or(a.ntrip_srv_mount, '')));
	const ready = host !== '' && nmeaOutHostOk(host) && srvPortOk(or(a.ntrip_srv_port, 2101)) && mount !== '' && mount.length <= 64 && /^[A-Za-z0-9_.-]+$/.test(mount)
		&& pass !== '' && secretOk(pass, v1) && (v1 || (secretOk(user, false) && !user.includes(':')));
	const server = a.ntrip_srv_on === true && ready;
	const caster = a.caster_on === true && portOk(or(a.caster_port, 2101), 1024);
	return server || caster;
}

/** "" no DEMO, "local" shown here only, "sent" also sent to apps. */
export const demoSessionOf = (source, demoMock) => (source !== DEMO_SOURCE ? '' : demoMock === true ? 'sent' : 'local');

/** What the session the Connect button would start gives other apps (connect.dart idleSendNow). */
export function idleSendNow(get) {
	const a = outputArgs(get);
	const demo = demoSessionOf(sourceOf(get('source')), get('demo_mock'));
	if (demo === 'local')
		return 'demo';
	if (mockSendOf(get('mock_send')))
		return 'sends';
	if (nmeaOutWanted(a, expAllowed('out_udp_bt', get)))
		return 'nmea';
	return rtcmOutWanted(a, expAllowed('ntrip_server', get)) ? 'rtcm' : 'off';
}
