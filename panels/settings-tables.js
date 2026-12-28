// The app's setting tables: the source (phase 8 deleted the Dart screen and test/web_tables_test.dart, which
// generated this file from lib/main.dart appDefaults, lib/settings_file.dart and lib/app_log.dart secretSettings).
// A new setting joins these tables by hand; res/xml/app_restrictions.xml lists SETTING_SPECS for device managers.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
export const APP_DEFAULTS = {
	"alarm_acc_cm": 0,
	"alarm_corr_age_s": 0,
	"alarm_link": false,
	"alarm_nofix_s": 0,
	"alarm_notify": true,
	"alarm_ntrip_down_s": 0,
	"alarm_pdop": 0,
	"alarm_repeat": false,
	"alarm_rtk_lost": false,
	"alarm_rtk_notfixed_s": 0,
	"alarm_sats_min": 0,
	"alarm_sound": true,
	"alarm_vibrate": true,
	"app_font": "roboto",
	"app_lang": "auto",
	"app_theme": "navy",
	"ask_gsv": true,
	"ask_gsv_airoha": true,
	"ask_gsv_casic": true,
	"ask_gsv_garmin": true,
	"ask_gsv_hemisphere": true,
	"ask_gsv_mtk": true,
	"ask_gsv_quectel": true,
	"ask_gsv_sirf": true,
	"ask_gsv_skytraq": true,
	"ask_gsv_st": true,
	"ask_gsv_ublox": true,
	"ask_gsv_unicore": true,
	"auto_offer_done": false,
	"autostart": false,
	"ble_gap_scan_mode": false,
	"ble_qstarz_mode": false,
	"ble_uart_mode": false,
	"bt_out_on": false,
	"caster_lan": false,
	"caster_mount": "BTGNSS",
	"caster_on": false,
	"caster_port": "2101",
	"check_settings_location": false,
	"coord_format": "dd",
	"demo_mock": false,
	"device_cep": "5.0",
	"disable_ntrip": false,
	"keep_screen_on": true,
	"len_unit": "metric",
	"list_nearest_streams_first": true,
	"log_bt_rx": false,
	"map_compass": false,
	"mock_alt_offset_meters": "0.0",
	"mock_alt_ref": "ellipsoidal",
	"mock_antenna_height_m": "0.0",
	"mock_compass_bearing": false,
	"mock_course_filter": 0,
	"mock_datum": "off",
	"mock_datum_custom": "",
	"mock_hold_kmh": 0,
	"mock_lat_offset_meters": "0.0",
	"mock_lon_offset_meters": "0.0",
	"mock_send": true,
	"mock_timestamp_offset_secs": "0.0",
	"mock_timestamp_use_system_time": true,
	"nmea_out_client": false,
	"nmea_out_client_port": "10110",
	"nmea_out_lan": false,
	"nmea_out_port": "10110",
	"nmea_out_s_gga": true,
	"nmea_out_s_gll": true,
	"nmea_out_s_gsa": true,
	"nmea_out_s_gsv": true,
	"nmea_out_s_other": true,
	"nmea_out_s_rmc": true,
	"nmea_out_s_vtg": true,
	"nmea_out_server": false,
	"ntrip_host": "igs-ip.net",
	"ntrip_port": "2101",
	"ntrip_rec": false,
	"ntrip_srv_on": false,
	"ntrip_srv_port": "2101",
	"ntrip_srv_tls": false,
	"ntrip_srv_version": "2",
	"raw_keep": true,
	"rec_csv": true,
	"rec_gate_acc_cm": 0,
	"rec_gate_age_s": 0,
	"rec_gate_fix": "any",
	"rec_geojson": false,
	"rec_gpx": false,
	"rec_interval_s": 0,
	"rec_kml": false,
	"rec_max_file_mb": 0,
	"rec_min_speed_kmh": 0,
	"rec_nmea": false,
	"rec_raw": true,
	"rec_space_mb": 0,
	"reconnect": false,
	"reconnect_interval_secs": 15,
	"reconnect_max_tries": 0,
	"secure": true,
	"sky_compass": false,
	"speed_unit": "auto",
	"time_ref": "utc",
	"track_accuracy": true,
	"track_speed": true,
	"udp_out_host": "127.0.0.1",
	"udp_out_on": false,
	"udp_out_port": "10110"
};
export const SETTING_SPECS = {
	"alarm_acc_cm": {
		"kind": "intChoice",
		"choices": [
			0,
			2,
			5,
			10,
			30,
			50,
			100,
			200,
			500,
			1000
		]
	},
	"alarm_corr_age_s": {
		"kind": "intChoice",
		"choices": [
			0,
			5,
			10,
			30,
			60
		]
	},
	"alarm_link": {
		"kind": "boolean"
	},
	"alarm_nofix_s": {
		"kind": "intChoice",
		"choices": [
			0,
			5,
			10,
			30,
			60,
			120
		]
	},
	"alarm_notify": {
		"kind": "boolean"
	},
	"alarm_ntrip_down_s": {
		"kind": "intChoice",
		"choices": [
			0,
			10,
			30,
			60,
			120,
			300
		]
	},
	"alarm_pdop": {
		"kind": "intChoice",
		"choices": [
			0,
			2,
			3,
			4,
			6,
			10
		]
	},
	"alarm_repeat": {
		"kind": "boolean"
	},
	"alarm_rtk_lost": {
		"kind": "boolean"
	},
	"alarm_rtk_notfixed_s": {
		"kind": "intChoice",
		"choices": [
			0,
			30,
			60,
			120,
			300,
			600
		]
	},
	"alarm_sats_min": {
		"kind": "intChoice",
		"choices": [
			0,
			4,
			5,
			6,
			8,
			10,
			12
		]
	},
	"alarm_sound": {
		"kind": "boolean"
	},
	"alarm_vibrate": {
		"kind": "boolean"
	},
	"app_font": {
		"kind": "choice",
		"choices": [
			"b612",
			"plex",
			"roboto"
		]
	},
	"app_lang": {
		"kind": "choice",
		"choices": [
			"auto",
			"en",
			"ja",
			"zh-CN",
			"zh-TW",
			"zh-HK"
		]
	},
	"app_theme": {
		"kind": "choice",
		"choices": [
			"navy",
			"light"
		]
	},
	"ask_gsv": {
		"kind": "boolean"
	},
	"ask_gsv_airoha": {
		"kind": "boolean"
	},
	"ask_gsv_casic": {
		"kind": "boolean"
	},
	"ask_gsv_garmin": {
		"kind": "boolean"
	},
	"ask_gsv_hemisphere": {
		"kind": "boolean"
	},
	"ask_gsv_mtk": {
		"kind": "boolean"
	},
	"ask_gsv_quectel": {
		"kind": "boolean"
	},
	"ask_gsv_sirf": {
		"kind": "boolean"
	},
	"ask_gsv_skytraq": {
		"kind": "boolean"
	},
	"ask_gsv_st": {
		"kind": "boolean"
	},
	"ask_gsv_ublox": {
		"kind": "boolean"
	},
	"ask_gsv_unicore": {
		"kind": "boolean"
	},
	"autostart": {
		"kind": "boolean"
	},
	"ble_gap_scan_mode": {
		"kind": "boolean"
	},
	"ble_qstarz_mode": {
		"kind": "boolean"
	},
	"ble_uart_mode": {
		"kind": "boolean"
	},
	"bt_out_on": {
		"kind": "boolean"
	},
	"caster_lan": {
		"kind": "boolean"
	},
	"caster_mount": {
		"kind": "text"
	},
	"caster_on": {
		"kind": "boolean"
	},
	"caster_port": {
		"kind": "port"
	},
	"check_settings_location": {
		"kind": "boolean"
	},
	"coord_format": {
		"kind": "choice",
		"choices": [
			"dd",
			"dm",
			"dms"
		]
	},
	"corr_src": {
		"kind": "choice",
		"choices": [
			"ntrip",
			"usb_radio"
		]
	},
	"demo_mock": {
		"kind": "boolean"
	},
	"device_cep": {
		"kind": "number",
		"min": 0.001,
		"max": 10000.0
	},
	"disable_ntrip": {
		"kind": "boolean"
	},
	"exp_ble": {
		"kind": "boolean"
	},
	"exp_ntrip_server": {
		"kind": "boolean"
	},
	"exp_on": {
		"kind": "boolean"
	},
	"exp_out_udp_bt": {
		"kind": "boolean"
	},
	"exp_racebox": {
		"kind": "boolean"
	},
	"exp_septentrio": {
		"kind": "boolean"
	},
	"exp_serial_port": {
		"kind": "boolean"
	},
	"exp_tcp": {
		"kind": "boolean"
	},
	"exp_ublox": {
		"kind": "boolean"
	},
	"exp_ublox_base": {
		"kind": "boolean"
	},
	"exp_ubx_only": {
		"kind": "boolean"
	},
	"exp_usb": {
		"kind": "boolean"
	},
	"exp_usb_radio": {
		"kind": "boolean"
	},
	"keep_screen_on": {
		"kind": "boolean"
	},
	"len_unit": {
		"kind": "choice",
		"choices": [
			"metric",
			"feet",
			"ft_in",
			"us_ft"
		]
	},
	"list_nearest_streams_first": {
		"kind": "boolean"
	},
	"log_bt_rx": {
		"kind": "boolean"
	},
	"map_base": {
		"kind": "choice",
		"choices": [
			"liberty",
			"osm",
			"topo",
			"sat_recent",
			"usgs",
			"custom",
			"file",
			"offline"
		]
	},
	"map_compass": {
		"kind": "boolean"
	},
	"map_custom_credit": {
		"kind": "text"
	},
	"map_custom_url": {
		"kind": "text"
	},
	"mock_alt_offset_meters": {
		"kind": "number",
		"min": -100000.0,
		"max": 100000.0
	},
	"mock_alt_ref": {
		"kind": "choice",
		"choices": [
			"ellipsoidal",
			"msl",
			"geoid_model"
		]
	},
	"mock_antenna_height_m": {
		"kind": "number",
		"min": 0.0,
		"max": 100.0
	},
	"mock_compass_bearing": {
		"kind": "boolean"
	},
	"mock_course_filter": {
		"kind": "intChoice",
		"choices": [
			0,
			1,
			2,
			3,
			4,
			5
		]
	},
	"mock_datum": {
		"kind": "choice",
		"choices": [
			"off",
			"etrf2020",
			"etrf2014",
			"etrf2000",
			"osgb36",
			"custom"
		]
	},
	"mock_datum_custom": {
		"kind": "text"
	},
	"mock_hold_kmh": {
		"kind": "intChoice",
		"choices": [
			0,
			1,
			2,
			3,
			5
		]
	},
	"mock_lat_offset_meters": {
		"kind": "number",
		"min": -1000000.0,
		"max": 1000000.0
	},
	"mock_lon_offset_meters": {
		"kind": "number",
		"min": -1000000.0,
		"max": 1000000.0
	},
	"mock_send": {
		"kind": "boolean"
	},
	"mock_timestamp_offset_secs": {
		"kind": "number",
		"min": -86400.0,
		"max": 86400.0
	},
	"mock_timestamp_use_system_time": {
		"kind": "boolean"
	},
	"nmea_out_client": {
		"kind": "boolean"
	},
	"nmea_out_client_host": {
		"kind": "text"
	},
	"nmea_out_client_port": {
		"kind": "port"
	},
	"nmea_out_lan": {
		"kind": "boolean"
	},
	"nmea_out_port": {
		"kind": "port"
	},
	"nmea_out_s_gga": {
		"kind": "boolean"
	},
	"nmea_out_s_gll": {
		"kind": "boolean"
	},
	"nmea_out_s_gsa": {
		"kind": "boolean"
	},
	"nmea_out_s_gsv": {
		"kind": "boolean"
	},
	"nmea_out_s_other": {
		"kind": "boolean"
	},
	"nmea_out_s_rmc": {
		"kind": "boolean"
	},
	"nmea_out_s_vtg": {
		"kind": "boolean"
	},
	"nmea_out_server": {
		"kind": "boolean"
	},
	"ntrip_gga": {
		"kind": "boolean"
	},
	"ntrip_gga_every": {
		"kind": "choice",
		"choices": [
			"1",
			"5",
			"10",
			"29"
		]
	},
	"ntrip_gga_pos": {
		"kind": "position"
	},
	"ntrip_gga_src": {
		"kind": "choice",
		"choices": [
			"receiver",
			"fixed",
			"phone"
		]
	},
	"ntrip_host": {
		"kind": "text"
	},
	"ntrip_mountpoint": {
		"kind": "text"
	},
	"ntrip_pass": {
		"kind": "text"
	},
	"ntrip_port": {
		"kind": "port"
	},
	"ntrip_profile_active": {
		"kind": "intRange",
		"min": 0.0
	},
	"ntrip_profiles": {
		"kind": "profiles"
	},
	"ntrip_rec": {
		"kind": "boolean"
	},
	"ntrip_srv_host": {
		"kind": "text"
	},
	"ntrip_srv_mount": {
		"kind": "text"
	},
	"ntrip_srv_on": {
		"kind": "boolean"
	},
	"ntrip_srv_pass": {
		"kind": "text"
	},
	"ntrip_srv_port": {
		"kind": "port"
	},
	"ntrip_srv_tls": {
		"kind": "boolean"
	},
	"ntrip_srv_user": {
		"kind": "text"
	},
	"ntrip_srv_version": {
		"kind": "choice",
		"choices": [
			"1",
			"2"
		]
	},
	"ntrip_tls": {
		"kind": "boolean"
	},
	"ntrip_type": {
		"kind": "choice",
		"choices": [
			"ntrip",
			"tcp"
		]
	},
	"ntrip_user": {
		"kind": "text"
	},
	"ntrip_version": {
		"kind": "choice",
		"choices": [
			"auto",
			"1",
			"2"
		]
	},
	"open_app": {
		"kind": "text"
	},
	"open_app_label": {
		"kind": "text"
	},
	"raw_keep": {
		"kind": "boolean"
	},
	"rec_csv": {
		"kind": "boolean"
	},
	"rec_gate_acc_cm": {
		"kind": "intChoice",
		"choices": [
			0,
			2,
			5,
			10,
			50,
			100,
			200,
			500,
			1000
		]
	},
	"rec_gate_age_s": {
		"kind": "intChoice",
		"choices": [
			0,
			1,
			2,
			5,
			10,
			30,
			60
		]
	},
	"rec_gate_fix": {
		"kind": "choice",
		"choices": [
			"any",
			"dgnss",
			"float",
			"fixed"
		]
	},
	"rec_geojson": {
		"kind": "boolean"
	},
	"rec_gpx": {
		"kind": "boolean"
	},
	"rec_interval_s": {
		"kind": "intChoice",
		"choices": [
			0,
			1,
			2,
			5,
			10,
			30,
			60
		]
	},
	"rec_kml": {
		"kind": "boolean"
	},
	"rec_max_file_mb": {
		"kind": "intChoice",
		"choices": [
			0,
			10,
			50,
			100,
			500,
			1000
		]
	},
	"rec_min_speed_kmh": {
		"kind": "intChoice",
		"choices": [
			0,
			2,
			5,
			10,
			20,
			50
		]
	},
	"rec_nmea": {
		"kind": "boolean"
	},
	"rec_raw": {
		"kind": "boolean"
	},
	"rec_space_mb": {
		"kind": "intChoice",
		"choices": [
			0,
			200,
			500,
			1000,
			2000,
			5000,
			10000
		]
	},
	"reconnect": {
		"kind": "boolean"
	},
	"reconnect_interval_secs": {
		"kind": "intChoice",
		"choices": [
			5,
			15,
			30,
			60
		]
	},
	"reconnect_max_tries": {
		"kind": "intChoice",
		"choices": [
			0,
			3,
			10,
			30,
			100
		]
	},
	"ref_lat_lon": {
		"kind": "position"
	},
	"secure": {
		"kind": "boolean"
	},
	"serial_baud": {
		"kind": "choice",
		"choices": [
			"1200",
			"2400",
			"4800",
			"9600",
			"19200",
			"38400",
			"57600",
			"115200",
			"230400",
			"460800",
			"921600"
		]
	},
	"serial_path": {
		"kind": "text"
	},
	"sky_compass": {
		"kind": "boolean"
	},
	"source": {
		"kind": "choice",
		"choices": [
			"bt",
			"usb",
			"tcp",
			"serial",
			"demo"
		]
	},
	"speed_unit": {
		"kind": "choice",
		"choices": [
			"auto",
			"kmh",
			"mph",
			"knots"
		]
	},
	"stored_points": {
		"kind": "points"
	},
	"target_bdaddr": {
		"kind": "text"
	},
	"tcp_host": {
		"kind": "text"
	},
	"tcp_port": {
		"kind": "port"
	},
	"time_ref": {
		"kind": "choice",
		"choices": [
			"utc",
			"local"
		]
	},
	"track_accuracy": {
		"kind": "boolean"
	},
	"track_speed": {
		"kind": "boolean"
	},
	"udp_out_host": {
		"kind": "text"
	},
	"udp_out_on": {
		"kind": "boolean"
	},
	"udp_out_port": {
		"kind": "port"
	},
	"usb_baud": {
		"kind": "choice",
		"choices": [
			"4800",
			"9600",
			"19200",
			"38400",
			"57600",
			"115200",
			"230400",
			"460800",
			"921600"
		]
	},
	"usb_port": {
		"kind": "choice",
		"choices": [
			"0",
			"1",
			"2",
			"3",
			"4",
			"5",
			"6",
			"7",
			"8",
			"9",
			"10",
			"11",
			"12",
			"13",
			"14",
			"15"
		]
	},
	"usb_product_id": {
		"kind": "text"
	},
	"usb_product_name": {
		"kind": "text"
	},
	"usb_radio_baud": {
		"kind": "choice",
		"choices": [
			"4800",
			"9600",
			"19200",
			"38400",
			"57600",
			"115200",
			"230400",
			"460800",
			"921600"
		]
	},
	"usb_radio_pid": {
		"kind": "text"
	},
	"usb_radio_port": {
		"kind": "choice",
		"choices": [
			"0",
			"1",
			"2",
			"3",
			"4",
			"5",
			"6",
			"7",
			"8",
			"9",
			"10",
			"11",
			"12",
			"13",
			"14",
			"15"
		]
	},
	"usb_radio_product": {
		"kind": "text"
	},
	"usb_radio_vid": {
		"kind": "text"
	},
	"usb_vendor_id": {
		"kind": "text"
	},
	"use_ntrip": {
		"kind": "boolean"
	}
};
export const SECRET_SETTINGS = [
	"ble_scan_addr",
	"caster_mount",
	"demo_name",
	"demo_uri",
	"log_bt_rx_log_uri",
	"map_custom_credit",
	"map_custom_url",
	"map_file_name",
	"map_file_uri",
	"map_last_view",
	"mock_antenna_height_m",
	"nmea_out_client_host",
	"ntrip_gga_pos",
	"ntrip_host",
	"ntrip_mountpoint",
	"ntrip_pass",
	"ntrip_profiles",
	"ntrip_srv_host",
	"ntrip_srv_mount",
	"ntrip_srv_pass",
	"ntrip_srv_user",
	"ntrip_user",
	"ref_lat_lon",
	"serial_path",
	"stored_points",
	"target_bdaddr",
	"tcp_host",
	"udp_out_host",
	"usb_device_name",
	"usb_radio_name"
];
export const DEVICE_ONLY_SETTINGS = [
	"auto_offer_done",
	"ble_scan_addr",
	"ble_scan_name",
	"demo_name",
	"demo_uri",
	"log_bt_rx_log_uri",
	"map_file_name",
	"map_file_uri",
	"map_last_view",
	"usb_device_name",
	"usb_radio_name"
];
export const NO_SWITCH_SETTINGS = [
	"ble_gap_scan_mode",
	"ble_qstarz_mode",
	"ble_uart_mode",
	"check_settings_location"
];
export const RISKY_SETTINGS = [
	"caster_lan",
	"demo_mock",
	"mock_alt_offset_meters",
	"mock_antenna_height_m",
	"mock_datum",
	"mock_datum_custom",
	"mock_hold_kmh",
	"mock_lat_offset_meters",
	"mock_lon_offset_meters",
	"mock_send",
	"mock_timestamp_offset_secs",
	"nmea_out_lan"
];
