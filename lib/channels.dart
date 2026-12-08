import 'dart:async';

import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/map_screen.dart';
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:latlong2/latlong.dart';
import 'package:pref/pref.dart';

import 'connection_reach.dart';
import 'const.dart';
import 'gnss_view.dart';
import 'ui_logic.dart';

/// What other apps get now, for the big status block.
final ValueNotifier<(SendState, double)> sendStateNotifier = ValueNotifier((SendState.waiting, 0));

/// The send state last written to the trace. "stale" is written only once it lasts
/// [staleLogSecs]: a receiver with a 3-5 s fix interval goes sending / stale on every fix.
/// A change away from a state that held under [sendSteadySecs] (not the first since the
/// last steady one) is counted, not written: a receiver at the edge of a fix flips
/// sending / noFix every few seconds (L4-D1).
SendState _loggedSend = SendState.waiting;
SendState _sendPrev = SendState.waiting;
DateTime _sendSince = DateTime.fromMillisecondsSinceEpoch(0);
const double staleLogSecs = 30;
const int sendSteadySecs = 30;
int _sendFlaps = 0;

void _logSend((SendState, double) v) {
  if (v.$1 == _loggedSend) {
    // after counted flips, the state it settles in is written once it holds (L5-D1)
    if (_sendFlaps > 0 && DateTime.now().difference(_sendSince).inSeconds >= sendSteadySecs) {
      _sendFlaps = 0;
      dlog("send state: ${v.$1.name} (steady for $sendSteadySecs s after it came and went)");
    }
    return;
  }
  if (v.$1 == SendState.stale && v.$2 < staleLogSecs) {
    return;
  }
  final now = DateTime.now();
  // waiting (no link) is never part of a flap: a link coming or going is always written
  final flap = _loggedSend != SendState.waiting &&
      _sendPrev != SendState.waiting &&
      v.$1 != SendState.waiting &&
      now.difference(_sendSince).inSeconds < sendSteadySecs;
  final age = v.$1 == SendState.stale ? " (last sent ${v.$2.round()} s ago)" : "";
  final line = "send state: ${_loggedSend.name} -> ${v.$1.name}$age";
  _sendPrev = _loggedSend;
  _loggedSend = v.$1;
  _sendSince = now;
  if (!flap) {
    _sendFlaps = 0;
    dlog(line); // what other apps get, once per change
    return;
  }
  _sendFlaps++;
  if (_sendFlaps == 1 || _isPowerOf10(_sendFlaps)) {
    dlog("send state: comes and goes (each under $sendSteadySecs s), changes so far: $_sendFlaps; now: $line");
  }
}

bool _isPowerOf10(int n) {
  var p = 10;
  while (p < n) {
    p *= 10;
  }
  return p == n;
}

void _setSend((SendState, double) v) {
  // the age moves every event; repaint only when the shown second or the state changes
  final o = sendStateNotifier.value;
  _logSend(v);
  if (o.$1 != v.$1 || o.$2.round() != v.$2.round()) {
    sendStateNotifier.value = v;
  }
}

const methodChannel = MethodChannel("com.clearevo.bluetooth_gnss/engine");
const _eventChannel = EventChannel("com.clearevo.bluetooth_gnss/engine_events");

Map<String, ValueNotifier<dynamic>> paramMap = {};

class Message {
  final bool tx;
  final String name;
  final String contents;
  Message({required this.tx, required this.name, required this.contents});
  // Factory constructor to create a Message from a Map<String, Object>
  factory Message.fromMap(Map<dynamic, dynamic> map) {
    //dlog("got Message map: $map");
    return Message(
      tx: map['tx'] as bool? ?? false,
      name: map['name'] as String? ?? "",
      contents: map['contents'] as String? ?? "",
    );
  }
}

List<String> MESSAGE_NAMES_CACHE = [];
List<Message> MESSAGE_LIST_CACHE = [];
const maxMsgListSize = 100;

/// "Location sent" line for one engine event; null leaves the line as it is.
/// The age is from the send time (mock_location_system_ts): set_ts carries the user's offset.
String? mockStatusFor(Map<String, dynamic> ev, int nowMs) {
  if (ev["status"] == "Invalid") {
    // the receiver reports no fix (void RMC): the service sends nothing
    return "$errorMark - receiver has no fix";
  }
  if (ev["mock_demo_not_sent"] == true) {
    return "DEMO - shown here only, not sent";
  }
  final ts = ev["mock_location_set_ts"];
  if (ts is! int) {
    return null;
  }
  if (ts == 0) {
    return "$errorMark - no valid location";
  }
  final sys = ev["mock_location_system_ts"];
  final sentMs = sys is int ? sys : ts;
  final secsAgo = (nowMs - sentMs) / 1000.0;
  var state = "location sent ${secsAgo.toStringAsFixed(1)} s ago";
  final ok = secsAgo < 3.0;
  if (!ok) {
    state += " (expired)";
  }
  return "${ok ? okMark : errorMark} - $state";
}

/// Phone clock of the last "GGA but no RMC" event, and how long that verdict holds without one.
int _noRmcAtMs = 0;
const noRmcStaleMs = 10000;

/// The mock keys of the last event, so a clock tick can age the line when events stop.
Map<String, dynamic> _lastMockEv = {};

/// Re-evaluates the "Location sent" line by the clock (called every 2 s).
void mockStatusTick(int nowMs) {
  satsTick(nowMs);
  if (_lastMockEv.isEmpty) {
    // "GGA arrives, no RMC" holds only while GGA still arrives (the service repeats it each second)
    if (sendStateNotifier.value.$1 == SendState.noRmc && nowMs - _noRmcAtMs > noRmcStaleMs) {
      _setSend((SendState.waiting, 0));
    }
    return;
  }
  final status = mockStatusFor(_lastMockEv, nowMs);
  if (status != null) {
    mockLocationSetStatus.value = status;
  }
  _setSend(sendState(_lastMockEv, nowMs));
}

/// Satellites in view from the receiver's GSV (about once per second), and when they came.
final ValueNotifier<List<Sat>> satsInView = ValueNotifier(const []);
int satsAtMs = 0; // phone clock at the last list; 0 = none this session

/// Seconds after the last satellite list before the bars and sky plot are called old.
const satsStaleSecs = 10;

/// True once the list is older than [satsStaleSecs] (the receiver stopped sending GSV while
/// the link stays up); the 2 s state tick drives it.
final ValueNotifier<bool> satsStale = ValueNotifier(false);

void satsTick(int nowMs) {
  final st = satsAtMs > 0 && nowMs - satsAtMs > satsStaleSecs * 1000;
  if (satsStale.value != st) {
    satsStale.value = st;
  }
}

/// Positions the receiver sends per system (GN = its combined one), this epoch.
final ValueNotifier<Map<String, LatLng>> posBySys = ValueNotifier(const {});

/// Session over or starting: no "sent" line and no receiver marker from the last link
/// (a map long press measures offsets from the marker).
void mockStatusReset() {
  satsInView.value = const [];
  satsAtMs = 0;
  satsStale.value = false;
  posBySys.value = const {};
  mapExternalDevPos.value = null;
  mapExternalDevPosOri.value = null;
  // also when nothing was sent: a "no RMC" verdict must not open the next session
  _setSend((SendState.waiting, 0));
  // values back to "none", notifiers kept: widgets that live across sessions (the map page)
  // still listen to them; also for sessions the service starts itself (auto-reconnect, Tasker)
  for (final n in paramMap.values) {
    n.value = '';
  }
  if (_lastMockEv.isEmpty && mockLocationSetStatus.value == waitingDev) {
    return;
  }
  _lastMockEv = {};
  mockLocationSetStatus.value = waitingDev;
}

/// A map position only from doubles: a void RMC keeps lat/lon but has no mock_* keys.
LatLng? latLngOf(Map<String, dynamic> ev, String latKey, String lonKey) {
  final lat = ev[latKey];
  final lon = ev[lonKey];
  if (lat is double && lon is double) {
    return LatLng(lat, lon);
  }
  return null;
}

StreamSubscription<dynamic> initEventChannels() {
  dlog("initEventChannels()");
  return _eventChannel.receiveBroadcastStream().listen((dynamic event) {
    //dlog("eventChannel got: $event");
    final channel_paramMap = (event as Map<Object?, Object?>).cast<String, dynamic>();

    if (channel_paramMap.containsKey("is_dev_msg_map")) {
      try {
        Message msg = Message.fromMap(channel_paramMap);
        if (!MESSAGE_NAMES_CACHE.contains(msg.name)) {
          MESSAGE_NAMES_CACHE.add(msg.name);
        }
        MESSAGE_LIST_CACHE.add(msg);
        if (MESSAGE_LIST_CACHE.length > maxMsgListSize) {
          MESSAGE_LIST_CACHE.removeAt(0);
        }
      } catch (e) {
        dlog('parse msg exception: $e');
      }
      return; //update messages only
    } else {
      final status = mockStatusFor(channel_paramMap, DateTime.now().millisecondsSinceEpoch);
      if (status != null) {
        mockLocationSetStatus.value = status;
        _lastMockEv = {
          "status": channel_paramMap["status"],
          "mock_location_set_ts": channel_paramMap["mock_location_set_ts"],
          "mock_location_system_ts": channel_paramMap["mock_location_system_ts"],
          "mock_demo_not_sent": channel_paramMap["mock_demo_not_sent"],
        };
        _setSend(sendState(_lastMockEv, DateTime.now().millisecondsSinceEpoch));
      }
      final sats = parseSats(channel_paramMap["sats"]);
      if (sats != null) {
        satsInView.value = sats;
        satsAtMs = DateTime.now().millisecondsSinceEpoch;
        satsStale.value = false;
      }
      // the parser leaves the key out once the receiver stops sending them: clear, do not keep
      final bySys = shiftPosBySys(parsePosBySys(channel_paramMap["pos_by_sys"]) ?? const {}, channel_paramMap);
      if (bySys.isNotEmpty || posBySys.value.isNotEmpty) {
        posBySys.value = bySys;
      }
      final pos = latLngOf(channel_paramMap, "lat", "lon");
      if (pos != null) {
        mapExternalDevPos.value = pos;
      }
      final posOri = latLngOf(channel_paramMap, "mock_location_base_lat", "mock_location_base_lon");
      if (posOri != null) {
        mapExternalDevPosOri.value = posOri;
      }
      // the parser counts per talker (GP_GGA_count, GN_GGA_count, ...): the rows show the sum
      int gga = 0, rmc = 0;
      var hasGga = false, hasRmc = false; // only counts the event carries (the GGA-only event has no RMC one)
      for (MapEntry<String, dynamic> entry in channel_paramMap.entries) {
        String k = entry.key;
        final v = entry.value;
        if (v is int) {
          if (k.endsWith("_GGA_count")) {
            gga += v;
            hasGga = true;
          } else if (k.endsWith("_RMC_count")) {
            rmc += v;
            hasRmc = true;
          }
        }
        if (!paramMap.containsKey(k)) {
          //not subscribed
        } else {
          paramMap[k]!.value = v;
        }
      }
      if (hasGga) {
        paramMap["ALL_GGA_count"]?.value = gga;
      }
      if (hasRmc) {
        paramMap["ALL_RMC_count"]?.value = rmc;
      }
      if (_lastMockEv.isEmpty && gga > 0 && rmc == 0) {
        _noRmcAtMs = DateTime.now().millisecondsSinceEpoch;
        _setSend((SendState.noRmc, 0)); // data arrives, but no RMC: nothing can be mocked
      }
    }
  }, onError: (dynamic error) {
    dlog('Received error: ${error.message}');
  });
}

String getSelectedBdaddr(BasePrefService prefService) {
  return prefService.get("target_bdaddr") ?? "";
}

Future<String> getSelectedBdname(BasePrefService prefService) async {
  String bdaddr = getSelectedBdaddr(prefService);
  Map<String, String> bdMap = await getBdMap();
  if (!(bdMap.containsKey(bdaddr))) {
    return scannedNameFor(bdaddr, prefService); // a Bluetooth LE receiver from the scan, not paired
  }
  return (bdMap[bdaddr] ?? "").toString();
}

Future<String> getLogDir() async {
  String? ret;
  try {
    ret = await methodChannel.invokeMethod<String>('get_log_dir');
  } catch (e, trace) {
    String status = "warning: get_log_dir exception: $e trace: $trace";
    dlog(status);
  }
  return ret ?? "";
}

Future<Map<String, String>> getBdMap() async {
  Map<String, String> ret = {};
  try {
    var oret = await methodChannel.invokeMethod<Map<dynamic, dynamic>>('get_bd_map');
    ret = Map<String, String>.from(oret!);
  } catch (e, trace) {
    String status = "warning: get_bd_map exception: $e trace: $trace";
    dlog(status);
  }
  return ret;
}

Future<bool> isBluetoothOn() async {
  bool? ret = false;
  try {
    ret = await methodChannel.invokeMethod<bool>('is_bluetooth_on');
  } catch (e, trace) {
    String status = "is_bluetooth_on error: '${e}': $trace";
    dlog(status);
  }
  return ret!;
}

Future<List<String>> checkPermissions() async {
  List<String> ret = ['failed_to_list_ungranted_permissions'];
  try {
    var ret0 = await methodChannel.invokeMethod<List<dynamic>>('check_permissions_not_granted');
    ret = List<String>.from(ret0!);
  } catch (e, trace) {
    String status = "check_permissions_not_granted error: '${e}': $trace";
    (status);
  }
  return ret;
}

Future<bool> isLocationEnabled() async {
  bool? ret = false;
  try {
    //dlog("is_location_enabled try0");
    ret = await methodChannel.invokeMethod<bool>('is_location_enabled');
    //dlog("is_location_enabled got ret: $ret");
  } catch (e, trace) {
    String status = "is_location_enabled exception: '${e}': $trace";
    dlog(status);
  }
  return ret!;
}

Future<bool> isCoarseLocationEnabled() async {
  bool? ret = false;
  try {
    //dlog("is_coarse_location_enabled try0");
    ret = await methodChannel.invokeMethod<bool>('is_coarse_location_enabled');
    //dlog("is_coarse_location_enabled got ret: $ret");
  } catch (e, trace) {
    String status = "is_coarse_location_enabled exception: '${e}': $trace";
    dlog(status);
  }
  return ret!;
}

Future<bool> isMockLocationEnabled() async {
  bool? ret = false;
  try {
    //dlog("is_mock_location_enabled try0");
    ret = await methodChannel.invokeMethod<bool>('is_mock_location_enabled');
    //dlog("is_mock_location_enabled got ret $ret");
  } catch (e, trace) {
    String status = "is_mock_location_enabled exception: '${e}': $trace";
    dlog(status);
  }
  return ret!;
}

/// A line in the trace (Java's Log). Never throws, sync or async: the error handlers log
/// through it, so a failing call here must not become another uncaught error.
void dlog(String msg) {
  try {
    unawaited(methodChannel.invokeMethod<void>('dlog', {"msg": msg}).catchError((Object e) {
      debugPrint("dlog failed: $e");
    }));
  } catch (e) {
    debugPrint("dlog failed: $e");
  }
}

Future<bool> clearTraceFile() async {
  try {
    //dlog("is_location_enabled try0");
    bool? ret = await methodChannel.invokeMethod<bool>('clear_trace_file');
    return ret ?? false;
    //dlog("is_location_enabled got ret: $ret");
  } catch (e, trace) {
    String status = "WARNING: clearTraceFiled exception: '${e}': $trace";
    dlog(status);
  }
  return false;
}

/// Attached USB devices (USB serial source, beta): maps with name, vendor_id,
/// product_id, product_name (may be null), has_permission, cdc. Empty on failure.
Future<List<Map<String, dynamic>>> listUsbDevices() async {
  try {
    final ret = await methodChannel.invokeMethod<List<dynamic>>('list_usb_devices');
    return [
      for (final e in ret ?? <dynamic>[])
        if (e is Map) Map<String, dynamic>.from(e)
    ];
  } catch (e) {
    dlog("list_usb_devices exception: $e");
  }
  return [];
}

/// Shows Android's USB permission dialog for the device [name] (UsbDevice name);
/// true once allowed, false when refused, not attached or unanswered in 60 s.
Future<bool> requestUsbPermission(String name) async {
  try {
    final ret = await methodChannel.invokeMethod<bool>('request_usb_permission', {"name": name});
    return ret ?? false;
  } catch (e) {
    dlog("request_usb_permission exception: $e");
  }
  return false;
}
