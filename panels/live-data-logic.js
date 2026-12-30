// Live data (docs/live_data_spec.md), the pure part: the last lines from the receiver, the corrections and what the app
// sent, what each line changed, the search, and the values as they were at any line. The rows are the engine's
// (clearevo_engine inspect.rs): [seq, t_ms, src, kind, id, text, n, verdict, why, [[key, old, new], ...]]. Used by the
// page, by the card on the main screen and by the live viewer (viewer-logic.js). Memory only: no line goes to the trace.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.

export const SEQ = 0, T = 1, SRC = 2, KIND = 3, ID = 4, TEXT = 5, N = 6, VERDICT = 7, WHY = 8, CHANGES = 9;
/** Lines the page keeps: 10 minutes of a 10 Hz receiver, as the engine does. */
export const ROWS_MAX = 40000;
/** Lines asked for at once. */
export const PAGE_ROWS = 2000;
export const POLL_MS = 250;

/** The values a line can change: [the engine's key, words, unit, words a person may type]. */
export const VALUES = Object.freeze([['lat', 'Latitude', '°', 'position'], ['lon', 'Longitude', '°', 'position'], ['alt', 'Altitude (MSL)', 'm', 'height altitude'],
	['geoid', 'Geoid separation', 'm', 'geoid'], ['fix', 'Fix', '', 'quality rtk'], ['sats', 'Satellites used', '', 'satellites sats'], ['hdop', 'HDOP', '', 'dop'], ['vdop', 'VDOP', '', 'dop'],
	['pdop', 'PDOP', '', 'dop'], ['speed', 'Speed', 'kn', 'speed'], ['course', 'Course', '°', 'course heading'], ['time', 'Time (UTC)', '', 'time'], ['date', 'Date', '', 'date'],
	['sd_lat', 'Latitude error (1 sigma)', 'm', 'accuracy error'], ['sd_lon', 'Longitude error (1 sigma)', 'm', 'accuracy error'], ['sd_alt', 'Altitude error (1 sigma)', 'm', 'accuracy error height'], ['rms', 'Range error (RMS)', 'm', 'accuracy error'],
	['diff_age', 'Age of corrections', 's', 'age corrections'], ['station', 'Base station', '', 'base'], ['hacc', 'Horizontal accuracy (u-blox)', 'm', 'accuracy'], ['vacc', 'Vertical accuracy (u-blox)', 'm', 'accuracy height'],
	['used_GP', 'GPS used', '', 'used'], ['used_GL', 'GLONASS used', '', 'used'], ['used_GA', 'Galileo used', '', 'used'], ['used_GB', 'BeiDou used', '', 'used'], ['used_GQ', 'QZSS used', '', 'used'], ['used_GI', 'NavIC used', '', 'used'],
	['view_GP', 'GPS in view', '', 'view'], ['view_GL', 'GLONASS in view', '', 'view'], ['view_GA', 'Galileo in view', '', 'view'], ['view_GB', 'BeiDou in view', '', 'view'], ['view_GQ', 'QZSS in view', '', 'view'], ['view_GI', 'NavIC in view', '', 'view'],
	['mode', 'Fix mode', '', 'mode'], ['status', 'Position status', '', 'valid']]);
const BY_KEY = new Map(VALUES.map((v) => [v[0], v]));
export const valueName = (k) => BY_KEY.get(k)?.[1] ?? k;

// the engine's names of the fix quality (nmea crate) and the raw letters of the sentences, in words
const WORDS = Object.freeze({
	fix: { Invalid: 'No fix', Gps: 'Autonomous', DGps: 'DGNSS', Pps: 'PPS', Rtk: 'RTK fixed', FloatRtk: 'RTK float', Estimated: 'Dead reckoning', Manual: 'Manual', Simulation: 'Simulation' },
	mode: { 1: 'No fix', 2: '2D', 3: '3D' },
	status: { A: 'valid', V: 'not valid' },
});

/** A value as a person reads it; t = tr. */
export function valueText(k, v, t) {
	if (v === null || v === undefined)
		return '-';
	const w = Object.hasOwn(WORDS, k) && Object.hasOwn(WORDS[k], String(v)) ? WORDS[k][String(v)] : null;
	if (w !== null)
		return t(w);
	const m = k === 'date' ? /^(\d\d)(\d\d)(\d\d)$/.exec(String(v)) : k === 'time' ? /^(\d\d)(\d\d)(\d\d(?:\.\d+)?)$/.exec(String(v)) : null;
	if (m)
		return k === 'date' ? `20${m[3]}-${m[2]}-${m[1]}` : `${m[1]}:${m[2]}:${m[3]}`;
	const s = typeof v === 'number' && (k === 'lat' || k === 'lon') ? v.toFixed(7) : String(v);
	const u = BY_KEY.get(k)?.[2] ?? '';
	return u === '' ? s : u === '°' ? s + u : `${s} ${u}`;
}

// ---- the kept lines ----

/** vals: the values as the newest line left them; ids: id -> how many of the kept lines have it. */
export const liveState = (cap = ROWS_MAX) => ({ cap, rows: /** @type {any[][]} */ ([]),  gap: /** @type {{ row: any[], vals: Record<string, any> }|null} */ (null), vals: /** @type {Record<string, any>} */ ({}), ids: /** @type {Map<string, number>} */ (new Map()), rev: 0, connected: false, writable: false });

const isRow = (r) => Array.isArray(r) && r.length >= 10 && Number.isSafeInteger(r[SEQ]) && Number.isFinite(r[T]) && typeof r[ID] === 'string'
	&& typeof r[TEXT] === 'string' && Array.isArray(r[CHANGES]);

function apply(vals, row, back) {
	const c = row[CHANGES];
	for (let i = 0; i < c.length; i++) {
		const [k, a, b] = c[back ? c.length - 1 - i : i];
		const v = back ? a : b;
		if (v === null || v === undefined)
			delete vals[k];
		else
			vals[k] = v;
	}
}

function count(s, rows, by) {
	for (const r of rows) {
		const n = (s.ids.get(r[ID]) || 0) + by;
		if (n > 0)
			s.ids.set(r[ID], n);
		else
			s.ids.delete(r[ID]);
	}
}

/** A line for the ones that never came (a viewer on a slow link, a phone that fell behind): it carries what changed
 *  meanwhile, so the values at any older line stay right. */
function gapRow(rows, last) {
	return [rows[0][SEQ] - 1, rows[0][T], 'ev', 'gap', 'gap', '', rows[0][SEQ] - 1 - last, '', '', []];
}

/** What changed in a gap: the values before it against the ones after it (the newest line's, its changes undone). */
function gapChanges(before, rows, vals) {
	const was = { ...vals };
	for (let i = rows.length - 1; i >= 0; i--)
		apply(was, rows[i], true);
	const ch = [];
	for (const [k] of VALUES)
		if ((before[k] ?? null) !== (was[k] ?? null))
			ch.push([k, before[k] ?? null, was[k] ?? null]);
	return ch;
}

/** The engine's answer taken: lines behind the newest kept one join at the end, lines in front of the oldest at the start.
 *  Returns how many joined. @param {ReturnType<typeof liveState>} s @param {any} a */
export function liveTake(s, a) {
	if (!a || typeof a !== 'object' || a.v !== 1)
		return 0; // another version's rows are not guessed at
	if (typeof a.connected === 'boolean') {
		s.connected = a.connected;
		s.writable = a.writable === true;
	}
	const all = (Array.isArray(a.rows) ? a.rows : []).filter(isRow);
	if (s.rows.length && Number.isSafeInteger(a.last) && a.last < s.rows[s.rows.length - 1][SEQ]) { // the app was started again: its lines count from 1
		liveClear(s);
		s.vals = {};
	}
	const newest = s.rows.length ? s.rows[s.rows.length - 1][SEQ] : 0;
	const add = all.filter((r) => r[SEQ] > newest);
	const vals = a.vals && typeof a.vals === 'object' ? a.vals : {};
	if (add.length) {
		const whole = add[add.length - 1][SEQ] === a.last; // vals are the newest line's
		if (!s.rows.length && whole)
			s.vals = { ...vals };
		else {
			if (s.rows.length && add[0][SEQ] > newest + 1 && add[0][KIND] !== 'gap') { // told already: the viewer's page keeps the list for its screen
				const gap = gapRow(add, newest);
				if (!s.gap)
					s.gap = { row: gap, vals: { ...s.vals } };
				add.unshift(gap);
			}
			for (const r of add)
				apply(s.vals, r, false);
			if (s.gap && whole) { // what changed meanwhile is known only now that the newest line is here
				const kept = s.rows.concat(add);
				s.gap.row[CHANGES] = gapChanges(s.gap.vals, kept.slice(kept.indexOf(s.gap.row) + 1), vals);
				s.gap = null;
				s.vals = { ...vals };
			}
		}
		for (const r of add)
			s.rows.push(r);
		count(s, add, 1);
	}
	const room = s.cap - s.rows.length;
	const old = s.rows.length && room > 0 ? all.filter((r) => r[SEQ] < s.rows[0][SEQ]).slice(-room) : [];
	if (old.length) {
		s.rows = old.concat(s.rows);
		count(s, old, 1);
	}
	if (s.rows.length > s.cap)
		count(s, s.rows.splice(0, s.rows.length - s.cap), -1);
	if (add.length || old.length)
		s.rev++;
	return add.length + old.length;
}

export function liveClear(s) {
	s.rows = [];
	s.gap = null;
	s.ids.clear();
	s.rev++;
}

/** What the engine would answer, from the kept lines (the viewer's bridge stands in for the phone). */
export function liveAnswer(s, after, before, max) {
	const n = s.rows.length, at = (seq) => {
		let lo = 0, hi = n;
		while (lo < hi) {
			const m = (lo + hi) >> 1;
			if (s.rows[m][SEQ] < seq)
				lo = m + 1;
			else
				hi = m;
		}
		return lo;
	};
	const [a, b] = after >= 0 ? [at(after + 1), Math.min(n, at(after + 1) + max)] : before > 0 ? [Math.max(0, at(before) - max), at(before)] : [Math.max(0, n - max), n];
	return { v: 1, connected: false, writable: false, rows: s.rows.slice(a, b), first: n ? s.rows[0][SEQ] : 1, last: n ? s.rows[n - 1][SEQ] : 0, vals: s.vals };
}

// ---- looking back ----

/** Index of the line, or the next one after it when it is gone. */
export function indexOf(rows, seq) {
	const i = rows.findIndex((r) => r[SEQ] >= seq);
	return i < 0 ? rows.length - 1 : i;
}

/** The values as line i left them; end = the values after the last of rows. */
export function valuesAt(rows, i, end) {
	const v = { ...end };
	for (let k = rows.length - 1; k > i; k--)
		apply(v, rows[k], true);
	return v;
}

/** The line at or before i that last changed the value; -1 = older than the kept lines. */
export function setterOf(rows, i, key) {
	for (let k = i; k >= 0; k--)
		if (rows[k][CHANGES].some((c) => c[0] === key))
			return k;
	return -1;
}

// ---- the search ----

const SRC_WORDS = { rx: 'rx', receiver: 'rx', corr: 'corr', ntrip: 'corr', corrections: 'corr', tx: 'tx', sent: 'tx', up: 'up', caster: 'up', link: 'ev' };
const KIND_WORDS = new Set(['nmea', 'ubx', 'rtcm', 'binary', 'text', 'qstarz']);
const VERDICT_WORDS = { bad: 'refused', refused: 'refused', unused: 'unused', junk: 'junk' };

function keysFor(w) {
	return VALUES.filter(([k, name, , more]) => k.toLowerCase() === w || name.toLowerCase().startsWith(w) || more.split(' ').some((m) => m === w || (w.length > 2 && m.startsWith(w)))).map((v) => v[0]);
}

/** One word of the search as { group, test }: words of a group are alternatives, the groups must all hold. */
function wordTest(word, ids) {
	const w = word.toLowerCase(), up = word.toUpperCase();
	if (Object.hasOwn(SRC_WORDS, w))
		return { group: 'line', test: (r) => r[SRC] === SRC_WORDS[w] };
	if (Object.hasOwn(VERDICT_WORDS, w))
		return { group: 'verdict', test: (r) => r[VERDICT] === VERDICT_WORDS[w] };
	if (w === 'changed')
		return { group: 'changed', test: (r) => r[CHANGES].length > 0 && r[KIND] !== 'gap' };
	if (w.startsWith('changed:')) {
		const keys = new Set(keysFor(w.slice(8)));
		return { group: 'changed', test: (r) => r[CHANGES].some((c) => keys.has(c[0])) };
	}
	if (KIND_WORDS.has(w))
		return { group: 'line', test: (r) => r[KIND] === (w === 'binary' ? 'bin' : w) };
	const isId = (id) => id.toUpperCase() === up || id.toUpperCase().endsWith(up) || id.toUpperCase().endsWith(' ' + up);
	if (up.length > 2 && ids.some(isId))
		return { group: 'line', test: (r) => isId(r[ID]) };
	const keys = new Set(w.length > 2 ? keysFor(w) : []); // "height" finds the lines that changed the height
	return { group: `t:${w}`, test: (r) => r[ID].toLowerCase().includes(w) || r[TEXT].toLowerCase().includes(w) || (keys.size > 0 && r[CHANGES].some((c) => keys.has(c[0]))) };
}

/** The search as one test over a line, or null when it is empty. @param {string} text @param {string[]} ids the ids there are */
export function searchOf(text, ids) {
	const groups = new Map(), not = [];
	for (const raw of String(text).trim().split(/\s+/).filter((x) => x !== '' && x !== '!')) {
		const neg = raw.startsWith('!');
		const { group, test } = wordTest(neg ? raw.slice(1) : raw, ids);
		if (neg)
			not.push(test);
		else
			groups.set(group, [...(groups.get(group) || []), test]);
	}
	if (!groups.size && !not.length)
		return null;
	const all = [...groups.values()];
	return (r) => !not.some((f) => f(r)) && all.every((g) => g.some((f) => f(r)));
}

/** A chip tapped: its word joins the search or leaves it. */
export function toggleWord(text, word) {
	const have = String(text).trim().split(/\s+/).filter((x) => x !== '');
	const i = have.findIndex((x) => x.toLowerCase() === word.toLowerCase());
	if (i >= 0)
		have.splice(i, 1);
	else
		have.push(word);
	return have.join(' ');
}
export const hasWord = (text, word) => String(text).toLowerCase().split(/\s+/).includes(word.toLowerCase());

/** What a chip of this id types: "UBX NAV-PVT" -> "NAV-PVT". */
export const wordOf = (id) => id.slice(id.lastIndexOf(' ') + 1);
export const CHIPS_MAX = 40;
/** The chips: first what kind of line, then the ids by how often they come. */
export function chipsOf(s) {
	const ids = [...s.ids].filter(([id]) => !/^(gap|receiver |corrections |values )/.test(id)).sort((a, b) => b[1] - a[1] || (a[0] < b[0] ? -1 : 1)).slice(0, CHIPS_MAX);
	return ids.map(([id, n]) => ({ word: wordOf(id), id, n }));
}
/** [the word it types, English words]. */
export const QUICK = Object.freeze([['changed', 'Changed a value'], ['refused', 'Refused'], ['corr', 'Corrections'], ['sent', 'Sent to the receiver'], ['caster', 'Sent to the caster']]);

// ---- words ----

export const EVENTS = Object.freeze({
	'receiver connected': 'Receiver connected', 'receiver disconnected': 'Receiver disconnected', 'receiver link lost': 'Receiver link lost',
	'corrections connected': 'Corrections connected', 'corrections disconnected': 'Corrections disconnected', 'values start again': 'A new link: the values start again',
});
const VERDICT_TEXT = Object.freeze({
	'refused checksum': 'Refused: its checksum does not match, so it was damaged on the way. Nothing was taken from it.',
	'refused format': 'Refused: a field does not have the form the standard gives it. Nothing was taken from it.',
	'refused shape': 'Refused once: a number has fewer or more digits than before, as when bytes are lost. A second one like it is taken.',
	'refused page': 'Refused: its page number is out of range.',
	'refused text': 'Refused: it holds bytes that are not text.',
	'refused no_checksum': 'Refused: it has no checksum.',
	'unused no_fix': 'Read. It says there is no position yet.',
	'unused unsupported': 'Not used: the app does not read this kind of sentence.',
	'unused unparsed': 'Not used: the app takes nothing from this sentence.',
	'junk ': 'Not a sentence or a message the app knows. It was passed over.',
	'ok blanked': 'Read, but a number that jumped was left out (the bytes may be damaged). It counts from the next line that agrees.',
	'ok ': 'Read.',
});
/** What the app did with the line, in English; null for lines the app itself wrote. */
export function verdictText(r) {
	if (r[SRC] !== 'rx')
		return null;
	return r[KIND] === 'rtcm' ? 'Corrections the receiver makes as a base. The position does not use them.'
		: r[KIND] === 'ubx' && r[VERDICT] === 'unused' ? 'A u-blox message the app takes no value from.'
			: VERDICT_TEXT[`${r[VERDICT]} ${r[WHY]}`] ?? VERDICT_TEXT[`${r[VERDICT]} `] ?? null;
}
export const SOURCES = Object.freeze({ rx: 'From the receiver', corr: 'Corrections from the caster or the radio', tx: 'Sent to the receiver', up: 'Sent to the caster', ev: 'The link' });
const SHORT_BAD = Object.freeze({ checksum: 'Refused: checksum', format: 'Refused: format', shape: 'Refused: digits', page: 'Refused: page', text: 'Refused: not text', no_checksum: 'Refused: no checksum' });

const two = (n) => String(n).padStart(2, '0');
/** The phone's own time of day, to the millisecond. */
export function timeText(ms) {
	const d = new Date(ms);
	return `${two(d.getHours())}:${two(d.getMinutes())}:${two(d.getSeconds())}.${String(d.getMilliseconds()).padStart(3, '0')}`;
}

/** The two rows of a line in the list: its name, what it did (short), its text. t = tr. */
export function lineTexts(r, t) {
	if (r[KIND] === 'gap')
		return { name: t('{n} lines were not received here', { n: r[N] }), did: '', text: '', cls: 'ev' };
	if (r[KIND] === 'ev')
		return { name: t(EVENTS[r[ID]] ?? r[ID]), did: '', text: '', cls: 'ev' };
	const ch = r[CHANGES];
	const did = r[VERDICT] === 'refused' ? t(SHORT_BAD[r[WHY]] ?? 'Refused')
		: ch.length ? `${t(valueName(ch[0][0]))} ${valueText(ch[0][0], ch[0][2], t)}${ch.length > 1 ? ` +${ch.length - 1}` : ''}` : '';
	const src = r[SRC] === 'rx' ? '' : r[SRC] === 'corr' ? t('Corrections') : r[SRC] === 'tx' ? t('To the receiver') : t('To the caster');
	return { name: r[ID] === '?' ? t('Damaged line') : r[ID], did, src, text: r[TEXT] || t('{n} bytes', { n: r[N] }), cls: r[VERDICT] === 'refused' || r[VERDICT] === 'junk' ? 'bad' : r[SRC] !== 'rx' ? 'own' : r[KIND] === 'nmea' ? '' : 'bin' };
}

/** The lines as text, for Copy and Share. */
export const linesText = (rows, t) => rows.map((r) => {
	const l = lineTexts(r, t);
	return `${timeText(r[T])}  ${l.src ? `[${l.src}] ` : ''}${r[KIND] === 'ev' || r[KIND] === 'gap' ? l.name : r[KIND] === 'nmea' || r[KIND] === 'text' ? l.text : `${l.name}  ${l.text}`}${r[VERDICT] === 'refused' ? `  (${l.did})` : ''}\n`;
}).join('');
