// BatRay for Android: a simulated battery through the app's own loop and sender, to the live relay, read on the live
// BatRay page (www.clearevo.com/batray/) in Chromium. Run it before a release:  node web/test/live_drive.mjs [shot.png]
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import http from 'node:http';
import net from 'node:net';
import os from 'node:os';
import path from 'node:path';
import tls from 'node:tls';
import { createRequire } from 'node:module';

const { chromium } = createRequire(import.meta.url)('playwright');
const HOST = 'www.clearevo.com', here = path.resolve(import.meta.dirname, '../..');
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'batray-live-')), sleep = (ms) => new Promise((r) => { setTimeout(r, ms); });
let fails = 0;
const check = (ok, what) => { console.log(`${ok ? 'ok' : 'FAIL'}: ${what}`); if (!ok) fails++; };

/** Plain TCP from the JVM here -> TLS to the site, through this machine's proxy when it has one. */
const hop = net.createServer((c) => {
  c.on('error', () => {});
  const wire = (raw) => { const t = tls.connect({ socket: raw, host: HOST, servername: HOST, port: 443 }); t.on('error', () => c.destroy()); t.on('close', () => c.destroy()); c.on('close', () => t.destroy()); t.pipe(c);
    let head = Buffer.alloc(0), sent = false;                               // the JVM names 127.0.0.1 as its host: the site wants its own name
    c.on('data', (d) => {
      if (sent) { t.write(d); return; }
      head = Buffer.concat([head, d]);
      const i = head.indexOf('\r\n\r\n');
      if (i < 0) return;
      sent = true;
      t.write(head.subarray(0, i).toString('latin1').replace(/\r\nHost: [^\r]*/i, `\r\nHost: ${HOST}`)); t.write(head.subarray(i));
    });
  };
  const px = process.env.HTTPS_PROXY ? new URL(process.env.HTTPS_PROXY) : null;
  if (!px) { wire(undefined); return; }
  http.request({ host: px.hostname, port: px.port, method: 'CONNECT', path: `${HOST}:443` }).on('connect', (_r, raw) => wire(raw)).on('error', () => c.destroy()).end();
});
await new Promise((r) => { hop.listen(0, '127.0.0.1', r); });
const jvm = spawn('../android/gradlew', ['-p', '.', '--offline', ':app:testDebugUnitTest', '--tests', '*test_live_drive*', '--rerun', '-q'],
  { cwd: here, env: { ...process.env, BATRAY_LIVE_PORT: String(hop.address().port), BATRAY_LIVE_DIR: dir }, stdio: ['ignore', 'ignore', 'inherit'] });
const ended = new Promise((r) => { jvm.on('exit', r); });
const link = path.join(dir, 'link');
for (let i = 0; i < 300 && !fs.existsSync(link); i++) await sleep(200);
check(fs.existsSync(link), 'the app has a room and a link');
const browser = await chromium.launch(process.env.HTTPS_PROXY ? { proxy: { server: process.env.HTTPS_PROXY } } : {});
const page = await browser.newPage({ viewport: { width: 1200, height: 900 } });
const errors = []; page.on('pageerror', (e) => errors.push(e.message));
await page.goto(fs.readFileSync(link, 'utf8'), { waitUntil: 'domcontentloaded' });
const text = () => page.evaluate(() => document.body.innerText);
const until = async (what, f, ms) => { for (let i = 0; i < ms / 250; i++) { if (f(await text())) { check(true, what); return; } await sleep(250); } check(false, what); };
await until('the page shows the battery by name', (t) => t.includes('DEMO battery'), 20000);
await until('its charge', (t) => /\b(5[5-9]|6[0-4])\s*%/.test(t), 15000);
await until('the share\'s name', (t) => t.includes('DEMO bench'), 12000);
const soc = async () => (/\b(5[5-9]|6[0-4])\s*%/.exec(await text()) || [])[1];
const seen = new Set(); for (let i = 0; i < 24; i++) { seen.add(await soc()); await sleep(250); }
check(seen.size >= 3, `it moves (${[...seen].join(' ')})`);
if (process.argv[2]) await page.screenshot({ path: process.argv[2] });
fs.writeFileSync(path.join(dir, 'quiet'), '');
await sleep(17000);
const t = await text();
check(/not connected|no reading|not reading|waiting|no Bluetooth|last/i.test(t), 'a battery that went quiet is not shown as live');
if (process.argv[2]) await page.screenshot({ path: process.argv[2].replace('.png', '_quiet.png') });
check(!errors.length, `no page errors ${errors.join('; ')}`);
fs.writeFileSync(path.join(dir, 'end'), '');
await browser.close(); await ended; hop.close(); fs.rmSync(dir, { recursive: true });
console.log(fails ? `${fails} failed` : 'ok: the live BatRay page shows what the app reads');
process.exit(fails ? 1 : 0);
