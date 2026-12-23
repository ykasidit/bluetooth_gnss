// Polish review 3 (reviewer Fable): the words on screen while "Change receiver" waits for the old connection to end
// (pickedThenSwitch's bounded wait, main-connect.js), and the picker's "In use" mark.
// R3-01 While the old connect thread unwinds, the screen is the Connecting screen of the OLD session: "Connecting to
//       Garmin GLO 2..." with the calling rings, right after the person chose Bad Elf Flex. Nothing is connecting to
//       the Garmin: its link is being ended. For the length of the wait (tens of ms to 1 s on a phone by the Java;
//       up to the 6 s bound) the screen says the opposite of what was asked, and reads as "my choice was ignored".
//       Wanted: while the switch waits, the screen names what happens ("Switching to Bad Elf Flex..." / "Ending the
//       connection to Garmin GLO 2..."), never "Connecting to <the old receiver>".
// R3-02 When the wait runs out the notice says "Tap Connect again in a moment." over a Connecting screen that has no
//       Connect button (only Cancel and Change receiver), still headed "Connecting to Garmin GLO 2...". Wanted: words
//       that match the screen (for example: it connects by itself once the old connection has ended, or "tap Cancel,
//       then Connect"), or the idle screen with its Connect button.
// R3-03 The picker opened from the Connecting screen marks the stored receiver "In use" although no link to it was up
//       in this session (a first connect that is still trying; the receiver chosen a second ago by a switch that is
//       waiting). "In use" is true only of a connected session; while connecting the mark should say that
//       ("Connecting") or stay "Last used".
// Run: node test/polish3_switch_words_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { VIEW, polish } from './support/polish1.mjs';

const answers = {
	get_bd_list: [{ addr: '00:11:22:33:44:55', name: 'Garmin GLO 2', major_class: -1, spp: true, type: 1 }, { addr: '00:11:22:33:44:66', name: 'Bad Elf Flex', major_class: -1, spp: true, type: 1 }],
	get_bd_map: { '00:11:22:33:44:55': 'Garmin GLO 2', '00:11:22:33:44:66': 'Bad Elf Flex' },
	is_bt_connected: () => window.__conn === true,
	is_conn_thread_alive: () => window.__connecting === true || (window.__tail !== undefined && Date.now() < window.__tail),
	session_info: () => (window.__conn || window.__connecting ? { reconnect_secs: 15 } : null),
	connect: (a) => {
		window.__connects = (window.__connects || []).concat([String((a || {}).bdaddr)]);
		if (window.__tail !== undefined && Date.now() < window.__tail)
			return false;
		window.__connecting = true;
		return true;
	},
	disconnect: () => {
		window.__conn = false;
		window.__connecting = false;
		window.__tail = Date.now() + window.__tailMs; // the old connect thread unwinds
		return true;
	},
};
const screen = (pg) => pg.evaluate(() => {
	const seen = (id) => document.getElementById(id).checkVisibility();
	return { connecting: seen('connecting'), words: seen('connecting') ? (document.getElementById('cname').textContent || '') : (document.getElementById('istatus').textContent || ''),
		notice: [...document.querySelectorAll('#notice:not([hidden])')].map((n) => n.textContent).join(' '), connectButton: seen('connect'), connects: window.__connects || [] };
});

await polish(async ({ check, open }) => {
	// R3-01: the old thread ends 2 s after the Disconnect
	let p = await open({ answers, flags: { __tailMs: 2000, __conn: true } });
	let pg = p.page;
	await p.send(VIEW);
	await pg.waitForTimeout(500);
	await pg.click('#schange');
	await pg.waitForSelector('#page button.tile.pick');
	await pg.waitForTimeout(400);
	await pg.locator('#page button.tile.pick', { hasText: 'Bad Elf Flex' }).click();
	const during = [];
	for (let i = 0; i < 12; i++) {
		await pg.waitForTimeout(120);
		during.push(await screen(pg));
	}
	const waiting = during.filter((d) => d.connects.length === 0);
	check(waiting.length >= 8, `premise R3-01: for ${waiting.length} looks (120 ms apart) after choosing Bad Elf Flex the switch waited for the old connection to end`);
	const wrong = waiting.filter((d) => /Connecting to Garmin GLO 2/.test(d.words));
	check(wrong.length === 0, `R3-01 while the switch waits the screen does not say it is connecting to the receiver just left: ${wrong.length} of ${waiting.length} looks said "${wrong[0]?.words}"`);
	await pg.waitForTimeout(2500);
	const after = await screen(pg);
	check(after.connects.includes('00:11:22:33:44:66') && /Bad Elf Flex/.test(after.words), `premise R3-01 keep: then it connects to the new receiver ("${after.words}")`);
	await p.close();
	// R3-02: the old thread never ends
	p = await open({ answers, flags: { __tailMs: 60000, __conn: true } });
	pg = p.page;
	await p.send(VIEW);
	await pg.waitForTimeout(500);
	await pg.click('#schange');
	await pg.waitForSelector('#page button.tile.pick');
	await pg.waitForTimeout(400);
	await pg.locator('#page button.tile.pick', { hasText: 'Bad Elf Flex' }).click();
	await pg.waitForFunction(() => document.querySelector('#notice:not([hidden])') !== null, null, { timeout: 12000 }).catch(() => {});
	const out = await screen(pg);
	check(out.notice !== '' && out.connects.length === 0, `premise R3-02: the wait ran out and the screen says so: "${out.notice}"`);
	check(!/Tap Connect/.test(out.notice) || out.connectButton, `R3-02 the notice does not ask for a tap on a button that is not on the screen: "${out.notice}" over "${out.words}", Connect button shown: ${out.connectButton}`);
	await p.close();
	// R3-03: a first connect that is still trying
	p = await open({ answers, flags: { __tailMs: 0, __connecting: true } });
	pg = p.page;
	await pg.waitForTimeout(500);
	await pg.click('#cchange');
	await pg.waitForSelector('#page button.tile.pick');
	await pg.waitForTimeout(400);
	const row = await pg.locator('#page button.tile.pick', { hasText: 'Garmin GLO 2' }).innerText();
	check(/Garmin GLO 2/.test(row), `premise R3-03: connecting (no link was up), the picker lists the receiver: "${row.replace(/\s+/g, ' ')}"`);
	check(!/In use/.test(row), `R3-03 a receiver that is only being connected to is not marked "In use": "${row.replace(/\s+/g, ' ')}"`);
	await p.close();
});
