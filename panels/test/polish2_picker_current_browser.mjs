// Polish review 2 (reviewer Fable) R2-04 (taste, my judgement): the picker opened by "Change receiver" on a running
// session marks the receiver that session is on. Today its row reads "Last used - ...44:55", the same as on a phone
// that is not connected, under a sentence that says choosing ANOTHER receiver ends this connection: the person has to
// work out which row is "this" one. Android's own Bluetooth settings list the device in use apart, marked as
// connected (own observation, no document cited); a tap on that row here changes nothing, which the mark would explain.
// Suggested: in pages/picker.js, when params.then === 'switch' and the row's key is the running session's, the second
// line says "Connected" (or "Connecting...") in the state's colour instead of "Last used", EN and JA.
// Run: node test/polish2_picker_current_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { VIEW, polish } from './support/polish1.mjs';

const answers = {
	get_bd_list: [{ addr: '00:11:22:33:44:55', name: 'Garmin GLO 2', major_class: -1, spp: true, type: 1 }, { addr: '00:11:22:33:44:66', name: 'Bad Elf Flex', major_class: -1, spp: true, type: 1 }],
	get_bd_map: { '00:11:22:33:44:55': 'Garmin GLO 2', '00:11:22:33:44:66': 'Bad Elf Flex' },
};

await polish(async ({ check, open }) => {
	for (const lang of ['en', 'ja']) {
		const p = await open({ answers, lang, flags: { __conn: true } });
		const pg = p.page;
		await p.send(VIEW);
		await pg.waitForTimeout(500);
		await pg.click('#schange');
		await pg.waitForSelector('#page button.tile.pick');
		await pg.waitForTimeout(500);
		const rows = await pg.evaluate(() => [...document.querySelectorAll('#page button.tile.pick')].filter((b) => b.checkVisibility()).map((b) => ({
			t: (b.textContent || '').trim().replace(/\s+/g, ' '), cur: b.getAttribute('aria-current') || '', col: getComputedStyle(b.querySelector('.rs') || b).color })));
		const mine = rows.find((r) => /Garmin GLO 2/.test(r.t)), other = rows.find((r) => /Bad Elf Flex/.test(r.t));
		check(!!mine && !!other, `premise R2-04 [${lang}]: connected to Garmin GLO 2, the picker lists it and another receiver ("${mine?.t}", "${other?.t}")`);
		if (!mine || !other)
			continue;
		const marked = /connected|connecting|接続/i.test(mine.t.replace('Garmin GLO 2', '')) || mine.cur !== '';
		check(marked && !/connected|接続済/i.test(other.t), `R2-04 [${lang}] the row of the receiver in use says so, the other does not: "${mine.t}"`);
		await p.close();
	}
});
