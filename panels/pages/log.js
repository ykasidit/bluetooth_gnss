// Log ("Messages", lib/log_viewer.dart + lib/log_share.dart): the trace file's last 1 MB at open, then the lines
// appended to it (one poll loop, 500 ms), 10000 lines kept; search, matching lines only, follow / pause; Copy and
// Share a selection; Mark problem; Delete the log (the start header is kept for reports); Report: a GitHub issue
// link with the log's start header, the marked moment and its tail, or the whole trace gzipped through the share
// sheet. Decisions in log-logic.js.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { icon, setLabel } from '../icons.js';
import { call, callOr } from '../bridge.js';
import { clearShareTmp, noSpace, shareText } from '../track-files.js';
import { dlog, logError } from '../app-log.js';
import { tr } from '../lang.js';
import { Flag, every, isAbort, select, sleep } from '../sync.js';
import { button, closeTopDialog, confirmDialog, dialog, el, lead, notice } from '../ui.js';
import { copyText } from '../clip.js';
import {
	MAX_LINES, MARK_LINE, TRACE_NAME, firstReadStart, gzipLogName, gzipNeedMb, gzipEstimate, gzipRoomOk, headerAfterRead,
	ATTACH_MAX, highlightParts, issueUrl, lastHeaderBefore, lineMatches, nextReadStart, shareFailText, splitRead, startHeader,
} from '../log-logic.js';

const READ_MAX = 1 << 20; // Java's file_read cap
const POLL_MS = 500;
const SHARE_DIR = 'share_tmp';
const WRITE_BATCH = 512 * 1024; // gzip output bytes per file_write
const STEP_MS = 30000; // one compression step that takes longer has stalled
const FAIL_MS = 10000; // a failure stays on screen this long

export const logPurpose = () => ({ short: tr("The app's steps. Kept on this phone and sent only when you tap Report."), more: tr('When something goes wrong, tap Mark problem, then Report.') });
export const logPrivacyNote = () => tr('The log holds no positions, passwords or Bluetooth addresses. It names your phone model and your receiver.');

/** @param {string} b64 */
function fromB64(b64) {
	if (typeof b64 !== 'string' || b64 === '')
		return new Uint8Array(0);
	const s = atob(b64);
	const b = new Uint8Array(s.length);
	for (let i = 0; i < s.length; i++)
		b[i] = s.charCodeAt(i);
	return b;
}

/** @param {Uint8Array} b */
function toB64(b) {
	let s = '';
	for (let i = 0; i < b.length; i += 8192)
		s += String.fromCharCode(...b.subarray(i, i + 8192));
	return btoa(s);
}

const utf8 = (b) => new TextDecoder('utf-8').decode(b);

/** "version+build", "?" when unknown (Dart appVersion). @param {AbortSignal} [signal] */
export async function appVersion(signal) {
	const i = await callOr('app_info', null, null, { signal });
	return i && typeof i.version === 'string' ? `${i.version}+${i.build}` : '?';
}

/** The trace's length now (0 when there is none yet). @param {AbortSignal} signal */
async function traceLength(signal) {
	const list = await call('files_list', { dir: 'trace' }, { signal });
	const f = Array.isArray(list) ? list.find((x) => x && x.name === TRACE_NAME) : null;
	return f && typeof f.bytes === 'number' ? f.bytes : 0;
}

/** Bytes of the trace at offset (fewer at its end). @param {number} offset @param {number} len @param {AbortSignal} signal */
async function readTrace(offset, len, signal) {
	const a = await call('file_read', { dir: 'trace', name: TRACE_NAME, offset, len: Math.min(len, READ_MAX) }, { signal });
	return { bytes: fromB64(a && a.b64), total: a && typeof a.total === 'number' ? a.total : 0 };
}

/** One compression step (a write or a read of the stream), bounded and stopped with the job.
 *  @param {AbortSignal} signal @param {() => Promise<any>} step @param {Flag} dead */
async function streamStep(signal, step, dead) {
	const r = await select(signal, { v: () => step(), dead: (s) => dead.wait(true, { signal: s }), t: (s) => sleep(STEP_MS, s) });
	if (r.key !== 'v')
		throw Object.assign(new Error('gzip stalled'), { name: 'GzipStalled' });
	return r.value;
}

/** The gzip output into share_tmp/name, appended in batches. Never rejects: ends with { bytes } or { err }.
 *  @param {ReadableStreamDefaultReader<Uint8Array>} rd @param {string} name @param {AbortSignal} signal @param {Flag} dead */
async function drain(rd, name, signal, dead) {
	let first = true;
	let bytes = 0;
	let pend = [];
	let pendLen = 0;
	async function flush() {
		const all = new Uint8Array(pendLen);
		let o = 0;
		for (const p of pend) {
			all.set(p, o);
			o += p.length;
		}
		pend = [];
		pendLen = 0;
		await call('file_write', { dir: SHARE_DIR, name, b64: toB64(all), append: !first }, { signal });
		first = false;
		bytes += all.length;
	}
	try {
		for (;;) {
			const r = await streamStep(signal, () => rd.read(), new Flag(false));
			if (r.done)
				break;
			pend.push(r.value);
			pendLen += r.value.length;
			if (pendLen >= WRITE_BATCH)
				await flush();
		}
		if (pendLen || first)
			await flush();
		return { bytes };
	} catch (e) {
		return { err: e };
	} finally {
		dead.set(true);
	}
}

/** Gzips the first len bytes of the trace (the file as it was at the tap) into share_tmp/name. A short read fails.
 *  @param {number} len @param {string} name @param {AbortSignal} signal @param {(done: number) => void} onProgress */
async function gzipTrace(len, name, signal, onProgress) {
	const ac = new AbortController();
	const stop = () => ac.abort();
	signal.addEventListener('abort', stop, { once: true });
	const cs = new CompressionStream('gzip');
	const w = cs.writable.getWriter();
	const dead = new Flag(false);
	const out = drain(cs.readable.getReader(), name, ac.signal, dead);
	try {
		let done = 0;
		while (done < len) {
			const r = await readTrace(done, len - done, ac.signal);
			if (!r.bytes.length)
				throw Object.assign(new Error('short read'), { name: 'ShortRead' });
			await streamStep(ac.signal, () => w.write(r.bytes.subarray(0, Math.min(r.bytes.length, len - done))), dead);
			done += Math.min(r.bytes.length, len - done);
			onProgress(done);
		}
		await streamStep(ac.signal, () => w.close(), dead);
		const res = await select(ac.signal, { o: () => out, t: (s) => sleep(STEP_MS, s) });
		if (res.key !== 'o')
			throw Object.assign(new Error('gzip stalled'), { name: 'GzipStalled' });
		if (res.value.err)
			throw res.value.err;
		return res.value.bytes;
	} finally {
		ac.abort(); // the drain ends with the job
		signal.removeEventListener('abort', stop);
		await select(new AbortController().signal, { o: () => out, t: (x) => sleep(2000, x) }); // let its last write settle
	}
}

export const page = {
	id: 'log',
	title: 'Report a problem', // the app's log is in it: "Log" said nothing to most people (owner, 2026-12-23)
	menu: 85,
	icon: 'bug_report',
	async mount(root, { signal, params }) {
		const s = {
			lines: /** @type {string[]} */ ([]), pos: 0, midLine: false, carry: '', dec: new TextDecoder('utf-8'), gen: 0,
			header: /** @type {string[]} */ ([]), search: '', filterOnly: false, follow: true, packing: false,
		};
		void clearShareTmp(); // a share the app was killed in left its file

		const view = el('pre', { class: 'logview', tabindex: '0', 'aria-label': tr('App log') });
		const lineEl = (line) => el('span', null, ...highlightParts(line, s.search).map((p) => (p.hit ? el('mark', null, p.t) : p.t)), '\n');
		const renderAll = () => {
			view.replaceChildren(...s.lines.filter((l) => lineMatches(l, s.search, s.filterOnly)).map(lineEl));
			if (s.follow)
				view.scrollTop = view.scrollHeight;
		};
		const renderNew = (lines) => {
			if (!s.follow)
				return;
			for (const l of lines)
				if (lineMatches(l, s.search, s.filterOnly))
					view.append(lineEl(l));
			while (view.childNodes.length > MAX_LINES)
				view.firstChild.remove();
			view.scrollTop = view.scrollHeight;
		};

		// the selection, read when a button is pressed (a tap may clear it before the click)
		const selectedText = () => {
			const sel = window.getSelection();
			if (!sel || sel.isCollapsed || !view.contains(sel.anchorNode) || !view.contains(sel.focusNode))
				return '';
			return sel.toString();
		};
		let held = '';
		const keepSel = (b) => {
			b.addEventListener('pointerdown', () => {
				held = selectedText();
			});
			b.addEventListener('mousedown', (e) => e.preventDefault()); // keeps the selection
			return b;
		};
		const take = () => {
			const t = held || selectedText();
			held = '';
			return t;
		};
		async function copySel() {
			const t = take();
			if (!t)
				return;
			try {
				if (!(await copyText(t, signal)))
					throw Object.assign(new Error('refused'), { name: 'ClipboardRefused' });
				window.getSelection().removeAllRanges();
			} catch (e) {
				if (!isAbort(e))
					logError(`log: could not copy the selected lines: ${shareFailText(e)}`);
			}
		}
		async function shareSel() {
			const t = take();
			if (!t)
				return;
			try {
				await shareText(t, 'Bluetooth GNSS log lines', 'bluetooth_gnss_log_lines.txt', signal);
			} catch (e) {
				if (isAbort(e))
					return;
				logError(`log: could not share the selected lines: ${shareFailText(e)}`);
				notice(noSpace(e) ? tr('Not enough free space on this device.') : tr('Could not share.'), FAIL_MS);
			}
		}
		const copyBtn = keepSel(button(tr('Copy selection'), copySel, { disabled: true, id: 'logcopy', icon: 'content_copy', only: true }));
		const shareBtn = keepSel(button(tr('Share selection'), shareSel, { disabled: true, id: 'logshare', icon: 'share', only: true }));
		document.addEventListener('selectionchange', () => {
			const has = selectedText() !== '';
			copyBtn.disabled = !has;
			shareBtn.disabled = !has;
		}, { signal });

		const filterBtn = button('', () => {
			s.filterOnly = !s.filterOnly;
			renderFilter();
			renderAll();
		}, { id: 'logfilter', icon: 'filter_alt', only: true });
		const renderFilter = () => {
			setLabel(filterBtn, s.filterOnly ? tr('Showing matching lines only') : tr('Show matching lines only'));
			filterBtn.setAttribute('aria-pressed', String(s.filterOnly));
		};
		const followBtn = button('', () => {
			s.follow = !s.follow;
			renderFollow();
			if (s.follow)
				renderAll(); // the lines that came while paused
		}, { id: 'logfollow', icon: 'vertical_align_bottom', only: true });
		const renderFollow = () => {
			setLabel(followBtn, s.follow ? tr('Following new lines (tap to pause)') : tr('Paused (tap to follow new lines)'));
			followBtn.setAttribute('aria-pressed', String(s.follow));
		};
		renderFilter();
		renderFollow();
		const searchId = 'logsearch';
		const search = el('input', { id: searchId, type: 'search', 'aria-label': tr('Search'), placeholder: tr('Search'), autocomplete: 'off', spellcheck: 'false' });
		search.addEventListener('input', () => {
			s.search = search.value;
			renderAll();
		});

		const resetRead = () => {
			s.pos = 0;
			s.midLine = false;
			s.carry = '';
			s.dec = new TextDecoder('utf-8');
			s.gen++;
		};

		const mark = () => {
			dlog(MARK_LINE);
			notice(tr('Marked. Now tap Report to send the log.'));
		};

		async function clear() {
			const ok = await confirmDialog(tr('Delete the log?'), tr('The steps recorded so far are deleted from this phone. Send the log first if you want to report a problem.'), tr('Delete'), tr('Cancel'), { signal });
			if (!ok || signal.aborted)
				return;
			const ret = (await callOr('clear_trace_file', null, false, { signal })) === true;
			if (signal.aborted)
				return;
			notice(ret ? tr('Log deleted') : tr('Could not delete the log'));
			if (!ret)
				return;
			// the header the page held stays for reports (Java writes it back to the file too)
			const h = startHeader(s.lines);
			if (h.length)
				s.header = h;
			resetRead();
			s.lines = [];
			s.follow = true;
			renderFollow();
			renderAll();
		}

		/** The whole log packed, then through the share sheet, or (attach) into Downloads for a GitHub issue: its name there, ''
		 *  when that did not work (the issue goes without it, no notice), null when the person cancelled. */
		async function sendFile(version, attach = false) {
			if (s.packing)
				return null; // one at a time
			s.packing = true;
			let stage = 'size';
			const fail = (msg) => {
				if (!signal.aborted && !attach)
					notice(msg, FAIL_MS);
			};
			try {
				const len = await traceLength(signal);
				stage = 'space';
				const dir = await callOr('get_log_dir', null, '', { signal });
				const free = typeof dir === 'string' && dir !== '' ? await callOr('usable_bytes', { dir }, -1, { signal }) : -1;
				const freeB = typeof free === 'number' ? free : -1;
				if (!gzipRoomOk(freeB, len)) {
					dlog(`log: not enough free space to pack the log (${Math.floor(freeB / (1 << 20))} MB free, about ${Math.floor(gzipEstimate(len) / (1 << 20))} MB needed)`);
					fail(tr('Not enough free space on this phone to pack the log (about {len} MB needed). Free some space, or use Open a GitHub issue.', { len: gzipNeedMb(len) }));
					return '';
				}
				stage = 'pack';
				await clearShareTmp();
				const t = new Date();
				const name = gzipLogName(version, { y: t.getFullYear(), mo: t.getMonth() + 1, d: t.getDate(), h: t.getHours(), mi: t.getMinutes() });
				const mb = (n) => Math.floor(n / (1 << 20));
				const txt = el('p', { id: 'logpacktext' }, tr('Compressing the log: {d} of {len} MB', { d: 0, len: mb(len) }));
				const bar = /** @type {HTMLProgressElement} */ (el('progress', { max: String(Math.max(len, 1)), value: '0' }));
				const onProgress = (d) => {
					txt.textContent = tr('Compressing the log: {d} of {len} MB', { d: mb(d), len: mb(len) });
					bar.value = d;
				};
				const r = await select(signal, {
					pack: (x) => gzipTrace(len, name, x, onProgress),
					dlg: (x) => dialog(tr('Preparing the log file'), [txt, bar], [['cancel', tr('Cancel')]], { signal: x }),
				});
				if (r.key === 'dlg') {
					dlog('log: sending the log file cancelled');
					return null;
				}
				if (attach) {
					stage = 'save';
					const a = r.value <= ATTACH_MAX ? await call('save_download', { dir: SHARE_DIR, name, mime: 'application/gzip' }, { signal, ms: 60000 }) : null;
					const at = a && typeof a.name === 'string' ? a.name : '';
					dlog(`log: the full log ${at === '' ? 'could not be put' : 'is'} in Downloads`);
					return at;
				}
				stage = 'share';
				const sh = await call('share_file', {
					dir: SHARE_DIR, name, mime: 'application/gzip', subject: `Bluetooth GNSS ${version} log (gzip-compressed text)`,
					text: `Bluetooth GNSS ${version} log: the app's trace file, gzip-compressed text (.txt.gz, opens in any zip viewer). What happened: `,
				}, { signal, ms: 600000 });
				if (!sh || typeof sh !== 'object')
					throw Object.assign(new Error('no answer'), { name: 'ShareAnswer' });
				return '';
			} catch (e) {
				if (isAbort(e)) {
					dlog('log: sending the log file cancelled'); // the page was left
					return null;
				} else {
					logError(`log: could not send the log file at ${stage}: ${shareFailText(e)}`);
					stage = 'failed'; // not handed to an app: the file goes
					fail(noSpace(e) ? tr('Not enough free space on this device.') : tr('Could not send the log file. Try Open a GitHub issue, or copy lines from the log.'));
					return '';
				}
			} finally {
				s.packing = false;
				if (stage !== 'share')
					await clearShareTmp(); // packing cancelled, a failure; a shared file stays for the app the person picks
			}
		}

		async function report() {
			// one of two ways, the first the better one: its id, or null for Cancel
			async function ask(title, ways, notes) {
				let pick = null;
				await dialog(title, [...ways.map(([id, name, sub], i) => el('button', { type: 'button', class: i === 0 ? 'choice two best' : 'choice two', id: `report_${id}`, onclick: () => {
					pick = id;
					closeTopDialog();
				} }, el('div', { class: 'rt' }, name), el('div', { class: 'rs' }, sub))), ...notes.map((t) => el('p', { class: 'dim' }, t))], [[null, tr('Cancel')]], { signal });
				return signal.aborted ? null : pick;
			}
			const pick = await ask(tr('Report a problem'), [
				['github', tr('Open a GitHub issue'), tr('The best way: the developer and other users can see it and help. It is public and needs a GitHub account. You choose how much of the log goes with it, and see it before sending.')],
				['file', tr('Send the log file'), tr('The backup way: to Google Drive, email or any other app on this phone. The whole log, compressed (.txt.gz).')],
			], [logPrivacyNote()]);
			if (pick === null)
				return;
			dlog(`log: report via ${pick}`);
			const version = await appVersion(signal);
			if (signal.aborted)
				return;
			if (pick === 'github') {
				// the whole log goes public only on the person's own choice (owner, 2026-12-31)
				const much = await ask(tr('How much of the log?'), [
					['full', tr('The full log'), tr('Helps most. Everything the app did, with times, often over many days. By choosing it you agree that it becomes public.')],
					['end', tr('Only the end of the log'), tr('The last steps, in the text of the report. They become public too.')],
				], [tr('A GitHub issue is public: anyone can read it and open its files. Nothing is sent until you submit it.'), logPrivacyNote()]);
				if (much === null)
					return;
				dlog(`log: report with the ${much === 'full' ? 'full log' : 'end of the log'}`);
				const file = much === 'full' ? await sendFile(version, true) : '';
				if (signal.aborted || file === null)
					return;
				// GitHub takes no file from a link: the person attaches it there, told how before the browser covers this
				if (much === 'full' && file === '')
					notice(tr('The full log could not be saved in Downloads. The report has the end of the log.'), FAIL_MS);
				if (file !== '' && (await dialog(tr('Attach the full log'), [
					el('p', {}, tr('The full log is in Downloads now: {name}', { name: file })),
					el('p', {}, tr('GitHub opens next with your report filled in. There, tap Attach files (the paperclip) and choose this file.')),
				], [[null, tr('Cancel')], [true, tr('Open GitHub'), { main: true }]], { signal })) !== true)
					return;
				if (signal.aborted)
					return;
				let ok = false;
				try {
					ok = (await call('open_url', { url: issueUrl(version, s.lines, { header: s.header, crash: params.crash === '1', file }) }, { signal })) === true;
				} catch (e) {
					if (isAbort(e))
						return;
					logError(`log: could not open the issue link: ${shareFailText(e)}`);
				}
				if (!ok && !signal.aborted) {
					dlog('log: could not open the issue link (no app took it)');
					notice(tr('Could not open the browser. Use Send the log file instead.'), FAIL_MS);
				}
			} else {
				await sendFile(version);
			}
		}

		root.append(
			lead(logPurpose(), tr('App log')),
			el('div', { class: 'brow logacts' }, button(tr('Report'), report, { main: true, id: 'logreport', icon: 'send' }), button(tr('Mark problem'), mark, { id: 'logmark', icon: 'flag' }), button(tr('Delete the log'), clear, { id: 'logclear', icon: 'delete', only: true })),
			el('div', { class: 'bar1 logview_acts' }, el('div', { class: 'find' }, icon('search'), search), filterBtn, followBtn, copyBtn, shareBtn),
			view);

		// the reader: one loop, the page's signal ends it
		async function poll() {
			const gen = s.gen;
			const r = await readTrace(s.pos, READ_MAX, signal);
			if (signal.aborted || gen !== s.gen)
				return; // a Delete reset the reader meanwhile
			if (nextReadStart(r.total, s.pos) !== s.pos) {
				resetRead(); // the file was restarted at its cap: read it from its start
				return;
			}
			if (!r.bytes.length)
				return;
			s.pos += r.bytes.length;
			const sp = splitRead(s.carry, s.dec.decode(r.bytes, { stream: true }), s.midLine);
			s.carry = sp.carry;
			s.midLine = sp.midLine;
			const before = s.lines.length;
			s.lines.push(...sp.lines);
			s.header = headerAfterRead(s.lines, before, s.header);
			if (s.lines.length > MAX_LINES)
				s.lines.splice(0, s.lines.length - MAX_LINES); // once per poll
			renderNew(sp.lines);
		}
		async function readBytes(o, n) {
			return (await readTrace(o, n, signal)).bytes;
		}
		const readOnce = new Flag(false); // the tail is in: a report has something to carry
		async function run() {
			try {
				let len = 0;
				try {
					len = await traceLength(signal);
				} catch (e) {
					if (isAbort(e))
						throw e; // no trace yet: read from 0
				}
				s.pos = firstReadStart(len);
				s.midLine = s.pos > 0;
				const tailStart = s.pos;
				try {
					await poll();
				} catch (e) {
					if (isAbort(e))
						throw e;
				}
				readOnce.set(true);
				if (tailStart > 0 && !s.header.length) {
					// a long session: the start header is before the tail shown; the file holds every process since it
					// was last cut, so take the last header before the tail (L13), not the first
					try {
						s.header = await lastHeaderBefore(readBytes, utf8, tailStart);
					} catch (e) {
						if (isAbort(e))
							throw e;
					}
				}
				// the trace can be restarted or cleared under the page: the next poll reads again
				await every(POLL_MS, poll, { signal, onError: () => undefined });
			} catch (e) {
				if (!isAbort(e))
					logError(`log: the log reader stopped: ${shareFailText(e)}`);
			}
		}
		void run();
		if (params.crash === '1') { // from "The app crashed last time": straight to how to send it
			await readOnce.wait(true, { ms: 5000, signal }); // a log that cannot be read does not hold it up
			signal.throwIfAborted();
			await report();
		}
	},
};
