// UI review round 2 (reviewer Fable) R2-09: a page opens with a line or two, the rest one tap away. Round 1 cut the
// Log's and Receiver data's opening text to two lines with the rest behind the info button; the same kind of text
// still stands whole on Output to other apps (6 lines at 360 px before the first switch, and 5-line notes between
// them) and Alarms (a 5-line note): the controls are pushed down and the page reads like a manual (owner: "text
// concise"; the matrix's limit for help text is 3 lines, ux_parity/ui_matrix.md "Limits"). Shorter wordings that stay
// true are in the matrix (texts 4, 12, 13); a "not yet tested" sentence stays, in its short form or one tap away.
// Left out on purpose: Share live's "Before you share" and Report an issue's text say what leaves the phone.
// Run: node test/review_ui2_intro_length_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { review } from './support/review_ui2.mjs';

const LINES = 3; // ui_matrix.md "Limits": help under a row; a page's opening text is the same kind of text

await review(async ({ check, open }) => {
	const p = await open({ connected: true });
	for (const [hash, name] of [['#/log', 'Log (round 1 shortened it: must keep passing)'], ['#/outputs', 'Output to other apps'], ['#/settings/alarms', 'Alarms']]) {
		await p.go(hash);
		await p.page.waitForTimeout(600);
		const long = await p.page.evaluate((max) => {
			const root = /** @type {HTMLElement} */ (document.querySelector('#page main'));
			const lines = (e) => {
				const r = document.createRange();
				r.selectNodeContents(e);
				const tops = [];
				for (const q of r.getClientRects())
					if (q.width > 0 && !tops.some((t) => Math.abs(t - q.top) < q.height / 2))
						tops.push(q.top);
				return tops.length;
			};
			const own = (e) => [...e.childNodes].filter((n) => n.nodeType === 3).map((n) => n.nodeValue).join('').trim();
			// text of its own, shown without a tap, that is not a control's label, a warning or a list of data
			return [...root.querySelectorAll('p, div, span')].filter((e) => own(e).length > 40 && e.checkVisibility() && !e.closest('button, label, [role=alert], pre, table, dialog'))
				.map((e) => ({ n: lines(e), t: own(e).slice(0, 48) })).filter((x) => x.n > max).map((x) => `${x.n} lines: "${x.t}..."`);
		}, LINES);
		check(long.length === 0, `${name}: no text standing on the page is longer than ${LINES} lines at 360 px; ${long.length} are: ${long.join(' | ')}`);
	}
	await p.close();
});
