// Polish review 1 (reviewer Fable), ux_parity/polish_matrix.md rows P03, P06, P07: depth.
// P03 Surfaces are told apart by tone in the dark look and by a soft two-layer shadow in the light one. Today a card
//     (#0a1626, L* 7.0) sits on the ground (#070f18, L* 4.1): 2.9 L* apart, and the bar, the menu and a dialog have the
//     card's colour too, so nothing is above anything; in the light look a card is darker than the ground and has no
//     shadow. Material 3: dark surface = tone 6, containers low / mid / high / highest = 10 / 12 / 17 / 22
//     (material-color-utilities typescript/dynamiccolor/color_spec_2021.ts), a filled card = highest, a dialog = high,
//     a modal drawer = low; "level 1" shadow = 0 1px 2px black 30 % + 0 1px 3px 1px black 15 %, level 3 (dialog) =
//     0 1px 3px 30 % + 0 4px 8px 3px 15 % (material-web elevation/internal/_elevation.scss).
// P06 The state card is the hero: its ground carries the state's colour (a tint, not a border) and its headline is the
//     largest words of the card; the tint follows the real state. Today it is one more card. Material's "container"
//     roles (a tinted ground with its own on-colour) do this for the one thing that matters; own judgement that the
//     state card is that thing.
// P07 The bar is flat while the page is at its top and lifts once the page is scrolled under it. Material 3 small top
//     app bar: container colour surface, on scroll surface-container + elevation level 2
//     (material-web tokens/versions/v0_192/_md-comp-top-app-bar-small.scss). Today it never changes.
// Run: node test/polish1_surface_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { LOOKS, VIEW, polish } from './support/polish1.mjs';

const CARD_TONE = 4; // L* a card stands above the ground in the dark look (Material: 6 -> 10..22; ours today 2.9)
const RAISED_TONE = 6; // a dialog (Material: 6 -> 17)
const MENU_TONE = 3; // the menu over the page (Material: 6 -> 10)
const SOFT = { alpha: 0.3, blur: 16 }; // a shadow layer: at most Material's key shadow (30 %), never a wide black blur
const TINT = 8; // rgb distance that reads as another ground

const surfaces = () => {
	const P = window.P;
	const one = (sel) => {
		const e = /** @type {HTMLElement|null} */ ([...document.querySelectorAll(sel)].find((x) => P.vis(x)) || null);
		if (!e)
			return null;
		const c = P.bg(e);
		return { hex: P.hex(c), tone: P.tone(c), shadow: P.shadows(e).filter((s) => !s.inset && s.alpha > 0), c };
	};
	const dim = [...document.querySelectorAll('#status .dim, #status #mockline')].find((x) => P.vis(x));
	return { ground: one('body'), card: one('#position'), menu: one('#menu'), dialog: one('dialog[open]'),
		dimRatio: dim ? P.ratio(P.rgb(getComputedStyle(dim).color), P.bg(dim)) : 0 };
};
const soft = (sh) => sh.length >= 2 && sh.every((s) => s.alpha <= SOFT.alpha && s.blur <= SOFT.blur);
const words = (sh) => (sh.length ? sh.map((s) => `${s.x} ${s.y} ${s.blur} ${s.spread} @${s.alpha}`).join(' + ') : 'no shadow');

await polish(async ({ check, open }) => {
	for (const look of LOOKS) {
		const p = await open({ look, connected: true });
		const pg = p.page;
		// P03: cards on the ground
		const a = await pg.evaluate(surfaces);
		check(a.card !== null && a.ground !== null && a.dimRatio >= 4.5, `premise P03 [${look}]: connected, a card ${a.card?.hex} on the ground ${a.ground?.hex}, small words ${a.dimRatio}:1`);
		if (look === 'navy')
			check(a.card.tone - a.ground.tone >= CARD_TONE, `P03 [navy] a card stands above the ground by tone: L* ${a.card.tone} on ${a.ground.tone}, ${(a.card.tone - a.ground.tone).toFixed(1)} apart (wanted >= ${CARD_TONE})`);
		else {
			check(a.card.tone >= a.ground.tone, `P03 [light] a card is not darker than the ground it lies on: L* ${a.card.tone} on ${a.ground.tone}`);
			check(soft(a.card.shadow), `P03 [light] a card has a soft shadow of two layers (each <= ${SOFT.alpha * 100} % black, blur <= ${SOFT.blur} px): ${words(a.card.shadow)}`);
		}
		// P07: the bar at the top and scrolled
		const bar = () => pg.evaluate(() => {
			const P = window.P;
			const e = /** @type {HTMLElement} */ ([...document.querySelectorAll('.pagebar, header')].find((x) => P.vis(x) && getComputedStyle(x).backgroundColor !== 'rgba(0, 0, 0, 0)'));
			const s = getComputedStyle(e);
			const c = P.bg(e);
			return { y: Math.round(window.scrollY), look: [s.backgroundColor, s.boxShadow, s.borderBottomWidth + ' ' + s.borderBottomColor].join(' | '), tone: P.tone(c),
				h: Math.round(e.getBoundingClientRect().height), top: Math.round(e.getBoundingClientRect().top), ground: P.tone(P.bg(document.body)) };
		});
		for (const where of ['main screen', 'Settings']) {
			if (where === 'Settings') {
				await p.go('#/settings');
				await pg.waitForSelector('#page .pagebar');
				await pg.waitForTimeout(400);
			}
			const top = await bar();
			await pg.evaluate(() => window.scrollTo(0, 400));
			await pg.waitForTimeout(500);
			const down = await bar();
			check(top.y === 0 && down.y >= 300 && down.top === 0, `premise P07 [${look}, ${where}]: the page scrolled ${down.y} px under a bar that stays at the top`);
			check(top.look !== down.look, `P07 [${look}, ${where}] the bar lifts once the page is scrolled under it (colour, shadow or edge changes): at the top "${top.look}", scrolled "${down.look}"`);
			check(top.h === down.h, `P07 [${look}, ${where}] keep: the bar keeps its height (${top.h} px, scrolled ${down.h} px): nothing below it moves`);
			if (look === 'navy')
				check(down.tone - down.ground >= MENU_TONE, `P07 [navy, ${where}] the lifted bar is lighter than the ground: L* ${down.tone} over ${down.ground} (wanted >= ${MENU_TONE} apart)`);
			await pg.evaluate(() => window.scrollTo(0, 0));
			await pg.waitForTimeout(300);
		}
		// P03: a dialog and the menu are above the cards
		await pg.locator('#page [data-key="open_app"] button:not([aria-expanded])').click();
		await pg.waitForSelector('dialog[open]');
		await pg.waitForTimeout(500);
		const d = await pg.evaluate(surfaces);
		check(d.dialog !== null, `premise P03 [${look}]: a dialog is open (${d.dialog?.hex})`);
		if (look === 'navy')
			check(d.dialog.tone - d.ground.tone >= RAISED_TONE, `P03 [navy] a dialog is the lightest surface: L* ${d.dialog.tone} over the ground's ${d.ground.tone} (wanted >= ${RAISED_TONE} apart)`);
		else
			check(soft(d.dialog.shadow), `P03 [light] a dialog casts a soft shadow of two layers: ${words(d.dialog.shadow)}`);
		await pg.keyboard.press('Escape');
		await p.go('#/');
		await pg.waitForTimeout(400);
		await pg.click('#menubtn');
		await pg.waitForTimeout(500);
		const m = await pg.evaluate(surfaces);
		check(m.menu !== null, `premise P03 [${look}]: the menu is open (${m.menu?.hex})`);
		if (look === 'navy')
			check(m.menu.tone - m.ground.tone >= MENU_TONE, `P03 [navy] the menu is lighter than the ground under it: L* ${m.menu.tone} over ${m.ground.tone} (wanted >= ${MENU_TONE} apart)`);
		else
			check(soft(m.menu.shadow), `P03 [light] the menu casts a soft shadow of two layers, not one wide black one: ${words(m.menu.shadow)}`);
		await pg.keyboard.press('Escape');
		await pg.waitForTimeout(400);
		// P06: the state card
		const hero = () => pg.evaluate(() => {
			const P = window.P;
			const st = /** @type {HTMLElement} */ (document.querySelector('#status'));
			const head = /** @type {HTMLElement} */ (document.querySelector('#headline'));
			const sizes = P.leaves(st).filter((e) => !e.closest('button')).map((e) => parseFloat(getComputedStyle(e).fontSize));
			return { bg: P.bg(st), hex: P.hex(P.bg(st)), other: P.bg(document.querySelector('#position')), words: (head.textContent || '').trim(),
				size: parseFloat(getComputedStyle(head).fontSize), biggest: Math.max(...sizes), ratio: P.ratio(P.rgb(getComputedStyle(head).color), P.bg(head)),
				small: Math.min(...P.leaves(st).map((e) => P.ratio(P.rgb(getComputedStyle(e).color), P.bg(e)))) };
		});
		const dist = (x, y) => Math.round(Math.hypot(x.r - y.r, x.g - y.g, x.b - y.b));
		const ok = await hero();
		await p.send({ ...VIEW, view: { ...VIEW.view, send: { state: 'noFix', age_s: 0.4, live: false, values_live: false, fix_word_live: true, pvt_off: '' }, mock_line: { kind: 'none' } } });
		await pg.waitForTimeout(500);
		const no = await hero();
		check(/Sending/.test(ok.words) && ok.words !== no.words, `premise P06 [${look}]: the state card says "${ok.words}", then "${no.words}"`);
		check(dist(ok.bg, ok.other) >= TINT, `P06 [${look}] the state card's ground differs from an ordinary card's: ${ok.hex}, ${dist(ok.bg, ok.other)} from the Position card (wanted >= ${TINT})`);
		check(dist(ok.bg, no.bg) >= TINT, `P06 [${look}] the state card's ground follows the state: "${ok.words}" ${ok.hex}, "${no.words}" ${no.hex}`);
		check(ok.size >= 20 && ok.size >= ok.biggest, `P06 [${look}] the headline is the card's largest words, 20 px or more: ${ok.size} px (largest in the card ${ok.biggest} px)`);
		check(ok.small >= 4.5 && no.small >= 4.5, `P06 [${look}] keep: every word of the state card reads at 4.5:1 or more in both states (${ok.small}:1, ${no.small}:1)`);
		await p.close();
	}
});
