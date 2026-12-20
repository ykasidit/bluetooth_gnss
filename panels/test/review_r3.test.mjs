// Review round 3 (Fable) of the round-2 fix of view-text.js fixQualityText / dartIntParse.
// The Dart values were printed by Dart itself on 2026-12-20 (Dart 3.14: int.tryParse('\u00854') = 4,
// int.tryParse('0xFFFFFFFFFFFFFFFF') = -1, so lib/ui_logic.dart fixQualityText gives "RTK fixed" and "-").
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import { fixQualityText } from '../view-text.js';

// R3-V1  dartIntParse trims with String.prototype.trim ("JS trim has Dart's set"): it has not. Dart's blanks
// include U+0085 (NEL); JS's WhiteSpace / LineTerminator sets do not. The engine's dart_trim (char::is_whitespace)
// takes it, so the page and the view state disagree with each other too.
test('R3-V1 a fix quality text behind U+0085 is its number, as in Dart', () => {
	assert.equal(fixQualityText('\u00854'), 'RTK fixed');
	assert.equal(fixQualityText('4\u0085'), 'RTK fixed');
});

// R3-V1b  Dart's int.tryParse reads a hex text as 64 unsigned bits and wraps (0xFFFFFFFFFFFFFFFF is -1: a number,
// out of the names' range, "-"); dartIntParse refuses a hex value past 2^63 - 1, and the text is shown as it is.
test('R3-V1b a hex fix quality text past 63 bits is a number, as in Dart', () => {
	assert.equal(fixQualityText('0xFFFFFFFFFFFFFFFF'), '-');
	assert.equal(fixQualityText('0x8000000000000000'), '-');
});
