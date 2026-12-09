// The "Base station" part of the u-blox receiver card (WP17, experimental feature
// "ublox_base"): survey-in, a typed fixed position, RTCM and raw output, reading the settings
// back and the survey-in progress. Pure parts are in ublox_base.dart. Every write is shown as
// its exact bytes first and goes out as kind "ublox_base" (the service refuses it while the
// feature is off); the typed position lives in this widget's text fields only.
import 'dart:async';
import 'dart:typed_data';

// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';

import 'channels.dart' show dlog;
import 'experimental.dart';
import 'instrument.dart';
import 'l10n.dart';
import 'rx_data_logic.dart';
import 'ublox_base.dart';
import 'ublox_card.dart';
import 'ublox_cfg.dart';

/// Asks [q] on an open tap and waits up to [waitMs] for its answer: the payload, "nak", or
/// null (no answer), or the send status when it was not sent.
Future<Object?> ubxAsk(UbxQuery q, UbxIo io, {int waitMs = ubxAckWaitMs, int pollMs = ubxAckPollMs}) async {
  final st = await io.send(q.poll);
  if (st != "sent") {
    return "send:$st";
  }
  final lines = <RxLine>[];
  final clock = Stopwatch()..start();
  for (var k = 0; k * pollMs < waitMs && clock.elapsedMilliseconds < waitMs; k++) {
    await Future<void>.delayed(Duration(milliseconds: pollMs));
    lines.addAll(await io.poll());
    final a = ubxQueryAnswer(lines, q);
    if (a != null) {
      return a;
    }
    if (lines.length > 2000) {
      lines.removeRange(0, 1000); // bounded: a chatty receiver within the wait
    }
  }
  return null;
}

/// Reads the base settings back: every question of [ubxReadbackQueries], one at a time.
/// Returns what was read and the send status that stopped it ("sent" when none did).
Future<(UbxReadback, String)> ubxReadbackRun(UbxGen gen, UbxPort port, UbxIo io, {int waitMs = ubxAckWaitMs, int pollMs = ubxAckPollMs}) async {
  final r = UbxReadback();
  final qs = ubxReadbackQueries(gen, port);
  await io.open();
  try {
    for (final q in qs) {
      final a = await ubxAsk(q, io, waitMs: waitMs, pollMs: pollMs);
      if (a is String && a.startsWith("send:")) {
        return (r, a.substring(5));
      }
      ubxReadbackAdd(r, gen, port, q, a);
    }
    return (r, "sent");
  } finally {
    await io.close();
  }
}

/// One NAV-SVIN question: the progress, or null with the reason as text.
Future<(NavSvin?, String)> ubxSvinRun(UbxIo io, {int waitMs = ubxAckWaitMs, int pollMs = ubxAckPollMs}) async {
  await io.open();
  try {
    final a = await ubxAsk(navSvinQuery, io, waitMs: waitMs, pollMs: pollMs);
    if (a is Uint8List) {
      final s = decodeNavSvin(a);
      return (s, s == null ? "-" : navSvinText(s));
    }
    if (a == "nak") {
      return (null, tr("The receiver does not answer NAV-SVIN (not a base-capable receiver)."));
    }
    if (a is String && a.startsWith("send:")) {
      return (null, rxSendStatusText(a.substring(5), 0));
    }
    return (null, tr("No answer to NAV-SVIN within {s} s.", {"s": ubxAckWaitMs ~/ 1000}));
  } finally {
    await io.close();
  }
}

/// The confirmation of a write: its exact bytes, then what it does.
Future<bool> ubxConfirm(BuildContext context, UbxPlan plan) async {
  final ok = await showDialog<bool>(
      context: context,
      builder: (c) => AlertDialog(
            title: Text(tr("{title}?", {"title": plan.title})),
            content: SingleChildScrollView(
                child: Column(crossAxisAlignment: CrossAxisAlignment.start, mainAxisSize: MainAxisSize.min, children: [
              Text(tr("Bytes sent to the receiver:")),
              for (final cmd in plan.cmds) SelectableText("${cmd.name}: ${ubxHex(cmd.bytes)}", style: const TextStyle(fontFamily: "monospace", fontSize: 12)),
              const SizedBox(height: 10),
              Text(plan.detail),
            ])),
            actions: [
              TextButton(onPressed: () => Navigator.pop(c, false), child: Text(tr("Cancel"))),
              FilledButton(onPressed: () => Navigator.pop(c, true), child: Text(tr("Send"))),
            ],
          ));
  return ok == true;
}

class UbloxBaseSection extends StatefulWidget {
  final UbxGen gen;
  final UbxPort port;
  final UbxIo? io; // tests
  const UbloxBaseSection({super.key, required this.gen, required this.port, this.io});

  @override
  State<UbloxBaseSection> createState() => _UbloxBaseSectionState();
}

class _UbloxBaseSectionState extends State<UbloxBaseSection> {
  final _dur = TextEditingController(text: "300");
  final _acc = TextEditingController(text: "2.0");
  final _lat = TextEditingController();
  final _lon = TextEditingController();
  final _h = TextEditingController();
  final _facc = TextEditingController(text: "0.05");
  final ValueNotifier<String> _result = ValueNotifier("");
  final ValueNotifier<List<(String, String)>> _readback = ValueNotifier(const []);
  bool _busy = false;
  final _resultKey = GlobalKey();

  @override
  void initState() {
    super.initState();
    _result.addListener(_showResult);
  }

  // the answer line is below the last button: scroll it into view when it changes
  void _showResult() {
    if (_result.value.isEmpty) {
      return;
    }
    WidgetsBinding.instance.addPostFrameCallback((_) {
      final c = _resultKey.currentContext;
      if (mounted && c != null) {
        unawaited(Scrollable.ensureVisible(c, duration: const Duration(milliseconds: 200), alignmentPolicy: ScrollPositionAlignmentPolicy.keepVisibleAtEnd));
      }
    });
  }

  @override
  void dispose() {
    for (final c in [_dur, _acc, _lat, _lon, _h, _facc]) {
      c.dispose();
    }
    _result.dispose();
    _readback.dispose();
    super.dispose();
  }

  UbxIo get _io => widget.io ?? ubxTapIoFor("ublox_base");

  Future<void> _apply(UbxPlan? plan) async {
    if (_busy) {
      return;
    }
    if (plan == null) {
      _result.value = tr("Check the numbers: one is empty or out of range.");
      return;
    }
    if (!await ubxConfirm(context, plan) || !mounted) {
      return;
    }
    setState(() => _busy = true);
    _result.value = tr("{title}: sent, waiting for the receiver's answer...", {"title": plan.title});
    final o = await ubxRun(plan, _io);
    dlog(ubxLogText(plan, o));
    if (!mounted) {
      return;
    }
    _result.value = ubxOutcomeText(plan.title, o);
    setState(() => _busy = false);
  }

  Future<void> _readBack() async {
    if (_busy) {
      return;
    }
    setState(() => _busy = true);
    _result.value = tr("Reading the settings back...");
    final (r, st) = await ubxReadbackRun(widget.gen, widget.port, _io);
    dlog(ubxReadbackLogText(ubxReadbackQueries(widget.gen, widget.port).length, r));
    if (!mounted) {
      return;
    }
    _readback.value = ubxReadbackRows(r);
    _result.value = st == "sent" ? "" : rxSendStatusText(st, 0);
    setState(() => _busy = false);
  }

  Future<void> _svin() async {
    if (_busy) {
      return;
    }
    setState(() => _busy = true);
    final (_, text) = await ubxSvinRun(_io);
    if (!mounted) {
      return;
    }
    _result.value = text;
    setState(() => _busy = false);
  }

  Widget _field(TextEditingController c, String label, {String? unit, Key? key}) => Padding(
      padding: const EdgeInsets.only(bottom: 6),
      child: TextField(
          key: key,
          controller: c,
          keyboardType: const TextInputType.numberWithOptions(decimal: true, signed: true),
          decoration: InputDecoration(labelText: label, suffixText: unit, isDense: true)));

  @override
  Widget build(BuildContext context) => ExpListen(builder: (context, p) => _body(context, expAllowed("ublox_base", p)));

  Widget _body(BuildContext context, bool on) {
    final t = Theme.of(context).textTheme;
    final gen = widget.gen, port = widget.port;
    Widget btn(String label, VoidCallback f, {Key? key}) => OutlinedButton(key: key, onPressed: _busy || !on ? null : f, child: Text(label));
    final children = <Widget>[
      const Divider(),
      Text(tr("Base station"), style: t.titleMedium),
      Text(tr("Turns this receiver into a base that sends RTCM corrections. Not yet tested by the developer on a real u-blox receiver."), style: t.bodySmall),
    ];
    if (!on) {
      children.add(Padding(padding: const EdgeInsets.only(top: 6), child: Text(expOffHint, key: const ValueKey('exp_ublox_base_off'), style: t.bodySmall)));
      return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: children);
    }
    children.addAll([
      const SizedBox(height: 8),
      Text(tr("Survey-in"), style: t.titleSmall),
      _field(_dur, tr("Minimum time"), unit: "s", key: const ValueKey('svin_dur')),
      _field(_acc, tr("Accuracy limit"), unit: "m", key: const ValueKey('svin_acc')),
      Wrap(spacing: 8, runSpacing: 4, children: [
        btn(tr("Start survey-in"), () {
          final d = int.tryParse(_dur.text.trim());
          final a = double.tryParse(_acc.text.trim());
          unawaited(_apply(d == null || a == null ? null : ubxPlanSurveyIn(gen, d, a)));
        }, key: const ValueKey('svin_start')),
        btn(tr("Survey-in progress"), () => unawaited(_svin()), key: const ValueKey('svin_progress')),
      ]),
      const SizedBox(height: 8),
      Text(tr("Fixed position"), style: t.titleSmall),
      Text(tr("Typed here, sent only to the receiver, not saved by the app."), style: t.bodySmall),
      _field(_lat, tr("Latitude"), unit: "deg", key: const ValueKey('fix_lat')),
      _field(_lon, tr("Longitude"), unit: "deg", key: const ValueKey('fix_lon')),
      _field(_h, tr("Height above the ellipsoid"), unit: "m", key: const ValueKey('fix_h')),
      _field(_facc, tr("Accuracy of this position"), unit: "m", key: const ValueKey('fix_acc')),
      Wrap(spacing: 8, runSpacing: 4, children: [
        btn(tr("Use the fixed position"), () {
          final pos = ubxBasePosOf(_lat.text, _lon.text, _h.text, _facc.text);
          unawaited(_apply(pos == null ? null : ubxPlanFixed(gen, pos)));
        }, key: const ValueKey('fix_send')),
        btn(tr("Turn base mode off"), () => unawaited(_apply(ubxPlanBaseOff(gen))), key: const ValueKey('base_off')),
      ]),
      const SizedBox(height: 8),
      Text(tr("Output"), style: t.titleSmall),
      Text([for (final m in ubxBaseRtcm) m.name].join(", "), style: t.bodySmall),
      Wrap(spacing: 8, runSpacing: 4, children: [
        btn(tr("RTCM output on"), () => unawaited(_apply(ubxPlanRtcm(gen, true, port))), key: const ValueKey('rtcm_on')),
        btn(tr("RTCM output off"), () => unawaited(_apply(ubxPlanRtcm(gen, false, port)))),
      ]),
      Text([for (final m in ubxRawOut) m.name].join(", "), style: t.bodySmall),
      Wrap(spacing: 8, runSpacing: 4, children: [
        btn(tr("Raw data on"), () => unawaited(_apply(ubxPlanRaw(gen, true, port))), key: const ValueKey('raw_on')),
        btn(tr("Raw data off"), () => unawaited(_apply(ubxPlanRaw(gen, false, port)))),
      ]),
      const SizedBox(height: 8),
      btn(tr("Read the settings back"), () => unawaited(_readBack()), key: const ValueKey('readback')),
      ValueListenableBuilder<List<(String, String)>>(
          valueListenable: _readback, builder: (context, rows, _) => Column(children: [for (final (l, v) in rows) Readout(l, v)])),
      ValueListenableBuilder<String>(
          valueListenable: _result,
          builder: (context, s, _) => s.isEmpty ? const SizedBox.shrink() : Padding(key: _resultKey, padding: const EdgeInsets.only(top: 6), child: Text(s, style: t.bodyMedium))),
    ]);
    return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: children);
  }
}
