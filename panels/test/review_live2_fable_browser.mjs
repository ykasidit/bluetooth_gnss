// Review live2 (reviewer Fable), round 2 of the Live data page; each check fails first:
// G1 with a line open, a tap on the search field brings the keyboard: the WebView gets shorter (MainActivity pads it by the
//    keyboard), the room falls under 460 px and "@container live (max-height: 460px)" hides .lvtop: the field the person is
//    typing in is gone, it loses the focus and the letters go nowhere.
// G2 the live viewer lists the lines "To the caster" but has no chip for them (renderChips leaves "caster" out for a viewer),
//    while "Sent to the receiver" has one: the one kind of line a viewer cannot pick.
// G3 in the viewer nothing stands under the list, yet the page is about 28 px higher than its window: a drag moves the
//    search field half under the bar and shows nothing new.
// Run: node test/review_live2_fable_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';
import { installLive, liveAnswers, rxAnswers, sleepMs } from './support/rx_fake.mjs';

const h = await harness();
let bad = 0;
const check = (c, m) => {
	console.log((c ? 'ok: ' : 'FAIL: ') + m);
	if (!c)
		bad++;
};
const answers = { ...rxAnswers, ...liveAnswers };

try {
	{
		const p = await h.open({ hash: '#/rxdata', answers, viewport: { width: 360, height: 640 } });
		await p.page.waitForSelector('#rx_list');
		await installLive(p.page);
		await p.page.evaluate(() => {
			for (let i = 0; i < 100; i++)
				window.__epoch(i);
		});
		await sleepMs(900);
		await p.page.locator('#rx_list .lvr', { hasText: 'GNGGA' }).last().click();
		await p.page.waitForSelector('#lv_line:not([hidden])');
		check(await p.page.locator('#lv_find').isVisible(), 'G1 premise: the search field is there beside an open line (360x640)');
		await p.page.locator('#lv_find').click();
		await p.page.setViewportSize({ width: 360, height: 340 }); // the keyboard: 300 px
		await sleepMs(400);
		await p.page.keyboard.type('rmc');
		await sleepMs(400);
		const g = await p.page.evaluate(() => ({ shown: document.getElementById('lv_find').getClientRects().length > 0, focus: document.activeElement?.id ?? '', value: /** @type {HTMLInputElement} */ (document.getElementById('lv_find')).value }));
		check(g.shown && g.focus === 'lv_find' && g.value === 'rmc', `G1: the search field stays while its keyboard is open: shown ${g.shown}, focus on "${g.focus}", typed "rmc" gave "${g.value}"`);
		await p.close();
	}
	{
		const p = await h.open({ hash: '#/', answers, viewport: { width: 412, height: 800 } });
		await sleepMs(500);
		await p.page.evaluate(() => {
			/** @type {any} */ (window).btgnss.viewer = true; // as viewer-bridge.js
			document.documentElement.classList.add('viewer');
			location.hash = '#/rxdata';
		});
		await p.page.waitForSelector('#rx_list');
		await installLive(p.page);
		await p.page.evaluate(() => {
			for (let i = 0; i < 30; i++) {
				window.__epoch(i);
				window.__line('up', 'nmea', 'GPGGA', '', '');
			}
		});
		await sleepMs(900);
		check(await p.page.locator('#page #rx_send_open').count() === 0, 'premise: this is the viewer\'s page (no send box)');
		const listed = await p.page.locator('#rx_list .lvr .src').allTextContents();
		const chips = await p.page.locator('.lvchips button').evaluateAll((a) => a.map((b) => b.getAttribute('data-word')));
		check(listed.includes('To the caster'), `G2 premise: lines to the caster are listed: ${[...new Set(listed)]}`);
		check(chips.includes('caster'), `G2: a chip for the lines to the caster, as for the ones to the receiver: ${chips.slice(0, 6)}`);
		const over = await p.page.evaluate(() => document.documentElement.scrollHeight - innerHeight);
		check(over <= 1, `G3: the viewer's Live data page is as high as its window: ${over} px more`);
		await p.close();
	}
} finally {
	await h.close();
}
console.log(bad ? `${bad} failed` : 'all ok');
process.exitCode = bad ? 1 : 0;
