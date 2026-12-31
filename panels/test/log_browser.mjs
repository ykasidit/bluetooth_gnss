// The Log, Help, Report a problem and About pages (WP-P3) over the fake Java shell: the trace's tail and appended lines,
// the start header before the tail (L13), search, Mark problem, Delete the log keeping the header (L3-D3), Report as
// a GitHub issue and as the gzipped file (gunzipped and compared), Cancel, no room, a failed share told and logged
// once, Share selection, the page's errors masked in the trace; English and Japanese, 412 px and 1280 px.
// Run: node test/log_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import zlib from 'node:zlib';
import { harness } from './support/page_harness.mjs';

const MARK = '=== MARKED BY THE PERSON: problem seen here ===';
let failed = 0;
const fail = (m) => {
	failed++;
	console.log('FAIL: ' + m);
	process.exitCode = 1;
};
const ok = (c, m) => {
	if (!c)
		fail(m);
};

const answers = {
	app_info: { version: '2026.12.200', build: 202612200 },
	dlog: 0,
	get_log_dir: '/data/user/0/x/files/logs',
	usable_bytes: () => (window.__free === undefined ? 1 << 30 : window.__free),
	files_list: (a) => {
		if (a.dir === 'trace')
			return [{ name: 'app_trace.txt', bytes: window.__trace.length, mtime_ms: 1 }];
		if (a.dir === 'share_tmp')
			return Object.keys(window.__out).map((n) => ({ name: n, bytes: window.__out[n].length, mtime_ms: 1 }));
		return [];
	},
	file_read: (a) => {
		if (window.__hold && a.offset < 100000)
			return '__never__';
		const t = window.__trace;
		return { b64: btoa(t.slice(a.offset, a.offset + a.len)), total: t.length };
	},
	file_write: (a) => {
		const b = atob(a.b64);
		window.__out[a.name] = a.append ? (window.__out[a.name] || '') + b : b;
		return { bytes: window.__out[a.name].length };
	},
	file_delete: (a) => {
		delete window.__out[a.name];
		return true;
	},
	share_file: (a) => {
		window.__shared.push({ args: a, b64: btoa(window.__out[a.name] || '') });
		if (window.__shareFails)
			throw new Error('Share failed');
		return { shared: true };
	},
	save_download: (a) => {
		window.__saved = { args: a, b64: btoa(window.__out[a.name] || '') };
		if (window.__saveFails)
			throw new Error('io');
		return { name: window.__noDownloads ? null : a.name.replace('.txt.gz', ' (1).txt.gz') };
	},
	share_text: () => ({ shared: true }),
	clear_trace_file: () => {
		window.__trace = ''; // the page must keep the header it held (Java writes one back too)
		return true;
	},
	open_url: () => window.__openOk !== false,
	open_battery_optimization_settings: true,
};

const header = [
	'2026-12-20 08:00:00.000:I:start: === com.clearevo.bluetooth_gnss 2026.12.200 (202612200) process start (service) ===',
	'2026-12-20 08:00:00.001:I:start: device: Amazon KFTRWI (Amazon), Android 9 API 28',
	'2026-12-20 08:00:00.002:I:start: permissions: nearby yes',
];
function trace(bytes) {
	let t = header.join('\n') + '\n';
	let i = 0;
	while (t.length < bytes)
		t += `2026-12-20 09:${String(i % 60).padStart(2, '0')}:00.000:D:btgnss: hb: service up ${i++}m, link up ${i * 7919 % 10007}\n`;
	return t;
}

async function setup(p, bytes) {
	await p.page.evaluate((t) => {
		window.__trace = t;
		window.__out = {};
		window.__shared = [];
	}, trace(bytes));
}
const dlogs = async (p) => (await p.calls('dlog')).map((c) => c.args.msg);
const waitFor = (p, fn, arg, ms = 8000) => p.page.waitForFunction(fn, arg, { timeout: ms });

async function openLog(p) {
	await p.go('#/log');
	await p.page.waitForSelector('#page pre.logview span');
}

async function report(p, which, much = 'end') {
	await p.page.click('#logreport');
	await p.page.waitForSelector(`#report_${which}`);
	// a GitHub issue first and highlighted, the file as the backup (owner, 2026-12-31)
	const order = await p.page.$$eval('dialog .choice', (l) => l.map((b) => b.id + (b.classList.contains('best') ? '*' : '')));
	ok(order.join() === 'report_github*,report_file', `the report's choices: ${order.join()}`);
	await p.page.click(`#report_${which}`);
	if (which !== 'github')
		return;
	await p.page.waitForSelector(`#report_${much}`);
	ok((await p.page.textContent('dialog')).length > 80, 'the consent words');
	await p.page.click(`#report_${much}`);
}

const h = await harness();
try {
	for (const [lang, prefs] of [['en', {}], ['ja', { app_lang: 'ja' }]])
		for (const width of [412, 1280]) {
			const tag = `${lang} ${width}px`;
			const p = await h.open({ prefs, answers, viewport: { width, height: 900 } });
			await setup(p, (1 << 20) + 300000); // over 1 MB: the header is before the tail
			await openLog(p);
			const t = await p.text('#page');
			ok(lang === 'ja' ? /アプリ/.test(t) : t.includes("The app's steps. Kept on this phone"), `${tag}: the purpose text: ${t.slice(0, 200)}`);
			const shown = await p.page.locator('pre.logview span').count();
			ok(shown > 1000 && shown <= 10000, `${tag}: ${shown} lines shown`);
			ok(!(await p.text('pre.logview')).includes('process start'), `${tag}: premise: the header is not in the tail`);
			ok(await p.page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth + 1), `${tag}: the page is wider than the screen`);
			// a new line arrives
			await p.page.evaluate(() => {
				window.__trace += '2026-12-20 10:00:00.000:D:btgnss: link: NEWLINE-ONE\n';
			});
			await waitFor(p, () => document.querySelector('pre.logview').textContent.includes('NEWLINE-ONE'));
			// search, matching only
			await p.page.fill('#logsearch', 'newline-one');
			await p.page.click('#logfilter');
			const only = await p.page.locator('pre.logview span').count();
			ok(only === 1, `${tag}: matching lines only shows ${only}`);
			ok(await p.page.locator('pre.logview mark').count() === 1, `${tag}: the match is marked`);
			await p.page.click('#logfilter');
			await p.page.fill('#logsearch', '');
			// Mark problem: the service writes it to the trace
			await p.page.click('#logmark');
			await waitFor(p, () => window.__calls.some((c) => c.method === 'dlog' && c.args.msg.includes('MARKED BY THE PERSON')));
			await p.page.evaluate((m) => {
				window.__trace += `2026-12-20 10:00:01.000:D:btgnss_ui: ${m}\n`;
			}, MARK);
			await waitFor(p, (m) => document.querySelector('pre.logview').textContent.includes(m), MARK);
			// Report: GitHub issue with the header from before the tail and the mark
			await report(p, 'github');
			await waitFor(p, () => window.__calls.some((c) => c.method === 'open_url'));
			const url = (await p.calls('open_url'))[0].args.url;
			const body = decodeURIComponent(url.split('&body=')[1]);
			ok(url.startsWith('https://github.com/ykasidit/bluetooth_gnss/issues/new?title='), `${tag}: issue url ${url.slice(0, 80)}`);
			ok(body.includes('device: Amazon KFTRWI'), `${tag}: L13 the issue lacks the start header before the tail`);
			ok(body.includes(MARK) && body.includes('NEWLINE-ONE'), `${tag}: the issue lacks the mark / last lines`);
			ok((await dlogs(p)).includes('log: report via github'), `${tag}: the choice is logged`);
			if (p.errors.length)
				fail(`${tag}: page errors: ${p.errors.join(' | ')}`);
			await p.close();
		}

	// Delete the log keeps the start header (L3-D3); the lines go
	{
		const p = await h.open({ answers });
		await setup(p, 20000);
		await openLog(p);
		await p.page.click('#logclear');
		await p.page.waitForSelector('dialog button.main');
		await p.page.click('dialog button.main');
		await waitFor(p, () => window.__calls.some((c) => c.method === 'clear_trace_file'));
		await waitFor(p, () => !document.querySelector('pre.logview').textContent.includes('hb: service up'));
		await p.page.evaluate(() => {
			window.__trace += '2026-12-20 12:00:01.000:D:btgnss: after the delete\n';
		});
		await waitFor(p, () => document.querySelector('pre.logview').textContent.includes('after the delete'));
		await report(p, 'github');
		await waitFor(p, () => window.__calls.some((c) => c.method === 'open_url'));
		const body = decodeURIComponent((await p.calls('open_url'))[0].args.url.split('&body=')[1]);
		ok(body.includes('after the delete') && !body.includes('hb: service up'), 'delete: the issue holds the deleted lines');
		ok(body.includes('process start'), 'delete: the issue has no start header');
		await p.close();
	}

	// Send the log file: the whole trace at the tap, gzipped, through the share sheet; the file kept for the chosen app
	{
		const p = await h.open({ answers });
		await setup(p, 3 << 20);
		await p.page.evaluate(() => {
			window.__out['stale.txt.gz'] = 'x'; // a killed share's leftover
		});
		await openLog(p);
		await waitFor(p, () => !('stale.txt.gz' in window.__out));
		const want = await p.page.evaluate(() => window.__trace);
		await report(p, 'file');
		await waitFor(p, () => window.__shared.length === 1, null, 30000);
		const sh = await p.page.evaluate(() => window.__shared[0]);
		ok(Object.keys(await p.page.evaluate(() => window.__out)).join() === sh.args.name, 'send: the shared file stays for the app the person picks (P46-F5)');
		ok(/^bluetooth_gnss_log_2026\.12\.200\+202612200_\d{8}-\d{4}\.txt\.gz$/.test(sh.args.name), `send: name ${sh.args.name}`);
		ok(sh.args.dir === 'share_tmp' && sh.args.mime === 'application/gzip', 'send: dir / mime');
		ok(/gzip-compressed text/.test(sh.args.subject), 'send: subject');
		const back = zlib.gunzipSync(Buffer.from(sh.b64, 'base64')).toString('latin1');
		ok(back === want, `send: gunzips to ${back.length} bytes, the trace had ${want.length}`);
		ok(Buffer.from(sh.b64, 'base64').length < want.length / 2, 'send: compressed');
		ok(await p.page.locator('dialog').count() === 0, 'send: the progress dialog closed');
		await p.close();
	}

	// Cancel while packing: no share, the file removed, logged
	{
		const p = await h.open({ answers });
		await setup(p, 50000);
		await openLog(p);
		await p.page.evaluate(() => {
			window.__hold = true;
		});
		await report(p, 'file');
		await p.page.waitForSelector('#logpacktext');
		await p.page.click('dialog button:has-text("Cancel")');
		await waitFor(p, () => window.__calls.some((c) => c.method === 'dlog' && c.args.msg === 'log: sending the log file cancelled'));
		ok(await p.page.evaluate(() => window.__shared.length === 0), 'cancel: shared anyway');
		ok(await p.page.evaluate(() => Object.keys(window.__out).length === 0), 'cancel: a file left');
		// leaving the page while packing cancels too
		await p.page.evaluate(() => {
			window.__calls.length = 0;
		});
		await report(p, 'file');
		await p.page.waitForSelector('#logpacktext');
		await p.go('#/');
		await waitFor(p, () => window.__calls.some((c) => c.method === 'dlog' && c.args.msg === 'log: sending the log file cancelled'));
		ok(await p.page.locator('dialog').count() === 0, 'leave: the dialog stays');
		await p.close();
	}

	// not enough free space: said, nothing packed or shared
	{
		const p = await h.open({ answers });
		await setup(p, 2 << 20);
		await p.page.evaluate(() => {
			window.__free = 100 << 10;
		});
		await openLog(p);
		await report(p, 'file');
		await p.page.waitForFunction(() => (document.getElementById('notice') || {}).textContent?.includes('Not enough free space'));
		ok((await dlogs(p)).some((l) => l.startsWith('log: not enough free space to pack the log')), 'space: logged');
		ok(await p.page.evaluate(() => window.__shared.length === 0 && !window.__calls.some((c) => c.method === 'file_write')), 'space: packed anyway');
		await p.close();
	}

	// a share that fails: told for 10 s, logged once without a path, the file removed
	{
		const p = await h.open({ answers });
		await setup(p, 30000);
		await p.page.evaluate(() => {
			window.__shareFails = true;
		});
		await openLog(p);
		for (let k = 1; k <= 2; k++) {
			await report(p, 'file');
			await waitFor(p, (n) => window.__shared.length === n, k);
			await p.page.waitForFunction(() => (document.getElementById('notice') || {}).textContent?.includes('Could not send the log file'));
			await waitFor(p, () => Object.keys(window.__out).length === 0);
		}
		const lines = (await dlogs(p)).filter((l) => l.includes('could not send the log file'));
		ok(lines.length === 1, `share fail: ${lines.length} lines: ${lines}`);
		ok(lines[0] && lines[0].includes('at share: CallError') && !lines[0].includes('/data'), `share fail: ${lines[0]}`);
		await p.close();
	}

	// Share selection / Copy selection: disabled until lines are selected; the selected text goes out
	{
		const p = await h.open({ answers });
		await setup(p, 5000);
		await openLog(p);
		ok(await p.page.locator('#logshare').isDisabled(), 'select: Share selection enabled without a selection');
		await p.page.evaluate(() => {
			const sp = document.querySelectorAll('pre.logview span')[1];
			const r = document.createRange();
			r.selectNodeContents(sp.firstChild);
			const s = window.getSelection();
			s.removeAllRanges();
			s.addRange(r);
		});
		await waitFor(p, () => !document.getElementById('logshare').disabled);
		const want = await p.page.evaluate(() => document.querySelectorAll('pre.logview span')[1].firstChild.textContent);
		await p.page.click('#logshare');
		await waitFor(p, () => window.__calls.some((c) => c.method === 'share_text'));
		const c = (await p.calls('share_text'))[0].args;
		ok(c.text === want && c.subject === 'Bluetooth GNSS log lines', `select: shared ${JSON.stringify(c).slice(0, 120)}`);
		// more than one Android intent can carry goes as a file (final 13 F4)
		const long = await p.page.evaluate(() => {
			const sp = document.querySelectorAll('pre.logview span')[1];
			sp.firstChild.textContent = 'x'.repeat(150000);
			const r = document.createRange();
			r.selectNodeContents(sp.firstChild);
			const s = window.getSelection();
			s.removeAllRanges();
			s.addRange(r);
			const n = window.__calls.length;
			return n;
		});
		await waitFor(p, () => String(window.getSelection()).length > 100000);
		await p.page.click('#logshare');
		await waitFor(p, () => window.__calls.some((x) => x.method === 'share_file'));
		const cs = (await p.page.evaluate((n) => window.__calls.slice(n), long));
		const w = cs.find((x) => x.method === 'file_write'), f = cs.find((x) => x.method === 'share_file');
		ok(!cs.some((x) => x.method === 'share_text') && w && atob(w.args.b64).length === 150000 && f.args.name === w.args.name && f.args.mime === 'text/plain',
			'select: a long selection is not shared as a file');
		await p.close();
	}

	// GitHub link no app took: said, logged
	{
		const p = await h.open({ answers });
		await setup(p, 5000);
		await p.page.evaluate(() => {
			window.__openOk = false;
		});
		await openLog(p);
		await report(p, 'github');
		await p.page.waitForFunction(() => (document.getElementById('notice') || {}).textContent?.includes('Could not open the browser'));
		ok((await dlogs(p)).includes('log: could not open the issue link (no app took it)'), 'no browser: logged');
		await p.close();
	}

	// the full log on a GitHub issue: the person's choice, saved whole in Downloads, told how to attach, named in the issue
	for (const [name, set] of [['saved', ''], ['fails', '__saveFails'], ['no way', '__noDownloads'], ['cancel', '']]) {
		const p = await h.open({ answers, viewport: { width: 360, height: 780 } });
		await setup(p, 300000);
		await p.page.evaluate((k) => {
			if (k)
				window[k] = true;
		}, set);
		await openLog(p);
		await report(p, 'github', 'full');
		if (set === '') {
			await waitFor(p, () => (document.querySelector('dialog') || { textContent: '' }).textContent.includes(' (1).txt.gz'));
			const got = await p.page.evaluate(() => window.__saved);
			ok(zlib.gunzipSync(Buffer.from(got.b64, 'base64')).toString().includes('process start'), `${name}: the whole log`);
			ok((await p.calls('open_url')).length === 0, `${name}: GitHub waits for the person`);
			ok(await p.page.$eval('dialog', (d) => d.scrollWidth <= d.clientWidth && d.getBoundingClientRect().right <= innerWidth), `${name}: the long name stays inside`);
			await p.page.click(`dialog .brow button${name === 'cancel' ? ':not(.main)' : '.main'}`);
		}
		if (name === 'cancel') {
			await p.page.waitForTimeout(300);
			ok((await p.calls('open_url')).length === 0, 'cancelled: no GitHub');
		} else {
			await waitFor(p, () => window.__calls.some((c) => c.method === 'open_url'));
			const body = new URL((await p.calls('open_url'))[0].args.url).searchParams.get('body');
			ok(body.includes('(1).txt.gz') === (set === ''), `${name}: the issue names the file only when there is one`);
			ok(body.includes('device: Amazon'), `${name}: the end of the log is in the text`);
		}
		await p.close();
	}

	// Help, Report a problem, About
	for (const [lang, prefs] of [['en', {}], ['ja', { app_lang: 'ja' }]]) {
		const p = await h.open({ prefs, answers, hash: '#/help' });
		await p.page.waitForSelector('#help_battery');
		const t = await p.text('#page');
		ok(lang === 'ja' ? t.includes('はじめに') || /受信機/.test(t) : t.includes('tap the big button') && t.includes('Sending location to your apps'), `help ${lang}: the main screen's words`);
		ok(!/\btabs?\b/.test(t), `help ${lang}: names a tab`);
		await p.page.click('#help_battery');
		await waitFor(p, () => window.__calls.some((c) => c.method === 'open_battery_optimization_settings'));
		await p.page.click('#help_readme');
		await waitFor(p, () => window.__calls.some((c) => c.method === 'open_url'));
		ok((await p.calls('open_url'))[0].args.url === 'https://github.com/ykasidit/bluetooth_gnss#readme', 'help: README address');
		await p.page.click('#help_guide');
		await waitFor(p, () => location.hash === '#/guide');
		await p.close();
	}
	{
		const p = await h.open({ answers, hash: '#/help' });
		await p.page.click('#help_issues');
		await waitFor(p, () => location.hash === '#/log');
		await p.page.waitForSelector('#logreport');
		ok((await p.text('#page h1')) === 'Report a problem', 'the log is on the page named for what it is for');
		if (await p.page.isVisible('#menubtn')) // a wide screen has the menu beside the page
			await p.page.click('#menubtn');
		const menu = await p.text('#menu');
		const order = ['Help', 'Report a problem', 'About'].map((x) => menu.indexOf(x));
		ok(order.every((x, i) => x >= 0 && (i === 0 || x > order[i - 1])) && !/\bLog\b/.test(menu), `menu order: ${menu}`);
		await p.close();
	}
	{
		const p = await h.open({ answers, hash: '#/about' });
		await p.page.waitForSelector('#about_home');
		ok((await p.text('#page')).includes('POSITION_UPDATE'), 'about: the developers line');
		await p.page.click('#about_home');
		await waitFor(p, () => window.__calls.some((c) => c.method === 'open_url' && c.args.url === 'https://github.com/ykasidit/bluetooth_gnss'));
		await p.close();
	}

	// the page's own errors reach the trace masked, a repeat counted; pages opened are named
	{
		const p = await h.open({ answers });
		await p.page.evaluate(() => {
			for (let i = 0; i < 12; i++)
				setTimeout(() => {
					throw new Error(`tile ${i} failed https://tiles.example/15/17876/${i}.pbf`);
				}, 0);
			setTimeout(() => {
				void Promise.reject(new TypeError('no route https://caster.example:2101/MOUNT'));
			}, 0);
		});
		await waitFor(p, () => window.__calls.filter((c) => c.method === 'dlog' && /WEB (ERROR|UNCAUGHT)/.test(c.args.msg)).length >= 3);
		await p.go('#/help');
		await waitFor(p, () => window.__calls.some((c) => c.method === 'dlog' && c.args.msg === 'page: web main -> help'));
		const l = (await dlogs(p)).filter((x) => /WEB (ERROR|UNCAUGHT)/.test(x));
		ok(l.length === 3, `errors: ${l.length} lines (one full, one counted at 10, one rejection): ${l.join(' || ').slice(0, 300)}`);
		ok(l.every((x) => !x.includes('tiles.example') && !x.includes('caster.example')), 'errors: an address in the trace');
		ok(l.some((x) => x.includes('(seen 10 times)')), 'errors: the repeat is not counted');
		await p.close();
	}
	if (!failed)
		console.log('ok: Log (tail, header, search, mark, delete, report link, gzip share, cancel, room, failure, selection), Help, Report a problem, About, page errors; EN/JA, 412/1280 px');
} catch (e) {
	fail(String(e && e.stack || e));
} finally {
	await h.close();
}
