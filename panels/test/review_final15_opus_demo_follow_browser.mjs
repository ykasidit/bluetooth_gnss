// Final review round 15 (reviewer Opus) F3: during a DEMO replay that is sent to other apps the connected screen still
// asks the person to "Leave this phone or tablet where it is and walk away with the receiver: the position in the map
// app must move with you. If it stays, that app is not using the mock location.", and offers to connect again "when the
// device starts". There is no receiver: the replay moves by itself, so the test cannot be done, and saying yes to the
// offer replays a recorded track to every app after each restart. main-connect.js shows both sections by the send
// state only ('follow' unless off / demoLocal / shownStale, 'autooffer' while sending), never asking for a DEMO.
// Premises: a real receiver shows both; a DEMO shown on this phone only shows neither.
// Run: node test/review_final15_opus_demo_follow_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, VIEW, review } from './support/review_final5_opus.mjs';

const KINDS = { receiver: '', sent: 'sent', local: 'local' };

await review(async ({ h, check }) => {
	for (const lang of ['en', 'ja'])
		for (const [kind, demo] of Object.entries(KINDS)) {
			const source = demo === '' ? 'bt' : 'demo';
			const p = await h.open({ prefs: { app_lang: lang, source, demo_mock: demo === 'sent' }, viewport: PHONE,
				answers: { ...ANSWERS, demo_session: demo, session_info: { recording: false, source, mock: { mock_send: true } } } });
			await p.page.route(/^https:/, (r) => r.abort());
			const v = structuredClone(VIEW);
			if (demo === 'local') {
				v.view.send.state = 'demoLocal';
				v.view.mock_line = { kind: 'demoLocal' };
				v.view.params.mock_location_set_ts = 0;
			}
			await p.send(v);
			await p.page.waitForSelector('#status', { state: 'visible', timeout: 10000 });
			await p.page.waitForTimeout(2600); // the 2 s check has asked for the session
			await p.send(v);
			await p.page.waitForTimeout(300);
			for (const id of ['follow', 'autooffer']) {
				const shown = await p.page.locator('#' + id).isVisible();
				const text = shown ? (await p.page.locator('#' + id).innerText()).replace(/\s+/g, ' ').slice(0, 150) : '';
				if (kind === 'receiver')
					check(shown, `premise (${lang}): a real receiver shows #${id}`);
				else
					check(!shown, `${kind === 'local' ? 'premise' : 'F3'} (${lang}): DEMO ${kind}: #${id} is not shown${shown ? ', but it says: ' + text : ''}`);
			}
			await p.close();
		}
});
