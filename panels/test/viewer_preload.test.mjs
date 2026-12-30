// The live viewer's preload list and import map in index.html (tool/viewer_preload.mjs): as the modules are now.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { preloadOf, withPreload } from '../../tool/viewer_preload.mjs';

const WEB = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const read = (f) => fs.readFileSync(path.join(WEB, f), 'utf8');
const html = read('index.html');

test('the list is the modules the first drawing needs (else: node tool/viewer_preload.mjs)', () => {
	assert.equal(html, withPreload(html, read), 'old list: run node tool/viewer_preload.mjs, then the sync to the viewer');
	const l = preloadOf(html, read);
	for (const f of ['viewer-bridge.js', 'main-connect.js', 'viewer-pages.js', 'sync.js'])
		assert.ok(l.includes(f), f);
	assert.deepEqual(l.filter((f) => /^pages\/|strings/.test(f)), [], 'no page and no Japanese before the first drawing');
	// a new import joins it
	assert.ok(preloadOf(html, (f) => (f === 'sync.js' ? "import { x } from './new-one.js';\n" : f === 'new-one.js' ? '' : read(f))).includes('new-one.js'));
	assert.throws(() => preloadOf('<html></html>', read));
	assert.throws(() => withPreload('<html></html>', read));
});

test('what the import map puts in place has the same names as what it replaces', async () => {
	const pairs = [...html.matchAll(/'\.\/([\w/-]+\.js)': '\.\/([\w/-]+\.js)'/g)].map((m) => [m[1], m[2]]);
	assert.deepEqual(pairs.map((p) => p[0]).sort(), ['app-start.js', 'corrections.js', 'pages/registry.js', 'recording-card.js', 'strings-ja.js', 'ublox-card.js']);
	const names = (f) => [...read(f).matchAll(/^export (?:async )?(?:const|function) (\w+)/gm)].map((m) => m[1]);
	const files = preloadOf(html, (f) => (f === 'viewer-pages.js' ? "import './pages/map.js';\n" : read(f)));
	assert.ok(files.includes('pages/map.js'));
	let n = 0;
	for (const f of [...files, 'strings-ja.js'])
		for (const m of read(f).matchAll(/^import (?:\{([^}]*)\}|\S+ as \w+) from '(\.[^']+)'/gm)) {
			const to = pairs.find((q) => q[0] === path.posix.join(path.posix.dirname(f), m[2]));
			if (!to)
				continue;
			assert.ok(m[1], `${f} takes ${to[0]} whole`);
			for (const k of m[1].split(',').map((x) => x.trim().split(' as ')[0]).filter(Boolean)) {
				assert.ok(names(to[1]).includes(k), `${f} needs ${k} of ${to[0]}: ${to[1]} has none`);
				n++;
			}
		}
	assert.ok(n >= 8, `${n} names were checked`);
	for (const id of ['reccard', 'corrections', 'corrline', 'ubloxcard'])
		assert.match(/^(html\.viewer #menubtn,.*)\{ display: none !important; \}$/m.exec(html)[1], new RegExp(`html\\.viewer #${id}\\b`), `${id} is hidden in the viewer: nothing fills it`);
	const map = read('pages/map.js'), mine = read('viewer-pages.js');
	for (const k of ['id', 'title', 'icon']) {
		const v = new RegExp(`^\\t${k}: ('[^']*')`, 'm').exec(map)[1];
		assert.ok(mine.includes(`${k}: ${v}`), `${k} is the map page's own`);
	}
});
