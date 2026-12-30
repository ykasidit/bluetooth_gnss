// BatRay by ClearEvo.com - the inverter's low-battery cut-off as a battery %, learned from the pack (pure, tested)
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

// The door to batray_core cutoff.rs, where the rules and their reasons are.

import { core, CORE } from './core.js';

export const { LEARN_DAYS, MIN_HOURS, USE_EVENTS, GAP_MS, STOP_MS, DIS_A, IDLE_A, DROP, STANDBY_A } = CORE.cutoff;
/** How far above the cut-off voltage the BMS may still read when the inverter cuts. */
export const cutTol = (v) => core('cut_tol', v);
/** What the day databases are asked with for a cut-off at `volts`, in the SQL's order. */
export const cutArgs = (volts) => core('cut_args', volts);
/** One day's facts over plain rows; cutDay of history-sql.js gives the same over SQLite. */
export const cutDayFromRows = (rows, p, volts) => core('cut_day', rows, p, volts);
/** What the stored days say: { ready: true, soc, n, min, max, hours, low } or { ready: false, why, hours, low }. */
export const learnCut = (days, volts) => core('cut_learn', days, volts);
/** A setting { mode: 'pct' | 'v', pct, v } with sane numbers, or null. */
export const cutSetting = (x) => core('cut_setting', x);
export const viewerCut = (own, reader) => core('cut_viewer', own, reader);
/** What a reader tells its viewers it has learned at `volts`, or null; and what a viewer goes by. */
export const cutTold = (learn, volts) => core('cut_told', learn, volts);
export const cutHeard = (own, said, volts) => core('cut_heard', own, said, volts);
/** { pct (null = not known yet), mode, v, learn, est: the % is an estimate, not learned }. */
export const effectiveCut = (o) => core('cut_effective', o);
