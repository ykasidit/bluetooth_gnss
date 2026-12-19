// What the import confirmation shows for a setting (R13-A7): the title the person knows it by
// in Settings and its value as Settings shows it, not the stored key and value. The titles are
// the English texts the settings pages pass to tr(), so the translations are theirs.
import 'alarm_logic.dart' show secsLabel, accLabel, countLabel;
import 'app_theme.dart' show themeLabels, fontLabels;
import 'connection_reach.dart' show giveUpLabel;
import 'coord_format.dart' show coordFormatLabels, lenUnitLabels, timeRefLabels, lenUnitOf;
import 'datum_logic.dart' show datumLabel;
import 'experimental.dart' show expFeature;
import 'l10n.dart';
import 'map_base_logic.dart' show baseLabel;
import 'mock_options_logic.dart' show altRefLabels, courseFilterLabel;
import 'ntrip_profiles.dart' show versionLabels, ggaSourceLabels, typeTcp;
import 'settings_file.dart' show noSwitchSettings;
import 'recording_logic.dart' show intervalLabel, minSpeedLabel, maxFileLabel, spaceLabel, gateAccLabel, gateFixLabel, gateAgeLabel;
import 'ui_logic.dart' show sourceLabels, demoSourceId;

const _corr = "Corrections (RTK / NTRIP)";
const _rec = "Recording";
const _srv = "NTRIP server";
const _caster = "Local NTRIP caster";
const _radio = "Corrections from a USB serial radio";
const _sentences = "Sentences to send";

/// Setting -> its title in Settings, as (the part of Settings it is in or "", the title), both
/// English texts for tr(). The part is given where the title alone is not enough ("Port").
const Map<String, (String, String)> settingTitles = {
  // connection
  'source': ("", "Receiver"),
  'target_bdaddr': ("Receiver", "Bluetooth"),
  'reconnect': ("", "Reconnect if the link drops"),
  'reconnect_interval_secs': ("", "Try again every"),
  'reconnect_max_tries': ("", "Give up"),
  'demo_mock': ("", "Send DEMO positions to other apps"),
  'ask_gsv': ("", "Ask the receiver for satellite data when it sends none"),
  'ask_gsv_ublox': ("Receiver families to ask", "u-blox"),
  'ask_gsv_hemisphere': ("Receiver families to ask", "Hemisphere"),
  'ask_gsv_quectel': ("Receiver families to ask", "Quectel"),
  'ask_gsv_unicore': ("Receiver families to ask", "Unicore"),
  'ask_gsv_mtk': ("Receiver families to ask", "MediaTek (MTK)"),
  'ask_gsv_sirf': ("Receiver families to ask", "SiRF"),
  'ask_gsv_garmin': ("Receiver families to ask", "Garmin"),
  'ask_gsv_airoha': ("Receiver families to ask", "Airoha"),
  'ask_gsv_skytraq': ("Receiver families to ask", "SkyTraq"),
  'ask_gsv_casic': ("Receiver families to ask", "CASIC (Hangzhou Zhongke)"),
  'ask_gsv_st': ("Receiver families to ask", "ST Teseo"),
  'secure': ("", "Secure Bluetooth connection"),
  'autostart': ("", "Connect when the device starts"),
  'tcp_host': ("Network", "Address"),
  'tcp_port': ("Network", "Port"),
  'usb_baud': ("USB", "Baud rate"),
  'usb_vendor_id': ("USB", "USB device"),
  'usb_product_id': ("USB", "USB device"),
  'usb_product_name': ("USB", "USB device"),
  'usb_port': ("USB", "Which port sends the NMEA data?"),
  'open_app': ("", "Open an app after connecting"),
  'open_app_label': ("", "Open an app after connecting"),
  'serial_path': ("", "Serial port"),
  'serial_baud': ("Serial port", "Baud rate"),
  // recording
  'log_bt_rx': ("", "Save a log of positions and receiver data"),
  'rec_interval_s': (_rec, "Position every"),
  'rec_min_speed_kmh': (_rec, "Only when moving faster than"),
  'rec_max_file_mb': (_rec, "Largest file"),
  'rec_space_mb': (_rec, "Space for recordings"),
  'rec_csv': (_rec, "Location CSV"),
  'rec_raw': (_rec, "Raw receiver data"),
  'rec_gpx': (_rec, "GPX 1.1"),
  'rec_geojson': (_rec, "GeoJSON"),
  'rec_kml': (_rec, "KML 2.2"),
  'rec_nmea': (_rec, "NMEA sentences"),
  'track_speed': ("", "GPX: include speed and course"),
  'track_accuracy': ("", "GPX: include satellites, DOP and accuracy"),
  'rec_gate_acc_cm': ("Record only good positions", "Accuracy better than"),
  'rec_gate_fix': ("Record only good positions", "Fix type at least"),
  'rec_gate_age_s': ("Record only good positions", "Correction age"),
  'ntrip_rec': ("", "Save corrections data while recording"),
  // corrections
  'use_ntrip': ("", "Use RTK corrections (NTRIP)"),
  'disable_ntrip': ("", "Use RTK corrections (NTRIP)"), // the same switch as the service reads it: shown inverted
  'list_nearest_streams_first': (_corr, "Nearest streams first"),
  'ntrip_host': (_corr, "Caster host"),
  'ntrip_port': (_corr, "Port"),
  'ntrip_user': (_corr, "User"),
  'ntrip_pass': (_corr, "Password"),
  'ntrip_mountpoint': (_corr, "Stream (mount point)"),
  'ntrip_type': (_corr, "Source type"),
  'ntrip_tls': (_corr, "Secure connection (TLS)"),
  'ntrip_version': (_corr, "NTRIP version"),
  'ntrip_gga': (_corr, "Send a position to the caster (GGA)"),
  'ntrip_gga_src': (_corr, "Position sent"),
  'ntrip_gga_pos': (_corr, "Position to send (lat, lon)"),
  'ntrip_gga_every': (_corr, "Send every"),
  'ntrip_profiles': (_corr, "Corrections profile"),
  'ntrip_profile_active': (_corr, "Profile"),
  'ref_lat_lon': (_corr, "Reference position (lat, lon)"),
  'corr_src': ("", _radio),
  'usb_radio_vid': (_radio, "USB device"),
  'usb_radio_pid': (_radio, "USB device"),
  'usb_radio_product': (_radio, "USB device"),
  'usb_radio_baud': (_radio, "Baud rate"),
  'usb_radio_port': (_radio, "Which port sends the NMEA data?"),
  // sent to Android
  'device_cep': ("", "Receiver accuracy, CEP (m)"),
  'mock_timestamp_use_system_time': ("", "Time from the phone's clock"),
  'mock_timestamp_offset_secs': ("Test offsets", "Time offset (seconds)"),
  'mock_lat_offset_meters': ("Test offsets", "Latitude offset (meters)"),
  'mock_lon_offset_meters': ("Test offsets", "Longitude offset (meters)"),
  'mock_alt_offset_meters': ("Test offsets", "Altitude offset (meters)"),
  'mock_send': ("", "Send positions to Android"),
  'mock_alt_ref': ("", "Altitude sent"),
  'mock_datum': ("", "Datum of the position sent"),
  'mock_datum_custom': ("Datum of the position sent", "Custom Helmert parameters"),
  'mock_antenna_height_m': ("", "Antenna or pole height"),
  'mock_hold_kmh': ("", "Hold the position while stopped"),
  'mock_compass_bearing': ("", "Bearing from the phone's compass when stopped"),
  'mock_course_filter': ("", "Smooth the course sent"),
  // look
  'speed_unit': ("", "Speed unit"),
  'app_theme': ("", "Look"),
  'app_font': ("", "Font"),
  'app_lang': ("", "Language"),
  'keep_screen_on': ("", "Keep the screen on while connected"),
  'sky_compass': ("Sky view", "Turn with the phone's compass"),
  'map_compass': ("Map", "Turn with the phone's compass"),
  'coord_format': ("", "Coordinate format"),
  'len_unit': ("", "Heights and accuracy in"),
  'time_ref': ("", "Time shown in"),
  // output to other apps
  'nmea_out_server': ("", "NMEA TCP server"),
  'nmea_out_lan': ("NMEA TCP server", "Allow other devices on the network"),
  'nmea_out_port': ("NMEA TCP server", "Server port"),
  'nmea_out_client': ("", "NMEA TCP client"),
  'nmea_out_client_host': ("NMEA TCP client", "Host"),
  'nmea_out_client_port': ("NMEA TCP client", "Port"),
  'nmea_out_s_gga': (_sentences, "GGA - position, fix quality"),
  'nmea_out_s_rmc': (_sentences, "RMC - position, speed, course, date"),
  'nmea_out_s_vtg': (_sentences, "VTG - speed and course"),
  'nmea_out_s_gsa': (_sentences, "GSA - satellites used, DOP"),
  'nmea_out_s_gsv': (_sentences, "GSV - satellites in view"),
  'nmea_out_s_gll': (_sentences, "GLL - position"),
  'nmea_out_s_other': (_sentences, "Other sentences (GST, ZDA, proprietary ones)"),
  'ntrip_srv_on': ("", _srv),
  'ntrip_srv_host': (_srv, "Caster host"),
  'ntrip_srv_port': (_srv, "Caster port"),
  'ntrip_srv_mount': (_srv, "Mountpoint"),
  'ntrip_srv_user': (_srv, "User"),
  'ntrip_srv_pass': (_srv, "Password"),
  'ntrip_srv_version': (_srv, "NTRIP version"),
  'ntrip_srv_tls': (_srv, "TLS (encrypted connection)"),
  'caster_on': ("", _caster),
  'caster_port': (_caster, "Caster port"),
  'caster_lan': (_caster, "Allow other devices on the network"),
  'caster_mount': (_caster, "Mountpoint"),
  'udp_out_on': ("", "NMEA UDP output"),
  'udp_out_host': ("NMEA UDP output", "Host"),
  'udp_out_port': ("NMEA UDP output", "Port"),
  'bt_out_on': ("", "NMEA Bluetooth output"),
  // alarms
  'alarm_link': ("Alarms", "Receiver link lost"),
  'alarm_nofix_s': ("Alarms", "No position sent for"),
  'alarm_rtk_lost': ("Alarms", "RTK fixed lost"),
  'alarm_rtk_notfixed_s': ("Alarms", "Not RTK fixed for"),
  'alarm_ntrip_down_s': ("Alarms", "Corrections stream down for"),
  'alarm_corr_age_s': ("Alarms", "Corrections older than"),
  'alarm_acc_cm': ("Alarms", "Accuracy worse than"),
  'alarm_pdop': ("Alarms", "PDOP above"),
  'alarm_sats_min': ("Alarms", "Satellites used fewer than"),
  'alarm_sound': ("Alarms", "Sound"),
  'alarm_vibrate': ("Alarms", "Vibrate"),
  'alarm_notify': ("Alarms", "Notification"),
  'alarm_repeat': ("Alarms", "Repeat while it lasts"),
  'exp_on': ("", "Experimental features"),
  // map
  'map_base': ("", "Base map"),
  'map_custom_url': ("My own tile source", "Tile address"),
  'map_custom_credit': ("My own tile source", "Credit shown on the map (the source's required attribution)"),
  'stored_points': ("", "Stored points"),
};

/// Settings no page shows (kept for old receivers and set by the app itself): named as such.
const Set<String> settingsWithoutPage = noSwitchSettings;

/// The English (part, title) of a setting, or null when no page shows it.
(String, String)? settingTitleEn(String key) {
  final t = settingTitles[key];
  if (t != null) return t;
  if (key.startsWith("exp_")) {
    final f = expFeature(key.substring(4));
    if (f != null) return ("Experimental features", f.name);
  }
  return null;
}

/// What the confirmation calls a setting, in the app's language.
String settingLabel(String key) {
  final t = settingTitleEn(key);
  if (t == null) return tr("Setting without a page ({key})", {"key": key});
  return t.$1.isEmpty ? tr(t.$2) : "${tr(t.$1)} > ${tr(t.$2)}";
}

String _choice(Map<String, String> labels, Object v) => labels["$v"] ?? "$v";

String _onOff(bool on) => on ? tr("On") : tr("Off");

/// A setting's value as its Settings page shows it. [get] reads this phone's stored values
/// (the length unit). A value no page words is shown as stored.
String settingValueShown(String key, Object? v, Object? Function(String) get) {
  if (v == null) return "-";
  if (key == 'disable_ntrip' && v is bool) return _onOff(!v);
  if (key == 'corr_src') return _onOff(v == "usb_radio");
  if (v is bool) return _onOff(v);
  if (v is int) {
    switch (key) {
      case 'reconnect_interval_secs':
        return tr("{n} seconds", {"n": v});
      case 'reconnect_max_tries':
        return giveUpLabel(v);
      case 'rec_interval_s':
        return intervalLabel(v);
      case 'rec_min_speed_kmh':
        return minSpeedLabel(v);
      case 'rec_max_file_mb':
        return maxFileLabel(v);
      case 'rec_space_mb':
        return spaceLabel(v);
      case 'rec_gate_acc_cm':
        return gateAccLabel(v, unit: lenUnitOf(get('len_unit')));
      case 'rec_gate_age_s':
        return gateAgeLabel(v);
      case 'alarm_nofix_s' || 'alarm_rtk_notfixed_s' || 'alarm_ntrip_down_s' || 'alarm_corr_age_s':
        return secsLabel(v);
      case 'alarm_acc_cm':
        return accLabel(v, lenUnitOf(get('len_unit')));
      case 'alarm_pdop' || 'alarm_sats_min':
        return countLabel(v);
      case 'mock_hold_kmh':
        return v == 0 ? tr("Off") : tr("Below {c} km/h", {"c": v});
      case 'mock_course_filter':
        return courseFilterLabel(v);
    }
    return "$v";
  }
  switch (key) {
    case 'source':
      return v == demoSourceId ? "DEMO" : _choice(sourceLabels, v);
    case 'speed_unit':
      return _choice({"auto": tr("Automatic"), "kmh": "km/h", "mph": "mph", "knots": tr("knots")}, v);
    case 'app_theme':
      return _choice(themeLabels, v);
    case 'app_font':
      return _choice(fontLabels, v);
    case 'app_lang':
      return langChoices.contains(v) ? langChoiceText("$v") : "$v";
    case 'coord_format':
      return _choice(coordFormatLabels, v);
    case 'len_unit':
      return _choice(lenUnitLabels, v);
    case 'time_ref':
      return _choice(timeRefLabels, v);
    case 'ntrip_type':
      return v == typeTcp ? tr("TCP stream (no login)") : tr("NTRIP caster");
    case 'ntrip_version':
      return _choice(versionLabels, v);
    case 'ntrip_srv_version':
      return "NTRIP $v.0";
    case 'ntrip_gga_src':
      return _choice(ggaSourceLabels, v);
    case 'ntrip_gga_every':
      return "$v s";
    case 'mock_alt_ref':
      return _choice(altRefLabels, v);
    case 'mock_datum':
      return datumLabel("$v");
    case 'rec_gate_fix':
      return gateFixLabel("$v");
    case 'map_base':
      return baseLabel("$v");
  }
  return "$v";
}
