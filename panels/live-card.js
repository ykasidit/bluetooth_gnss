// The main screen's Live data card (owner, 2026-12-24): folded under Receiver details; open, it shows the newest lines and
// what each changed, once a second, and leads to the whole page (pages/rxdata.js). A tapped line opens the page paused at
// it. Asks for nothing while it is folded, covered by another page or in the background.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { callOr } from './bridge.js';
import { onLang, tr } from './lang.js';
import { go } from './nav.js';
import { every } from './sync.js';
import { button, el, syncKeyed } from './ui.js';
import { SEQ, T, lineTexts, timeText } from './live-data-logic.js';

const LINES = 6;
const card = /** @type {HTMLDetailsElement} */ (document.getElementById('live'));
const box = /** @type {HTMLElement} */ (document.getElementById('liverows'));
const cache = new Map();
let lang = 0;

function lineNode(r) {
	const t = lineTexts(r, tr);
	return el('button', { type: 'button', class: `lcr ${t.cls}`, onclick: () => go('rxdata', [], { line: String(r[SEQ]) }) },
		el('span', { class: 'tm' }, timeText(r[T]).slice(0, 8)), el('span', { class: 'nm' }, t.name), el('span', { class: 'did' }, t.did || t.src || ''));
}

async function draw() {
	if (!card.open || card.hidden || document.hidden || document.documentElement.classList.contains('onpage'))
		return;
	const a = await callOr('live_rows', { after: -1, max: LINES }, null);
	const rows = a && Array.isArray(a.rows) ? a.rows.filter((r) => Array.isArray(r) && r.length >= 10) : [];
	document.getElementById('livenone').hidden = rows.length > 0;
	syncKeyed(box, cache, rows.map((r) => [String(r[SEQ]), String(lang), () => lineNode(r)]));
}

function words() {
	lang++;
	document.getElementById('hlive').textContent = tr('Live data');
	document.getElementById('plive').textContent = tr('Every line from the receiver and what it changed.');
	document.getElementById('livenone').textContent = tr('No data from the receiver yet.');
	document.getElementById('liveopen').replaceChildren(button(tr('Open live data'), () => go('rxdata'), { icon: 'terminal' }));
	void draw();
}

words();
onLang(words);
card.addEventListener('toggle', () => void draw());
void every(1000, draw, { signal: new AbortController().signal, onError: () => {} });
