// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
//
// Review round 5: do the gates added in 7d87230 bite? As gates_review4.test.mjs: each test breaks one house rule in a
// COPY of the page and runs static_analysis.test.mjs there; the gate must fail. Each test below fails on the code as
// reviewed (7d87230): the broken rule passes the gate.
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
	const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'pilot-gate5-'));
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

test('premise: the untouched copy passes the gate, and a sleep without the stop signal is caught', () => {
	assert.deepEqual(gate(null), { ok: true, failed: [] });
	bites('app.js', 'if (await sleep(16, signal) !== TIMEOUT)', 'if (await sleep(16) !== TIMEOUT)');
});

// R5-G1 "every wait in a shell takes the stop signal" reads .wait( / sleep( / .ready( only. The loop's own wait is the
// select(): with no outer signal its arms are never aborted, so the map loop does not wake on stop.
test('R5-G1 a select() that is not given the stop signal is caught', () => {
	bites('app.js', 'const r = await select(signal, arms);', 'const r = await select(null, arms);');
});

// R5-G1 the two periodic loops: every() without { signal } sleeps for good past the page's stop.
test('R5-G1 an every() loop started without the stop signal is caught', () => {
	bites('app.js', 'void every(MEASURE_MS, sendMeasure, { signal: life.signal });', 'void every(MEASURE_MS, sendMeasure);');
});

// R5-G1 Channel.next() outside a select: no timeout, no signal (R4-G4 refuses it only inside a select's text).
test('R5-G1 a Channel.next() wait with neither a timeout nor the stop signal is caught', () => {
	bites('app.js', '\t\tcounts.ctxLost++;\n\t\tafterLoss = true;', '\t\tmapCommand(await mapCmd.next(), cur);\n\t\tcounts.ctxLost++;\n\t\tafterLoss = true;');
});

// R5-G2 "its platform callbacks only set a Flag or push the Channel": the listener list is read from makeMap's text,
// and the writer check takes the nearest `function NAME(` as the owner. A listener registered inside mapRun is
// "in mapRun", so a callback that writes the loop's state there is taken for the loop itself.
test('R5-G2 a map callback registered inside mapRun that writes the loop\'s state is caught', () => {
	bites('app.js', '\t\tmap = cur.m;\n\t\tmarker = null;',
		"\t\tmap = cur.m;\n\t\tcur.m.on('remove', () => {\n\t\t\tmap = null;\n\t\t});\n\t\tmarker = null;");
});

// R5-G3 "logic modules are pure (no DOM, timers, storage, network, clock)": the network is looked for as fetch( only.
test('R5-G3 a logic module that opens a network connection (XMLHttpRequest, WebSocket) is caught', () => {
	bites('sky-logic.js', 'export function nextMapStyle(id) {', "export const ask = (u) => { const x = new XMLHttpRequest(); x.open('GET', u); x.send(); };\nexport function nextMapStyle(id) {");
	bites('measure-logic.js', 'export function jank(', "export const up = (u) => new WebSocket(u);\nexport function jank(");
});
