// Report an issue (lib/home.dart menu "issue"): the drawer row opened the project's GitHub issues in the browser. The
// web screen's menu opens pages, so this page opens the link at once and keeps a button to open it again, beside the
// Log page, whose Report carries the log.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { tr } from '../lang.js';
import { iconCard, button, el } from '../ui.js';
import { ISSUES_URL, openUrl } from './help.js';
import { logPurpose } from './log.js';

export const page = {
	id: 'issue',
	title: 'Report an issue',
	menu: 85,
	icon: 'bug_report',
	async mount(root, { signal, go }) {
		async function open() {
			await openUrl(ISSUES_URL, signal);
		}
		root.append(iconCard('bug_report', tr('Report an issue'),
			el('div', { class: 'brow helpb' }, button(tr('Report an issue'), open, { main: true, id: 'issue_open', icon: 'open_in_new' })),
			el('p', { class: 'dim' }, `${logPurpose().short} ${logPurpose().more}`),
			el('div', { class: 'brow helpb' }, button(tr('Log'), () => go('log'), { id: 'issue_log', icon: 'article' }))));
		await open();
	},
};
