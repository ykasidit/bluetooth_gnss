// Polish review 1 (reviewer Fable), ux_parity/polish_matrix.md row P13: the connecting moment. The owner
// (2026-12-23): "instead of a normal basic progress bar, something more subtle yet not system default ... feel like
// from the manufacturer, not a custom app". Today: a grey ring with a blue quarter that turns once a second, the
// spinner of every web page, over the words; when the link comes up the screen is swapped in one frame.
// What is documented: Material 3 Expressive replaces the turning ring for waits under five seconds by a "loading
// indicator", a 38 px shape that morphs through a sequence inside an optional 48 px round container
// (material-components-android docs/components/LoadingIndicator.md); it shows an unspecified wait, never a share done.
// No public spec of a pairing screen of a Google app was found, so the picture itself is this app's own (my
// judgement): the receiver's icon in a round ground, soft rings going out from it (the app is calling the receiver),
// and when the link is up the state card's icon arrives with one short move.
// Checked as behaviour:
//   - the connecting picture holds a drawn icon (not a bare ring), with the name under it readable;
//   - what moves is transform / opacity only and calm: a loop of 1.5 s or longer (the spinner's is 1 s);
//   - it runs only while connecting: gone with the Connecting screen;
//   - with "remove animations" the icon is there and still;
//   - nothing claims a known amount (no progress bar, no percent);
//   - when the link comes up the state card's icon comes in once (<= 400 ms: a one-time moment, Material's
//     emphasized-decelerate cubic-bezier(0.05, 0.7, 0.1, 1), tokens/versions/v0_192/_md-sys-motion.scss), then is still.
// Not checked here: the picture when the app is in the background (a WebView draws no frame then).
// Run: node test/polish1_connecting_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { VIEW, brief, cheap, polish, record } from './support/polish1.mjs';

const LOOP_MS = 1500;
const ARRIVE_MS = 400;
const answers = { is_conn_thread_alive: () => window.__connecting === true, session_info: () => (window.__conn || window.__connecting ? { reconnect_secs: 15 } : null) };

const picture = () => {
	const P = window.P;
	const box = /** @type {HTMLElement} */ (document.querySelector('#connecting'));
	const name = /** @type {HTMLElement} */ (document.querySelector('#cname'));
	if (!P.vis(box))
		return { on: false };
	const icons = [...box.querySelectorAll('svg, img')].filter((i) => P.vis(i) && !i.closest('button')).map((i) => i.getBoundingClientRect());
	const run = P.running().filter((a) => /#connecting/.test(a.at));
	const moving = new Set(document.getAnimations().filter((a) => a.playState === 'running' && a.effect && a.effect.target).map((a) => a.effect.target));
	const words = [name, ...box.querySelectorAll('#clines p')].filter((e) => P.vis(e));
	return { on: true, icon: icons.some((r) => r.width >= 32 && r.height >= 32 && r.bottom <= name.getBoundingClientRect().top + 1), run,
		name: (name.textContent || '').trim(), solid: words.every((e) => P.alpha(e) === 1), still: words.every((e) => ![...moving].some((m) => m.contains(e))),
		ratio: Math.min(...words.map((e) => P.ratio(P.rgb(getComputedStyle(e).color), P.bg(e)))),
		amount: box.querySelectorAll('progress, [role=progressbar][aria-valuenow]').length + (/\d\s?%/.test(box.textContent || '') ? 1 : 0) };
};

await polish(async ({ check, open }) => {
	for (const reduced of [false, true]) {
		const p = await open({ answers, flags: { __connecting: true }, reduced });
		const pg = p.page;
		const tag = reduced ? 'P13 [remove animations]' : 'P13';
		await pg.waitForTimeout(600);
		const a = await pg.evaluate(picture);
		check(a.on && /Connecting/.test(a.name), `premise ${tag}: the Connecting screen is shown ("${a.name}")`);
		if (!a.on) {
			await p.close();
			continue;
		}
		check(a.icon, `${tag} the connecting picture holds a drawn icon of 32 px or more above the name (not a bare ring)`);
		check(a.solid && a.still && a.ratio >= 4.5 && a.amount === 0, `${tag} keep: the words are solid, not part of what moves, ${a.ratio}:1, and nothing claims a known amount (${a.amount} progress bars or percents)`);
		if (reduced)
			check(a.run.length === 0, `${tag} keep: nothing moves: ${brief(a.run)}`);
		else {
			check(a.run.length > 0 && a.run.every(cheap), `premise ${tag}: something moves while connecting, transform / opacity only: ${brief(a.run)}`);
			const fast = a.run.filter((x) => x.ms < LOOP_MS);
			check(fast.length === 0, `${tag} the movement is calm, a loop of ${LOOP_MS} ms or longer: ${a.run.map((x) => `${x.at.split(' < ')[0]} ${x.ms} ms`).join(', ')}`);
		}
		// the link comes up
		const r = await record(pg, () => ({ st: window.P.vis(document.querySelector('#status')), con: window.P.vis(document.querySelector('#connecting')),
			left: window.P.running().filter((x) => /#connecting/.test(x.at)).length }), 4500, async () => {
			await pg.evaluate(() => {
				window.__connecting = false;
				window.__conn = true;
			});
			await pg.waitForFunction(() => window.P.vis(document.querySelector('#status')), null, { timeout: 4000 }).catch(() => {});
			await p.send(VIEW);
		});
		const up = r.samples.find((s) => s.v.st);
		check(!!up, `premise ${tag}: the connected state card came ${up ? up.t : '?'} ms after the link`);
		const after = r.samples.filter((s) => up && s.t > up.t + 50);
		check(after.every((s) => !s.v.con && s.v.left === 0), `${tag} keep: the connecting movement ends with the Connecting screen`);
		const arrive = r.anims.filter((x) => /#status/.test(x.at) && up && x.t >= up.t - 20);
		if (reduced)
			check(arrive.length === 0, `${tag} keep: the state card arrives without movement: ${brief(arrive)}`);
		else {
			check(arrive.some((x) => x.end <= ARRIVE_MS) && arrive.every((x) => cheap(x) && !x.endless && x.end <= 600), // the position pulse (P14, <= 600 ms) may start here too
				`${tag} when the link comes up the state card's icon arrives with one short move (transform / opacity, <= ${ARRIVE_MS} ms): ${brief(arrive)}`);
			const end = await pg.evaluate(() => window.P.running().filter((x) => !/#map/.test(x.at)));
			check(end.length === 0, `${tag} keep: after it the screen is still: ${brief(end)}`);
		}
		await p.close();
	}
});
