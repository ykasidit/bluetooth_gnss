// The screen's icons: Google Material Symbols (vendor/material-symbols.js) as inline SVG in the text's colour. An
// icon says nothing by itself: it is hidden from TalkBack, and its button or row keeps its words.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { SYMBOLS } from './vendor/material-symbols.js';

const NS = 'http://www.w3.org/2000/svg';

/** @param {string} name a key of SYMBOLS @returns {SVGElement} */
export function icon(name) {
	const d = SYMBOLS[name];
	if (d === undefined)
		throw new Error('no icon ' + name);
	const s = document.createElementNS(NS, 'svg');
	s.setAttribute('class', 'ic');
	s.setAttribute('data-icon', name);
	s.setAttribute('viewBox', '0 -960 960 960');
	s.setAttribute('aria-hidden', 'true');
	s.setAttribute('focusable', 'false');
	const p = document.createElementNS(NS, 'path');
	p.setAttribute('d', d);
	s.append(p);
	return s;
}

/** Put another icon in the place of node's. @param {Element} node @param {string} name */
export function setIcon(node, name) {
	const old = node.querySelector('svg.ic');
	if (old && old.getAttribute('data-icon') === name)
		return;
	if (old)
		old.replaceWith(icon(name));
	else
		node.prepend(icon(name));
}

/** The icons of index.html's own elements: data-ic names one, put before the element's words. */
export function placeIcons() {
	for (const e of /** @type {NodeListOf<HTMLElement>} */ (document.querySelectorAll('[data-ic]')))
		setIcon(e, e.dataset.ic || '');
	for (const e of document.querySelectorAll('#page-main summary')) {
		const c = icon('keyboard_arrow_down');
		c.classList.add('chev');
		e.append(c);
	}
}

/** The words of a button or heading that may carry an icon: written into its .bl, never over the icon.
 *  @param {Element} node @param {string} text */
export function setLabel(node, text) {
	const at = node.querySelector('.bl') || node;
	if (at.textContent !== text)
		at.textContent = text;
	if (node.classList.contains('iconbtn'))
		node.setAttribute('title', text);
}
