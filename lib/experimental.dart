// Experimental features (Dec 2026, WP13): what the developer has not confirmed on a real device
// ships behind one switch in Settings, off by default. ONE registry, kept equal to the service's
// experimental.java by test/experimental_test.dart. Promoting a feature out of experimental (the
// owner confirmed it on a device) = set its `tested` to true here and in experimental.java.
// Entries with `built: false` are reserved names: not shown, nothing gated, until they exist.
import 'dart:async';

// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:pref/pref.dart';

import 'channels.dart';
import 'l10n.dart';
import 'text_fit.dart';

class ExpFeature {
  final String id, name, why;
  final bool tested, built;
  const ExpFeature(this.id, this.name, this.why, {required this.tested, required this.built});
}

// one entry per line: the parity test reads this list and experimental.java's FEATURES
const List<ExpFeature> expFeatures = [
  ExpFeature("ble", "Bluetooth LE receivers", "Not yet tested by the developer with a real Bluetooth LE receiver: the scan, the connection, the receiver battery level and Qstarz receivers (they connect over Bluetooth LE).", tested: false, built: true),
  ExpFeature("usb", "USB receivers", "Not yet tested by the developer with a real USB receiver: standard CDC devices and the FTDI, CP210x, PL2303 and CH34x chips.", tested: false, built: true),
  ExpFeature("tcp", "Network (TCP) receivers", "Not yet tested by the developer with a real receiver or bridge that sends NMEA over a network.", tested: false, built: true),
  ExpFeature("ublox", "u-blox receiver settings", "Sends configuration commands to a u-blox receiver. Not yet tested by the developer on a real u-blox receiver.", tested: false, built: true),
  ExpFeature("racebox", "RaceBox receivers", "Not yet tested by the developer with a real RaceBox Mini or Micro: its binary data message over Bluetooth LE, read from a public description of the protocol. Needs Bluetooth LE receivers turned on too.", tested: false, built: true),
  ExpFeature("ubx_only", "u-blox receivers without NMEA", "Not yet tested by the developer with a real receiver set to send only u-blox binary messages: the position is made from NAV-PVT (with NAV-DOP and NAV-SAT) while no NMEA RMC arrives.", tested: false, built: true),
  ExpFeature("usb_radio", "Corrections from a USB serial radio", "Not yet tested by the developer with a real radio: RTCM corrections read from a second USB serial device and sent to the receiver instead of NTRIP.", tested: false, built: true),
  ExpFeature("serial_port", "Device serial ports", "Not yet tested by the developer on a real device: a serial port (/dev/tty*) of a car head unit or similar. Most phones and tablets do not let apps open one.", tested: false, built: true),
  ExpFeature("pointperfect", "u-blox PointPerfect corrections", "Not built: u-blox switched off PointPerfect over MQTT on 30 September 2026. Its NTRIP service works with the NTRIP client in Settings > Corrections (RTK / NTRIP).", tested: false, built: false),
  ExpFeature("out_udp_bt", "UDP and Bluetooth output", "Sends the receiver's NMEA sentences over UDP, and to a device that connects to this phone over Bluetooth (serial port). Not yet tested by the developer with real devices.", tested: false, built: true),
  ExpFeature("ntrip_server", "NTRIP server and local caster", "Sends the receiver's RTCM corrections to an NTRIP caster, or serves them to NTRIP clients from this phone. Not yet tested by the developer with a real base receiver or caster.", tested: false, built: true),
  ExpFeature("ublox_base", "u-blox base station setup", "Survey-in, a fixed base position, RTCM output, raw data (RAWX / SFRBX) and reading settings back on a u-blox receiver. Not yet tested by the developer on a real u-blox receiver.", tested: false, built: true),
  ExpFeature("septentrio", "Septentrio receiver setup", "Sends setup commands (rover, NMEA output, corrections input, RTCM output, base) to a Septentrio receiver. Not yet tested by the developer on a real Septentrio receiver.", tested: false, built: true),
];

const prefExpOn = 'exp_on';
String expPref(String id) => 'exp_$id';

ExpFeature? expFeature(String id) {
  for (final f in expFeatures) {
    if (f.id == id) {
      return f;
    }
  }
  return null;
}

/// The features listed in Settings: built and not yet confirmed.
List<ExpFeature> get expShown => [for (final f in expFeatures) if (f.built && !f.tested) f];

/// Every stored switch (the master and one per listed feature).
List<String> get expPrefKeys => [prefExpOn, for (final f in expShown) expPref(f.id)];

/// A feature may be used: not in the registry, confirmed (tested), or both switches on.
/// Anything but `true` is off (an unset switch is off: experimental is off by default).
bool expAllowedOf(String id, Object? masterOn, Object? featureOn) {
  final f = expFeature(id);
  if (f == null || f.tested) {
    return true;
  }
  return masterOn == true && featureOn == true;
}

bool expAllowed(String id, BasePrefService p) => expAllowedOf(id, p.get<Object>(prefExpOn), p.get<Object>(expPref(id)));

/// The ids switched on (master on and the feature on); what the service is told.
List<String> expOnIds(Object? masterOn, Object? Function(String key) get) =>
    masterOn != true ? const [] : [for (final f in expShown) if (get(expPref(f.id)) == true) f.id];

/// The experimental feature a receiver choice needs, or null: same rule as the service
/// (experimental.feature_of). Bluetooth LE: found by the scan, an LE-only paired device
/// (Android's DEVICE_TYPE_LE = 2), or a Qstarz (connected over Bluetooth LE by the service).
String? expFeatureOfSource(String source, {bool ble = false}) => switch (source) {
      "usb" => "usb",
      "tcp" => "tcp",
      "serial" => "serial_port",
      "bt" => ble ? "ble" : null,
      _ => null,
    };

bool usesBle({required String name, required int btType, required bool scanned}) =>
    scanned || btType == 2 || name.startsWith("QSTARZ");

/// A RaceBox Mini / Micro by its advertised name (same rule as the service's
/// pvt_rules.is_racebox_name): it also needs the experimental "racebox" feature.
bool isRaceBoxName(String name) => name.trim().toLowerCase().startsWith("racebox");

/// The experimental features a Bluetooth receiver needs that are off, first one first; null when
/// it may connect. Needs [allowed] for each id (expAllowed in the app).
String? expOffForBt({required String name, required bool ble, required bool Function(String id) allowed}) {
  if (ble && !allowed("ble")) {
    return "ble";
  }
  if (isRaceBoxName(name) && !allowed("racebox")) {
    return "racebox";
  }
  return null;
}

/// Why the service did not connect; the same words as experimental.java refusal_text.
String expRefusalText(String id) =>
    "Not connected: this receiver needs an experimental feature that is turned off (${expFeature(id)?.name ?? id}). Turn it on in Settings > Experimental features.";

/// The status detail while a receiver sends its position only as binary messages whose
/// experimental feature is off (WP16: u-blox NAV-PVT without NMEA, RaceBox).
String pvtOffDetail(String id) => tr(
    "The receiver sends its position only as binary messages. To use them, turn on \"{name}\" in Settings > Experimental features.",
    {"name": tr(expFeature(id)?.name ?? id)});

/// The trace line of a change: ids and on/off only.
String expLogLine(bool masterOn, List<String> ids) => "experimental: ${masterOn ? "on" : "off"}, features on: ${ids.isEmpty ? "none" : ids.join(",")}";

/// The picker's line under a source or a receiver that is off.
String get expOffHint => tr("Experimental, turned off. Turn it on in Settings > Experimental features.");

/// Tells the service the switches (kept there for boot and Tasker starts, as the language is).
Future<void> tellServiceExperimental(BasePrefService p) async {
  final on = p.get<Object>(prefExpOn) == true;
  final ids = expOnIds(on, p.get<Object>);
  try {
    await methodChannel.invokeMethod('set_experimental', {"on": on, "ids": ids});
  } catch (e) {
    dlog("set_experimental failed: ${e.runtimeType}");
  }
}

Future<void> setExpSwitch(BasePrefService p, String key, bool on) async {
  await p.set(key, on);
  await tellServiceExperimental(p);
}

/// "Turn off all experimental features": the master and every feature off, one trace line.
Future<void> turnOffAllExperimental(BasePrefService p) async {
  final was = expOnIds(p.get<Object>(prefExpOn) == true, p.get<Object>);
  for (final k in expPrefKeys) {
    await p.set(k, false);
  }
  dlog("experimental: all turned off (${was.length} features were on)");
  await tellServiceExperimental(p);
}

/// Rebuilds when an experimental switch changes.
class ExpListen extends StatefulWidget {
  final Widget Function(BuildContext, BasePrefService) builder;
  const ExpListen({super.key, required this.builder});
  @override
  State<ExpListen> createState() => _ExpListenState();
}

class _ExpListenState extends State<ExpListen> {
  late final BasePrefService _p = PrefService.of(context, listen: false);

  void _changed() {
    if (mounted) {
      setState(() {});
    }
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    for (final k in expPrefKeys) {
      _p.removeKeyListener(k, _changed);
      _p.addKeyListener(k, _changed);
    }
  }

  @override
  void dispose() {
    for (final k in expPrefKeys) {
      _p.removeKeyListener(k, _changed);
    }
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => widget.builder(context, _p);
}

/// Settings > Experimental features: an honest note, the master switch, one switch per feature
/// (greyed out while the master is off, so people see what exists) and "Turn off all".
class ExperimentalSettings extends StatelessWidget {
  const ExperimentalSettings({super.key});

  Future<void> _offAll(BuildContext context, BasePrefService p) async {
    await turnOffAllExperimental(p);
    if (context.mounted) {
      ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(tr("All experimental features are turned off."))));
    }
  }

  @override
  Widget build(BuildContext context) {
    return ExpListen(builder: (context, p) {
      final t = Theme.of(context).textTheme;
      final master = p.get<Object>(prefExpOn) == true;
      final anyOn = master || expShown.any((f) => p.get<Object>(expPref(f.id)) == true);
      return Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.stretch, children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(16, 4, 16, 8),
          child: Text(
            tr("These features have not been tested by the developer on real devices. They may not work, or may work only with some receivers. Each one moves out of this list once it is confirmed on a real device. Reports are welcome: Menu > Report an issue."),
            style: t.bodyMedium,
          ),
        ),
        CheckboxListTile(
          key: const ValueKey('exp_on'),
          title: Text(tr("Experimental features")),
          subtitle: Text(master ? tr("On: the features ticked below can be used.") : tr("Off: none of the features below can be used.")),
          value: master,
          onChanged: (v) => unawaited(setExpSwitch(p, prefExpOn, v == true)),
        ),
        for (final f in expShown)
          CheckboxListTile(
            key: ValueKey('exp_${f.id}'),
            contentPadding: const EdgeInsets.only(left: 32, right: 16),
            enabled: master,
            title: PhraseText(shownPhrases(tr(f.name))),
            subtitle: Text(tr(f.why)),
            value: p.get<Object>(expPref(f.id)) == true,
            onChanged: master ? (v) => unawaited(setExpSwitch(p, expPref(f.id), v == true)) : null,
          ),
        Padding(
          padding: const EdgeInsets.fromLTRB(16, 4, 16, 8),
          child: Align(
            alignment: Alignment.centerLeft,
            child: OutlinedButton.icon(
              key: const ValueKey('exp_off_all'),
              icon: const Icon(Icons.block),
              label: PhraseText(trPhrases("Turn off all experimental features")), // R13-A6
              onPressed: anyOn ? () => _offAll(context, p) : null,
            ),
          ),
        ),
      ]);
    });
  }
}
