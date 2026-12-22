// Settings > Corrections (RTK / NTRIP) (batray_merge phase 4, WP-P1b; lib/ntrip_settings.dart and the corrections part
// of lib/settings_screen.dart): the switch, saved profiles (Change / New / Copy / Rename / Delete / Import link / Share
// as a link and QR code), the source type, TLS and NTRIP version, the caster fields with Choose stream and Test, the
// nearest-first order and reference position, what GGA goes to the caster, and saving the corrections while
// recording. Decisions: ntrip-logic.js; stored profiles: ntrip-shell.js; the stream list: stream-chooser.js.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { call, callOr, listen, on } from '../bridge.js';
import { lang, tr } from '../lang.js';
import { Channel, select, sleep } from '../sync.js';
import {
	GGA_INTERVALS, GGA_SOURCES, NAME_MAX, PROFILES_MAX, TYPE_NTRIP, TYPE_TCP, VERSIONS, activeProfile, addProfile, copyProfile, cutName,
	dartDouble, deleteProfile, ggaSourceLabels, isFeetUnit, listRefusal, listResultText, nextId, ntripArgs, ntripPortOf, ntripUrlOf,
	parseNtripUrl, parseProfiles, PROFILES_KEY, parseStreamRows, posOf, profile, profileCountText, profileLabel, replaceProfile,
	streamRef, versionLabels,
} from '../ntrip-logic.js';
import { activate, confirmImport, ensureProfiles, get, onProfileSwitch, saveActive } from '../ntrip-shell.js';
import { chooseStream } from '../stream-chooser.js';
import { pref, setPref } from '../prefs.js';
import { button, card, choiceRow, confirmDialog, dialog, el, fullDialog, notice, switchRow, textRow } from '../ui.js';
import { copyText } from '../clip.js';

const QR_QUIET = 4; // modules of quiet zone around a QR code (ISO/IEC 18004 asks for 4)
const CLIP_MS = 1000; // the clipboard answers at once or not at all

/** What "The phone's own position" sends, and when it cannot (Java phone_fix). */
const phoneGgaHelp = () => tr("The phone's own GPS or network location, for a caster that needs a position before the receiver has a fix. Positions this app itself sends to Android are never used: while Send positions to Android is on, the phone's location is then the receiver's, so this choice usually has nothing to send. A phone position older than 10 min is not sent.");

/** lib/settings_screen.dart's reference position check (two numbers split at ","). */
function refCheck(t) {
	if (t.includes(',')) {
		const p = t.split(',');
		if (p.length === 2 && dartDouble(p[0]) !== null && dartDouble(p[1]) !== null)
			return null;
	}
	return tr('Please enter a valid location: latitude, longitude');
}

/** A QR code of text as SVG (qrcode-generator, MIT, vendor/qrcode.js), or null when it is longer than a code holds. */
function qrSvg(text) {
	const q0 = /** @type {any} */ (window).qrcode;
	if (typeof q0 !== 'function')
		return null;
	let q;
	try {
		q0.stringToBytes = q0.stringToBytesFuncs['UTF-8'];
		q = q0(0, 'M');
		q.addData(text, 'Byte');
		q.make();
	} catch {
		return null;
	}
	const n = q.getModuleCount(), size = n + 2 * QR_QUIET;
	let d = '';
	for (let r = 0; r < n; r++)
		for (let c = 0; c < n; c++)
			if (q.isDark(r, c))
				d += `M${c + QR_QUIET} ${r + QR_QUIET}h1v1h-1z`;
	const NS = 'http://www.w3.org/2000/svg';
	const svg = document.createElementNS(NS, 'svg');
	svg.setAttribute('viewBox', `0 0 ${size} ${size}`);
	svg.setAttribute('class', 'qr');
	svg.setAttribute('role', 'img');
	svg.setAttribute('aria-label', 'QR code');
	svg.setAttribute('shape-rendering', 'crispEdges');
	const bg = document.createElementNS(NS, 'rect');
	bg.setAttribute('width', String(size));
	bg.setAttribute('height', String(size));
	bg.setAttribute('fill', '#ffffff');
	const p = document.createElementNS(NS, 'path');
	p.setAttribute('d', d);
	p.setAttribute('fill', '#000000');
	svg.append(bg, p);
	return svg;
}

async function clipText(signal) {
	try {
		const r = await select(signal, { c: () => navigator.clipboard.readText(), t: (s) => sleep(CLIP_MS, s) });
		return r.key === 'c' && typeof r.value === 'string' ? r.value : '';
	} catch {
		return ''; // no clipboard permission, or the page was left
	}
}

async function clipWrite(text, signal) {
	try {
		return await copyText(text, signal);
	} catch {
		return false;
	}
}

// ---- the profile row

async function chooseProfile(signal) {
	const l = await saveActive();
	const cur = activeProfile(get).id;
	const x = await dialog(tr('Corrections profile'), [], [...l.map((e) => [e.id, profileLabel(e, lang()), { main: e.id === cur }]), [null, tr('Cancel')]], { signal });
	if (x === null || x === cur || signal.aborted)
		return;
	const p = l.find((e) => e.id === x);
	if (p)
		await activate(l, p);
}

async function newProfile(copy) {
	const l = await saveActive();
	const a = activeProfile(get);
	const r = copy ? copyProfile(l, a, lang()) : addProfile(l, profile({ id: 0, name: tr('Caster {l}', { l: nextId(l) }), host: '', port: '2101' }));
	if (r === null) {
		notice(tr('At most {profilesMax} profiles', { profilesMax: PROFILES_MAX }));
		return;
	}
	await activate(r.list, r.profile);
}

async function renameProfile(signal) {
	const l = await saveActive();
	const id = activeProfile(get).id;
	const a = l.find((x) => x.id === id);
	if (!a)
		return;
	const inp = el('input', { type: 'text', id: 'profile_name', maxlength: String(NAME_MAX), autocomplete: 'off' });
	inp.value = a.name;
	const ok = await dialog(tr('Rename profile'), [el('label', { for: 'profile_name', class: 'rs' }, tr('Name')), inp], [[false, tr('Cancel')], [true, 'OK', { main: true }]], { signal });
	if (ok !== true || signal.aborted)
		return;
	const r = { ...a, name: cutName(inp.value) };
	await activate(replaceProfile(l, r), r);
}

async function deleteActive(signal) {
	const l = await saveActive();
	const a = activeProfile(get);
	if (l.length <= 1) {
		notice(tr('The last profile cannot be deleted'));
		return;
	}
	if (!(await confirmDialog(tr('Delete profile?'), tr('"{a}" and its saved password are removed from this phone.', { a: profileLabel(a, lang()) }), tr('Delete'), tr('Cancel'), { signal })))
		return;
	const r = deleteProfile(l, a.id, a.id);
	if (r)
		await activate(r.list, r.active);
}

async function pasteImport(signal) {
	const clip = await clipText(signal);
	if (signal.aborted)
		return;
	const inp = el('input', { type: 'url', id: 'import_link', autocomplete: 'off', spellcheck: 'false', placeholder: 'ntrip://user@host:2101/STREAM' });
	inp.value = parseNtripUrl(clip) !== null ? clip.trim() : '';
	const ok = await dialog(tr('Import a corrections link'), [inp], [[false, tr('Cancel')], [true, tr('Next'), { main: true }]], { signal });
	if (ok === true && !signal.aborted)
		await confirmImport(inp.value, { signal });
}

/** The active profile as a link and QR code; the password only after the person confirms. */
async function showExport(signal) {
	const l = await saveActive();
	const id = activeProfile(get).id;
	const a = l.find((x) => x.id === id) || activeProfile(get);
	if (signal.aborted)
		return;
	// a link the import would refuse (no host, a bad port) is not offered (R14-A9)
	if (parseNtripUrl(ntripUrlOf(a)) === null) {
		await dialog('', [el('p', { id: 'export_nothing' }, tr('Nothing to share yet: enter the caster host and port first.'))], [[null, tr('Close'), { main: true }]], { signal });
		return;
	}
	let withPass = false;
	const linkEl = el('p', { id: 'export_link', class: 'link' });
	const qrBox = el('div', { class: 'qrbox' });
	const paint = () => {
		const link = ntripUrlOf(a, withPass);
		linkEl.textContent = link;
		const svg = qrSvg(link);
		qrBox.replaceChildren(svg || el('p', null, tr('Too long for a QR code: use Share')));
	};
	const box = el('input', { type: 'checkbox', id: 'export_pass' });
	const passRow = a.pass === '' ? null : el('div', { class: 'row' }, el('label', { for: 'export_pass', class: 'grow' }, el('div', { class: 'rt' }, tr('Include the password'))), box);
	const sh = { box, signal, paint: (v) => {
		withPass = v;
		paint();
	} };
	box.addEventListener('change', () => void passChanged(sh));
	paint();
	await fullDialog(tr('Share "{a}"', { a: profileLabel(a, lang()) }), () => [el('div', { class: 'share' }, qrBox, el('div', { class: 'grow' },
		linkEl, passRow,
		el('p', null, tr('Scan it with a phone camera: this app opens and asks before it adds the profile.')),
		el('div', { class: 'brow left' },
			button(tr('Copy link'), () => copyLink(ntripUrlOf(a, withPass), signal)),
			button(tr('Share link'), () => callOr('share_text', { text: ntripUrlOf(a, withPass) }, null, { signal })))))], { signal });
}

/** Include the password: only after the person confirms. */
async function passChanged(sh) {
	if (!sh.box.checked) {
		sh.paint(false);
		return;
	}
	sh.box.checked = false;
	const ok = await confirmDialog(tr('Include the password?'), tr('Anyone who sees this link or QR code can use your caster account.'), tr('Include'), tr('Cancel'), { signal: sh.signal });
	if (!ok || sh.signal.aborted)
		return;
	sh.box.checked = true;
	sh.paint(true);
}

async function copyLink(link, signal) {
	if (await clipWrite(link, signal))
		notice(tr('Link copied'));
}

let askNo = 0; // the last ask's number, given back with its answer; it goes on over visits of the page (a late answer)

/** The caster the page shows now: an answer is taken only while it is the one asked. */
const casterNow = () => JSON.stringify([get('ntrip_host'), get('ntrip_port'), get('ntrip_profile_active')]);

/** Test / Choose stream: ask the caster for its stream list (the answer comes on the settings channel). */
async function listStreamsOf(ps, testOnly) {
	const args = ntripArgs(get);
	const refused = listRefusal(args, lang());
	if (refused !== null) {
		ps.setResult(refused);
		return;
	}
	ps.chooser = !testOnly;
	askNo++;
	ps.asked = casterNow();
	ps.setResult(tr('Asking the caster...'));
	try {
		await call('get_mountpoint_list', { ...args, ask: askNo }, { signal: ps.signal });
	} catch (e) {
		if (ps.signal.aborted)
			return;
		ps.setResult(tr('Could not ask the caster: {e}', { e: e && e.message || e }));
	}
}

/** The corrections switch: the service still reads disable_ntrip, kept in step. */
async function useChanged(ps, v) {
	await setPref('disable_ntrip', !v);
	if (ps.signal.aborted)
		return;
	ps.render();
}

// ---- the page

export const page = {
	id: 'ntrip',
	title: 'Corrections (RTK / NTRIP)',
	menu: null,
	async mount(root, { signal }) {
		await ensureProfiles();
		if (signal.aborted)
			return;
		const answers = new Channel();
		const offSettings = listen('settings', (d) => {
			if (d && typeof d === 'object' && d.callback_src === 'get_mountpoint_list')
				answers.push(d);
		});
		let receiver = null; // newest-wins slot: this session's receiver position, for the distance column
		const offView = on('view', (o) => {
			const m = o && o.view && o.view.pos && Array.isArray(o.view.pos.marker) ? o.view.pos.marker : null;
			receiver = m && Number.isFinite(m[0]) && Number.isFinite(m[1]) ? [m[0], m[1]] : null;
		});
		const testResult = el('p', { class: 'result', id: 'ntrip_test_result', role: 'status', hidden: true });
		const setResult = (s) => {
			testResult.textContent = s;
			testResult.hidden = s === '';
		};
		// chooser: the next answer opens the chooser (the last ask was Choose stream, not Test)
		// asked: the caster an answer is awaited from, null = none
		const ps = { signal, setResult, chooser: false, asked: null, render: () => {} };
		const body = el('div');
		const listStreams = (testOnly) => listStreamsOf(ps, testOnly);

		const render = () => {
			const use = pref('use_ntrip', false) === true;
			const prof = activeProfile(get);
			const tcp = prof.type === TYPE_TCP;
			const saved = parseProfiles(get(PROFILES_KEY));
			const at = saved.findIndex((x) => x.id === prof.id) + 1;
			const kids = [card('', el('p', { class: 'dim' }, tr('Only for receivers that accept RTK corrections, such as u-blox F9P based ones.')),
				switchRow('use_ntrip', tr('Use RTK corrections (NTRIP)'), null, { onChange: (v) => useChanged(ps, v) }))];
			if (use) {
				kids.push(card(tr('Profile'),
					el('div', { class: 'row' }, el('div', { class: 'grow' }, el('div', { class: 'rs', id: 'profile_label' }, profileLabel(prof, lang()) + profileCountText(at, saved.length, lang()))),
						button(tr('Change'), () => chooseProfile(signal), { id: 'profile_change' })),
					el('div', { class: 'brow left' },
						button(tr('New'), () => newProfile(false), { id: 'profile_new' }),
						button(tr('Copy'), () => newProfile(true), { id: 'profile_copy' }),
						button(tr('Rename'), () => renameProfile(signal), { id: 'profile_rename' }),
						button(tr('Delete'), () => deleteActive(signal), { id: 'profile_delete' }),
						button(tr('Import link'), () => pasteImport(signal), { id: 'profile_import' }),
						button(tr('Share'), () => showExport(signal), { id: 'profile_share' }))));
				const src = [
					choiceRow('ntrip_type', tr('Source type'), [[TYPE_NTRIP, tr('NTRIP caster')], [TYPE_TCP, tr('TCP stream (no login)')]], { onChange: () => render() }),
					switchRow('ntrip_tls', tr('Secure connection (TLS)'), tr('Only if the caster offers TLS on this port')),
				];
				if (!tcp)
					src.push(choiceRow('ntrip_version', tr('NTRIP version'), VERSIONS.map((v) => [v, versionLabels(lang())[v]])));
				src.push(textRow('ntrip_host', tr('Caster host'), { check: (t) => (t === '' ? tr('Invalid Host domain/IP') : null), inputmode: 'url' }),
					textRow('ntrip_port', tr('Port'), { check: (t) => (ntripPortOf(t) === null ? tr('Invalid port') : null), inputmode: 'numeric' }));
				if (!tcp)
					src.push(textRow('ntrip_user', tr('User')), textRow('ntrip_pass', tr('Password'), { secret: true }),
						textRow('ntrip_mountpoint', tr('Stream (mount point)')),
						el('div', { class: 'brow left' }, button(tr('Choose stream...'), () => listStreams(false), { main: true, id: 'stream_choose' }),
							button(tr('Test'), () => listStreams(true), { id: 'stream_test' })),
						testResult,
						switchRow('list_nearest_streams_first', tr('Nearest streams first'), tr("Uses the receiver's position from this session, or the reference below")),
						textRow('ref_lat_lon', tr('Reference position (lat, lon)'), { placeholder: tr('Example: 6.691289,101.674621'), check: refCheck }));
				kids.push(card(tr('Caster'), ...src));
				const gga = [switchRow('ntrip_gga', tr('Send a position to the caster (GGA)'), tr('Network (VRS) streams need it; a single base usually does not'), { onChange: () => render() })];
				if (get('ntrip_gga') !== false) {
					const ggaSrc = String(get('ntrip_gga_src') ?? 'receiver');
					gga.push(choiceRow('ntrip_gga_src', tr('Position sent'), GGA_SOURCES.map((s) => [s, ggaSourceLabels(lang())[s]]), { onChange: () => render() }));
					if (ggaSrc === 'phone')
						gga.push(el('p', { class: 'dim', id: 'ntrip_gga_phone_help' }, phoneGgaHelp()));
					if (ggaSrc === 'fixed')
						gga.push(textRow('ntrip_gga_pos', tr('Position to send (lat, lon)'), { placeholder: tr('Example: 13.7563, 100.5018'), inputmode: 'decimal',
							check: (t) => (posOf(t) === null ? tr('Latitude, longitude in degrees') : null) }));
					gga.push(choiceRow('ntrip_gga_every', tr('Send every'), GGA_INTERVALS.map((s) => [String(s), `${s} s`])));
				}
				gga.push(switchRow('ntrip_rec', tr('Save corrections data while recording'), tr('The RTCM bytes from the caster go to a _rtcm.bin file beside the recording, under the same space limit.')));
				kids.push(card(tr('Send a position to the caster (GGA)'), ...gga));
			}
			// a choice draws the page again: the focus stays on the control it was made with
			const focusKey = document.activeElement instanceof HTMLElement && body.contains(document.activeElement)
				? document.activeElement.closest('[data-key]')?.getAttribute('data-key') : null;
			body.replaceChildren(...kids);
			if (focusKey)
				/** @type {HTMLElement|null} */ (body.querySelector(`[data-key="${focusKey}"]`)?.querySelector('select, input, button'))?.focus({ preventScroll: true });
		};
		ps.render = render;
		// another profile is shown: the last Test was about another caster (R11-A5)
		const offSwitch = onProfileSwitch(() => {
			ps.chooser = false; // what was asked was the other caster's list
			ps.asked = null;
			setResult('');
			render();
		});
		render();
		root.append(body);

		// the caster's answers come on the settings channel; the loop is their one reader (R14-A10: two answers, one chooser)
		try {
			for (;;) {
				await answers.ready({ signal });
				const ev = answers.take();
				if (ps.asked === null || (Number.isInteger(ev.callback_ask) && ev.callback_ask !== askNo))
					continue; // the answer to an earlier ask
				const same = ps.asked === casterNow();
				ps.asked = null;
				if (!same) { // another profile or host by now: this list is not its caster's
					ps.chooser = false;
					setResult('');
					continue;
				}
				const open = ps.chooser;
				ps.chooser = false;
				const payload = Array.isArray(ev.callback_payload) ? ev.callback_payload : [];
				if (payload.length === 0) {
					setResult(listResultText(0, ev.callback_error, null, lang()));
					continue;
				}
				const ref = streamRef(receiver, get('ref_lat_lon'));
				const rows = parseStreamRows(payload, ref, get('list_nearest_streams_first') !== false);
				setResult(listResultText(payload.length, null, rows.length, lang()));
				if (!open || rows.length === 0)
					continue;
				const m = await chooseStream(rows, ref, isFeetUnit(get('len_unit')), { signal });
				if (m === null || signal.aborted)
					continue;
				await setPref('ntrip_mountpoint', m);
				if (signal.aborted)
					break;
				render(); // the mountpoint field shows the chosen stream
			}
		} catch (e) {
			if (!signal.aborted)
				throw e;
		} finally {
			offSettings();
			offView();
			offSwitch();
			void saveActive(); // the edits made here, into the active profile
		}
	},
};
