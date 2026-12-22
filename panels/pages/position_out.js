// Settings > Sent to Android: the datum of the position sent and the geoid model (WP18; lib/datum_settings.dart
// DatumSettings / DatumCustomDialog / GeoidSettings, which the Flutter screen shows inside "Sent to Android"). A
// transformation is stored only after a confirmation; the geoid model is a file the person imports. Both tell the
// running session through setLiveArgs. mountDatum / mountGeoid are exported for the page that shows the rest of
// "Sent to Android". The trace gets the choice and the grid's size, never the file's name.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { callOr } from '../bridge.js';
import { tr } from '../lang.js';
import { pref, setPref, watchPrefs } from '../prefs.js';
import { button, card, confirmDialog, dialog, el, notice } from '../ui.js';
import { dlog, pushLiveArgs } from '../settings-transfer.js';
import {
	DATUM_CHOICES, DATUM_CUSTOM, DATUM_ELLIPSOIDS, DATUM_OFF, DATUM_PARAM_LABELS, PREF_DATUM, PREF_DATUM_CUSTOM, datumArgs,
	datumCustomFromFields, datumCustomOf, datumCustomText, datumFieldTexts, datumHelp, datumLabel, geoidErrorText, geoidHas,
	geoidInfoText,
} from '../datum-logic.js';

const t = (en, a) => tr(en, a);
const get = (k) => pref(k, null);
const PICK_MS = 30 * 60 * 1000;

/** Seven parameters, the rotation convention and the target ellipsoid; the stored text, or null when cancelled. */
async function customDialog(initial, signal) {
	let fields = datumFieldTexts(initial);
	let cf = initial ? initial.coordinateFrame : false;
	let ell = initial ? initial.ellipsoid : 'grs80';
	let error = null;
	for (;;) {
		const inputs = DATUM_PARAM_LABELS.map((label, i) => {
			const inp = el('input', { id: `datum_param_${i}`, type: 'text', inputmode: 'decimal', autocomplete: 'off' });
			inp.value = fields[i];
			return inp;
		});
		const conv = el('select', { id: 'datum_conv' }, el('option', { value: 'pv' }, tr('Position vector rotations')), el('option', { value: 'cf' }, tr('Coordinate frame rotations')));
		/** @type {HTMLSelectElement} */ (conv).value = cf ? 'cf' : 'pv';
		const ellipsoid = el('select', { id: 'datum_ellipsoid' }, ...DATUM_ELLIPSOIDS.map(([k, name]) => el('option', { value: k }, name)));
		/** @type {HTMLSelectElement} */ (ellipsoid).value = ell;
		const body = [el('p', null, tr('From WGS84 to your datum. Copy the values and the rotation convention from the source that publishes them.')),
			...inputs.map((inp, i) => el('div', { class: 'row col' }, el('label', { for: inp.id }, tr(DATUM_PARAM_LABELS[i])), inp)),
			el('div', { class: 'row col' }, conv), el('div', { class: 'row col' }, ellipsoid),
			error ? el('p', { class: 'err', role: 'alert', id: 'datum_error' }, error) : null];
		const v = await dialog(tr('Custom Helmert parameters'), body, [[null, tr('Cancel')], ['use', tr('Use'), { main: true }]], { signal });
		if (v !== 'use' || signal.aborted)
			return null;
		fields = inputs.map((x) => /** @type {HTMLInputElement} */ (x).value);
		cf = /** @type {HTMLSelectElement} */ (conv).value === 'cf';
		ell = /** @type {HTMLSelectElement} */ (ellipsoid).value;
		const r = datumCustomFromFields(fields, cf, ell, t);
		if (r.text)
			return r.text;
		error = r.error;
	}
}

async function chooseDatum(id, signal) {
	if (id === DATUM_CUSTOM) {
		const text = await customDialog(datumCustomOf(pref(PREF_DATUM_CUSTOM)), signal);
		if (text === null || signal.aborted)
			return false;
		await setPref(PREF_DATUM_CUSTOM, text);
	}
	if (id !== DATUM_OFF) {
		const d = datumLabel(id, t);
		const ok = await confirmDialog(tr('Transform positions to {datum}?', { datum: d }),
			tr('Other apps will get positions in {datum}, not WGS84. Android documents a location as WGS84: use this only for an app that expects {datum}. The difference can be from centimetres to over 100 m. A banner says so while it is on.', { datum: d }),
			tr('Transform'), null, { signal });
		if (!ok || signal.aborted)
			return false;
	}
	await setPref(PREF_DATUM, id);
	dlog(`setting: ${PREF_DATUM} = ${id}`);
	await pushLiveArgs(signal);
	return true;
}

/** The datum row into box, kept up to date while the page lives. */
export function mountDatum(box, signal) {
	const paint = () => {
		const id = datumArgs(get)[PREF_DATUM];
		const c = datumCustomOf(pref(PREF_DATUM_CUSTOM));
		const s = el('select', { id: 'mock_datum_menu', 'aria-label': tr('Datum of the position sent') }, ...DATUM_CHOICES.map((d) => el('option', { value: d }, datumLabel(d, t))));
		/** @type {HTMLSelectElement} */ (s).value = id;
		s.addEventListener('change', () => void pick(/** @type {HTMLSelectElement} */ (s).value));
		box.replaceChildren(el('div', { class: 'row col', id: 'mock_datum_tile' },
			el('div', { class: 'rt' }, tr('Datum of the position sent')),
			el('div', { class: 'rs' }, datumLabel(id, t)),
			el('div', { class: 'rs' }, datumHelp(id, t)),
			id === DATUM_CUSTOM && c ? el('div', { class: 'rs', id: 'mock_datum_custom_text' }, datumCustomText(c)) : null,
			id === DATUM_CUSTOM ? button(tr('Change'), () => pick(DATUM_CUSTOM), { id: 'mock_datum_change' }) : null, // a select says nothing when the same choice is tapped
			s));
	};
	async function pick(id) {
		try {
			await chooseDatum(id, signal);
		} catch {
			notice(tr('The setting could not be saved.'));
		}
		if (!signal.aborted)
			paint(); // a refused or cancelled choice shows what is stored
	}
	paint();
	const stop = watchPrefs((k) => {
		if (k === PREF_DATUM || k === PREF_DATUM_CUSTOM)
			paint();
	});
	signal.addEventListener('abort', stop, { once: true });
}

/** The geoid model row into box (geoid_info / pick_geoid_file / geoid_remove). */
export async function mountGeoid(box, signal) {
	let info = null;
	let busy = false;
	const paint = () => {
		const has = geoidHas(info);
		const chosen = pref('mock_alt_ref') === 'geoid_model';
		box.replaceChildren(el('div', { class: 'row col', id: 'geoid_tile' },
			el('div', { class: 'rt' }, tr('Geoid model')),
			el('div', { class: 'rs', id: 'geoid_info' }, geoidInfoText(info, t)),
			el('div', { class: 'rs' }, tr("A GTX grid (the NOAA VDatum format PROJ uses), for example EGM96 or EGM2008 from PROJ's datum grids; at most 1 GB.")),
			has && !chosen ? el('div', { class: 'rs' }, tr('Used when Altitude sent is set to the geoid model.')) : null,
			busy ? el('progress', { id: 'geoid_busy' }) : el('div', { class: 'brow' },
				button(has ? tr('Replace') : tr('Import'), () => importGeoid(), { id: 'geoid_import' }),
				has ? button(tr('Remove'), () => removeGeoid(), { id: 'geoid_remove' }) : null)));
	};
	async function readInfo() {
		const r = await callOr('geoid_info', null, null, { signal });
		if (signal.aborted)
			return;
		info = r;
		paint();
	}
	async function importGeoid() {
		busy = true;
		paint();
		const r = await callOr('pick_geoid_file', null, null, { ms: PICK_MS, signal });
		if (signal.aborted)
			return;
		busy = false;
		if (r && typeof r === 'object' && r.error !== undefined && r.error !== null) {
			notice(geoidErrorText(r.error, t), 6000);
			paint();
			return;
		}
		if (r && typeof r === 'object') {
			await pushLiveArgs(signal); // the service opens the new file at the next fix
			if (signal.aborted)
				return;
			notice(tr('Geoid model imported: {info}', { info: geoidInfoText(r, t) }), 6000);
		}
		await readInfo();
	}
	async function removeGeoid() {
		const ok = await confirmDialog(tr('Remove the geoid model?'), tr("The altitude sent falls back to the receiver's mean-sea-level height."), tr('Remove'), null, { signal });
		if (!ok || signal.aborted)
			return;
		await callOr('geoid_remove', null, null, { signal });
		await pushLiveArgs(signal);
		await readInfo();
	}
	paint();
	const stop = watchPrefs((k) => {
		if (k === 'mock_alt_ref')
			paint();
	});
	signal.addEventListener('abort', stop, { once: true });
	await readInfo();
}

export const page = {
	id: 'position_out',
	title: 'Sent to Android',
	menu: null,
	icon: 'mobile_share',
	async mount(root, { signal }) {
		const datum = el('div');
		const geoid = el('div');
		root.append(card('', datum), card('', geoid));
		mountDatum(datum, signal);
		await mountGeoid(geoid, signal);
	},
};
