// The app's screen in a browser, fed by a live share: this module stands where the Java shell stands in the app
// (window.btgnss, docs/web_bridge.md). index.html loads it first, and only inside a frame; the frame's parent is the
// viewer page (clearevo.com/btgnss/), which opens the encrypted share and posts each state here. Decisions are
// viewer-logic.js. The key never comes here, nothing goes to the phone.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { viewerAnswer, viewerLive, viewerState, viewerTake, viewerTrack } from './viewer-logic.js';

const S = viewerState();
/** @type {any[]} */
let early = []; // calls before the first shared state: answered by it (the page starts with the phone's units and look)

const br = {
	viewer: true,
	onmessage: /** @type {((ev: { data: string }) => void)|null} */ (null),
	/** @param {string} s */
	postMessage(s) {
		const m = JSON.parse(s);
		if (m.k === 'drawn') // the first whole drawing (main-connect.js): the viewer page may show the frame
			window.parent.postMessage({ k: 'viewer_drawn' }, location.origin);
		if (m.k !== 'call')
			return;
		if (S.view === null)
			early.push(m);
		else
			answer(m);
	},
};
/** @type {any} */ (window).btgnss = br;
document.documentElement.classList.add('viewer');

/** @param {any} o */
function toPage(o) {
	if (br.onmessage)
		br.onmessage({ data: JSON.stringify(o) });
}

/** @param {any} m */
function answer(m) {
	if (m.method === 'open_url' && m.args && /^https:\/\//.test(String(m.args.url))) {
		window.open(m.args.url, '_blank', 'noopener');
		toPage({ k: 'answer', id: m.id, ok: true, value: true });
		return;
	}
	if (m.method === 'live_rows')
		window.parent.postMessage({ k: 'live_want' }, location.origin); // something here shows them: the parent asks the phone
	toPage({ k: 'answer', id: m.id, ...viewerAnswer(S, m.method, m.args) });
	// the page asks this every 2 s: the state again, or one that came before the page listened is never shown
	if (m.method === 'is_bt_connected')
		toPage({ k: 'view', view: S.view, link: S.link });
}

window.addEventListener('message', (ev) => {
	if (ev.source !== window.parent || ev.origin !== location.origin || !ev.data || typeof ev.data !== 'object')
		return;
	const d = ev.data;
	if (d.k === 'shared_live') {
		viewerLive(S, d.v);
		return;
	}
	if (d.k === 'viewer_ask') { // it listens only now: said again
		ready();
		return;
	}
	const out = d.k === 'shared' ? viewerTake(S, d.v) : d.k === 'shared_track' ? viewerTrack(S, d.rows) : [];
	if (S.view !== null && early.length) {
		const calls = early;
		early = [];
		calls.forEach(answer);
	}
	out.forEach(toPage);
});
function ready() {
	window.parent.postMessage({ k: 'viewer_ready' }, location.origin);
}
ready();
