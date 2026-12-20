// The full-screen map (batray_merge phase 4, WP-P6), pure: the base maps offered (lib/map_base_logic.dart, plus the
// web screen's OpenFreeMap vector default and its saved offline maps), their MapLibre styles, credits and limits,
// the check of a tile address the person types, the recent satellite days, the map's last view, the words of the
// map's hint and sheet (lib/mock_options_logic.dart), the long-press test offset and the live args it sends
// (lib/connect.dart setLiveArgs), the puck's heading and accuracy ring. No browser API: texts go through the `t`
// the shell passes (lang.js tr), numbers and times come in as arguments.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { LANG_EN, trIn } from './i18n-logic.js';
import { mapStyle } from './sky-logic.js';

/** @typedef {(en: string, args?: Record<string, any>) => string} Tr */
/** @type {Tr} */
const EN = (en, a) => trIn(LANG_EN, en, a);

// Imagery and tile sources: checked as lib/map_base_logic.dart's header says (2026-12-09 and 2026-12-19).
export const BASE_LIBERTY = 'liberty'; // web screen default (owner, 2026-12-19): OpenFreeMap's vector street map
export const BASE_OSM = 'osm';
export const BASE_TOPO = 'topo';
export const BASE_SAT = 'sat_recent';
export const BASE_USGS = 'usgs';
export const BASE_CUSTOM = 'custom';
export const BASE_FILE = 'file';
export const BASE_OFFLINE = 'offline'; // the maps saved under the main screen's Offline maps
export const BASE_IDS = Object.freeze([BASE_LIBERTY, BASE_OSM, BASE_TOPO, BASE_SAT, BASE_USGS, BASE_CUSTOM, BASE_FILE, BASE_OFFLINE]);

export const PREF_MAP_BASE = 'map_base';
export const PREF_MAP_CUSTOM_URL = 'map_custom_url';
export const PREF_MAP_CUSTOM_CREDIT = 'map_custom_credit';
export const PREF_MAP_FILE_URI = 'map_file_uri';
export const PREF_MAP_FILE_NAME = 'map_file_name';
export const PREF_MAP_LAST_VIEW = 'map_last_view';

export const USGS_URL = 'https://basemap.nationalmap.gov/arcgis/rest/services/USGSImageryOnly/MapServer/tile/{z}/{y}/{x}';
export const USGS_MAX_ZOOM = 16;
export const USGS_TERMS_URL = 'https://www.usgs.gov/faqs/what-are-terms-uselicensing-map-services-and-data-national-map';
export const OSM_URL = 'https://tile.openstreetmap.org/{z}/{x}/{y}.png';
export const OSM_CREDIT = '\u00A9 OpenStreetMap contributors';
export const OSM_COPYRIGHT_URL = 'https://www.openstreetmap.org/copyright';
export const USGS_CREDIT = 'USDA, USGS The National Map: Orthoimagery';
export const TOPO_URL = 'https://tile.opentopomap.org/{z}/{x}/{y}.png';
export const TOPO_MAX_ZOOM = 17;
export const TOPO_CREDIT = 'Map data: \u00A9 OpenStreetMap contributors, SRTM | Map style: \u00A9 OpenTopoMap (CC-BY-SA)';
export const TOPO_ABOUT_URL = 'https://opentopomap.org/about';
export const SAT_MAX_ZOOM = 12;
export const SAT_LAG_DAYS = 2;
export const SAT_CREDIT = 'NASA GIBS, HLS: USGS/NASA Landsat, contains modified Copernicus Sentinel data';
export const GIBS_DOCS_URL = 'https://nasa-gibs.github.io/gibs-api-docs/';
export const LIBERTY_CREDIT = 'OpenFreeMap \u00A9 OpenMapTiles Data from OpenStreetMap';
export const CREDIT_MAX = 160;
export const CUSTOM_URL_EXAMPLE = 'https://example.com/tiles/{z}/{x}/{y}.png';
const DAY_MS = 86400000;

/** A source the person has a key for: [name, address with a placeholder, credit]. */
export const KEY_PRESETS = Object.freeze([
	['MapTiler Streets', 'https://api.maptiler.com/maps/streets-v2/256/{z}/{x}/{y}.png?key=YOUR_KEY', '\u00A9 MapTiler \u00A9 OpenStreetMap contributors'],
	['MapTiler Satellite', 'https://api.maptiler.com/maps/satellite/256/{z}/{x}/{y}.jpg?key=YOUR_KEY', '\u00A9 MapTiler \u00A9 OpenStreetMap contributors'],
	['Mapbox Satellite Streets', 'https://api.mapbox.com/styles/v1/mapbox/satellite-streets-v12/tiles/256/{z}/{x}/{y}?access_token=YOUR_TOKEN', '\u00A9 Mapbox \u00A9 OpenStreetMap \u00A9 Maxar'],
	['Esri World Imagery', 'https://ibasemaps-api.arcgis.com/arcgis/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}?token=YOUR_KEY', 'Powered by Esri | Esri, Maxar, Earthstar Geographics, and the GIS User Community'],
	['Copernicus Sentinel-2 (10 m)', 'https://sh.dataspace.copernicus.eu/ogc/wmts/YOUR_INSTANCE_ID?REQUEST=GetTile&SERVICE=WMTS&VERSION=1.0.0&TILEMATRIXSET=PopularWebMercator256&LAYER=TRUE-COLOR&MAXCC=20&TILEMATRIX={z}&TILEROW={y}&TILECOL={x}&FORMAT=image/jpeg', 'Contains modified Copernicus Sentinel data'],
]);

/** A preset's placeholder still in the address. @param {string} url */
export const hasKeyPlaceholder = (url) => /YOUR_(KEY|TOKEN|INSTANCE_ID)/.test(String(url));

/** The stored choice; anything else (never set, an old value) is the vector street map. @param {any} v */
export const baseOf = (v) => (typeof v === 'string' && BASE_IDS.includes(v) ? v : BASE_LIBERTY);

/** What to store for a choice: the default is no stored value (Dart's settings know only its own ids). @param {string} id */
export const baseStored = (id) => (id === BASE_LIBERTY ? null : id);

/** @param {string} id @param {Tr} [t] */
export function baseLabel(id, t = EN) {
	switch (id) {
		case BASE_OSM: return t('OpenStreetMap');
		case BASE_TOPO: return t('Topographic map (OpenTopoMap)');
		case BASE_SAT: return t('Recent satellite images (NASA, 30 m)');
		case BASE_USGS: return t('Aerial imagery (USGS, United States only)');
		case BASE_CUSTOM: return t('My own tile source');
		case BASE_FILE: return t('Offline map file');
		case BASE_OFFLINE: return t('Offline maps saved on this phone');
		default: return t('Street map (OpenFreeMap)');
	}
}

/** @param {string} id @param {Tr} [t] */
export function baseNote(id, t = EN) {
	switch (id) {
		case BASE_OSM: return t('Street map from the OpenStreetMap servers (needs a network connection).');
		case BASE_TOPO: return t('Contour lines, terrain and paths from OpenStreetMap and SRTM, up to zoom {z} (needs a network connection).', { z: TOPO_MAX_ZOOM });
		case BASE_SAT: return t('Landsat and Sentinel-2 images of one day, about {d} days old at the newest, worldwide. A pass every few days; clouds and gaps show the street map underneath. Coarse: one pixel is 30 m.', { d: SAT_LAG_DAYS });
		case BASE_USGS: return t('Public domain aerial photos from the U.S. Geological Survey, up to zoom {z}. Outside the United States it shows only low-resolution images.', { z: USGS_MAX_ZOOM });
		case BASE_CUSTOM: return t('A tile address you enter, for a source you have the right to use, for example sharper satellite images with your own MapTiler, Mapbox, Esri or Copernicus key. Its terms and its credit are yours to follow; the address is kept on this phone and never written to the log.');
		case BASE_FILE: return t('An MBTiles or PMTiles file with raster tiles that you made or downloaded. Read on this phone, nothing is downloaded.');
		case BASE_OFFLINE: return t('The map areas downloaded under Offline maps on the main screen. Read on this phone, nothing is downloaded.');
		default: return t('A crisp street map drawn from vector tiles by OpenFreeMap (needs a network connection).');
	}
}

const HOLE = /\{(-?[a-z])\}/g;

/** A typed tile address, checked: null = fine, else why not. Accepts http(s) with {z}, {x} and {y} (or {-y} for a
 *  TMS source), each once, nothing else in braces, no blank, a host name, at most 2048 characters.
 *  @param {any} raw @param {Tr} [t] */
export function customUrlError(raw, t = EN) {
	const s = String(raw ?? '').trim();
	if (s === '')
		return t('Enter the tile address.');
	// as Dart's Uri.tryParse with the holes filled: an http(s) scheme, "//", a host name, no blank
	const m = /^(https?):\/\/([^/?#]*)/i.exec(s.replace(HOLE, '0'));
	const host = m ? m[2].replace(/^.*@/, '').replace(/:\d*$/, '') : '';
	if (!m || host === '' || !/^[A-Za-z0-9.\-_~%[\]:]+$/.test(host) || /\s/.test(s))
		return t('Start with https:// (or http://) and a host name, without spaces.');
	const holes = [...s.matchAll(/\{([^{}]*)\}/g)].map((x) => x[1]);
	for (const h of holes)
		if (!['z', 'x', 'y', '-y'].includes(h))
			return t('Only {z}, {x} and {y} (or {-y}) may be in braces.');
	const count = (k) => holes.filter((h) => h === k).length;
	if (count('z') !== 1 || count('x') !== 1 || count('y') + count('-y') !== 1)
		return t('The address needs {z}, {x} and {y} once each.');
	if (s.length > 2048)
		return t('The address is too long.');
	return null;
}

/** The address for MapLibre and whether rows count from the bottom (TMS), or null when it is refused. @param {any} raw */
export function customTemplate(raw) {
	const s = String(raw ?? '').trim();
	if (customUrlError(s) !== null)
		return null;
	const tms = s.includes('{-y}');
	return { url: tms ? s.replace('{-y}', '{y}') : s, tms };
}

/** A map file's own attribution as one plain line (MBTiles metadata often holds HTML links). @param {any} raw */
export function fileCreditText(raw) {
	const s = String(raw ?? '').replace(/<[^>]*>/g, '').replaceAll('&copy;', '\u00A9').replaceAll('&amp;', '&').replace(/\s+/g, ' ').trim();
	return s.length > CREDIT_MAX ? s.slice(0, CREDIT_MAX - 3) + '...' : s;
}

/** The credit line on the map for a base: the source's own words. @param {string} id
 *  @param {{ customCredit?: string, fileCredit?: string }} [o] @param {Tr} [t] */
export function baseCredit(id, o = {}, t = EN) {
	switch (id) {
		case BASE_TOPO: return TOPO_CREDIT;
		case BASE_SAT: return SAT_CREDIT;
		case BASE_USGS: return USGS_CREDIT;
		case BASE_CUSTOM: {
			const c = String(o.customCredit ?? '').trim();
			return c === '' ? t('Tiles: your own source') : c;
		}
		case BASE_FILE: {
			const c = fileCreditText(o.fileCredit);
			return c === '' ? t('Tiles: your map file') : c;
		}
		case BASE_OFFLINE: return t('Tiles: your map file');
		case BASE_LIBERTY: return LIBERTY_CREDIT;
		default: return OSM_CREDIT;
	}
}

/** The page a credit opens, or null. @param {string} id */
export function creditLink(id) {
	switch (id) {
		case BASE_USGS: return USGS_TERMS_URL;
		case BASE_TOPO: return TOPO_ABOUT_URL;
		case BASE_SAT: return GIBS_DOCS_URL;
		case BASE_OSM: case BASE_LIBERTY: return OSM_COPYRIGHT_URL;
		default: return null;
	}
}

// ---- recent satellite days (UTC, as a day's start in ms)

/** "2026-12-03" of a UTC day. @param {number} dayMs */
export function dayText(dayMs) {
	return new Date(dayMs).toISOString().slice(0, 10);
}

/** One HLS layer's tiles for one UTC day: "L30" (Landsat) or "S30" (Sentinel-2). @param {string} sensor @param {number} dayMs */
export function satUrl(sensor, dayMs) {
	return `https://gibs.earthdata.nasa.gov/wmts/epsg3857/best/HLS_${sensor}_Nadir_BRDF_Adjusted_Reflectance/default/${dayText(dayMs)}/GoogleMapsCompatible_Level12/{z}/{y}/{x}.png`;
}

/** The newest day the imagery is likely to have. @param {number} nowMs */
export function satLatest(nowMs) {
	return Math.floor(nowMs / DAY_MS) * DAY_MS - SAT_LAG_DAYS * DAY_MS;
}

/** A day moved by `step` days, never after `latest`. @param {number} dayMs @param {number} step @param {number} latest */
export function satStep(dayMs, step, latest) {
	const d = Math.floor(dayMs / DAY_MS) * DAY_MS + step * DAY_MS;
	return d > latest ? latest : d;
}

// ---- the map's last view, "lat,lon,zoom" (a position: secret, device-only)

const fix = (v, d) => Number(v).toFixed(d);
/** @param {number} lat @param {number} lon @param {number} zoom */
export const lastViewText = (lat, lon, zoom) => `${fix(lat, 6)},${fix(lon, 6)},${fix(zoom, 1)}`;

/** {lat, lon, zoom} or null for anything that is not a usable view. @param {any} v */
export function lastViewOf(v) {
	if (typeof v !== 'string')
		return null;
	const p = v.split(',');
	if (p.length !== 3)
		return null;
	const n = p.map((e) => (/^[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?$/.test(e.trim()) ? Number(e.trim()) : NaN));
	if (n.some((e) => !Number.isFinite(e)))
		return null;
	const [lat, lon, zoom] = n;
	if (Math.abs(lat) > 90 || Math.abs(lon) > 180 || zoom < 0 || zoom > 22)
		return null;
	return { lat, lon, zoom };
}

// ---- styles

const raster = (tiles, maxzoom, attribution, extra = {}) => ({ type: 'raster', tiles: [tiles], tileSize: 256, maxzoom, attribution, ...extra });
const rasterStyle = (sources) => ({
	version: 8,
	sources,
	layers: Object.keys(sources).map((id) => ({ id, type: 'raster', source: id })),
});

/** The MapLibre style of a base: a style address (OpenFreeMap) or a style object. ctx: the person's own address,
 *  the satellite day, the open map file ({url, minZoom, maxZoom, credit} where Java serves it), the saved maps'
 *  style (offline-logic.js offlineStyle) or null. A base that cannot be drawn yet (no address, no file, no saved
 *  map) is the street map, as Dart's (a file not open is an empty map: no network tiles in its place).
 *  @param {string} id @param {{ customUrl?: string, customCredit?: string, satDay?: number, file?: any, offline?: any }} ctx */
export function baseStyle(id, ctx = {}) {
	switch (id) {
		case BASE_OSM: return rasterStyle({ osm: raster(OSM_URL, 19, OSM_CREDIT) });
		case BASE_TOPO: return rasterStyle({ topo: raster(TOPO_URL, TOPO_MAX_ZOOM, TOPO_CREDIT) });
		case BASE_USGS: return rasterStyle({ usgs: raster(USGS_URL, USGS_MAX_ZOOM, USGS_CREDIT) });
		case BASE_SAT: {
			// one day of both sensors over the street map: no pass or a cloud-free gap shows the streets
			const d = Number.isFinite(ctx.satDay) ? ctx.satDay : 0;
			return rasterStyle({ osm: raster(OSM_URL, 19, OSM_CREDIT), sat_l30: raster(satUrl('L30', d), SAT_MAX_ZOOM, SAT_CREDIT), sat_s30: raster(satUrl('S30', d), SAT_MAX_ZOOM, '') });
		}
		case BASE_CUSTOM: {
			const c = customTemplate(ctx.customUrl);
			if (c === null)
				return baseStyle(BASE_OSM); // not set up yet: the street map, and the sheet says why
			return rasterStyle({ custom: raster(c.url, 22, baseCredit(BASE_CUSTOM, { customCredit: ctx.customCredit }), c.tms ? { scheme: 'tms' } : {}) });
		}
		case BASE_FILE: {
			const f = ctx.file;
			if (!f || typeof f.url !== 'string')
				return { version: 8, sources: {}, layers: [{ id: 'bg', type: 'background', paint: { 'background-color': '#0b1626' } }] };
			return rasterStyle({ file: raster(f.url, Number.isInteger(f.maxZoom) ? f.maxZoom : 22, baseCredit(BASE_FILE, { fileCredit: f.credit }), Number.isInteger(f.minZoom) ? { minzoom: f.minZoom } : {}) });
		}
		case BASE_OFFLINE:
			return ctx.offline && typeof ctx.offline === 'object' ? ctx.offline : mapStyle(BASE_LIBERTY);
		default:
			return mapStyle(BASE_LIBERTY);
	}
}

/** Whether a base is drawn from the network (the style fallback applies: OSM tiles once). @param {string} id */
export const baseNeedsNetwork = (id) => ![BASE_FILE, BASE_OFFLINE].includes(id);

// ---- map file refusals (lib/map_base.dart mapFileRefusalText)

/** @param {any} why @param {Tr} [t] */
export function mapFileRefusalText(why, t = EN) {
	switch (why) {
		case 'notMapFile': return t('Not an MBTiles or PMTiles file.');
		case 'vector': return t('This file holds vector tiles. Only files with image (raster) tiles can be shown.');
		case 'unsupported': return t('This file uses a layout or compression this app does not read.');
		case 'noIndex': return t('This MBTiles file has no tile index, so every tile would read the whole file. Add the index with the tool that made it.');
		default: return t('The file is damaged or incomplete.');
	}
}

// ---- what is sent (lib/mock_options_logic.dart)

/** "Send positions to Android": on unless stored false. @param {any} v */
export const mockSendOf = (v) => (typeof v === 'boolean' ? v : true);

/** @param {any} send @param {string} demo @param {Tr} [t] */
export const accuracyCircleNote = (send, demo, t = EN) => (demo === 'local' || !mockSendOf(send)
	? t('Radius = the accuracy of the position shown here')
	: t('Radius = the accuracy sent to Android'));

/** @param {string} systems @param {any} send @param {string} demo @param {Tr} [t] */
export const systemsNote = (systems, send, demo, t = EN) => (demo === 'local' || !mockSendOf(send)
	? t('Sent by the receiver: {systems}.', { systems })
	: t('Sent by the receiver: {systems}. Apps still get the receiver\'s combined position.', { systems }));

/** The hint over a marker that is not this moment's position (R26-A2, A3). @param {any} send @param {string} demo
 *  @param {boolean} notTaken @param {Tr} [t] */
export const oldPositionHint = (send, demo, notTaken, t = EN) => (demo === 'local' || !mockSendOf(send)
	? t('Last known position: no new position is arriving')
	: notTaken
		? t('This position is not sent: Android did not take it')
		: t('Last known position: no new fix is being sent'));

/** The test-offset banner's text. @param {any} send @param {string} demo @param {Tr} [t] */
export const offsetNotice = (send, demo, t = EN) => (demo === 'local'
	? t('A test offset is set. It does not move a DEMO replay shown here only')
	: mockSendOf(send)
		? t('A test offset moves the position sent to other apps')
		: t('A test offset moves the position shown and recorded here'));

/** The long-press question, or null when a long press sets none (a DEMO replay shown here only: R11-A2).
 *  @param {any} send @param {string} where @param {string} demo @param {Tr} [t] */
export const mapOffsetQuestion = (send, where, demo, t = EN) => (demo === 'local'
	? null
	: mockSendOf(send)
		? t('Every app will get a position {lonM} of the receiver, until you remove the offset. Use this only to check that your map app follows.', { lonM: where })
		: t('The position shown and recorded here will be {where} of the receiver, until you remove the offset. Other apps get no position: Send positions to Android is off.', { where }));

/** "12 m north, 3 m east" (lib/ui_logic.dart offsetText). @param {number} latM @param {number} lonM @param {Tr} [t] */
export function offsetText(latM, lonM, t = EN) {
	const one = (m, pos, neg) => {
		const a = Math.abs(m);
		const d = a >= 1000 ? `${(a / 1000).toFixed(1)} km` : `${a.toFixed(0)} m`;
		return t(m >= 0 ? pos : neg, { d });
	};
	return one(latM, '{d} north', '{d} south') + t(', ') + one(lonM, '{d} east', '{d} west');
}

const OFFSET_KEYS = ['mock_lat_offset_meters', 'mock_lon_offset_meters', 'mock_alt_offset_meters'];
export { OFFSET_KEYS };

/** A test offset is set (lib/ui_logic.dart offsetsActive): any of the three is a non-zero number.
 *  @param {(k: string) => any} get */
export function offsetsActive(get) {
	for (const k of OFFSET_KEYS) {
		const v = dartDouble(get(k));
		if (v !== null && v !== 0)
			return true;
	}
	return false;
}

const METRES_PER_DEG = 111319.49079327357; // lib/const.dart latlonDegtoMetersMultiplier (WGS84 equator, 1 degree)
export { METRES_PER_DEG };

/** The offset a long press at `at` sets from the receiver's antenna `ori` ([lat, lon]): true metres north and east at
 *  the receiver's latitude, as the service applies it (offset_lon_deg). Null for bad input.
 *  @param {[number, number]|null} ori @param {[number, number]} at */
export function pressOffset(ori, at) {
	if (!Array.isArray(ori) || !Array.isArray(at) || ![ori[0], ori[1], at[0], at[1]].every(Number.isFinite))
		return null;
	const latM = (at[0] - ori[0]) * METRES_PER_DEG;
	const lonM = (at[1] - ori[1]) * METRES_PER_DEG * Math.cos(ori[0] * Math.PI / 180);
	return { latM, lonM };
}

/** Dart's double.tryParse of a stored text or a number; null when it is not one. @param {any} v */
export function dartDouble(v) {
	if (typeof v === 'number')
		return Number.isFinite(v) ? v : null;
	if (typeof v !== 'string')
		return null;
	const s = v.trim();
	if (!/^[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?$/.test(s))
		return null;
	return Number(s);
}

// lib/mock_options_logic.dart mockOptArgs + lib/datum_logic.dart datumArgs (the args the service reads)
const HOLD_KMH = [0, 1, 2, 3, 5];
const COURSE_FILTER = [0, 1, 2, 3, 4, 5];
const DATUM_PRESETS = ['etrf2020', 'etrf2014', 'etrf2000', 'osgb36'];
const DATUM_ELLIPSOIDS = ['grs80', 'wgs84', 'airy', 'bessel', 'clarke1866', 'intl1924', 'krassowsky'];

/** Java's String.trim(): only characters up to U+0020. @param {string} s */
export function javaTrim(s) {
	let a = 0, b = s.length;
	while (a < b && s.charCodeAt(a) <= 0x20)
		a++;
	while (b > a && s.charCodeAt(b - 1) <= 0x20)
		b--;
	return s.slice(a, b);
}

/** A stored custom datum Java would take (datum_logic.dart datumCustomOf). @param {any} v */
export function datumCustomOk(v) {
	if (typeof v !== 'string')
		return false;
	const f = v.split(',');
	if (f.length !== 9)
		return false;
	const n = [];
	for (const s of f.slice(0, 7)) {
		const t = javaTrim(s);
		if (!/^[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?$/.test(t) || !Number.isFinite(Number(t)))
			return false;
		n.push(Number(t));
	}
	for (let i = 0; i < 3; i++)
		if (Math.abs(n[i]) > 10000 || Math.abs(n[3 + i]) > 100)
			return false;
	if (Math.abs(n[6]) > 1000)
		return false;
	return ['pv', 'cf'].includes(javaTrim(f[7])) && DATUM_ELLIPSOIDS.includes(javaTrim(f[8]));
}

const numOf = (v) => (typeof v === 'number' ? v : dartDouble(v));

/** The args of setLiveArgs (lib/connect.dart): the mock options and the four offsets. A stored offset that is no
 *  number is 0 (Dart's double.parse threw there and nothing was sent). @param {(k: string) => any} get */
export function liveArgs(get) {
	const h = numOf(get('mock_antenna_height_m'));
	const hold = numOf(get('mock_hold_kmh'));
	const cf = numOf(get('mock_course_filter'));
	let datum = get('mock_datum');
	datum = typeof datum === 'string' && (DATUM_PRESETS.includes(datum) || datum === 'custom') ? datum : 'off';
	const custom = get('mock_datum_custom');
	if (datum === 'custom' && !datumCustomOk(custom))
		datum = 'off';
	const alt = get('mock_alt_ref');
	const st = get('mock_timestamp_use_system_time');
	const off = (k) => dartDouble(get(k) ?? '0.0') ?? 0;
	return {
		mock_send: mockSendOf(get('mock_send')),
		mock_alt_ref: alt === 'msl' || alt === 'geoid_model' ? alt : 'ellipsoidal',
		mock_antenna_height_m: h !== null && h >= 0 && h <= 100 ? h : 0,
		mock_hold_kmh: hold !== null && HOLD_KMH.includes(hold) ? hold : 0,
		mock_compass_bearing: get('mock_compass_bearing') === true,
		mock_timestamp_use_system_time: typeof st === 'boolean' ? st : true,
		mock_datum: datum,
		mock_datum_custom: typeof custom === 'string' ? custom : '',
		mock_course_filter: cf !== null && Number.isInteger(cf) && COURSE_FILTER.includes(cf) ? cf : 0,
		mock_timestamp_offset_secs: off('mock_timestamp_offset_secs'),
		mock_lat_offset_meters: off('mock_lat_offset_meters'),
		mock_lon_offset_meters: off('mock_lon_offset_meters'),
		mock_alt_offset_meters: off('mock_alt_offset_meters'),
	};
}

/** demoSessionOf (lib/connection_reach.dart): "local" / "sent" for a DEMO source, else "". @param {any} source @param {any} demoMock */
export const demoSessionOf = (source, demoMock) => (source !== 'demo' ? '' : (demoMock === true ? 'sent' : 'local'));

// ---- the map's hint (lib/map_screen.dart)

/** @param {{ connected: boolean, marker: boolean, live: boolean, notTaken: boolean, send: any, demo: string }} s @param {Tr} [t] */
export function mapHint(s, t = EN) {
	if (!s.connected)
		return t('Not connected');
	if (!s.marker)
		return t('Waiting for the receiver\'s position');
	if (!s.live)
		return oldPositionHint(s.send, s.demo, s.notTaken, t);
	if (s.demo === 'local')
		return t('DEMO replay shown here only: a test offset does not move it');
	return t('Long press the map to move the position for a test');
}

/** The puck's course: only above 1.5 m/s, as the bearing sent to Android (lib/gnss_view.dart headingOf).
 *  @param {any} course @param {any} speedMs */
export function headingOf(course, speedMs) {
	if (typeof course !== 'number' || !Number.isFinite(course) || typeof speedMs !== 'number' || !Number.isFinite(speedMs) || speedMs <= 1.5)
		return null;
	return ((course % 360) + 360) % 360;
}

/** The accuracy circle: radius in metres (0.5 .. 5000 as Dart's clamp), or null when there is none to draw.
 *  @param {any} acc */
export function accuracyRadius(acc) {
	if (typeof acc !== 'number' || !Number.isFinite(acc) || acc <= 0)
		return null;
	return Math.min(5000, Math.max(0.5, acc));
}

/** A ring of `n` points `r` metres around lat / lon as GeoJSON [lon, lat] pairs (closed). @param {number} lat
 *  @param {number} lon @param {number} r @param {number} [n] */
export function ringOf(lat, lon, r, n = 48) {
	const out = [];
	const dLat = r / METRES_PER_DEG;
	const dLon = r / (METRES_PER_DEG * Math.max(1e-6, Math.cos(lat * Math.PI / 180)));
	for (let i = 0; i <= n; i++) {
		const a = 2 * Math.PI * i / n;
		out.push([lon + dLon * Math.sin(a), lat + dLat * Math.cos(a)]);
	}
	return out;
}

/** The session track as GeoJSON lines: a new line at each gap, a line needs two points. pts: [lat, lon, ms, newSeg][].
 *  @param {any[]} pts */
export function trackLines(pts) {
	const lines = [];
	for (const p of Array.isArray(pts) ? pts : []) {
		if (!Array.isArray(p) || !Number.isFinite(p[0]) || !Number.isFinite(p[1]))
			continue;
		if (p[3] === true || lines.length === 0)
			lines.push([]);
		lines[lines.length - 1].push([p[1], p[0]]);
	}
	return lines.filter((l) => l.length >= 2);
}

/** Layer colours (lib/map_layers.dart layerColors); none is the session track's magenta. */
export const LAYER_COLORS = Object.freeze(['#1565C0', '#2E7D32', '#E65100', '#6A1B9A', '#00838F', '#4E342E', '#283593', '#558B2F', '#AD1457', '#37474F']);
export const TRACK_COLOR = '#C2185B';
export const LAYERS_MAX = 10;
export const LAYER_POINTS_MAX = 20000;

/** The first colour no shown layer has. @param {number[]} used */
export function freeColor(used) {
	for (let i = 0; i < LAYER_COLORS.length; i++)
		if (!used.includes(i))
			return i;
	return used.length % LAYER_COLORS.length;
}

/** A layer's lines and lone points as GeoJSON: lines [lat, lon, lat, lon, ...] runs (lib/track_layers.dart).
 *  @param {any} data */
export function layerGeo(data) {
	const lines = [], dots = [];
	for (const r of data && Array.isArray(data.lines) ? data.lines : []) {
		if (!r || typeof r.length !== 'number')
			continue;
		if (r.length >= 4) {
			const l = [];
			for (let i = 0; i + 1 < r.length; i += 2)
				l.push([r[i + 1], r[i]]);
			lines.push(l);
		} else if (r.length === 2) {
			dots.push([r[1], r[0]]);
		}
	}
	return { lines, dots };
}

/** The extent [[w, s], [e, n]] of GeoJSON pairs, or null. @param {number[][]} pairs */
export function boundsOf(pairs) {
	let w = Infinity, s = Infinity, e = -Infinity, n = -Infinity;
	for (const p of pairs) {
		if (!Array.isArray(p) || !Number.isFinite(p[0]) || !Number.isFinite(p[1]))
			continue;
		w = Math.min(w, p[0]);
		e = Math.max(e, p[0]);
		s = Math.min(s, p[1]);
		n = Math.max(n, p[1]);
	}
	return w === Infinity ? null : [[w, s], [e, n]];
}

/** The sentence for a read layer (lib/map_layers.dart layerInfoText). @param {any} d @param {string} fmt "" for a
 *  recording @param {Tr} [t] */
export function layerInfoText(d, fmt, t = EN) {
	if (!d)
		return t('Reading...');
	const pts = d.thinned ? t('{points} points, {kept} shown (thinned evenly)', { points: d.points, kept: d.kept }) : t('{points} points', { points: d.points });
	const bad = d.skipped > 0 ? t('; {n} damaged parts skipped', { n: d.skipped }) : '';
	return (fmt ? fmt + ', ' : '') + pts + bad;
}

/** Names of the recording files the map can draw (lib/recording_logic.dart recLayerFormat): the location CSV and the
 *  GPX / GeoJSON / KML / NMEA files of a recording; never the raw log or the corrections. @param {any} name */
export function recLayerKind(name) {
	if (typeof name !== 'string')
		return null;
	if (/_rx\.txt$|_rtcm\.bin$/.test(name))
		return null;
	const m = /\.(csv|gpx|geojson|kml|nmea)$/i.exec(name);
	return m ? m[1].toLowerCase() : null;
}

/** The page's copy of the track or the samples (Java `view_track` / `view_samples`): an answer to a request "rows
 *  newer than after_ms" is {gen, first_ms, rows}, gen bumped by Java at every reset or clear. The copy keeps its rows
 *  from first_ms on and adds the newer ones, at most `max`; an answer of another generation replaces the copy when it
 *  was a full read (after_ms -1), else the page asks again from the start (refetch).
 *  @param {{ gen: any, rows: any[] }} have @param {number} after @param {any} ans @param {number} msAt @param {number} max
 *  @returns {{ gen: any, rows: any[], refetch: boolean }} */
export function rowsMerge(have, after, ans, msAt, max) {
	if (!ans || typeof ans !== 'object' || !Array.isArray(ans.rows))
		return { gen: have.gen, rows: have.rows, refetch: false };
	const got = ans.rows.filter((r) => Array.isArray(r) && Number.isFinite(r[msAt]));
	const cap = (rows) => (rows.length > max ? rows.slice(rows.length - max) : rows);
	if (ans.gen !== have.gen) {
		if (after >= 0)
			return { gen: have.gen, rows: have.rows, refetch: true };
		return { gen: ans.gen, rows: cap(got), refetch: false };
	}
	const first = Number.isFinite(ans.first_ms) ? ans.first_ms : -Infinity;
	const keep = have.rows.filter((r) => r[msAt] >= first);
	const newest = keep.length ? keep[keep.length - 1][msAt] : -Infinity;
	return { gen: have.gen, rows: cap(keep.concat(got.filter((r) => r[msAt] > newest))), refetch: false };
}
