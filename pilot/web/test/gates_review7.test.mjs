// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
//
// Review round 7 (code as of 52a8665): the gates of static_analysis.test.mjs, both ways. As gates_review6.test.mjs,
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
	const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'pilot-gate7-'));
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

/** The gate's verdict on a copy of the page with the whole text of `file` replaced. */
function gateSrc(file, text) {
	const src = fs.readFileSync(path.join(WEB, file), 'utf8');
	return gate(file, src, text);
}

const bites = (file, from, to) => {
	const r = gate(file, from, to);
	assert.equal(r.ok, false, 'static_analysis.test.mjs passes with the rule broken');
	return r;
};


const passes = (file, from, to) => assert.deepEqual(gate(file, from, to), { ok: true, failed: [] });
const AFTER_LOOP = 'void mapSupervise(life.signal);';

const PANELS = '// ---- panels, updated in place ----';
const LISTENER = "$('pan').addEventListener('dblclick', () => {\n\tmap = null;\n});\n";
const TIMER = "$('pan').addEventListener('dblclick', () => {\n\tsetTimeout(() => post({ k: 'late' }), 5);\n});\n";
const IN_LOGIC = 'export function nextMapStyle(id) {';

test('premise: the untouched copy passes; a listener that writes the loop\'s state, an own timer and a top-level write are caught', () => {
	assert.deepEqual(gate(null), { ok: true, failed: [] });
	bites('app.js', PANELS, LISTENER + PANELS);
	bites('app.js', PANELS, TIMER + PANELS);
	bites('app.js', AFTER_LOOP, AFTER_LOOP + '\nmap = null;');
	// the harmless halves of the changes below pass on their own
	passes('app.js', PANELS, "$('pan').setAttribute('data-accept', 'image/*');\n" + PANELS);
});

// ---- gates that cannot fail ----

// R7-G1 strip() takes comments out BEFORE strings are emptied, so a string that holds "/*" (a MIME wildcard such as
// 'image/*' or '*/*') opens a "comment" that runs to the next "*/" - the end of the next doc comment, 180 lines on.
// Everything between is invisible to every text gate (state writers, what changes a map, .then / new Promise / own
// timers, the waits). The same listener and timer the premise catches pass behind such a string.
test('R7-G1 a string that holds "/*" does not hide the code after it from the gates', () => {
	const mime = "$('pan').setAttribute('data-accept', 'image/*');\n";
	bites('app.js', PANELS, mime + LISTENER + PANELS);
	bites('app.js', PANELS, mime + TIMER + PANELS);
});

// R7-G2 bodies() / owner() count braces in the text: strings are emptied first (codeOnly), regex literals are not.
// A regex literal with an opening brace inside mapSupervise never lets its body end, so a write of the loop's state
// at the TOP LEVEL after it is "in mapSupervise" and passes (the premise catches the same write).
// An arrow WITHOUT braces has no body of its own: a listener `() => (marker = null)` registered inside one of the
// loop's functions is "the loop" to owner().
test('R7-G2 a regex literal with a brace, or an arrow without braces, does not pass a callback / top-level write as the loop\'s', () => {
	const err = 'String(e && e.message || e).slice(0, 120)';
	passes('app.js', err, "String(e && e.message || e).replace(/[{]/g, '(').slice(0, 120)"); // harmless alone
	const src = fs.readFileSync(path.join(WEB, 'app.js'), 'utf8');
	assert.ok(src.includes(err) && src.includes(AFTER_LOOP));
	const pass = [];
	if (gateSrc('app.js', src.replace(err, "String(e && e.message || e).replace(/[{]/g, '(').slice(0, 120)").replace(AFTER_LOOP, AFTER_LOOP + '\nmap = null;')).ok)
		pass.push('a top-level `map = null` after a regex literal with "{" in mapSupervise');
	// a listener registered in the loop, written as an arrow without braces
	const arms = '\t\t\tconst arms = {';
	if (gate('app.js', arms, "\t\t\tcur.m.once('idle', () => (marker = null));\n" + arms).ok)
		pass.push('a map listener in mapRun that writes marker, as an arrow without braces');
	assert.deepEqual(pass, [], 'these pass the gate');
});

// R7-G3 "logic modules are pure" = no-undef without browser globals + a clock word list. Neither sees a browser API
// reached through globalThis (an ES global), a timer or the shell imported from another module, or `new Date`
// written without parentheses (the `+new Date` idiom).
test('R7-G3 a logic module that reaches a browser API through globalThis, imports the timer module or reads the clock as `new Date` is caught', () => {
	const pass = [];
	for (const [what, line] of [
		['network: globalThis.fetch', 'export const get = (u) => globalThis.fetch(u);'],
		['storage: globalThis.localStorage', "export const keep = (v) => globalThis.localStorage.setItem('k', v);"],
		['timer: globalThis.setTimeout', 'export const later = (f) => globalThis.setTimeout(f, 5);'],
		['timer: import of sync.js', "import { sleep } from './sync.js';\nexport const later = (ms, s) => sleep(ms, s);"],
		['clock: +new Date', 'export const stamp = () => +new Date;'],
	])
		if (gate('sky-logic.js', IN_LOGIC, line + '\n' + IN_LOGIC).ok)
			pass.push(what);
	assert.deepEqual(pass, [], 'these pass the purity gate in sky-logic.js');
});

// ---- gates that are too broad ----

// R7-G4 the same brace count, the other way: a regex literal with a CLOSING brace in one of the loop's own functions
// ends its body early for owner(), and the function's own, unchanged writes below it are "at the top level".
test('R7-G4 a regex literal with "}" in mapCommand does not make its own writes of styleId fail the gate', () => {
	const from = "\tif (c.k === 'pick') {";
	passes('app.js', from, "\tif (/^[}]$/.test(String(c.k)))\n\t\treturn;\n" + from);
});
