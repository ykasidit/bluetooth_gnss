// The main screen's recording line (batray_merge phase 4; lib/recording_view.dart RecordingCard, setRecording,
// pauseRecording): what is being written and the buttons to change it. State from the engine events' logfile_* keys,
// else the session's word (session_info every 2 s: a link that is back has no position yet, R5-A5). One loop per
// mounted card; the event listener only updates the kept keys and sets a Flag.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { setIcon, setLabel } from './icons.js';
import { callOr, listen } from './bridge.js';
import { tr } from './lang.js';
import { pref, setPref } from './prefs.js';
import { REC_OFF, REC_ON, REC_PAUSED, cardRecState, recAnyType, recDetail, recEventStep, recSessionStep, recGateText, recOpenFiles, recTitle, recTypes, sessionRecOf } from './recording-logic.js';
import { Flag, select, sleep } from './sync.js';
import { button, el, notice, syncChildren } from './ui.js';

const POLL_MS = 2000;

/** Shown when recording is switched on with every file type off. */
export const recNothingText = () => tr('Every file type is off in Settings > Recording: nothing would be saved. Switch on at least one.');

/** Record on / off through the service (setRecording). keep: the card's event keys. Returns whether it is on.
 *  @param {boolean} on @param {Record<string, any>} keep */
export async function setRecording(on, keep) {
	const types = recTypes((k) => pref(k, null));
	if (on && !recAnyType(types)) {
		notice(recNothingText()); // recording on would write no file
		return false;
	}
	await setPref('log_bt_rx', on);
	const ok = (await callOr('rx_log_set', { on, types }, false)) === true;
	if (!on)
		for (const k of Object.keys(keep))
			keep[k] = null; // the next fix says the same
	if (on && !ok)
		notice(tr('Could not start recording. See Report a problem in the menu.'));
	return on && ok;
}

/** Pause or resume (rec_pause); true when the service took it. @param {boolean} on */
export async function pauseRecording(on) {
	return (await callOr('rec_pause', { on }, false)) === true;
}

/** The card's nodes, built once (final 2 F2: a press on Pause / Stop held over a recorded row still clicks). The
 *  buttons read the state they act on when tapped. */
function cardParts(root, st, ctx) {
	const dot = el('span', { class: 'recdot', 'aria-hidden': 'true' });
	const title = el('span', { class: 'rectitle' });
	const detail = el('div', { class: 'recdetail' });
	const gate = el('div', { class: 'dim recgate', hidden: true });
	const record = button('', () => ctx.act('record'), { main: true, id: 'rec_record', icon: 'fiber_manual_record' });
	const pause = button('', () => ctx.act(st.shown === REC_ON ? 'pause' : 'resume'), { id: 'rec_pause', icon: 'pause' });
	const stop = button('', () => ctx.act('stop'), { id: 'rec_stop', icon: 'stop' });
	const files = button('', () => ctx.open(), { id: 'rec_files', icon: 'folder_open' });
	const acts = el('div', { class: 'brow recacts' });
	root.replaceChildren(el('h2', null, dot, ' ', title), detail, gate, acts);
	return { dot, title, detail, gate, record, pause, stop, files, acts };
}

function setText(n, t) {
	if (n instanceof HTMLButtonElement) {
		setLabel(n, t);
		return;
	}
	if (n.textContent !== t)
		n.textContent = t;
}

function paint(root, st, ctx) {
	const s = cardRecState(st.keep.logfile_location, st.keep.logfile_paused, st.session, st.keep.logfile_files);
	const open = recOpenFiles(st.keep.logfile_files, st.keep.logfile_files_n_bytes);
	const gate = s !== REC_OFF ? recGateText(tr, st.keep.rec_gated, st.keep.rec_gate_why) : null;
	if (!st.parts)
		st.parts = cardParts(root, st, ctx);
	const P = st.parts;
	st.shown = s;
	const dotCls = 'recdot ' + s;
	if (P.dot.className !== dotCls)
		P.dot.className = dotCls;
	setText(P.title, s === REC_ON ? tr('Recording|state') : tr(recTitle(s)));
	setText(P.detail, recDetail(tr, s, st.keep.logfile_location_n_bytes, st.keep.logfile_rx_n_bytes, open));
	setText(P.gate, gate || '');
	P.gate.hidden = !gate;
	setText(P.record, tr('Record'));
	setText(P.pause, s === REC_ON ? tr('Pause') : tr('Resume'));
	setIcon(P.pause, s === REC_ON ? 'pause' : 'play_arrow');
	setText(P.stop, tr('Stop'));
	setText(P.files, tr('Recorded files'));
	syncChildren(P.acts, s === REC_OFF ? [P.record, P.files] : [P.pause, P.stop, P.files]);
	return s;
}

/** A button of the card: the change through the service, then the loop paints. */
async function cardAct(st, a) {
	if (a === 'record' || a === 'stop') {
		const on = await setRecording(a === 'record', st.keep);
		if (!on)
			st.session = REC_OFF;
	} else if (await pauseRecording(a === 'pause')) {
		st.keep.logfile_paused = a === 'pause';
		if (st.session !== REC_OFF)
			st.session = a === 'pause' ? REC_PAUSED : REC_ON;
	}
	st.changed.set(true);
}

async function cardRun(root, st, ctx, signal) {
	for (;;) {
		const info = await callOr('session_info', null, null, { signal });
		st.session = sessionRecOf(info);
		if (signal.aborted)
			return;
		recSessionStep(st.keep, info);
		paint(root, st, ctx);
		await select(signal, { ev: (s) => st.changed.wait(true, { signal: s }), tick: (s) => sleep(POLL_MS, s) });
		st.changed.set(false);
	}
}

/** The recording card in el, live until signal aborts. go: open a page (the frame's ctx.go); without it the address
 *  changes. @param {HTMLElement} root @param {AbortSignal} signal @param {{ go?: (page: string) => void }} [opts] */
export async function mountRecordingCard(root, signal, opts = {}) {
	const st = { keep: {}, session: REC_OFF, changed: new Flag(false), parts: null, shown: REC_OFF };
	root.classList.add('card', 'reccard');
	const off = listen('engine', (ev) => {
		if (recEventStep(st.keep, ev))
			st.changed.set(true);
	});
	signal.addEventListener('abort', off, { once: true });
	const ctx = {
		open: () => {
			if (opts.go)
				opts.go('recorded');
			else
				location.hash = '#/recorded';
		},
		act: (a) => cardAct(st, a),
	};
	try {
		await cardRun(root, st, ctx, signal);
	} catch (e) {
		if (!signal.aborted)
			throw e;
	}
}
