// Final review round 4 (reviewer Fable) F4: the full-screen map is 320 px high on the oldest WebViews the page
// accepts. docs/web_pages.md and index.html's start check put the floor at Chromium 100 (the newest API the modules
// call is AbortSignal.throwIfAborted); pages/map.js sizes the map with `.fm { height: 70dvh; min-height: 320px }`.
// The dynamic viewport units (dvh, svh, lvh) came with Chromium 108: a WebView of 100-107 drops the declaration,
// every child of .fm is absolutely placed, so the box falls to its min-height - a 320 px strip for "Full-screen
// map" on a tablet whose screen is 800 px or more high (devices without the Play Store cannot update their
// WebView: TODO.md), while the start check lets that WebView in without a word. A unit newer than the floor needs
// a declaration the floor understands before it in the same rule (height: 70vh; height: 70dvh), or its own line in
// index.html's start check.
// Run: node --test test/review_final4_fable_webview_floor.test.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const WEB = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const sources = () => [...fs.readdirSync(WEB).filter((f) => /\.(js|html|css)$/.test(f)).map((f) => f),
	...fs.readdirSync(path.join(WEB, 'pages')).filter((f) => f.endsWith('.js')).map((f) => 'pages/' + f)];
// units Chromium learned after 100: dvh / svh / lvh and their width, inline and block forms (108)
const NEW_UNIT = /([a-z-]+)\s*:\s*[^;{}]*\b\d+(?:\.\d+)?(?:d|s|l)v(?:h|w|i|b|min|max)\b[^;{}]*/g;

test('premise: the start check knows throwIfAborted (put in place since 2026-12-30) and tests no CSS unit', () => {
	const html = fs.readFileSync(path.join(WEB, 'index.html'), 'utf8');
	assert.match(html, /throwIfAborted/, 'index.html no longer names throwIfAborted (Chromium 100) as the newest API');
	assert.doesNotMatch(html, /CSS\.supports\([^)]*dvh/, 'index.html tests dvh now: the floor moved, this check is out of date');
});

test('F4: no viewport unit newer than the WebView floor without a fallback before it', () => {
	const bad = [];
	for (const f of sources()) {
		const text = fs.readFileSync(path.join(WEB, f), 'utf8');
		for (const m of text.matchAll(NEW_UNIT)) {
			const rule = text.slice(text.lastIndexOf('{', m.index) + 1, m.index); // the declarations before it in its rule
			const prop = m[1];
			const fallback = new RegExp(`(?:^|[;\\s])${prop}\\s*:\\s*[^;{}]*\\b\\d+(?:\\.\\d+)?(?:vh|vw|px|%|em|rem)\\b`).test(rule);
			if (!fallback)
				bad.push(`${f}: "${m[0].trim()}"`);
		}
	}
	assert.deepEqual(bad, [], 'declarations a Chromium 100-107 WebView drops, with nothing in their place');
});
