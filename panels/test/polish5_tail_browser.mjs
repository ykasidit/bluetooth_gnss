// Polish review 5 (reviewer Fable): after the person's Disconnect the old link's thread lives on for a moment (the
// service's is_conn_thread_alive is true while is_bt_connected is already false: main-connect.js switchWhenEnded says
// so), and the check reads that as Connecting. sessionStep takes that Connecting for the session's end (the
// Connecting card comes up, not the idle one) and, when a second drawing meets it (the next 2 s check on a slow
// close, a changed setting, another language), for "a new start": the session is forgotten, so the short idle screen
// that follows neither comes up into place nor says "Disconnected at".
// Run: node test/polish5_tail_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PREFS, VIEW, review } from './support/review_ui2.mjs';

const TAIL = {
	...ANSWERS,
	disconnect: () => {
		window.__conn = false;
		window.__tailUntil = Date.now() + window.__tailMs;
		return true;
	},
	is_conn_thread_alive: () => Date.now() < (window.__tailUntil || 0),
};

await review(async ({ h, check }) => {
	for (const tailMs of [600, 3000]) {
		const p = await h.open({ prefs: PREFS, answers: TAIL, viewport: { width: 360, height: 640 } });
		const pg = p.page;
		await pg.route(/^https:/, (r) => r.abort());
		await pg.evaluate((ms) => Object.assign(window, { __conn: true, __tailMs: ms }), tailMs);
		await pg.waitForTimeout(2400);
		await p.send(VIEW);
		await pg.waitForTimeout(400);
		await pg.evaluate(() => {
			window.__moved = 0;
			const a = Element.prototype.animate;
			Element.prototype.animate = function (...x) {
				if (this.id === 'idle')
					window.__moved++;
				return a.apply(this, x);
			};
			document.getElementById('disconnect').click();
		});
		await pg.waitForSelector('#idle', { state: 'visible', timeout: 9000 });
		await pg.waitForTimeout(500);
		const at = await pg.evaluate(() => ({ moved: window.__moved, shown: document.getElementById('iended').checkVisibility(), say: document.getElementById('iended').innerText }));
		check(at.shown && /^Disconnected at \d\d:\d\d$/.test(at.say) && at.moved === 1,
			`the old link's thread ends ${tailMs} ms after Disconnect: the idle screen says when it ended ("${at.say}", shown ${at.shown}) and comes up once (${at.moved})`);
		await p.close();
	}
});
