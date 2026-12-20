// Bluetooth GNSS web screen - offline maps (batray_merge phase 7), pure: the area to download, its tile count,
// the style that draws the saved files and the words for the download. No browser API.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.

export const ZOOM_MAX = 18; // as offline_map_logic.ZOOM_MAX
export const EXTRA_ZOOMS_MAX = 6;
export const TILES_MAX = 500000; // the engine's TILES_MAX
const LAT_MAX = 85.0511287798; // Web Mercator's edge

function finite(v) {
	return typeof v === 'number' && Number.isFinite(v);
}

/** The region the app is asked for: the map's bounds {w, s, e, n} from its zoom down to `extra` levels more.
 *  Null when a number is missing or the box is empty. */
export function regionOf(b, zoom, extra) {
	if (!b || ![b.w, b.s, b.e, b.n, zoom, extra].every(finite))
		return null;
	// MapLibre's bounds leave -180..180 on a view wider than the world, or one panned into the next world copy:
	// wider than the world is the whole world; a box within one copy is moved into -180..180; only a box that still
	// crosses the 180 degree line is refused, never silently cut in half (R7S-3, R8-W3)
	let w = b.w, e = b.e;
	if (e - w >= 360) {
		w = -180;
		e = 180;
	} else {
		const k = Math.floor((w + 180) / 360);
		w -= k * 360;
		e -= k * 360;
		if (e > 180)
			return null;
	}
	const s = Math.max(-LAT_MAX, b.s), n = Math.min(LAT_MAX, b.n);
	if (!(w < e && s < n))
		return null;
	const z0 = Math.min(ZOOM_MAX, Math.max(0, Math.floor(zoom)));
	const z1 = Math.min(ZOOM_MAX, z0 + Math.min(EXTRA_ZOOMS_MAX, Math.max(0, Math.floor(extra))));
	return { min_lon: w, min_lat: s, max_lon: e, max_lat: n, min_zoom: z0, max_zoom: z1 };
}

/** Tile x / y of a position at zoom z (as the engine's tile_of). */
export function tileOf(lon, lat, z) {
	const side = 2 ** z;
	const l = Math.max(-LAT_MAX, Math.min(LAT_MAX, lat)) * Math.PI / 180;
	const x = Math.floor((lon + 180) / 360 * side);
	const y = Math.floor((1 - Math.log(Math.tan(l) + 1 / Math.cos(l)) / Math.PI) / 2 * side);
	return [Math.min(side - 1, Math.max(0, x)), Math.min(side - 1, Math.max(0, y))];
}

/** Tiles in the region (the most the download can hold). */
export function tileCount(r) {
	let n = 0;
	for (let z = r.min_zoom; z <= r.max_zoom; z++) {
		const [x0, y0] = tileOf(r.min_lon, r.max_lat, z);
		const [x1, y1] = tileOf(r.max_lon, r.min_lat, z);
		n += (x1 - x0 + 1) * (y1 - y0 + 1);
	}
	return n;
}

const TILE_KINDS = { 1: 'vector', 2: 'raster', 3: 'raster', 4: 'raster' };

/** Every saved map (each gets its Delete, drawable or not: R3-J3). */
export function listable(files) {
	return Array.isArray(files) ? files.filter((f) => f && Number.isInteger(f.id) && f.id > 0) : [];
}

/** The saved maps the page can draw. */
export function drawable(files) {
	return Array.isArray(files) ? files.filter((f) => f && Number.isInteger(f.id) && f.id > 0 && TILE_KINDS[f.tile_type] !== undefined) : [];
}

const BG = '#0b1626', LAND = '#16283f', WATER = '#1d4a6b', ROAD = '#8aa0b8', MINOR = '#4a6380', BUILDING = '#2a3c55', LINE = '#3b5470';

/** Line and fill layers for a vector file, by both common schemas' layer names (Protomaps basemap and
 *  OpenMapTiles); a layer the file lacks draws nothing. No labels: they need glyphs from the network. */
function vectorLayers(src) {
	const L = [];
	const fill = (id, layer, color, filter) => L.push({ id: src + '_' + id, type: 'fill', source: src, 'source-layer': layer, paint: { 'fill-color': color }, ...(filter ? { filter } : {}) });
	const line = (id, layer, color, width, filter) => L.push({ id: src + '_' + id, type: 'line', source: src, 'source-layer': layer,
		paint: { 'line-color': color, 'line-width': width }, ...(filter ? { filter } : {}) });
	fill('earth', 'earth', LAND);
	fill('landcover', 'landcover', LAND);
	fill('water', 'water', WATER);
	fill('buildings', 'buildings', BUILDING);
	fill('building', 'building', BUILDING);
	line('boundaries', 'boundaries', LINE, 1);
	line('boundary', 'boundary', LINE, 1);
	line('roads_minor', 'roads', MINOR, 1);
	line('roads_major', 'roads', ROAD, 2, ['in', ['get', 'kind'], ['literal', ['highway', 'major_road']]]);
	line('transportation', 'transportation', MINOR, 1);
	line('transportation_major', 'transportation', ROAD, 2, ['in', ['get', 'class'], ['literal', ['motorway', 'trunk', 'primary']]]);
	return L;
}

function escapeHtml(t) {
	return t.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;').replace(/'/g, '&#39;');
}

/** One MapLibre style holding every drawable saved map, newest on top; null when there is none. */
export function offlineStyle(files, origin) {
	const d = drawable(files);
	if (d.length === 0)
		return null;
	const sources = {};
	const layers = [{ id: 'bg', type: 'background', paint: { 'background-color': BG } }];
	for (const f of d.slice().reverse()) { // the list comes newest first: draw it last
		const id = 'm' + f.id;
		// the data's own credit (R10-W1); MapLibre renders attribution as HTML, so it goes in escaped
		const credit = typeof f.attribution === 'string' && f.attribution.trim() !== '' ? escapeHtml(f.attribution.slice(0, 200)) : '';
		const s = { type: TILE_KINDS[f.tile_type], tiles: [origin + '/offline/' + f.id + '/{z}/{x}/{y}'],
			attribution: credit !== '' ? credit + ' (offline map)' : 'Offline map' };
		if (Number.isInteger(f.min_zoom))
			s.minzoom = f.min_zoom;
		if (Number.isInteger(f.max_zoom))
			s.maxzoom = f.max_zoom;
		const bb = f.bounds;
		if (Array.isArray(bb) && bb.length === 4 && bb.every(finite) && bb[0] < bb[2] && bb[1] < bb[3]
			&& bb[0] >= -180 && bb[2] <= 180 && bb[1] >= -90 && bb[3] <= 90)
			s.bounds = bb; // an empty or impossible box would hide every tile (R7S-1)
		if (s.type === 'raster')
			s.tileSize = 256;
		sources[id] = s;
		if (s.type === 'raster')
			layers.push({ id, type: 'raster', source: id });
		else
			layers.push(...vectorLayers(id));
	}
	return { version: 8, sources, layers };
}

const ERRORS = {
	no_url: 'Type the address of a PMTiles map file first.',
	url_too_long: 'The address is too long.',
	url_bad_char: 'The address has a character that cannot be in an address.',
	url_bad: 'That is not an address.',
	url_not_https: 'Only https addresses can be downloaded.',
	url_has_password: 'An address with a user name and password is not taken.',
	bad_area: 'Move the map to the area to save first (an area cannot cross the 180 degree line).',
	crosses_180: 'This view crosses the 180 degree line: move the map so the area is on one side of it.',
	cannot_start: 'The download could not start (the phone had no room for it). Try again.',
	too_many_maps: 'Ten maps are saved: delete one first.',
	no_space: 'Not enough free space on the phone for this area.',
	too_large: 'This area is too large: zoom in or ask for fewer levels.',
	no_range_support: 'That server sends only the whole file, not parts of it: it cannot be downloaded by area.',
	not_found: 'The server says there is no file at that address.',
	redirected: 'The server sends this address on to another one. The app downloads only from the address you type: type the address the file is at.',
	refused_by_server: 'The server refused the download.',
	bad_answer: 'The server answered with something other than the part asked for.',
	network: 'The download stopped: no answer from the server. Check the connection and try again.',
	already_running: 'A download is already running.',
	tile_type: 'This map file holds a kind of tile the app cannot show.',
	tile_compression: 'This map file\'s tiles are packed in a way the app cannot show (only gzip or none).',
	no_tiles: 'The map file has nothing in this area or at these zoom levels.',
	server_busy: 'The server answered that it is busy, every time it was asked. Try again later.',
	bad_directory: 'The map file\'s index is damaged or too large.',
	bad_metadata: 'The map file\'s description is damaged or too large.',
	short_answer: 'The server sent less than was asked for.',
	engine: 'The app could not read the map file\'s index.',
	file_changed: 'The file on the server changed during the download. Download it again.',
	file_cut: 'The file on the server is shorter than its own index says (maybe still being uploaded).',
	cannot_write: 'The map could not be written on the phone.',
	no_folder: 'The map could not be written on the phone.',
};

/** One line for the download's state. */
export function jobText(job) {
	if (!job || typeof job !== 'object')
		return '';
	const err = typeof job.error === 'string' ? job.error : '';
	switch (job.phase) {
	case 'index':
		return 'Reading the map file\'s index...';
	case 'tiles':
		return 'Downloading: ' + sizeText(job.done) + ' of ' + sizeText(job.total);
	case 'write':
		return 'Saving the map...';
	case 'done':
		return 'Saved. Choose "Map: Offline" to show it.';
	case 'cancelled':
		return 'Download cancelled.';
	case 'error':
		if (err.startsWith('file: '))
			return 'That address is not a PMTiles map file the app can read (' + err.slice(6, 80) + ').';
		return Object.prototype.hasOwnProperty.call(ERRORS, err) ? ERRORS[err] : 'The download failed.';
	default:
		return '';
	}
}

/** The share of the download done, 0..1, or null when it cannot be told. */
export function jobShare(job) {
	if (!job || job.phase !== 'tiles' || !finite(job.done) || !finite(job.total) || job.total <= 0)
		return null;
	return Math.max(0, Math.min(1, job.done / job.total));
}

export function running(job) {
	return !!job && (job.phase === 'index' || job.phase === 'tiles' || job.phase === 'write');
}

export function sizeText(b) {
	if (!finite(b) || b < 0)
		return '-';
	if (b < 1024 * 1024)
		return (b / 1024).toFixed(0) + ' KB';
	if (b < 1024 * 1024 * 1024)
		return (b / 1024 / 1024).toFixed(1) + ' MB';
	return (b / 1024 / 1024 / 1024).toFixed(2) + ' GB';
}

/** A saved map's line in the list. */
export function fileText(f) {
	if (f.broken)
		return 'Map ' + f.id + ': ' + sizeText(f.bytes) + ', cannot be read (damaged, or made by another version of the app); Delete frees its space';
	const k = TILE_KINDS[f.tile_type];
	const kind = k === 'vector' ? 'vector' : k === 'raster' ? 'image' : 'cannot be shown';
	const z = Number.isInteger(f.min_zoom) && Number.isInteger(f.max_zoom) ? ', zoom ' + f.min_zoom + '-' + f.max_zoom : '';
	return 'Map ' + f.id + ': ' + sizeText(f.bytes) + ', ' + kind + z;
}

/** A box that still crosses the 180 degree line after it is moved into one world copy (regionOf refuses it). */
export function crosses180(b) {
	if (!b || !finite(b.w) || !finite(b.e) || b.e - b.w >= 360)
		return false;
	const k = Math.floor((b.w + 180) / 360);
	return b.e - k * 360 > 180;
}

/** Before a download: how many tiles, or why not (`why`: the reason the map gave no area). */
export function planText(r, why = 'bad_area') {
	if (r === null)
		return why === 'crosses_180' ? ERRORS.crosses_180 : ERRORS.bad_area;
	const n = tileCount(r);
	if (n > TILES_MAX)
		return 'About ' + n + ' tiles: more than ' + TILES_MAX + '. Zoom in or ask for fewer levels.';
	return 'Zoom ' + r.min_zoom + ' to ' + r.max_zoom + ', at most ' + n + ' tiles.';
}

export function planOk(r) {
	return r !== null && tileCount(r) <= TILES_MAX;
}

// ---- the download state: one plain object, owned by offline-maps.js (the shell both maps use) ----

/** The saved maps, the download shown and the counters that order the app's reports. */
export function offlineState() {
	return { files: [], broken: [], job: null, seq: 0, jobN: 0, already: false };
}

/** A report of the download shown now or a newer one; an older download's late report is dropped (R7-W1). A report
 *  without a number (a refusal before any download started) is always current. */
export function jobIsCurrent(st, job) {
	if (!Number.isInteger(job.n))
		return true;
	if (job.n < st.jobN)
		return false;
	st.jobN = job.n;
	return true;
}

const isObj = (o) => !!o && typeof o === 'object' && !Array.isArray(o);

/** One shell message ({k:'offline'} the saved list, {k:'offline_job'} a download's report) into st. Returns what
 *  changed: 'list', 'job', 'already' (a second Download refused while one runs: R7S-4) or null (dropped). */
export function offlineStep(st, o) {
	if (!isObj(o))
		return null;
	let what = null;
	if (o.k === 'offline') {
		if (typeof o.seq === 'number' && o.seq < st.seq) { // an older list that finished late: its job still counts
			if (isObj(o.job) && !running(o.job) && jobIsCurrent(st, o.job)) {
				st.job = o.job; // a download's end (R6S-3)
				what = 'job';
			}
		} else {
			if (typeof o.seq === 'number')
				st.seq = o.seq;
			st.files = listable(o.files);
			st.broken = listable(o.broken);
			if (isObj(o.job) && jobIsCurrent(st, o.job))
				st.job = o.job;
			else if (o.running === true && !running(st.job))
				st.job = { phase: 'index' }; // a download runs that this page did not see start (R3-W1)
			else if (o.running !== true && running(st.job))
				st.job = null;
			what = 'list';
		}
	} else if (o.k === 'offline_job' && isObj(o.job)) {
		if (o.job.error === 'already_running' && running(st.job)) {
			st.already = true; // the running one keeps its bar and Cancel (R7S-4)
			return 'already';
		}
		if (jobIsCurrent(st, o.job)) {
			st.job = o.job;
			what = 'job';
		}
	}
	if (what !== null && st.already && !running(st.job))
		st.already = false; // the download the refusal spoke of has ended (R8-W1)
	return what;
}

/** The main screen's line about the saved maps. */
export function savedCount(st) {
	return st.files.length + st.broken.length;
}
