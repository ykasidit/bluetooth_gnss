// Polish review 1 (reviewer Fable), ux_parity/polish_matrix.md row P01: every expander opens and closes with a short
// movement. The owner (2026-12-23): "in Gmail, when I press the name of the sender, there's a small arrow down ...
// when I press, that arrow turns around, a small animation to show it worked. Right now our app, when I press the
// expand some section, whatever section, is instant ... normal users will feel it's not polished, cheap".
// Today: the arrow of a fold turns (150 ms) but its rows appear and vanish in one frame and everything under them
// jumps; the (i) texts, "Why?" and "Send to the receiver" show and hide in one frame too.
// Wanted, for EVERY kind (the <details> folds of the main screen, Settings, Outputs and Setup's "Why?", the (i) info
// texts, a button that shows a panel), both ways:
//   - the height grows / shrinks over several frames, so what is below slides (never jumps), in 100..300 ms
//     (Material 3: medium2 = 300 ms is the longest of the medium set, standard easing cubic-bezier(0.2, 0, 0, 1):
//     material-web tokens/versions/v0_192/_md-sys-motion.scss; the owner: nothing over about 300 ms);
//   - the content fades in as it opens;
//   - an arrow turns half a turn (the folds have one); an expander without an arrow shows that it is open;
//   - a second tap during the movement is taken at once and wins (interruptible);
//   - with "remove animations" (prefers-reduced-motion) all of it is instant.
// Each expander found on the screens below is driven; a new kind joins by being on one of them (or add its screen).
// Run: node test/polish1_expand_browser.mjs (POLISH_LOOK=light for the other look; about a minute).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { MAX_MS, MIN_MS, between, polish, record } from './support/polish1.mjs';

const LOOK = process.env.POLISH_LOOK || 'navy';
const FRAMES = 3; // states between closed and open that were drawn
const SETTLE = MAX_MS + 60; // a frame or two of slack on a loaded machine
const INFO_MAX = 3; // (i) buttons driven per screen: they are one kind, made by one function

/** In the page: the expanders in sight, and what to measure for one. */
function tools() {
	const P = window.P;
	P.expanders = () => [...document.querySelectorAll('summary, button[aria-expanded]:not([aria-haspopup]), [role=button][aria-expanded]')]
		.filter((e) => e.id !== 'menubtn' && !e.closest('#menu') && P.vis(e) && !e.disabled);
	P.kind = (x) => (x.tagName === 'SUMMARY' ? 'fold' : x.getAttribute('aria-label') ? 'info' : 'panel');
	/** What grows: the fold itself, the row around a controlled text, else the card around the button. */
	P.root = (x) => {
		if (x.tagName === 'SUMMARY')
			return x.parentElement;
		const c = document.getElementById(x.getAttribute('aria-controls') || '');
		return c ? c.parentElement : x.closest('section, .card, main');
	};
	P.content = (x) => {
		if (x.tagName === 'SUMMARY')
			return [...x.parentElement.children].find((k) => k !== x) || null;
		return document.getElementById(x.getAttribute('aria-controls') || '');
	};
	P.isOpen = (x) => (x.tagName === 'SUMMARY' ? x.parentElement.open : x.getAttribute('aria-expanded') === 'true');
	const angle = (s) => {
		const st = getComputedStyle(s);
		let a = 0;
		const m = /matrix\(([^)]+)\)/.exec(st.transform);
		if (m) {
			const v = m[1].split(',').map(Number);
			a += Math.atan2(v[1], v[0]) * 180 / Math.PI;
		}
		if (st.rotate && st.rotate !== 'none')
			a += parseFloat(st.rotate);
		return Math.round(((a % 360) + 360) % 360);
	};
	P.sample = () => {
		const x = window.__x;
		const c = P.content(x);
		const shown = c && c.checkVisibility();
		return { h: Math.round(P.root(x).getBoundingClientRect().height * 10) / 10, a: shown ? P.alpha(c) : 0, open: P.isOpen(x),
			rot: [...x.querySelectorAll('svg')].map(angle), tint: getComputedStyle(x).color + getComputedStyle(x).backgroundColor };
	};
	P.name = (x) => ((x.getAttribute('aria-label') || x.textContent || '').trim().replace(/\s+/g, ' ').slice(0, 40));
}

const SCREENS = [
	{ id: 'ready', hash: '#/', connected: false },
	{ id: 'setup step open', hash: '#/', connected: false, flags: { __perm: 'ask' } },
	{ id: 'connected', hash: '#/', connected: true },
	{ id: 'Settings', hash: '#/settings', connected: true },
	{ id: 'Outputs', hash: '#/outputs', connected: true },
	{ id: 'Receiver data', hash: '#/rxdata', connected: true },
];

await polish(async ({ check, open }) => {
	const kinds = new Map();
	for (const sc of SCREENS) {
		const p = await open({ look: LOOK, connected: sc.connected, flags: sc.flags || {} });
		const pg = p.page;
		if (sc.hash !== '#/') {
			await p.go(sc.hash);
			await pg.waitForTimeout(700);
		}
		await pg.evaluate(tools);
		const list = await pg.evaluate(() => window.P.expanders().map((x) => ({ kind: window.P.kind(x), name: window.P.name(x), open: window.P.isOpen(x) })));
		let infos = 0;
		for (let i = 0; i < list.length; i++) {
			const x = list[i];
			if (x.open || (x.kind === 'info' && ++infos > INFO_MAX))
				continue;
			kinds.set(x.kind, (kinds.get(x.kind) || 0) + 1);
			const tag = `P01 [${sc.id}] ${x.kind} "${x.name}"`;
			const h = await pg.evaluateHandle((n) => {
				window.__x = window.P.expanders()[n];
				window.__x.scrollIntoView({ block: 'center' });
				return window.__x;
			}, i);
			await pg.waitForTimeout(150);
			const tap = () => h.asElement().click();
			const run = async () => {
				const r = await record(pg, () => window.P.sample(), 700, tap);
				const s = r.samples, a = s[0].v, z = s[s.length - 1].v;
				const mid = s.filter((f) => f.v.h > Math.min(a.h, z.h) + 1 && f.v.h < Math.max(a.h, z.h) - 1);
				const flip = s.find((f) => f.v.open !== a.open);
				const arrow = a.rot.findIndex((d, k) => Math.abs(Math.abs(d - z.rot[k]) - 180) <= 2);
				return { a, z, mid: mid.length, ms: mid.length && flip ? mid[mid.length - 1].t - flip.t : 0,
					fade: between(s, (v) => v.a, 0, 1).length, arrow, turning: arrow < 0 ? 0 : between(s, (v) => v.rot[arrow], a.rot[arrow], z.rot[arrow]).length };
			};
			// open
			const o = await run();
			if (!check(o.z.open && !o.a.open && o.z.h > o.a.h + 8, `premise ${tag}: a tap opens it, ${o.a.h} px -> ${o.z.h} px`)) {
				await h.dispose();
				continue;
			}
			check(o.mid >= FRAMES && o.ms >= MIN_MS - 40 && o.ms <= SETTLE,
				`${tag} opens over several frames, what is below slides: ${o.mid} frames between ${o.a.h} and ${o.z.h} px in ${o.ms} ms (wanted >= ${FRAMES} frames, ${MIN_MS}..${MAX_MS} ms)`);
			check(o.fade >= 2, `${tag} its content fades in: ${o.fade} frames between clear and solid (wanted >= 2)`);
			if (x.kind === 'fold')
				check(o.arrow >= 0 && o.turning >= 1, `${tag} keep: its arrow turns half a turn, seen turning (${o.arrow >= 0 ? `${o.a.rot[o.arrow]} -> ${o.z.rot[o.arrow]} deg, ${o.turning} frames between` : 'no arrow that turns: ' + JSON.stringify([o.a.rot, o.z.rot])})`);
			else
				check(o.arrow >= 0 || o.a.tint !== o.z.tint, `${tag} shows that it is open: an arrow turned, or the button's colour or ground changed (${o.arrow >= 0 ? 'arrow' : o.a.tint === o.z.tint ? 'no change' : 'changed'})`);
			// close
			const c = await run();
			check(!c.z.open && Math.abs(c.z.h - o.a.h) <= 1, `premise ${tag}: a second tap closes it, back to ${c.z.h} px`);
			check(c.mid >= FRAMES && c.ms >= MIN_MS - 40 && c.ms <= SETTLE,
				`${tag} closes over several frames: ${c.mid} frames between ${c.a.h} and ${c.z.h} px in ${c.ms} ms (wanted >= ${FRAMES} frames, ${MIN_MS}..${MAX_MS} ms)`);
			// a second tap during the movement
			const r = await record(pg, () => window.P.sample(), 700, async () => {
				await tap();
				await pg.waitForTimeout(70);
				await tap();
			});
			const flips = r.samples.filter((f, k) => k > 0 && f.v.open !== r.samples[k - 1].v.open);
			const end = r.samples[r.samples.length - 1].v;
			const top = Math.max(...r.samples.map((f) => f.v.h));
			check(flips.length === 2 && !end.open && Math.abs(end.h - o.a.h) <= 1 && flips[1].t - flips[0].t <= 200,
				`${tag} keep: a second tap during the opening is taken at once and wins: ${flips.length} changes${flips.length === 2 ? ` ${flips[1].t - flips[0].t} ms apart` : ''}, ends ${end.open ? 'open' : 'closed'} at ${end.h} px`);
			check(top < o.z.h - 1 || o.mid < FRAMES || (flips.length === 2 && flips[1].t - flips[0].t > o.ms * 0.7), `${tag} a tap during the opening turns it round where it is: the highest it got was ${top} px of ${o.z.h} px`);
			// remove animations
			await pg.emulateMedia({ reducedMotion: 'reduce' });
			const q = await run();
			const q2 = await run();
			await pg.emulateMedia({ reducedMotion: 'no-preference' });
			check(q.z.open && q.mid === 0 && q.fade === 0 && q2.mid === 0 && !q2.z.open,
				`${tag} keep: with "remove animations" it opens and closes in one frame (${q.mid} + ${q2.mid} frames between, ${q.fade} of fading)`);
			await h.dispose();
		}
		await p.close();
	}
	for (const k of ['fold', 'info', 'panel'])
		check((kinds.get(k) || 0) > 0, `premise P01: the screens hold expanders of the kind "${k}" (${kinds.get(k) || 0} driven)`);
	console.log('driven: ' + [...kinds].map(([k, n]) => `${n} ${k}`).join(', '));
});
