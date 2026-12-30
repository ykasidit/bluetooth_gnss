// Headless-Chromium harness for the web screen's pages (phase 4): serves panels/, a fake Java shell that answers
// {k:"call"} from a table (a value, or a function of the args; a missing method answers not_implemented), records
// every message the page posts, and sends shell messages / channel events. Each test opens its own page.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createRequire } from 'node:module';
const require = createRequire(import.meta.url);
const { chromium } = require('playwright');

export const WEB = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..');
const TYPES = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.json': 'application/json' };

/** Start the server and browser. Returns { open(opts), close() }. route: (url, res) => true when it answered (a
 *  test's own tiles); args: Chromium's flags (a check that needs WebGL passes swiftshader's); exe (or
 *  OLD_CHROME): another Chromium, e.g. the oldest one the page runs on. */
export async function harness({ route = null, args = [], exe = process.env.OLD_CHROME || '' } = {}) {
	const srv = http.createServer((q, r) => {
		if (route && route(q.url.split('?')[0], r))
			return;
		const f = path.join(WEB, decodeURIComponent(q.url.split('?')[0].split('#')[0]));
		if (!f.startsWith(WEB) || !fs.existsSync(f) || fs.statSync(f).isDirectory()) {
			r.writeHead(404);
			r.end();
			return;
		}
		r.writeHead(200, { 'content-type': TYPES[path.extname(f)] || 'application/octet-stream' });
		r.end(fs.readFileSync(f));
	});
	await new Promise((ok) => srv.listen(0, '127.0.0.1', ok));
	const base = `http://127.0.0.1:${srv.address().port}/index.html`;
	const browser = await chromium.launch(exe ? { args: ['--no-sandbox', '--headless', '--hide-scrollbars', ...args], executablePath: exe } : { args });
	return {
		/** prefs: the stored settings; answers: method -> value or (args, prefs) => value (a thrown Error = an error
		 *  answer with its message as code); hash: the page address; viewport. */
		async open({ prefs = {}, answers = {}, hash = '', viewport = { width: 412, height: 900 }, lang = 'en-US', scale = 1 } = {}) {
			const ctx = await browser.newContext({ viewport, locale: lang, deviceScaleFactor: scale });
			const page = await ctx.newPage();
			if (exe) // what the CHECKS call and an old Chromium lacks; never anything the page calls (index.html puts that in place)
				await page.addInitScript(() => {
					Element.prototype.checkVisibility = Element.prototype.checkVisibility || function () {
						return this.getClientRects().length > 0 && getComputedStyle(this).visibility === 'visible';
					};
					Array.prototype.at = Array.prototype.at || function (i) { return this[i < 0 ? this.length + i : i]; };
				});
			const errors = [];
			page.on('pageerror', (e) => errors.push(String(e)));
			page.on('console', (m) => {
				if (m.type() === 'error')
					errors.push('console: ' + m.text());
			});
			const fns = {};
			for (const [k, v] of Object.entries(answers))
				if (typeof v === 'function')
					fns[k] = v.toString();
			const values = Object.fromEntries(Object.entries(answers).filter(([, v]) => typeof v !== 'function'));
			await page.addInitScript(({ prefs, values, fns }) => {
				const P = { ...prefs };
				const F = {};
				for (const [k, src] of Object.entries(fns))
					F[k] = (0, eval)('(' + src + ')'); // eslint-disable-line no-eval -- the test's own answer functions
				window.__prefs = P;
				window.__posted = [];
				window.__calls = [];
				const answer = (o) => window.btgnss.onmessage({ data: JSON.stringify(o) });
				window.btgnss = {
					onmessage: null,
					postMessage: (s) => {
						const m = JSON.parse(s);
						window.__posted.push(m);
						if (m.k !== 'call')
							return;
						window.__calls.push({ method: m.method, args: m.args });
						let r;
						try {
							if (m.method === 'prefs_all')
								r = { ok: true, value: { ...P } };
							else if (m.method === 'prefs_set' && Array.isArray(window.__prefsRefuse) && window.__prefsRefuse.includes(m.args.key))
								r = { ok: false, code: 'bad_pref', message: 'too_long' }; // a test's refusal of one key
							else if (m.method === 'prefs_set') {
								if (m.args.value === null)
									delete P[m.args.key];
								else
									P[m.args.key] = m.args.value;
								r = { ok: true, value: null };
							} else if (F[m.method])
								r = { ok: true, value: F[m.method](m.args, P) };
							else if (Object.prototype.hasOwnProperty.call(values, m.method))
								r = { ok: true, value: values[m.method] };
							else
								r = { ok: false, code: 'not_implemented', message: m.method };
						} catch (e) {
							r = { ok: false, code: String(e && e.message || e), message: '' };
						}
						if (r.value === '__never__')
							return; // a call Java does not answer
						setTimeout(() => answer({ k: 'answer', id: m.id, ...r }), 5);
					},
				};
			}, { prefs, values, fns });
			await page.goto(base + hash);
			await page.waitForFunction(() => window.__posted.some((m) => m.k === 'ready'));
			await page.waitForFunction(() => document.documentElement.dataset.navStarted === '1'); // app-start.js's steps ran
			const p = {
				page, errors,
				send: (o) => page.evaluate((s) => window.btgnss.onmessage({ data: s }), JSON.stringify(o)),
				event: (channel, data) => p.send({ k: 'event', channel, data }),
				calls: (method) => page.evaluate((mm) => window.__calls.filter((c) => !mm || c.method === mm), method),
				prefs: () => page.evaluate(() => ({ ...window.__prefs })),
				go: (h) => page.evaluate((x) => { location.hash = x; }, h),
				text: (sel) => page.locator(sel).innerText(),
				close: () => ctx.close(),
			};
			return p;
		},
		async close() {
			await browser.close();
			srv.close();
		},
	};
}
