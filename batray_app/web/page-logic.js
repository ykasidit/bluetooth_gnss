// BatRay for Android, the page's words and decisions (pure: no DOM, clock or shell).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
export const FRESH_S = 15;
export const RULES = [
  ['soc_low', 'Battery under 40 %'], ['soc_critical', 'Battery under 25 %'], ['no_charge', 'Not charging between 9:00 and 15:00'],
  ['cell_spread', 'Cells more than 100 mV apart'], ['silent', 'No reading for 5 minutes'], ['bms_alarm', 'The BMS reports an alarm'], ['phone', 'This phone is off its charger or low'],
];

export const known = (v) => typeof v === 'number' && Number.isFinite(v);
export const num = (v, digits, unit) => (known(v) ? `${v.toFixed(digits)} ${unit}` : '-');

/** "12 s", "4 min", "3 h", "2 days". */
export function span(s) {
  if (!known(s)) return '-';
  if (s < 90) return `${Math.max(0, Math.round(s))} s`;
  if (s < 5400) return `${Math.round(s / 60)} min`;
  if (s < 172800) return `${Math.round(s / 3600)} h`;
  return `${Math.round(s / 86400)} days`;
}

/** The line under a battery's name: { text, tone: good | busy | bad | off }. */
export function packStatus(p) {
  const last = known(p.age_s) ? ` Last reading ${span(p.age_s)} ago.` : '';
  if (p.phase === 'stopped') return { text: 'Not watching', tone: 'off' };
  if (p.phase === 'reading') {
    if (known(p.age_s) && p.age_s <= FRESH_S) return { text: 'Reading', tone: 'good' };
    return { text: `Connected, waiting for a reading.${last}`, tone: 'busy' };
  }
  const why = p.why ? ` ${p.why.charAt(0).toUpperCase()}${p.why.slice(1)}.` : '';
  if (p.phase === 'connecting') return { text: `Connecting${p.attempt > 1 ? `, try ${p.attempt} of 3` : ''}.${last}${p.attempt > 1 ? why : ''}`, tone: 'busy' };
  if (p.next_s === null) return { text: `Not connected. Reconnecting by itself is switched off.${why}${last}`, tone: 'bad' };
  return { text: `Not connected, next try in ${p.next_s} s.${why}${last}`, tone: 'bad' };
}

/** What the current means: charge / discharge / rest. */
export function flow(a) {
  if (!known(a)) return '';
  return Math.abs(a) < 0.05 ? 'resting' : a > 0 ? 'charging' : 'discharging';
}

/** The figures of a card: [label, value]. */
export function figures(r) {
  if (!r) return [];
  const temps = [r.temp1, r.temp2].filter(known).map((t) => t.toFixed(0)).join(' / ');
  return [
    ['Voltage', num(r.packV, 2, 'V')], ['Current', known(r.current) ? `${Math.abs(r.current).toFixed(1)} A` : '-'], ['Power', known(r.power) ? `${Math.abs(r.power).toFixed(0)} W` : '-'],
    ['Lowest cell', num(r.cellMin, 3, 'V')], ['Highest cell', num(r.cellMax, 3, 'V')], ['Difference', known(r.cellDelta) ? `${Math.round(r.cellDelta * 1000)} mV` : '-'],
    ['Remaining', num(r.remainAh, 0, 'Ah')], ['Battery temp', temps ? `${temps} °C` : '-'], ['BMS temp', num(r.tempMos, 0, '°C')],
  ];
}

export function switches(r) {
  if (!r) return '';
  return `Charge ${r.chgMos ? 'on' : 'OFF'}, discharge ${r.dsgMos ? 'on' : 'OFF'}${r.balancing ? ', balancing' : ''}`;
}

/** The open steps before (and while) watching: { id, text, button }. */
export function steps(s) {
  const u = s.setup;
  const l = [];
  if (!u.near) l.push({ id: 'permissions', text: u.old ? 'Allow location: Android needs it to find Bluetooth batteries. BatRay does not ask where you are.' : 'Allow Nearby devices, to reach your battery', button: 'Allow' });
  if (!u.bluetooth) l.push({ id: 'bluetooth', text: 'Bluetooth is off', button: 'Turn on' });
  if (!u.location && !s.packs.length) l.push({ id: 'location', text: 'Turn location on while you search: this Android finds no Bluetooth batteries without it', button: 'Open' });
  if (!u.battery) l.push({ id: 'battery', text: 'Let BatRay run all the time, or Android stops it with the screen off', button: 'Allow' });
  if (u.unused_ok === false) l.push({ id: 'unused', text: 'Switch off "Pause app activity if unused" (or "Remove permissions"), or Android stops BatRay when nobody opens it for a few months', button: 'Open' });
  if (u.locked) l.push({ id: 'lock', text: 'This phone has a screen lock: after a restart or a power cut BatRay starts only once somebody unlocks it. If the phone stays alone, set the lock to None or Swipe', button: 'Open' });
  if (!u.notify) l.push({ id: 'notify', text: 'Notifications are off, so no alert can reach you', button: 'Open' });
  return l;
}

/** The log's upload, always in sight while it is on. */
export function logText(l, now, running) {
  if (!l.on) return '';
  const t = l.sent_at ? new Date(l.sent_at) : null;
  const last = t ? ` Last sent ${t.toDateString() === now.toDateString() ? '' : `${t.toLocaleDateString()} `}${String(t.getHours()).padStart(2, '0')}:${String(t.getMinutes()).padStart(2, '0')}.` : '';
  return `The log is sent to clearevo.com every 15 minutes${running ? '' : ' while BatRay is watching'}.${last}${l.why ? ` The last try failed (${l.why}).` : ''}`;
}

/** Loud, beside the switch: this phone did not prove to the server that it runs the real BatRay. */
export function unprovenText(h) {
  return h.on && h.unproven ? `Not verified: ${h.unproven}. Sharing works, but on a day when the live server is misused by others, unverified shares are the first to stop.` : '';
}

export function shareText(h) {
  if (!h.on) return 'Off. Nothing leaves this phone.';
  switch (h.state) {
    case 'live': return `On${h.proven ? ', verified' : ''}. ${h.viewers === 0 ? 'Nobody is watching now.' : h.viewers === 1 ? '1 screen is watching.' : `${h.viewers} screens are watching.`}`;
    case 'replaced': return 'Paused: something else used this link. BatRay takes it back within 5 minutes.';
    case 'retry': return `On, waiting for the internet${h.why ? ` (${h.why})` : ''}.`;
    case undefined: return 'On. Starts when BatRay is watching.';
    default: return 'On, connecting.';
  }
}

/** Chart: the points of a series as SVG path pieces; a hole breaks the line. y grows down. */
export function path(vals, w, h, lo, hi) {
  let d = '', up = true;
  const span1 = hi - lo || 1, n = Math.max(1, vals.length - 1);
  vals.forEach((v, i) => {
    if (!known(v)) { up = true; return; }
    d += `${up ? 'M' : 'L'}${((i / n) * w).toFixed(1)} ${(h - ((v - lo) / span1) * h).toFixed(1)}`;
    up = false;
  });
  return d;
}

export const CHARTS = [
  { id: 'soc', label: 'Battery', unit: '%', keys: ['soc'], digits: 0, lo: 0, hi: 100 }, { id: 'a', label: 'Current', unit: 'A', keys: ['a'], digits: 1, zero: true },
  { id: 'v', label: 'Voltage', unit: 'V', keys: ['v'], digits: 1 }, { id: 'cells', label: 'Cells', unit: 'V', keys: ['low', 'high'], digits: 3 },
];

/** The range of a chart: its fixed one, else what is there with a little room. null = nothing to draw. */
export function range(c, hist) {
  const all = c.keys.flatMap((k) => hist[k] || []).filter(known);
  if (!all.length) return null;
  if (known(c.lo)) return [c.lo, c.hi];
  let lo = Math.min(...all), hi = Math.max(...all);
  if (c.zero) { lo = Math.min(lo, 0); hi = Math.max(hi, 0); }
  const pad = Math.max((hi - lo) * 0.08, 10 ** -c.digits);
  return [lo - (c.zero && lo === 0 ? 0 : pad), hi + (c.zero && hi === 0 ? 0 : pad)];
}
