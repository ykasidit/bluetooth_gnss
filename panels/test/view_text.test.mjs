// The web screen's words against the Dart screen's (batray_merge phase 4): every (view state, text)
// pair the Dart-recorded vectors hold (test/vectors/view_text.json, written by rust/src/view_vectors_tests.rs),
// and the headline per send state as lib/ui_logic.dart sendStateTitle writes it.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { fixQualityText, glance, hemi, lenGlance, mockLineText, sendTitle } from '../view-text.js';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');

test('the "Location sent" line is the Dart text for every recorded view state', () => {
	const pairs = JSON.parse(fs.readFileSync(path.join(ROOT, 'test/vectors/view_text.json'), 'utf8'));
	assert.ok(pairs.length > 50, `${pairs.length} pairs`);
	const kinds = new Set();
	for (const p of pairs) {
		kinds.add(p.mock_line.kind);
		assert.equal(mockLineText(p.mock_line), p.dart_mock_line, JSON.stringify(p));
		assert.equal(p.state, p.dart_state);
	}
	for (const k of ['waiting', 'noFix', 'demoLocal', 'off', 'notTaken', 'sent'])
		assert.ok(kinds.has(k), `the vectors hold a ${k} line`);
});

test('the headline is sendStateTitle for every send state', () => {
	const dart = fs.readFileSync(path.join(ROOT, 'lib/ui_logic.dart'), 'utf8');
	const body = dart.slice(dart.indexOf('String sendStateTitle(SendState s)'));
	const fn = body.slice(0, body.indexOf('\n}\n'));
	const want = {};
	let pending = [];
	for (const line of fn.split('\n')) {
		const c = line.match(/case SendState\.(\w+):/);
		if (c)
			pending.push(c[1]);
		const r = line.match(/return tr\("([^"]+)"\)/);
		if (r) {
			for (const s of pending)
				want[s] = r[1];
			pending = [];
		}
	}
	assert.equal(Object.keys(want).length, 9, JSON.stringify(want));
	for (const [s, t] of Object.entries(want))
		assert.equal(sendTitle(s), t, s);
});

test('toFixed(1) rounds the exact value half up, as Dart toStringAsFixed', () => {
	for (const [v, s] of [[0.25, '0.3'], [1.25, '1.3'], [1.45, '1.4'], [-0.04, '-0.0'], [9.96, '10.0']])
		assert.equal(mockLineText({ kind: 'sent', ago_s: v, expired: false, held: false }), 'OK - location sent ' + s + ' s ago');
});

test('fix words, numbers and unknowns', () => {
	assert.equal(fixQualityText(4), 'RTK fixed');
	assert.equal(fixQualityText('FloatRtk'), 'RTK float');
	assert.equal(fixQualityText('9'), '-');
	assert.equal(fixQualityText(null), '-');
	assert.equal(fixQualityText('Weird'), 'Weird');
	assert.deepEqual(lenGlance(0.0123), ['0.012', 'm']);
	assert.deepEqual(lenGlance(0.5), ['0.50', 'm']);
	assert.deepEqual(lenGlance(3.21), ['3.2', 'm']);
	assert.deepEqual(lenGlance(NaN), ['-', '']);
	assert.deepEqual(hemi(-33.5, 90, 'N', 'S'), ['33.5000000', 'S']);
	assert.deepEqual(hemi(91, 90, 'N', 'S'), ['-', '']);
	const t = glance({ params: { n_sats: 9, hdop: 0.81, ANY_fix_quality: 1 }, send: { live: true, fix_word_live: true } });
	assert.deepEqual(t.map((x) => x[1]), ['Autonomous', '-', '9', '-', '-', '0.81']);
	assert.deepEqual(glance(null).map((x) => x[1]), ['-', '-', '-', '-', '-', '-']);
});
