// Polish review 2 (reviewer Fable) R2-02: the focus ring of a control inside an opened fold is whole.
// The folds now move by clipping (index.html: details::details-content { overflow: clip }, .moretext / .unfold
// { overflow: clip }), and the clip stays once the fold is open. A field or button that fills the fold's width has
// its focus ring (2 px, 2 px off) outside that box: its left and right sides are cut away, only the top and bottom
// lines are drawn (Settings > Advanced settings, the fields of "Send to the receiver" on the Receiver data page).
// Before the folds moved the ring was whole. A keyboard, a D-pad (car tablets) and Switch Access show where they are
// by this ring.
// Suggested: overflow-clip-margin: 6px on the three rules, or clip only while the fold moves.
// The check: the control focused, a picture with the ring and one with the ring made clear; the ring's four sides
// must each differ.
// Run: node test/polish2_focus_clip_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { diff, polish } from './support/polish1.mjs';

const CASES = [
	{ id: 'Settings > Advanced settings', hash: '#/settings', open: async (pg) => pg.locator('#page details.fold > summary').last().click(), box: '#page details.fold[open]' },
	{ id: 'Receiver data > Send to the receiver', hash: '#/rxdata', open: async (pg) => pg.click('#rx_send_open'), box: '#rx_sendbox' },
];

await polish(async ({ check, open }) => {
	const p = await open({ connected: true });
	const pg = p.page;
	for (const c of CASES) {
		await p.go(c.hash);
		await pg.waitForTimeout(800);
		await c.open(pg);
		await pg.waitForTimeout(600);
		await pg.keyboard.press('Tab'); // the keyboard is in use: rings are shown
		const at = await pg.evaluate((sel) => {
			const boxes = [...document.querySelectorAll(sel)];
			for (const b of boxes.reverse()) {
				const br = b.getBoundingClientRect();
				const e = [...b.querySelectorAll('input:not([type=checkbox]):not([type=radio]), select, textarea, button')].find((x) => {
					const r = x.getBoundingClientRect();
					return x.checkVisibility() && !x.disabled && r.width > 100 && Math.abs(r.left - br.left) < 3;
				});
				if (e) {
					e.scrollIntoView({ block: 'center' });
					/** @type {HTMLElement} */ (e).focus();
					const r = e.getBoundingClientRect();
					const s = getComputedStyle(e);
					return { x: r.left, y: r.top, w: r.width, h: r.height, ring: s.outlineStyle !== 'none' ? parseFloat(s.outlineWidth) + parseFloat(s.outlineOffset) : 0, what: e.tagName.toLowerCase() };
				}
			}
			return null;
		}, c.box);
		if (!check(at !== null && at.ring >= 3, `premise R2-02 [${c.id}]: a ${at?.what} that fills the opened fold has the focus, its ring reaches ${at?.ring} px out`))
			continue;
		await pg.waitForTimeout(300);
		const m = 6;
		const clip = { x: Math.round(at.x - m), y: Math.round(at.y - m), width: Math.round(at.w + 2 * m), height: Math.round(at.h + 2 * m) };
		const withRing = await pg.screenshot({ clip });
		const st = await pg.addStyleTag({ content: ':focus, :focus-visible { outline-color: transparent !important; }' });
		const without = await pg.screenshot({ clip });
		await st.evaluate((n) => n.remove());
		const midY = Math.round(clip.height / 2 - 6), midX = Math.round(clip.width / 2 - 20);
		const [top, bottom, left, right] = await diff(pg, withRing, without, [[midX, 0, 40, m - 1], [midX, clip.height - m + 1, 40, m - 1], [0, midY, m - 1, 12], [clip.width - m + 1, midY, m - 1, 12]]);
		check(top.share > 0.2 && bottom.share > 0.2, `premise R2-02 [${c.id}]: the ring's top and bottom lines are drawn (${Math.round(top.share * 100)} %, ${Math.round(bottom.share * 100)} % of the strips above and below)`);
		check(left.share > 0.2 && right.share > 0.2, `R2-02 [${c.id}] the ring's left and right sides are drawn too: ${Math.round(left.share * 100)} % and ${Math.round(right.share * 100)} % of the strips beside the ${at.what} changed (the fold clips them)`);
	}
	await p.close();
});
