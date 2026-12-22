// The icons (icons.js): every name used is in vendor/material-symbols.js and every symbol there is used; every menu
// page and section has one. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { SYMBOLS } from '../vendor/material-symbols.js';
import { SECTIONS } from '../router-logic.js';

const DIR = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const files = [...fs.readdirSync(DIR), ...fs.readdirSync(path.join(DIR, 'pages')).map((f) => 'pages/' + f)].filter((f) => /\.(js|html)$/.test(f));
const text = files.map((f) => fs.readFileSync(path.join(DIR, f), 'utf8')).join('\n');

test('every icon named in the page exists, and no symbol is carried unused', () => {
	const used = new Set(SECTIONS.map((s) => s[3]));
	for (const m of text.matchAll(/(?:data-ic="|\bicon\('|\bicon: '|setIcon\([^,]+, '|iconCard\('|\btile\(')([a-z_0-9]+)["']/g))
		used.add(m[1]);
	for (const m of text.matchAll(/(?:TILE_ICONS = \[|setIcon\([^\n]*\? |icon: l[^\n]*\? )([^\]}\n]+)/g))
		for (const n of m[1].matchAll(/'([a-z_0-9]+)'/g))
			used.add(n[1]);
	for (const m of text.matchAll(/(?:SOURCE_ICONS|MARK) = \{([^}]+)\}/g))
		for (const n of m[1].matchAll(/'([a-z_0-9]+)'/g))
			used.add(n[1]);
	assert.deepEqual([...used].filter((n) => !(n in SYMBOLS)), []);
	assert.deepEqual(Object.keys(SYMBOLS).filter((n) => !used.has(n)), []);
});

test('every menu page names its icon', () => {
	for (const f of files.filter((x) => x.startsWith('pages/'))) {
		const s = fs.readFileSync(path.join(DIR, f), 'utf8');
		if (/^\tmenu: \d/m.test(s))
			assert.match(s, /^\ticon: '[a-z_0-9]+',$/m, f);
	}
});
