// The one big button floats like Gmail's Compose (owner, 2026-12-23): two soft layers of shadow in both looks, less
// while it is pressed, none while it is off; the button beside it stays flat, so one thing stands out.
// Run: node test/button_float_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { review } from './support/review_ui2.mjs';

await review(async ({ check, open }) => {
	for (const app_theme of ['navy', 'light']) {
		const p = await open({ prefs: { app_theme } });
		const sh = (sel) => p.page.evaluate((s) => getComputedStyle(document.querySelector(s)).boxShadow, sel);
		const up = await sh('#connect');
		check((up.match(/rgba?\(/g) || []).length === 2, `${app_theme}: Connect floats on two layers: ${up}`);
		check(await sh('#ichange') === 'none', `${app_theme}: Change receiver is flat`);
		await p.page.hover('#connect');
		await p.page.mouse.down();
		await p.page.waitForTimeout(300);
		const down = await sh('#connect');
		check(down !== up && down !== 'none', `${app_theme}: pressed, it sinks: ${down}`);
		await p.page.mouse.move(5, 5);
		await p.page.mouse.up();
		await p.page.evaluate(() => {
			document.querySelector('#connect').disabled = true;
		});
		await p.page.waitForTimeout(250);
		check(await sh('#connect') === 'none', `${app_theme}: switched off, no shadow`);
		await p.close();
	}
});
