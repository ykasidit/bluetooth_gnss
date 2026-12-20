// Review round 4 (Fable) of view-text.js dartIntParse (the round-3 fix R3-V1b, "64-bit hex wrap").
// The Dart values were printed by Dart itself (Dart 3.14.0, /opt/sdk/flutter/bin/dart, 2026-12-20):
//   int.tryParse('0xFFFFFFFFFFFFFFFF') = -1      int.tryParse('-0xFFFFFFFFFFFFFFFF') = null
//   int.tryParse('0x8000000000000000') = min     int.tryParse('-0x8000000000000000') = min
//   int.tryParse('-0x8000000000000001') = null   int.tryParse('-0xF000000000000000') = null
//   int.tryParse('-0x7FFFFFFFFFFFFFFF') = -9223372036854775807
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import { dartIntParse, fixQualityText } from '../view-text.js';

// R4-V1  Dart wraps only a hex text WITHOUT a minus sign (64 unsigned bits read as signed). With a minus sign a
// magnitude past 2^63 is no number (null); dartIntParse negates the magnitude first and then wraps it with
// BigInt.asIntN, so '-0xFFFFFFFFFFFFFFFF' is 1 ("Autonomous" as a fix quality) where Dart's fixQualityText shows
// the text as it came.
test('R4-V1 a negative hex text past 63 bits is no number, as in Dart', () => {
	assert.equal(dartIntParse('0xFFFFFFFFFFFFFFFF'), -1n, 'premise: the round-3 wrap');
	assert.equal(dartIntParse('-0x8000000000000000'), -(2n ** 63n), 'premise: the lowest value is a number');
	assert.equal(dartIntParse('-0x7FFFFFFFFFFFFFFF'), -(2n ** 63n) + 1n, 'premise');
	assert.equal(dartIntParse('-0xFFFFFFFFFFFFFFFF'), null);
	assert.equal(dartIntParse('-0x8000000000000001'), null);
	assert.equal(dartIntParse('-0xF000000000000000'), null);
	assert.equal(dartIntParse('-0x0000000000000000FFFFFFFFFFFFFFFF'), null);
});

test('R4-V1 such a fix quality text is shown as it came, not as a fix kind', () => {
	assert.equal(fixQualityText('-0xFFFFFFFFFFFFFFFF'), '-0xFFFFFFFFFFFFFFFF'); // 1 after the wrap: "Autonomous"
	assert.equal(fixQualityText('-0xFFFFFFFFFFFFFFFC'), '-0xFFFFFFFFFFFFFFFC'); // 4 after the wrap: "RTK fixed"
});

// Checked against the same Dart run and found right (kept as a table): blanks, signs, the 64-bit edges.
test('R4 checked: dartIntParse against Dart 3.14 int.tryParse', () => {
	const table = [['5', '5'], [' 5 ', '5'], ['+5', '5'], ['-5', '-5'], ['0x1F', '31'], ['0X1f', '31'], ['-0x1f', '-31'], ['+0x1f', '31'], ['0x', null],
		['0x7FFFFFFFFFFFFFFF', '9223372036854775807'], ['0x10000000000000000', null], ['0x00000000000000001', '1'],
		['0x0000000000000000FFFFFFFFFFFFFFFF', '-1'], ['9223372036854775807', '9223372036854775807'], ['9223372036854775808', null],
		['-9223372036854775808', '-9223372036854775808'], ['-9223372036854775809', null], ['000000000000000000000009223372036854775807', '9223372036854775807'],
		['1_000', null], ['\u0663', null], ['\u200b5', null], ['\u180e5', null], ['5\u0085', '5'], ['\ufeff5', '5'], ['\u20285\u2029', '5'],
		['\u000b5\u000c', '5'], ['\u001c5', null], ['\u00a05\u1680', '5'], ['\u20005\u200a', '5'], ['\u202f5\u205f', '5'], ['\u30005', '5'],
		['- 5', null], ['--5', null], ['0b101', null], ['1e3', null], ['1.0', null], ['', null], ['  ', null], ['+', null], ['0x-5', null],
		['\uff15', null], ['5\u0000', null], ['-0', '0'], ['-0x0', '0'], ['0x 1', null], ['1 2', null], ['\u2060 5', null], ['0x8000000000000001', '-9223372036854775807']];
	for (const [s, want] of table) {
		const got = dartIntParse(s);
		assert.equal(got === null ? null : got.toString(), want, JSON.stringify(s));
	}
});
