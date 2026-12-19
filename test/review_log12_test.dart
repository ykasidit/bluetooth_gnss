// Review round "log 12" of the trace-log work (commit 56fe8a8), Dart side: no finding.
// "L12 checked" PASSES on 56fe8a8 and records what was read and run for this round: every
// dlog call in lib/ (what it interpolates), the toasts written through dlog, and the
// settings listener (logSettingChanges) against the keys the app stores. Production code is
// not changed here.
import 'dart:io';

import 'package:bluetooth_gnss/app_log.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  // logSettingChanges writes "setting: key = value" for every key the app stores. A key whose
  // value the person typed or chose (a host, an account, a mountpoint, a position, a receiver's
  // address, a USB device path, a log folder) must be written as "(set)". The keys are read
  // from the sources, so a setting added later without a decision fails here.
  test('L12 checked: every stored setting is either masked or on the list of harmless ones', () {
    const harmless = {
      // switches, numbers and choices from a fixed list
      "source", "use_ntrip", "tcp_port", "usb_baud", "usb_product_id", "usb_product_name", "usb_vendor_id",
      "reconnect", "secure", "device_cep", "check_settings_location", "log_bt_rx", "disable_ntrip",
      "auto_offer_done", "speed_unit", "ble_gap_scan_mode", "autostart", "list_nearest_streams_first",
      "ntrip_port", "mock_timestamp_use_system_time", "mock_timestamp_offset_secs", "mock_lat_offset_meters",
      "mock_lon_offset_meters", "mock_alt_offset_meters", "app_theme", "app_font", "coord_format", "len_unit", "time_ref",
      // connection reach (WP8): a port number, choices from a fixed list, an app the person picked
      // from the launcher, the model name a Bluetooth LE receiver broadcasts (kept, as the paired name)
      "usb_port", "reconnect_interval_secs", "reconnect_max_tries", "demo_mock", "open_app", "open_app_label",
      "ble_scan_name",
      "ask_gsv", // R40-5: a switch
      // R42: one switch per receiver family of that request
      "ask_gsv_ublox", "ask_gsv_hemisphere", "ask_gsv_quectel", "ask_gsv_unicore", "ask_gsv_mtk", "ask_gsv_sirf", "ask_gsv_garmin", "ask_gsv_airoha", "ask_gsv_skytraq", "ask_gsv_casic", "ask_gsv_st",
      // track recording (WP5): choices from fixed lists and switches
      "rec_interval_s", "rec_min_speed_kmh", "rec_max_file_mb", "rec_space_mb", "track_speed", "track_accuracy",
      "rec_csv", "rec_raw", "rec_gpx", "rec_geojson", "rec_kml", "rec_nmea", // WP12: which files, booleans
      // corrections profiles (WP1): a profile number, choices from fixed lists, switches
      "ntrip_profile_active", "ntrip_type", "ntrip_tls", "ntrip_version", "ntrip_gga", "ntrip_gga_src", "ntrip_gga_every",
      // output to other apps (WP6): switches and port numbers (the client host is masked)
      "nmea_out_server", "nmea_out_lan", "nmea_out_port", "nmea_out_client", "nmea_out_client_port", "nmea_out_s_gga", "nmea_out_s_rmc",
      "nmea_out_s_vtg", "nmea_out_s_gsa", "nmea_out_s_gsv", "nmea_out_s_gll", "nmea_out_s_other",
      // alarms (WP3): switches and thresholds from fixed lists; none is a position
      "alarm_link", "alarm_nofix_s", "alarm_rtk_lost", "alarm_rtk_notfixed_s", "alarm_ntrip_down_s", "alarm_corr_age_s",
      "alarm_acc_cm", "alarm_pdop", "alarm_sats_min", "alarm_sound", "alarm_vibrate", "alarm_notify", "alarm_repeat",
      // mock location options (WP7): switches and choices from fixed lists (the antenna height is masked)
      "mock_send", "mock_alt_ref", "mock_hold_kmh", "mock_compass_bearing",
      // WP15: views turned by the phone's compass (switches)
      "sky_compass", "map_compass",
      // WP14: a smoothing level from a fixed list, a switch
      "mock_course_filter", "ntrip_rec",
      // experimental features (WP13): switches named by feature id
      "exp_on", "exp_ble", "exp_usb", "exp_tcp", "exp_ublox", "exp_out_udp_bt", "exp_ntrip_server", "exp_ublox_base", "exp_septentrio",
      // WP16: switches, a speed from a fixed list, a source choice, USB ids and the product name
      // the radio reports (as usb_product_name; the device node is masked)
      "exp_racebox", "exp_ubx_only", "exp_usb_radio", "exp_serial_port", "serial_baud", "corr_src",
      "usb_radio_vid", "usb_radio_pid", "usb_radio_product", "usb_radio_baud", "usb_radio_port",
      // experimental outputs (WP17): switches, port numbers, a version (hosts, mountpoints and the login are masked)
      "ntrip_srv_on", "ntrip_srv_port", "ntrip_srv_version", "ntrip_srv_tls", "caster_on", "caster_port", "caster_lan", "udp_out_on",
      "udp_out_port", "bt_out_on",
      // base map (WP19): which base is shown (osm / usgs / custom / file)
      "map_base",
      // WP18: recording gate thresholds from fixed lists; a datum preset id and custom Helmert parameters (no position)
      "rec_gate_acc_cm", "rec_gate_fix", "rec_gate_age_s", "mock_datum", "mock_datum_custom",
    };
    final keys = <String>{...otherSettings};
    final main = File("lib/main.dart").readAsStringSync();
    final body = main.substring(main.indexOf("const Map<String, Object> appDefaults"), main.indexOf("};", main.indexOf("appDefaults")));
    for (final m in RegExp("^\\s*['\"]([a-z_0-9]+)['\"]\\s*:", multiLine: true).allMatches(body)) {
      keys.add(m.group(1)!);
    }
    expect(keys.length, greaterThan(30), reason: "premise: the keys were read: $keys");
    const typed = "rtk-base.myfarm.example 48.1173 11.5167 AA:BB:CC:DD:EE:FF /storage/emulated/0/Survey";
    for (final k in keys) {
      final line = settingLogText(k, typed);
      if (secretSettings.contains(k)) {
        expect(line, "setting: $k = (set)");
        expect(settingLogText(k, ""), "setting: $k = (empty)");
      } else {
        expect(harmless.contains(k), isTrue, reason: "a stored setting written with its value and not known harmless: $k");
      }
    }
    // the settings that hold what the person typed or chose are all masked
    for (final k in ["ntrip_host", "ntrip_user", "ntrip_pass", "ntrip_mountpoint", "ref_lat_lon", "tcp_host", "target_bdaddr",
      "usb_device_name", "log_bt_rx_log_uri", "demo_uri", "demo_name", "ble_scan_addr", "ntrip_profiles", "ntrip_gga_pos", "nmea_out_client_host",
      "ntrip_srv_host", "ntrip_srv_mount", "ntrip_srv_user", "ntrip_srv_pass", "caster_mount", "udp_out_host"]) {
      expect(secretSettings.contains(k), isTrue, reason: k);
    }
  });

  // No dlog line or toast (toasts are written through dlog) in lib/ interpolates a value that
  // can be a position, an address, a host or an account: only counts, names of states and
  // exception texts (which Java's Log.scrub passes over once more).
  test('L12 checked: no trace line in lib/ interpolates a personal value', () {
    final bad = RegExp(r"\$\{?(bdaddr|host|user|pass|mountpoint|lat\b|lon\b|latLng|pos\b|uri|path|name\b(?!\()|deviceName|refLatLon)");
    var seen = 0;
    for (final f in Directory("lib").listSync().whereType<File>().where((f) => f.path.endsWith(".dart"))) {
      if (f.path.contains("batray")) {
        continue;
      }
      for (final l in f.readAsLinesSync()) {
        final t = l.trim();
        if (t.startsWith("//") || !(t.contains("dlog(") || t.contains("logError(") || t.contains("toast("))) { // L23: counted failures are trace lines too
          continue;
        }
        seen++;
        expect(bad.hasMatch(t), isFalse, reason: "${f.path}: $t");
      }
    }
    expect(seen, greaterThan(60), reason: "premise: the lines were read");
  });
}
