// The mock location guide's rules (batray_merge phase 4, WP-P2; lib/oem_guides.dart): the phone family from
// device_info, the name shown, the web search, where the mock app row is per Android version, and the step paths in
// the active language (Android's own menu names only on near-stock phones). Pure; the data is oem-guides-logic.js.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { MOCK_LABEL, OEM_GUIDES } from './oem-guides-logic.js';

export { MOCK_LABEL, OEM_GUIDES };

/** The guides whose labels are AOSP's own (lib/l10n.dart aospGuideIds). */
export const AOSP_GUIDE_IDS = Object.freeze(['generic', 'google', 'sony', 'sharp', 'kyocera', 'fcnt']);

export const guideById = (id) => OEM_GUIDES.find((g) => g.id === id) || OEM_GUIDES.find((g) => g.id === 'generic');

/** device_info's answer as plain facts; junk is left out. */
export function deviceFacts(m) {
	const s = (v) => (typeof v === 'string' ? v : '');
	if (!m || typeof m !== 'object')
		return { manufacturer: '', brand: '', model: '', release: '', sdk: 0, props: {} };
	const props = {};
	if (m.props && typeof m.props === 'object' && !Array.isArray(m.props))
		for (const [k, v] of Object.entries(m.props))
			if (typeof v === 'string')
				props[k] = v;
	return { manufacturer: s(m.manufacturer), brand: s(m.brand), model: s(m.model), release: s(m.release), sdk: Number.isInteger(m.sdk) ? m.sdk : 0, props };
}

/** "Samsung SM-S921B", no repeated maker name. */
export function displayName(f) {
	const mk = f.manufacturer === '' ? f.brand : f.manufacturer;
	const keep = ['vivo', 'iQOO', 'realme', 'itel'];
	const m = mk === '' ? '' : keep.includes(mk) ? mk : mk[0].toUpperCase() + mk.substring(1);
	if (f.model.toLowerCase().startsWith(mk.toLowerCase()) || m === '')
		return f.model;
	return `${m} ${f.model}`.trim();
}

/** Build.MANUFACTURER / BRAND first, then the skin's own property. */
export function detectFamilyId(f) {
	const mk = f.manufacturer.toLowerCase().trim();
	const br = f.brand.toLowerCase().trim();
	const any = (xs) => xs.includes(mk) || xs.includes(br);
	const has = (p) => (f.props[p] || '') !== '';
	if (any(['samsung']) || has('ro.build.version.oneui'))
		return 'samsung';
	if (any(['amazon']) || (mk === '' && f.model.startsWith('KF')))
		return 'amazon';
	if (any(['google']))
		return 'google';
	if (any(['xiaomi', 'redmi', 'poco']) || has('ro.mi.os.version.name') || has('ro.miui.ui.version.name'))
		return has('ro.miui.ui.version.name') && !has('ro.mi.os.version.name') ? 'xiaomi_miui' : 'xiaomi';
	if (any(['oppo', 'realme', 'oneplus']) || has('ro.build.version.oplusrom') || has('ro.build.version.opporom') || has('ro.build.version.realmeui'))
		return 'oppo';
	if (any(['iqoo']))
		return 'iqoo'; // before vivo: iQOO phones report MANUFACTURER "vivo"
	if (any(['vivo']) || has('ro.vivo.os.build.display.id'))
		return 'vivo';
	if (any(['motorola', 'moto']))
		return 'motorola';
	if (any(['sony']))
		return 'sony';
	if (any(['sharp']))
		return 'sharp';
	if (any(['huawei', 'honor']) || has('ro.build.version.emui') || has('ro.build.version.magic'))
		return 'honor_huawei';
	if (any(['lenovo']) || has('ro.com.zui.version'))
		return 'lenovo';
	if (any(['kyocera']))
		return 'kyocera';
	if (any(['fcnt', 'fujitsu', 'arrows']))
		return 'fcnt';
	if (any(['nothing', 'cmf']))
		return 'nothing';
	if (['tecno', 'infinix', 'itel'].some((x) => mk.startsWith(x) || br.startsWith(x)))
		return 'transsion';
	if (any(['hmd global', 'nokia', 'hmd']))
		return 'hmd';
	return 'generic';
}

/** A web search for this phone's steps (opened only when the person taps it). */
export function searchUrl(f) {
	const q = `${displayName(f)} Android ${f.release} enable developer options select mock location app`.trim();
	// Dart's Uri.https query encoding: spaces as +
	return 'https://www.google.com/search?q=' + encodeURIComponent(q).replace(/%20/g, '+');
}

/** Where the mock app row is, from AOSP development_settings.xml per release (English: shown through trFrom). */
export function mockWhere(sdk) {
	if (sdk >= 31)
		return `On Android 12 and later Google lists "${MOCK_LABEL}" in the Location section of Developer options; scroll down to it. Google's Android Developers page still shows it under Debugging, so look there too.`;
	if (sdk >= 29)
		return `On Android 10 and 11 Google lists "${MOCK_LABEL}" in the Debugging section of Developer options; scroll down to it.`;
	return `Scroll down Developer options to "${MOCK_LABEL}".`;
}

export const linksFor = (g, step) => g.links.filter((l) => l.step === step || l.step === 0);

/** A menu label in the language: AOSP's own name on near-stock phones when the table has it (menu() and known()
 *  come from the shell's language), else as the maker's English guide gives it. */
export function menuLabel(g, label, menu, known) {
	return AOSP_GUIDE_IDS.includes(g.id) && known(label) ? menu(label) : label;
}

/** "Settings > About phone > tap Build number 7 times" in the language. */
export function pathText(g, taps, T, menu, known) {
	return taps.map((x) => (x.taps > 1 ? T('tap {label} {n} times', { label: menuLabel(g, x.label, menu, known), n: x.taps }) : menuLabel(g, x.label, menu, known))).join(' > ');
}

/** Some label of this guide stays English in Japanese (the note under the steps). */
export function someLabelsEnglish(g, known) {
	return ![...g.unlock, ...g.devopts].every((x) => AOSP_GUIDE_IDS.includes(g.id) && known(x.label));
}

/** The footer: where the steps come from. */
export function sourceNote(g, T) {
	if (g.id === 'generic')
		return T("These steps are from Google's Android pages, not from your phone's maker. If your phone differs, search the web below.");
	return g.fromMaker ? T("These steps are from the maker's own help pages. Your phone's version may differ.")
		: T("These steps could not be confirmed on the maker's own pages. If your phone differs, search the web below.");
}
