// The compass maths (compass-logic.js), ported from test/wp15_test.dart "compass maths". Copyright (C) 2026 Kasidit
// Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import * as C from '../compass-logic.js';

const near = (a, b, e = 1e-9) => assert.ok(Math.abs(a - b) <= e, `${a} is not ${b}`);

test('events: good, none, malformed', () => {
	const r = C.compassEventOf({ az_mag: 370, acc: 3 });
	near(r.azMag, 10);
	assert.equal(r.acc, 3);
	assert.equal(C.compassEventOf({ none: true }).none, true);
	assert.equal(C.compassEventOf({ az_mag: 10, acc: 9 }).acc, C.ACC_UNRELIABLE);
	for (const e of [null, 'x', { az_mag: NaN }, { az_mag: '10' }, { az_mag: 1e9 }, {}, []])
		assert.equal(C.compassEventOf(e), null, JSON.stringify(e));
});

test('declination makes true north; unknown stays magnetic', () => {
	assert.deepEqual(C.trueAzimuth(350, 15), { az: 5, trueNorth: true });
	assert.deepEqual(C.trueAzimuth(10, -12.5), { az: 357.5, trueNorth: true });
	assert.deepEqual(C.trueAzimuth(10, null), { az: 10, trueNorth: false });
	assert.equal(C.trueAzimuth(10, NaN).trueNorth, false);
	assert.equal(C.trueAzimuth(10, 500).trueNorth, false);
});

test('smoothing turns the short way through north', () => {
	assert.equal(C.compassSmooth(null, 359), 359);
	const h = C.compassSmooth(359, 1);
	assert.ok(h > 359 || h < 1, String(h));
	let x = 350;
	for (let i = 0; i < 40; i++)
		x = C.compassSmooth(x, 20);
	near(x, 20, 0.01);
	near(C.turnDeg(350, 10), 20);
	near(C.turnDeg(10, 350), -20);
});

test('map bearing for heading-up and its step', () => {
	assert.equal(C.mapBearingFor(90), 90);
	assert.equal(C.mapBearingFor(270), -90);
	assert.equal(C.mapBearingFor(0), 0);
	assert.equal(C.mapTurnDue(-90, -90.5), false);
	assert.equal(C.mapTurnDue(-90, -92), true);
	assert.equal(C.mapTurnDue(179.7, -179.7), false, 'one degree across the seam is not a turn of 359');
	assert.equal(C.mapTurnDue(179, -179), true);
	assert.equal(C.headingWhole(359.6), 0);
});

test('readings into the shown state, the declination question and the note', () => {
	let s = C.compassStep(null, C.compassEventOf({ az_mag: 100, acc: 1 }), null);
	assert.deepEqual(s, { heading: 100, trueNorth: false, low: true, none: false });
	s = C.compassStep(s, C.compassEventOf({ az_mag: 100, acc: 3 }), 2);
	assert.equal(s.trueNorth, true);
	assert.equal(C.compassStep(s, C.compassEventOf({ none: true }), 2).none, true);
	assert.equal(C.declDue({ asking: false, at: null }, 1, 2, 0), true);
	assert.equal(C.declDue({ asking: true, at: null }, 1, 2, 0), false);
	assert.equal(C.declDue({ asking: false, at: 0 }, 1, 2, C.DECL_EVERY_MS - 1), false);
	assert.equal(C.declDue({ asking: false, at: null }, null, 2, 0), false, 'no position: magnetic north');
	assert.match(C.compassNote(null), /waiting/);
	assert.match(C.compassNote({ none: true }), /no compass sensor/);
	assert.match(C.compassNote({ heading: 359.6, trueNorth: true, low: false }), /0 degrees from true north/);
	assert.match(C.compassNote({ heading: 10, trueNorth: false, low: true }), /magnetic north.*inaccurate/);
});
