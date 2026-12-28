// Bluetooth GNSS web screen (phase 4; from the pilot's) - static analysis of the page, the same bar as BatRay's (clearevo_online_tools test/common):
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
// every page file: the root's modules and pages/ (a new page is checked without being listed: phase 4)
const listJs = (dir) => fs.readdirSync(path.join(WEB, dir)).filter((f) => f.endsWith('.js')).map((f) => (dir === '.' ? f : `${dir}/${f}`)).sort();
const FILES = [...listJs('.'), ...listJs('pages')];
// pure modules: *-logic.js, the view words and the two generated tables (data only)
const isLogic = (f) => /(^|\/)[a-z0-9-]+-logic\.js$/.test(f) || ['view-text.js', 'strings-ja.js', 'strings-zh-cn.js', 'strings-zh-tw.js', 'strings-zh-hk.js', 'settings-tables.js'].includes(f);
const LOGIC = FILES.filter(isLogic);
const SHELLS = FILES.filter((f) => !isLogic(f) && f !== 'sync.js');
// the pilot's own paint functions, beyond BatRay's names, for house/ui-after-await (R4-G1)
const PAINTS = ['noMap', 'setStyleLabel', 'renderSky', 'renderBars', 'render', 'renderGlance', 'showNote', 'setText'];
const read = (f) => fs.readFileSync(path.join(WEB, f), 'utf8');
import * as A from './lint/ast_gates.mjs';

const ast = (f) => A.parse(f, read(f));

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
			{ files: FILES, ignores: LOGIC, languageOptions: { ecmaVersion: 2024, sourceType: 'module', globals: { ...globals.browser, maplibregl: 'readonly', qrcode: 'readonly' } }, rules: RULES },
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
const HARD = new Set([2304, 2305, 2307, 2614, 2724, 2551, 2552, 2554, 2367, 2365, 2588, 2448, 2454, 2353, 2693, 2349]);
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

// ---- the house rules, on the AST (review round 7: no text matching) ----

test('house rules: the shell has no .then chains, hand-rolled Promises, async callbacks or own timers (sync.js owns them)', () => {
	for (const f of SHELLS)
		assert.deepEqual(A.shellBreaks(ast(f)), [], `${f}: use await and a sync.js primitive (sleep, Flag, Channel, select, every)`);
});

test('house rules: the map has one loop, its state is written by the loop, and its callbacks only set a Flag or push', () => {
	const sf = ast('app.js');
	const named = [];
	A.walk(sf, (n) => {
		if (n.kind === ts.SyntaxKind.FunctionDeclaration && n.name)
			named.push(n.name.text);
	});
	assert.equal(named.filter((x) => x === 'mapRun').length, 1, 'one mapRun');
	// started once, through its supervisor (R4-G3)
	assert.deepEqual(A.callsWhere(sf, (c) => c === 'mapRun').map((x) => x.owner), ['mapSupervise'], 'mapRun is called only by its supervisor');
	assert.equal(A.callsWhere(sf, (c) => c === 'mapSupervise').length, 1, 'one supervised start');
	// the loop's state: the innermost function around each write is one of the loop's named functions - never a
	// callback of any kind (listener, rAF, observer, onclick, an arrow with or without braces) and never the top level
	for (const [name, owners] of [['map', ['mapRun', 'mapSupervise']], ['marker', ['mapRun', 'mapSupervise', 'frame']],
		['styleId', ['mapCommand']]])
		for (const w of A.writes(sf, name))
			assert.ok(owners.includes(w.owner), `app.js:${w.line} ${name} written in ${w.owner}: only ${owners.join(' / ')}`);
	// what changes, makes or ends a map, and the loop's own helpers, are called only from the loop's own functions
	// (R6-G2, R8-G1: a listener calling mapCommand / makeMap is a callback writing the loop's state); a remove()
	// with no argument counts whatever the receiver is called (R8-G2: an alias of map)
	const LOOP = ['mapRun', 'mapSupervise', 'mapCommand', 'askStyle', 'makeMap'];
	const changers = A.callsWhere(sf, (c, call) => /(^|\.)setStyle$/.test(c) || /\.remove$/.test(c) && call.arguments.length === 0
		&& !['renderSky', 'renderBars'].includes(A.owner(call)) || ['askStyle', 'noMap', 'dropDead', 'mapCommand', 'makeMap'].includes(c));
	for (const x of changers)
		assert.ok(LOOP.includes(x.owner),
			`app.js:${x.line} ${x.text} in ${x.owner}: only the map loop's own functions change, make or end a map`);
	// every map / DOM listener: one Flag set, one push, or a listed measuring line
	const listeners = A.callsWhere(sf, (c) => /\.(on|once)$/.test(c) && !/^document\./.test(c));
	const allowed = ['webglcontextlost', 'webglcontextrestored', 'styledata', 'style.load', 'error', 'idle', 'moveend', 'movestart'];
	for (const l of listeners) {
		const ev = l.node.arguments[0] && l.node.arguments[0].text;
		assert.ok(allowed.includes(ev), `app.js:${l.line} a new map listener '${ev}': list it once it only sets a Flag or pushes`);
	}
	const src = read('app.js');
	for (const ev of ['webglcontextlost', 'webglcontextrestored'])
		assert.match(src, new RegExp(`m\\.on\\('${ev}', \\(\\) => f\\.\\w+\\.set\\(true\\)\\)`), `${ev} only sets its Flag`);
	assert.match(src, /m\.on\('error', \(e\) => \{\s*mapCmd\.push\(/, 'a map error only pushes into mapCmd');
	assert.match(src, /\$\('style'\)\.addEventListener\('click', \(\) => mapCmd\.push\(\{ k: 'pick' \}\)\)/, 'the Map button only pushes');
});

test('house rules: every wait in a shell takes the stop signal; a select() arm on a Channel is ready(), never next()', () => {
	for (const f of SHELLS) {
		const sf = ast(f);
		const channels = [];
		A.walk(sf, (n) => {
			if (n.kind === ts.SyntaxKind.VariableDeclaration && n.initializer && n.initializer.kind === ts.SyntaxKind.NewExpression
				&& n.initializer.expression.getText() === 'Channel')
				channels.push(n.name.getText());
		});
		// sync.js's waits are called bare (select, every, sleep) or as Flag / Channel methods; a method of the same
		// name on anything else (Array.every, input.select, an iterator's next) is no wait (R6-G4)
		const waits = A.callsWhere(sf, (c) => ['select', 'every', 'sleep'].includes(c) || /\.wait$/.test(c) && !/^(?:document|window)\./.test(c)
			|| channels.some((ch) => c === `${ch}.ready` || c === `${ch}.next`));
		if (f === 'app.js')
			assert.ok(waits.length >= 5, `${f}: ${waits.length} waits found`);
		for (const w of waits)
			assert.ok(A.hasSignal(w.node), `${f}:${w.line} a wait without the stop signal: ${w.text}`);
		for (const sel of A.callsWhere(sf, (c) => c === 'select'))
			for (const ch of channels)
				assert.ok(!sel.node.getText().includes(`${ch}.next(`), `${f}:${sel.line} ${ch}.next() as a select arm loses the item: ready() + take()`);
	}
});

test('house rules: every await in a shell is a sync.js wait or a call of this file\'s own async function (R10-G1)', () => {
	for (const f of SHELLS) {
		const sf = ast(f);
		const asyncFns = [];
		A.walk(sf, (n) => {
			if (n.kind === ts.SyntaxKind.FunctionDeclaration && n.name && n.modifiers && n.modifiers.some((m) => m.kind === ts.SyntaxKind.AsyncKeyword))
				asyncFns.push(n.name.text);
		});
		// an async function of our own modules (bridge.js call() has its own timeout and signal; prefs, ui dialogs)
		const imported = new Set();
		A.walk(sf, (n) => {
			if (n.kind === ts.SyntaxKind.ImportDeclaration && /^'\.\.?\//.test(n.moduleSpecifier.getText()) && n.importClause) {
				const nb = n.importClause.namedBindings;
				if (nb && nb.elements)
					for (const e of nb.elements)
						imported.add(e.name.text);
				if (n.importClause.name)
					imported.add(n.importClause.name.text);
			}
		});
		const bad = [];
		A.walk(sf, (n) => {
			if (n.kind !== ts.SyntaxKind.AwaitExpression)
				return;
			let e = n.expression;
			while (e.kind === ts.SyntaxKind.ParenthesizedExpression)
				e = e.expression;
			const c = e.kind === ts.SyntaxKind.CallExpression ? A.callee(e) : '';
			// a platform promise (MapLibre once(), fetch, fonts.ready) has no timeout and no stop: it goes through
			// select() with a sleep arm, or it is not awaited here
			const ok = ['select', 'sleep', 'every'].includes(c) || /\.(wait|ready|next)$/.test(c) || asyncFns.includes(c)
				|| imported.has(c.split('.')[0])
				|| f === 'viewer-pages.js' && c === 'page.mount' // the same, one step on
				|| f === 'nav.js' && c === 'p.mount' // a page's mount: its own awaits are checked in its file
				|| f === 'ui.js' && (/^o\.(onChange|confirm)$/.test(c) || c === 'fn'); // a page's hook given to a row: checked in the page's file
			if (!ok)
				bad.push(`${f}:${sf.getLineAndCharacterOfPosition(n.getStart(sf)).line + 1} await ${n.expression.getText(sf).slice(0, 60)}`);
		});
		assert.deepEqual(bad, [], 'an await on something that may never settle: wrap it in select() with a sleep arm');
	}
});

test('house rules: logic modules are pure (no browser API: lint above with no browser global; no globalThis, no import of a shell, no clock read)', () => {
	for (const f of LOGIC) {
		const sf = ast(f);
		// a browser API reached through the global object (R7-G3)
		// the global object by its ES name; window / self / top / parent are unresolved there and no-undef refuses them,
		// while a local or key of that name is fine (R8-G5)
		assert.deepEqual(A.valueNames(sf, ['globalThis']), [], `${f}: the global object`);
		// only other logic modules may be imported: not sync.js (timers), not the shell (R7-G3)
		for (const i of A.imports(sf))
			assert.ok(LOGIC.map((x) => path.posix.relative(path.posix.dirname(f), x)).map((x) => (x.startsWith('.') ? x : './' + x)).includes(i), `${f} imports ${i}: a logic module imports only logic modules`);
		assert.deepEqual(A.clockReads(sf), [], `${f} reads the clock`);
	}
});

// Review P46-F1: a redraw that replaces the page's nodes swallows a tap that spans it (Chrome sends no click when the
// pressed element was replaced): a page's render / tick never replaceChildren its root; it updates in place
// (ui.js syncChildren, fill on parts without buttons). Listed: a redraw that never runs on a timer or on data.
const ROOT_REDRAW_OK = new Set([
	'pages/septentrio.js renderPage', // built again only when an experimental switch changes (not on this page)
]);
// Final review 2 F1 / F2: the same for any part of the main screen or a page that holds a button, a <details> or a
// field: a render* / tick* / paint* never fill()s or replaceChildren()s nodes it makes pressable (the opened "Why?"
// closed itself at every 2 s check, Stop on the recording card took no click while recording); it keeps them
// (ui.js syncKeyed / syncRows / syncChildren, text set in place). Listed with the reason a rebuild there is harmless.
const MAIN_MODULES = ['app.js', 'main-connect.js', 'main-view.js', 'recording-card.js', 'corrections.js', 'ublox-card.js', 'stream-chooser.js', 'stream-map.js'];
const PRESSABLE_REDRAW_OK = new Map([
	['pages/septentrio.js renderPage', 'built again only when an experimental switch changes (not on this page)'],
	['ublox-card.js renderCard', 'built again only when what it shows changes (its shape key: model, protocol, switches, port, language) or the person\'s own write ends; the rate is written in place'],
	['pages/map.js renderSheet', 'the layers sheet: built again only after the person\'s own change in it or when a layer file they opened has been read'],
	['pages/rxdata.js renderSendBox', 'the send box: built again only when the person opens it or picks a mode'],
	['pages/scatter.js render', 'the stored points\' card is built again only when the points or their units change (ui.storedKey); the other parts hold no button'],
]);
test('house rules: a redraw never rebuilds nodes the person can press (render / tick / paint keep buttons, details and fields)', () => {
	const bad = [];
	const files = FILES.filter((x) => x.startsWith('pages/') || MAIN_MODULES.includes(x));
	for (const f of files) {
		const sf = ast(f);
		for (const c of A.callsWhere(sf, (callee) => callee === 'fill' || /\.replaceChildren$/.test(callee))) {
			const owner = A.namedOwner(c.node);
			if (!/^(render|tick|paint)/i.test(owner) || PRESSABLE_REDRAW_OK.has(`${f} ${owner}`))
				continue;
			const args = c.node.arguments.slice(A.callee(c.node) === 'fill' ? 1 : 0);
			// kids built beforehand (`...kids`, `out`): what the whole redraw makes counts
			const named = args.some((a) => ts.isIdentifier(a) || (ts.isSpreadElement(a) && ts.isIdentifier(a.expression)));
			if (args.some((a) => A.makesPressable(sf, a)) || (named && A.makesPressable(sf, A.namedOwnerNode(c.node))))
				bad.push(`${f}:${c.line} in ${owner}: ${c.text.slice(0, 60)}`);
		}
	}
	assert.deepEqual(bad, [], 'keep the pressable nodes (syncKeyed / syncRows / syncChildren, text set in place), or list the redraw with its reason');
	for (const k of PRESSABLE_REDRAW_OK.keys())
		assert.ok(files.includes(k.split(' ')[0]), `${k}: listed but not checked`);
});

test('house rules: a page\'s render or tick never replaces its whole root (a tap across the redraw is lost)', () => {
	const bad = [];
	for (const f of FILES.filter((x) => x.startsWith('pages/'))) {
		for (const c of A.callsWhere(ast(f), (callee) => /^(root|host)\.replaceChildren$/.test(callee)))
			if (/^(render|tick|draw|redraw|refresh)/i.test(c.owner) && !ROOT_REDRAW_OK.has(`${f} ${c.owner}`))
				bad.push(`${f}:${c.line} in ${c.owner}`);
	}
	assert.deepEqual(bad, [], 'update the nodes in place (syncChildren / fill on a part), keep buttons and their listeners');
});
