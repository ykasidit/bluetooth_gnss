// The caster's streams with a search box, as a list or on a map (batray_merge phase 4, WP-P1b; lib/ntrip_settings.dart
// StreamChooser): full screen (a landscape phone at large text has no room for a list inside a dialog); resolves the
// chosen mountpoint or null. The search text survives switching between list and map; a stream picked on the map is
// offered only while the search lists it (R13-A8). The words that say what the field searches stand above it (R14-A15).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { Channel } from './sync.js';
import { tr } from './lang.js';
import { filterStreams, placedStreams, streamDetail } from './ntrip-logic.js';
import { streamMap } from './stream-map.js';
import { el, fullDialog } from './ui.js';

const LIST_MAX = 3000; // rows drawn at once; the search narrows a longer table

/** @param {any[]} rows parseStreamRows @param {[number, number]|null} ref @param {boolean} miles
 *  @param {{ signal: AbortSignal }} opts */
export async function chooseStream(rows, ref, miles, { signal }) {
	const ac = new AbortController();
	const end = () => ac.abort();
	signal.addEventListener('abort', end, { once: true });
	let onMap = false;
	let mapAc = null;
	const cmd = new Channel();
	const st = { rows, picked: null, ref, onPicked: () => {} };
	const search = el('input', { type: 'search', id: 'stream_search', autocomplete: 'off', spellcheck: 'false', 'aria-describedby': 'stream_search_words' });
	const words = el('label', { for: 'stream_search', id: 'stream_search_words', class: 'rs' }, tr('Search name, place, format, systems'));
	const count = el('p', { class: 'count', role: 'status' });
	const list = el('div', { class: 'streams', role: 'list' });
	const mapBox = el('div', { class: 'streammap', id: 'stream_map' });
	const mapMsg = el('p', { class: 'dim', hidden: true });
	const picked = el('div', { class: 'picked', id: 'stream_map_picked', hidden: true });
	const toggle = el('button', { type: 'button', id: 'stream_view_toggle' }, tr('Show on a map'));
	let closeFn = (v) => v;

	const shown = () => filterStreams(rows, search.value);
	const renderPicked = () => {
		const p = st.picked === null ? null : shown().find((r) => r.mount === st.picked) || null;
		picked.hidden = p === null;
		picked.replaceChildren();
		if (p)
			picked.append(el('div', { class: 'grow' }, el('div', { class: 'rt' }, p.mount), el('div', { class: 'rs' }, streamDetail(p, miles))),
				el('button', { type: 'button', class: 'main', id: 'stream_map_choose', onclick: () => closeFn(p.mount) }, tr('Choose')));
	};
	st.onPicked = renderPicked;
	const renderList = () => {
		const s = shown();
		count.textContent = tr('{shown} of {rows} streams', { shown: s.length, rows: rows.length });
		list.replaceChildren(...s.slice(0, LIST_MAX).map((r) => el('button', { type: 'button', class: 'stream', role: 'listitem', 'data-mount': r.mount, onclick: () => closeFn(r.mount) },
			el('span', { class: 'rt' }, r.mount), el('span', { class: 'rs' }, streamDetail(r, miles)))));
	};
	const renderMapCount = () => {
		const s = shown();
		count.textContent = tr('{placed} of {rows} streams have a position', { placed: placedStreams(s).length, rows: s.length });
	};
	const show = () => {
		toggle.textContent = onMap ? tr('Show as a list') : tr('Show on a map');
		list.hidden = onMap;
		mapBox.hidden = !onMap;
		if (!onMap) {
			picked.hidden = true;
			mapMsg.hidden = true;
			if (mapAc) {
				mapAc.abort();
				mapAc = null;
			}
			renderList();
			return;
		}
		renderMapCount();
		renderPicked();
		mapAc = new AbortController();
		ac.signal.addEventListener('abort', () => mapAc && mapAc.abort(), { once: true });
		st.rows = shown();
		cmd.clear();
		if (!streamMap(mapBox, st, cmd, mapAc.signal)) {
			mapMsg.textContent = tr('Map needs WebGL - not available in this WebView');
			mapMsg.hidden = false;
		}
	};
	search.addEventListener('input', () => {
		if (onMap) {
			renderMapCount();
			renderPicked();
			cmd.push({ k: 'rows', rows: shown() });
		} else {
			renderList();
		}
	});
	toggle.addEventListener('click', () => {
		onMap = !onMap;
		show();
	});
	show();
	try {
		return await fullDialog(tr('Choose a stream:'), (close) => {
			closeFn = close;
			return [el('div', { class: 'search' }, words, search), count, list, mapBox, mapMsg, picked];
		}, { signal, closeLabel: tr('Cancel'), extra: () => [toggle] });
	} finally {
		signal.removeEventListener('abort', end);
		ac.abort();
	}
}
