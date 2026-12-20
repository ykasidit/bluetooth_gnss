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

/** True when the assignment target `t` is, or destructures into, the identifier `name`. */
function targets(t, name) {
	if (!t)
		return false;
	if (ts.isIdentifier(t))
		return t.text === name;
	if (ts.isParenthesizedExpression(t))
		return targets(t.expression, name);
	if (ts.isArrayLiteralExpression(t))
		return t.elements.some((e) => targets(ts.isSpreadElement(e) ? e.expression : e, name));
	if (ts.isObjectLiteralExpression(t))
		return t.properties.some((p) => ts.isShorthandPropertyAssignment(p) ? p.name.text === name
			: ts.isPropertyAssignment(p) ? targets(p.initializer, name) : ts.isSpreadAssignment(p) && targets(p.expression, name));
	if (ts.isBinaryExpression(t) && t.operatorToken.kind === ts.SyntaxKind.EqualsToken)
		return targets(t.left, name); // a default in a destructuring
	return false;
}

/** Writes of a module variable `name`: assignment (also by destructuring), compound assignment, ++ / --, a for-in /
 *  for-of target; not its declaration (R8-G2). */
export function writes(sf, name) {
	const out = [];
	walk(sf, (n) => {
		const target = ts.isBinaryExpression(n) && n.operatorToken.kind >= ts.SyntaxKind.FirstAssignment
			&& n.operatorToken.kind <= ts.SyntaxKind.LastAssignment ? n.left
			: (ts.isPrefixUnaryExpression(n) || ts.isPostfixUnaryExpression(n))
				&& (n.operator === ts.SyntaxKind.PlusPlusToken || n.operator === ts.SyntaxKind.MinusMinusToken) ? n.operand
				: (ts.isForOfStatement(n) || ts.isForInStatement(n)) && !ts.isVariableDeclarationList(n.initializer) ? n.initializer : null;
		if (targets(target, name))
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
		return e.getText().replace(/\?\./g, '.').replace(/\s+/g, ''); // a?.b() is b on a (R8-G2)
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
		if (ts.isArrowFunction(p) && p.parameters.length > 0 && p.parent && (ts.isPropertyAssignment(p.parent)
			|| ts.isBinaryExpression(p.parent) && p.parent.right === p && ts.isPropertyAccessExpression(p.parent.left)))
			out.push(p.parameters[0].name.getText());
	return out;
}

/** True when an argument is the stop signal by its form: an identifier `signal` / `...Signal`, a `.signal` member
 *  (life.signal), a `signal:` property, or the signal a select() arm was given - not any name that merely contains the
 *  word ("signal" is this page's domain word: SIGNAL_SETTLE_MS, signalBarsMs; R8-G3). */
export function hasSignal(call) {
	const arms = armSignals(call);
	const isSig = (x) => x === 'signal' || /^[a-z]\w*Signal$/.test(x) || arms.includes(x);
	let found = false;
	for (const a of call.arguments)
		walk(a, (n) => {
			if (ts.isIdentifier(n) && isSig(n.text) && !(n.parent && ts.isPropertyAccessExpression(n.parent) && n.parent.name === n))
				found = true;
			if (ts.isPropertyAccessExpression(n) && n.name.text === 'signal')
				found = true;
			if (ts.isPropertyAssignment(n) && n.name.getText() === 'signal')
				found = true;
			if (ts.isShorthandPropertyAssignment(n) && n.name.text === 'signal')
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
		if (ts.isPropertyAccessExpression(n) && n.expression.getText() === 'Date' && n.name.text === 'now' && !ts.isCallExpression(n.parent))
			out.push(`${line(sf, n)}: Date.now as a value (a default clock: R8-G4)`);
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

/** The nearest named function declaration around a node (arrows and callbacks are looked through): the redraw a
 *  call belongs to. '(top level)' outside every declaration. */
export function namedOwner(node) {
	for (let p = node.parent; p; p = p.parent)
		if (ts.isFunctionDeclaration(p) && p.name)
			return p.name.text;
	return '(top level)';
}

/** The declaration namedOwner names (the source file outside every declaration). */
export function namedOwnerNode(node) {
	for (let p = node.parent; p; p = p.parent)
		if (ts.isFunctionDeclaration(p) && p.name)
			return p;
	return node.getSourceFile();
}

const PRESSABLE_TAGS = new Set(['button', 'details', 'summary', 'input', 'select', 'textarea', 'a']);
const PRESSABLE_CALLS = new Set(['button', 'switchRow', 'choiceRow', 'textRow', 'tapAction']);

/** True when the subtree makes a node the person can press or open (a button, a <details>, a field, a link): a
 *  builder call (ui.js button / switchRow / ...), el('<tag>') or document.createElement('<tag>') of such a tag, or a
 *  call to a function of the same file that does (followed up to `depth` levels). */
export function makesPressable(sf, node, depth = 3) {
	const decls = new Map();
	walk(sf, (n) => {
		if (ts.isFunctionDeclaration(n) && n.name)
			decls.set(n.name.text, n);
	});
	const seen = new Set();
	const visit = (root, d) => {
		let hit = false;
		walk(root, (n) => {
			if (hit || !ts.isCallExpression(n))
				return;
			const c = callee(n);
			const a0 = n.arguments[0];
			const tag = a0 && ts.isStringLiteral(a0) ? a0.text : null;
			if (PRESSABLE_CALLS.has(c) || ((c === 'el' || c === 'document.createElement') && tag !== null && PRESSABLE_TAGS.has(tag)))
				hit = true;
			else if (d > 0 && decls.has(c) && !seen.has(c)) {
				seen.add(c);
				hit = visit(decls.get(c), d - 1);
			}
		});
		return hit;
	};
	return visit(node, depth);
}
