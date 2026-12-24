// Settings > Recording (WP-P1a; lib/recording_view.dart RecordingSettings, RecFileTypes, RecGateSettings): the
// recording switch, the files a recording writes, the position interval, speed, file size and space options, "Record
// only good positions" and the GPX extras. They apply from the next connection or the next Record. Below them the raw
// data of the last 24 hours (Java raw_rec): its switch (works at once), what is kept now, Share and Delete.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { call, callOr } from '../bridge.js';
import { tr } from '../lang.js';
import { rawKeptText, sizeText } from '../recording-logic.js';
import { every, select } from '../sync.js';
import { clearShareTmp, shareFiles } from '../track-files.js';
import { brief, button, card, choiceRow, dialog, el, notice, switchRow } from '../ui.js';
import { Cancelled, withProgress } from './recorded.js';
import {
	REC_FILE_TYPES, REC_GATE_ACC_CMS, REC_GATE_AGE_SS, REC_GATE_FIXES, REC_INTERVALS, REC_MAX_FILE_MBS, REC_MIN_SPEEDS, REC_SPACE_MBS, displayDir,
	gateAccLabel, gateAgeLabel, gateFixLabel, intervalLabel, maxFileLabel, minSpeedLabel, recTypeLabel, recTypeSub, recTypes,
	recTypesWarning, spaceLabel,
} from '../settings-logic.js';
import { lenUnitOf } from '../coord-format-logic.js';
import { followSections, get, linkRow, phraseText, renderSection, runQuiet, section } from './settings-ui.js';

const TYPE_KEYS = Object.keys(REC_FILE_TYPES);

function typeRows(dir) {
	const on = get('log_bt_rx') === true;
	const warn = recTypesWarning(tr, recTypes(get), on);
	const rows = TYPE_KEYS.map((k) => {
		const r = switchRow(k, recTypeLabel(tr, k), recTypeSub(tr, k));
		r.classList.add('sub');
		return r;
	});
	return [
		switchRow('log_bt_rx', phraseText('Save a log of positions and receiver data'), tr('Saving to {log_dir}. Also switched on and off on the main screen.', { log_dir: displayDir(tr, dir.v) })),
		el('div', { class: 'row sub rt' }, tr('Files a recording writes')),
		...rows,
		warn ? el('div', { class: 'row sub warnline', role: 'note', id: 'rec_types_warn' }, warn) : null,
	];
}

function gateRows() {
	const u = lenUnitOf(get('len_unit'));
	return [
		el('div', { class: 'row col' }, el('div', { class: 'rt' }, tr('Record only good positions')),
			el('div', { class: 'rs' }, tr('A position that misses a check below is left out of the CSV, GPX, GeoJSON and KML files. An unknown value does not pass. The receiver data and NMEA files keep everything.'))),
		choiceRow('rec_gate_acc_cm', tr('Accuracy better than'), REC_GATE_ACC_CMS.map((c) => [c, gateAccLabel(tr, c, u)])),
		choiceRow('rec_gate_fix', tr('Fix type at least'), REC_GATE_FIXES.map((f) => [f, gateFixLabel(tr, f)])),
		choiceRow('rec_gate_age_s', tr('Correction age'), REC_GATE_AGE_SS.map((s) => [s, gateAgeLabel(tr, s)])),
	];
}

async function readDir(dir, sect, signal) {
	dir.v = String(await callOr('get_log_dir', null, '', { signal }) || '');
	if (signal.aborted)
		return;
	renderSection(sect);
}

const RAW_POLL_MS = 5000, RAW_MADE_MS = 30 * 60 * 1000;

/** The copy to share, made by Java; its progress is in raw_status. A stop from the dialog or the page ends it there. */
async function rawCopy(signal, progress) {
	async function tick() {
		const st = await callOr('raw_status', null, null, { signal });
		if (!signal.aborted && st && Number.isFinite(st.export_done))
			progress(st.export_done);
	}
	try {
		const r = await select(signal, {
			made: (s) => call('raw_export', null, { ms: RAW_MADE_MS, signal: s }),
			tick: (s) => every(500, tick, { signal: s }),
		});
		return r.value;
	} finally {
		if (signal.aborted)
			void callOr('raw_export_cancel', null, null);
	}
}

/** The raw data's card: { node, run(): follows what is kept until the page is left }. @param {AbortSignal} signal */
function rawCard(signal) {
	const kept = el('div', { class: 'rs', id: 'raw_kept' });
	let last = null;
	const share = button(tr('Share...'), () => shareRaw(), { id: 'raw_share', disabled: true });
	const del = button(tr('Delete now'), () => deleteRaw(), { id: 'raw_delete', disabled: true });

	async function refresh() {
		const st = await callOr('raw_status', null, null, { signal });
		if (signal.aborted)
			return;
		last = st;
		const k = rawKeptText(tr, st);
		if (kept.textContent !== k.text)
			kept.textContent = k.text;
		kept.classList.toggle('warnline', k.warn);
		share.disabled = del.disabled = !(st && st.bytes > 0);
	}

	async function deleteRaw() {
		const size = sizeText(last ? last.bytes : 0);
		if (!(await dialog(tr('Delete the raw data kept now?'), [el('p', null, tr('{size} of raw data. This cannot be undone. Your recorded files stay.', { size }))],
			[[false, tr('Cancel')], [true, tr('Delete'), { main: true }]], { signal })))
			return;
		const r = await callOr('raw_delete', null, null, { ms: 60000, signal });
		if (signal.aborted)
			return;
		notice(r ? tr('Raw data deleted.') : tr('Could not delete it now. Try again in a minute.'));
		await refresh();
	}

	async function shareRaw() {
		if (!(await dialog(tr('Share the raw receiver data?'), [
			el('p', null, tr('One .gz file with everything the receiver sent in the time kept, exactly as it came (NMEA, UBX). A DEMO replay is left out.')),
			el('p', { class: 'warnline' }, tr('It holds your positions and their times: whoever gets the file can see where you were.')),
		], [[false, tr('Cancel')], [true, tr('Share...'), { main: true }]], { signal })))
			return;
		try {
			await clearShareTmp();
			const r = await withProgress(tr('Making the file'), last ? last.bytes : 0, rawCopy, signal);
			if (!r || typeof r.name !== 'string') {
				notice(r && r.error === 'storage_full' ? tr('Not enough free space on this device.')
					: r && r.error === 'empty' ? tr('The receiver has sent nothing in the time kept.') : tr('Could not share. See Report a problem in the menu.'));
				return;
			}
			await shareFiles([{ dir: 'share_tmp', name: r.name, mime: 'application/gzip' }], tr('Bluetooth GNSS raw receiver data'), signal);
		} catch (e) {
			if (!(e instanceof Cancelled) && !signal.aborted)
				notice(tr('Could not share. See Report a problem in the menu.'));
		}
	}

	const node = card(null,
		switchRow('raw_keep', phraseText('Keep the last 24 hours of raw data'), brief('Everything to and from the receiver, positions included. It stays inside the app.',
			'The exact bytes the receiver and the corrections source sent, and what was sent to them, before any decoding, so that a better version of the app can decode them again. Your positions are in them. Other apps cannot read them, they are in no backup, and the app sends them nowhere by itself. The oldest go after 24 hours, over 500 MB, or when the storage is nearly full. Off: nothing new is kept; what is there still goes at 24 hours, or at the next start of the app after that.'),
		{ onChange: () => refresh() }),
		kept, el('div', { class: 'row' }, share, del));
	return { node, run: () => every(RAW_POLL_MS, refresh, { signal, first: 0 }) };
}

export async function mountRecording(root, ctx) {
	const { signal } = ctx;
	const dir = { v: '' };
	const types = section(['log_bt_rx', ...TYPE_KEYS], () => typeRows(dir));
	const gate = section(['len_unit'], gateRows);
	root.append(card(null, types.node,
		choiceRow('rec_interval_s', tr('Position every'), REC_INTERVALS.map((s) => [s, intervalLabel(tr, s)])),
		choiceRow('rec_min_speed_kmh', tr('Only when moving faster than'), REC_MIN_SPEEDS.map((k) => [k, minSpeedLabel(tr, k)])),
		choiceRow('rec_max_file_mb', tr('Largest file'), REC_MAX_FILE_MBS.map((m) => [m, maxFileLabel(tr, m)])),
		choiceRow('rec_space_mb', tr('Space for recordings'), REC_SPACE_MBS.map((m) => [m, spaceLabel(tr, m)])),
		gate.node,
		el('div', { class: 'row rs' }, tr('These apply from the next connection or the next Record. The receiver data and NMEA files are not filtered by the position interval, speed or quality.')),
		switchRow('track_speed', tr('GPX: include speed and course')),
		switchRow('track_accuracy', tr('GPX: include satellites, DOP and accuracy')),
		linkRow(tr('Recorded files'), tr('Share, show on the map, or delete'), () => ctx.go('recorded'), { id: 'go_recorded' }),
	));
	const raw = rawCard(signal);
	root.append(raw.node);
	void runQuiet(() => readDir(dir, types, signal), signal);
	void runQuiet(raw.run, signal);
	await followSections([types, gate], signal);
}
