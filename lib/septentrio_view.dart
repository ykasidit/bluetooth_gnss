// The "Septentrio receiver" page (WP17, experimental feature "septentrio"): command presets,
// each shown as its exact text before Send, sent as kind "septentrio" (the service refuses it
// while the feature is off), the receiver's reply read from the Receiver data tap. Pure parts
// are in septentrio.dart. The typed base position lives in this page's fields only.
import 'dart:async';

// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';

import 'channels.dart' show dlog;
import 'experimental.dart';
import 'fix_badge.dart';
import 'l10n.dart';
import 'rx_data_logic.dart';
import 'septentrio.dart';
import 'text_fit.dart';
import 'ublox_card.dart' show UbxIo, ubxTapIoFor;

/// The outcome of a plan: the result, commands sent, rx_send's status, the receiver's reason.
class SeptOutcome {
  final SeptResult result;
  final int sent;
  final String sendStatus;
  final String? reason;
  const SeptOutcome(this.result, this.sent, {this.sendStatus = "sent", this.reason});
}

/// Sends [plan]'s commands one by one, each after the previous one's reply; stops at the first
/// not sent, refused or unanswered within [waitMs].
Future<SeptOutcome> septRun(SeptPlan plan, UbxIo io, {int waitMs = septReplyWaitMs, int pollMs = septPollMs}) async {
  await io.open(); // drains what waited: an old reply cannot answer this command
  try {
    var sent = 0;
    for (final c in plan.cmds) {
      final st = await io.send(septBytes(c));
      if (st != "sent") {
        return SeptOutcome(SeptResult.notSent, sent, sendStatus: st);
      }
      sent++;
      final lines = <RxLine>[];
      final clock = Stopwatch()..start();
      SeptResult? r;
      for (var k = 0; r == null && k * pollMs < waitMs && clock.elapsedMilliseconds < waitMs; k++) {
        await Future<void>.delayed(Duration(milliseconds: pollMs));
        lines.addAll(await io.poll());
        if (lines.length > 2000) {
          lines.removeRange(0, 1000);
        }
        r = septAnswer(lines);
      }
      if (r != SeptResult.accepted) {
        return SeptOutcome(r ?? SeptResult.noAnswer, sent, reason: r == SeptResult.refused ? septRefusalText(lines) : null);
      }
    }
    return SeptOutcome(SeptResult.accepted, sent);
  } finally {
    await io.close();
  }
}

class SeptentrioScreen extends StatefulWidget {
  final UbxIo? io; // tests
  const SeptentrioScreen({super.key, this.io});

  @override
  State<SeptentrioScreen> createState() => _SeptentrioScreenState();
}

class _SeptentrioScreenState extends State<SeptentrioScreen> {
  String _port = "COM1";
  String _interval = "sec1";
  final _lat = TextEditingController();
  final _lon = TextEditingController();
  final _h = TextEditingController();
  final ValueNotifier<String> _result = ValueNotifier("");
  bool _busy = false;

  @override
  void dispose() {
    _lat.dispose();
    _lon.dispose();
    _h.dispose();
    _result.dispose();
    super.dispose();
  }

  Future<void> _apply(SeptPlan? plan) async {
    if (_busy) {
      return;
    }
    if (plan == null) {
      _result.value = tr("Check the numbers: one is empty or out of range.");
      return;
    }
    final ok = await showDialog<bool>(
        context: context,
        builder: (c) => AlertDialog(
              title: Text(tr("{title}?", {"title": plan.title})),
              content: SingleChildScrollView(
                  child: Column(crossAxisAlignment: CrossAxisAlignment.start, mainAxisSize: MainAxisSize.min, children: [
                Text(tr("Text sent to the receiver:")),
                for (final cmd in plan.cmds) SelectableText(cmd.text, style: const TextStyle(fontFamily: "monospace", fontSize: 12)),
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
    final o = await septRun(plan, widget.io ?? ubxTapIoFor("septentrio"));
    dlog(septLogText(plan, o.result, o.sent));
    if (!mounted) {
      return;
    }
    _result.value = septOutcomeText(plan.title, o.result, sendStatus: o.sendStatus, reason: o.reason);
    setState(() => _busy = false);
  }

  Widget _field(TextEditingController c, String label, String unit, Key key) => Padding(
      padding: const EdgeInsets.only(bottom: 6),
      child: TextField(
          key: key,
          controller: c,
          keyboardType: const TextInputType.numberWithOptions(decimal: true, signed: true),
          decoration: InputDecoration(labelText: label, suffixText: unit, isDense: true)));

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: WrapTitle(trPhrases("Septentrio receiver")), actions: const [FixBadge()]),
      body: ExpListen(builder: (context, p) => _body(context, expAllowed("septentrio", p))),
      // pinned: the buttons are far down a long page, the answer must be seen where they are
      bottomNavigationBar: ValueListenableBuilder<String>(
          valueListenable: _result,
          builder: (context, s, _) => s.isEmpty
              ? const SizedBox.shrink()
              : SafeArea(
                  child: Material(
                      color: Theme.of(context).colorScheme.surfaceContainerHigh,
                      child: Padding(
                          padding: const EdgeInsets.all(12),
                          child: Text(s, key: const ValueKey('sept_result'), style: Theme.of(context).textTheme.bodyMedium))))),
    );
  }

  Widget _body(BuildContext context, bool on) {
    final t = Theme.of(context).textTheme;
    Widget btn(String label, SeptPlan? Function() plan, Key key) =>
        OutlinedButton(key: key, onPressed: _busy || !on ? null : () => unawaited(_apply(plan())), child: Text(label));
    Widget section(String title, String sub, List<Widget> buttons) => Padding(
        padding: const EdgeInsets.only(top: 12),
        child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          Text(title, style: t.titleSmall),
          if (sub.isNotEmpty) Text(sub, style: t.bodySmall),
          const SizedBox(height: 4),
          Wrap(spacing: 8, runSpacing: 4, children: buttons),
        ]));
    return ListView(padding: const EdgeInsets.all(16), children: [
      Text(
          tr("Setup commands for a Septentrio receiver. Not yet tested by the developer on a real Septentrio receiver. The commands are the ones Septentrio's own open-source driver sends and a published base setup guide prints; each is shown before it is sent."),
          style: t.bodySmall),
      if (!on) Padding(padding: const EdgeInsets.only(top: 8), child: Text(expOffHint, key: const ValueKey('exp_septentrio_off'), style: t.bodyMedium)),
      const SizedBox(height: 12),
      Row(children: [
        Expanded(child: Text(tr("Receiver port for output and corrections"), style: t.titleSmall)),
        DropdownButton<String>(
          key: const ValueKey('sept_port'),
          value: _port,
          items: [for (final p in septPorts) DropdownMenuItem(value: p, child: choiceText(p))],
          onChanged: !on || _busy ? null : (v) => setState(() => _port = v ?? _port),
        ),
      ]),
      Text(tr("The connector of the receiver the phone is linked to (a Bluetooth module is usually on a COM port)."), style: t.bodySmall),
      section(tr("Rover"), "", [btn(tr("Rover mode"), septPlanRover, const ValueKey('sept_rover'))]),
      section(tr("NMEA output"), "", [
        DropdownButton<String>(
          key: const ValueKey('sept_interval'),
          value: _interval,
          items: [for (final i in septIntervals) DropdownMenuItem(value: i, child: choiceText(septIntervalText(i)))],
          onChanged: !on || _busy ? null : (v) => setState(() => _interval = v ?? _interval),
        ),
        btn(tr("Send NMEA output"), () => septPlanNmea(_port, _interval), const ValueKey('sept_nmea')),
      ]),
      section(tr("Corrections input"), tr("For RTK with the app's NTRIP client."),
          [btn(tr("Take RTCM corrections"), () => septPlanCorrectionsIn(_port), const ValueKey('sept_corr'))]),
      section(tr("Base"), tr("A base sends RTCM corrections for rovers."), [
        btn(tr("Base, own position"), septPlanBaseSurvey, const ValueKey('sept_base_auto')),
        btn(tr("RTCM output"), () => septPlanRtcmOut(_port), const ValueKey('sept_rtcm')),
      ]),
      Padding(
          padding: const EdgeInsets.only(top: 12),
          child: Text(tr("Fixed base position (typed here, sent only to the receiver, not saved by the app)"), style: t.titleSmall)),
      _field(_lat, tr("Latitude"), "deg", const ValueKey('sept_lat')),
      _field(_lon, tr("Longitude"), "deg", const ValueKey('sept_lon')),
      _field(_h, tr("Height above the ellipsoid"), "m", const ValueKey('sept_h')),
      Wrap(children: [
        btn(tr("Base, fixed position"), () {
          final p = septPosOf(_lat.text, _lon.text, _h.text);
          return p == null ? null : septPlanBaseFixed(p);
        }, const ValueKey('sept_base_fixed')),
      ]),
      section(tr("Keep after restart"), "", [btn(tr("Save the configuration"), septPlanSave, const ValueKey('sept_save'))]),
    ]);
  }
}
