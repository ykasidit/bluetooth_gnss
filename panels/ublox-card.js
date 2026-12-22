// The "u-blox receiver" card (lib/ublox_card.dart + lib/ublox_base_view.dart): shown only when the receiver answered
// MON-VER. Output rate, GST / GSV / GSA / PUBX on or off, save to flash, a u-center configuration file, and the base
// station section (experimental "ublox_base"). Every write is shown as its exact bytes and confirmed first, goes out
// through rx_send (kind "ublox" / "ublox_file" / "ublox_base": the service refuses each while its feature is off) and
// waits for the receiver's ACK read from the Receiver data tap. The trace gets message names, sizes and results only;
// a typed base position lives in this card's fields only.
// Mount: mountUbloxCard(host, signal) - the host element gets the card (empty while no MON-VER answered); the card
// follows the engine events and the experimental switches until the signal aborts.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { callOr, listen } from './bridge.js';
import { tr } from './lang.js';
import { pref, watchPrefs } from './prefs.js';
import { isAbort } from './sync.js';
import { chev, iconCard, dialog, el, keepFocus } from './ui.js';
import { onView } from './view-feed.js';
import { paramsStep, rxSendStatusText } from './rx-data-logic.js';
import { expAllowed } from './experimental-logic.js';
import { dlog, tapIoFor } from './rx-tap.js';
import { ubxReadbackRun, ubxRun, ubxSvinRun } from './ublox-run.js';
import * as U from './ublox-logic.js';

const KEYS = ['rx_model', 'rx_fw', 'rx_hw', 'rx_protver', 'rx_rate_hz'];
const PICK_MS = 600000; // the system file picker waits for the person

let styled = false;
/** The styles of the u-blox card and the Septentrio page (classes defined here). */
export function ubxStyle() {
	if (styled)
		return;
	styled = true;
	document.head.append(el('style', null, `
.ubx h3 { font-size: 15px; margin: 10px 0 2px; }
.ubx .ro { display: flex; flex-wrap: wrap; gap: 4px 10px; padding: 2px 0; }
.ubx .ro .k { color: var(--dim); }
.ubx .ro .v { font-variant-numeric: tabular-nums; overflow-wrap: anywhere; }
.ubx .btns { display: flex; flex-wrap: wrap; gap: 8px; margin: 4px 0; }
.ubx button:disabled { opacity: 0.5; }
.ubx .res { margin-top: 6px; }
.ubx label.f { display: block; color: var(--dim); font-size: 13px; margin-top: 6px; }
.ubx input.f, .ubx select.f { width: 100%; max-width: min(320px, 100%); box-sizing: border-box; min-height: 48px; background: var(--bg); color: var(--fg);
	border: 1px solid var(--free); border-radius: 6px; padding: 0 8px; font: inherit; }
.bytes { font-family: monospace; font-size: 12px; overflow-wrap: anywhere; margin: 2px 0; user-select: text; }
.prel { white-space: pre-line; }
`));
}

const ro = (k, v) => el('div', { class: 'ro' }, el('span', { class: 'k' }, k), el('span', { class: 'v' }, v));
const txt = (v) => (typeof v === 'string' && v !== '' ? v : null);
const get = (k) => pref(k, null);

/** The confirmation of a write: its exact bytes first, then what it does. */
export async function confirmPlan(plan, signal) {
	const body = [el('p', null, tr('Bytes sent to the receiver:')), ...plan.cmds.map((c) => el('div', { class: 'bytes' }, `${c.name}: ${U.ubxHex(c.bytes)}`))];
	if (plan.detail)
		body.push(el('p', null, plan.detail));
	return (await dialog(tr('{title}?', { title: plan.title }), body, [[false, tr('Cancel')], [true, tr('Send'), { main: true }]], { signal })) === true;
}

/** A number field (made once, so a redraw keeps what was typed; the label is worked out at each redraw). */
export function numField(label, unit, value, key) {
	const id = `nf_${key}`;
	const inp = /** @type {HTMLInputElement} */ (el('input', { class: 'f', id, type: 'text', inputmode: 'decimal', autocomplete: 'off', spellcheck: 'false', 'data-key': key }));
	inp.value = value;
	return { inp, node: () => el('div', null, el('label', { class: 'f', for: id }, `${label()} (${unit})`), inp) };
}

/** @param {HTMLElement} host @param {AbortSignal} signal */
export function mountUbloxCard(host, signal) {
	ubxStyle();
	const st = { v: {}, busy: false, port: null, source: null, result: '', baseResult: '', readback: [] };
	const f = {
		dur: numField(() => tr('Minimum time'), 's', '300', 'svin_dur'),
		acc: numField(() => tr('Accuracy limit'), 'm', '2.0', 'svin_acc'),
		lat: numField(() => tr('Latitude'), 'deg', '', 'fix_lat'),
		lon: numField(() => tr('Longitude'), 'deg', '', 'fix_lon'),
		h: numField(() => tr('Height above the ellipsoid'), 'm', '', 'fix_h'),
		facc: numField(() => tr('Accuracy of this position'), 'm', '0.05', 'fix_acc'),
	};
	let shape = '';
	let rateEl = null;

	const portOf = () => st.port || U.ubxDefaultPort(st.source || pref('source', 'bt'));

	async function sessionSource() {
		const s = await callOr('session_info', null, null, { signal });
		if (signal.aborted)
			return;
		st.source = s && typeof s.source === 'string' && s.source ? s.source : null;
		renderCard();
	}

	async function run(plan, kind, base) {
		const set = (s) => {
			if (base)
				st.baseResult = s;
			else
				st.result = s;
		};
		if (st.busy)
			return;
		if (!plan) {
			set(tr('Check the numbers: one is empty or out of range.'));
			renderCard(true);
			return;
		}
		if (!expAllowed(base ? 'ublox_base' : 'ublox', get))
			return; // writes are experimental: the buttons are not offered while it is off
		const ok = await confirmPlan(plan, signal);
		if (!ok || signal.aborted)
			return;
		st.busy = true;
		set(tr("{title}: sent, waiting for the receiver's answer...", { title: plan.title }));
		renderCard(true);
		try {
			const o = await ubxRun(plan, tapIoFor(kind), { signal });
			dlog(U.ubxLogText(plan, o));
			set(U.ubxOutcomeText(plan.title, o, tr));
		} catch (e) {
			if (isAbort(e))
				return;
			set(tr('Not sent.'));
		} finally {
			st.busy = false;
		}
		if (signal.aborted)
			return;
		renderCard(true);
	}

	async function sendFile() {
		if (st.busy || !expAllowed('ublox', get))
			return;
		const r = await callOr('pick_settings_file', { what: 'ublox' }, null, { ms: PICK_MS, signal });
		if (signal.aborted || !r || typeof r !== 'object')
			return; // cancelled
		if (typeof r.text !== 'string') {
			dlog(`u-blox config file: not read (${typeof r.error === 'string' ? r.error : '?'})`);
			st.result = r.error === 'too_big' ? tr('Configuration file not read: larger than 1 MB.') : tr('Configuration file not read.');
			renderCard(true);
			return;
		}
		const read = U.ubxFileRead(r.text, tr);
		if (!read.ok) {
			dlog(`u-blox config file: refused, ${read.problems.length + read.moreProblems} problems`);
			st.result = tr('Configuration file not sent: it has problems.');
			renderCard(true);
			const probs = [el('p', null, tr('Nothing was sent. Fix these lines, or use another file:')), ...read.problems.map((p) => el('p', { class: 'ubx_file_problem' }, p))];
			if (read.moreProblems > 0)
				probs.push(el('p', null, tr('... and {n} more.', { n: read.moreProblems })));
			await dialog(tr('Configuration file not sent'), probs, [[true, tr('OK'), { main: true }]], { signal });
			return;
		}
		const model = txt(st.v.rx_fw);
		const fileBody = [el('p', { class: 'prel' }, [
			tr('Each message is sent after the receiver accepted the one before it (ACK). The first refusal (NAK) or missing answer stops the file; the messages before it stay in the receiver.'),
			tr('File made with: {v}', { v: read.madeFor ?? tr('not stated') }),
			tr('This receiver: {v}', { v: model ?? tr('not reported') }),
			tr('Bytes sent to the receiver:'),
		].join('\n'))];
		for (const m of read.msgs)
			fileBody.push(el('div', { class: 'fmsg' }, el('h3', null, tr('Line {line}: {name}', { line: m.line, name: m.name })),
				el('div', { class: 'bytes' }, `${m.cmd.name}: ${U.ubxHex(m.cmd.bytes)}`), m.note ? el('div', { class: 'dim' }, m.note) : null));
		const ok = await dialog(tr('Send {n} messages from the file?', { n: read.msgs.length }), fileBody, [[false, tr('Cancel')], [true, tr('Send'), { main: true }]], { signal });
		if (ok !== true || signal.aborted)
			return;
		st.busy = true;
		st.result = tr('Configuration file: sending {n} messages...', { n: read.msgs.length });
		renderCard(true);
		try {
			const o = await ubxRun(U.ubxFilePlan(read, tr), tapIoFor('ublox_file'), { signal });
			dlog(U.ubxFileLogText(read, o));
			st.result = U.ubxFileOutcomeText(read, o, tr);
		} catch (e) {
			if (isAbort(e))
				return;
		} finally {
			st.busy = false;
		}
		if (signal.aborted)
			return;
		renderCard(true);
	}

	async function readBack(gen) {
		if (st.busy)
			return;
		st.busy = true;
		st.baseResult = tr('Reading the settings back...');
		renderCard(true);
		try {
			const [r, s] = await ubxReadbackRun(gen, portOf(), tapIoFor('ublox_base'), { signal });
			dlog(U.ubxReadbackLogText(U.ubxReadbackQueries(gen, portOf()).length, r));
			st.readback = U.ubxReadbackRows(r, tr);
			st.baseResult = s === 'sent' ? '' : rxSendStatusText(s, 0, tr);
		} catch (e) {
			if (isAbort(e))
				return;
		} finally {
			st.busy = false;
		}
		if (signal.aborted)
			return;
		renderCard(true);
	}

	async function svin() {
		if (st.busy)
			return;
		st.busy = true;
		renderCard(true);
		try {
			const [, text] = await ubxSvinRun(tapIoFor('ublox_base'), { signal }, tr);
			st.baseResult = text;
		} catch (e) {
			if (isAbort(e))
				return;
		} finally {
			st.busy = false;
		}
		if (signal.aborted)
			return;
		renderCard(true);
	}

	const btn = (label, fn, o = {}) => el('button', { type: 'button', disabled: st.busy || o.disabled, 'data-key': o.key, onclick: () => void fn() }, label);
	const btnRow = (...b) => el('div', { class: 'btns' }, ...b);
	const base = (p) => run(p, 'ublox_base', true);
	const fold = (key, title, kids) => el('details', { class: 'fold', 'data-fold': key }, el('summary', null, el('span', { class: 'grow' }, title), chev()), ...kids);

	function baseSection(gen) {
		const port = portOf();
		const out = [el('p', { class: 'dim' }, tr('Turns this receiver into a base that sends RTCM corrections. Not yet tested by the developer on a real u-blox receiver.'))];
		if (!expAllowed('ublox_base', get)) {
			out.push(el('p', { class: 'dim', id: 'exp_ublox_base_off' }, tr('Experimental, turned off. Turn it on in Settings > Experimental features.')));
			return out;
		}
		out.push(el('h3', null, tr('Survey-in')), f.dur.node(), f.acc.node(),
			btnRow(btn(tr('Start survey-in'), () => {
				// as Dart's int.tryParse / double.tryParse of the trimmed text
				const d = /^[+-]?[0-9]+$/.test(f.dur.inp.value.trim()) ? Number.parseInt(f.dur.inp.value.trim(), 10) : null;
				const a = U.fieldNum(f.acc.inp.value.trim());
				return base(d === null || a === null ? null : U.ubxPlanSurveyIn(gen, d, a, tr));
			}, { key: 'svin_start' }), btn(tr('Survey-in progress'), svin, { key: 'svin_progress' })),
			el('h3', null, tr('Fixed position')), el('p', { class: 'dim' }, tr('Typed here, sent only to the receiver, not saved by the app.')),
			f.lat.node(), f.lon.node(), f.h.node(), f.facc.node(),
			btnRow(btn(tr('Use the fixed position'), () => {
				const pos = U.ubxBasePosOf(f.lat.inp.value, f.lon.inp.value, f.h.inp.value, f.facc.inp.value);
				return base(pos ? U.ubxPlanFixed(gen, pos, tr) : null);
			}, { key: 'fix_send' }), btn(tr('Turn base mode off'), () => base(U.ubxPlanBaseOff(gen, tr)), { key: 'base_off' })),
			el('h3', null, tr('Output')), el('p', { class: 'dim' }, U.UBX_BASE_RTCM.map((m) => m.name).join(', ')),
			btnRow(btn(tr('RTCM output on'), () => base(U.ubxPlanRtcm(gen, true, port, tr)), { key: 'rtcm_on' }),
				btn(tr('RTCM output off'), () => base(U.ubxPlanRtcm(gen, false, port, tr)))),
			el('p', { class: 'dim' }, U.UBX_RAW_OUT.map((m) => m.name).join(', ')),
			btnRow(btn(tr('Raw data on'), () => base(U.ubxPlanRaw(gen, true, port, tr)), { key: 'raw_on' }),
				btn(tr('Raw data off'), () => base(U.ubxPlanRaw(gen, false, port, tr)))),
			btnRow(btn(tr('Read the settings back'), () => readBack(gen), { key: 'readback' })),
			...st.readback.map(([k, v]) => ro(k, v)));
		if (st.baseResult)
			out.push(el('p', { class: 'res', id: 'ubx_base_result', role: 'status' }, st.baseResult));
		return out;
	}

	function body(gen, writes) {
		const v = st.v;
		const model = txt(v.rx_model) ?? tr('model not reported');
		const pv = txt(v.rx_protver) === null ? tr('no protocol version reported') : tr('protocol {v}', { v: v.rx_protver });
		const kids = [ro(tr('Receiver'), `${model}, ${pv}`),
			ro(tr('Configured with'), gen === U.GEN_LEGACY ? 'CFG-RATE / CFG-MSG' : gen === U.GEN_VALSET ? 'CFG-VALSET' : '-')];
		rateEl = null;
		const set = [];
		if (!writes) {
			kids.push(el('p', { class: 'dim', id: 'exp_ublox_off' }, tr('Changing u-blox receiver settings is an experimental feature, turned off. Turn it on in Settings > Experimental features.')));
		} else if (gen === U.GEN_UNKNOWN) {
			kids.push(el('p', { class: 'dim' }, tr('The protocol version is not one the app knows, so it offers no settings for this receiver.')));
		} else {
			const port = portOf();
			const plan = (label, p) => btn(label, () => run(p, 'ublox', false), { disabled: !p });
			set.push(el('p', { class: 'dim' }, tr('Each change is shown with its exact bytes before it is sent. Changes last until the receiver is powered off unless you save them to its flash.')));
			if (gen === U.GEN_VALSET)
				set.push(el('h3', null, tr('Receiver port the phone is connected to')),
					el('p', { class: 'dim' }, tr('Generation 9 receivers set messages per port; the app cannot tell which one this link uses.')),
					el('div', { class: 'btns', role: 'group', 'aria-label': tr('Receiver port the phone is connected to') }, ...U.PORTS.map((p) =>
						el('button', { type: 'button', 'aria-pressed': String(p === port), disabled: st.busy, 'data-port': p, onclick: () => {
							st.port = p;
							renderCard(true);
						} }, U.PORT_LABELS[p]))));
			set.push(el('h3', null, tr('Output rate')), btnRow(...U.UBX_RATES_HZ.map((hz) => plan(`${hz} Hz`, U.ubxPlanRate(gen, hz, tr)))));
			rateEl = el('span', { class: 'v' }, '');
			set.push(el('div', { class: 'ro' }, el('span', { class: 'k' }, tr('Measured rate')), rateEl));
			for (const m of U.ubxMsgs(tr))
				set.push(el('h3', null, m.name), el('p', { class: 'dim' }, m.id === 'pubx' ? tr('{what}. The app also asks for it at each connection (CFG-MSG).', { what: m.what }) : m.what),
					el('div', { class: 'btns', 'data-msg': m.id }, plan(tr('On'), U.ubxPlanMsg(gen, m.id, true, port, tr)), plan(tr('Off'), U.ubxPlanMsg(gen, m.id, false, port, tr))));
			set.push(el('h3', null, tr('Keep after power off')), el('p', { class: 'dim' }, tr("Writes the receiver's current configuration to its flash.")),
				btnRow(plan(tr('Save to flash'), U.ubxPlanSave(gen, tr))),
				el('h3', null, tr('Configuration file')),
				el('p', { class: 'dim' }, tr('A u-center configuration file (Tools > GNSS Configuration): every message is shown with its bytes, then sent one at a time.')),
				btnRow(btn(tr('Send a u-center file'), sendFile, { key: 'ubx_file_send' })));
			kids.push(fold('set', tr('Receiver settings'), set));
		}
		if (gen !== U.GEN_UNKNOWN)
			kids.push(fold('base', tr('Base station'), baseSection(gen)));
		if (st.result)
			kids.push(el('p', { class: 'res', id: 'ubx_result', role: 'status' }, st.result));
		return kids;
	}

	function renderRate() {
		if (!rateEl)
			return;
		const hz = st.v.rx_rate_hz;
		rateEl.textContent = typeof hz === 'number' && Number.isFinite(hz) ? `${hz.toFixed(1)} Hz` : '- Hz';
	}

	/** Builds the card again when what it shows changed (force: a result or the busy state changed). */
	function renderCard(force = false) {
		const v = st.v;
		const visible = U.ubxCardVisible(v);
		const gen = U.ubxGenOf(v.rx_protver);
		const writes = expAllowed('ublox', get);
		const key = JSON.stringify([visible, gen, v.rx_model, v.rx_protver, writes, expAllowed('ublox_base', get), portOf(), document.documentElement.lang]);
		if (force || key !== shape) {
			shape = key;
			const opened = [...host.querySelectorAll('details[open]')].map((d) => /** @type {HTMLElement} */ (d).dataset.fold);
			keepFocus(host, () => {
				host.replaceChildren(...(visible ? [iconCard('tune', tr('u-blox receiver'), ...body(gen, writes))] : []));
				for (const d of host.querySelectorAll('details'))
					d.open = opened.includes(d.dataset.fold); // what the person opened stays open
			});
			if (host.firstElementChild)
				host.firstElementChild.classList.add('ubx');
			seeResult('#ubx_base_result', st.baseResult);
			seeResult('#ubx_result', st.result);
		}
		renderRate();
	}

	/** A new answer is brought into view: the card is longer than the screen and the finger is on a button above. */
	const told = /** @type {Record<string, string>} */ ({});
	function seeResult(id, text) {
		const e = host.querySelector(id);
		if (e && text !== told[id])
			e.scrollIntoView({ block: 'center' });
		told[id] = text;
	}

	const offEngine = listen('engine', (ev) => {
		const was = U.ubxCardVisible(st.v);
		st.v = paramsStep(st.v, ev, KEYS);
		if (!was && U.ubxCardVisible(st.v))
			void sessionSource();
		renderCard();
	});
	const offView = onView((v, link) => {
		if (link === 'idle' && Object.keys(st.v).length > 0) {
			st.v = {}; // the next session may be another receiver
			renderCard();
		}
	});
	const offPrefs = watchPrefs((k) => {
		if (k.startsWith('exp_') || k === 'source')
			renderCard();
	});
	signal.addEventListener('abort', () => {
		offEngine();
		offPrefs();
		offView();
		host.replaceChildren();
	}, { once: true });
	renderCard(true);
}
