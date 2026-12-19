// Settings as a file and from a device manager (WP19), pure: which settings exist, the type and
// values each may take, the JSON file the person exports and imports, the Android managed
// configuration (app_restrictions.xml) made from the same table, and the check of what a
// device manager sends. No IO here: the shells are settings_transfer.dart and MainActivity.
//
// Rules: a file or a managed configuration is taken whole or not at all (any unknown key, wrong
// type or value out of range refuses it, with the reasons); settings that only mean something on
// the phone that wrote them (a USB bus name, a file the person picked there) are never exported
// and refused on import; private settings (app_log.dart secretSettings) are exported only when the
// person asks, after a warning.
import 'dart:convert';

import 'alarm_logic.dart';
import 'app_log.dart' show secretSettings;
import 'app_theme.dart' show themeIds, fontIds;
import 'connection_reach.dart' show reconnectIntervals, giveUpChoices;
import 'coord_format.dart' show lenUnitPref;
import 'l10n.dart' show langChoices;
import 'map_base_logic.dart' show baseIds;
import 'mock_options_logic.dart' show holdKmhChoices, antennaHMax, altEllipsoidal, altMsl, altGeoidModel;
import 'ntrip_profiles.dart' show ggaIntervals, ggaSources, versions, typeNtrip, typeTcp, ntripPortOf, parseProfiles, profilesMax, activeKey, profilesKey;
import 'plot_logic.dart' show storedPointsMax;
import 'recording_logic.dart' show recIntervals, recMinSpeeds, recMaxFileMbs, recSpaceMbs, recGateAccCms, recGateFixes, recGateAgeSs;
import 'datum_logic.dart' show datumOff, datumPresets, datumCustom;
import 'ui_logic.dart' show sourceIds, demoSourceId, usbBauds, serialBauds;

const String settingsFileApp = "Bluetooth GNSS";
const String settingsFileKind = "settings";
const int settingsFileVersion = 1;
const int settingsFileMaxBytes = 1024 * 1024; // a file is a few KB; 50 profiles stay far below
const int settingsTextMax = 512; // a typed text (a host, a user, a credit)
const int settingsReasonsMax = 20; // reasons shown for a refused file

enum SKind { boolean, intChoice, intRange, choice, number, port, text, position, profiles, points }

class SettingSpec {
  final SKind kind;
  final List<Object> choices; // intChoice / choice
  final double min, max; // number
  const SettingSpec(this.kind, {this.choices = const [], this.min = -1e9, this.max = 1e9});
}

const _b = SettingSpec(SKind.boolean);
const _text = SettingSpec(SKind.text);
const _port = SettingSpec(SKind.port);
SettingSpec _ints(List<int> c) => SettingSpec(SKind.intChoice, choices: c);
SettingSpec _one(List<String> c) => SettingSpec(SKind.choice, choices: c);
SettingSpec _num(double min, double max) => SettingSpec(SKind.number, min: min, max: max);

/// Every setting that travels: its type and the values it may take.
final Map<String, SettingSpec> settingSpecs = {
  // connection
  'source': _one([...sourceIds, demoSourceId]),
  'target_bdaddr': _text,
  'reconnect': _b,
  'reconnect_interval_secs': _ints(reconnectIntervals),
  'reconnect_max_tries': _ints(giveUpChoices),
  'demo_mock': _b,
  'ask_gsv': _b,
  'ask_gsv_ublox': _b,
  'ask_gsv_hemisphere': _b,
  'ask_gsv_quectel': _b,
  'ask_gsv_unicore': _b,
  'ask_gsv_mtk': _b,
  'ask_gsv_sirf': _b,
  'ask_gsv_garmin': _b,
  'ask_gsv_airoha': _b,
  'ask_gsv_skytraq': _b,
  'ask_gsv_casic': _b,
  'ask_gsv_st': _b,
  'secure': _b,
  'autostart': _b,
  'check_settings_location': _b,
  'ble_gap_scan_mode': _b,
  'ble_uart_mode': _b,
  'ble_qstarz_mode': _b,
  'tcp_host': _text,
  'tcp_port': _port,
  'usb_baud': _one([for (final b in usbBauds) "$b"]),
  'usb_vendor_id': _text,
  'usb_product_id': _text,
  'usb_product_name': _text,
  'usb_port': _one([for (var i = 0; i < 16; i++) "$i"]),
  'open_app': _text,
  'open_app_label': _text,
  // recording
  'log_bt_rx': _b,
  'rec_interval_s': _ints(recIntervals),
  'rec_min_speed_kmh': _ints(recMinSpeeds),
  'rec_max_file_mb': _ints(recMaxFileMbs),
  'rec_space_mb': _ints(recSpaceMbs),
  'rec_csv': _b,
  'rec_raw': _b,
  'rec_gpx': _b,
  'rec_geojson': _b,
  'rec_kml': _b,
  'rec_nmea': _b,
  'track_speed': _b,
  'track_accuracy': _b,
  // corrections
  'use_ntrip': _b,
  'disable_ntrip': _b,
  'list_nearest_streams_first': _b,
  'ntrip_host': _text,
  'ntrip_port': _port,
  'ntrip_user': _text,
  'ntrip_pass': _text,
  'ntrip_mountpoint': _text,
  'ntrip_type': _one([typeNtrip, typeTcp]),
  'ntrip_tls': _b,
  'ntrip_version': _one(versions),
  'ntrip_gga': _b,
  'ntrip_gga_src': _one(ggaSources),
  'ntrip_gga_pos': const SettingSpec(SKind.position),
  'ntrip_gga_every': _one([for (final s in ggaIntervals) "$s"]),
  'ntrip_profiles': const SettingSpec(SKind.profiles),
  'ntrip_profile_active': const SettingSpec(SKind.intRange, min: 0, max: 1e9),
  // sent to Android
  'device_cep': _num(0.001, 10000),
  'mock_timestamp_use_system_time': _b,
  'mock_timestamp_offset_secs': _num(-86400, 86400),
  'mock_lat_offset_meters': _num(-1e6, 1e6),
  'mock_lon_offset_meters': _num(-1e6, 1e6),
  'mock_alt_offset_meters': _num(-1e5, 1e5),
  'mock_send': _b,
  'mock_alt_ref': _one([altEllipsoidal, altMsl, altGeoidModel]),
  // datum (WP18); the geoid model file itself stays on this phone
  'mock_datum': _one([datumOff, ...datumPresets, datumCustom]),
  'mock_datum_custom': _text,
  // recording gate (WP18)
  'rec_gate_acc_cm': _ints(recGateAccCms),
  'rec_gate_fix': _one(recGateFixes),
  'rec_gate_age_s': _ints(recGateAgeSs),
  'mock_antenna_height_m': _num(0, antennaHMax),
  'mock_hold_kmh': _ints(holdKmhChoices),
  'mock_compass_bearing': _b,
  'ref_lat_lon': const SettingSpec(SKind.position),
  // look
  'speed_unit': _one(["auto", "kmh", "mph", "knots"]),
  'app_theme': _one(themeIds),
  'app_font': _one(fontIds),
  'app_lang': _one(langChoices),
  'keep_screen_on': _b,
  'sky_compass': _b,
  'ntrip_rec': _b,
  'mock_course_filter': _ints([0, 1, 2, 3, 4, 5]), // courseFilterChoices (WP14)
  'map_compass': _b,
  'coord_format': _one(["dd", "dm", "dms"]),
  'len_unit': _one(lenUnitPref.values.toList()), // every unit Settings > Look offers (WP15)
  'time_ref': _one(["utc", "local"]),
  // output to other apps
  'nmea_out_server': _b,
  'nmea_out_lan': _b,
  'nmea_out_port': _port,
  'nmea_out_client': _b,
  'nmea_out_client_host': _text,
  'nmea_out_client_port': _port,
  'nmea_out_s_gga': _b,
  'nmea_out_s_rmc': _b,
  'nmea_out_s_vtg': _b,
  'nmea_out_s_gsa': _b,
  'nmea_out_s_gsv': _b,
  'nmea_out_s_gll': _b,
  'nmea_out_s_other': _b,
  // alarms
  'alarm_link': _b,
  'alarm_nofix_s': _ints(alarmNoFixSecs),
  'alarm_rtk_lost': _b,
  'alarm_rtk_notfixed_s': _ints(alarmRtkNotFixedSecs),
  'alarm_ntrip_down_s': _ints(alarmNtripDownSecs),
  'alarm_corr_age_s': _ints(alarmCorrAgeSecs),
  'alarm_acc_cm': _ints(alarmAccCm),
  'alarm_pdop': _ints(alarmPdops),
  'alarm_sats_min': _ints(alarmSatsMin),
  'alarm_sound': _b,
  'alarm_vibrate': _b,
  'alarm_notify': _b,
  'alarm_repeat': _b,
  // experimental features (the person's own switches, WP13)
  'exp_on': _b,
  'exp_ble': _b,
  'exp_usb': _b,
  'exp_tcp': _b,
  'exp_ublox': _b,
  'exp_racebox': _b,
  'exp_ubx_only': _b,
  'exp_usb_radio': _b,
  'exp_serial_port': _b,
  // device serial port and USB serial radio (WP16)
  'serial_path': _text,
  'serial_baud': _one([for (final b in serialBauds) "$b"]),
  'corr_src': _one(["ntrip", "usb_radio"]),
  'usb_radio_vid': _text,
  'usb_radio_pid': _text,
  'usb_radio_product': _text,
  'usb_radio_baud': _one([for (final b in usbBauds) "$b"]),
  'usb_radio_port': _one([for (var i = 0; i < 16; i++) "$i"]),
  'exp_out_udp_bt': _b,
  'exp_ntrip_server': _b,
  'exp_ublox_base': _b,
  'exp_septentrio': _b,
  // experimental outputs (WP17, output_extra.dart)
  'ntrip_srv_on': _b,
  'ntrip_srv_host': _text,
  'ntrip_srv_port': _port,
  'ntrip_srv_mount': _text,
  'ntrip_srv_user': _text,
  'ntrip_srv_pass': _text,
  'ntrip_srv_version': _one(["1", "2"]),
  'ntrip_srv_tls': _b,
  'caster_on': _b,
  'caster_port': _port,
  'caster_lan': _b,
  'caster_mount': _text,
  'udp_out_on': _b,
  'udp_out_host': _text,
  'udp_out_port': _port,
  'bt_out_on': _b,
  // map
  'map_base': _one(baseIds),
  'map_custom_url': _text,
  'map_custom_credit': _text,
  'stored_points': const SettingSpec(SKind.points),
};

/// Stored settings that only mean something on the phone that wrote them: never exported, refused.
const Set<String> deviceOnlySettings = {
  'usb_device_name', // the bus name Android gave the device this time
  'usb_radio_name', // the radio's bus name, as usb_device_name
  'log_bt_rx_log_uri', // a folder this phone's Android let the app write
  'demo_uri', // a file picked on this phone
  'demo_name',
  'map_file_uri',
  'map_file_name',
  'map_last_view', // where the map was left on this phone
  'ble_scan_addr', // the last scan's result
  'ble_scan_name',
  'auto_offer_done', // a one-time offer on this phone
};

/// Settings no page shows and nothing switches back (kept from old versions; the checklist still
/// reads ble_gap_scan_mode): never exported, not offered to device managers, and a file may only
/// carry them as false (R14-B1: imported as true, the checklist called the receiver step done).
const Set<String> noSwitchSettings = {'check_settings_location', 'ble_gap_scan_mode', 'ble_uart_mode', 'ble_qstarz_mode'};

bool settingIsPrivate(String k) => secretSettings.contains(k);

/// Why a value does not fit its setting: an English template (shown through tr) and its values.
class SettingProblem {
  final String key, why;
  final Map<String, Object> args;
  const SettingProblem(this.key, this.why, [this.args = const {}]);
  @override
  String toString() => "$key: ${args.entries.fold(why, (t, e) => t.replaceAll("{${e.key}}", "${e.value}"))}";
}

SettingProblem? settingValueError(String key, Object? v) {
  SettingProblem problem(String why, [Map<String, Object> args = const {}]) => SettingProblem(key, why, args);
  final s = settingSpecs[key];
  if (s == null) return problem(deviceOnlySettings.contains(key) ? "only for the phone that wrote it" : "not a setting of this app");
  if (noSwitchSettings.contains(key) && v != false) return problem("has no switch in this app: only false is taken");
  switch (s.kind) {
    case SKind.boolean:
      return v is bool ? null : problem("must be true or false");
    case SKind.intChoice:
    case SKind.choice:
      final ok = s.kind == SKind.intChoice ? v is int : v is String;
      return ok && s.choices.contains(v) ? null : problem("must be one of {choices}", {"choices": s.choices.join(", ")});
    case SKind.intRange:
      return v is int && v >= s.min && v <= s.max ? null : problem("must be a whole number from {min} to {max}", {"min": _n(s.min), "max": _n(s.max)});
    case SKind.number:
      final d = v is String ? double.tryParse(v.trim()) : (v is num ? v.toDouble() : null);
      return d != null && d.isFinite && d >= s.min && d <= s.max
          ? null
          : problem("must be a number from {min} to {max}", {"min": _n(s.min), "max": _n(s.max)});
    case SKind.port:
      return v is String && ntripPortOf(v) != null ? null : problem("must be a port from 1 to 65535");
    case SKind.text:
      return v is String && v.length <= settingsTextMax && !v.contains(RegExp(r"[\x00-\x1f\x7f]"))
          ? null
          : problem("must be text of at most {n} characters", {"n": settingsTextMax});
    case SKind.position:
      return v is String && (v.trim().isEmpty || positionOk(v)) ? null : problem("must be latitude,longitude or empty");
    case SKind.profiles:
      return v is String && _profilesOk(v) ? null : problem("must be a list of at most {n} corrections profiles", {"n": profilesMax});
    case SKind.points:
      return v is String && _pointsOk(v) ? null : problem("must be a list of at most {n} stored points", {"n": storedPointsMax});
  }
}

String _n(double d) => d == d.roundToDouble() ? d.toInt().toString() : d.toString();

bool positionOk(String v) {
  final p = v.split(",");
  if (p.length != 2) return false;
  final la = double.tryParse(p[0].trim()), lo = double.tryParse(p[1].trim());
  return la != null && lo != null && la.isFinite && lo.isFinite && la.abs() <= 90 && lo.abs() <= 180;
}

List<Object?>? _list(String v) {
  try {
    final l = jsonDecode(v);
    return l is List ? l : null;
  } catch (_) {
    return null;
  }
}

bool _profilesOk(String v) {
  final l = _list(v);
  return l != null && l.length <= profilesMax && l.every((e) => e is Map) && parseProfiles(v).length == l.length;
}

bool _pointsOk(String v) {
  final l = _list(v);
  return l != null && l.length <= storedPointsMax && l.every((e) => e is Map);
}

/// The settings file: every stored setting that travels; private ones only when [private].
Map<String, Object?> settingsExport(Object? Function(String) get, {required bool private, String appVersion = ""}) {
  final out = <String, Object?>{};
  final keys = settingSpecs.keys.toList()..sort();
  for (final k in keys) {
    if (!private && settingIsPrivate(k)) continue;
    if (noSwitchSettings.contains(k)) continue; // nothing on screen shows or changes it (R14-B1)
    if (!private && k == activeKey) continue; // an id of the private list: alone it names nothing (R12-B2)
    final v = get(k);
    if (v == null || settingValueError(k, v) != null) continue; // a value this version would refuse stays home
    out[k] = v;
  }
  return {
    "app": settingsFileApp,
    "kind": settingsFileKind,
    "version": settingsFileVersion,
    if (appVersion.isNotEmpty) "app_version": appVersion,
    "private_included": private,
    "settings": out,
  };
}

String settingsExportText(Object? Function(String) get, {required bool private, String appVersion = ""}) =>
    const JsonEncoder.withIndent("  ").convert(settingsExport(get, private: private, appVersion: appVersion));

/// A file read back: the values to store, or why it is refused (nothing is stored then).
class SettingsRead {
  final Map<String, Object> values;
  final List<SettingProblem> refused; // empty = taken
  final List<String> expLeftOut; // experimental switches the sender wanted on: never stored (R12-D1)
  const SettingsRead(this.values, this.refused, [this.expLeftOut = const []]);
  bool get ok => refused.isEmpty;
  int get privateCount => values.keys.where(settingIsPrivate).length;
}

SettingsRead _whole(String why) => SettingsRead(const {}, [SettingProblem("file", why)]);

SettingsRead settingsImport(String text) {
  if (text.length > settingsFileMaxBytes) return _whole("larger than 1 MB");
  Object? doc;
  try {
    doc = jsonDecode(text);
  } catch (_) {
    return _whole("not a JSON file");
  }
  if (doc is! Map || doc["app"] != settingsFileApp || doc["kind"] != settingsFileKind) return _whole("not a settings file of this app");
  final ver = doc["version"];
  if (ver is! int || ver < 1) return _whole("not a settings file of this app");
  if (ver > settingsFileVersion) return _whole("made by a newer version of the app");
  final s = doc["settings"];
  if (s is! Map) return _whole("no settings in it");
  return settingsCheck(s);
}

/// The values a file or a device manager sends, checked as a whole.
SettingsRead settingsCheck(Map<Object?, Object?> m) {
  final values = <String, Object>{};
  final refused = <SettingProblem>[];
  final expOut = <String>[];
  for (final e in m.entries) {
    final k = e.key;
    if (k is! String) {
      refused.add(SettingProblem("${e.key}", "not a setting of this app"));
      continue;
    }
    final why = settingValueError(k, e.value);
    if (why != null) {
      refused.add(why);
      continue;
    }
    if (k.startsWith("exp_") && e.value == true) {
      expOut.add(k); // only the person's own tick turns an experimental feature on; "off" is taken
      continue;
    }
    values[k] = settingSpecs[k]!.kind == SKind.number ? "${e.value}".trim() : e.value!; // fields store typed numbers as text
  }
  // the switch the person sees wins over the one the service reads (R14-B2: a file with both
  // in conflict left the screen saying on and the service reading off, or the reverse)
  if (values['use_ntrip'] is bool && values.containsKey('disable_ntrip')) values['disable_ntrip'] = !(values['use_ntrip'] as bool);
  return SettingsRead(refused.isEmpty ? values : const {}, refused.take(settingsReasonsMax).toList(), refused.isEmpty ? (expOut..sort()) : const []);
}

// ---- Android managed configurations (app_restrictions.xml), from the same table

/// The type a device manager sees: bool, integer, string; numbers typed in fields stay strings.
String restrictionType(SettingSpec s) => switch (s.kind) {
      SKind.boolean => "bool",
      SKind.intChoice || SKind.intRange => "integer",
      _ => "string",
    };

/// Settings a device manager may set: the ones that travel, except lists the app builds itself
/// and the person's own stored points.
List<String> get managedKeys => [
      for (final k in (settingSpecs.keys.toList()..sort()))
        if (!const {'stored_points', 'ntrip_profiles', 'ntrip_profile_active'}.contains(k) && !noSwitchSettings.contains(k)) k,
    ];

/// The app_restrictions.xml the build ships (a test keeps the file equal to this).
String appRestrictionsXml() {
  final b = StringBuffer('<?xml version="1.0" encoding="utf-8"?>\n'
      '<!-- Generated from lib/settings_file.dart settingSpecs (test/settings_file_test.dart checks it). -->\n'
      '<restrictions xmlns:android="http://schemas.android.com/apk/res/android">\n');
  for (final k in managedKeys) {
    final t = restrictionType(settingSpecs[k]!);
    b.write('    <restriction android:key="$k" android:restrictionType="$t" android:title="$k" />\n');
  }
  b.write('</restrictions>\n');
  return b.toString();
}

/// A device manager's bundle as Java hands it over: integers arrive as int, strings as String.
/// Only managed keys; checked as a whole like a file.
SettingsRead managedCheck(Map<Object?, Object?> bundle) {
  final m = <Object?, Object?>{};
  final refused = <SettingProblem>[];
  for (final e in bundle.entries) {
    if (e.key is String && !managedKeys.contains(e.key)) {
      refused.add(SettingProblem("${e.key}", "not offered to device managers"));
      continue;
    }
    m[e.key] = e.value;
  }
  if (refused.isNotEmpty) return SettingsRead(const {}, refused.take(settingsReasonsMax).toList());
  return settingsCheck(m);
}

/// The trace line for an applied or refused managed configuration: counts and key names only.
String managedLogText(SettingsRead r) => r.ok
    ? "settings: device manager set ${r.values.length} settings (${r.privateCount} private)"
        "${r.expLeftOut.isEmpty ? "" : ", ${r.expLeftOut.length} experimental switches left off"}"
    : "settings: device manager configuration refused, ${r.refused.length} problems: "
        "${r.refused.map((p) => settingSpecs.containsKey(p.key) ? p.key : "other").join(', ')}";

// ---- the settings file from a link (WP20)
//
// Rules: https only (also after every redirect, at most settingsRedirectsMax), no name or
// password in the link, settingsFileMaxBytes, settingsFetchTimeout for the whole fetch, then the
// same whole-or-nothing settingsImport and the same confirmation as a picked file, which names
// what would change. The link is never logged (it can carry a key); the trace gets the outcome kind.

const int settingsUrlMax = 2048;
const Duration settingsFetchTimeout = Duration(seconds: 20);
const int settingsRedirectsMax = 3;

String _asciiTrim(String s) => s.replaceAll(RegExp(r"^[ \t\r\n]+|[ \t\r\n]+$"), "");

/// The link the person typed or pasted, or null when it is not one to load ([settingsUrlError]).
Uri? settingsUrlOf(String text) => settingsUrlError(text) == null ? Uri.parse(_asciiTrim(text)) : null;

/// Why a typed link is not loaded (an English text for tr), or null.
String? settingsUrlError(String text) {
  final t = _asciiTrim(text);
  if (t.isEmpty) return "Enter a link.";
  if (t.length > settingsUrlMax) return "The link is too long.";
  if (t.contains(RegExp(r"[\x00-\x20\x7f 　]"))) return "Not a link: it has a space or a control character in it.";
  final u = Uri.tryParse(t);
  if (u == null || !u.hasScheme || u.host.isEmpty || (u.hasPort && (u.port < 1 || u.port > 65535))) return "Not a link.";
  return settingsUrlRefusal(u);
}

/// Why a link (typed, or where a redirect leads) is not followed: not https, or a name / password in it.
String? settingsUrlRefusal(Uri u) {
  if (u.scheme.toLowerCase() != "https") return "Only https links are loaded.";
  if (u.userInfo.isNotEmpty) return "A link with a name or password in it is not loaded.";
  return null;
}

/// One setting a file would change: its value now and in the file. Private values are not shown.
class SettingChange {
  final String key;
  final bool private;
  final String now, then;
  const SettingChange(this.key, this.private, this.now, this.then);
}

const int settingShownMax = 40; // characters of a value shown in the confirmation

String settingShown(Object? v) {
  if (v == null) return "-";
  final s = "$v";
  return s.length <= settingShownMax ? s : "${s.substring(0, settingShownMax)}...";
}

/// What storing [r] would change against the stored values ([get]), sorted by key.
List<SettingChange> settingsChanges(SettingsRead r, Object? Function(String) get) {
  final out = <SettingChange>[];
  final all = r.values.keys.toList()..sort();
  // the riskySettings first, each group sorted by key (R12-B3)
  final keys = [...all.where(riskySettings.contains), ...all.where((k) => !riskySettings.contains(k))];
  for (final k in keys) {
    final now = get(k), then = r.values[k];
    if (now != null && "$now" == "$then") continue; // fields store typed numbers as text
    final p = settingIsPrivate(k);
    out.add(SettingChange(k, p, p ? "" : settingShown(now), p ? "" : settingShown(then)));
  }
  return out;
}

// ---- changes the confirmation never cuts (R12-B3)

/// Settings whose change the confirmation names first and never cuts: in Settings each has its
/// own question, warning or banner. They change the position other apps get, send a DEMO replay
/// as real, open an output to other devices or turn on an experimental feature.
final Set<String> riskySettings = {
  'demo_mock',
  'mock_send',
  'mock_lat_offset_meters',
  'mock_lon_offset_meters',
  'mock_alt_offset_meters',
  'mock_timestamp_offset_secs',
  'mock_antenna_height_m',
  'mock_hold_kmh',
  'mock_datum',
  'mock_datum_custom',
  'nmea_out_lan',
  'caster_lan',
}.where(settingSpecs.containsKey).toSet();

/// The confirmation's warning above such changes (an English text for tr).
const String riskyImportText =
    "Listed first: settings that change the position other apps get, send a DEMO replay as real, or open an output to other devices. Check them before you import.";

// ---- corrections profiles in a file (R12-B2)

/// What to store after a file's values so the active profile id, the list and the flat ntrip_*
/// values (the active profile, as the service reads it) still agree. [get] reads the values as
/// stored after the file; [activeBefore] is the id before it. An id that came without the list
/// is not taken (it would point the flat values at another saved caster, or at none); a list
/// whose active profile came without its flat values gives them.
Map<String, Object> profileFixes(Map<String, Object> file, Object? Function(String) get, Object? activeBefore, Map<String, Object> Function(Object? list, int id) flatOf) {
  if (!file.containsKey(activeKey) && !file.containsKey(profilesKey)) return const {};
  if (!file.containsKey(profilesKey)) return activeBefore is int ? {activeKey: activeBefore} : const {};
  final id = get(activeKey);
  if (id is! int) return const {};
  return {
    for (final e in flatOf(get(profilesKey), id).entries)
      if (!file.containsKey(e.key)) e.key: e.value,
  };
}
