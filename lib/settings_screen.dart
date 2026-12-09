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
import 'experimental.dart';
import 'connect.dart';
import 'coord_format.dart';
import 'banners.dart';
import 'connection_reach.dart';
import 'main.dart';
import 'map_screen.dart' show mapExternalDevPos;
import 'mock_options.dart' show MockOptionsSettings;
import 'mock_options_logic.dart' show prefMockSend, testOffsetsHint;
import 'ntrip_logic.dart';
import 'ntrip_profiles.dart' show ntripArgs, ntripPortOf, typeTcp;
import 'settings_transfer.dart';
import 'ntrip_settings.dart';
import 'receiver_picker.dart';
import 'recording_view.dart';
import 'output_settings.dart';
import 'alarm_view.dart' show AlarmSettings, pushAlarms;
import 'l10n.dart';
import 'text_fit.dart';
import 'lang_settings.dart';
import 'usb_radio_settings.dart';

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

  /// Each test offset field's last seen setLiveArgs stamp and its key's count (R10-A1).
  final Map<String, (DateTime, int)> _offsetShown = {};

  /// The setLiveArgs stamp made by typing in an offset field: that field keeps its state.
  DateTime? _offsetTyped;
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
  // another profile is shown: the last Test was about another caster (R11-A5)
  void _profileChanged() => _setTestResult("");

  @override
  void dispose() {
    ntripFieldsGen.removeListener(_profileChanged);
    unawaited(saveActive(prefService)); // the edits made here, into the active profile
    dlog("settings event stream cancel");
    event_stream_sub?.cancel();
    super.dispose();
  }

  @override
  void initState() {
    super.initState();
    ntripFieldsGen.addListener(_profileChanged);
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
              final why = err is String && err.isNotEmpty ? trFrom(err) : tr("the caster sent no stream list");
              _setTestResult(tr("Could not get the stream list: {why}", {"why": why}));
              return;
            }

            // STR rows only; short or garbled rows are skipped (ntrip_logic.dart)
            final ref = streamRef(prefService, mapExternalDevPos.value == null ? null : (mapExternalDevPos.value!.latitude, mapExternalDevPos.value!.longitude));
            final rows = parseStreamRows(oriMpl,
                ref: ref, nearestFirst: prefService.get('list_nearest_streams_first') as bool? ?? true);
            dlog("mount_point_str_list: ${rows.length} streams, distance ${ref == null ? 'unknown' : 'known'}");
            _setTestResult(rows.isEmpty ? tr("The caster answered but lists no streams") : tr("OK, the caster lists {rows} streams", {"rows": rows.length}));
            if (testOnly) {
              return;
            }
            String? chosenMountpoint;
            // Test, then Choose stream before the answer: two answers, one chooser (R14-A10)
            if (mounted && rows.isNotEmpty && !_chooserOpen) {
              _chooserOpen = true;
              try {
                chosenMountpoint = await showStreamChooser(context, rows, ref: ref);
              } finally {
                _chooserOpen = false;
              }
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
      child: ValueListenableBuilder<int>(
        valueListenable: settingsGen, // settings stored from a file: every field reads its pref again (R12-B4)
        builder: (context, gen, _) => PrefPage(key: ValueKey('settings_page_$gen'), children: [
        PrefTitle(title: headingText("Receiver")),
        ValueListenableBuilder<String>(
          valueListenable: connectSelectedDevice,
          builder: (context, sum, _) => ListTile(
            title: Text(tr("Receiver")),
            subtitle: Text(receiverChosen(prefService) ? trFrom(sum) : tr("None chosen")),
            trailing: TextButton(onPressed: () => pickReceiver(context), child: Text(tr("Change"))),
            onTap: () => pickReceiver(context),
          ),
        ),
        const ReachSettings(),
        PrefSwitch(
            title: PhraseText(trPhrases("Connect when the device starts")),
            subtitle: Text(tr("On Android 14 and later Android may refuse this after a restart; a notification then offers Tap to connect.")),
            pref: 'autostart'),
        PrefDropdown<String>(
          title: Text(tr("Speed unit")),
          pref: 'speed_unit',
          items: [
            DropdownMenuItem(value: "auto", child: Text(tr("Automatic"))),
            DropdownMenuItem(value: "kmh", child: Text("km/h")),
            DropdownMenuItem(value: "mph", child: Text("mph")),
            DropdownMenuItem(value: "knots", child: Text(tr("knots"))),
          ],
        ),
        PrefDropdown<String>(
          title: Text(tr("Look")),
          pref: 'app_theme',
          items: [
            for (final id in themeIds) DropdownMenuItem(value: id, child: FittedBox(fit: BoxFit.scaleDown, alignment: Alignment.centerLeft, child: Text(themeLabels[id]!, maxLines: 1))),
          ],
          onChange: (String? v) => themeId.value = v ?? defaultThemeId,
        ),
        PrefDropdown<String>(
          title: Text(tr("Font")),
          subtitle: Text(tr("B612 was made for aircraft cockpit displays")),
          pref: 'app_font',
          items: [
            for (final id in fontIds) DropdownMenuItem(value: id, child: Text(fontLabels[id]!)),
          ],
          onChange: (String? v) => fontId.value = v ?? defaultFontId,
        ),
        const LanguageSettings(), // WP10: language, keep the screen on
        PrefDropdown<String>(
          title: Text(tr("Coordinate format")),
          subtitle: Text(tr("Latitude / longitude on screen and in Copy")),
          pref: 'coord_format',
          items: [
            // one line on a narrow phone: the example shrinks instead of wrapping over the underline
            for (final e in coordFormatLabels.entries)
              DropdownMenuItem(value: e.key, child: FittedBox(fit: BoxFit.scaleDown, alignment: Alignment.centerLeft, child: Text(e.value, maxLines: 1))),
          ],
        ),
        PrefDropdown<String>(
          title: Text(tr("Heights and accuracy in")),
          pref: 'len_unit',
          // the service words the accuracy alarm in this unit (R5-A4)
          onChange: (v) => unawaited(pushAlarms(PrefService.of(context, listen: false), lenUnit: v)),
          items: [
            for (final e in lenUnitLabels.entries) DropdownMenuItem(value: e.key, child: Text(e.value)),
          ],
        ),
        PrefDropdown<String>(
          title: Text(tr("Time shown in")),
          pref: 'time_ref',
          items: [
            for (final e in timeRefLabels.entries) DropdownMenuItem(value: e.key, child: Text(e.value)),
          ],
        ),
        PrefTitle(title: headingText("DEMO replay")),
        const DemoSettings(),
        PrefTitle(title: headingText("Sent to Android")),
        const MockOptionsSettings(),
        PrefTitle(title: headingText("Accuracy shown to apps")),
        PrefText(
          key: const ValueKey('device_cep'),
          pref: 'device_cep',
          decoration: InputDecoration(
            labelText: tr("Receiver accuracy, CEP (m)"),
            helperText: tr("From the receiver's spec sheet. Used with HDOP when the receiver does not report its accuracy (NMEA GST or u-blox PUBX)."),
            helperMaxLines: 12, // R17-A3: three lines ended the sentence in "..." at text 1.5
            hintText: tr("Example: 5"),
          ),
          hintText: tr("Example: 5"),
          validator: validateDoublePositive,
          keyboardType: const TextInputType.numberWithOptions(decimal: true, signed: false),
        ),
        PrefTitle(
            title: headingText("Corrections (RTK / NTRIP)"),
            subtitle: Text(
              tr("Only for receivers that accept RTK corrections, such as u-blox F9P based ones."),
              style: Theme.of(context).textTheme.bodySmall,
            )),
        PrefSwitch(
          title: Text(tr("Use RTK corrections (NTRIP)")),
          pref: 'use_ntrip',
          onChange: (bool? v) async {
            await prefService.set('disable_ntrip', !(v ?? false)); // what the service reads
            if (mounted) {
              setState(() {});
            }
          },
        ),
        if (prefService.get('use_ntrip') as bool? ?? false)
          ValueListenableBuilder<int>(
            valueListenable: ntripFieldsGen, // a switched or imported profile: fields read their prefs again
            builder: (context, gen, _) => Column(
              key: ValueKey('ntrip_fields_$gen'),
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [const NtripProfileBar(), ...ntripSourceFields(context, _changed), ...ntripFields(context), ...ntripGgaFields(context, _changed), ntripRecField()],
            ),
          ),
        const UsbRadioSettings(),
        PrefTitle(title: headingText("Recording")),
        const RecordingSettings(),
        PrefTitle(title: headingText("Output to other apps")),
        const OutputSettings(),
        PrefTitle(title: headingText("Alarms")),
        const AlarmSettings(),
        PrefTitle(title: headingText("Experimental features")),
        const ExperimentalSettings(),
        PrefTitle(title: headingText("Settings file")),
        const SettingsTransferSection(),
        PrefTitle(title: headingText("Advanced")),
        ExpansionTile(
          title: Text(tr("Advanced settings")),
          children: [
            PrefCheckbox(
                title: Text(tr("Secure Bluetooth connection")),
                subtitle: Text(tr("Turn off only if an old receiver will not connect")),
                pref: 'secure'),
            ListTile(
              title: Text(tr("Test offsets")),
              subtitle: Text(testOffsetsHint(PrefService.of(context).get(prefMockSend))),
            ),
            for (final (key, label, hint) in [
              ('mock_timestamp_offset_secs', tr("Time offset (seconds)"), tr("Example: -1.5")),
              ('mock_lat_offset_meters', tr("Latitude offset (meters)"), tr("Example: -2.5")),
              ('mock_lon_offset_meters', tr("Longitude offset (meters)"), tr("Example: 3.5")),
              ('mock_alt_offset_meters', tr("Altitude offset (meters)"), tr("Example: -10.5")),
            ])
              ValueListenableBuilder<DateTime>(
                  valueListenable: setLiveArgsTs,
                  builder: (BuildContext context, DateTime setTs, Widget? child) {
                    // a new field only for a change made outside the fields (Clear, Remove offset,
                    // the map): one per keystroke closed the keyboard (R10-A1). Not judged by the
                    // stored value: a text the field refused is not stored, and Clear must still
                    // replace it (R11-A1)
                    final shown = _offsetShown[key];
                    final gen = shown == null ? 0 : (shown.$1 == setTs || setTs == _offsetTyped ? shown.$2 : shown.$2 + 1);
                    _offsetShown[key] = (setTs, gen);
                    return PrefText(
                      key: ValueKey('${key}_$gen'),
                      pref: key,
                      decoration: InputDecoration(
                        labelText: label,
                        suffixIcon: IconButton(
                            tooltip: tr("Clear"),
                            icon: const Icon(Icons.clear),
                            onPressed: () async {
                              await prefService.set(key, '0.0');
                              await setLiveArgs();
                            }),
                      ),
                      hintText: hint,
                      validator: validateDouble,
                      keyboardType: const TextInputType.numberWithOptions(decimal: true, signed: true),
                      onChange: (s) async {
                        await setLiveArgs();
                        _offsetTyped = setLiveArgsTs.value; // typed here: the fields have it
                      },
                    );
                  }),
            Padding(
              padding: const EdgeInsets.all(8),
              child: Align(
                alignment: Alignment.centerLeft,
                child: OutlinedButton(onPressed: removeOffsets, child: Text(tr("Reset all position offsets"))),
              ),
            ),
          ],
        ),
        ]),
      ),
    );
  }

  bool _chooserOpen = false;

  Future<void> _listStreams({required bool testOnly}) async {
    final args = ntripArgs(prefService.get);
    String host = "${args['ntrip_host'] ?? ''}";
    String port = "${args['ntrip_port'] ?? ''}";
    if (args['ntrip_type'] == typeTcp) {
      _setTestResult(tr("A TCP stream has no stream list: connect to try it"));
      return;
    }
    if (host.isEmpty || port.isEmpty) {
      _setTestResult(tr("Enter the caster host and port first"));
      return;
    }
    _testOnly = testOnly;
    testResult.value = tr("Asking the caster...");
    setState(() {
      loading = !testOnly;
    });
    try {
      final retCode = (await methodChannel.invokeMethod("get_mountpoint_list", args)) as int? ??
          -1;
      dlog("get_mountpoint_list req waiting callback ret: $retCode");
    } catch (e) {
      if (mounted) {
        setState(() {
          loading = false;
        });
      }
      _setTestResult(tr("Could not ask the caster: {e}", {"e": e}));
    }
  }

  void _changed() {
    if (mounted) {
      setState(() {});
    }
  }

  List<Widget> ntripFields(BuildContext context) {
    final tcp = prefService.get('ntrip_type') == typeTcp;
    return [
      PrefText(
          label: tr("Caster host"),
          pref: 'ntrip_host',
          validator: (str) {
            str = str.toString();
            if (str == "") {
              return tr("Invalid Host domain/IP");
            }
            return null;
          }),
      PrefText(
          label: tr("Port"),
          pref: 'ntrip_port',
          validator: (str) {
            // as the service reads it: 1..65535 in decimal digits (R11-B1)
            return ntripPortOf(str.toString()) == null ? tr("Invalid port") : null;
          }),
      if (!tcp) ...[
      PrefText(label: tr("User"), pref: 'ntrip_user', validator: (str) => null),
      PrefText(label: tr("Password"), pref: 'ntrip_pass', obscureText: true, validator: (str) => null),
      ValueListenableBuilder<DateTime>(
          valueListenable: setMountpointTs,
          builder: (BuildContext context, DateTime setTs, Widget? child) {
            return PrefText(
                key: ValueKey('mountpoint_${setTs.millisecondsSinceEpoch}'),
                label: tr("Stream (mount point)"),
                pref: 'ntrip_mountpoint',
                validator: (str) {
                  if (str == null) {
                    return tr("Invalid mount point");
                  }
                  return null;
                });
          }),
      Padding(
        padding: const EdgeInsets.all(5.0),
        child: Wrap(spacing: 8, children: [
          ElevatedButton(
            child: Text(tr("Choose stream...")),
            onPressed: () => _listStreams(testOnly: false),
          ),
          OutlinedButton(
            child: Text(tr("Test")),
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
      ],
      if (!tcp) ...[
      PrefCheckbox(
          title: PhraseText(trPhrases("Nearest streams first")),
          subtitle: Text(tr("Uses the receiver's position from this session, or the reference below")),
          pref: 'list_nearest_streams_first'),
      ValueListenableBuilder<DateTime>(
          valueListenable: setLiveArgsTs,
          builder: (BuildContext context, DateTime setTs, Widget? child) {
            // R17-A6: as the field's own label it ended in "..." at text 1.5; it stands above
            return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
              Padding(
                  padding: const EdgeInsets.fromLTRB(16, 12, 16, 0),
                  child: Text(tr("Reference position (lat, lon)"), style: Theme.of(context).textTheme.bodySmall)),
              PrefText(
                key: ValueKey('ref_lat_lon_${setTs.millisecondsSinceEpoch}'),
                pref: 'ref_lat_lon',
                hintText: tr("Example: 6.691289,101.674621"),
                validator: (String? t) {
                  if (t != null && t.contains(",")) {
                    List<String> parts = t.split(",");
                    if (parts.length == 2) {
                      if (double.tryParse(parts[0]) != null && double.tryParse(parts[1]) != null) {
                        return null;
                      }
                    }
                  }
                  return tr("Please enter a valid location: latitude, longitude");
                }),
            ]);
          }),
      ],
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
