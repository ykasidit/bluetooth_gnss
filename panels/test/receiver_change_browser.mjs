// "Change receiver" stands on the main screen in every state (owner, 2026-12-23: "a button ... on the main screen,
// not hidden away inside the side settings ... visible even after first selection"): idle, connecting, connected.
// Choosing another receiver while connected ends that connection and connects to the new one; the same one again
// changes nothing. And where the maps open with no fix: McCormick Hospital, Chiang Mai on a new install, else the
// last view. Run: node test/receiver_change_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { review } from './support/review_ui2.mjs';

const OTHER = '66:55:44:33:22:11';

await review(async ({ check, open }) => {
	for (const lang of ['en', 'ja'])
		for (const connected of [false, true]) {
			const p = await open({ lang, connected });
			const b = p.page.locator(connected ? '#schange' : '#ichange');
			const at = await b.boundingBox();
			check(at !== null && at.height >= 48 && at.y + at.height <= 640, `${lang} ${connected ? 'connected' : 'idle'}: "${await b.innerText()}" is on the first screen (${at && Math.round(at.y + at.height)} of 640)`);
			await p.close();
		}

	const p = await open({ connected: true });
	const pg = p.page;
	const n = async (m) => (await p.calls(m)).length;
	const pick = async (name) => {
		await pg.click('#schange');
		await pg.waitForSelector('#page .pick');
		check(/ends this connection/.test(await pg.innerText('#page')), 'the picker says that another choice ends this connection');
		await pg.click(`#page .pick:has-text("${name}")`);
		await pg.waitForFunction(() => location.hash === '#/' || location.hash === '');
		await pg.waitForTimeout(700);
	};
	const [d0, c0] = [await n('disconnect'), await n('connect')];
	await pick('Garmin GLO 2');
	check(await n('disconnect') === d0 && await n('connect') === c0, 'the same receiver again: the connection goes on');
	await pick('Second receiver');
	const args = (await p.calls('connect')).pop();
	check(await n('disconnect') === d0 + 1 && await n('connect') === c0 + 1, 'another receiver: one Disconnect, one Connect');
	check(JSON.stringify(args && args.args).includes(OTHER), 'and it connects to the new one');
	await p.close();

	// a new install has no receiver: nothing to change, the big button asks for one
	const q = await open({ prefs: { target_bdaddr: '' } });
	check(!(await q.page.locator('#ichange').isVisible()), 'no receiver chosen yet: no "Change receiver"');
	await q.close();
});
