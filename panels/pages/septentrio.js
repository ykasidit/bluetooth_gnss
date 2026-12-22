// Septentrio receiver (lib/septentrio_view.dart, WP17, experimental feature "septentrio"): command presets, each
// shown as its exact text before Send, sent as kind "septentrio" (the service refuses it while the feature is off),
// the receiver's reply read from the Receiver data tap. In the menu only while its experimental switch is on
// (visible()). The typed base position lives in this page's fields only; the trace gets command names and results.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { tr } from '../lang.js';
import { pref, watchPrefs } from '../prefs.js';
import { isAbort } from '../sync.js';
import { brief, card, dialog, el, keepFocus, lead } from '../ui.js';
import { expAllowed } from '../experimental-logic.js';
import { dlog, tapIoFor } from '../rx-tap.js';
import { numField, ubxStyle } from '../ublox-card.js';
import { septRun } from '../ublox-run.js';
import * as S from '../septentrio-logic.js';

const get = (k) => pref(k, null);

async function confirmSept(plan, signal) {
	const body = [el('p', null, tr('Text sent to the receiver:')), ...plan.cmds.map((c) => el('div', { class: 'bytes' }, c.text)), el('p', null, plan.detail)];
	return (await dialog(tr('{title}?', { title: plan.title }), body, [[false, tr('Cancel')], [true, tr('Send'), { main: true }]], { signal })) === true;
}

export const page = {
	id: 'septentrio',
	title: 'Septentrio receiver',
	menu: 22,
	icon: 'tune',
	/** In the menu only while the experimental switch is on (lib/home.dart). */
	visible: () => expAllowed('septentrio', get),
	async mount(root, { signal }) {
		ubxStyle();
		const st = { port: 'COM1', interval: 'sec1', busy: false, result: '' };
		const f = {
			lat: numField(() => tr('Latitude'), 'deg', '', 'sept_lat'),
			lon: numField(() => tr('Longitude'), 'deg', '', 'sept_lon'),
			h: numField(() => tr('Height above the ellipsoid'), 'm', '', 'sept_h'),
		};
		const resultEl = el('div', { id: 'sept_result', class: 'card', role: 'status', hidden: true, style: 'position: sticky; bottom: 0' });

		async function apply(plan) {
			if (st.busy)
				return;
			if (!plan) {
				st.result = tr('Check the numbers: one is empty or out of range.');
				renderResult();
				return;
			}
			const ok = await confirmSept(plan, signal);
			if (!ok || signal.aborted)
				return;
			st.busy = true;
			st.result = tr("{title}: sent, waiting for the receiver's answer...", { title: plan.title });
			renderPage();
			try {
				const o = await septRun(plan, tapIoFor('septentrio'), { signal });
				dlog(S.septLogText(plan, o.result, o.sent));
				st.result = S.septOutcomeText(plan.title, o.result, { sendStatus: o.sendStatus, reason: o.reason }, tr);
			} catch (e) {
				if (isAbort(e))
					return;
				st.result = tr('Not sent.');
			} finally {
				st.busy = false;
			}
			if (signal.aborted)
				return;
			renderPage();
		}

		const choice = (key, value, opts, label, onChange, disabled) => {
			const s = /** @type {HTMLSelectElement} */ (el('select', { class: 'f', id: key, 'data-key': key, 'aria-label': label, disabled }));
			for (const [v, l] of opts) {
				const o = el('option', { value: v }, l);
				if (v === value)
					o.selected = true;
				s.append(o);
			}
			s.addEventListener('change', () => onChange(s.value));
			return s;
		};

		function renderResult() {
			resultEl.hidden = !st.result;
			resultEl.textContent = st.result;
		}

		// the typed fields move into the new card: only inside keepFocus, which looks at the focus first
		function buildPage() {
			const on = expAllowed('septentrio', get);
			const off = !on || st.busy;
			const btn = (label, plan, key) => el('button', { type: 'button', 'data-key': key, disabled: off, onclick: () => void apply(plan()) }, label);
			const section = (title, sub, ...buttons) => [el('h3', null, title), sub ? el('p', { class: 'dim' }, sub) : null, el('div', { class: 'btns' }, ...buttons)];
			const c = card('',
				lead(brief('Septentrio setup commands. Not yet tested by the developer on a real receiver.', "Setup commands for a Septentrio receiver. Not yet tested by the developer on a real Septentrio receiver. The commands are the ones Septentrio's own open-source driver sends and a published base setup guide prints; each is shown before it is sent."), tr('Septentrio receiver')),
				on ? null : el('p', { id: 'exp_septentrio_off' }, tr('Experimental, turned off. Turn it on in Settings > Experimental features.')),
				el('h3', null, el('label', { for: 'sept_port' }, tr('Receiver port for output and corrections'))),
				choice('sept_port', st.port, S.SEPT_PORTS.map((p) => [p, p]), tr('Receiver port for output and corrections'), (v) => {
					st.port = v;
				}, off),
				el('p', { class: 'dim' }, tr('The connector of the receiver the phone is linked to (a Bluetooth module is usually on a COM port).')),
				...section(tr('Rover'), '', btn(tr('Rover mode'), () => S.septPlanRover(tr), 'sept_rover')),
				...section(tr('NMEA output'), '',
					choice('sept_interval', st.interval, S.SEPT_INTERVALS.map((i) => [i, S.septIntervalText(i, tr)]), tr('NMEA output'), (v) => {
						st.interval = v;
					}, off),
					btn(tr('Send NMEA output'), () => S.septPlanNmea(st.port, st.interval, tr), 'sept_nmea')),
				...section(tr('Corrections input'), tr("For RTK with the app's NTRIP client."), btn(tr('Take RTCM corrections'), () => S.septPlanCorrectionsIn(st.port, tr), 'sept_corr')),
				...section(tr('Base'), tr('A base sends RTCM corrections for rovers.'),
					btn(tr('Base, own position'), () => S.septPlanBaseSurvey(tr), 'sept_base_auto'),
					btn(tr('RTCM output'), () => S.septPlanRtcmOut(st.port, tr), 'sept_rtcm')),
				el('h3', null, tr('Fixed base position (typed here, sent only to the receiver, not saved by the app)')),
				f.lat.node(), f.lon.node(), f.h.node(),
				el('div', { class: 'btns' }, btn(tr('Base, fixed position'), () => {
					const p = S.septPosOf(f.lat.inp.value, f.lon.inp.value, f.h.inp.value);
					return p ? S.septPlanBaseFixed(p, tr) : null;
				}, 'sept_base_fixed')),
				...section(tr('Keep after restart'), '', btn(tr('Save the configuration'), () => S.septPlanSave(tr), 'sept_save')));
			c.classList.add('ubx');
			root.replaceChildren(c, resultEl);
		}

		function renderPage() {
			keepFocus(root, buildPage);
			renderResult();
		}

		const offPrefs = watchPrefs((k) => {
			if (k.startsWith('exp_'))
				renderPage();
		});
		signal.addEventListener('abort', () => offPrefs(), { once: true });
		renderPage();
	},
};
