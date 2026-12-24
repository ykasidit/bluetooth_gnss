// Track recording (batray_merge phase 4; the port of lib/recording_logic.dart): the options sent to the service (Java
// track_rules reads them), which files of the logs folder are recordings, their list, a rename of a whole recording,
// and the texts the screens show (made with the tr() the caller passes). Pure: no DOM, no IO.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { recArgs, recGateArgs } from './connect-args-logic.js';
import { trackFormatExt } from './track-export-logic.js';

/** @typedef {(en: string, args?: Record<string, any>) => string} Tr */

/** "Every fix" and the offered intervals in seconds (Java track_rules.INTERVALS_S). */
export const REC_INTERVALS = [0, 1, 2, 5, 10, 30, 60];
export const REC_MIN_SPEEDS = [0, 2, 5, 10, 20, 50]; // km/h, 0 = off
export const REC_MAX_FILE_MBS = [0, 10, 50, 100, 500, 1000]; // 0 = no limit
export const REC_SPACE_MBS = [0, 200, 500, 1000, 2000, 5000, 10000]; // 0 = no cap
export const REC_GATE_ACC_CMS = [0, 2, 5, 10, 50, 100, 200, 500, 1000]; // 0 = off
export const REC_GATE_FIXES = ['any', 'dgnss', 'float', 'fixed'];
export const REC_GATE_AGE_SS = [0, 1, 2, 5, 10, 30, 60]; // 0 = off

/** The files a recording writes (WP12), one switch each under 'log_bt_rx', with their defaults (Java
 *  track_files.from_args): the location CSV and the raw log as before, the rest off. */
export const REC_FILE_TYPES = { rec_csv: true, rec_raw: true, rec_gpx: false, rec_geojson: false, rec_kml: false, rec_nmea: false };

/** The file switches as sent to the service; get(key) is the stored value or null. @param {(k: string) => any} get */
export function recTypes(get) {
	const o = {};
	for (const [k, d] of Object.entries(REC_FILE_TYPES)) {
		const v = get(k);
		o[k] = typeof v === 'boolean' ? v : d;
	}
	return o;
}

/** Some file is switched on: with none, recording on records nothing. */
export const recAnyType = (t) => Object.values(t).some((v) => v === true);

/** Neither the location CSV nor a GPX / KML file: a recording cannot be shared as GPX or KML. */
export const recNoShareable = (t) => t.rec_csv !== true && t.rec_gpx !== true && t.rec_kml !== true;

/** The connect args of the recording options: connect-args-logic.js's (one builder). */
export { recArgs, recGateArgs };

export const recGateOn = (a) => a.rec_gate_acc_cm !== 0 || a.rec_gate_fix !== 'any' || a.rec_gate_age_s !== 0;

/** The kinds of recorded file, by the end of their name. */
const SUFFIX_KIND = {
	'location.csv': 'positions', 'rx.txt': 'raw', 'track.gpx': 'gpx', 'track.geojson': 'geojson',
	'track.kml': 'kml', 'receiver.nmea': 'nmea', 'rtcm.bin': 'corrections',
};
export const REC_KINDS = ['positions', 'raw', 'gpx', 'geojson', 'kml', 'nmea', 'corrections'];

/** The characters a name given on the Recorded files page may have (Java track_rules.LABEL_CHARS). */
const LABEL_CHARS = '[\\p{L}\\p{N} ._-]';
export const REC_LABEL_MAX = 64;

// <stamp>(_roll)(_name)_<kind>: group 1 the recording's stem, 2 the given name, 3 the kind
const RECORDED = new RegExp('^(\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}(?:_\\d+)?)(?:_(' + LABEL_CHARS + '{1,' + REC_LABEL_MAX
	+ '}))?_(rx\\.txt|location\\.csv|track\\.gpx|track\\.geojson|track\\.kml|receiver\\.nmea|rtcm\\.bin)$', 'u');

/** The kind of a recording's file, null for the trace and anything else. @param {string} name */
export function recordedKind(name) {
	const m = RECORDED.exec(name);
	return m ? SUFFIX_KIND[m[3]] : null;
}

/** The recording a file belongs to (stamp and roll number); null if not a recording. */
export function recStem(name) {
	const m = RECORDED.exec(name);
	return m ? m[1] : null;
}

/** The name the person gave, or "". */
export function recLabel(name) {
	const m = RECORDED.exec(name);
	return m && m[2] !== undefined ? m[2] : '';
}

/** A text's length in UTF-8 bytes. */
const utf8Bytes = (s) => [...s].reduce((n, c) => n + (c < '\u0080' ? 1 : c < '\u0800' ? 2 : c.length === 2 ? 4 : 3), 0);

/** A file name's limit in UTF-8 bytes (shell_logic.NAME_BYTES_MAX). */
const FILE_NAME_BYTES_MAX = 255;
/** Files one share takes (shell_logic.SHARE_FILES_MAX). */
export const SHARE_FILES_MAX = 100;

/** Why label cannot be a recording's name, or null when it can (after trimming). t = tr(). @param {Tr} t
 *  @param {string} label */
export function recLabelProblem(t, label) {
	const s = label.trim();
	if (s === '')
		return t('Type a name.');
	if ([...s].length > REC_LABEL_MAX)
		return t('At most {n} characters.', { n: REC_LABEL_MAX });
	if (!new RegExp('^' + LABEL_CHARS + '+$', 'u').test(s))
		return t('Letters, digits, space, dot, dash and underscore only.');
	if (/^\d+$/.test(s))
		return t('A name of digits only is taken for a file number. Add a letter.');
	if (s.startsWith('.') || s.endsWith('.'))
		return t('A name cannot start or end with a dot.');
	return null;
}

const cmp = (a, b) => (a < b ? -1 : a > b ? 1 : 0);

/** The files of target's recording renamed to label: { moves: [from, to][], problem: text|null }; refused while one
 *  is being written, when a new name is taken, or when nothing changes. @param {Tr} t @param {string} target
 *  @param {string} label @param {Iterable<string>} existing every name in the folder @param {Set<string>} open */
export function recRenamePlan(t, target, label, existing, open) {
	const p = recLabelProblem(t, label);
	if (p !== null)
		return { moves: [], problem: p };
	const stem = recStem(target);
	if (stem === null)
		return { moves: [], problem: t('This is not a recording.') };
	const l = label.trim();
	const names = new Set(existing);
	const group = [...names].filter((n) => recStem(n) === stem).sort(cmp);
	if (group.some((n) => open.has(n)))
		return { moves: [], problem: t('A recording being written cannot be renamed. Stop recording first.') };
	const moves = [];
	for (const n of group) {
		const to = `${stem}_${l}_${RECORDED.exec(n)[3]}`;
		if (to !== n)
			moves.push([n, to]);
	}
	if (!moves.length)
		return { moves: [], problem: t('The recording already has this name.') };
	if (moves.some(([, to]) => utf8Bytes(to) > FILE_NAME_BYTES_MAX))
		return { moves: [], problem: t('This name is too long. Make it shorter.') };
	const froms = new Set(moves.map(([f]) => f));
	for (const [, to] of moves)
		if (names.has(to) && !froms.has(to))
			return { moves: [], problem: t('A file with this name is already there.') };
	return { moves, problem: null };
}

/** The card's line about positions the gate held back; null when the gate is off. @param {Tr} t */
export function recGateText(t, gated, why) {
	if (!Number.isInteger(gated))
		return null;
	const reason = why === 'accuracy' ? t('accuracy not good enough') : why === 'fix' ? t('fix type not good enough') : why === 'age' ? t('corrections too old or missing') : '';
	return reason === '' ? t('Recording only good positions: {n} held back so far.', { n: gated })
		: t('Recording only good positions: {n} held back so far, now: {reason}.', { n: gated, reason });
}

export function recKindLabel(k) {
	return {
		positions: 'Positions (CSV)', raw: 'Receiver data (raw)', gpx: 'Track (GPX)', geojson: 'Track (GeoJSON)',
		kml: 'Track (KML)', nmea: 'Receiver NMEA', corrections: 'Corrections data (RTCM)',
	}[k];
}

/** The short name of a file kind on the recording card. @param {Tr} t */
export function recKindShort(t, k) {
	return { positions: 'CSV', raw: t('raw'), gpx: 'GPX', geojson: 'GeoJSON', kml: 'KML', nmea: 'NMEA', corrections: 'RTCM' }[k];
}

/** A kind the map draws, as a layer format; null for the raw log and the corrections data (any bytes). */
export function recLayerFormat(k) {
	return { positions: 'csv', raw: null, gpx: 'gpx', geojson: 'geojson', kml: 'kml', nmea: 'nmea', corrections: null }[k] ?? null;
}

export function recKindMime(k) {
	return {
		positions: 'text/csv', raw: 'text/plain', gpx: 'application/gpx+xml', geojson: 'application/geo+json',
		kml: 'application/vnd.google-earth.kml+xml', nmea: 'text/plain', corrections: 'application/octet-stream',
	}[k];
}

/** Recordings only, newest first (by name: the stamp is the start time; then the modification).
 *  @param {{ name: string, bytes: number, mtime_ms: number }[]} entries files_list's answer */
export function recordedFiles(entries) {
	const l = [];
	for (const e of Array.isArray(entries) ? entries : []) {
		if (!e || typeof e.name !== 'string')
			continue;
		const kind = recordedKind(e.name);
		if (kind !== null)
			l.push({ name: e.name, bytes: Number.isFinite(e.bytes) ? e.bytes : 0, mtime: Number.isFinite(e.mtime_ms) ? e.mtime_ms : 0, kind });
	}
	l.sort((a, b) => cmp(b.name, a.name) || b.mtime - a.mtime);
	return l;
}

/** Dart's toStringAsFixed for the sizes shown (half away from zero at the shown digit, as printf of the exact
 *  value; equal to toFixed for these magnitudes). */
const fixed = (v, d) => v.toFixed(d);

export function sizeText(bytes) {
	if (bytes < 1000)
		return `${bytes} B`;
	if (bytes < 10000)
		return `${fixed(bytes / 1000, 1)} kB`;
	if (bytes < 1000000)
		return `${Math.round(bytes / 1000)} kB`;
	if (bytes < 1000000000)
		return `${fixed(bytes / 1000000, 1)} MB`;
	return `${fixed(bytes / 1000000000, 2)} GB`;
}

/** What the raw recorder (Java raw_rec, raw_status) keeps now: { text, warn }. @param {Tr} t @param {any} st */
export function rawKeptText(t, st) {
	if (!st || typeof st !== 'object' || !Number.isFinite(st.bytes))
		return { text: '', warn: false };
	if (st.on === true && st.full === true)
		return { text: t('Not being kept for now: the storage is nearly full or could not be written. Tried again every minute.'), warn: true };
	if (st.bytes <= 0)
		return { text: t('Nothing is kept yet.'), warn: false };
	const from = Number.isFinite(st.oldest_ms) && st.oldest_ms > 0 ? localStamp(st.oldest_ms) : null;
	return { text: from === null ? t('Kept now: {size}', { size: sizeText(st.bytes) }) : t('Kept now: {size}, since {time}', { size: sizeText(st.bytes), time: from }), warn: false };
}

const two = (v) => String(v).padStart(2, '0');

/** Local date and time to the minute: 2026-12-08 07:52 @param {number} ms */
export function localStamp(ms) {
	const l = new Date(ms);
	return `${l.getFullYear()}-${two(l.getMonth() + 1)}-${two(l.getDate())} ${two(l.getHours())}:${two(l.getMinutes())}`;
}

export const REC_OFF = 'off', REC_ON = 'on', REC_PAUSED = 'paused';

const named = (v) => typeof v === 'string' && v !== '' && v !== 'none';
const isOpen = (location, files) => named(location) || (Array.isArray(files) && files.some(named));

/** From the service's event keys: logfile_location (the CSV) or logfile_files (every file, WP12) is there only
 *  while a recording is open. */
export function recState(location, paused, files) {
	if (!isOpen(location, files))
		return REC_OFF;
	return paused === true ? REC_PAUSED : REC_ON;
}

/** The card's state: the position events' own keys, else (no position yet on this link) the session's word. */
export function cardRecState(location, paused, session, files) {
	return isOpen(location, files) ? recState(location, paused, files) : session;
}

/** The open files from the event keys (WP12): [name, bytes|null] in the service's order; anything not a name is
 *  skipped, a size that is not a number is unknown. */
export function recOpenFiles(names, sizes) {
	if (!Array.isArray(names))
		return [];
	const out = [];
	for (let i = 0; i < names.length; i++) {
		const n = names[i];
		if (!named(n))
			continue;
		const b = Array.isArray(sizes) && i < sizes.length && Number.isInteger(sizes[i]) ? sizes[i] : null;
		out.push([n, b]);
	}
	return out;
}

/** From the service's session_info while not connected: the recording kept over a lost link. */
export function sessionRecOf(info) {
	if (!info || typeof info !== 'object' || info.recording !== true)
		return REC_OFF;
	return info.rec_paused === true ? REC_PAUSED : REC_ON;
}

/** The names of the files the running session is writing, from session_info (R6-B2): the event keys come only with a
 *  position. Empty when it is not recording; anything not a name is skipped. */
export function sessionRecFilesOf(info) {
	if (!info || typeof info !== 'object' || info.recording !== true || !Array.isArray(info.rec_files))
		return new Set();
	return new Set(info.rec_files.filter((n) => typeof n === 'string' && n !== ''));
}

/** The Connecting screen's line; null = nothing to say. @param {Tr} t */
export function connectingRecText(t, s) {
	return s === REC_ON ? t('Recording is on. Positions are saved again when the receiver is connected.') : s === REC_PAUSED ? t('Recording is paused.') : null;
}

/** The card's title (English: the shell translates). */
export function recTitle(s) {
	return s === REC_ON ? 'Recording' : s === REC_PAUSED ? 'Recording paused' : 'Not recording';
}

/** The card's detail; with the open files known (WP12) each is listed by kind and size. @param {Tr} t */
export function recDetail(t, s, locBytes, rxBytes, files = []) {
	if (s === REC_OFF)
		return t('Turn recording on to save the track and the receiver\'s data to files.');
	const resume = s === REC_PAUSED ? t('. Nothing is saved until you resume.') : '';
	if (files.length)
		return files.map(([n, b]) => `${recKindShort(t, recordedKind(n) ?? 'raw')} ${b === null ? '-' : sizeText(b)}`).join(', ') + resume;
	const loc = Number.isInteger(locBytes) ? sizeText(locBytes) : '-';
	const rx = Number.isInteger(rxBytes) ? sizeText(rxBytes) : '-';
	return t('Positions {loc}, receiver data {rx}{resume}', { loc, rx, resume });
}

/** The shared file's name: the recording's own name with the format's extension; several recordings in one file are
 *  named by the newest of them. */
export function exportName(srcNames, f) {
	const ext = trackFormatExt(f);
	const first = srcNames.length === 0 ? 'track' : srcNames[0].replace(/_(location\.csv|track\.gpx|track\.geojson|track\.kml)$/, '');
	return srcNames.length > 1 ? `${first}_and_${srcNames.length - 1}_more.${ext}` : `${first}.${ext}`;
}

/** What is said after the share sheet closed: "Shared" only when it was not closed without a choice (R13-A9).
 *  made is what the file holds. @param {Tr} t */
export const shareOutcomeText = (t, dismissed, made) => (dismissed ? t('Not shared: {result}', { result: made }) : t('Shared: {result}', { result: made }));

/** @param {Tr} t */
export function exportResultText(t, points, segments, skipped) {
	const p = t('{points} point{s} in {segments} segment{s2}', { points, s: points === 1 ? '' : 's', segments, s2: segments === 1 ? '' : 's' });
	return skipped > 0 ? t('{p}; {skipped} damaged row{s} skipped', { p, skipped, s: skipped === 1 ? '' : 's' }) : p;
}

/** The open names of the running recording: the event keys and the session's own word (Recorded files' _open). */
export function openNames(ev, sessionFiles) {
	const out = new Set();
	for (const k of ['logfile_location', 'logfile_rx'])
		if (typeof ev[k] === 'string' && ev[k] !== '')
			out.add(ev[k]);
	for (const [n] of recOpenFiles(ev.logfile_files, []))
		out.add(n);
	for (const n of sessionFiles)
		out.add(n);
	return out;
}

/** The recording keys of the engine events (paramMap's), kept between events: a fix event clears the logfile_* keys
 *  it leaves out (status_logic absentIsUnknown); rec_gated / rec_gate_why are kept until replaced. Returns whether
 *  something changed. @param {Record<string, any>} keep @param {any} ev */
export const REC_EVENT_KEYS = ['logfile_location', 'logfile_location_n_bytes', 'logfile_rx', 'logfile_rx_n_bytes', 'logfile_paused',
	'logfile_files', 'logfile_files_n_bytes', 'rec_gated', 'rec_gate_why'];
const ABSENT_IS_UNKNOWN = REC_EVENT_KEYS.slice(0, 7);

/** No event comes after a session ends: once session_info says nothing is recorded the kept keys go, or a closed
 *  recording stays "recording now" (final 11 F1). Returns whether something changed. @param {Record<string, any>} keep */
export function recSessionStep(keep, info) {
	if (!info || typeof info !== 'object' || sessionRecOf(info) !== REC_OFF)
		return false; // no answer says nothing
	const had = REC_EVENT_KEYS.filter((k) => keep[k] !== undefined && keep[k] !== null);
	for (const k of had)
		keep[k] = null;
	return had.length > 0;
}

export function recEventStep(keep, ev) {
	if (!ev || typeof ev !== 'object' || Array.isArray(ev))
		return false;
	let changed = false;
	const fix = 'lat' in ev || 'fix_status' in ev || 'pvt_source' in ev;
	for (const k of REC_EVENT_KEYS) {
		if (k in ev) {
			if (JSON.stringify(keep[k]) !== JSON.stringify(ev[k]))
				changed = true;
			keep[k] = ev[k];
		} else if (fix && ABSENT_IS_UNKNOWN.includes(k) && keep[k] !== undefined && keep[k] !== null) {
			keep[k] = null;
			changed = true;
		}
	}
	return changed;
}
