import 'dart:async';
import 'dart:math' show cos, sqrt, asin;

import 'package:bluetooth_gnss/utils_ui.dart';
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:modal_progress_hud_nsn/modal_progress_hud_nsn.dart';
import 'package:pref/pref.dart';

import 'app_theme.dart';

import 'channels.dart';
import 'connect.dart';
import 'coord_format.dart';
import 'banners.dart';
import 'connection_reach.dart';
import 'main.dart';
import 'receiver_picker.dart';

const _settingsEventChannel =
    EventChannel("com.clearevo.bluetooth_gnss/settings_events");

class SettingsScreen extends StatefulWidget {
  const SettingsScreen({super.key});
  final String title = "Settings";

  @override
  SettingsScreenState createState() => SettingsScreenState();
}

class SettingsScreenState extends State<SettingsScreen> {
  bool loading = false;
  //String log_bt_rx_log_uri = ""; - use simpler log_dir from main instead - easier to let users save and share debug logs
  Stream<dynamic>? event_stream;
  StreamSubscription<dynamic>? event_stream_sub;
  ValueNotifier<DateTime> setMountpointTs = ValueNotifier(DateTime.now());
  final ValueNotifier<String> testResult = ValueNotifier("");
  bool _testOnly = false;

  void _setTestResult(String s) {
    if (mounted) {
      testResult.value = s;
    }
  }
  @override
  void dispose() {
    dlog("settings event stream cancel");
    event_stream_sub?.cancel();
    super.dispose();
  }

  @override
  void initState() {
    super.initState();
    event_stream = _settingsEventChannel.receiveBroadcastStream();
    if (true) {
      dlog("settings event stream sub");
      event_stream_sub = event_stream!.listen((dynamic event) async {
        Map<dynamic, dynamic> eventMap = event as Map<dynamic, dynamic>? ?? {};

        if (eventMap.containsKey('callback_src')) {
          try {
            dlog("settings got callback event: ${eventMap["callback_src"]}");
          } catch (e) {
            dlog('parse event_map exception: $e');
          }

          if (eventMap["callback_src"] == "get_mountpoint_list") {
            dlog("dismiss progress dialog now0");

            setState(() {
              loading = false;
            });

            //get list from native engine
            List<dynamic> oriMpl =
                eventMap["callback_payload"] as List<dynamic>? ?? [];
            final err = eventMap["callback_error"];
            final testOnly = _testOnly;
            _testOnly = false;
            dlog("got mpl: ${oriMpl.length} rows");
            if (oriMpl.isEmpty) {
              final why = err is String && err.isNotEmpty ? err : "the caster sent no stream list";
              _setTestResult("Could not get the stream list: $why");
              return;
            }

            //conv to List<String> and sort
            List<String> mountPointStrList =
                List<String>.generate(oriMpl.length, (i) => "${oriMpl[i]}");

            //filter startswith STR;
            mountPointStrList =
                mountPointStrList.where((s) => s.startsWith('STR;')).toList();

            //remove starting STR; to sort by mountpoint name
            mountPointStrList = List<String>.generate(mountPointStrList.length,
                (i) => mountPointStrList[i].substring(4));

            //filter for that contains ; so wont have errors for split further below
            mountPointStrList =
                mountPointStrList.where((s) => s.contains(';')).toList();

            mountPointStrList.sort();
            dlog("mount_point_str_list: ${mountPointStrList.length} streams");

            int nmpl = mountPointStrList.length;
            _setTestResult(nmpl == 0 ? "The caster answered but lists no streams" : "OK, the caster lists $nmpl streams");
            if (testOnly) {
              return;
            }
            bool sortByNearest =
                prefService.get('list_nearest_streams_first') ?? false;
            dlog('sort_by_nearest: $sortByNearest');

            List<Map<String, String>> mountPointMapList =
                List.empty(growable: true);

            for (String val in mountPointStrList) {
              List<String> parts = val.split(";");
              //ref https://software.rtcm-ntrip.org/wiki/STR
              if (parts.length > 9) { // lat, lon are fields 9 and 10; a short row is skipped
                mountPointMapList.add({
                  "mountpoint": parts[0],
                  "identifier": parts[1],
                  "lat": parts[8],
                  "lon": parts[9],
                  "distance_km": "0",
                });
              }
            }

            bool lastPosValid = false;
            if (sortByNearest) {
              try {
                double lastLat = 0;
                double lastLon = 0;
                String refLatLon = prefService.get('ref_lat_lon') ?? "";
                lastPosValid = false;
                if (refLatLon.contains(",")) {
                  List<String> parts = refLatLon.split(",");
                  if (parts.length == 2) {
                    try {
                      lastLat = double.parse(parts[0]);
                      lastLon = double.parse(parts[1]);
                      lastPosValid = true;
                    } catch (e) {
                      dlog("WARNING: parse last lat/lon exception {e}");
                    }
                  }
                }
                dlog('last_pos_valid: $lastPosValid'); // no position in the trace file

                if (lastPosValid) {
                  //calc distance into the map in the list
                  double distanceKm = 999999;
                  var noPos = 0; // rows without a readable position: one line for all
                  for (Map<String, String> vmap in mountPointMapList) {
                    try {
                      double lat = double.parse(vmap["lat"].toString());
                      double lon = double.parse(vmap["lon"].toString());
                      distanceKm =
                          calculateDistance(lastLat, lastLon, lat, lon);
                    } catch (e) {
                      noPos++;
                    }
                    vmap["distance_km"] =
                        distanceKm.truncateToDouble().toString();
                  }
                  if (noPos > 0) {
                    dlog("streams without a position: $noPos of ${mountPointMapList.length}");
                  }

                  //sort the list according to distance: https://stackoverflow.com/questions/22177838/sort-a-list-of-maps-in-dart-second-level-sort-in-dart
                  mountPointMapList.sort((m1, m2) {
                    return double.parse(m1["distance_km"].toString())
                        .compareTo(double.parse(m2["distance_km"].toString()));
                  });
                } else {
                  await toast(
                      "Sort by distance failed: Invalid Ref lat,lon position");
                }
              } catch (e) {
                dlog('sort_by_nearest exception: $e');
                await toast("Sort by distance failed: $e");
              }
            }

            //make dialog to choose from mount_point_map_list
            String? chosenMountpoint;
            if (mounted) {
              chosenMountpoint = await showDialog<String>(
                  context: context,
                  barrierDismissible: true,
                  builder: (BuildContext context) {
                    return SimpleDialog(
                      title: const Text('Choose a stream:'),
                      children: mountPointMapList.map((valmap) {
                        String dispText =
                            "${valmap["mountpoint"]}: ${valmap["identifier"]} @ ${valmap["lat"]}, ${valmap["lon"]}";
                        if (sortByNearest && lastPosValid) {
                          dispText += ": ${valmap["distance_km"]} km";
                        }
                        return SimpleDialogOption(
                            onPressed: () {
                              Navigator.pop(context, "${valmap["mountpoint"]}");
                            },
                            child: Text(dispText));
                      }).toList(),
                    );
                  });
            }
            dlog("chosen_mountpoint: ${chosenMountpoint == null ? 'none' : '(set)'}");
            if (chosenMountpoint != null) {
              await prefService.set('ntrip_mountpoint', chosenMountpoint);
              setMountpointTs.value = DateTime
                  .timestamp(); //trigger ui update in the mountpoint field
            }
          } /*else if (eventMap["callback_src"] == "set_log_uri") {
            String log_uri = eventMap["callback_payload"] as String? ?? "";
            if (log_uri.isNotEmpty) {
              dlog("set log_uri: (set)");
              prefService.set('log_bt_rx', true);
              prefService.set('log_bt_rx_log_uri', log_uri);
            } else {
              dlog("clear log_uri");
              prefService.set('log_bt_rx', false);
              prefService.set('log_bt_rx_log_uri', log_uri);
            }
            setState(() {
              log_bt_rx_log_uri = Uri.decodeFull(log_uri);
            });
          }*/
        }
      }, onError: (dynamic error) {
        dlog('Received error: ${error.message}');
      });
    }
  }

  @override
  Widget build(BuildContext context) {
//create matching radiopreflist
    /*List<DropdownMenuItem<String>> devlist = List.empty(growable: true);
    for (dynamic bdaddr in getBdMap()) {
      devlist.add(DropdownMenuItem(
          value: bdaddr.toString(), child: Text(bdMap[bdaddr.toString()].toString())));
    }*/

    return ModalProgressHUD(
      inAsyncCall: loading,
      child: PrefPage(children: [
        const PrefTitle(title: Text('Receiver')),
        ValueListenableBuilder<String>(
          valueListenable: connectSelectedDevice,
          builder: (context, sum, _) => ListTile(
            title: const Text("Receiver"),
            subtitle: Text(receiverChosen(prefService) ? sum : "None chosen"),
            trailing: TextButton(onPressed: () => pickReceiver(context), child: const Text("Change")),
            onTap: () => pickReceiver(context),
          ),
        ),
        const ReachSettings(),
        const PrefSwitch(
            title: Text("Connect when the device starts"),
            subtitle: Text("On Android 14 and later Android may refuse this after a restart; a notification then offers Tap to connect."),
            pref: 'autostart'),
        PrefDropdown<String>(
          title: const Text("Speed unit"),
          pref: 'speed_unit',
          items: const [
            DropdownMenuItem(value: "auto", child: Text("Automatic")),
            DropdownMenuItem(value: "kmh", child: Text("km/h")),
            DropdownMenuItem(value: "mph", child: Text("mph")),
            DropdownMenuItem(value: "knots", child: Text("knots")),
          ],
        ),
        PrefDropdown<String>(
          title: const Text("Look"),
          pref: 'app_theme',
          items: [
            for (final id in themeIds) DropdownMenuItem(value: id, child: Text(themeLabels[id]!)),
          ],
          onChange: (String? v) => themeId.value = v ?? defaultThemeId,
        ),
        PrefDropdown<String>(
          title: const Text("Font"),
          subtitle: const Text("B612 was made for aircraft cockpit displays"),
          pref: 'app_font',
          items: [
            for (final id in fontIds) DropdownMenuItem(value: id, child: Text(fontLabels[id]!)),
          ],
          onChange: (String? v) => fontId.value = v ?? defaultFontId,
        ),
        PrefDropdown<String>(
          title: const Text("Coordinate format"),
          subtitle: const Text("Latitude / longitude on screen and in Copy"),
          pref: 'coord_format',
          items: [
            for (final e in coordFormatLabels.entries) DropdownMenuItem(value: e.key, child: Text(e.value)),
          ],
        ),
        PrefDropdown<String>(
          title: const Text("Heights and accuracy in"),
          pref: 'len_unit',
          items: [
            for (final e in lenUnitLabels.entries) DropdownMenuItem(value: e.key, child: Text(e.value)),
          ],
        ),
        PrefDropdown<String>(
          title: const Text("Time shown in"),
          pref: 'time_ref',
          items: [
            for (final e in timeRefLabels.entries) DropdownMenuItem(value: e.key, child: Text(e.value)),
          ],
        ),
        const PrefTitle(title: Text('DEMO replay')),
        const DemoSettings(),
        const PrefTitle(title: Text('Accuracy shown to apps')),
        PrefText(
          key: const ValueKey('device_cep'),
          pref: 'device_cep',
          decoration: const InputDecoration(
            labelText: 'Receiver accuracy, CEP (m)',
            helperText: "From the receiver's spec sheet. Used with HDOP when the receiver does not report its accuracy (NMEA GST or u-blox PUBX).",
            helperMaxLines: 3,
            hintText: "Example: 5",
          ),
          hintText: "Example: 5",
          validator: validateDoublePositive,
          keyboardType: const TextInputType.numberWithOptions(decimal: true, signed: false),
        ),
        PrefTitle(
            title: const Text('Corrections (RTK / NTRIP)'),
            subtitle: Text(
              "Only for receivers that accept RTK corrections, such as u-blox F9P based ones.",
              style: Theme.of(context).textTheme.bodySmall,
            )),
        PrefSwitch(
          title: const Text("Use RTK corrections (NTRIP)"),
          pref: 'use_ntrip',
          onChange: (bool? v) async {
            await prefService.set('disable_ntrip', !(v ?? false)); // what the service reads
            if (mounted) {
              setState(() {});
            }
          },
        ),
        if (prefService.get('use_ntrip') as bool? ?? false) ...ntripFields(context),
        PrefTitle(title: const Text('Advanced')),
        ExpansionTile(
          title: const Text("Advanced settings"),
          children: [
            const PrefCheckbox(
                title: Text("Secure Bluetooth connection"),
                subtitle: Text("Turn off only if an old receiver will not connect"),
                pref: 'secure'),
            PrefCheckbox(
              title: const Text("Save a log of positions and receiver data"),
              subtitle: Text("Saving to ${display_dir(log_dir)}"),
              pref: 'log_bt_rx',
            ),
            const ListTile(
              title: Text("Test offsets"),
              subtitle: Text("Move the position sent to other apps, for testing only. A banner shows while any is set."),
            ),
            for (final (key, label, hint) in const [
              ('mock_timestamp_offset_secs', 'Time offset (seconds)', "Example: -1.5"),
              ('mock_lat_offset_meters', 'Latitude offset (meters)', "Example: -2.5"),
              ('mock_lon_offset_meters', 'Longitude offset (meters)', "Example: 3.5"),
              ('mock_alt_offset_meters', 'Altitude offset (meters)', "Example: -10.5"),
            ])
              ValueListenableBuilder<DateTime>(
                  valueListenable: setLiveArgsTs,
                  builder: (BuildContext context, DateTime setTs, Widget? child) {
                    return PrefText(
                      key: ValueKey('${key}_${setTs.millisecondsSinceEpoch}'),
                      pref: key,
                      decoration: InputDecoration(
                        labelText: label,
                        suffixIcon: IconButton(
                            tooltip: "Clear",
                            icon: const Icon(Icons.clear),
                            onPressed: () async {
                              await prefService.set(key, '0.0');
                              await setLiveArgs();
                            }),
                      ),
                      hintText: hint,
                      validator: validateDouble,
                      keyboardType: const TextInputType.numberWithOptions(decimal: true, signed: true),
                      onChange: (s) async => await setLiveArgs(),
                    );
                  }),
            Padding(
              padding: const EdgeInsets.all(8),
              child: Align(
                alignment: Alignment.centerLeft,
                child: OutlinedButton(onPressed: removeOffsets, child: const Text("Reset all position offsets")),
              ),
            ),
          ],
        ),
      ]),
    );
  }

  Future<void> _listStreams({required bool testOnly}) async {
    String host = prefService.get('ntrip_host') ?? "";
    String port = prefService.get('ntrip_port') ?? "";
    String user = prefService.get('ntrip_user') ?? "";
    String pass = prefService.get('ntrip_pass') ?? "";
    if (host.isEmpty || port.isEmpty) {
      _setTestResult("Enter the caster host and port first");
      return;
    }
    _testOnly = testOnly;
    testResult.value = "Asking the caster...";
    setState(() {
      loading = !testOnly;
    });
    try {
      final retCode = (await methodChannel.invokeMethod("get_mountpoint_list", {
            'ntrip_host': host,
            'ntrip_port': port,
            'ntrip_user': user,
            'ntrip_pass': pass,
          })) as int? ??
          -1;
      dlog("get_mountpoint_list req waiting callback ret: $retCode");
    } catch (e) {
      if (mounted) {
        setState(() {
          loading = false;
        });
      }
      _setTestResult("Could not ask the caster: $e");
    }
  }

  List<Widget> ntripFields(BuildContext context) {
    return [
      PrefText(
          label: 'Caster host',
          pref: 'ntrip_host',
          validator: (str) {
            str = str.toString();
            if (str == "") {
              return "Invalid Host domain/IP";
            }
            return null;
          }),
      PrefText(
          label: 'Port',
          pref: 'ntrip_port',
          validator: (str) {
            str = str.toString();
            int? port = intParse(str);
            if (port == null || !(port >= 0 && port <= 65535)) {
              return "Invalid port";
            }
            return null;
          }),
      PrefText(label: 'User', pref: 'ntrip_user', validator: (str) => null),
      PrefText(label: 'Password', pref: 'ntrip_pass', obscureText: true, validator: (str) => null),
      ValueListenableBuilder<DateTime>(
          valueListenable: setMountpointTs,
          builder: (BuildContext context, DateTime setTs, Widget? child) {
            return PrefText(
                key: ValueKey('mountpoint_${setTs.millisecondsSinceEpoch}'),
                label: "Stream (mount point)",
                pref: 'ntrip_mountpoint',
                validator: (str) {
                  if (str == null) {
                    return "Invalid mount point";
                  }
                  return null;
                });
          }),
      Padding(
        padding: const EdgeInsets.all(5.0),
        child: Wrap(spacing: 8, children: [
          ElevatedButton(
            child: const Text('Choose stream...'),
            onPressed: () => _listStreams(testOnly: false),
          ),
          OutlinedButton(
            child: const Text('Test'),
            onPressed: () => _listStreams(testOnly: true),
          ),
        ]),
      ),
      ValueListenableBuilder<String>(
        valueListenable: testResult,
        builder: (context, s, _) => s.isEmpty
            ? const SizedBox.shrink()
            : Padding(padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 4), child: Text(s)),
      ),
      const PrefCheckbox(
          title: Text("Nearest streams first"),
          subtitle: Text("Uses the receiver's position from this session, or the reference below"),
          pref: 'list_nearest_streams_first'),
      ValueListenableBuilder<DateTime>(
          valueListenable: setLiveArgsTs,
          builder: (BuildContext context, DateTime setTs, Widget? child) {
            return PrefText(
                key: ValueKey('ref_lat_lon_${setTs.millisecondsSinceEpoch}'),
                label: "Reference position (lat, lon)",
                pref: 'ref_lat_lon',
                hintText: "Example: 6.691289,101.674621",
                validator: (String? t) {
                  if (t != null && t.contains(",")) {
                    List<String> parts = t.split(",");
                    if (parts.length == 2) {
                      if (double.tryParse(parts[0]) != null && double.tryParse(parts[1]) != null) {
                        return null;
                      }
                    }
                  }
                  return "Please enter a valid location: latitude, longitude";
                });
          }),
    ];
  }
}

int? intParse(String input) {
  String source = input.trim();
  return int.tryParse(source);
}

//https://stackoverflow.com/questions/54138750/total-distance-calculation-from-latlng-list
double calculateDistance(double lat1, double lon1, double lat2, double lon2) {
  var p = 0.017453292519943295;
  var c = cos;
  var a = 0.5 -
      c((lat2 - lat1) * p) / 2 +
      c(lat1 * p) * c(lat2 * p) * (1 - c((lon2 - lon1) * p)) / 2;
  return 12742 * asin(sqrt(a));
}
