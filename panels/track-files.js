// Files of the recordings and the map's track layers through the Java shell (batray_merge phase 4; what dart:io and
// share_plus did for lib/recording_view.dart, lib/map_layers.dart and lib/track_layers.dart): a file read in 1 MiB
// pieces (file_read), the made file written into share_tmp (file_write) and shared (share_file / share_files), the
// share folder emptied before the next share and at the app's start (never right after one: the app the person
// picks reads the file after the chooser answered), a track file picked or opened with the app (pick_track_file / take_track_import, copied
// by Java into track_layers) and read into a layer. Names, paths and positions never reach a log.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { call, callOr } from './bridge.js';
import { layerEnd, layerFeed, layerFormatOf, layerReader, pickedName, pickedRefusal } from './track-layers-logic.js';

export const READ_LEN = 1 << 20; // file_read's most per call
const WRITE_AT = 1 << 20; // characters held before a file_write
const PICK_MS = 30 * 60 * 1000; // a picker waits for the person

/** @param {string} s base64 */
export function b64Bytes(s) {
	const bin = atob(typeof s === 'string' ? s : '');
	const b = new Uint8Array(bin.length);
	for (let i = 0; i < bin.length; i++)
		b[i] = bin.charCodeAt(i);
	return b;
}

/** @param {Uint8Array} b */
export function bytesB64(b) {
	let s = '';
	for (let i = 0; i < b.length; i += 0x8000)
		s += String.fromCharCode.apply(null, Array.from(b.subarray(i, i + 0x8000)));
	return btoa(s);
}

/** One piece of a file: { b: bytes from offset (empty at the end), total: the file's size }. @param {string} dir
 *  @param {string} name @param {number} offset @param {AbortSignal} signal */
export async function readAt(dir, name, offset, signal) {
	const a = await call('file_read', { dir, name, offset, len: READ_LEN }, { signal });
	return { b: b64Bytes(a && a.b64), total: a && Number.isFinite(a.total) ? a.total : 0 };
}

/** Every piece of a file, in order: onChunk(bytes, readSoFar). Returns the bytes read. A file that grows while it is
 *  read (the one being recorded) is read to the size it had at the last piece. @param {string} dir @param {string} name
 *  @param {(b: Uint8Array, done: number) => void} onChunk @param {AbortSignal} signal */
export async function readFile(dir, name, onChunk, signal) {
	let offset = 0;
	for (;;) {
		const a = await call('file_read', { dir, name, offset, len: READ_LEN }, { signal });
		const b = b64Bytes(a && a.b64);
		const total = a && Number.isFinite(a.total) ? a.total : 0;
		if (b.length === 0)
			return offset;
		offset += b.length;
		onChunk(b, offset);
		if (offset >= total)
			return offset;
	}
}

/** True when Java refused a file_write for want of room (shell_files.write). */
export const noSpace = (e) => !!e && typeof e.message === 'string' && e.message.includes('storage_full');

/** A text file made in share_tmp, written in pieces (the first write replaces an old file of that name). */
export function shareFile(name) {
	return { name, held: [], size: 0, started: false, enc: new TextEncoder() };
}

/** Write what is held once it is large, or always with force. @param {ReturnType<typeof shareFile>} f
 *  @param {string} text @param {AbortSignal} signal */
export async function shareWrite(f, text, signal, force = false) {
	if (text) {
		f.held.push(text);
		f.size += text.length;
	}
	if (!force && f.size < WRITE_AT)
		return;
	const b = f.enc.encode(f.held.join(''));
	f.held = [];
	f.size = 0;
	if (b.length === 0 && f.started)
		return;
	await call('file_write', { dir: 'share_tmp', name: f.name, b64: bytesB64(b), append: f.started }, { signal });
	f.started = true;
}

/** Removes what an earlier share left; never throws. Run before a new share and at the app's start, never right after
 *  share_file answers: it answers when the chooser is shown, and the chosen app opens the file later. */
export async function clearShareTmp() {
	const l = await callOr('files_list', { dir: 'share_tmp' }, [], { ms: 5000 });
	for (const e of Array.isArray(l) ? l : [])
		if (e && typeof e.name === 'string')
			await callOr('file_delete', { dir: 'share_tmp', name: e.name }, false, { ms: 5000 });
}

/** Share files ({dir, name, mime}); true when the share sheet was not closed without a choice. One file goes through
 *  share_file, several through share_files. @param {{ dir: string, name: string, mime: string }[]} files
 *  @param {string} subject @param {AbortSignal} signal */
export async function shareFiles(files, subject, signal) {
	const opts = { ms: PICK_MS, signal };
	const a = files.length === 1 ? await call('share_file', { ...files[0], subject }, opts) : await call('share_files', { files, subject }, opts);
	return !!(a && a.shared === true);
}

export const SHARE_CHARS_MAX = 100000; // Java's share_text cap (shell_logic): a longer text goes as a file

/** Shares a text: as text while one Android intent can carry it, else as a .txt file. @param {string} text
 *  @param {string} subject @param {string} fileName @param {AbortSignal} signal */
export async function shareText(text, subject, fileName, signal) {
	if (text.length <= SHARE_CHARS_MAX) {
		await call('share_text', { text, subject }, { ms: PICK_MS, signal });
		return;
	}
	await clearShareTmp();
	const f = shareFile(fileName);
	await shareWrite(f, text, signal, true);
	await shareFiles([{ dir: 'share_tmp', name: fileName, mime: 'text/plain' }], subject, signal);
}

/** Free bytes in the recordings' folder (usable_bytes); -1 when unknown. @param {AbortSignal} signal */
export async function logFree(signal) {
	const dir = await callOr('get_log_dir', null, '', { signal });
	if (typeof dir !== 'string' || dir === '')
		return -1;
	const n = await callOr('usable_bytes', { dir }, -1, { signal });
	return Number.isFinite(n) ? n : -1;
}

/** A track file read as a layer: { data, format } or { refusal } (the English text: notTrack / unreadable).
 *  @param {string} dir 'log' or 'track_layers' @param {string} name @param {AbortSignal} signal */
export async function readLayerFile(dir, name, signal) {
	let head;
	try {
		const a = await call('file_read', { dir, name, offset: 0, len: 1024 }, { signal });
		head = b64Bytes(a && a.b64);
	} catch (e) {
		if (signal.aborted)
			throw e;
		return { refusal: 'Could not read the file.' };
	}
	const format = layerFormatOf(name, head);
	if (format === null)
		return { refusal: 'Not a track file this app reads (GPX, KML, GeoJSON, NMEA or its own CSV).' };
	const r = layerReader(format);
	try {
		await readFile(dir, name, (b) => layerFeed(r, b), signal);
	} catch (e) {
		if (signal.aborted)
			throw e;
		return { refusal: 'Could not read the file.' };
	}
	return { data: layerEnd(r), format };
}

/** A picked or opened track file ({path, name} copied by Java, {error}, or null): { dir, name, title } to read with
 *  readLayerFile, { refusal } (English text), or null when nothing was chosen. */
export function pickedFile(r) {
	if (!r || typeof r !== 'object')
		return null;
	const no = pickedRefusal(r);
	if (no !== null)
		return { refusal: no };
	const title = typeof r.name === 'string' && r.name !== '' ? r.name : null; // null: "A file you chose"
	return { dir: 'track_layers', name: pickedName(r), title };
}

/** The person picks a track file for the map (pick_track_file). @param {AbortSignal} signal */
export async function pickTrackFile(signal) {
	return pickedFile(await callOr('pick_track_file', null, null, { ms: PICK_MS, signal }));
}

/** A track file opened with or shared to the app, once (take_track_import; the 2 s poll). @param {AbortSignal} signal */
export async function takeTrackImport(signal) {
	return pickedFile(await callOr('take_track_import', null, null, { signal }));
}
