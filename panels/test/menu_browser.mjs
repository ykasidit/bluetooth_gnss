// The menu over the screen (owner, 2026-12-22: "it doesn't dismiss when I tap the overlap space on the right"): a tap
// beside it closes it and does nothing else; Escape and a row close it too; the menu marks where the person is.
// Run: node test/menu_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

let bad = 0;
const ok = (c, m) => {
	console.log((c ? 'ok: ' : 'FAIL: ') + m);
	if (!c)
		bad++;
};
const h = await harness();
try {
	const p = await h.open({ viewport: { width: 360, height: 640 }, answers: { permissions_state: { missing: ['android.permission.BLUETOOTH_CONNECT'], blocked: false } } });
	const open = async () => { // where it stands once it has slid in or out
		await p.page.waitForTimeout(400);
		return p.page.locator('#menu').isVisible();
	};
	await p.page.waitForSelector('#checkrows li');
	await p.page.click('#menubtn');
	ok(await open(), 'the menu button opens the menu');
	const before = (await p.calls()).length;
	await p.page.mouse.click(345, 300); // the strip of the screen beside the menu
	ok(!(await open()), 'a tap beside the menu closes it');
	ok(await p.page.evaluate(() => location.hash) === '' && !(await p.calls()).slice(before).some((c) => c.method === 'request_permissions'), 'that tap does nothing else');
	await p.page.click('#menubtn');
	await p.page.keyboard.press('Escape');
	ok(!(await open()), 'Escape closes it');
	await p.page.click('#menubtn');
	await p.page.click('#menu a[data-page="help"]');
	await p.page.waitForSelector('#page h1');
	ok(!(await open()) && !(await p.page.locator('#scrim').isVisible()), 'a row closes it and opens its page');
	ok(await p.page.getAttribute('#menu a[data-page="help"]', 'aria-current') === 'page', 'the row of the page shown is marked');
	ok(p.errors.length === 0, 'no page error ' + p.errors.join(' | '));
	await p.close();
} finally {
	await h.close();
}
process.exitCode = bad ? 1 : 0;
