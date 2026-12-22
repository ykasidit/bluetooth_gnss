// UI review round 2 (reviewer Fable) R2-05: a dialog's buttons stay in sight. Settings > "Open an app after
// connecting" > Choose lists the phone's apps (30 here; a phone has 50 to 150) in a dialog that scrolls as one piece:
// its title scrolls away and OK / Cancel stand under the last row, so after choosing an app the person scrolls the
// whole list to confirm, and nothing on the first screen of the dialog says there is an OK at all. Material's dialog:
// the title and the buttons stay, the list between them scrolls.
// Run: node test/review_ui2_dialog_buttons_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { review } from './support/review_ui2.mjs';

await review(async ({ check, open }) => {
	for (const [w, h] of [[360, 640], [412, 900]]) {
		const p = await open({ viewport: { width: w, height: h }, connected: true });
		const pg = p.page;
		await p.go('#/settings');
		await pg.waitForSelector('#page [data-key="open_app"] button');
		await pg.locator('#page [data-key="open_app"] button:not([aria-expanded])').click();
		await pg.waitForSelector('dialog[open] input[type=radio]');
		const read = () => pg.evaluate(() => {
			const d = /** @type {HTMLElement} */ (document.querySelector('dialog[open]'));
			const box = d.getBoundingClientRect();
			const seen = (e) => {
				const r = e.getBoundingClientRect();
				return r.top >= box.top - 1 && r.bottom <= Math.min(box.bottom, innerHeight) + 1;
			};
			const buttons = [...d.querySelectorAll('button')].filter((b) => b.checkVisibility());
			const title = d.querySelector('h1, h2');
			return { rows: d.querySelectorAll('input[type=radio]').length, buttons: buttons.map((b) => `${(b.textContent || '').trim()}: ${seen(b) ? 'in sight' : 'out of sight'}`),
				allSeen: buttons.length > 0 && buttons.every(seen), title: !!title && seen(title) };
		});
		const a = await read();
		check(a.rows > 20, `premise ${w}x${h}: the dialog lists ${a.rows} choices`);
		check(a.allSeen, `${w}x${h}: as the dialog opens its buttons are in sight (${a.buttons.join(', ')})`);
		await pg.locator('dialog[open] input[type=radio]').nth(12).scrollIntoViewIfNeeded();
		await pg.locator('dialog[open] input[type=radio]').nth(12).check();
		const b = await read();
		check(b.allSeen && b.title, `${w}x${h}: with a row in the middle chosen, the title and the buttons are in sight (title: ${b.title ? 'in sight' : 'out of sight'}; ${b.buttons.join(', ')})`);
		await p.close();
	}
});
