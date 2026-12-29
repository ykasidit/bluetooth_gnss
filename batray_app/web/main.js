// BatRay for Android, the page: asks the shell for the state once a second and shows it. Nothing here is state of its
// own but what the person has open. Text is set, never built into markup.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { CHARTS, FRESH_S, RULES, figures, flow, known, packStatus, path, range, shareText, steps, switches, unprovenText, logText } from './page-logic.js';

const $ = (id) => document.getElementById(id);
const shell = window.shell;
const call = (name, args = {}) => JSON.parse(shell.call(name, JSON.stringify(args)));
const waiting = new Map();
let calls = 0;
window.batrayAnswer = (n, r) => { const f = waiting.get(n); waiting.delete(n); if (f) f(r); };
/** A slow call: its answer comes later. */
const later = (name, args) => new Promise((done) => { calls++; waiting.set(calls, done); call(name, { ...args, n: calls }); });

const set = (el, text) => { if (el.textContent !== text) el.textContent = text; };
const el = (tag, cls = '', text = '') => { const e = document.createElement(tag); if (cls) e.className = cls; if (text) e.textContent = text; return e; };
const button = (text, on, cls = '') => { const b = el('button', cls, text); b.onclick = on; return b; };

let state = null, finding = false;
const cards = new Map();

/** A question; resolves to the text typed (or true), or null. */
function ask(title, text, yes, input = null) {
  set($('askTitle'), title); set($('askText'), text); $('askText').hidden = !text; set($('askYes'), yes);
  $('askInput').hidden = input === null; $('askInput').value = input || '';
  const d = $('ask');
  return new Promise((done) => {
    const end = (v) => { d.onclose = null; if (d.open) d.close(); done(v); };
    d.onclose = () => end(null);
    $('askNo').onclick = () => end(null);
    $('askYes').onclick = () => end(input === null ? true : $('askInput').value.trim() || null);
    d.showModal();
  });
}

function makeCard(id) {
  const c = { root: el('section', 'card'), name: el('h2'), status: el('div', 'dim'), body: el('div'), soc: el('b'), dir: el('span'), bar: el('div', 'bar'), fill: el('i'), figs: el('div', 'figs'), sw: el('div', 'dim'), alarm: el('div', 'alarm'), cells: el('div', 'cells'), chart: 'soc', hist: null, histAt: 0, box: el('div'), figEls: [], foot: el('div', 'dim') };
  c.status.setAttribute('role', 'status');
  const socRow = el('div', 'soc'); socRow.append(c.soc, c.dir); c.bar.append(c.fill);
  const cellsBox = el('details'); cellsBox.append(el('summary', '', 'All cells'), c.cells);
  const hist = el('details'); hist.append(el('summary', '', 'Last 24 hours'), c.box);
  hist.ontoggle = () => { if (hist.open) void loadHistory(id, true); };
  c.hOpen = () => hist.open;
  c.now = button('Try now', () => { call('now', { id }); });
  const btns = el('div', 'btns');
  btns.append(c.now, button('Rename', () => { void rename(id); }, 'text'), button('Remove', () => { void remove(id); }, 'text'));
  c.body.append(socRow, c.bar, c.figs, c.sw, cellsBox, hist);
  c.root.append(c.name, c.status, c.alarm, c.body, c.foot, btns);
  return c;
}

const nameOf = (id) => state.packs.find((p) => p.id === id)?.name || '';
async function rename(id) {
  const n = await ask('Name', '', 'Save', nameOf(id));
  if (n) { call('rename', { id, name: n }); refresh(); }
}
async function remove(id) {
  if (await ask(`Remove ${nameOf(id)}?`, 'BatRay stops reading it. The readings kept so far stay on this phone.', 'Remove')) { call('remove', { id }); refresh(); }
}

function showCard(c, p) {
  const r = p.reading || null, s = packStatus(p);
  set(c.name, p.name); set(c.status, s.text); c.status.className = s.tone;
  c.body.hidden = !r;
  c.now.hidden = p.phase !== 'waiting';
  const al = [...(p.faults ? [`BMS: ${p.faults}`] : []), ...(p.alerts || []).filter((x) => x !== 'bms_alarm').map((x) => (RULES.find((k) => k[0] === x) || [x, x])[1])];
  c.alarm.hidden = !al.length; set(c.alarm, al.join('. '));
  set(c.foot, p.drops || p.fails ? `In the last hour: ${p.drops} lost connections, ${p.fails} times no connection after 3 tries` : ''); c.foot.hidden = !c.foot.textContent;
  if (!r) return;
  c.body.classList.toggle('old', !(known(p.age_s) && p.age_s <= FRESH_S));
  set(c.soc, known(r.soc) ? `${r.soc} %` : '-'); set(c.dir, flow(r.current));
  c.fill.style.width = `${known(r.soc) ? Math.max(0, Math.min(100, r.soc)) : 0}%`;
  c.bar.className = `bar${r.soc < 25 ? ' crit' : r.soc < 40 ? ' low' : ''}`;
  const f = figures(r);
  if (c.figEls.length !== f.length) {
    c.figs.replaceChildren(); c.figEls = f.map(([k]) => { const d = el('div'), b = el('b'); d.append(b, el('small', '', k)); c.figs.append(d); return b; });
  }
  f.forEach(([, v], i) => set(c.figEls[i], v));
  set(c.sw, switches(r));
  const cells = Array.isArray(r.cells) ? r.cells : [];
  while (c.cells.children.length > cells.length) c.cells.lastChild.remove();
  while (c.cells.children.length < cells.length) c.cells.append(el('div'));
  cells.forEach((x, i) => set(c.cells.children[i], `${x.n}: ${known(x.v) ? x.v.toFixed(3) : '-'} V`));
  if (c.hOpen()) void loadHistory(p.id, false);
}

const HIST_MS = 60000;
async function loadHistory(id, force) {
  const c = cards.get(id);
  if (!c || (!force && performance.now() - c.histAt < HIST_MS)) return;
  c.histAt = performance.now();
  if (!c.hist) set(c.box, 'Loading');
  const h = await later('history', { name: nameOf(id), hours: 24 });
  if (cards.get(id) !== c) return;
  c.hist = h; drawHistory(c);
}

const NS = 'http://www.w3.org/2000/svg';
const svg = (tag, at) => { const e = document.createElementNS(NS, tag); for (const k in at) e.setAttribute(k, at[k]); return e; };
const clock = (ms) => new Date(ms).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', hour12: false });
function drawHistory(c) {
  const tabs = el('div', 'btns'), h = c.hist, ch = CHARTS.find((x) => x.id === c.chart), r = h && h.from ? range(ch, h) : null;
  for (const x of CHARTS) { const b = button(x.label, () => { c.chart = x.id; drawHistory(c); }); b.setAttribute('aria-pressed', String(x.id === c.chart)); tabs.append(b); }
  if (!r) { c.box.replaceChildren(tabs, el('p', 'dim', 'No readings yet')); return; }
  const W = Math.max(240, c.box.clientWidth), H = 120, L = 52;
  const s = svg('svg', { class: 'chart', viewBox: `0 0 ${W} 150`, role: 'img', 'aria-label': `${ch.label} over the last 24 hours, from ${r[0].toFixed(ch.digits)} to ${r[1].toFixed(ch.digits)} ${ch.unit}` });
  for (let i = 0; i <= 2; i++) {
    const y = 6 + (H * i) / 2, t = svg('text', { x: L - 6, y: y + 4, 'text-anchor': 'end' });
    t.textContent = (r[1] - ((r[1] - r[0]) * i) / 2).toFixed(ch.digits);
    s.append(svg('line', { x1: L, x2: W, y1: y, y2: y, stroke: '#1c3550' }), t);
  }
  const g = svg('g', { transform: `translate(${L} 6)`, fill: 'none', 'stroke-width': 2, 'stroke-linejoin': 'round', 'stroke-linecap': 'round' });
  if (ch.zero) { const y = H - ((0 - r[0]) / (r[1] - r[0])) * H; g.append(svg('line', { x1: 0, x2: W - L, y1: y, y2: y, stroke: '#a7bccf', 'stroke-width': 1 })); }
  ch.keys.forEach((k, i) => g.append(svg('path', { d: path(h[k], W - L, H, r[0], r[1]), stroke: i ? '#ffd24a' : '#5bb6e6' })));
  s.append(g);
  [0, 0.5, 1].forEach((f) => { const t = svg('text', { x: L + (W - L) * f, y: 146, 'text-anchor': f === 0 ? 'start' : f === 1 ? 'end' : 'middle' }); t.textContent = clock(h.from + 86400000 * f); s.append(t); });
  c.box.replaceChildren(tabs, el('div', 'dim', ch.keys.length > 1 ? 'V: blue the lowest cell, yellow the highest' : ch.zero ? 'A: above the line charging, below discharging' : ch.unit), s);
}

let stepKey = '';
function showSteps(s) {
  const l = steps(s), key = l.map((x) => x.id).join();
  $('setup').hidden = !l.length;
  if (key === stepKey) return;
  stepKey = key;
  $('steps').replaceChildren(...l.map((x) => { const r = el('div', 'row'); r.append(el('div', '', x.text), button(x.button, () => { call(x.id === 'permissions' ? 'permissions' : 'open', { what: x.id }); }, 'main')); return r; }));
}

function show(s) {
  state = s;
  showSteps(s);
  $('first').hidden = s.packs.length > 0;
  $('stopped').hidden = !s.packs.length || s.running;
  const ids = new Set(s.packs.map((p) => p.id));
  for (const [id, c] of cards) if (!ids.has(id)) { c.root.remove(); cards.delete(id); }
  for (const p of s.packs) {
    if (!cards.has(p.id)) { cards.set(p.id, makeCard(p.id)); $('packs').append(cards.get(p.id).root); }
    showCard(cards.get(p.id), p);
  }
  $('add').className = s.packs.length ? '' : 'main';
  $('share').hidden = !s.packs.length;
  $('shareOn').checked = s.share.on; set($('shareText'), shareText(s.share));
  const un = unprovenText(s.share); set($('unproven'), un); $('unproven').hidden = !un;
  $('shareBtns').hidden = $('shareNew').hidden = !(s.share.on && s.share.link);
  for (const [id] of RULES) { const x = $(`rule_${id}`); if (x) x.checked = !s.off.includes(id); }
  $('btRow').hidden = !s.setup.can_reset; $('btReset').checked = s.bt_reset;
  $('autoConnect').checked = s.auto_connect; $('autoStart').checked = s.auto_start;
  $('logOn').checked = s.log.on; const lt = logText(s.log, new Date(), s.running); set($('logNow'), lt); $('logNow').hidden = !lt;
  set($('version'), `BatRay ${s.version}`);
}

function refresh() {
  if (document.hidden) return;
  if (finding) showFound(); else show(call('state'));
}

// ---- add a battery ----
function openFind(on) {
  finding = on;
  $('home').hidden = on; $('find').hidden = !on; $('close').hidden = !on; set($('title'), on ? 'Add a battery' : 'BatRay');
  if (!on) call('find_stop');
  window.scrollTo(0, 0); refresh();
}
const foundEls = new Map();
function showFound() {
  const f = call('find'), have = f.list || [];
  set($('findText'), f.why || (have.length ? 'Tap your battery' : 'Searching'));
  for (const [a, x] of foundEls) if (!have.some((y) => y.addr === a)) { x.root.remove(); foundEls.delete(a); }
  for (const x of have) {
    let e = foundEls.get(x.addr);
    if (!e) {
      e = { root: el('div', 'row'), text: el('div'), rssi: el('div', 'dim') };
      const t = el('div'); t.append(e.text, e.rssi);
      e.root.append(t, button('Add', () => { addPack(x); }, x.jk ? 'main' : ''));
      foundEls.set(x.addr, e); $('found').append(e.root);
    }
    set(e.text, x.name); set(e.rssi, `${x.jk ? 'JK BMS' : 'Other device'}, signal ${x.rssi} dBm, ..${x.addr.slice(-5)}`);
  }
}
function addPack(x) {
  const r = call('add', { name: x.name, addr: x.addr });
  if (!r.ok) { void ask('Not added', 'It is in your list already, or the list is full (7 batteries).', 'OK'); return; }
  call('watch'); openFind(false);
}

// ---- what the person taps ----
$('add').onclick = () => {
  const open = steps(state).find((x) => x.id === 'permissions' || x.id === 'bluetooth' || x.id === 'location');
  if (open) { call(open.id === 'permissions' ? 'permissions' : 'open', { what: open.id }); return; }
  openFind(true);
};
$('close').onclick = () => openFind(false);
$('start').onclick = () => { call('watch'); refresh(); };
$('shareOn').onchange = async () => {
  if (!$('shareOn').checked) { call('share', { on: false, name: state.share.name }); refresh(); return; }
  $('shareOn').checked = false;
  const n = await ask('Share live?', 'Anyone with the link can see your batteries, their names and this phone\'s charge until you turn it off. Readings are encrypted on this phone; clearevo.com passes them on and cannot read them. Name for the page:', 'Share', state.share.name);
  if (n) call('share', { on: true, name: n });
  refresh();
};
$('shareSend').onclick = () => { call('share_link'); };
$('shareView').onclick = () => { call('open', { what: 'view' }); };
$('shareNew').onclick = async () => { if (await ask('Make a new link?', 'The link you sent before gets no more readings. You send the new one to everybody again.', 'New link')) { call('share_new'); refresh(); } };
$('autoConnect').onchange = () => { call('auto_connect', { on: $('autoConnect').checked }); };
$('autoStart').onchange = () => { call('auto_start', { on: $('autoStart').checked }); };
$('btReset').onchange = () => { call('bt_reset', { on: $('btReset').checked }); };
$('logOn').onchange = async () => {
  const on = $('logOn').checked;
  if (on) $('logOn').checked = false;
  if (on && !await ask('Send the log?', 'For finding out what goes wrong on a phone nobody is near. Every 15 minutes its new lines go to clearevo.com until you switch this off: what BatRay did, errors, this phone\'s model, battery names and readings. Not your share link, and not where you are. Only the author reads it; it is deleted after 90 days.', 'Send')) return;
  call('debug', { on }); refresh();
};
$('exit').onclick = async () => { if (await ask('Exit BatRay?', 'Watching and sharing stop until you open it again and tap Start.', 'Exit')) call('exit'); };
for (const b of document.querySelectorAll('[data-send]')) {
  b.onclick = async () => {
    b.disabled = true;
    const w = b.dataset.send, r = await later('send', { what: w === 'log' ? 'log' : 'days', days: w === 'log' ? 0 : Number(w) });
    b.disabled = false;
    if (!r.ok) void ask('Nothing to send', w === 'log' ? 'The log could not be read.' : 'No readings are kept yet.', 'OK');
  };
}
$('rules').append(...RULES.map(([id, text]) => {
  const l = el('label', 'row'), x = el('input', 'sw');
  x.type = 'checkbox'; x.id = `rule_${id}`; x.setAttribute('role', 'switch');
  x.onchange = () => { call('off', { list: x.checked ? state.off.filter((o) => o !== id) : [...state.off, id] }); refresh(); };
  l.append(el('div', '', text), x); return l;
}));
window.batrayBack = () => {
  if ($('ask').open) { $('ask').close(); return true; }
  if (finding) { openFind(false); return true; }
  return false;
};
document.addEventListener('visibilitychange', refresh);
setInterval(refresh, 1000);
refresh();
if (call('crashed').ok) void (async () => { if (await ask('BatRay stopped with an error', 'It started again. Send the log so it can be fixed?', 'Send the log')) await later('send', { what: 'log' }); })();
