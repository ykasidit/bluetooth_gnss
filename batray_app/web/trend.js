// BatRay by ClearEvo.com - time-to-go estimate, current smoothing, session trend (pure, tested)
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

// Time to go: the door to batray_core eta.rs (the rule, its reasons and the smoothing are there).

import { core } from './core.js';

/** { kind: 'empty' | 'full' | 'idle' | 'atCutoff' | 'nearV' | 'unknown', hours, to (of an estimate) }. */
export const timeToGo = (o) => core('time_to_go', o);
/** Hours as { d, h, m, capped } for display, or null. */
export const splitHours = (hours) => core('split_hours', hours);
/** The smoothed current. */
export class Ema {
  constructor(tauS = 60) { this.tauS = tauS; this.v = null; this.t = null; }
  push(v, t) { const s = core('ema', { v: this.v, t: this.t }, v, t, this.tauS); this.v = s.v; this.t = s.t; return this.v; }
}
