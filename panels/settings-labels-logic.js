// What the import confirmation shows for a setting (batray_merge phase 4, WP-P1a; the port of
// lib/settings_labels.dart, R13-A7): the title the person knows it by in Settings and its value as Settings shows it.
// The titles are the English texts the settings pages pass to tr(). Pure: tr is the caller's.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { accLabel, countLabel, secsLabel } from './alarm-logic.js';
import { expFeature } from './experimental-logic.js';
import { altRefLabels, courseFilterLabel, datumLabel } from './mock-options-logic.js';
import {
	DEMO_SOURCE, coordFormatLabels, gateAccLabel, gateAgeLabel, gateFixLabel, giveUpLabel, intervalLabel, lenUnitLabels, lenUnitOf,
	maxFileLabel, minSpeedLabel, spaceLabel, speedLabels, themeLabels, timeRefLabels, FONT_LABELS,
} from './settings-logic.js';
import { NO_SWITCH_SETTINGS } from './settings-tables.js';

/** Setting -> [the part of Settings it is in or '', its title], English texts for tr(). */
export const SETTING_TITLES = {
	source: ['', 'Receiver'],
	target_bdaddr: ['Receiver', 'Bluetooth'],
	reconnect: ['', 'Reconnect if the link drops'],
	reconnect_interval_secs: ['', 'Try again every'],
	reconnect_max_tries: ['', 'Give up'],
	demo_mock: ['', 'Send DEMO positions to other apps'],
	ask_gsv: ['', 'Ask the receiver for satellite data when it sends none'],
	ask_gsv_ublox: ['Receiver families to ask', 'u-blox'],
	ask_gsv_hemisphere: ['Receiver families to ask', 'Hemisphere'],
	ask_gsv_quectel: ['Receiver families to ask', 'Quectel'],
	ask_gsv_unicore: ['Receiver families to ask', 'Unicore'],
	ask_gsv_mtk: ['Receiver families to ask', 'MediaTek (MTK)'],
	ask_gsv_sirf: ['Receiver families to ask', 'SiRF'],
	ask_gsv_garmin: ['Receiver families to ask', 'Garmin'],
	ask_gsv_airoha: ['Receiver families to ask', 'Airoha'],
	ask_gsv_skytraq: ['Receiver families to ask', 'SkyTraq'],
	ask_gsv_casic: ['Receiver families to ask', 'CASIC (Hangzhou Zhongke)'],
	ask_gsv_st: ['Receiver families to ask', 'ST Teseo'],
	secure: ['', 'Secure Bluetooth connection'],
	autostart: ['', 'Connect when the device starts'],
	tcp_host: ['Network', 'Address'],
	tcp_port: ['Network', 'Port'],
	usb_baud: ['USB', 'Baud rate'],
	usb_vendor_id: ['USB', 'USB device'],
	usb_product_id: ['USB', 'USB device'],
	usb_product_name: ['USB', 'USB device'],
	usb_port: ['USB', 'Which port sends the NMEA data?'],
	open_app: ['', 'Open an app after connecting'],
	open_app_label: ['', 'Open an app after connecting'],
	serial_path: ['', 'Serial port'],
	serial_baud: ['Serial port', 'Baud rate'],
	log_bt_rx: ['', 'Save a log of positions and receiver data'],
	rec_interval_s: ['Recording', 'Position every'],
	rec_min_speed_kmh: ['Recording', 'Only when moving faster than'],
	rec_max_file_mb: ['Recording', 'Largest file'],
	rec_space_mb: ['Recording', 'Space for recordings'],
	rec_csv: ['Recording', 'Location CSV'],
	rec_raw: ['Recording', 'Raw receiver data'],
	rec_gpx: ['Recording', 'GPX 1.1'],
	rec_geojson: ['Recording', 'GeoJSON'],
	rec_kml: ['Recording', 'KML 2.2'],
	rec_nmea: ['Recording', 'NMEA sentences'],
	track_speed: ['', 'GPX: include speed and course'],
	track_accuracy: ['', 'GPX: include satellites, DOP and accuracy'],
	rec_gate_acc_cm: ['Record only good positions', 'Accuracy better than'],
	rec_gate_fix: ['Record only good positions', 'Fix type at least'],
	rec_gate_age_s: ['Record only good positions', 'Correction age'],
	ntrip_rec: ['', 'Save corrections data while recording'],
	use_ntrip: ['', 'Use RTK corrections (NTRIP)'],
	disable_ntrip: ['', 'Use RTK corrections (NTRIP)'],
	list_nearest_streams_first: ['Corrections (RTK / NTRIP)', 'Nearest streams first'],
	ntrip_host: ['Corrections (RTK / NTRIP)', 'Caster host'],
	ntrip_port: ['Corrections (RTK / NTRIP)', 'Port'],
	ntrip_user: ['Corrections (RTK / NTRIP)', 'User'],
	ntrip_pass: ['Corrections (RTK / NTRIP)', 'Password'],
	ntrip_mountpoint: ['Corrections (RTK / NTRIP)', 'Stream (mount point)'],
	ntrip_type: ['Corrections (RTK / NTRIP)', 'Source type'],
	ntrip_tls: ['Corrections (RTK / NTRIP)', 'Secure connection (TLS)'],
	ntrip_version: ['Corrections (RTK / NTRIP)', 'NTRIP version'],
	ntrip_gga: ['Corrections (RTK / NTRIP)', 'Send a position to the caster (GGA)'],
	ntrip_gga_src: ['Corrections (RTK / NTRIP)', 'Position sent'],
	ntrip_gga_pos: ['Corrections (RTK / NTRIP)', 'Position to send (lat, lon)'],
	ntrip_gga_every: ['Corrections (RTK / NTRIP)', 'Send every'],
	ntrip_profiles: ['Corrections (RTK / NTRIP)', 'Corrections profile'],
	ntrip_profile_active: ['Corrections (RTK / NTRIP)', 'Profile'],
	ref_lat_lon: ['Corrections (RTK / NTRIP)', 'Reference position (lat, lon)'],
	corr_src: ['', 'Corrections from a USB serial radio'],
	usb_radio_vid: ['Corrections from a USB serial radio', 'USB device'],
	usb_radio_pid: ['Corrections from a USB serial radio', 'USB device'],
	usb_radio_product: ['Corrections from a USB serial radio', 'USB device'],
	usb_radio_baud: ['Corrections from a USB serial radio', 'Baud rate'],
	usb_radio_port: ['Corrections from a USB serial radio', 'Which port sends the NMEA data?'],
	device_cep: ['', 'Receiver accuracy, CEP (m)'],
	mock_timestamp_use_system_time: ['', 'Time from the phone\'s clock'],
	mock_timestamp_offset_secs: ['Test offsets', 'Time offset (seconds)'],
	mock_lat_offset_meters: ['Test offsets', 'Latitude offset (meters)'],
	mock_lon_offset_meters: ['Test offsets', 'Longitude offset (meters)'],
	mock_alt_offset_meters: ['Test offsets', 'Altitude offset (meters)'],
	mock_send: ['', 'Send positions to Android'],
	mock_alt_ref: ['', 'Altitude sent'],
	mock_datum: ['', 'Datum of the position sent'],
	mock_datum_custom: ['Datum of the position sent', 'Custom Helmert parameters'],
	mock_antenna_height_m: ['', 'Antenna or pole height'],
	mock_hold_kmh: ['', 'Hold the position while stopped'],
	mock_compass_bearing: ['', 'Bearing from the phone\'s compass when stopped'],
	mock_course_filter: ['', 'Smooth the course sent'],
	speed_unit: ['', 'Speed unit'],
	app_theme: ['', 'Look'],
	app_font: ['', 'Font'],
	app_lang: ['', 'Language'],
	keep_screen_on: ['', 'Keep the screen on while connected'],
	sky_compass: ['Sky view', 'Turn with the phone\'s compass'],
	map_compass: ['Map', 'Turn with the phone\'s compass'],
	coord_format: ['', 'Coordinate format'],
	len_unit: ['', 'Heights and accuracy in'],
	time_ref: ['', 'Time shown in'],
	nmea_out_server: ['', 'NMEA TCP server'],
	nmea_out_lan: ['NMEA TCP server', 'Allow other devices on the network'],
	nmea_out_port: ['NMEA TCP server', 'Server port'],
	nmea_out_client: ['', 'NMEA TCP client'],
	nmea_out_client_host: ['NMEA TCP client', 'Host'],
	nmea_out_client_port: ['NMEA TCP client', 'Port'],
	nmea_out_s_gga: ['Sentences to send', 'GGA - position, fix quality'],
	nmea_out_s_rmc: ['Sentences to send', 'RMC - position, speed, course, date'],
	nmea_out_s_vtg: ['Sentences to send', 'VTG - speed and course'],
	nmea_out_s_gsa: ['Sentences to send', 'GSA - satellites used, DOP'],
	nmea_out_s_gsv: ['Sentences to send', 'GSV - satellites in view'],
	nmea_out_s_gll: ['Sentences to send', 'GLL - position'],
	nmea_out_s_other: ['Sentences to send', 'Other sentences (GST, ZDA, proprietary ones)'],
	ntrip_srv_on: ['', 'NTRIP server'],
	ntrip_srv_host: ['NTRIP server', 'Caster host'],
	ntrip_srv_port: ['NTRIP server', 'Caster port'],
	ntrip_srv_mount: ['NTRIP server', 'Mountpoint'],
	ntrip_srv_user: ['NTRIP server', 'User'],
	ntrip_srv_pass: ['NTRIP server', 'Password'],
	ntrip_srv_version: ['NTRIP server', 'NTRIP version'],
	ntrip_srv_tls: ['NTRIP server', 'TLS (encrypted connection)'],
	caster_on: ['', 'Local NTRIP caster'],
	caster_port: ['Local NTRIP caster', 'Caster port'],
	caster_lan: ['Local NTRIP caster', 'Allow other devices on the network'],
	caster_mount: ['Local NTRIP caster', 'Mountpoint'],
	udp_out_on: ['', 'NMEA UDP output'],
	udp_out_host: ['NMEA UDP output', 'Host'],
	udp_out_port: ['NMEA UDP output', 'Port'],
	bt_out_on: ['', 'NMEA Bluetooth output'],
	alarm_link: ['Alarms', 'Receiver link lost'],
	alarm_nofix_s: ['Alarms', 'No position sent for'],
	alarm_rtk_lost: ['Alarms', 'RTK fixed lost'],
	alarm_rtk_notfixed_s: ['Alarms', 'Not RTK fixed for'],
	alarm_ntrip_down_s: ['Alarms', 'Corrections stream down for'],
	alarm_corr_age_s: ['Alarms', 'Corrections older than'],
	alarm_acc_cm: ['Alarms', 'Accuracy worse than'],
	alarm_pdop: ['Alarms', 'PDOP above'],
	alarm_sats_min: ['Alarms', 'Satellites used fewer than'],
	alarm_sound: ['Alarms', 'Sound'],
	alarm_vibrate: ['Alarms', 'Vibrate'],
	alarm_notify: ['Alarms', 'Notification'],
	alarm_repeat: ['Alarms', 'Repeat while it lasts'],
	exp_on: ['', 'Experimental features'],
	map_base: ['', 'Base map'],
	map_custom_url: ['My own tile source', 'Tile address'],
	map_custom_credit: ['My own tile source', 'Credit shown on the map (the source\'s required attribution)'],
	stored_points: ['', 'Stored points'],
};

/** Settings no page shows (kept for old receivers and set by the app itself). */
export const SETTINGS_WITHOUT_PAGE = NO_SWITCH_SETTINGS;

/** The English [part, title] of a setting, or null when no page shows it. @param {string} key */
export function settingTitleEn(key) {
	if (Object.prototype.hasOwnProperty.call(SETTING_TITLES, key))
		return SETTING_TITLES[key];
	if (key.startsWith('exp_')) {
		const f = expFeature(key.slice(4));
		if (f)
			return ['Experimental features', f.name];
	}
	return null;
}

/** What the confirmation calls a setting. @param {(en: string, a?: any) => string} tr @param {string} key */
export function settingLabel(tr, key) {
	const t = settingTitleEn(key);
	if (t === null)
		return tr('Setting without a page ({key})', { key });
	return t[0] === '' ? tr(t[1]) : `${tr(t[0])} > ${tr(t[1])}`;
}

const choice = (labels, v) => (Object.prototype.hasOwnProperty.call(labels, String(v)) ? labels[String(v)] : String(v));
const onOff = (tr, on) => (on ? tr('On') : tr('Off'));

const SOURCE_LABELS = (tr) => ({ bt: 'Bluetooth', usb: 'USB', tcp: tr('Network'), serial: tr('Serial port') });
const NTRIP_VERSION_LABELS = (tr) => ({ auto: tr('Automatic (2.0, else 1.0)'), 1: 'NTRIP 1.0', 2: 'NTRIP 2.0' });
const GGA_SOURCE_LABELS = (tr) => ({ receiver: tr('The receiver\'s position'), fixed: tr('A position I type'), phone: tr('The phone\'s position') });
const BASE_LABELS = (tr) => ({
	osm: tr('OpenStreetMap'), topo: tr('Topographic map (OpenTopoMap)'), sat_recent: tr('Recent satellite images (NASA, 30 m)'),
	usgs: tr('Aerial imagery (USGS, United States only)'), custom: tr('My own tile source'), file: tr('Offline map file'),
});
const LANG_NAMES = (tr) => ({ auto: tr('Automatic (phone language)'), en: 'English', ja: '日本語' });

/** A setting's value as its Settings page shows it. get reads this phone's stored values (the length unit).
 *  @param {(en: string, a?: any) => string} tr @param {string} key @param {any} v @param {(k: string) => any} get */
export function settingValueShown(tr, key, v, get) {
	if (v === null || v === undefined)
		return '-';
	if (key === 'disable_ntrip' && typeof v === 'boolean')
		return onOff(tr, !v);
	if (key === 'corr_src')
		return onOff(tr, v === 'usb_radio');
	if (typeof v === 'boolean')
		return onOff(tr, v);
	if (typeof v === 'number' && Number.isInteger(v)) {
		const u = lenUnitOf(get('len_unit'));
		switch (key) {
		case 'reconnect_interval_secs': return tr('{n} seconds', { n: v });
		case 'reconnect_max_tries': return giveUpLabel(tr, v);
		case 'rec_interval_s': return intervalLabel(tr, v);
		case 'rec_min_speed_kmh': return minSpeedLabel(tr, v);
		case 'rec_max_file_mb': return maxFileLabel(tr, v);
		case 'rec_space_mb': return spaceLabel(tr, v);
		case 'rec_gate_acc_cm': return gateAccLabel(tr, v, u);
		case 'rec_gate_age_s': return gateAgeLabel(tr, v);
		case 'alarm_nofix_s': case 'alarm_rtk_notfixed_s': case 'alarm_ntrip_down_s': case 'alarm_corr_age_s': return secsLabel(tr, v);
		case 'alarm_acc_cm': return accLabel(tr, v, u);
		case 'alarm_pdop': case 'alarm_sats_min': return countLabel(tr, v);
		case 'mock_hold_kmh': return v === 0 ? tr('Off') : tr('Below {c} km/h', { c: v });
		case 'mock_course_filter': return courseFilterLabel(tr, v);
		default: return String(v);
		}
	}
	switch (key) {
	case 'source': return v === DEMO_SOURCE ? 'DEMO' : choice(SOURCE_LABELS(tr), v);
	case 'speed_unit': return choice(speedLabels(tr), v);
	case 'app_theme': return choice(themeLabels(tr), v);
	case 'app_font': return choice(FONT_LABELS, v);
	case 'app_lang': return ['auto', 'en', 'ja'].includes(v) ? LANG_NAMES(tr)[v] : String(v);
	case 'coord_format': return choice(coordFormatLabels(tr), v);
	case 'len_unit': return choice(lenUnitLabels(tr), v);
	case 'time_ref': return choice(timeRefLabels(tr), v);
	case 'ntrip_type': return v === 'tcp' ? tr('TCP stream (no login)') : tr('NTRIP caster');
	case 'ntrip_version': return choice(NTRIP_VERSION_LABELS(tr), v);
	case 'ntrip_srv_version': return `NTRIP ${v}.0`;
	case 'ntrip_gga_src': return choice(GGA_SOURCE_LABELS(tr), v);
	case 'ntrip_gga_every': return `${v} s`;
	case 'mock_alt_ref': return choice(altRefLabels(tr), v);
	case 'mock_datum': return datumLabel(tr, String(v));
	case 'rec_gate_fix': return gateFixLabel(tr, String(v));
	case 'map_base': {
		const b = BASE_LABELS(tr);
		return Object.prototype.hasOwnProperty.call(b, String(v)) ? b[String(v)] : b.osm;
	}
	default: return String(v);
	}
}
