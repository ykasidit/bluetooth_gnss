// Recorded files (batray_merge phase 4; lib/recording_view.dart RecordedFilesScreen): the recordings in the log
// folder with kind, size and date, the file being written marked (engine events and session_info rec_files, R6-B2),
// one menu per file (Show on map, Share, Make a RINEX file, Rename, Delete), a selection with several actions, the
// space used. Share as GPX 1.1 / GPX 1.0 / KML is made in the page from the CSV (track-export-logic.js), RINEX from
// the raw file (rinex-logic.js), both read in 1 MiB pieces with progress and Cancel, written into share_tmp and
// shared. File names and the folder are shown here only, never logged.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { call, callOr, listen } from '../bridge.js';
import { tr } from '../lang.js';
import { pref } from '../prefs.js';
import { SHARE_FILES_MAX, exportName, exportResultText, localStamp, openNames, recEventStep, recSessionStep, recKindLabel, recKindMime, recLabel, recLayerFormat,
	recRenamePlan, recordedFiles, sessionRecFilesOf, shareOutcomeText, sizeText } from '../recording-logic.js';
import { rinexEpoch, rinexEpochsOf, rinexHeader, rinexName, rinexScan, rinexScanEpoch, rinexStats, rinexWrite, ubxScan } from '../rinex-logic.js';
import { CSV, GPX10, GPX11, KML, TRACK_FORMATS, csvEnd, csvFeed, csvReader, exportPoints, trackFormatLabel, trackFormatMime, trackStats,
	trackWriter, writerBegin, writerEnd, writerEndTrack, writerStartTrack, writerTake } from '../track-export-logic.js';
import { LAYERS_MAX } from '../track-layers-logic.js';
import { clearShareTmp, logFree, noSpace, readAt, readFile, shareFile, shareFiles, shareWrite } from '../track-files.js';
import { Flag, select, sleep } from '../sync.js';
import { button, card, dialog, el, notice, switchRow, syncKeyed } from '../ui.js';

const POLL_MS = 2000;
const cmp = (a, b) => (a < b ? -1 : a > b ? 1 : 0);
const FLUSH_CHARS = 64 * 1024;
const SUBJECT = () => tr('Bluetooth GNSS recording');

export class Cancelled extends Error {
	constructor() {
		super('cancelled');
		this.name = 'Cancelled';
	}
}

/** What the RINEX file is made from and what it is not; shown before Make. */
const rinexAboutText = () => tr('A RINEX 3.04 observation file from the raw measurements (UBX RXM-RAWX) in this receiver data file. Only u-blox receivers set to send RXM-RAWX have them; NMEA receivers do not. No navigation file is made. Made from the published u-blox and RINEX formats; the developer has not checked it against a receiver\'s own RAWX output.');

const formatSub = (f) => (f === GPX11 ? tr('Most map and GIS apps; speed and course as Garmin\'s track point extension')
	: f === GPX10 ? tr('Older apps; speed and course in each point')
		: f === KML ? tr('Google Earth; the path only (no time, speed or accuracy per point)') : tr('The recorded file unchanged, one file each'));

const displayDir = (d) => d.replace('/storage/emulated/0/', tr('Internal storage: '));

/** A job with a progress dialog and Cancel (Back and leaving the page cancel too): the job's result, or Cancelled.
 *  @param {string} title @param {number} total bytes to read @param {(signal: AbortSignal, progress: (d: number) => void) => Promise<any>} job
 *  @param {AbortSignal} signal */
export async function withProgress(title, total, job, signal) {
	const line = el('p', null, tr('{d} of {total} read', { d: sizeText(0), total: sizeText(total) }));
	const bar = /** @type {HTMLProgressElement} */ (el('progress', { max: '1', class: 'recprog' }));
	bar.value = 0;
	const progress = (d) => {
		line.textContent = tr('{d} of {total} read', { d: sizeText(d), total: sizeText(total) });
		bar.value = total > 0 ? Math.min(1, d / total) : 0;
	};
	const r = await select(signal, {
		job: (s) => job(s, progress),
		dlg: (s) => dialog(title, [line, bar], [['cancel', tr('Cancel')]], { signal: s }),
	});
	if (r.key === 'dlg')
		throw new Cancelled();
	return r.value;
}

/** Ask the format of the positions (Dart _askFormat); null when dismissed. */
async function askFormat(n, signal) {
	const body = [
		switchRow('track_speed', tr('GPX: include speed and course')),
		switchRow('track_accuracy', tr('GPX: include satellites, DOP and accuracy')),
		el('dl', { class: 'recfmt' }, ...TRACK_FORMATS.flatMap((f) => [el('dt', null, tr(trackFormatLabel(f))), el('dd', { class: 'dim' }, formatSub(f))])),
	];
	const title = n === 1 ? tr('Share the positions as') : tr('Share {n} position files as one file', { n });
	return dialog(title, body, [[null, tr('Cancel')], ...TRACK_FORMATS.map((f) => [f, tr(trackFormatLabel(f)), { main: f === GPX11 }])], { signal });
}

/** The CSVs as one GPX / KML file in share_tmp: the counts. */
async function exportTrack(csvs, format, name, signal, progress) {
	const w = trackWriter(format, { speed: pref('track_speed', true) !== false, accuracy: pref('track_accuracy', true) !== false });
	const st = trackStats();
	const job = { w, st, last: -1 };
	const out = shareFile(name);
	writerBegin(w, name);
	let done = 0;
	for (const f of csvs) {
		writerStartTrack(w, f.name);
		job.last = -1;
		const r = csvReader();
		// piece by piece: the writer's text goes out each 64 KB, never the whole file in memory
		for (let off = 0; ;) {
			const { b, total } = await readAt('log', f.name, off, signal);
			if (b.length === 0)
				break;
			off += b.length;
			exportPoints(job, csvFeed(r, st, b));
			if (w.size >= FLUSH_CHARS)
				await shareWrite(out, writerTake(w), signal);
			done += b.length;
			progress(done);
			if (off >= total)
				break;
		}
		exportPoints(job, csvEnd(r, st));
		writerEndTrack(w);
	}
	writerEnd(w);
	await shareWrite(out, writerTake(w), signal, true);
	return st;
}

/** The raw file as RINEX 3.04 in share_tmp (two passes): the counts, or null without RAWX. */
async function exportRinex(f, name, createdMs, signal, progress) {
	const st = rinexStats();
	const scan = rinexScan();
	let u = ubxScan();
	await readFile('log', f.name, (b, d) => {
		for (const e of rinexEpochsOf(u, st, b))
			rinexScanEpoch(scan, e);
		progress(d);
	}, signal);
	st.badEpochs = 0; // counted again by the second pass
	if (scan.epochs === 0)
		return null;
	st.unknownSignals = scan.unknownSignals;
	const out = shareFile(name);
	await shareWrite(out, rinexHeader(scan, createdMs), signal, true);
	const w = rinexWrite();
	u = ubxScan();
	let text = '';
	for (let off = 0; ;) {
		const { b, total } = await readAt('log', f.name, off, signal);
		if (b.length === 0)
			break;
		off += b.length;
		for (const e of rinexEpochsOf(u, st, b))
			text += rinexEpoch(w, scan, e);
		if (text.length > FLUSH_CHARS) {
			await shareWrite(out, text, signal);
			text = '';
		}
		progress(f.bytes + off);
		if (off >= total)
			break;
	}
	await shareWrite(out, text, signal, true);
	st.badChecksum = u.badChecksum;
	st.epochs = w.epochs;
	st.skipped = w.skipped;
	st.phaseClipped = w.phaseClipped;
	return st;
}

export const page = {
	id: 'recorded',
	title: 'Recorded files',
	menu: 25,
	icon: 'folder_open',
	async mount(root, ctx) {
		const { signal } = ctx;
		const st = { files: null, sel: new Set(), free: -1, logDir: '', keep: {}, session: new Set(), changed: new Flag(false) };
		const off = listen('engine', (ev) => {
			if (recEventStep(st.keep, ev))
				st.changed.set(true);
		});
		signal.addEventListener('abort', off, { once: true });
		const bar = el('div', { class: 'brow recbar' });
		const head = el('p', { class: 'dim', id: 'rec_head' });
		const list = el('div', { class: 'reclist', role: 'list' });
		root.append(bar, card('', head, list));
		const open = () => openNames(st.keep, st.session);
		const selected = () => (st.files || []).filter((f) => st.sel.has(f.name));

		// the bar's buttons and one row per file are kept while they show the same (final 2 F2): render runs at every
		// recorded row while recording, and a press on More or a tick box that spans it must still click
		const barKeep = new Map(), rowKeep = new Map();
		const toggle = (box, name) => {
			if (box.checked)
				st.sel.add(name);
			else
				st.sel.delete(name);
			render();
		};
		function fileRow(f, sub2) {
			const box = el('input', { type: 'checkbox', 'aria-label': f.name });
			box.addEventListener('change', () => toggle(box, f.name));
			return el('div', { class: 'row recrow', role: 'listitem', 'data-name': f.name }, el('label', { class: 'tick' }, box),
				el('div', { class: 'grow' }, el('div', { class: 'rt recname' }, ...f.name.split(/(?=_)/).map((x) => el('span', null, x))),
					el('div', { class: 'rs' }, `${tr(recKindLabel(f.kind))}, ${sizeText(f.bytes)}`, el('br'), sub2)),
				button(tr('More'), () => menuFor(f), { icon: 'more_vert', only: true }));
		}

		function render() {
			const files = st.files;
			const sel = selected();
			/** @type {[string, string, () => Node][]} */
			const items = [];
			if (sel.length === 0) {
				if (files && files.length)
					items.push(['selall', tr('Select all'), () => button(tr('Select all'), () => {
						for (const f of st.files || [])
							st.sel.add(f.name);
						render();
					}, { id: 'rec_selall', icon: 'select_all', only: true })]);
				items.push(['refresh', tr('Refresh'), () => button(tr('Refresh'), () => load(), { id: 'rec_refresh', icon: 'refresh', only: true })]);
			} else {
				const n = tr('{n} selected', { n: sel.length });
				items.push(['n', n, () => el('span', { class: 'recn', id: 'rec_n' }, n)],
					['selmap', tr('Show selected on map'), () => button(tr('Show selected on map'), () => showOnMap(selected()), { id: 'rec_selmap', icon: 'map', only: true })],
					['selshare', tr('Share selected'), () => button(tr('Share selected'), () => share(selected()), { id: 'rec_selshare', icon: 'share', only: true })],
					['seldel', tr('Delete selected'), () => button(tr('Delete selected'), () => del(selected()), { id: 'rec_seldel', icon: 'delete', only: true })],
					['selclear', tr('Clear selection'), () => button(tr('Clear selection'), () => {
						st.sel.clear();
						render();
					}, { id: 'rec_selclear', icon: 'close', only: true })]);
			}
			syncKeyed(bar, barKeep, items);
			if (files === null) {
				head.textContent = tr('Reading...');
				syncKeyed(list, rowKeep, []);
				return;
			}
			const now = open();
			const total = files.reduce((a, f) => a + f.bytes, 0);
			const headText = files.length === 0
				? tr('No recordings yet. Tap Record on the main screen while connected, or switch it on in Settings > Recording.')
				: tr('{files} file{s}, {total}.{free} Saved in {log_dir}.', { files: files.length, s: files.length === 1 ? '' : 's', total: sizeText(total),
					free: st.free >= 0 ? tr(' Free on this device: {f}.', { f: sizeText(st.free) }) : '', log_dir: displayDir(st.logDir) });
			if (head.textContent !== headText)
				head.textContent = headText;
			syncKeyed(list, rowKeep, files.map((f) => {
				const sub2 = localStamp(f.mtime) + (now.has(f.name) ? tr(', recording now') : '');
				return /** @type {[string, string, () => Node]} */ ([f.name, JSON.stringify([f.kind, f.bytes, sub2, tr('More')]), () => fileRow(f, sub2)]);
			}));
			for (const r of list.children) {
				const box = /** @type {HTMLInputElement} */ (r.querySelector('input'));
				const on = st.sel.has(/** @type {HTMLElement} */ (r).dataset.name || '');
				if (box && box.checked !== on)
					box.checked = on;
			}
		}

		async function load() {
			const l = await callOr('files_list', { dir: 'log' }, [], { signal });
			const dir = await callOr('get_log_dir', null, '', { signal });
			const free = await logFree(signal);
			if (signal.aborted)
				return;
			st.files = recordedFiles(l);
			st.logDir = typeof dir === 'string' ? dir : '';
			st.free = free;
			for (const n of [...st.sel])
				if (!st.files.some((f) => f.name === n))
					st.sel.delete(n);
			render();
		}

		async function menuFor(f) {
			const busy = open().has(f.name);
			const acts = [];
			if (recLayerFormat(f.kind) !== null)
				acts.push(['map', tr('Show on map')]);
			acts.push(['share', tr('Share')]);
			if (f.kind === 'raw')
				acts.push(['rinex', tr('Make a RINEX file')]);
			if (!busy)
				acts.push(['rename', tr('Rename')], ['delete', tr('Delete')]);
			const a = await dialog(f.name, busy ? [el('p', { class: 'dim' }, tr('recording now'))] : [],
				[[null, tr('Cancel')], ...acts], { signal });
			if (a === 'map')
				showOnMap([f]);
			else if (a === 'share')
				await share([f]);
			else if (a === 'rinex')
				await rinex(f);
			else if (a === 'rename')
				await rename(f);
			else if (a === 'delete')
				await del([f]);
		}

		function showOnMap(fs) {
			const drawable = fs.filter((f) => recLayerFormat(f.kind) !== null);
			if (!drawable.length) {
				notice(fs.some((f) => f.kind === 'corrections')
					? tr('A corrections data file is not a track. Choose a CSV, GPX, GeoJSON, KML or NMEA file.')
					: tr('The raw receiver data file is not a track. Choose a CSV, GPX, GeoJSON, KML or NMEA file.'));
				return;
			}
			if (drawable.length > LAYERS_MAX)
				notice(tr('At most {n} layers on the map. Remove one first.', { n: LAYERS_MAX }));
			ctx.go('fullmap', [], { layers: drawable.slice(0, LAYERS_MAX).map((f) => 'log:' + f.name).join('|') });
		}

		async function share(fs) {
			if (!fs.length)
				return;
			const csvs = fs.filter((f) => f.kind === 'positions');
			const raw = fs.filter((f) => f.kind !== 'positions'); // shared as they are
			let format = CSV;
			if (csvs.length) {
				const f = await askFormat(csvs.length, signal);
				if (f === null || signal.aborted)
					return;
				format = f;
			}
			if ((format === CSV ? fs.length : raw.length + 1) > SHARE_FILES_MAX) {
				notice(tr('At most {n} files can be shared at once. Select fewer.', { n: SHARE_FILES_MAX }));
				return;
			}
			let handed = false;
			try {
				let result = null;
				const files = [];
				if (format === CSV) {
					files.push(...fs.map((f) => ({ dir: 'log', name: f.name, mime: recKindMime(f.kind) })));
				} else {
					const total = csvs.reduce((a, f) => a + f.bytes, 0);
					const free = await logFree(signal);
					if (free >= 0 && free < 3 * total + 1000000) {
						notice(tr('Not enough free space to make the file (about {total} needed).', { total: sizeText(3 * total) }));
						return;
					}
					await clearShareTmp();
					const name = exportName(csvs.map((f) => f.name), format);
					const s = await withProgress(tr('Making the {format} file', { format: tr(trackFormatLabel(format)) }), total,
						(sg, progress) => exportTrack(csvs, format, name, sg, progress), signal);
					result = exportResultText(tr, s.points, s.segments, s.skipped);
					files.push({ dir: 'share_tmp', name, mime: trackFormatMime(format) }, ...raw.map((f) => ({ dir: 'log', name: f.name, mime: recKindMime(f.kind) })));
				}
				handed = true; // from here the file is the chosen app's: it stays until the next share or start
				const sent = await shareFiles(files, SUBJECT(), signal);
				if (result !== null && !signal.aborted)
					notice(shareOutcomeText(tr, !sent, result));
			} catch (e) {
				if (!(e instanceof Cancelled) && !signal.aborted)
					notice(noSpace(e) ? tr('Not enough free space on this device.') : tr('Could not share. See Report a problem in the menu.'));
			} finally {
				if (!handed)
					await clearShareTmp(); // a cancelled or failed export: its part made file goes
			}
		}

		async function rinex(f) {
			if (!(await dialog(tr('Make a RINEX file?'), [el('p', null, rinexAboutText())], [[false, tr('Cancel')], [true, tr('Make'), { main: true }]], { signal })))
				return;
			let handed = false;
			try {
				const free = await logFree(signal);
				if (free >= 0 && free < 3 * f.bytes + 1000000) {
					notice(tr('Not enough free space to make the file (about {total} needed).', { total: sizeText(3 * f.bytes) }));
					return;
				}
				await clearShareTmp();
				const name = rinexName(f.name);
				const s = await withProgress(tr('Making the RINEX file'), 2 * f.bytes, (sg, progress) => exportRinex(f, name, Date.now(), sg, progress), signal);
				if (s === null) {
					notice(tr('No raw measurements (UBX RXM-RAWX) in this file: nothing to write.'));
					return;
				}
				handed = true; // from here the file is the chosen app's: it stays until the next share or start
				const sent = await shareFiles([{ dir: 'share_tmp', name, mime: 'text/plain' }], SUBJECT(), signal);
				if (!signal.aborted)
					notice(shareOutcomeText(tr, !sent, tr('{n} epochs', { n: s.epochs })));
			} catch (e) {
				if (!(e instanceof Cancelled) && !signal.aborted)
					notice(noSpace(e) ? tr('Not enough free space on this device.') : tr('Could not share. See Report a problem in the menu.'));
			} finally {
				if (!handed)
					await clearShareTmp(); // a cancelled or failed export: its part made file goes
			}
		}

		async function rename(f) {
			const l = await callOr('files_list', { dir: 'log' }, null, { signal });
			if (!Array.isArray(l)) {
				notice(tr('Could not rename. See Report a problem in the menu.'));
				return;
			}
			const names = l.filter((e) => e && typeof e.name === 'string').map((e) => e.name);
			let text = recLabel(f.name);
			let err = null;
			for (;;) {
				const inp = /** @type {HTMLInputElement} */ (el('input', { type: 'text', id: 'rec_rename_field', maxlength: '64', autocomplete: 'off', spellcheck: 'false' }));
				inp.value = text;
				const body = [el('p', null, tr('Every file of this recording gets the name after its start time. The files stay in the same folder.')),
					el('label', { for: 'rec_rename_field' }, tr('Name')), inp, err ? el('div', { class: 'err', role: 'alert' }, err) : null];
				const ok = await dialog(tr('Rename the recording'), body, [[false, tr('Cancel')], [true, tr('Rename'), { main: true }]], { signal });
				if (!ok)
					return;
				text = inp.value;
				err = recRenamePlan(tr, f.name, text, names, open()).problem;
				if (err === null)
					break;
			}
			const plan = recRenamePlan(tr, f.name, text, names, open());
			if (plan.problem !== null) {
				notice(plan.problem);
				return;
			}
			for (const [from, to] of plan.moves) {
				try {
					await call('file_rename', { dir: 'log', from, to }, { signal });
				} catch {
					if (!signal.aborted)
						notice(tr('Could not rename. See Report a problem in the menu.'));
					break;
				}
			}
			st.sel.clear();
			await load();
		}

		async function del(fs) {
			const now = open();
			const gone = fs.filter((f) => !now.has(f.name));
			if (!gone.length) {
				notice(tr('A file being recorded cannot be deleted. Stop recording first.'));
				return;
			}
			const total = gone.reduce((a, f) => a + f.bytes, 0);
			const title = gone.length === 1 ? tr('Delete this file?') : tr('Delete {del} files?', { del: gone.length });
			const text = tr('{total}. This cannot be undone.{kept}', { total: sizeText(total), kept: gone.length < fs.length ? tr(' The file being recorded is kept.') : '' });
			if (!(await dialog(title, [el('p', null, text)], [[false, tr('Cancel')], [true, tr('Delete'), { main: true }]], { signal })))
				return;
			for (const f of gone)
				await callOr('file_delete', { dir: 'log', name: f.name }, false, { signal });
			st.sel.clear();
			await load();
		}

		render();
		await load();
		void watch();

		/** The open files: events at once, session_info every 2 s (R6-B2). */
		async function watch() {
			try {
				for (;;) {
					const info = await callOr('session_info', null, null, { signal });
					const s = sessionRecFilesOf(info);
					if (signal.aborted)
						return;
					const was = [...st.session].sort(cmp).join('\n');
					st.session = s;
					if (recSessionStep(st.keep, info))
						st.changed.set(true);
					if ([...s].sort(cmp).join('\n') !== was || st.changed.v)
						render();
					st.changed.set(false);
					await select(signal, { ev: (sg) => st.changed.wait(true, { signal: sg }), tick: (sg) => sleep(POLL_MS, sg) });
				}
			} catch (e) {
				if (!signal.aborted)
					throw e;
			}
		}
	},
};
