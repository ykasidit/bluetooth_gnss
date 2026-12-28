// The page's look (batray_merge phase 4, WP-P1a; lib/app_theme.dart themeFor): Settings > Look and language's theme ("app_theme":
// navy, the default, or light) and font ("app_font": B612, IBM Plex Sans, Roboto) as data attributes on <html>; the
// palettes and @font-face rules are in index.html. Applied at the start and after every change.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { pref, watchPrefs } from './prefs.js';
import { fontOf, themeOf } from './settings-logic.js';

/** Set the look from the stored settings. */
export function applyLook() {
	const h = document.documentElement;
	h.dataset.theme = themeOf(pref('app_theme'));
	h.dataset.font = fontOf(pref('app_font'));
}

watchPrefs((key) => {
	if (key === 'app_theme' || key === 'app_font')
		applyLook();
});
