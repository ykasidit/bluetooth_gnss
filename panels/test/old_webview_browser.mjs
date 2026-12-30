// The page on a WebView of 2020: what came after Chromium 83 is taken away before it loads, then the start, a tap, the
// menu, a dialog and a listener's signal must work. OLD_CHROME=<chromium 83> runs it in the real one.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';
const G = '00:11:22:33:44:55';
const answers = { permissions_state: { missing: [], blocked: false }, is_bluetooth_on: true, is_mock_location_enabled: true, battery_optimization_ignored: true,
	get_last_end: { reason: '', ts: 0 }, alarm_status: { active: [], silenced: false }, ntrip_status: {}, session_info: false, demo_session: '', get_bd_map: { [G]: 'Garmin GLO 2' }, is_bt_connected: false };
const h = await harness();
let bad = 0;
const ok = (c, m) => {
	console.log((c ? 'ok: ' : 'FAIL: ') + m);
	bad += c ? 0 : 1;
};
try {
	const p = await h.open({ prefs: { target_bdaddr: G }, answers, viewport: { width: 360, height: 800 } });
	await p.page.addInitScript(() => {
		const w = /** @type {any} */ (window);
		if (!('replaceAll' in String.prototype))
			return; // the real old one
		delete w.String.prototype.replaceAll;
		delete w.Element.prototype.replaceChildren;
		delete w.Object.hasOwn;
		delete w.AbortSignal.prototype.throwIfAborted;
		delete w.KeyframeEffect.prototype.pseudoElement;
		const add = EventTarget.prototype.addEventListener; // knows no signal
		EventTarget.prototype.addEventListener = function (t, f, o) {
			return add.call(this, t, f, o && typeof o === 'object' ? { capture: !!o.capture, once: !!o.once, passive: !!o.passive } : o);
		};
	});
	await p.page.reload();
	await p.page.waitForSelector('#connect', { state: 'visible', timeout: 15000 }).catch(() => undefined);
	ok(await p.page.locator('#connect').isVisible(), 'the start screen comes up');
	await p.page.click('#menubtn');
	await p.page.waitForTimeout(500);
	ok(await p.page.locator('#menu nav a').first().isVisible(), 'a tap opens the menu');
	const r = await p.page.evaluate(async () => {
		const ac = new AbortController();
		let n = 0;
		window.addEventListener('x-test', () => n++, { signal: ac.signal });
		window.dispatchEvent(new Event('x-test'));
		ac.abort();
		window.dispatchEvent(new Event('x-test'));
		let name = '';
		try {
			ac.signal.throwIfAborted();
		} catch (e) {
			name = e.name;
		}
		const d = document.createElement('div');
		d.innerHTML = '<b></b>';
		d.replaceChildren('a', document.createElement('i'));
		const ui = await import(new URL('ui.js', location.href).href);
		void ui.confirmDialog('Title', 'text', 'Yes', null, { signal: new AbortController().signal });
		await new Promise((f) => setTimeout(f, 500));
		const b = document.querySelector('dialog').getBoundingClientRect();
		return { n, name, html: d.innerHTML, all: 'a.a$&'.replaceAll('.', '$&'), off: Math.abs(b.top + b.bottom - window.innerHeight) };
	});
	ok(r.n === 1, 'a listener leaves with its signal: ' + r.n);
	ok(r.name === 'AbortError', 'an aborted flow ends as one: ' + r.name);
	ok(r.html === 'a<i></i>', 'replaceChildren: ' + r.html);
	ok(r.off < 4, 'a question stands in the middle: off by ' + r.off);
	ok(p.errors.length === 0, 'no page error ' + p.errors.join(' | '));
	await p.close();
} finally {
	await h.close();
}
process.exitCode = bad ? 1 : 0;
