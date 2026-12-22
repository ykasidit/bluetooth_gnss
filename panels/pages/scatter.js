// Position scatter (batray_merge phase 4, WP-P6; lib/plot_screen.dart): the session's positions around their mean
// for checking an RTK setup or how still a receiver holds: the scatter with CEP50 / CEP95 and the 95 % ellipse, the
// statistics, the deviation over time, Store point / Restart samples, and the stored points (Copy, Delete, Share all
// as CSV). Samples are the receiver's own positions (before any test offset) kept by the Rust view state; the page
// reads them from Java (view_samples) once a second while it is open and computes with plot-logic.js.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { every } from '../sync.js';
import { callOr } from '../bridge.js';
import { pref, setPref } from '../prefs.js';
import { tr } from '../lang.js';
import { iconCard, button, card, confirmDialog, el, fill, notice } from '../ui.js';
import { onView } from '../view-feed.js';
import { rowsMerge } from '../map-logic.js';
import { CHART_MAX_POINTS, ELLIPSE95, FIX_NAMES, FIX_RTK_FIXED, FIX_RTK_FLOAT, SAMPLES_MAX, STORED_KEY, STORED_MAX, fixShares, niceUp,
	plotRadiusM, plotStats, plotWindows, samplesOf, stampText, storedCopyText, storedCsv, storedFrom, storedParse, storedText, thin } from '../plot-logic.js';
import { coordFormatOf, latFmt, lenFine, lenPerMetre, lenText, lenUnitOf, lonFmt, ringLabel } from '../coord-format-logic.js';
import { copyText } from '../clip.js';

/** A call whose answer may be lost: the fallback on any failure, a stop included (a background step of the page
 *  must not reject when the page is left; it checks signal.aborted before it paints). */
async function ask(method, args, fallback, signal) {
	try {
		return await callOr(method, args, fallback, { signal });
	} catch {
		return fallback;
	}
}

const POLL_MS = 1000;
const NS = 'http://www.w3.org/2000/svg';
// the look's colours (index.html); the ellipse and the East / North / Up lines have a set for each look (CSS below)
const COL = { fix: 'var(--ok)', float: 'var(--warn)', other: 'var(--used)', ring: 'var(--fg)', ell: 'var(--sc-ell)', grid: 'var(--free)', dim: 'var(--dim)' };
const DEV = ['var(--sc-e)', 'var(--sc-n)', 'var(--sc-u)'];

const CSS = `
.sc { --sc-ell: #c58af9; --sc-e: #64b5f6; --sc-n: #ffb74d; --sc-u: #ba68c8; }
html[data-theme=light] .sc { --sc-ell: #7b1fa2; --sc-e: #1565c0; --sc-n: #a04000; --sc-u: #7b1fa2; }
.sc .chips { display: flex; flex-wrap: wrap; gap: 8px; margin: 4px 8px; }
.sc .acts { display: flex; flex-wrap: wrap; gap: 8px; margin: 4px 8px 8px; }
.sc .grid2 { display: grid; grid-template-columns: 1fr; }
@media (min-width: 900px) { .sc .grid2 { grid-template-columns: 1fr 1fr; align-items: start; } }
.sc svg.plot { display: block; margin: 0 auto; width: min(100%, 480px); height: auto; }
.sc svg.dev { display: block; width: 100%; height: 180px; }
.sc .leg { display: flex; flex-wrap: wrap; gap: 4px 14px; font-size: 13px; color: var(--dim); }
.sc .leg span.k { display: inline-block; width: 10px; height: 10px; border-radius: 50%; margin-right: 4px; vertical-align: middle; }
.sc .ro { display: grid; grid-template-columns: 1fr auto 3em; gap: 8px; min-height: 28px; align-items: baseline; border-top: 1px solid var(--free); }
.sc .ro .v { font-variant-numeric: tabular-nums; text-align: right; }
.sc .ro .u { color: var(--dim); }
.sc .pt { display: grid; grid-template-columns: 2em 1fr auto; gap: 8px; padding: 4px 0; border-top: 1px solid var(--free); align-items: start; }
.sc .pt .c { font-variant-numeric: tabular-nums; }
.sc .pt .b { display: flex; gap: 4px; }
`;

function ensureCss() {
	if (!document.getElementById('sc-css'))
		document.head.append(el('style', { id: 'sc-css' }, CSS));
}

const svg = (tag, attrs) => {
	const e = document.createElementNS(NS, tag);
	for (const [k, v] of Object.entries(attrs))
		e.setAttribute(k, String(v));
	return e;
};
const svgText = (x, y, t, attrs = {}) => {
	const e = svg('text', { x, y, fill: COL.dim, 'font-size': 11, ...attrs });
	e.textContent = t;
	return e;
};

const fixCol = (f) => (f === FIX_RTK_FIXED ? COL.fix : f === FIX_RTK_FLOAT ? COL.float : COL.other);

/** The chart's width inside its card (two columns from 900 px on: the CSS above). */
const chartWidth = (root) => Math.max(240, Math.round(root.clientWidth / (window.innerWidth >= 900 ? 2 : 1)) - 36);

function scatterSvg(s, u) {
	const size = 400, c = size / 2, half = c - 4;
	const rUnit = niceUp(plotRadiusM(s) * lenPerMetre(u));
	const rM = rUnit / lenPerMetre(u);
	const k = half / rM;
	const g = svg('svg', { viewBox: `0 0 ${size} ${size}`, class: 'plot', role: 'img', 'aria-label': tr('Scatter plot of {n} positions around their mean', { n: s.n }) });
	g.append(svg('line', { x1: c - half, y1: c, x2: c + half, y2: c, stroke: COL.grid }), svg('line', { x1: c, y1: c - half, x2: c, y2: c + half, stroke: COL.grid }));
	for (let i = 1; i <= 4; i++) {
		g.append(svg('circle', { cx: c, cy: c, r: half * i / 4, fill: 'none', stroke: COL.grid }));
		if (i % 2 === 0)
			g.append(svgText(c + half * i / 4 * 0.7071 + 2, c - half * i / 4 * 0.7071 - 4, ringLabel(rM * i / 4, u)));
	}
	g.append(svgText(c + 4, c - half + 12, 'N', { 'font-weight': 700 }), svgText(c + half - 10, c + 14, 'E', { 'font-weight': 700 }));
	// points grouped by colour, clipped to the plot (a far outlier sits on the edge)
	const groups = new Map();
	for (let i = 0; i < s.n; i++) {
		let x = s.e[i] * k, y = -s.nn[i] * k;
		const d = Math.hypot(x, y);
		if (d > half) {
			x *= half / d;
			y *= half / d;
		}
		const col = fixCol(s.fix[i]);
		if (!groups.has(col))
			groups.set(col, []);
		groups.get(col).push(`M${(c + x).toFixed(1)} ${(c + y).toFixed(1)}h0`);
	}
	for (const [col, d] of groups)
		g.append(svg('path', { d: d.join(''), stroke: col, 'stroke-opacity': 0.7, 'stroke-width': 3, 'stroke-linecap': 'round' }));
	if (s.cep50 !== null)
		g.append(svg('circle', { cx: c, cy: c, r: Math.min(s.cep50 * k, half), fill: 'none', stroke: COL.ring, 'stroke-width': 2 }));
	if (s.cep95 !== null)
		g.append(svg('circle', { cx: c, cy: c, r: Math.min(s.cep95 * k, half), fill: 'none', stroke: COL.ring, 'stroke-width': 1, 'stroke-dasharray': '4 3' }));
	if (s.ellA !== null && s.ellDeg !== null) {
		const a = Math.min(s.ellA * ELLIPSE95 * k, half * 1.5), b = Math.min(s.ellB * ELLIPSE95 * k, half * 1.5);
		g.append(svg('ellipse', { cx: c, cy: c, rx: b, ry: a, fill: 'none', stroke: COL.ell, 'stroke-width': 2, transform: `rotate(${s.ellDeg.toFixed(2)} ${c} ${c})` }));
	}
	g.append(svg('path', { d: `M${c - 7} ${c}h14M${c} ${c - 7}v14`, stroke: COL.ring, 'stroke-width': 2 }));
	return g;
}

/** W: the width it is drawn at in px, so its text keeps its shape. */
function deviationSvg(s, u, W) {
	const H = 180, left = 56, top = 10, bottom = 16; // top: room for the top label
	const w = W - left - 4, h = H - bottom;
	let maxAbs = 0;
	for (let i = 0; i < s.n; i++) {
		maxAbs = Math.max(maxAbs, Math.abs(s.e[i]), Math.abs(s.nn[i]));
		if (!Number.isNaN(s.u[i]))
			maxAbs = Math.max(maxAbs, Math.abs(s.u[i]));
	}
	const yM = niceUp(Math.max(maxAbs * lenPerMetre(u), 0.001)) / lenPerMetre(u);
	const y = (m) => (h + top) / 2 - m / yM * ((h - top) / 2);
	const t0 = s.ms[0], span = Math.max(1, s.ms[s.n - 1] - t0);
	const x = (ms) => left + (ms - t0) / span * w;
	const g = svg('svg', { viewBox: `0 0 ${W} ${H}`, class: 'dev', role: 'img',
		'aria-label': tr('East, north and up deviation over {spanMs} seconds', { spanMs: Math.round(s.spanMs / 1000) }) });
	for (const m of [-yM, 0, yM]) {
		g.append(svg('line', { x1: left, y1: y(m), x2: left + w, y2: y(m), stroke: COL.grid }));
		g.append(svgText(0, y(m) + 4, m === 0 ? '0' : `${m > 0 ? '+' : '-'}${ringLabel(Math.abs(m), u)}`));
	}
	const secs = span / 1000;
	g.append(svgText(left + w - 48, h + 13, secs < 120 ? `${secs.toFixed(0)} s` : `${(secs / 60).toFixed(1)} min`), svgText(left, h + 13, '0'));
	const idx = thin(s.n, CHART_MAX_POINTS);
	[s.e, s.nn, s.u].forEach((series, j) => {
		let d = '', pen = false;
		for (const i of idx) {
			const v = series[i];
			if (Number.isNaN(v)) {
				pen = false; // no height: a gap, not 0
				continue;
			}
			d += `${pen ? 'L' : 'M'}${x(s.ms[i]).toFixed(1)} ${y(Math.max(-yM, Math.min(yM, v))).toFixed(1)}`;
			pen = true;
		}
		g.append(svg('path', { d, fill: 'none', stroke: DEV[j], 'stroke-width': 1.5, 'vector-effect': 'non-scaling-stroke' }));
	});
	return g;
}

const labelled = (b, label) => {
	b.setAttribute('aria-label', label);
	return b;
};
const readout = (label, v, unit) => el('div', { class: 'ro' }, el('span', null, label), el('span', { class: 'v' }, v), el('span', { class: 'u' }, unit));
const lenRow = (label, m, u) => {
	const [v, unit] = lenFine(m, u);
	return readout(label, v, unit);
};

function statsCard(s, u, cf) {
	const [la, ns] = latFmt(s.meanLat, cf), [lo, ew] = lonFmt(s.meanLon, cf);
	const span = s.spanMs / 1000;
	const ell = s.ellA === null ? '-' : `${lenFine(s.ellA * ELLIPSE95, u)[0]} x ${lenFine(s.ellB * ELLIPSE95, u)[0]}`;
	return iconCard('target', tr('Statistics'),
		readout(tr('Samples'), String(s.n), ''),
		readout(tr('Over'), span < 120 ? span.toFixed(0) : (span / 60).toFixed(1), span < 120 ? 's' : 'min'),
		readout(tr('Mean latitude'), la, ns),
		readout(tr('Mean longitude'), lo, ew),
		lenRow(tr('Mean height{height}', { height: s.nAlt < s.n && s.nAlt > 0 ? tr(' ({n} with height)', { n: s.nAlt }) : '' }), s.meanAlt, u),
		lenRow(tr('Std. dev. east'), s.sdE, u),
		lenRow(tr('Std. dev. north'), s.sdN, u),
		lenRow(tr('Std. dev. up'), s.sdU, u),
		lenRow('DRMS', s.drms, u),
		lenRow('2DRMS', s.drms === null ? null : 2 * s.drms, u),
		lenRow(tr('CEP50 (half the points within)'), s.cep50, u),
		lenRow(tr('CEP95 (95 % within)'), s.cep95, u),
		lenRow(tr('Farthest from the mean'), s.n < 2 ? null : s.maxH, u),
		readout(tr('95 % ellipse'), ell, s.ellA === null ? '' : lenText(0, u, 1)[1]),
		readout(tr('Ellipse major axis'), s.ellDeg === null ? '-' : s.ellDeg.toFixed(0), s.ellDeg === null ? '' : 'deg'));
}

function legend(s) {
	const key = (col, text, ring) => el('span', null, el('span', { class: 'k', style: ring ? `border:2px solid ${col};background:none` : `background:${col}` }), text);
	return el('div', { class: 'leg' },
		...fixShares(s).map(([i, pct]) => key(fixCol(i), i < 0 ? tr('Fix type not sent {n} %', { n: pct }) : `${tr(FIX_NAMES[i])} ${pct} %`)),
		key(COL.ring, 'CEP50', true), key(COL.ring, 'CEP95', true), key(COL.ell, tr('95 % ellipse'), true), el('span', null, '+ ' + tr('Mean')));
}

const chartLegend = () => el('div', { class: 'leg' }, ...[tr('East'), tr('North'), tr('Up')].map((n, i) => el('span', null, el('span', { class: 'k', style: `background:${DEV[i]};border-radius:0;height:3px;width:14px` }), n)));

const kept = { windowS: 300, fixedOnly: false }; // lasts for the run, as in the Dart screen

/** The page's state. */
function state() {
	return { samples: { gen: null, rows: [] }, after: -1, windowS: kept.windowS, fixedOnly: kept.fixedOnly, stored: storedParse(pref(STORED_KEY)), heightRef: '', viewN: 0, polled: false, drawn: '', st: null, ui: null };
}

/** The local copy of the samples, from Java when it answers, else from the view state's newest sample. */
async function poll(S, signal) {
	const ans = await ask('view_samples', { after_ms: S.after }, null, signal);
	if (ans && Array.isArray(ans.rows)) {
		S.polled = true;
		const m = rowsMerge(S.samples, S.after, ans, 4, SAMPLES_MAX);
		if (m.refetch) {
			S.after = -1;
			await poll(S, signal);
			return;
		}
		S.samples = { gen: m.gen, rows: m.rows };
		S.after = m.rows.length ? m.rows[m.rows.length - 1][4] : -1;
	}
}

function followView(S, v) {
	const p = v && v.params && typeof v.params === 'object' ? v.params : {};
	if (typeof p.alt_type === 'string' && p.alt_type !== '')
		S.heightRef = p.alt_type;
	const sm = v && v.samples && typeof v.samples === 'object' ? v.samples : null;
	if (!sm)
		return;
	if (sm.n === 0 && S.samples.rows.length) {
		S.samples = { gen: S.samples.gen, rows: [] };
		S.after = -1;
	}
	S.viewN = sm.n;
	if (S.polled || !Array.isArray(sm.last))
		return; // Java answers view_samples: its copy is the whole one
	const rows = S.samples.rows, last = sm.last;
	if (!rows.length || last[4] > rows[rows.length - 1][4])
		rows.push(last);
	else if (last[4] < rows[rows.length - 1][4])
		S.samples.rows = [last];
	if (S.samples.rows.length > SAMPLES_MAX)
		S.samples.rows.splice(0, S.samples.rows.length - SAMPLES_MAX);
}

/** The page's parts, made once (render updates them in place: a tap that spans a redraw still clicks). */
function skeleton(S, root, signal) {
	const winBtns = plotWindows(tr).map(([secs, label]) => el('button', { type: 'button', 'data-win': secs, onclick: () => {
		S.windowS = kept.windowS = secs;
		render(S, root, signal);
	} }, label));
	const fixedBtn = el('button', { type: 'button', id: 'scfixed', onclick: () => {
		S.fixedOnly = kept.fixedOnly = !S.fixedOnly;
		render(S, root, signal);
	} }, tr('RTK fixed only'));
	const storeBtn = button(tr('Store point'), () => store(S, S.st, root, signal), { main: true, id: 'scstore', icon: 'pin_drop' });
	const restartBtn = button(tr('Restart samples'), () => restart(S, root, signal), { id: 'screstart', icon: 'replay' });
	const scatterBody = el('div');
	const right = el('div');
	const stored = el('div');
	root.replaceChildren(el('div', { class: 'sc' }, el('div', { class: 'chips', role: 'group' }, ...winBtns, fixedBtn),
		el('div', { class: 'acts' }, storeBtn, restartBtn),
		el('div', { class: 'grid2' }, iconCard('scatter_plot', tr('Scatter around the mean'), scatterBody), right), stored));
	return { winBtns, fixedBtn, storeBtn, restartBtn, scatterBody, right, stored, storedKey: '' };
}

function render(S, root, signal) {
	S.drawn = samplesKey(S);
	if (!S.ui)
		S.ui = skeleton(S, root, signal);
	const ui = S.ui;
	const u = lenUnitOf(pref('len_unit'));
	const cf = coordFormatOf(pref('coord_format'));
	const st = plotStats(samplesOf(S.samples.rows), S.windowS * 1000, S.fixedOnly ? FIX_RTK_FIXED : -1);
	S.st = st;
	const wins = plotWindows(tr);
	ui.winBtns.forEach((b, i) => b.setAttribute('aria-pressed', String(S.windowS === wins[i][0])));
	ui.fixedBtn.setAttribute('aria-pressed', String(S.fixedOnly));
	ui.storeBtn.disabled = st === null;
	ui.restartBtn.disabled = S.samples.rows.length === 0;
	fill(ui.scatterBody, st === null
		? el('p', { class: 'dim', id: 'scempty' }, S.samples.rows.length === 0
			? tr('No positions yet. Samples are the receiver\'s valid fixes in this session (up to {samplesMax}, an hour at 10 Hz); they are kept in memory only.', { samplesMax: SAMPLES_MAX })
			: tr('No samples in this window{solution}.', { solution: S.fixedOnly ? tr(' with an RTK fixed solution') : '' }))
		: el('div', null, scatterSvg(st, u), legend(st)));
	fill(ui.right, st === null ? null : statsCard(st, u, cf),
		st === null || st.n < 2 ? null : card(tr('Deviation from the mean over time'), deviationSvg(st, u, chartWidth(root)), chartLegend()));
	// the stored points (with their buttons) are drawn again only when they or their units change
	const key = `${storedText(S.stored)}|${pref('len_unit')}|${pref('coord_format')}|${pref('time_ref')}`;
	if (key !== ui.storedKey) {
		ui.storedKey = key;
		fill(ui.stored, storedCard(S, root, u, cf, signal));
	}
}

function storedCard(S, root, u, cf, signal) {
	const l = S.stored;
	const off = -new Date().getTimezoneOffset();
	const local = pref('time_ref') === 'local';
	const head = l.length === 0 ? null : el('div', { class: 'acts' },
		button(tr('Share all as CSV'), () => share(l, signal), { id: 'scshare', icon: 'share' }),
		button(tr('Delete all'), () => clearAll(S, root, signal), { id: 'scdelall', icon: 'delete' }));
	const rows = l.map((p, i) => {
		const [la, ns] = latFmt(p.lat, cf), [lo, ew] = lonFmt(p.lon, cf);
		const bits = [];
		if (p.alt !== null)
			bits.push(tr('height {h}', { h: lenFine(p.alt, u).join(' ') }));
		bits.push(tr('{n} samples over {spanS} s', { n: p.n, spanS: p.spanS }));
		if (p.cep95 !== null)
			bits.push('CEP95 ' + lenFine(p.cep95, u).join(' '));
		bits.push(p.fix);
		bits.push(stampText(p.atMs, local ? off : 0) + (local ? '' : ' UTC'));
		return el('div', { class: 'pt', 'data-pt': i + 1 }, el('div', { class: 'c' }, String(i + 1)),
			el('div', null, el('div', { class: 'c' }, `${la} ${ns}`), el('div', { class: 'c' }, `${lo} ${ew}`), el('div', { class: 'dim' }, bits.join(' | '))),
			el('div', { class: 'b' },
				labelled(button(tr('Copy'), () => copy(p, cf, i, signal), { id: `sccopy${i + 1}`, icon: 'content_copy', only: true }), tr('Copy point {i}', { i: i + 1 })),
				labelled(button(tr('Delete'), () => del(S, root, i, signal), { id: `scdel${i + 1}`, icon: 'delete', only: true }), tr('Delete point {i}', { i: i + 1 }))));
	});
	return iconCard('pin_drop', tr('Stored points'), head, l.length === 0
		? el('p', { class: 'dim' }, tr('None yet. "Store point" keeps the mean of the samples shown above, with its spread, on this device (up to {storedPointsMax} points); they show on the map, numbered.', { storedPointsMax: STORED_MAX }))
		: el('div', null, ...rows));
}

async function save(S, list) {
	await setPref(STORED_KEY, storedText(list));
	S.stored = list;
}

async function store(S, st, root, signal) {
	if (st === null)
		return;
	if (S.stored.length >= STORED_MAX) {
		notice(tr('{storedPointsMax} points are stored already. Delete some to store more.', { storedPointsMax: STORED_MAX }));
		return;
	}
	try {
		await save(S, [...S.stored, storedFrom(st, Date.now(), S.heightRef)]);
	} catch {
		notice(tr('The setting could not be saved.'));
		return;
	}
	if (signal.aborted)
		return;
	notice(tr('Stored as point {storedPoints}: the mean of {n} samples.', { storedPoints: S.stored.length, n: st.n }));
	render(S, root, signal);
}

async function del(S, root, i, signal) {
	await save(S, S.stored.filter((_, j) => j !== i));
	if (!signal.aborted)
		render(S, root, signal);
}

async function clearAll(S, root, signal) {
	const ok = await confirmDialog(tr('Delete every stored point?'), tr('{storedPoints} points will be deleted. Share them first to keep a copy.', { storedPoints: S.stored.length }), tr('Delete all'), tr('Cancel'), { signal });
	if (!ok)
		return;
	await save(S, []);
	if (!signal.aborted)
		render(S, root, signal);
}

async function share(list, signal) {
	await ask('share_text', { text: storedCsv(list), subject: tr('Bluetooth GNSS stored points') }, null, signal);
}

async function copy(p, cf, i, signal) {
	if (await copyText(storedCopyText(p, cf, tr), signal))
		notice(tr('Point {i} copied', { i: i + 1 }));
	else
		notice(storedCopyText(p, cf, tr), 10000); // no clipboard: the text, to copy by hand
}

async function restart(S, root, signal) {
	await ask('view_clear_samples', null, null, signal);
	S.samples = { gen: S.samples.gen, rows: [] };
	S.after = -1;
	if (!signal.aborted)
		render(S, root, signal);
}

const samplesKey = (S) => `${S.samples.gen}/${S.samples.rows.length}/${S.samples.rows.length ? S.samples.rows[S.samples.rows.length - 1][4] : ''}`;

/** One round: new samples are drawn; nothing while a dialog is open (Delete all) or nothing changed. */
async function tick(S, root, signal) {
	await poll(S, signal);
	if (signal.aborted || samplesKey(S) === S.drawn || document.querySelector('dialog[open]'))
		return;
	render(S, root, signal);
}

export const page = {
	id: 'scatter',
	title: 'Position scatter',
	menu: 15,
	icon: 'scatter_plot',
	async mount(root, { signal }) {
		ensureCss();
		const S = state();
		const off = onView((v) => followView(S, v));
		signal.addEventListener('abort', off, { once: true });
		await poll(S, signal);
		if (signal.aborted)
			return;
		render(S, root, signal);
		window.addEventListener('resize', () => { // turned: the chart is drawn for its new width
			if (!document.querySelector('dialog[open]'))
				render(S, root, signal);
		}, { signal });
		// at most once a second, only while the page is open; the page ends it with an abort (nav takes that)
		await every(POLL_MS, () => tick(S, root, signal), { signal, first: POLL_MS });
	},
};
