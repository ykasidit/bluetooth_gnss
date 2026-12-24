// About: the app's name, version and licence (the Flutter About dialog). The first page of the page frame.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { callOr } from '../bridge.js';
import { openUrl } from './help.js';
import { tr } from '../lang.js';
import { select, sleep } from '../sync.js';
import { button, dialog, el, iconCard } from '../ui.js';

// the licence texts packed with the app (the Flutter About dialog's View licenses)
const LICENSES = [['B612', 'fonts/B612-OFL.txt'], ['IBM Plex Sans', 'fonts/IBMPlex-OFL.txt'], ['Material Symbols', 'vendor/material-symbols.LICENSE.txt'], ['MapLibre GL JS', 'vendor/maplibre-gl.LICENSE.txt'], ['qrcode', 'vendor/qrcode.LICENSE.txt']];

/** Google Play asks for the policy's link in the app too. */
export const PRIVACY_URL = 'https://www.clearevo.com/privacy';
const READ_MS = 5000; // a file of the app itself

async function licenses(signal) {
	const parts = [];
	for (const [name, path] of LICENSES) {
		// the page's signal: select ends its own once the answer began, and the text is read after that
		const r = await select(signal, { got: () => fetch(path, { signal }), slow: (s) => sleep(READ_MS, s) });
		const t = r.key === 'got' ? await select(signal, { got: () => r.value.text(), slow: (s) => sleep(READ_MS, s) }) : r;
		parts.push(el('h3', null, name), el('pre', { class: 'lic' }, t.key === 'got' ? t.value : tr('Could not read the file.')));
	}
	signal.throwIfAborted();
	await dialog(tr('View licenses'), parts, [[null, tr('Close'), { main: true }]], { signal });
}

export const page = {
	id: 'about',
	title: 'About',
	menu: 90,
	icon: 'info',
	async mount(root, { signal }) {
		async function homepage() {
			await openUrl('https://github.com/ykasidit/bluetooth_gnss', signal);
		}
		async function privacy() {
			await openUrl(PRIVACY_URL, signal);
		}
		const info = await callOr('app_info', null, null, { signal });
		const version = info && typeof info.version === 'string' ? info.version : '-';
		if (signal.aborted)
			return;
		root.append(iconCard('satellite_alt', 'Bluetooth GNSS',
			el('p', null, tr('Version {v}', { v: version })),
			el('p', null, 'Copyright (C) 2026 Kasidit Yusuf'),
			el('p', null, tr('Free software under the GNU General Public License, version 2.')),
			el('p', null, tr("Bluetooth GNSS connects an external GPS/GNSS receiver and gives its position to your other apps through Android's mock location. Free and open source (GPL v2).")),
			el('p', null, tr('For app developers: position JSON is also broadcast with the intent "com.clearevo.libbluetooth_gnss_service.POSITION_UPDATE".')),
			el('p', { class: 'dim' }, tr('Fonts: B612 (Airbus / The B612 Project Authors) and IBM Plex, SIL Open Font License 1.1; see View licenses.')),
			el('p', { class: 'dim' }, tr('Parts of this app were written with Claude (an AI model), directed, guided and reviewed by the developer.')),
			el('div', { class: 'brow helpb' }, button(tr('Project homepage'), homepage, { id: 'about_home', icon: 'public' }),
				button(tr('Privacy policy'), privacy, { id: 'about_privacy', icon: 'description' }),
				button(tr('View licenses'), () => licenses(signal), { id: 'about_lic', icon: 'description' }))));
	},
};
