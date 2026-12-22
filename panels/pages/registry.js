// The web screen's pages (nav.js). A page module exports `page` = { id, title (English, through tr()), menu (order in
// the menu, null = not in it), mount(root, ctx) }, and
// menuTitle where the row's words are not the page's heading: ctx = { signal (aborted when the page is left), sub, params, go }.
// One import line per page; keep the list sorted by id.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { page as about } from './about.js';
import { page as fullmap } from './map.js';
import { page as guide } from './guide.js';
import { page as help } from './help.js';
import { page as issue } from './issue.js';
import { page as log } from './log.js';
import { page as ntrip } from './ntrip.js';
import { page as outputs } from './outputs.js';
import { page as picker } from './picker.js';
import { page as positionOut } from './position_out.js';
import { page as recorded } from './recorded.js';
import { page as rxdata } from './rxdata.js';
import { page as scatter } from './scatter.js';
import { page as septentrio } from './septentrio.js';
import { page as settings } from './settings.js';
import { page as settingsfile } from './settingsfile.js';
import { page as share } from './share.js';

/** @typedef {{ signal: AbortSignal, sub: string[], params: Record<string, string>, title: (t: string|Node) => void, go: (page: string, sub?: string[], params?: Record<string, string>) => void }} PageCtx */
/** @typedef {{ id: string, title: string, menu: number|null, mount: (root: HTMLElement, ctx: PageCtx) => Promise<void>, visible?: () => boolean, icon?: string, menuTitle?: string }} Page */
/** @type {Page[]} */
export const PAGES = [
	about,
	fullmap,
	guide,
	help,
	issue,
	log,
	ntrip,
	outputs,
	picker,
	positionOut,
	recorded,
	rxdata,
	scatter,
	septentrio,
	settings,
	settingsfile,
	share,
];
