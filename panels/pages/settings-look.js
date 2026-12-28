// Settings > Look and language and language (WP-P1a; lib/settings_screen.dart's look rows and lib/lang_settings.dart): speed unit, theme, font,
// language (told to Java for its notifications: set_app_lang), keeping the screen on, coordinate format, length unit
// (the service words the accuracy alarm in it: set_alarms, R5-A4) and time reference.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { call, callOr } from '../bridge.js';
import { lang, langName, tr } from '../lang.js';
import { button, card, choiceRow, el, switchRow } from '../ui.js';
import { FONT_IDS, FONT_LABELS, SPEED_UNITS, THEME_IDS, coordFormatLabels, langPrefOf, lenUnitLabels, speedLabels, themeLabels, timeRefLabels } from '../settings-logic.js';
import { LANGS } from '../i18n-logic.js';
import { phraseText } from './settings-ui.js';
import { pushAlarms } from '../live-push.js';

const TRANSLATION_NOTE = 'Translations are machine-assisted - corrections welcome.';
const TRANSLATION_ISSUES_URL = 'https://github.com/ykasidit/bluetooth_gnss/issues';

/** The Java service words its notifications in the same language (lib/lang_settings.dart tellServiceLang). */
async function tellServiceLang(v) {
	try {
		await call('set_app_lang', { lang: langPrefOf(v) });
	} catch {
		// the next change tells it again
	}
}

async function openIssues(signal) {
	await callOr('open_url', { url: TRANSLATION_ISSUES_URL }, false, { signal });
}

const pairs = (o) => Object.entries(o);

export async function mountLook(root, { signal }) {
	const sp = speedLabels(tr), th = themeLabels(tr);
	root.append(card(null,
		choiceRow('app_lang', tr('Language'), LANGS.map((k) => [k, langName(k)]), { onChange: tellServiceLang }),
		el('div', { class: 'row col' },
			// in English too on purpose: a person who cannot read the current language still finds it
			el('div', { class: 'rs', lang: 'en' }, TRANSLATION_NOTE),
			lang() === 'en' ? null : el('div', { class: 'rs' }, tr(TRANSLATION_NOTE)),
			button(tr('Report a translation on GitHub issues'), () => openIssues(signal))),
		choiceRow('speed_unit', tr('Speed unit'), SPEED_UNITS.map((k) => [k, sp[k]])),
		choiceRow('app_theme', tr('Look'), THEME_IDS.map((k) => [k, th[k]])),
		choiceRow('app_font', tr('Font'), FONT_IDS.map((k) => [k, k === 'roboto' ? tr('The phone\'s own font') : FONT_LABELS[k]]), { sub: tr('B612 was made for aircraft cockpit displays') }),
		switchRow('keep_screen_on', phraseText('Keep the screen on while connected'), tr('For car use. Off: Android turns the screen off as usual.')),
		choiceRow('coord_format', tr('Coordinate format'), pairs(coordFormatLabels(tr)), { sub: tr('Latitude / longitude on screen and in Copy') }),
		choiceRow('len_unit', tr('Heights and accuracy in'), pairs(lenUnitLabels(tr)), { onChange: (v) => pushAlarms(v) }),
		choiceRow('time_ref', tr('Time shown in'), pairs(timeRefLabels(tr))),
	));
}
