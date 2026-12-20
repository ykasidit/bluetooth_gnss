// Settings > Sent to Android (WP-P1a; lib/mock_options.dart, lib/datum_settings.dart): the send switch, the altitude
// sent, the antenna height and the stationary hold (each applied only after a confirmation), the phone's clock, the
// compass bearing, course smoothing, the geoid model and the datum. Every change goes to the running service at once
// (setLiveArgs). Typed values never reach a log line.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { callOr } from '../bridge.js';
import { tr } from '../lang.js';
import { setPref } from '../prefs.js';
import { card, choiceRow, confirmDialog, dialog, el, notice, switchRow } from '../ui.js';
import {
	ALT_GEOID_MODEL, COURSE_FILTER_CHOICES, DATUM_CUSTOM, DATUM_ELLIPSOIDS, DATUM_MAX_R, DATUM_MAX_S, DATUM_MAX_T, DATUM_OFF, DATUM_PRESETS,
	HOLD_KMH_CHOICES, P_ALT_REF, P_ANTENNA, P_COMPASS, P_COURSE, P_DATUM, P_DATUM_CUSTOM, P_HOLD, P_SEND, P_SYS_TIME, altRefHelp, altRefLabels,
	altRefOf, antennaHError, antennaHOf, antennaStored, courseFilterLabel, courseFilterOf, datumArgs, datumCustomOf, datumCustomText, datumHelp,
	datumLabel, datumNumber, geoidErrorText, geoidInfoText, holdKmhOf, mockSendOf,
} from '../mock-options-logic.js';
import { actionRow, flowChoiceRow, followSections, get, mockOptionsChanged, phraseText, pickDialog, renderSection, runQuiet, section } from './settings-ui.js';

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
	await mockOptionsChanged(signal);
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
	await mockOptionsChanged(signal);
}

const LABELS = () => [tr('X shift (m)'), tr('Y shift (m)'), tr('Z shift (m)'), tr('X rotation (arc seconds)'), tr('Y rotation (arc seconds)'), tr('Z rotation (arc seconds)'), tr('Scale (ppm)')];

/** The custom Helmert parameters (lib/datum_settings.dart DatumCustomDialog); the stored text, or null. */
async function datumCustomDialog({ signal }) {
	const c = datumCustomOf(get(P_DATUM_CUSTOM));
	const v = c ? [...c.t, ...c.r, c.s] : [0, 0, 0, 0, 0, 0, 0];
	const labels = LABELS();
	const inputs = labels.map((l, i) => {
		const inp = el('input', { type: 'text', inputmode: 'decimal', id: `datum_param_${i}`, autocomplete: 'off' });
		inp.value = v[i] === 0 ? '' : String(v[i]);
		return inp;
	});
	const conv = el('select', { id: 'datum_conv' }, el('option', { value: 'pv' }, tr('Position vector rotations')), el('option', { value: 'cf' }, tr('Coordinate frame rotations')));
	conv.value = c && c.cf ? 'cf' : 'pv';
	const ell = el('select', { id: 'datum_ellipsoid' }, ...Object.entries(DATUM_ELLIPSOIDS).map(([k, n]) => el('option', { value: k }, n)));
	ell.value = c ? c.ellipsoid : 'grs80';
	const err = el('div', { class: 'err', role: 'alert' });
	const body = [el('p', null, tr('From WGS84 to your datum. Copy the values and the rotation convention from the source that publishes them.')),
		...inputs.flatMap((inp, i) => [el('label', { for: inp.id }, labels[i]), inp]), conv, ell, err];
	for (;;) {
		const r = await dialog(tr('Custom Helmert parameters'), body, [[null, tr('Cancel')], ['ok', tr('Use'), { main: true }]], { signal });
		if (r !== 'ok')
			return null;
		const n = [];
		let bad = -1;
		inputs.forEach((inp, i) => {
			const t = inp.value.trim();
			const d = t === '' ? 0 : datumNumber(t);
			if (d === null && bad < 0)
				bad = i;
			n.push(d);
		});
		if (bad >= 0) {
			err.textContent = tr('{field}: a number, for example -446.448', { field: labels[bad] });
			continue;
		}
		const text = datumCustomText({ t: n.slice(0, 3), r: n.slice(3, 6), s: n[6], cf: conv.value === 'cf', ellipsoid: ell.value });
		if (datumCustomOf(text) !== null)
			return text;
		err.textContent = tr('Shifts up to {t} m, rotations up to {r} arc seconds, scale up to {s} ppm.', { t: DATUM_MAX_T.toFixed(0), r: DATUM_MAX_R.toFixed(0), s: DATUM_MAX_S.toFixed(0) });
	}
}

async function chooseDatum(ctx, id) {
	const { signal } = ctx;
	if (id === DATUM_CUSTOM) {
		const text = await datumCustomDialog(ctx);
		if (text === null)
			return false;
		await setPref(P_DATUM_CUSTOM, text);
	}
	const d = datumLabel(tr, id);
	if (id !== DATUM_OFF && !(await confirmDialog(tr('Transform positions to {datum}?', { datum: d }),
		tr('Other apps will get positions in {datum}, not WGS84. Android documents a location as WGS84: use this only for an app that expects {datum}. The difference can be from centimetres to over 100 m. A banner says so while it is on.', { datum: d }),
		tr('Transform'), null, { signal })))
		return false;
	await setPref(P_DATUM, id);
	await mockOptionsChanged(signal);
	return true;
}

/** geo = { info, sect }: the model's extent from geoid_info and the section that shows it. */
async function geoidRead(geo, signal) {
	geo.info = await callOr('geoid_info', null, null, { signal });
	if (signal.aborted || !geo.sect)
		return;
	renderSection(geo.sect);
}

async function geoidImport(geo, { signal }) {
	const r = await callOr('pick_geoid_file', null, null, { signal, ms: 600000 });
	if (r && typeof r === 'object' && r.error !== undefined && r.error !== null) {
		notice(geoidErrorText(tr, r.error));
		return;
	}
	if (r && typeof r === 'object') {
		await mockOptionsChanged(signal); // the service opens the new file at the next fix
		notice(tr('Geoid model imported: {info}', { info: geoidInfoText(tr, r) }));
	}
	await geoidRead(geo, signal);
}

async function geoidRemove(geo, { signal }) {
	if (!(await confirmDialog(tr('Remove the geoid model?'), tr('The altitude sent falls back to the receiver\'s mean-sea-level height.'), tr('Remove'), null, { signal })))
		return;
	await callOr('geoid_remove', null, null, { signal });
	await mockOptionsChanged(signal);
	await geoidRead(geo, signal);
}

function geoidRows(ctx, geo) {
	const has = !!geo.info && typeof geo.info === 'object';
	const chosen = altRefOf(get(P_ALT_REF)) === ALT_GEOID_MODEL;
	const lines = [geoidInfoText(tr, geo.info), tr('A GTX grid (the NOAA VDatum format PROJ uses), for example EGM96 or EGM2008 from PROJ\'s datum grids; at most 1 GB.')];
	if (has && !chosen)
		lines.push(tr('Used when Altitude sent is set to the geoid model.'));
	const rows = [actionRow(tr('Geoid model'), lines.join('\n'), has ? tr('Replace') : tr('Import'), () => geoidImport(geo, ctx), { key: 'geoid_import', signal: ctx.signal })];
	if (has)
		rows.push(actionRow('', null, tr('Remove'), () => geoidRemove(geo, ctx), { key: 'geoid_remove', signal: ctx.signal }));
	return rows;
}

function mockRows(ctx) {
	const send = mockSendOf(get(P_SEND));
	const ref = altRefOf(get(P_ALT_REF));
	const h = antennaHOf(get(P_ANTENNA));
	const k = holdKmhOf(get(P_HOLD));
	const st = get(P_SYS_TIME);
	const sysTime = typeof st === 'boolean' ? st : true;
	const cf = courseFilterOf(get(P_COURSE));
	const changed = () => mockOptionsChanged(ctx.signal);
	const datum = datumArgs(get)[P_DATUM];
	const c = datumCustomOf(get(P_DATUM_CUSTOM));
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
		flowChoiceRow(tr('Datum of the position sent'), [datumLabel(tr, datum), datumHelp(tr, datum), datum === DATUM_CUSTOM && c ? datumCustomText(c) : null].filter((x) => x !== null).join('\n'),
			[DATUM_OFF, ...DATUM_PRESETS, DATUM_CUSTOM].map((d) => [d, datumLabel(tr, d)]), datum, (v) => chooseDatum(ctx, v), { key: P_DATUM, signal: ctx.signal }),
	];
}

export async function mountMock(root, ctx) {
	const main = section((k) => k.startsWith('mock_'), () => mockRows(ctx));
	const geo = { info: null, sect: null };
	const g = section([P_ALT_REF], () => geoidRows(ctx, geo));
	geo.sect = g;
	root.append(card(null, main.node, g.node));
	void runQuiet(() => geoidRead(geo, ctx.signal), ctx.signal);
	await followSections([main, g], ctx.signal);
}
