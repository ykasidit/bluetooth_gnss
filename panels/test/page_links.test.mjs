// Every link between the web screen's pages reaches a page that exists (integration of phase 4): each ctx.go /
// go() / '#/<id>' address in the sources names a page of pages/registry.js, and each Settings sub-page address one of
// settings.js's own sub-pages. A page renamed or a worker's guessed id fails here, not as a blank page on a phone.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const WEB = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

function sources() {
	const out = [];
	for (const d of ['.', 'pages'])
		for (const f of fs.readdirSync(path.join(WEB, d)))
			if (f.endsWith('.js') && f !== 'strings-ja.js')
				out.push(path.join(d, f));
	return out;
}

/** The ids of the registered pages, read from each module the registry imports. */
function pageIds() {
	const reg = fs.readFileSync(path.join(WEB, 'pages/registry.js'), 'utf8');
	const ids = [];
	for (const m of reg.matchAll(/import \{ page as \w+ \} from '\.\/([\w-]+\.js)';/g)) {
		const src = fs.readFileSync(path.join(WEB, 'pages', m[1]), 'utf8');
		const id = /export const page = \{\s*id: '([a-z0-9_]+)'/.exec(src);
		assert.ok(id, `${m[1]} exports a page with an id`);
		ids.push(id[1]);
	}
	return ids;
}

function settingsSubs() {
	const src = fs.readFileSync(path.join(WEB, 'pages/settings.js'), 'utf8');
	const m = /const SUBS = \{([^}]*)\}/.exec(src);
	assert.ok(m, 'settings.js names its sub-pages');
	return [...m[1].matchAll(/(\w+):/g)].map((x) => x[1]);
}

test('every page address in the sources names a registered page (and a Settings sub-page that exists)', () => {
	const ids = pageIds();
	const subs = settingsSubs();
	assert.ok(ids.length >= 16, `premise: the pages were found (${ids.join(', ')})`);
	const bad = [];
	let n = 0;
	for (const f of sources()) {
		const src = fs.readFileSync(path.join(WEB, f), 'utf8');
		for (const m of src.matchAll(/\bgo\(\s*'([a-z0-9_]+)'(?:\s*,\s*\[\s*'([a-z0-9_]+)'\s*\])?/g)) {
			n++;
			if (!ids.includes(m[1]))
				bad.push(`${f}: go('${m[1]}')`);
			else if (m[1] === 'settings' && m[2] !== undefined && !subs.includes(m[2]))
				bad.push(`${f}: go('settings', ['${m[2]}'])`);
		}
		for (const m of src.matchAll(/'#\/([a-z0-9_]+)/g)) {
			n++;
			if (!ids.includes(m[1]))
				bad.push(`${f}: '#/${m[1]}'`);
		}
		// the Settings page's link cards: a string is its own sub-page, ['id'] another page
		for (const m of src.matchAll(/linkCard\('[^']*', [^\n]*?, (?:'([a-z0-9_]+)'|\['([a-z0-9_]+)'\])/g)) {
			n++;
			if (m[1] !== undefined && !subs.includes(m[1]))
				bad.push(`${f}: linkCard sub-page '${m[1]}'`);
			if (m[2] !== undefined && !ids.includes(m[2]))
				bad.push(`${f}: linkCard page '${m[2]}'`);
		}
	}
	assert.ok(n >= 15, `premise: the links were found (${n})`);
	assert.deepEqual(bad, []);
});

test('negative: an unknown id is caught by the same reading', () => {
	const ids = pageIds();
	assert.equal(ids.includes('settings_ntrip'), false);
	assert.equal(ids.includes('receiver_picker'), false);
	assert.ok(ids.includes('settingsfile') && ids.includes('ntrip') && ids.includes('outputs') && ids.includes('picker'));
});
