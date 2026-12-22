// Settings > Settings file (WP19, WP20; lib/settings_transfer.dart SettingsTransferSection): Export, Import, Load from
// a link, and what the device manager set. The flows are settings-transfer.js.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { tr } from '../lang.js';
import { button, card, el } from '../ui.js';
import { exportSettings, importSettings, loadSettingsFromLink, managedNames, managedText } from '../settings-transfer.js';

export const page = {
	id: 'settingsfile',
	title: 'Settings file',
	menu: null,
	icon: 'swap_vert',
	async mount(root, { signal }) {
		const managed = el('p', { class: 'dim', id: 'managed_set', hidden: true });
		root.append(card('',
			el('div', { class: 'brow' },
				button(tr('Export settings'), () => exportSettings(signal), { id: 'settings_export' }),
				button(tr('Import settings'), () => importSettings(signal), { id: 'settings_import' }),
				button(tr('Load from a link'), () => loadSettingsFromLink(signal), { id: 'settings_link' })),
			managed));
		const names = await managedNames(signal);
		if (signal.aborted)
			return;
		managed.textContent = managedText(names);
		managed.hidden = !names.length;
	},
};
