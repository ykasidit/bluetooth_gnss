// About: the app's name, version and licence (the Flutter About dialog). The first page of the page frame.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { callOr } from '../bridge.js';
import { tr } from '../lang.js';
import { card, el } from '../ui.js';

export const page = {
	id: 'about',
	title: 'About',
	menu: 90,
	async mount(root, { signal }) {
		const info = await callOr('app_info', null, null, { signal });
		const version = info && typeof info.version === 'string' ? info.version : '-';
		if (signal.aborted)
			return;
		root.append(card('Bluetooth GNSS',
			el('p', null, tr('Version {v}', { v: version })),
			el('p', null, 'Copyright (C) 2026 Kasidit Yusuf'),
			el('p', null, tr('Free software under the GNU General Public License, version 2.')),
			el('p', { class: 'dim' }, tr('Parts of this app were written with Claude (an AI model), directed, guided and reviewed by the developer.'))));
	},
};
