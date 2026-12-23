// Polish review 2 (reviewer Fable) R2-01: "Change receiver" on a running session connects to the new receiver.
// The picker opened from the Connecting / Connected screen says "Choosing another receiver ends this connection and
// connects to the new one." pickedThenSwitch (main-connect.js) calls disconnect, reads the service once, and connects
// only if that one reading is "ready". On a phone it is not yet: the service's connect thread is still alive for a
// moment after a Disconnect (bluetooth_gnss_service.is_trying_bt_connect() = m_connect_thread.isAlive(); a Classic
// try's thread lives as long as its link, and close() of a try in flight waits up to 1 s off the main thread), so the
// reading is "connecting", nothing is started and nothing is said: the old link is ended, the new receiver is stored,
// and the person is left on "Ready to connect" / a Connecting screen that ends by itself. Were the reading "ready",
// connectNow's own "Already connecting, please wait..." refusal would meet the same thread.
// The harness's Java answers "not connecting" in the same millisecond as the Disconnect, which is why it passes
// there. Here the connect thread ends 700 ms after the Disconnect (LINK_CLOSE_WAIT_MS is 1 s).
// Wanted: after the Disconnect the switch waits (bounded, a few seconds, saying so) until the service is idle, then
// connects; if the service never becomes idle it says why nothing was started.
// Run: node test/polish2_switch_race_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { VIEW, polish } from './support/polish1.mjs';

const TAIL_MS = 700;
const answers = {
	get_bd_list: [{ addr: '00:11:22:33:44:55', name: 'Garmin GLO 2', major_class: -1, spp: true, type: 1 }, { addr: '00:11:22:33:44:66', name: 'Bad Elf Flex', major_class: -1, spp: true, type: 1 }],
	get_bd_map: { '00:11:22:33:44:55': 'Garmin GLO 2', '00:11:22:33:44:66': 'Bad Elf Flex' },
	is_bt_connected: () => window.__conn === true,
	is_conn_thread_alive: () => window.__connecting === true || (window.__tail !== undefined && Date.now() < window.__tail),
	session_info: () => (window.__conn || window.__connecting ? { reconnect_secs: 15 } : null),
	connect: (a) => {
		window.__connects = (window.__connects || []).concat([JSON.stringify(a || {})]);
		if (window.__tail !== undefined && Date.now() < window.__tail)
			return false; // the service: "connection already starting"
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

await polish(async ({ check, open }) => {
	for (const [from, tail] of [['Connected', 0], ['Connected', TAIL_MS], ['Connecting', TAIL_MS]]) {
		const p = await open({ answers, flags: { __tailMs: tail, ...(from === 'Connected' ? { __conn: true } : { __connecting: true }) } });
		const pg = p.page;
		if (from === 'Connected')
			await p.send(VIEW);
		await pg.waitForTimeout(600);
		const tag = `R2-01 [from ${from}, the old connect thread ends ${tail} ms after Disconnect]`;
		const btn = from === 'Connected' ? '#schange' : '#cchange';
		check(await pg.locator(btn).isVisible(), `premise ${tag}: "Change receiver" is on the ${from} screen`);
		await pg.click(btn);
		await pg.waitForSelector('#page button.tile.pick');
		await pg.waitForTimeout(500);
		const said = await pg.locator('#page').innerText();
		check(/ends this connection and connects to the new one/.test(said), `premise ${tag}: the picker says the choice ends this connection and connects to the new one`);
		await pg.locator('#page button.tile.pick', { hasText: 'Bad Elf Flex' }).click();
		await pg.waitForTimeout(6000); // three of the screen's 2 s checks
		const r = await pg.evaluate(() => ({ connects: window.__connects || [], stored: window.__prefs.target_bdaddr, calls: window.__calls.filter((c) => c.method === 'disconnect').length,
			screen: ['idle', 'connecting', 'status'].filter((id) => document.getElementById(id).checkVisibility()).join('+'),
			words: (document.getElementById('istatus').textContent || '') + ' ' + [...document.querySelectorAll('#notice:not([hidden])')].map((n) => n.textContent).join(' ') }));
		check(r.calls === 1 && r.stored === '00:11:22:33:44:66', `premise ${tag}: the old link was ended (${r.calls} disconnect) and the new receiver stored`);
		const started = r.connects.some((c) => /44:66/.test(c));
		check(started || /wait|still|could not|try again/i.test(r.words),
			`${tag} the new receiver is connected to, or the screen says why not: ${r.connects.length} connect calls${started ? ' to the new receiver' : ''}, 6 s later the screen is "${r.screen}" saying "${r.words.trim().slice(0, 90)}"`);
		if (started)
			check(r.screen !== 'idle', `${tag} and a session is on its way: the screen is "${r.screen}"`);
		await p.close();
	}
});
