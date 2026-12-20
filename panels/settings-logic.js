// Settings (batray_merge phase 4, WP-P1a): the pure rules of the Settings page - the look (lib/app_theme.dart,
// lib/coord_format.dart labels, lib/lang_settings.dart), the receiver's reach (lib/connection_reach.dart), the
// recording options (lib/recording_logic.dart), the USB radio (lib/usb_radio_logic.dart), the number checks
// (lib/utils_ui.dart) and the saved connect args (lib/saved_args.dart). Texts through the caller's tr (passed in),
// keyed by the same English as Dart. Pure: no DOM, clock, IO.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { dartIntParse } from './view-text.js';

const own = (o, k) => Object.prototype.hasOwnProperty.call(o, k);
const str = (v) => (v === null || v === undefined ? '' : String(v));
const trimS = (v) => str(v).trim();

/** Dart's int.tryParse on a stored value: an int stays, a text is parsed, anything else is null. @param {any} v */
export function intOf(v) {
	if (typeof v === 'number')
		return Number.isInteger(v) ? v : null;
	if (typeof v !== 'string')
		return null;
	const n = dartIntParse(v);
	return n === null ? null : Number(n);
}

/** A double as Dart writes it ("$x"): 1.0 is "1.0", 0.05 is "0.05". @param {number} v */
export function dartDouble(v) {
	if (!Number.isFinite(v))
		return Number.isNaN(v) ? 'NaN' : (v > 0 ? 'Infinity' : '-Infinity');
	if (Number.isInteger(v) && Math.abs(v) < 1e21)
		return (Object.is(v, -0) ? '-0' : String(v)) + '.0';
	return String(v);
}

const DART_NUM = /^\s*[+-]?(?:\d+\.?\d*|\.\d+)(?:[eE][+-]?\d+)?\s*$/;
/** Dart's double.tryParse: blanks around, decimal or exponent, NaN / Infinity; else null. @param {any} s */
export function dartDoubleParse(s) {
	if (typeof s !== 'string')
		return null;
	const t = s.trim();
	if (/^[+-]?NaN$/.test(t))
		return NaN;
	if (/^[+-]?Infinity$/.test(t))
		return t.startsWith('-') ? -Infinity : Infinity;
	return DART_NUM.test(s) ? Number(t) : null;
}

/** lib/utils_ui.dart validateDouble. @param {(en: string) => string} tr @param {string} s */
export const validateDouble = (tr, s) => (dartDoubleParse(s) === null ? tr('Numbers with fractions only') : null);

/** lib/utils_ui.dart validateDoublePositive. @param {(en: string) => string} tr @param {string} s */
export function validateDoublePositive(tr, s) {
	const d = dartDoubleParse(s);
	if (d === null)
		return tr('Numbers with fractions only');
	return d <= 0 ? tr('Greater than 0 only') : null;
}

/** The folder of recordings as the person reads it (lib/utils_ui.dart display_dir). */
export const displayDir = (tr, dir) => str(dir).replace('/storage/emulated/0/', tr('Internal storage: '));

// ---- look ----

export const THEME_IDS = ['navy', 'light'];
export const DEFAULT_THEME = 'navy';
export const FONT_IDS = ['b612', 'plex', 'roboto'];
export const DEFAULT_FONT = 'b612';
export const FONT_LABELS = { b612: 'B612', plex: 'IBM Plex Sans', roboto: 'Roboto' };
export const themeLabels = (tr) => ({ navy: tr('Dark navy (default)'), light: tr('Light') });
/** An unknown or missing id is the default (lib/app_theme.dart themeFor). */
export const themeOf = (v) => (THEME_IDS.includes(v) ? v : DEFAULT_THEME);
export const fontOf = (v) => (FONT_IDS.includes(v) ? v : DEFAULT_FONT);

export const SPEED_UNITS = ['auto', 'kmh', 'mph', 'knots'];
export const speedLabels = (tr) => ({ auto: tr('Automatic'), kmh: 'km/h', mph: 'mph', knots: tr('knots') });
export const coordFormatLabels = (tr) => ({
	dd: tr('Degrees (48.11730)'),
	dm: tr('Deg min (48\u00b0 07.038\')'),
	dms: tr('Deg min sec (48\u00b0 07\' 02.3")'),
});
export const lenUnitLabels = (tr) => ({ metric: tr('Metres'), feet: tr('Feet'), ft_in: tr('Feet and inches'), us_ft: tr('US survey feet') });
export const timeRefLabels = (tr) => ({ utc: 'UTC', local: tr('This device\'s time zone') });

/** The stored length unit: anything unknown is metric (coord_format.dart lenUnitOf; the pref values). */
export const lenUnitOf = (v) => (['feet', 'ft_in', 'us_ft'].includes(v) ? v : 'metric');
export const isFeetUnit = (u) => u !== 'metric';
const M_FOOT = 0.3048, M_US_FOOT = 1200 / 3937, M_INCH = 0.0254;
export const lenPerMetre = (u) => (u === 'metric' ? 1 : u === 'us_ft' ? 1 / M_US_FOOT : 1 / M_FOOT);
export const lenSym = (u) => (u === 'metric' ? 'm' : u === 'us_ft' ? 'ftUS' : 'ft');

/** Feet and inches: 5' 3.2" (coord_format.dart feetInchesText). @param {number} metres @param {number} digits */
export function feetInchesText(metres, digits) {
	const d = digits <= 1 ? 0 : Math.min(3, Math.max(0, digits - 1));
	const scale = 10 ** d;
	const total = Math.round(Math.abs(metres) / M_INCH * scale);
	const perFoot = 12 * scale;
	const ft = Math.floor(total / perFoot);
	const inch = (total % perFoot) / scale;
	const sign = metres < 0 && total > 0 ? '-' : '';
	return `${sign}${ft}' ${inch.toFixed(d)}"`;
}

/** A length from metres in unit u, [value, unit] (coord_format.dart lenText). */
export function lenText(metres, u, digits) {
	const unit = u === 'ft_in' ? '' : lenSym(u);
	if (typeof metres !== 'number' || !Number.isFinite(metres))
		return ['-', unit];
	if (u === 'ft_in')
		return [feetInchesText(metres, digits), unit];
	return [(metres * lenPerMetre(u)).toFixed(digits), unit];
}

/** The saved language choice, anything else "auto" (lib/lang_settings.dart langPrefOf). */
export const langPrefOf = (v) => (['auto', 'en', 'ja'].includes(v) ? v : 'auto');

/** The screen stays on only while connected and the person did not turn it off (lib/lang_settings.dart). */
export const screenOnWanted = (connected, p) => !!connected && p !== false;

// ---- the receiver's reach (lib/connection_reach.dart) ----

export const RECONNECT_INTERVALS = [5, 15, 30, 60];
export const DEFAULT_RECONNECT_SECS = 15;
export const GIVE_UP_CHOICES = [0, 3, 10, 30, 100];

const reachInt = (v) => (typeof v === 'number' ? Math.trunc(v) : (intOf(trimS(v)) ?? -1));
export function reconnectSecsOf(v) {
	const n = reachInt(v);
	return RECONNECT_INTERVALS.includes(n) ? n : DEFAULT_RECONNECT_SECS;
}
export function giveUpOf(v) {
	const n = reachInt(v);
	return GIVE_UP_CHOICES.includes(n) ? n : 0;
}
export const reconnectSubtitle = (tr, secs, giveUp) => (giveUp === 0
	? tr('Tries again every {secs} seconds until you disconnect', { secs })
	: tr('Tries again every {secs} seconds, gives up after {giveUp} tries in a row', { secs, giveUp }));
export const giveUpLabel = (tr, n) => (n === 0 ? tr('Never') : tr('After {n} tries', { n }));

export const ASK_GSV_PREF = 'ask_gsv';
export const ASK_GSV_NOTE = 'Once per connection, when positions arrive without a satellite list (GSV sentences), the app sends the documented commands that turn GSV output on for the receiver families ticked below. A receiver may act on its own family\'s command; how it handles the others is not known. The app never sends a save, reset or speed-change command; where a receiver keeps the change by itself, or a command also turns on other sentences, its row says so. Turn this off and the app sends none of them.';
export const ASK_GSV_GROUP_TITLE = 'Receiver families to ask';
const GSV_ONLY = 'Asks for GSV only. Not saved by this command.';
/** R42: one checkbox per receiver family, in gsv_ask.java's FAMILIES order: [id, name, note]. */
export const ASK_GSV_FAMILIES = [
	['ublox', 'u-blox', GSV_ONLY],
	['hemisphere', 'Hemisphere', GSV_ONLY],
	['quectel', 'Quectel', GSV_ONLY],
	['unicore', 'Unicore', GSV_ONLY],
	['mtk', 'MediaTek (MTK)', 'Its one command sets the whole sentence list: it may also turn on other sentences (GLL, VTG, ZDA) and turns off the PMTKCHN sentence. The receiver may keep it while its backup battery lasts. The OpenStreetMap wiki lists MediaTek chips for the Holux M-1000, M-1200, M-241 and M-1000C.'],
	['sirf', 'SiRF', 'Asks for GSV only. A SiRF receiver keeps it after power-off, in battery-backed memory. The OpenStreetMap wiki lists SiRFstar III chips for the Holux GR-213, GPSlim236 and GPSlim240.'],
	['garmin', 'Garmin', 'Asks for GSV only, with the command of Garmin\'s GPS 18x manual. The receiver may keep it after power-off.'],
	['airoha', 'Airoha', 'Asks for GSV only. The receiver may keep it after power-off while its backup battery lasts.'],
	['skytraq', 'SkyTraq', 'Asks for GSV only, with a short binary command. The receiver may keep it while its backup battery lasts.'],
	['casic', 'CASIC (Hangzhou Zhongke)', GSV_ONLY],
	['st', 'ST Teseo', GSV_ONLY],
];
export const askGsvFamilyPref = (id) => `ask_gsv_${id}`;
/** How many families are ticked (on unless false). @param {(k: string) => any} get */
export const askGsvFamiliesOn = (get) => ASK_GSV_FAMILIES.filter(([id]) => get(askGsvFamilyPref(id)) !== false).length;

/** The reach part of the connect args. @param {(k: string) => any} get */
export function reachArgs(get) {
	const app = trimS(get('open_app'));
	const a = {
		reconnect_interval_secs: reconnectSecsOf(get('reconnect_interval_secs')),
		reconnect_max_tries: giveUpOf(get('reconnect_max_tries')),
		[ASK_GSV_PREF]: get(ASK_GSV_PREF) !== false,
	};
	for (const [id] of ASK_GSV_FAMILIES)
		a[askGsvFamilyPref(id)] = get(askGsvFamilyPref(id)) !== false;
	if (app !== '')
		a.open_app = app;
	return a;
}

export const DEMO_SOURCE = 'demo';
/** What the DEMO is called on every screen (lib/ui_logic.dart demoName). */
export function demoName(tr, uri, name) {
	if (trimS(uri) === '')
		return tr('DEMO replay (bundled track)');
	const n = trimS(name);
	return n === '' ? tr('DEMO replay (a file you chose)') : tr('DEMO replay ({n})', { n });
}
export const demoMockWarning = (tr) => tr('Other apps (maps, navigation, Tasker) will get the recorded positions as if they were your real location, until you disconnect. Use this only to test those apps.');

// ---- the chosen receiver (lib/ui_logic.dart / connect.dart) ----

export const SOURCE_IDS = ['bt', 'usb', 'tcp', 'serial'];
export const sourceOf = (v) => (typeof v === 'string' && (SOURCE_IDS.includes(v) || v === DEMO_SOURCE) ? v : 'bt');
export const shortAddr = (a) => (a.length <= 5 ? a : '...' + a.slice(-5));

function tcpOk(host, port) {
	const h = trimS(host);
	if (h === '' || h.includes(' ') || h.includes('/') || (h.includes(':') && !h.includes('::') && h.split(':').length === 2))
		return false;
	const p = intOf(trimS(port));
	return p !== null && p >= 1 && p <= 65535;
}
const serialPathOk = (p) => p.length <= 64 && p.length > 8 && p.startsWith('/dev/tty') && !p.includes('..') && /^[A-Za-z0-9_.-]+$/.test(p.slice(5));

/** What a USB / network / serial / DEMO receiver is called, "" when none is chosen (ui_logic.dart streamName). */
export function streamName(tr, source, get) {
	const s = (k) => trimS(get(k));
	switch (source) {
	case 'usb':
		if (s('usb_device_name') === '' && s('usb_vendor_id') === '')
			return '';
		return s('usb_product_name') !== '' ? s('usb_product_name') : tr('USB receiver');
	case 'tcp':
		return tcpOk(s('tcp_host'), s('tcp_port')) ? `${s('tcp_host')}:${s('tcp_port')}` : '';
	case 'serial':
		return serialPathOk(s('serial_path')) ? s('serial_path') : '';
	case DEMO_SOURCE:
		return demoName(tr, get('demo_uri'), get('demo_name'));
	default:
		return '';
	}
}

/** The Receiver row's line (connect.dart getSelectedBdSummary + receiverChosen): the name, else "None chosen".
 *  bdMap: the paired devices (address -> name). @param {Record<string,string>} bdMap */
export function receiverSummary(tr, get, bdMap) {
	const source = sourceOf(get('source'));
	if (source !== 'bt') {
		const n = streamName(tr, source, get);
		return n === '' ? tr('None chosen') : n;
	}
	const addr = str(get('target_bdaddr'));
	if (addr === '')
		return tr('None chosen');
	let name = bdMap && own(bdMap, addr) ? str(bdMap[addr]) : '';
	if (name === '' && get('ble_scan_addr') === addr)
		name = trimS(get('ble_scan_name'));
	return name === '' ? tr('Receiver {addr} (not paired)', { addr: shortAddr(addr) }) : name;
}

// ---- recording options (lib/recording_logic.dart) ----

export const REC_INTERVALS = [0, 1, 2, 5, 10, 30, 60];
export const REC_MIN_SPEEDS = [0, 2, 5, 10, 20, 50];
export const REC_MAX_FILE_MBS = [0, 10, 50, 100, 500, 1000];
export const REC_SPACE_MBS = [0, 200, 500, 1000, 2000, 5000, 10000];
export const REC_FILE_TYPES = { rec_csv: true, rec_raw: true, rec_gpx: false, rec_geojson: false, rec_kml: false, rec_nmea: false };
export const REC_GATE_ACC_CMS = [0, 2, 5, 10, 50, 100, 200, 500, 1000];
export const REC_GATE_FIXES = ['any', 'dgnss', 'float', 'fixed'];
export const REC_GATE_AGE_SS = [0, 1, 2, 5, 10, 30, 60];

const pick = (v, offered) => {
	const n = intOf(v);
	return n !== null && offered.includes(n) ? n : 0;
};
export const pickOffered = pick;

/** The file switches as sent to the service. @param {(k: string) => any} get */
export function recTypes(get) {
	const o = {};
	for (const k of Object.keys(REC_FILE_TYPES)) {
		const v = get(k);
		o[k] = typeof v === 'boolean' ? v : REC_FILE_TYPES[k];
	}
	return o;
}
export const recAnyType = (t) => Object.values(t).some((v) => v);
export const recNoShareable = (t) => t.rec_csv !== true && t.rec_gpx !== true && t.rec_kml !== true;

export function recGateArgs(get) {
	const f = get('rec_gate_fix');
	return {
		rec_gate_acc_cm: pick(get('rec_gate_acc_cm'), REC_GATE_ACC_CMS),
		rec_gate_fix: typeof f === 'string' && REC_GATE_FIXES.includes(f) ? f : 'any',
		rec_gate_age_s: pick(get('rec_gate_age_s'), REC_GATE_AGE_SS),
	};
}

/** The connect args of the recording options; anything not offered is 0 (off). */
export function recArgs(get) {
	return {
		rec_interval_s: pick(get('rec_interval_s'), REC_INTERVALS),
		rec_min_speed_kmh: pick(get('rec_min_speed_kmh'), REC_MIN_SPEEDS),
		rec_max_file_mb: pick(get('rec_max_file_mb'), REC_MAX_FILE_MBS),
		rec_space_mb: pick(get('rec_space_mb'), REC_SPACE_MBS),
		...recTypes(get),
		track_speed: get('track_speed') !== false,
		track_accuracy: get('track_accuracy') !== false,
		...recGateArgs(get),
	};
}

export const intervalLabel = (tr, s) => (s === 0 ? tr('Every fix') : tr('Every {s} s', { s }));
export const minSpeedLabel = (tr, k) => (k === 0 ? tr('Off') : `${k} km/h`);
export const maxFileLabel = (tr, mb) => (mb === 0 ? tr('No limit') : tr('{mb} MB, then a new file', { mb }));
export const spaceLabel = (tr, mb) => (mb === 0 ? tr('No limit (stops under 200 MB free)') : tr('{MB}, oldest deleted first', { MB: mb >= 1000 ? `${Math.trunc(mb / 1000)} GB` : `${mb} MB` }));

export function gateAccLabel(tr, cm, unit = 'metric') {
	if (cm === 0)
		return tr('Off');
	if (!isFeetUnit(unit))
		return tr('{v} or better', { v: cm < 100 ? `${cm} cm` : `${Math.trunc(cm / 100)} m` });
	const m = cm / 100;
	const [v, sym] = lenText(m, unit, m * lenPerMetre(unit) < 1 ? 2 : 1);
	return tr('{v} or better', { v: sym === '' ? v : `${v} ${sym}` });
}
export function gateFixLabel(tr, f) {
	switch (f) {
	case 'dgnss': return tr('DGNSS, RTK float or RTK fixed');
	case 'float': return tr('RTK float or RTK fixed');
	case 'fixed': return tr('RTK fixed only');
	default: return tr('Any fix');
	}
}
export const gateAgeLabel = (tr, s) => (s === 0 ? tr('Off') : tr('{s} s or newer', { s }));

/** The recording file type's title and line (lib/recording_view.dart RecFileTypes). */
export function recTypeLabel(tr, k) {
	switch (k) {
	case 'rec_csv': return tr('Location CSV');
	case 'rec_raw': return tr('Raw receiver data');
	case 'rec_gpx': return 'GPX 1.1';
	case 'rec_geojson': return 'GeoJSON';
	case 'rec_kml': return 'KML 2.2';
	default: return tr('NMEA sentences');
	}
}
export function recTypeSub(tr, k) {
	switch (k) {
	case 'rec_csv': return tr('Every position with its accuracy; can be shared as GPX or KML later');
	case 'rec_raw': return tr('Every byte from the receiver, as received');
	case 'rec_gpx': return tr('Opens in most map and GIS apps, also while it is being written');
	case 'rec_geojson': return tr('For QGIS and web maps; one line per segment');
	case 'rec_kml': return tr('For Google Earth');
	default: return tr('The receiver\'s own checksum-valid sentences, for replay and NMEA tools');
	}
}
/** The warning under the file types, or null. @param {Record<string, boolean>} types @param {boolean} on */
export function recTypesWarning(tr, types, on) {
	if (!recAnyType(types))
		return on ? tr('Every file type is off in Settings > Recording: nothing would be saved. Switch on at least one.') : tr('Every file type is off: recording would save nothing.');
	if (recNoShareable(types))
		return tr('To share a recording as GPX or KML, switch on Location CSV, GPX or KML.');
	return null;
}

// ---- corrections from a USB serial radio (lib/usb_radio_logic.dart) ----

export const CORR_SRC = 'corr_src';
export const CORR_RADIO = 'usb_radio';
export const RADIO_KEYS = { name: 'usb_radio_name', vid: 'usb_radio_vid', pid: 'usb_radio_pid', baud: 'usb_radio_baud', port: 'usb_radio_port', product: 'usb_radio_product' };
export const DEFAULT_RADIO_BAUD = 9600;
/** Java usb_in.BAUDS (lib/ui_logic.dart usbBauds). */
export const USB_BAUDS = [4800, 9600, 19200, 38400, 57600, 115200, 230400, 460800, 921600];

export function radioChosen(get) {
	return trimS(get(CORR_SRC)) === CORR_RADIO && (trimS(get(RADIO_KEYS.name)) !== '' || trimS(get(RADIO_KEYS.vid)) !== '');
}

/** The corrections-source part of the connect args: nothing unless the radio is chosen. */
export function corrArgs(get) {
	if (trimS(get(CORR_SRC)) !== CORR_RADIO)
		return {};
	const s = (k) => trimS(get(k));
	return {
		[CORR_SRC]: CORR_RADIO,
		[RADIO_KEYS.name]: s(RADIO_KEYS.name),
		[RADIO_KEYS.vid]: s(RADIO_KEYS.vid),
		[RADIO_KEYS.pid]: s(RADIO_KEYS.pid),
		[RADIO_KEYS.baud]: s(RADIO_KEYS.baud) === '' ? String(DEFAULT_RADIO_BAUD) : s(RADIO_KEYS.baud),
		[RADIO_KEYS.port]: s(RADIO_KEYS.port) === '' ? '0' : s(RADIO_KEYS.port),
	};
}

/** What the settings call the chosen radio ("" = none chosen). */
export function radioLabel(tr, get) {
	if (trimS(get(RADIO_KEYS.name)) === '' && trimS(get(RADIO_KEYS.vid)) === '')
		return '';
	const p = trimS(get(RADIO_KEYS.product));
	return p !== '' ? p : tr('USB radio');
}

const CHIP_NAMES = { cdc: 'standard CDC', ftdi: 'FTDI', cp210x: 'Silicon Labs CP210x', pl2303: 'Prolific PL2303', ch34x: 'WCH CH340/CH341' };
/** The picker's line under a USB device (lib/connection_reach.dart usbDeviceSubtitle). */
export function usbDeviceSubtitle(tr, d) {
	const chip = d.chip !== undefined && d.chip !== null ? String(d.chip) : (d.cdc === true ? 'cdc' : 'generic');
	const ports = Number.isInteger(d.ports) ? d.ports : 1;
	const name = own(CHIP_NAMES, chip) ? CHIP_NAMES[chip] : null;
	if (name === null)
		return ports === 0 ? tr('Not a USB serial device Bluetooth GNSS can drive') : tr('USB serial, may not work: not a standard CDC device or a known chip');
	return tr('USB serial ({name}){ports}', { name, ports: ports > 1 ? tr(', {n} ports', { n: ports }) : '' });
}

// ---- the saved connect args (lib/saved_args.dart settingsConnectArgs) ----

/** The connect args that come from Settings alone (the parts this page owns); other pages add theirs (NTRIP profile,
 *  outputs) as parts. radioAllowed: the experimental usb_radio switch. @param {(k: string) => any} get
 *  @param {string} logDir @param {boolean} radioAllowed */
export function settingsConnectArgsCore(get, logDir, radioAllowed) {
	const corr = radioAllowed ? corrArgs(get) : {};
	const or = (k, d) => {
		const v = get(k);
		return v === null || v === undefined ? d : v;
	};
	const a = {
		...reachArgs(get),
		...recArgs(get),
		ntrip_rec: get('ntrip_rec') === true,
		secure: or('secure', true),
		device_cep: or('device_cep', '5.0'),
		reconnect: or('reconnect', false),
		log_bt_rx_log_uri: get('log_bt_rx') === true ? logDir : '',
		disable_ntrip: or('disable_ntrip', false),
		...(Object.keys(corr).length === 0 ? { [CORR_SRC]: 'ntrip' } : corr),
		autostart: or('autostart', false),
		demo_mock: get('demo_mock') === true,
	};
	delete a.open_app;
	return a;
}
