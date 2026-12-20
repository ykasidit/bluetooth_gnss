// main-view-logic.js: the connected screen's glance, Position, sky and bars against the Dart sections' rules
// (lib/coord_format.dart, gnss_view.dart, status_logic.dart, signal_names.dart, a11y_text.dart; review FR1-F3..F5).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import * as V from '../main-view-logic.js';

const close = (a, b, eps, m) => assert.ok(Math.abs(a - b) <= eps, `${m}: ${a} vs ${b}`);
const view = (params, send = { values_live: true, fix_word_live: true }) => ({ params, send });

test('UTM: reference values (the Dart tests)', () => {
	let u = V.utmOf(0, 3);
	assert.equal(`${u.zone}${u.band}`, '31N');
	close(u.easting, 500000, 0.001, 'central meridian');
	close(u.northing, 0, 0.001, 'equator');
	close(V.utmOf(0, 0).easting, 166021.443, 0.01, '0 N 0 E');
	u = V.utmOf(45, 9);
	assert.equal(`${u.zone}${u.band}`, '32T');
	close(u.northing, 4982950.4, 0.01, '45 N');
	const s = V.utmOf(-45, 9);
	close(s.northing, 10000000 - 4982950.4, 0.01, '45 S');
	assert.equal(`${s.zone}${s.band}`, '32G');
	const e = V.utmOf(30, 4), w = V.utmOf(30, 2);
	close(e.easting - 500000, 500000 - w.easting, 0.001, 'mirror');
	assert.equal(V.utmZone(60, 4), 32);
	assert.equal(V.utmZone(78, 9), 33);
	assert.equal(V.utmZone(0, 180), 60);
	assert.equal(V.utmOf(60, 4).zone, 32);
	assert.equal(V.utmOf(-80, 10).band, 'C');
	for (const [la, lo] of [[84.01, 0], [-80.01, 0], [null, 0], [NaN, 0], [0, 181], ['1', 0]])
		assert.equal(V.utmOf(la, lo), null, `${la},${lo}`);
});

test('glance: in the chosen units, unknown is "-" without a unit', () => {
	const t = V.glanceTiles(view({ ANY_fix_quality: 1, mock_location_set_accuracy: 0.014, speed_kmh: 100, ANY_alt: 100, n_sats: 9, hdop: 0.9 }),
		{ lu: 'feet', speed: 'mph' });
	assert.deepEqual(t.map((x) => [x[1], x[2]]), [['Autonomous', ''], ['0.046', 'ft'], ['9', ''], ['62.1', 'mph'], ['328.1', 'ft'], ['0.90', '']]);
	const k = V.glanceTiles(view({ speed_kmh: 18.52 }), { lu: 'metric', speed: 'knots' });
	assert.deepEqual(k[3].slice(1, 3), ['10.0', 'kn']);
	const none = V.glanceTiles(null, { lu: 'metric', speed: 'kmh' });
	assert.deepEqual(none.map((x) => x[1]), ['-', '-', '-', '-', '-', '-']);
	assert.equal(none[1][2], '');
	assert.ok(none.every((x) => x[3] === false), 'nothing live without a view state');
});

test('course only above 1.5 m/s; time and date by time_ref; the GPS week rollover row', () => {
	assert.equal(V.headingOf(45.5, 1.5), null);
	assert.equal(V.headingOf(370, 2), 10);
	assert.equal(V.headingOf(-10, 2), 350);
	assert.equal(V.headingOf(NaN, 2), null);
	assert.equal(V.headingOf(10, null), null);
	const ms = Date.UTC(2026, 11, 6, 14, 29, 58, 263);
	assert.equal(V.timeOfDayText(ms, 'utc'), '14:29:58.26');
	assert.equal(V.dateText(ms, 'utc'), '2026-12-06');
	for (const bad of [0, -1, 1.5, '1', null, 8.64e15 + 1])
		assert.equal(V.timeOfDayText(bad, 'utc'), '-', String(bad));
	assert.equal(V.rolloverCorrectedMs(ms, 1), ms + V.GPS_ERA_MS);
	assert.equal(V.rolloverCorrectedMs(ms, 3), null);
	assert.equal(V.rolloverCorrectedMs(-1, 1), null);
	const m = V.positionModel(view({ lat: 48.1173, lon: 11.5166667, ANY_rmc_ts: ms, gnss_week_rollover: 1, speed_kmh: 10, speed_m_s: 2.78, mock_location_gnss_bearing: 90 }),
		{ lu: 'metric', speed: 'kmh', cf: 'dm', tref: 'utc' });
	const row = (id) => m.rows.find((r) => r[0] === id);
	assert.deepEqual(row('lat').slice(2), ['48\u00b0 07.03800\'', 'N']);
	assert.deepEqual(row('course').slice(2), ['90.0', 'deg']);
	assert.equal(row('time')[1], 'UTC time');
	assert.equal(row('date_used')[2], V.dateText(ms + V.GPS_ERA_MS, 'utc'));
	assert.match(m.note, /1024 weeks back/);
	assert.equal(m.last, false);
	const old = V.positionModel(view({ lat: 1, lon: 2 }, { values_live: false }), { lu: 'metric', speed: 'kmh', cf: 'dd', tref: 'local' });
	assert.equal(old.last, true);
	assert.equal(old.rows.find((r) => r[0] === 'time')[1], 'Local time');
	assert.equal(old.note, null);
	assert.equal(V.positionModel(view({}, { values_live: false }), { lu: 'metric', speed: 'kmh', cf: 'dd', tref: 'utc' }).last, false, 'no "Last known" over nothing');
});

test('accuracy source and the Share / Copy texts', () => {
	assert.equal(V.accuracySourceText('GST', 'GST'), 'GST');
	assert.equal(V.accuracySourceText('HDOP x CEP', 'VDOP x CEP'), 'DOP x CEP');
	assert.equal(V.accuracySourceText('GST', 'PUBX'), 'H: GST, V: PUBX');
	assert.equal(V.accuracySourceText('', null), '-');
	const v = view({ lat: 13.7563309, lon: 100.5017651 });
	assert.equal(V.copyPositionText(v, 'dd'), '13.7563309,100.5017651');
	assert.equal(V.sharePositionText(v, 'dd'), 'https://www.google.com/maps/search/?api=1&query=13.7563309,100.5017651');
	assert.match(V.sharePositionText(v, 'dms'), /^13\u00b0 45' .* N, 100\u00b0 .* E\nhttps:/);
	assert.equal(V.sharePositionText(view({ lat: 91, lon: 0 }), 'dd'), '');
	assert.equal(V.copyPositionText(null, 'dd'), '');
});

test('satellites: band names, one bar per band, summaries; bad entries left out', () => {
	assert.equal(V.signalName('GP', 7), 'L5');
	assert.equal(V.signalName('GA', 6), 'E1');
	assert.equal(V.signalName('GP', 11), 'SB');
	assert.equal(V.signalName('XX', 1), 'S1');
	assert.deepEqual(V.bandLevels('GP', [[5, 30], [6, 34], [1, 40]]), [['L2', 34], ['L1', 40]]);
	const sats = V.satsOf([{ sys: 'GP', prn: 2, el: 40, az: 120, cn0: 41, used: true, sigs: [[1, 41], [7, 38]] }, { sys: 'GL', prn: 70, el: null, az: null, cn0: 22, used: false },
		{ sys: 'GP', prn: 'x' }, null, { sys: 3, prn: 1 }]);
	assert.equal(sats.length, 2);
	assert.equal(V.skyXY(sats[1]), null);
	assert.deepEqual(V.satSummary(sats), [['GP', 1, 1], ['GL', 0, 1]]);
	assert.equal(V.signalSummary(sats), 'Signal levels: 1 of 2 satellites used in the fix, strongest 41 dB-Hz. Signal levels: bands L1, L5.');
	assert.equal(V.signalSummary([]), 'Signal levels: no satellites yet.');
	assert.equal(V.skySummary(sats, null), 'Sky view, north up: 1 satellites placed, 1 used in the fix.');
	assert.equal(V.skySummary(sats, 90.4), 'Sky view, turned with the phone, top 90 degrees: 1 satellites placed, 1 used in the fix.');
	assert.equal(V.skySummary([], null), 'Sky view: no satellite positions yet.');
	assert.deepEqual(V.barColumns(sats).map((c) => c.bands.map((b) => b.name)), [['L1', 'L5'], ['']]);
	const [x, y] = V.skyTurned([0, 1], 90);
	close(x, -1, 1e-9, 'north drawn left when the phone points east');
	close(y, 0, 1e-9, 'y');
	assert.equal(V.barPct(90), 100);
	assert.equal(V.barPct(null), 0);
});

test('the satellite sections: no GSV with the GSA numbers, waiting, a list and its age', () => {
	const n = V.satsModel({ sats: { list: [], no_gsv: true, used_prns: [['GP', [25, 2, 2, 1000, -1, 'x']], ['GL', []], [5, [1]], 'bad'] } });
	assert.equal(n.mode, 'nogsv');
	assert.deepEqual(n.used, [['GP', [2, 25]]]);
	assert.equal(V.satsModel({ sats: { list: [] } }).mode, 'waiting');
	assert.equal(V.satsModel(null).mode, 'waiting');
	const l = V.satsModel({ sats: { list: [{ sys: 'GP', prn: 1, cn0: 30 }], stale: true, no_gsv: true } });
	assert.equal(l.mode, 'list');
	assert.equal(l.stale, true);
	assert.equal(V.usedPrnsOf([['GP', Array.from({ length: 200 }, (_, i) => i + 1)]])[0][1].length, V.USED_PRNS_MAX);
});

test('the Look settings: unknown values are the defaults; Automatic speed by the phone\'s region', () => {
	const get = (m) => (k) => (k in m ? m[k] : null);
	assert.deepEqual(V.lookOf(get({}), 'TH'), { lu: 'metric', speed: 'kmh', cf: 'dd', tref: 'utc' });
	assert.deepEqual(V.lookOf(get({}), 'US').speed, 'mph');
	assert.deepEqual(V.lookOf(get({ len_unit: 'us_ft', speed_unit: 'knots', coord_format: 'dms', time_ref: 'local' }), 'US'), { lu: 'us_ft', speed: 'knots', cf: 'dms', tref: 'local' });
	assert.deepEqual(V.lookOf(get({ len_unit: 'yards', coord_format: 'utm', time_ref: 'x' }), ''), { lu: 'metric', speed: 'kmh', cf: 'dd', tref: 'utc' });
});
