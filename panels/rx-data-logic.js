// The Receiver data page's pure part (lib/rx_data_logic.dart): what the Java tap hands over (rx_tap.java), the lines
// the page keeps, counts and rates per sentence, the bytes a send puts on the wire, and the few event keys the page
// and the u-blox card read. No IO, clock or channel: the shell passes the clock and the translator (tr).
// The lines hold positions: they live in memory only and are never written to the trace.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { trIn } from './i18n-logic.js';

/** English with its placeholders filled: the default translator (tests); the page passes lang.js tr. */
export const EN = (en, args) => trIn('en', en, args);

export const RX_LINES_MAX = 2000; // lines the page keeps (the oldest go first)
export const RX_POLL_MS = 250; // how often the page asks the Java tap for new lines
export const RX_IDS_MAX = 64; // sentence ids counted one by one; more go to "other"
export const RX_RATE_WINDOW_S = 10; // seconds the rate is averaged over
export const RX_TEXT_MAX = 512;
export const RX_HEX_MAX = 4096;
export const RX_SEND_FILE_MAX = 64 * 1024; // rx_tap.SEND_MAX
export const RX_FILE_PART_BYTES = 1024; // a raw file goes out in parts of this size, RX_SEND_GAP_MS apart
export const RX_SEND_GAP_MS = 100;
export const RX_HEX_SHOWN = 64; // bytes of a frame shown on the page's line (rx_frames.HEX_MAX)
export const OTHER = 'other';

const int = (v) => (Number.isInteger(v) ? v : 0);
const str = (v) => (typeof v === 'string' ? v : '');

/** One line from the receiver, as rx_frames.item. kind: nmea text ubx rtcm qstarz bin decoded; cs: NMEA checksum 1
 *  ok, -1 wrong, 0 none; n: bytes on the wire; ts: wall-clock ms of the read. */
export function rxLine(kind, id, text, o = {}) {
	return { kind, id, text, info: o.info || '', ts: o.ts || 0, cs: o.cs || 0, n: o.n || 0 };
}

/** The tap's answer (rx_tap.poll_map); null when it is not one. Lines without kind or text are skipped, never
 *  thrown. */
export function rxPollFrom(r) {
	if (!r || typeof r !== 'object' || Array.isArray(r))
		return null;
	const lines = [];
	if (Array.isArray(r.lines))
		for (const l of r.lines) {
			if (!l || typeof l !== 'object' || Array.isArray(l))
				continue;
			const kind = str(l.k), text = str(l.t);
			if (!kind || !text)
				continue;
			const id = str(l.id);
			lines.push(rxLine(kind, id || '?', text, { info: str(l.i), ts: int(l.ts), cs: int(l.cs), n: int(l.n) }));
		}
	return { lines, droppedBytes: int(r.dropped_bytes), droppedLines: int(r.dropped_lines), connected: r.connected === true, writable: r.writable === true };
}

// ---- the lines kept ----

/** The lines the page keeps: at most cap, newest last; total counts every line added. */
export const ringOf = (cap = RX_LINES_MAX) => ({ cap, lines: [], total: 0 });

export function ringAdd(r, l) {
	r.lines.push(...l);
	r.total += l.length;
	if (r.lines.length > r.cap)
		r.lines.splice(0, r.lines.length - r.cap); // once per poll, not per line
}

export function ringClear(r) {
	r.lines.length = 0;
	r.total = 0;
}

// ---- counts and rates per sentence id, on a monotonic clock (the shell's performance.now) ----

export const statsOf = () => ({ ids: new Map() });

function advance(s, sec) {
	if (sec <= s.sec)
		return;
	const steps = Math.min(sec - s.sec, RX_RATE_WINDOW_S);
	for (let k = 1; k <= steps; k++)
		s.buckets[(s.sec + k) % RX_RATE_WINDOW_S] = 0;
	s.sec = sec;
}

export function statsAdd(st, id, nowMs) {
	const key = st.ids.has(id) || st.ids.size < RX_IDS_MAX ? id : OTHER;
	const sec = Math.floor(nowMs / 1000);
	if (!st.ids.has(key))
		st.ids.set(key, { count: 0, buckets: new Array(RX_RATE_WINDOW_S).fill(0), sec, firstSec: sec });
	const s = st.ids.get(key);
	advance(s, sec);
	s.count++;
	s.buckets[sec % RX_RATE_WINDOW_S]++;
}

export function statsAddAll(st, lines, nowMs) {
	for (const l of lines)
		statsAdd(st, l.id, nowMs);
}

export const statsClear = (st) => st.ids.clear();

/** Every id, sorted, with its count and rate (lines a second over the last RX_RATE_WINDOW_S s) at nowMs. */
export function statsSnapshot(st, nowMs) {
	const sec = Math.floor(nowMs / 1000);
	const out = [];
	for (const [id, s] of st.ids) {
		advance(s, sec);
		const seen = sec - s.firstSec + 1;
		const window = Math.min(seen, RX_RATE_WINDOW_S);
		let sum = 0;
		for (let k = 0; k < window; k++)
			sum += s.buckets[(((sec - k) % RX_RATE_WINDOW_S) + RX_RATE_WINDOW_S) % RX_RATE_WINDOW_S];
		out.push({ id, count: s.count, rate: sum / window });
	}
	out.sort((a, b) => (a.id < b.id ? -1 : a.id > b.id ? 1 : 0));
	return out;
}

/** A chip's words: "GPGGA  12  10.0/s". */
export const chipText = (c) => `${c.id}  ${c.count}  ${c.rate.toFixed(1)}/s`;

/** The lines a filter lets through: an empty set lets all through. */
export const rxFiltered = (lines, ids) => (ids.size === 0 ? lines : lines.filter((l) => ids.has(l.id)));

const two = (v) => String(v).padStart(2, '0');

/** The phone's time of a read (ms), local: "09:05:07.042". */
export function rxTime(ms) {
	const t = new Date(ms);
	return `${two(t.getHours())}:${two(t.getMinutes())}:${two(t.getSeconds())}.${String(t.getMilliseconds()).padStart(3, '0')}`;
}

/** One line as shown and shared: NMEA and text as sent, frames with their name, the decoded summary after it. */
export function rxLineText(l, t = EN) {
	let body;
	if (l.kind === 'nmea')
		body = l.cs < 0 ? t('{text}  (wrong checksum)', { text: l.text }) : l.text;
	else if (l.kind === 'text')
		body = l.text;
	else if (l.kind === 'decoded')
		body = `${l.id}: ${l.text}`;
	else
		body = `${l.id}  ${l.text}`;
	return l.info ? `${body}\n    ${l.id}: ${l.info}` : body;
}

const MORE = /\s*\.\.\.\s*\(\+(\d+) bytes\)\s*$/;

/** The hex text cut to RX_HEX_SHOWN bytes, the rest counted as rx_frames.hex counts it. */
export function rxHexCut(hex) {
	let body = hex.trim();
	let more = 0;
	const m = MORE.exec(body);
	if (m) {
		more = Number.parseInt(m[1], 10) || 0;
		body = body.slice(0, m.index);
	}
	const parts = body.split(' ');
	if (parts.length <= RX_HEX_SHOWN)
		return hex;
	return `${parts.slice(0, RX_HEX_SHOWN).join(' ')} ... (+${parts.length - RX_HEX_SHOWN + more} bytes)`;
}

/** The line as the page shows it: binary frames cut to RX_HEX_SHOWN bytes. */
export const rxViewText = (l, t = EN) => (l.kind === 'ubx' || l.kind === 'rtcm' ? rxLineText({ ...l, text: rxHexCut(l.text) }, t) : rxLineText(l, t));

/** The lines as a text file, one per line with the phone's time of the read. */
export const rxShareText = (lines, t = EN) => lines.map((l) => `${rxTime(l.ts)}  ${rxLineText(l, t)}\n`).join('');

/** @param {Date} d the phone's time */
export const rxShareName = (d) => `receiver_data_${d.getFullYear()}${two(d.getMonth() + 1)}${two(d.getDate())}-${two(d.getHours())}${two(d.getMinutes())}.txt`;

// ---- sending ----

/** The NMEA checksum of a sentence: XOR of the characters between the leading $ / ! and *. */
export function nmeaChecksum(sentence) {
	let x = 0;
	const end = sentence.includes('*') ? sentence.indexOf('*') : sentence.length;
	for (let i = 1; i < end; i++)
		x ^= sentence.charCodeAt(i);
	return x.toString(16).toUpperCase().padStart(2, '0');
}

const ascii = (s) => Uint8Array.from(s, (c) => c.charCodeAt(0));

/** A typed line as bytes ({bytes} or {error}): optional NMEA checksum, optional CR LF. */
export function rxTextBytes(input, { checksum, crlf }, t = EN) {
	let s = input.trimEnd();
	if (!s)
		return { error: t('Type a line to send.') };
	if (s.length > RX_TEXT_MAX)
		return { error: t('The line is longer than {rxTextMax} characters.', { rxTextMax: RX_TEXT_MAX }) };
	for (let i = 0; i < s.length; i++) {
		const c = s.charCodeAt(i);
		if (c < 0x20 || c > 0x7e)
			return { error: t('Only plain ASCII characters can be sent as text.') };
	}
	if (checksum) {
		if (!s.startsWith('$') && !s.startsWith('!'))
			return { error: t('An NMEA checksum needs a line that starts with $ or !.') };
		if (!/\*[0-9A-Fa-f]{2}$/.test(s)) {
			if (s.includes('*'))
				return { error: t('The line has a * but no two-digit checksum after it.') };
			s = `${s}*${nmeaChecksum(s)}`;
		}
	}
	if (crlf)
		s += '\r\n';
	return { bytes: ascii(s) };
}

/** u-blox checksum (8-bit Fletcher) over class, id, length and payload. */
export function ubxChecksum(body) {
	let a = 0, b = 0;
	for (const v of body) {
		a = (a + (v & 0xff)) & 0xff;
		b = (b + a) & 0xff;
	}
	return [a, b];
}

/** A whole UBX frame: sync, class, id, length, payload, checksum. */
export function ubxFrame(cls, id, payload) {
	const body = [cls & 0xff, id & 0xff, payload.length & 0xff, (payload.length >> 8) & 0xff, ...payload];
	return Uint8Array.from([0xb5, 0x62, ...body, ...ubxChecksum(body)]);
}

/** Hex digits as bytes ("B5 62 0A 04", "b5620a04", "0xB5,0x62"); with ubx, the input is a UBX frame without its
 *  checksum (B5 62 class id length payload) and the checksum is added. */
export function rxHexBytes(input, ubx = false, t = EN) {
	const s = input.replace(/0[xX]|[\s,:;]/g, '');
	if (!s)
		return { error: t('Type the bytes to send, in hex.') };
	if (!/^[0-9A-Fa-f]*$/.test(s))
		return { error: t('Only hex digits (0-9, A-F) and spaces can be sent as hex.') };
	if (s.length % 2)
		return { error: t('Hex needs two digits per byte.') };
	const b = [];
	for (let i = 0; i < s.length; i += 2)
		b.push(Number.parseInt(s.slice(i, i + 2), 16));
	if (b.length > RX_HEX_MAX)
		return { error: t('More than {rxHexMax} bytes.', { rxHexMax: RX_HEX_MAX }) };
	if (ubx) {
		if (b.length < 6 || b[0] !== 0xb5 || b[1] !== 0x62)
			return { error: t('A u-blox message starts B5 62, then class, id and two length bytes.') };
		const len = b[4] | (b[5] << 8);
		if (len !== b.length - 6)
			return { error: t('The length bytes say {len} payload bytes; there are {b}.', { len, b: b.length - 6 }) };
		return { bytes: Uint8Array.from([...b, ...ubxChecksum(b.slice(2))]) };
	}
	return { bytes: Uint8Array.from(b) };
}

/** Bytes as hex, as the confirmations show them: "B5 62 0A 04". */
export const hexText = (b) => Array.from(b, (c) => c.toString(16).toUpperCase().padStart(2, '0')).join(' ');

/** How the bytes about to be sent read: printable ASCII as is, CR / LF named, else hex. */
export function rxPreview(b) {
	if (Array.from(b).every((c) => (c >= 0x20 && c <= 0x7e) || c === 13 || c === 10))
		return String.fromCharCode(...b).replace(/\r/g, '<CR>').replace(/\n/g, '<LF>');
	return hexText(b);
}

// u-center (u-blox 8 / M8 and older) "Save configuration" text: one message per line,
// "CFG-RATE - 06 08 06 00 E8 03 01 00 01 00": class, id, length, payload; no sync, no checksum
const UCENTER = /^([A-Z0-9]+-[A-Z0-9_-]+)\s+-\s+([0-9A-Fa-f]{2}(?:\s+[0-9A-Fa-f]{2})*)\s*$/;

/** What a picked file sends ({plan: {parts, bytes, what}} or {error}): a u-center configuration text file becomes
 *  its CFG messages as UBX frames (other lines are not sent); any other file goes as it is, in parts. */
export function rxPlanFile(data, t = EN) {
	if (!data.length)
		return { error: t('The file is empty.') };
	if (data.length > RX_SEND_FILE_MAX)
		return { error: t('The file is larger than 64 KB.') };
	const textual = Array.from(data).every((c) => (c >= 0x20 && c <= 0x7e) || c === 9 || c === 10 || c === 13);
	if (textual) {
		let txt = '';
		for (let i = 0; i < data.length; i += 4096)
			txt += String.fromCharCode(...data.subarray(i, i + 4096));
		const lines = txt.split('\n').map((l) => l.trim()).filter((l) => l);
		if (lines.length && lines[0].startsWith('['))
			return { error: t('This looks like a u-center Generation 9 configuration file ([set] / [del] sections). That format is not supported here yet.') };
		const matched = lines.map((l) => UCENTER.exec(l));
		if (matched.some((m) => m)) {
			const bad = matched.findIndex((m) => !m);
			if (bad >= 0)
				return { error: t('Line {bad} is not a u-center message line (NAME - hex bytes).', { bad: bad + 1 }) };
			const parts = [];
			let skipped = 0;
			for (let i = 0; i < matched.length; i++) {
				const m = matched[i];
				if (!m[1].startsWith('CFG-')) {
					skipped++;
					continue;
				}
				const b = m[2].split(/\s+/).map((h) => Number.parseInt(h, 16));
				if (b.length < 4)
					return { error: t('Line {i}: too short for a u-blox message.', { i: i + 1 }) };
				const len = b[2] | (b[3] << 8);
				if (len !== b.length - 4)
					return { error: t('Line {i}: the length bytes say {len}, the line has {b} payload bytes.', { i: i + 1, len, b: b.length - 4 }) };
				parts.push(ubxFrame(b[0], b[1], b.slice(4)));
			}
			if (!parts.length)
				return { error: t('The file has no CFG messages to send.') };
			const bytes = parts.reduce((a, p) => a + p.length, 0);
			return { plan: { parts, bytes, what: t('{parts} u-blox CFG messages from a u-center configuration file, {bytes} bytes{sent}',
				{ parts: parts.length, bytes, sent: skipped > 0 ? t(' ({n} other lines are not sent)', { n: skipped }) : '' }) } };
		}
	}
	const parts = [];
	for (let i = 0; i < data.length; i += RX_FILE_PART_BYTES)
		parts.push(data.subarray(i, Math.min(i + RX_FILE_PART_BYTES, data.length)));
	return { plan: { parts, bytes: data.length, what: t('the file as it is, {data} bytes', { data: data.length }) } };
}

/** The rx_send answer (rx_tap.java) in words for the page. */
export function rxSendStatusText(status, n, t = EN) {
	switch (status) {
	case 'sent': return t('Sent {n} bytes.', { n });
	case 'not_connected': return t('Not sent: the receiver is not connected.');
	case 'no_writes': return t('Not sent: the app only reads from a Bluetooth LE receiver.');
	case 'bad_size': return t('Not sent: nothing to send, or more than 64 KB.');
	case 'exp_off': return t('Not sent: the experimental feature for these commands is turned off (Settings > Experimental features).');
	default: return t('Not sent.');
	}
}

/** The result line of a file sent in parts (done of parts, the status that stopped it). */
export function rxFileOutcomeText(st, done, parts, bytes, t = EN) {
	if (st === 'sent')
		return t('Sent the file: {parts} parts, {bytes} bytes.', { parts, bytes });
	if (st === 'stopped')
		return t('Stopped after {done} of {parts} parts.', { done, parts });
	return t('{st} {done} of {parts} parts were sent.', { st: rxSendStatusText(st, 0, t), done, parts });
}

/** The trace line of a file sent: kind and sizes only, never the name or the bytes. */
export const rxFileLogText = (st, done, parts, bytes) => (st === 'sent'
	? `receiver data: sent a file to the receiver (${parts} parts, ${bytes} bytes)`
	: `receiver data: sending a file stopped after ${done} of ${parts} parts (${st})`);

// ---- Save to a file ----

/** The files a recording writes, with their defaults (lib/recording_logic.dart recFileTypes). */
export const REC_FILE_TYPES = { rec_csv: true, rec_raw: true, rec_gpx: false, rec_geojson: false, rec_kml: false, rec_nmea: false };

/** The file switches as sent with rx_log_set (recTypes). @param {(k: string) => any} get the stored value */
export function recTypes(get) {
	const out = {};
	for (const [k, d] of Object.entries(REC_FILE_TYPES)) {
		const v = get(k);
		out[k] = typeof v === 'boolean' ? v : d;
	}
	return out;
}

/** A folder as the screen names it (display_dir). */
export const displayDir = (dir, t = EN) => String(dir || '').replace('/storage/emulated/0/', t('Internal storage: '));

/** The Save row's line. s: { save, connected, name, bytes, paused, dir }. */
export function saveText(s, t = EN) {
	if (!s.save)
		return t('Off: nothing is saved.');
	const named = s.connected && typeof s.name === 'string' && s.name !== '';
	if (named && s.paused === true) // Pause on the main screen's recording card stops this log as well (R11-A3)
		return t('Paused: nothing is saved to {n} until you resume the recording on the main screen.', { n: s.name });
	if (named)
		return t('Saving to {n}{kB} in {log_dir}', { n: s.name, kB: Number.isInteger(s.bytes) ? ` (${Math.trunc(s.bytes / 1000)} kB)` : '', log_dir: displayDir(s.dir, t) });
	return t('Saving starts with the next connection, in {log_dir}', { log_dir: displayDir(s.dir, t) });
}

/** The status line above the lines. */
export function statusLineText(s, t = EN) {
	const parts = [s.connected ? t('Connected.') : t('Not connected: no data comes in.'), t('Tap a UBX or RTCM line to see its decoded fields.')];
	if (s.droppedBytes > 0 || s.droppedLines > 0)
		parts.push(t('Not shown because the page could not keep up: {droppedBytes} bytes, {droppedLines} lines.', { droppedBytes: s.droppedBytes, droppedLines: s.droppedLines }));
	return parts.join(' ');
}

// ---- the event keys the page and the u-blox card read (lib/status_logic.dart absentIsUnknown) ----

const ABSENT_IS_UNKNOWN = ['rx_rate_hz', 'rx_bytes_per_s', 'rx_model', 'rx_fw', 'rx_hw', 'rx_protver', 'logfile_rx', 'logfile_rx_n_bytes', 'logfile_paused'];

/** The keys of `keys` after one engine event, as Dart's paramMap keeps them: a key the event carries takes its
 *  value; an event that describes a whole fix (isFixEvent) clears the absent-is-unknown keys it left out. */
export function paramsStep(prev, ev, keys) {
	if (!ev || typeof ev !== 'object' || Array.isArray(ev))
		return prev;
	const own = (k) => Object.prototype.hasOwnProperty.call(ev, k);
	const fix = own('lat') || own('fix_status') || own('pvt_source');
	const out = { ...prev };
	for (const k of keys) {
		if (own(k))
			out[k] = ev[k];
		else if (fix && ABSENT_IS_UNKNOWN.includes(k))
			out[k] = null;
	}
	return out;
}

/** An experimental feature may be used (lib/experimental.dart expAllowedOf for the untested ones: every feature this
 *  page gates is untested): the master switch and the feature's both on. @param {(k: string) => any} get */
export const expAllowed = (get, id) => get('exp_on') === true && get(`exp_${id}`) === true;

// ---- bytes across the bridge (base64: one string, never a list of bytes) ----

const B64 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';

/** @param {ArrayLike<number>} b */
export function b64Of(b) {
	let s = '';
	for (let i = 0; i < b.length; i += 3) {
		const n = (b[i] << 16) | ((b[i + 1] ?? 0) << 8) | (b[i + 2] ?? 0);
		s += B64[(n >> 18) & 63] + B64[(n >> 12) & 63] + (i + 1 < b.length ? B64[(n >> 6) & 63] : '=') + (i + 2 < b.length ? B64[n & 63] : '=');
	}
	return s;
}

/** The bytes of a base64 text; null when it is not base64. */
export function bytesOfB64(s) {
	if (typeof s !== 'string')
		return null;
	const t = s.replace(/[\r\n]/g, '');
	if (t.length % 4 || !/^[A-Za-z0-9+/]*={0,2}$/.test(t))
		return null;
	const pad = t.endsWith('==') ? 2 : t.endsWith('=') ? 1 : 0;
	const out = new Uint8Array((t.length / 4) * 3 - pad);
	let o = 0;
	for (let i = 0; i < t.length; i += 4) {
		const v = [0, 1, 2, 3].map((k) => (t[i + k] === '=' ? 0 : B64.indexOf(t[i + k])));
		const n = (v[0] << 18) | (v[1] << 12) | (v[2] << 6) | v[3];
		for (const x of [(n >> 16) & 255, (n >> 8) & 255, n & 255])
			if (o < out.length)
				out[o++] = x;
	}
	return out;
}

/** A byte[] as the bridge carries it ({"$b64": standard base64}, both ways); null for anything else. */
export function bytesOf(v) {
	if (!v || typeof v !== 'object' || Array.isArray(v) || typeof v.$b64 !== 'string')
		return null;
	return bytesOfB64(v.$b64);
}

/** The bytes of a picked file's answer (rx_pick_file: {name, data}); null when there are none. */
export const pickedBytes = (r) => (r && typeof r === 'object' ? bytesOf(r.data) : null);
