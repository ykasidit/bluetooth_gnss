// BatRay by ClearEvo.com - alert rules, evaluator and message formatting (pure, tested)
// Copyright (C) 2026 Kasidit Yusuf
//
// This program is free software; you can redistribute it and/or modify it
// under the terms of the GNU General Public License as published by the Free
// Software Foundation; either version 2 of the License, or (at your option)
// any later version.
//
// This program is distributed in the hope that it will be useful, but WITHOUT
// ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
// FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for
// more details: https://www.gnu.org/licenses/old-licenses/gpl-2.0.html
// Source: https://github.com/ykasidit/clearevo_online_tools

// Alert rules for BatRay: pure, testable. Each rule watches one pack; a rule
// fires after its condition has held for `holdS` seconds, re-fires every
// `repeatS` while it still holds, and sends one "recovered" when it clears.
// Nothing here talks to the network or the DOM.

import { core, CORE } from './core.js';

// id, default threshold, hold seconds, priority (ntfy 1-5), what it compares: rust/batray_core/src/alerts.rs. bmsAlarm:
// every BMS app (JK, Daly, JBD) puts the fault line on its first screen (benchmark 2026-09-17)
export const RULES = CORE.alerts.RULES;
export const REPEAT_S = CORE.alerts.REPEAT_S;
export const DAYLIGHT = CORE.alerts.DAYLIGHT; // local hours during which "no charge" is suspicious
export const FULL_SOC = CORE.alerts.FULL_SOC;                      // a pack this full has nothing to charge (2026-11-27 log: "not charging" at 100 %)
export const FRESH_S = CORE.alerts.FRESH_S;                      // a reading older than this is not judged (the silent rule judges its age)

export function defaultSettings() { return core('alert_settings', null); }

/** Merge stored settings over defaults, keeping unknown keys out. */
export function loadSettings(stored) { return core('alert_settings', stored); }

/** Is the condition of `rule` true for this pack sample? sample: { soc, current, cellDelta, ageS, connected, alarm, ownLinkDown }, at: Date */
export function conditionHolds(rule, cfg, sample, at) { return core('alert_holds', rule.kind, cfg.value, sample, hourOf(at)); }
const hourOf = (at) => at.getHours() + at.getMinutes() / 60;

/**
 * Evaluator: keeps per-pack, per-rule state and returns the notifications
 * due at this tick. Call `tick(packId, sample, now)` every few seconds.
 * Each event: { rule, packId, packName, event: 'fire'|'repeat'|'recover', priority, value, sample }
 */
// A gap between ticks longer than this means the page itself was frozen or asleep (Android freezes a hidden tab
// for hours): the silence was ours, not the BMS's. The viewer log of 2026-09-30 fired "no data for over 5 min" and
// "recovered" 4 s apart on every resume. Silence counts only while this page has been awake and its link up.
// 150 s, not less: Chrome wakes a timer in a tab hidden for 5 min only about once a minute (intensive throttling),
// and such a tab still receives readings; the freezes in the logs were 15 min and longer (Fable review 2026-11-27).
export const TICK_GAP_S = CORE.alerts.TICK_GAP_S;
export class Evaluator {
  constructor(settings) { this.settings = settings; this.state = new Map(); this.awake = null; }
  setSettings(s) { this.settings = s; }
  forget(packId) { this.state.delete(packId); }
  tick(packId, packName, sample, now = Date.now()) {
    const r = core('alert_tick', this.settings, this.state.get(packId), this.awake, sample, now, hourOf(new Date(now)));
    this.state.set(packId, r.st); this.awake = r.awake;
    return r.events.map((e) => ({ ...e, packId, packName, sample: { ...sample } }));
  }
}

/** Human text for an event, in the given language table (T.alerts). */
export function formatEvent(ev, A) {
  const e = { ...ev, ...core('alert_shown', ev.sample) }, f = A[ev.rule] || ((x) => `${x.rule}`);
  return ev.event === 'recover' ? { title: A.recoveredTitle(ev.packName), body: A.recovered(f(e)) } : { title: A.title(ev.packName), body: f(e) };
}

/** Validation for ntfy settings. */
export function ntfyOk(n) { return core('ntfy_ok', n); }
