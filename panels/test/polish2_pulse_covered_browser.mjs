// Polish review 2 (reviewer Fable) R2-03: no pulse is started for a state card nobody can see.
// app.js starts the position pulse (motion.js pulse(): element.animate on #sticon::after) at every new position
// whatever is on the screen. With a page over the main screen (Settings, the Map page a driver keeps open for hours),
// #page-main is display: none and the pulse is still made once a second: an animation with nothing to draw, kept
// running for 550 ms each. The brief of the touch: "stopped when hidden". Small in cost, and the fix is one line.
// Suggested: in pulse() and arrive(): return unless e.checkVisibility() and document.visibilityState === 'visible'.
// Run: node test/polish2_pulse_covered_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { VIEW, brief, polish, record } from './support/polish1.mjs';

const T0 = VIEW.view.params.ANY_rmc_ts + 60000;
const epoch = (i) => ({ ...VIEW, view: { ...VIEW.view, params: { ...VIEW.view.params, ANY_rmc_ts: T0 + i * 1000 } } });

await polish(async ({ check, open }) => {
	const p = await open({ connected: true });
	const pg = p.page;
	const feed = async (from) => {
		for (let i = from; i < from + 3; i++) {
			await p.send(epoch(i));
			await pg.waitForTimeout(1000);
		}
	};
	const seen = await record(pg, null, 3300, () => feed(0));
	const a = seen.anims.filter((x) => /#status/.test(x.at));
	check(a.length >= 2, `premise R2-03: on the main screen three new positions give pulses in the state card (${a.length})`);
	await p.go('#/settings');
	await pg.waitForTimeout(800);
	const covered = await record(pg, () => window.P.vis(document.querySelector('#status')), 3300, () => feed(10));
	const b = covered.anims.filter((x) => /#status|#page-main/.test(x.at));
	check(covered.samples.every((s) => s.v === false), 'premise R2-03: Settings is open, the state card is not drawn');
	check(b.length === 0, `R2-03 no pulse is started while the state card is covered by a page: ${b.length} animations in 3 s (${brief(b.slice(0, 2))})`);
	await p.close();
});
