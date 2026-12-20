// Share live (batray_merge phase 6): the warning and consent, Start / Stop, the link with Copy / Share / QR, the
// viewer count. Java does the sharing (share_sender.java: the phone's view state, end-to-end encrypted, to the relay
// at clearevo.com); this page only asks and shows. The consent is stored by Java, set only by the tick here.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { call, callOr } from '../bridge.js';
import { tr } from '../lang.js';
import { button, card, dialog, el, notice } from '../ui.js';
import { every, select, sleep } from '../sync.js';
import { CONSENT, NAME_MAX, POLL_MS, UNTICKED, WARNING, cleanName, consentOutcome, droppedText, shareModel, startRefusal, stateText } from '../share-logic.js';

const COPY_MS = 3000;

/** The warning with its tick; true only when the person ticked it and pressed Agree. */
async function askConsent(signal) {
	const tick = /** @type {HTMLInputElement} */ (el('input', { type: 'checkbox', id: 'share_tick' }));
	const body = [
		...WARNING.map((l) => el('p', null, tr(l))),
		el('label', { class: 'tickrow', for: 'share_tick' }, tick, ' ', tr(CONSENT)),
	];
	const v = await dialog(tr('Before you share'), body, [[false, tr('Cancel')], [true, tr('Agree and share'), { main: true }]], { signal });
	const o = consentOutcome(v, tick.checked);
	if (o === 'untick' && !signal.aborted)
		notice(tr(UNTICKED), 6000); // Agree without the tick does nothing: say why
	return o === 'agree';
}

/** The link as a QR code (vendor/qrcode.js, Kazuhiko Arase, MIT), black on white with its quiet zone. */
function drawQr(c, text) {
	const q = typeof qrcode === 'function' ? qrcode : null;
	if (typeof q !== 'function')
		return false;
	const qr = q(0, 'M');
	qr.addData(text, 'Byte');
	qr.make();
	const n = qr.getModuleCount(), scale = 6, quiet = 4, px = (n + quiet * 2) * scale;
	c.width = px;
	c.height = px;
	const g = c.getContext('2d');
	g.fillStyle = '#fff';
	g.fillRect(0, 0, px, px);
	g.fillStyle = '#000';
	for (let r = 0; r < n; r++)
		for (let col = 0; col < n; col++)
			if (qr.isDark(r, col))
				g.fillRect((col + quiet) * scale, (r + quiet) * scale, scale, scale);
	return true;
}

/** Copy to the clipboard, bounded (a platform promise that may never settle). */
async function copyText(text, signal) {
	const clip = navigator.clipboard;
	if (!clip || typeof clip.writeText !== 'function')
		return false;
	try {
		const r = await select(signal, { done: () => clip.writeText(text), late: (s) => sleep(COPY_MS, s) }); // the clipboard takes no signal: the sleep arm bounds it
		return r.key === 'done';
	} catch {
		return false; // refused (no focus, no permission)
	}
}

/** The page's one state object: its signal, the last share_status model and its elements. */
function shareState(signal) {
	return { signal, model: shareModel(null), qrFor: '', els: /** @type {Record<string, any>} */ ({}) };
}

function paint(S) {
	const m = S.model, e = S.els;
	const [t, a] = stateText(m);
	e.state.textContent = tr(t, a);
	const d = droppedText(m);
	e.dropped.hidden = d === null;
	e.dropped.textContent = d === null ? '' : tr(d[0], d[1]);
	e.start.hidden = !m.canStart;
	e.stop.hidden = !m.canStop;
	e.linkBox.hidden = m.link === '';
	e.link.textContent = m.link;
	e.withdraw.hidden = !m.consent;
	if (m.link && m.link !== S.qrFor) {
		e.qr.hidden = !drawQr(e.qr, m.link);
		S.qrFor = m.link;
	} else if (!m.link) {
		e.qr.hidden = true;
		S.qrFor = '';
	}
	if (document.activeElement !== e.name && m.name && e.name.value === '')
		e.name.value = m.name;
}

async function poll(S) {
	const st = await callOr('share_status', null, null, { signal: S.signal });
	if (S.signal.aborted)
		return;
	S.model = shareModel(st);
	paint(S);
}

async function doStart(S) {
	if (!S.model.consent) {
		if (!(await askConsent(S.signal)))
			return;
		await call('share_consent', { agree: true }, { signal: S.signal });
	}
	const v = await call('share_start', { name: cleanName(S.els.name.value) }, { signal: S.signal });
	const why = startRefusal(v);
	if (S.signal.aborted)
		return;
	if (why)
		notice(tr(why));
}

async function doCopy(S) {
	const ok = await copyText(S.model.link, S.signal);
	if (S.signal.aborted)
		return;
	notice(ok ? tr('Link copied') : tr('Could not copy - select the link and copy it'));
}

async function doSend(S) {
	try {
		await call('share_text', { text: S.model.link, subject: tr('Bluetooth GNSS live position') }, { signal: S.signal });
	} catch {
		if (!S.signal.aborted)
			notice(tr('Could not open the share sheet - copy the link instead'));
	}
}

/** One button's work; a call the phone refused is a notice, never an unhandled error; the state is asked again. */
async function act(S, what) {
	try {
		if (what === 'start')
			await doStart(S);
		else if (what === 'stop')
			await call('share_stop', null, { signal: S.signal });
		else if (what === 'copy')
			await doCopy(S);
		else if (what === 'send')
			await doSend(S);
		else if (what === 'withdraw')
			await call('share_consent', { agree: false }, { signal: S.signal });
		else if (what === 'forget') {
			await call('share_forget', null, { signal: S.signal });
			if (!S.signal.aborted)
				notice(tr('The next share gets a new link; the old one shows nothing new.'));
		}
		await poll(S);
	} catch {
		if (!S.signal.aborted)
			notice(tr('The phone did not answer - try again.'));
	}
}

export const page = {
	id: 'share',
	title: 'Share live',
	menu: 35,
	async mount(root, { signal }) {
		const S = shareState(signal);
		const e = S.els;
		e.state = el('p', { id: 'share_state', role: 'status' });
		e.dropped = el('p', { id: 'share_dropped', class: 'err', hidden: true });
		e.name = /** @type {HTMLInputElement} */ (el('input', { id: 'share_name', type: 'text', maxlength: String(NAME_MAX * 2), autocomplete: 'off' }));
		e.link = el('p', { id: 'share_link', class: 'linktext' });
		e.qr = /** @type {HTMLCanvasElement} */ (el('canvas', { id: 'share_qr', class: 'qr', 'aria-label': tr('QR code of the share link'), hidden: true }));
		e.start = button(tr('Start sharing'), () => act(S, 'start'), { main: true, id: 'share_start' });
		e.stop = button(tr('Stop sharing'), () => act(S, 'stop'), { id: 'share_stop' });
		e.withdraw = button(tr('Withdraw consent'), () => act(S, 'withdraw'), { id: 'share_withdraw' });
		e.linkBox = el('div', { id: 'share_linkbox', hidden: true },
			el('p', { class: 'dim' }, tr('Anyone with this link can see this phone live:')), e.link,
			el('div', { class: 'brow' }, button(tr('Copy link'), () => act(S, 'copy'), { id: 'share_copy' }),
				button(tr('Share link'), () => act(S, 'send'), { id: 'share_send' })), e.qr);
		root.append(card(tr('Share live'),
			el('p', null, tr('Show this screen, your position included, live to anyone you send a link.')),
			el('p', { class: 'dim' }, tr('End-to-end encrypted: the relay at clearevo.com passes it on but cannot read it.')),
			e.state, e.dropped,
			el('label', { for: 'share_name' }, tr('Name the viewers see')), e.name,
			el('div', { class: 'brow' }, e.start, e.stop),
			e.linkBox),
		card(tr('Before you share'), ...WARNING.map((l) => el('p', { class: 'dim' }, tr(l))),
			el('div', { class: 'brow' }, e.withdraw, button(tr('New link next time'), () => act(S, 'forget'), { id: 'share_forget' }))));
		paint(S);
		await every(POLL_MS, () => poll(S), { signal, first: 0, onError: () => {} });
	},
};
