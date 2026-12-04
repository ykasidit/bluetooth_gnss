
import 'package:bluetooth_gnss/main.dart';
import 'package:bluetooth_gnss/utils.dart';
import 'package:bluetooth_gnss/utils_ui.dart';
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:pref/pref.dart';

import 'channels.dart';
import 'const.dart';
import 'home.dart';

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
final ValueNotifier<Map<String, Icon>> checkStateMapIcon = ValueNotifier({});
final ValueNotifier<Map<String, String>> bdMapNotifier = ValueNotifier({});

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

/// One tap at a time: a double tap before the state changes must not connect twice.
Future<void> onFloatingButtonTap() async {
  if (_tapBusy) {
    return;
  }
  _tapBusy = true;
  try {
    await _onFloatingButtonTap();
  } finally {
    _tapBusy = false;
  }
}

Future<void> _onFloatingButtonTap() async {
  ConnectState state = connectState.value;
  switch (state) {
    case ConnectState.Loading:
    case ConnectState.PendingRequirements:
      await toast("Not Ready: ${connectStatus.value}");
    case ConnectState.ReadyToConnect:
      await connect();
    case ConnectState.Connecting:
      await toast("Connecting, Please wait...");
    case ConnectState.Connected:
      await disconnect();
  }
}

Future<void> disconnect() async {
  try {
    //call it in any case just to be sure service it is stopped (.close()) method called
    await methodChannel.invokeMethod('disconnect');
  } on Exception catch (e, trace) {
    dlog("WARNING: disconnect failed exception: $e $trace");
  }
}

Future<void> connect() async {
  dlog("main.dart connect() start");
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
      throw "Coarse Locaiton permission required for BLE GAP mode...";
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

  String bdaddr = prefService.get("target_bdaddr") as String? ?? "";
  if (bdaddr.isEmpty) {
    throw "No bluetooth device selected in settings";
  }
  // the receiver chosen now, not at the last idle tick (also sets isQstarz)
  connectSelectedDevice.value = await getSelectedBdSummary(prefService);
  dlog("main.dart connect() start1");
  paramMap.clear();
  mockStatusReset(); // not the last session's "sent"

  String status = "unknown";
  try {
    dlog("main.dart connect() start connect start");
    final bool ret = (await methodChannel.invokeMethod('connect', {
          "bdaddr": bdaddr,
          'secure': prefService.get('secure') ?? true,
          "device_cep": prefService.get('device_cep') ?? "5.0",
          'reconnect': prefService.get('reconnect') ??
              false, //TODO: retest/recode this feature - not well tested - users say no way to stop/disconnect when fail,
          'ble_gap_scan_mode': gapMode,
          'log_bt_rx_log_uri': log_bt_rx_log_uri,
          'disable_ntrip': prefService.get('disable_ntrip') ?? false,
          'ntrip_host': prefService.get('ntrip_host'),
          'ntrip_port': prefService.get('ntrip_port'),
          'ntrip_mountpoint': prefService.get('ntrip_mountpoint'),
          'ntrip_user': prefService.get('ntrip_user'),
          'ntrip_pass': prefService.get('ntrip_pass'),
          'autostart': autostart,

          'mock_timestamp_use_system_time': true,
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
    dlog("main.dart connect() start connect done");
    if (ret) {
      status = "Connecting - please wait ...";
    } else {
      status = "Failed to connect...";
    }
    dlog("main.dart connect() start2");
  } catch (e, t) {
    status = "Failed to start connection: '${e}'";
    dlog(status + "$t");
  }

  dlog("main.dart connect() start3");

  connectStatus.value = status;

  dlog("main.dart connect() start4");

  dlog("marin.dart connect() done");
}

Future<String> getSelectedBdSummary(BasePrefService prefService) async {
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
    ret += "No device selected";
  } else {
    ret += bdname;
    ret += " ($bdaddr)";
  }
  //dlog("get_selected_bd_summary ret $ret");
  return ret;
}

bool _checking = false;

/// One check at a time: the 2 s timer must not start one while the last still waits on Java.
Future<void> checkConnectState() async {
  if (_checking) {
    return;
  }
  _checking = true;
  try {
    await _checkConnectStateOnce();
  } finally {
    _checking = false;
  }
}

Future<void> _checkConnectStateOnce() async {
  mockStatusTick(DateTime.now().millisecondsSinceEpoch);
  Map<String, Icon> new_icon_map = {};
  ConnectState state = await _checkUpdateSelectedDev(new_icon_map);
  if (state.index <= ConnectState.ReadyToConnect.index) {
    notifyIfMapChanged(checkStateMapIcon, new_icon_map);
  }
  switch (state) {
    case ConnectState.Loading:
      floatingButtonIcon.value = Icons.access_time_rounded;
    case ConnectState.PendingRequirements:
      floatingButtonIcon.value = Icons.error_rounded;
    case ConnectState.ReadyToConnect:
      floatingButtonIcon.value = Icons.bluetooth_connected_rounded;
    case ConnectState.Connecting:
      floatingButtonIcon.value = Icons.access_time_rounded;
    case ConnectState.Connected:
      floatingButtonIcon.value = Icons.bluetooth_disabled_rounded;
  }
  if (state != ConnectState.Connected) {
    mockStatusReset(); // link lost: no "sent" line from the last link
  }
  connectState.value = state;
}

bool granted_perm = false;
int location_status_update_spinner_count = 0;

Future<ConnectState> _checkUpdateSelectedDev(Map<String, Icon> icon_map) async {
  try {
    isBtConnected.value =
        (await methodChannel.invokeMethod('is_bt_connected')) as bool? ?? false;
    isNtripConnected.value =
        (await methodChannel.invokeMethod('is_ntrip_connected')) as bool? ??
            false;
    ntripPacketsCount.value =
        (await methodChannel.invokeMethod('get_ntrip_cb_count')) as int? ?? 0;
    if (isBtConnected.value) {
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
      return ConnectState.Connected;
    }
  } catch (e) {
    await toast("WARNING: check _is_bt_connected failed: $e");
    isBtConnected.value = false;
  }

  try {
    isBtConnThreadConnecting.value =
        await methodChannel.invokeMethod('is_conn_thread_alive') as bool? ??
            false;
    /*dlog(
        "_is_bt_conn_thread_alive_likely_connecting: ${isBtConnThreadConnecting.value}");*/
    if (isBtConnThreadConnecting.value) {
      connectStatus.value = "Connecting...";
      return ConnectState.Connecting;
    }
  } catch (e) {
    await toast("WARNING: check _is_connecting failed: $e");
    isBtConnThreadConnecting.value = false;
  }

  ConnectState ret = ConnectState.PendingRequirements;

  if (granted_perm == false) {
    List<String> notGrantedPermissions = await checkPermissions();
    if (notGrantedPermissions.isNotEmpty) {
      String msg =
          "Please allow required app permissions... Re-install app if declined earlier and not seeing permission request pop-up: $notGrantedPermissions";
      icon_map["App permissions"] = iconFail;
      connectStatus.value = msg;
      return ret;
    }
    granted_perm = true;
  }

  icon_map["App permissions"] = iconOk;

  if (!(await isBluetoothOn())) {
    String msg = "Please turn ON Bluetooth...";
    icon_map["Bluetooth is OFF"] = iconFail;
    connectStatus.value = msg;
    return ret;
  }

  icon_map["Bluetooth powered ON"] = iconOk;
  //dlog('check_and_update_selected_device5');

  Map<String, String> bdMap = await getBdMap();
  notifyIfMapChanged(bdMapNotifier, bdMap);
  bdMapNotifier.value;
  //dlog('check_and_update_selected_device6 got bdMap: $bdMap');
  String selected_dev_sum = await getSelectedBdSummary(prefService);

  bool gapMode = prefService.get('ble_gap_scan_mode') ?? false;
  if (gapMode) {
    //bt ble gap broadcast mode
    icon_map["EcoDroidGPS-Broadcast device mode"] = iconOk;
  } else {
    //bt connect mode
    if (bdMap.isEmpty) {
      String msg =
          "Please pair your Bluetooth GPS/GNSS Receiver in phone Settings > Bluetooth first.\n\n";
      icon_map["No paired Bluetooth devices"] = iconFail;
      connectStatus.value = msg;
      connectSelectedDevice.value = "No paired Bluetooth devices found...";
      return ret;
    }
    //dlog('check_and_update_selected_device7');
    icon_map["Found paired Bluetooth devices"] = iconOk;

    //dlog('check_and_update_selected_device8');

    //dlog('check_and_update_selected_device9');



    if (getSelectedBdaddr(prefService).isEmpty ||
        (await getSelectedBdname(prefService)).isEmpty) {
      String msg =
          "Please select your Bluetooth GPS/GNSS Receiver in the Settings tab";
      /*Fluttertoast.showToast(
            msg: msg
        );*/

      icon_map["No device selected\n(select in settings tab)"] = iconFail;
      connectSelectedDevice.value = selected_dev_sum;
      connectStatus.value = msg;
      return ret;
    }
    icon_map["Target device selected:\n${connectSelectedDevice.value}"] =
        iconOk;
  }
  /* doesnt work in current targetsdk on some phones as in req emails, pixel 9?
  bool checkLocation = prefService.get('check_settings_location') ?? true;
  if (checkLocation) {
    if (!(await isLocationEnabled())) {
      String msg =
          "Location needs to be on and set to 'High Accuracy Mode' - Please go to phone Settings > Location to change this...";
      icon_map["Location must be ON and 'High Accuracy'"] = iconFail;
      connectStatus.value = msg;
      return ret;
    }
    //dlog('check_and_update_selected_device13');
    icon_map["Location is on and 'High Accuracy'"] = iconOk;
  }*/

  if (!(await isCoarseLocationEnabled())) {
    String msg =
        "Please go to phone Settings > Developer Options > Under 'Debugging', set 'Mock Location app' to 'Bluetooth GNSS'...";
    icon_map["'Mock Location app' not 'Bluetooth GNSS'\n"] = iconFail;
    connectStatus.value = msg;
    return ret;
  }

  if (!(await isMockLocationEnabled())) {
    String msg =
        "Please go to phone Settings > Developer Options > Under 'Debugging', set 'Mock Location app' to 'Bluetooth GNSS'...";
    icon_map["'Mock Location app' not 'Bluetooth GNSS'\n"] = iconFail;
    connectStatus.value = msg;
    return ret;
  }

  //ok - ready to connect
  icon_map["'Mock Location app' is 'Bluetooth GNSS'"] = iconOk;
  icon_map[
"""
⚠️ Mock Location Active
• While enabled, most apps get location only when this app is connected to the external Bluetooth GPS.
• When disconnected, the internal GPS won’t work for most apps.
• To restore normal GPS, open Developer Settings → Select mock location app → None.
"""
  ] = iconWarning;
  connectStatus.value = "Please press the floating button to connect...";
  connectSelectedDevice.value = selected_dev_sum;

  return ConnectState.ReadyToConnect;
}

Future<void> setLiveArgs() async {
  await methodChannel.invokeMethod('setLiveArgs', {
    'mock_timestamp_use_system_time': true,
    'mock_timestamp_offset_secs':
        double.parse(prefService.get('mock_timestamp_offset_secs') ?? "0.0"),
    'mock_lat_offset_meters':
        double.parse(prefService.get('mock_lat_offset_meters') ?? "0.0"),
    'mock_lon_offset_meters':
        double.parse(prefService.get('mock_lon_offset_meters') ?? "0.0"),
    'mock_alt_offset_meters':
        double.parse(prefService.get('mock_alt_offset_meters') ?? "0.0"),
  });
  dlog("setLiveArgs setTs");
  setLiveArgsTs.value = DateTime.timestamp();
  dlog("setLiveArgs setTs done: ${setLiveArgsTs.value}");
}
