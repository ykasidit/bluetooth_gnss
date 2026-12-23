// The app's screen in a browser, fed by a live share (clearevo.com/btgnss/), the pure part: what a shared view state
// means for the page's calls to Java. The viewer shows this same page (index.html) in a frame; viewer-bridge.js stands
// where the Java shell stands in the app and answers from here. No DOM, clock or network (the gate checks).
// The shared state is share_logic.java view_for_share: the view state's shown parts and "x" (the link, the receiver's
// name, units, alarms, what the session does to the position).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { speedUnitOf } from './trip-logic.js';

export const VIEW_TRACK_MAX = 3600; // track-copy.js TRACK_MAX
const LINKS = new Set(['connected', 'connecting', 'reconnecting', 'idle']);
const LOOK = ['len_unit', 'coord_format', 'time_ref', 'app_theme'];
const ADDR = 'shared'; // the one "paired receiver" the page finds: its name is the shared one

const obj = (v) => (v && typeof v === 'object' && !Array.isArray(v) ? v : {});
const text = (v, max = 80) => (typeof v === 'string' ? v.slice(0, max) : '');

export function viewerState() {
	return { view: null, link: 'idle', x: /** @type {any} */ ({}), prefs: /** @type {Record<string, any>} */ ({}), track: /** @type {any[]} */ ([]), n: 0 };
}

/** The settings the page reads, as the phone has them. @param {any} x */
function prefsOf(x) {
	const look = obj(x.look), out = /** @type {Record<string, any>} */ ({});
	for (const k of LOOK)
		if (typeof look[k] === 'string')
			out[k] = text(look[k]);
	out.speed_unit = speedUnitOf(look.speed_unit, look.country); // "Automatic" is by the phone's region, not the viewer's
	out.source = x.source === 'demo' ? 'demo' : 'bt';
	out.demo_mock = x.demo === 'sent';
	out.target_bdaddr = ADDR;
	return out;
}

const isRow = (r) => Array.isArray(r) && Number.isFinite(r[0]) && Number.isFinite(r[1]) && Number.isFinite(r[2]);

/** One shared state taken. Returns the messages the page gets for it ([] = not a view state). @param {any} S @param {any} v */
export function viewerTake(S, v) {
	if (!v || typeof v !== 'object' || v.view_v !== 1)
		return [];
	const x = obj(v.x), out = [];
	S.view = v;
	S.x = x;
	S.link = LINKS.has(x.link) ? x.link : 'idle';
	for (const [k, val] of Object.entries(prefsOf(x)))
		if (S.prefs[k] !== val) {
			S.prefs[k] = val;
			out.push({ k: 'event', channel: 'settings', data: { key: k, value: val } });
		}
	const t = obj(v.track);
	const last = isRow(t.last) ? t.last : null;
	const newest = S.track.length ? S.track[S.track.length - 1][2] : -Infinity;
	const n = Number.isInteger(t.n) ? t.n : 0, before = S.n;
	S.n = n;
	if (n === 0)
		S.track = [];
	else if (last && (last[2] < newest || n < before))
		S.track = [last]; // a new session, or the receiver's time went back
	else if (last && last[2] > newest)
		S.track = S.track.concat([last]).slice(-VIEW_TRACK_MAX);
	out.push({ k: 'view', view: v, link: S.link });
	return out;
}

/** The path driven before this viewer opened (sent now and then): with the newer points already seen after it. */
export function viewerTrack(S, rows) {
	if (!Array.isArray(rows))
		return [];
	const r = rows.filter(isRow);
	const newest = r.length ? r[r.length - 1][2] : -Infinity;
	S.track = r.concat(S.track.filter((p) => p[2] > newest)).slice(-VIEW_TRACK_MAX);
	return [{ k: 'track' }];
}

/** Java's answer to a page's call, from the shared state: { ok, value } or { ok: false, code }. Nothing the phone does
 *  can be changed from here: a call that acts on the phone is refused. @param {any} S @param {string} method @param {any} args */
export function viewerAnswer(S, method, args) {
	const x = S.x;
	const is = (l) => ({ ok: true, value: S.link === l });
	switch (method) {
		case 'prefs_all': return { ok: true, value: { ...S.prefs } };
		case 'prefs_set': { // this viewer's own choice (the base map); the phone's settings are not touched
			const a = obj(args);
			if (typeof a.key !== 'string')
				return { ok: false, code: 'bad_pref' };
			if (a.value === null || a.value === undefined)
				delete S.prefs[a.key];
			else
				S.prefs[a.key] = a.value;
			return { ok: true, value: true };
		}
		case 'is_bt_connected': return is('connected');
		case 'is_conn_thread_alive': return is('connecting');
		case 'is_auto_reconnecting': return is('reconnecting');
		case 'session_info': return { ok: true, value: { recording: x.recording === true, rec_paused: false, rec_files: [], mock: obj(x.mock),
			source: text(x.source), reconnect_secs: Number.isInteger(x.reconnect_secs) ? x.reconnect_secs : 15 } };
		case 'demo_session': return { ok: true, value: x.demo === 'sent' ? 'sent' : '' };
		case 'alarm_status': return { ok: true, value: { active: Array.isArray(x.alarms) ? x.alarms : [], silenced: x.silenced === true } };
		case 'get_bd_map': return { ok: true, value: { [ADDR]: text(x.name) } };
		case 'view_track': return { ok: true, value: { rows: S.track } };
		case 'share_status': return { ok: true, value: { state: 'off' } };
		case 'ntrip_status': return { ok: true, value: {} };
		default: return { ok: false, code: 'not_implemented' };
	}
}
