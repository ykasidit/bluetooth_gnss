// The oldest WebView the page runs on is Chromium 83 (docs/web_pages.md): what a newer one brought is refused in the
// sources unless index.html puts it in place. On 2026-12-30 the published app showed a 32-bit Android 11 phone with its
// factory WebView nothing but "This screen needs a newer Android System WebView".
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const WEB = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const files = [...fs.readdirSync(WEB), ...fs.readdirSync(path.join(WEB, 'pages')).map((f) => 'pages/' + f)].filter((f) => /\.(js|html)$/.test(f));
/** @type {[string, RegExp][]} */
const NEWER = [
	[':is() / :where(), Chromium 88: the whole rule is dropped', /:(is|where)\(/],
	['inset, 87', /[;{ ]inset(-[a-z]+)*: /],
	['overflow: clip, 90, with no older value before it', /(?<!overflow: hidden; )overflow: clip/],
	['color-mix, 111, with no older value before it', /(?<!background: var\(--\w+\); )background: color-mix/],
	['logical assignment, 85', /(\?\?|\|\||&&)=/],
	['Array.at / findLast / toSorted', /\.(at\(-?\d|findLast|toSorted|toReversed)/],
	['structuredClone, 98', /structuredClone\(/],
	['AbortSignal.any / timeout', /AbortSignal\.(any|timeout)\(/],
	['private methods, static blocks, 84+', /static \{|this\.#/],
	['crypto.randomUUID, 92', /randomUUID/],
	['top-level await, 89', /^(const \S+ = )?await /m],
];

const found = (text) => NEWER.filter(([, re]) => re.test(text)).map(([n]) => n);

test('nothing newer than Chromium 83 in the page', () => {
	assert.deepEqual(files.flatMap((f) => found(fs.readFileSync(path.join(WEB, f), 'utf8')).map((n) => `${f}: ${n}`)), []);
});

test('the check bites', () => {
	for (const bad of ['a :is(b, c) { }', '#m { inset: 0; }', 'x { overflow: clip; }', 'x { background: color-mix(in srgb, red, blue); }', 's.gap ??= 1;', 'l.at(-1)', 'await x();'])
		assert.equal(found(bad).length, 1, bad);
	assert.deepEqual(found('x { overflow: hidden; overflow: clip; background: var(--tonal); background: color-mix(in srgb, red, blue); }'), []);
});

test('an animation of a pseudo element asks first', () => {
	assert.match(fs.readFileSync(path.join(WEB, 'motion.js'), 'utf8'), /o\.pseudoElement && !PSEUDO/);
});
