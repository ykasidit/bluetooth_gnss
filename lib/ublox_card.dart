// The "u-blox receiver" card on the connected screen: shown only when the receiver answered
// MON-VER. Output rate, GST / GSV / GSA / PUBX on or off, save to flash. Every write is shown
// as its exact bytes and confirmed first, goes through the Receiver data page's send path
// (rxSend, kind "ublox": refused when not connected or the link takes no writes), and waits
// for the receiver's ACK-ACK / ACK-NAK read from the same tap (rx_tap.java, rx_frames.java).
// The trace gets message names, sizes and the result only (ubxLogText).
import 'dart:async';
import 'dart:typed_data';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect_screen_connected.dart';
import 'package:bluetooth_gnss/experimental.dart';
import 'package:bluetooth_gnss/instrument.dart';
import 'package:bluetooth_gnss/rx_data_logic.dart';
import 'package:bluetooth_gnss/rx_data_screen.dart';
import 'package:bluetooth_gnss/status_logic.dart';
import 'package:bluetooth_gnss/ublox_base_view.dart';
import 'package:bluetooth_gnss/ublox_cfg.dart';
import 'package:bluetooth_gnss/ublox_file.dart';
import 'package:bluetooth_gnss/connect.dart' show sourceShown;
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:pref/pref.dart';
import 'l10n.dart';

/// The tap, as the card uses it: open, poll, close. Tests pass their own.
class UbxIo {
  final Future<String> Function(Uint8List data) send;
  final Future<List<RxLine>> Function() poll;
  final Future<void> Function() open;
  final Future<void> Function() close;
  const UbxIo(this.send, this.poll, this.open, this.close);
}

Future<List<RxLine>> _tapPoll() async {
  try {
    return rxPollFrom(await methodChannel.invokeMethod<Object?>("rx_tap_poll"))?.lines ?? const [];
  } catch (_) {
    return const [];
  }
}

Future<void> _tapCall(String m) async {
  try {
    await methodChannel.invokeMethod<Object?>(m);
  } catch (_) {
    // the tap closes itself 10 s after the last poll
  }
}

/// The card's own writes: the service refuses this kind while "ublox" is off (R12-D3).
const String ubxCardSendKind = "ublox";

final UbxIo ubxTapIo = ubxTapIoFor(ubxCardSendKind);

/// The tap with sends of [kind] (the service checks the experimental feature a kind needs).
UbxIo ubxTapIoFor(String kind) => UbxIo((d) => rxSend(d, kind), _tapPoll, () => _tapCall("rx_tap_open"), () => _tapCall("rx_tap_close"));

/// Sends [plan]'s frames one by one, each after the previous one's ACK (an ACK names only the
/// message class and id, so two writes in flight could not be told apart). Stops at the first
/// that is not sent, refused or unanswered within [waitMs] (a monotonic Stopwatch).
Future<UbxOutcome> ubxRun(UbxPlan plan, UbxIo io, {int waitMs = ubxAckWaitMs, int pollMs = ubxAckPollMs}) async {
  await io.open(); // drains what waited: an old ACK cannot answer this write
  try {
    var sent = 0;
    for (final c in plan.cmds) {
      final st = await io.send(c.bytes);
      if (st != "sent") {
        return UbxOutcome(UbxResult.notSent, sent, sendStatus: st);
      }
      sent++;
      // bounded twice: by polls (each [pollMs] apart) and by the monotonic clock (slow polls)
      final clock = Stopwatch()..start();
      UbxResult? r;
      for (var k = 0; r == null && k * pollMs < waitMs && clock.elapsedMilliseconds < waitMs; k++) {
        await Future<void>.delayed(Duration(milliseconds: pollMs));
        r = ubxAnswer(await io.poll(), c);
      }
      if (r != UbxResult.accepted) {
        return UbxOutcome(r ?? UbxResult.noAnswer, sent);
      }
    }
    return UbxOutcome(UbxResult.accepted, sent);
  } finally {
    await io.close();
  }
}

class UbloxCard extends StatefulWidget {
  final UbxIo? io; // tests
  const UbloxCard({super.key, this.io});

  @override
  State<UbloxCard> createState() => _UbloxCardState();
}

class _UbloxCardState extends State<UbloxCard> {
  final ValueNotifier<String> _result = ValueNotifier("");
  UbxPort? _port; // Gen 9: the port the person picked; null = the default for the source
  bool _busy = false;

  @override
  void dispose() {
    _result.dispose();
    super.dispose();
  }

  UbxPort _portFor(BuildContext context) => _port ?? ubxDefaultPort(sourceShown(PrefService.of(context).get('source')));

  Future<void> _apply(UbxPlan? plan) async {
    // writes are an experimental feature (WP13): the buttons are not shown while it is off
    if (plan == null || _busy || !expAllowed("ublox", PrefService.of(context, listen: false))) {
      return;
    }
    final ok = await showDialog<bool>(
        context: context,
        builder: (c) => AlertDialog(
              title: Text(tr("{title}?", {"title": plan.title})),
              content: SingleChildScrollView(
                  child: Column(crossAxisAlignment: CrossAxisAlignment.start, mainAxisSize: MainAxisSize.min, children: [
                // the bytes first: on a small screen with large text the explanation scrolls
                Text(tr("Bytes sent to the receiver:")),
                for (final cmd in plan.cmds)
                  SelectableText("${cmd.name}: ${ubxHex(cmd.bytes)}", style: const TextStyle(fontFamily: "monospace", fontSize: 12)),
                const SizedBox(height: 10),
                Text(plan.detail),
              ])),
              actions: [
                TextButton(onPressed: () => Navigator.pop(c, false), child: Text(tr("Cancel"))),
                FilledButton(onPressed: () => Navigator.pop(c, true), child: Text(tr("Send"))),
              ],
            ));
    if (ok != true || !mounted) {
      return;
    }
    setState(() => _busy = true);
    _result.value = tr("{title}: sent, waiting for the receiver's answer...", {"title": plan.title});
    final o = await ubxRun(plan, widget.io ?? ubxTapIo);
    dlog(ubxLogText(plan, o));
    if (!mounted) {
      return;
    }
    _result.value = ubxOutcomeText(plan.title, o);
    setState(() => _busy = false);
  }

  /// A u-center configuration file (WP20): picked, read whole, every message shown with its
  /// exact bytes, then sent one at a time with the ACK wait; the first NAK stops it.
  Future<void> _sendFile() async {
    if (_busy || !expAllowed("ublox", PrefService.of(context, listen: false))) {
      return;
    }
    Object? r;
    try {
      r = await methodChannel.invokeMethod<Object?>("pick_settings_file", {"what": "ublox"});
    } catch (_) {
      r = null;
    }
    if (!mounted || r is! Map) {
      return; // cancelled
    }
    if (r["text"] is! String) {
      dlog("u-blox config file: not read (${r["error"] ?? "?"})");
      _result.value = r["error"] == "too_big" ? tr("Configuration file not read: larger than 1 MB.") : tr("Configuration file not read.");
      return;
    }
    final read = ubxFileRead(r["text"] as String);
    if (!read.ok) {
      dlog("u-blox config file: refused, ${read.problems.length + read.moreProblems} problems");
      _result.value = tr("Configuration file not sent: it has problems.");
      await showDialog<void>(
          context: context,
          builder: (c) => AlertDialog(
                title: Text(tr("Configuration file not sent")),
                scrollable: true,
                content: Column(crossAxisAlignment: CrossAxisAlignment.start, mainAxisSize: MainAxisSize.min, children: [
                  Text(tr("Nothing was sent. Fix these lines, or use another file:")),
                  const SizedBox(height: 6),
                  for (final p in read.problems) Padding(padding: const EdgeInsets.only(bottom: 4), child: Text(p, key: const ValueKey('ubx_file_problem'))),
                  if (read.moreProblems > 0) Text(tr("... and {n} more.", {"n": read.moreProblems})),
                ]),
                actions: [TextButton(onPressed: () => Navigator.pop(c), child: Text(tr("OK")))],
              ));
      return;
    }
    if (!mounted) {
      return;
    }
    final model = paramMap["rx_fw"]?.value;
    final ok = await showDialog<bool>(
        context: context,
        builder: (c) => AlertDialog(
              title: Text(tr("Send {n} messages from the file?", {"n": read.msgs.length})),
              content: SizedBox(
                  width: double.maxFinite,
                  height: MediaQuery.of(c).size.height * 0.6,
                  child: ListView.builder(
                    itemCount: read.msgs.length + 1,
                    itemBuilder: (c, i) {
                      if (i == 0) {
                        return Padding(
                            padding: const EdgeInsets.only(bottom: 8),
                            child: Text([
                              tr("Each message is sent after the receiver accepted the one before it (ACK). The first refusal (NAK) or missing answer stops the file; the messages before it stay in the receiver."),
                              tr("File made with: {v}", {"v": read.madeFor ?? tr("not stated")}),
                              tr("This receiver: {v}", {"v": model is String && model.isNotEmpty ? model : tr("not reported")}),
                              tr("Bytes sent to the receiver:"),
                            ].join("\n")));
                      }
                      final m = read.msgs[i - 1];
                      return Padding(
                          padding: const EdgeInsets.only(bottom: 8),
                          child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                            Text(tr("Line {line}: {name}", {"line": m.line, "name": m.name}), style: Theme.of(c).textTheme.titleSmall),
                            SelectableText("${m.cmd.name}: ${ubxHex(m.cmd.bytes)}", style: const TextStyle(fontFamily: "monospace", fontSize: 12)),
                            if (m.note.isNotEmpty) Text(m.note, style: Theme.of(c).textTheme.bodySmall),
                          ]));
                    },
                  )),
              actions: [
                TextButton(onPressed: () => Navigator.pop(c, false), child: Text(tr("Cancel"))),
                FilledButton(onPressed: () => Navigator.pop(c, true), child: Text(tr("Send"))),
              ],
            ));
    if (ok != true || !mounted) {
      return;
    }
    setState(() => _busy = true);
    _result.value = tr("Configuration file: sending {n} messages...", {"n": read.msgs.length});
    final o = await ubxRun(ubxFilePlan(read), widget.io ?? ubxTapIoFor("ublox_file"));
    dlog(ubxFileLogText(read, o));
    if (!mounted) {
      return;
    }
    _result.value = ubxFileOutcomeText(read, o);
    setState(() => _busy = false);
  }

  Widget _row(BuildContext context, String label, String sub, List<Widget> buttons) {
    final t = Theme.of(context).textTheme;
    return Padding(
        padding: const EdgeInsets.symmetric(vertical: 4),
        child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          Text(label, style: t.titleSmall),
          if (sub.isNotEmpty) Text(sub, style: t.bodySmall),
          const SizedBox(height: 4),
          Wrap(spacing: 8, runSpacing: 4, children: buttons),
        ]));
  }

  @override
  Widget build(BuildContext context) {
    return ExpListen(builder: (context, p) => _card(context, expAllowed("ublox", p)));
  }

  Widget _card(BuildContext context, bool writes) {
    return liveParams(["rx_model", "rx_fw", "rx_hw", "rx_protver"], (context, v, live) {
      if (!ubxCardVisible(v)) {
        return const SizedBox.shrink();
      }
      final gen = ubxGenOf(v["rx_protver"]);
      final t = Theme.of(context).textTheme;
      final port = _portFor(context);
      String? txt(String k) => v[k] is String && (v[k] as String).isNotEmpty ? v[k] as String : null;
      final model = txt("rx_model") ?? tr("model not reported");
      final pv = txt("rx_protver") == null ? tr("no protocol version reported") : tr("protocol {v}", {"v": txt("rx_protver")});
      Widget btn(String label, UbxPlan? p) => OutlinedButton(onPressed: _busy || p == null ? null : () => _apply(p), child: Text(label));
      final children = <Widget>[
        Readout(tr("Receiver"), "$model, $pv"),
        Readout(
            tr("Configured with"),
            switch (gen) {
              UbxGen.legacy => "CFG-RATE / CFG-MSG",
              UbxGen.valset => "CFG-VALSET",
              UbxGen.unknown => "-",
            }),
      ];
      if (!writes) {
        children.add(Text(tr("Changing u-blox receiver settings is an experimental feature, turned off. Turn it on in Settings > Experimental features."),
            key: const ValueKey('exp_ublox_off'), style: t.bodySmall));
      } else if (gen == UbxGen.unknown) {
        children.add(Text(tr("The protocol version is not one the app knows, so it offers no settings for this receiver."), style: t.bodySmall));
      } else {
        children.addAll([
          Text(tr("Each change is shown with its exact bytes before it is sent. Changes last until the receiver is powered off unless you save them to its flash."), style: t.bodySmall),
          if (gen == UbxGen.valset) ...[
            const SizedBox(height: 8),
            Text(tr("Receiver port the phone is connected to"), style: t.titleSmall),
            Text(tr("Generation 9 receivers set messages per port; the app cannot tell which one this link uses."), style: t.bodySmall),
            const SizedBox(height: 4),
            SegmentedButton<UbxPort>(
              segments: [for (final p in UbxPort.values) ButtonSegment(value: p, label: Text(ubxPortLabels[p]!))],
              selected: {port},
              onSelectionChanged: _busy ? null : (s) => setState(() => _port = s.first),
            ),
          ],
          _row(context, tr("Output rate"), "", [for (final hz in ubxRatesHz) btn("$hz Hz", ubxPlanRate(gen, hz))]),
          // its own builder: the measured rate changes every second, the buttons do not
          liveParams(["rx_rate_hz"], (context, r, live) => Readout(tr("Measured rate"), rateText(r["rx_rate_hz"]), unit: "Hz", dim: !live)),
          for (final m in ubxMsgs)
            _row(context, m.name, m.id == "pubx" ? tr("{what}. The app also asks for it at each connection (CFG-MSG).", {"what": m.what}) : m.what, [
              btn(tr("On"), ubxPlanMsg(gen, m.id, true, port)),
              btn(tr("Off"), ubxPlanMsg(gen, m.id, false, port)),
            ]),
          _row(context, tr("Keep after power off"), tr("Writes the receiver's current configuration to its flash."),
              [btn(tr("Save to flash"), ubxPlanSave(gen))]),
          _row(context, tr("Configuration file"), tr("A u-center configuration file (Tools > GNSS Configuration): every message is shown with its bytes, then sent one at a time."), [
            OutlinedButton(key: const ValueKey('ubx_file_send'), onPressed: _busy ? null : _sendFile, child: Text(tr("Send a u-center file"))),
          ]),
        ]);
      }
      // WP17: base station, its own experimental feature (shown greyed with the way to turn it on)
      if (gen != UbxGen.unknown) children.add(UbloxBaseSection(gen: gen, port: port, io: widget.io));
      children.add(ValueListenableBuilder<String>(
          valueListenable: _result,
          builder: (context, s, _) => s.isEmpty ? const SizedBox.shrink() : Padding(padding: const EdgeInsets.only(top: 6), child: Text(s, style: t.bodyMedium))));
      return SectionCard(title: tr("u-blox receiver"), child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: children));
    });
  }
}
