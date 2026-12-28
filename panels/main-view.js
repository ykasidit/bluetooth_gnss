// The connected screen's At a glance, Position, Sky view and Signal levels (the port of lib/connect_screen_connected.dart
// GlanceGrid / PositionSection / SkySection / SignalsSection): the shell over main-view-logic.js. Drawn from the Rust
// view state ({k:"view"}) in the units of Settings > Look and language, again on a language or Look change; nodes are updated in
// place. The sky plot turns with the phone while "sky_compass" is on (one loop reads the compass channel, held only
// while the section is shown). The map loop of app.js is not touched.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { call, listen, on as onShell } from './bridge.js';
import { onLang, tr } from './lang.js';
import { icon, setLabel } from './icons.js';
import { pref, setPref, watchPrefs } from './prefs.js';
import { el, notice, syncChildren, syncKeyed } from './ui.js';
import { Channel, TIMEOUT, isAbort } from './sync.js';
import { copyText } from './clip.js';
import * as V from './main-view-logic.js';
import { compassEventOf, compassNote, compassStep, declDue } from './compass-logic.js';

const SVGNS = 'http://www.w3.org/2000/svg';
const R = 100; // the sky plot's rim in its viewBox
const LOOK_KEYS = new Set(['len_unit', 'speed_unit', 'coord_format', 'time_ref', 'sky_compass']);
const $ = (id) => /** @type {HTMLElement} */ (document.getElementById(id));
const life = new AbortController(); // the page's life
let view = null;
const satEls = new Map(); // sys+prn -> <g>
const barEls = new Map(); // sys+prn -> column
const C = { shown: null, decl: null, declS: { asking: false, at: null } }; // the compass as shown, the declination
const compassIn = new Channel(); // readings from the 'compass' channel; compassRun is the one reader
let compassOff = null;

/** The phone's region for the "Automatic" speed unit (lib/connect_screen_connected.dart deviceCountry). */
export function phoneCountry() {
	for (const l of navigator.languages || [navigator.language || '']) {
		const m = /^[a-z]{2,3}[-_]([A-Za-z]{2})\b/.exec(l);
		if (m)
			return m[1].toUpperCase();
	}
	return '';
}

const look = () => V.lookOf((k) => pref(k, null), phoneCountry());
const T = (en, a) => tr(en, a);

function setText(node, text) {
	if (node.querySelector && node.querySelector(':scope > .bl')) {
		setLabel(node, text);
		return;
	}
	if (node.textContent !== text)
		node.textContent = text;
}

// ---- At a glance

// in glanceTiles' order: fix, accuracy, satellites used, speed, altitude, HDOP
const TILE_ICONS = ['my_location', 'target', 'satellite_alt', 'speed', 'landscape', 'change_history'];

function renderGlance() {
	const box = $('glance');
	const tiles = V.glanceTiles(view, look(), T);
	if (box.children.length !== tiles.length) {
		box.replaceChildren();
		for (let i = 0; i < tiles.length; i++)
			box.append(el('div', { class: 'tile' }, el('div', { class: 'tl' }, icon(TILE_ICONS[i] || 'info'), el('span', { class: 'bl' })), el('div', { class: 'tv' })));
	}
	tiles.forEach(([label, value, unit, live], i) => {
		const t = box.children[i];
		setText(t.children[0], label);
		setText(t.children[1], unit ? `${value} ${unit}` : value);
		t.classList.toggle('old', !live);
	});
	fitTiles(box);
}

/** One long word ("Autonomous" at a large text size) shrinks to its tile, never over the one beside it. The sizes are
 *  read together after all writes: one layout. */
function fitTiles(box) {
	const vals = /** @type {HTMLElement[]} */ ([...box.querySelectorAll('.tv')]);
	for (const v of vals) {
		if (v.dataset.fit !== undefined && v.dataset.fit !== fitKey(v)) {
			v.style.fontSize = '';
			delete v.dataset.fit;
		}
	}
	const over = vals.map((v) => (v.clientWidth > 0 ? v.scrollWidth / v.clientWidth : 1));
	vals.forEach((v, i) => {
		if (over[i] > 1) {
			v.style.fontSize = `${Math.floor(parseFloat(getComputedStyle(v).fontSize) / over[i] * 10) / 10}px`;
			v.dataset.fit = fitKey(v);
		}
	});
}
const fitKey = (v) => `${v.textContent.length} ${window.innerWidth}`;

// ---- Position

const POS_FIRST = new Set(['lat', 'lon']);
/** @type {HTMLElement[]} */
let posEls = [];

function renderPosition() {
	const m = V.positionModel(view, look(), T);
	const ids = m.rows.map((r) => r[0]).join(',');
	const box = $('position');
	if (box.dataset.ids !== ids) {
		box.dataset.ids = ids;
		posEls = m.rows.map(([id]) => el('div', { class: 'prow', 'data-row': id }, el('span'), el('span', { class: 'pv', id: id === 'lat' || id === 'lon' ? id : null })));
		// the coordinates stand at once; the glance tiles have the rest a person looks for, every value is one tap away
		$('posrows').replaceChildren(...posEls.filter((_, i) => POS_FIRST.has(m.rows[i][0])));
		$('posrows2').replaceChildren(...posEls.filter((_, i) => !POS_FIRST.has(m.rows[i][0])));
	}
	m.rows.forEach(([, label, value, unit], i) => {
		const r = posEls[i];
		setText(r.children[0], label);
		setText(r.children[1], unit ? `${value} ${unit}` : value);
	});
	$('position').classList.toggle('old', !m.live);
	const last = $('poslast');
	last.hidden = !m.last;
	setText(last, tr('Last known'));
	const note = $('posnote');
	note.hidden = m.note === null;
	setText(note, m.note || '');
}

async function sharePosition() {
	const text = V.sharePositionText(view, look().cf);
	if (text === '') {
		notice(tr('No position yet'));
		return;
	}
	try {
		await call('share_text', { text }, { signal: life.signal, ms: 600000 });
	} catch (e) {
		if (!isAbort(e))
			notice(tr('Could not share.'));
	}
}

async function copyPosition() {
	const text = V.copyPositionText(view, look().cf);
	if (text === '') {
		notice(tr('No position yet'));
		return;
	}
	const ok = await copyText(text, life.signal);
	notice(ok ? tr('Copied: {lcsv}', { lcsv: text }) : text, ok ? 4000 : 10000); // no clipboard: the text, to copy by hand
}

// ---- Sky view and Signal levels

function heading() {
	const c = C.shown;
	return pref('sky_compass', false) === true && c && !c.none ? c.heading : null;
}

function renderSky(sm) {
	const h = heading();
	const turn = (xy) => (h === null ? xy : V.skyTurned(xy, h));
	const lbl = $('skylbl');
	if (lbl.children.length !== 4)
		lbl.replaceChildren(...['N', 'E', 'S', 'W'].map((t) => {
			const x = document.createElementNS(SVGNS, 'text');
			x.textContent = t;
			x.setAttribute('class', 'cl');
			x.setAttribute('text-anchor', 'middle');
			x.setAttribute('dominant-baseline', 'central');
			return x;
		}));
	[[0, 1], [1, 0], [0, -1], [-1, 0]].forEach((xy, i) => {
		const [x, y] = turn(xy);
		lbl.children[i].setAttribute('x', (x * (R + 7)).toFixed(1));
		lbl.children[i].setAttribute('y', (-y * (R + 7)).toFixed(1));
	});
	const g = $('satg');
	const seen = new Set();
	for (const s of sm.sats) {
		const xy = V.skyXY(s);
		if (!xy)
			continue;
		const [x, y] = turn(xy);
		const k = s.sys + s.prn;
		seen.add(k);
		let e = satEls.get(k);
		if (!e) {
			e = document.createElementNS(SVGNS, 'g');
			e.setAttribute('data-sat', k);
			const c = document.createElementNS(SVGNS, 'circle');
			c.setAttribute('r', '8');
			const t = document.createElementNS(SVGNS, 'text');
			t.setAttribute('text-anchor', 'middle');
			t.setAttribute('dominant-baseline', 'central');
			t.textContent = String(s.prn);
			e.append(c, t);
			g.append(e);
			satEls.set(k, e);
		}
		e.setAttribute('transform', `translate(${(x * R).toFixed(1)} ${(-y * R).toFixed(1)})`);
		e.setAttribute('class', `sat sys${s.sys} ${s.used ? 'used' : 'free'}`);
	}
	for (const [k, e] of satEls)
		if (!seen.has(k)) {
			e.remove();
			satEls.delete(k);
		}
	const sky = $('sky');
	const label = V.skySummary(sm.sats, h, T);
	if (sky.getAttribute('aria-label') !== label)
		sky.setAttribute('aria-label', label);
	const placed = seen.size > 0;
	sky.toggleAttribute('hidden', !placed); // an SVG element has no hidden property (final 4 F1)
	const note = $('skynote');
	note.hidden = !(placed && pref('sky_compass', false) === true);
	setText(note, compassNote(C.shown, T));
}

function renderBars(sm) {
	const box = $('bars');
	const cols = V.barColumns(sm.sats);
	const seen = new Set();
	const kids = [];
	for (const c of cols) {
		seen.add(c.key);
		let e = barEls.get(c.key);
		const sig = c.bands.map((b) => b.name).join(',');
		if (!e || e.dataset.sig !== sig) {
			e = el('div', { class: 'bar', 'data-sat': c.key, 'data-sig': sig },
				el('div', { class: 'bs' }, ...c.bands.map(() => el('span', { class: 'b' }, el('span', { class: 'f' })))),
				el('div', { class: 'bn' }, String(c.prn)),
				sm.banded ? el('div', { class: 'bb' }, ...c.bands.map((b) => el('span', null, b.name))) : null,
				el('div', { class: 'bv' }, ...c.bands.map(() => el('span'))));
			barEls.set(c.key, e);
		}
		e.className = `bar sys${c.sys}${c.used ? ' used' : ''}`;
		const fills = e.querySelectorAll('.f');
		const vals = /** @type {HTMLElement} */ (e.querySelector('.bv')).children;
		c.bands.forEach((b, i) => {
			/** @type {HTMLElement} */ (fills[i]).style.height = V.barPct(b.cn0).toFixed(1) + '%';
			setText(vals[i], b.cn0 === null ? '-' : String(Math.round(b.cn0)));
		});
		kids.push(e);
	}
	for (const k of [...barEls.keys()])
		if (!seen.has(k))
			barEls.delete(k);
	if (kids.length !== box.children.length || kids.some((k, i) => box.children[i] !== k))
		box.replaceChildren(...kids);
	const label = V.signalSummary(sm.sats, T);
	if (box.getAttribute('aria-label') !== label)
		box.setAttribute('aria-label', label);
}

// the satellite summary, table and used list are kept by key, only changed text written (final 2 FR2-O3: TalkBack's
// focus on a row and a text selection stay over a view state at up to 20 a second)
const sumKeep = new Map(), usedKeep = new Map();

function renderSummaryRow(sm) {
	syncKeyed($('sumrow'), sumKeep, V.satSummary(sm.sats).map(([sys, used, n]) => [sys, `${tr(V.sysName(sys))} ${used}/${n}`,
		() => el('span', { class: 'sumc' }, el('i', { class: `sw sys${sys}` }), `${tr(V.sysName(sys))} `, el('b', null, `${used}/${n}`))]));
}

function renderTable(sm) {
	const tab = $('sattab');
	const heads = [tr('System'), 'No.', tr('Elev'), tr('Azim'), 'C/N0', tr('Used')];
	let thead = tab.querySelector('thead'), tbody = tab.querySelector('tbody');
	if (!thead || !tbody) {
		thead = el('thead', null, el('tr', null, ...heads.map(() => el('th'))));
		tbody = el('tbody');
		tab.replaceChildren(thead, tbody);
	}
	heads.forEach((h, i) => setText(/** @type {Element} */ (thead.querySelectorAll('th')[i]), h));
	// row i keeps its node (as the Dart table's rows kept their elements by place); its cells take the new text
	const rows = sm.sats.map((s, i) => {
		let r = /** @type {HTMLElement|undefined} */ (tbody.children[i]);
		if (!r || r.children.length !== 6)
			r = el('tr', null, el('td', null, el('i'), el('span')), el('td'), el('td'), el('td'), el('td'), el('td'));
		const c = r.children;
		const sw = /** @type {Element} */ (c[0].firstChild);
		if (sw.getAttribute('class') !== `sw sys${s.sys}`)
			sw.setAttribute('class', `sw sys${s.sys}`);
		setText(/** @type {Element} */ (c[0].lastChild), tr(V.sysName(s.sys)));
		setText(c[1], String(s.prn));
		setText(c[2], s.el === null ? '-' : s.el.toFixed(0));
		setText(c[3], s.az === null ? '-' : s.az.toFixed(0));
		setText(c[4], s.cn0 === null ? '-' : s.cn0.toFixed(0));
		setText(c[5], s.used ? tr('yes') : tr('no'));
		return r;
	});
	syncChildren(tbody, rows);
}

function renderUsed(sm) {
	const box = $('usedprns');
	if (sm.mode !== 'nogsv' || sm.used.length === 0) {
		syncKeyed(box, usedKeep, []);
		box.hidden = true;
		return;
	}
	box.hidden = false;
	const note = tr('Satellites used in the fix, from the receiver\'s GSA sentences. Signal levels and positions in the sky need GSV.');
	syncKeyed(box, usedKeep, [...sm.used.map(([sys, prns]) => {
		const spoken = tr('{system}: {n} used in the fix, numbers {list}', { system: tr(V.sysName(sys)), n: prns.length, list: prns.join(', ') });
		return /** @type {[string, string, () => Node]} */ ([sys, spoken, () => el('div', { class: 'usedrow', role: 'group', 'aria-label': spoken },
			el('span', { 'aria-hidden': 'true' }, el('i', { class: `sw sys${sys}` }), `${tr(V.sysName(sys))} `, el('b', null, String(prns.length))),
			...prns.map((p) => el('span', { class: `chip sys${sys}`, 'aria-hidden': 'true' }, String(p))))]);
	}), ['note', note, () => el('p', { class: 'dim' }, note)]]);
}

function renderSats() {
	const sm = V.satsModel(view);
	const list = sm.mode === 'list';
	const noGsv = tr('Your receiver is sending positions but no satellite list (GSV sentences). Signal levels and the sky view need GSV; some receivers can turn it on in their own app or settings.');
	const waiting = tr('Waiting for satellite data. The receiver must send GSV sentences; some send them only once it has a fix.');
	const lastKnown = tr('Last known: no satellite data for over {satsStaleSecs} s', { satsStaleSecs: V.SATS_STALE_SECS });
	const placed = sm.sats.some((s) => V.skyXY(s) !== null);
	setText($('skymsg'), sm.mode === 'nogsv' ? noGsv : !placed ? tr('No satellite positions yet (elevation and azimuth come from GSV).') : sm.stale ? lastKnown : '');
	setText($('sigmsg'), sm.mode === 'nogsv' ? noGsv : sm.mode === 'waiting' ? waiting : sm.stale ? lastKnown : '');
	$('sats').classList.toggle('old', sm.stale);
	renderSky(sm);
	renderBars(sm);
	$('sigbox').hidden = !list;
	if (list) {
		renderSummaryRow(sm);
		setText($('barnote'), sm.banded
			? tr('Under each bar: satellite number, band, then C/N0; one bar per band the receiver reports. Filled: used in the fix. Outline: tracked, not used.')
			: tr('Under each bar: satellite number, then C/N0. Filled: used in the fix. Outline: tracked, not used.'));
		renderTable(sm);
	}
	renderUsed(sm);
	const on = pref('sky_compass', false) === true;
	const b = $('skycompass');
	b.setAttribute('aria-pressed', String(on));
	const t = on ? tr('Turned with the phone: tap for north up') : tr('North up: tap to turn with the phone');
	b.setAttribute('aria-label', t);
	b.title = t;
	setText(b, on ? tr('Turned with the phone') : tr('North up'));
	holdCompass();
}

function staticWords() {
	setText($('hpos'), tr('Position'));
	setText($('posshare'), tr('Share position'));
	setText($('poscopy'), tr('Copy position'));
	setText($('hsky'), tr('Sky view'));
	setText($('hbars'), tr('Signal levels'));
	setText($('hsattable'), tr('Satellite table'));
	$('glancesec').setAttribute('aria-label', tr('At a glance'));
}

function render() {
	staticWords();
	renderGlance();
	renderPosition();
	renderSats();
}

// ---- the phone's compass (lib/compass.dart CompassHold: held only while the option is on and the section is shown)

/** Hold or let go of the compass: held only while the Sky view is laid out (its own boxes: not under another page,
 *  FR2-O1, nor hidden with the connected sections when the session ends, final 2 F4) and the app is in front.
 *  main-connect.js calls it whenever it shows or hides the connected sections. */
export function holdCompass() {
	const want = pref('sky_compass', false) === true && $('sats').getClientRects().length > 0 && !document.hidden;
	if (want && !compassOff)
		compassOff = listen('compass', (e) => compassIn.push(e));
	if (!want && compassOff) {
		compassOff();
		compassOff = null;
		C.shown = null;
	}
}

async function compassSet(on) {
	try {
		await setPref('sky_compass', on);
	} catch {
		notice(tr('The setting could not be saved.'));
	}
}

async function askDecl(lat, lon, alt, signal) {
	C.declS.asking = true;
	C.declS.at = Date.now();
	try {
		const d = await call('compass_declination', { lat, lon, alt: Number.isFinite(alt) ? alt : 0 }, { signal });
		C.decl = typeof d === 'number' && Number.isFinite(d) ? d : null;
	} catch (e) {
		if (isAbort(e))
			throw e; // else magnetic north, and the note says so
	} finally {
		C.declS.asking = false;
	}
}

/** The one reader of the compass channel: the newest reading is shown, the declination asked when due. */
async function compassRun(signal) {
	for (;;) {
		if ((await compassIn.ready({ ms: 60000, signal })) === TIMEOUT)
			continue;
		let e = null;
		while (compassIn.size)
			e = compassIn.take();
		const r = compassEventOf(e);
		if (r === null || !compassOff)
			continue;
		C.shown = compassStep(C.shown, r, C.decl);
		renderSky(V.satsModel(view));
		const p = view && view.params ? view.params : {};
		if (declDue(C.declS, p.lat, p.lon, Date.now()))
			await askDecl(p.lat, p.lon, p.ANY_alt, signal);
		signal.throwIfAborted();
	}
}

onShell('view', (o) => {
	if (o && o.view && typeof o.view === 'object' && o.view.view_v === 1) {
		view = o.view;
		render();
	}
});
onLang(() => render());
watchPrefs((k) => {
	if (LOOK_KEYS.has(k))
		render();
});
document.addEventListener('visibilitychange', () => holdCompass());
// nav.js shows a page on a hash change and then says so: the sky is covered or back (a hashchange listener of this
// module runs before nav.js's, which is imported later, and saw the old layout)
window.addEventListener('pageshown', () => holdCompass());
$('posshare').addEventListener('click', () => void sharePosition());
$('poscopy').addEventListener('click', () => void copyPosition());
$('skycompass').addEventListener('click', () => void compassSet(pref('sky_compass', false) !== true));
render();
void compassRun(life.signal);
