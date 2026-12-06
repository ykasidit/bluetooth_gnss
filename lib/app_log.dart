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

String flutterErrorText(FlutterErrorDetails d) {
  final ctx = d.context == null ? "" : ", ${d.context}";
  final stack = stackLines(d.stack, 8);
  return "FLUTTER ERROR: ${d.exceptionAsString()} (${d.library ?? 'flutter'}$ctx)${stack.isEmpty ? '' : '\n$stack'}";
}

String uncaughtText(Object e, StackTrace? st) {
  final stack = stackLines(st, 8);
  return "DART UNCAUGHT: $e${stack.isEmpty ? '' : '\n$stack'}";
}

/// Framework errors (a build or layout that threw) and async errors nobody handled go to the
/// trace; the framework's own handler still runs after.
void installErrorLogging() {
  final framework = FlutterError.onError;
  FlutterError.onError = (d) {
    dlog(flutterErrorText(d));
    framework?.call(d);
  };
  final dispatcher = PlatformDispatcher.instance.onError;
  PlatformDispatcher.instance.onError = (e, st) {
    dlog(uncaughtText(e, st));
    dispatcher?.call(e, st);
    return true; // logged: the app keeps running
  };
}

/// Settings logged only as set / empty: credentials, a position, a host on the person's network,
/// the receiver's address, a file location.
const Set<String> secretSettings = {
  "ntrip_user", "ntrip_pass", "ref_lat_lon", "tcp_host", "target_bdaddr", "log_bt_rx_log_uri", "usb_device_name",
};

String settingLogText(String key, Object? value) {
  if (secretSettings.contains(key)) {
    return "setting: $key = ${value == null || value.toString().isEmpty ? '(empty)' : '(set)'}";
  }
  return "setting: $key = $value";
}

/// Keys the app stores beside appDefaults' (main.dart).
const List<String> otherSettings = [
  "source", "target_bdaddr", "use_ntrip", "ntrip_user", "ntrip_pass", "ntrip_mountpoint", "ref_lat_lon",
  "tcp_host", "tcp_port", "usb_baud", "usb_device_name", "usb_product_id", "usb_product_name", "usb_vendor_id",
  "log_bt_rx_log_uri",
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
