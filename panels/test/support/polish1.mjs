// Shared by the polish1_*_browser.mjs checks (polish review 1, reviewer Fable; ux_parity/polish_matrix.md): a page in
// a look (navy / light), what a person sees as numbers (colours as CIE L*, shadows, radii, type sizes) and what moves
// (a recorder that samples a function every frame and lists every animation the page ran meanwhile: CSS transitions,
// CSS animations, element.animate() and view transitions all show in document.getAnimations()). The checks read
// behaviour only: a tone, a rectangle, a frame, an animation's properties and length; never a class or a file.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PREFS, review, VIEW } from './review_ui2.mjs';

export { VIEW };
export const LOOKS = ['navy', 'light'];
/** Motion bounds (ms). MAX: the owner's "nothing over about 300 ms" and Material's medium2 (300 ms, the longest of
 *  the medium set, material-web tokens/versions/v0_192/_md-sys-motion.scss); MIN: under short2 (100 ms) a move is a jump. */
export const MAX_MS = 300;
export const MIN_MS = 100;

/** In the page: window.P with the measuring functions. */
export function lib() {
	const P = {};
	P.rgb = (c) => {
		const m = /rgba?\(([^)]+)\)/.exec(c || '');
		if (!m)
			return null;
		const p = m[1].split(/[ ,/]+/).map(Number);
		return { r: p[0], g: p[1], b: p[2], a: p.length > 3 ? p[3] : 1 };
	};
	const lin = (v) => {
		v /= 255;
		return v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4;
	};
	P.lum = (c) => 0.2126 * lin(c.r) + 0.7152 * lin(c.g) + 0.0722 * lin(c.b);
	/** CIE L* (0 black .. 100 white): the "tone" of Material's colour roles. */
	P.tone = (c) => {
		const y = P.lum(c);
		return Math.round((y > 0.008856 ? 116 * Math.cbrt(y) - 16 : 903.3 * y) * 10) / 10;
	};
	P.ratio = (a, b) => {
		const x = P.lum(a), y = P.lum(b);
		return Math.round((Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05) * 100) / 100;
	};
	/** The colour behind e: the first opaque background up the tree, layers of part-clear colour mixed over it. */
	P.bg = (e) => {
		const over = [];
		let base = { r: 255, g: 255, b: 255, a: 1 };
		for (let x = e; x; x = x.parentElement) {
			const c = P.rgb(getComputedStyle(x).backgroundColor);
			if (!c || c.a === 0)
				continue;
			if (c.a >= 0.99) {
				base = c;
				break;
			}
			over.push(c);
		}
		for (const c of over.reverse())
			base = { r: c.r * c.a + base.r * (1 - c.a), g: c.g * c.a + base.g * (1 - c.a), b: c.b * c.a + base.b * (1 - c.a), a: 1 };
		return { r: Math.round(base.r), g: Math.round(base.g), b: Math.round(base.b), a: 1 };
	};
	P.hex = (c) => '#' + [c.r, c.g, c.b].map((v) => Math.round(v).toString(16).padStart(2, '0')).join('');
	P.dist = (a, b) => Math.round(Math.hypot(a.r - b.r, a.g - b.g, a.b - b.b));
	/** The layers of a box-shadow: [{ x, y, blur, spread, alpha, inset }]. */
	P.shadows = (e) => {
		const s = getComputedStyle(e).boxShadow;
		if (!s || s === 'none')
			return [];
		return s.split(/,(?![^(]*\))/).map((part) => {
			const col = P.rgb(part) || { a: 1 };
			const n = part.replace(/rgba?\([^)]*\)/, '').trim().split(/\s+/).filter((x) => /px$|^0$/.test(x)).map((x) => parseFloat(x));
			return { x: n[0] || 0, y: n[1] || 0, blur: n[2] || 0, spread: n[3] || 0, alpha: col.a, inset: /inset/.test(part) };
		});
	};
	P.vis = (e) => {
		if (!(e instanceof Element) || e.closest('[hidden]') || !e.checkVisibility())
			return false;
		const r = e.getBoundingClientRect();
		const s = getComputedStyle(e);
		return r.width >= 1 && r.height >= 1 && s.visibility !== 'hidden' && Number(s.opacity) > 0.05;
	};
	P.own = (e) => [...e.childNodes].filter((n) => n.nodeType === 3).map((n) => n.nodeValue).join('').trim();
	/** Visible html elements with words of their own. */
	P.leaves = (root) => [...(root || document.body).querySelectorAll('*')].filter((e) => !(e instanceof SVGElement) && !['OPTION', 'SCRIPT', 'STYLE'].includes(e.tagName) &&
		P.own(e) !== '' && P.vis(e));
	/** How see-through e is drawn: its own opacity times every ancestor's. */
	P.alpha = (e) => {
		let a = 1;
		for (let x = e; x; x = x.parentElement)
			a *= Number(getComputedStyle(x).opacity);
		return Math.round(a * 1000) / 1000;
	};
	P.where = (e) => {
		const out = [];
		for (let x = e; x && x !== document.documentElement; x = x.parentElement)
			out.push(x.id ? '#' + x.id : x.tagName.toLowerCase());
		return out.join(' < ') || 'html';
	};
	const SKIP = new Set(['offset', 'easing', 'composite', 'computedOffset']);
	/** One animation as plain data: where it runs, what it changes, how long. */
	P.anim = (a) => {
		const e = a.effect;
		const t = e ? e.getComputedTiming() : {};
		const kf = e && typeof e.getKeyframes === 'function' ? e.getKeyframes() : [];
		const props = [...new Set(kf.flatMap((k) => Object.keys(k).filter((x) => !SKIP.has(x))))];
		const tg = e && e.target || null;
		return { at: tg ? P.where(tg) : '', pseudo: e && e.pseudoElement || '', props, ms: Number(t.duration) || 0, delay: t.delay || 0,
			end: t.endTime === Infinity ? -1 : Math.round(Number(t.endTime) || 0), endless: t.iterations === Infinity, state: a.playState,
			ease: [...new Set(kf.map((k) => k.easing).concat(t.easing ? [t.easing] : []))].filter((x) => x && x !== 'linear'),
			kind: a.constructor.name, name: a.animationName || a.transitionProperty || '' };
	};
	/** Every animation that runs now (not the ones that ended or wait paused). */
	P.running = () => document.getAnimations().filter((a) => a.playState === 'running').map(P.anim);
	/** Record for ms: fn() every frame and each animation the page starts. window.__rec when done. */
	P.record = (src, ms) => {
		const fn = src ? (0, eval)('(' + src + ')') : () => null; // eslint-disable-line no-eval -- the check's own sampler
		const seen = new Map();
		const samples = [];
		const t0 = performance.now();
		window.__rec = null;
		const step = () => {
			const t = Math.round(performance.now() - t0);
			let v = null;
			try {
				v = fn();
			} catch (e) {
				v = { error: String(e) };
			}
			samples.push({ t, v });
			for (const a of document.getAnimations())
				if (!seen.has(a))
					seen.set(a, { ...P.anim(a), t });
			if (t < ms)
				requestAnimationFrame(step);
			else
				window.__rec = { samples, anims: [...seen.values()] };
		};
		step();
	};
	window.P = P;
}

/** Record while act() runs: { samples: [{ t, v }], anims: [...] }. fn: a function run in the page every frame. */
export async function record(page, fn, ms, act) {
	await page.evaluate(([src, n]) => window.P.record(src, n), [fn ? fn.toString() : '', ms]);
	await act();
	await page.waitForFunction(() => window.__rec !== null, null, { timeout: ms + 5000 });
	return page.evaluate(() => window.__rec);
}

/** The values between the first and the last one: how many frames showed a state between the two ends. */
export function between(samples, pick, from, to, eps = 0.02) {
	const lo = Math.min(from, to), hi = Math.max(from, to), d = (hi - lo) * eps;
	return samples.map((s) => pick(s.v)).filter((x) => typeof x === 'number' && x > lo + d && x < hi - d);
}

/** Animations that only change what the compositor can do alone (no layout, no paint of the page). */
export const CHEAP = new Set(['opacity', 'transform', 'translate', 'scale', 'rotate']);
export const cheap = (a) => a.props.length > 0 && a.props.every((x) => CHEAP.has(x));
export const brief = (list) => list.map((a) => `${a.at}${a.pseudo} [${a.props.join(' ')}] ${a.endless ? 'endless' : a.end + ' ms'}`).join('; ') || 'none';

/** Runs body({ check, open, h }) like review(); open({ look, connected, viewport, lang, reduced, prefs, flags, answers }) gives a page with window.P. */
export async function polish(body) {
	await review(async (t) => {
		const open = async ({ look = 'navy', reduced = false, prefs = {}, answers = null, ...rest } = {}) => {
			let p;
			if (answers) { // a check's own Java answers (a connect that is on its way): opened as review_ui2's open does
				p = await t.h.open({ prefs: { ...PREFS, app_lang: rest.lang || 'en', app_theme: look, ...prefs }, answers: { ...ANSWERS, ...answers }, viewport: rest.viewport || { width: 412, height: 900 },
					lang: rest.lang === 'ja' ? 'ja-JP' : 'en-US' });
				await p.page.route(/^https:/, (r) => r.abort());
				await p.page.evaluate((f) => Object.assign(window, f), rest.flags || {});
				await p.page.waitForTimeout(2400);
			} else
				p = await t.open({ viewport: { width: 412, height: 900 }, ...rest, prefs: { app_theme: look, ...prefs } });
			if (reduced)
				await p.page.emulateMedia({ reducedMotion: 'reduce' });
			await p.page.evaluate(lib);
			await p.page.waitForTimeout(600); // the pulse of the opening's own position is over
			return p;
		};
		await body({ ...t, open });
	});
}

/** How much two pictures of one box differ in each patch [x, y, w, h] (px of the box): the mean difference per colour
 *  channel (0..255) and the share of pixels that changed at all. Decoded in the page (a canvas), no library. */
export async function diff(page, a, b, patches) {
	return page.evaluate(async ([x, y, ps]) => {
		const load = async (b64) => {
			const img = new Image();
			img.src = 'data:image/png;base64,' + b64;
			await img.decode();
			const c = document.createElement('canvas');
			c.width = img.width;
			c.height = img.height;
			const g = c.getContext('2d');
			g.drawImage(img, 0, 0);
			return g;
		};
		const ga = await load(x), gb = await load(y);
		return ps.map(([px, py, w, h]) => {
			const da = ga.getImageData(px, py, w, h).data, db = gb.getImageData(px, py, w, h).data;
			let sum = 0, changed = 0;
			for (let i = 0; i < da.length; i += 4) {
				const d = Math.abs(da[i] - db[i]) + Math.abs(da[i + 1] - db[i + 1]) + Math.abs(da[i + 2] - db[i + 2]);
				sum += d;
				if (d > 12)
					changed++;
			}
			return { mean: Math.round(sum / (da.length / 4) / 3 * 10) / 10, share: Math.round(changed / (da.length / 4) * 1000) / 1000 };
		});
	}, [a.toString('base64'), b.toString('base64'), patches]);
}
