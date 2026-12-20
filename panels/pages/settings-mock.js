// Settings > Sent to Android (WP-P1a; lib/mock_options.dart, lib/datum_settings.dart): the send switch, the altitude
// sent, the antenna height and the stationary hold (each applied only after a confirmation), the phone's clock, the
// compass bearing, course smoothing, the geoid model and the datum. Every change goes to the running service at once
// (setLiveArgs). The geoid model and the datum are position_out.js's mounts (one copy). Typed values never reach a
// log line.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { tr } from '../lang.js';
import { setPref } from '../prefs.js';
import { card, choiceRow, confirmDialog, dialog, el, switchRow } from '../ui.js';
import {
	COURSE_FILTER_CHOICES, HOLD_KMH_CHOICES, P_ALT_REF, P_ANTENNA, P_COMPASS, P_COURSE, P_HOLD, P_SEND, P_SYS_TIME, altRefHelp, altRefLabels,
	altRefOf, antennaHError, antennaHOf, antennaStored, courseFilterLabel, courseFilterOf, holdKmhOf, mockSendOf,
} from '../mock-options-logic.js';
import { actionRow, followSections, get, phraseText, pickDialog, runQuiet, section } from './settings-ui.js';
import { pushLiveArgs } from '../live-push.js';
import { mountDatum, mountGeoid } from './position_out.js';

async function antennaDialog({ signal }) {
	const now = antennaHOf(get(P_ANTENNA));
	const inp = el('input', { type: 'text', inputmode: 'decimal', id: 'antenna_height_field', autocomplete: 'off' });
	inp.value = now === 0 ? '' : String(now);
	const err = el('div', { class: 'err', role: 'alert' });
	inp.addEventListener('input', () => {
		err.textContent = antennaHError(tr, inp.value) || '';
	});
	const body = [el('label', { for: 'antenna_height_field' }, tr('Height in metres')), inp, el('div', { class: 'rs' }, tr('From the ground to the antenna\'s reference point. Empty or 0 = none.')), err];
	for (;;) {
		const r = await dialog(tr('Antenna or pole height'), body, [[null, tr('Cancel')], ['ok', tr('Apply'), { main: true }]], { signal });
		if (r !== 'ok')
			return;
		const e = antennaHError(tr, inp.value);
		err.textContent = e || '';
		if (e === null)
			break;
	}
	const h = antennaHOf(inp.value.trim());
	if (h > 0) {
		const a = { h: h.toFixed(2) };
		if (!(await confirmDialog(tr('Subtract {h} m?', a), tr('Every altitude sent to other apps will be {h} m lower than the receiver\'s, until you remove it. A banner shows while it is set.', a), tr('Subtract'), null, { signal })))
			return;
	}
	await setPref(P_ANTENNA, antennaStored(inp.value.trim()));
	await pushLiveArgs(signal);
}

async function holdDialog({ signal }) {
	const now = holdKmhOf(get(P_HOLD));
	const k = await pickDialog(tr('Hold the position while stopped'), HOLD_KMH_CHOICES.map((c) => [c, c === 0 ? tr('Off') : tr('Below {c} km/h', { c })]), now, { signal });
	if (k === null || k === now)
		return;
	if (k > 0 && !(await confirmDialog(tr('Hold the position below {k} km/h?', { k }),
		tr('While the receiver is slower than {k} km/h, other apps get the position where it slowed down, not the live one. It moves on above that speed, or after 10 m of slow drift. The status block says when it is held.', { k }),
		tr('Hold'), null, { signal })))
		return;
	await setPref(P_HOLD, k);
	await pushLiveArgs(signal);
}

function mockRows(ctx) {
	const send = mockSendOf(get(P_SEND));
	const ref = altRefOf(get(P_ALT_REF));
	const h = antennaHOf(get(P_ANTENNA));
	const k = holdKmhOf(get(P_HOLD));
	const st = get(P_SYS_TIME);
	const sysTime = typeof st === 'boolean' ? st : true;
	const cf = courseFilterOf(get(P_COURSE));
	const changed = () => pushLiveArgs(ctx.signal);
	const alt = altRefLabels(tr);
	return [
		switchRow(P_SEND, phraseText('Send positions to Android'), send
			? tr('Apps that use Android\'s location get the receiver\'s position.')
			: tr('Off: apps that use Android\'s location do not get the receiver\'s position. It is still shown here, recorded if recording is on, and sent by the NMEA output if that is on (it has its own switch).'), { onChange: changed }),
		choiceRow(P_ALT_REF, tr('Altitude sent'), Object.entries(alt), { sub: `${alt[ref]}. ${altRefHelp(tr, ref)}`, onChange: changed }),
		actionRow(tr('Antenna or pole height'), h > 0 ? tr('{h} m subtracted from the altitude sent', { h: h.toFixed(2) }) : tr('None'), h > 0 ? tr('Change') : tr('Set'), () => antennaDialog(ctx), { key: P_ANTENNA, signal: ctx.signal }),
		switchRow(P_SYS_TIME, tr('Time from the phone\'s clock'), sysTime
			? tr('Each position carries the phone\'s time when it was sent.')
			: tr('Off: each position carries the receiver\'s GNSS time. Some apps ignore positions whose time differs from the phone\'s clock.'), { onChange: changed }),
		actionRow(tr('Hold the position while stopped'), k > 0 ? tr('Below {k} km/h the stop position is sent', { k }) : tr('Off: every position is sent as the receiver reports it'),
			tr('Change'), () => holdDialog(ctx), { key: P_HOLD, signal: ctx.signal }),
		switchRow(P_COMPASS, tr('Bearing from the phone\'s compass when stopped'),
			tr('Below 5.4 km/h the receiver\'s course is not sent. With this on, the phone\'s compass gives the bearing instead. Right only when the phone is fixed in the vehicle facing forward, or lies flat with its top forward.'), { onChange: changed }),
		choiceRow(P_COURSE, tr('Smooth the course sent'), COURSE_FILTER_CHOICES.map((n) => [n, courseFilterLabel(tr, n)]), {
			sub: cf === 0 ? tr('Off: the receiver\'s course is sent as it reports it') : tr('{level}: higher levels smooth more but follow a turn later. Starts again after a stop or a 5 s gap.', { level: courseFilterLabel(tr, cf) }),
			onChange: changed,
		}),
	];
}

export async function mountMock(root, ctx) {
	const main = section((k) => k.startsWith('mock_'), () => mockRows(ctx));
	const geoid = el('div');
	const datum = el('div');
	root.append(card(null, main.node, geoid, datum)); // lib/mock_options.dart: GeoidSettings, then DatumSettings
	mountDatum(datum, ctx.signal);
	void runQuiet(() => mountGeoid(geoid, ctx.signal), ctx.signal);
	await followSections([main], ctx.signal);
}
