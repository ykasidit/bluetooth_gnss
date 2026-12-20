// A gate (integration of phase 4): replaceChildren() writes a null argument as the text "null" (the receiver picker
// showed "nullnull" with nothing paired). A shell that may pass null uses ui.js fill(), which leaves it out.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const WEB = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

/** The argument text of every replaceChildren( call (parentheses matched, strings blanked). */
export function replaceArgs(text) {
	// string and template contents blanked (a ")" in a text must not end the call), lengths and lines kept
	const src = text.replace(/'(?:[^'\\\n]|\\.)*'|"(?:[^"\\\n]|\\.)*"|`(?:[^`\\]|\\.)*`/g, (q) => q[0] + q.slice(1, -1).replace(/[^\n]/g, ' ') + q[0]);
	const out = [];
	for (const m of src.matchAll(/\.replaceChildren\(/g)) {
		let depth = 1, i = m.index + m[0].length;
		const start = i;
		for (; i < src.length && depth > 0; i++)
			if (src[i] === '(')
				depth++;
			else if (src[i] === ')')
				depth--;
		out.push({ at: src.slice(0, m.index).split('\n').length, args: src.slice(start, i - 1) });
	}
	return out;
}

test('no replaceChildren() with an argument that can be null (ui.js fill() instead)', () => {
	const bad = [];
	let n = 0;
	for (const d of ['.', 'pages'])
		for (const f of fs.readdirSync(path.join(WEB, d)).filter((x) => x.endsWith('.js'))) {
			const src = fs.readFileSync(path.join(WEB, d, f), 'utf8');
			for (const c of replaceArgs(src)) {
				n++;
				// a ternary or && whose value can be null / false at the top level of the arguments
				let top = c.args, was = '';
				while (top !== was) { // nested calls (el(...) leaves nulls out itself) folded to "()"
					was = top;
					top = top.replace(/\([^()]*\)/g, '~').replace(/\{[^{}]*\}/g, '~').replace(/\[[^[\]]*\]/g, '~');
				}
				if (/[?:]\s*(null|undefined|false)\b|&&/.test(top))
					bad.push(`${path.join(d, f)}:${c.at}`);
			}
		}
	assert.ok(n > 30, `premise: the calls were found (${n})`);
	assert.deepEqual(bad, []);
});

test('the gate reads a nullable argument (negative case)', () => {
	const c = replaceArgs("x.replaceChildren(a ? el('p') : null, b);\ny.replaceChildren(el('p', null, 'ok'));");
	assert.equal(c.length, 2);
	const top = (s) => s.replace(/\([^()]*\)/g, '~');
	assert.match(top(c[0].args), /:\s*null/);
	assert.doesNotMatch(top(c[1].args), /[?:]\s*null/);
});
