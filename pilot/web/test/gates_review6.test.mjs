// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
//
// Review round 6 (code as of f682c1d): the gates of static_analysis.test.mjs, both ways. As gates_review5.test.mjs,
// each test changes a COPY of the page and runs the gate there. "cannot fail": a broken rule passes. "too broad":
// correct code that breaks no rule is refused. Each test below fails on the code as reviewed, the premise apart.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const WEB = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

/** The gate's verdict on a copy of the page with `from` replaced by `to` in `file` (null = untouched). */
function gate(file, from, to) {
	const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'pilot-gate6-'));
	try {
		for (const f of ['app.js', 'sky-logic.js', 'measure-logic.js', 'sync.js', 'tsconfig.json', 'package.json'])
			fs.copyFileSync(path.join(WEB, f), path.join(dir, f));
		fs.mkdirSync(path.join(dir, 'test'));
		fs.copyFileSync(path.join(WEB, 'test', 'static_analysis.test.mjs'), path.join(dir, 'test', 'static_analysis.test.mjs'));
		fs.cpSync(path.join(WEB, 'test', 'lint'), path.join(dir, 'test', 'lint'), { recursive: true });
		fs.cpSync(path.join(WEB, 'test', 'types'), path.join(dir, 'test', 'types'), { recursive: true });
		fs.symlinkSync(fs.realpathSync(path.join(WEB, 'node_modules')), path.join(dir, 'node_modules'), 'dir');
		if (file !== null) {
			const src = fs.readFileSync(path.join(dir, file), 'utf8');
			assert.ok(src.includes(from), `the line to break is in ${file}: ${from}`);
			fs.writeFileSync(path.join(dir, file), src.replace(from, to));
		}
		const env = { ...process.env };
		delete env.NODE_TEST_CONTEXT; // the copy's run is its own test run, not a child of this one
		const r = spawnSync(process.execPath, ['--test', 'test/static_analysis.test.mjs'], { cwd: dir, env, encoding: 'utf8', timeout: 120000 });
		const failed = (r.stdout.match(/^not ok \d+ - .*$/gm) || []).map((l) => l.replace(/^not ok \d+ - /, ''));
		return { ok: r.status === 0, failed };
	} finally {
		fs.rmSync(dir, { recursive: true, force: true });
	}
}

const bites = (file, from, to) => {
	const r = gate(file, from, to);
	assert.equal(r.ok, false, 'static_analysis.test.mjs passes with the rule broken');
	return r;
};


const passes = (file, from, to) => assert.deepEqual(gate(file, from, to), { ok: true, failed: [] });
const AFTER_LOOP = 'void mapSupervise(life.signal);';

test('premise: the untouched copy passes; a listener that writes the loop\'s state and a clock in logic are caught', () => {
	assert.deepEqual(gate(null), { ok: true, failed: [] });
	bites('app.js', AFTER_LOOP, AFTER_LOOP + "\n$('pan').addEventListener('dblclick', () => {\n\tmap = null;\n});");
	bites('sky-logic.js', 'export function nextMapStyle(id) {', 'export const now = () => Date.now();\nexport function nextMapStyle(id) {');
});

// ---- gates that cannot fail ----

// R6-G1 "no callback anywhere writes the loop's state" reads the text of .on( / .once( / addEventListener( calls only,
// and the owner check names a write by the nearest `function NAME(` ABOVE it - so anything at the top level after
// mapSupervise's closing brace is "in mapSupervise". A handler set as a property (the page already does
// `br.onmessage = ...`), a frame callback or an observer there writes map / marker unseen.
test('R6-G1 a callback that is not an .on()/addEventListener() call and writes the loop\'s state is caught', () => {
	bites('app.js', AFTER_LOOP, AFTER_LOOP + "\n$('pan').ondblclick = () => {\n\tmap = null;\n};");
	bites('app.js', AFTER_LOOP, AFTER_LOOP + '\nrequestAnimationFrame(() => {\n\tmarker = null;\n});');
	bites('app.js', AFTER_LOOP, AFTER_LOOP + "\nnew ResizeObserver(() => {\n\tmap = null;\n}).observe($('map'));");
});

// R6-G2 "every map listener is one Flag set, one push, or a listed measuring line": only webglcontextlost /
// webglcontextrestored / error have their text checked. The other listed names (moveend, movestart, idle, styledata)
// are checked by NAME: such a listener may do anything but assign map / marker / styleId - here it changes the map's
// style and removes the map, which only the loop does ("the one writer of styleId and of the map's style").
test('R6-G2 a listed map listener (moveend) that changes the map\'s style or removes the map is caught', () => {
	const from = "\tm.on('movestart', () => {";
	bites('app.js', from, "\tm.on('moveend', () => {\n\t\tm.setStyle(mapStyle('osm'));\n\t});\n" + from);
	bites('app.js', from, "\tm.on('moveend', () => {\n\t\tm.remove();\n\t});\n" + from);
});

// R6-G3 "logic modules are pure (no DOM, timers, storage, network, clock)" is a word list; the lint gives logic files
// every browser global (globals.browser), so a global the list does not name passes: a network request by an image,
// the page's address, an idle-time callback, the cache storage.
test('R6-G3 a logic module that uses a browser global the word list does not name is caught', () => {
	const from = 'export function nextMapStyle(id) {';
	const pass = [];
	for (const [what, line] of [
		['network: new Image().src', "export const ping = (u) => { new Image().src = u; };"],
		['DOM: location', 'export const where = () => location.href;'],
		['timer: requestIdleCallback', 'export const later = (f) => requestIdleCallback(f);'],
		['storage: caches', "export const keep = (u) => caches.open('x').then((c) => c.add(u));"],
		['clock: Intl.DateTimeFormat().format()', 'export const today = () => new Intl.DateTimeFormat().format();'],
	])
		if (gate('sky-logic.js', from, line + '\n' + from).ok)
			pass.push(what);
	assert.deepEqual(pass, [], 'these pass the purity gate in sky-logic.js');
});

// ---- gates that are too broad ----

// R6-G4 f682c1d: "select() is given the stop signal, every() loop too, and a Channel.next() anywhere" match the bare
// method name on ANY object: Array.prototype.every, an iterator's next() (the first key of a Map: the LRU idiom) and
// an input's select() are refused in a shell as "a wait without the stop signal".
test('R6-G4 Array.every(), an iterator\'s next() and an input\'s select() in the shell are not taken for waits', () => {
	const from = '// ---- panels, updated in place ----';
	passes('app.js', from, 'export const allFinite = (a) => a.every((x) => Number.isFinite(x));\n' + from);
	passes('app.js', from, 'export const oldestSat = () => satEls.keys().next().value;\n' + from);
	passes('app.js', from, 'export const pickAll = (el) => el.select();\n' + from);
});

// R6-G5 the purity gate refuses the word Date: calendar arithmetic on a time that is GIVEN is pure and JavaScript
// has no other way to do it (the Java gate lets java.time's LocalDate.of through for this reason); and it reads
// string literals, so a sentence for the screen that holds "window" or "Date" is refused too.
test('R6-G5 pure date arithmetic on a given time, and a sentence that holds a listed word, pass the purity gate', () => {
	const from = 'export function nextMapStyle(id) {';
	passes('sky-logic.js', from, 'export const dayKey = (ms) => new Date(ms).toISOString().slice(0, 10);\n' + from);
	passes('sky-logic.js', from, 'export const dayStart = (y, m, d) => Date.UTC(y, m, d);\n' + from);
	passes('sky-logic.js', from, "export const NOTE = 'No satellite list in the last time window';\n" + from);
	// and the clock itself stays refused
	bites('sky-logic.js', from, 'export const today = () => new Date().toISOString();\n' + from);
});
