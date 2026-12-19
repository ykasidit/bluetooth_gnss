// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
//
// Review round 4: do the gates bite? Each test breaks one house rule in a COPY of the page (a temp dir) and runs
// static_analysis.test.mjs there; the gate must fail. The first two are premises (the untouched copy passes, a
// setTimeout in the shell is caught); the rest fail on the code as reviewed (f3ec451): the gate lets the broken
// rule through. CLAUDE.md "Safety and static analysis": "Gates live in tests"; BatRay proves each lint rule with a
// fixture (test/lint/fixtures, `// FLAG` lines) - the pilot's copy of the rules came without them.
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
	const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'pilot-gate-'));
	try {
		for (const f of ['app.js', 'sky-logic.js', 'measure-logic.js', 'sync.js', 'tsconfig.json', 'package.json'])
			fs.copyFileSync(path.join(WEB, f), path.join(dir, f));
		fs.mkdirSync(path.join(dir, 'test'));
		fs.copyFileSync(path.join(WEB, 'test', 'static_analysis.test.mjs'), path.join(dir, 'test', 'static_analysis.test.mjs'));
		fs.cpSync(path.join(WEB, 'test', 'lint'), path.join(dir, 'test', 'lint'), { recursive: true });
		fs.cpSync(path.join(WEB, 'test', 'types'), path.join(dir, 'test', 'types'), { recursive: true });
		fs.symlinkSync(path.join(WEB, 'node_modules'), path.join(dir, 'node_modules'), 'dir');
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

test('premise: the untouched copy passes the gate', () => {
	assert.deepEqual(gate(null), { ok: true, failed: [] });
});

test('premise: a setTimeout in the shell is caught', () => {
	bites('app.js', 'window.btgnssReceive = onData;', 'window.btgnssReceive = onData;\nsetTimeout(() => sendMeasure(), 5);');
});

// R4-G1 house/ui-after-await knows BatRay's paint names only ($, render*, setStatus, ...): the pilot's own (noMap,
// setStyleLabel) are not listed (the rule takes them as its `extra` option, static_analysis passes none).
test('R4-G1 a paint (noMap) after an await without a re-check is caught', () => {
	bites('app.js', 'await cur.f.restored.wait(true, { ms: RESTORE_WAIT_MS, signal }); // TIMEOUT: the browser never restores it',
		'await cur.f.restored.wait(true, { ms: RESTORE_WAIT_MS, signal });\n\t\tnoMap(MAP_LOST);');
});

// R4-G2 "its platform callbacks only set a Flag or push the Channel" checks three listeners by their exact text; a
// further listener that writes the loop's state passes.
test('R4-G2 a map callback that writes the loop\'s state (map, marker) is caught', () => {
	bites('app.js', "\tm.on('webglcontextlost', () => f.lost.set(true));",
		"\tm.on('webglcontextlost', () => f.lost.set(true));\n\tm.on('webglcontextlost', () => {\n\t\tmap = null;\n\t\tmarker = null;\n\t});");
});

// R4-G3 "one loop": the gate counts the definition of mapRun, not its starts (CLAUDE.md: start refuses a second loop).
test('R4-G3 a second mapRun started beside the first is caught', () => {
	// (since R4-W2 the loop is started through its supervisor: the second start is a bare mapRun beside it)
	bites('app.js', 'void mapSupervise(life.signal);', 'void mapSupervise(life.signal);\nvoid mapRun(life.signal);');
});

// R4-G4 Channel.next() as a select arm loses the command when the other arm wins the same turn (sync.js says so;
// BatRay's gate refuses `.next({ signal` in a select). The pilot's copy of the rules has no such gate.
test('R4-G4 Channel.next() as a select() arm (a lost command) is caught', () => {
	// (since R4-W3 the arms are built before the select: the mutation swaps the inner loop's channel arm)
	bites('app.js', "const arms = { lost: (s) => cur.f.lost.wait(true, { signal: s }), c: (s) => mapCmd.ready({ signal: s }) };",
		"const r0 = await select(signal, { lost: (s) => cur.f.lost.wait(true, { signal: s }), c: (s) => mapCmd.next({ signal: s }) });\n\t\t\tvoid r0;\n\t\t\tconst arms = { lost: (s) => cur.f.lost.wait(true, { signal: s }), c: (s) => mapCmd.ready({ signal: s }) };");
});

// R4-G5 "every wait has a timeout and wakes on stop": nothing checks a wait's arguments.
test('R4-G5 a wait without a timeout or the stop signal is caught', () => {
	bites('app.js', 'await cur.f.restored.wait(true, { ms: RESTORE_WAIT_MS, signal });',
		'await cur.f.restored.wait(true, { ms: RESTORE_WAIT_MS });\n\t\tawait cur.f.read.wait(true);');
});

// R4-G6 "pure logic: no clock": Date.now and performance.* are looked for, `new Date()` is not.
test('R4-G6 a logic module that reads the clock with new Date() is caught', () => {
	bites('sky-logic.js', 'export function nextMapStyle(id) {', 'export const stamp = () => new Date().getTime();\nexport function nextMapStyle(id) {');
});
