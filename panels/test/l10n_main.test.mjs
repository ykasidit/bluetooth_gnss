// Every text the main screen shows goes through tr() / trFrom() (WP10; the port of the Dart l10n_test literal scan,
// review FR1-F6): a string literal written where the main screen's modules show text (el() children and its
// aria-label / title / placeholder / text attributes, setText, notice, showNote, textContent / title assignments,
// setAttribute of a spoken name) fails unless it is one of the names that are the same in every language. index.html:
// a text or a spoken name with letters is the same in every language, or sits on an element the modules write
// (its id is used by one of them) and is a key of the Japanese table.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import ts from 'typescript';
import { JA_TEXT } from '../strings-ja.js';

const WEB = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const MODULES = ['app.js', 'offline-maps.js', 'main-view.js', 'main-connect.js', 'nav.js', 'recording-card.js', 'corrections.js', 'live-card.js'];
// shown as they are in every language: product, system and unit names, DOP names, symbols
const SAME = new Set(['Bluetooth GNSS', '- Bluetooth GNSS', 'HDOP', 'PDOP', 'VDOP', 'C/N0', 'C/N0, dB-Hz', 'No.', 'N', 'E', 'S', 'W', 'GPS', 'GLONASS', 'Galileo',
	'BeiDou', 'QZSS', 'NavIC', 'deg', 'm', 'km/h', 'mph', 'kn', 'https://example.org/map.pmtiles']);
const letters = (s) => /[A-Za-z]{2,}/.test(s);
const SHOW_CALLS = new Set(['setText', 'setLabel', 'notice', 'showNote']);
const SHOW_ATTRS = new Set(['aria-label', 'title', 'placeholder', 'text']);
const SHOW_PROPS = new Set(['textContent', 'title', 'placeholder']);

/** The literal text parts of an expression that would be shown as it is (a tr() call is not one). */
function literals(e, out) {
	if (!e)
		return out;
	if (ts.isStringLiteral(e) || ts.isNoSubstitutionTemplateLiteral(e))
		out.push(e.text);
	else if (ts.isTemplateExpression(e)) {
		out.push(e.head.text);
		for (const s of e.templateSpans)
			out.push(s.literal.text);
	} else if (ts.isBinaryExpression(e) && e.operatorToken.kind === ts.SyntaxKind.PlusToken) {
		literals(e.left, out);
		literals(e.right, out);
	} else if (ts.isConditionalExpression(e)) {
		literals(e.whenTrue, out);
		literals(e.whenFalse, out);
	} else if (ts.isParenthesizedExpression(e))
		literals(e.expression, out);
	return out;
}

function scan(file) {
	const src = fs.readFileSync(path.join(WEB, file), 'utf8');
	const sf = ts.createSourceFile(file, src, ts.ScriptTarget.Latest, true);
	const bad = [];
	const at = (n) => sf.getLineAndCharacterOfPosition(n.getStart(sf)).line + 1;
	const check = (n, exprs) => {
		for (const x of exprs)
			for (const t of literals(x, []))
				if (letters(t) && !SAME.has(t.trim()))
					bad.push(`${file}:${at(n)} ${JSON.stringify(t.slice(0, 60))}`);
	};
	const walk = (n) => {
		if (ts.isCallExpression(n)) {
			const c = n.expression.getText(sf);
			if (c === 'el') {
				check(n, n.arguments.slice(2));
				const a = n.arguments[1];
				if (a && ts.isObjectLiteralExpression(a))
					for (const p of a.properties)
						if (ts.isPropertyAssignment(p) && SHOW_ATTRS.has(p.name.getText(sf).replace(/['"]/g, '')))
							check(p, [p.initializer]);
			} else if (SHOW_CALLS.has(c))
				check(n, c === 'setText' || c === 'setLabel' ? n.arguments.slice(1) : n.arguments.slice(0, 1));
			else if (/\.setAttribute$/.test(c) && n.arguments[0] && ts.isStringLiteral(n.arguments[0]) && SHOW_ATTRS.has(n.arguments[0].text))
				check(n, n.arguments.slice(1));
		}
		if (ts.isBinaryExpression(n) && n.operatorToken.kind === ts.SyntaxKind.EqualsToken && ts.isPropertyAccessExpression(n.left)
			&& SHOW_PROPS.has(n.left.name.text))
			check(n, [n.right]);
		ts.forEachChild(n, walk);
	};
	walk(sf);
	return bad;
}

test('the main screen\'s modules show no literal text outside tr() (FR1-F6)', () => {
	const bad = MODULES.flatMap(scan);
	assert.deepEqual(bad, [], 'a shown text goes through tr() with its Japanese in strings-ja.js (or joins SAME)');
});

test('the scan bites: a literal shown is found, a tr() call is not', () => {
	const dir = fs.mkdtempSync(path.join(WEB, 'test', '.l10n-'));
	try {
		const f = path.join(dir, 'x.js');
		fs.writeFileSync(f, "el('p', { 'aria-label': 'Spoken' }, 'Shown');\nsetText('a', tr('Fine'));\nx.textContent = 'Plain ' + n;\nb.setAttribute('aria-label', 'Name');\nnotice(tr('ok'));\n");
		const bad = scan(path.relative(WEB, f));
		assert.equal(bad.length, 4, bad.join('\n'));
	} finally {
		fs.rmSync(dir, { recursive: true });
	}
});

test('index.html: every text is the same in every language or written by a module, and has its Japanese', () => {
	const html = fs.readFileSync(path.join(WEB, 'index.html'), 'utf8').replace(/<!--[\s\S]*?-->/g, '')
		.replace(/<(style|script)\b[\s\S]*?<\/\1>/g, '');
	const body = html.slice(html.indexOf('<body'));
	const mods = MODULES.map((f) => fs.readFileSync(path.join(WEB, f), 'utf8')).join('\n');
	const bad = [];
	const stack = [];
	const re = /<(\/?)([a-zA-Z0-9]+)([^>]*)>([^<]*)/g;
	for (const m of body.matchAll(re)) {
		const [, close, tag, attrs, text] = m;
		if (close)
			stack.pop();
		else if (!/\/$/.test(attrs) && !['input', 'br', 'img', 'meta', 'link'].includes(tag))
			stack.push((/\bid="([^"]+)"/.exec(attrs) || [])[1] || (/\bclass="bl"/.test(attrs) ? stack[stack.length - 1] : null)); // .bl: the words of the element around it
		const own = close ? null : (/\bid="([^"]+)"/.exec(attrs) || [])[1] || null;
		for (const a of attrs.matchAll(/\b(aria-label|title|placeholder)="([^"]*)"/g))
			if (letters(a[2]) && !SAME.has(a[2]) && !(own && mods.includes(`'${own}'`) && Object.prototype.hasOwnProperty.call(JA_TEXT, a[2])))
				bad.push(`<${tag}${own ? '#' + own : ''}> ${a[1]}="${a[2]}"`);
		const t = text.trim();
		if (!letters(t) || SAME.has(t))
			continue;
		const id = stack[stack.length - 1];
		if (!(id && mods.includes(`'${id}'`) && Object.prototype.hasOwnProperty.call(JA_TEXT, t)))
			bad.push(`<${tag}${id ? '#' + id : ''}> ${JSON.stringify(t)}`);
	}
	assert.deepEqual(bad, [], 'a text in index.html is written by a module through tr() (its id used there, its Japanese in strings-ja.js)');
});

test('every text the main screen asks tr() for has its Japanese in strings-ja.js', () => {
	const files = [...MODULES, 'main-view-logic.js', 'view-text.js'];
	const miss = [];
	for (const f of files) {
		const sf = ts.createSourceFile(f, fs.readFileSync(path.join(WEB, f), 'utf8'), ts.ScriptTarget.Latest, true);
		const walk = (n) => {
			if (ts.isCallExpression(n) && ['tr', 't', 'T'].includes(n.expression.getText(sf)) && n.arguments[0]
				&& (ts.isStringLiteral(n.arguments[0]) || ts.isNoSubstitutionTemplateLiteral(n.arguments[0]))) {
				const k = n.arguments[0].text;
				if (letters(k) && !SAME.has(k) && !Object.prototype.hasOwnProperty.call(JA_TEXT, k))
					miss.push(`${f}: ${JSON.stringify(k.slice(0, 70))}`);
			}
			ts.forEachChild(n, walk);
		};
		walk(sf);
	}
	assert.deepEqual(miss, []);
});
