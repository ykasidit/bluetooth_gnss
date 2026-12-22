// Final review round 9 (Opus), F3: At a glance on a car tablet (1024x600, the menu beside the screen) with a plain
// GPS fix. The tiles are at least 110 px wide (index.html #glance) and the word "Autonomous" is wider than its tile and
// the 8 px gap: it runs into the accuracy beside it and reads "Autonomous12.5 m". Every tile's words must end before
// the next tile begins. Run: node test/review_final9_opus_glance_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const answers = { is_bt_connected: true, ntrip_status: {}, session_info: { reconnect_secs: 15 }, alarm_status: { active: [], silenced: false }, get_log_dir: '/x', demo_session: '' };
const view = { view_v: 1, send: { state: 'sending', age_s: 0.4, live: true, values_live: true, fix_word_live: true }, mock_line: { kind: 'sent', ago_s: 0.4 }, position_live: true,
	sats: { list: [] }, pos: { marker: [13.7, 100.5] }, params: { lat: 13.7, lon: 100.5, ANY_fix_quality: 1, n_sats: 19, mock_location_set_accuracy: 12.5, speed_m_s: 12, speed_kmh: 43.2,
		speed_mph: 26.8, ANY_alt: 34.5, hdop: 0.9 }, track: { n: 0 }, trip: {}, samples: {} };
const h = await harness();
try {
	for (const [width, height] of [[412, 900], [640, 360], [1024, 600], [1280, 720]]) {
		const p = await h.open({ answers, viewport: { width, height } });
		await p.page.waitForSelector('#status', { state: 'visible' });
		await p.send({ k: 'view', link: 'connected', view });
		await p.page.waitForFunction(() => /Autonomous/.test(document.getElementById('glance').innerText));
		await p.page.evaluate(() => document.fonts.ready.then(() => null));
		const over = await p.page.evaluate(() => {
			const t = [...document.getElementById('glance').children].map((c) => {
				const r = document.createRange();
				r.selectNodeContents(c);
				return { words: c.innerText.replace(/\s+/g, ' '), end: r.getBoundingClientRect().right, box: c.getBoundingClientRect() };
			});
			return t.filter((a, i) => i + 1 < t.length && t[i + 1].box.top === a.box.top && a.end > t[i + 1].box.left)
				.map((a) => `"${a.words}" ends ${(a.end - a.box.right).toFixed(1)} px past its tile, over the next one`);
		});
		if (over.length) {
			console.log(`FAIL: F3 ${width}x${height}: ${over.join('; ')}`);
			process.exitCode = 1;
		} else
			console.log(`ok: ${width}x${height}: every tile's words stay clear of the next tile`);
		await p.close();
	}
} finally {
	await h.close();
}
