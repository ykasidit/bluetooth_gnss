// Settings > Recording (WP-P1a; lib/recording_view.dart RecordingSettings, RecFileTypes, RecGateSettings): the
// recording switch, the files a recording writes, the position interval, speed, file size and space options, "Record
// only good positions" and the GPX extras. They apply from the next connection or the next Record.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { callOr } from '../bridge.js';
import { tr } from '../lang.js';
import { card, choiceRow, el, switchRow } from '../ui.js';
import {
	REC_FILE_TYPES, REC_GATE_ACC_CMS, REC_GATE_AGE_SS, REC_GATE_FIXES, REC_INTERVALS, REC_MAX_FILE_MBS, REC_MIN_SPEEDS, REC_SPACE_MBS, displayDir,
	gateAccLabel, gateAgeLabel, gateFixLabel, intervalLabel, lenUnitOf, maxFileLabel, minSpeedLabel, recTypeLabel, recTypeSub, recTypes,
	recTypesWarning, spaceLabel,
} from '../settings-logic.js';
import { followSections, get, linkRow, phraseText, renderSection, runQuiet, section } from './settings-ui.js';
import { PAGES } from './registry.js';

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

/** The Recorded files page: its id is another worker's (lib/recording_view.dart RecordedFilesScreen). */
function openRecorded(ctx) {
	const p = PAGES.find((x) => ['recorded', 'recorded_files', 'files'].includes(x.id));
	if (p)
		ctx.go(p.id, []);
}

async function readDir(dir, sect, signal) {
	dir.v = String(await callOr('get_log_dir', null, '', { signal }) || '');
	if (signal.aborted)
		return;
	renderSection(sect);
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
		linkRow(tr('Recorded files'), tr('Share, show on the map, or delete'), () => openRecorded(ctx), { id: 'go_recorded' }),
	));
	void runQuiet(() => readDir(dir, types, signal), signal);
	await followSections([types, gate], signal);
}
