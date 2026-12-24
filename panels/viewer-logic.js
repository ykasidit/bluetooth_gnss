// The app's screen in a browser, fed by a live share (clearevo.com/btgnss/), the pure part: what a shared view state
// means for the page's calls to Java. The viewer shows this same page (index.html) in a frame; viewer-bridge.js stands
// where the Java shell stands in the app and answers from here. No DOM, clock or network (the gate checks).
// The shared state is share_logic.java view_for_share: the view state's shown parts and "x" (the link, the receiver's
// name, units, alarms, what the session does to the position).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { speedUnitOf } from './trip-logic.js';
import { liveAnswer, liveState, liveTake } from './live-data-logic.js';

export const VIEW_TRACK_MAX = 3600; // track-copy.js TRACK_MAX
const LINKS = new Set(['connected', 'connecting', 'reconnecting', 'idle']);
const LOOK = ['len_unit', 'coord_format', 'time_ref', 'app_theme'];
const ADDR = 'shared'; // the one "paired receiver" the page finds: its name is the shared one

const obj = (v) => (v && typeof v === 'object' && !Array.isArray(v) ? v : {});
const text = (v, max = 80) => (typeof v === 'string' ? v.slice(0, max) : '');

const isRow = (r) => Array.isArray(r) && Number.isFinite(r[0]) && Number.isFinite(r[1]) && Number.isFinite(r[2]);

/** The path a live share has drawn so far: the points, and the phone's counts at the last state. */
export const pathState = () => ({ rows: /** @type {any[]} */ ([]), n: 0, segments: 0 });

/** One shared state's track ({ n, segments, last, tail: the last seconds' points }) taken into the path, in place. The phone's counts say what a single
 *  point cannot: no point or fewer than before = another session, one more segment = a gap before the newest point.
 *  @param {any} p @param {any} track */
export function pathStep(p, track) {
	const t = obj(track), int = (v) => (Number.isInteger(v) ? v : 0);
	const last = isRow(t.last) ? t.last : null, n = int(t.n), seg = int(t.segments);
	const newest = p.rows.length ? p.rows[p.rows.length - 1][2] : -Infinity;
	if (n === 0 || n < p.n || (last && last[2] < newest))
		p.rows = []; // cleared, a new session, or the receiver's time went back
	let at = p.rows.length ? p.rows[p.rows.length - 1][2] : -Infinity;
	if (n > 0)
		for (const r of Array.isArray(t.tail) ? t.tail : [])
			if (isRow(r) && r[2] > at) {
				p.rows.push(r); // with its own word on where a segment starts
				at = r[2];
			}
	if (n > 0 && last && last[2] > at)
		p.rows.push(seg > p.segments && p.rows.length ? [last[0], last[1], last[2], true] : last);
	if (p.rows.length > VIEW_TRACK_MAX)
		p.rows.splice(0, p.rows.length - VIEW_TRACK_MAX);
	p.n = n;
	p.segments = seg;
}

/** The whole path from the phone (sent now and then), with the newer points already seen after it. False = not a path.
 *  @param {any} p @param {any} rows */
export function pathWhole(p, rows) {
	if (!Array.isArray(rows))
		return false;
	const r = rows.filter(isRow), newest = r.length ? r[r.length - 1][2] : -Infinity;
	p.rows = r.concat(p.rows.filter((q) => q[2] > newest)).slice(-VIEW_TRACK_MAX);
	return true;
}

export function viewerState() {
	return { view: null, link: 'idle', x: /** @type {any} */ ({}), prefs: /** @type {Record<string, any>} */ ({}), path: pathState(), live: liveState() };
}

/** The settings the page reads, as the phone has them. @param {any} x */
function prefsOf(x) {
	const look = obj(x.look), out = /** @type {Record<string, any>} */ ({});
	for (const k of LOOK)
		if (typeof look[k] === 'string')
			out[k] = text(look[k]);
	out.speed_unit = speedUnitOf(look.speed_unit, ''); // the phone has decided "Automatic" by its own region
	out.source = x.source === 'demo' ? 'demo' : 'bt';
	out.demo_mock = x.demo === 'sent';
	out.target_bdaddr = ADDR;
	return out;
}

const whose = (x) => JSON.stringify([x.source, x.name, x.demo]);

/** One shared state taken. Returns the messages the page gets for it ([] = not a view state). @param {any} S @param {any} v */
export function viewerTake(S, v) {
	if (!v || typeof v !== 'object' || v.view_v !== 1)
		return [];
	const x = obj(v.x), out = /** @type {any[]} */ ([]);
	if (S.view !== null && whose(S.x) !== whose(x))
		out.push({ k: 'session' }); // the receiver's name came a moment later: the page reads it once a session
	S.view = v;
	S.x = x;
	S.link = LINKS.has(x.link) ? x.link : 'idle';
	for (const [k, val] of Object.entries(prefsOf(x)))
		if (S.prefs[k] !== val) {
			S.prefs[k] = val;
			out.push({ k: 'event', channel: 'settings', data: { key: k, value: val } });
		}
	pathStep(S.path, v.track);
	out.push({ k: 'view', view: v, link: S.link });
	return out;
}

/** The path driven before this viewer opened (sent now and then): with the newer points already seen after it. */
export function viewerTrack(S, rows) {
	return pathWhole(S.path, rows) ? [{ k: 'track' }] : [];
}

/** Lines of the phone's Live data taken. @param {any} S @param {any} v share_sender's "live" envelope (clearevo_engine inspect.rs ring_share) */
export const viewerLive = (S, v) => liveTake(S.live, v);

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
		case 'view_track': return { ok: true, value: { rows: S.path.rows } };
		case 'live_rows': { // the lines the phone sent since a Live data page or card was opened here (viewer-bridge.js asks for them)
			const a = obj(args), int = (v, d) => (Number.isSafeInteger(v) ? v : d);
			return { ok: true, value: liveAnswer(S.live, int(a.after, -1), int(a.before, 0), Math.max(0, int(a.max, 2000))) };
		}
		case 'share_status': return { ok: true, value: { state: 'off' } };
		case 'ntrip_status': return { ok: true, value: {} };
		default: return { ok: false, code: 'not_implemented' };
	}
}
