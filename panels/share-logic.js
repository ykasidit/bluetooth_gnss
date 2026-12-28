// Share live (batray_merge phase 6), the pure part of the Share page: what the state from share_status means, the
// words of the warning, the name rule. No DOM, clock or network (the gate checks). The Java side is
// share_sender.java / share_calls.java; the viewer is clearevo.com/btgnss/ (clearevo_online_tools public/btgnss).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.

/** live-logic.js MAX_CHANNEL_NAME, share_logic.NAME_MAX. */
export const NAME_MAX = 40;
/** How often the page asks share_status. */
export const POLL_MS = 2000;

/** The warning shown before every share (owner, 2026-12-24: "before each start, each share"), line by line (English; tr() by the page). Facts from the code: the
 *  relay (ykasidit.github.io batray/relay room.rs) keeps the newest message of each kind until a
 *  share is unused for about 90 days; it cannot read them (AES-GCM, the key only in the link's # part, which browsers never send). */
export const WARNING = Object.freeze([
	'What is shared: everything the main screen shows, with your position, the path of this session and the receiver\'s name - about once a second while someone watches.',
	'Live data is shared too: every line the receiver sends (its positions, time and satellites) and the corrections it gets, from the start of this share, whenever a viewer opens Live data.',
	'Not shared: the content of what the app sends to the receiver or the caster (viewers see only its name), and your caster\'s address, name and password.',
	'Who can see it: anyone who has the link. The link holds the key; whoever you send it to can pass it on.',
	'Where it goes: through the relay at clearevo.com. It is encrypted on this phone, so the relay cannot read it.',
	'Viewers see the position on a map: their browser loads the map of that area from OpenFreeMap (tiles.openfreemap.org).',
	'How long it is kept: the relay keeps the newest message until you tap Stop. If the phone loses its connection first, the last position stays there until nobody has used the share for about 90 days.',
	'It uses data: roughly 15 to 30 MB an hour while someone watches, up to about 35 MB more while a viewer has Live data open, much less while nobody watches.',
	'Sharing stops when you tap Stop or Disconnect. It goes on with the screen off while the app is connected.',
	'You are asked this before every share. That you accepted is written in this app\'s own log on this phone, without your position or the link.',
]);
export const CONSENT = 'I understand: anyone with the link can see my position and the receiver\'s live data while I share.';

/** The main screen's banner while a share runs. */
export const SHARE_ON = 'Live sharing is on: anyone with the link can see this device\'s position while a receiver is connected.';
/** The button beside Disconnect: its words while a share runs and while none does. */
export const shareButton = (on) => (on ? 'Sharing live' : 'Share live');
/** share_logic.shares_session: a DEMO shown on this phone only is not shared either. */
export const SHARE_DEMO = 'Live sharing waits: a DEMO replay shown here only is not shared.';
/** @param {string|null|undefined} demo demo_session's answer */
export const shareOnText = (demo) => (demo === 'local' ? SHARE_DEMO : SHARE_ON);

/** A name as share_logic.clean_name keeps it (the page shows what the phone will send). */
export function cleanName(s) {
	const ctl = (c) => c < 0x20 || (c >= 0x7f && c <= 0x9f) || c === 0x2028 || c === 0x2029;
	const t = typeof s === 'string' ? Array.from(s, (ch) => (ctl(ch.codePointAt(0)) ? ' ' : ch)).join('').trim() : '';
	if (t === '')
		return 'Bluetooth GNSS';
	const cps = Array.from(t);
	return cps.length <= NAME_MAX ? t : cps.slice(0, NAME_MAX).join('').trim();
}

const STATES = new Set(['off', 'starting', 'connecting', 'live', 'retry', 'stopping']);

/** The page's model of a share_status answer (anything else is "not known"). */
export function shareModel(st) {
	const s = st && typeof st === 'object' ? st : {};
	const state = typeof s.state === 'string' && STATES.has(s.state) ? s.state : 'unknown';
	const viewers = Number.isInteger(s.viewers) && s.viewers >= 0 ? s.viewers : 0;
	const on = state !== 'off' && state !== 'unknown';
	const link = on && typeof s.link === 'string' && /^https:\/\/www\.clearevo\.com\/btgnss\/\?view=[A-Za-z0-9_-]{22}#k=[A-Za-z0-9_-]{22}$/.test(s.link) ? s.link : '';
	return {
		state,
		on,
		viewers,
		link,
		name: typeof s.name === 'string' ? s.name : '',
		dropped: Number.isInteger(s.dropped) && s.dropped > 0 && on ? s.dropped : 0,
		canStart: state === 'off',
		canStop: on && state !== 'stopping',
	};
}

/** The status line: [English text, args] for tr(). */
export function stateText(m) {
	switch (m.state) {
		case 'off': return ['Not sharing', null];
		case 'starting': return ['Starting...', null];
		case 'connecting': return ['Connecting to the relay...', null];
		case 'live': return m.viewers === 1 ? ['Sharing live - 1 viewer', null] : ['Sharing live - {n} viewers', { n: m.viewers }];
		case 'retry': return ['The relay is not reached - trying again', null];
		case 'stopping': return ['Stopping...', null];
		default: return ['Share state not known', null];
	}
}

/** The line under the status when updates were not sent (over the share's size, review P46-O-b): [English, args]
 *  for tr(), or null when none was dropped. */
export function droppedText(m) {
	if (!m || !(m.dropped > 0))
		return null;
	return m.dropped === 1 ? ['1 update was too big to share and was not sent.', null] : ['{n} updates were too big to share and were not sent.', { n: m.dropped }];
}

/** The consent dialog's answer: 'agree' (ticked and Agree), 'untick' (Agree without the tick: the page says why,
 *  P46-O-d), 'cancel'. */
export function consentOutcome(pressed, ticked) {
	if (pressed !== true)
		return 'cancel';
	return ticked ? 'agree' : 'untick';
}

export const UNTICKED = 'Not started: tick the box above Agree and share first.';

/** What share_start answered: null when started, else the English reason. */
export function startRefusal(v) {
	const r = v && typeof v === 'object' ? v.started : undefined;
	switch (r) {
		case 'started': return null;
		case 'busy': return 'A share is already running.';
		case 'no_consent': return 'Read and accept the warning first.';
		case 'not_saved': return 'Sharing could not start: this phone\'s storage is full.';
		default: return 'Sharing could not start.';
	}
}
