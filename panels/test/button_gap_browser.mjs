// Two buttons never touch (owner's phone, 2026-12-23: "see button overlap on my phone": Change receiver stood against
// the big Connect button). Every page and every state of the main screen, a long receiver name, EN / JA, text 1.0 / 1.5:
// two buttons a person sees as filled shapes have at least 8 px between them (Material's least space between targets).
// Run: node test/button_gap_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, GLO, review } from './support/review_ui2.mjs';

const LONG = 'Bad Elf Flex Mini #514509';
ANSWERS.get_bd_map = { ...ANSWERS.get_bd_map, [GLO]: LONG };
ANSWERS.get_bd_list = ANSWERS.get_bd_list.map((d) => (d.addr === GLO ? { ...d, name: LONG } : d));
ANSWERS.battery_optimization_ignored = false;
const GAP = 8;

/** In the page: the pairs of filled buttons closer than min px, and how many buttons were seen. */
function close(min) {
	const seen = [...document.querySelectorAll('button')].filter((b) => {
		const c = getComputedStyle(b), r = b.getBoundingClientRect();
		return b.checkVisibility({ visibilityProperty: true }) && r.width > 1 && !b.closest('dialog, #menu') &&
			(c.backgroundColor !== 'rgba(0, 0, 0, 0)' || c.borderTopWidth !== '0px');
	}).map((b) => ({ t: (b.innerText || b.id).trim().replace(/\s+/g, ' ').slice(0, 30), r: b.getBoundingClientRect() }));
	const bad = [];
	for (let i = 0; i < seen.length; i++)
		for (let j = i + 1; j < seen.length; j++) {
			const a = seen[i].r, b = seen[j].r;
			const dx = Math.max(a.left - b.right, b.left - a.right), dy = Math.max(a.top - b.bottom, b.top - a.bottom);
			if (Math.max(dx, dy) < min - 0.5)
				bad.push(`"${seen[i].t}" / "${seen[j].t}" ${Math.round(Math.max(dx, dy))} px`);
		}
	return { n: seen.length, bad };
}

await review(async ({ check, open }) => {
	let total = 0;
	for (const lang of ['en', 'ja', 'zh-CN'])
		for (const text of [1, 1.5]) {
			const look = async (p, where) => {
				await p.page.evaluate((t) => {
					document.documentElement.style.fontSize = `${16 * t}px`;
					document.body.style.zoom = '';
				}, text);
				await p.page.waitForTimeout(350);
				const r = await p.page.evaluate(close, GAP);
				total += r.n;
				check(r.bad.length === 0, `${lang} text ${text} ${where}: ${r.n} buttons, none touching ${r.bad.slice(0, 4).join('; ')}`);
			};
			for (const connected of [false, true]) {
				const p = await open({ lang, connected });
				await look(p, connected ? 'connected' : 'idle');
				const ids = await p.page.$$eval('#menu a[data-page]', (l) => l.map((a) => a.getAttribute('data-page')));
				for (const id of ids) {
					await p.page.evaluate((x) => {
						location.hash = '#/' + x;
					}, id);
					await look(p, `${connected ? 'connected' : 'idle'} page ${id}`);
				}
				await p.page.evaluate(() => {
					location.hash = '#/settings';
				});
				await p.page.waitForTimeout(400);
				for (const id of await p.page.$$eval('#page button.link', (l) => l.map((b) => b.id).filter(Boolean))) {
					await p.page.click('#' + id);
					await look(p, `settings ${id}`);
					await p.page.click('#page .pagebar .back');
					await p.page.waitForSelector('#page #' + id);
				}
				await p.close();
			}
			const q = await open({ lang });
			await q.page.evaluate(() => {
				location.hash = '#/picker';
			});
			await look(q, 'the receiver list');
			await q.close();
		}
	check(total > 100, `${total} buttons were looked at`);
});
