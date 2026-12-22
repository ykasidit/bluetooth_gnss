// Final review round 8 (reviewer Fable) F5: a test offset typed in Settings > Advanced and left with Back is stored,
// is sent to the running session - and the screen says "The setting could not be saved."
// The field stores when it is left; Back takes the page (and the field) away, which is that leaving. ui.js textChanged
// stores the value, then runs the row's onChange: pages/settings.js gives pushLiveArgs(ctx.signal), the page's signal,
// which Back has ended by then. The call is posted all the same (bridge.js posts before it waits), the wait throws
// the page's stop, and textChanged's catch takes every throw for a refused store and says so. The same after the
// page's own "<" button. The person is told the offset is not set while every app gets the shifted position.
// Run: node test/review_final8_fable_savednotice_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, review } from './support/review_final5_opus.mjs';

const KEY = 'mock_lat_offset_meters';
await review(async ({ h, check }) => {
	for (const how of ['Android Back', 'the page\'s "<" button']) {
		const p = await h.open({ prefs: {}, answers: ANSWERS, viewport: { width: 360, height: 2400 }, hash: '#/settings' });
		await p.page.waitForSelector(`#page [data-key="${KEY}"] input`, { state: 'attached' });
		await p.page.evaluate((k) => {
			/** @type {HTMLDetailsElement} */ (document.querySelector(`#page [data-key="${k}"]`).closest('details')).open = true;
		}, KEY);
		await p.page.click(`#page [data-key="${KEY}"] input`);
		await p.page.keyboard.press('Control+A');
		await p.page.keyboard.type('5');
		if (how === 'Android Back')
			await p.send({ k: 'back' });
		else
			await p.page.click('.pagebar .back');
		await p.page.waitForTimeout(600);
		const stored = (await p.prefs())[KEY];
		const live = (await p.calls('setLiveArgs')).map((c) => c.args[KEY]);
		const said = await p.page.evaluate(() => {
			const n = document.getElementById('notice');
			return n && !n.hidden ? n.textContent : '';
		});
		check(await p.page.evaluate(() => location.hash) === '#/' && stored === '5' && live.includes(5),
			`${how}: the typed offset is stored and sent to the session (premise): stored ${stored}, sent ${JSON.stringify(live)}`);
		check(!/could not be saved/.test(said), `${how}: a stored offset is not called unsaved: "${said}"`);
		await p.close();
	}
});
