// The live viewer's pages: index.html's import map puts this in the place of pages/registry.js. Of the app's pages the
// viewer opens the full-screen map only, and loads it when it is opened. The app never loads this file.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.

import { TIMEOUT, select, sleep } from './sync.js';

const LOAD_MS = 60000;

/** @type {import('./pages/registry.js').Page[]} */
export const PAGES = [{
	id: 'fullmap', title: 'Map', menu: 10, icon: 'map',
	async mount(root, ctx) {
		const r = await select(ctx.signal, { page: () => import('./pages/map.js'), late: (s) => sleep(LOAD_MS, s) });
		ctx.signal.throwIfAborted(); // left before it was here
		if (r.value === TIMEOUT)
			throw new Error('the map page did not load');
		const page = r.value.page;
		await page.mount(root, ctx);
	},
}];
