// Output to other apps and devices (WP6): the NMEA TCP server / client options, the connect
// args the service reads (Java nmea_out_rules), and the status the service reports
// (nmea_out_status). The pure parts are on top; widgets below.
import 'dart:async';

// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:pref/pref.dart';

import 'app_log.dart';
import 'channels.dart';
import 'connection_reach.dart' show PrefListen;
import 'instrument.dart';
import 'l10n.dart';
import 'output_extra.dart' show NtripServerSettings, UdpBtOutputSettings, outExtraArgs, outExtraStatusRows, udpBtWanted;
import 'fix_badge.dart';
import 'text_fit.dart';

const int nmeaOutDefaultPort = 10110; // IANA "nmea-0183"
const int nmeaOutPortMin = 1024; // lower ports need root on Android

/// Sentence switches as Java nmea_out_rules.KINDS; "OTHER" = every other sentence.
List<(String, String)> get nmeaOutKinds => [
  ("GGA", tr("GGA - position, fix quality")),
  ("RMC", tr("RMC - position, speed, course, date")),
  ("VTG", tr("VTG - speed and course")),
  ("GSA", tr("GSA - satellites used, DOP")),
  ("GSV", tr("GSV - satellites in view")),
  ("GLL", tr("GLL - position")),
  ("OTHER", tr("Other sentences (GST, ZDA, proprietary ones)")),
];

/// The switch of one kind; defaults (on) in main.dart appDefaults.
String nmeaOutKindPref(String kind) => "nmea_out_s_${kind.toLowerCase()}";

/// A port the server or client may use, or null.
int? nmeaOutPort(Object? v) {
  // decimal digits only, as Java Long.parseLong: int.tryParse alone takes "0x2776" (R10-B1)
  final t = "${v ?? ""}".trim();
  final n = v is int ? v : (_decimal.hasMatch(t) ? int.tryParse(t) : null);
  return n != null && n >= nmeaOutPortMin && n <= 65535 ? n : null;
}

final RegExp _decimal = RegExp(r'^[+-]?[0-9]+$');

/// A host the service takes (Java nmea_out_rules.host, [s] trimmed): printable ASCII without a
/// blank, '/' or '@', at most 253 characters.
bool nmeaOutHostOk(String s) =>
    s.isNotEmpty && s.length <= 253 && !s.runes.any((c) => c <= 0x20 || c >= 0x7f || c == 0x2f || c == 0x40);

String? validateNmeaOutPort(String? v) =>
    nmeaOutPort(v) == null ? tr("A port from {nmeaOutPortMin} to 65535", {"nmeaOutPortMin": nmeaOutPortMin}) : null;

/// A host name or address, not a URL (as Java nmea_out_rules.host).
String? validateNmeaOutHost(String? v) {
  final s = (v ?? "").trim();
  if (s.isEmpty) {
    return null; // the client stays off
  }
  if (!nmeaOutHostOk(s)) {
    return tr("A host name or address only, like 192.168.1.20");
  }
  return null;
}

/// The connect args (Java nmea_out_rules.from_args reads them; a bad port or host turns that switch off).
Map<String, Object?> outputArgs(BasePrefService p) {
  bool on(String k) => p.get<Object>(k) == true;
  return {
    "nmea_out_server": on('nmea_out_server'),
    "nmea_out_lan": on('nmea_out_lan'),
    "nmea_out_port": "${p.get<Object>('nmea_out_port') ?? nmeaOutDefaultPort}".trim(),
    "nmea_out_client": on('nmea_out_client'),
    "nmea_out_client_host": "${p.get<Object>('nmea_out_client_host') ?? ""}".trim(),
    "nmea_out_client_port": "${p.get<Object>('nmea_out_client_port') ?? nmeaOutDefaultPort}".trim(),
    "nmea_out_sentences": [
      for (final (k, _) in nmeaOutKinds)
        if (p.get<Object>(nmeaOutKindPref(k)) != false) k
    ].join(","),
    ...outExtraArgs(p), // WP17, each output behind its experimental switch
  };
}

/// The session these connect args start sends NMEA out, as Java nmea_out_rules.from_args / any():
/// a switch whose port or host is not usable is off, and so is an output with no sentence chosen.
/// UDP / Bluetooth (WP17) count only with their experimental switch on (`udpBt`).
bool nmeaOutWanted(Map<String, Object?> a, {bool udpBt = false}) {
  bool hostOk(Object? v) => v is String && nmeaOutHostOk(v.trim());

  final known = {for (final (k, _) in nmeaOutKinds) k};
  final s = a["nmea_out_sentences"];
  final any = s == null || "$s".split(",").any((k) => known.contains(k.trim().toUpperCase()));
  final server = a["nmea_out_server"] == true && nmeaOutPort(a["nmea_out_port"] ?? nmeaOutDefaultPort) != null;
  final client = a["nmea_out_client"] == true && nmeaOutPort(a["nmea_out_client_port"] ?? nmeaOutDefaultPort) != null && hostOk(a["nmea_out_client_host"]);
  return ((server || client) && any) || udpBtWanted(a, allowed: udpBt, sentences: any);
}

String _num(Object? v) => v is num ? "${v.toInt()}" : "-";

/// The service's status as rows (label, value); unknown = "-".
List<(String, String)> outputStatusRows(Map<Object?, Object?> s) {
  final server = s["server"] is String ? s["server"] as String : "off";
  final client = s["client"] is String ? s["client"] as String : "off";
  final rows = <(String, String)>[];
  if (server == "off") {
    rows.add((tr("TCP server"), tr("Off")));
  } else {
    final where = s["lan"] == true ? tr("this device and the network") : tr("this device only");
    final st = switch (server) {
      "listening" => tr("Listening on port {port} ({where})", {"port": _num(s["port"]), "where": where}),
      "port in use" => tr("Port {port} is in use by another app - trying again", {"port": _num(s["port"])}),
      "starting" => tr("Starting"),
      _ => tr("Could not listen on port {port} - trying again", {"port": _num(s["port"])}),
    };
    rows.add((tr("TCP server"), st));
    rows.add((tr("Apps connected"), _num(s["clients"])));
    if (s["refused"] is num && (s["refused"] as num) > 0) {
      rows.add((tr("Refused (8 connected)"), _num(s["refused"])));
    }
  }
  final cst = switch (client) {
    "off" => tr("Off"),
    "connecting" => tr("Connecting to port {client_port}", {"client_port": _num(s["client_port"])}),
    "connected" => tr("Connected, port {client_port}", {"client_port": _num(s["client_port"])}),
    "retrying" => tr("Not connected - trying again every 5 s"),
    _ => "-",
  };
  rows.add((tr("TCP client"), cst));
  if (server != "off" || client != "off") {
    rows.add((tr("Sentences sent"), _num(s["sentences"])));
    if (s["dropped_bytes"] is num && (s["dropped_bytes"] as num) > 0) {
      rows.add((tr("Dropped for slow apps (bytes)"), _num(s["dropped_bytes"])));
    }
  }
  return rows;
}

/// The extras of the last fix sent to Android, sorted as published.
List<(String, String)> extrasRows(Object? extras) {
  if (extras is! Map) {
    return const [];
  }
  return [
    for (final e in extras.entries)
      if (e.key is String && e.value != null) (e.key as String, "${e.value}")
  ];
}

// ---- widgets ----

/// Settings > Output to other apps.
class OutputSettings extends StatelessWidget {
  const OutputSettings({super.key});

  @override
  Widget build(BuildContext context) {
    return PrefListen(
      keys: [
        'nmea_out_server', 'nmea_out_client', 'udp_out_on', 'bt_out_on', 'nmea_out_client_host',
        for (final (k, _) in nmeaOutKinds) nmeaOutKindPref(k),
      ],
      builder: (context, p) {
        final server = p.get<Object>('nmea_out_server') == true;
        final client = p.get<Object>('nmea_out_client') == true;
        final other = p.get<Object>('udp_out_on') == true || p.get<Object>('bt_out_on') == true;
        return Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.stretch, children: [
          ListTile(
            dense: true,
            title: Text(tr("The receiver's own NMEA sentences, as they arrive, for apps that read NMEA over TCP. Test offsets are not applied; binary data (UBX, RTCM) is not sent. Every position sent to Android also carries extras for GIS apps (DOP, accuracy, RTK status, satellites).")),
          ),
          PrefSwitch(
            title: Text(tr("NMEA TCP server")),
            subtitle: Text(tr("Apps on this phone connect to localhost (127.0.0.1) at the port below. Up to 8 at once.")),
            pref: 'nmea_out_server',
          ),
          if (server) ...[
            PrefText(
              key: const ValueKey('nmea_out_port'),
              pref: 'nmea_out_port',
              decoration: InputDecoration(labelText: tr("Server port"), hintText: "10110"),
              hintText: "10110",
              validator: validateNmeaOutPort,
              keyboardType: TextInputType.number,
            ),
            PrefSwitch(
              title: PhraseText(trPhrases("Allow other devices on the network")),
              subtitle: Text(tr("Anyone on the same network can then read your position at this phone's address. There is no password.")),
              pref: 'nmea_out_lan',
            ),
          ],
          PrefSwitch(
            title: Text(tr("NMEA TCP client")),
            subtitle: Text(tr("Sends the sentences to an app or device that listens on a host and port.")),
            pref: 'nmea_out_client',
          ),
          if (client) ...[
            PrefText(
              key: const ValueKey('nmea_out_client_host'),
              pref: 'nmea_out_client_host',
              decoration: InputDecoration(labelText: tr("Host"), hintText: "192.168.1.20"),
              hintText: "192.168.1.20",
              validator: validateNmeaOutHost,
              keyboardType: TextInputType.url,
            ),
            // an empty host is no error in the field, and the client then stays off (R14-A13)
            if ("${p.get<Object>('nmea_out_client_host') ?? ""}".trim().isEmpty)
              ListTile(
                key: const ValueKey('nmea_out_client_nohost'),
                dense: true,
                title: Text(tr("No host entered: the client stays off until you enter one."), style: TextStyle(color: Theme.of(context).colorScheme.error)),
              ),
            PrefText(
              key: const ValueKey('nmea_out_client_port'),
              pref: 'nmea_out_client_port',
              decoration: InputDecoration(labelText: tr("Port"), hintText: "10110"),
              hintText: "10110",
              validator: validateNmeaOutPort,
              keyboardType: TextInputType.number,
            ),
          ],
          const UdpBtOutputSettings(),
          if (server || client || other)
            ExpansionTile(
              title: Text(tr("Sentences to send")),
              children: [
                for (final (k, label) in nmeaOutKinds) PrefCheckbox(title: Text(label), pref: nmeaOutKindPref(k)),
              ],
            ),
          if ((server || client || other) && !nmeaOutKinds.any((e) => p.get<Object>(nmeaOutKindPref(e.$1)) != false))
            ListTile(
              key: const ValueKey('nmea_out_no_sentence'),
              dense: true,
              title: Text(tr("No sentence is chosen: nothing is sent."), style: TextStyle(color: Theme.of(context).colorScheme.error)),
            ),
          const NtripServerSettings(),
          ListTile(
            dense: true,
            title: Text(tr("These apply from the next connection. A DEMO replay is sent only when Send DEMO positions to other apps is on.")),
          ),
          ListTile(
            leading: const Icon(Icons.lan_outlined),
            title: Text(tr("Output status")),
            subtitle: Text(tr("Apps connected and the extras of the last position")),
            onTap: () => Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => const OutputStatusPage())),
          ),
        ]);
      },
    );
  }
}

/// What the service reports, polled every [outputPollMs] while shown (one call at a time).
class OutputStatusPage extends StatefulWidget {
  const OutputStatusPage({super.key});

  @override
  State<OutputStatusPage> createState() => _OutputStatusPageState();
}

const int outputPollMs = 2000;

class _OutputStatusPageState extends State<OutputStatusPage> {
  final ValueNotifier<Map<Object?, Object?>> _status = ValueNotifier(const {});
  Timer? _timer;
  bool _failedLogged = false;

  @override
  void initState() {
    super.initState();
    unawaited(_poll());
  }

  Future<void> _poll() async {
    try {
      final r = await methodChannel.invokeMethod<Object?>('nmea_out_status');
      if (!mounted) {
        return; // the page went while the service answered: its notifier is disposed
      }
      if (r is Map) {
        _status.value = r;
      }
      _failedLogged = false;
    } catch (e) {
      if (!_failedLogged) {
        _failedLogged = true;
        logError("nmea_out_status failed: $e");
      }
    }
    if (!mounted) {
      return;
    }
    _timer = Timer(const Duration(milliseconds: outputPollMs), () => unawaited(_poll()));
  }

  @override
  void dispose() {
    _timer?.cancel();
    _status.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: WrapTitle(trPhrases("Output status")), actions: const [FixBadge()]),
      body: ValueListenableBuilder<Map<Object?, Object?>>(
        valueListenable: _status,
        builder: (context, s, _) {
          final extras = extrasRows(s["extras"]);
          return ListView(padding: const EdgeInsets.all(16), children: [
            for (final (l, v) in outputStatusRows(s)) Readout(l, v),
            for (final (l, v) in outExtraStatusRows(s["extra"])) Readout(l, v),
            const SizedBox(height: 16),
            Text(tr("Location extras of the last position"), style: Theme.of(context).textTheme.titleMedium),
            const SizedBox(height: 4),
            Text(
              tr("Key names as other GNSS receiver apps publish them; apps read them from the Location's extras. A value the receiver did not send is left out."),
              style: Theme.of(context).textTheme.bodySmall,
            ),
            const SizedBox(height: 8),
            if (extras.isEmpty) Readout(tr("Extras"), "-"),
            for (final (k, v) in extras) Readout(k, v),
          ]);
        },
      ),
    );
  }
}
