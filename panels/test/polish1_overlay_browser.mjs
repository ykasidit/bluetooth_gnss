// Polish review 1 (reviewer Fable), ux_parity/polish_matrix.md rows P08, P12: what comes over the page.
// P08 A dialog comes in (fade with a small rise or scale) while the shade behind it fades in; today both are there in
//     one frame. Material's dialog opens by sliding 50 px while its parts fade in and closes in 150 ms; shade 32 %
//     black; container corner 28 px, elevation level 3 (material-web dialog/internal/animations.ts,
//     tokens/versions/v0_192/_md-comp-dialog.scss). Material's 500 ms opening is too long for this app: 100..300 ms.
//     Closing is not held back: the dialog is gone within 200 ms of the tap and its answer is taken at once.
// P12 The short notice at the bottom comes up (fade + a few px) and fades away; today it appears and vanishes in one
//     frame. Material's snackbar: inverse surface, elevation level 3, 48 px high for one line
//     (tokens/versions/v0_192/_md-comp-snackbar.scss).
// Run: node test/polish1_overlay_browser.mjs (POLISH_LOOK=light for the other look; the notice stays up to 10 s).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { MAX_MS, between, brief, cheap, polish, record } from './support/polish1.mjs';

const LOOK = process.env.POLISH_LOOK || 'navy';
const FRAMES = 3;
const SLACK = 60;

await polish(async ({ check, open }) => {
	const p = await open({ look: LOOK, connected: true });
	const pg = p.page;
	// P08
	await p.go('#/settings');
	await pg.waitForSelector('#page [data-key="open_app"] button');
	await pg.waitForTimeout(500);
	const dlg = () => {
		const P = window.P;
		const d = /** @type {HTMLElement|null} */ (document.querySelector('dialog[open]'));
		if (!d)
			return { on: false, a: 0, shade: 0, y: 0, w: 0 };
		const r = d.getBoundingClientRect();
		const b = getComputedStyle(d, '::backdrop');
		const c = P.rgb(b.backgroundColor) || { a: 0 };
		return { on: true, a: P.alpha(d), shade: Math.round(c.a * Number(b.opacity) * 1000) / 1000, y: Math.round(r.top * 10) / 10, w: Math.round(r.width * 10) / 10 };
	};
	const o = await record(pg, dlg, 900, () => pg.locator('#page [data-key="open_app"] button:not([aria-expanded])').click());
	const on = o.samples.filter((s) => s.v.on);
	const z = on[on.length - 1]?.v;
	check(!!z && z.a === 1 && z.shade > 0.2, `premise P08: a dialog is open over a shade of ${z?.shade}`);
	const mid = on.filter((s) => s.v.a < 0.98 || Math.abs(s.v.y - z.y) > 0.5 || Math.abs(s.v.w - z.w) > 0.5);
	const ms = mid.length ? mid[mid.length - 1].t - on[0].t : 0;
	const da = o.anims.filter((a) => /dialog/.test(a.at));
	check(mid.length >= FRAMES && ms <= MAX_MS + SLACK, `P08 a dialog comes in over several frames: ${mid.length} frames part clear or off its place, ${ms} ms (wanted >= ${FRAMES} frames, <= ${MAX_MS} ms); animations: ${brief(da)}`);
	check(between(on, (v) => v.shade, 0, z.shade, 0.05).length >= 2, `P08 the shade behind a dialog fades in: ${between(on, (v) => v.shade, 0, z.shade, 0.05).length} frames between clear and ${z.shade} (wanted >= 2)`);
	check(da.every((a) => cheap(a) && !a.endless), `P08 keep: a dialog's entrance animates transform / opacity only: ${brief(da)}`);
	const first = await pg.evaluate(() => {
		const d = document.querySelector('dialog[open]');
		const b = [...d.querySelectorAll('button')].find((x) => /Cancel/.test(x.textContent || ''));
		const r = b.getBoundingClientRect();
		return { x: r.left + r.width / 2, y: r.top + r.height / 2 };
	});
	const c = await record(pg, dlg, 600, () => pg.mouse.click(first.x, first.y));
	const lastOn = c.samples.filter((s) => s.v.on).pop();
	const firstOff = c.samples.find((s) => !s.v.on);
	const solid = c.samples.filter((s) => s.v.on && s.v.a === 1).pop();
	check(!!firstOff && (!lastOn || !solid || lastOn.t - solid.t <= 200), `P08 keep: Cancel is taken at once, the dialog is gone within 200 ms (${lastOn && solid ? lastOn.t - solid.t : 0} ms of leaving)`);
	// P12
	await p.go('#/');
	await pg.waitForTimeout(600);
	const note = () => {
		const P = window.P;
		const n = /** @type {HTMLElement|null} */ (document.querySelector('#notice'));
		if (!n || !n.checkVisibility())
			return { on: false, a: 0, y: 0 };
		return { on: true, a: P.alpha(n), y: Math.round(n.getBoundingClientRect().top * 10) / 10, h: Math.round(n.getBoundingClientRect().height) };
	};
	const n = await record(pg, note, 11500, () => pg.click('#poscopy'));
	const shown = n.samples.filter((s) => s.v.on);
	const rest = shown.filter((s) => s.v.a === 1);
	check(rest.length > 30 && n.samples[n.samples.length - 1].v.on === false, `premise P12: a notice was shown (${shown.length ? shown[shown.length - 1].t - shown[0].t : 0} ms) and went away`);
	if (rest.length) {
		const y = rest[Math.floor(rest.length / 2)].v.y;
		const t1 = rest[0].t, t2 = rest[rest.length - 1].t;
		const inn = shown.filter((s) => s.t < t1 || (s.t < t1 + 400 && Math.abs(s.v.y - y) > 0.5));
		const out = shown.filter((s) => s.t > t2 && s.v.a < 0.98);
		check(inn.length >= FRAMES, `P12 the notice comes up over several frames: ${inn.length} frames part clear or below its place (wanted >= ${FRAMES})`);
		check(out.length >= FRAMES && out[out.length - 1].t - t2 <= MAX_MS + SLACK, `P12 the notice fades away: ${out.length} frames of fading${out.length ? ` in ${out[out.length - 1].t - t2} ms` : ''} (wanted >= ${FRAMES} frames, <= ${MAX_MS} ms)`);
		check(rest[0].v.h >= 48, `P12 the notice is 48 px high or more, as a one-line snackbar (${rest[0].v.h} px)`);
	}
	await p.close();
});
