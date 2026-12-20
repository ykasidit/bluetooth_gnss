// Output to other apps and devices (WP6, WP17; the port of lib/output_settings.dart and lib/output_extra.dart, pure
// parts): the connect args the service reads (Java nmea_out_rules, ntrip_server_rules, out_udp_bt_rules), the checks
// that mirror them, and the status rows of nmea_out_status. Texts go through the `t` the shell passes (tr), so the
// words stay the Dart page's English keys.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { expAllowedOf as expAllowedOfReg } from './experimental-logic.js';

export const NMEA_OUT_DEFAULT_PORT = 10110; // IANA "nmea-0183"
export const NMEA_OUT_PORT_MIN = 1024; // lower ports need root on Android
export const NTRIP_SRV_DEFAULT_PORT = 2101; // IANA "ntrip"
export const CASTER_DEFAULT_MOUNT = 'BTGNSS';
export const NTRIP_SRV_MOUNT_MAX = 64; // Java ntrip_server_rules.MOUNT_MAX
export const NTRIP_SRV_SECRET_MAX = 128; // Java ntrip_server_rules.SECRET_MAX
export const UDP_OUT_DEFAULT_HOST = '127.0.0.1';
export const OUTPUT_POLL_MS = 2000;

/** Sentence switches as Java nmea_out_rules.KINDS (kind, English label); "OTHER" = every other sentence. */
export const NMEA_OUT_KINDS = [
	['GGA', 'GGA - position, fix quality'],
	['RMC', 'RMC - position, speed, course, date'],
	['VTG', 'VTG - speed and course'],
	['GSA', 'GSA - satellites used, DOP'],
	['GSV', 'GSV - satellites in view'],
	['GLL', 'GLL - position'],
	['OTHER', 'Other sentences (GST, ZDA, proprietary ones)'],
];

/** Every switch of the experimental outputs (the pref key is the arg name). */
export const OUT_EXTRA_SWITCHES = ['ntrip_srv_on', 'ntrip_srv_tls', 'caster_on', 'caster_lan', 'udp_out_on', 'bt_out_on'];

/** @param {string} kind */
export const nmeaOutKindPref = (kind) => `nmea_out_s_${kind.toLowerCase()}`;

const DECIMAL = /^[+-]?[0-9]+$/;
const str = (v) => (v === null || v === undefined ? '' : String(v));
const isNum = (v) => typeof v === 'number' && Number.isFinite(v);

/** A port the server or client may use, or null (decimal digits only, as Java Long.parseLong: R10-B1). */
export function nmeaOutPort(v) {
	const t = str(v).trim();
	const n = Number.isInteger(v) ? v : (DECIMAL.test(t) ? parseInt(t, 10) : null);
	return n !== null && n >= NMEA_OUT_PORT_MIN && n <= 65535 ? n : null;
}

/** A host the service takes (Java nmea_out_rules.host, trimmed): printable ASCII without a blank, '/' or '@', at
 *  most 253 characters. @param {string} s */
export function nmeaOutHostOk(s) {
	if (!s || s.length > 253)
		return false;
	for (const ch of s) {
		const c = ch.codePointAt(0);
		if (c <= 0x20 || c >= 0x7f || c === 0x2f || c === 0x40)
			return false;
	}
	return true;
}

/** @param {any} v @param {(en: string, a?: any) => string} t */
export const validateNmeaOutPort = (v, t) => (nmeaOutPort(v) === null ? t('A port from {nmeaOutPortMin} to 65535', { nmeaOutPortMin: NMEA_OUT_PORT_MIN }) : null);

/** A host name or address, not a URL; empty is fine (the client stays off). */
export function validateNmeaOutHost(v, t) {
	const s = str(v).trim();
	if (!s)
		return null;
	return nmeaOutHostOk(s) ? null : t('A host name or address only, like 192.168.1.20');
}

/** A caster port as Java ntrip_server_rules.port_any: decimal digits only, 1..65535. */
export function ntripSrvPort(v) {
	const t = str(v).trim();
	if (!t || t.length > 5 || !/^[0-9]+$/.test(t))
		return null;
	const n = parseInt(t, 10);
	return n >= 1 && n <= 65535 ? n : null;
}

/** A mountpoint as Java ntrip_server_rules.mount: 1..64 of A-Z a-z 0-9 _ - . @param {string} s */
export const ntripSrvMountOk = (s) => s.trim().length > 0 && s.trim().length <= NTRIP_SRV_MOUNT_MAX && /^[A-Za-z0-9_.-]+$/.test(s.trim());

/** A password or user as Java ntrip_server_rules.secret: printable ASCII; for 1.0 no blank. */
export function ntripSrvSecretOk(s, { noBlank }) {
	if (s.length > NTRIP_SRV_SECRET_MAX)
		return false;
	for (const ch of s) {
		const c = ch.codePointAt(0);
		if (c < 0x20 || c >= 0x7f || (noBlank && c === 0x20))
			return false;
	}
	return true;
}

export const validateNtripSrvPort = (v, t) => (ntripSrvPort(v) === null ? t('A port from 1 to 65535') : null);

export function validateNtripSrvHost(v, t) {
	const s = str(v).trim();
	return !s || nmeaOutHostOk(s) ? null : t('A host name or address only, like 192.168.1.20');
}

export const validateNtripSrvMount = (v, t) => (!str(v).trim() || ntripSrvMountOk(str(v)) ? null : t('Letters, digits, _ - . only, at most 64'));

/** The experimental outputs' connect args (Java from_args / caster_from_args). @param {(k: string) => any} get */
export function outExtraArgs(get) {
	const on = (k) => get(k) === true;
	const s = (k, d) => str(get(k) ?? d).trim();
	return {
		ntrip_srv_on: on('ntrip_srv_on'),
		ntrip_srv_host: s('ntrip_srv_host', ''),
		ntrip_srv_port: s('ntrip_srv_port', NTRIP_SRV_DEFAULT_PORT),
		ntrip_srv_mount: s('ntrip_srv_mount', ''),
		ntrip_srv_user: str(get('ntrip_srv_user') ?? ''),
		ntrip_srv_pass: str(get('ntrip_srv_pass') ?? ''),
		ntrip_srv_version: s('ntrip_srv_version', '2') === '1' ? '1' : '2',
		ntrip_srv_tls: on('ntrip_srv_tls'),
		caster_on: on('caster_on'),
		caster_port: s('caster_port', NTRIP_SRV_DEFAULT_PORT),
		caster_lan: on('caster_lan'),
		caster_mount: s('caster_mount', CASTER_DEFAULT_MOUNT),
		udp_out_on: on('udp_out_on'),
		udp_out_host: s('udp_out_host', UDP_OUT_DEFAULT_HOST),
		udp_out_port: s('udp_out_port', NMEA_OUT_DEFAULT_PORT),
		bt_out_on: on('bt_out_on'),
	};
}

/** The connect args of every output (Java nmea_out_rules.from_args; a bad port or host turns that switch off).
 *  `get` reads a stored setting (null when never stored: the defaults below apply as in Dart). */
export function outputArgs(get) {
	const on = (k) => get(k) === true;
	return {
		nmea_out_server: on('nmea_out_server'),
		nmea_out_lan: on('nmea_out_lan'),
		nmea_out_port: str(get('nmea_out_port') ?? NMEA_OUT_DEFAULT_PORT).trim(),
		nmea_out_client: on('nmea_out_client'),
		nmea_out_client_host: str(get('nmea_out_client_host') ?? '').trim(),
		nmea_out_client_port: str(get('nmea_out_client_port') ?? NMEA_OUT_DEFAULT_PORT).trim(),
		nmea_out_sentences: NMEA_OUT_KINDS.filter(([k]) => get(nmeaOutKindPref(k)) !== false).map(([k]) => k).join(','),
		...outExtraArgs(get),
	};
}

/** What the NTRIP server still needs before the service starts it (English words through t; empty = ready). */
export function ntripSrvMissing(a, t) {
	const v1 = a.ntrip_srv_version === '1';
	const host = str(a.ntrip_srv_host).trim();
	const pass = str(a.ntrip_srv_pass);
	const user = str(a.ntrip_srv_user);
	const out = [];
	if (!host || !nmeaOutHostOk(host))
		out.push(t('caster host'));
	if (ntripSrvPort(a.ntrip_srv_port ?? NTRIP_SRV_DEFAULT_PORT) === null)
		out.push(t('caster port'));
	if (!ntripSrvMountOk(str(a.ntrip_srv_mount)))
		out.push(t('mountpoint'));
	if (!pass || !ntripSrvSecretOk(pass, { noBlank: v1 }))
		out.push(t('password'));
	if (!v1 && !(ntripSrvSecretOk(user, { noBlank: false }) && !user.includes(':')))
		out.push(t('user'));
	return out;
}

const ID = (s) => s;

/** The session pushes RTCM out (NTRIP server or local caster), as Java out_extra.wanted. */
export function rtcmOutWanted(a, { allowed }) {
	if (!allowed)
		return false;
	const server = a.ntrip_srv_on === true && ntripSrvMissing(a, ID).length === 0;
	const caster = a.caster_on === true && nmeaOutPort(a.caster_port ?? NTRIP_SRV_DEFAULT_PORT) !== null;
	return server || caster;
}

/** The session sends NMEA over UDP or Bluetooth (Java out_udp_bt_rules.any()), only with its switch on. */
export function udpBtWanted(a, { allowed, sentences }) {
	if (!allowed || !sentences)
		return false;
	const h = str(a.udp_out_host).trim();
	const udp = a.udp_out_on === true && nmeaOutPort(a.udp_out_port ?? NMEA_OUT_DEFAULT_PORT) !== null && nmeaOutHostOk(h || UDP_OUT_DEFAULT_HOST);
	return udp || a.bt_out_on === true;
}

/** The session these connect args start sends NMEA out (Java nmea_out_rules.from_args / any()). */
export function nmeaOutWanted(a, { udpBt = false } = {}) {
	const hostOk = (v) => typeof v === 'string' && nmeaOutHostOk(v.trim());
	const known = new Set(NMEA_OUT_KINDS.map(([k]) => k));
	const s = a.nmea_out_sentences;
	const any = s === null || s === undefined || String(s).split(',').some((k) => known.has(k.trim().toUpperCase()));
	const server = a.nmea_out_server === true && nmeaOutPort(a.nmea_out_port ?? NMEA_OUT_DEFAULT_PORT) !== null;
	const client = a.nmea_out_client === true && nmeaOutPort(a.nmea_out_client_port ?? NMEA_OUT_DEFAULT_PORT) !== null && hostOk(a.nmea_out_client_host);
	return ((server || client) && any) || udpBtWanted(a, { allowed: udpBt, sentences: any });
}

/** An experimental feature may run (experimental-logic.js, the one registry: a confirmed feature always may). */
export const expAllowedOf = (masterOn, featureOn, id = 'out_udp_bt') => expAllowedOfReg(id, masterOn, featureOn);

const num = (v) => (isNum(v) ? String(Math.trunc(v)) : '-');
const obj = (s) => (s && typeof s === 'object' && !Array.isArray(s) ? s : {});

/** The service's NMEA output status as rows [label, value]; unknown = "-". */
export function outputStatusRows(s0, t) {
	const s = obj(s0);
	const server = typeof s.server === 'string' ? s.server : 'off';
	const client = typeof s.client === 'string' ? s.client : 'off';
	const rows = [];
	if (server === 'off')
		rows.push([t('TCP server'), t('Off')]);
	else {
		const where = s.lan === true ? t('this device and the network') : t('this device only');
		let st;
		if (server === 'listening')
			st = t('Listening on port {port} ({where})', { port: num(s.port), where });
		else if (server === 'port in use')
			st = t('Port {port} is in use by another app - trying again', { port: num(s.port) });
		else if (server === 'starting')
			st = t('Starting');
		else
			st = t('Could not listen on port {port} - trying again', { port: num(s.port) });
		rows.push([t('TCP server'), st]);
		rows.push([t('Apps connected'), num(s.clients)]);
		if (isNum(s.refused) && s.refused > 0)
			rows.push([t('Refused (8 connected)'), num(s.refused)]);
	}
	const cst = {
		off: () => t('Off'),
		connecting: () => t('Connecting to port {client_port}', { client_port: num(s.client_port) }),
		connected: () => t('Connected, port {client_port}', { client_port: num(s.client_port) }),
		retrying: () => t('Not connected - trying again every 5 s'),
	}[client];
	rows.push([t('TCP client'), cst ? cst() : '-']);
	if (server !== 'off' || client !== 'off') {
		rows.push([t('Sentences sent'), num(s.sentences)]);
		if (isNum(s.dropped_bytes) && s.dropped_bytes > 0)
			rows.push([t('Dropped for slow apps (bytes)'), num(s.dropped_bytes)]);
	}
	return rows;
}

/** The extras of the last fix sent to Android, as published. */
export function extrasRows(extras) {
	if (!extras || typeof extras !== 'object' || Array.isArray(extras))
		return [];
	return Object.entries(extras).filter(([k, v]) => !/^[0-9]+$/.test(k) && v !== null && v !== undefined).map(([k, v]) => [k, String(v)]);
}

/** The caster's answer code (Java ntrip_server_rules) as words. */
export function ntripSrvAnswerText(code, t) {
	const w = {
		ok: 'accepted',
		bad_password: 'the caster refused the password',
		mount_taken: 'the mountpoint is taken or not allowed',
		not_found: 'the caster does not know this mountpoint',
		no_answer: 'no answer from the caster',
		not_ntrip: 'the answer was not NTRIP',
		refused: 'the caster refused',
	};
	return typeof code === 'string' && Object.prototype.hasOwnProperty.call(w, code) ? t(w[code]) : '';
}

/** Rows [label, value] for the "extra" map of nmea_out_status; unknown = "-". */
export function outExtraStatusRows(extra, t) {
	const s = obj(extra);
	const st = (k) => (typeof s[k] === 'string' ? s[k] : 'off');
	const expOff = t('Experimental feature turned off - not started');
	const rows = [];

	const srv = st('server');
	const answer = ntripSrvAnswerText(s.server_answer, t);
	let v;
	if (srv === 'off')
		v = t('Off');
	else if (srv === 'exp_off')
		v = expOff;
	else if (srv === 'connecting')
		v = t('Connecting to the caster');
	else if (srv === 'sending')
		v = t('Sending corrections (NTRIP {v})', { v: s.server_version === 1 ? '1.0' : '2.0' });
	else if (srv === 'retrying')
		v = answer ? t('Not connected ({why}) - trying again in {s} s', { why: answer, s: num(s.server_retry_s) }) : t('Not connected - trying again in {s} s', { s: num(s.server_retry_s) });
	else
		v = '-';
	rows.push([t('NTRIP server'), v]);
	if (srv !== 'off' && srv !== 'exp_off') {
		rows.push([t('RTCM frames sent'), num(s.server_frames)]);
		if (isNum(s.server_dropped) && s.server_dropped > 0)
			rows.push([t('Frames dropped (caster too slow)'), num(s.server_dropped)]);
	}

	const caster = st('caster');
	const where = s.caster_lan === true ? t('this device and the network') : t('this device only');
	if (caster === 'off')
		v = t('Off');
	else if (caster === 'exp_off')
		v = expOff;
	else if (caster === 'starting')
		v = t('Starting');
	else if (caster === 'listening')
		v = t('Listening on port {port} ({where})', { port: num(s.caster_port), where });
	else if (caster === 'port in use')
		v = t('Port {port} is in use by another app - trying again', { port: num(s.caster_port) });
	else
		v = t('Could not listen on port {port} - trying again', { port: num(s.caster_port) });
	rows.push([t('Local caster'), v]);
	if (caster === 'listening') {
		rows.push([t('NTRIP clients connected'), num(s.caster_clients)]);
		if (isNum(s.caster_refused) && s.caster_refused > 0)
			rows.push([t('Clients refused'), num(s.caster_refused)]);
	}
	if ((srv !== 'off' && srv !== 'exp_off') || caster === 'listening')
		rows.push([t('RTCM from the receiver'), typeof s.rtcm_types === 'string' && s.rtcm_types ? s.rtcm_types : '-']);

	const udp = st('udp');
	const to = s.udp_where === 'device' ? t('this device') : (s.udp_where === 'broadcast' ? t('the local network (broadcast)') : t('the chosen host'));
	if (udp === 'off')
		v = t('Off');
	else if (udp === 'exp_off')
		v = expOff;
	else if (udp === 'starting')
		v = t('Starting');
	else if (udp === 'sending')
		v = t('Sending to {to}, port {port}', { to, port: num(s.udp_port) });
	else if (udp === 'retrying')
		v = t('Not sending - trying again every 5 s');
	else
		v = '-';
	rows.push([t('UDP output'), v]);
	if (udp === 'sending' && isNum(s.udp_dropped) && s.udp_dropped > 0)
		rows.push([t('UDP datagrams dropped'), num(s.udp_dropped)]);

	const bt = st('bt');
	if (bt === 'off')
		v = t('Off');
	else if (bt === 'exp_off')
		v = expOff;
	else if (bt === 'starting')
		v = t('Starting');
	else if (bt === 'listening')
		v = t('Waiting for devices ({n} connected)', { n: num(s.bt_clients) });
	else if (bt === 'retrying')
		v = t('Could not open the Bluetooth serial port - trying again');
	else
		v = '-';
	rows.push([t('Bluetooth output'), v]);
	return rows;
}
