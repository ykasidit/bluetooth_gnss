
import 'package:bluetooth_gnss/main.dart';
import 'package:bluetooth_gnss/utils.dart';
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:flutter/foundation.dart' show listEquals, mapEquals, setEquals;
import 'package:pref/pref.dart';

import 'app_log.dart';
import 'channels.dart';
import 'alarm_logic.dart' show alarmArgs;
import 'alarm_view.dart' show pollAlarms;
import 'recording_logic.dart';
import 'output_settings.dart' show outputArgs, nmeaOutWanted;
import 'output_extra.dart' show rtcmOutWanted;
import 'connection_reach.dart';
import 'experimental.dart';
import 'const.dart';
import 'mock_options_logic.dart';
import 'session_plot.dart';
import 'ntrip_profiles.dart';
import 'ui_logic.dart';
import 'usb_radio_logic.dart';
import 'l10n.dart';
import 'lang_settings.dart' show screenOnWanted, prefKeepScreenOn;
import 'map_layers.dart' show pollTrackImport;

enum ConnectState {
  Loading,
  PendingRequirements,
  ReadyToConnect,
  Connecting,
  Connected
}

ValueNotifier<ConnectState> connectState = ValueNotifier(ConnectState.Loading);
ValueNotifier<String> connectStatus = ValueNotifier("Loading status...");
const loadingSelectedDevice = "Loading selected device...";
ValueNotifier<String> connectSelectedDevice = ValueNotifier(loadingSelectedDevice);
ValueNotifier<bool> isBtConnected = ValueNotifier(false);
ValueNotifier<DateTime> setLiveArgsTs = ValueNotifier(DateTime.now());
ValueNotifier<bool> isQstarz = ValueNotifier(false);
ValueNotifier<bool> isBtConnThreadConnecting = ValueNotifier(false);
ValueNotifier<String> mockLocationSetStatus = ValueNotifier(waitingDev);
ValueNotifier<bool> isNtripConnected = ValueNotifier(false);
ValueNotifier<int> ntripPacketsCount = ValueNotifier(0);

/// The service's corrections status (WP1): bytes, rate, RTCM types, reason; see ntrip_status().
final ValueNotifier<Map<Object?, Object?>> ntripStatus = ValueNotifier(const {});

/// An ntrip:// link another app (a QR scanner) opened us with; asked about before it is saved.
final ValueNotifier<String?> ntripImport = ValueNotifier(null);
final ValueNotifier<Map<String, String>> bdMapNotifier = ValueNotifier({});

enum CheckId { permissions, bluetooth, receiver, mock, battery }

enum CheckMark { done, todo, notYet }

String _setupLogged = "";

class CheckRow {
  final CheckId id;
  final CheckMark mark;
  final String title;
  final String detail;

  /// Permissions: Android no longer shows its dialog. Receiver: nothing is paired.
  final bool blocked;
  const CheckRow(this.id, this.mark, this.title, [this.detail = "", this.blocked = false]);
  @override
  bool operator ==(Object other) =>
      other is CheckRow &&
      other.id == id &&
      other.mark == mark &&
      other.title == title &&
      other.detail == detail &&
      other.blocked == blocked;
  @override
  int get hashCode => Object.hash(id, mark, title, detail, blocked);
}

/// The four setup steps, numbered, in order; rows after the first open one are "not yet".
final ValueNotifier<List<CheckRow>> checklist = ValueNotifier(const []);

/// Missing required permissions and whether Android stopped showing its dialog.
final ValueNotifier<(List<String>, bool)> permissionsMissing = ValueNotifier((const [], false));

/// The paired devices as the picker shows them.
final ValueNotifier<List<PairedDevice>> pairedDevices = ValueNotifier(const []);

/// Why the last session ended ("" = nothing to say) and when (ms since epoch).
final ValueNotifier<(String, int)> lastEnd = ValueNotifier(("", 0));

/// Receiver name only, no address: for buttons and titles.
final ValueNotifier<String> selectedReceiverName = ValueNotifier("");

/// The receiver of the running session, fixed at connect: choosing another one in Settings
/// applies at the next connect and must not rename the live link.
final ValueNotifier<String> sessionReceiverName = ValueNotifier("");

/// This app has seen the running session. Not "the name is not empty": a receiver can have no
/// name, and its session must not be taken for a new one at every check.
bool sessionSeen = false;

/// The source the running session was started with ("" = none): Settings can change the source
/// while connected, and that applies from the next connection (R14-A14).
String sessionLinkSource = "";

/// The source the screen's hints are about: the running session's, else the one Settings holds.
String sourceShown(Object? pref) => sessionSeen && sessionLinkSource.isNotEmpty ? sessionLinkSource : sourceOf(pref);

/// Counts the sessions this app started: a check that began before connect() named the session
/// read the service as it was before, and must not take the session's name away.
int _sessionGen = 0;

/// Java answers "connect" before the service has its connect thread (it is started from another
/// thread): the first checks after a start may still read "no session" (R6-B1). 3 checks = 6 s.
/// Over them the session's name and the Connecting screen stay (R7-B1).
const int startGraceChecks = 3;
int _startGrace = 0;

/// Why the last Connect tap started nothing (receiver unplugged, the service refused). The next
/// checks would write "Ready to connect" over it within 2 s: it stays for this many checks
/// (10 s), until the setup is no longer ready, another receiver is chosen (R9-A1) or until the
/// next Connect tap (R8-A1).
const int refusalHoldChecks = 5;
String _refusal = "";
int _refusalChecks = 0;
String _refusalFor = ""; // the receiver choice the refused tap was about (R9-A1)

/// The receiver Connect would use, as the settings name it. Compared only, never shown or logged.
String _receiverKey() {
  final source = sourceOf(prefService.get('source'));
  return source == "bt" ? "bt|${getSelectedBdaddr(prefService)}" : "$source|${streamName(source, sourcePrefs(prefService))}";
}

/// What the session the Connect button would start gives other apps (idleSendKind), from the
/// settings at each check: the idle card listens, it does not read settings in build (R9-B1).
final ValueNotifier<String> idleSend = ValueNotifier("sends");

String idleSendNow() {
  final a = outputArgs(prefService);
  return idleSendKind(demoSessionOf(sourceOf(prefService.get('source')), prefService.get('demo_mock')), prefService.get(prefMockSend),
      nmeaOut: nmeaOutWanted(a, udpBt: expAllowed("out_udp_bt", prefService)),
      rtcmOut: rtcmOutWanted(a, allowed: expAllowed("ntrip_server", prefService)));
}

void connectRefused(String why) {
  _refusal = why;
  _refusalChecks = refusalHoldChecks;
  _refusalFor = _receiverKey();
  connectStatus.value = why;
}

String _readyStatus() {
  if (_refusalChecks > 0 && _refusalFor != _receiverKey()) {
    _refusalChecks = 0; // another receiver was chosen since: the refusal is not about it
  }
  return _refusalChecks > 0 ? _refusal : tr("Ready to connect");
}

/// The DEMO state the offset / antenna / hold banners speak of: the running session's, else
/// the one the Connect button would start ("local" = shown here only, nothing sent or moved).
String demoForBanners() =>
    sessionSeen ? demoSession.value : demoSessionOf(sourceOf(prefService.get('source')), prefService.get('demo_mock'));

void paramMapSubscribe(String param) {
  if (!paramMap.containsKey(param)) {
    paramMap[param] = ValueNotifier<dynamic>('');
  }
}

(String, String) getLatLon() {
  var lat = paramMap['lat']?.value;
  var lon = paramMap['lon']?.value;
  if (lat != null && lon != null) {
    if (lat is double && lon is double) {
      String lats = lat.toStringAsFixed(POS_FRACTION_DIGITS);
      String lons = lon.toStringAsFixed(POS_FRACTION_DIGITS);
      return (lats, lons);
    }
  }
  return ("", "");
}

String getLatLonCsv() {
  var (lat, lon) = getLatLon();
  if (lat.isEmpty || lon.isEmpty) {
    return "";
  }
  return "$lat,$lon"; //for share gmaps - no space after comma
}

bool _tapBusy = false;

/// The Connect button: one tap at a time (a double tap must not connect twice).
/// [pick] opens the receiver list when none is chosen; it returns the chosen address or null.
Future<void> onConnectTap(Future<String?> Function() pick) async {
  if (_tapBusy) {
    return;
  }
  _tapBusy = true;
  try {
    await _onConnectTap(pick);
  } finally {
    _tapBusy = false;
  }
}

Future<void> _onConnectTap(Future<String?> Function() pick) async {
  _refusalChecks = 0; // a new tap: the last refusal is over
  switch (connectState.value) {
    case ConnectState.Loading:
      return;
    case ConnectState.PendingRequirements:
      final receiverOpen = checklist.value.any((r) => r.id == CheckId.receiver && r.mark == CheckMark.todo);
      if (!receiverOpen) {
        return; // the open row has its own button
      }
      final addr = await pick();
      if (addr == null) {
        return;
      }
      await checkConnectStateFresh();
      if (connectState.value == ConnectState.ReadyToConnect) {
        await connect();
      }
    case ConnectState.ReadyToConnect:
      await connect();
    case ConnectState.Connecting:
    case ConnectState.Connected:
      await disconnect();
  }
}

Future<void> disconnect() async {
  try {
    //call it in any case just to be sure service it is stopped (.close()) method called
    _startGrace = 0; // the person's stop: the start is over
    await methodChannel.invokeMethod('disconnect');
    // now, not at the next 2 s check: the screen went on saying "Sending location" (R8-A3)
    await checkConnectStateFresh();
  } on Exception catch (e, trace) {
    dlog("WARNING: disconnect failed exception: $e $trace");
  }
}

Future<void> connect() async {
  dlog("connect: start");
  String log_bt_rx_log_uri = (prefService.get('log_bt_rx') ?? false) ? log_dir : "";
  bool autostart = prefService.get('autostart') ?? false;
  bool gapMode = prefService.get('ble_gap_scan_mode') ?? false;

  /*
  just use simple log_dir now
  String log_uri = prefService.get('log_bt_rx_log_uri') as String? ?? "";
  if (log_bt_rx_log_uri.isNotEmpty) {
    bool writeEnabled = false;
    writeEnabled =
        (await methodChannel.invokeMethod('is_write_enabled')) as bool? ??
            false;
    if (writeEnabled == false) {
      throw "Write external storage permission required for data loggging...";
    }
    bool canCreateFile = false;
    canCreateFile = (await methodChannel.invokeMethod(
            'test_can_create_file_in_chosen_folder',
            {"log_bt_rx_log_uri": log_uri})) as bool? ??
        false;
    if (canCreateFile == false) {
      throw "Please go to Settings > re-tick 'Enable logging' (failed to access chosen log folder)";
    }
  }*/
  if (gapMode) {
    bool coarseLocationEnabled = await isCoarseLocationEnabled();
    if (coarseLocationEnabled == false) {
      throw "Location permission required for BLE GAP mode";
    }
  }

  if (isBtConnected.value) {
    throw "Already connected...";
  }

  if (isBtConnThreadConnecting.value) {
    throw "Already connecting, please wait...";
  }

  bool connecting = false;
  connecting =
      (await methodChannel.invokeMethod('is_conn_thread_alive')) as bool? ??
          false;
  if (connecting) {
    throw "Already connecting, please wait...";
  }

  final source = sourceOf(prefService.get('source'));
  String bdaddr = prefService.get("target_bdaddr") as String? ?? "";
  if (source == "bt" && bdaddr.isEmpty) {
    throw "No receiver chosen";
  }
  if (source != "bt" && streamName(source, sourcePrefs(prefService)).isEmpty) {
    throw "No receiver chosen";
  }
  // the service refuses it too (Tasker, boot); here it is said before anything starts (WP13)
  final expOff = await expOffFor(source, bdaddr);
  if (expOff != null) {
    dlog("connect: experimental feature $expOff is turned off");
    throw expRefusalText(expOff);
  }
  if (source == "usb") {
    // Android forgets the permission on a replug and the service cannot ask: ask here
    final d = findUsbDevice(await listUsbDevices(), sourcePrefs(prefService));
    if (d == null) {
      throw "The USB receiver is not plugged in.";
    }
    final name = (d["name"] ?? "").toString();
    if (d["has_permission"] != true && !await requestUsbPermission(name)) {
      throw "Android did not allow access to the USB receiver.";
    }
    await prefService.set('usb_device_name', name);
  }
  if (radioChosen(prefService.get) && expAllowed("usb_radio", prefService)) {
    // the radio's USB permission is also lost on a replug; a radio that is missing or refused does
    // not stop the receiver: the service says why in the Corrections status
    final rx = source == "usb" ? (prefService.get('usb_device_name') ?? "").toString() : "";
    final r = findRadioDevice(await listUsbDevices(), prefService.get, rx);
    if (r != null) {
      final name = (r["name"] ?? "").toString();
      if (r["has_permission"] == true || await requestUsbPermission(name)) {
        await prefService.set(radioNameKey, name);
      } else {
        dlog("connect: usb radio not allowed by Android");
      }
    }
  }
  // the receiver chosen now, not at the last idle tick (also sets isQstarz)
  connectSelectedDevice.value = await getSelectedBdSummary(prefService);
  sessionReceiverName.value = selectedReceiverName.value;
  sessionSeen = true;
  sessionLinkSource = source;
  sessionMock.value = null; // this start runs as the settings say
  _sessionGen++;
  _startGrace = startGraceChecks;
  demoSession.value = demoSessionOf(source, prefService.get('demo_mock'));
  final btScan = source == "bt" ? btScanArgs(bdaddr, await getBdMap(), prefService) : const <String, Object?>{};
  mockStatusReset(); // also puts every param value back to "none" // not the last session's "sent"
  sessionPlotReset(); // a new session: a new track and new samples
  lastEnd.value = ("", 0);
  try {
    await methodChannel.invokeMethod('clear_last_end');
  } catch (e) {
    logError("clear_last_end failed: $e");
  }

  String status = "unknown";
  try {
    final bool ret = (await methodChannel.invokeMethod('connect', {
          "bdaddr": bdaddr,
          ...sourceArgs(source, sourcePrefs(prefService)),
          ...btScan,
          ...reachArgs(prefService),
          ...recArgs(prefService),
          'ntrip_rec': prefService.get('ntrip_rec') == true, // corrections to a file while recording (WP14)
          ...outputArgs(prefService),
          ...alarmArgs(prefService.get),
          'secure': prefService.get('secure') ?? true,
          "device_cep": prefService.get('device_cep') ?? "5.0",
          'reconnect': prefService.get('reconnect') ??
              false, //TODO: retest/recode this feature - not well tested - users say no way to stop/disconnect when fail,
          'ble_gap_scan_mode': gapMode,
          'log_bt_rx_log_uri': log_bt_rx_log_uri,
          'disable_ntrip': prefService.get('disable_ntrip') ?? false,
          ...ntripArgs(prefService.get), // the active profile
          // a USB serial radio instead of NTRIP (WP16, experimental): while its switch is off it
          // is not in Settings either, so the session is an NTRIP one as before (R12-A2)
          if (expAllowed("usb_radio", prefService)) ...corrArgs(prefService.get),
          'autostart': autostart,

          ...mockOptArgs(prefService.get), // send switch, altitude, antenna, time, hold, compass (WP7)
          'mock_timestamp_offset_secs': double.parse(
              prefService.get('mock_timestamp_offset_secs') ?? "0.0"),
          'mock_lat_offset_meters':
              double.parse(prefService.get('mock_lat_offset_meters') ?? "0.0"),
          'mock_lon_offset_meters':
              double.parse(prefService.get('mock_lon_offset_meters') ?? "0.0"),
          'mock_alt_offset_meters':
              double.parse(prefService.get('mock_alt_offset_meters') ?? "0.0"),
        })) as bool? ??
        false;
    dlog("connect: service answered ${ret ? "connecting" : "refused"} (source $source)");
    if (ret) {
      status = "Connecting...";
      // at once, not at the next 2 s check: the idle screen's Connect button could be tapped
      // again ("Already connecting") and Cancel was not on screen (R6-A2)
      if (connectState.value.index <= ConnectState.ReadyToConnect.index) {
        dlog("ui state: ${connectState.value.name} -> ${ConnectState.Connecting.name}");
        connectState.value = ConnectState.Connecting;
      }
    } else {
      status = "Could not start the connection";
      _startGrace = 0;
    }
  } catch (e, t) {
    _startGrace = 0;
    status = "Could not start the connection: $e";
    dlog("connect: $status\n${t.toString().split("\n").take(8).join("\n")}");
  }

  if (_startGrace == 0 && connectState.value.index <= ConnectState.ReadyToConnect.index) {
    connectRefused(status);
  } else {
    connectStatus.value = status;
  }
}

/// The experimental feature the chosen receiver needs that is turned off, or null.
Future<String?> expOffFor(String source, String bdaddr) async {
  if (source == "bt") {
    final scanned = scannedNameFor(bdaddr, prefService);
    final d = (await getPairedDevices()).where((d) => d.addr == bdaddr).firstOrNull;
    final name = d?.name ?? scanned;
    final ble = usesBle(name: name, btType: d?.type ?? 0, scanned: d == null && scanned.isNotEmpty);
    return expOffForBt(name: name, ble: ble, allowed: (id) => expAllowed(id, prefService));
  }
  final f = expFeatureOfSource(source);
  return f != null && !expAllowed(f, prefService) ? f : null;
}

/// The source prefs as plain values for the pure source functions.
Map<String, Object?> sourcePrefs(BasePrefService p) => {
      for (final k in ["usb_device_name", "usb_vendor_id", "usb_product_id", "usb_product_name", "usb_baud", "usb_port", "tcp_host", "tcp_port",
        "demo_uri", "demo_name", "demo_mock", "serial_path", "serial_baud"])
        k: p.get(k),
    };

/// A receiver is chosen: a Bluetooth address, or a complete USB / network choice.
bool receiverChosen(BasePrefService p) {
  final source = sourceOf(p.get('source'));
  return source == "bt" ? getSelectedBdaddr(p).isNotEmpty : streamName(source, sourcePrefs(p)).isNotEmpty;
}

Future<String> getSelectedBdSummary(BasePrefService prefService) async {
  final source = sourceOf(prefService.get('source'));
  if (source != "bt") {
    isQstarz.value = false;
    final n = streamName(source, sourcePrefs(prefService));
    selectedReceiverName.value = n;
    return n.isEmpty ? "No receiver chosen" : n;
  }
  //dlog("get_selected_bd_summary 0");
  String ret = '';
  String bdaddr = getSelectedBdaddr(prefService);
  //dlog("get_selected_bd_summary selected bdaddr: $bdaddr");
  String bdname = await getSelectedBdname(prefService);
  if (bdname.startsWith("QSTARZ")) {
    isQstarz.value = true;
  } else {
    isQstarz.value = false;
  }
  if (bdaddr.isEmpty) {
    ret += "No receiver chosen";
  } else {
    ret += bdname.isEmpty ? "Receiver ${shortAddr(bdaddr)} (not paired)" : bdname;
  }
  selectedReceiverName.value = bdaddr.isEmpty ? "" : (bdname.isEmpty ? "" : bdname);
  //dlog("get_selected_bd_summary ret $ret");
  return ret;
}

Future<void>? _checking;

/// One check at a time: the 2 s timer must not start one while the last still waits on Java.
Future<void> checkConnectState() async {
  if (_checking != null) {
    return;
  }
  final f = _checkConnectStateOnce();
  _checking = f;
  try {
    await f;
  } finally {
    _checking = null;
  }
}

/// A check that starts after this call: waits for one in flight (it may have read the old
/// state), then runs its own.
Future<void> checkConnectStateFresh() async {
  for (var i = 0; i < 3 && _checking != null; i++) {
    try {
      await _checking;
    } catch (_) {}
  }
  await checkConnectState();
}

Future<void> _checkConnectStateOnce() async {
  final gen = _sessionGen;
  bool held = false;
  if (_refusalChecks > 0) {
    _refusalChecks--;
  }
  mockStatusTick(clockMs());
  await pollAlarms(); // also on the idle screen: a lost link without auto-reconnect
  final rows = <CheckRow>[];
  ConnectState state = await _checkUpdateSelectedDev(rows);
  if (state.index <= ConnectState.ReadyToConnect.index) {
    // the rows not reached yet, so the list always shows all four steps
    final all = [
      (CheckId.permissions, tr("Permissions")),
      (CheckId.bluetooth, tr("Bluetooth on")),
      (CheckId.receiver, tr("Receiver")),
      (CheckId.mock, tr("Mock location app")),
      (CheckId.battery, batteryRowTitle),
    ];
    final source = sourceOf(prefService.get('source'));
    final bt = source == "bt";
    final noMock = source == demoSourceId && prefService.get('demo_mock') != true;
    for (final (id, title) in all) {
      if (id == CheckId.bluetooth && !bt) {
        continue; // USB / network: no Bluetooth step
      }
      if ((id == CheckId.mock && (noMock || !mockSendOf(prefService.get(prefMockSend)))) || (id == CheckId.battery && noMock)) {
        continue; // a DEMO shown here only needs no mock location setting
      }
      if (!rows.any((r) => r.id == id)) {
        rows.add(CheckRow(id, CheckMark.notYet, title));
      }
    }
    if (!listEquals(checklist.value, rows)) {
      // ids and marks only: a row's title can carry the receiver's name (L19-D2)
      final line = rows.map((r) => "${r.id.name} ${r.mark.name}${r.blocked ? ' (blocked)' : ''}").join(", ");
      if (line != _setupLogged) {
        _setupLogged = line;
        dlog("setup: $line");
      }
      checklist.value = rows;
    }
    await _pollLastEnd();
    final send = idleSendNow();
    if (idleSend.value != send) {
      idleSend.value = send;
    }
  }
  if (state != ConnectState.ReadyToConnect) {
    _refusalChecks = 0; // the setup's own instruction, or a session: the refusal is old news
  }
  if (state.index > ConnectState.ReadyToConnect.index) {
    _startGrace = 0; // the service has the session: from here its word counts
  } else if (gen == _sessionGen) {
    if (lastEnd.value.$1.isNotEmpty) {
      _startGrace = 0; // connect() cleared it: the start was taken up, ended and said why
    }
    if (_startGrace > 0) {
      _startGrace--; // just started: the service has no connect thread yet (R6-B1)
      held = connectState.value == ConnectState.Connecting;
    } else {
      sessionSeen = false;
      sessionLinkSource = "";
      sessionMock.value = null;
      if (sessionReceiverName.value.isNotEmpty) {
        sessionReceiverName.value = ""; // no session
      }
    }
  }
  if (state.index <= ConnectState.ReadyToConnect.index && sessionRecFiles.value.isNotEmpty) {
    sessionRecFiles.value = const {}; // no session: no open file
  }
  if (state != ConnectState.Connecting && sessionRecording.value != RecState.off) {
    sessionRecording.value = RecState.off; // Connected: the RecordingCard says it; idle: no session
  }
  if (state != ConnectState.Connecting && sessionAudioRetry.value) {
    sessionAudioRetry.value = false;
  }
  if (state != ConnectState.Connected && linkedRecording.value != RecState.off) {
    linkedRecording.value = RecState.off;
  }
  if (state != ConnectState.Connected) {
    mockStatusReset(); // link lost: no "sent" line from the last link
  } else if (lastEnd.value.$1.isNotEmpty) {
    // linked again (auto-reconnect): the earlier drop is old news
    lastEnd.value = ("", 0);
    try {
      await methodChannel.invokeMethod('clear_last_end');
    } catch (e) {
      logError("clear_last_end failed: $e");
    }
  }
  if (gen != _sessionGen && state.index <= ConnectState.ReadyToConnect.index) {
    // read before the Connect tap: the session the tap started is not "no session" (R6-A2)
    return;
  }
  if (held) {
    return; // the Connecting screen connect() put up stays over the start gap (R7-A1, R7-B1)
  }
  if (connectState.value != state) {
    dlog("ui state: ${connectState.value.name} -> ${state.name}");
  }
  connectState.value = state;
}

Future<void> _pollLastEnd() async {
  try {
    final m = await methodChannel.invokeMethod<Map<dynamic, dynamic>>('get_last_end');
    final r = m?["reason"];
    final ts = m?["ts"];
    final v = (r is String ? r : "", ts is int ? ts : 0);
    if (v != lastEnd.value) {
      lastEnd.value = v;
    }
  } catch (e) {
    // older fakes and a missing service have nothing to say
  }
}

Future<(List<String>, bool)> _permissionsState() async {
  try {
    final m = await methodChannel.invokeMethod<Map<dynamic, dynamic>>('permissions_state');
    if (m != null) {
      final missing = m["missing"];
      return (missing is List ? missing.whereType<String>().toList() : <String>[], m["blocked"] == true);
    }
  } catch (e) {
    logError("permissions_state failed: $e");
  }
  return (await checkPermissions(), false);
}

/// Ask for the required permissions: only after the person tapped Allow.
Future<void> requestPermissions() async {
  try {
    await methodChannel.invokeMethod('request_permissions');
  } catch (e) {
    logError("request_permissions failed: $e");
  }
}

Future<List<PairedDevice>> getPairedDevices() async {
  try {
    final l = await methodChannel.invokeMethod<List<dynamic>>('get_bd_list');
    if (l != null) {
      return l.map(PairedDevice.fromMap).whereType<PairedDevice>().toList();
    }
  } catch (e) {
    logError("get_bd_list failed: $e");
  }
  final m = await getBdMap(); // the older call: names only
  return m.entries.map((e) => PairedDevice(e.key, e.value)).toList();
}

Future<bool> openSystem(String method) async {
  try {
    return (await methodChannel.invokeMethod<bool>(method)) ?? false;
  } catch (e) {
    logError("$method failed: $e");
    return false;
  }
}

bool granted_perm = false;

Future<void> _pollNtrip() async {
  try {
    final st = await methodChannel.invokeMethod<Object?>('ntrip_status');
    ntripStatus.value = st is Map ? st : const {};
    final link = await methodChannel.invokeMethod<Object?>('take_ntrip_import');
    if (link is String && link.isNotEmpty) {
      ntripImport.value = link;
    }
    await pollTrackImport(); // a track file opened with or shared to this app (WP12)
  } catch (e) {
    logError("ntrip_status failed: $e");
  }
}

/// The running session's recording while the screen is Connecting: its files stay open over a
/// lost link (the RecordingCard and its event keys belong to the Connected screen).
final ValueNotifier<RecState> sessionRecording = ValueNotifier(RecState.off);

/// The running connect makes extra tries because Bluetooth audio is connected (the service's
/// session_info "bt_audio_retry", R39): the Connecting screen says so. Screen only.
final ValueNotifier<bool> sessionAudioRetry = ValueNotifier(false);

/// The running session's recording while Connected, from session_info: the RecordingCard's event
/// keys come only with a position, and a link that is back has none yet (R5-A5).
final ValueNotifier<RecState> linkedRecording = ValueNotifier(RecState.off);

/// The files the running session is writing, from session_info: the Recorded files page must
/// not offer them for deletion while no position event names them (R6-B2). Screen only.
final ValueNotifier<Set<String>> sessionRecFiles = ValueNotifier(const {});

/// What the running session does to the position it sends, under the settings' names (the
/// service's session_info "mock"); null = no session seen, or it runs as the settings say.
/// A Tasker "config" can start a session the stored settings do not describe (R15-B2): the
/// banners read this first. Screen only.
final ValueNotifier<Map<String, Object?>?> sessionMock = ValueNotifier(null);

/// The session's value for a "Sent to Android" setting, else the stored setting.
Object? sessionOrPref(String key) {
  final m = sessionMock.value;
  return m != null && m.containsKey(key) ? m[key] : prefService.get(key);
}

void _setSessionMock(Object? info) {
  // the session's own source: one the service started (Tasker, tile, boot) or the app was
  // reopened on may not be the one Settings holds (R15-B3)
  final src = info is Map ? info["source"] : null;
  if (sessionSeen && src is String && sourceOf(src) == src) {
    sessionLinkSource = src;
  }
  final raw = info is Map ? info["mock"] : null;
  final m = raw is Map ? <String, Object?>{for (final e in raw.entries) if (e.key is String) e.key as String: e.value} : null;
  if (!mapEquals(sessionMock.value, m)) {
    sessionMock.value = m;
  }
}

void _setRecFiles(Object? info) {
  _setSessionMock(info);
  final f = sessionRecFilesOf(info);
  if (!setEquals(sessionRecFiles.value, f)) {
    sessionRecFiles.value = f;
  }
}

Future<void> _pollLinkedRecording() async {
  try {
    final info = await methodChannel.invokeMethod<Object?>('session_info');
    _setRecFiles(info);
    final r = sessionRecOf(info);
    if (linkedRecording.value != r) {
      linkedRecording.value = r;
    }
  } catch (e) {
    logError("session_info failed: $e");
  }
}

/// The session's own word while connecting or between two tries; null when it has none.
Future<Object?> _connectingInfo() async {
  Object? info;
  try {
    info = await methodChannel.invokeMethod<Object?>('session_info');
  } catch (e) {
    logError("session_info failed: $e");
  }
  _setRecFiles(info);
  final r = sessionRecOf(info);
  if (sessionRecording.value != r) {
    sessionRecording.value = r;
  }
  final audio = info is Map && info["bt_audio_retry"] == true;
  if (sessionAudioRetry.value != audio) {
    sessionAudioRetry.value = audio;
  }
  return info;
}

Future<ConnectState> _checkUpdateSelectedDev(List<CheckRow> rows) async {
  try {
    isBtConnected.value =
        (await methodChannel.invokeMethod('is_bt_connected')) as bool? ?? false;
    isNtripConnected.value =
        (await methodChannel.invokeMethod('is_ntrip_connected')) as bool? ??
            false;
    ntripPacketsCount.value =
        (await methodChannel.invokeMethod('get_ntrip_cb_count')) as int? ?? 0;
    await _pollNtrip();
    if (screenOnWanted(isBtConnected.value, prefService.get(prefKeepScreenOn))) {
      await wakelockEnable();
    } else {
      await wakelockDisable();
    }

    if (isBtConnected.value) {
      connectStatus.value = "Connected";
      if (connectSelectedDevice.value == loadingSelectedDevice) {
        // the app opened on a session the service already had: read the device once
        connectSelectedDevice.value = await getSelectedBdSummary(prefService);
      }
      if (!sessionSeen) {
        sessionSeen = true;
        sessionLinkSource = sourceOf(prefService.get('source')); // as the name: read once, when first seen
        sessionReceiverName.value = selectedReceiverName.value; // a session the service already had
        sessionPlotReset(); // or one it started (Tasker, boot): not the last session's track
        // from the session itself: it was started from the saved connection, the settings may differ
        final demo = await methodChannel.invokeMethod('demo_session');
        demoSession.value = demo is String ? demo : demoSessionOf(sourceOf(prefService.get('source')), prefService.get('demo_mock'));
      }
      await _pollLinkedRecording();
      return ConnectState.Connected;
    }
  } catch (e) {
    logError("WARNING: check is_bt_connected failed: $e");
    isBtConnected.value = false;
  }

  try {
    isBtConnThreadConnecting.value =
        await methodChannel.invokeMethod('is_conn_thread_alive') as bool? ??
            false;
    if (isBtConnThreadConnecting.value) {
      connectStatus.value = "Connecting...";
      await _connectingInfo();
      return ConnectState.Connecting;
    }
  } catch (e) {
    logError("WARNING: check is_conn_thread_alive failed: $e");
    isBtConnThreadConnecting.value = false;
  }

  try {
    // auto-reconnect between two tries: still a session, so Disconnect stays on screen
    if (await methodChannel.invokeMethod('is_auto_reconnecting') as bool? ?? false) {
      // the running session's interval: the settings may have changed since it started
      connectStatus.value = reconnectLostText(sessionReconnectSecs(await _connectingInfo(), prefService.get('reconnect_interval_secs')));
      return ConnectState.Connecting;
    }
  } catch (e) {
    logError("WARNING: check is_auto_reconnecting failed: $e");
  }

  ConnectState ret = ConnectState.PendingRequirements;

  if (granted_perm == false) {
    final (missing, blocked) = await _permissionsState();
    final labels = permissionLabels(missing);
    final v = (labels, blocked);
    if (!listEquals(permissionsMissing.value.$1, labels) || permissionsMissing.value.$2 != blocked) {
      permissionsMissing.value = v;
    }
    if (missing.isNotEmpty) {
      rows.add(CheckRow(CheckId.permissions, CheckMark.todo, tr("Permissions"), tr("Needed: {labels}", {"labels": labels.join(", ")}), blocked));
      connectStatus.value = blocked
          ? tr("Android no longer shows the permission request. Open the app settings and allow {and}.", {"and": labels.join(tr(" and "))})
          : tr("Allow {and} to continue.", {"and": labels.join(tr(" and "))});
      return ret;
    }
    granted_perm = true;
  }
  rows.add(CheckRow(CheckId.permissions, CheckMark.done, tr("Permissions")));

  final source = sourceOf(prefService.get('source'));
  if (source != "bt") {
    // USB / network (beta): no Bluetooth needed; the receiver is what was set up in the picker
    final name = streamName(source, sourcePrefs(prefService));
    final selected = await getSelectedBdSummary(prefService);
    if (name.isEmpty) {
      rows.add(CheckRow(CheckId.receiver, CheckMark.todo, tr("Receiver"),
          source == "usb" ? tr("Plug in the receiver and choose it") : tr("Enter the receiver's network address")));
      connectSelectedDevice.value = selected;
      connectStatus.value = tr("Choose your receiver.");
      return ret;
    }
    if (source == demoSourceId) {
      rows.add(CheckRow(CheckId.receiver, CheckMark.done, tr("Receiver: {name}", {"name": name})));
      if (prefService.get('demo_mock') != true) {
        // shown here only: Android's mock location setting is not needed
        connectStatus.value = _readyStatus();
        connectSelectedDevice.value = selected;
        return ConnectState.ReadyToConnect;
      }
      return _checkMock(rows, selected);
    }
    rows.add(CheckRow(CheckId.receiver, CheckMark.done, tr("Receiver: {name} ({source}, beta)", {"name": name, "source": sourceLabels[source]})));
    return _checkMock(rows, selected);
  }

  if (!(await isBluetoothOn())) {
    rows.add(CheckRow(CheckId.bluetooth, CheckMark.todo, tr("Bluetooth is off")));
    connectStatus.value = tr("Turn on Bluetooth to continue.");
    return ret;
  }
  rows.add(CheckRow(CheckId.bluetooth, CheckMark.done, tr("Bluetooth on")));

  final paired = await getPairedDevices();
  if (!listEquals(pairedDevices.value.map((d) => "${d.addr}|${d.name}|${d.spp}").toList(),
      paired.map((d) => "${d.addr}|${d.name}|${d.spp}").toList())) {
    pairedDevices.value = paired;
  }
  final bdMap = {for (final d in paired) d.addr: d.name};
  notifyIfMapChanged(bdMapNotifier, bdMap);
  String selected_dev_sum = await getSelectedBdSummary(prefService);

  bool gapMode = prefService.get('ble_gap_scan_mode') ?? false;
  if (gapMode) {
    rows.add(CheckRow(CheckId.receiver, CheckMark.done, tr("Receiver: EcoDroidGPS broadcast mode")));
  } else {
    final addr = getSelectedBdaddr(prefService);
    final name = bdMap[addr] ?? scannedNameFor(addr, prefService); // a Bluetooth LE receiver from the scan
    if (addr.isEmpty || name.isEmpty) {
      rows.add(CheckRow(CheckId.receiver, CheckMark.todo, tr("Receiver"),
          paired.isEmpty
              ? tr("Nothing is paired yet. Pair your receiver in Android's Bluetooth settings.")
              : (addr.isEmpty ? tr("Choose your receiver") : tr("The chosen receiver is no longer paired. Choose again.")),
          paired.isEmpty));
      connectSelectedDevice.value = selected_dev_sum;
      connectStatus.value = paired.isEmpty ? tr("Pair your receiver to continue.") : tr("Choose your receiver.");
      return ret;
    }
    rows.add(CheckRow(CheckId.receiver, CheckMark.done, tr("Receiver: {name}", {"name": name})));
  }

  return _checkMock(rows, selected_dev_sum);
}

Future<ConnectState> _checkMock(List<CheckRow> rows, String selected) async {
  // "Send positions to Android" off: nothing to mock, Android's setting is not needed (WP7)
  if (mockSendOf(prefService.get(prefMockSend)) && !(await isMockLocationEnabled())) {
    rows.add(CheckRow(CheckId.mock, CheckMark.todo, tr("Mock location app"),
        tr("Android must be told to accept positions from Bluetooth GNSS (once per phone).")));
    connectStatus.value = tr("Set Bluetooth GNSS as the mock location app.");
    return ConnectState.PendingRequirements;
  }

  if (mockSendOf(prefService.get(prefMockSend))) {
    rows.add(CheckRow(CheckId.mock, CheckMark.done, tr("Mock location app: Bluetooth GNSS")));
  }
  rows.add(await _batteryRow());
  connectStatus.value = _readyStatus();
  connectSelectedDevice.value = selected;

  return ConnectState.ReadyToConnect;
}

String get batteryRowTitle => tr("Battery optimization (recommended)");

/// Optional step: never blocks Connect. A restricted app is the usual reason a session dies in
/// the background; the button opens Android's list (open_battery_optimization_settings).
Future<CheckRow> _batteryRow() async {
  bool? ignored;
  try {
    final v = await methodChannel.invokeMethod<Object?>('battery_optimization_ignored');
    ignored = v is bool ? v : null;
  } catch (e) {
    ignored = null; // unknown: shown as a step to check
  }
  return batteryRow(ignored);
}

/// The row for what Android answered (null = unknown).
CheckRow batteryRow(bool? ignored) => ignored == true
    ? CheckRow(CheckId.battery, CheckMark.done, tr("Battery optimization: off for Bluetooth GNSS"))
    : CheckRow(CheckId.battery, CheckMark.todo, batteryRowTitle,
        tr("Android may stop the connection while the screen is off. In the list, show all apps, choose Bluetooth GNSS and turn its optimization off (the words differ between phones). Connect works without it."));

Future<void> setLiveArgs() async {
  await methodChannel.invokeMethod('setLiveArgs', {
    ...mockOptArgs(prefService.get),
    'mock_timestamp_offset_secs':
        double.parse(prefService.get('mock_timestamp_offset_secs') ?? "0.0"),
    'mock_lat_offset_meters':
        double.parse(prefService.get('mock_lat_offset_meters') ?? "0.0"),
    'mock_lon_offset_meters':
        double.parse(prefService.get('mock_lon_offset_meters') ?? "0.0"),
    'mock_alt_offset_meters':
        double.parse(prefService.get('mock_alt_offset_meters') ?? "0.0"),
  });
  sessionMock.value = null; // the session now runs as the settings say
  setLiveArgsTs.value = DateTime.timestamp();
  dlog("live settings sent to the service");
}
