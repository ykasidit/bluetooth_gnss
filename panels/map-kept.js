// What the person set on the map lasts for the run, as in the Dart screen (its notifiers were app-wide): the shown
// layers, the files on the map, the satellite day. Memory only, never logged (final 11 F1).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
export const mapKept = {
	show: { acc: true, sys: true, track: true, stored: true },
	layers: /** @type {any[]} */ ([]),
	satDay: /** @type {number|null} */ (null),
};
