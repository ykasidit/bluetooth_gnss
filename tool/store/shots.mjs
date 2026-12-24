// The Play listing's pictures: the app's own page (panels/) over a fake Java shell with made-up receiver data, each
// screen as raw/<size>_<name>.png; compose.mjs puts them under a caption that says so. Map tiles come from the network.
//   node tool/store/shots.mjs <out dir>
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { execFile } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { promisify } from 'node:util';
import { harness } from '../../panels/test/support/page_harness.mjs';
import { ANSWERS, PREFS, VIEW } from '../../panels/test/support/review_ui2.mjs';
import { installLive, liveAnswers } from '../../panels/test/support/rx_fake.mjs';

const run = promisify(execFile), out = path.resolve(process.argv[2] || 'raw');
fs.mkdirSync(out, { recursive: true });

// a made-up walk down Moon Muang Road, Chiang Mai
const LAT = 18.7909, LON = 98.99334, T = Date.UTC(2026, 11, 24, 2, 30, 0), ROWS = [];
for (let i = 0; i < 150; i++) {
	const north = 0.0022 * (1 - i / 149);
	ROWS.push([LAT + north, LON + north * 0.048, T + i * 1000, i === 0]);
}
const [mlat, mlon] = ROWS[ROWS.length - 1];
const SATS = [];
for (const [sys, n, first] of [['GP', 9, 2], ['GL', 6, 65], ['GA', 7, 3], ['GB', 8, 6]])
	for (let i = 0; i < n; i++)
		SATS.push({ sys, prn: first + i * 3, el: (i * 23 + n * 7) % 80 + 8, az: (i * 79 + n * 41) % 360, cn0: 27 + (i * 11 + n * 5) % 22, used: (i * 5 + n) % 7 !== 0 });
const used = (s) => SATS.filter((x) => x.sys === s && x.used).length;
const view = { ...VIEW, view: { ...VIEW.view, pos: { marker: [mlat, mlon] }, sats: { ...VIEW.view.sats, list: SATS },
	params: { lat: mlat, lon: mlon, ANY_fix_quality: 4, n_sats: SATS.filter((x) => x.used).length, mock_location_set_accuracy: 0.014, accuracy_h_m: 0.014, accuracy_v_m: 0.022, accuracy_h_src: 'gst', accuracy_v_src: 'gst',
		speed_kmh: 5.2, speed_m_s: 1.44, mock_location_gnss_bearing: 180, ANY_alt: 312.4, ANY_ellipsoidal_height: 273.3, ANY_geoidal_height: -39.1, ANY_pdop: 1.2, hdop: 0.6, vdop: 1, ANY_rmc_ts: T + 150000, rx_rate_hz: 10, rx_bytes_per_s: 4100,
		diff_age_s: 1, GP_n_sats_used: used('GP'), GL_n_sats_used: used('GL'), GA_n_sats_used: used('GA'), GB_n_sats_used: used('GB') },
	trip: { distance_m: 1185, session_ms: 912000, moving_ms: 838000, avg_moving_speed: 1.41, max_speed: 1.9, ascent_m: 6, descent_m: 4 } } };

const NTRIP = { speed_unit: 'kmh', use_ntrip: true, disable_ntrip: false, ntrip_host: 'caster.example.com', ntrip_port: '2101', ntrip_mountpoint: 'BASE1' };
const answers = { ...ANSWERS, ...liveAnswers, view_track: { gen: 1, first_ms: T, rows: ROWS },
	get_bd_list: [{ addr: PREFS.target_bdaddr, name: 'RTK receiver', major_class: -1, spp: true, type: 1 }], get_bd_map: { [PREFS.target_bdaddr]: 'RTK receiver' },
	is_ntrip_connected: true, get_ntrip_cb_count: 912,
	ntrip_status: { session_on: true, host: 'caster.example.com', port: 2101, mount: 'BASE1', tls: false, connected: true, up_s: 905, bytes: 612000, bps: 680, last_data_age_s: 0.4 },
	share_status: () => (window.__share ? { state: 'live', viewers: 2, consent: true, link: 'https://www.clearevo.com/btgnss/?view=eXaMpLeExAmPlEeXaMpLe1#k=AAECAwQFBgcICQoLDA0ODw', name: 'Example' } : { state: 'off', viewers: 0, consent: false, name: 'Bluetooth GNSS' }) };

const SHOTS = [
	{ name: 'main' },
	{ name: 'map', hash: '#/fullmap', map: true },
	{ name: 'sats', go: (p) => p.evaluate(() => { const e = document.getElementById('sats'); window.scrollTo(0, e.getBoundingClientRect().top + window.scrollY - 64); }) },
	{ name: 'live', hash: '#/rxdata', live: true },
	{ name: 'share', hash: '#/share', share: true },
	{ name: 'light', prefs: { app_theme: 'light' } },
];
const SIZES = { phone: { viewport: { width: 400, height: 720 }, scale: 2.5 }, tablet: { viewport: { width: 1120, height: 640 }, scale: 1.6 } };

const h = await harness({ args: ['--use-gl=angle', '--use-angle=swiftshader', '--enable-unsafe-swiftshader'] });
const tiles = new Map();
const fetched = async (url) => {
	if (!tiles.has(url))
		tiles.set(url, run('curl', ['-sfL', '--max-time', '30', url], { encoding: 'buffer', maxBuffer: 1 << 25 }));
	return (await tiles.get(url)).stdout;
};
for (const [size, o] of Object.entries(SIZES).filter(([k]) => !process.env.SIZE || process.env.SIZE === k))
	for (const s of SHOTS.filter((x) => !process.env.ONLY || process.env.ONLY.split(',').includes(x.name))) {
		const p = await h.open({ ...o, prefs: { ...PREFS, ...NTRIP, ...s.prefs }, answers });
		await p.page.route(/^https:/, async (r) => {
			try {
				const u = r.request().url();
				await r.fulfill({ body: await fetched(u), headers: { 'access-control-allow-origin': '*', 'content-type': u.endsWith('.png') ? 'image/png' : /json|styles|planet$/.test(u) ? 'application/json' : 'application/octet-stream' } });
			} catch {
				await r.abort();
			}
		});
		await p.page.evaluate((x) => Object.assign(window, { __conn: true, __share: x }), !!s.share);
		await p.page.waitForTimeout(2400); // the page's 2 s check has seen the session
		await p.send(view);
		await installLive(p.page);
		await p.page.evaluate(() => { for (let i = 0; i < 60; i++) window.__epoch(i); });
		if (s.hash)
			await p.go(s.hash);
		await p.page.waitForTimeout(700);
		await p.send(view);
		if (s.go)
			await s.go(p.page);
		if (s.live) {
			await p.page.waitForSelector('.lvr');
			await p.page.locator('.lvr', { hasText: 'GNRMC' }).last().click();
		}
		await p.page.waitForTimeout(s.map || s.name === 'main' || s.name === 'light' ? 9000 : 1200);
		await p.page.screenshot({ path: path.join(out, `${size}_${s.name}.png`) });
		console.log(size, s.name, p.errors.slice(0, 3).join(' | '));
		await p.close();
	}
await h.close();
