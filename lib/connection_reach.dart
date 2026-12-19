// Connection reach (Dec 2026, WP8): the reconnect interval and give-up count, "open an app after
// connecting", the DEMO replay source, a Bluetooth LE scan in the receiver picker and the USB
// chip / port choice. Pure rules first (tested in test/connection_reach_test.dart), then the
// widgets. The service side is connect_reach.java / demo_replay.java / usb_chips.java / ble_scan.java.
import 'dart:async';

// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:pref/pref.dart';

import 'channels.dart';
import 'connect.dart';
import 'main.dart';
import 'ui_logic.dart';
import 'experimental.dart';
import 'text_fit.dart';
import 'l10n.dart';

// ---- auto-reconnect ----

/// The intervals offered; the service takes only these (connect_reach.RECONNECT_SECS).
const reconnectIntervals = [5, 15, 30, 60];
const defaultReconnectSecs = 15;

/// Give up after this many failed tries in a row; 0 = never (as before).
const giveUpChoices = [0, 3, 10, 30, 100];

int _intOf(Object? v) => v is int ? v : (v is num ? v.toInt() : int.tryParse("${v ?? ""}".trim()) ?? -1);

int reconnectSecsOf(Object? v) {
  final n = _intOf(v);
  return reconnectIntervals.contains(n) ? n : defaultReconnectSecs;
}

int giveUpOf(Object? v) {
  final n = _intOf(v);
  return giveUpChoices.contains(n) ? n : 0;
}

/// The interval of the running session (the service's session_info), else the setting's.
int sessionReconnectSecs(Object? info, Object? pref) {
  final v = info is Map ? info["reconnect_secs"] : null;
  return v is int && reconnectIntervals.contains(v) ? v : reconnectSecsOf(pref);
}

/// The Connecting screen between two tries (same words as connect_reach.reconnect_text).
String reconnectLostText(int secs) => "Link lost. Trying again every $secs seconds.";

String reconnectSubtitle(int secs, int giveUp) => giveUp == 0
    ? tr("Tries again every {secs} seconds until you disconnect", {"secs": secs})
    : tr("Tries again every {secs} seconds, gives up after {giveUp} tries in a row", {"secs": secs, "giveUp": giveUp});

String giveUpLabel(int n) => n == 0 ? tr("Never") : tr("After {n} tries", {"n": n});

/// "Ask the receiver for satellite data when it sends none" (R40-5), default on.
const askGsvPref = 'ask_gsv';

/// R42: what the switch sends (the families ticked under it, gsv_ask.java) and that off stops it.
const askGsvNote =
    "Once per connection, when positions arrive without a satellite list (GSV sentences), the app sends the documented commands that turn GSV output on for the receiver families ticked below. A receiver may act on its own family's command; how it handles the others is not known. The app never sends a save, reset or speed-change command; where a receiver keeps the change by itself, or a command also turns on other sentences, its row says so. Turn this off and the app sends none of them.";

/// The group under the switch (folded until opened).
const askGsvGroupTitle = "Receiver families to ask";

const _gsvOnly = "Asks for GSV only. Not saved by this command.";

/// R42: one checkbox per receiver family, in gsv_ask.java's FAMILIES order (id, name, what the
/// command does besides GSV and whether the receiver keeps it; sources in gsv_ask.java).
/// Pref and connect arg: askGsvFamilyPref(id), on unless the person unticked it.
const List<(String, String, String)> askGsvFamilies = [
  ("ublox", "u-blox", _gsvOnly),
  ("hemisphere", "Hemisphere", _gsvOnly),
  ("quectel", "Quectel", _gsvOnly),
  ("unicore", "Unicore", _gsvOnly),
  (
    "mtk",
    "MediaTek (MTK)",
    "Its one command sets the whole sentence list: it may also turn on other sentences (GLL, VTG, ZDA) and turns off the PMTKCHN sentence. The receiver may keep it while its backup battery lasts. The OpenStreetMap wiki lists MediaTek chips for the Holux M-1000, M-1200, M-241 and M-1000C."
  ),
  (
    "sirf",
    "SiRF",
    "Asks for GSV only. A SiRF receiver keeps it after power-off, in battery-backed memory. The OpenStreetMap wiki lists SiRFstar III chips for the Holux GR-213, GPSlim236 and GPSlim240."
  ),
  ("garmin", "Garmin", "Asks for GSV only, with the command of Garmin's GPS 18x manual. The receiver may keep it after power-off."),
  ("airoha", "Airoha", "Asks for GSV only. The receiver may keep it after power-off while its backup battery lasts."),
  ("skytraq", "SkyTraq", "Asks for GSV only, with a short binary command. The receiver may keep it while its backup battery lasts."),
  ("casic", "CASIC (Hangzhou Zhongke)", _gsvOnly),
  ("st", "ST Teseo", _gsvOnly),
];

String askGsvFamilyPref(String id) => "ask_gsv_$id";

/// How many families are ticked (a family is on unless its pref is false).
int askGsvFamiliesOn(BasePrefService p) => askGsvFamilies.where((f) => p.get<Object>(askGsvFamilyPref(f.$1)) != false).length;

/// The reach part of the connect args.
Map<String, Object?> reachArgs(BasePrefService p) {
  final app = (p.get<Object>('open_app') ?? "").toString().trim();
  return {
    "reconnect_interval_secs": reconnectSecsOf(p.get<Object>('reconnect_interval_secs')),
    "reconnect_max_tries": giveUpOf(p.get<Object>('reconnect_max_tries')),
    askGsvPref: p.get<Object>(askGsvPref) != false, // on unless the person turned it off (R40-5)
    for (final f in askGsvFamilies) askGsvFamilyPref(f.$1): p.get<Object>(askGsvFamilyPref(f.$1)) != false, // R42
    if (app.isNotEmpty) "open_app": app,
  };
}

// ---- DEMO replay ----

// demoSourceId, demoName and the DEMO connect args are in ui_logic.dart with the other sources.

/// The running session replays a file: "" no, "local" shown here only, "sent" also sent to apps.
final ValueNotifier<String> demoSession = ValueNotifier("");

String demoSessionOf(String source, Object? demoMock) =>
    source != demoSourceId ? "" : (demoMock == true ? "sent" : "local");

String demoBannerText(String s) => s == "sent"
    ? tr("DEMO - positions from a recorded file, SENT to other apps")
    : tr("DEMO - positions from a recorded file, shown here only");

String get demoMockWarning => tr("Other apps (maps, navigation, Tasker) will get the recorded positions as if they were your real location, until you disconnect. Use this only to test those apps.");

// ---- Bluetooth LE scan ----

class BleFound {
  final String addr, name;
  final bool nus;
  final int rssi;
  const BleFound(this.addr, this.name, this.nus, this.rssi);
}

/// The scan's receivers: named, not already in the paired list, and offering the Nordic UART
/// service (Qstarz and other BLE receivers use it) or named like a GNSS receiver. Strongest first.
(List<BleFound>, String?) bleScanResult(Object? r, Set<String> paired) {
  if (r is! Map) {
    return (const [], tr("The scan gave no answer."));
  }
  final p = r["problem"];
  final out = <BleFound>[];
  final devs = r["devices"];
  for (final d in devs is List ? devs : const []) {
    if (d is! Map) {
      continue;
    }
    final a = d["addr"], n = d["name"], rssi = d["rssi"];
    if (a is! String || a.isEmpty || n is! String || n.trim().isEmpty || paired.contains(a)) {
      continue;
    }
    final nus = d["nus"] == true;
    if (!nus && !looksLikeReceiver(PairedDevice(a, n.trim()))) {
      continue;
    }
    out.add(BleFound(a, n.trim(), nus, rssi is int ? rssi : -127));
  }
  out.sort((x, y) => x.nus != y.nus ? (x.nus ? -1 : 1) : y.rssi.compareTo(x.rssi));
  return (out, p is String && p.isNotEmpty ? p : null);
}

/// The name of the chosen Bluetooth receiver when it came from the scan and is not paired.
String scannedNameFor(String addr, BasePrefService p) {
  if (addr.isEmpty || p.get<Object>('ble_scan_addr') != addr) {
    return "";
  }
  return (p.get<Object>('ble_scan_name') ?? "").toString().trim();
}

/// Connect args for a receiver found by the scan and not paired: Bluetooth LE, with its name.
Map<String, Object?> btScanArgs(String addr, Map<String, String> bdMap, BasePrefService p) {
  final n = scannedNameFor(addr, p);
  if (bdMap.containsKey(addr) || n.isEmpty) {
    return const {"bt_le": false};
  }
  return {"bt_le": true, "bt_name": n};
}

Future<(List<BleFound>, String?)> runBleScan(Set<String> paired) async {
  try {
    final r = await methodChannel.invokeMethod<Object>('ble_scan', {"ms": 10000});
    return bleScanResult(r, paired);
  } catch (e) {
    dlog("ble_scan failed: ${e.runtimeType}");
    return (const <BleFound>[], tr("The scan could not run."));
  }
}

// ---- USB ----

const _chipNames = {
  "cdc": "standard CDC",
  "ftdi": "FTDI",
  "cp210x": "Silicon Labs CP210x",
  "pl2303": "Prolific PL2303",
  "ch34x": "WCH CH340/CH341",
};

/// The picker's line under a USB device: its chip, and its port count when it has several.
String usbDeviceSubtitle(Map<String, Object?> d) {
  final chip = (d["chip"] ?? (d["cdc"] == true ? "cdc" : "generic")).toString();
  final ports = d["ports"] is int ? d["ports"] as int : 1;
  final name = _chipNames[chip];
  if (name == null) {
    return ports == 0
        ? tr("Not a USB serial device Bluetooth GNSS can drive")
        : tr("USB serial, may not work: not a standard CDC device or a known chip");
  }
  return tr("USB serial ({name}){ports}", {"name": name, "ports": ports > 1 ? tr(", {n} ports", {"n": ports}) : ""});
}

/// A device with several serial ports (GNSS Master style dual receivers, CP2105, FT2232):
/// the person picks one. Null when dismissed.
Future<int?> askUsbPort(BuildContext context, int ports, int current) => showDialog<int>(
      context: context,
      builder: (context) => SimpleDialog(
        title: Text(tr("Which port sends the NMEA data?")),
        children: [
          for (var i = 0; i < ports; i++)
            SimpleDialogOption(
              onPressed: () => Navigator.pop(context, i),
              child: Padding(
                padding: const EdgeInsets.symmetric(vertical: 8),
                child: Text(tr("Port {i}{used}", {"i": i + 1, "used": i == current ? tr(" (last used)") : ""})),
              ),
            ),
        ],
      ),
    );

// ---- widgets ----

/// Rebuilds when one of [keys] changes in the preferences.
class PrefListen extends StatefulWidget {
  final List<String> keys;
  final Widget Function(BuildContext, BasePrefService) builder;
  const PrefListen({super.key, required this.keys, required this.builder});
  @override
  State<PrefListen> createState() => _PrefListenState();
}

class _PrefListenState extends State<PrefListen> {
  void _changed() {
    if (mounted) {
      setState(() {});
    }
  }

  @override
  void initState() {
    super.initState();
    for (final k in widget.keys) {
      prefService.addKeyListener(k, _changed);
    }
  }

  @override
  void dispose() {
    for (final k in widget.keys) {
      prefService.removeKeyListener(k, _changed);
    }
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => widget.builder(context, prefService);
}

/// Settings > Receiver: reconnect, its interval and give-up count, the app to open.
class ReachSettings extends StatelessWidget {
  const ReachSettings({super.key});
  @override
  Widget build(BuildContext context) {
    return Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.stretch, children: [
      PrefSwitch(
        title: PhraseText(trPhrases("Reconnect if the link drops")),
        subtitle: PrefListen(
          keys: const ['reconnect_interval_secs', 'reconnect_max_tries'],
          builder: (context, p) => Text(reconnectSubtitle(
              reconnectSecsOf(p.get<Object>('reconnect_interval_secs')), giveUpOf(p.get<Object>('reconnect_max_tries')))),
        ),
        pref: 'reconnect',
      ),
      PrefDropdown<int>(
        title: Text(tr("Try again every")),
        pref: 'reconnect_interval_secs',
        items: [for (final s in reconnectIntervals) DropdownMenuItem(value: s, child: choiceText(tr("{n} seconds", {"n": s})))],
      ),
      PrefDropdown<int>(
        title: Text(tr("Give up")),
        pref: 'reconnect_max_tries',
        items: [for (final n in giveUpChoices) DropdownMenuItem(value: n, child: choiceText(giveUpLabel(n)))],
      ),
      const OpenAppTile(),
      PrefSwitch(
        title: PhraseText(trPhrases("Ask the receiver for satellite data when it sends none")),
        subtitle: Text(tr(askGsvNote)),
        pref: askGsvPref,
      ),
      const AskGsvFamilies(),
    ]);
  }
}

/// R42: which receiver families the GSV request is sent for; greyed while the request is off.
class AskGsvFamilies extends StatelessWidget {
  const AskGsvFamilies({super.key});
  @override
  Widget build(BuildContext context) {
    return PrefListen(
      keys: [askGsvPref, for (final f in askGsvFamilies) askGsvFamilyPref(f.$1)],
      builder: (context, p) {
        final on = p.get<Object>(askGsvPref) != false;
        return ExpansionTile(
          key: const ValueKey('ask_gsv_families'),
          title: Text(tr(askGsvGroupTitle)),
          subtitle: Text(on
              ? tr("{n} of {total} ticked", {"n": askGsvFamiliesOn(p), "total": askGsvFamilies.length})
              : tr("Not used while the request above is off")),
          children: [
            for (final (id, name, note) in askGsvFamilies)
              PrefCheckbox(
                key: ValueKey('ask_gsv_family_$id'),
                title: Text(name), // a maker's name, the same in every language
                subtitle: Text(tr(note)),
                pref: askGsvFamilyPref(id),
                disabled: !on,
              ),
          ],
        );
      },
    );
  }
}

/// "Open an app after connecting": a launchable app, opened once per connection the person starts.
class OpenAppTile extends StatelessWidget {
  const OpenAppTile({super.key});

  Future<void> _choose(BuildContext context) async {
    List<Map<String, Object?>> apps = const [];
    try {
      final l = await methodChannel.invokeMethod<List<Object?>>('list_launchable_apps');
      apps = [for (final e in l ?? const <Object?>[]) if (e is Map) Map<String, Object?>.from(e)];
    } catch (e) {
      dlog("list_launchable_apps failed: ${e.runtimeType}");
    }
    if (!context.mounted) {
      return;
    }
    final picked = await showDialog<Map<String, Object?>>(
      context: context,
      builder: (context) => SimpleDialog(
        title: PhraseText(trPhrases("Open an app after connecting")),
        children: [
          SimpleDialogOption(
            onPressed: () => Navigator.pop(context, const <String, Object?>{"package": "", "label": ""}),
            child: Padding(padding: EdgeInsets.symmetric(vertical: 8), child: Text(tr("None"))),
          ),
          if (apps.isEmpty)
            Padding(padding: EdgeInsets.all(16), child: Text(tr("No apps found."))),
          for (final a in apps)
            SimpleDialogOption(
              onPressed: () => Navigator.pop(context, a),
              child: Padding(padding: const EdgeInsets.symmetric(vertical: 8), child: Text("${a["label"] ?? a["package"]}")),
            ),
        ],
      ),
    );
    if (picked == null) {
      return;
    }
    await prefService.set('open_app', (picked["package"] ?? "").toString());
    await prefService.set('open_app_label', (picked["label"] ?? "").toString());
  }

  @override
  Widget build(BuildContext context) {
    return PrefListen(
      keys: const ['open_app', 'open_app_label'],
      builder: (context, p) {
        final pkg = (p.get<Object>('open_app') ?? "").toString();
        final label = (p.get<Object>('open_app_label') ?? "").toString();
        return ListTile(
          title: PhraseText(trPhrases("Open an app after connecting")),
          subtitle: Text(pkg.isEmpty
              ? tr("None. Opens the app you choose once, when a connection you started comes up (not after a reconnect). If Bluetooth GNSS is not on screen then, Android does not allow it: a notification offers the app instead.")
              : tr("{label}. Opened once when a connection you started comes up; if Bluetooth GNSS is not on screen then, a notification offers it.", {"label": label.isEmpty ? pkg : label})),
          trailing: TextButton(onPressed: () => _choose(context), child: Text(tr("Choose"))),
          onTap: () => _choose(context),
        );
      },
    );
  }
}

/// Settings > DEMO replay: which file, and whether its positions go to other apps (off by default).
class DemoSettings extends StatelessWidget {
  const DemoSettings({super.key});

  Future<void> _chooseFile(BuildContext context) async {
    final which = await showDialog<String>(
      context: context,
      builder: (context) => SimpleDialog(
        title: Text(tr("DEMO track")),
        children: [
          SimpleDialogOption(
            onPressed: () => Navigator.pop(context, "bundled"),
            child: Padding(padding: EdgeInsets.symmetric(vertical: 8), child: Text(tr("The bundled track (made up, not recorded)"))),
          ),
          SimpleDialogOption(
            onPressed: () => Navigator.pop(context, "file"),
            child: Padding(padding: EdgeInsets.symmetric(vertical: 8), child: Text(tr("An NMEA file on this device..."))),
          ),
        ],
      ),
    );
    if (which == "bundled") {
      await prefService.set('demo_uri', "");
      await prefService.set('demo_name', "");
    } else if (which == "file") {
      try {
        final m = await methodChannel.invokeMethod<Map<Object?, Object?>>('pick_demo_file');
        if (m != null && m["uri"] is String && (m["uri"] as String).isNotEmpty) {
          await prefService.set('demo_uri', m["uri"]);
          await prefService.set('demo_name', (m["name"] ?? "").toString());
        }
      } catch (e) {
        dlog("pick_demo_file failed: ${e.runtimeType}");
      }
    }
    if (sourceOf(prefService.get('source')) == demoSourceId) {
      connectSelectedDevice.value = await getSelectedBdSummary(prefService);
    }
  }

  Future<void> _setMock(BuildContext context, bool on) async {
    if (on) {
      final ok = await showDialog<bool>(
        context: context,
        builder: (context) => AlertDialog(
          title: Text(tr("Send DEMO positions to other apps?")),
          scrollable: true, // a small landscape screen with large text: the whole text stays reachable
          content: Text(demoMockWarning),
          actions: [
            TextButton(onPressed: () => Navigator.pop(context, false), child: Text(tr("Cancel"))),
            FilledButton(onPressed: () => Navigator.pop(context, true), child: Text(tr("Send them"))),
          ],
        ),
      );
      if (ok != true) {
        return;
      }
    }
    await prefService.set('demo_mock', on);
  }

  @override
  Widget build(BuildContext context) {
    return PrefListen(
      keys: const ['demo_uri', 'demo_name', 'demo_mock'],
      builder: (context, p) {
        final mock = p.get<Object>('demo_mock') == true;
        return Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.stretch, children: [
          ListTile(
            title: Text(tr("DEMO track")),
            subtitle: Text(tr("{demo_name}. Try the app without a receiver: choose DEMO in the receiver list.", {"demo_name": demoName(p.get<Object>('demo_uri'), p.get<Object>('demo_name'))})),
            trailing: TextButton(onPressed: () => _chooseFile(context), child: Text(tr("Change"))),
            onTap: () => _chooseFile(context),
          ),
          SwitchListTile(
            title: Text(tr("Send DEMO positions to other apps")),
            subtitle: Text(mock
                ? tr("On: other apps get the recorded positions as your location while the DEMO runs.")
                : tr("Off: the DEMO is shown in Bluetooth GNSS only.")),
            value: mock,
            onChanged: (v) => _setMock(context, v),
          ),
        ]);
      },
    );
  }
}

/// The receiver picker's DEMO entry.
class DemoPickerTile extends StatelessWidget {
  const DemoPickerTile({super.key});
  @override
  Widget build(BuildContext context) => ListTile(
        leading: const Icon(Icons.play_circle_outline),
        title: Text(tr("Try a DEMO (no receiver)")),
        subtitle: Text(tr("Replays a recorded track, labelled DEMO. Not sent to other apps unless you turn that on in Settings.")),
        onTap: () async {
          await prefService.set('source', demoSourceId);
          if (context.mounted) {
            Navigator.pop(context, demoSourceId);
          }
        },
      );
}

/// The receiver picker's Bluetooth LE scan: receivers that need no pairing.
class BleScanSection extends StatefulWidget {
  final Set<String> paired;
  const BleScanSection({super.key, required this.paired});
  @override
  State<BleScanSection> createState() => _BleScanSectionState();
}

class _BleScanSectionState extends State<BleScanSection> {
  bool _running = false;
  List<BleFound>? _found;
  String? _problem;

  Future<void> _scan() async {
    if (_running) {
      return;
    }
    setState(() {
      _running = true;
      _problem = null;
    });
    final (l, p) = await runBleScan(widget.paired);
    dlog("ble scan: ${l.length} likely receivers${p == null ? "" : ", with a problem"}"); // no names in the trace
    if (!mounted) {
      return;
    }
    setState(() {
      _running = false;
      _found = l;
      _problem = p;
    });
  }

  Future<void> _choose(BleFound d) async {
    await prefService.set('ble_scan_addr', d.addr);
    await prefService.set('ble_scan_name', d.name);
    if (mounted) {
      Navigator.pop(context, d.addr);
    }
  }

  // a RaceBox while its experimental feature is off is listed greyed out, with the way to turn it on
  Widget _foundTile(BleFound d) {
    final line = tr("Bluetooth LE{service} - {addr}", {"service": d.nus ? tr(", UART service") : "", "addr": shortAddr(d.addr)});
    final off = isRaceBoxName(d.name) && !expAllowed("racebox", prefService);
    return ListTile(
      leading: const Icon(Icons.satellite_alt),
      title: Text(d.name),
      subtitle: Text(off ? "$line\n${tr("RaceBox: experimental, turned off. Turn it on in Settings > Experimental features.")}" : line),
      enabled: !off,
      onTap: off ? null : () => _choose(d),
    );
  }

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context).textTheme;
    final found = _found;
    return Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.stretch, children: [
      ListTile(
        leading: _running
            ? const SizedBox(width: 24, height: 24, child: CircularProgressIndicator(strokeWidth: 3))
            : const Icon(Icons.bluetooth_searching),
        title: Text(_running ? tr("Scanning for 10 seconds...") : tr("Scan for Bluetooth LE receivers")),
        subtitle: Text(tr("For receivers that connect without pairing (Bluetooth LE).")),
        onTap: _running ? null : _scan,
      ),
      if (_problem != null)
        Padding(padding: const EdgeInsets.fromLTRB(16, 0, 16, 8), child: Text(_problem!, style: t.bodyMedium)),
      if (found != null && found.isEmpty && !_running)
        Padding(
          padding: const EdgeInsets.fromLTRB(16, 0, 16, 8),
          child: Text(tr("No Bluetooth LE receiver found. Switch it on, keep it close, and scan again."), style: t.bodyMedium),
        ),
      for (final d in found ?? const <BleFound>[])
        _foundTile(d),
    ]);
  }
}

/// On the status block and the map: the position comes from a recorded file.
class DemoBanner extends StatelessWidget {
  const DemoBanner({super.key});
  @override
  Widget build(BuildContext context) {
    return ListenableBuilder(
      listenable: Listenable.merge([demoSession, isBtConnected]),
      builder: (context, _) {
        final s = demoSession.value;
        if (s.isEmpty || !isBtConnected.value) {
          return const SizedBox.shrink();
        }
        final cs = Theme.of(context).colorScheme;
        return Card(
          color: cs.tertiaryContainer,
          child: Padding(
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
            child: Row(children: [
              Icon(Icons.play_circle_outline, color: cs.onTertiaryContainer),
              const SizedBox(width: 8),
              Expanded(
                child: Text(demoBannerText(s),
                    style: Theme.of(context).textTheme.titleSmall?.copyWith(color: cs.onTertiaryContainer, fontWeight: FontWeight.w700)),
              ),
            ]),
          ),
        );
      },
    );
  }
}
