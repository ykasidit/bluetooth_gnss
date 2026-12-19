// Bluetooth GNSS pilot - the house-rule gates on the TypeScript AST (review round 7: text gates were fooled by a
// string holding "/*", a regex literal with a brace, an arrow without braces; seven rounds of patching did not
// converge). Parsed, not matched: strings, templates, regex literals and comments cannot hide or fake code.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import ts from 'typescript';

export function parse(name, text) {
	return ts.createSourceFile(name, text, ts.ScriptTarget.ES2022, true, ts.ScriptKind.JS);
}

/** Calls fn(node) for every node. */
export function walk(node, fn) {
	fn(node);
	ts.forEachChild(node, (c) => walk(c, fn));
}

const line = (sf, node) => sf.getLineAndCharacterOfPosition(node.getStart(sf)).line + 1;

/** The innermost function around a node: a declaration's name, '(callback)' for any arrow / function expression /
 *  method, '(top level)' outside every function. */
export function owner(node) {
	for (let p = node.parent; p; p = p.parent) {
		if (ts.isFunctionDeclaration(p))
			return p.name ? p.name.text : '(callback)';
		if (ts.isArrowFunction(p) || ts.isFunctionExpression(p) || ts.isMethodDeclaration(p) || ts.isGetAccessor(p)
			|| ts.isSetAccessor(p) || ts.isConstructorDeclaration(p))
			return '(callback)';
	}
	return '(top level)';
}

/** Writes of a module variable `name` (assignment, compound assignment, ++ / --), not its declaration. */
export function writes(sf, name) {
	const out = [];
	walk(sf, (n) => {
		const target = ts.isBinaryExpression(n) && n.operatorToken.kind >= ts.SyntaxKind.FirstAssignment
			&& n.operatorToken.kind <= ts.SyntaxKind.LastAssignment ? n.left
			: (ts.isPrefixUnaryExpression(n) || ts.isPostfixUnaryExpression(n))
				&& (n.operator === ts.SyntaxKind.PlusPlusToken || n.operator === ts.SyntaxKind.MinusMinusToken) ? n.operand : null;
		if (target && ts.isIdentifier(target) && target.text === name)
			out.push({ node: n, line: line(sf, n), owner: owner(n) });
	});
	return out;
}

/** The text of a call's callee: 'select', 'mapCmd.next', 'cur.m.setStyle', ... */
export function callee(call) {
	const e = call.expression;
	if (ts.isIdentifier(e))
		return e.text;
	if (ts.isPropertyAccessExpression(e))
		return e.getText();
	return '';
}

/** Every call whose callee matches pred(text, call). */
export function callsWhere(sf, pred) {
	const out = [];
	walk(sf, (n) => {
		if (ts.isCallExpression(n) && pred(callee(n), n))
			out.push({ node: n, line: line(sf, n), owner: owner(n), text: n.getText(sf).slice(0, 100) });
	});
	return out;
}

/** The parameter names of select() arms around a node: an arm is an arrow that is a property of an object literal,
 *  and select() gives it its own abort signal as the first parameter. */
function armSignals(node) {
	const out = [];
	for (let p = node.parent; p; p = p.parent)
		if (ts.isArrowFunction(p) && p.parent && ts.isPropertyAssignment(p.parent) && p.parameters.length > 0)
			out.push(p.parameters[0].name.getText());
	return out;
}

/** True when an argument (or a property of an object argument) is the stop signal: a name containing "signal", or
 *  the signal a select() arm was given. */
export function hasSignal(call) {
	const arms = armSignals(call);
	let found = false;
	for (const a of call.arguments)
		walk(a, (n) => {
			if (ts.isIdentifier(n) && (/signal/i.test(n.text) || arms.includes(n.text)))
				found = true;
		});
	return found;
}

/** House rules a shell breaks: .then( chains, new Promise, async callbacks, own timers. */
export function shellBreaks(sf) {
	const out = [];
	walk(sf, (n) => {
		if (ts.isCallExpression(n) && ts.isPropertyAccessExpression(n.expression) && n.expression.name.text === 'then')
			out.push(`${line(sf, n)}: .then( chain`);
		if (ts.isNewExpression(n) && ts.isIdentifier(n.expression) && n.expression.text === 'Promise')
			out.push(`${line(sf, n)}: new Promise(`);
		if ((ts.isArrowFunction(n) || ts.isFunctionExpression(n)) && n.modifiers && n.modifiers.some((m) => m.kind === ts.SyntaxKind.AsyncKeyword))
			out.push(`${line(sf, n)}: async callback`);
		if (ts.isCallExpression(n)) {
			const c = callee(n);
			if (/^(globalThis\.|window\.|self\.)?(setTimeout|setInterval)$/.test(c))
				out.push(`${line(sf, n)}: own timer ${c}`);
		}
	});
	return out;
}

/** Clock reads in a logic module: Date.now(), new Date / new Date() with no time, Date(), performance.*, an Intl
 *  format of "now". new Date(ms) and Date.UTC(...) are arithmetic on a given time. */
export function clockReads(sf) {
	const out = [];
	walk(sf, (n) => {
		if (ts.isNewExpression(n) && ts.isIdentifier(n.expression) && n.expression.text === 'Date' && (!n.arguments || n.arguments.length === 0))
			out.push(`${line(sf, n)}: new Date with no time`);
		if (ts.isCallExpression(n)) {
			const c = callee(n);
			if (c === 'Date' || c === 'Date.now' || /(^|\.)(format|formatToParts)$/.test(c) && n.arguments.length === 0)
				out.push(`${line(sf, n)}: ${c}()`);
		}
		if (ts.isIdentifier(n) && n.text === 'performance')
			out.push(`${line(sf, n)}: performance`);
	});
	return out;
}

/** Imports of a module, with their specifiers. */
export function imports(sf) {
	const out = [];
	walk(sf, (n) => {
		if (ts.isImportDeclaration(n) && ts.isStringLiteral(n.moduleSpecifier))
			out.push(n.moduleSpecifier.text);
		if (ts.isCallExpression(n) && n.expression.kind === ts.SyntaxKind.ImportKeyword)
			out.push('(dynamic import)');
	});
	return out;
}

/** Identifiers used as a value (not a property name after a dot). */
export function valueNames(sf, names) {
	const out = [];
	walk(sf, (n) => {
		if (ts.isIdentifier(n) && names.includes(n.text) && !(n.parent && ts.isPropertyAccessExpression(n.parent) && n.parent.name === n))
			out.push(`${line(sf, n)}: ${n.text}`);
	});
	return out;
}
