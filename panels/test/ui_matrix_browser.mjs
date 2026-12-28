// UX item matrix as checks (ux_parity/ui_matrix.md): one named check per row that the screen fails today or must keep.
// Each check reads what a person sees or does (geometry, computed style, accessible names, visible text, taps), never
// a class name or a source string. The ids in ANCHORS only find a region to measure; a redesign that renames one
// changes it here. Prints "ok: <row> ..." / "FAIL: <row> [<run>] ...", exit code 1 on any FAIL.
// node test/ui_matrix_browser.mjs            every row
// UI_ONLY=S03,I01 node test/...              some rows; UI_KEEP=1 prints only the rows that must keep passing
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const ANCHORS = {
	connect: '#connect', menubtn: '#menubtn', menu: '#menu', status: '#status', glance: '#glance', sub: '#page',
	corrections: '#corrections', copy: '#poscopy', fix: '#fixbadge', checklist: '#checklist',
};
const RUNS = [
	{ id: 'en 360x640', lang: 'en', w: 360, h: 640, theme: 'navy' },
	{ id: 'ja 360x640', lang: 'ja', w: 360, h: 640, theme: 'navy' },
	{ id: 'zh-CN 360x640', lang: 'zh-CN', w: 360, h: 640, theme: 'navy' },
	{ id: 'zh-HK 412x900 light', lang: 'zh-HK', w: 412, h: 900, theme: 'light' },
	{ id: 'en 412x900', lang: 'en', w: 412, h: 900, theme: 'navy' },
	{ id: 'ja 412x900 light', lang: 'ja', w: 412, h: 900, theme: 'light' },
	{ id: 'en 1280x800', lang: 'en', w: 1280, h: 800, theme: 'navy', tablet: true },
];
// Limits, each with its reason in ux_parity/ui_matrix.md ("Limits").
const L = {
	barBottom: 64, firstContent: 72, dashRows: 3, mainScreens: 3, hubScreens: 2, helperLines: 3, minFont: 11, glanceValue: 24,
	margin: 16, target: 48, filled: 3, contrast: 4.5, gap: 480, firstWordsEn: 70, firstCharsJa: 180, logFont: 12, sysColours: 3,
	corrOffHeight: 120, switchRatio: 1.5, icon: 18, taps: 2,
};

const answers = {
	permissions_state: () => ({ missing: window.__granted ? [] : ['android.permission.BLUETOOTH_CONNECT'], blocked: false }),
	request_permissions: () => {
		window.__granted = true;
		return true;
	},
	is_bluetooth_on: true, is_mock_location_enabled: true, battery_optimization_ignored: true, dev_options_enabled: true,
	get_last_end: { reason: '', ts: 0 }, clear_last_end: true, alarm_status: { active: [], silenced: false },
	ntrip_status: () => (window.__conn ? { session_on: false } : {}), is_ntrip_connected: false, get_ntrip_cb_count: 0,
	get_log_dir: '/data/log', dlog: null, keep_screen_on: null, demo_session: '', is_conn_thread_alive: false, is_auto_reconnecting: false,
	session_info: () => (window.__conn ? { reconnect_secs: 15 } : null),
	get_bd_list: () => (window.__paired ? [{ addr: '00:11:22:33:44:55', name: 'Garmin GLO 2', major_class: -1, spp: true, type: 1 }] : []),
	get_bd_map: () => (window.__paired ? { '00:11:22:33:44:55': 'Garmin GLO 2' } : {}),
	view_clear_trip: null, is_bt_connected: () => window.__conn === true,
	connect: () => {
		window.__conn = true;
		return true;
	},
	disconnect: () => {
		window.__conn = false;
		return true;
	},
	files_list: [], usable_bytes: 5000000000, app_info: { version: '2026.12.201', build: '202612201' }, open_url: true,
	managed_config: {}, geoid_info: null, list_launchable_apps: [], usb_devices: [], list_serial_ports: [], rx_tap_open: true,
	rx_tap_poll: { reads: [], dropped: 0 }, rx_tap_close: true, nmea_out_status: {}, view_track: { rows: [] }, view_samples: { rows: [] },
	compass_declination: null, settings_args: true, setLiveArgs: true, set_alarms: true, set_experimental: true, set_app_lang: true,
	file_read: () => {
		throw new Error('not_found');
	},
	is_mock_location_app: true, mock_location_app_set: true,
};
const SATS = [];
for (const [sys, n] of [['GP', 9], ['GL', 6], ['GA', 7], ['GB', 8]])
	for (let i = 1; i <= n; i++)
		SATS.push({ sys, prn: i * 3, el: (i * 17) % 85 + 3, az: (i * 67 + n * 30) % 360, cn0: 22 + (i * 7) % 26, used: i % 3 !== 0 });
// an everyday receiver: a fix, no RTK, no DOP, no geoid separation (a Garmin GLO class receiver sends these as empty)
const VIEW = {
	view_v: 1, send: { state: 'sending', age_s: 0.4, live: true, values_live: true, fix_word_live: true, pvt_off: '' },
	mock_line: { kind: 'sent', ago_s: 0.4 }, held_kmh: 0, position_live: true,
	sats: { list: SATS, stale: false, used_prns: [], no_gsv: false }, pos: { marker: [13.7, 100.5] },
	params: { lat: 13.7, lon: 100.5, ANY_fix_quality: 4, n_sats: 9, mock_location_set_accuracy: 0.02, speed_kmh: 12.3, ANY_alt: 4.5,
		ANY_rmc_ts: Date.UTC(2026, 11, 20, 1, 2, 3), rx_model: 'ZED-F9P', rx_protver: '27.31' },
	track: {}, trip: { distance_m: 2500, session_ms: 65000, moving_ms: 60000, avg_moving_speed: 10, max_speed: 20, ascent_m: 12, descent_m: 3 }, samples: {},
};

// What the checks measure, in the page. Everything is geometry, computed style or text.
function lib() {
	const U = {};
	U.vis = (e) => {
		if (!(e instanceof Element) || e.closest('[hidden]') || !e.checkVisibility())
			return false; // checkVisibility: the inside of a closed <details> still has a size in Chrome
		const r = e.getBoundingClientRect();
		if (r.width < 1 || r.height < 1)
			return false;
		const s = getComputedStyle(e);
		return s.visibility !== 'hidden' && s.display !== 'none' && Number(s.opacity) > 0.05;
	};
	U.inView = (e) => {
		const r = e.getBoundingClientRect();
		return r.bottom > 0 && r.top < innerHeight && r.right > 0 && r.left < innerWidth;
	};
	U.own = (e) => [...e.childNodes].filter((n) => n.nodeType === 3).map((n) => n.nodeValue).join('').trim();
	U.scope = () => {
		const d = [...document.querySelectorAll('dialog[open]')].pop();
		return d || document.body;
	};
	/** Visible elements that carry text of their own (not svg text, not options of a closed select). */
	U.leaves = (root) => [...(root || U.scope()).querySelectorAll('*')].filter((e) => !(e instanceof SVGElement) && e.tagName !== 'OPTION' &&
		e.tagName !== 'SCRIPT' && e.tagName !== 'STYLE' && U.own(e) !== '' && U.vis(e));
	U.lines = (e) => {
		const r = document.createRange();
		r.selectNodeContents(e);
		const tops = [];
		for (const q of r.getClientRects())
			if (q.width > 0 && !tops.some((t) => Math.abs(t - q.top) < q.height / 2))
				tops.push(q.top);
		return tops.length;
	};
	const rgb = (c) => {
		const m = /rgba?\(([^)]+)\)/.exec(c);
		if (!m)
			return null;
		const p = m[1].split(/[ ,/]+/).map(Number);
		return { r: p[0], g: p[1], b: p[2], a: p.length > 3 ? p[3] : 1 };
	};
	U.bg = (e) => {
		for (let x = e; x; x = x.parentElement) {
			const c = rgb(getComputedStyle(x).backgroundColor);
			if (c && c.a > 0.5)
				return c;
		}
		return rgb(getComputedStyle(document.documentElement).backgroundColor) || { r: 255, g: 255, b: 255, a: 1 };
	};
	const lum = (c) => {
		const f = (v) => {
			v /= 255;
			return v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4;
		};
		return 0.2126 * f(c.r) + 0.7152 * f(c.g) + 0.0722 * f(c.b);
	};
	U.ratio = (a, b) => {
		const x = lum(a), y = lum(b);
		return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
	};
	U.rgb = rgb;
	/** A drawn icon (svg or picture) at least n px wide inside e. */
	U.icon = (e, n) => [...e.querySelectorAll('svg, img')].some((i) => {
		const r = i.getBoundingClientRect();
		return r.width >= n && r.height >= n && getComputedStyle(i).visibility !== 'hidden';
	});
	U.name = (e) => {
		const l = e.getAttribute('aria-label');
		if (l)
			return l.trim();
		const by = e.getAttribute('aria-labelledby');
		if (by)
			return by.split(/\s+/).map((i) => (document.getElementById(i) || { textContent: '' }).textContent).join(' ').trim();
		return (e.innerText || e.getAttribute('title') || '').trim();
	};
	U.say = (e) => (U.name(e) || e.tagName).replace(/\s+/g, ' ').slice(0, 40);
	const glyph = (t) => /^[^\p{L}\p{N}\s]$/u.test(t) || /^[<>+\-xX|]$/.test(t);
	/** Controls whose whole visible label is one typed character standing in for an icon ("<", "+", a box-drawing sign). */
	U.glyphs = (root) => [...(root || U.scope()).querySelectorAll('button, a, summary, [role=button]')].filter((e) => U.vis(e) && glyph((e.innerText || '').trim()))
		.map((e) => JSON.stringify(e.innerText.trim()) + ' (' + U.say(e) + ')');
	/** The same, drawn by the style sheet before or after a control's words. */
	U.pseudoGlyphs = (root) => {
		const out = [];
		for (const e of (root || U.scope()).querySelectorAll('button, a, summary'))
			if (U.vis(e))
				for (const p of ['::before', '::after']) {
					const c = getComputedStyle(e, p).content;
					const m = /^"(.*)"$/.exec(c);
					if (m && glyph(m[1]))
						out.push(JSON.stringify(m[1]) + ' beside "' + U.say(e) + '"');
				}
		return out;
	};
	/** Rows a person taps that span the screen (menu rows, list rows). */
	U.rows = (root) => [...root.querySelectorAll('button, a')].filter((e) => U.vis(e) && e.getBoundingClientRect().width >= root.getBoundingClientRect().width * 0.7);
	U.noLead = (rows, n) => rows.filter((e) => ![...e.querySelectorAll('svg, img')].some((i) => {
		const r = i.getBoundingClientRect(), q = e.getBoundingClientRect();
		return r.width >= n && r.left - q.left < 64;
	})).map(U.say);
	U.tall = (root, max) => U.leaves(root).filter((e) => !e.closest('button, a, summary, select, h1, h2, pre, [role=log]') && U.lines(e) > max)
		.map((e) => U.lines(e) + ' lines: "' + U.own(e).slice(0, 36) + '..."');
	U.small = (root, min) => U.leaves(root).filter((e) => parseFloat(getComputedStyle(e).fontSize) < min)
		.map((e) => getComputedStyle(e).fontSize + ' "' + U.own(e).slice(0, 20) + '"');
	U.targets = (root, min) => [...(root || U.scope()).querySelectorAll('button, a[href], select, summary, input:not([type=checkbox]):not([type=radio]), textarea')]
		.filter((e) => U.vis(e) && !e.closest('.maplibregl-ctrl-attrib') && e.getBoundingClientRect().height < min - 0.5) // the map library's own credit control is left out
		.map((e) => Math.round(e.getBoundingClientRect().height) + ' px ' + e.tagName.toLowerCase() + ' "' + U.say(e) + '"');
	U.lowContrast = (root, min) => U.leaves(root).filter((e) => {
		for (let x = e; x; x = x.parentElement)
			if (Number(getComputedStyle(x).opacity) < 1)
				return false; // a value drawn as old on purpose
		const c = rgb(getComputedStyle(e).color);
		return c && U.inView(e) && U.ratio(c, U.bg(e)) < min;
	}).map((e) => U.ratio(rgb(getComputedStyle(e).color), U.bg(e)).toFixed(2) + ' "' + U.own(e).slice(0, 24) + '"');
	/** A button drawn as a filled shape: its own background stands out from what it lies on (3:1, WCAG 1.4.11). */
	U.filled = (e, min) => {
		const own = rgb(getComputedStyle(e).backgroundColor);
		return !!own && own.a > 0.5 && !!e.parentElement && U.ratio(own, U.bg(e.parentElement)) >= min;
	};
	U.overflowX = () => document.documentElement.scrollWidth - innerWidth;
	U.clipped = (root) => U.leaves(root).filter((e) => {
		const s = getComputedStyle(e);
		return s.textOverflow === 'ellipsis' && e.scrollWidth > e.clientWidth + 1;
	}).map(U.say);
	window.__ux = U;
}

const results = new Map(); // row -> { title, keep, fails: [] , runs }
function note(row, title, keep, run, ok, detail) {
	if (!results.has(row))
		results.set(row, { title, keep, fails: [], runs: 0, seen: '' });
	const r = results.get(row);
	r.runs++;
	if (!ok)
		r.fails.push(`[${run.id}] ${detail}`);
	else if (detail && !r.seen)
		r.seen = detail;
}
const few = (a, n = 3) => a.slice(0, n).join('; ') + (a.length > n ? `; and ${a.length - n} more` : '');

async function drive(h, run) {
	const p = await h.open({ prefs: { app_lang: run.lang, app_theme: run.theme }, answers, viewport: { width: run.w, height: run.h }, lang: run.lang === 'ja' ? 'ja-JP' : run.lang.startsWith('zh') ? run.lang : 'en-US' });
	const pg = p.page;
	const ev = (f, a) => pg.evaluate(f, a);
	const chk = (row, title, keep, ok, detail) => note(row, title, keep, run, ok, detail);
	await pg.evaluate(lib);
	const A = ANCHORS;

	// ---- first run: nothing allowed, nothing paired
	await pg.waitForSelector(A.checklist + ' li');
	await pg.waitForTimeout(300);
	const first = await ev(({ A, L }) => {
		const U = window.__ux;
		const btns = [...document.querySelectorAll('button')].filter((b) => U.vis(b) && U.inView(b));
		const text = [...document.body.children].filter((x) => x.id !== 'menu' && x.tagName !== 'SCRIPT').map((x) => x.innerText || '').join('\n'); // a tablet's menu stands beside the screen
		return { filled: btns.filter((b) => U.filled(b, L.filled)).map(U.say), words: text.split(/\s+/).filter((w) => /[\p{L}\p{N}]/u.test(w)).length,
			chars: text.replace(/\s/g, '').length, tall: U.tall(document.body, L.helperLines),
			marks: [...document.querySelectorAll(A.checklist + ' li')].filter((li) => U.vis(li) && !U.icon(li, 14)).length,
			steps: document.querySelectorAll(A.checklist + ' li').length, over: U.overflowX() };
	}, { A, L });
	chk('S01', 'first run: one filled main button in the first screen', false, first.filled.length === 1,
		`${first.filled.length} filled buttons in the first screen (${few(first.filled) || 'every button is an outline on the card colour'}); wanted 1`);
	if (run.lang === 'en')
		chk('S02', `first run is short (EN ${L.firstWordsEn} words, JA ${L.firstCharsJa} characters)`, false, first.words <= L.firstWordsEn, `${first.words} words on the first screen, limit ${L.firstWordsEn}`);
	else
		chk('S02', `first run is short (EN ${L.firstWordsEn} words, JA ${L.firstCharsJa} characters)`, false, first.chars <= L.firstCharsJa, `${first.chars} characters on the first screen, limit ${L.firstCharsJa}`);
	chk('I09', 'setup steps: each state has a drawn mark beside its word', false, first.marks === 0, `${first.marks} of ${first.steps} setup steps show their state as a word only`);
	chk('S07', `a line of help under a row is at most ${L.helperLines} lines`, false, first.tall.length === 0, 'first run: ' + few(first.tall));
	const btnLook = () => ev((sel) => {
		const b = document.querySelector(sel), c = getComputedStyle(b);
		return { off: b.disabled, look: [c.color, c.backgroundColor, c.borderColor, c.opacity].join('|') };
	}, A.connect);
	const b0 = await btnLook();
	let asked = 0;
	if (!b0.off) {
		await pg.click(A.connect);
		await pg.waitForTimeout(250);
		asked = (await p.calls('request_permissions')).length;
	}
	chk('S03', 'first run: the main button does the next setup step (asks for the permission)', false, asked >= 1,
		b0.off ? 'the big button under "Allow ... to continue" does nothing (it is switched off); the step is the smaller Allow button further down' : 'the main button did not ask for the permission the headline names');

	// ---- set up, one paired receiver: taps to a connection
	await ev(() => {
		window.__granted = true;
		window.__paired = true;
	});
	await pg.keyboard.press('Escape');
	await pg.waitForTimeout(2500);
	const b1 = await btnLook();
	if (b0.off && !b1.off)
		chk('I12', 'a button that is switched off looks switched off', false, b0.look !== b1.look, 'the main button looks the same switched off (first run) as on: colour, edge and opacity are equal');
	let taps = 0;
	await pg.click(A.connect);
	taps++;
	const glo = pg.getByRole('button', { name: /Garmin GLO 2/ }).first();
	await glo.waitFor({ timeout: 8000 });
	const picker = await ev(({ A, L }) => {
		const U = window.__ux;
		const root = document.querySelector(A.sub);
		const rows = U.rows(root).filter((e) => !e.disabled);
		return { noLead: U.noLead(rows, L.icon), n: rows.length, small: U.small(root, L.minFont), tall: U.tall(root, L.helperLines) };
	}, { A, L });
	chk('I04', 'list rows start with an icon: receiver picker', false, picker.noLead.length === 0, `${picker.noLead.length} of ${picker.n} rows have no icon at their start (${few(picker.noLead)})`);
	chk('N04', `no text under ${L.minFont} px`, false, picker.small.length === 0, 'receiver picker: ' + few(picker.small));
	chk('S07', `a line of help under a row is at most ${L.helperLines} lines`, false, picker.tall.length === 0, 'receiver picker: ' + few(picker.tall));
	await glo.click();
	taps++;
	await pg.waitForSelector(A.status, { state: 'visible', timeout: 10000 });
	chk('S04', `a paired receiver connects in ${L.taps} taps`, true, taps <= L.taps, `${taps} taps`);
	await p.send({ k: 'view', link: 'connected', view: VIEW });
	await p.event('engine', { lat: 13.7, lon: 100.5, rx_model: 'ZED-F9P', rx_fw: 'HPG 1.32', rx_protver: '27.31', mock_location_set_ts: Date.now() });
	await pg.waitForTimeout(700);

	// ---- connected main screen
	const main = await ev(({ A, L, tablet }) => {
		const U = window.__ux;
		const q = (s) => document.querySelector(s);
		const leaves = U.leaves(document.body);
		const h1 = [...document.querySelectorAll('h1')].filter(U.vis);
		const tiles = [...q(A.glance).children].filter(U.vis);
		const tileVals = tiles.map((t) => Math.max(...U.leaves(t).map((e) => parseFloat(getComputedStyle(e).fontSize))));
		const pairs = [];
		for (const e of leaves) {
			const n = e.nextElementSibling;
			if (!n || !U.vis(n) || U.own(n) === '' || e.closest('button, header, h1'))
				continue;
			const a = e.getBoundingClientRect(), b = n.getBoundingClientRect();
			if (Math.abs(a.top - b.top) < 4) {
				const ra = document.createRange(), rb = document.createRange();
				ra.selectNodeContents(e);
				rb.selectNodeContents(n);
				const g = rb.getBoundingClientRect().left - ra.getBoundingClientRect().right;
				if (g > L.gap)
					pairs.push(Math.round(g) + ' px between "' + U.own(e).slice(0, 16) + '" and "' + U.own(n).slice(0, 12) + '"');
			}
		}
		const fills = new Set();
		for (const s of document.querySelectorAll('svg circle, svg rect, svg path'))
			if (U.vis(s) && s.closest('svg').getBoundingClientRect().width > 150) {
				const f = getComputedStyle(s).fill;
				if (f && f !== 'none')
					fills.add(f);
			}
		const act = [...document.querySelectorAll('button')].filter((b) => U.vis(b) && U.inView(b) && !b.closest(A.menu));
		const st = q(A.status).getBoundingClientRect();
		const corr = q(A.corrections);
		const fix = q(A.fix);
		return {
			h1Lines: h1.map((e) => U.lines(e)), firstTop: Math.round(st.top + scrollY), dashes: leaves.filter((e) => /^(-|—|–)$/.test(U.own(e))).length,
			// the u-blox card is there for u-blox receivers only: not in the everyday length
			screens: (document.documentElement.scrollHeight - document.getElementById('ubloxcard').offsetHeight) / innerHeight, noIconTiles: tiles.filter((t) => !U.icon(t, 16)).length, nTiles: tiles.length,
			tileVal: Math.min(...tileVals), glanceBottom: Math.round(q(A.glance).getBoundingClientRect().bottom + scrollY),
			noIconBtns: act.filter((b) => !U.icon(b, 16)).map(U.say), nBtns: act.length, statusIcon: U.icon(q(A.status), L.icon),
			fixWord: fix && U.vis(fix) ? fix.innerText.trim() : '', fixName: fix ? U.name(fix) : '',
			fixRatio: fix && U.vis(fix) ? U.ratio(U.rgb(getComputedStyle(fix).color), U.bg(fix)) : 0,
			small: U.small(document.body, L.minFont), tall: U.tall(document.body, L.helperLines), targets: U.targets(document.body, L.target),
			contrast: U.lowContrast(document.body, L.contrast), over: U.overflowX(), clipped: U.clipped(document.body),
			margin: leaves.filter((e) => {
				const r = document.createRange();
				r.selectNodeContents(e);
				const x = r.getBoundingClientRect().left;
				return !tablet && U.inView(e) && x < L.margin - 0.5 && !e.closest(A.menu);
			}).map((e) => '"' + U.own(e).slice(0, 20) + '"'),
			fills: fills.size, corrH: corr && U.vis(corr) ? Math.round(corr.getBoundingClientRect().height) : 0, pairs,
			glyphs: U.glyphs(document.body), tabular: tiles.every((t) => U.leaves(t).some((e) => getComputedStyle(e).fontVariantNumeric.includes('tabular-nums'))),
			noName: [...document.querySelectorAll('button, a[href], select, input')].filter((e) => U.vis(e) && U.name(e) === '' && !(e.labels && e.labels.length) && !e.closest('.maplibregl-map')).length,
			english: [...document.querySelectorAll('button, h1, h2, summary')].filter((e) => U.vis(e) && (e.innerText || '').replace(
				/Bluetooth|GNSS|GPS|GLONASS|Galileo|BeiDou|QZSS|NTRIP|RTK|FIX|UTM|HDOP|VDOP|PDOP|u-blox|DEMO|BETA|USB|NMEA|Android|C\/N0|dB-Hz|Garmin|GLO|OpenFreeMap|OpenMapTiles|OpenStreetMap/gi, '')
				.replace(/[^A-Za-z]/g, '').length >= 4 && !/[\u3040-\u30ff\u4e00-\u9fff]/.test(e.innerText)).map(U.say),
		};
	}, { A, L, tablet: !!run.tablet });
	chk('S05', 'the title bar is one line', false, main.h1Lines.every((n) => n <= 1), `the app title takes ${Math.max(...main.h1Lines)} lines beside the fix badge and Disconnect`);
	if (!run.tablet)
		chk('S06', `the first card starts within ${L.firstContent} px of the top`, false, main.firstTop <= L.firstContent, `the status card starts at ${main.firstTop} px (title row + a "Connected" row above it), limit ${L.firstContent}`);
	chk('S08', `at most ${L.dashRows} "-" rows are on the main screen`, false, main.dashes <= L.dashRows, `${main.dashes} rows or tiles show only "-" for a receiver that sends position, speed and satellites`);
	if (process.env.UI_H) // what makes the screen long
		console.log(run.id, await ev(() => [...document.querySelectorAll('#page-main > *')].map((e) => [e.id, Math.round(e.getBoundingClientRect().height)]).filter((x) => x[1] > 0).join(' ')));
	if (run.h >= 800 && !run.tablet)
		chk('S09', `the main screen is at most ${L.mainScreens} screens long`, false, main.screens <= L.mainScreens, `${main.screens.toFixed(2)} screens of scrolling at ${run.w}x${run.h}, limit ${L.mainScreens}`);
	chk('S07', `a line of help under a row is at most ${L.helperLines} lines`, false, main.tall.length === 0, 'main screen: ' + few(main.tall));
	chk('I05', 'at-a-glance tiles carry an icon', false, main.noIconTiles === 0, `${main.noIconTiles} of ${main.nTiles} tiles are a label and a number only`);
	chk('I06', 'buttons in the first screen carry an icon with their word', false, main.noIconBtns.length === 0, `${main.noIconBtns.length} of ${main.nBtns} buttons are words in a box (${few(main.noIconBtns, 4)})`);
	chk('I10', 'status: colour + a drawn shape + words', false, main.statusIcon, 'the status card says its state by a 4 px coloured edge and words; no icon');
	chk('I11', 'fix badge: a word, a name for TalkBack, 4.5:1', true, main.fixWord !== '' && main.fixName !== '' && main.fixRatio >= L.contrast, `word "${main.fixWord}", name "${main.fixName}", contrast ${main.fixRatio.toFixed(2)}`);
	chk('I13', `satellite systems are told apart by colour (${L.sysColours}+ colours for 4 systems)`, false, main.fills >= L.sysColours + 1, `${main.fills} fill colours in the sky plot (marker, background): GPS, GLONASS, Galileo and BeiDou look the same`);
	chk('I15', 'corrections switched off take one short card', false, main.corrH <= L.corrOffHeight, `the Corrections card is ${main.corrH} px tall while off (rows of "-"), limit ${L.corrOffHeight}`);
	chk('I21', `everything tappable is ${L.target} px tall`, false, main.targets.length === 0, 'main screen: ' + few(main.targets));
	chk('I22', 'nothing is cut off or scrolls sideways', true, main.over <= 0 && main.clipped.length === 0, `main screen: ${main.over} px wider than the screen; cut: ${few(main.clipped)}`);
	chk('I24', 'every control has a name', true, main.noName === 0, `${main.noName} controls on the main screen have no name`);
	chk('N03', `text keeps ${L.margin} px from the screen edge`, false, main.margin.length === 0, `closer than ${L.margin} px: ${few(main.margin)}`);
	chk('N04', `no text under ${L.minFont} px`, false, main.small.length === 0, 'main screen: ' + few(main.small));
	chk('N05', `glance numbers are ${L.glanceValue} px or more`, false, main.tileVal >= L.glanceValue, `the numbers are ${main.tileVal} px, limit ${L.glanceValue}`);
	chk('N06', 'text contrast 4.5:1 in both looks', true, main.contrast.length === 0, 'main screen: ' + few(main.contrast));
	chk('N07', 'numbers use tabular figures', true, main.tabular, 'a glance tile without tabular figures');
	chk('N08', 'fix, accuracy and satellites are in the first screen at 360x640', true, run.h !== 640 || main.glanceBottom <= run.h, `the glance tiles end at ${main.glanceBottom} px`);
	chk('N14', 'no typed character stands in for an icon', false, main.glyphs.length === 0, 'main screen: ' + few(main.glyphs));
	if (run.tablet)
		chk('N10', `tablet: a label and its value are at most ${L.gap} px apart`, false, main.pairs.length === 0, few(main.pairs));
	if (run.lang === 'ja')
		chk('N09', 'Japanese: no button or heading left in English', true, main.english.length === 0, few(main.english));

	// press feedback: what changes on the button while a finger is down
	const copy = pg.locator(A.copy);
	await copy.scrollIntoViewIfNeeded();
	const box = await copy.boundingBox();
	const look = () => ev((s) => {
		const e = document.querySelector(s);
		const pick = (c) => [c.backgroundColor, c.backgroundImage, c.boxShadow, c.transform, c.opacity, c.filter, c.borderColor, c.color].join('|');
		return [pick(getComputedStyle(e)), pick(getComputedStyle(e, '::before')), pick(getComputedStyle(e, '::after')), e.childElementCount].join('#');
	}, A.copy);
	if (box) {
		await pg.mouse.move(box.x + box.width / 2, box.y + box.height / 2);
		await pg.waitForTimeout(250);
		const before = await look();
		await pg.mouse.down();
		await pg.waitForTimeout(150);
		const down = await look();
		await pg.mouse.move(2, box.y + box.height + 60);
		await pg.mouse.up();
		chk('I23', 'a button answers a press at once', false, before !== down, 'nothing on a button changes while it is held down (colour, shadow, size, ripple)');
	}
	await ev(() => scrollTo(0, 0));

	// ---- menu
	if (!run.tablet) {
		const mb = await ev(({ A, L }) => {
			const U = window.__ux, b = document.querySelector(A.menubtn);
			return { icon: U.icon(b, L.icon), name: U.name(b), text: (b.innerText || '').trim() };
		}, { A, L });
		chk('I02', 'menu button: a drawn icon with a name', false, mb.icon && mb.name !== '', `the menu button is the typed character ${JSON.stringify(mb.text)}, not a drawn icon`);
		await pg.click(A.menubtn);
		await pg.waitForTimeout(250);
	}
	const menu = await ev(({ A, L }) => {
		const U = window.__ux, m = document.querySelector(A.menu);
		const rows = U.rows(m);
		return { noLead: U.noLead(rows, L.icon).length, n: rows.length, scroll: m.scrollHeight - m.clientHeight, targets: U.targets(m, L.target) };
	}, { A, L });
	chk('I03', 'list rows start with an icon: menu', false, menu.noLead === 0, `${menu.noLead} of ${menu.n} menu rows are words only`);
	if (run.h >= 800 && !run.tablet) // 48 px rows: a tablet on its side is 800 px high, its menu stands open and scrolls
		chk('S11', 'the whole menu shows without scrolling on a tall phone', false, menu.scroll <= 0, `${menu.n} rows; the menu scrolls by ${menu.scroll} px at ${run.w}x${run.h}`);
	if (!run.tablet)
		await pg.keyboard.press('Escape');

	// ---- a pushed page: Settings
	const sub = async (hash) => {
		await p.go(hash);
		await pg.waitForTimeout(450);
	};
	await sub('#/settings');
	const set = await ev(({ A, L }) => {
		const U = window.__ux, root = document.querySelector(A.sub);
		const h1 = [...document.querySelectorAll('h1')].filter(U.vis);
		const own = h1.filter((e) => root.contains(e))[0] || h1[h1.length - 1];
		const back = [...root.querySelectorAll('button, a')].filter(U.vis)[0];
		const rows = U.rows(root);
		return { h1: h1.length, titleBottom: Math.round(own.getBoundingClientRect().bottom), backIcon: !!back && U.icon(back, L.icon), backName: back ? U.name(back) : '',
			backText: back ? (back.innerText || '').trim() : '', noLead: U.noLead(rows, L.icon).length, n: rows.length, pseudo: U.pseudoGlyphs(root),
			screens: document.documentElement.scrollHeight / innerHeight, tall: U.tall(root, L.helperLines), targets: U.targets(root, L.target),
			over: U.overflowX(), small: U.small(root, L.minFont) };
	}, { A, L });
	chk('S10', 'a pushed page has one title bar', false, set.h1 === 1 && set.titleBottom <= L.barBottom,
		`${set.h1} titles stand above Settings (the app's bar, a state row, then the page's bar); the page title ends at ${set.titleBottom} px, limit ${L.barBottom}`);
	chk('I01', 'Back is a drawn arrow with a name', false, set.backIcon && set.backName.length > 1, `Back is the typed character ${JSON.stringify(set.backText)} (name "${set.backName}")`);
	chk('I04b', 'list rows start with an icon: Settings', false, set.noLead === 0, `${set.noLead} of ${set.n} full-width rows in Settings are words only`);
	chk('I08', 'rows that open something end in a drawn chevron', false, set.pseudo.length === 0, 'typed by the style sheet: ' + few(set.pseudo));
	if (run.h >= 800 && !run.tablet)
		chk('S12', `Settings is at most ${L.hubScreens} screens long`, false, set.screens <= L.hubScreens, `${set.screens.toFixed(1)} screens at ${run.w}x${run.h}, limit ${L.hubScreens}`);
	chk('S07', `a line of help under a row is at most ${L.helperLines} lines`, false, set.tall.length === 0, 'Settings: ' + few(set.tall));
	chk('I21', `everything tappable is ${L.target} px tall`, false, set.targets.length === 0, 'Settings: ' + few(set.targets));
	chk('I22', 'nothing is cut off or scrolls sideways', true, set.over <= 0, `Settings is ${set.over} px wider than the screen`);
	chk('N04', `no text under ${L.minFont} px`, false, set.small.length === 0, 'Settings: ' + few(set.small));

	await sub('#/settings/mock');
	const mock = await ev(({ A, L }) => {
		const U = window.__ux, root = document.querySelector(A.sub);
		const sw = [...root.querySelectorAll('input[type=checkbox], [role=switch]')].map((e) => (U.vis(e) && e.getBoundingClientRect().width > 8 ? e : e.nextElementSibling || e.parentElement)).filter((e) => e && U.vis(e));
		const r = sw.length ? sw[0].getBoundingClientRect() : { width: 0, height: 1 };
		return { n: sw.length, ratio: r.width / r.height, w: Math.round(r.width), h: Math.round(r.height), tall: U.tall(root, L.helperLines), targets: U.targets(root, L.target) };
	}, { A, L });
	chk('I07', 'an on/off setting is drawn as a switch', false, mock.n > 0 && mock.ratio >= L.switchRatio, `"Send positions to Android" is a ${mock.w}x${mock.h} px tick box; a switch is wider than tall (${L.switchRatio}:1 or more)`);
	chk('S07', `a line of help under a row is at most ${L.helperLines} lines`, false, mock.tall.length === 0, 'Sent to Android: ' + few(mock.tall));
	chk('I21', `everything tappable is ${L.target} px tall`, false, mock.targets.length === 0, 'Sent to Android: ' + few(mock.targets));

	// ---- Log
	await sub('#/log');
	const log = await ev(({ A }) => {
		const U = window.__ux, root = document.querySelector(A.sub);
		const v = [...root.querySelectorAll('*')].filter((e) => U.vis(e) && /auto|scroll/.test(getComputedStyle(e).overflowY) && e.getBoundingClientRect().height > 100)[0];
		return v ? { top: Math.round(v.getBoundingClientRect().top + scrollY), font: parseFloat(getComputedStyle(v).fontSize) } : null;
	}, { A });
	chk('I16', 'Log: lines start in the upper half of the screen', false, !!log && log.top <= run.h / 2, log ? `the log lines start at ${log.top} px of ${run.h} (help text, search and 7 buttons stand above them)` : 'no log view found');
	chk('I17', `Log: lines are ${L.logFont} px or more`, false, !!log && log.font >= L.logFont, log ? `log lines are ${log.font} px, limit ${L.logFont}` : 'no log view found');

	// ---- full-screen map
	await sub('#/fullmap');
	await pg.waitForTimeout(300);
	const map = await ev(({ A, L }) => {
		const U = window.__ux, root = document.querySelector(A.sub);
		const btns = [...root.querySelectorAll('button')].filter((b) => U.vis(b) && !b.closest('.maplibregl-ctrl-attrib'));
		return { glyphs: U.glyphs(root), noName: btns.filter((b) => U.name(b).length < 2 && !b.getAttribute('aria-label')).map(U.say), targets: U.targets(root, L.target).filter((t) => !/ a "/.test(t)) };
	}, { A, L });
	chk('I18', 'map controls are drawn icons', false, map.glyphs.length === 0, 'typed characters as map buttons: ' + few(map.glyphs, 6));
	chk('I24', 'every control has a name', true, map.noName.length === 0, 'map buttons without a name: ' + few(map.noName));
	chk('I21', `everything tappable is ${L.target} px tall`, false, map.targets.length === 0, 'map: ' + few(map.targets));

	const errs = p.errors.filter((e) => !/WebGL|webgl|Failed to load resource|ERR_/.test(e));
	chk('K00', 'the drive raised no page error', true, errs.length === 0, few(errs));
	await p.close();
}

const t0 = Date.now();
const h = await harness();
const out = await Promise.allSettled(RUNS.map((r) => drive(h, r)));
await h.close();
let bad = 0;
out.forEach((o, i) => {
	if (o.status === 'rejected') {
		console.log(`FAIL: K01 [${RUNS[i].id}] the drive stopped: ${String(o.reason && o.reason.message || o.reason).split('\n')[0]}`);
		bad++;
	}
});
const only = (process.env.UI_ONLY || '').split(',').filter(Boolean);
for (const [row, r] of [...results].sort((a, b) => a[0].localeCompare(b[0]))) {
	if (only.length && !only.includes(row))
		continue;
	if (process.env.UI_KEEP === '1' && !r.keep)
		continue;
	if (r.fails.length === 0)
		console.log(`ok: ${row} ${r.title}${r.keep ? ' (keep)' : ''}`);
	else {
		bad++;
		for (const f of r.fails)
			console.log(`FAIL: ${row} ${r.title}${r.keep ? ' (keep)' : ''} ${f}`);
	}
}
console.log(`${results.size} rows, ${bad} failing, ${((Date.now() - t0) / 1000).toFixed(0)} s`);
process.exit(bad ? 1 : 0);
