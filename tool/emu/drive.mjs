// Uses the app on the emulated phone as a person does, with the simulated receiver (receiver.py), and checks what
// Android itself says: node tool/emu/drive.mjs <apk> <out dir>
import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import net from 'node:net';
const [apk, out, release] = process.argv.slice(2);
const P = 'com.clearevo.bluetooth_gnss', NAME = 'Test GNSS receiver';
fs.mkdirSync(out, { recursive: true });
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const adb = (...a) => execFileSync('adb', a, { encoding: 'utf8', timeout: 180000, maxBuffer: 1 << 27 });
const sh = (c) => { try { return adb('shell', c); } catch (e) { return String(e.stdout || '') + String(e.stderr || ''); } };
let n = 0;
const shot = (name) => fs.writeFileSync(`${out}/${String(++n).padStart(2, '0')}_${name}.png`, execFileSync('adb', ['exec-out', 'screencap', '-p'], { maxBuffer: 1 << 27 }));
const t0 = Date.now();
let bad = 0;
function ok(c, what) {
	console.log(`${c ? 'ok' : 'FAIL'} [${Math.round((Date.now() - t0) / 1000)} s] ${what}`);
	if (!c)
		bad++;
	return c;
}
async function until(f, ms, what) {
	const end = Date.now() + ms;
	for (;;) {
		let r = null;
		try {
			r = await f();
		} catch (e) {
			r = null;
			if (Date.now() > end)
				console.log('  last error:', String(e.message).slice(0, 200));
		}
		if (r || Date.now() > end)
			return what ? (ok(!!r, what), r) : r;
		await sleep(1000);
	}
}
const receiver = (word) => new Promise((res, rej) => {
	const s = net.connect(7788, '127.0.0.1', () => s.write(word + '\n'));
	let d = '';
	s.on('data', (x) => { d += x; }).on('end', () => res(JSON.parse(d))).on('error', rej);
});

// Android's own screens: find a text or id on it and tap its middle
function nodes() {
	sh('uiautomator dump /sdcard/ui.xml');
	return [...sh('cat /sdcard/ui.xml').matchAll(/<node [^>]*>/g)].map((m) => {
		const a = (k) => (new RegExp(` ${k}="([^"]*)"`).exec(m[0]) || [])[1] || '';
		const b = a('bounds').match(/\d+/g).map(Number);
		return { text: a('text'), id: a('resource-id'), desc: a('content-desc'), x: (b[0] + b[2]) >> 1, y: (b[1] + b[3]) >> 1 };
	});
}
async function tap(re, ms = 20000) {
	const r = await until(() => {
		const l = nodes(), h = l.find((x) => re.test(x.text)) || l.find((x) => re.test(x.desc)) || l.find((x) => re.test(x.id));
		if (!h)
			return false;
		sh(`input tap ${h.x} ${h.y}`);
		return true;
	}, ms);
	if (!r)
		console.log(`  no ${re} on the screen: ${nodes().map((x) => x.text || x.desc).filter(Boolean).join(' | ').slice(0, 400)}`);
	return r;
}

// the app's page, over the WebView's debug socket (debug build)
async function page(js) {
	const pid = sh(`pidof ${P}`).trim();
	if (!pid)
		throw new Error('the app is not running');
	adb('forward', 'tcp:9555', `localabstract:webview_devtools_remote_${pid}`);
	const l = await (await fetch('http://127.0.0.1:9555/json')).json();
	const ws = new WebSocket(l.find((x) => x.type === 'page').webSocketDebuggerUrl);
	await new Promise((r, j) => { ws.onopen = r; ws.onerror = () => j(new Error('devtools')); });
	const r = await new Promise((res) => { ws.onmessage = (e) => res(JSON.parse(e.data)); ws.send(JSON.stringify({ id: 1, method: 'Runtime.evaluate', params: { expression: js, awaitPromise: true, returnByValue: true } })); });
	ws.close();
	if (r.result.exceptionDetails)
		throw new Error(JSON.stringify(r.result.exceptionDetails).slice(0, 300));
	return r.result.result.value;
}
const click = (text) => page(`(() => { const v = [...document.querySelectorAll('button')].filter((b) => b.offsetParent !== null && !b.disabled); const b = v.find((x) => x.innerText.includes(${JSON.stringify(text)})); if (b) b.click(); return !!b; })()`);
const sees = (text) => page(`document.body.innerText.toLowerCase().includes(${JSON.stringify(text.toLowerCase())})`);

/** the phone's own GPS position, as every other app gets it */
function phonePos() {
	const m = /last location=Location\[gps ([-\d.]+),([-\d.]+)/.exec(sh('dumpsys location'));
	return m ? [Number(m[1]), Number(m[2])] : null;
}
async function follows(what, ms = 40000) {
	let d = NaN;
	await until(async () => {
		const p = phonePos(), r = await receiver('pos');
		d = p ? Math.hypot((p[0] - r.lat) * 111320, (p[1] - r.lon) * 111320 * Math.cos(r.lat * Math.PI / 180)) : NaN;
		return d < 15; // the circle moves 2 m a second
	}, ms);
	ok(d < 15, `${what} (${Number.isNaN(d) ? 'no position' : d.toFixed(1) + ' m from the receiver'})`);
}

try {
	console.log('phone: Android', sh('getprop ro.build.version.release').trim(), 'ABIs', sh('getprop ro.product.cpu.abilist').trim());
	console.log(adb('install', '-r', '-g', apk).trim());
	sh(`appops set ${P} android:mock_location allow; settings put global development_settings_enabled 1; settings put secure location_mode 3`);
	sh('svc bluetooth enable');
	await until(() => sh('settings get global bluetooth_on').trim() === '1', 30000, 'Bluetooth is on');

	// pair in Android's settings
	sh('am start -a android.settings.BLUETOOTH_SETTINGS');
	await sleep(4000);
	await tap(/^Pair new device$/);
	ok(await tap(new RegExp(`^${NAME}$`), 60000), 'the receiver is in the phone\'s Bluetooth list');
	shot('pairing');
	await tap(/^(Pair|PAIR|OK)$/, 20000);
	await until(() => new RegExp(NAME).test(sh('dumpsys bluetooth_manager').split(/Bonded devices/i)[1] || ''), 30000, 'paired') || (() => { shot('not_paired'); throw new Error('not paired'); })();
	shot('paired');

	sh('logcat -c');
	sh(`am start -n ${P}/.MainActivity`);
	await until(() => sees('Setup'), 90000, 'the app\'s main screen is up');
	shot('app_start');
	await page("location.hash = '#/picker?then=connect'");
	ok(await until(() => click(NAME), 30000), 'the receiver is in the app\'s list, chosen');
	await until(() => sees('Connected to'), 60000, 'connected');
	await follows('Android\'s GPS position follows the receiver');
	await sleep(5000);
	shot('connected');

	// in front of other apps: the app in the background
	sh('input keyevent HOME');
	await sleep(20000);
	await follows('still follows with the app in the background');

	// auto-reconnect is off on a new install: the app says the link is lost and stays there
	await receiver('off');
	sh(`am start -n ${P}/.MainActivity`);
	await until(() => sees('Lost the connection to'), 60000, 'receiver switched off: the app says the connection is lost');
	shot('lost');
	await receiver('on');

	// with auto-reconnect on
	ok(await page("(() => { const b = document.getElementById('ar'); if (!b) return false; if (!b.checked) b.click(); return b.checked; })()"), 'auto-reconnect switched on');
	ok(await until(() => click('Connect to'), 20000), 'Connect tapped');
	await until(() => sees('Connected to'), 60000, 'connected again');
	await follows('the position follows');
	await receiver('off');
	await until(() => sees('Trying again'), 60000, 'receiver switched off: the app says it is trying again');
	shot('trying_again');
	const links = (await receiver('on')).links;
	await until(async () => (await receiver('pos')).links > links, 90000, 'receiver switched on: the app connected again by itself');
	await follows('and the position follows again', 60000);
	shot('back');

	await receiver('nofix');
	await until(() => sees('no fix'), 40000, 'no fix: the app says so');
	shot('no_fix');
	await receiver('fix');
	await follows('fix again: the position follows', 40000);

	// Android ends the app's process (low memory): what the person is left with
	const before = (await receiver('pos')).links;
	adb('root');
	await sleep(3000);
	sh('input keyevent HOME');
	sh(`kill -9 $(pidof ${P})`);
	const again = await until(async () => (await receiver('pos')).links > before, 60000);
	console.log(again ? 'note: process ended by Android: connected again by itself' : 'note: process ended by Android: not connected again within 60 s; notifications: '
		+ [...sh('dumpsys notification --noredact').matchAll(/android\.(?:title|text)=String \(([^)]*)\)/g)].map((m) => m[1]).join(' | ').slice(0, 400));
	sh(`am start -n ${P}/.MainActivity`);
	await sleep(8000);
	shot('after_kill');
	if (!again) {
		ok(await until(() => click('Connect to'), 60000), 'after that: Connect tapped');
		await until(() => sees('Connected to'), 60000, 'connected');
	}
	await follows('after the process was ended: the position follows');

	ok(await click('Disconnect'), 'Disconnect tapped');
	await until(async () => !(await receiver('pos')).open, 30000, 'the link is closed');
	shot('disconnected');
} catch (e) {
	ok(false, `stopped: ${e.stack}`);
	shot('stopped');
}
const log = adb('logcat', '-d', '-b', 'main,system,crash');
if (release) { // what Google Play gets: shrunk by R8, its page not reachable from outside, so only through the screen
	try {
		sh('logcat -c');
		adb('uninstall', P);
		console.log('release build:', adb('install', '-g', release).trim());
		sh(`appops set ${P} android:mock_location allow`);
		sh(`am start -n ${P}/.MainActivity`);
		// Google Play services may end itself (an update); Android then ends every app that uses it at that moment
		const gone = () => /Killing \d+:com\.clearevo\.\S+ .*depends on provider com\.google\.android\.gms/.test(sh('logcat -d -b system'));
		await sleep(15000);
		if (gone()) {
			console.log('note: Google Play services ended itself and Android ended the app with it: opened again');
			sh(`am start -n ${P}/.MainActivity`);
		}
		ok(await tap(/^(Choose receiver and connect|Connect to )/, 90000), 'release build: the main screen is up, Connect tapped');
		ok(await tap(new RegExp(NAME), 30000), 'release build: the receiver chosen');
		await follows('release build: the position follows', 60000);
		shot('release_connected');
		ok(await tap(/^Disconnect$/), 'release build: Disconnect tapped');
		await until(async () => !(await receiver('pos')).open, 30000, 'release build: the link is closed');
	} catch (e) {
		ok(false, `release build stopped: ${e.stack}`);
	}
	shot('release_end');
	const rl = adb('logcat', '-d', '-b', 'main,system,crash');
	fs.writeFileSync(`${out}/logcat_release.txt`, rl);
	ok(!/FATAL EXCEPTION[\s\S]{0,400}com\.clearevo|ANR in com\.clearevo/.test(rl), 'release build: no crash, no "not responding"');
}
fs.writeFileSync(`${out}/logcat.txt`, log);
ok(!/FATAL EXCEPTION[\s\S]{0,400}com\.clearevo|ANR in com\.clearevo/.test(log) && !/session record not written/.test(log), 'no crash, no "not responding", the session record written');
fs.writeFileSync(`${out}/app_trace.txt`, log.split('\n').filter((l) => / System\.out: 20\d\d-/.test(l)).join('\n'));
console.log(bad ? `${bad} FAILED` : 'ALL OK');
process.exit(bad ? 1 : 0);
