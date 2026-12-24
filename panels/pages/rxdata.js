// Live data (docs/live_data_spec.md; "Receiver data" until 2026-12-24): every line from the receiver, the corrections and
// what the app sent, live, with its search, Pause and what each line changed (live-view.js), and under it the box to send
// the receiver a command and the switch that saves its data to a file. The lines live in memory only: nothing here writes
// a line, a command or a file name to the trace. The u-blox card is on the main screen (ublox-card.js).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { icon } from '../icons.js';
import { call, callOr, isViewer, listen } from '../bridge.js';
import { tr } from '../lang.js';
import { pref, watchPrefs } from '../prefs.js';
import { isAbort, sleep } from '../sync.js';
import { chev, dialog, el, notice, switchRow } from '../ui.js';
import * as L from '../rx-data-logic.js';
import { linesText } from '../live-data-logic.js';
import { liveView } from '../live-view.js';
import { dlog, rxSend } from '../rx-tap.js';
import { clearShareTmp } from '../track-files.js';
import { copyText } from '../clip.js';

const KEYS = ['logfile_rx', 'logfile_rx_n_bytes', 'logfile_paused'];
const PICK_MS = 600000; // the system file picker waits for the person
const SHARE_MS = 600000; // the share sheet waits for the person
const SHARE_PART = 2000; // lines written at once
const COPY_MAX = 2000; // lines Copy takes (the newest); Share takes them all, as a file

let styled = false;
function style() {
	if (styled)
		return;
	styled = true;
	document.head.append(el('style', null, `
.rx .tools { display: flex; flex-wrap: wrap; gap: 8px; margin: 6px 0; }
.rx button:disabled { opacity: 0.5; }
.rx input.f { width: 100%; box-sizing: border-box; min-height: 44px; background: var(--bg); color: var(--fg); border: 1px solid var(--free);
	border-radius: 12px; padding: 0 8px; font: 14px monospace; }
.rx .mono { font-family: monospace; font-size: 13px; overflow-wrap: anywhere; }
.rx .chk { display: flex; align-items: center; gap: 10px; min-height: 48px; }
.rx .chk input { width: 24px; height: 24px; }
.rx .prel { white-space: pre-line; }
`));
}

export const page = {
	id: 'rxdata',
	title: 'Live data',
	menu: 20,
	icon: 'terminal',
	top: true, // stands with the main screen's sections, under Receiver details (owner, 2026-12-24)
	async mount(root, { signal, params }) {
		style();
		root.classList.add('rx');
		const st = {
			connected: false, writable: false,
			mode: 'text', nmeaCs: true, crlf: true, ubxCs: false, sendOpen: false, sendingFile: false, stopFile: false, sendNote: '',
			p: {}, logDir: '',
		};
		const view = liveView({ signal, seq: Number(params?.line) || 0, onState: (s) => {
			if (st.connected === s.connected && st.writable === s.writable)
				return;
			st.connected = s.connected;
			st.writable = s.writable;
			renderSave();
			renderSendState();
		} });

		// ---- the elements (made once; renders update them) ----
		const saveEl = el('p', { class: 'dim', id: 'rx_save' });
		const sendToggle = el('button', { type: 'button', id: 'rx_send_open', 'aria-expanded': 'false', 'aria-controls': 'rx_sendbox' }, icon('send'), el('span', { class: 'bl' }, tr('Send to the receiver')), chev());
		const sendBox = el('div', { id: 'rx_sendbox', class: 'unfold', hidden: true });

		// ---- renders ----

		function renderSave() {
			saveEl.textContent = L.saveText({ save: pref('log_bt_rx', false) === true, connected: st.connected, name: st.p.logfile_rx, bytes: st.p.logfile_rx_n_bytes,
				paused: st.p.logfile_paused, dir: st.logDir }, tr);
		}

		function built() {
			const inp = /** @type {HTMLInputElement} */ (sendBox.querySelector('#rx_input'));
			const s = inp ? inp.value : '';
			return st.mode === 'hex' ? L.rxHexBytes(s, st.ubxCs, tr) : L.rxTextBytes(s, { checksum: st.nmeaCs, crlf: st.crlf }, tr);
		}

		function renderSendState() {
			if (sendBox.hidden)
				return;
			const can = st.connected && st.writable && !st.sendingFile;
			const why = sendBox.querySelector('#rx_send_why');
			why.textContent = !st.connected ? tr('Connect the receiver to send to it.') : !st.writable ? tr('This connection only reads: the app does not write to a Bluetooth LE receiver.') : '';
			why.hidden = !why.textContent;
			for (const id of ['#rx_send', '#rx_send_file'])
				/** @type {HTMLButtonElement} */ (sendBox.querySelector(id)).disabled = !can;
			/** @type {HTMLElement} */ (sendBox.querySelector('#rx_stop')).hidden = !st.sendingFile;
			const inp = /** @type {HTMLInputElement} */ (sendBox.querySelector('#rx_input'));
			const b = built();
			const pv = sendBox.querySelector('#rx_preview');
			pv.textContent = inp.value.trim() === '' ? '' : b.bytes ? tr('Sends: {bytes}', { bytes: L.rxPreview(b.bytes) }) : b.error;
			const note = sendBox.querySelector('#rx_note');
			note.textContent = st.sendNote;
		}

		function renderSendBox() {
			sendToggle.setAttribute('aria-expanded', String(st.sendOpen));
			sendBox.hidden = !st.sendOpen;
			if (!st.sendOpen)
				return;
			const old = /** @type {HTMLInputElement} */ (sendBox.querySelector('#rx_input'));
			const value = old ? old.value : '';
			const inp = /** @type {HTMLInputElement} */ (el('input', { class: 'f', id: 'rx_input', type: 'text', autocomplete: 'off', spellcheck: 'false',
				placeholder: st.mode === 'hex' ? 'B5 62 0A 04 00 00' : '$PUBX,00' }));
			inp.value = value;
			inp.addEventListener('input', () => renderSendState());
			inp.addEventListener('keydown', (e) => {
				if (e.key === 'Enter')
					void send();
			});
			const seg = (m, label) => el('button', { type: 'button', 'aria-pressed': String(st.mode === m), 'data-mode': m, onclick: () => {
				st.mode = m;
				renderSendBox();
			} }, label);
			const check = (id, label, sub, on, set) => {
				const box = /** @type {HTMLInputElement} */ (el('input', { type: 'checkbox', id }));
				box.checked = on;
				box.addEventListener('change', () => {
					set(box.checked);
					renderSendState();
				});
				return el('label', { class: 'chk', for: id }, box, el('span', null, el('div', null, label), sub ? el('div', { class: 'dim' }, sub) : null));
			};
			const opts = st.mode === 'text'
				? [check('rx_cs', tr('Add NMEA checksum (*hh)'), null, st.nmeaCs, (v) => {
					st.nmeaCs = v;
				}), check('rx_crlf', tr('End with CR LF'), null, st.crlf, (v) => {
					st.crlf = v;
				})]
				: [check('rx_ubxcs', tr('Add u-blox checksum'), tr('Type B5 62, class, id, length and payload'), st.ubxCs, (v) => {
					st.ubxCs = v;
				})];
			sendBox.replaceChildren(
				el('p', { class: 'dim', id: 'rx_send_why' }),
				el('div', { class: 'tools', role: 'group' }, seg('text', tr('Text')), seg('hex', tr('Hex'))),
				el('label', { class: 'dim', for: 'rx_input' }, st.mode === 'hex' ? tr('Bytes in hex') : tr('Line to send')), inp,
				...opts,
				el('p', { class: 'dim mono', id: 'rx_preview' }),
				el('div', { class: 'tools' },
					el('button', { type: 'button', class: 'main', id: 'rx_send', onclick: () => void send() }, tr('Send')),
					el('button', { type: 'button', id: 'rx_send_file', onclick: () => void sendFile() }, tr('Send a file')),
					el('button', { type: 'button', id: 'rx_stop', hidden: true, onclick: () => {
						st.stopFile = true;
					} }, tr('Stop'))),
				el('p', { class: 'dim prel', id: 'rx_note', role: 'status' }));
			renderSendState();
		}

		// ---- actions ----

		async function send() {
			if (!(st.connected && st.writable && !st.sendingFile))
				return;
			const b = built();
			if (!b.bytes) {
				st.sendNote = b.error;
				renderSendState();
				return;
			}
			const s = await rxSend(b.bytes, st.mode, signal);
			if (signal.aborted)
				return;
			st.sendNote = L.rxSendStatusText(s, b.bytes.length, tr);
			renderSendState();
		}

		async function sendFile() {
			if (st.sendingFile)
				return;
			const r = await callOr('rx_pick_file', null, null, { ms: PICK_MS, signal });
			if (signal.aborted || !r || typeof r !== 'object')
				return; // cancelled
			if (typeof r.error === 'string') {
				st.sendNote = r.error === 'too_big' ? tr('Not sent: the file is larger than 64 KB.') : tr('Not sent: the file could not be read.');
				renderSendState();
				return;
			}
			const data = L.pickedBytes(r);
			const name = typeof r.name === 'string' ? r.name : '';
			if (!data) {
				st.sendNote = tr('Not sent: the file could not be read.');
				renderSendState();
				return;
			}
			const plan = L.rxPlanFile(data, tr);
			if (!plan.plan) {
				st.sendNote = tr('Not sent: {error}', { error: plan.error });
				renderSendState();
				return;
			}
			const ok = await dialog(name ? tr('Send {name}?', { name }) : tr('Send this file?'),
				[el('p', { class: 'prel' }, tr('To the receiver: {what}.\n\nCommands change how the receiver works, and some are kept in it after a restart. Send only a file you know.', { what: plan.plan.what }))],
				[[false, tr('Cancel')], [true, tr('Send'), { main: true }]], { signal });
			if (ok !== true || signal.aborted)
				return;
			const parts = plan.plan.parts;
			st.sendingFile = true;
			st.stopFile = false;
			st.sendNote = tr('Sending 0 of {parts}...', { parts: parts.length });
			renderSendState();
			let done = 0, s = 'sent';
			try {
				for (const part of parts) {
					if (st.stopFile) {
						s = 'stopped';
						break;
					}
					s = await rxSend(part, 'file', signal);
					if (s !== 'sent')
						break;
					done++;
					st.sendNote = tr('Sending {d} of {parts}...', { d: done, parts: parts.length });
					renderSendState();
					if (done < parts.length)
						await sleep(L.RX_SEND_GAP_MS, signal);
				}
			} catch (e) {
				if (!isAbort(e))
					throw e;
				s = 'stopped';
			} finally {
				st.sendingFile = false;
			}
			dlog(L.rxFileLogText(s, done, parts.length, plan.plan.bytes)); // one line for the whole file: kind and sizes only
			if (signal.aborted)
				return;
			st.sendNote = L.rxFileOutcomeText(s, done, parts.length, plan.plan.bytes, tr);
			renderSendState();
		}

		async function copy() {
			const v = view.shown().slice(-COPY_MAX);
			let ok;
			try {
				ok = v.length > 0 && await copyText(linesText(v, tr), signal);
			} catch (e) {
				if (isAbort(e))
					return;
				ok = false;
			}
			if (signal.aborted)
				return;
			notice(ok ? tr('Copied {visible} lines', { visible: v.length }) : tr('Could not copy.'));
		}

		async function share() {
			const lines = view.shown();
			if (!lines.length)
				return;
			const ok = await dialog(tr('Share {lines} lines?', { lines: lines.length }), [el('p', null, tr('They hold positions: where the receiver is and has been.'))],
				[[false, tr('Cancel')], [true, tr('Share'), { main: true }]], { signal });
			if (ok !== true || signal.aborted)
				return;
			const name = L.rxShareName(new Date());
			try {
				await clearShareTmp(); // the last share's file; this one stays for the app the person picks
				for (let i = 0; i < lines.length; i += SHARE_PART)
					await call('file_write', { dir: 'share_tmp', name, b64: L.b64Of(new TextEncoder().encode(linesText(lines.slice(i, i + SHARE_PART), tr))), append: i > 0 }, { signal });
				await call('share_file', { dir: 'share_tmp', name, mime: 'text/plain', subject: tr('Receiver data ({lines} lines)', { lines: lines.length }) }, { ms: SHARE_MS, signal });
			} catch (e) {
				if (isAbort(e))
					return;
				dlog(`live data: could not share the lines: ${e && e.code ? e.code : 'failed'}`); // the code only: a message can carry a path
				notice(tr('Could not share the lines. Copy them instead.'));
				void clearShareTmp(); // not handed to an app
			}
		}

		async function setSave(on) {
			renderSave();
			if (!st.connected)
				return; // the setting applies at the next connect
			const ok = await callOr('rx_log_set', { on, types: L.recTypes((k) => pref(k, null)) }, null, { signal });
			if (signal.aborted)
				return;
			if (on && ok !== true)
				notice(tr('Could not start saving. See Report a problem in the menu.'));
		}

		// ---- the page ----

		sendToggle.addEventListener('click', () => {
			st.sendOpen = !st.sendOpen;
			renderSendBox();
		});
		view.root.querySelector('.tools')?.append(el('button', { type: 'button', class: 'iconbtn', id: 'rx_copy', title: tr('Copy the shown lines'), onclick: () => void copy() }, icon('content_copy'), el('span', { class: 'bl' }, tr('Copy the shown lines'))));
		root.append(view.root);
		if (!isViewer())
			root.append(el('section', { class: 'card' },
				el('p', { class: 'dim' }, tr('This list holds about the last 10 minutes of a 10 Hz receiver, positions included. It is never part of the report you send with Report a problem.')), el('p', { class: 'dim' }, tr('The raw data of the last 24 hours is kept apart from it: Settings > Recording.')),
				el('div', { class: 'tools' }, el('button', { type: 'button', id: 'rx_share', onclick: () => void share() }, icon('share'), tr('Share the shown lines')),
					el('button', { type: 'button', id: 'rx_clear', onclick: () => void view.clear() }, icon('delete'), tr('Clear'))),
				switchRow('log_bt_rx', tr('Save to a file'), tr('The same log as Settings > Save a log of positions and receiver data'), { onChange: (v) => setSave(v) }),
				saveEl,
				sendToggle, sendBox));

		const offEngine = listen('engine', (ev) => {
			st.p = L.paramsStep(st.p, ev, KEYS);
			renderSave();
		});
		const offPrefs = watchPrefs((k) => {
			if (k === 'log_bt_rx')
				renderSave();
		});
		signal.addEventListener('abort', () => {
			offEngine();
			offPrefs();
		}, { once: true });
		renderSave();
		void view.run();
		const dir = await callOr('get_log_dir', null, '', { signal });
		if (signal.aborted)
			return;
		st.logDir = typeof dir === 'string' ? dir : '';
		renderSave();
	},
};
