// What the Dart side writes to the trace (Java's Log, through dlog), BatRay's log rules: errors
// with their stack, the app going to the background and back, pages opened, the connection
// state the person sees, settings changed. One line per change, nothing per event.
import 'dart:ui';

import 'package:flutter/foundation.dart';
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:pref/pref.dart';

import 'channels.dart';

/// The first [n] frames of a stack, one per line.
String stackLines(StackTrace? st, int n) {
  if (st == null) {
    return "";
  }
  return st.toString().split("\n").where((l) => l.trim().isNotEmpty).take(n).join("\n");
}

/// Web addresses in an error say where the person was (a map tile's z/x/y) or what they typed.
/// Only network schemes: file:/// stack frames name the app's own sources and stay.
String maskUrls(String s) => s.replaceAll(RegExp(r'''\b(?:https?|wss?|ntrip|tcp|ftp)://[^\s"'<>]+''', caseSensitive: false), "(url)");

String flutterErrorText(FlutterErrorDetails d) {
  final ctx = d.context == null ? "" : ", ${d.context}";
  final stack = stackLines(d.stack, 8);
  return maskUrls("FLUTTER ERROR: ${d.exceptionAsString()} (${d.library ?? 'flutter'}$ctx)${stack.isEmpty ? '' : '\n$stack'}");
}

String uncaughtText(Object e, StackTrace? st) {
  final stack = stackLines(st, 8);
  return maskUrls("DART UNCAUGHT: $e${stack.isEmpty ? '' : '\n$stack'}");
}

/// How often each error was seen (by its first line); at most [errorKindsMax] kinds.
final Map<String, int> _errorSeen = {};
const int errorKindsMax = 64;

/// An error that repeats (every frame, every event) is written in full the first time, then as
/// one short line at the 10th, 100th, 1000th... time: the trace keeps its earlier lines.
String? errorLogText(String text) {
  // numbers (an index, a size, a count) differ per occurrence: not part of what makes it "the same"
  final first =
      text.split("\n").first.replaceAll(RegExp(r"0x[0-9a-fA-F]+|#[0-9a-f]{5}\b"), "#").replaceAll(RegExp(r"\d+"), "#");
  final key = first.length > 200 ? first.substring(0, 200) : first;
  if (!_errorSeen.containsKey(key) && _errorSeen.length >= errorKindsMax) {
    _errorSeen.clear();
  }
  final n = (_errorSeen[key] ?? 0) + 1;
  _errorSeen[key] = n;
  if (n == 1) {
    return text;
  }
  var p = 10;
  while (p < n) {
    p *= 10;
  }
  return p == n ? "${text.split("\n").first} (seen $n times)" : null;
}

void _logError(String text) {
  final t = errorLogText(text);
  if (t != null) {
    dlog(t);
  }
}

/// A failure on a path that runs per event or per poll (the 2 s check, every engine event):
/// written in full with its stack once, then counted like any repeating error.
void logError(String text, [StackTrace? st]) {
  final stack = stackLines(st, 6);
  _logError(stack.isEmpty ? text : "$text\n$stack");
}

/// Framework errors (a build or layout that threw) and async errors nobody handled go to the
/// trace; the framework's own handler still runs after.
/// flutter_map prints each failed tile's URL (a position) with debugPrint, which reaches logcat
/// in a release build; logcat gets the same mask as the trace. Called once from main().
void installPrintMask() {
  final printer = debugPrint;
  debugPrint = (String? m, {int? wrapWidth}) => printer(m == null ? null : maskUrls(m), wrapWidth: wrapWidth);
}

void installErrorLogging() {
  final framework = FlutterError.onError;
  FlutterError.onError = (d) {
    _logError(flutterErrorText(d));
    framework?.call(d);
  };
  final dispatcher = PlatformDispatcher.instance.onError;
  PlatformDispatcher.instance.onError = (e, st) {
    _logError(uncaughtText(e, st));
    dispatcher?.call(e, st);
    return true; // logged: the app keeps running
  };
}

/// Settings logged only as set / empty: credentials, a position, a host on the person's network
/// (a receiver or their own caster), a mountpoint name, the receiver's address, a file location.
const Set<String> secretSettings = {
  "ntrip_user",
  "ntrip_pass",
  "ntrip_host",
  "ntrip_mountpoint",
  "ref_lat_lon",
  "tcp_host",
  "target_bdaddr",
  "log_bt_rx_log_uri",
  "usb_device_name",
  "demo_uri",
  "demo_name",
  "ble_scan_addr",
  "stored_points", // positions the person stored (session_plot.dart); not logged at all today
  // corrections profiles (WP1): every saved caster with its login, and a typed position
  "ntrip_profiles",
  "ntrip_gga_pos",
  // output to other apps (WP6): a host on the person's network
  "nmea_out_client_host",
  "mock_antenna_height_m", // a typed number (WP7): only "set" in the trace
  // base map (WP19): an address that may hold the person's key, their credit, a file they chose
  "map_custom_url",
  "map_custom_credit",
  "map_file_uri",
  "map_file_name",
  "map_last_view", // where the map was left: a position
  // WP16: a device node the person chose, as usb_device_name
  "serial_path",
  "usb_radio_name",
  // experimental outputs (WP17): a caster with its login and mountpoint, a host on the person's network
  "ntrip_srv_host",
  "ntrip_srv_mount",
  "ntrip_srv_user",
  "ntrip_srv_pass",
  "caster_mount",
  "udp_out_host",
};

String settingLogText(String key, Object? value) {
  if (secretSettings.contains(key)) {
    return "setting: $key = ${value == null || value.toString().isEmpty ? '(empty)' : '(set)'}";
  }
  return "setting: $key = $value";
}

/// Keys the app stores beside appDefaults' (main.dart).
const List<String> otherSettings = [
  "source",
  "target_bdaddr",
  "use_ntrip",
  "ntrip_user",
  "ntrip_pass",
  "ntrip_mountpoint",
  "ref_lat_lon",
  "tcp_host",
  "tcp_port",
  "usb_baud",
  "usb_device_name",
  "usb_product_id",
  "usb_product_name",
  "usb_vendor_id",
  "log_bt_rx_log_uri",
  "usb_port",
  "open_app",
  "open_app_label",
  "demo_uri",
  "demo_name",
  "ble_scan_addr",
  "ble_scan_name",
  // corrections profiles (WP1)
  "ntrip_profiles",
  "ntrip_profile_active",
  "ntrip_type",
  "ntrip_tls",
  "ntrip_version",
  "ntrip_gga",
  "ntrip_gga_src",
  "ntrip_gga_pos",
  // output to other apps (WP6): the TCP client's host
  "nmea_out_client_host",
  "ntrip_gga_every",
  // experimental features (WP13): switches, written with their ids
  "exp_on",
  "exp_ble",
  "exp_usb",
  "exp_tcp",
  "exp_ublox",
  // base map (WP19)
  "map_base",
  "map_custom_url",
  "map_custom_credit",
  "map_file_uri",
  "map_file_name",
  "map_last_view",
  // WP16: experimental switches, a device serial port, a USB serial radio for corrections
  "exp_racebox",
  "exp_ubx_only",
  "exp_usb_radio",
  "exp_serial_port",
  "serial_path",
  "serial_baud",
  "corr_src",
  "usb_radio_name",
  "usb_radio_vid",
  "usb_radio_pid",
  "usb_radio_product",
  "usb_radio_baud",
  "usb_radio_port",
  "exp_out_udp_bt",
  "exp_ntrip_server",
  "exp_ublox_base",
  "exp_septentrio",
  // experimental outputs (WP17): typed values beside appDefaults' (masked above)
  "ntrip_srv_host",
  "ntrip_srv_mount",
  "ntrip_srv_user",
  "ntrip_srv_pass",
];

/// Logs each change of a known setting; returns the remover.
VoidCallback logSettingChanges(BasePrefService p, [Iterable<String> keys = const []]) {
  final all = {...keys, ...otherSettings};
  final listeners = <String, VoidCallback>{};
  for (final k in all) {
    void f() => dlog(settingLogText(k, p.get<Object>(k)));
    listeners[k] = f;
    p.addKeyListener(k, f);
  }
  return () {
    for (final e in listeners.entries) {
      p.removeKeyListener(e.key, e.value);
    }
  };
}

/// The app going to the background and back (Android may stop it in between).
class LifecycleLogger with WidgetsBindingObserver {
  @override
  void didChangeAppLifecycleState(AppLifecycleState state) => dlog("app: ${state.name}");
}

/// Pages opened and closed.
class PageLogger extends NavigatorObserver {
  static String name(Route<dynamic>? r) => r?.settings.name ?? r?.runtimeType.toString() ?? "-";

  @override
  void didPush(Route<dynamic> route, Route<dynamic>? previousRoute) {
    if (route is PageRoute) {
      dlog("page: open ${name(route)}");
    }
  }

  @override
  void didPop(Route<dynamic> route, Route<dynamic>? previousRoute) {
    if (route is PageRoute) {
      dlog("page: close ${name(route)}");
    }
  }
}

/// The screen's facts once at start: what a layout bug needs, nothing personal.
String uiHeader(FlutterView v, String theme, String font) {
  final s = v.physicalSize, r = v.devicePixelRatio;
  return "ui: started, Flutter view ${(s.width / r).round()}x${(s.height / r).round()} dp @${r.toStringAsFixed(2)}, "
      "text scale ${PlatformDispatcher.instance.textScaleFactor.toStringAsFixed(2)}, "
      "locale ${PlatformDispatcher.instance.locale}, look $theme, font $font, debug ${kDebugMode ? 'yes' : 'no'}";
}
