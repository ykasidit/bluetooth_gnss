// Final review round 12 (reviewer Fable) F1: Settings > Receiver > Change leaves Settings for good.
// In the Dart screen the picker was a sheet over the page that opened it (lib/receiver_picker.dart pickReceiver:
// showModalBottomSheet, Navigator.pop with the choice): from Settings the person was back in Settings with the new
// receiver in its row (lib/settings_screen.dart: ListTile "Receiver" ... TextButton "Change"), and went on with what
// they came for (reconnect, the DEMO track, corrections...). The web screen's picker ends every choice with
// location.replace('#/') (pages/picker.js chosen): the person lands on the main screen, Settings is gone from under
// them, and the row they tapped is a menu and a scroll away. Only "Choose receiver and connect" / the checklist
// (opened from the main screen) should end there.
// Run: node test/review_final12_fable_pickerback_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, review } from './support/review_final5_opus.mjs';

const OLD = { addr: '00:11:22:33:44:55', name: 'GNSS-OLD', major_class: 7936, spp: true, type: 1 };
const NEW = { addr: '00:11:22:33:44:66', name: 'GNSS-NEW', major_class: 7936, spp: true, type: 1 };

await review(async ({ h, check }) => {
	const p = await h.open({ viewport: PHONE, prefs: { source: 'bt', target_bdaddr: OLD.addr },
		answers: { ...ANSWERS, is_bt_connected: false, get_bd_list: [OLD, NEW], get_bd_map: { [OLD.addr]: OLD.name, [NEW.addr]: NEW.name } } });
	const shown = () => p.page.evaluate(() => ({ hash: location.hash, main: !document.getElementById('page-main').hidden,
		title: document.querySelector('#page .pagebar h1') ? document.querySelector('#page .pagebar h1').textContent : '' }));
	// the menu's Settings row, as a person opens it
	await p.page.click('#menubtn');
	await p.page.click('#menu a[data-page="settings"]');
	await p.page.waitForFunction((n) => { const r = document.querySelector('#page [data-key="source"] .rs'); return r && r.textContent.includes(n); }, OLD.name);
	check(true, 'Settings shows the chosen receiver in its Receiver row (premise)');
	await p.page.click('#page [data-key="source"] button');
	await p.page.waitForFunction(() => location.hash.startsWith('#/picker'));
	await p.page.locator('#page button.pick', { hasText: NEW.name }).click();
	await p.page.waitForFunction((a) => window.__prefs.target_bdaddr === a, NEW.addr);
	check(true, 'the other receiver was chosen in the picker and stored (premise)');
	await p.page.waitForTimeout(600);
	const s = await shown();
	check(s.hash.startsWith('#/settings') && !s.main,
		`after the choice the person is back in Settings, where Change was tapped (shown: ${s.main ? 'the main screen' : s.title}, address "${s.hash}")`);
	if (s.hash.startsWith('#/settings')) {
		const row = await p.page.evaluate(() => document.querySelector('#page [data-key="source"] .rs').textContent);
		check(row.includes(NEW.name), `and its Receiver row names the new receiver (shown: ${row})`);
	}
	// the main screen's own way in still ends on the main screen
	await p.go('#/picker?then=connect');
	await p.page.waitForFunction(() => location.hash.startsWith('#/picker'));
	await p.page.locator('#page button.pick', { hasText: OLD.name }).click();
	await p.page.waitForFunction(() => !document.getElementById('page-main').hidden, null, { timeout: 5000 });
	check(true, 'a choice made from the main screen\'s "Choose receiver and connect" ends on the main screen (premise)');
	await p.close();
});
