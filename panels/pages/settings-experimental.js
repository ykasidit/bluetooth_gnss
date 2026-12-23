// Settings > Experimental features (WP-P1a; lib/experimental.dart ExperimentalSettings): an honest note, the master
// switch, one switch per feature (greyed out while the master is off, so people see what exists) and "Turn off all".
// Only the person's tick here turns one on (R12); every change is told to Java (set_experimental), kept there for
// starts with the app closed.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { call } from '../bridge.js';
import { tr } from '../lang.js';
import { setPref } from '../prefs.js';
import { button, card, el, lead, notice, switchRow } from '../ui.js';
import { EXP_PREF_KEYS, EXP_SHOWN, P_EXP_ON, expOnIds, expPref, expTell } from '../experimental-logic.js';
import { dlog } from '../app-log.js';
import { followSections, get, phraseText, section } from './settings-ui.js';

/** Tells the service the switches (lib/experimental.dart tellServiceExperimental). */
async function tell() {
	try {
		await call('set_experimental', expTell(get));
	} catch {
		// the next change tells it again
	}
}

async function offAll() {
	const was = expOnIds(get(P_EXP_ON) === true, get);
	for (const k of EXP_PREF_KEYS)
		await setPref(k, false);
	dlog(`experimental: all turned off (${was.length} features were on)`); // as lib/experimental.dart
	await tell();
	notice(tr('All experimental features are turned off.'));
}

function rows() {
	const master = get(P_EXP_ON) === true;
	const anyOn = master || EXP_SHOWN.some((f) => get(expPref(f.id)) === true);
	const offBtn = button(phraseText('Turn off all experimental features'), offAll, { disabled: !anyOn, id: 'exp_off_all' });
	return [
		lead({ short: tr('Not yet tested by the developer on real devices. They may not work, or only with some receivers.'), more: tr('Each one moves out of this list once it is confirmed on a real device. Reports are welcome: Menu > Report a problem.') }, tr('Experimental features')),
		switchRow(P_EXP_ON, tr('Experimental features'), master ? tr('On: the features ticked below can be used.') : tr('Off: none of the features below can be used.'), { onChange: tell }),
		...EXP_SHOWN.map((f) => {
			const r = switchRow(expPref(f.id), phraseText(f.name), { short: '', more: tr(f.why) }, { disabled: !master, onChange: tell });
			r.classList.add('sub');
			if (!master)
				r.classList.add('off');
			return r;
		}),
		el('div', { class: 'row' }, offBtn),
	];
}

export async function mountExperimental(root, { signal }) {
	const s = section(EXP_PREF_KEYS, rows);
	root.append(card(null, s.node));
	await followSections([s], signal);
}
