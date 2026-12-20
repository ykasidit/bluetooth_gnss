// The main screen's recording line (batray_merge phase 4; lib/recording_view.dart RecordingCard, setRecording,
// pauseRecording): what is being written and the buttons to change it. State from the engine events' logfile_* keys,
// else the session's word (session_info every 2 s: a link that is back has no position yet, R5-A5). One loop per
// mounted card; the event listener only updates the kept keys and sets a Flag.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { callOr, listen } from './bridge.js';
import { tr } from './lang.js';
import { pref, setPref } from './prefs.js';
import { REC_OFF, REC_ON, REC_PAUSED, cardRecState, recAnyType, recDetail, recEventStep, recGateText, recOpenFiles, recTitle, recTypes, sessionRecOf } from './recording-logic.js';
import { Flag, select, sleep } from './sync.js';
import { button, el, notice } from './ui.js';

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
		notice(tr('Could not start recording. See the Log page.'));
	return on && ok;
}

/** Pause or resume (rec_pause); true when the service took it. @param {boolean} on */
export async function pauseRecording(on) {
	return (await callOr('rec_pause', { on }, false)) === true;
}

function paint(root, st, ctx) {
	const s = cardRecState(st.keep.logfile_location, st.keep.logfile_paused, st.session, st.keep.logfile_files);
	const open = recOpenFiles(st.keep.logfile_files, st.keep.logfile_files_n_bytes);
	const gate = s !== REC_OFF ? recGateText(tr, st.keep.rec_gated, st.keep.rec_gate_why) : null;
	const acts = el('div', { class: 'brow recacts' });
	if (s === REC_OFF)
		acts.append(button(tr('Record'), () => ctx.act('record'), { main: true, id: 'rec_record' }));
	else {
		acts.append(button(s === REC_ON ? tr('Pause') : tr('Resume'), () => ctx.act(s === REC_ON ? 'pause' : 'resume'), { id: 'rec_pause' }));
		acts.append(button(tr('Stop'), () => ctx.act('stop'), { id: 'rec_stop' }));
	}
	acts.append(button(tr('Recorded files'), () => ctx.open(), { id: 'rec_files' }));
	root.replaceChildren(
		el('h2', null, el('span', { class: 'recdot ' + s, 'aria-hidden': 'true' }), ' ', el('span', { class: 'rectitle' }, tr(recTitle(s)))),
		el('div', { class: 'recdetail' }, recDetail(tr, s, st.keep.logfile_location_n_bytes, st.keep.logfile_rx_n_bytes, open)),
		gate ? el('div', { class: 'dim recgate' }, gate) : null,
		acts);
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
		paint(root, st, ctx);
		await select(signal, { ev: (s) => st.changed.wait(true, { signal: s }), tick: (s) => sleep(POLL_MS, s) });
		st.changed.set(false);
	}
}

/** The recording card in el, live until signal aborts. go: open a page (the frame's ctx.go); without it the address
 *  changes. @param {HTMLElement} root @param {AbortSignal} signal @param {{ go?: (page: string) => void }} [opts] */
export async function mountRecordingCard(root, signal, opts = {}) {
	const st = { keep: {}, session: REC_OFF, changed: new Flag(false) };
	root.classList.add('card', 'reccard');
	root.setAttribute('aria-live', 'polite');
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
