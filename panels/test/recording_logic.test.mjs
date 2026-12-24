// Track recording logic (the port of test/track_log_test.dart "recording logic", test/track_files_test.dart "logic",
// test/wp18_test.dart names and the gate, test/review_r6b_test.dart R6-B2): the options sent, which files are
// recordings, the rename plan, the card's texts, the open files from the events and from session_info.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import * as R from '../recording-logic.js';
import { trIn } from '../i18n-logic.js';
import { APP_DEFAULTS } from '../settings-tables.js';

const t = (en, a) => trIn('en', en, a);
const tja = (en, a) => trIn('ja', en, a);
const getter = (o) => (k) => (Object.prototype.hasOwnProperty.call(o, k) ? o[k] : null);
const STAMP = '2026-12-08_00-52-05';

test('options: offered values only', () => {
	const a = R.recArgs(getter({ rec_interval_s: 5, rec_min_speed_kmh: 7, rec_max_file_mb: 100, rec_space_mb: 2000 }));
	assert.deepEqual(Object.fromEntries(Object.entries(a).filter(([, v]) => typeof v === 'number')),
		{ rec_interval_s: 5, rec_min_speed_kmh: 0, rec_max_file_mb: 100, rec_space_mb: 2000, rec_gate_acc_cm: 0, rec_gate_age_s: 0 });
	const z = R.recArgs(getter({ rec_interval_s: 0, rec_min_speed_kmh: '0', rec_max_file_mb: 0, rec_space_mb: 'x' }));
	assert.deepEqual(new Set(Object.values(z).filter((v) => typeof v === 'number')), new Set([0]));
	assert.equal(R.recArgs(getter({ rec_interval_s: '10' })).rec_interval_s, 10, "int.tryParse of a stored string");
	assert.equal(R.recArgs(getter({})).track_speed, true);
	assert.equal(R.recArgs(getter({ track_accuracy: false })).track_accuracy, false);
});

test('file types: CSV and raw on by default, the app defaults agree, a non-switch value is the default', () => {
	assert.deepEqual(R.recTypes(getter({})), R.REC_FILE_TYPES);
	const a = R.recArgs(getter({}));
	for (const [k, v] of Object.entries(R.REC_FILE_TYPES)) {
		assert.equal(a[k], v, k);
		assert.equal(APP_DEFAULTS[k], v, 'app default ' + k);
	}
	const t2 = R.recTypes(getter({ rec_csv: false, rec_gpx: true, rec_kml: 'yes' }));
	assert.equal(t2.rec_csv, false);
	assert.equal(t2.rec_gpx, true);
	assert.equal(t2.rec_kml, false);
});

test('any type, shareable', () => {
	const none = Object.fromEntries(Object.keys(R.REC_FILE_TYPES).map((k) => [k, false]));
	assert.equal(R.recAnyType(none), false);
	assert.equal(R.recNoShareable(none), true);
	assert.equal(R.recAnyType({ ...none, rec_nmea: true }), true);
	assert.equal(R.recNoShareable({ ...none, rec_nmea: true, rec_geojson: true, rec_raw: true }), true);
	for (const k of ['rec_csv', 'rec_gpx', 'rec_kml'])
		assert.equal(R.recNoShareable({ ...none, [k]: true }), false, k);
});

test('every file of a recording is a recording; others are not', () => {
	const kinds = {
		[`${STAMP}_location.csv`]: 'positions', [`${STAMP}_rx.txt`]: 'raw', [`${STAMP}_track.gpx`]: 'gpx',
		[`${STAMP}_track.geojson`]: 'geojson', [`${STAMP}_track.kml`]: 'kml', [`${STAMP}_receiver.nmea`]: 'nmea',
		[`${STAMP}_2_track.gpx`]: 'gpx', [`${STAMP}_rtcm.bin`]: 'corrections',
	};
	for (const [n, k] of Object.entries(kinds))
		assert.equal(R.recordedKind(n), k, n);
	for (const n of [`${STAMP}_track.gpx.tmp`, 'x_track.gpx', `${STAMP}_track.kmz`, `${STAMP}_receiver.txt`, 'app_trace.txt'])
		assert.equal(R.recordedKind(n), null, n);
	assert.equal(R.recLayerFormat('raw'), null);
	assert.equal(R.recLayerFormat('corrections'), null);
	assert.equal(R.recLayerFormat('gpx'), 'gpx');
	assert.equal(R.exportName([`${STAMP}_track.gpx`], 'kml'), `${STAMP}.kml`);
});

test('which files are recordings, newest first', () => {
	const t0 = Date.UTC(2026, 0, 1);
	const l = R.recordedFiles([
		{ name: 'app_trace.txt', bytes: 5, mtime_ms: t0 },
		{ name: '2026-12-08_00-52-05_location.csv', bytes: 10, mtime_ms: t0 },
		{ name: '2026-12-09_10-00-00_rx.txt', bytes: 20, mtime_ms: t0 },
		{ name: '2026-12-09_10-00-00_2_rx.txt', bytes: 20, mtime_ms: t0 },
		{ name: 'last_run.txt', bytes: 1, mtime_ms: t0 },
		{ name: 'bluetooth_gnss_log_1_20261208-0052.txt.gz', bytes: 1, mtime_ms: t0 },
		null, { name: 3 },
	]);
	assert.deepEqual(l.map((f) => f.name), ['2026-12-09_10-00-00_rx.txt', '2026-12-09_10-00-00_2_rx.txt', '2026-12-08_00-52-05_location.csv']);
	assert.equal(l[l.length - 1].kind, 'positions');
	assert.equal(l[0].kind, 'raw');
	assert.deepEqual(R.recordedFiles(null), []);
});

test('texts', () => {
	assert.equal(R.sizeText(999), '999 B');
	assert.equal(R.sizeText(2500), '2.5 kB');
	assert.equal(R.sizeText(45678), '46 kB');
	assert.equal(R.sizeText(12345678), '12.3 MB');
	assert.equal(R.sizeText(2500000000), '2.50 GB');
	assert.equal(R.recState(null, null), R.REC_OFF);
	assert.equal(R.recState('none', null), R.REC_OFF);
	assert.equal(R.recState('a.csv', null), R.REC_ON);
	assert.equal(R.recState('a.csv', true), R.REC_PAUSED);
	assert.equal(R.recDetail(t, R.REC_ON, 45678, 123456), 'Positions 46 kB, receiver data 123 kB');
	assert.equal(R.recDetail(t, R.REC_ON, null, 'x'), 'Positions -, receiver data -');
	assert.equal(R.recDetail(t, R.REC_PAUSED, 1, 2), 'Positions 1 B, receiver data 2 B. Nothing is saved until you resume.');
	assert.equal(R.recDetail(t, R.REC_OFF, 1, 2), 'Turn recording on to save the track and the receiver\'s data to files.');
	assert.equal(R.exportName(['2026-12-08_00-52-05_location.csv'], 'gpx11'), '2026-12-08_00-52-05.gpx');
	assert.equal(R.exportName(['2026-12-09_00-00-00_location.csv', '2026-12-08_00-52-05_location.csv'], 'kml'), '2026-12-09_00-00-00_and_1_more.kml');
	assert.equal(R.exportResultText(t, 1, 1, 0), '1 point in 1 segment');
	assert.equal(R.exportResultText(t, 10, 2, 3), '10 points in 2 segments; 3 damaged rows skipped');
	assert.equal(R.shareOutcomeText(t, true, 'x'), 'Not shared: x');
	assert.equal(R.shareOutcomeText(t, false, 'x'), 'Shared: x');
	assert.notEqual(R.recDetail(tja, R.REC_OFF), R.recDetail(t, R.REC_OFF), 'the card has its Japanese');
});

test('open files from the event: names and sizes, damaged entries skipped', () => {
	assert.deepEqual(R.recOpenFiles(null, null), []);
	assert.deepEqual(R.recOpenFiles('x', [1]), []);
	assert.deepEqual(R.recOpenFiles(['a_track.gpx', 3, '', null, 'b'], [10, 20]), [['a_track.gpx', 10], ['b', null]]);
	assert.equal(R.recState(null, false, [`${STAMP}_track.gpx`]), R.REC_ON);
	assert.equal(R.recState(null, true, [`${STAMP}_track.gpx`]), R.REC_PAUSED);
	assert.equal(R.recState(null, false, []), R.REC_OFF);
	assert.equal(R.recState(null, false, ['none']), R.REC_OFF);
	assert.equal(R.cardRecState(null, false, R.REC_OFF, [`${STAMP}_track.gpx`]), R.REC_ON);
	assert.equal(R.cardRecState(null, false, R.REC_PAUSED, []), R.REC_PAUSED, "the session's word without a position");
	assert.equal(R.recDetail(t, R.REC_ON, null, null, [[`${STAMP}_track.gpx`, 12000], [`${STAMP}_receiver.nmea`, null]]), 'GPX 12 kB, NMEA -');
	assert.equal(R.recDetail(t, R.REC_ON, null, null, [[`${STAMP}_rx.txt`, 5]]), 'raw 5 B');
});

test('R6-B2: the open files named by session_info, garbage refused', () => {
	assert.deepEqual([...R.sessionRecFilesOf({ recording: true, rec_files: ['a_rx.txt', 3, '', null, 'b_location.csv'] })], ['a_rx.txt', 'b_location.csv']);
	assert.equal(R.sessionRecFilesOf({ recording: false, rec_files: ['a'] }).size, 0);
	assert.equal(R.sessionRecFilesOf(null).size, 0);
	assert.equal(R.sessionRecFilesOf({ recording: true, rec_files: 'a' }).size, 0);
	assert.equal(R.sessionRecOf({ recording: true, rec_paused: true }), R.REC_PAUSED);
	assert.equal(R.sessionRecOf({ recording: true }), R.REC_ON);
	assert.equal(R.sessionRecOf(null), R.REC_OFF);
	const open = R.openNames({ logfile_location: 'x_location.csv', logfile_files: ['y_track.gpx'] }, new Set(['z_rx.txt']));
	assert.deepEqual([...open].sort(), ['x_location.csv', 'y_track.gpx', 'z_rx.txt']);
});

test('the event keys: a fix without them clears the files, a counts-only event keeps them, the gate counts stay', () => {
	const keep = {};
	assert.equal(R.recEventStep(keep, { lat: 1, logfile_location: 'a_location.csv', logfile_location_n_bytes: 5, rec_gated: 2 }), true);
	assert.equal(keep.logfile_location, 'a_location.csv');
	assert.equal(R.recEventStep(keep, { gga_only: true }), false);
	assert.equal(keep.logfile_location, 'a_location.csv');
	assert.equal(R.recEventStep(keep, { lat: 1 }), true);
	assert.equal(keep.logfile_location, null);
	assert.equal(keep.rec_gated, 2);
	assert.equal(R.recEventStep(keep, null), false);
	assert.equal(R.recEventStep(keep, [1]), false);
});

test('recording names: a given name sits between the stamp and the kind', () => {
	assert.equal(R.recordedKind(`${STAMP}_Field 3_location.csv`), 'positions');
	assert.equal(R.recordedKind(`${STAMP}_2_北の畑_rx.txt`), 'raw');
	assert.equal(R.recStem(`${STAMP}_2_北の畑_rx.txt`), `${STAMP}_2`);
	assert.equal(R.recLabel(`${STAMP}_2_北の畑_rx.txt`), '北の畑');
	assert.equal(R.recLabel(`${STAMP}_rx.txt`), '');
	for (const n of [`${STAMP}_a/b_rx.txt`, `${STAMP}_${'a'.repeat(65)}_rx.txt`, `${STAMP}_a*b_location.csv`, `x_${STAMP}_rx.txt`])
		assert.equal(R.recordedKind(n), null, n);
});

test('label problems', () => {
	assert.equal(R.recLabelProblem(t, 'Field 3'), null);
	assert.equal(R.recLabelProblem(t, '  Ost-ufer.v2_b  '), null);
	assert.equal(R.recLabelProblem(t, '北の畑'), null);
	assert.equal(R.recLabelProblem(t, ''), 'Type a name.');
	assert.equal(R.recLabelProblem(t, '   '), 'Type a name.');
	assert.equal(R.recLabelProblem(t, 'a'.repeat(65)), 'At most 64 characters.');
	assert.equal(R.recLabelProblem(t, 'a'.repeat(64)), null);
	assert.equal(R.recLabelProblem(t, '畑'.repeat(64)), null, 'characters, not UTF-16 units or bytes');
	for (const bad of ['a/b', 'a\\b', 'a:b', 'a*b', 'a?b', 'a\nb', 'a|b', '<a>', 'a"b'])
		assert.equal(R.recLabelProblem(t, bad), 'Letters, digits, space, dot, dash and underscore only.', bad);
	assert.match(R.recLabelProblem(t, '12'), /digits only/);
	assert.match(R.recLabelProblem(t, '..'), /dot/);
	assert.match(R.recLabelProblem(t, '.hidden'), /dot/);
});

test('a rename moves every file of the recording, or nothing', () => {
	const names = [`${STAMP}_location.csv`, `${STAMP}_rx.txt`, `${STAMP}_track.gpx`, '2026-12-08_01-00-00_location.csv', 'app_trace.txt'];
	const p = R.recRenamePlan(t, `${STAMP}_rx.txt`, ' Field 3 ', names, new Set());
	assert.equal(p.problem, null);
	assert.deepEqual(p.moves, [
		[`${STAMP}_location.csv`, `${STAMP}_Field 3_location.csv`],
		[`${STAMP}_rx.txt`, `${STAMP}_Field 3_rx.txt`],
		[`${STAMP}_track.gpx`, `${STAMP}_Field 3_track.gpx`],
	]);
	const again = R.recRenamePlan(t, `${STAMP}_Field 3_rx.txt`, 'B', [`${STAMP}_Field 3_rx.txt`, `${STAMP}_Field 3_location.csv`], new Set());
	assert.deepEqual(again.moves.map((m) => m[1]), [`${STAMP}_B_location.csv`, `${STAMP}_B_rx.txt`]);
	assert.deepEqual(R.recRenamePlan(t, `${STAMP}_2_rx.txt`, 'x', [`${STAMP}_2_rx.txt`, `${STAMP}_rx.txt`], new Set()).moves, [[`${STAMP}_2_rx.txt`, `${STAMP}_2_x_rx.txt`]]);
	assert.match(R.recRenamePlan(t, `${STAMP}_rx.txt`, 'x', names, new Set([`${STAMP}_location.csv`])).problem, /being written/);
	assert.notEqual(R.recRenamePlan(t, `${STAMP}_rx.txt`, 'a/b', names, new Set()).problem, null);
	assert.equal(R.recRenamePlan(t, 'app_trace.txt', 'x', names, new Set()).problem, 'This is not a recording.');
	assert.equal(R.recRenamePlan(t, `${STAMP}_B_rx.txt`, 'B', [`${STAMP}_B_rx.txt`], new Set()).problem, 'The recording already has this name.');
	const taken = R.recRenamePlan(t, `${STAMP}_rx.txt`, 'B', [`${STAMP}_rx.txt`, `${STAMP}_location.csv`, `${STAMP}_B_location.csv`], new Set());
	assert.equal(taken.problem, 'A file with this name is already there.');
	assert.deepEqual(taken.moves, []);
});

test('gate args: offered values only', () => {
	const a = R.recArgs(getter({ rec_gate_acc_cm: 50, rec_gate_fix: 'fixed', rec_gate_age_s: 10 }));
	assert.deepEqual([a.rec_gate_acc_cm, a.rec_gate_fix, a.rec_gate_age_s], [50, 'fixed', 10]);
	assert.equal(R.recGateOn(a), true);
	const b = R.recGateArgs(getter({ rec_gate_acc_cm: 51, rec_gate_fix: 'rtk', rec_gate_age_s: 'x' }));
	assert.deepEqual(b, { rec_gate_acc_cm: 0, rec_gate_fix: 'any', rec_gate_age_s: 0 });
	assert.equal(R.recGateOn(b), false);
	assert.equal(R.recGateOn(R.recGateArgs(getter({}))), false);
});

test('gate texts on the card', () => {
	assert.equal(R.recGateText(t, null, null), null);
	assert.equal(R.recGateText(t, 3, null), 'Recording only good positions: 3 held back so far.');
	assert.equal(R.recGateText(t, 3, 'fix'), 'Recording only good positions: 3 held back so far, now: fix type not good enough.');
	assert.match(R.recGateText(t, 0, 'age'), /corrections too old or missing/);
});

test('kinds: labels, mime types, the Connecting line', () => {
	assert.equal(R.recKindLabel('raw'), 'Receiver data (raw)');
	assert.equal(R.recKindMime('kml'), 'application/vnd.google-earth.kml+xml');
	assert.equal(R.connectingRecText(t, R.REC_OFF), null);
	assert.equal(R.connectingRecText(t, R.REC_PAUSED), 'Recording is paused.');
	assert.equal(R.recTitle(R.REC_PAUSED), 'Recording paused');
	const d = new Date(2026, 11, 8, 7, 5);
	assert.equal(R.localStamp(d.getTime()), '2026-12-08 07:05');
});

test('the raw data kept now: size and since when, nothing yet, not being kept, junk', () => {
	const at = new Date(2026, 11, 23, 9, 5).getTime();
	assert.equal(R.rawKeptText(t, { on: true, full: false, bytes: 42_500_000, oldest_ms: at }).text, `Kept now: ${R.sizeText(42_500_000)}, since 2026-12-23 09:05`);
	assert.equal(R.rawKeptText(t, { on: false, bytes: 5000, oldest_ms: 0 }).text, `Kept now: ${R.sizeText(5000)}`);
	assert.deepEqual(R.rawKeptText(t, { on: true, bytes: 0 }), { text: 'Nothing is kept yet.', warn: false });
	assert.equal(R.rawKeptText(t, { on: true, full: true, bytes: 9 }).warn, true);
	assert.equal(R.rawKeptText(t, { on: false, full: true, bytes: 9 }).warn, false, 'off: nothing is meant to be kept');
	for (const junk of [null, undefined, 1, {}, { bytes: 'x' }])
		assert.deepEqual(R.rawKeptText(t, junk), { text: '', warn: false });
});

test('no text says data is saved only while recording: the last 24 hours of raw data are kept too', async () => {
	const { readFileSync, readdirSync } = await import('node:fs');
	const dir = new URL('../', import.meta.url);
	for (const d of ['', 'pages/'])
		for (const f of readdirSync(new URL(d || './', dir)).filter((x) => x.endsWith('.js')))
			assert.doesNotMatch(readFileSync(new URL(d + f, dir), 'utf8'), /saved only while|only while recording|記録がオンの間だけ保存/, d + f);
});
