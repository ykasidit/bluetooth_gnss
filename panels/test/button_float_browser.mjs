// The one big button floats like Gmail's Compose (owner, 2026-12-23): two soft layers of shadow in both looks, less
// while it is pressed, none while it is off; the button beside it stays flat, so one thing stands out.
// Run: node test/button_float_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
// Its words are white on blue in both looks (4.5:1 and more), with a thin light edge in the dark one; the font is the
// phone's own until the person picks another (owner, 2026-12-23: "too dark maybe needs some edge").
import { review } from './support/review_ui2.mjs';

await review(async ({ check, open }) => {
	for (const app_theme of ['navy', 'light']) {
		const p = await open({ prefs: { app_theme } });
		const sh = (sel) => p.page.evaluate((s) => getComputedStyle(document.querySelector(s)).boxShadow, sel);
		const up = await sh('#connect');
		check((up.match(/rgba?\(/g) || []).length === 2, `${app_theme}: Connect floats on two layers: ${up}`);
		const look = await p.page.evaluate(() => {
			const c = getComputedStyle(document.querySelector('#connect'));
			const lum = (v) => v.match(/\d+(\.\d+)?/g).slice(0, 3).map((n) => n / 255)
				.map((n) => (n <= 0.04045 ? n / 12.92 : ((n + 0.055) / 1.055) ** 2.4))
				.reduce((a, n, i) => a + n * [0.2126, 0.7152, 0.0722][i], 0);
			return { color: c.color, ratio: 1.05 / (lum(c.backgroundColor) + 0.05), edge: c.borderTopColor, font: getComputedStyle(document.body).fontFamily };
		});
		check(look.color === 'rgb(255, 255, 255)' && look.ratio >= 4.5, `${app_theme}: Connect is white on blue: ${JSON.stringify(look)}`);
		check((look.edge === 'rgba(0, 0, 0, 0)') === (app_theme === 'light'), `${app_theme}: the edge is there in the dark only: ${look.edge}`);
		check(look.font.startsWith('system-ui'), `${app_theme}: the phone's own font by default: ${look.font}`);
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
