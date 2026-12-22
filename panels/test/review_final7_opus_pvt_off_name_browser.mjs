// Final review round 7 (reviewer Opus) O8: a receiver that sends its position only as binary messages is told which
// experimental switch to turn on by its internal id: turn on "ubx_only" in Settings > Experimental features. No row
// there is called that ("u-blox receivers without NMEA"). main-connect.js puts the view state's pvt_off (the service's
// feature id) into the sentence; the Dart screen used the feature's name (lib/experimental.dart pvtOffDetail).
// Run: node test/review_final7_opus_pvt_off_name_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, VIEW, review } from './support/review_final5_opus.mjs';
import { trIn } from '../i18n-logic.js';

await review(async ({ h, check }) => {
	for (const lang of ['en', 'ja'])
		for (const [id, name] of [['ubx_only', 'u-blox receivers without NMEA'], ['racebox', 'RaceBox receivers']]) {
			const p = await h.open({ prefs: { app_lang: lang }, answers: ANSWERS, viewport: PHONE });
			const w = structuredClone(VIEW);
			w.view.send = { state: 'noRmc', age_s: 1, live: false, values_live: false, fix_word_live: false, pvt_off: id };
			await p.send(w);
			await p.page.waitForFunction((x) => document.getElementById('sdetail').textContent.includes(x), lang === 'ja' ? '試験的な機能' : 'Experimental features');
			const t = await p.text('#sdetail');
			check(t.includes(trIn(lang, name)) && !t.includes(`${id}"`) && !t.includes(`「${id}」`), `${lang} ${id}: the switch is named as in Settings ("${trIn(lang, name)}"): ${t}`);
			await p.close();
		}
});
