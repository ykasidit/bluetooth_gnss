// Settings > Corrections (pages/ntrip.js), the stream chooser (list and map), Share / import of ntrip:// links and the
// main screen's Corrections section (corrections.js) over the fake Java shell: the Dart screen tests of WP1 / WP14 and
// the review rounds R11-A5, R14-A8 / A9 / A10 / A15 ported. English and Japanese, 412 px and 1280 px.
// Run: node test/ntrip_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const ROWS = [
	'CAS;caster.example;2101;Example;None;0;THA;13.7;100.5;0.0.0.0;0;http://example',
	'STR;BKK1;Bangkok;RTCM 3.2;1005(10),1077(1);2;GPS+GLO+GAL;SNIP;THA;13.75;100.50;1;0;sNTRIP;none;B;N;5000;',
	'STR;CHIBA;Chiba;RTCM 3.3;1005(10),1074(1);2;GPS+QZS;SNIP;JPN;35.60;140.10;1;0;sNTRIP;none;B;N;5000;',
	'STR;NOPOS;Somewhere;RTCM 3.2;1005(10);2;GPS;SNIP;DEU;;;1;0;sNTRIP;none;B;N;5000;',
	'STR;SHORT;x;y',
];
const ONE = ['STR;BKK1;Bangkok;RTCM 3.2;1005(10),1077(1);2;GPS+GLO+GAL;NET;THA;13.75;100.50;0;0;x;none;B;N;5000;'];
const PHONE = { width: 412, height: 900 }, TABLET = { width: 1280, height: 800 };
const h = await harness();
let failed = 0;
const fail = (m) => {
	console.log('FAIL: ' + m);
	failed++;
	process.exitCode = 1;
};
let mark = 0;
const ok = (m) => {
	if (failed === mark)
		console.log('ok: ' + m);
	mark = failed;
};
const check = (c, m) => (c ? true : (fail(m), false));
const profiles = (P) => JSON.parse(P.ntrip_profiles || '[]');

async function openNtrip(prefs, o = {}) {
	const p = await h.open({ prefs, hash: '#/ntrip', answers: { get_mountpoint_list: 0, share_text: { shared: true }, ...(o.answers || {}) }, viewport: o.viewport || PHONE, lang: o.lang || 'en-US' });
	await p.page.waitForSelector('#page main.page [data-key="use_ntrip"]');
	return p;
}
const setText = async (p, key, v) => {
	const sel = `#page [data-key="${key}"] input`;
	await p.page.fill(sel, v);
	await p.page.dispatchEvent(sel, 'change');
	await p.page.waitForFunction(([k, x]) => window.__prefs[k] === x, [key, v]);
};
const noOverflow = (p) => p.page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth + 1);
const done = async (p, what) => {
	if (p.errors.length)
		fail(what + ': page errors: ' + p.errors.join(' | '));
	await p.close();
};
const event = (p, rows) => p.event('settings', { callback_src: 'get_mountpoint_list', callback_payload: rows });

try {
	// ---- profiles (ntrip_parity_test: a new profile, then switching back; R14-A8 / A9)
	for (const viewport of [PHONE, TABLET]) {
		const w = viewport.width;
		const p = await openNtrip({ use_ntrip: true, ntrip_host: 'first.example', ntrip_port: '2101', ntrip_mountpoint: 'MP1' }, { viewport });
		let P = await p.prefs();
		check(P.ntrip_version === '1' && profiles(P).length === 1, `${w}: first start keeps NTRIP 1.0 for a stream set up before: ${P.ntrip_version}`);
		check((await p.text('#profile_label')) === 'first.example / MP1', `${w}: the profile row: ${await p.text('#profile_label')}`);
		check(await noOverflow(p), `${w}: the page is wider than the screen`);
		await p.page.click('#profile_new');
		await p.page.waitForFunction(() => window.__prefs.ntrip_host === '');
		await p.page.waitForFunction(() => document.getElementById('profile_label').textContent.includes('(2 of 2 saved)'));
		check(!(await p.text('#profile_label')).includes('(1 of 2 saved)'), `${w}: R14-A8 the second profile is the active one`);
		await p.page.click('#profile_share');
		await p.page.waitForSelector('#export_nothing');
		check((await p.page.locator('#export_link').count()) === 0, `${w}: R14-A9 a link the import refuses is not offered`);
		await p.page.click('dialog .brow button');
		await p.page.waitForSelector('dialog', { state: 'detached' });
		await setText(p, 'ntrip_host', 'second.example');
		await p.page.click('#profile_change');
		await p.page.click('dialog .brow button:has-text("first.example / MP1")');
		await p.page.waitForFunction(() => window.__prefs.ntrip_host === 'first.example');
		await p.page.waitForFunction(() => document.getElementById('profile_label').textContent.includes('(1 of 2 saved)'));
		P = await p.prefs();
		check(await p.page.inputValue('#page [data-key="ntrip_host"] input') === 'first.example', `${w}: the host field shows the profile switched to`);
		check(JSON.stringify(profiles(P).map((x) => x.host)) === '["first.example","second.example"]', `${w}: the edit in the new profile was kept: ${P.ntrip_profiles}`);
		await done(p, 'profiles');
	}
	ok('profiles: New, Change, the count of the active one, nothing to share without a host (412 and 1280 px)');

	// ---- the stream chooser (ntrip_parity_test; R14-A15)
	{
		const p = await openNtrip({ use_ntrip: true, ntrip_host: 'caster.example', ntrip_port: '2102', ntrip_tls: true, ntrip_version: '2', ref_lat_lon: '13.7,100.5', list_nearest_streams_first: false });
		await p.page.click('#stream_choose');
		await p.page.waitForFunction(() => window.__calls.some((c) => c.method === 'get_mountpoint_list'));
		const args = (await p.calls('get_mountpoint_list'))[0].args;
		check(args.ntrip_tls === 'true' && args.ntrip_version === '2', 'the test request carries TLS and version: ' + JSON.stringify(args));
		await event(p, ROWS);
		await p.page.waitForSelector('dialog.full');
		check((await p.text('dialog.full .count')) === '3 of 3 streams', 'the count: ' + await p.text('dialog.full .count'));
		check((await p.text('dialog.full')).includes('RTCM 3.2 · GPS+GLO+GAL · THA · '), 'the stream detail with the distance');
		check((await p.text('#stream_search_words')) === 'Search name, place, format, systems', 'R14-A15 the search words stand above the field');
		check((await p.text('#ntrip_test_result')) === 'OK, the caster lists 3 streams', 'the result line');
		await p.page.fill('#stream_search', 'jpn');
		check((await p.text('dialog.full .count')) === '1 of 3 streams', 'the search narrows the list');
		await p.page.click('button[data-mount="CHIBA"]');
		await p.page.waitForFunction(() => window.__prefs.ntrip_mountpoint === 'CHIBA');
		await p.page.waitForSelector('dialog.full', { state: 'detached' });
		// render() runs once the stored value is answered: wait for it (a fixed read raced the answer)
		await p.page.waitForFunction(() => { const i = document.querySelector('#page [data-key="ntrip_mountpoint"] input'); return i && i.value === 'CHIBA'; }, null, { timeout: 5000 }).catch(() => undefined);
		check(await p.page.inputValue('#page [data-key="ntrip_mountpoint"] input') === 'CHIBA', 'the mountpoint field shows the chosen stream');

		// the map: two of three streams have a position; a tap on a pin, then Choose
		await p.page.click('#stream_choose');
		await event(p, ROWS);
		await p.page.waitForSelector('dialog.full');
		await p.page.click('#stream_view_toggle');
		check((await p.text('dialog.full .count')) === '2 of 3 streams have a position', 'the map count: ' + await p.text('dialog.full .count'));
		const hasMap = await p.page.waitForFunction(() => {
			const m = document.getElementById('stream_map').__map;
			return m && m.getLayer && m.getLayer('pins') && m.loaded() ? true : null;
		}, null, { timeout: 30000 }).then(() => true, () => false);
		if (check(hasMap, 'the stream map draws its pins')) {
			const pt = await p.page.evaluate(() => {
				const box = document.getElementById('stream_map');
				const m = box.__map;
				const q = m.project([100.5, 13.75]);
				const r = m.getCanvas().getBoundingClientRect();
				return { x: r.left + q.x, y: r.top + q.y };
			});
			await p.page.mouse.click(pt.x, pt.y);
			await p.page.waitForSelector('#stream_map_choose', { timeout: 5000 }).catch(() => null);
			if (check(await p.page.locator('#stream_map_choose').count() === 1, 'a tap on a pin offers it')) {
				check((await p.text('#stream_map_picked')).includes('BKK1'), 'the picked stream is named');
				await p.page.fill('#stream_search', 'jpn');
				check(await p.page.locator('#stream_map_picked').isHidden(), 'R13-A8 a pin the search hides is not offered');
				await p.page.fill('#stream_search', '');
				await p.page.click('#stream_map_choose');
				await p.page.waitForFunction(() => window.__prefs.ntrip_mountpoint === 'BKK1');
			}
		}
		await done(p, 'chooser');
	}
	ok('the stream chooser: TLS and version asked for, search, distance, list and map, the chosen stream stored');

	// ---- R14-A10, R11-A5, a TCP source, a stream list that failed
	{
		const p = await openNtrip({ use_ntrip: true, ntrip_host: 'first.example', ntrip_port: '2101', ntrip_mountpoint: 'MP1' });
		await p.page.click('#stream_test');
		await p.page.click('#stream_choose');
		await p.page.waitForFunction(() => window.__calls.filter((c) => c.method === 'get_mountpoint_list').length === 2);
		await event(p, ONE);
		await event(p, ONE);
		await p.page.waitForSelector('dialog.full');
		await p.page.waitForTimeout(300);
		check((await p.page.locator('dialog.full').count()) === 1, 'R14-A10 two stream lists arriving open one chooser');
		await p.page.click('dialog.full .pagebar button.back');
		await p.page.waitForTimeout(300);
		check((await p.page.locator('dialog.full').count()) === 0, 'R14-A10 and not another one after it closed');
		check((await p.text('#ntrip_test_result')) === 'OK, the caster lists 1 streams', 'the Test result: ' + await p.text('#ntrip_test_result'));
		await p.page.click('#profile_new');
		await p.page.waitForFunction(() => document.getElementById('profile_label').textContent.includes('(2 of 2 saved)'));
		check(await p.page.locator('#ntrip_test_result').isHidden(), 'R11-A5 the first caster\'s result is not shown under the new profile');
		await p.page.click('#stream_test');
		check((await p.text('#ntrip_test_result')) === 'Enter the caster host and port first', 'an empty host is not asked about');
		await setText(p, 'ntrip_host', 'x.example');
		await p.page.click('#stream_test');
		await event(p, []);
		await p.page.waitForFunction(() => document.getElementById('ntrip_test_result').textContent.startsWith('Could not get the stream list'));
		await p.page.selectOption('#page [data-key="ntrip_type"] select', { index: 1 });
		await p.page.waitForFunction(() => window.__prefs.ntrip_type === 'tcp');
		await p.page.waitForSelector('#stream_test', { state: 'detached' }).catch(() => null);
		check((await p.page.locator('#stream_test').count()) === 0 && (await p.page.locator('#page [data-key="ntrip_user"]').count()) === 0, 'a TCP stream has no login and no stream list');
		await done(p, 'test');
	}
	ok('Test then Choose opens one chooser; a profile switch clears the Test result; refusals; a TCP source');

	// ---- Share (ntrip_parity_test: the password only after the person confirms)
	{
		const p = await openNtrip({ use_ntrip: true, ntrip_host: 'caster.example', ntrip_port: '2101', ntrip_mountpoint: 'MP', ntrip_user: 'jane', ntrip_pass: 'hunter2' });
		await p.page.click('#profile_share');
		await p.page.waitForSelector('#export_link');
		check((await p.text('#export_link')) === 'ntrip://jane@caster.example:2101/MP?version=1', 'the link: ' + await p.text('#export_link'));
		check(await p.page.locator('dialog.full svg.qr path').count() === 1, 'the QR code is drawn');
		const quiet = await p.page.evaluate(() => {
			const s = document.querySelector('svg.qr');
			return s.getAttribute('viewBox') + ' ' + s.querySelector('path').getAttribute('d').slice(0, 6);
		});
		check(/^0 0 (\d+) \1 M4 4h1/.test(quiet), 'a 4-module quiet zone: ' + quiet);
		await p.page.click('#export_pass');
		await p.page.click('dialog:not(.full) .brow button:has-text("Cancel")');
		check(!(await p.text('#export_link')).includes('hunter2'), 'Cancel keeps the password out');
		await p.page.click('#export_pass');
		await p.page.click('dialog:not(.full) .brow button:has-text("Include")');
		await p.page.waitForFunction(() => document.getElementById('export_link').textContent.includes('hunter2'));
		check((await p.text('#export_link')) === 'ntrip://jane:hunter2@caster.example:2101/MP?version=1', 'with the password: ' + await p.text('#export_link'));
		await p.page.click('dialog.full button:has-text("Share link")');
		await p.page.waitForFunction(() => window.__calls.some((c) => c.method === 'share_text'));
		check((await p.calls('share_text'))[0].args.text.includes('hunter2'), 'Share link sends the link shown');
		await done(p, 'share');
	}
	ok('Share: the link without the password unless the person confirms, QR code with its quiet zone');

	// ---- a scanned link (take_ntrip_import, asked by corrections.js): asked first; Cancel saves nothing
	{
		const link = 'ntrip://jane:pw@new.example:2102/NEW?name=Farm';
		const p = await h.open({ prefs: { ntrip_host: 'old.example', ntrip_port: '2101', ntrip_mountpoint: 'OLD' }, answers: {
			take_ntrip_import: () => {
				window.__imports = (window.__imports || 0) + 1;
				return window.__imports <= 2 ? 'ntrip://jane:pw@new.example:2102/NEW?name=Farm' : null;
			} } });
		await p.page.evaluate(() => import('./corrections.js'));
		await p.page.waitForSelector('dialog h2:has-text("Add this corrections profile?")');
		const t = await p.text('dialog');
		check(t.includes('Password: included') && !/\bpw\b/.test(t), 'the password itself is not shown: ' + t);
		check((await p.prefs()).ntrip_host === 'old.example', 'nothing saved before the answer');
		await p.page.click('dialog .brow button:has-text("Cancel")');
		await p.page.waitForSelector('dialog h2:has-text("Add this corrections profile?")');
		check((await p.prefs()).ntrip_host === 'old.example', 'Cancel saves nothing');
		await p.page.click('dialog .brow button:has-text("Add")');
		await p.page.waitForFunction(() => JSON.parse(window.__prefs.ntrip_profiles || '[]').length === 2);
		await p.page.waitForFunction(() => window.__prefs.ntrip_host === 'new.example');
		const P = await p.prefs();
		check(P.ntrip_pass === 'pw', 'the password is stored');
		check(JSON.stringify(profiles(P).map((x) => x.host)) === '["old.example","new.example"]' && profiles(P)[1].name === 'Farm', 'the list: ' + P.ntrip_profiles);
		check(!link.includes(' '), 'premise');
		await done(p, 'import');
	}
	ok('a scanned link is asked about first; Cancel saves nothing; Add makes it the active profile');

	// ---- the main screen's Corrections section and status line (ntrip_parity_test, UX10-1, wp14_test)
	for (const [lang, viewport] of [['en-US', PHONE], ['en-US', TABLET], ['ja-JP', PHONE], ['ja-JP', TABLET]]) {
		const w = `${lang} ${viewport.width}`;
		const p = await h.open({ lang, viewport, prefs: { use_ntrip: true, disable_ntrip: false, ntrip_host: 'caster.example', ntrip_port: '2101', ntrip_mountpoint: 'MP' }, answers: {
			is_ntrip_connected: () => window.__st.connected === true,
			get_ntrip_cb_count: () => window.__st.n || 0,
			ntrip_status: () => window.__st,
		} });
		await p.page.evaluate(() => {
			window.__st = { reason: 'The caster refused the user name or password' };
			const sec = document.createElement('section');
			sec.id = 'corrtest';
			const line = document.createElement('div');
			line.id = 'corrtestline';
			document.body.append(line, sec);
		});
		await p.page.evaluate(async () => {
			const m = await import('./corrections.js');
			void m.mountCorrections(document.getElementById('corrtest'), new AbortController().signal, { line: document.getElementById('corrtestline') });
		});
		await p.page.waitForFunction(() => document.getElementById('corrtestline').textContent !== '');
		const line = await p.text('#corrtestline');
		if (lang === 'en-US')
			check(line === 'Corrections: not connected - The caster refused the user name or password', `${w}: the status line: ${line}`);
		else
			check(!line.startsWith('Corrections') && line.length > 5, `${w}: the status line in Japanese: ${line}`);
		const sec = await p.text('#corrtest');
		check(sec.includes('caster.example / MP'), `${w}: the profile in the section: ${sec}`);
		if (lang === 'en-US')
			check(sec.includes('No corrections are arriving'), `${w}: the RTK check says why`);
		check((await p.page.locator('#corrtest [data-hint="none"]').count()) === 1, `${w}: hint none`);
		await p.page.evaluate(() => {
			window.__st = { connected: true, n: 12, session_on: true, type: 'ntrip', host: 'caster.example', port: 2101, mount: 'MP', bytes: 2048, rate_bps: 300, up_s: 65, last_data_s: 0,
				types: { 1005: 3, 1077: 60 }, systems: { GPS: { bands: ['L1', 'L2', 'L5'], msm: 7 }, Galileo: { bands: ['E1', 'E5b'], msm: 4 } } };
		});
		await p.page.waitForFunction(() => document.getElementById('corrtest').textContent.includes('2.0 KB'), null, { timeout: 5000 });
		const sec2 = await p.text('#corrtest');
		for (const s of ['2.0 KB', '300 B/s', '1 min 5 s', '1005 Station position x3', '1077 GPS MSM7 x60', 'caster.example / MP', 'GPS  L1, L2, L5 (MSM7)', 'Galileo  E1, E5b (MSM4)'])
			check(sec2.includes(s), `${w}: the section shows ${s}`);
		if (lang === 'en-US')
			check(sec2.includes('Age of corrections') && sec2.includes('Connected, 12 packets received'), `${w}: the receiver rows and the state`);
		check(await p.page.locator('#corrtestline').isHidden(), `${w}: flowing: the status line says nothing`);
		check((await p.page.locator('#corrtest [data-hint]').count()) === 0, `${w}: flowing with no fix known: no RTK hint`);
		await p.page.evaluate(() => {
			window.__st = { ...window.__st, last_data_s: 12 };
		});
		await p.page.waitForSelector('#corrtest [data-hint="stale"]', { timeout: 5000 }).catch(() => null);
		check((await p.page.locator('#corrtest [data-hint="stale"]').count()) === 1, `${w}: the stream goes quiet: stale`);
		// another session than the settings: said, the session's caster shown
		await p.page.evaluate(() => {
			window.__st = { connected: false, session_on: true, type: 'ntrip', host: 'other.example', port: 2102, mount: 'X', tls: true, retry_s: 40 };
		});
		await p.page.waitForSelector('#corrtest #corrections_settings_differ', { timeout: 5000 }).catch(() => null);
		check((await p.page.locator('#corrtest #corrections_settings_differ').count()) === 1, `${w}: the settings differ from the session`);
		check((await p.text('#corrtest')).includes('other.example:2102 (TLS)'), `${w}: the session's caster`);
		check(await noOverflow(p), `${w}: the section is wider than the screen`);
		await done(p, 'section ' + w);
	}
	ok('the Corrections section and the status line: reason, counters, stream summary, RTK check, settings that differ (EN, JA, 412 and 1280 px)');

	// ---- Japanese page at both widths: no English left of the page's own words
	for (const viewport of [PHONE, TABLET]) {
		const p = await openNtrip({ use_ntrip: true, app_lang: 'ja', ntrip_host: 'caster.example', ntrip_port: '2101', ntrip_mountpoint: 'MP', ntrip_gga_src: 'fixed' }, { viewport });
		const t = await p.text('#page');
		for (const en of ['Use RTK corrections (NTRIP)', 'Caster host', 'Choose stream...', 'Send a position to the caster (GGA)', 'Position to send (lat, lon)', 'Import link'])
			check(!t.includes(en), `ja ${viewport.width}: "${en}" is not translated`);
		check(await noOverflow(p), `ja ${viewport.width}: the page is wider than the screen`);
		await p.page.click('#stream_choose');
		await event(p, ROWS);
		await p.page.waitForSelector('dialog.full');
		const d = await p.text('dialog.full');
		check(!d.includes('Choose a stream:') && !d.includes('Search name, place, format, systems'), `ja ${viewport.width}: the chooser in Japanese: ${d.slice(0, 80)}`);
		await done(p, 'ja');
	}
	ok('the Corrections settings in Japanese at 412 and 1280 px');

	// ---- the switch: off hides the fields, and keeps disable_ntrip in step
	{
		const p = await openNtrip({ use_ntrip: true, ntrip_host: 'caster.example', ntrip_port: '2101', ntrip_mountpoint: 'MP' });
		await p.page.click('#page [data-key="use_ntrip"] input');
		await p.page.waitForFunction(() => window.__prefs.use_ntrip === false && window.__prefs.disable_ntrip === true);
		check((await p.page.locator('#page [data-key="ntrip_host"]').count()) === 0, 'off: no caster fields');
		await p.page.click('#page [data-key="use_ntrip"] input');
		await p.page.waitForFunction(() => window.__prefs.disable_ntrip === false);
		await p.page.waitForSelector('#page [data-key="ntrip_host"]');
		await p.page.click('#page [data-key="ntrip_gga"] input');
		await p.page.waitForFunction(() => window.__prefs.ntrip_gga === false);
		await p.page.waitForSelector('#page [data-key="ntrip_gga_src"]', { state: 'detached' }).catch(() => null);
		check((await p.page.locator('#page [data-key="ntrip_gga_src"]').count()) === 0, 'GGA off: no source choice');
		await p.send({ k: 'back' });
		await p.page.waitForFunction(() => !document.getElementById('page-main').hidden);
		await p.page.waitForFunction(() => JSON.parse(window.__prefs.ntrip_profiles)[0].gga === false);
		await done(p, 'switch');
	}
	ok('the corrections switch keeps disable_ntrip in step; the GGA choices follow their switch');
} finally {
	await h.close();
}
if (failed === 0)
	console.log('ok: corrections settings, stream chooser, share / import and the Corrections section');
