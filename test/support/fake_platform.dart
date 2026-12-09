// Test support: the Android side of the app as fakes (method channel, event channels,
// wake lock, shared preferences) and the long-run receiver (truth = sine waves of time,
// as android/app/src/test/.../longrun_sim.java).
// ignore_for_file: depend_on_referenced_packages -- transitive packages, faked for tests only
import 'dart:developer';
import 'dart:io';
import 'dart:math';
import 'dart:typed_data';

import 'package:bluetooth_gnss/instrument.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:flutter/services.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:vm_service/vm_service.dart' show HeapSnapshotGraph;
import 'package:wakelock_plus/wakelock_plus.dart';
import 'package:wakelock_plus_platform_interface/wakelock_plus_platform_interface.dart';

const engineChannel = MethodChannel("com.clearevo.bluetooth_gnss/engine");
const engineEvents = EventChannel("com.clearevo.bluetooth_gnss/engine_events");
const settingsEvents = EventChannel("com.clearevo.bluetooth_gnss/settings_events");

const _pathProvider = MethodChannel("plugins.flutter.io/path_provider");

class FakeWake extends WakelockPlusPlatformInterface {
  bool on = false;
  int calls = 0;
  @override
  Future<void> toggle({required bool enable}) async {
    calls++;
    on = enable;
  }

  @override
  Future<bool> get enabled async {
    calls++;
    return on;
  }
}

/// MainActivity + the service, as far as Dart can see them.
/// install() inside the test body: flutter_test binds the stream handlers to the calling zone.
class FakePlatform {
  bool btConnected = false;
  bool connecting = false;

  /// The service's auto-reconnect loop is alive (between two tries).
  bool autoReconnecting = false;
  bool ntripConnected = false;
  int ntripCount = 0;
  String? ntripReason; // why corrections do not flow, as the service says it (ntrip_status)
  Map<String, Object?> ntripStatusExtra = {}; // bytes, rate_bps, up_s, last_data_s, types ...
  Map<String, Object?> nmeaOutStatus = {"server": "off", "client": "off"}; // nmea_out_status (Output status page)
  String? ntripImportLink; // an ntrip:// link the activity was opened with (take_ntrip_import)
  Map<String, Object?> alarmStatusMap = {"active": <Object?>[], "silenced": false}; // alarm_status
  Map<String, String> bdMap = {"00:11:22:33:44:55": "SIM GNSS"};
  Map<String, int> bdClass = {}; // BluetoothClass major per address; default uncategorized
  Map<String, bool> bdSpp = {};
  Map<String, int> bdType = {}; // BluetoothDevice.getType(): 1 classic (default), 2 LE only, 3 dual
  List<String> permissionsMissing = [];
  bool permissionsAsked = false, permissionsBlocked = false;
  bool bluetoothOn = true, mockApp = true, devOptions = true;
  bool? batteryIgnored = true; // battery_optimization_ignored (WP7); null = the call fails
  String lastEndReason = "";
  int lastEndTs = 0;
  Map<String, Object?> deviceInfo = {"manufacturer": "Google", "brand": "google", "model": "Pixel 8", "release": "16", "sdk": 36, "props": <String, String>{}};
  final List<String> opened = [];
  final Map<String, int> calls = {};
  final Map<String, Object?> lastArgs = {}; // the arguments of the last call per method
  int dlogCount = 0;
  final Map<String, int> dlogKinds = {}; // by the first 28 characters
  final List<String> dlogTail = []; // last few only
  final List<String> toasts = [];
  String? demoSession; // the running session's own answer; null = an older Java side
  File? traceFile; // dlog lines go here, as Java's Log does
  int traceWrites = 0;
  bool bound = true; // MainActivity.onStop() unbinds: no events to a stopped activity
  final Directory cacheDir = Directory.systemTemp.createTempSync("btgnss_cache");
  int engineListens = 0, engineCancels = 0, settingsListens = 0, settingsCancels = 0;
  MockStreamHandlerEventSink? engineSink, settingsSink;
  final FakeWake wake = FakeWake();
  int connectCalls = 0, disconnectCalls = 0;
  Map<Object?, Object?>? lastConnectArgs;
  List<Map<String, Object?>> usbDevices = []; // list_usb_devices
  List<Map<String, Object?>> serialPorts = []; // list_serial_ports (WP16): {path, open_to_apps}
  bool usbAllow = true; // the answer to Android's USB permission dialog
  int freeBytes = 64 << 30; // usable_bytes: free space where the log share file goes
  Map<Object?, Object?>? lastLiveArgs; // the last setLiveArgs from Dart
  final Set<String> failing = {}; // methods that throw PlatformException, as a stuck Java side would

  // the Receiver data page's tap (rx_tap.java): lines waiting for the next poll
  bool rxTapOpen = false;
  int rxTapOpens = 0, rxTapCloses = 0, rxPolls = 0;
  final List<Map<String, Object?>> rxPending = [];
  int rxDroppedBytes = 0;
  bool rxWritable = true; // false = a Bluetooth LE link
  final List<(Uint8List, String)> rxSent = [];
  void Function(Uint8List data)? rxOnSend; // a receiver that answers a write (u-blox ACKs)
  Object? rxPickReply; // rx_pick_file's answer: null = cancelled
  bool? rxLogOn; // the last rx_log_set
  bool? recPaused; // the last rec_pause (WP5 recording)
  Map<String, Object?>? sessionInfo; // session_info's answer, null = no service

  /// Holds a call until its future ends (a Java side that answers late); null = answer at once.
  Future<void>? Function(String method)? hold;

  /// One line from the receiver, as rx_tap.poll_map hands it over.
  void rxLine(String kind, String id, String text, {String info = "", int cs = 0, int ts = 0}) =>
      rxPending.add({"k": kind, "id": id, "t": text, "i": info, "ts": ts, "cs": cs, "n": text.length});

  // connection reach (WP8)
  Map<String, Object?> bleScanAnswer = {"devices": <Object?>[]}; // ble_scan's {devices, problem}
  List<Map<String, Object?>> launchableApps = []; // list_launchable_apps: {package, label}
  Map<String, Object?>? demoPick; // pick_demo_file's answer ({uri, name}), null = cancelled
  String? appLang; // the last set_app_lang
  Map<Object?, Object?>? experimental; // the last set_experimental ({on, ids})
  // map layers (WP12)
  Map<String, Object?>? trackPick; // pick_track_file's answer ({path, name} or {error}), null = cancelled
  Map<String, Object?>? trackImport; // take_track_import: a file opened with or shared to the app
  Map<Object?, Object?>? rxLogTypes; // the file types the last rx_log_set sent
  // base map (WP19)
  Map<String, Object?>? mapPick; // pick_map_file's answer ({uri, name}), null = cancelled
  Map<String, Object?>? mapOpen; // open_map_file's answer ({path, size}), null = not opened
  Map<String, Object?>? settingsPick; // pick_settings_file's answer ({text} or {error}), null = cancelled
  Map<String, Object?> managedConfig = {}; // managed_config: what a device manager set

  int get methodCalls => calls.values.fold(0, (a, b) => a + b);

  void install() {
    final m = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    m.setMockMethodCallHandler(engineChannel, _onCall);
    m.setMockStreamHandler(
        engineEvents,
        MockStreamHandler.inline(onListen: (args, sink) {
          engineListens++;
          engineSink = sink;
        }, onCancel: (args) {
          engineCancels++;
          engineSink = null;
        }));
    m.setMockStreamHandler(
        settingsEvents,
        MockStreamHandler.inline(onListen: (args, sink) {
          settingsListens++;
          settingsSink = sink;
        }, onCancel: (args) {
          settingsCancels++;
          settingsSink = null;
        }));
    wakelockPlusPlatformInstance = wake;
    // flutter_map's tile cache asks path_provider
    m.setMockMethodCallHandler(_pathProvider, (call) async => cacheDir.path);
  }

  void uninstall() {
    final m = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    m.setMockMethodCallHandler(engineChannel, null);
    m.setMockStreamHandler(engineEvents, null);
    m.setMockStreamHandler(settingsEvents, null);
    m.setMockMethodCallHandler(_pathProvider, null);
    if (cacheDir.existsSync()) {
      cacheDir.deleteSync(recursive: true);
    }
  }

  Future<Object?> _onCall(MethodCall call) async {
    calls[call.method] = (calls[call.method] ?? 0) + 1;
    lastArgs[call.method] = call.arguments;
    final wait = hold?.call(call.method);
    if (wait != null) {
      await wait;
    }
    if (failing.contains(call.method)) {
      throw PlatformException(code: "error", message: "${call.method} failed in a fake, attempt ${calls[call.method]}");
    }
    switch (call.method) {
      case "dlog":
        dlogCount++;
        final msg = (call.arguments as Map<Object?, Object?>)["msg"] as String;
        final kind = msg.length > 28 ? msg.substring(0, 28) : msg;
        if (dlogKinds.length < 200 || dlogKinds.containsKey(kind)) {
          dlogKinds[kind] = (dlogKinds[kind] ?? 0) + 1;
        }
        dlogTail.add(msg);
        if (dlogTail.length > 20) {
          dlogTail.removeAt(0);
        }
        trace("D:btgnss_ui: ${msg.trim()}\n");
        return 0;
      case "toast":
        toasts.add((call.arguments as Map<Object?, Object?>)["msg"] as String);
        if (toasts.length > 50) {
          toasts.removeAt(0);
        }
        return 0;
      case "is_bt_connected":
        return btConnected;
      case "is_ntrip_connected":
        return ntripConnected;
      case "get_ntrip_cb_count":
        return ntripCount;
      case "nmea_out_status":
        return nmeaOutStatus;
      case "ntrip_status":
        return {
          "connected": ntripConnected,
          "count": ntripCount,
          if (!ntripConnected && ntripReason != null) "reason": ntripReason,
          ...ntripStatusExtra,
        };
      case "alarm_status":
        return alarmStatusMap;
      case "set_alarms":
        return true;
      case "alarm_silence":
        alarmStatusMap = {...alarmStatusMap, "silenced": true};
        return true;
      case "take_ntrip_import":
        final l = ntripImportLink;
        ntripImportLink = null;
        return l;
      case "take_track_import":
        final t = trackImport;
        trackImport = null;
        return t;
      case "pick_track_file":
        return trackPick;
      case "pick_map_file":
        return mapPick;
      case "open_map_file":
        return mapOpen;
      case "pick_settings_file":
        return settingsPick;
      case "managed_config":
        return managedConfig;
      case "is_conn_thread_alive":
        return connecting;
      case "demo_session":
        return demoSession;
      case "is_auto_reconnecting":
        return autoReconnecting;
      case "session_info": // the running session's own word (R4-A2, R4-A3)
        return sessionInfo;
      case "check_permissions_not_granted":
        return permissionsMissing;
      case "permissions_state":
        return {"missing": permissionsMissing, "asked": permissionsAsked, "blocked": permissionsBlocked};
      case "request_permissions":
        permissionsAsked = true;
        return true;
      case "get_bd_list":
        return [
          for (final e in bdMap.entries)
            {"addr": e.key, "name": e.value, "major_class": bdClass[e.key] ?? 0x1F00, "spp": bdSpp[e.key] ?? true, "type": bdType[e.key] ?? 1}
        ];
      case "get_last_end":
        return {"reason": lastEndReason, "ts": lastEndTs};
      case "clear_last_end":
        lastEndReason = "";
        lastEndTs = 0;
        return true;
      case "device_info":
        return deviceInfo;
      case "dev_options_enabled":
        return devOptions;
      case "open_app_settings":
      case "request_enable_bluetooth":
      case "open_device_info_settings":
      case "open_phone_developer_settings":
      case "open_phone_blueooth_settings":
      case "open_battery_optimization_settings":
        opened.add(call.method);
        return true;
      case "is_bluetooth_on":
        return bluetoothOn;
      case "usable_bytes":
        return freeBytes;
      case "list_usb_devices":
        return [for (final d in usbDevices) Map<String, Object?>.from(d)];
      case "list_serial_ports":
        return [for (final d in serialPorts) Map<String, Object?>.from(d)];
      case "request_usb_permission":
        final name = (call.arguments as Map<Object?, Object?>)["name"];
        for (final d in usbDevices) {
          if (d["name"] == name && usbAllow) {
            d["has_permission"] = true;
            return true;
          }
        }
        return false;
      case "is_mock_location_enabled":
        return mockApp;
      case "battery_optimization_ignored":
        if (batteryIgnored == null) {
          throw PlatformException(code: "x", message: "no PowerManager");
        }
        return batteryIgnored;
      case "is_location_enabled":
      case "is_coarse_location_enabled":
        return true;
      case "get_bd_map":
        return bdMap;
      case "get_log_dir":
        return traceFile?.parent.path ?? "";
      case "connect":
        connectCalls++;
        lastConnectArgs = call.arguments as Map<Object?, Object?>;
        connecting = true;
        return true;
      case "disconnect":
        disconnectCalls++;
        btConnected = false;
        connecting = false;
        autoReconnecting = false;
        return 0;
      case "clear_trace_file":
        traceFile?.writeAsStringSync("", flush: true);
        return true;
      case "rx_tap_open":
        rxTapOpen = true;
        rxTapOpens++;
        return true;
      case "rx_tap_close":
        rxTapOpen = false;
        rxTapCloses++;
        rxPending.clear();
        return true;
      case "rx_tap_poll":
        rxPolls++;
        rxTapOpen = true;
        final lines = List.of(rxPending);
        rxPending.clear();
        final d = rxDroppedBytes;
        rxDroppedBytes = 0;
        return {"lines": lines, "dropped_bytes": d, "dropped_lines": 0, "connected": btConnected, "writable": btConnected && rxWritable};
      case "rx_send":
        final a = call.arguments as Map<Object?, Object?>;
        final data = a["data"] as Uint8List;
        if (!btConnected) return "not_connected";
        if (!rxWritable) return "no_writes";
        if (data.isEmpty || data.length > 64 * 1024) return "bad_size";
        rxSent.add((data, a["kind"] as String));
        rxOnSend?.call(data);
        return "sent";
      case "rx_log_set":
        rxLogOn = (call.arguments as Map<Object?, Object?>)["on"] as bool;
        rxLogTypes = (call.arguments as Map<Object?, Object?>)["types"] as Map<Object?, Object?>?;
        return btConnected;
      case "rec_pause":
        recPaused = (call.arguments as Map<Object?, Object?>)["on"] as bool;
        return btConnected && rxLogOn != false;
      case "rx_pick_file":
        return rxPickReply;
      case "settings_args": // the settings a start from outside the app uses (R15-B1)
        return true;
      case "setLiveArgs":
        lastLiveArgs = call.arguments as Map<Object?, Object?>;
        return 0;
      case "ble_scan":
        return bleScanAnswer;
      case "list_launchable_apps":
        return [for (final a in launchableApps) Map<String, Object?>.from(a)];
      case "pick_demo_file":
        return demoPick;
      case "set_app_lang": // Java keeps it for notifications and toasts (ui_text)
        appLang = (call.arguments as Map<Object?, Object?>)["lang"] as String?;
        return 0;
      case "set_experimental": // Java keeps the switches for starts with the app closed (WP13)
        experimental = Map<Object?, Object?>.from(call.arguments as Map<Object?, Object?>);
        return 0;
    }
    return null;
  }

  /// what Log.append_logfile() does. With [deferTrace] the lines reach the file at
  /// flushTrace(): a widget test moves the clock in steps, and real file IO only runs between
  /// the steps, so the test decides when the file changes (never under several pending polls).
  bool deferTrace = false;
  final StringBuffer _pendingTrace = StringBuffer();

  void trace(String lines) {
    traceWrites++;
    if (deferTrace) {
      _pendingTrace.write(lines);
    } else {
      traceFile?.writeAsStringSync(lines, mode: FileMode.append, flush: true);
    }
  }

  bool get tracePending => _pendingTrace.isNotEmpty;

  /// true when lines were written
  bool flushTrace() {
    if (_pendingTrace.isEmpty) {
      return false;
    }
    traceFile?.writeAsStringSync(_pendingTrace.toString(), mode: FileMode.append, flush: true);
    _pendingTrace.clear();
    return true;
  }

  /// One engine event, through the platform codec as EventSink.success() from Java
  /// (nothing is sent while Dart is not listening, as MainActivity does).
  void send(Map<String, Object?> ev) {
    if (engineSink != null && bound) {
      _toDart(engineEvents.name, ev);
    }
  }

  void sendSettings(Map<String, Object?> ev) {
    if (settingsSink != null) {
      _toDart(settingsEvents.name, ev);
    }
  }

  static void _toDart(String channel, Object? ev) {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .handlePlatformMessage(channel, const StandardMethodCodec().encodeSuccessEnvelope(ev), null);
  }
}

bool _prefDone = false;

/// Every experimental feature on (WP13): for tests of those features themselves.
const Map<String, Object> expAllOn = {
  "exp_on": true,
  "exp_ble": true,
  "exp_usb": true,
  "exp_tcp": true,
  "exp_ublox": true,
  // WP16
  "exp_racebox": true,
  "exp_ubx_only": true,
  "exp_usb_radio": true,
  "exp_serial_port": true,
  // WP17
  "exp_out_udp_bt": true,
  "exp_ntrip_server": true,
  "exp_ublox_base": true,
  "exp_septentrio": true,
};

/// main()'s prefService, over the shared_preferences test fake.
Future<void> initPrefs([Map<String, Object> values = const {}]) async {
  SharedPreferences.setMockInitialValues({
    for (final e in values.entries) "pref_${e.key}": e.value,
  });
  if (!_prefDone) {
    app.prefService = await PrefServiceShared.init(prefix: "pref_");
    _prefDone = true;
  }
  for (final e in values.entries) {
    await app.prefService.set(e.key, e.value);
  }
}

// ---- the long-run receiver (longrun_sim.java) ----

const double simDay = 86400, simMonth = 30 * simDay, _tau = 2 * pi;

class Truth {
  double lat = 0, lon = 0, altMsl = 0, geoid = 0, hdop = 0, pdop = 0, vdop = 0, speedKn = 0, course = 0;
  int nSats = 0;
  bool valid = true;
}

double _q(double v, double unit) => (v / unit).round() * unit;

final Float32List _f32buf = Float32List(1);

/// what an f32 of the parser becomes in a JSON double
double f32(double v) {
  _f32buf[0] = v;
  return _f32buf[0];
}

double _qDeg(double d) {
  final a = d.abs();
  final deg = a.truncate();
  final min = ((a - deg) * 60 * 1e6).round() / 1e6;
  final v = deg + min / 60;
  return d < 0 ? -v : v;
}

Truth truthAt(double t) {
  final r = Truth();
  final lat = 10 * sin(_tau * t / simMonth) + 0.01 * sin(_tau * t / 600);
  var lon = 180 + 0.5 * sin(_tau * t / simDay) + 0.01 * cos(_tau * t / 600);
  if (lon > 180) {
    lon -= 360;
  }
  r.lat = _qDeg(lat);
  r.lon = _qDeg(lon);
  r.altMsl = _q(30 + 80 * sin(_tau * t / 7200), 0.001);
  r.geoid = _q(20 + 10 * sin(_tau * t / simDay), 0.001);
  final s = sin(_tau * t / 300);
  r.hdop = _q(0.6 + 2.0 * s * s, 0.01);
  r.vdop = _q(r.hdop + 0.3, 0.01);
  r.pdop = _q(r.hdop + 0.6, 0.01);
  r.nSats = 8 + (4 * sin(_tau * t / 900)).round();
  r.speedKn = _q(20 + 15 * sin(_tau * t / 1800), 0.001);
  r.course = _q((t * 0.7) % 360, 0.01);
  r.valid = (t % (6 * 3600)) >= 30; // a 30 s tunnel every 6 h: void RMC
  return r;
}

/// every 8 h the receiver is off for 5 s
bool receiverOff(double t) {
  final m = t % (8 * 3600);
  return m >= 4 * 3600 && m < 4 * 3600 + 5;
}

const double simCep = 4.0;

/// The service side of one RMC: the Rust parser state (put_param: key, ANY_key, key_ts,
/// key_count) plus what setMock() adds for a usable fix. Types as StandardMessageCodec
/// delivers them (Integer/Long -> int, Double/Float -> double).
class JavaSide {
  int n = 0; // RMC count since connect (the parser is reset on connect)
  // a void RMC ("V") that still carries the position, as longrun_sim.java's receiver sends
  // (the parser then keeps lat/lon in its state); false: empty fields, lat/lon null
  bool voidCarriesPosition = true;
  // the parser's satellite list and positions by system, once per GSV cycle (every 10th event)
  bool sendSats = false;

  void reset() {
    n = 0;
  }

  void _put(Map<String, Object?> m, String talker, String p, Object? v, int now) {
    final key = talker.isEmpty ? p : "${talker}_$p";
    m[key] = v;
    m["ANY_$p"] = v;
    m["${key}_ts"] = now;
    m["${key}_count"] = n;
  }

  /// simT: seconds since the start; gnssMs: receiver time; nowMs: the phone's clock
  Map<String, Object?> event(double simT, int gnssMs, int nowMs) {
    final r = truthAt(simT);
    n++;
    final m = <String, Object?>{};
    m["GN_GGA_count"] = n;
    m["GN_GSA_count"] = n;
    m["GN_RMC_count"] = n;
    m["GN_VTG_count"] = n;
    for (final tk in const ["GP", "GL", "GA", "GB"]) {
      m["${tk}_GSV_count"] = 3 * (n ~/ 10 + 1);
      _put(m, tk, "n_sats_in_view", 12, nowMs);
    }
    _put(m, "GN", "fix_quality", r.valid ? "Gps" : "Invalid", nowMs);
    _put(m, "GN", "n_sats_used", r.nSats, nowMs);
    _put(m, "GN", "rmc_ts", gnssMs, nowMs);
    _put(m, "", "fix_type", "RMC", nowMs);
    _put(m, "", "status", r.valid ? "Autonomous" : "Invalid", nowMs);
    final double? lat = r.valid || voidCarriesPosition ? r.lat : null;
    final double? lon = r.valid || voidCarriesPosition ? r.lon : null;
    _put(m, "", "lat", lat, nowMs);
    _put(m, "", "lon", lon, nowMs);
    _put(m, "", "alt", f32(r.altMsl), nowMs);
    _put(m, "", "geoidal_height", f32(r.geoid), nowMs);
    _put(m, "", "n_sats_used", r.nSats, nowMs);
    _put(m, "", "ellipsoidal_height", f32(r.altMsl + r.geoid), nowMs);
    _put(m, "", "vdop", f32(r.vdop), nowMs);
    _put(m, "", "hdop", f32(r.hdop), nowMs);
    _put(m, "", "pdop", f32(r.pdop), nowMs);
    _put(m, "", "speed_over_ground", f32(r.speedKn), nowMs);
    _put(m, "", "true_course", f32(r.course), nowMs);
    if (sendSats && n % 10 == 1) {
      m["sats"] = [
        for (final (i, tk) in const ["GP", "GL", "GA", "GB"].indexed)
          for (var k = 0; k < 6; k++)
            {
              "sys": tk,
              "prn": (const [3, 68, 11, 21])[i] + k * 2,
              "el": ((k * 17 + i * 11 + simT / 60) % 85).roundToDouble(),
              "az": ((k * 61 + i * 37 + simT / 30) % 360).roundToDouble(),
              "cn0": 22.0 + ((k * 7 + i * 5) % 26),
              "used": k < 4,
            }
      ];
      m["pos_by_sys"] = {
        "GN": [r.lat, r.lon],
        "GP": [r.lat + 0.000012, r.lon - 0.000009],
        "GL": [r.lat - 0.000020, r.lon + 0.000015],
        "GA": [r.lat + 0.000004, r.lon + 0.000006],
      };
    }
    if (r.valid) {
      _setMock(m, r, gnssMs, nowMs); // fix_from_params() is null for a void RMC
    }
    return m;
  }


  // bluetooth_gnss_service.setMock(): offsets 0, system time, test providers registered
  void _setMock(Map<String, Object?> m, Truth r, int gnssMs, int nowMs) {
    final alt = f32(r.altMsl + r.geoid);
    final speedMs = f32(f32(r.speedKn) * 0.514444); // (float) speed_m_s
    final hdop = f32(r.hdop), course = f32(r.course);
    m["mock_location_system_ts"] = nowMs;
    m["mock_location_gnss_ts"] = gnssMs;
    m["mock_location_timestamp_use_system_time"] = true;
    m["mock_location_base_ts"] = nowMs;
    m["mock_timestamp_offset_secs"] = 0.0;
    m["mock_location_set_ts"] = nowMs;
    m["mock_location_base_lat"] = r.lat;
    m["mock_location_base_lon"] = r.lon;
    m["mock_location_base_alt"] = alt;
    m["mock_lat_offset_meters"] = 0.0;
    m["mock_lon_offset_meters"] = 0.0;
    m["mock_alt_offset_meters"] = 0.0;
    m["mock_location_set_lat"] = r.lat;
    m["mock_location_set_lon"] = r.lon;
    m["mock_location_set_accuracy"] = f32(hdop * simCep);
    m["mock_location_set_vaccuracy"] = f32(f32(r.vdop) * simCep);
    m["mock_location_set_alt"] = alt;
    m["mock_location_gnss_bearing"] = course;
    m["mock_location_set_bearing"] = speedMs > 0.5 ? course : null;
    m["intent_pos_broadcast_ts"] = nowMs;
    m["hdop"] = hdop;
    m["location_from_talker"] = "";
    m["lat"] = r.lat;
    m["lon"] = r.lon;
    m["alt"] = alt;
    m["alt_type"] = "ellipsoidal";
    m["bearing_degrees"] = course;
    m["speed_m_s"] = speedMs;
    m["speed_kmh"] = speedMs * 3.6;
    m["speed_mph"] = speedMs * 2.23694;
    m["n_sats"] = r.nSats;
    m["accuracy"] = f32(hdop * simCep);
    // status_readouts.put_accuracy: no GST / PUBX from this receiver, so DOP x CEP
    m["accuracy_h_m"] = hdop * simCep;
    m["accuracy_h_src"] = "HDOP x CEP";
    m["accuracy_v_m"] = f32(r.vdop) * simCep;
    m["accuracy_v_src"] = "VDOP x CEP";
    m["accuracy_3d_m"] = sqrt(pow(hdop * simCep, 2) + pow(f32(r.vdop) * simCep, 2));
    m["logfile_folder"] = "/storage/emulated/0/Android/data/com.clearevo.bluetooth_gnss/files";
    m["logfile_trace"] = "app_trace.txt";
    m["logfile_trace_n_bytes"] = 123456 + n;
  }
}

/// The text of the value beside a row title on the connected screen.
String rowValue(WidgetTester tester, String title) {
  // instrument readouts: the value, signed again from its hemisphere unit (S/W negative)
  final ro = find.ancestor(of: find.text(title), matching: find.byType(Readout));
  if (ro.evaluate().isNotEmpty) {
    final r = tester.widget<Readout>(ro.first);
    if (r.unit == "S" || r.unit == "W") return "-${r.value}";
    return r.value;
  }
  final big = find.ancestor(of: find.text(title), matching: find.byType(BigReadout));
  if (big.evaluate().isNotEmpty) {
    return tester.widget<BigReadout>(big.first).value;
  }
  final row = find.ancestor(of: find.text(title), matching: find.byType(Row)).first;
  final texts = tester.widgetList<Text>(find.descendant(of: row, matching: find.byType(Text))).toList();
  return texts.last.data ?? "";
}

/// Lengths of the growable-list fields of the one live instance of [className], read from a
/// heap snapshot (private State fields cannot be reached from a test otherwise).
Map<String, int> listFieldLengths(String className) {
  final dir = Directory.systemTemp.createTempSync("btgnss_heap");
  try {
    final f = "${dir.path}/heap.bin";
    NativeRuntime.writeHeapSnapshotToFile(f);
    final g = HeapSnapshotGraph.fromChunks([ByteData.sublistView(File(f).readAsBytesSync())]);
    final ret = <String, int>{};
    for (final o in g.objects) {
      final c = g.classes[o.classId];
      if (c.name != className) {
        continue;
      }
      for (final fld in c.fields) {
        final t = g.objects[o.references[fld.index]];
        if (g.classes[t.classId].name == "_GrowableList") {
          final len = g.objects[t.references[1]].data;
          if (len is int) {
            ret[fld.name] = max(ret[fld.name] ?? 0, len);
          }
        }
      }
    }
    return ret;
  } finally {
    dir.deleteSync(recursive: true);
  }
}

/// Shallow bytes and instance count per class (classes of 64 KB and more), counting only objects
/// reachable from the roots without passing through the test runner's stack chains: `flutter test`
/// always runs with --chain-stack-traces, which keeps a node (and what its trace captured) per
/// async step of the long loop - tens of MB a day that are not the app's.
Map<String, (int, int)> heapByClass() {
  final dir = Directory.systemTemp.createTempSync("btgnss_heap");
  try {
    final f = "${dir.path}/heap.bin";
    NativeRuntime.writeHeapSnapshotToFile(f);
    final g = HeapSnapshotGraph.fromChunks([ByteData.sublistView(File(f).readAsBytesSync())]);
    final chain = <int>{
      for (var i = 0; i < g.classes.length; i++)
        if (g.classes[i].name == "_Node" || g.classes[i].name == "LazyTrace") i,
    };
    final seen = List<bool>.filled(g.objects.length, false);
    final stack = <int>[1]; // 0 is the sentinel, 1 the root
    seen[1] = true;
    while (stack.isNotEmpty) {
      final o = g.objects[stack.removeLast()];
      if (chain.contains(o.classId)) {
        continue;
      }
      for (final r in o.references) {
        if (r > 0 && r < seen.length && !seen[r]) {
          seen[r] = true;
          stack.add(r);
        }
      }
    }
    final bytes = <int, int>{}, n = <int, int>{};
    for (var i = 1; i < g.objects.length; i++) {
      if (!seen[i] || chain.contains(g.objects[i].classId)) {
        continue;
      }
      final o = g.objects[i];
      bytes[o.classId] = (bytes[o.classId] ?? 0) + o.shallowSize;
      n[o.classId] = (n[o.classId] ?? 0) + 1;
    }
    final ret = <String, (int, int)>{};
    for (final e in bytes.entries) {
      if (e.value >= 65536) {
        final c = g.classes[e.key];
        final name = "${c.name}@${c.libraryName}";
        final old = ret[name] ?? (0, 0);
        ret[name] = (old.$1 + e.value, old.$2 + n[e.key]!);
      }
    }
    return ret;
  } finally {
    dir.deleteSync(recursive: true);
  }
}

/// The classes that grew most between two heapByClass() results, as text.
String heapGrowth(Map<String, (int, int)> a, Map<String, (int, int)> b, [int top = 8]) {
  final d = <String, int>{
    for (final e in b.entries) e.key: e.value.$1 - (a[e.key]?.$1 ?? 0),
  };
  final keys = d.keys.toList()..sort((x, y) => d[y]!.compareTo(d[x]!));
  final total = b.values.fold(0, (s, v) => s + v.$1) - a.values.fold(0, (s, v) => s + v.$1);
  return "total ${(total / 1048576).toStringAsFixed(1)} MB; " +
      keys.take(top).map((k) => "$k +${(d[k]! / 1024).round()} KB (${b[k]!.$2 - (a[k]?.$2 ?? 0)} objects)").join(", ");
}

/// Lets real file IO finish inside a widget test (fake clock): no simulated time passes.
Future<void> settleIo(WidgetTester tester, [int rounds = 12]) async {
  for (var i = 0; i < rounds; i++) {
    await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 4)));
    await tester.pump();
  }
}

/// Component rebuilds by widget type while [body] runs.
Future<Map<String, int>> countRebuilds(Future<void> Function() body) async {
  final counts = <String, int>{};
  final old = debugOnRebuildDirtyWidget;
  debugOnRebuildDirtyWidget = (Element e, bool builtOnce) {
    final k = e.widget.runtimeType.toString();
    counts[k] = (counts[k] ?? 0) + 1;
  };
  try {
    await body();
  } finally {
    debugOnRebuildDirtyWidget = old;
  }
  return counts;
}

/// Opens every ExpansionTile on screen once (the connected screen keeps its details folded).
/// The view is made tall first so the lazily built list holds every card and row.
Future<void> expandAll(WidgetTester tester) async {
  final w = tester.view.physicalSize.width;
  tester.view.physicalSize = Size(w, 16000);
  await tester.pump();
  final done = <Widget>{};
  for (var round = 0; round < 4; round++) {
    var opened = 0;
    for (final e in find.byType(ExpansionTile).evaluate().toList()) {
      final tile = e.widget as ExpansionTile;
      if (!done.add(tile.title)) continue;
      final head = find.descendant(of: find.byWidget(tile), matching: find.byType(ListTile)).first;
      await tester.tap(head, warnIfMissed: false);
      opened++;
    }
    await tester.pump(const Duration(milliseconds: 400));
    if (opened == 0) break;
  }
}

/// Opens [label] from the app's menu: the drawer on a phone, the side menu on a wide screen.
/// A page pushed earlier is closed first. "Connect" only goes back to the main screen.
Future<void> openMenuItem(WidgetTester tester, String label) async {
  final nav = tester.state<NavigatorState>(find.byType(Navigator).first);
  if (nav.canPop()) {
    nav.pop();
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
  }
  if (label == "Connect") return;
  final drawerButton = find.byTooltip("Open navigation menu");
  if (drawerButton.evaluate().isNotEmpty) {
    await tester.tap(drawerButton);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
  }
  // a long drawer at large text scrolls, and builds its items lazily
  final drawerList = find.descendant(of: find.byType(Drawer), matching: find.byType(Scrollable));
  if (find.text(label).evaluate().isEmpty && drawerList.evaluate().isNotEmpty) {
    await tester.scrollUntilVisible(find.text(label), 100, scrollable: drawerList.first);
  }
  await tester.ensureVisible(find.text(label).last);
  await tester.pump();
  await tester.tap(find.text(label).last);
  await tester.pump();
  await tester.pump(const Duration(milliseconds: 400));
}
