// Polish review 1 (reviewer Fable), ux_parity/polish_matrix.md row P02: every kind of tap answers under the finger.
// Today a pressed button, row or menu row changes its whole ground at once (a 150 ms colour fade, the browser's
// default "ease"), the same at every point, and a switch shows nothing until the finger lifts. In Google's apps the
// answer starts where the finger is and spreads: Material's ripple starts at the pointer with 0.2 of the surface's size
// and grows over 450 ms, the pressed layer is 12 % of the content colour (10 % in the newer spec), a press shorter than
// 225 ms still shows it (material-web ripple/internal/ripple.ts: PRESS_GROW_MS 450, MINIMUM_PRESS_MS 225,
// INITIAL_ORIGIN_SCALE 0.2; tokens/versions/v0_192/_md-sys-state.scss: pressed 0.12); a switch's handle grows from
// 16 / 24 px to 28 px while pressed (tokens/versions/v0_192/_md-comp-switch.scss).
// The check presses each kind (filled button, tonal button, chip, a Settings row, a menu row, an icon button, a
// switch) near its left end, stops the page's animations 60 ms later and looks at the picture: the part under the
// pointer has changed more than the far end (it started there); held, the whole surface has answered. Also here:
// what moves uses a chosen curve, not the browser's default "ease", and nothing takes over 300 ms
// (Material standard easing cubic-bezier(0.2, 0, 0, 1), tokens/versions/v0_192/_md-sys-motion.scss).
// The 450 ms ripple growth is Material's; it does not delay the tap: the action runs at the lift as today.
// Run: node test/polish1_press_browser.mjs (POLISH_LOOK=light for the other look).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { MAX_MS, diff, polish } from './support/polish1.mjs';

const LOOK = process.env.POLISH_LOOK || 'navy';
const EARLY_MS = 60; // the moment looked at: a ripple is a small disc then, a colour fade is the same everywhere
const FROM_POINT = 3; // mean colour difference (0..255) the pressed end leads the far end by
const ANSWERED = 2; // a held press is seen (a 12 % layer on our colours is 6..25)

const KINDS = [
	{ id: 'filled button', where: '#/', sel: '#page-main button.main' },
	{ id: 'tonal button', where: '#/', sel: '#sdisconnect' },
	{ id: 'chip', where: '#/', sel: '#skycompass' },
	{ id: 'Settings row', where: '#/settings', sel: '#page button.link' },
	{ id: 'menu row', where: 'menu', sel: '#menu nav a[data-page]' },
];

await polish(async ({ check, open }) => {
	const p = await open({ look: LOOK, connected: true });
	const pg = p.page;
	const hold = async (sel, fx) => {
		const loc = pg.locator(sel).locator('visible=true').first();
		await loc.scrollIntoViewIfNeeded();
		await pg.waitForTimeout(250);
		const box = await loc.boundingBox();
		const clip = { x: Math.round(box.x), y: Math.round(box.y), width: Math.floor(box.width), height: Math.floor(box.height) };
		const rest = await pg.screenshot({ clip });
		await pg.mouse.move(clip.x + clip.width * fx, clip.y + clip.height * 0.5);
		await pg.mouse.down();
		await pg.waitForTimeout(EARLY_MS);
		const paused = await pg.evaluate(() => {
			const all = document.getAnimations().filter((a) => a.playState === 'running');
			for (const a of all)
				a.pause();
			return all.length;
		});
		const early = await pg.screenshot({ clip });
		await pg.evaluate(() => {
			for (const a of document.getAnimations())
				if (a.playState === 'paused')
					a.play();
		});
		await pg.waitForTimeout(600);
		const held = await pg.screenshot({ clip });
		await pg.mouse.move(2, 2, { steps: 4 }); // off the control before the lift: no click
		await pg.mouse.up();
		await pg.waitForTimeout(350);
		return { clip, rest, early, held, paused };
	};
	for (const k of KINDS) {
		if (k.where === 'menu') {
			await p.go('#/');
			await pg.waitForTimeout(400);
			await pg.click('#menubtn');
			await pg.waitForTimeout(500);
		} else {
			await p.go(k.where);
			await pg.waitForTimeout(600);
		}
		const r = await hold(k.sel, 0.2);
		const w = r.clip.width, h = r.clip.height, pw = Math.max(8, Math.round(w * 0.1));
		const near = [Math.round(w * 0.2 - pw / 2), 2, pw, h - 4], far = [Math.round(w * 0.88 - pw / 2), 2, pw, h - 4];
		const [en, ef] = await diff(pg, r.rest, r.early, [near, far]);
		const [hn, hf] = await diff(pg, r.rest, r.held, [near, far]);
		check(hn.mean >= ANSWERED && hf.mean >= ANSWERED, `premise P02 [${k.id}]: held, the whole ${w} px surface looks pressed (changed by ${hn.mean} under the pointer, ${hf.mean} at the far end)`);
		check(en.mean - ef.mean >= FROM_POINT, `P02 [${k.id}] the press starts under the finger: ${EARLY_MS} ms in, the pointer's end changed by ${en.mean} and the far end by ${ef.mean} (wanted the pointer's end ahead by >= ${FROM_POINT}; ${r.paused} animations ran)`);
		if (k.where === 'menu') {
			await pg.keyboard.press('Escape');
			await pg.waitForTimeout(300);
		}
	}
	// an icon button is 48 px: it only has to answer at once
	await p.go('#/');
	await pg.waitForTimeout(500);
	const ib = await hold('#poscopy', 0.5);
	const [ie] = await diff(pg, ib.rest, ib.held, [[4, 4, ib.clip.width - 8, ib.clip.height - 8]]);
	check(ie.share >= 0.2, `P02 [icon button] keep: a held icon button shows a pressed disc (${Math.round(ie.share * 100)} % of its square changed)`);
	// a switch answers before the finger lifts
	await p.go('#/settings');
	await pg.waitForSelector('#page input[role=switch]');
	await pg.waitForTimeout(500);
	const was = await pg.locator('#page input[role=switch]').first().isChecked();
	const sw = await hold('#page input[role=switch]', 0.5);
	const [se] = await diff(pg, sw.rest, sw.held, [[0, 0, sw.clip.width, sw.clip.height]]);
	check(await pg.locator('#page input[role=switch]').first().isChecked() === was, 'premise P02 [switch]: a press that slid off did not change the switch');
	check(se.share >= 0.03, `P02 [switch] a pressed switch answers before the finger lifts (its handle grows): ${(se.share * 100).toFixed(1)} % of its picture changed while held (wanted >= 3 %)`);
	// what moves, moves on a chosen curve and is short
	for (const where of ['#/', '#/settings']) {
		await p.go(where);
		await pg.waitForTimeout(600);
		const t = await pg.evaluate(() => {
			const P = window.P;
			const out = { n: 0, ease: [], long: [] };
			const secs = (s) => Math.max(...s.split(',').map((x) => parseFloat(x) * (/ms$/.test(x.trim()) ? 1 : 1000)));
			const look = (e, pseudo) => {
				const s = getComputedStyle(e, pseudo);
				const ms = secs(s.transitionDuration);
				if (!(ms > 0))
					return;
				out.n++;
				const who = `${P.where(e).split(' < ')[0]}${pseudo || ''} (${s.transitionProperty} ${ms} ms)`;
				if (s.transitionTimingFunction.split(/,(?![^(]*\))/).some((f) => f.trim() === 'ease') && out.ease.length < 6)
					out.ease.push(who);
				if (ms + secs(s.transitionDelay) > 300 && out.long.length < 6)
					out.long.push(who);
			};
			for (const e of document.querySelectorAll('body *')) {
				if (!P.vis(e) || e.closest('#map, .maplibregl-map'))
					continue;
				look(e, null);
				look(e, '::before');
				look(e, '::after');
			}
			return out;
		});
		check(t.n > 0, `premise P02 [${where}]: ${t.n} things on the screen have a transition`);
		check(t.ease.length === 0, `P02 [${where}] what moves uses a chosen curve, not the browser's default "ease": ${t.ease.join('; ') || 'none on the default'}`);
		check(t.long.length === 0, `P02 [${where}] keep: no transition takes over ${MAX_MS} ms: ${t.long.join('; ') || 'none'}`);
	}
	await p.close();
});
