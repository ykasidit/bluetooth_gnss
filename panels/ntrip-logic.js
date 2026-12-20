// Corrections (NTRIP) for the web screen (batray_merge phase 4, WP-P1b): saved profiles, ntrip:// links, the
// caster's stream list, the corrections status lines. Pure: the port of lib/ntrip_profiles.dart, lib/ntrip_logic.dart
// and the corrections parts of lib/ui_logic.dart / lib/corrections_view.dart / lib/ntrip_settings.dart, with Dart's
// number and text parsing rules where the Java service reads the same values. Texts through trIn (the shell passes
// the language). The flat ntrip_* prefs are the ACTIVE profile (what the service and Tasker read); the list in
// `ntrip_profiles` (JSON) keeps every saved one, passwords included.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { trFromIn, trIn } from './i18n-logic.js';

export const PROFILES_KEY = 'ntrip_profiles';
export const ACTIVE_KEY = 'ntrip_profile_active';
export const TYPE_NTRIP = 'ntrip';
export const TYPE_TCP = 'tcp';
export const VERSIONS = Object.freeze(['auto', '1', '2']);
export const GGA_SOURCES = Object.freeze(['receiver', 'fixed', 'phone']);
export const GGA_INTERVALS = Object.freeze([1, 5, 10, 29]);
export const PROFILES_MAX = 50;
export const NAME_MAX = 40;
/** Markers on the stream map at most (a large caster lists a few thousand streams). */
export const STREAM_MAP_MAX = 3000;

/** Profile field -> the flat pref (and the service's connect arg) it mirrors. */
export const PROFILE_PREFS = Object.freeze({
	type: 'ntrip_type', host: 'ntrip_host', port: 'ntrip_port', tls: 'ntrip_tls', version: 'ntrip_version', user: 'ntrip_user',
	pass: 'ntrip_pass', mount: 'ntrip_mountpoint', gga: 'ntrip_gga', gga_src: 'ntrip_gga_src', gga_pos: 'ntrip_gga_pos',
	gga_every: 'ntrip_gga_every',
});

/** @param {string} lang */
export const versionLabels = (lang) => ({ auto: trIn(lang, 'Automatic (2.0, else 1.0)'), 1: 'NTRIP 1.0', 2: 'NTRIP 2.0' });
/** @param {string} lang */
export const ggaSourceLabels = (lang) => ({
	receiver: trIn(lang, "The receiver's position"), fixed: trIn(lang, 'A position I type'), phone: trIn(lang, "The phone's position"),
});

// ---- Dart's parsing, where it decides what the service gets

// Dart String.trim(): these code points (JS trim has no U+0085)
const WS = '\\t\\n\\v\\f\\r \\u0085\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff';
const TRIM = new RegExp(`^[${WS}]+|[${WS}]+$`, 'g');
const SPACES = new RegExp(`[${WS}]+`, 'g');
/** @param {string} s */
export const dartTrim = (s) => String(s).replace(TRIM, '');

/** Dart double.tryParse (whitespace around it ignored), or null. @param {any} s */
export function dartDouble(s) {
	const t = dartTrim(String(s));
	if (!/^[+-]?(?:NaN|Infinity|(?:\d+\.?\d*|\.\d+)(?:[eE][+-]?\d+)?)$/.test(t))
		return null;
	return Number(t);
}

/** Dart int.tryParse (decimal or 0x hex, whitespace ignored, 64-bit), or null. @param {any} s */
export function dartInt(s) {
	const t = dartTrim(String(s));
	const m = /^([+-]?)0[xX]([0-9a-fA-F]+)$/.exec(t);
	let n;
	if (m)
		n = (m[1] === '-' ? -1 : 1) * parseInt(m[2], 16);
	else if (/^[+-]?\d+$/.test(t))
		n = Number(t);
	else
		return null;
	return Number.isSafeInteger(n) || Math.abs(n) < 2 ** 63 ? n : null;
}

const DECIMAL = /^[+-]?[0-9]+$/;
/** A caster or source port as the service reads it (Java ntrip_cfg.port_of: Integer.parseInt, 1..65535), or null.
 *  Decimal digits only: int.tryParse alone takes "0x835" (R11-B1). @param {any} s */
export function ntripPortOf(s) {
	const t = dartTrim(String(s ?? ''));
	const n = DECIMAL.test(t) ? Number(t) : null;
	return n !== null && n >= 1 && n <= 65535 ? n : null;
}

// ---- profiles

/** A profile with every field (the Dart NtripProfile defaults); keys as its JSON. @param {Record<string, any>} [o] */
export function profile(o = {}) {
	return {
		id: o.id ?? 0, name: o.name ?? '', type: o.type ?? TYPE_NTRIP, host: o.host ?? '', port: o.port ?? '2101', tls: o.tls ?? false,
		version: o.version ?? 'auto', user: o.user ?? '', pass: o.pass ?? '', mount: o.mount ?? '', gga: o.gga ?? true,
		gga_src: o.gga_src ?? 'receiver', gga_pos: o.gga_pos ?? '', gga_every: o.gga_every ?? 29,
	};
}

/** @param {any} a @param {any} b */
export const sameProfile = (a, b) => JSON.stringify(profile(a)) === JSON.stringify(profile(b));

/** @param {string} n */
export function cutName(n) {
	const t = dartTrim(String(n)).replace(SPACES, ' ');
	return t.length > NAME_MAX ? t.slice(0, NAME_MAX) : t;
}

/** @param {any} v */
export function everyOf(v) {
	const n = Number.isInteger(v) ? v : dartInt(String(v ?? ''));
	return n !== null && GGA_INTERVALS.includes(n) ? n : 29;
}

/** Values from storage or another app: anything unknown falls back, never throws. @param {any} j */
export function profileFromJson(j) {
	if (!j || typeof j !== 'object' || Array.isArray(j))
		return null;
	if (!Number.isInteger(j.id))
		return null;
	const s = (k, d) => (typeof j[k] === 'string' ? j[k] : d);
	const b = (k, d) => (typeof j[k] === 'boolean' ? j[k] : d);
	return profile({
		id: j.id,
		name: cutName(s('name', '')),
		type: s('type', TYPE_NTRIP) === TYPE_TCP ? TYPE_TCP : TYPE_NTRIP,
		host: dartTrim(s('host', '')),
		port: dartTrim(s('port', '2101')),
		tls: b('tls', false),
		version: VERSIONS.includes(s('version', 'auto')) ? s('version', 'auto') : 'auto',
		user: s('user', ''),
		pass: s('pass', ''),
		mount: s('mount', ''),
		gga: b('gga', true),
		gga_src: GGA_SOURCES.includes(s('gga_src', 'receiver')) ? s('gga_src', 'receiver') : 'receiver',
		gga_pos: s('gga_pos', ''),
		gga_every: everyOf(j.gga_every),
	});
}

/** "lat,lon" with both in range, else null. @param {any} s @returns {[number, number]|null} */
export function posOf(s) {
	const p = String(s ?? '').split(',');
	if (p.length !== 2)
		return null;
	const lat = dartDouble(p[0]), lon = dartDouble(p[1]);
	if (lat === null || lon === null || !Number.isFinite(lat) || !Number.isFinite(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180)
		return null;
	return [lat, lon];
}

/** What the screen calls a profile: its name, else its host. @param {any} p @param {string} lang */
export function profileLabel(p, lang) {
	if (p.name)
		return p.name;
	if (!p.host)
		return trIn(lang, 'Caster {id}', { id: p.id });
	return p.type === TYPE_TCP ? `${p.host}:${p.port}` : (p.mount ? `${p.host} / ${p.mount}` : p.host);
}

/** Beside the active profile's name: which of the saved ones it is (R14-A8). @param {number} at 1-based, 0 = not saved
 *  @param {number} n @param {string} lang */
export function profileCountText(at, n, lang) {
	if (n < 2)
		return '';
	return at > 0 ? trIn(lang, '  ({i} of {n} saved)', { i: at, n }) : trIn(lang, '  ({n} saved)', { n });
}

/** A saved list from storage: bad entries skipped, ids unique, at most PROFILES_MAX. @param {any} json */
export function parseProfiles(json) {
	if (typeof json !== 'string' || json === '')
		return [];
	let v;
	try {
		v = JSON.parse(json);
	} catch {
		return [];
	}
	if (!Array.isArray(v))
		return [];
	const out = [];
	const ids = new Set();
	for (const e of v) {
		const p = profileFromJson(e);
		if (p && !ids.has(p.id)) {
			ids.add(p.id);
			out.push(p);
		}
		if (out.length >= PROFILES_MAX)
			break;
	}
	return out;
}

/** @param {any[]} l */
export const encodeProfiles = (l) => JSON.stringify(l.map((p) => profile(p)));
/** @param {any[]} l */
export const nextId = (l) => l.reduce((m, p) => (p.id > m ? p.id : m), 0) + 1;

const str = (v) => (v === null || v === undefined ? null : String(v));

/** The active profile as the flat prefs hold it. get(key) = the stored value or the app's default, else null.
 *  @param {(k: string) => any} get @param {{ id: number, name?: string }} o */
export function profileFromPrefs(get, { id, name = '' }) {
	const s = (k, d) => str(get(PROFILE_PREFS[k])) ?? d;
	const b = get(PROFILE_PREFS.tls), g = get(PROFILE_PREFS.gga);
	const port = dartTrim(s('port', '2101'));
	return profile({
		id, name,
		type: s('type', TYPE_NTRIP) === TYPE_TCP ? TYPE_TCP : TYPE_NTRIP,
		host: dartTrim(s('host', '')),
		port,
		tls: typeof b === 'boolean' ? b : port === '443',
		version: VERSIONS.includes(s('version', '1')) ? s('version', '1') : '1',
		user: s('user', ''),
		pass: s('pass', ''),
		mount: s('mount', ''),
		gga: typeof g === 'boolean' ? g : true,
		gga_src: GGA_SOURCES.includes(s('gga_src', 'receiver')) ? s('gga_src', 'receiver') : 'receiver',
		gga_pos: s('gga_pos', ''),
		gga_every: everyOf(get(PROFILE_PREFS.gga_every)),
	});
}

/** The flat prefs that make p the active profile. @param {any} p */
export function prefsOfProfile(p) {
	return {
		ntrip_type: p.type, ntrip_host: p.host, ntrip_port: p.port, ntrip_tls: p.tls, ntrip_version: p.version, ntrip_user: p.user,
		ntrip_pass: p.pass, ntrip_mountpoint: p.mount, ntrip_gga: p.gga, ntrip_gga_src: p.gga_src, ntrip_gga_pos: p.gga_pos,
		ntrip_gga_every: String(p.gga_every),
	};
}

/** The active profile: the flat prefs with its saved name. @param {(k: string) => any} get */
export function activeProfile(get) {
	const a = get(ACTIVE_KEY);
	const id = Number.isInteger(a) ? a : 0;
	const saved = parseProfiles(get(PROFILES_KEY));
	const hit = saved.find((x) => x.id === id);
	return profileFromPrefs(get, { id, name: hit ? hit.name : '' });
}

/** First start with profiles: the caster set up before becomes profile 1, unchanged (NTRIP 1.0 as it was sent, TLS
 *  only on 443, GGA from the receiver every 29 s). Null when profiles exist already. @param {(k: string) => any} get */
export function migrateProfiles(get) {
	if (get(PROFILES_KEY) !== null && get(PROFILES_KEY) !== undefined)
		return null;
	return { list: [profileFromPrefs(get, { id: 1 })], active: 1 };
}

/** What lib/main.dart migrateNtripSwitch writes once, or null: "Use RTK corrections" replaced the negative "Disable
 *  NTRIP" and is on only for someone who had a stream set and corrections not disabled; the service still reads
 *  disable_ntrip. @param {(k: string) => any} get */
export function ntripSwitchPlan(get) {
	if (get('use_ntrip') !== null && get('use_ntrip') !== undefined)
		return null;
	const disabled = get('disable_ntrip') === true;
	const mount = get('ntrip_mountpoint');
	const use = !disabled && (mount === null || mount === undefined ? '' : String(mount)) !== '';
	return { use_ntrip: use, disable_ntrip: !use };
}

/** What ensureProfiles writes on first start, or null (lib/ntrip_settings.dart): someone who had a stream set keeps
 *  NTRIP 1.0, which is what was sent before; a new setup starts on Automatic. @param {(k: string) => any} get */
export function ensurePlan(get) {
	const m = migrateProfiles(get);
	if (m === null)
		return null;
	const had = String(get('ntrip_mountpoint') ?? '') !== '';
	let first = m.list[0];
	if (get('ntrip_version') === null || get('ntrip_version') === undefined)
		first = { ...first, version: had ? '1' : 'auto' };
	return writePlan([first], first);
}

/** The prefs to store for a list with `active` as the active profile (flat prefs first, the list last). */
export function writePlan(list, active) {
	return { ...prefsOfProfile(active), [ACTIVE_KEY]: active.id, [PROFILES_KEY]: encodeProfiles(list) };
}

/** The typed position as the service reads it (Java ntrip_cfg.pos_of trims only up to U+0020, R11-B2). @param {string} typed */
function posArg(typed) {
	const pos = posOf(typed);
	return pos === null ? typed : `${pos[0]},${pos[1]}`;
}

/** The connect args the service reads for the active profile (Tasker overrides these). @param {(k: string) => any} get */
export function ntripArgs(get) {
	const p = profileFromPrefs(get, { id: 0 });
	return {
		ntrip_host: p.host, ntrip_port: p.port, ntrip_mountpoint: p.mount, ntrip_user: p.user, ntrip_pass: p.pass, ntrip_type: p.type,
		ntrip_tls: String(p.tls), ntrip_version: p.version, ntrip_gga: String(p.gga), ntrip_gga_src: p.gga_src,
		ntrip_gga_pos: posArg(p.gga_pos), ntrip_gga_every: String(p.gga_every),
	};
}

/** Set up enough to try: host and port, and a stream for a caster. @param {any} p */
export function profileReady(p) {
	if (dartTrim(p.host) === '' || ntripPortOf(p.port) === null)
		return false;
	return p.type === TYPE_TCP || dartTrim(p.mount) !== '';
}

export const replaceProfile = (l, p) => l.map((x) => (x.id === p.id ? p : x));

/** A copy named "NAME (copy)", or null when the list is full. */
export function copyProfile(l, p, lang) {
	if (l.length >= PROFILES_MAX)
		return null;
	const c = profile({ ...p, id: nextId(l), name: cutName(`${profileLabel(p, lang)} (copy)`) });
	return { list: [...l, c], profile: c };
}

export function addProfile(l, p) {
	if (l.length >= PROFILES_MAX)
		return null;
	const c = profile({ ...p, id: nextId(l) });
	return { list: [...l, c], profile: c };
}

/** The last profile is never deleted: the active one must exist. The list and the profile active afterwards, or null. */
export function deleteProfile(l, id, activeId) {
	if (l.length <= 1 || !l.some((p) => p.id === id))
		return null;
	const rest = l.filter((p) => p.id !== id);
	return { list: rest, active: rest.find((p) => p.id === activeId) || rest[0] };
}

/** The edits made in Settings (flat prefs) written into the active profile (lib/ntrip_settings.dart saveActive): the
 *  prefs to store. An active id the list does not have is added once and the id follows it (R12-B2).
 *  @param {(k: string) => any} get */
export function saveActivePlan(get) {
	const a = activeProfile(get);
	let l = parseProfiles(get(PROFILES_KEY));
	const out = {};
	if (l.some((x) => x.id === a.id)) {
		l = replaceProfile(l, a);
	} else {
		const added = addProfile(l, a);
		if (added) {
			l = added.list;
			out[ACTIVE_KEY] = added.profile.id;
		}
	}
	out[PROFILES_KEY] = encodeProfiles(l);
	return { prefs: out, list: l };
}

// ---- ntrip:// links (import from a QR code or a pasted link, export the same)

/** Dart Uri.encodeComponent: everything but A-Z a-z 0-9 - . _ ~ is escaped. @param {string} x */
export const encComponent = (x) => encodeURIComponent(x).replace(/[!'()*]/g, (c) => '%' + c.charCodeAt(0).toString(16).toUpperCase());

function decLoose(x) {
	try {
		return decodeURIComponent(x);
	} catch {
		return x;
	}
}

// what a host may hold (RFC 3986 reg-name); Dart's Uri refuses anything else
const REG_NAME = /^(?:[A-Za-z0-9\-._~!$&'()*+,;=]|%[0-9A-Fa-f]{2})*$/;

/** The parts of an authority URL as Dart's Uri sees them, or null when it would not parse. */
function uriParts(t) {
	const m = /^([a-zA-Z][a-zA-Z0-9+.-]*):\/\/([^/?#]*)([^?#]*)(?:\?([^#]*))?(?:#.*)?$/s.exec(t);
	if (!m)
		return null;
	const auth = m[2];
	const at = auth.lastIndexOf('@');
	const userInfo = at < 0 ? '' : auth.slice(0, at);
	const hp = at < 0 ? auth : auth.slice(at + 1);
	let host, portText = null;
	if (hp.startsWith('[')) {
		const close = hp.indexOf(']');
		if (close < 0)
			return null;
		host = hp.slice(1, close);
		if (!/^[0-9A-Fa-f:.]+$/.test(host))
			return null;
		const rest = hp.slice(close + 1);
		if (rest !== '') {
			if (!rest.startsWith(':'))
				return null;
			portText = rest.slice(1);
		}
	} else {
		const c = hp.indexOf(':');
		host = c < 0 ? hp : hp.slice(0, c);
		portText = c < 0 ? null : hp.slice(c + 1);
		if (!REG_NAME.test(host))
			return null;
		host = decLoose(host).toLowerCase(); // Dart's Uri keeps a reg-name host in lower case
	}
	if (portText !== null && !/^\d*$/.test(portText))
		return null;
	return { userInfo, host, path: m[3], query: m[4] ?? '' };
}

/** Dart Uri.queryParameters: '+' is a blank, escapes must be UTF-8 (throws otherwise), the last of a key wins. */
function queryParams(q) {
	const out = {};
	if (q === '')
		return out;
	for (const kv of q.split('&')) {
		if (kv === '')
			continue;
		const i = kv.indexOf('=');
		const k = decodeURIComponent((i < 0 ? kv : kv.slice(0, i)).replace(/\+/g, ' '));
		out[k] = decodeURIComponent((i < 0 ? '' : kv.slice(i + 1)).replace(/\+/g, ' '));
	}
	return out;
}

/** `ntrip://[user[:pass]@]host[:port][/mount]` (percent-encoding in user, pass and mount). Our own query keys, read
 *  by this app only: tls=1, version=1|2|auto, name=... `tcp://host:port` is a raw TCP corrections source. Null when
 *  it is not such a link. @param {any} s */
export function parseNtripUrl(s) {
	const t = dartTrim(String(s ?? ''));
	if (t.length > 2000)
		return null;
	const low = t.toLowerCase();
	const tcp = low.startsWith('tcp://');
	if (!tcp && !low.startsWith('ntrip://'))
		return null;
	const u = uriParts(t);
	if (u === null || u.host === '')
		return null;
	const ui = u.userInfo;
	const colon = ui.indexOf(':');
	const user = decLoose(colon < 0 ? ui : ui.slice(0, colon));
	const pass = colon < 0 ? '' : decLoose(ui.slice(colon + 1));
	// read from the text: Uri drops ":0" as the default port of an unknown scheme
	const typed = /^[a-zA-Z]+:\/\/(?:[^@/?#]*@)?(?:\[[^\]]*\]|[^:/?#]*)(?::(\d*))?/.exec(t);
	const tp = typed ? typed[1] : undefined;
	const port = tp === undefined ? (tcp ? 0 : 2101) : (tp === '' ? 0 : Number(tp));
	if (!(port >= 1 && port <= 65535))
		return null;
	let q, mount;
	try {
		q = queryParams(u.query);
		mount = u.path.split('/').filter((x) => x !== '').map((x) => decodeURIComponent(x)).join('/');
	} catch {
		return null; // an escape that is not UTF-8 (%FF): Dart throws a FormatException
	}
	if (tcp && mount !== '')
		return null;
	const v = q.version;
	const tls = q.tls;
	return profile({
		id: 0,
		name: cutName(q.name ?? ''),
		type: tcp ? TYPE_TCP : TYPE_NTRIP,
		host: u.host,
		port: String(port),
		// 443 means TLS unless the link says no (R11-A4)
		tls: tls === '1' || tls === 'true' || (port === 443 && tls !== '0' && tls !== 'false'),
		version: VERSIONS.includes(v) ? v : 'auto',
		user: tcp ? '' : user,
		pass: tcp ? '' : pass,
		mount,
	});
}

/** The link for p; the password only when the person confirmed it (withPassword). @param {any} p */
export function ntripUrlOf(p, withPassword = false) {
	const host = p.host.includes(':') && !p.host.startsWith('[') ? `[${p.host}]` : p.host;
	// tls=0 only where the reader would otherwise take TLS from the port
	const tls = p.tls ? 'tls=1' : (dartTrim(p.port) === '443' ? 'tls=0' : null);
	if (p.type === TYPE_TCP) {
		const q = [tls, p.name ? 'name=' + encComponent(p.name) : null].filter((x) => x !== null);
		return `tcp://${host}:${p.port}${q.length ? '?' + q.join('&') : ''}`;
	}
	const cred = p.user === '' ? '' : (withPassword && p.pass !== '' ? `${encComponent(p.user)}:${encComponent(p.pass)}@` : `${encComponent(p.user)}@`);
	const q = [tls, p.version !== 'auto' ? 'version=' + p.version : null, p.name ? 'name=' + encComponent(p.name) : null].filter((x) => x !== null);
	const mount = p.mount.split('/').map(encComponent).join('/');
	return `ntrip://${cred}${host}:${p.port}/${mount}${q.length ? '?' + q.join('&') : ''}`;
}

/** The lines of the import question (the password only as "included"). @param {any} x @param {string} lang */
export function importLines(x, lang) {
	const t = (en, a) => trIn(lang, en, a);
	return [
		x.name ? t('Name: {name}', { name: x.name }) : null,
		`${x.type === TYPE_TCP ? t('TCP stream') : t('Caster')}: ${x.host}:${x.port}${x.tls ? ' (TLS)' : ''}`,
		x.type === TYPE_NTRIP ? t('Stream: {mount}', { mount: x.mount === '' ? t('(choose later)') : x.mount }) : null,
		x.user ? t('User: {user}', { user: x.user }) : null,
		x.pass ? t('Password: included') : null,
		'',
		t('It becomes the active profile. Only add links from people you trust.'),
	].filter((l) => l !== null);
}

// ---- the stream list (a caster's sourcetable)

/** @param {number} lat1 @param {number} lon1 @param {number} lat2 @param {number} lon2 */
export function distanceKm(lat1, lon1, lat2, lon2) {
	const p = 0.017453292519943295;
	const a = 0.5 - Math.cos((lat2 - lat1) * p) / 2 + Math.cos(lat1 * p) * Math.cos(lat2 * p) * (1 - Math.cos((lon2 - lon1) * p)) / 2;
	return 12742 * Math.asin(Math.sqrt(Math.min(1, Math.max(0, a))));
}

function coord(s, lim) {
	const v = dartDouble(s);
	return v !== null && Number.isFinite(v) && Math.abs(v) <= lim ? v : null;
}

const byName = (a, b) => {
	const x = a.mount.toLowerCase(), y = b.mount.toLowerCase();
	return x < y ? -1 : x > y ? 1 : 0;
};

/** The streams in a sourcetable (https://software.rtcm-ntrip.org/wiki/STR): STR rows with at least the 10 fields read;
 *  other rows (CAS, NET, short or garbled) are skipped. Distance is set whenever ref is known; nearestFirst sorts by
 *  it (streams without a position last), else by mountpoint. @param {any} rows @param {[number, number]|null} [ref] */
export function parseStreamRows(rows, ref = null, nearestFirst = true) {
	const out = [];
	for (const r of Array.isArray(rows) ? rows : []) {
		const s = dartTrim(r === null || r === undefined ? '' : String(r));
		if (!s.startsWith('STR;'))
			continue;
		const f = s.slice(4).split(';');
		if (f.length < 10 || dartTrim(f[0]) === '')
			continue;
		const lat = coord(f[8], 90), lon = coord(f[9], 180);
		const km = ref && lat !== null && lon !== null ? distanceKm(ref[0], ref[1], lat, lon) : null;
		out.push({ mount: dartTrim(f[0]), ident: dartTrim(f[1]), format: dartTrim(f[2]), details: dartTrim(f[3]), systems: dartTrim(f[5]),
			network: dartTrim(f[6]), country: dartTrim(f[7]), lat, lon, km });
	}
	if (nearestFirst && ref) {
		out.sort((a, b) => {
			if (a.km === null || b.km === null)
				return a.km === null && b.km === null ? byName(a, b) : (a.km === null ? 1 : -1);
			return a.km - b.km || byName(a, b);
		});
	} else {
		out.sort(byName);
	}
	return out;
}

/** Every word of query must be in the stream's name, place, format, systems, network or country. */
export function filterStreams(rows, query) {
	const words = String(query ?? '').toLowerCase().split(/\s+/).filter((w) => w !== '');
	if (!words.length)
		return rows;
	return rows.filter((r) => {
		const all = `${r.mount} ${r.ident} ${r.format} ${r.details} ${r.systems} ${r.network} ${r.country}`.toLowerCase();
		return words.every((w) => all.includes(w));
	});
}

/** A distance to a station: km, or miles when a feet unit is chosen. @param {number} km */
export function kmText(km, miles = false) {
	const v = miles ? km / 1.609344 : km;
	return `${v < 10 ? v.toFixed(1) : Math.round(v)} ${miles ? 'mi' : 'km'}`;
}

/** Whether a length unit setting is a feet one (lib/coord_format.dart isFeetUnit(lenUnitOf)). @param {any} u */
export const isFeetUnit = (u) => u === 'feet' || u === 'ft_in' || u === 'us_ft';

/** One stream's second line: place, format, systems, country, distance (each only when known). */
export function streamDetail(r, miles = false) {
	return [r.ident, r.format, r.systems, r.country, r.km !== null ? kmText(r.km, miles) : ''].filter((x) => x !== '').join(' · ');
}

/** A stream with a usable position: casters write 0.00 / 0.00 when they give none. */
export function streamPlaced(r) {
	const la = r.lat, lo = r.lon;
	return la !== null && lo !== null && !(la === 0 && lo === 0) && Math.abs(la) <= 90 && Math.abs(lo) <= 180;
}

export const placedStreams = (rows) => rows.filter(streamPlaced).slice(0, STREAM_MAP_MAX);

/** The first view [south, west, north, east]: around the position and its `near` nearest streams when the position is
 *  known, else around every placed stream; null when nothing can be placed. */
export function streamBounds(placed, ref, near = 5) {
	const pts = [];
	if (ref) {
		pts.push(ref);
		const byKm = [...placed].sort((a, b) => distanceKm(ref[0], ref[1], a.lat, a.lon) - distanceKm(ref[0], ref[1], b.lat, b.lon));
		for (const r of byKm.slice(0, near))
			pts.push([r.lat, r.lon]);
	} else {
		for (const r of placed)
			pts.push([r.lat, r.lon]);
	}
	if (!pts.length)
		return null;
	let s = 90, w = 180, n = -90, e = -180;
	for (const [la, lo] of pts) {
		s = Math.min(s, la);
		n = Math.max(n, la);
		w = Math.min(w, lo);
		e = Math.max(e, lo);
	}
	return [s, w, n, e];
}

/** Where the distance column is from: this session's receiver position, else the reference position. */
export const streamRef = (receiver, refLatLon) => receiver || posOf(String(refLatLon ?? ''));

/** The test result line for a stream list answer (lib/settings_screen.dart). @param {any} payload @param {any} err
 *  @param {number|null} streams the parsed STR rows, null when the list was empty @param {string} lang */
export function listResultText(payloadLen, err, streams, lang) {
	if (payloadLen === 0) {
		const why = typeof err === 'string' && err !== '' ? trFromIn(lang, err) : trIn(lang, 'the caster sent no stream list');
		return trIn(lang, 'Could not get the stream list: {why}', { why });
	}
	return streams === 0 ? trIn(lang, 'The caster answered but lists no streams') : trIn(lang, 'OK, the caster lists {rows} streams', { rows: streams });
}

/** What the Test / Choose stream button does before asking (lib/settings_screen.dart _listStreams): null = ask, else
 *  the result text to show. @param {Record<string, any>} args ntripArgs @param {string} lang */
export function listRefusal(args, lang) {
	if (args.ntrip_type === TYPE_TCP)
		return trIn(lang, 'A TCP stream has no stream list: connect to try it');
	if (!args.ntrip_host || !args.ntrip_port)
		return trIn(lang, 'Enter the caster host and port first');
	return null;
}

// ---- the corrections status

/** @param {number} b */
export function bytesText(b) {
	if (b < 1024)
		return `${b} B`;
	if (b < 1024 * 1024)
		return `${(b / 1024).toFixed(1)} KB`;
	return `${(b / 1024 / 1024).toFixed(1)} MB`;
}

/** lib/recording_logic.dart sizeText. @param {number} bytes */
export function sizeText(bytes) {
	if (bytes < 1000)
		return `${bytes} B`;
	if (bytes < 10000)
		return `${(bytes / 1000).toFixed(1)} kB`;
	if (bytes < 1000000)
		return `${Math.round(bytes / 1000)} kB`;
	if (bytes < 1000000000)
		return `${(bytes / 1000000).toFixed(1)} MB`;
	return `${(bytes / 1000000000).toFixed(2)} GB`;
}

/** @param {number} s whole seconds */
export function durationText(s) {
	if (s < 60)
		return `${s} s`;
	if (s < 3600)
		return `${Math.trunc(s / 60)} min ${s % 60} s`;
	return `${Math.trunc(s / 3600)} h ${Math.trunc((s % 3600) / 60)} min`;
}

const MSM_SYS = { 107: 'GPS', 108: 'GLONASS', 109: 'Galileo', 110: 'SBAS', 111: 'QZSS', 112: 'BeiDou', 113: 'NavIC' };
const RTCM_NAMES = {
	1001: 'GPS L1 RTK', 1002: 'GPS L1 RTK', 1003: 'GPS L1/L2 RTK', 1004: 'GPS L1/L2 RTK', 1005: 'Station position',
	1006: 'Station position + height', 1007: 'Antenna', 1008: 'Antenna + serial', 1009: 'GLONASS L1 RTK', 1010: 'GLONASS L1 RTK',
	1011: 'GLONASS L1/L2 RTK', 1012: 'GLONASS L1/L2 RTK', 1013: 'System parameters', 1019: 'GPS ephemeris', 1020: 'GLONASS ephemeris',
	1033: 'Receiver and antenna', 1041: 'NavIC ephemeris', 1042: 'BeiDou ephemeris', 1044: 'QZSS ephemeris', 1045: 'Galileo F/NAV ephemeris',
	1046: 'Galileo I/NAV ephemeris', 1230: 'GLONASS biases',
};

/** Short names of the common RTCM 3 messages (RTCM 10403.3 message list). @param {number} t */
export function rtcmName(t) {
	if (t >= 1071 && t <= 1137) {
		const s = MSM_SYS[Math.trunc(t / 10)];
		if (s)
			return `${s} MSM${t % 10}`;
	}
	if (Object.prototype.hasOwnProperty.call(RTCM_NAMES, t))
		return RTCM_NAMES[t];
	return t >= 4001 && t <= 4095 ? 'Proprietary' : '';
}

/** "1005 Station position x12" per type, by type number; maxTypes lines at most. @param {any} types */
export function rtcmTypeLines(types, maxTypes = 40) {
	if (!types || typeof types !== 'object' || Array.isArray(types))
		return [];
	const e = [];
	for (const [k, n] of Object.entries(types)) {
		const t = dartInt(k);
		if (t !== null && Number.isInteger(n))
			e.push([t, n]);
	}
	e.sort((a, b) => a[0] - b[0]);
	return e.slice(0, maxTypes).map(([t, n]) => `${t}${rtcmName(t) === '' ? '' : ' ' + rtcmName(t)} x${n}`);
}

const intOf = (v) => (Number.isInteger(v) ? v : typeof v === 'number' && Number.isFinite(v) ? Math.round(v) : null);

/** The status block's corrections line, or null when there is nothing to say: corrections off, or connected with
 *  data arriving. @param {{ on: boolean, ready: boolean, connected: boolean, status?: Record<string, any> }} o
 *  @param {string} lang */
export function correctionsLine({ on, ready, connected, status = {} }, lang) {
	if (!on)
		return null;
	if (!ready)
		return trIn(lang, 'Corrections: not set up - choose a caster and stream in Settings');
	const reason = status.reason;
	if (connected) {
		const last = intOf(status.last_data_s);
		if (last !== null && last >= 10)
			return trIn(lang, 'Corrections: connected, no data for {durationText}', { durationText: durationText(last) });
		return null;
	}
	if (typeof reason === 'string' && reason !== '')
		return trIn(lang, 'Corrections: not connected - {reason}', { reason: trFromIn(lang, reason) });
	return trIn(lang, 'Corrections: not connected yet');
}

/** The corrections source the running session uses, as ntrip_status says it; null when the service did not say. */
export function sessionSource(s) {
	const on = s && s.session_on;
	if (typeof on !== 'boolean')
		return null;
	if (!on || typeof s.host !== 'string' || !Number.isInteger(s.port))
		return { on: false, type: TYPE_NTRIP, host: '', port: -1, mount: '', tls: false };
	return { on: true, type: s.type === TYPE_TCP ? TYPE_TCP : TYPE_NTRIP, host: s.host, port: s.port, mount: typeof s.mount === 'string' ? s.mount : '', tls: s.tls === true };
}

/** The settings no longer describe what the session streams: changed after it started (read once, at the start), or
 *  it was started with other values (Tasker). @param {any} s sessionSource @param {{ on: boolean, type: string,
 *  host: string, port: string, mount: string, tls: boolean }} o */
export function sourceDiffers(s, { on, type, host, port, mount, tls }) {
	if (s.on !== on)
		return true;
	if (!on)
		return false;
	return s.type !== type || s.host !== dartTrim(host) || s.port !== ntripPortOf(port) || s.tls !== tls || (type !== TYPE_TCP && s.mount !== dartTrim(mount));
}

/** The session takes its corrections from a USB serial radio (WP16). */
export const radioSession = (s) => !!s && s.corr_source === 'usb_radio';

/** The corrections State row (lib/ui_logic.dart ntripLine): the service's word first. */
export function ntripLine({ configured, enabled, connected, packets }, lang) {
	if (connected)
		return packets > 0 ? trIn(lang, 'Connected, {packets} packets received', { packets }) : trIn(lang, 'Connected, waiting for data');
	if (!enabled)
		return trIn(lang, 'Off');
	if (!configured)
		return trIn(lang, 'Not set up');
	return trIn(lang, 'Not connected');
}

/** The detail rows of the Corrections section: label and value, unknown as "-". */
export function correctionsRows(s, connected, lang) {
	const bytes = intOf(s.bytes), rate = intOf(s.rate_bps), up = intOf(s.up_s), last = intOf(s.last_data_s);
	return [
		[trIn(lang, 'Received'), bytes === null ? '-' : bytesText(bytes)],
		[trIn(lang, 'Rate'), connected && rate !== null ? `${rate} B/s` : '-'],
		[trIn(lang, 'Connected for'), connected && up !== null ? durationText(up) : '-'],
		[trIn(lang, 'Last data'), last === null ? '-' : trIn(lang, '{dur} ago', { dur: durationText(last) })],
	];
}

/** The session rows WP14 adds: the phone position's state, the caster kept over a lost receiver link, the wait between
 *  tries, and the file. */
export function correctionsLinkRows(s, connected, lang) {
	const out = [];
	if (typeof s.gga_reason === 'string' && s.gga_reason !== '')
		out.push([trIn(lang, 'Position to the caster'), trFromIn(lang, s.gga_reason)]);
	if (Number.isInteger(s.kept_away_s)) {
		out.push([trIn(lang, 'Receiver link'), trIn(lang, 'lost {dur} ago; caster kept up to 10 min', { dur: durationText(s.kept_away_s) })]);
		if (Number.isInteger(s.dropped_away_bytes) && s.dropped_away_bytes > 0)
			out.push([trIn(lang, 'Not sent meanwhile'), sizeText(s.dropped_away_bytes)]); // "2.5 MB", not a raw byte count (R13-A10)
	}
	if (!connected && Number.isInteger(s.retry_s) && s.retry_s > 0)
		out.push([trIn(lang, 'Next try'), trIn(lang, '{dur} after the last one', { dur: durationText(s.retry_s) })]);
	if (s.rec_rtcm === true)
		out.push([trIn(lang, 'Saved to a file'), trIn(lang, 'Yes, with the recording')]);
	return out;
}

/** The status block's line as lib/corrections_view.dart CorrectionsStatusLine decides it: the running session's switch
 *  when the service says it (the settings may have changed since); a session without corrections is "off" to the
 *  service also when they are switched on but not set up - that the settings still say (R5-B).
 *  @param {(k: string) => any} get @param {Record<string, any>} status @param {boolean} connected @param {string} lang */
export function statusLineOf(get, status, connected, lang) {
	const prefOn = get('use_ntrip') === true && get('disable_ntrip') !== true;
	const prefReady = profileReady(activeProfile(get));
	const sess = sessionSource(status);
	const radio = radioSession(status);
	const on = radio || (sess === null ? prefOn : (sess.on || (prefOn && !prefReady)));
	const ready = radio || (sess !== null && sess.on ? true : prefReady);
	return correctionsLine({ on, ready, connected, status }, lang);
}

/** The Corrections section's head rows (lib/connect_screen_connected.dart CorrectionsSection): [label, value] rows and
 *  whether the settings differ from the session's. radioName: the USB radio's label ('' unknown).
 *  @param {(k: string) => any} get */
export function sectionHead(get, status, connected, packets, lang, radioName = '') {
	const t = (en, a) => trIn(lang, en, a);
	if (radioSession(status))
		return { differ: false, rows: [
			[t('State'), ntripLine({ configured: true, enabled: true, connected, packets }, lang)],
			[t('Source'), radioName === '' ? t('USB serial radio') : t('USB serial radio: {name}', { name: radioName })],
			[t('Correction packets received'), String(packets)],
		] };
	const g = (k) => String(get(k) ?? '');
	const prof = activeProfile(get);
	const enabled = get('disable_ntrip') !== true;
	const sess = sessionSource(status);
	const differ = sess !== null && sourceDiffers(sess, { on: enabled && profileReady(prof), type: prof.type, host: prof.host, port: prof.port, mount: prof.mount, tls: prof.tls });
	const tcp = differ ? sess.type === TYPE_TCP : prof.type === TYPE_TCP;
	const configured = differ ? sess.on : profileReady(prof);
	const host = differ ? (sess.on ? `${sess.host}:${sess.port}${sess.tls ? ' (TLS)' : ''}` : '-') : (g('ntrip_host') === '' ? '-' : `${g('ntrip_host')}:${g('ntrip_port')}${prof.tls ? ' (TLS)' : ''}`);
	const mount = differ ? sess.mount : g('ntrip_mountpoint');
	const rows = [[t('State'), ntripLine({ configured, enabled: differ ? sess.on : enabled, connected, packets }, lang)]];
	if (!differ)
		rows.push([t('Profile'), profileLabel(prof, lang)]);
	rows.push([tcp ? t('Source (TCP)') : t('Caster'), host]);
	if (!tcp)
		rows.push([t('Stream'), mount === '' ? t('None') : mount]);
	rows.push([t('Correction packets received'), String(packets)]);
	return { differ, rows };
}

/** The USB serial radio's name for the Corrections section (lib/usb_radio_logic.dart radioLabel), '' when none is
 *  chosen. @param {(k: string) => any} get */
export function radioLabel(get, lang) {
	const s = (k) => dartTrim(String(get(k) ?? ''));
	if (s('usb_radio_name') === '' && s('usb_radio_vid') === '')
		return '';
	const p = s('usb_radio_product');
	return p !== '' ? p : trIn(lang, 'USB radio');
}
