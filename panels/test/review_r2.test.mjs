// Review round 2 (Fable) of the web screen's words (view-text.js) against the Flutter screen's.
// The Dart values in the tables were printed by the Dart functions themselves (lib/coord_format.dart
// lenGlance with LenUnit.metric, lib/ui_logic.dart fixQualityText) on 2026-12-20.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import { fixQualityText, lenGlance } from '../view-text.js';

// R2-W2  lenGlance picks its decimals at 1 and 0.1; Dart's at 0.995 and 0.095 ("one decimal from 1
// up, two below": the value as it will read after rounding) and one decimal for 0. An accuracy of
// 0.997 m is "1.0" on the Flutter tile and "1.00" here; 0.097 m is "0.10" there and "0.097" here.
test('R2-W2 the accuracy tile has the decimals the Flutter tile has', () => {
	for (const [m, dart] of [[0.997, '1.0'], [0.995, '1.0'], [0.9949, '0.99'], [0.097, '0.10'], [0.095, '0.10'], [0.0949, '0.095'], [0, '0.0'],
		[1, '1.0'], [0.5, '0.50'], [0.0123, '0.012'], [3.21, '3.2'], [0.1, '0.10'], [0.09, '0.090']])
		assert.equal(lenGlance(m)[0], dart, `lenGlance(${m})`);
});

// R2-W3  fixQualityText reads a number text with /^[+-]?\d+$/; Dart's int.tryParse also takes hex,
// and a number too long for an int is not a number there (the text is shown as it is).
test('R2-W3 a fix quality text is read as int.tryParse reads it', () => {
	for (const [q, dart] of [['0x4', 'RTK fixed'], ['99999999999999999999', '99999999999999999999'],
		[' 4', 'RTK fixed'], ['+4', 'RTK fixed'], ['\uFEFF4', 'RTK fixed'], ['04', 'RTK fixed'], ['-0', 'No fix'], ['4.0', '4.0'], ['Rtk ', 'Rtk ']])
		assert.equal(fixQualityText(q), dart, JSON.stringify(q));
});
