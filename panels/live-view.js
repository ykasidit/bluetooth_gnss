// Live data (docs/live_data_spec.md): the list of the last lines, its search, Pause / Resume and what a tapped line did.
// One loop asks the shell for new lines every 250 ms and loads the older ones behind them; the list draws only the rows
// on the screen, so 40,000 lines scroll like twenty. A press on the list holds it (at 10 Hz the lines run away from the
// finger); a tap or a scroll up pauses the view - this view only: the service, recordings and other apps go on, and the
// lines that come meanwhile wait behind Resume. Nothing here is written to the trace: the lines hold positions.
// Decisions are live-data-logic.js. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { callOr, isViewer } from './bridge.js';
import { icon, setIcon, setLabel } from './icons.js';
import { tr } from './lang.js';
import { isAbort, sleep } from './sync.js';
import { chev, el, fill, notice } from './ui.js';
import * as L from './live-data-logic.js';
import { nmeaDecode } from './nmea-decode-logic.js';
import { rxDecode } from './rx-decode-logic.js';

const ROW_PX = 48; // two lines of text and a target a finger hits; taller with the phone's large text (rowHeight)
const AHEAD = 6; // rows drawn above and below the screen
const HOLD_PX = 24; // this far from the end counts as scrolled up

let styled = false;
function style() {
	if (styled)
		return;
	styled = true;
	document.head.append(el('style', null, `
.lv { display: flex; flex-direction: column; height: calc(100vh - 72px); height: calc(100dvh - 72px); min-height: 420px; }
.lv .lvtop { padding: 4px 12px 0; }
.lv .tools { display: flex; align-items: center; gap: 4px; }
.lv .find { flex: 1 1 0; min-width: 0; position: relative; }
.lv .find > .ic { position: absolute; left: 12px; top: 12px; color: var(--dim); }
.lv .find input { width: 100%; box-sizing: border-box; min-height: 48px; padding: 0 44px; background: var(--card); color: var(--fg); border: 1px solid var(--free); border-radius: 24px; font: inherit; font-size: 16px; }
.lv .find button { position: absolute; right: 0; top: 0; }
html.viewer .lv { height: calc(100vh - 96px); height: calc(100dvh - 96px); } /* nothing stands under it there */
/* a line is open: the page is the screen, no more, so that what it changed is in sight */
html.liveline, html.liveline body { height: 100%; overflow: hidden; }
html.liveline body { box-sizing: border-box; padding-bottom: env(safe-area-inset-bottom); }
html.liveline #page { height: 100%; display: flex; flex-direction: column; }
html.liveline #page > .pagebar { flex: none; }
html.liveline #page > main { flex: 1 1 0; min-height: 0; padding: 0; overflow: hidden; container: live / size; }
html.liveline .lv { height: 100%; min-height: 0; }
html.liveline .lvlist { min-height: 72px; }
.lv > .lvpaused, .lv > .lvtop, .lv > .lvchips { flex: none; }
.lv .lvchips { display: flex; gap: 8px; overflow-x: auto; padding: 6px 12px; scrollbar-width: none; }
.lv .lvchips button { flex: 0 0 auto; white-space: nowrap; font-size: 13px; font-variant-numeric: tabular-nums; padding: 4px 12px; border-radius: 12px; }
.lv .lvchips button[aria-pressed=true] { background: var(--btn); color: var(--onbtn); }
.lv .lvlist { flex: 1 1 0; min-height: 120px; overflow-y: auto; overflow-anchor: none; background: var(--bg); border-top: 1px solid var(--line); position: relative; }
.lv .lvrows { position: relative; }
.lv .lvr { position: absolute; left: 0; right: 0; height: var(--lvrow, ${ROW_PX}px); min-height: 0; box-sizing: border-box; display: block; text-align: left; background: none; color: var(--fg); border: 0; border-radius: 0;
	padding: 5px 12px; font: 12px/18px monospace; font-weight: 400; font-variant-numeric: tabular-nums; transition: none; }
.lv .lvr > div { display: flex; gap: 8px; white-space: nowrap; }
.lv .lvr .nm { font-weight: 700; }
.lv .lvr .tm, .lv .lvr .tx { color: var(--dim); }
.lv .lvr .tx { overflow: hidden; text-overflow: ellipsis; }
.lv .lvr .did { margin-left: auto; overflow: hidden; text-overflow: ellipsis; color: var(--ok); }
.lv .lvr .src { color: var(--link); }
.lv .lvr.bad .did, .lv .lvr.bad .nm { color: var(--warn); }
.lv .lvr.ev .nm { color: var(--link); }
.lv .lvr[aria-current] { background: var(--sel); }
.lv .lvempty { color: var(--dim); text-align: center; padding: 32px 16px; }
.lv .lvpaused { display: flex; align-items: center; gap: 12px; background: var(--warn); color: var(--bg); padding: 4px 12px; }
html[data-theme=light] .lv .lvpaused { color: #fff; }
.lv .lvpaused .grow { flex: 1 1 0; }
.lv .lvpaused .pt { font-weight: 700; }
.lv .lvpaused .ps { font-size: 13px; }
.lv .lvpaused button { background: var(--bg); color: var(--warn); flex: none; }
html.livepaused #page > .pagebar { background: var(--warn); color: var(--bg); }
html.livepaused #page > .pagebar h1, html.livepaused #page > .pagebar button { color: inherit; }
html.livepaused #fixbadge { color: var(--bg); border-color: currentColor; }
html[data-theme=light].livepaused #page > .pagebar, html[data-theme=light].livepaused #fixbadge { color: #fff; }
.lv .lvline { flex: 0 1 auto; max-height: 68%; overflow-y: auto; background: var(--card); border-top: 2px solid var(--warn); padding: 8px 16px 12px; }
.lv .lvline .lh { display: flex; align-items: center; gap: 4px; }
.lv .lvline .lh h2 { flex: 1 1 0; margin: 0; min-width: 0; overflow-wrap: break-word; }
.lv .lvline .raw { font: 13px/1.4 monospace; overflow-wrap: anywhere; user-select: text; margin: 6px 0; }
.lv .lvline h3 { font-size: 13px; margin: 10px 0 2px; color: var(--dim); }
.lv .lvv { display: flex; justify-content: space-between; gap: 12px; padding: 4px 0; font-variant-numeric: tabular-nums; }
.lv .lvv .v { text-align: right; overflow-wrap: anywhere; font-weight: 600; }
.lv .lvv .was { color: var(--dim); font-weight: 400; }
.lv button.lvv { width: 100%; min-height: 48px; background: none; border-radius: 0; padding: 4px 0; font-weight: 400; align-items: center; }
.lv button.lvv .by { display: block; font-size: 13px; color: var(--link); font-weight: 400; }
@media (max-width: 999px) {
	.lv.sel .lvchips { display: none; } /* the room goes to the lines around the opened one */
}
@container live (max-height: 460px) {
	.lv.sel .lvtop:not(:focus-within), .lv.sel .lvpaused .ps { display: none; } /* a search being typed keeps its field over the keyboard */
	.lv.sel .lvlist { min-height: 48px; }
	.lv.sel .lvline { max-height: none; flex: 1 1 calc(100% - 156px); }
}
@container live (max-width: 300px) {
	.lv .lvline .lh [data-step] { display: none; } /* the lines beside it are a tap away in the list */
	.lv .lvline .lh h2 { font-size: 16px; }
}
@media (min-width: 600px) and (max-width: 999px) and (max-height: 480px) {
	.lv.sel { display: grid; grid-template-columns: 1fr 1fr; grid-template-rows: auto 1fr; }
	.lv.sel > .lvpaused { grid-column: 1 / -1; }
	.lv.sel > .lvline { border-top: 0; border-left: 2px solid var(--warn); }
}
@media (min-width: 1000px) {
	.lv.sel { display: grid; grid-template-columns: 1fr 380px; grid-template-rows: auto auto auto 1fr; }
	.lv.sel > * { grid-column: 1; }
	.lv.sel > .lvpaused { grid-column: 1 / -1; }
	.lv.sel > .lvline { grid-column: 2; grid-row: 2 / -1; max-height: none; border-top: 0; border-left: 2px solid var(--warn); }
}
`));
}

/** The list and its parts. o.seq: the line to open at (paused); o.onState: called after each answer.
 *  @param {{ signal: AbortSignal, seq?: number, onState?: (s: ReturnType<typeof L.liveState>) => void }} o */
export function liveView(o) {
	style();
	const signal = o.signal;
	const s = L.liveState();
	const st = {
		paused: false, held: false, frozen: /** @type {any[][]|null} */ (null), frozenVals: /** @type {Record<string, any>} */ ({}), frozenLast: 0,
		q: '', find: /** @type {((r: any[]) => boolean)|null} */ (null), ids: 0, sel: -1, shown: /** @type {any[][]} */ ([]), shownRev: -1, started: false,
	};
	const nodes = new Map(); // seq -> its row on the screen
	let rowPx = ROW_PX;

	const input = /** @type {HTMLInputElement} */ (el('input', { id: 'lv_find', type: 'search', enterkeyhint: 'search', autocomplete: 'off', autocapitalize: 'off', spellcheck: 'false', placeholder: tr('GGA, height...'), 'aria-label': tr('Search the lines') }));
	const clearFind = el('button', { type: 'button', class: 'iconbtn', id: 'lv_nofind', hidden: true, title: tr('Clear the search'), 'aria-label': tr('Clear the search'), onclick: () => setFind('') }, icon('close'));
	const pauseBtn = el('button', { type: 'button', class: 'iconbtn', id: 'rx_pause' }, icon('pause'), el('span', { class: 'bl' }));
	const pausedSub = el('div', { class: 'ps', id: 'lv_new' });
	const paused = el('div', { class: 'lvpaused', id: 'lv_paused', hidden: true }, icon('pause'),
		el('div', { class: 'grow' }, el('div', { class: 'pt', role: 'status' }, tr('View paused')), pausedSub),
		el('button', { type: 'button', id: 'lv_resume', onclick: () => resume() }, icon('play_arrow'), tr('Resume')));
	const chips = el('div', { class: 'lvchips', role: 'group', 'aria-label': tr('Show only these (tap again to show all)') });
	const rowsEl = el('div', { class: 'lvrows' });
	const empty = el('div', { class: 'lvempty', id: 'lv_empty' });
	const list = el('div', { class: 'lvlist', id: 'rx_list', role: 'group', 'aria-label': tr('Live data') }, rowsEl, empty);
	const line = el('div', { class: 'lvline', id: 'lv_line', hidden: true });
	const root = el('div', { class: 'lv' }, paused, el('div', { class: 'lvtop' }, el('div', { class: 'tools' }, el('div', { class: 'find' }, icon('search'), input, clearFind), pauseBtn)), chips, list, line);

	const mark = (n, on) => (on ? n.setAttribute('aria-current', 'true') : n.removeAttribute('aria-current'));
	const source = () => st.frozen ?? s.rows;
	const newest = () => (s.rows.length ? s.rows[s.rows.length - 1][L.SEQ] : 0);

	// ---- pause and resume ----

	function pause() {
		if (st.paused)
			return;
		st.paused = true;
		st.frozen = s.rows.slice();
		st.frozenVals = { ...s.vals };
		st.frozenLast = newest();
		document.documentElement.classList.add('livepaused');
		render(true);
	}

	function resume() {
		st.paused = false;
		st.frozen = null;
		st.sel = -1;
		renderLine();
		for (const n of nodes.values())
			mark(n, false);
		document.documentElement.classList.remove('livepaused', 'liveline');
		render(true);
		list.scrollTop = list.scrollHeight;
		draw();
	}

	function showLine(seq) {
		pause();
		st.sel = seq;
		renderLine();
		for (const [k, n] of nodes)
			mark(n, k === seq);
		const i = st.shown.findIndex((r) => r[L.SEQ] === seq);
		if (i >= 0 && (i * rowPx < list.scrollTop || (i + 1) * rowPx > list.scrollTop + list.clientHeight))
			list.scrollTop = i * rowPx - list.clientHeight / 2;
		draw();
	}

	function setFind(q) {
		if (input.value !== q)
			input.value = q;
		st.q = q;
		clearFind.hidden = q.trim() === '';
		st.ids = -1; // the words are read again
		render(true);
		if (!st.paused)
			list.scrollTop = list.scrollHeight;
		draw();
	}

	// ---- painting ----

	/** The lines to show, when they, the search or the pause changed. */
	function render(force = false) {
		if (signal.aborted || (st.held && !force))
			return;
		if (st.ids !== s.ids.size) { // a new kind of line can make a typed word a name
			st.ids = s.ids.size;
			st.find = L.searchOf(st.q, [...s.ids.keys()]);
			force = true;
		}
		if (force || (st.shownRev !== s.rev && !st.paused)) {
			st.shownRev = s.rev;
			st.shown = st.find ? source().filter(st.find) : source().slice(); // a copy: lines that come while a finger is down move nothing
			const end = list.scrollTop + list.clientHeight >= rowsEl.clientHeight - HOLD_PX;
			rowsEl.style.height = `${st.shown.length * rowPx}px`;
			if (!st.paused && (end || !st.started))
				list.scrollTop = list.scrollHeight;
			draw();
		}
		empty.hidden = st.shown.length > 0;
		const why = !source().length ? (isViewer() ? tr('Waiting for the phone\'s live data. It comes once a second while this page is open.') : tr('No data from the receiver yet.')) : tr('No line matches the search.');
		if (empty.textContent !== why)
			empty.textContent = why;
		paused.hidden = !st.paused;
		setLabel(pauseBtn, st.paused ? tr('Resume') : tr('Pause'));
		setIcon(pauseBtn, st.paused ? 'play_arrow' : 'pause');
		const more = newest() - st.frozenLast;
		const sub = more > 0 ? tr('Only this view: the app goes on. {n} new lines.', { n: more }) : tr('Only this view: the app goes on.');
		if (st.paused && pausedSub.textContent !== sub)
			pausedSub.textContent = sub;
		renderChips();
	}

	function rowNode(r) {
		const t = L.lineTexts(r, tr);
		return el('button', { type: 'button', class: `lvr ${t.cls}`, 'data-seq': r[L.SEQ], 'aria-current': r[L.SEQ] === st.sel ? 'true' : null },
			el('div', null, el('span', { class: 'tm' }, L.timeText(r[L.T])), el('span', { class: 'nm' }, t.name), t.src ? el('span', { class: 'src' }, t.src) : null, t.did ? el('span', { class: 'did' }, t.did) : null),
			t.text ? el('div', null, el('span', { class: 'tx' }, t.text)) : null);
	}

	/** One height for every row: two lines at the phone's own text size. */
	function rowHeight() {
		const probe = el('div', { class: 'lvr', style: 'height: auto; visibility: hidden' }, el('div', null, '0'), el('div', null, '0'));
		rowsEl.append(probe);
		const px = Math.max(ROW_PX, Math.ceil(probe.offsetHeight));
		probe.remove();
		if (px === rowPx)
			return;
		rowPx = px;
		root.style.setProperty('--lvrow', `${px}px`);
		rowsEl.style.height = `${st.shown.length * px}px`;
	}

	/** Put the rows on the screen in place; one that stays keeps its node (a tap spans a redraw). */
	function draw() {
		const a = Math.max(0, Math.floor(list.scrollTop / rowPx) - AHEAD), b = Math.min(st.shown.length, Math.ceil((list.scrollTop + list.clientHeight) / rowPx) + AHEAD);
		const want = new Set();
		for (let i = a; i < b; i++) {
			const r = st.shown[i], seq = r[L.SEQ];
			want.add(seq);
			let n = nodes.get(seq);
			if (!n) {
				n = rowNode(r);
				nodes.set(seq, n);
				rowsEl.append(n);
			}
			const top = `${i * rowPx}px`;
			if (n.style.top !== top)
				n.style.top = top;
		}
		for (const [seq, n] of nodes)
			if (!want.has(seq)) {
				n.remove();
				nodes.delete(seq);
			}
	}

	const chipEls = new Map(), chipIds = new Map(); // word -> its button; word -> the kind of line it counts
	function renderChips() {
		const all = [...L.QUICK.map(([word, words]) => ({ word, id: '', text: tr(words) })), ...L.chipsOf(s).map((c) => ({ word: c.word, id: c.id, text: `${c.id} ${c.n}` }))];
		for (const [word, id] of chipIds)
			if (!all.some((c) => c.word === word)) { // its lines left the list, or others are more
				if (s.ids.has(id) || L.hasWord(st.q, word)) {
					all.push({ word, id, text: `${id} ${s.ids.get(id) ?? 0}` });
				} else {
					chipEls.get(word)?.remove();
					chipEls.delete(word);
					chipIds.delete(word);
				}
			}
		for (const c of all) {
			let b = chipEls.get(c.word);
			if (!b) { // a new kind joins at the end: no chip moves under the finger
				b = el('button', { type: 'button', 'data-word': c.word, onclick: () => setFind(L.toggleWord(st.q, c.word)) });
				chipEls.set(c.word, b);
				if (c.id)
					chipIds.set(c.word, c.id);
				chips.append(b);
			}
			if (b.textContent !== c.text)
				b.textContent = c.text;
			const on = String(L.hasWord(st.q, c.word));
			if (b.getAttribute('aria-pressed') !== on)
				b.setAttribute('aria-pressed', on);
		}
	}

	/** The tapped line: what it is, what the app did with it, what it changed, every value as it was then. */
	function renderLine() {
		const rows = source(), i = st.sel < 0 ? -1 : rows.findIndex((r) => r[L.SEQ] === st.sel);
		line.hidden = i < 0;
		root.classList.toggle('sel', i >= 0);
		document.documentElement.classList.toggle('liveline', i >= 0);
		if (i < 0)
			return;
		const r = rows[i], t = L.lineTexts(r, tr), at = st.shown.findIndex((x) => x[L.SEQ] === st.sel);
		const step = (d, words) => el('button', { type: 'button', class: 'iconbtn', title: words, 'aria-label': words, 'data-step': d, disabled: at < 0 || !st.shown[at + d], onclick: () => {
			const to = st.shown[at + d];
			if (to) {
				showLine(to[L.SEQ]);
				/** @type {HTMLElement|null} */ (line.querySelector(`[data-step="${d}"]`))?.focus();
			}
		} }, d < 0 ? icon('keyboard_arrow_up') : icon('keyboard_arrow_down'));
		const v = L.verdictText(r);
		const ch = r[L.CHANGES];
		const d = r[L.KIND] === 'nmea' ? nmeaDecode(r[L.TEXT], tr) : r[L.KIND] === 'ubx' || r[L.KIND] === 'rtcm' ? rxDecode(r[L.KIND], r[L.TEXT], tr) : null;
		const vals = L.valuesAt(rows, i, st.frozenVals);
		const all = L.VALUES.filter(([k]) => vals[k] !== undefined).map(([k]) => {
			const by = L.setterOf(rows, i, k);
			const from = by < 0 ? tr('from an older line') : by === i ? tr('from this line') : `${L.lineTexts(rows[by], tr).name}, ${L.timeText(rows[by][L.T])}`;
			return el('button', { type: 'button', class: 'lvv', 'data-value': k, disabled: by < 0 || by === i, onclick: () => showLine(rows[by][L.SEQ]) },
				el('span', null, tr(L.valueName(k)), el('span', { class: 'by' }, from)), el('span', { class: 'v' }, L.valueText(k, vals[k], tr)));
		});
		const open = line.querySelector('details')?.open ?? false;
		fill(line, el('div', { class: 'lh' }, el('h2', null, d && r[L.KIND] === 'nmea' ? `${t.name} - ${d.title}` : t.name), step(-1, tr('Line before')), step(1, tr('Line after')),
			el('button', { type: 'button', class: 'iconbtn', title: tr('Close'), 'aria-label': tr('Close'), id: 'lv_close', onclick: () => {
				st.sel = -1;
				renderLine();
				draw();
				for (const n of nodes.values())
					n.removeAttribute('aria-current');
			} }, icon('close'))),
		el('div', { class: 'dim' }, `${L.timeText(r[L.T])} - ${tr(L.SOURCES[r[L.SRC]] ?? '')}${r[L.N] ? ` - ${tr('{n} bytes', { n: r[L.N] })}` : ''}`),
		v ? el('p', { id: 'lv_verdict', class: r[L.VERDICT] === 'refused' ? 'warn' : 'dim' }, tr(v)) : null,
		r[L.SRC] === 'rx' || ch.length ? el('h3', null, tr('What it changed')) : null,
		...ch.map(([k, a, b]) => el('div', { class: 'lvv', 'data-change': k }, el('span', null, tr(L.valueName(k))), el('span', { class: 'v' }, el('span', { class: 'was' }, `${L.valueText(k, a, tr)} → `), L.valueText(k, b, tr)))),
		r[L.SRC] === 'rx' && !ch.length ? el('div', { class: 'dim', id: 'lv_same' }, tr('Nothing: every value stayed as it was.')) : null,
		ch.length && r[L.KIND] === 'nmea' && !r[L.ID].endsWith('RMC') ? el('p', { class: 'dim' }, tr('The main screen and other apps take the values together when the next RMC comes.')) : null,
		r[L.TEXT] ? el('div', { class: 'raw' }, r[L.TEXT]) : r[L.SRC] === 'tx' || r[L.SRC] === 'up' ? el('p', { class: 'dim' }, tr('What was sent is shown on the phone only.')) : null,
		d ? el('h3', null, tr('Its fields')) : null,
		...(d ? d.rows.map(([k, x]) => el('div', { class: 'lvv' }, el('span', { class: 'dim' }, k), el('span', { class: 'v' }, x))) : []),
		...(d && d.notes ? d.notes.map((n) => el('p', { class: 'dim' }, n)) : []),
		all.length ? el('details', { class: 'fold', open, id: 'lv_all' }, el('summary', null, tr('All values at this line'), chev()), ...all) : null);
		line.scrollTop = 0;
	}

	// ---- the finger ----

	list.addEventListener('pointerdown', () => {
		st.held = true; // no line moves under it
	});
	for (const e of ['pointerup', 'pointercancel'])
		window.addEventListener(e, () => {
			st.held = false;
		}, { signal });
	list.addEventListener('scroll', () => {
		if (!st.paused && !st.held && list.scrollTop + list.clientHeight >= rowsEl.clientHeight - HOLD_PX) {
			draw();
			return;
		}
		if (!st.paused && rowsEl.clientHeight - list.scrollTop - list.clientHeight > HOLD_PX && st.started)
			pause();
		draw();
	});
	list.addEventListener('click', (e) => {
		const n = e.target instanceof Element ? e.target.closest('.lvr') : null;
		if (n)
			showLine(Number(n.getAttribute('data-seq')));
	});
	pauseBtn.addEventListener('click', () => (st.paused ? resume() : pause()));
	input.addEventListener('input', () => setFind(input.value));
	signal.addEventListener('abort', () => document.documentElement.classList.remove('livepaused', 'liveline'), { once: true });
	new ResizeObserver(() => {
		rowHeight();
		if (!st.paused)
			list.scrollTop = list.scrollHeight;
		draw();
	}).observe(list);

	// ---- the loop: the newest lines, then the older ones behind them, then every new one ----

	const max = L.PAGE_ROWS;
	async function run() {
		try {
			L.liveTake(s, await callOr('live_rows', { max, after: -1 }, null, { signal }));
			for (let older = true, first = true; ;) {
				if (signal.aborted)
					return;
				if (o.onState)
					o.onState(s);
				render();
				st.started = true;
				if (first && o.seq && s.rows.length)
					showLine(source()[L.indexOf(source(), o.seq)][L.SEQ]);
				first = false;
				if (older && s.rows.length && s.rows.length < s.cap && !st.paused) {
					const a = await callOr('live_rows', { max, before: s.rows[0][L.SEQ] }, null, { signal });
					older = !!a && a.first < s.rows[0][L.SEQ] && L.liveTake(s, a) > 0;
				}
				await sleep(L.POLL_MS, signal);
				L.liveTake(s, await callOr('live_rows', { max, after: newest() || -1 }, null, { signal }));
			}
		} catch (e) {
			if (!isAbort(e))
				throw e;
		}
	}

	async function clear() {
		await callOr('live_clear', null, null, { signal });
		if (signal.aborted)
			return;
		L.liveClear(s);
		resume();
		notice(tr('The list starts again. Recordings and files are not touched.'));
	}

	return { root, run, clear, shown: () => st.shown };
}
