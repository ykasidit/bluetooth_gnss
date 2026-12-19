// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
//
// Review round 10 (code as of 8ce5a45): the gates of static_analysis.test.mjs. As gates_review8.test.mjs, each test
// changes a COPY of the page and runs the gate there. The R10-G1 tests fail on the code as reviewed; the premise and
// the "kept" test pass.
//
// R10-G1 "every wait in a shell takes the stop signal" (and CLAUDE.md: "Every wait has a timeout and wakes on stop
// ... never an untimed await()") looks only at sync.js's own waits: select / every / sleep, x.wait, a Channel's
// ready / next. An `await` of anything else is not looked at, so the most ordinary untimed waits a page has pass
// every gate (ESLint, tsc, the house rules):
//   - `await map.once('idle')` - MapLibre's own promise form of once() (no listener = a Promise), and 'idle' /
//     'moveend' / 'styledata' are on the gate's list of allowed listeners, so the listener gate lets it through too.
//     'idle' needs a drawn frame: on a page behind another app, or a map whose context was lost, it never comes. In
//     panRun that leaves panTest true for good (the Pan test button dead, no pan numbers from then on); in mapRun
//     the one loop no longer serves a lost context or the Map button.
//   - `await fetch(url)` with no signal and no deadline (a captive network takes the connection and never answers:
//     the very case R8-W1 bounded for the style).
//   - `await document.fonts.ready`.
// Fix: in a shell, the operand of every `await` is a sync.js wait (which the gate already requires the signal on)
// or a call of an async function declared in that file (mapRun, ...); anything else goes through select() with a
// sleep arm. The page as reviewed has only such awaits (select, Flag.wait, sleep, mapRun), so nothing correct is
// refused.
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
	const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'pilot-gate10-'));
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


/** The changes that pass the gate, of [what, file, from, to]. */
function passing(list) {
	const pass = [];
	for (const [what, file, from, to] of list)
		if (gate(file, from, to).ok)
			pass.push(what);
	return pass;
}


const PAN_TOP = '\tpanTest = true;\n\tpanStart = null;';
const LOOP_TOP = '\t\tfor (;;) {\n\t\t\tconst arms = {';

test('premise: the untouched copy passes; a sync.js wait without the stop signal is caught', () => {
	assert.deepEqual(gate(null), { ok: true, failed: [] });
	bites('app.js', AFTER_LOOP, 'void sleep(5);\n' + AFTER_LOOP);
});

test('R10-G1 an untimed await of MapLibre\'s promise form of once() (\'idle\' never comes on a hidden page) fails the gate', () => {
	const pass = passing([
		['panRun: await map.once(\'idle\')', 'app.js', PAN_TOP, '\tpanTest = true;\n\tawait map.once(\'idle\');\n\tpanStart = null;'],
		['mapRun: await cur.m.once(\'idle\')', 'app.js', LOOP_TOP, '\t\tawait cur.m.once(\'idle\');\n' + LOOP_TOP],
	]);
	assert.deepEqual(pass, [], 'these untimed waits pass every gate');
});

test('R10-G1 an untimed await of a platform promise (fetch without a signal, document.fonts.ready) in the shell fails the gate', () => {
	const pass = passing([
		['await fetch(url) with no signal', 'app.js', AFTER_LOOP,
			'async function tileProbe() {\n\tconst r = await fetch(\'https://tile.openstreetmap.org/0/0/0.png\');\n\tpost({ k: \'tile\', ok: r.ok });\n}\nvoid tileProbe();\n' + AFTER_LOOP],
		['await document.fonts.ready', 'app.js', AFTER_LOOP,
			'async function fontsRun() {\n\tawait document.fonts.ready;\n\tpost({ k: \'fonts\' });\n}\nvoid fontsRun();\n' + AFTER_LOOP],
	]);
	assert.deepEqual(pass, [], 'these untimed waits pass every gate');
});

// kept for the fix: the bounded forms of the same waits must go on passing
test('R10-G1 kept: the same waits through select() with a sleep arm and the stop signal pass the gate', () => {
	const ok = gate('app.js', AFTER_LOOP,
		'async function idleRun(signal) {\n\tconst idle = new Flag();\n\tconst r = await select(signal, { idle: (s) => idle.wait(true, { signal: s }), late: (s) => sleep(5000, s) });\n\tpost({ k: \'idle\', late: r.key === \'late\' });\n}\nvoid idleRun(life.signal);\n' + AFTER_LOOP);
	assert.deepEqual(ok, { ok: true, failed: [] });
});
