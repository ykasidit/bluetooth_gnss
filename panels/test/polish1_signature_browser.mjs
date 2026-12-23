// Polish review 1 (reviewer Fable), ux_parity/polish_matrix.md row P14 and the keep rows K1, K2: this app's own
// touch, and what must stay quiet.
// P14 A position pulse: each time a NEW position from the receiver reaches the screen while it is being sent, the
//     state card's icon gives one soft ring (a GNSS instrument's heartbeat: the person sees the receiver is alive
//     without reading a number). It is driven by the data, never by a clock: no new position, no pulse; the same
//     position sent again, no pulse; no fix, no pulse. At most two a second (a 10 Hz receiver does not flicker),
//     transform / opacity only, each 600 ms or shorter, none with "remove animations". Own design (my judgement);
//     the nearest documented relative is the pulsing dot of a live position on a map.
//     A new position here: a view state whose params.ANY_rmc_ts differs from the one before, with send.live true.
// K1  With "remove animations" nothing slides, turns or grows anywhere (menu, page, dialog, switch, fold); a plain
//     fade of 150 ms or less may stay. Today the switch's handle and a fold's arrow still move.
// K2  keep: connected, with ten updates a second for 3 s and no touch, nothing animates except the pulse; the
//     numbers change without movement (values come up to 20 times a second for hours on weak tablets).
// Run: node test/polish1_signature_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { VIEW, brief, cheap, polish, record } from './support/polish1.mjs';

const PULSE_MS = 600;
const T0 = Date.UTC(2026, 11, 20, 1, 2, 3);
const zone = (a) => /#status|header/.test(a.at); // where the pulse may live: the state card or the bar's fix badge
const elsewhere = (a) => !zone(a) && !/#map|maplibre/.test(a.at);
const epoch = (ms, live = true) => ({ ...VIEW, view: { ...VIEW.view, params: { ...VIEW.view.params, ANY_rmc_ts: ms, speed_kmh: 10 + (ms % 7000) / 1000 },
	send: live ? { ...VIEW.view.send, age_s: 0.1 } : { state: 'noFix', age_s: 0.1, live: false, values_live: false, fix_word_live: true, pvt_off: '' },
	mock_line: live ? { kind: 'sent', ago_s: 0.1 } : { kind: 'none' } } });

await polish(async ({ check, open }) => {
	const p = await open({ connected: true });
	const pg = p.page;
	let t = T0;
	const feed = async (n, gapMs, step, live = true) => {
		for (let i = 0; i < n; i++) {
			t += step;
			await p.send(epoch(t, live));
			await pg.waitForTimeout(gapMs);
		}
	};
	await pg.waitForTimeout(800);
	// P14: one pulse per new position at 1 Hz
	const one = await record(pg, null, 4300, () => feed(4, 1000, 1000));
	const pulses = one.anims.filter(zone);
	check(await pg.evaluate(() => /Sending/.test(document.querySelector('#headline').textContent || '')), 'premise P14: connected and sending, four new positions came one second apart');
	check(pulses.length >= 3 && pulses.length <= 12, `P14 each new position gives a pulse in the state card (or the bar): ${pulses.length} animations for 4 positions (${brief(pulses.slice(0, 3))})`);
	check(pulses.every((a) => cheap(a) && !a.endless && a.end <= PULSE_MS), `P14 keep: a pulse is transform / opacity only, ${PULSE_MS} ms or shorter, and ends: ${brief(pulses.slice(0, 4))}`);
	// no new position, no pulse
	await pg.waitForTimeout(800);
	const same = await record(pg, null, 2200, () => feed(10, 100, 0));
	check(same.anims.filter(zone).length === 0, `P14 keep: the same position sent again ten times gives no pulse (${same.anims.filter(zone).length})`);
	const quiet = await record(pg, () => window.P.running().filter((a) => !/#map/.test(a.at)).length, 3000, async () => {});
	check(quiet.anims.filter((a) => !/#map/.test(a.at)).length === 0, `P14 keep: no data for 3 s, nothing moves (${brief(quiet.anims)})`);
	const nofix = await record(pg, null, 3300, () => feed(3, 1000, 1000, false));
	check(await pg.evaluate(() => !/Sending/.test(document.querySelector('#headline').textContent || '')), 'premise P14: three epochs without a fix came');
	check(nofix.anims.filter(zone).filter((a) => a.t > 400).length === 0, `P14 keep: epochs without a fix give no pulse after the state's own change (${brief(nofix.anims.filter(zone).filter((a) => a.t > 400))})`);
	// K2: ten a second for 3 s
	await p.send(epoch(t += 1000));
	await pg.waitForTimeout(1200);
	const ten = await record(pg, null, 3300, () => feed(30, 85, 100));
	const tz = ten.anims.filter(zone), other = ten.anims.filter(elsewhere);
	check(other.length === 0, `K2 keep: at ten updates a second nothing animates outside the pulse: ${brief(other.slice(0, 5))}`);
	check(tz.length <= 8 && tz.every((a) => cheap(a) && !a.endless), `K2 keep: the pulse keeps to two a second at 10 Hz and is transform / opacity only: ${tz.length} in 3 s`);
	await p.close();
	// K1: remove animations
	const q = await open({ connected: true, reduced: true });
	const qg = q.page;
	const moves = [];
	const during = async (what, act, ms = 700) => {
		const r = await record(qg, null, ms, act);
		for (const a of r.anims.filter((x) => !/#map|maplibre/.test(x.at)))
			if (!a.props.every((x) => /opacity|color|shadow|fill|stroke/i.test(x)) || a.end > 150 || a.endless)
				moves.push(`${what}: ${a.at.split(' < ')[0]}${a.pseudo} [${a.props.join(' ')}] ${a.end} ms`);
	};
	await during('new positions', async () => {
		for (let i = 0; i < 3; i++) {
			await q.send(epoch(T0 + 5000 + i * 1000));
			await qg.waitForTimeout(300);
		}
	}, 1200);
	await during('menu opens', () => qg.click('#menubtn'));
	await during('menu closes', () => qg.keyboard.press('Escape'));
	await during('a fold opens', () => qg.locator('#posmore > summary').click());
	await during('a page opens', () => q.go('#/settings'));
	await qg.waitForSelector('#page input[role=switch]');
	await during('a switch is turned', () => qg.locator('#page input[role=switch]').first().click());
	await qg.locator('#page input[role=switch]').first().click();
	await during('a dialog opens', () => qg.locator('#page [data-key="open_app"] button:not([aria-expanded])').click());
	await qg.keyboard.press('Escape');
	await during('Back', () => q.send({ k: 'back' }));
	check(await qg.evaluate(() => matchMedia('(prefers-reduced-motion: reduce)').matches), 'premise K1: the phone asks for no animations');
	check(moves.length === 0, `K1 with "remove animations" nothing slides, turns or grows (a fade of 150 ms or less may stay): ${moves.join('; ') || 'nothing moved'}`);
	await q.close();
});
