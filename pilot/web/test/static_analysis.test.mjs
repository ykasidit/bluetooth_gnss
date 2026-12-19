// Bluetooth GNSS pilot - static analysis of the page, the same bar as BatRay's (clearevo_online_tools test/common):
// ESLint with every rule an error, the type-aware rules (no-floating-promises = an async call is awaited or marked
// `void f()`), house/ui-after-await, tsc --checkJs with no hard finding, and the house rules (one loop per lifecycle,
// callbacks only set a Flag or push a Channel, no .then / new Promise / own timers, pure logic modules).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
// The rule tables are copies of clearevo_online_tools test/common/eslint_rules.mjs and test/lint/ui_after_await.mjs
// (phase 4 shares one copy).
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { ESLint } from 'eslint';
import js from '@eslint/js';
import globals from 'globals';
import tseslint from 'typescript-eslint';
import ts from 'typescript';
import { uiAfterAwait } from './lint/ui_after_await.mjs';
import { RULES, OFF, TYPED_RULES } from './lint/eslint_rules.mjs';

const WEB = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const FILES = ['app.js', 'sky-logic.js', 'measure-logic.js', 'sync.js'];
const SHELLS = ['app.js'];
const LOGIC = ['sky-logic.js', 'measure-logic.js'];
// the pilot's own paint functions, beyond BatRay's names, for house/ui-after-await (R4-G1)
const PAINTS = ['noMap', 'setStyleLabel', 'renderSky', 'renderBars', 'render', 'blankCheck', 'sendMeasure'];
const read = (f) => fs.readFileSync(path.join(WEB, f), 'utf8');
const strip = (s) => s.replace(/\/\*[\s\S]*?\*\//g, '').replace(/(^|[^:\\'"`])\/\/.*$/gm, '$1');
/** Code with comments gone and every string / template literal emptied (a sentence naming a word is no use of it: R6-G5). */
const codeOnly = (src) => strip(src).replace(/'(?:[^'\\\n]|\\.)*'|"(?:[^"\\\n]|\\.)*"|`(?:[^`\\]|\\.)*`/g, "''");

/** [start, end, name] of every function body (brace-matched): a declaration has its name, anything else is anonymous. */
function bodies(src) {
	const out = [];
	const re = /(?:^|[^\w$.])(?:async\s+)?function\s*(\w*)\s*\([^)]*\)\s*\{|=>\s*\{/g;
	for (const m of src.matchAll(re)) {
		const open = m.index + m[0].length - 1;
		let depth = 0, i = open;
		for (; i < src.length; i++) {
			if (src[i] === '{')
				depth++;
			else if (src[i] === '}' && --depth === 0)
				break;
		}
		const named = /function\s*(\w+)/.exec(m[0]);
		const decl = named && /^(?:^|[\n;{}])\s*(?:export\s+)?(?:async\s+)?function/.test(src.slice(Math.max(0, m.index - 1), m.index + m[0].length).replace(/^[^\n;{}]*/, '\n'));
		out.push([open, i, decl ? named[1] : '(callback)']);
	}
	return out;
}

/** The innermost function a position is in: its name, '(callback)' for an arrow / function expression, or '(top level)'. */
function owner(src, at) {
	let best = null;
	for (const b of bodies(src))
		if (b[0] < at && at < b[1] && (!best || b[0] > best[0]))
			best = b;
	return best ? best[2] : '(top level)';
}

test('eslint: zero findings, every rule an error, type-aware promise rules on', async () => {
	for (const k of Object.keys(OFF))
		assert.ok(RULES[k] === 'off' || !(k in RULES), `${k} is listed OFF but set`);
	const eslint = new ESLint({
		cwd: WEB,
		overrideConfigFile: true,
		overrideConfig: [
			js.configs.recommended,
			{ linterOptions: { reportUnusedDisableDirectives: 'error' } },
			{ files: FILES, languageOptions: { parser: tseslint.parser, parserOptions: { project: './tsconfig.json', tsconfigRootDir: WEB } },
				plugins: { '@typescript-eslint': tseslint.plugin, house: { rules: { 'ui-after-await': uiAfterAwait } } },
				rules: { ...TYPED_RULES, 'house/ui-after-await': ['error', { extra: PAINTS }] } },
			{ files: FILES, ignores: LOGIC, languageOptions: { ecmaVersion: 2024, sourceType: 'module', globals: { ...globals.browser, maplibregl: 'readonly' } }, rules: RULES },
			// the logic modules see NO browser global (globals merge across blocks, so they are left out above):
			// no-undef refuses any DOM, timer, storage or network API by name, whatever it is called (R6-G3); the
			// clock reads that are plain JavaScript are refused below
			// typescript-eslint also declares the names of tsconfig's libs (dom): the logic files get ES only
			{ files: LOGIC, languageOptions: { ecmaVersion: 2024, sourceType: 'module', globals: { ...globals.es2021 }, parserOptions: { lib: ['es2022'] } },
				rules: { ...RULES, 'no-undef': 'error' } },
		],
	});
	const results = await eslint.lintFiles(FILES);
	assert.equal(results.length, FILES.length);
	const lines = [];
	for (const r of results)
		for (const m of r.messages)
			lines.push(`${path.basename(r.filePath)}:${m.line}:${m.column} ${m.ruleId || 'parse'} ${m.message}`);
	assert.deepEqual(lines, [], `eslint findings:\n${lines.join('\n')}`);
});

test('every eslint-disable directive carries a reason (-- why)', () => {
	const bad = [];
	for (const f of FILES)
		read(f).split('\n').forEach((l, i) => {
			const m = l.match(/eslint-disable(?:-next-line|-line)?\s+([^\s]+)(.*)$/);
			if (m && !/\s--\s\S/.test(m[2]))
				bad.push(`${f}:${i + 1}`);
		});
	assert.deepEqual(bad, []);
});

// the rustc side: a name that does not exist, a wrong argument count, an impossible comparison
const HARD = new Set([2304, 2551, 2552, 2554, 2367, 2365, 2588, 2448, 2454, 2353, 2693, 2349]);
test('tsc --checkJs: no hard finding', () => {
	const cfg = ts.getParsedCommandLineOfConfigFile(path.join(WEB, 'tsconfig.json'), {}, { ...ts.sys, onUnRecoverableConfigFileDiagnostic: (d) => { throw new Error(String(d.messageText)); } });
	const program = ts.createProgram(cfg.fileNames, cfg.options);
	const hard = ts.getPreEmitDiagnostics(program).filter((d) => d.file && HARD.has(d.code)).map((d) => {
		const { line } = d.file.getLineAndCharacterOfPosition(d.start);
		return `${path.basename(d.file.fileName)}:${line + 1} TS${d.code} ${ts.flattenDiagnosticMessageText(d.messageText, ' ').slice(0, 160)}`;
	});
	assert.deepEqual(hard, [], hard.join('\n'));
	assert.ok(program.getSourceFiles().some((s) => s.fileName.endsWith('/app.js')), 'app.js was checked');
});

test('house rules: the shell has no .then chains, hand-rolled Promises, async callbacks or own timers (sync.js owns them)', () => {
	for (const f of SHELLS) {
		const src = strip(read(f));
		for (const [what, re] of [['.then(', /\.then\(/g], ['new Promise(', /new Promise\(/g], ['async callback', /(=|,|\()\s*async\s*\(/g],
			['setTimeout / setInterval', /\bset(Timeout|Interval)\(/g]])
			assert.equal((src.match(re) || []).length, 0, `${f}: ${what} - use await and a sync.js primitive (sleep, Flag, Channel, select, every)`);
	}
});

/** The name of the function a position is in (the nearest `function NAME(` before it at the start of a line). */
function enclosing(src, at) {
	const before = src.slice(0, at);
	const all = [...before.matchAll(/^(?:async )?function (\w+)\(/gm)];
	return all.length ? all[all.length - 1][1] : '(top level)';
}

test('house rules: the map has one loop, and its platform callbacks only set a Flag or push the Channel', () => {
	const src = strip(read('app.js'));
	assert.equal((src.match(/async function mapRun\(/g) || []).length, 1, 'one mapRun');
	// started once, supervised (R4-G3)
	assert.equal((src.match(/(?<!function )\bmapRun\(\w/g) || []).length, 1, 'mapRun is called in one place (its supervisor)');
	assert.equal((src.match(/void mapSupervise\(/g) || []).length, 1, 'one supervised start');
	// the loop's state is written by the loop (R4-G2, R6-G1): the innermost function around each write must be one of
	// its named functions - never a callback of any kind (listener, rAF, observer, onclick) and never the top level
	const code = codeOnly(read('app.js'));
	for (const [name, re, owners] of [['map', /(?<![\w.])map = /g, ['mapRun', 'mapSupervise']],
		['marker', /(?<![\w.])marker = /g, ['mapRun', 'mapSupervise', 'frame']],
		['styleId', /(?<![\w.])styleId = /g, ['mapCommand']]])
		for (const m of code.matchAll(re)) {
			if (/^let /.test(code.slice(code.lastIndexOf('\n', m.index) + 1)))
				continue; // the declaration
			const f = owner(code, m.index);
			assert.ok(owners.includes(f), `${name} written in ${f}: only ${owners.join(' / ')} (callbacks set a Flag or push mapCmd)`);
		}
	// R6-G2: what changes or ends a map happens in the loop's own functions, never in a callback
	for (const m of code.matchAll(/\.setStyle\(|\b(?:m|cur\.m|old|map)\.remove\(|(?<!function )\baskStyle\(|(?<!function )\bnoMap\(/g)) {
		const f = owner(code, m.index);
		assert.ok(['mapRun', 'mapSupervise', 'mapCommand', 'askStyle', 'makeMap'].includes(f) && f !== '(callback)',
			`${m[0]} in ${f}: only the map loop's own functions change or end a map`);
	}
	// every map listener, wherever it is registered, is one Flag set, one push, or a listed measuring line
	for (const m of src.matchAll(/\b(?:m|cur\.m|map|old)\.(?:on|once)\('(\w+)'/g))
		assert.ok(['webglcontextlost', 'webglcontextrestored', 'styledata', 'error', 'idle', 'moveend', 'movestart'].includes(m[1]),
			`a new map listener '${m[1]}': list it here once it only sets a Flag or pushes mapCmd`);
	for (const ev of ['webglcontextlost', 'webglcontextrestored'])
		assert.match(src, new RegExp(`m\\.on\\('${ev}', \\(\\) => f\\.\\w+\\.set\\(true\\)\\)`), `${ev} only sets its Flag`);
	assert.match(src, /m\.on\('error', \(e\) => \{\s*mapCmd\.push\(/, 'a map error only pushes into mapCmd');
	assert.match(src, /\$\('style'\)\.addEventListener\('click', \(\) => mapCmd\.push\(\{ k: 'pick' \}\)\)/, 'the Map button only pushes');
	assert.equal((src.match(/(?<!let )styleId = /g) || []).length, 2, 'styleId is written in mapCommand only (pick, fallback)');
});

/** The text of each call `name(` ... `)` in src, parentheses matched. */
function calls(src, re) {
	const out = [];
	for (const m of src.matchAll(re)) {
		let depth = 0, i = m.index + m[0].length - 1;
		for (; i < src.length; i++) {
			if (src[i] === '(')
				depth++;
			else if (src[i] === ')' && --depth === 0)
				break;
		}
		out.push(src.slice(m.index, i + 1));
	}
	return out;
}

test('house rules: a select() arm on a Channel is ready() and the loop take()s after it (next() loses the item: R4-G4)', () => {
	for (const f of SHELLS)
		for (const c of calls(strip(read(f)), /\bselect\(/g))
			assert.doesNotMatch(c, /\.next\(/, `${f}: ${c.slice(0, 80)}`);
});

test('house rules: every wait in a shell takes the stop signal, and a Flag wait also a timeout or the signal (R4-G5)', () => {
	for (const f of SHELLS) {
		const src = strip(read(f));
		for (const c of calls(src, /\.wait\(/g))
			assert.match(c, /signal/, `${f}: a wait without the stop signal: ${c}`);
		for (const c of calls(src, /\bsleep\(/g))
			assert.match(c, /,\s*\w*signal\w*\s*\)$|,\s*s\)$/, `${f}: a sleep without the stop signal: ${c}`);
		for (const c of calls(src, /\.ready\(/g))
			assert.match(c, /signal/, `${f}: a channel wait without the stop signal: ${c}`);
		// R5-G1: select() is given the stop signal, every() loop too, and a Channel.next() anywhere
		// sync.js's select / every are called bare; a method of the same name (Array.every, input.select) is not a
		// wait (R6-G4); next() only counts on a Channel this file made
		for (const c of calls(src, /(?<![\w.$])select\(/g))
			assert.match(c, /^select\(\s*[\w.]*signal\b/, `${f}: a select without the stop signal: ${c.slice(0, 60)}`);
		for (const c of calls(src, /(?<![\w.$])every\(/g))
			assert.match(c, /signal/, `${f}: an every() loop without the stop signal: ${c}`);
		for (const ch of src.matchAll(/\b(\w+) = new Channel\(/g))
			for (const c of calls(src, new RegExp(`\\b${ch[1]}\\.next\\(`, 'g')))
				assert.match(c, /signal/, `${f}: ${ch[1]}.next() without the stop signal: ${c}`);
	}
});

test('house rules: logic modules are pure (no browser API: no-undef above; no clock read here)', () => {
	// a clock read: Date.now(), new Date() / Date() with no time given, performance.*, an Intl format of "now";
	// new Date(ms) and Date.UTC(...) on a given time are pure arithmetic (R6-G5)
	const clock = /\bDate\.now\(|\bnew Date\(\s*\)|(?<![\w.])Date\(\s*\)|\bperformance\b|\.format\(\s*\)|\bprocess\.hrtime/;
	for (const f of LOGIC) {
		const m = codeOnly(read(f)).match(clock);
		assert.equal(m, null, `${f} reads the clock: ${m && m[0]}`);
	}
});
