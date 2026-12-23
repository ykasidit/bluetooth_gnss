// UI review round 3 (reviewer Fable) R3-05: the receiver set-up screens follow the rules of the rest. Two standing
// rules were applied to every page but the experimental set-up ones: (1) 48 px targets - the Septentrio page's port
// and interval choices and position fields, and the u-blox base station's fields, are 44 px high (every other field
// of the app is 48); (2) at most 4 lines of text standing, the rest one tap away (ui_texts_browser.mjs) - the
// Septentrio page opens with 6 lines at 360 px. They are the screens on which a wrong tap sends a command to a
// receiver.
// Run: node test/review_ui3_exp_pages_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { VIEW, review } from './support/review_ui2.mjs';

await review(async ({ check, open }) => {
	const p = await open({ connected: true, prefs: { exp_on: true, exp_ublox: true, exp_ublox_base: true, exp_septentrio: true } });
	const pg = p.page;
	const v = structuredClone(VIEW);
	Object.assign(v.view.params, { rx_model: 'ZED-F9P', rx_protver: '27.31', rx_fw: 'HPG 1.32' });
	await p.send(v);
	await p.event('engine', { rx_model: 'ZED-F9P', rx_fw: 'HPG 1.32', rx_protver: '27.31' }); // MON-VER answered
	await pg.waitForTimeout(800);
	const measure = (sel) => pg.evaluate((s) => {
		const root = /** @type {HTMLElement} */ (document.querySelector(s));
		const fields = [...root.querySelectorAll('select, input[type=text], input[type=number], input:not([type]), button')].filter((e) => e.checkVisibility());
		const low = fields.filter((e) => e.getBoundingClientRect().height < 47.5).map((e) => `${(e.id || e.tagName).toLowerCase()} ${Math.round(e.getBoundingClientRect().height)} px`);
		const lines = (e) => {
			const r = document.createRange();
			r.selectNodeContents(e);
			const tops = [];
			for (const q of r.getClientRects())
				if (q.width > 0 && !tops.some((t) => Math.abs(t - q.top) < q.height / 2))
					tops.push(q.top);
			return tops.length;
		};
		const own = (e) => [...e.childNodes].filter((n) => n.nodeType === 3).map((n) => n.nodeValue).join('').trim();
		const long = [...root.querySelectorAll('p, div, span')].filter((e) => own(e).length > 40 && e.checkVisibility() && !e.closest('button, label, [role=alert], pre')).map((e) => ({ n: lines(e), t: own(e).slice(0, 40) }))
			.filter((x) => x.n > 4).map((x) => `${x.n} lines: "${x.t}..."`);
		return { n: fields.length, low, long };
	}, sel);
	await pg.evaluate(() => document.querySelectorAll('#ubloxcard details').forEach((d) => {
		d.open = true;
	}));
	await pg.waitForTimeout(400); // the folds have opened
	const u = await measure('#ubloxcard');
	check(u.n > 10, `premise: the u-blox card shows its controls (${u.n})`);
	check(u.low.length === 0, `u-blox card: every field and button is 48 px high; lower: ${u.low.join(', ') || 'none'}`);
	await p.go('#/septentrio');
	await pg.waitForSelector('#page main button');
	await pg.waitForTimeout(300);
	const s = await measure('#page main');
	check(s.n > 5, `premise: the Septentrio page shows its controls (${s.n})`);
	check(s.low.length === 0, `Septentrio page: every field and button is 48 px high; lower: ${s.low.join(', ') || 'none'}`);
	check(s.long.length === 0, `Septentrio page: no text standing is longer than 4 lines at 360 px; ${s.long.join(' | ') || 'none'}`);
	await p.close();
});
