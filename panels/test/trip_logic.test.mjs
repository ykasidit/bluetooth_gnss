// The Trip section's words (lib/trip_logic.dart, lib/trip_view.dart, lib/ui_logic.dart speedUnitOf), positive and
// negative cases.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import * as T from '../trip-logic.js';
import { JA_TEXT } from '../strings-ja.js';

const en = (s, a) => (a ? s.replace(/\{(\w+)\}/g, (m, k) => String(a[k])) : s);

test('speed unit: the setting, else mph only in the mph countries', () => {
	assert.equal(T.speedUnitOf('knots', 'US'), 'knots');
	assert.equal(T.speedUnitOf('auto', 'us'), 'mph');
	assert.equal(T.speedUnitOf('auto', 'JP'), 'kmh');
	assert.equal(T.speedUnitOf(null, null), 'kmh');
	assert.equal(T.speedUnitOf('furlongs', 'GB'), 'mph');
	assert.deepEqual(T.splitUnit('knots')[1], 'kn');
});

test('distance and duration as Dart writes them', () => {
	assert.deepEqual(T.tripDistanceText(999.4, false), ['999', 'm']);
	assert.deepEqual(T.tripDistanceText(1234, false), ['1.23', 'km']);
	assert.deepEqual(T.tripDistanceText(100, true), ['328', 'ft']);
	assert.deepEqual(T.tripDistanceText(1609.344, true), ['1.00', 'mi']);
	assert.deepEqual(T.tripDistanceText(NaN, true), ['-', 'mi']);
	assert.deepEqual(T.tripDistanceText(null, false), ['-', 'km']);
	assert.equal(T.tripDurationText(3723000), '1:02:03');
	assert.equal(T.tripDurationText(123000), '02:03');
	assert.equal(T.tripDurationText(-5), '00:00');
	assert.equal(T.tripDurationText('x'), '00:00');
});

test('rows: every figure, unknowns as "-", the maximum only once moving; every label has its Japanese', () => {
	const r = T.tripRows({ distance_m: 2500, session_ms: 65000, moving_ms: 60000, avg_moving_speed: 10, max_speed: 20, ascent_m: 12.4, descent_m: 3 }, { speedUnit: 'kmh', lenUnit: 'metric' }, en);
	assert.deepEqual(r.map((x) => x[1]), ['2.50', '01:05', '01:00', '36.0', '72.0', '12', '3']);
	assert.deepEqual(r.map((x) => x[2]), ['km', '', '', 'km/h', 'km/h', 'm', 'm']);
	const z = T.tripRows(null, { speedUnit: 'mph', lenUnit: 'feet' }, en);
	assert.deepEqual(z.map((x) => x[1]), ['0', '00:00', '00:00', '-', '-', '0', '0']);
	assert.equal(z[0][2], 'ft');
	for (const [label] of r)
		assert.ok(JA_TEXT[label], `Japanese for ${label}`);
	assert.ok(JA_TEXT[T.TRIP_NOTE] && JA_TEXT.Trip, 'Japanese for the note and the heading');
});
