// What the import confirmation shows for a setting (R13-A7; the port of lib/settings_labels.dart): the title the
// person knows it by in Settings and its value as Settings shows it, not the stored key and value. The titles are the
// English texts the settings pages pass to tr(), so the translations are theirs. Pure: `t` is the shell's tr.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { NO_SWITCH_SETTINGS } from './settings-tables.js';
import { EXP_FEATURES } from './settings-push-logic.js';
import { datumLabel } from './datum-logic.js';

/** Setting -> [the part of Settings it is in or "", the title], both English texts for tr(). */
export const SETTING_TITLES = {
	// connection
	source: ["", "Receiver"],
	target_bdaddr: ["Receiver", "Bluetooth"],
	reconnect: ["", "Reconnect if the link drops"],
	reconnect_interval_secs: ["", "Try again every"],
	reconnect_max_tries: ["", "Give up"],
	demo_mock: ["", "Send DEMO positions to other apps"],
	ask_gsv: ["", "Ask the receiver for satellite data when it sends none"],
	ask_gsv_ublox: ["Receiver families to ask", "u-blox"],
	ask_gsv_hemisphere: ["Receiver families to ask", "Hemisphere"],
	ask_gsv_quectel: ["Receiver families to ask", "Quectel"],
	ask_gsv_unicore: ["Receiver families to ask", "Unicore"],
	ask_gsv_mtk: ["Receiver families to ask", "MediaTek (MTK)"],
	ask_gsv_sirf: ["Receiver families to ask", "SiRF"],
	ask_gsv_garmin: ["Receiver families to ask", "Garmin"],
	ask_gsv_airoha: ["Receiver families to ask", "Airoha"],
	ask_gsv_skytraq: ["Receiver families to ask", "SkyTraq"],
	ask_gsv_casic: ["Receiver families to ask", "CASIC (Hangzhou Zhongke)"],
	ask_gsv_st: ["Receiver families to ask", "ST Teseo"],
	secure: ["", "Secure Bluetooth connection"],
	autostart: ["", "Connect when the device starts"],
	tcp_host: ["Network", "Address"],
	tcp_port: ["Network", "Port"],
	usb_baud: ["USB", "Baud rate"],
	usb_vendor_id: ["USB", "USB device"],
	usb_product_id: ["USB", "USB device"],
	usb_product_name: ["USB", "USB device"],
	usb_port: ["USB", "Which port sends the NMEA data?"],
	open_app: ["", "Open an app after connecting"],
	open_app_label: ["", "Open an app after connecting"],
	serial_path: ["", "Serial port"],
	serial_baud: ["Serial port", "Baud rate"],
	// recording
	log_bt_rx: ["", "Save a log of positions and receiver data"],
	rec_interval_s: ["Recording", "Position every"],
	rec_min_speed_kmh: ["Recording", "Only when moving faster than"],
	rec_max_file_mb: ["Recording", "Largest file"],
	rec_space_mb: ["Recording", "Space for recordings"],
	rec_csv: ["Recording", "Location CSV"],
	rec_raw: ["Recording", "Raw receiver data"],
	rec_gpx: ["Recording", "GPX 1.1"],
	rec_geojson: ["Recording", "GeoJSON"],
	rec_kml: ["Recording", "KML 2.2"],
	rec_nmea: ["Recording", "NMEA sentences"],
	track_speed: ["", "GPX: include speed and course"],
	track_accuracy: ["", "GPX: include satellites, DOP and accuracy"],
	rec_gate_acc_cm: ["Record only good positions", "Accuracy better than"],
	rec_gate_fix: ["Record only good positions", "Fix type at least"],
	rec_gate_age_s: ["Record only good positions", "Correction age"],
	ntrip_rec: ["", "Save corrections data while recording"],
	// corrections
	use_ntrip: ["", "Use RTK corrections (NTRIP)"],
	disable_ntrip: ["", "Use RTK corrections (NTRIP)"], // the same switch as the service reads it: shown inverted
	list_nearest_streams_first: ["Corrections (RTK / NTRIP)", "Nearest streams first"],
	ntrip_host: ["Corrections (RTK / NTRIP)", "Caster host"],
	ntrip_port: ["Corrections (RTK / NTRIP)", "Port"],
	ntrip_user: ["Corrections (RTK / NTRIP)", "User"],
	ntrip_pass: ["Corrections (RTK / NTRIP)", "Password"],
	ntrip_mountpoint: ["Corrections (RTK / NTRIP)", "Stream (mount point)"],
	ntrip_type: ["Corrections (RTK / NTRIP)", "Source type"],
	ntrip_tls: ["Corrections (RTK / NTRIP)", "Secure connection (TLS)"],
	ntrip_version: ["Corrections (RTK / NTRIP)", "NTRIP version"],
	ntrip_gga: ["Corrections (RTK / NTRIP)", "Send a position to the caster (GGA)"],
	ntrip_gga_src: ["Corrections (RTK / NTRIP)", "Position sent"],
	ntrip_gga_pos: ["Corrections (RTK / NTRIP)", "Position to send (lat, lon)"],
	ntrip_gga_every: ["Corrections (RTK / NTRIP)", "Send every"],
	ntrip_profiles: ["Corrections (RTK / NTRIP)", "Corrections profile"],
	ntrip_profile_active: ["Corrections (RTK / NTRIP)", "Profile"],
	ref_lat_lon: ["Corrections (RTK / NTRIP)", "Reference position (lat, lon)"],
	corr_src: ["", "Corrections from a USB serial radio"],
	usb_radio_vid: ["Corrections from a USB serial radio", "USB device"],
	usb_radio_pid: ["Corrections from a USB serial radio", "USB device"],
	usb_radio_product: ["Corrections from a USB serial radio", "USB device"],
	usb_radio_baud: ["Corrections from a USB serial radio", "Baud rate"],
	usb_radio_port: ["Corrections from a USB serial radio", "Which port sends the NMEA data?"],
	// sent to Android
	device_cep: ["", "Receiver accuracy, CEP (m)"],
	mock_timestamp_use_system_time: ["", "Time from the phone's clock"],
	mock_timestamp_offset_secs: ["Test offsets", "Time offset (seconds)"],
	mock_lat_offset_meters: ["Test offsets", "Latitude offset (meters)"],
	mock_lon_offset_meters: ["Test offsets", "Longitude offset (meters)"],
	mock_alt_offset_meters: ["Test offsets", "Altitude offset (meters)"],
	mock_send: ["", "Send positions to Android"],
	mock_alt_ref: ["", "Altitude sent"],
	mock_datum: ["", "Datum of the position sent"],
	mock_datum_custom: ["Datum of the position sent", "Custom Helmert parameters"],
	mock_antenna_height_m: ["", "Antenna or pole height"],
	mock_hold_kmh: ["", "Hold the position while stopped"],
	mock_compass_bearing: ["", "Bearing from the phone's compass when stopped"],
	mock_course_filter: ["", "Smooth the course sent"],
	// look
	speed_unit: ["", "Speed unit"],
	app_theme: ["", "Look"],
	app_font: ["", "Font"],
	app_lang: ["", "Language"],
	keep_screen_on: ["", "Keep the screen on while connected"],
	sky_compass: ["Sky view", "Turn with the phone's compass"],
	map_compass: ["Map", "Turn with the phone's compass"],
	coord_format: ["", "Coordinate format"],
	len_unit: ["", "Heights and accuracy in"],
	time_ref: ["", "Time shown in"],
	// output to other apps
	nmea_out_server: ["", "NMEA TCP server"],
	nmea_out_lan: ["NMEA TCP server", "Allow other devices on the network"],
	nmea_out_port: ["NMEA TCP server", "Server port"],
	nmea_out_client: ["", "NMEA TCP client"],
	nmea_out_client_host: ["NMEA TCP client", "Host"],
	nmea_out_client_port: ["NMEA TCP client", "Port"],
	nmea_out_s_gga: ["Sentences to send", "GGA - position, fix quality"],
	nmea_out_s_rmc: ["Sentences to send", "RMC - position, speed, course, date"],
	nmea_out_s_vtg: ["Sentences to send", "VTG - speed and course"],
	nmea_out_s_gsa: ["Sentences to send", "GSA - satellites used, DOP"],
	nmea_out_s_gsv: ["Sentences to send", "GSV - satellites in view"],
	nmea_out_s_gll: ["Sentences to send", "GLL - position"],
	nmea_out_s_other: ["Sentences to send", "Other sentences (GST, ZDA, proprietary ones)"],
	ntrip_srv_on: ["", "NTRIP server"],
	ntrip_srv_host: ["NTRIP server", "Caster host"],
	ntrip_srv_port: ["NTRIP server", "Caster port"],
	ntrip_srv_mount: ["NTRIP server", "Mountpoint"],
	ntrip_srv_user: ["NTRIP server", "User"],
	ntrip_srv_pass: ["NTRIP server", "Password"],
	ntrip_srv_version: ["NTRIP server", "NTRIP version"],
	ntrip_srv_tls: ["NTRIP server", "TLS (encrypted connection)"],
	caster_on: ["", "Local NTRIP caster"],
	caster_port: ["Local NTRIP caster", "Caster port"],
	caster_lan: ["Local NTRIP caster", "Allow other devices on the network"],
	caster_mount: ["Local NTRIP caster", "Mountpoint"],
	udp_out_on: ["", "NMEA UDP output"],
	udp_out_host: ["NMEA UDP output", "Host"],
	udp_out_port: ["NMEA UDP output", "Port"],
	bt_out_on: ["", "NMEA Bluetooth output"],
	// alarms
	alarm_link: ["Alarms", "Receiver link lost"],
	alarm_nofix_s: ["Alarms", "No position sent for"],
	alarm_rtk_lost: ["Alarms", "RTK fixed lost"],
	alarm_rtk_notfixed_s: ["Alarms", "Not RTK fixed for"],
	alarm_ntrip_down_s: ["Alarms", "Corrections stream down for"],
	alarm_corr_age_s: ["Alarms", "Corrections older than"],
	alarm_acc_cm: ["Alarms", "Accuracy worse than"],
	alarm_pdop: ["Alarms", "PDOP above"],
	alarm_sats_min: ["Alarms", "Satellites used fewer than"],
	alarm_sound: ["Alarms", "Sound"],
	alarm_vibrate: ["Alarms", "Vibrate"],
	alarm_notify: ["Alarms", "Notification"],
	alarm_repeat: ["Alarms", "Repeat while it lasts"],
	exp_on: ["", "Experimental features"],
	// map
	map_base: ["", "Base map"],
	map_custom_url: ["My own tile source", "Tile address"],
	map_custom_credit: ["My own tile source", "Credit shown on the map (the source's required attribution)"],
	stored_points: ["", "Stored points"],
};

/** Settings no page shows (kept for old receivers and set by the app itself). */
export const SETTINGS_WITHOUT_PAGE = NO_SWITCH_SETTINGS;

const own = (o, k) => Object.prototype.hasOwnProperty.call(o, k);

/** The English [part, title] of a setting, or null when no page shows it. @param {string} key */
export function settingTitleEn(key) {
	if (own(SETTING_TITLES, key))
		return SETTING_TITLES[key];
	if (key.startsWith('exp_')) {
		const f = EXP_FEATURES.find(([id]) => id === key.slice(4));
		if (f)
			return ['Experimental features', f[1]];
	}
	return null;
}

/** What the confirmation calls a setting, in the app's language. */
export function settingLabel(key, t) {
	const x = settingTitleEn(key);
	if (!x)
		return t('Setting without a page ({key})', { key });
	return x[0] ? `${t(x[0])} > ${t(x[1])}` : t(x[1]);
}

const onOff = (on, t) => (on ? t('On') : t('Off'));
const choice = (labels, v) => (own(labels, String(v)) ? labels[String(v)] : String(v));

const M_PER_FT = 0.3048;
const M_PER_US_FT = 1200 / 3937;
const M_PER_IN = 0.0254;
const LEN_UNITS = ['metric', 'feet', 'ft_in', 'us_ft'];
const lenUnitOf = (v) => (LEN_UNITS.includes(v) ? v : 'metric');
const lenPerMetre = (u) => (u === 'metric' ? 1 : (u === 'us_ft' ? 1 / M_PER_US_FT : 1 / M_PER_FT));
const lenSym = (u) => (u === 'metric' ? 'm' : (u === 'us_ft' ? 'ftUS' : 'ft'));

/** Feet and inches as lib/coord_format.dart feetInchesText. */
export function feetInchesText(metres, digits) {
	const d = digits <= 1 ? 0 : Math.min(Math.max(digits - 1, 0), 3);
	const scale = 10 ** d;
	const total = Math.round(Math.abs(metres) / M_PER_IN * scale);
	const perFoot = 12 * scale;
	const ft = Math.trunc(total / perFoot);
	const inch = (total % perFoot) / scale;
	const sign = metres < 0 && total > 0 ? '-' : '';
	return `${sign}${ft}' ${inch.toFixed(d)}"`;
}

/** lib/alarm_logic.dart accLabel. */
export function accLabel(cm, u, t) {
	if (cm === 0)
		return t('Off');
	if (u === 'ft_in')
		return feetInchesText(cm / 100, 2);
	if (u !== 'metric') {
		const ft = cm / 100 * lenPerMetre(u);
		return `${ft < 1 ? ft.toFixed(2) : ft.toFixed(1)} ${lenSym(u)}`;
	}
	return cm < 100 ? `${cm} cm` : `${cm / 100} m`;
}

/** lib/recording_logic.dart gateAccLabel. */
export function gateAccLabel(cm, u, t) {
	if (cm === 0)
		return t('Off');
	if (u === 'metric')
		return t('{v} or better', { v: cm < 100 ? `${cm} cm` : `${Math.trunc(cm / 100)} m` });
	const m = cm / 100;
	const digits = m * lenPerMetre(u) < 1 ? 2 : 1;
	const v = u === 'ft_in' ? feetInchesText(m, digits) : `${(m * lenPerMetre(u)).toFixed(digits)} ${lenSym(u)}`;
	return t('{v} or better', { v });
}

/** lib/recording_logic.dart gateFixLabel. */
export function gateFixLabel(f, t) {
	if (f === 'dgnss')
		return t('DGNSS, RTK float or RTK fixed');
	if (f === 'float')
		return t('RTK float or RTK fixed');
	if (f === 'fixed')
		return t('RTK fixed only');
	return t('Any fix');
}

/** lib/map_base_logic.dart baseLabel. */
export function baseLabel(id, t) {
	const l = { topo: 'Topographic map (OpenTopoMap)', sat_recent: 'Recent satellite images (NASA, 30 m)', usgs: 'Aerial imagery (USGS, United States only)', custom: 'My own tile source', file: 'Offline map file' };
	return t(own(l, id) ? l[id] : 'OpenStreetMap');
}

const secsLabel = (s, t) => (s === 0 ? t('Off') : (s >= 60 && s % 60 === 0 ? `${s / 60} min` : `${s} s`));

function intShown(key, v, get, t) {
	const u = lenUnitOf(get('len_unit'));
	switch (key) {
	case 'reconnect_interval_secs':
		return t('{n} seconds', { n: v });
	case 'reconnect_max_tries':
		return v === 0 ? t('Never') : t('After {n} tries', { n: v });
	case 'rec_interval_s':
		return v === 0 ? t('Every fix') : t('Every {s} s', { s: v });
	case 'rec_min_speed_kmh':
		return v === 0 ? t('Off') : `${v} km/h`;
	case 'rec_max_file_mb':
		return v === 0 ? t('No limit') : t('{mb} MB, then a new file', { mb: v });
	case 'rec_space_mb':
		return v === 0 ? t('No limit (stops under 200 MB free)') : t('{MB}, oldest deleted first', { MB: v >= 1000 ? `${Math.trunc(v / 1000)} GB` : `${v} MB` });
	case 'rec_gate_acc_cm':
		return gateAccLabel(v, u, t);
	case 'rec_gate_age_s':
		return v === 0 ? t('Off') : t('{s} s or newer', { s: v });
	case 'alarm_nofix_s':
	case 'alarm_rtk_notfixed_s':
	case 'alarm_ntrip_down_s':
	case 'alarm_corr_age_s':
		return secsLabel(v, t);
	case 'alarm_acc_cm':
		return accLabel(v, u, t);
	case 'alarm_pdop':
	case 'alarm_sats_min':
		return v === 0 ? t('Off') : String(v);
	case 'mock_hold_kmh':
		return v === 0 ? t('Off') : t('Below {c} km/h', { c: v });
	case 'mock_course_filter':
		return v === 0 ? t('Off') : t('Level {n}', { n: v });
	default:
		return String(v);
	}
}

/** A setting's value as its Settings page shows it. `get` reads this phone's stored values (the length unit);
 *  `langText(id)` names a language choice. A value no page words is shown as stored. */
export function settingValueShown(key, v, get, t, langText) {
	if (v === null || v === undefined)
		return '-';
	if (key === 'disable_ntrip' && typeof v === 'boolean')
		return onOff(!v, t);
	if (key === 'corr_src')
		return onOff(v === 'usb_radio', t);
	if (typeof v === 'boolean')
		return onOff(v, t);
	if (Number.isInteger(v))
		return intShown(key, v, get, t);
	switch (key) {
	case 'source':
		return v === 'demo' ? 'DEMO' : choice({ bt: 'Bluetooth', usb: 'USB', tcp: t('Network'), serial: t('Serial port') }, v);
	case 'speed_unit':
		return choice({ auto: t('Automatic'), kmh: 'km/h', mph: 'mph', knots: t('knots') }, v);
	case 'app_theme':
		return choice({ navy: t('Dark navy (default)'), light: t('Light') }, v);
	case 'app_font':
		return choice({ b612: 'B612', plex: 'IBM Plex Sans', roboto: 'Roboto' }, v);
	case 'app_lang':
		return ['auto', 'en', 'ja'].includes(v) ? langText(v) : String(v);
	case 'coord_format':
		return choice({ dd: t('Degrees (48.11730)'), dm: t("Deg min (48\u00b0 07.038')"), dms: t("Deg min sec (48\u00b0 07' 02.3\")") }, v);
	case 'len_unit':
		return choice({ metric: t('Metres'), feet: t('Feet'), ft_in: t('Feet and inches'), us_ft: t('US survey feet') }, v);
	case 'time_ref':
		return choice({ utc: 'UTC', local: t("This device's time zone") }, v);
	case 'ntrip_type':
		return v === 'tcp' ? t('TCP stream (no login)') : t('NTRIP caster');
	case 'ntrip_version':
		return choice({ auto: t('Automatic (2.0, else 1.0)'), 1: 'NTRIP 1.0', 2: 'NTRIP 2.0' }, v);
	case 'ntrip_srv_version':
		return `NTRIP ${v}.0`;
	case 'ntrip_gga_src':
		return choice({ receiver: t("The receiver's position"), fixed: t('A position I type'), phone: t("The phone's position") }, v);
	case 'ntrip_gga_every':
		return `${v} s`;
	case 'mock_alt_ref':
		return choice({ ellipsoidal: t('Ellipsoidal (WGS84)'), msl: t('Mean sea level, as the receiver reports'), geoid_model: t('Height from an imported geoid model') }, v);
	case 'mock_datum':
		return datumLabel(String(v), t);
	case 'rec_gate_fix':
		return gateFixLabel(String(v), t);
	case 'map_base':
		return baseLabel(String(v), t);
	default:
		return String(v);
	}
}
