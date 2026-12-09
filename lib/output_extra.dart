// Experimental outputs (WP17): NTRIP server (push RTCM to a caster), a local caster, UDP and
// Bluetooth (serial port) NMEA output. The connect args the service reads (Java
// ntrip_server_rules / out_udp_bt_rules), the checks that mirror them, and the status rows of
// out_extra.status(). Pure parts on top; widgets below. Behind experimental features
// "ntrip_server" and "out_udp_bt" (the service refuses them too: status "exp_off").
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:pref/pref.dart';

import 'connection_reach.dart' show PrefListen;
import 'experimental.dart' show ExpListen, expAllowed, expOffHint;
import 'l10n.dart';
import 'output_settings.dart' show nmeaOutDefaultPort, nmeaOutHostOk, nmeaOutPort, validateNmeaOutPort;
import 'text_fit.dart';

const int ntripSrvDefaultPort = 2101; // IANA "ntrip"
const String casterDefaultMount = "BTGNSS";
const int ntripSrvMountMax = 64; // Java ntrip_server_rules.MOUNT_MAX
const int ntripSrvSecretMax = 128; // Java ntrip_server_rules.SECRET_MAX
const String udpOutDefaultHost = "127.0.0.1";

/// Every pref of these outputs (the pref key is the arg name).
const List<String> outExtraSwitches = ['ntrip_srv_on', 'ntrip_srv_tls', 'caster_on', 'caster_lan', 'udp_out_on', 'bt_out_on'];

/// A caster port as Java ntrip_server_rules.port_any: decimal digits only, 1..65535.
int? ntripSrvPort(Object? v) {
  final t = "${v ?? ""}".trim();
  if (t.isEmpty || t.length > 5 || !RegExp(r'^[0-9]+$').hasMatch(t)) {
    return null;
  }
  final n = int.parse(t);
  return n >= 1 && n <= 65535 ? n : null;
}

/// A mountpoint as Java ntrip_server_rules.mount: 1..64 of A-Z a-z 0-9 _ - .
bool ntripSrvMountOk(String s) => s.trim().isNotEmpty && s.trim().length <= ntripSrvMountMax && RegExp(r'^[A-Za-z0-9_.\-]+$').hasMatch(s.trim());

/// A password or user as Java ntrip_server_rules.secret: printable ASCII; for 1.0 no blank.
bool ntripSrvSecretOk(String s, {required bool noBlank}) =>
    s.length <= ntripSrvSecretMax && !s.runes.any((c) => c < 0x20 || c >= 0x7f || (noBlank && c == 0x20));

/// The connect args (Java reads them with from_args / caster_from_args; a field it cannot use
/// turns that output off).
Map<String, Object?> outExtraArgs(BasePrefService p) {
  bool on(String k) => p.get<Object>(k) == true;
  String s(String k, Object d) => "${p.get<Object>(k) ?? d}".trim();
  return {
    "ntrip_srv_on": on('ntrip_srv_on'),
    "ntrip_srv_host": s('ntrip_srv_host', ""),
    "ntrip_srv_port": s('ntrip_srv_port', ntripSrvDefaultPort),
    "ntrip_srv_mount": s('ntrip_srv_mount', ""),
    "ntrip_srv_user": "${p.get<Object>('ntrip_srv_user') ?? ""}",
    "ntrip_srv_pass": "${p.get<Object>('ntrip_srv_pass') ?? ""}",
    "ntrip_srv_version": s('ntrip_srv_version', "2") == "1" ? "1" : "2",
    "ntrip_srv_tls": on('ntrip_srv_tls'),
    "caster_on": on('caster_on'),
    "caster_port": s('caster_port', ntripSrvDefaultPort),
    "caster_lan": on('caster_lan'),
    "caster_mount": s('caster_mount', casterDefaultMount),
    "udp_out_on": on('udp_out_on'),
    "udp_out_host": s('udp_out_host', udpOutDefaultHost),
    "udp_out_port": s('udp_out_port', nmeaOutDefaultPort),
    "bt_out_on": on('bt_out_on'),
  };
}

/// What the NTRIP server still needs before the service starts it (empty = ready), as Java
/// from_args: host, port, mountpoint, password (and for 2.0 a usable user).
List<String> ntripSrvMissing(Map<String, Object?> a) {
  final v1 = a["ntrip_srv_version"] == "1";
  final host = "${a["ntrip_srv_host"] ?? ""}".trim();
  final pass = "${a["ntrip_srv_pass"] ?? ""}";
  return [
    if (host.isEmpty || !nmeaOutHostOk(host)) tr("caster host"),
    if (ntripSrvPort(a["ntrip_srv_port"] ?? ntripSrvDefaultPort) == null) tr("caster port"),
    if (!ntripSrvMountOk("${a["ntrip_srv_mount"] ?? ""}")) tr("mountpoint"),
    if (pass.isEmpty || !ntripSrvSecretOk(pass, noBlank: v1)) tr("password"),
    if (!v1 && !(ntripSrvSecretOk("${a["ntrip_srv_user"] ?? ""}", noBlank: false) && !"${a["ntrip_srv_user"] ?? ""}".contains(":"))) tr("user"),
  ];
}

/// The session these connect args start pushes RTCM out (NTRIP server or local caster), as Java
/// out_extra.wanted: only with its experimental switch on (`allowed`).
bool rtcmOutWanted(Map<String, Object?> a, {required bool allowed}) {
  if (!allowed) {
    return false;
  }
  final server = a["ntrip_srv_on"] == true && ntripSrvMissing(a).isEmpty;
  final caster = a["caster_on"] == true && nmeaOutPort(a["caster_port"] ?? ntripSrvDefaultPort) != null;
  return server || caster;
}

/// The session sends NMEA over UDP or Bluetooth, as Java out_udp_bt_rules.from_args / any():
/// only with its experimental switch on; `sentences` = some sentence is chosen.
bool udpBtWanted(Map<String, Object?> a, {required bool allowed, required bool sentences}) {
  if (!allowed || !sentences) {
    return false;
  }
  final h = "${a["udp_out_host"] ?? ""}".trim();
  final udp = a["udp_out_on"] == true && nmeaOutPort(a["udp_out_port"] ?? nmeaOutDefaultPort) != null && nmeaOutHostOk(h.isEmpty ? udpOutDefaultHost : h);
  return udp || a["bt_out_on"] == true;
}

String? validateNtripSrvPort(String? v) => ntripSrvPort(v) == null ? tr("A port from 1 to 65535") : null;

String? validateNtripSrvHost(String? v) {
  final s = (v ?? "").trim();
  return s.isEmpty || nmeaOutHostOk(s) ? null : tr("A host name or address only, like 192.168.1.20");
}

String? validateNtripSrvMount(String? v) =>
    (v ?? "").trim().isEmpty || ntripSrvMountOk(v!) ? null : tr("Letters, digits, _ - . only, at most 64");

String _num(Object? v) => v is num ? "${v.toInt()}" : "-";

/// The caster's answer code (Java ntrip_server_rules) as words.
String ntripSrvAnswerText(Object? code) => switch (code) {
      "ok" => tr("accepted"),
      "bad_password" => tr("the caster refused the password"),
      "mount_taken" => tr("the mountpoint is taken or not allowed"),
      "not_found" => tr("the caster does not know this mountpoint"),
      "no_answer" => tr("no answer from the caster"),
      "not_ntrip" => tr("the answer was not NTRIP"),
      "refused" => tr("the caster refused"),
      _ => "",
    };

/// Rows (label, value) for the "extra" map of nmea_out_status; unknown = "-".
List<(String, String)> outExtraStatusRows(Object? extra) {
  final s = extra is Map ? extra : const {};
  String st(String k) => s[k] is String ? s[k] as String : "off";
  final expOff = tr("Experimental feature turned off - not started");
  final rows = <(String, String)>[];

  final srv = st("server");
  final answer = ntripSrvAnswerText(s["server_answer"]);
  rows.add((
    tr("NTRIP server"),
    switch (srv) {
      "off" => tr("Off"),
      "exp_off" => expOff,
      "connecting" => tr("Connecting to the caster"),
      "sending" => tr("Sending corrections (NTRIP {v})", {"v": s["server_version"] == 1 ? "1.0" : "2.0"}),
      "retrying" => answer.isEmpty
          ? tr("Not connected - trying again in {s} s", {"s": _num(s["server_retry_s"])})
          : tr("Not connected ({why}) - trying again in {s} s", {"why": answer, "s": _num(s["server_retry_s"])}),
      _ => "-",
    }
  ));
  if (srv != "off" && srv != "exp_off") {
    rows.add((tr("RTCM frames sent"), _num(s["server_frames"])));
    if (s["server_dropped"] is num && (s["server_dropped"] as num) > 0) {
      rows.add((tr("Frames dropped (caster too slow)"), _num(s["server_dropped"])));
    }
  }

  final caster = st("caster");
  final where = s["caster_lan"] == true ? tr("this device and the network") : tr("this device only");
  rows.add((
    tr("Local caster"),
    switch (caster) {
      "off" => tr("Off"),
      "exp_off" => expOff,
      "starting" => tr("Starting"),
      "listening" => tr("Listening on port {port} ({where})", {"port": _num(s["caster_port"]), "where": where}),
      "port in use" => tr("Port {port} is in use by another app - trying again", {"port": _num(s["caster_port"])}),
      _ => tr("Could not listen on port {port} - trying again", {"port": _num(s["caster_port"])}),
    }
  ));
  if (caster == "listening") {
    rows.add((tr("NTRIP clients connected"), _num(s["caster_clients"])));
    if (s["caster_refused"] is num && (s["caster_refused"] as num) > 0) {
      rows.add((tr("Clients refused"), _num(s["caster_refused"])));
    }
  }
  if ((srv != "off" && srv != "exp_off") || caster == "listening") {
    rows.add((tr("RTCM from the receiver"), s["rtcm_types"] is String && (s["rtcm_types"] as String).isNotEmpty ? s["rtcm_types"] as String : "-"));
  }

  final udp = st("udp");
  final to = switch (s["udp_where"]) {
    "device" => tr("this device"),
    "broadcast" => tr("the local network (broadcast)"),
    _ => tr("the chosen host"),
  };
  rows.add((
    tr("UDP output"),
    switch (udp) {
      "off" => tr("Off"),
      "exp_off" => expOff,
      "starting" => tr("Starting"),
      "sending" => tr("Sending to {to}, port {port}", {"to": to, "port": _num(s["udp_port"])}),
      "retrying" => tr("Not sending - trying again every 5 s"),
      _ => "-",
    }
  ));
  if (udp == "sending" && s["udp_dropped"] is num && (s["udp_dropped"] as num) > 0) {
    rows.add((tr("UDP datagrams dropped"), _num(s["udp_dropped"])));
  }

  final bt = st("bt");
  rows.add((
    tr("Bluetooth output"),
    switch (bt) {
      "off" => tr("Off"),
      "exp_off" => expOff,
      "starting" => tr("Starting"),
      "listening" => tr("Waiting for devices ({n} connected)", {"n": _num(s["bt_clients"])}),
      "retrying" => tr("Could not open the Bluetooth serial port - trying again"),
      _ => "-",
    }
  ));
  return rows;
}

// ---- widgets ----

Widget _note(BuildContext context, String text) => Padding(
      padding: const EdgeInsets.fromLTRB(16, 4, 16, 8),
      child: Text(text, style: Theme.of(context).textTheme.bodySmall),
    );

/// Settings for the NTRIP server and the local caster; greyed while the feature is off.
class NtripServerSettings extends StatelessWidget {
  const NtripServerSettings({super.key});

  @override
  Widget build(BuildContext context) {
    return ExpListen(builder: (context, ep) {
      final allowed = expAllowed("ntrip_server", ep);
      return PrefListen(
        keys: const ['ntrip_srv_on', 'ntrip_srv_version', 'caster_on'],
        builder: (context, p) {
          final srv = p.get<Object>('ntrip_srv_on') == true;
          final v1 = "${p.get<Object>('ntrip_srv_version') ?? "2"}" == "1";
          final caster = p.get<Object>('caster_on') == true;
          final missing = srv ? ntripSrvMissing(outExtraArgs(p)) : const <String>[];
          return Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.stretch, children: [
            _note(context, tr("Experimental, not yet tested by the developer with a real base receiver or caster. The receiver's own RTCM 3 frames (checked with their CRC) are sent; set the receiver up as a base first.")),
            if (!allowed) ListTile(key: const ValueKey('exp_ntrip_server_off'), dense: true, title: Text(expOffHint)),
            PrefSwitch(
              key: const ValueKey('ntrip_srv_on'),
              disabled: !allowed,
              title: Text(tr("NTRIP server")),
              subtitle: Text(tr("Sends the receiver's RTCM corrections to an NTRIP caster, as a base station.")),
              pref: 'ntrip_srv_on',
            ),
            if (srv && allowed) ...[
              PrefText(
                key: const ValueKey('ntrip_srv_host'),
                pref: 'ntrip_srv_host',
                decoration: InputDecoration(labelText: tr("Caster host")),
                validator: validateNtripSrvHost,
                keyboardType: TextInputType.url,
              ),
              PrefText(
                key: const ValueKey('ntrip_srv_port'),
                pref: 'ntrip_srv_port',
                decoration: InputDecoration(labelText: tr("Caster port"), hintText: "2101"),
                hintText: "2101",
                validator: validateNtripSrvPort,
                keyboardType: TextInputType.number,
              ),
              PrefText(
                key: const ValueKey('ntrip_srv_mount'),
                pref: 'ntrip_srv_mount',
                decoration: InputDecoration(labelText: tr("Mountpoint")),
                validator: validateNtripSrvMount,
              ),
              PrefDropdown<String>(
                key: const ValueKey('ntrip_srv_version'),
                title: Text(tr("NTRIP version")),
                pref: 'ntrip_srv_version',
                items: [
                  DropdownMenuItem(value: "2", child: choiceText(tr("2.0 (user and password)"))),
                  DropdownMenuItem(value: "1", child: choiceText(tr("1.0 (password only)"))),
                ],
              ),
              if (!v1)
                PrefText(
                  key: const ValueKey('ntrip_srv_user'),
                  pref: 'ntrip_srv_user',
                  decoration: InputDecoration(labelText: tr("User")),
                ),
              PrefText(
                key: const ValueKey('ntrip_srv_pass'),
                pref: 'ntrip_srv_pass',
                obscureText: true,
                decoration: InputDecoration(labelText: tr("Password")),
              ),
              PrefSwitch(
                key: const ValueKey('ntrip_srv_tls'),
                title: Text(tr("TLS (encrypted connection)")),
                pref: 'ntrip_srv_tls',
              ),
              if (missing.isNotEmpty)
                ListTile(
                  key: const ValueKey('ntrip_srv_missing'),
                  dense: true,
                  title: Text(tr("Not started until set: {what}", {"what": missing.join(", ")})),
                ),
              _note(context, tr("After a failure it tries again after 5, 10, 20, 40, then every 60 seconds.")),
            ],
            PrefSwitch(
              key: const ValueKey('caster_on'),
              disabled: !allowed,
              title: Text(tr("Local NTRIP caster")),
              subtitle: Text(tr("NTRIP clients (a rover app on this phone, or on the network if allowed below) get the receiver's RTCM from this phone. Up to 8 at once.")),
              pref: 'caster_on',
            ),
            if (caster && allowed) ...[
              PrefText(
                key: const ValueKey('caster_port'),
                pref: 'caster_port',
                decoration: InputDecoration(labelText: tr("Caster port"), hintText: "2101"),
                hintText: "2101",
                validator: validateNmeaOutPort,
                keyboardType: TextInputType.number,
              ),
              PrefText(
                key: const ValueKey('caster_mount'),
                pref: 'caster_mount',
                decoration: InputDecoration(labelText: tr("Mountpoint"), hintText: casterDefaultMount),
                hintText: casterDefaultMount,
                validator: validateNtripSrvMount,
              ),
              PrefSwitch(
                key: const ValueKey('caster_lan'),
                title: PhraseText(trPhrases("Allow other devices on the network")),
                subtitle: Text(tr("Anyone on the same network can then read your position at this phone's address. There is no password.")),
                pref: 'caster_lan',
              ),
            ],
          ]);
        },
      );
    });
  }
}

/// Settings for UDP and Bluetooth NMEA output; greyed while the feature is off.
class UdpBtOutputSettings extends StatelessWidget {
  const UdpBtOutputSettings({super.key});

  @override
  Widget build(BuildContext context) {
    return ExpListen(builder: (context, ep) {
      final allowed = expAllowed("out_udp_bt", ep);
      return PrefListen(
        keys: const ['udp_out_on'],
        builder: (context, p) {
          final udp = p.get<Object>('udp_out_on') == true;
          return Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.stretch, children: [
            _note(context, tr("Experimental, not yet tested by the developer with real devices. The same sentences as the TCP output (Sentences to send, below).")),
            if (!allowed) ListTile(key: const ValueKey('exp_out_udp_bt_off'), dense: true, title: Text(expOffHint)),
            PrefSwitch(
              key: const ValueKey('udp_out_on'),
              disabled: !allowed,
              title: Text(tr("NMEA UDP output")),
              subtitle: Text(tr("One datagram per read to the host and port below. 127.0.0.1 = apps on this phone only; an address ending in .255 = every device on the local network.")),
              pref: 'udp_out_on',
            ),
            if (udp && allowed) ...[
              PrefText(
                key: const ValueKey('udp_out_host'),
                pref: 'udp_out_host',
                decoration: InputDecoration(labelText: tr("Host"), hintText: udpOutDefaultHost),
                hintText: udpOutDefaultHost,
                validator: validateNtripSrvHost,
                keyboardType: TextInputType.url,
              ),
              PrefText(
                key: const ValueKey('udp_out_port'),
                pref: 'udp_out_port',
                decoration: InputDecoration(labelText: tr("Port"), hintText: "10110"),
                hintText: "10110",
                validator: validateNmeaOutPort,
                keyboardType: TextInputType.number,
              ),
            ],
            PrefSwitch(
              key: const ValueKey('bt_out_on'),
              disabled: !allowed,
              title: PhraseText(trPhrases("NMEA Bluetooth output")),
              subtitle: Text(tr("A paired device (a PC, a data logger) connects to this phone's Bluetooth serial port and reads the sentences. Up to 8 at once. Anyone paired with this phone can connect.")),
              pref: 'bt_out_on',
            ),
          ]);
        },
      );
    });
  }
}
