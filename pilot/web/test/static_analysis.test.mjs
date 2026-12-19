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
const read = (f) => fs.readFileSync(path.join(WEB, f), 'utf8');
const strip = (s) => s.replace(/\/\*[\s\S]*?\*\//g, '').replace(/(^|[^:\\'"`])\/\/.*$/gm, '$1');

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
				plugins: { '@typescript-eslint': tseslint.plugin, house: { rules: { 'ui-after-await': uiAfterAwait } } }, rules: TYPED_RULES },
			{ files: FILES, languageOptions: { ecmaVersion: 2024, sourceType: 'module', globals: { ...globals.browser, maplibregl: 'readonly' } }, rules: RULES },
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

test('house rules: the map has one loop, and its platform callbacks only set a Flag or push the Channel', () => {
	const src = strip(read('app.js'));
	assert.equal((src.match(/async function mapRun\(/g) || []).length, 1, 'one mapRun');
	for (const ev of ['webglcontextlost', 'webglcontextrestored'])
		assert.match(src, new RegExp(`m\\.on\\('${ev}', \\(\\) => f\\.\\w+\\.set\\(true\\)\\)`), `${ev} only sets its Flag`);
	assert.match(src, /m\.on\('error', \(e\) => \{\s*mapCmd\.push\(/, 'a map error only pushes into mapCmd');
	assert.match(src, /\$\('style'\)\.addEventListener\('click', \(\) => mapCmd\.push\(\{ k: 'pick' \}\)\)/, 'the Map button only pushes');
	assert.equal((src.match(/(?<!let )styleId = /g) || []).length, 2, 'styleId is written in mapCommand only (pick, fallback)');
});

test('house rules: logic modules are pure (no DOM, timers, storage, network, clock)', () => {
	const bad = /\b(document|window|navigator|localStorage|sessionStorage)\b|\bfetch\(|\bset(Timeout|Interval)\(|\brequestAnimationFrame\(|Date\.now|performance\./;
	for (const f of LOGIC) {
		const m = strip(read(f)).match(bad);
		assert.equal(m, null, `${f} touches ${m && m[0]}`);
	}
});
