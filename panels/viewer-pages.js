// The live viewer's pages: index.html's import map puts this in the place of pages/registry.js. Of the app's pages the
// viewer opens the full-screen map and Live data, each loaded when it is opened. The app never loads this file.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.

import { TIMEOUT, select, sleep } from './sync.js';

const LOAD_MS = 60000;

/** The page a load brings, once it is here. @param {() => Promise<any>} load @param {AbortSignal} signal */
async function loaded(load, signal) {
	const r = await select(signal, { page: load, late: (s) => sleep(LOAD_MS, s) });
	signal.throwIfAborted(); // left before it was here
	if (r.value === TIMEOUT)
		throw new Error('the page did not load');
	return r.value.page;
}

/** @type {import('./pages/registry.js').Page[]} */
export const PAGES = [{
	id: 'fullmap', title: 'Map', menu: 10, icon: 'map',
	async mount(root, ctx) {
		const page = await loaded(() => import('./pages/map.js'), ctx.signal);
		await page.mount(root, ctx);
	},
}, {
	id: 'rxdata', title: 'Live data', menu: 20, icon: 'terminal',
	async mount(root, ctx) {
		const page = await loaded(() => import('./pages/rxdata.js'), ctx.signal);
		await page.mount(root, ctx);
	},
}];
