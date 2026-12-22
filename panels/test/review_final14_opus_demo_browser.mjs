// Final review round 14 (reviewer Opus): the words around a DEMO replay on the main screen, against what is sent.
//   F2  Share live is on and the session is a DEMO shown here only. share_sender.java sends the view state of whatever
//       session runs (it has no DEMO check: test_review_final14_opus_share gets the replay's marker), so everyone with
//       the link sees the replay. The screen says both "Live sharing is on: anyone with the link can see this device's
//       position while a receiver is connected." and "DEMO - shown here only, nothing is sent" (main-connect.js
//       renderDemo, view-text.js sendTitle demoLocal). One of the two is untrue whichever way it is fixed.
//   F4  "Send DEMO positions to other apps" on, "Send positions to Android" off: main-connect.js renderDemo asks
//       demo_session only, and the banner says "SENT to other apps" over "Not sending to Android - turned off".
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, VIEW, review } from './support/review_final5_opus.mjs';

const OFF = { state: 'off', viewers: 0, consent: false };
const LIVE = { state: 'live', viewers: 1, consent: true, name: 'Field van', link: 'https://www.clearevo.com/btgnss/?view=r#k=k' };

function view(state) {
	const v = structuredClone(VIEW);
	v.view.send = { state, age_s: 0, live: true, values_live: true, fix_word_live: true, pvt_off: '' };
	v.view.mock_line = { kind: state };
	v.view.params.mock_location_set_ts = 0;
	return v;
}

await review(async ({ h, check }) => {
	async function main(lang, demo, prefs, share, v) {
		const p = await h.open({ prefs: { app_lang: lang, source: 'demo', ...prefs }, viewport: PHONE, answers: { ...ANSWERS, demo_session: demo,
			session_info: { recording: false, source: 'demo', mock: { mock_send: prefs.mock_send !== false } }, share_status: share } });
		await p.page.route(/^https:/, (r) => r.abort());
		await p.send(v);
		await p.page.waitForTimeout(2600); // the 2 s check
		await p.send(v);
		await p.page.waitForTimeout(300);
		const t = (await p.page.evaluate(() => /** @type {HTMLElement} */ (document.querySelector('#page-main')).innerText)).split('\n').map((x) => x.trim()).filter(Boolean);
		await p.close();
		return t;
	}
	for (const [lang, sharing, only, sentWord] of [['en', /Live sharing is on/, /shown here only|nothing is sent/, /SENT to other apps/],
		['ja', /ライブ共有中/, /ここに表示のみ/, /他のアプリに送信中/]]) {
		const quiet = await main(lang, 'local', { demo_mock: false }, OFF, view('demoLocal'));
		check(quiet.some((x) => only.test(x)) && !quiet.some((x) => sharing.test(x)), `premise (${lang}): a DEMO shown here only, not shared, says so`);
		const shared = await main(lang, 'local', { demo_mock: false }, LIVE, view('demoLocal'));
		const s = shared.filter((x) => sharing.test(x)), o = shared.filter((x) => only.test(x));
		check(!(s.length > 0 && o.length > 0), `F2 (${lang}): sharing live with 1 viewer, the screen says both ${JSON.stringify(s[0])} and ${JSON.stringify(o)}`);
		const off = await main(lang, 'sent', { demo_mock: true, mock_send: false }, OFF, view('off'));
		check(!off.some((x) => sentWord.test(x)), `F4 (${lang}): sending to Android is off, the screen says ${JSON.stringify(off.slice(0, 3))}`);
	}
});
