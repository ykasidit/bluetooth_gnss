// The app's page in Chromium over a pretend shell: first run, two batteries, a lost one, sharing, adding, the chart; at
// phone and tablet width. node web/test/browser_check.mjs [folder for pictures]
import fs from 'node:fs';
import http from 'node:http';
import path from 'node:path';
import { createRequire } from 'node:module';

const { chromium } = createRequire(import.meta.url)('playwright');
const root = path.resolve(import.meta.dirname, '..'), shots = process.argv[2] || '';
const srv = http.createServer((q, r) => {
  const f = path.join(root, path.basename(new URL(q.url, 'http://x').pathname) || 'index.html');
  if (!fs.existsSync(f)) { r.writeHead(404).end(); return; }
  r.writeHead(200, { 'content-type': f.endsWith('.js') ? 'text/javascript' : 'text/html' }).end(fs.readFileSync(f));
});
await new Promise((ok) => { srv.listen(0, '127.0.0.1', ok); });
let fails = 0;
const check = (ok, what) => { console.log(`${ok ? 'ok' : 'FAIL'}: ${what}`); if (!ok) fails++; };

function pretend() {
  const cells = (n, v) => Array.from({ length: n }, (_, i) => ({ n: i + 1, v: v + i * 0.001 }));
  const w = window; w.calls = [];
  w.st = { version: '0.1.0', watch: false, running: false, packs: [], share: { on: false, name: 'BatRay', link: null }, off: [], log: { on: false, sent_at: 0, why: '' }, bt_reset: true, auto_start: true, auto_connect: true, setup: { near: false, notify: true, bluetooth: true, battery: false, location: true, old: true, can_reset: true }, days: 0 };
  w.nmc = { id: 0, name: 'Sea hut NMC', phase: 'reading', drops: 0, fails: 0, why: '', age_s: 1, faults: '', alerts: [], reading: { soc: 57, packV: 51.83, current: -12.4, power: -642.7, cellMin: 3.698, cellMax: 3.71, cellDelta: 0.012, remainAh: 142.2, temp1: 31, temp2: 30.5, tempMos: 34, chgMos: true, dsgMos: true, balancing: 0, cells: cells(14, 3.698) } };
  w.lfp = { id: 1, name: 'JK_PB1A16S15P', phase: 'waiting', next_s: 38, drops: 4, fails: 9, why: 'the link dropped (Android code 8)', age_s: 5400, faults: 'Cell voltage too low', alerts: ['silent'], reading: { soc: 22, packV: 50.1, current: 0, power: 0, cellMin: 2.9, cellMax: 3.2, cellDelta: 0.3, chgMos: true, dsgMos: false, cells: cells(16, 3.1) } };
  w.shell = { call(name, a) {
    a = JSON.parse(a); if (name !== 'state' && name !== 'find') w.calls.push([name, a]);
    if (name === 'state') return JSON.stringify(w.st);
    if (name === 'find') return JSON.stringify({ why: '', list: [{ name: 'JK_B1A24S15P', addr: 'C8:47:80:00:12:34', rssi: -61, jk: true }, { name: '<b>x</b>', addr: 'C8:47:80:00:12:35', rssi: -80, jk: false }] });
    if (name === 'add') { w.st.packs = [w.nmc]; w.st.running = true; }
    if (name === 'debug') { w.st.log = { on: a.on, sent_at: a.on ? Date.now() : 0, why: '' }; }
    if (name === 'share') { w.st.share = { on: a.on, name: a.name, link: 'x', state: 'live', viewers: 1, proven: false, unproven: 'the phone is unlocked or modified' }; }
    if (name === 'off') w.st.off = a.list;
    if (name === 'crashed') return '{"ok":false}';
    if (name === 'history') { const n = 240, f = (g) => Array.from({ length: n }, (_, i) => (i > 100 && i < 120 ? null : g(i))); setTimeout(() => w.batrayAnswer(a.n, { from: Date.UTC(2026, 11, 28, 5), step: 360000, soc: f((i) => 60 + 30 * Math.sin(i / 38)), v: f((i) => 52 + Math.sin(i / 38)), a: f((i) => 40 * Math.cos(i / 38)), low: f((i) => 3.6 + 0.1 * Math.sin(i / 38)), high: f((i) => 3.63 + 0.1 * Math.sin(i / 38)), spread: f(() => 0.03) }), 50); }
    return '{"ok":true}';
  } };
}

const b = await chromium.launch();
for (const [name, width, height, zoom] of [['phone', 360, 740, 1], ['small', 320, 568, 1.3], ['tablet', 1280, 800, 1]]) {
  const p = await b.newPage({ viewport: { width, height }, deviceScaleFactor: 2 });
  const errors = []; p.on('pageerror', (e) => errors.push(e.message)); p.on('console', (m) => { if (m.type() === 'error') errors.push(m.text()); });
  await p.addInitScript(pretend);
  await p.goto(`http://127.0.0.1:${srv.address().port}/`);
  if (zoom !== 1) await p.addStyleTag({ content: `body{font-size:${16 * zoom}px}` });
  const wide = () => p.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1);
  const shot = async (n) => { if (shots) await p.screenshot({ path: path.join(shots, `${name}_${n}.png`), fullPage: true }); };
  const called = (n) => p.evaluate((x) => window.calls.filter((c) => c[0] === x).map((c) => c[1]), n);
  await p.getByText('Watch your battery from anywhere').waitFor();
  check(await wide(), `${name}: the first page fits`);
  await shot('1first');
  await p.click('#add');
  check((await called('permissions')).length === 1 && !(await p.isVisible('#find')), `${name}: Add asks for what is missing first`);
  await p.evaluate(() => { window.st.setup.near = true; window.st.setup.battery = true; });
  await p.waitForFunction(() => document.getElementById('setup').hidden);
  await p.click('#add');
  await p.getByText('JK_B1A24S15P').waitFor();
  check(await p.getByText('<b>x</b>').isVisible(), `${name}: a device's name is text`);
  await shot('2find');
  await p.locator('#found button').first().click();
  await p.getByRole('heading', { name: 'Sea hut NMC' }).waitFor();
  check((await called('watch')).length === 1, `${name}: adding starts the watch`);
  await p.evaluate(() => { window.st.packs = [window.nmc, window.lfp]; });
  await p.getByText('Not connected, next try in 38 s').waitFor();
  check(await p.getByText('Cell voltage too low').isVisible(), `${name}: the BMS's fault is on the card`);
  await p.locator('summary', { hasText: 'Last 24 hours' }).first().click();
  await p.locator('svg.chart path').first().waitFor();
  await p.locator('summary', { hasText: 'All cells' }).first().click();
  check(await wide(), `${name}: two batteries, a chart and the cells fit`);
  await shot('3two');
  await p.getByRole('button', { name: 'Cells', exact: true }).click();
  check(await p.locator('svg.chart path').count() === 2, `${name}: lowest and highest cell`);
  await p.locator('#shareOn').click();
  await p.locator('dialog[open]').waitFor();
  await shot('4ask');
  await p.click('#askNo');
  check((await called('share')).length === 0 && !(await p.isChecked('#shareOn')), `${name}: Cancel shares nothing`);
  await p.locator('#shareOn').click(); await p.fill('#askInput', 'Sea hut'); await p.click('#askYes');
  await p.getByText('1 screen is watching').waitFor();
  await p.locator('summary', { hasText: 'Alerts' }).click();
  await p.locator('#rule_no_charge').click();
  check(JSON.stringify((await called('off'))[0]) === '{"list":["no_charge"]}', `${name}: an alert can be switched off`);
  await shot('5all');
  check(await wide(), `${name}: everything open fits`);
  const small = await p.evaluate(() => [...document.querySelectorAll('button,summary,.sw')].filter((e) => e.offsetParent && e.getBoundingClientRect().height < (e.classList.contains('sw') ? 32 : 48)).map((e) => e.textContent || e.id));
  check(!small.length, `${name}: every button is big enough ${small.join()}`);
  await p.locator('.card button', { hasText: 'Remove' }).first().click(); await p.click('#askYes');
  check((await called('remove'))[0].id === 0, `${name}: remove asks, then removes`);
  await p.click('#add').catch(() => {});
  check(await p.evaluate(() => window.batrayBack()) && !(await p.isVisible('#find')), `${name}: Back leaves the search`);
  check(!(await p.evaluate(() => window.batrayBack())), `${name}: then Back is Android's`);
  check(!errors.length, `${name}: no errors ${errors.join('; ')}`);
  await p.close();
}
await b.close(); srv.close();
console.log(fails ? `${fails} failed` : 'all ok');
process.exit(fails ? 1 : 0);
