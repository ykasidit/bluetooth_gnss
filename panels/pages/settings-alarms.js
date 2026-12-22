// Settings > Alarms (WP-P1a; lib/alarm_view.dart AlarmSettings): the presets, every alarm and how it is told. The
// service decides, sounds and notifies; this page sends the settings (set_alarms) once per change - a preset is one
// push for all its keys.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { tr } from '../lang.js';
import { setPref } from '../prefs.js';
import { brief, card, choiceRow, el, lead, notice, switchRow } from '../ui.js';
import {
	ACC_CMS, ALARM_KEYS, CORR_AGE_SECS, NOFIX_SECS, NTRIP_DOWN_SECS, PDOPS, RTK_NOTFIXED_SECS, SATS_MIN, accLabel, alarmArgs, alarmPresetsFor,
	alarmsOn, alarmsOnText, countLabel, presetMatching, secsLabel,
} from '../alarm-logic.js';
import { lenUnitOf } from '../coord-format-logic.js';
import { followSections, get, renderSection, section } from './settings-ui.js';
import { pushAlarms } from '../live-push.js';
import { dlog } from '../app-log.js';

const state = { inPreset: false };

/** A preset sets its keys, then the page is drawn and the service told once. @param {any} p @param {any[]} sects
 *  @param {AbortSignal} signal */
async function applyPreset(p, sects, signal) {
	state.inPreset = true;
	try {
		for (const [k, v] of Object.entries(p.values))
			await setPref(k, v);
		dlog(`alarms: preset ${p.id}`); // as lib/alarm_view.dart
	} catch {
		notice(tr('The setting could not be saved.'));
	} finally {
		state.inPreset = false;
	}
	if (signal.aborted)
		return;
	for (const x of sects)
		renderSection(x);
	await pushAlarms(); // one push for the whole preset
}

function head(sects, signal) {
	const u = lenUnitOf(get('len_unit'));
	const current = presetMatching(get);
	const presets = alarmPresetsFor(tr, u);
	const cur = presets.find((x) => x.id === current);
	return [
		el('div', { class: 'row col' }, el('div', { class: 'rt', id: 'alarm_summary' }, alarmsOnText(tr, alarmsOn(alarmArgs(get)))),
			el('div', { class: 'rs' }, tr('Checked every second while a session runs, also with this app in the background. Shown on the main screen with the time it started.'))),
		el('div', { class: 'brow', style: 'justify-content:flex-start' }, ...presets.map((p) => el('button', {
			type: 'button', id: `alarm_preset_${p.id}`, class: current === p.id ? 'main' : null, 'aria-pressed': String(current === p.id), title: p.detail,
			onclick: () => void applyPreset(p, sects, signal),
		}, p.label))),
		cur ? el('div', { class: 'row rs', id: 'alarm_preset_detail' }, cur.detail) : null,
	];
}

function rows() {
	const u = lenUnitOf(get('len_unit'));
	const ch = { onChange: () => pushAlarms() };
	const secs = (l) => l.map((s) => [s, secsLabel(tr, s)]);
	return [
		switchRow('alarm_link', tr('Receiver link lost'), tr('Also says when it is back'), ch),
		choiceRow('alarm_nofix_s', tr('No position sent for'), secs(NOFIX_SECS), ch),
		switchRow('alarm_rtk_lost', tr('RTK fixed lost'), tr('After RTK fixed, the fix becomes float or worse'), ch),
		choiceRow('alarm_rtk_notfixed_s', tr('Not RTK fixed for'), secs(RTK_NOTFIXED_SECS), ch),
		choiceRow('alarm_ntrip_down_s', tr('Corrections stream down for'), secs(NTRIP_DOWN_SECS), ch),
		choiceRow('alarm_corr_age_s', tr('Corrections older than'), secs(CORR_AGE_SECS), ch),
		choiceRow('alarm_acc_cm', tr('Accuracy worse than'), ACC_CMS.map((c) => [c, accLabel(tr, c, u)]), ch),
		choiceRow('alarm_pdop', tr('PDOP above'), PDOPS.map((d) => [d, countLabel(tr, d)]), ch),
		choiceRow('alarm_sats_min', tr('Satellites used fewer than'), SATS_MIN.map((s) => [s, countLabel(tr, s)]), ch),
		lead(brief('Accuracy = the one sent to apps. Correction age = the receiver\'s own, else time since the last data.', 'Accuracy is the one sent to other apps (GST, else u-blox PUBX, else DOP x the receiver\'s CEP). Correction age is the receiver\'s own (GGA), else the time since the stream\'s last data.'), tr('Accuracy')),
		switchRow('alarm_sound', tr('Sound'), tr('A tone at the alarm volume'), ch),
		switchRow('alarm_vibrate', tr('Vibrate'), null, ch),
		switchRow('alarm_notify', tr('Notification'), tr('When an alarm starts and clears, on the "Alarms" channel you can change in Android\'s settings'), ch),
		switchRow('alarm_repeat', tr('Repeat while it lasts'), tr('Sound and vibration every 15 s until it clears or you press Silence; off = once'), ch),
	];
}

export async function mountAlarms(root, { signal }) {
	const sects = [];
	const keys = (k) => !state.inPreset && (ALARM_KEYS.includes(k) || k === 'len_unit');
	sects.push(section(keys, () => head(sects, signal)), section(keys, rows));
	root.append(card(null, ...sects.map((x) => x.node)));
	await followSections(sects, signal);
}
