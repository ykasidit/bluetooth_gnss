// Settings as a file, from a link and from a device manager (WP19, WP20; the port of lib/settings_file.dart and the
// pure parts of lib/settings_transfer.dart / settings_link.dart). Pure: which settings exist and the values each may
// take (settings-tables.js SETTING_SPECS, generated from the Dart table), the JSON file, the whole-or-nothing check,
// the managed configuration's check, the links that are loaded and what a file would change.
//
// Rules: a file or a managed configuration is taken whole or not at all (any unknown key, wrong type or value out of
// range refuses it, with the reasons); settings that only mean something on the phone that wrote them are never
// exported and refused on import; private settings are exported only when the person asks; an experimental switch is
// never turned on from a file (R12-D1).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { DEVICE_ONLY_SETTINGS, NO_SWITCH_SETTINGS, RISKY_SETTINGS, SECRET_SETTINGS, SETTING_SPECS } from './settings-tables.js';

export const SETTINGS_FILE_APP = 'Bluetooth GNSS';
export const SETTINGS_FILE_KIND = 'settings';
export const SETTINGS_FILE_VERSION = 1;
export const SETTINGS_FILE_MAX_BYTES = 1024 * 1024; // a file is a few KB; 50 profiles stay far below
export const SETTINGS_TEXT_MAX = 512; // a typed text (a host, a user, a credit)
export const SETTINGS_REASONS_MAX = 20; // reasons shown for a refused file
export const PROFILES_MAX = 50; // lib/ntrip_profiles.dart profilesMax
export const STORED_POINTS_MAX = 200; // lib/plot_logic.dart storedPointsMax
export const ACTIVE_KEY = 'ntrip_profile_active';
export const PROFILES_KEY = 'ntrip_profiles';
export const SETTINGS_URL_MAX = 2048;
export const SETTINGS_FETCH_MS = 20000;
export const SETTINGS_REDIRECTS_MAX = 3;
export const SETTING_SHOWN_MAX = 40; // characters of a value shown in the confirmation
export const CHANGES_SHOWN_MAX = 30; // lines of the confirmation's list of changes

const own = (o, k) => Object.prototype.hasOwnProperty.call(o, k);
const isObj = (v) => !!v && typeof v === 'object' && !Array.isArray(v);
const SECRET = new Set(SECRET_SETTINGS);
const DEVICE_ONLY = new Set(DEVICE_ONLY_SETTINGS);
export const NO_SWITCH = new Set(NO_SWITCH_SETTINGS);
export const RISKY = new Set(RISKY_SETTINGS.filter((k) => own(SETTING_SPECS, k)));

/** The confirmation's warning above risky changes (an English text for tr). */
export const RISKY_IMPORT_TEXT = 'Listed first: settings that change the position other apps get, send a DEMO replay as real, or open an output to other devices. Check them before you import.';

export const settingIsPrivate = (k) => SECRET.has(k);

/** A problem: { key, why (English template), args }. */
const problem = (key, why, args = {}) => ({ key, why, args });

/** "key: why" with the args filled in English (the Dart toString). */
export const problemText = (p) => `${p.key}: ${Object.entries(p.args).reduce((t, [k, v]) => t.split(`{${k}}`).join(String(v)), p.why)}`;

const nText = (d) => (Number.isInteger(d) ? String(d) : String(d));

const DECIMAL = /^[+-]?[0-9]+$/;
/** A caster or source port as the service reads it (Java ntrip_cfg.port_of, decimal 1..65535), or null. */
export function ntripPortOf(s) {
	const t = String(s).trim();
	const n = DECIMAL.test(t) ? parseInt(t, 10) : null;
	return n !== null && n >= 1 && n <= 65535 ? n : null;
}

/** Dart's double.tryParse after trim: decimal and exponent forms, NaN / Infinity (refused by the caller). */
function dartDouble(s) {
	const t = s.trim();
	if (/^[+-]?(NaN|Infinity)$/.test(t))
		return NaN;
	return /^[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?$/.test(t) ? Number(t) : null;
}

/** "lat,lon" with both in range. @param {string} v */
export function positionOk(v) {
	const p = v.split(',');
	if (p.length !== 2)
		return false;
	const la = dartDouble(p[0]);
	const lo = dartDouble(p[1]);
	return la !== null && lo !== null && Number.isFinite(la) && Number.isFinite(lo) && Math.abs(la) <= 90 && Math.abs(lo) <= 180;
}

function listOf(v) {
	try {
		const l = JSON.parse(v);
		return Array.isArray(l) ? l : null;
	} catch {
		return null;
	}
}

function profilesOk(v) {
	const l = listOf(v);
	if (!l || l.length > PROFILES_MAX || !l.every(isObj))
		return false;
	const ids = new Set();
	for (const e of l) {
		if (!Number.isInteger(e.id) || ids.has(e.id))
			return false; // parseProfiles would drop it
		ids.add(e.id);
	}
	return true;
}

function pointsOk(v) {
	const l = listOf(v);
	return !!l && l.length <= STORED_POINTS_MAX && l.every(isObj);
}

/** Why a value does not fit its setting, or null. @param {string} key */
export function settingValueError(key, v) {
	const s = own(SETTING_SPECS, key) ? SETTING_SPECS[key] : null;
	if (!s)
		return problem(key, DEVICE_ONLY.has(key) ? 'only for the phone that wrote it' : 'not a setting of this app');
	if (NO_SWITCH.has(key) && v !== false)
		return problem(key, 'has no switch in this app: only false is taken');
	const min = typeof s.min === 'number' ? s.min : -1e9;
	const max = typeof s.max === 'number' ? s.max : 1e9;
	switch (s.kind) {
	case 'boolean':
		return typeof v === 'boolean' ? null : problem(key, 'must be true or false');
	case 'intChoice':
	case 'choice': {
		const ok = s.kind === 'intChoice' ? Number.isInteger(v) : typeof v === 'string';
		return ok && s.choices.includes(v) ? null : problem(key, 'must be one of {choices}', { choices: s.choices.join(', ') });
	}
	case 'intRange':
		return Number.isInteger(v) && v >= min && v <= max ? null : problem(key, 'must be a whole number from {min} to {max}', { min: nText(min), max: nText(max) });
	case 'number': {
		const d = typeof v === 'string' ? dartDouble(v) : (typeof v === 'number' ? v : null);
		return d !== null && Number.isFinite(d) && d >= min && d <= max ? null : problem(key, 'must be a number from {min} to {max}', { min: nText(min), max: nText(max) });
	}
	case 'port':
		return typeof v === 'string' && ntripPortOf(v) !== null ? null : problem(key, 'must be a port from 1 to 65535');
	case 'text':
		// eslint-disable-next-line no-control-regex -- a control character is what the check refuses
		return typeof v === 'string' && v.length <= SETTINGS_TEXT_MAX && !/[\x00-\x1f\x7f]/.test(v) ? null : problem(key, 'must be text of at most {n} characters', { n: SETTINGS_TEXT_MAX });
	case 'position':
		return typeof v === 'string' && (v.trim() === '' || positionOk(v)) ? null : problem(key, 'must be latitude,longitude or empty');
	case 'profiles':
		return typeof v === 'string' && profilesOk(v) ? null : problem(key, 'must be a list of at most {n} corrections profiles', { n: PROFILES_MAX });
	case 'points':
		return typeof v === 'string' && pointsOk(v) ? null : problem(key, 'must be a list of at most {n} stored points', { n: STORED_POINTS_MAX });
	default:
		return problem(key, 'not a setting of this app');
	}
}

/** The settings file: every stored setting that travels; private ones only when `priv`. @param {(k: string) => any} get */
export function settingsExport(get, { priv, appVersion = '' }) {
	const out = {};
	for (const k of Object.keys(SETTING_SPECS).sort()) {
		if (!priv && settingIsPrivate(k))
			continue;
		if (NO_SWITCH.has(k))
			continue; // nothing on screen shows or changes it (R14-B1)
		if (!priv && k === ACTIVE_KEY)
			continue; // an id of the private list: alone it names nothing (R12-B2)
		const v = get(k);
		if (v === null || v === undefined || settingValueError(k, v) !== null)
			continue; // a value this version would refuse stays home
		out[k] = v;
	}
	const doc = { app: SETTINGS_FILE_APP, kind: SETTINGS_FILE_KIND, version: SETTINGS_FILE_VERSION };
	if (appVersion)
		doc.app_version = appVersion;
	doc.private_included = priv;
	doc.settings = out;
	return doc;
}

export const settingsExportText = (get, o) => JSON.stringify(settingsExport(get, o), null, 2);

/** A file read back: { values, refused, expLeftOut, ok, privateCount }. */
function read(values, refused, expLeftOut = []) {
	return { values, refused, expLeftOut, ok: refused.length === 0, privateCount: Object.keys(values).filter(settingIsPrivate).length };
}

const whole = (why) => read({}, [problem('file', why)]);

/** The values a file or a device manager sends, checked as a whole. @param {Record<string, any>} m */
export function settingsCheck(m) {
	const values = {};
	const refused = [];
	const expOut = [];
	for (const [k, v] of Object.entries(m)) {
		const why = settingValueError(k, v);
		if (why) {
			refused.push(why);
			continue;
		}
		if (k.startsWith('exp_') && v === true) {
			expOut.push(k); // only the person's own tick turns an experimental feature on; "off" is taken
			continue;
		}
		values[k] = SETTING_SPECS[k].kind === 'number' ? String(v).trim() : v; // fields store typed numbers as text
	}
	// the switch the person sees wins over the one the service reads (R14-B2)
	if (typeof values.use_ntrip === 'boolean' && own(values, 'disable_ntrip'))
		values.disable_ntrip = !values.use_ntrip;
	return refused.length ? read({}, refused.slice(0, SETTINGS_REASONS_MAX)) : read(values, [], expOut.sort());
}

/** A settings file's text. @param {string} text */
export function settingsImport(text) {
	if (text.length > SETTINGS_FILE_MAX_BYTES)
		return whole('larger than 1 MB');
	let doc;
	try {
		doc = JSON.parse(text);
	} catch {
		return whole('not a JSON file');
	}
	if (!isObj(doc) || doc.app !== SETTINGS_FILE_APP || doc.kind !== SETTINGS_FILE_KIND)
		return whole('not a settings file of this app');
	if (!Number.isInteger(doc.version) || doc.version < 1)
		return whole('not a settings file of this app');
	if (doc.version > SETTINGS_FILE_VERSION)
		return whole('made by a newer version of the app');
	if (!isObj(doc.settings))
		return whole('no settings in it');
	return settingsCheck(doc.settings);
}

// ---- Android managed configurations

const NOT_MANAGED = new Set(['stored_points', PROFILES_KEY, ACTIVE_KEY]);
/** Settings a device manager may set. */
export const MANAGED_KEYS = Object.keys(SETTING_SPECS).sort().filter((k) => !NOT_MANAGED.has(k) && !NO_SWITCH.has(k));
const MANAGED = new Set(MANAGED_KEYS);

/** A device manager's bundle as Java hands it over, checked whole like a file. */
export function managedCheck(bundle) {
	if (!isObj(bundle))
		return read({}, []);
	const refused = [];
	for (const k of Object.keys(bundle))
		if (!MANAGED.has(k))
			refused.push(problem(k, 'not offered to device managers'));
	if (refused.length)
		return read({}, refused.slice(0, SETTINGS_REASONS_MAX));
	return settingsCheck(bundle);
}

/** The trace line for a managed configuration: counts and key names only. */
export function managedLogText(r) {
	if (r.ok)
		return `settings: device manager set ${Object.keys(r.values).length} settings (${r.privateCount} private)`
			+ (r.expLeftOut.length ? `, ${r.expLeftOut.length} experimental switches left off` : '');
	return `settings: device manager configuration refused, ${r.refused.length} problems: ${r.refused.map((p) => (own(SETTING_SPECS, p.key) ? p.key : 'other')).join(', ')}`;
}

// ---- the settings file from a link (WP20)

const asciiTrim = (s) => s.replace(/^[ \t\r\n]+|[ \t\r\n]+$/g, '');

/** A link split as Dart's Uri would see it: { scheme, userInfo, host, port }, or null when it is not one. */
export function parseLink(t) {
	const m = /^([A-Za-z][A-Za-z0-9+.-]*):\/\/([^/?#]*)/.exec(t);
	if (!m)
		return null;
	const auth = m[2];
	const at = auth.lastIndexOf('@');
	const userInfo = at >= 0 ? auth.slice(0, at) : '';
	const hp = at >= 0 ? auth.slice(at + 1) : auth;
	let host = hp;
	let port = '';
	if (hp.startsWith('[')) {
		const e = hp.indexOf(']');
		if (e < 0)
			return null;
		host = hp.slice(0, e + 1);
		const rest = hp.slice(e + 1);
		if (rest && !rest.startsWith(':'))
			return null;
		port = rest.slice(1);
	} else if (hp.includes(':')) {
		host = hp.slice(0, hp.lastIndexOf(':'));
		port = hp.slice(hp.lastIndexOf(':') + 1);
	}
	if (port && !/^[0-9]+$/.test(port))
		return null;
	return { scheme: m[1].toLowerCase(), userInfo, host, port: port ? parseInt(port, 10) : null };
}

/** Why a link (typed, or where a redirect leads) is not followed, or null. */
export function settingsUrlRefusal(u) {
	if (u.scheme !== 'https')
		return 'Only https links are loaded.';
	if (u.userInfo)
		return 'A link with a name or password in it is not loaded.';
	return null;
}

/** Why a typed link is not loaded (an English text for tr), or null. @param {string} text */
export function settingsUrlError(text) {
	const t = asciiTrim(text);
	if (!t)
		return 'Enter a link.';
	if (t.length > SETTINGS_URL_MAX)
		return 'The link is too long.';
	// eslint-disable-next-line no-control-regex -- a control character or blank is what the check refuses
	if (/[\x00-\x20\x7f\u00a0\u3000]/.test(t))
		return 'Not a link: it has a space or a control character in it.';
	const u = parseLink(t);
	if (!u || !u.host || (u.port !== null && (u.port < 1 || u.port > 65535)))
		return 'Not a link.';
	return settingsUrlRefusal(u);
}

/** The link to load, or null when it is not one. */
export const settingsUrlOf = (text) => (settingsUrlError(text) === null ? asciiTrim(text) : null);

/** A fetch result's words for the person (an English template and args) by its kind. */
export function fetchFailText(kind, code) {
	switch (kind) {
	case 'timeout':
		return ['Not loaded: no answer within {s} s.', { s: SETTINGS_FETCH_MS / 1000 }];
	case 'tls':
		return ['Not loaded: the secure connection failed (certificate).', {}];
	case 'redirects':
		return ['Not loaded: too many redirects.', {}];
	case 'redirect to non-https':
		return ['Not loaded: the link leads on to a link that is not https.', {}];
	case 'http':
		return ['Not loaded: the server answered {code}.', { code }];
	case 'too big':
		return ['Not imported: the file is larger than 1 MB.', {}];
	case 'not utf-8':
		return ['Not loaded: the answer is not text.', {}];
	default:
		return ['Not loaded: the server could not be reached.', {}];
	}
}

/** A value as the confirmation shows it. */
export function settingShown(v) {
	if (v === null || v === undefined)
		return '-';
	const s = String(v);
	return s.length <= SETTING_SHOWN_MAX ? s : `${s.slice(0, SETTING_SHOWN_MAX)}...`;
}

/** What storing `r` would change against the stored values: [{ key, priv, now, then }], risky ones first (R12-B3),
 *  each group sorted. */
export function settingsChanges(r, get) {
	const all = Object.keys(r.values).sort();
	const keys = [...all.filter((k) => RISKY.has(k)), ...all.filter((k) => !RISKY.has(k))];
	const out = [];
	for (const k of keys) {
		const now = get(k);
		const then = r.values[k];
		if (now !== null && now !== undefined && String(now) === String(then))
			continue; // fields store typed numbers as text
		const p = settingIsPrivate(k);
		out.push({ key: k, priv: p, now: p ? '' : settingShown(now), then: p ? '' : settingShown(then) });
	}
	return out;
}

// ---- corrections profiles in a file (R12-B2; lib/ntrip_profiles.dart fromJson / prefsOfProfile)

const VERSIONS = ['auto', '1', '2'];
const GGA_SOURCES = ['receiver', 'fixed', 'phone'];
const GGA_INTERVALS = [1, 5, 10, 29];

function everyOf(v) {
	const n = Number.isInteger(v) ? v : (DECIMAL.test(String(v ?? '').trim()) ? parseInt(String(v).trim(), 10) : null);
	return n !== null && GGA_INTERVALS.includes(n) ? n : 29;
}

/** The flat ntrip_* prefs of profile `id` in a stored list, or {} when it has none. */
export function profileFlat(list, id) {
	const l = typeof list === 'string' ? listOf(list) : null;
	const j = l ? l.find((e) => isObj(e) && e.id === id) : null;
	if (!j)
		return {};
	const s = (k, d) => (typeof j[k] === 'string' ? j[k] : d);
	const b = (k, d) => (typeof j[k] === 'boolean' ? j[k] : d);
	return {
		ntrip_type: s('type', 'ntrip') === 'tcp' ? 'tcp' : 'ntrip',
		ntrip_host: s('host', '').trim(),
		ntrip_port: s('port', '2101').trim(),
		ntrip_tls: b('tls', false),
		ntrip_version: VERSIONS.includes(s('version', 'auto')) ? s('version', 'auto') : 'auto',
		ntrip_user: s('user', ''),
		ntrip_pass: s('pass', ''),
		ntrip_mountpoint: s('mount', ''),
		ntrip_gga: b('gga', true),
		ntrip_gga_src: GGA_SOURCES.includes(s('gga_src', 'receiver')) ? s('gga_src', 'receiver') : 'receiver',
		ntrip_gga_pos: s('gga_pos', ''),
		ntrip_gga_every: String(everyOf(j.gga_every)),
	};
}

/** What to store after a file's values so the active profile id, the list and the flat ntrip_* values still agree.
 *  `get` reads the values as stored after the file; `activeBefore` is the id before it. */
export function profileFixes(file, get, activeBefore) {
	if (!own(file, ACTIVE_KEY) && !own(file, PROFILES_KEY))
		return {};
	if (!own(file, PROFILES_KEY))
		return Number.isInteger(activeBefore) ? { [ACTIVE_KEY]: activeBefore } : {};
	const id = get(ACTIVE_KEY);
	if (!Number.isInteger(id))
		return {};
	const out = {};
	for (const [k, v] of Object.entries(profileFlat(get(PROFILES_KEY), id)))
		if (!own(file, k))
			out[k] = v;
	return out;
}

/** The switch pair kept in step after a store (main.dart migrateNtripSwitch). */
export function ntripSwitchFix(values) {
	if (typeof values.use_ntrip === 'boolean' && !own(values, 'disable_ntrip'))
		return { disable_ntrip: !values.use_ntrip };
	if (typeof values.disable_ntrip === 'boolean' && !own(values, 'use_ntrip'))
		return { use_ntrip: !values.disable_ntrip };
	return {};
}

// ---- the confirmation's words

export function importCountText(n, priv, t) {
	if (n !== 1)
		return t('{n} settings, {private} of them private. They replace the ones on this phone.', { n, private: priv });
	return priv === 1 ? t('1 setting, a private one. It replaces the one on this phone.') : t('1 setting, not a private one. It replaces the one on this phone.');
}

export const expLeftOutText = (n, t) => (n === 1
	? t('1 experimental switch in this file is not turned on: only you turn it on, in Settings > Experimental features.')
	: t('{n} experimental switches in this file are not turned on: only you turn them on, in Settings > Experimental features.', { n }));

export const privateChangedText = (n, t) => (n === 1
	? t('1 private setting (one of: caster logins and passwords, hosts, positions) would replace yours.')
	: t('{n} private settings (caster logins and passwords, hosts, positions) would replace yours.', { n }));

const two = (v) => String(v).padStart(2, '0');
/** The exported file's name at a local time. @param {Date} d */
export const settingsFileName = (d) => `bluetooth_gnss_settings_${d.getFullYear()}${two(d.getMonth() + 1)}${two(d.getDate())}-${two(d.getHours())}${two(d.getMinutes())}.json`;

/** UTF-8 bytes of a text (for the trace's byte count). @param {string} s */
export function utf8Len(s) {
	let n = 0;
	for (const ch of s) {
		const c = ch.codePointAt(0);
		n += c < 0x80 ? 1 : c < 0x800 ? 2 : c < 0x10000 ? 3 : 4;
	}
	return n;
}
