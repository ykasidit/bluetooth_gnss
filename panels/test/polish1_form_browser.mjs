// Polish review 1 (reviewer Fable), ux_parity/polish_matrix.md rows P09, P10, P11: rows, type and corners.
// P09 A row that is pressed lights from edge to edge of its card, with its icon and words 16 px in. Today a Settings
//     row and a card's fold start at the card's padding, so the pressed patch is a box floating inside the card.
//     Material 3 list item: the item spans its container, leading / trailing space 16 px, heights 56 / 72 / 88 px
//     (material-web tokens/versions/v0_192/_md-comp-list.scss).
// P10 One type scale with steps the eye can tell apart. Today the two screens use 20, 18, 16, 15, 13, 12 and 11 px
//     beside the 24 px numbers (and 11 / 12 px in the bar chart, not counted): 15 beside 16 differ without looking different, and a card's
//     title has its rows' size. Material's scale steps by 2 px or more: 11, 12, 14, 16, 22, 24 (type scale tokens,
//     title-large 22, title-medium 16, body-large 16, body-medium 14, label-medium 12; written from the spec as I
//     know it, the m3.material.io page does not load without a browser). Wanted: at most 6 sizes, each 2 px or more
//     from the next, a card's title larger than its rows.
// P11 One set of corners. Material's shape scale: 4, 8, 12, 16, 28 px and full
//     (tokens/versions/v0_192/_md-sys-shape.scss); a dialog is 28 px (tokens/versions/v0_192/_md-comp-dialog.scss).
//     Today: 16 (cards), 12 (fields, chip, notice), 24 (dialog), 6 (map, log), pills. The 6 px map inside a 16 px
//     card and the 24 px dialog are off the scale.
// Run: node test/polish1_form_browser.mjs (POLISH_LOOK=light for the other look).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { polish } from './support/polish1.mjs';

const LOOK = process.env.POLISH_LOOK || 'navy';
const SCALE = [4, 8, 12, 16, 28];
const INSET = 16;

await polish(async ({ check, open }) => {
	const p = await open({ look: LOOK, connected: true });
	const pg = p.page;
	const types = () => pg.evaluate(() => {
		const P = window.P;
		const sizes = new Map();
		for (const e of P.leaves()) {
			if (e.closest('#bars, #sattab, .logview, #map, #menu'))
				continue; // the bar chart's small figures and the map's own words are drawings, not text to read in lines
			const s = Math.round(parseFloat(getComputedStyle(e).fontSize) * 10) / 10;
			const x = sizes.get(s) || { n: 0, eg: P.own(e).slice(0, 24) };
			x.n += P.own(e).length;
			sizes.set(s, x);
		}
		return [...sizes].map(([px, v]) => ({ px, n: v.n, eg: v.eg })).sort((a, b) => a.px - b.px);
	});
	const radii = (root) => pg.evaluate((sel) => {
		const P = window.P;
		const out = [];
		for (const e of document.querySelectorAll(sel + ' *, ' + sel)) {
			if (!P.vis(e) || e instanceof SVGElement || e.closest('.maplibregl-map'))
				continue;
			const r = e.getBoundingClientRect();
			const v = getComputedStyle(e).borderTopLeftRadius;
			if (r.width < 40 || r.height < 40 || v === '0px' || /%/.test(v))
				continue;
			const px = parseFloat(v);
			if (px >= Math.min(r.width, r.height) / 2 - 0.5)
				continue; // a pill or a disc
			out.push({ px, who: P.where(e).split(' < ').slice(0, 2).join(' < ') });
		}
		return out;
	}, root);
	const titles = () => pg.evaluate(() => {
		const P = window.P;
		const out = [];
		for (const h of document.querySelectorAll('#page-main section h2, #page section h2, #page .card h2')) {
			if (!P.vis(h))
				continue;
			const card = h.closest('section, .card');
			const rows = P.leaves(card).filter((e) => !e.closest('h2, button, summary') && P.own(e).length > 3).map((e) => parseFloat(getComputedStyle(e).fontSize));
			if (rows.length)
				out.push({ t: (h.textContent || '').trim().slice(0, 20), title: parseFloat(getComputedStyle(h).fontSize), rows: Math.max(...rows.filter((x) => x < 20)) });
		}
		return out;
	});
	const seen = new Map();
	const corners = [];
	const heads = [];
	for (const where of ['#/', '#/settings']) {
		await p.go(where);
		await pg.waitForTimeout(700);
		for (const t of await types())
			seen.set(t.px, { n: (seen.get(t.px)?.n || 0) + t.n, eg: seen.get(t.px)?.eg || t.eg });
		corners.push(...await radii('body'));
		heads.push(...await titles());
	}
	// P10
	const sizes = [...seen.keys()].sort((a, b) => a - b);
	const close = sizes.filter((s, i) => i > 0 && s - sizes[i - 1] < 2).map((s) => `${sizes[sizes.indexOf(s) - 1]} / ${s} px ("${seen.get(s).eg}")`);
	check(sizes.length >= 3 && sizes[0] >= 11, `premise P10: the main screen and Settings use ${sizes.length} text sizes: ${sizes.join(', ')} px`);
	check(sizes.length <= 6, `P10 one type scale of at most 6 sizes: ${sizes.length} (${sizes.join(', ')} px)`);
	check(close.length === 0, `P10 each size is 2 px or more from the next: ${close.join('; ') || 'all apart'}`);
	const flat = heads.filter((h) => h.title < h.rows + 1);
	check(heads.length >= 4, `premise P10: ${heads.length} cards with a title and rows`);
	check(flat.length === 0, `P10 a card's title is larger than its rows: ${flat.length} of ${heads.length} are not (${flat.slice(0, 4).map((h) => `"${h.t}" ${h.title} px over ${h.rows} px`).join('; ')})`);
	// P09
	const rows = await pg.evaluate(() => {
		const P = window.P;
		const out = [];
		for (const r of document.querySelectorAll('#page button.link')) {
			const card = r.closest('section, .card');
			if (!P.vis(r) || !card)
				continue;
			const a = r.getBoundingClientRect(), b = card.getBoundingClientRect();
			const first = r.querySelector('svg, .grow, span');
			out.push({ t: (r.textContent || '').trim().slice(0, 16), left: Math.round(a.left - b.left), right: Math.round(b.right - a.right), inset: first ? Math.round(first.getBoundingClientRect().left - b.left) : -1, h: Math.round(a.height) });
		}
		return out;
	});
	check(rows.length >= 5, `premise P09: Settings lists ${rows.length} rows that open a page`);
	const short = rows.filter((r) => r.left > 1 || r.right > 1);
	check(short.length === 0, `P09 a row's pressed area reaches both edges of its card: ${short.length} of ${rows.length} stop short (${short.slice(0, 3).map((r) => `"${r.t}" ${r.left} px from the left, ${r.right} px from the right`).join('; ')})`);
	check(rows.every((r) => r.inset >= INSET && r.h >= 56), `P09 keep: a row's icon starts ${INSET} px or more inside the card and the row is 56 px or more (insets ${[...new Set(rows.map((r) => r.inset))].join(', ')} px, heights ${Math.min(...rows.map((r) => r.h))}+ px)`);
	await p.go('#/');
	await pg.waitForTimeout(600);
	const folds = await pg.evaluate(() => [...document.querySelectorAll('details.card > summary')].filter((s) => window.P.vis(s)).map((s) => {
		const a = s.getBoundingClientRect(), b = s.parentElement.getBoundingClientRect();
		return { t: (s.textContent || '').trim().slice(0, 20), left: Math.round(a.left - b.left), right: Math.round(b.right - a.right) };
	}));
	check(folds.length >= 2, `premise P09: the main screen has ${folds.length} cards that are folds`);
	check(folds.every((f) => f.left <= 1 && f.right <= 1), `P09 a fold card's heading is pressed from edge to edge: ${folds.map((f) => `"${f.t}" ${f.left} / ${f.right} px short`).join('; ')}`);
	// P11
	await p.go('#/log');
	await pg.waitForTimeout(700);
	corners.push(...await radii('body'));
	await p.go('#/settings');
	await pg.waitForSelector('#page [data-key="open_app"] button');
	await pg.locator('#page [data-key="open_app"] button:not([aria-expanded])').click();
	await pg.waitForSelector('dialog[open]');
	await pg.waitForTimeout(400);
	const dr = await radii('dialog[open]');
	const dialog = dr.find((c) => /^dialog/.test(c.who));
	corners.push(...dr);
	const off = new Map();
	for (const c of corners)
		if (!SCALE.includes(c.px))
			off.set(c.px, off.get(c.px) || c.who);
	check(corners.length > 10, `premise P11: ${corners.length} rounded boxes measured, radii ${[...new Set(corners.map((c) => c.px))].sort((a, b) => a - b).join(', ')} px`);
	check(off.size === 0, `P11 every corner is on one scale (${SCALE.join(', ')} px, or a full pill): off it ${[...off].map(([px, who]) => `${px} px (${who})`).join('; ') || 'none'}`);
	check(!!dialog && dialog.px === 28, `P11 a dialog's corner is the scale's largest, 28 px: ${dialog ? dialog.px + ' px' : 'no dialog measured'}`);
	await p.close();
});
