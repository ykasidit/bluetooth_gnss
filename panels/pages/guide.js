// Mock location setup, "Let Android use your receiver" (batray_merge phase 4, WP-P2; lib/mock_guide.dart): unlock
// Developer options, then choose Bluetooth GNSS as the mock location app, with the menu path for this phone's maker
// (guide-logic.js), buttons into the settings pages, the maker's guide and videos, and a web search. One poll loop
// (2 s) follows dev_options_enabled and is_mock_location_enabled.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { callOr } from '../bridge.js';
import { lang, menu, menuKnown, phrases, tr, trFrom } from '../lang.js';
import { button, card, dialog, el, notice, fill } from '../ui.js';
import { sleep } from '../sync.js';
import * as G from '../guide-logic.js';
import { zhPath } from '../guide-zh-logic.js';

const T = (en, a) => tr(en, a);

/** Opens a link in another app; when none takes it the person gets the address (UX2-1). */
async function open(url, what, signal) {
	const ok = (await callOr('open_url', { url }, false, { signal })) === true;
	void callOr('dlog', { msg: `mock guide: open ${what} ${ok ? 'ok' : 'failed'}` }, null); // no URL in the trace
	if (!ok)
		notice(tr('No app on this phone opened the link. Open it on another device: {url}', { url }), 20000);
}

export const page = {
	id: 'guide',
	title: 'Let Android use your receiver',
	menuTitle: 'Mock location setup', // the row's words, as README and Help name it
	menu: 70,
	icon: 'mobile_share',
	async mount(root, ctx) {
		const { signal } = ctx;
		const facts = G.deviceFacts(await callOr('device_info', null, null, { signal }));
		if (signal.aborted)
			return;
		let guide = G.guideById(G.detectFamilyId(facts));
		void callOr('dlog', { msg: `mock guide: family ${guide.id}` }, null); // the family only
		let devOn = false, mockOn = false;
		const name = G.displayName(facts);
		async function otherPhone() {
			const id = await dialog(tr('Other phone'), [], G.OEM_GUIDES.map((g) => [g.id, tr(g.name)]), { signal });
			if (id !== null && !signal.aborted) {
				guide = G.guideById(id);
				draw();
			}
		}
		function draw() {
			const detected = guide.id !== 'generic';
			const extras = (step) => {
				const links = G.linksFor(guide, step);
				if (!links.length)
					return [];
				return [...links.map((l) => button(tr('{kind}: {title} ({by})', { kind: l.kind === 'video' ? tr('Video') : tr('Guide'), title: l.title, by: l.by }),
					() => open(l.url, l.kind, signal), { icon: l.kind === 'video' ? 'smart_display' : 'menu_book' })), el('p', { class: 'rs' }, tr('Opens outside the app.'))];
			};
			const step = (n, done, title, doneText, body, buttons, more) => {
				const ph = phrases(title);
				return el('section', { class: 'card step', 'data-step': String(n) },
					el('h2', null, el('span', { class: done ? 'mark ok' : 'mark' }, done ? tr('done') : ''), ' ', `${n}. ${ph ? ph.join('') : tr(title)}`),
					done ? el('p', null, doneText) : [el('p', { class: 'pre' }, body), el('div', { class: 'brow left' }, ...buttons), ...more]);
			};
			const path = (taps) => G.pathText(guide, taps, T, menu, menuKnown);
			const notes = [...guide.alsoTry, ...guide.notes].map((x) => el('p', { class: 'rs' }, '• ' + tr(x)));
			fill(root,
				el('p', null, tr('Android takes positions from another app only when you choose that app in Developer options. This is done once per phone, and only you can do it: no app can change this setting itself.')),
				card('', el('div', { class: 'rt' }, name === '' ? tr('This phone') : name),
					el('div', { class: 'rs' }, detected ? tr('Steps for {name}', { name: tr(guide.name) }) : tr('Steps for most Android phones')),
					...zhPath(guide.id, lang()).map((l) => el('p', { class: 'rs zhpath' }, l)),
					button(tr('Other phone'), otherPhone, { id: 'otherphone' })),
				step(1, devOn, 'Unlock Developer options', tr('Developer options are on.'),
					tr('{unlockText}.\nAndroid may ask for your PIN. A message then says Developer options are on.', { unlockText: path(guide.unlock) }),
					[button(tr('Open About phone'), () => callOr('open_device_info_settings', null, false, { signal }), { main: true })], extras(1)),
				step(2, mockOn, 'Choose Bluetooth GNSS', tr('Bluetooth GNSS is the mock location app.'),
					tr('{devoptsText} > {mockLabel} > Bluetooth GNSS.\n{sdk}', { devoptsText: path(guide.devopts), mockLabel: G.menuLabel(guide, G.MOCK_LABEL, menu, menuKnown), sdk: trFrom(G.mockWhere(facts.sdk)) }),
					[button(tr('Open Developer options'), () => callOr('open_phone_developer_settings', null, false, { signal }), { main: true, disabled: !devOn })], extras(2)),
				card('', el('p', { class: mockOn ? 'rt okline' : 'rt', role: 'status' }, mockOn ? tr('Done. Go back and connect.') : tr('Waiting for you to choose Bluetooth GNSS...')),
					mockOn ? button(tr('Back'), () => {
						location.replace(location.pathname + location.search + '#/');
					}, { main: true }) : null),
				...notes,
				lang() !== 'en' && G.someLabelsEnglish(guide, menuKnown) ? el('p', { class: 'rs' }, tr('Menu names not checked in this language are shown in English.')) : null,
				guide.ja !== '' ? el('p', { class: 'rs' }, guide.ja) : null,
				el('p', { class: 'rs' }, G.sourceNote(guide, T)),
				button(name === '' ? tr('Steps look different? Search the web') : tr('Steps look different? Search the web for {displayName}', { displayName: name }),
					() => open(G.searchUrl(facts), 'search', signal), { id: 'search' }),
				el('p', { class: 'rs' }, tr("Opens your browser with a search for this phone's model.")));
		}
		draw();
		void poll();
		// one poll at a time, 2 s after the last one ended; ends with the page
		async function poll() {
			for (;;) {
				const dev = (await callOr('dev_options_enabled', null, false, { signal })) === true;
				const mock = (await callOr('is_mock_location_enabled', null, false, { signal })) === true;
				if (signal.aborted)
					return;
				if ((dev || mock) !== devOn || mock !== mockOn) {
					devOn = dev || mock; // choosing the app needs Developer options
					mockOn = mock;
					draw();
				}
				try {
					await sleep(2000, signal);
				} catch {
					return;
				}
			}
		}
	},
};
