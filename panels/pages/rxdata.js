// Receiver data (lib/rx_data_screen.dart): what the receiver sends, live, and a box to send it commands. The lines
// come from the Java tap (rx_tap_open / rx_tap_poll every 250 ms, single flight / rx_tap_close) and live in this
// page's memory only (the last 2000): nothing here writes a line, a command or a file name to the trace. Tap a UBX
// or RTCM line to see its decoded fields; Save = the receiver log (log_bt_rx + rx_log_set). The u-blox card is on
// the main screen (ublox-card.js), as in the Flutter screen.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { icon, setIcon, setLabel } from '../icons.js';
import { call, callOr, listen } from '../bridge.js';
import { tr } from '../lang.js';
import { pref, watchPrefs } from '../prefs.js';
import { isAbort, sleep } from '../sync.js';
import { chev, lead, dialog, el, notice, switchRow, syncChildren } from '../ui.js';
import * as L from '../rx-data-logic.js';
import { rxDecode } from '../rx-decode-logic.js';
import { dlog, rxSend, tapClose, tapOpen, tapPoll, tapReader } from '../rx-tap.js';
import { clearShareTmp } from '../track-files.js';
import { copyText } from '../clip.js';

const KEYS = ['logfile_rx', 'logfile_rx_n_bytes', 'logfile_paused'];
const PICK_MS = 600000; // the system file picker waits for the person
const SHARE_MS = 600000; // the share sheet waits for the person
const SCROLL_HOLD_PX = 24;

let styled = false;
function style() {
	if (styled)
		return;
	styled = true;
	document.head.append(el('style', null, `
.rx .tools { display: flex; flex-wrap: wrap; gap: 8px; margin: 6px 0; }
.rx .chips { display: flex; gap: 6px; overflow-x: auto; padding: 4px 0; }
.rx .chips button { white-space: nowrap; font-variant-numeric: tabular-nums; flex: 0 0 auto; }
.rx button:disabled { opacity: 0.5; }
.rx .list { height: 55vh; min-height: 200px; overflow-y: auto; background: var(--bg); border: 1px solid var(--free); border-radius: 12px; margin: 8px; position: relative; }
.rx .ln { display: block; width: 100%; text-align: left; min-height: 0; padding: 1px 8px; margin: 0; border: 0; border-radius: 0; background: none;
	font: 12px/1.35 monospace; font-variant-numeric: tabular-nums; white-space: pre-wrap; overflow-wrap: anywhere; color: var(--fg); }
.rx button.ln { cursor: pointer; text-decoration: underline dotted var(--free); }
.rx .ln.bin { color: var(--dim); }
.rx .ln.dec { color: var(--ok); }
.rx .ln.bad { color: var(--warn); }
.rx .empty { color: var(--dim); text-align: center; padding: 24px 8px; }
.rx .follow { position: sticky; bottom: 8px; float: right; margin: 0 8px; }
.rx input.f { width: 100%; box-sizing: border-box; min-height: 44px; background: var(--bg); color: var(--fg); border: 1px solid var(--free);
	border-radius: 12px; padding: 0 8px; font: 14px monospace; }
.rx .mono { font-family: monospace; font-size: 13px; overflow-wrap: anywhere; }
.rx .chk { display: flex; align-items: center; gap: 10px; min-height: 48px; }
.rx .chk input { width: 24px; height: 24px; }
.rx .prel { white-space: pre-line; }
.rxdec .r { margin-bottom: 4px; white-space: pre-wrap; }
.rxdec .k { color: var(--dim); }
.rxdec .v { font-family: monospace; font-variant-numeric: tabular-nums; overflow-wrap: anywhere; }
`));
}

/** The decoded fields of a tapped frame line, in a dialog (shown only here, never logged: they hold positions). */
async function showFields(l, signal) {
	const d = rxDecode(l.kind, l.text, tr);
	const body = d ? [...d.rows.map(([k, v]) => el('div', { class: 'r' }, el('span', { class: 'k' }, `${k}  `), el('span', { class: 'v' }, v))),
		...d.notes.map((n) => el('p', { class: 'dim' }, n))] : [el('p', null, tr('These bytes are not a whole frame that can be decoded.'))];
	await dialog(d ? d.title : l.id, [el('div', { class: 'rxdec' }, ...body)], [[null, tr('Close'), { main: true }]], { signal });
}

export const page = {
	id: 'rxdata',
	title: 'Receiver data',
	menu: 20,
	icon: 'terminal',
	async mount(root, { signal }) {
		style();
		root.classList.add('rx');
		const st = {
			ring: L.ringOf(), stats: L.statsOf(), counts: [],
			connected: false, writable: false, droppedBytes: 0, droppedLines: 0,
			paused: false, scrolledUp: false, frozen: null, frozenTotal: 0, filter: new Set(),
			rev: 0, shownRev: -1,
			mode: 'text', nmeaCs: true, crlf: true, ubxCs: false, sendOpen: false, sendingFile: false, stopFile: false, sendNote: '',
			p: {}, logDir: '',
		};
		const t0 = performance.now(); // rates: a monotonic clock
		const now = () => performance.now() - t0;

		// ---- the elements (made once; renders update them) ----
		const statusEl = el('p', { class: 'dim', id: 'rx_status' });
		const pauseBtn = el('button', { type: 'button', id: 'rx_pause' }, icon('pause'), el('span', { class: 'bl' }));
		const chipsEl = el('div', { class: 'chips', role: 'group', 'aria-label': tr('Show only these (tap again to show all)') });
		const saveEl = el('p', { class: 'dim', id: 'rx_save' });
		const sendToggle = el('button', { type: 'button', id: 'rx_send_open', 'aria-expanded': 'false', 'aria-controls': 'rx_sendbox' }, icon('send'), el('span', { class: 'bl' }, tr('Send to the receiver')), chev());
		const sendBox = el('div', { id: 'rx_sendbox', class: 'unfold', hidden: true });
		const listEl = el('div', { class: 'list', id: 'rx_list', role: 'log', 'aria-label': tr('Receiver data') });
		const linesEl = el('div');
		const lineNodes = new WeakMap(); // line -> its node (lines are kept objects in the ring)
		const emptyEl = el('div', { class: 'empty' });
		const followBtn = el('button', { type: 'button', class: 'follow main', id: 'rx_follow', hidden: true });
		listEl.append(linesEl, followBtn);

		const source = () => st.frozen ?? st.ring.lines;
		const visible = () => L.rxFiltered(source(), st.filter);

		function hold(paused, scrolledUp) {
			const was = st.paused || st.scrolledUp;
			st.paused = paused;
			st.scrolledUp = scrolledUp;
			const held = st.paused || st.scrolledUp;
			if (held && !was) {
				st.frozen = [...st.ring.lines];
				st.frozenTotal = st.ring.total;
			} else if (!held && was) {
				st.frozen = null;
			}
			st.rev++;
			renderAll();
		}

		function follow() {
			listEl.scrollTop = listEl.scrollHeight;
			hold(false, false);
		}

		function take(p) {
			const t = now();
			if (p.lines.length) {
				L.ringAdd(st.ring, p.lines);
				L.statsAddAll(st.stats, p.lines, t);
				st.rev++;
			}
			st.counts = L.statsSnapshot(st.stats, t);
			st.connected = p.connected;
			st.writable = p.writable;
			st.droppedBytes += p.droppedBytes;
			st.droppedLines += p.droppedLines;
		}

		function clear() {
			L.ringClear(st.ring);
			L.statsClear(st.stats);
			st.frozen = st.paused || st.scrolledUp ? [] : null;
			st.frozenTotal = 0;
			st.counts = [];
			st.droppedBytes = 0;
			st.droppedLines = 0;
			st.rev++;
			renderAll();
		}

		// ---- renders ----

		function renderLines() {
			if (st.shownRev === st.rev)
				return;
			st.shownRev = st.rev;
			const v = visible();
			// a line keeps its node while it is shown (syncChildren): a tap on a decodable line spans the next poll
			const kids = v.map((l) => {
				let n = lineNodes.get(l);
				if (!n) {
					const text = `${L.rxTime(l.ts)}  ${L.rxViewText(l, tr)}`;
					const cls = l.kind === 'decoded' ? 'ln dec' : l.kind === 'nmea' && l.cs < 0 ? 'ln bad' : l.kind === 'nmea' || l.kind === 'text' ? 'ln' : 'ln bin';
					n = l.kind === 'ubx' || l.kind === 'rtcm'
						? el('button', { type: 'button', class: cls, onclick: () => void showFields(l, signal) }, text)
						: el('div', { class: cls }, text);
					lineNodes.set(l, n);
				}
				return n;
			});
			if (!v.length) {
				const t = st.ring.total === 0 ? tr('No data from the receiver yet.') : tr('No lines match the filter.');
				if (emptyEl.textContent !== t)
					emptyEl.textContent = t;
				kids.push(emptyEl);
			}
			syncChildren(linesEl, kids);
			const held = st.paused || st.scrolledUp;
			followBtn.hidden = !held;
			followBtn.textContent = tr('Show new lines ({frozenTotal})', { frozenTotal: st.ring.total - st.frozenTotal });
			if (!held)
				listEl.scrollTop = listEl.scrollHeight;
		}

		// one chip per sentence id, kept over the 250 ms poll (final 2 gate: a tap on a chip spans a poll); only its
		// text and pressed state are written
		const chipEls = new Map();
		function renderChips() {
			const kids = st.counts.map((c) => {
				let b = chipEls.get(c.id);
				if (!b) {
					b = el('button', { type: 'button', title: tr('Show only these (tap again to show all)'), onclick: () => {
						if (st.filter.has(c.id))
							st.filter.delete(c.id);
						else
							st.filter.add(c.id);
						st.rev++;
						renderAll();
					} });
					chipEls.set(c.id, b);
				}
				const t = L.chipText(c);
				if (b.textContent !== t)
					b.textContent = t;
				const pressed = String(st.filter.has(c.id));
				if (b.getAttribute('aria-pressed') !== pressed)
					b.setAttribute('aria-pressed', pressed);
				return b;
			});
			const ids = new Set(st.counts.map((c) => c.id));
			for (const k of [...chipEls.keys()])
				if (!ids.has(k))
					chipEls.delete(k);
			syncChildren(chipsEl, kids);
		}

		function renderStatus() {
			statusEl.textContent = L.statusLineText(st, tr);
			setLabel(pauseBtn, st.paused ? tr('Paused (tap to show new lines)') : tr('Pause'));
			setIcon(pauseBtn, st.paused ? 'play_arrow' : 'pause');
			pauseBtn.setAttribute('aria-pressed', String(st.paused));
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

		function renderAll() {
			if (signal.aborted)
				return;
			renderStatus();
			renderChips();
			renderLines();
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
			const v = visible();
			let ok;
			try {
				ok = await copyText(L.rxShareText(v, tr), signal);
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
			const lines = visible();
			if (!lines.length)
				return;
			const name = L.rxShareName(new Date());
			try {
				await clearShareTmp(); // the last share's file; this one stays for the app the person picks
				await call('file_write', { dir: 'share_tmp', name, b64: L.b64Of(new TextEncoder().encode(L.rxShareText(lines, tr))), append: false }, { signal });
				await call('share_file', { dir: 'share_tmp', name, mime: 'text/plain', subject: tr('Receiver data ({lines} lines)', { lines: lines.length }) }, { ms: SHARE_MS, signal });
			} catch (e) {
				if (isAbort(e))
					return;
				dlog(`receiver data: could not share the lines: ${e && e.code ? e.code : 'failed'}`); // the code only: a message can carry a path
				notice(tr('Could not share the lines. Copy them instead.'));
				void clearShareTmp(); // not handed to an app
			}
		}

		async function setSave(on) {
			renderStatus();
			if (!st.connected)
				return; // the setting applies at the next connect
			const ok = await callOr('rx_log_set', { on, types: L.recTypes((k) => pref(k, null)) }, null, { signal });
			if (signal.aborted)
				return;
			if (on && ok !== true)
				notice(tr('Could not start saving. See Report a problem in the menu.'));
		}

		// ---- the poll loop: one at a time, 250 ms after the previous answer ----

		async function pollRun() {
			const tap = tapReader();
			try {
				await tapOpen(tap, signal);
				for (;;) {
					const p = await tapPoll(tap, signal);
					if (signal.aborted)
						return;
					if (p)
						take(p);
					renderAll();
					await sleep(L.RX_POLL_MS, signal);
				}
			} catch (e) {
				if (!isAbort(e))
					throw e;
			} finally {
				void tapClose(tap);
			}
		}

		// ---- the page ----

		pauseBtn.addEventListener('click', () => (st.paused ? follow() : hold(true, st.scrolledUp)));
		followBtn.addEventListener('click', () => follow());
		sendToggle.addEventListener('click', () => {
			st.sendOpen = !st.sendOpen;
			renderSendBox();
		});
		listEl.addEventListener('scroll', () => {
			const up = listEl.scrollHeight - listEl.scrollTop - listEl.clientHeight > SCROLL_HOLD_PX;
			if (up !== st.scrolledUp)
				hold(st.paused, up);
		});
		root.append(
			el('section', { class: 'card' },
				lead(tr("What the receiver sends, as it arrives. Kept in this phone's memory only while this page is open (the last {rxLinesMax} lines); Save writes the receiver's data to a file.", { rxLinesMax: L.RX_LINES_MAX }), tr('Receiver data')),
				statusEl,
				el('div', { class: 'tools' }, pauseBtn,
					el('button', { type: 'button', class: 'iconbtn', id: 'rx_copy', title: tr('Copy the shown lines'), onclick: () => void copy() }, icon('content_copy'), el('span', { class: 'bl' }, tr('Copy the shown lines'))),
					el('button', { type: 'button', class: 'iconbtn', id: 'rx_share', title: tr('Share the shown lines as a text file'), onclick: () => void share() }, icon('share'), el('span', { class: 'bl' }, tr('Share the shown lines as a text file'))),
					el('button', { type: 'button', class: 'iconbtn', id: 'rx_clear', title: tr('Clear'), onclick: () => clear() }, icon('delete'), el('span', { class: 'bl' }, tr('Clear')))),
				chipsEl,
				switchRow('log_bt_rx', tr('Save to a file'), tr('The same log as Settings > Save a log of positions and receiver data'), { onChange: (v) => setSave(v) }),
				saveEl,
				sendToggle, sendBox),
			listEl);

		const offEngine = listen('engine', (ev) => {
			st.p = L.paramsStep(st.p, ev, KEYS);
			renderStatus();
		});
		const offPrefs = watchPrefs((k) => {
			if (k === 'log_bt_rx')
				renderStatus();
		});
		signal.addEventListener('abort', () => {
			offEngine();
			offPrefs();
		}, { once: true });
		renderAll();
		void pollRun();
		const dir = await callOr('get_log_dir', null, '', { signal });
		if (signal.aborted)
			return;
		st.logDir = typeof dir === 'string' ? dir : '';
		renderStatus();
	},
};
