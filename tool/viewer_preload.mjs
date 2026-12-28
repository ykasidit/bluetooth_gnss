#!/usr/bin/env node
// The modules the live viewer's first drawing needs, written into panels/index.html (the framed case of its first
// script): each is asked for at once instead of one import level after the other. The graph is read as the browser reads
// it: the page's start modules, their static imports, through the viewer's import map.
// Usage: node tool/viewer_preload.mjs        writes the list (then clearevo_online_tools tool/sync_btgnss_app.sh)
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const PANELS = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../panels');
const MARK = /'viewer-preload:([^']*)'/;

/** The list for this index.html, breadth first. @param {string} html @param {(f: string) => string} read */
export function preloadOf(html, read) {
	const start = [...html.matchAll(/'([\w-]+\.js)'/g)].map((m) => m[1]);
	const mods = html.slice(html.indexOf("['viewer-bridge.js']"));
	const roots = start.filter((f) => mods.includes(`'${f}'`));
	const map = new Map([...html.matchAll(/'\.\/([\w/-]+\.js)': '\.\/([\w/-]+\.js)'/g)].map((m) => [m[1], m[2]]));
	if (!roots.includes('viewer-bridge.js') || !roots.includes('main-connect.js') || !map.size)
		throw new Error('index.html: the start modules or the import map are not where this tool reads them');
	const seen = new Set(roots), todo = [...seen];
	while (todo.length) {
		const f = todo.shift();
		const src = read(f).replace(/\/\*[\s\S]*?\*\//g, ''); // a type in a comment is no import
		for (const m of src.matchAll(/(?:^|\n)(?:import|export)\b[^;'"]*?['"](\.\.?\/[^'"]+)['"]/g)) {
			const raw = path.posix.join(path.posix.dirname(f), m[1]);
			const to = map.get(raw) || raw;
			if (!seen.has(to)) {
				seen.add(to);
				todo.push(to);
			}
		}
	}
	return [...seen].filter((f) => !/^strings-(ja|zh)/.test(f)); // the reader's language decides that one in the page
}

/** index.html with its list as it should be. @param {string} html @param {(f: string) => string} read */
export function withPreload(html, read) {
	if (!MARK.test(html))
		throw new Error('index.html has no viewer-preload list');
	const bare = html.replace(MARK, "'viewer-preload:'");
	return bare.replace(MARK, () => `'viewer-preload: ${preloadOf(bare, read).join(' ')}'`);
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
	const f = path.join(PANELS, 'index.html');
	const now = fs.readFileSync(f, 'utf8');
	const out = withPreload(now, (m) => fs.readFileSync(path.join(PANELS, m), 'utf8'));
	if (out !== now)
		fs.writeFileSync(f, out);
	console.log(`${out === now ? 'unchanged' : 'written'}: ${MARK.exec(out)?.[1].trim().split(' ').length} modules`);
}
