import 'dart:async';

import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/map_screen.dart';
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:latlong2/latlong.dart';
import 'package:pref/pref.dart';

import 'app_log.dart';
import 'connection_reach.dart';
import 'const.dart';
import 'gnss_view.dart';
import 'mock_options.dart' show mockHeldFrom;
import 'session_plot.dart';
import 'status_logic.dart';
import 'ui_logic.dart';

/// The phone's clock (ms) for what is judged by age here; tests set it.
int Function() clockMs = _realClockMs;
int _realClockMs() => DateTime.now().millisecondsSinceEpoch;

/// The values on screen are this moment's: a fix is arriving (sent, or shown here only).
bool sendIsLive(SendState s) => const {SendState.sending, SendState.demoLocal, SendState.off}.contains(s);

/// The values on screen are this moment's at send state [v]: [sendIsLive], or a fix Android
/// did not take while such fixes still arrive (notSent has an age once they stop). The
/// badge and the Position section called a fix that moved every epoch "last known" (R33-A1).
bool valuesLive((SendState, double) v) => sendIsLive(v.$1) || (v.$1 == SendState.notSent && v.$2 == 0);

/// What other apps get now, for the big status block.
final ValueNotifier<(SendState, double)> sendStateNotifier = ValueNotifier((SendState.waiting, 0));

/// The send state in the trace is written by the service (Java), not here: it tells no fix /
/// sent / not taken (note_fix_state, with the flap count kept across a 10 min episode), GGA
/// without RMC, and every change of the link. Dart wrote the same changes again as "send
/// state: A -> B" (two lines per change; L23-D1). Only what Java cannot see is written here:
/// no location reached this screen for [staleLogSecs] (events stopped on the way: the app
/// paused, the channel stuck, or the receiver silent) and the state it came back in.
const double staleLogSecs = 30;
bool _staleLogged = false;

void _logSend((SendState, double) v) {
  if (v.$1 == SendState.stale || v.$1 == SendState.shownStale) {
    if (!_staleLogged && v.$2 >= staleLogSecs) {
      _staleLogged = true;
      dlog("send state: no location reached the screen for ${v.$2.round()} s");
    }
    return;
  }
  if (_staleLogged) {
    _staleLogged = false;
    // waiting = the session ended or was reset: nothing reached the screen (R39-3)
    dlog(v.$1 == SendState.waiting
        ? "send state: back to waiting, no location reached the screen again"
        : "send state: locations reach the screen again (${v.$1.name})");
  }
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
/// [gapMs]: the receiver's interval ([sendFreshFor]); else the event's own "send_gap_ms".
String? mockStatusFor(Map<String, dynamic> ev, int nowMs, {int? gapMs}) {
  if (ev["status"] == "Invalid") {
    // the receiver reports no fix (void RMC): the service sends nothing
    return sendState(ev, nowMs).$1 == SendState.waiting ? waitingDev : "$errorMark - receiver has no fix";
  }
  if (ev["mock_demo_not_sent"] == true) {
    return "DEMO - shown here only, not sent";
  }
  if (ev["mock_send_off"] == true) {
    return "OFF - sending to Android is turned off in Settings";
  }
  final ts = ev["mock_location_set_ts"];
  if (ts is! int) {
    return null;
  }
  if (ts == 0) {
    // a valid fix (fix_from_params gave one), no test provider registered to take it
    return "$errorMark - Android did not take the position";
  }
  final sys = ev["mock_location_system_ts"];
  final sentMs = sys is int ? sys : ts;
  final secsAgo = (nowMs - sentMs) / 1000.0;
  var state = "location sent ${secsAgo.toStringAsFixed(1)} s ago";
  final ok = secsAgo * 1000 < sendFreshFor(gapMs ?? ev["send_gap_ms"]);
  if (!ok) {
    state += " (expired)";
  } else if (ev["mock_held"] == true) {
    state += " (held while stopped)";
  }
  return "${ok ? okMark : errorMark} - $state";
}

/// The experimental feature a binary-only receiver's position needs while it is off (the
/// service's counts-only `pvt_off` event, WP16), "" otherwise; shown with the "no RMC" state.
final ValueNotifier<String> pvtOffFeature = ValueNotifier("");

/// Phone clock of the last "GGA but no RMC" event, and how long that verdict holds without one.
int _noRmcAtMs = 0;
const noRmcStaleMs = 10000;

/// The gap before the last "no RMC" event and the interval they come at (as [_sentGapMs]).
int _noRmcGapMs = 0;
int? _noRmcJudge;

/// How long the "no RMC" verdict holds without a new event: [noRmcStaleMs], or two of the
/// receiver's own intervals and a second when its GGA comes slower than that. A receiver
/// with one GGA every 10 s was "Waiting for data" for up to 2 s of every 10 (R24-A4).
int noRmcStaleFor(Object? gapMs) {
  final slow = sendFreshFor(gapMs);
  return slow > noRmcStaleMs ? slow : noRmcStaleMs;
}

void _noRmcSeen(int nowMs) {
  final (at, gap, judge) = sendGapStep(_noRmcAtMs, _noRmcGapMs, nowMs, _noRmcJudge);
  _noRmcAtMs = at;
  _noRmcGapMs = gap;
  _noRmcJudge = judge;
}

/// The mock keys of the last event, so a clock tick can age the line when events stop.
Map<String, dynamic> _lastMockEv = {};

/// The phone's clock at the receiver's last epoch and the gap before it: the receiver's interval.
int _sentAtMs = 0, _sentGapMs = 0;
int? _sentJudge;

/// The receiver's interval for [sendFreshFor] after this event; null when the event is not
/// an epoch of the receiver or no rhythm is known.
/// A valid fix that is shown here only (sending off, a DEMO replay not sent) counts like a
/// sent one, from its own stamp or else its arrival [nowMs] (R24-A3).
/// An epoch without a sent position (void RMC, no provider took it) is an epoch too, at its
/// arrival: the interval is the gap between epochs, never the gap between sent positions.
/// Sent positions 8 s apart with void epochs between them had the last one stand as "being
/// sent" for 17 s after the receiver went silent (R25-A2); forgetting the rhythm at such an
/// epoch instead made a receiver with one epoch every 10 s "No new position" for 7 s of
/// every 10, twice, after each epoch without a fix (R26-A1).
int? _sendGapOf(Map<String, dynamic> ev, int nowMs) {
  final ts = ev["mock_location_set_ts"], sys = ev["mock_location_system_ts"];
  final local = ev["mock_send_off"] == true || ev["mock_demo_not_sent"] == true;
  final noPos = ev["status"] == "Invalid" || (ts is int && ts <= 0 && !local);
  if (!noPos && (ts is! int || (sys is! int && !local))) {
    return null;
  }
  final (at, gap, judge) = sendGapStep(_sentAtMs, _sentGapMs, !noPos && sys is int ? sys : nowMs, _sentJudge);
  _sentAtMs = at;
  _sentGapMs = gap;
  _sentJudge = judge;
  return judge;
}

/// Re-evaluates the "Location sent" line by the clock (called every 2 s).
void mockStatusTick(int nowMs) {
  _mockStatusTick(nowMs);
  viewTap?.call("tick", null, nowMs);
}

void _mockStatusTick(int nowMs) {
  satsTick(nowMs);
  rateTick(nowMs);
  noGsvTick(nowMs);
  if (_lastMockEv.isEmpty) {
    // "GGA arrives, no RMC" holds only while GGA still arrives (the service repeats it each second)
    final (s, age) = sendStateNotifier.value;
    if ((s == SendState.noRmc && nowMs - _noRmcAtMs > noRmcStaleFor(_noRmcJudge)) || (s == SendState.waiting && age > 0)) {
      // with an age when RMC epochs reached the screen before the notes (R30-A4 forgot the
      // last one): their marker is an old position, not a session start's (R31-A1)
      _setSend((SendState.waiting, _sentAtMs > 0 && nowMs > _noRmcAtMs ? (nowMs - _noRmcAtMs) / 1000.0 : 0));
      pvtOffFeature.value = "";
    }
    return;
  }
  final status = mockStatusFor(_lastMockEv, nowMs);
  if (status != null) {
    mockLocationSetStatus.value = status;
  }
  _setSend(sendState(_lastMockEv, nowMs));
}

int rateAtMs = 0; // phone clock at the last event that carried a rate; 0 = none this session

/// The service measures the rates over 5 s and sends them only with a position event:
/// after this long without one the last rate is no longer a rate.
const rateStaleMs = 5000;

/// How long a rate of [hz] stands without a new one: [rateStaleMs], or two of its own
/// intervals and a second for a receiver slower than that (intervals up to 30 s, R23-A2).
int rateStaleFor(Object? hz) {
  if (hz is! num || !hz.isFinite || hz <= 0 || 1000 / hz > sendRhythmMaxMs) {
    return rateStaleMs;
  }
  final slow = (2000 / hz).round() + 1000;
  return slow > rateStaleMs ? slow : rateStaleMs;
}

void rateTick(int nowMs) {
  if (rateAtMs == 0 || nowMs - rateAtMs <= rateStaleFor(paramMap["rx_rate_hz"]?.value)) {
    return;
  }
  rateAtMs = 0;
  paramMap["rx_rate_hz"]?.value = null;
  paramMap["rx_bytes_per_s"]?.value = null;
}

/// Satellites in view from the receiver's GSV (about once per second), and when they came.
final ValueNotifier<List<Sat>> satsInView = ValueNotifier(const []);
int satsAtMs = 0; // phone clock at the last list; 0 = none this session

/// Seconds after the last satellite list before the bars and sky plot are called old.
const satsStaleSecs = 10;

/// The gap before the last list and the interval the lists come at (as [_sentGapMs]).
int _satsGapMs = 0;
int? _satsJudge;

/// How long a list stands without a new one: [satsStaleSecs], or two of the receiver's own
/// intervals and a second when its lists come slower than that. A receiver with one fix
/// (and GSV cycle) every 10 s or more was "Last known" between its lists (R24-A2).
int satsStaleFor(Object? gapMs) {
  final slow = sendFreshFor(gapMs);
  return slow > satsStaleSecs * 1000 ? slow : satsStaleSecs * 1000;
}

void _satsSeen(int nowMs) {
  final (at, gap, judge) = sendGapStep(satsAtMs, _satsGapMs, nowMs, _satsJudge);
  satsAtMs = at;
  _satsGapMs = gap;
  _satsJudge = judge;
  satsStale.value = false;
}

/// True once the list is older than [satsStaleSecs] (the receiver stopped sending GSV while
/// the link stays up); the 2 s state tick drives it.
final ValueNotifier<bool> satsStale = ValueNotifier(false);

void satsTick(int nowMs) {
  final st = satsAtMs > 0 && nowMs - satsAtMs > satsStaleFor(_satsJudge);
  if (satsStale.value != st) {
    satsStale.value = st;
  }
}

/// Satellites used in the fix by system, from the receiver's GSA (R40-3): what is known of the
/// sky when it sends no GSV. Set only when the list changes.
final ValueNotifier<List<(String, List<int>)>> usedPrns = ValueNotifier(const []);

/// True while positions arrive and the receiver has sent no GSV in this session (R40-2): the
/// Signal levels and Sky view sections then say so instead of "Waiting for satellite data".
final ValueNotifier<bool> noGsv = ValueNotifier(false);

/// Positions must have arrived this long without any GSV before the sections say so.
const noGsvAfterSecs = 10;

int _fixRunAtMs = 0, _fixLastAtMs = 0; // phone clock at the first and last fix of the run; 0 = none
int _fixRunN = 0;
bool _gsvSeen = false;

/// How long fixes must have arrived: [noGsvAfterSecs], or two of the receiver's own intervals
/// and a second when that is longer (a receiver with one epoch every 10 s gets three epochs).
int noGsvAfterFor(Object? gapMs) {
  final slow = sendFreshFor(gapMs);
  return slow > noGsvAfterSecs * 1000 ? slow : noGsvAfterSecs * 1000;
}

/// Pure: the next (run start, last fix, fixes in the run, verdict) after an event that is a
/// fix ([fix]) or an epoch without one. No verdict once a GSV was seen in the session.
(int, int, int, bool) noGsvStep(int runAt, int n, bool fix, bool gsvSeen, int nowMs, Object? gapMs) {
  if (gsvSeen || !fix) {
    return (0, 0, 0, false);
  }
  if (runAt == 0 || nowMs < runAt) {
    return (nowMs, nowMs, 1, false);
  }
  return (runAt, nowMs, n + 1, n + 1 >= 3 && nowMs - runAt >= noGsvAfterFor(gapMs));
}

void _noGsvEvent(Map<String, dynamic> ev, int nowMs, bool gsvInEvent) {
  if (gsvInEvent || satsAtMs > 0) {
    _gsvSeen = true;
  }
  final fix = ev["status"] != "Invalid" && ev["lat"] is double && ev["lon"] is double && ev["gga_only"] != true;
  final (at, last, n, v) = noGsvStep(_fixRunAtMs, _fixRunN, fix, _gsvSeen, nowMs, _sentJudge);
  _fixRunAtMs = at;
  _fixLastAtMs = last;
  _fixRunN = n;
  if (noGsv.value != v) {
    noGsv.value = v;
  }
}

/// The verdict holds only while positions arrive (the 2 s state tick).
void noGsvTick(int nowMs) {
  if (noGsv.value && nowMs - _fixLastAtMs > sendFreshFor(_sentJudge)) {
    _fixRunAtMs = 0;
    _fixLastAtMs = 0;
    _fixRunN = 0;
    noGsv.value = false;
  }
}

/// Positions the receiver sends per system (GN = its combined one), this epoch.
final ValueNotifier<Map<String, LatLng>> posBySys = ValueNotifier(const {});

/// Session over or starting: no "sent" line and no receiver marker from the last link
/// (a map long press measures offsets from the marker).
void mockStatusReset() {
  _mockStatusReset();
  viewTap?.call("reset_status", null, 0);
}

void _mockStatusReset() {
  satsInView.value = const [];
  satsAtMs = 0;
  _satsGapMs = 0;
  _satsJudge = null;
  _noRmcAtMs = 0;
  _noRmcGapMs = 0;
  _noRmcJudge = null;
  satsStale.value = false;
  if (usedPrns.value.isNotEmpty) {
    usedPrns.value = const [];
  }
  noGsv.value = false;
  _fixRunAtMs = 0;
  _fixLastAtMs = 0;
  _fixRunN = 0;
  _gsvSeen = false;
  posBySys.value = const {};
  mapExternalDevPos.value = null;
  mapExternalDevPosOri.value = null;
  // also when nothing was sent: a "no RMC" verdict must not open the next session
  _setSend((SendState.waiting, 0));
  pvtOffFeature.value = "";
  // values back to "none", notifiers kept: widgets that live across sessions (the map page)
  // still listen to them; also for sessions the service starts itself (auto-reconnect, Tasker)
  for (final n in paramMap.values) {
    n.value = '';
  }
  rateAtMs = 0;
  _sentAtMs = 0;
  _sentGapMs = 0;
  _sentJudge = null;
  if (_lastMockEv.isEmpty && mockLocationSetStatus.value == waitingDev) {
    return;
  }
  _lastMockEv = {};
  mockHeldFrom(const {});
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

/// Test only (the phase 3 view-state vectors, test/support/view_recorder.dart): told after each
/// engine event, state tick and reset with what came in. Null in the app.
void Function(String kind, Map<String, dynamic>? ev, int nowMs)? viewTap;

StreamSubscription<dynamic> initEventChannels() {
  dlog("initEventChannels()");
  return _eventChannel.receiveBroadcastStream().listen((dynamic event) {
    handleEngineEvent((event as Map<Object?, Object?>).cast<String, dynamic>());
  }, onError: (dynamic error) {
    logError("Received error: ${error is PlatformException ? error.message : error}");
  });
}

/// One engine event from the service (the event channel's listener).
void handleEngineEvent(Map<String, dynamic> channel_paramMap) {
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
      logError("parse msg exception: $e");
    }
    return; //update messages only
  } else {
    final nowMs = clockMs();
    viewTap?.call("event_in", channel_paramMap, nowMs);
    final gapMs = _sendGapOf(channel_paramMap, nowMs);
    final status = mockStatusFor(channel_paramMap, nowMs, gapMs: gapMs);
    if (status != null) {
      mockLocationSetStatus.value = status;
      _lastMockEv = {
        "status": channel_paramMap["status"],
        "mock_location_set_ts": channel_paramMap["mock_location_set_ts"],
        "mock_location_system_ts": channel_paramMap["mock_location_system_ts"],
        "mock_demo_not_sent": channel_paramMap["mock_demo_not_sent"],
        "mock_send_off": channel_paramMap["mock_send_off"],
        "mock_held": channel_paramMap["mock_held"],
        "send_gap_ms": gapMs,
        "shown_ms": nowMs,
      };
      mockHeldFrom(channel_paramMap);
      _setSend(sendState(_lastMockEv, nowMs));
    }
    final sats = parseSats(channel_paramMap["sats"]);
    if (sats != null) {
      satsInView.value = sats;
      _satsSeen(nowMs);
    }
    // absent once no GSA counts any more (the parser ages it); the GGA-only note has no state
    if (channel_paramMap["gga_only"] != true) {
      final used = parseUsedPrns(channel_paramMap["used_prns"]);
      if (!sameUsedPrns(used, usedPrns.value)) {
        usedPrns.value = used;
      }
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
    sessionPlotFeed(channel_paramMap, nowMs: nowMs); // the map's track and the precision plot's samples
    // the parser counts per talker (GP_GGA_count, GN_GGA_count, ...): the rows show the sum
    int gga = 0, rmc = 0;
    var hasGga = false, hasRmc = false; // only counts the event carries (the GGA-only event has no RMC one)
    var hasGsv = false;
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
        } else if (v > 0 && k.endsWith("_GSV_count")) {
          hasGsv = true;
        }
      }
      if (!paramMap.containsKey(k)) {
        //not subscribed
      } else {
        paramMap[k]!.value = v;
      }
    }
    _noGsvEvent(channel_paramMap, nowMs, hasGsv);
    // a value the receiver stopped sending is unknown, not its last value
    if (channel_paramMap["rx_rate_hz"] != null || channel_paramMap["rx_bytes_per_s"] != null) {
      rateAtMs = nowMs;
    }
    for (final k in keysToClear(channel_paramMap)) {
      paramMap[k]?.value = null;
    }
    if (hasGga) {
      paramMap["ALL_GGA_count"]?.value = gga;
    }
    if (hasRmc) {
      paramMap["ALL_RMC_count"]?.value = rmc;
    }
    final pvtOff = channel_paramMap["pvt_off"];
    final ggaOnly = gga > 0 && rmc == 0;
    if ((ggaOnly || (pvtOff is String && pvtOff.isNotEmpty)) &&
        _lastMockEv["status"] == "Invalid" &&
        sendState(_lastMockEv, nowMs).$1 == SendState.waiting) {
      // the last RMC epoch (one without a fix) aged out and the service says data still
      // arrives without RMC: "Waiting for data ... may not be sending NMEA data" was
      // shown over a receiver that sends GGA (R30-A4)
      _lastMockEv = {};
      mockLocationSetStatus.value = waitingDev; // as the tick would have written it
    }
    if (_lastMockEv.isEmpty && pvtOff is String && pvtOff.isNotEmpty) {
      // a binary position arrives, its experimental feature is off: nothing can be mocked
      _noRmcSeen(nowMs);
      pvtOffFeature.value = pvtOff;
      _setSend((SendState.noRmc, 0));
    } else if (_lastMockEv.isEmpty && ggaOnly) {
      _noRmcSeen(nowMs);
      pvtOffFeature.value = "";
      _setSend((SendState.noRmc, 0)); // data arrives, but no RMC: nothing can be mocked
    }
    viewTap?.call("event", channel_paramMap, nowMs);
  }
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
    logError("warning: get_log_dir exception: $e", trace);
  }
  return ret ?? "";
}

Future<Map<String, String>> getBdMap() async {
  Map<String, String> ret = {};
  try {
    var oret = await methodChannel.invokeMethod<Map<dynamic, dynamic>>('get_bd_map');
    ret = Map<String, String>.from(oret!);
  } catch (e, trace) {
    logError("warning: get_bd_map exception: $e", trace);
  }
  return ret;
}

Future<bool> isBluetoothOn() async {
  bool? ret = false;
  try {
    ret = await methodChannel.invokeMethod<bool>('is_bluetooth_on');
  } catch (e, trace) {
    logError("is_bluetooth_on error: '$e'", trace);
  }
  return ret!;
}

Future<List<String>> checkPermissions() async {
  List<String> ret = ['failed_to_list_ungranted_permissions'];
  try {
    var ret0 = await methodChannel.invokeMethod<List<dynamic>>('check_permissions_not_granted');
    ret = List<String>.from(ret0!);
  } catch (e, trace) {
    logError("check_permissions_not_granted error: '$e'", trace);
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
    logError("is_location_enabled exception: '$e'", trace);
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
    logError("is_coarse_location_enabled exception: '$e'", trace);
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
    logError("is_mock_location_enabled exception: '$e'", trace);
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
    logError("WARNING: clearTraceFile exception: '$e'", trace);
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
    logError("list_usb_devices exception: $e");
  }
  return [];
}

/// The device's serial ports (experimental serial_port): maps with path and open_to_apps.
/// Empty on failure.
Future<List<Map<String, dynamic>>> listSerialPorts() async {
  try {
    final ret = await methodChannel.invokeMethod<List<dynamic>>('list_serial_ports');
    return [
      for (final e in ret ?? <dynamic>[])
        if (e is Map) Map<String, dynamic>.from(e)
    ];
  } catch (e) {
    logError("list_serial_ports exception: $e");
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
    logError("request_usb_permission exception: $e");
  }
  return false;
}
