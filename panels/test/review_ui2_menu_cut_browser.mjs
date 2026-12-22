// UI review round 2 (reviewer Fable) R2-06: a menu that does not fit must look cut. At 360 x 640 the open menu ends
// exactly under "Share live": the next row, Settings, starts at the screen's last pixel, so the menu looks complete
// and Settings, the mock location guide, Help, Report an issue and About are not found (nothing says it scrolls). On
// a tablet on its side (1280 x 800) the menu beside the screen ends under Help the same way. Either every row shows,
// or the edge cuts a row's words so the list visibly goes on (Material: a list that scrolls shows a partial item).
// Run: node test/review_ui2_menu_cut_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { review } from './support/review_ui2.mjs';

await review(async ({ check, open }) => {
	for (const [w, h] of [[360, 640], [1280, 800]]) {
		const p = await open({ viewport: { width: w, height: h }, connected: true });
		if (await p.page.locator('#menubtn').isVisible())
			await p.page.click('#menubtn');
		await p.page.waitForTimeout(200);
		const m = await p.page.evaluate(() => {
			const rows = [...document.querySelectorAll('#menu a, #menu button')].map((r) => {
				const t = document.createRange();
				t.selectNodeContents(r);
				const words = [...t.getClientRects()].filter((q) => q.width > 0 && q.height > 4 && q.height < 40).pop() || r.getBoundingClientRect();
				return { name: (r.textContent || '').trim(), top: words.top, bottom: words.bottom };
			});
			const whole = rows.filter((r) => r.bottom <= innerHeight);
			const cut = rows.filter((r) => r.top < innerHeight - 6 && r.bottom > innerHeight); // its words run into the edge
			return { n: rows.length, whole: whole.length, last: whole.length ? whole[whole.length - 1].name : '', cut: cut.map((r) => r.name), hidden: rows.filter((r) => r.top >= innerHeight - 6).map((r) => r.name) };
		});
		check(m.n > 10, `premise ${w}x${h}: the menu shows ${m.n} rows`);
		check(m.whole === m.n || m.cut.length > 0, `${w}x${h}: the menu shows every row, or visibly cuts one at its edge; it ends cleanly under "${m.last}" and hides ${m.hidden.length}: ${m.hidden.join(', ')}`);
		await p.close();
	}
});
