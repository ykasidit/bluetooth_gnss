// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
//
// Review round 8 (code as of 973e405): the gates of static_analysis.test.mjs on the AST, both ways. As
// gates_review7.test.mjs, each test changes a COPY of the page and runs the gate there. "cannot fail": a broken rule
// passes. "too broad": correct code that breaks no rule is refused. Each test below fails on the code as reviewed,
// the premise apart. Only plain code a reviewer would not stop at is listed (no eval, no computed member names).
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
	const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'pilot-gate8-'));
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


const AFTER_LOOP = 'void mapSupervise(life.signal);';

const PANELS = '// ---- panels, updated in place ----';

const IN_LOGIC = 'export function nextMapStyle(id) {';
const LISTEN = (body) => "$('pan').addEventListener('dblclick', () => {\n\t" + body + "\n});\n";

/** The changes that pass the gate, of [what, file, from, to]. */
function passing(list) {
	const pass = [];
	for (const [what, file, from, to] of list)
		if (gate(file, from, to).ok)
			pass.push(what);
	return pass;
}

test('premise: the untouched copy passes; a listener that writes the loop\'s state, removes the map or reads the clock in a logic module is caught', () => {
	assert.deepEqual(gate(null), { ok: true, failed: [] });
	bites('app.js', PANELS, LISTEN('map = null;') + PANELS);
	bites('app.js', PANELS, LISTEN("styleId = 'osm';") + PANELS);
	bites('app.js', PANELS, LISTEN('if (map)\n\t\tmap.remove();') + PANELS);
	bites('app.js', PANELS, LISTEN('askStyle({ m: map, f: {} });') + PANELS);
	bites('sky-logic.js', IN_LOGIC, 'export const age = (t) => Date.now() - t;\n' + IN_LOGIC);
	bites('app.js', AFTER_LOOP, 'void sleep(5);\n' + AFTER_LOOP);
});

// ---- gates that cannot fail ----

// R8-G1 The gate asks which function a write of the loop's state is IN (mapCommand may write styleId, makeMap may
// build a map), never who CALLS that function: mapRun's callers are checked, its helpers' are not. A listener that
// calls mapCommand() writes styleId and the button's label from a callback - a second writer beside the loop, the
// thing the Channel is there to prevent - and a listener that calls makeMap() makes a second map in #map with its
// own listeners pushing into mapCmd. Both pass.
test('R8-G1 a listener that calls the loop\'s own helpers (mapCommand, makeMap) is a second writer and fails the gate', () => {
	assert.deepEqual(passing([
		['a listener calls mapCommand({ k: \'pick\' }, null): styleId written from a callback', 'app.js', PANELS,
			"$('pan').addEventListener('dblclick', () => mapCommand({ k: 'pick' }, null));\n" + PANELS],
		['a listener calls makeMap(): a second map from a callback', 'app.js', PANELS, LISTEN('makeMap();') + PANELS],
	]), [], 'these pass the gate');
});

// R8-G2 "what ends a map happens in the loop's own functions" matches the callee's TEXT against
// ^(m|cur\.m|old|map)\.remove$. With optional chaining the text is "map?.remove" (the premise's `if (map)
// map.remove()` written the modern way), and a local with any other name is not on the list. "The loop's state is
// written by the loop" sees `x = ...`, `x++`: a destructuring assignment or a for-of target is a write too.
test('R8-G2 map?.remove() in a listener, a map removed through a local, and a destructuring write of the loop\'s state fail the gate', () => {
	assert.deepEqual(passing([
		['map?.remove() in a pagehide listener', 'app.js', PANELS, "window.addEventListener('pagehide', () => map?.remove());\n" + PANELS],
		['const shownMap = map; shownMap.remove() in a listener', 'app.js', PANELS, LISTEN('const shownMap = map;\n\tif (shownMap)\n\t\tshownMap.remove();') + PANELS],
		['[map, marker] = [null, null] in a listener', 'app.js', PANELS, LISTEN('[map, marker] = [null, null];') + PANELS],
	]), [], 'these pass the gate');
});

// R8-G3 hasSignal() takes ANY identifier whose name contains "signal" in the arguments as the stop signal. In a GNSS
// page "signal" is the domain's own word (signal levels, C/N0): a wait whose only argument is a period named after
// it has no stop signal and no way to end with the page, and passes. (The premise catches the same wait with 5.)
test('R8-G3 a wait whose argument is merely NAMED *signal* (no AbortSignal) fails the gate', () => {
	assert.deepEqual(passing([
		['sleep(SIGNAL_SETTLE_MS)', 'app.js', AFTER_LOOP, 'const SIGNAL_SETTLE_MS = 5;\nvoid sleep(SIGNAL_SETTLE_MS);\n' + AFTER_LOOP],
		['every(ms, job, { first: signalBarsMs })', 'app.js', AFTER_LOOP, 'const signalBarsMs = 500;\nvoid every(1000, blankCheck, { first: signalBarsMs });\n' + AFTER_LOOP],
	]), [], 'these pass the gate');
});

// R8-G4 clockReads() refuses the CALL Date.now(). The injected clock with a default - what someone writes to make a
// logic function "testable" - names Date.now without calling it there, and the module reads the clock whenever the
// caller leaves the argument out. Passes.
test('R8-G4 a logic module whose function defaults its clock to Date.now fails the gate', () => {
	assert.deepEqual(passing([
		['(t, now = Date.now) => now() - t', 'sky-logic.js', IN_LOGIC, 'export function age(t, now = Date.now) {\n\treturn now() - t;\n}\n' + IN_LOGIC],
	]), [], 'these pass the purity gate in sky-logic.js');
});

// ---- gates that are too broad ----

// R8-G5 "no global object" refuses the identifiers window / self / global / frames / parent / top wherever they are a
// value - also as a local, a parameter or an object key of the module's own. Unresolved, those names are already
// refused by no-undef (the logic files get no browser global); only globalThis (an ES global) needs the name check.
// So plain pure code cannot say "top" or "parent".
test('R8-G5 a logic module may name its own local, parameter or key top / parent / self', () => {
	const refused = [];
	for (const [what, code] of [
		['const top = list.slice(0, 3)', 'export function strongest(list) {\n\tconst top = list.slice(0, 3);\n\treturn top;\n}\n'],
		['a parameter named parent', 'export function depth(parent) {\n\treturn parent ? 1 : 0;\n}\n'],
		['an object key top', 'export function box(y) {\n\treturn { top: y, left: 0 };\n}\n'],
		['a local named self', 'export function own(list) {\n\tconst self = list[0];\n\treturn self;\n}\n'],
	])
		if (!gate('sky-logic.js', IN_LOGIC, code + IN_LOGIC).ok)
			refused.push(what);
	assert.deepEqual(refused, [], 'pure code in sky-logic.js the purity gate refuses');
});
