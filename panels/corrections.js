// The main screen's Corrections section and the status block's corrections line (batray_merge phase 4, WP-P1b; the
// port of lib/corrections_view.dart and CorrectionsSection in lib/connect_screen_connected.dart). The values come from
// the service's ntrip_status, is_ntrip_connected and get_ntrip_cb_count, asked every 2 s as the Dart 2 s check does,
// and from the view state's params and satellites (the receiver's age of corrections, station, fix, position). Also
// the app-wide import question for a corrections link another app opened us with (a scanned QR code:
// take_ntrip_import), started once when this module loads in the app. Decisions: ntrip-logic.js, rtk-logic.js.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { callOr, inApp, on } from './bridge.js';
import { icon } from './icons.js';
import { lang, tr, trFrom } from './lang.js';
import { every } from './sync.js';
import { prefsLoaded } from './prefs.js';
import { correctionsLinkRows, correctionsRows, radioLabel, radioSession, rtcmTypeLines, sectionHead, statusLineOf } from './ntrip-logic.js';
import { fixIndex, fixQualityOf, floatSeconds, floatSinceStep, receiverCorrRows, rtkHints, rtkInputsOf, streamExtras, streamSystemLine,
	streamSystems } from './rtk-logic.js';
import { confirmImport, get } from './ntrip-shell.js';
import { button, el, syncChildren } from './ui.js';

export const POLL_MS = 2000; // the Dart screen's 2 s check

const isMap = (v) => !!v && typeof v === 'object' && !Array.isArray(v);

/** One label / value row. */
const rd = (label, value, o = {}) => el('div', { class: 'rd' + (o.dim ? ' old' : ''), 'data-row': o.id || null },
	el('span', { class: 'l' }, label), el('span', { class: 'v' }, value + (o.unit ? ' ' + o.unit : '')));

/** Corrections are off here and in this connection, and nothing came: there is nothing to show but that. */
const offCard = (s, st, differ) => get('disable_ntrip') === true && !differ && !st.connected && st.packets === 0 && !(typeof s.reason === 'string' && s.reason !== '') && !radioSession(s);

/** The section's nodes for one poll. @param {{ status: Record<string, any>, connected: boolean, packets: number,
 *  params: Record<string, any>, sats: any[], live: boolean, floatS: number|null, fix: number }} st */
export function correctionsNodes(st) {
	const L = lang();
	const s = st.status;
	const head = sectionHead(get, s, st.connected, st.packets, L, radioLabel(get, L));
	const off = offCard(s, st, head.differ);
	const out = [el('div', { class: 'hic' }, icon('cell_tower'), el('h2', { class: 'grow' }, tr('Corrections (NTRIP)')),
		button(off ? tr('Set up') : tr('Settings'), () => {
			location.hash = radioSession(s) ? '#/settings' : '#/ntrip';
		}, { id: 'corrsetup' }))];
	out.push(rd(head.rows[0][0], head.rows[0][1], { id: 'state' }));
	if (off) // switched off: one line, no rows of "-"
		return out;
	if (head.differ)
		out.push(el('p', { class: 'warn', id: 'corrections_settings_differ' }, tr("The corrections settings differ from this connection's. They apply from the next connection.")));
	for (const [l, v] of head.rows.slice(1))
		out.push(rd(l, v));
	if (!st.connected && typeof s.reason === 'string' && s.reason !== '')
		out.push(rd(tr('Why'), trFrom(s.reason), { id: 'why' }));
	for (const [l, v] of [...correctionsRows(s, st.connected, L), ...correctionsLinkRows(s, st.connected, L)])
		if (st.connected || v !== '-') // a stream that is down has no rows of "-"
			out.push(rd(l, v));
	const sys = streamSystems(s.systems);
	if (sys.length) {
		out.push(el('div', { class: 'rs sub' }, tr('Systems and bands in the stream')));
		for (const x of sys)
			out.push(el('div', { class: 'v line' }, streamSystemLine(x, L)));
		for (const [l, v] of streamExtras(s.types, sys.some((x) => x.name === 'GLONASS'), L))
			out.push(rd(l, v));
	}
	const types = rtcmTypeLines(s.types);
	if (types.length) {
		out.push(el('div', { class: 'rs sub' }, tr('RTCM messages received')));
		for (const t of types)
			out.push(el('div', { class: 'v line' }, t));
	}
	for (const [l, v, u] of receiverCorrRows(st.params, L))
		if (st.connected || v !== '-')
			out.push(rd(l, v, { unit: u, dim: !st.live }));
	const hints = rtkHints(rtkInputsOf(get, s, st), L);
	if (hints.length) {
		out.push(el('div', { class: 'rs sub' }, tr('RTK check')));
		for (const h of hints)
			out.push(el('div', { class: 'hint', 'data-hint': h.id }, el('div', { class: 'warn' }, h.cause), el('div', { class: 'rs' }, h.action)));
	}
	return out;
}

/** One poll of the section: ask, then draw. c = { box, line, signal, view, floatSince } (view: the newest view state, written
 *  by the view listener; floatSince: written here only). */
async function pollOnce(c) {
	const { signal } = c;
	const connected = (await callOr('is_ntrip_connected', null, false, { signal })) === true;
	const n = await callOr('get_ntrip_cb_count', null, 0, { signal });
	const st = await callOr('ntrip_status', null, {}, { signal });
	if (signal.aborted)
		return;
	const status = isMap(st) ? st : {};
	const v = c.view || {};
	const params = isMap(v.params) ? v.params : {};
	const sats = v.sats && Array.isArray(v.sats.list) ? v.sats.list : [];
	const live = !!(v.send && v.send.values_live === true);
	const fix = live ? fixIndex(fixQualityOf(params)) : -1;
	const now = Date.now(); // the float clock counts the person's minutes, as the Dart screen's DateTime.now()
	c.floatSince = floatSinceStep(c.floatSince, fix, now);
	const kids = correctionsNodes({ status, connected, packets: Number.isInteger(n) ? n : 0, params, sats, live,
		floatS: floatSeconds(c.floatSince, now), fix });
	// a row that says the same keeps its node (TalkBack's focus and a selection stay)
	const old = [...c.box.childNodes];
	syncChildren(c.box, kids.map((k, i) => (old[i] && old[i].isEqualNode(k) ? old[i] : k)));
	if (c.line) {
		const t = statusLineOf(get, status, connected, lang());
		c.line.hidden = t === null;
		c.line.textContent = t || '';
	}
}

/** Mount the Corrections section into box (and the status block's corrections line into opts.line, when given) until
 *  signal ends; polls every POLL_MS. @param {HTMLElement} box @param {AbortSignal} signal
 *  @param {{ line?: HTMLElement|null }} [opts] */
export async function mountCorrections(box, signal, opts = {}) {
	box.classList.add('corr');
	const c = { box, line: opts.line || null, signal, view: null, floatSince: null };
	const off = on('view', (o) => {
		if (o && isMap(o.view))
			c.view = o.view; // newest-wins slot
	});
	try {
		await every(POLL_MS, () => pollOnce(c), { signal, first: 0 });
	} catch {
		// the section's page ended (AbortError)
	} finally {
		off();
	}
}

export const IMPORT_POLL_MS = 2000;

/** The import question for a link another app opened us with (lib/ntrip_settings.dart NtripImportListener): asked
 *  every IMPORT_POLL_MS, one question at a time (this loop is the one asker); a link that came while one was asked is
 *  asked next. @param {AbortSignal} signal */
export async function watchNtripImport(signal) {
	try {
		await every(IMPORT_POLL_MS, () => askImport(signal), { signal, first: 0 });
	} catch {
		// the app's page ended
	}
}

async function askImport(signal) {
	if (!prefsLoaded())
		return; // the link stays with Java until the settings are read: storing it then could not work (final 2)
	const link = await callOr('take_ntrip_import', null, null, { signal });
	if (typeof link === 'string' && link !== '' && !signal.aborted)
		await confirmImport(link, { signal });
}

if (inApp())
	void watchNtripImport(new AbortController().signal); // the page's lifetime: the app's WebView
