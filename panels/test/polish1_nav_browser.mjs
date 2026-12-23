// Polish review 1 (reviewer Fable), ux_parity/polish_matrix.md rows P04, P05 and the keep rows K3, K4: moving
// between the app's places.
// P04 A page that opens comes in (a short fade with a small slide or scale), and Back brings the earlier one in the
//     same way; today one frame swaps the whole screen. Android's own guidance for a full-screen change inside an
//     app: a fade through, the leaving screen fades out and the entering one fades in, scale 100 % -> 90 % out and
//     110 % -> 100 % in (developer.android.com/design/ui/mobile/guides/patterns/predictive-back, "Motion specs");
//     Material's shared axis and fade through run 300 ms (material-components-android docs/theming/Motion.md).
//     Wanted: transform / opacity only, 100..300 ms; the bar's title readable at once.
// P05 The menu slides in from its edge while the shade behind it fades in, and both go back the same way; today both
//     appear and vanish in one frame. Material 3 modal navigation drawer: corner 16 px on its open end
//     (tokens/versions/v0_192/_md-comp-navigation-drawer.scss: container shape corner-large-end), shade = 32 % black
//     (docs/theming/Motion.md scrim #52000000). Standard easing in, accelerate out
//     (tokens/versions/v0_192/_md-sys-motion.scss).
// K3  keep: a tap during a movement is taken at once (a row of the page that is still coming in).
// K4  keep: Back during a movement ends on the right screen, whole and still.
// Run: node test/polish1_nav_browser.mjs (POLISH_LOOK=light for the other look).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { MAX_MS, MIN_MS, between, brief, cheap, polish, record } from './support/polish1.mjs';

const LOOK = process.env.POLISH_LOOK || 'navy';
const FRAMES = 3;
const SLACK = 60;

/** The open page's first row: where it is and how solid. */
const pageSample = () => {
	const P = window.P;
	const host = document.querySelector('#page');
	const main = document.querySelector('#page-main');
	const first = host && !host.hidden ? host.querySelector('main > *') : null;
	const m = main && !main.hidden ? main.querySelector('section:not([hidden])') : null;
	const e = first || m;
	if (!e)
		return { on: '', a: 0, x: 0, y: 0, w: 0 };
	const r = e.getBoundingClientRect();
	return { on: first ? 'page' : 'main', a: P.alpha(e), x: Math.round(r.left * 10) / 10, y: Math.round(r.top * 10) / 10, w: Math.round(r.width * 10) / 10, hash: location.hash };
};
/** Frames in which the entering screen was not yet at rest (part clear, or off its place / size). */
function entering(samples, on) {
	const mine = samples.filter((s) => s.v.on === on);
	if (!mine.length)
		return { n: 0, ms: 0 };
	const z = mine[mine.length - 1].v;
	const mid = mine.filter((s) => s.v.a < 0.98 || Math.abs(s.v.x - z.x) > 0.5 || Math.abs(s.v.w - z.w) > 0.5);
	return { n: mid.length, ms: mid.length ? mid[mid.length - 1].t - mine[0].t : 0, rest: z };
}
const onScreen = (a) => /#page|view-transition|html/.test(a.at + a.pseudo) && !/#menu|#scrim/.test(a.at);

await polish(async ({ check, open }) => {
	const p = await open({ look: LOOK, connected: true });
	const pg = p.page;
	// P04: a page opens
	const fwd = await record(pg, pageSample, 800, () => p.go('#/settings'));
	const e1 = entering(fwd.samples, 'page');
	const a1 = fwd.anims.filter(onScreen);
	check(fwd.samples[fwd.samples.length - 1].v.on === 'page', 'premise P04: Settings opened from the main screen');
	check((e1.n >= FRAMES && e1.ms >= MIN_MS - 40 && e1.ms <= MAX_MS + SLACK) || a1.some((a) => /view-transition/.test(a.pseudo) && a.end <= MAX_MS + SLACK),
		`P04 a page comes in over several frames: ${e1.n} frames in which its first row was part clear or off its place, ${e1.ms} ms (wanted >= ${FRAMES} frames, ${MIN_MS}..${MAX_MS} ms); animations on the screen: ${brief(a1)}`);
	check(a1.filter((a) => !/view-transition/.test(a.pseudo)).every(cheap) && a1.every((a) => !a.endless && a.end <= MAX_MS + SLACK),
		`P04 keep: what a page change animates is transform / opacity only and ends within ${MAX_MS} ms: ${brief(a1)}`);
	const title = await pg.evaluate(() => {
		const h = document.querySelector('#page .pagebar h1');
		return h ? { a: window.P.alpha(h), t: (h.textContent || '').trim() } : null;
	});
	check(title !== null && title.a === 1 && title.t !== '', `P04 keep: at rest the bar's title "${title?.t}" is solid`);
	// P04: Back
	const back = await record(pg, pageSample, 800, () => p.send({ k: 'back' }));
	const e2 = entering(back.samples, 'main');
	const a2 = back.anims.filter((a) => /#page-main|view-transition|html/.test(a.at + a.pseudo) && !/#menu|#scrim|#map/.test(a.at));
	check(back.samples[back.samples.length - 1].v.on === 'main', 'premise P04: Back returned to the main screen');
	check((e2.n >= FRAMES && e2.ms >= MIN_MS - 40 && e2.ms <= MAX_MS + SLACK) || a2.some((a) => /view-transition/.test(a.pseudo) && a.end <= MAX_MS + SLACK),
		`P04 Back brings the earlier screen in over several frames: ${e2.n} frames, ${e2.ms} ms (wanted >= ${FRAMES} frames, ${MIN_MS}..${MAX_MS} ms); animations: ${brief(a2)}`);
	// K3: a tap on a row of the page while it comes in
	await pg.waitForTimeout(400);
	await p.go('#/settings');
	const t0 = Date.now();
	await pg.locator('#page button.link').first().click({ timeout: 2000 }).catch(() => {});
	await pg.waitForTimeout(100);
	const k3 = await pg.evaluate(() => location.hash);
	check(/settings\/.+|#\/(?!settings$).+/.test(k3) && k3 !== '#/settings', `K3 keep: a tap on a row of a page that is still coming in opens it at once: ${Date.now() - t0} ms after opening Settings the address is ${k3}`);
	// K4: Back during the movement
	await pg.waitForTimeout(600);
	await p.go('#/');
	await pg.waitForTimeout(600);
	await p.go('#/settings');
	await pg.waitForTimeout(40);
	await p.send({ k: 'back' });
	await pg.waitForTimeout(700);
	const k4 = await pg.evaluate(() => {
		const P = window.P;
		const main = /** @type {HTMLElement} */ (document.querySelector('#page-main'));
		const st = document.querySelector('#status');
		return { hash: location.hash, main: !main.hidden, page: /** @type {HTMLElement} */ (document.querySelector('#page')).hidden, a: st ? P.alpha(st) : 0,
			x: st ? Math.round(st.getBoundingClientRect().left) : -1, run: P.running().filter((a) => !/#map/.test(a.at)).length };
	});
	check(k4.main && k4.page && k4.a === 1 && k4.run === 0 && k4.x >= 0 && k4.x <= 24,
		`K4 keep: Back 40 ms after a page began to open ends on the screen before it, whole and still (address ${k4.hash}, main shown ${k4.main}, state card solid ${k4.a} at x ${k4.x}, ${k4.run} animations still running)`);
	// P05: the menu
	await p.go('#/');
	await pg.waitForTimeout(500);
	const menuSample = () => {
		const P = window.P;
		const m = /** @type {HTMLElement} */ (document.querySelector('#menu'));
		const s = /** @type {HTMLElement} */ (document.querySelector('#scrim'));
		const mv = m.checkVisibility(), sv = s.checkVisibility();
		const c = P.rgb(getComputedStyle(s).backgroundColor) || { a: 0 };
		return { x: mv ? Math.round(m.getBoundingClientRect().left * 10) / 10 : null, w: Math.round(m.getBoundingClientRect().width), shade: sv ? Math.round(P.alpha(s) * c.a * 1000) / 1000 : 0,
			corner: getComputedStyle(m).borderTopRightRadius, open: document.querySelector('#menubtn').getAttribute('aria-expanded') === 'true' };
	};
	const mo = await record(pg, menuSample, 800, () => pg.click('#menubtn'));
	const end = mo.samples[mo.samples.length - 1].v;
	check(end.open && end.x === 0 && end.shade > 0.2, `premise P05: the menu is open at the left edge over a shade of ${end.shade}`);
	const slide = mo.samples.filter((s) => s.v.x !== null && s.v.x < -1);
	const fade = between(mo.samples, (v) => v.shade, 0, end.shade, 0.05);
	const dur = slide.length ? slide[slide.length - 1].t - slide[0].t : 0;
	check(slide.length >= FRAMES && dur <= MAX_MS + SLACK, `P05 the menu slides in from its edge: ${slide.length} frames with it part out of the screen (${slide.slice(0, 4).map((s) => s.v.x).join(', ')} px ...), ${dur} ms (wanted >= ${FRAMES} frames, <= ${MAX_MS} ms)`);
	check(fade.length >= FRAMES, `P05 the shade behind the menu fades in: ${fade.length} frames between clear and ${end.shade} (wanted >= ${FRAMES})`);
	check(end.shade >= 0.3 && end.shade <= 0.5, `P05 keep: the shade is 30..50 % black (Material: 32 %): ${end.shade}`);
	check(parseFloat(end.corner) >= 16, `P05 the menu's open end is rounded, 16 px or more (Material's drawer): ${end.corner}`);
	const mc = await record(pg, menuSample, 800, () => pg.mouse.click(end.w + 40, 450));
	const shut = mc.samples[mc.samples.length - 1].v;
	check(!shut.open && shut.x === null && shut.shade === 0, 'premise P05: a tap beside the menu closed it');
	const out = mc.samples.filter((s) => s.v.x !== null && s.v.x < -1);
	const fout = between(mc.samples, (v) => v.shade, 0, end.shade, 0.05);
	check(out.length >= FRAMES && fout.length >= FRAMES, `P05 the menu slides out and the shade fades out: ${out.length} frames part out of the screen, ${fout.length} frames of fading (wanted >= ${FRAMES} each)`);
	const flip = mc.samples.find((s) => !s.v.open);
	const gone = mc.samples.find((s) => s.v.x === null);
	check(flip && gone && gone.t - flip.t <= MAX_MS + SLACK, `P05 keep: the closing menu is gone within ${MAX_MS} ms of the tap (${flip && gone ? gone.t - flip.t : '?'} ms)`);
	// K3 for the menu: the page under a closing menu takes a tap at once
	await pg.click('#menubtn');
	await pg.waitForTimeout(500);
	await pg.mouse.click(end.w + 40, 450);
	await pg.waitForTimeout(30);
	const hit = await pg.evaluate(() => {
		const b = /** @type {HTMLElement} */ (document.querySelector('#menubtn'));
		const r = b.getBoundingClientRect();
		const e = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2);
		return { at: e ? window.P.where(e) : 'nothing', ok: !!e && b.contains(e) && !b.closest('[inert]') };
	});
	check(hit.ok, `K3 keep: 30 ms after the tap that closes the menu, a tap on the page reaches the page (at the menu button: ${hit.at})`);
	// the menu beside a wide screen does not move
	await p.close();
	const w = await open({ look: LOOK, connected: true, viewport: { width: 1280, height: 800 } });
	const wide = await record(w.page, () => window.P.running().filter((a) => /#menu|#scrim/.test(a.at)).length, 600, () => w.go('#/settings'));
	check(wide.samples.every((s) => s.v === 0) && await w.page.evaluate(() => document.querySelector('#menu').getBoundingClientRect().left === 0),
		'P05 keep: at 1280 px the menu stands beside the page and never moves');
	await w.close();
});
