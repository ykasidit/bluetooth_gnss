// Help (lib/help_screen.dart): the steps, what works, and what to try when a map app does not follow; its buttons
// open the mock location guide, Android's battery optimization list and the project's pages.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { callOr } from '../bridge.js';
import { logError } from '../app-log.js';
import { tr } from '../lang.js';
import { button, el, notice } from '../ui.js';

export const README_URL = 'https://github.com/ykasidit/bluetooth_gnss#readme';

/** Opens a web page in the phone's browser; says so when no app took it. @param {string} url @param {AbortSignal} signal */
export async function openUrl(url, signal) {
	const ok = await callOr('open_url', { url }, false, { signal });
	if (ok !== true && !signal.aborted)
		notice(tr('No app on this phone opened {url}', { url }));
	return ok === true;
}

/** A system page by its method (connect.dart openSystem): false when it could not be opened. @param {string} method
 *  @param {AbortSignal} signal */
export async function openSystem(method, signal) {
	const r = await callOr(method, null, '__failed__', { signal });
	if (r === '__failed__') {
		logError(`${method} failed`);
		return false;
	}
	return r === true;
}

export const page = {
	id: 'help',
	title: 'Help',
	menu: 80,
	icon: 'help',
	async mount(root, { signal, go }) {
		const h = (t) => el('h2', { class: 'helph' }, tr(t));
		const p = (t) => el('p', null, tr(t));
		const row = (...b) => el('div', { class: 'brow helpb' }, ...b);
		async function battery() {
			await openSystem('open_battery_optimization_settings', signal);
		}
		async function readme() {
			await openUrl(README_URL, signal);
		}
		root.append(el('section', { class: 'card help' },
			h('Getting started'),
			p("1. Switch the receiver on and pair it in Android's Bluetooth settings."),
			p('2. Set Bluetooth GNSS as the mock location app (once per phone).'),
			row(button(tr('Mock location setup'), () => go('guide'), { id: 'help_guide', icon: 'mobile_share' })),
			p('3. On the main screen, tap the big button. It does the next setup step, then connects.'),
			p('4. Open your map or navigation app as usual.'),
			h('Reported by users to work with'),
			p("Apps: Google Maps, OsmAnd, and other apps that accept Android's mock location."),
			p('Receivers: Garmin GLO / GLO 2, Qstarz, GNS 3000, Nokia LD-4W, u-blox based receivers.'),
			p('The receiver must send NMEA data. One that sends none shows "Waiting for data from the receiver".'),
			h('The map app does not follow'),
			p('• Check the status at the top of the main screen says "Sending location to your apps".'),
			p('• Walk-away test: leave the phone or tablet where it is and walk away with the receiver. The position in the map app must move.'),
			p('• Another app (for example a GIS app with its own Bluetooth connection) may hold the receiver: a receiver usually talks to one app at a time.'),
			p('• If the connection stops when the screen is off, turn battery optimization off for Bluetooth GNSS (the words differ between phones).'),
			row(button(tr('Open battery optimization'), battery, { id: 'help_battery', icon: 'battery_status_good' })),
			h('Live data and Share live'),
			p('Live data shows every line from the receiver, the corrections and what the app sent, for about the last 10 minutes of a 10 Hz receiver. Tap a line: the view pauses and shows what the app did with it and which value it changed. Resume goes on.'),
			p('Share live shows this device\'s screen to anyone who has your link, its position and Live data included, from the moment you start. The app asks you before every share. Stop, Disconnect or Exit app ends it.'),
			h('More help'),
			row(button(tr('Troubleshooting (README)'), readme, { id: 'help_readme', icon: 'menu_book' }), button(tr('Report a problem'), () => go('log'), { id: 'help_issues', icon: 'bug_report' }))));
	},
};
