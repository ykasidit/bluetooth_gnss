// The page's own rules as numbers for the Java tests (test_page_vectors): a change of BatRay's page that this app does
// not follow fails there. Run after a change of public/batray:  node web/test/make_vectors.mjs
import fs from 'node:fs';
const P = new URL('../../../../clearevo_online_tools/public/batray/', import.meta.url);
const { linkStep } = await import(new URL('jkbms.js', P)), { afterEnd } = await import(new URL('conn-logic.js', P)), { phonePowerEvent } = await import(new URL('status-logic.js', P));
let seed = 7;
const rnd = (n) => { seed = (seed + 0x6D2B79F5) | 0; let t = Math.imul(seed ^ (seed >>> 15), 1 | seed); t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t; return ((t ^ (t >>> 14)) >>> 0) % n; };
const wait = (end) => [0, 1, 2, 3, 4, 5, 6, 7, 20].map((fails) => afterEnd(end, { autoRe: true, hasDevice: true, fails }).seconds);
const steps = [];
for (let i = 0; i < 3000; i++) {
  const up = 1_000_000, now = up + rnd(4) * rnd(12_000) + rnd(300), at = () => up + rnd(now - up + 1), or = (p, v) => (rnd(100) < p ? v : null);
  const data = or(60, at()), first = data === null ? or(10, at()) : Math.min(data, at()), asked = or(80, at());
  const l = { now, connectedAt: up, askedAt: asked, asks: rnd(6), info: rnd(2) === 1, firstCellAt: first, settingsAt: or(50, at()), lastRxAt: or(80, at()), lastDataAt: data };
  steps.push([now, up, asked, l.asks, l.info ? 1 : 0, first, l.settingsAt, l.lastRxAt, data, linkStep(l).act]);
}
const power = [];
for (let i = 0; i < 300; i++) {
  const ps = {}, a = { pct: rnd(101), chg: rnd(2) === 1 }, b = { pct: rnd(101), chg: rnd(2) === 1 };
  phonePowerEvent(ps, a);
  power.push([a.pct, a.chg ? 1 : 0, b.pct, b.chg ? 1 : 0, phonePowerEvent(ps, b)]);
}
const cents = [51.8371, -10.1299, 0, -0.005, 13.125, 1.005].map((v) => [v, Math.round(v * 100) / 100]);
fs.writeFileSync(new URL('../../app/src/test/resources/page_vectors.json', import.meta.url), JSON.stringify({ down: wait('down'), stalled: wait('stalled'), failed: wait('failed'), steps, power, cents }));
