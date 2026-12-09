// Status readouts of the connected screen (WP2): fix type and rates on the status block,
// accuracy with its source, the satellite table, the receiver's model and firmware.
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:pref/pref.dart';

import 'app_theme.dart';
import 'channels.dart' show sendStateNotifier;
import 'connect_screen_connected.dart' show liveParams;
import 'coord_format.dart';
import 'fix_badge.dart' show fixWordLive;
import 'gnss_view.dart';
import 'instrument.dart';
import 'status_logic.dart';
import 'ui_logic.dart';
import 'l10n.dart';

/// "Fix RTK fixed   Rate 10.0 Hz   Data 1234 B/s" under the status verdict, always there.
class FixRateLine extends StatelessWidget {
  const FixRateLine({super.key});
  @override
  Widget build(BuildContext context) {
    return liveParams(["ANY_fix_quality", "fix_quality", "rx_rate_hz", "rx_bytes_per_s"], (context, v, live) {
      final it = instrumentText(context);
      final dis = Theme.of(context).disabledColor;
      Widget pair(String label, String value, String unit, [bool? on]) => Text.rich(
            TextSpan(children: [
              TextSpan(text: "$label ", style: it.label),
              TextSpan(text: value, style: ((on ?? live) ? it.value : it.value.copyWith(color: dis)).copyWith(fontSize: 16)),
              if (unit.isNotEmpty && value != "-") TextSpan(text: " $unit", style: it.unit),
            ]),
          );
      return Wrap(spacing: 16, runSpacing: 2, children: [
        pair(tr("Fix"), fixQualityText(fixQualityOf(v)), "", fixWordLive(sendStateNotifier.value)), // as the badge (R33-A2)
        pair(tr("Rate"), rateText(v["rx_rate_hz"]), "Hz"),
        pair(tr("Data"), dataRateText(v["rx_bytes_per_s"]), "B/s"),
      ]);
    });
  }
}

/// Accuracy H / V / 3D and where it came from (GST, u-blox PUBX or DOP x CEP).
class AccuracyRows extends StatelessWidget {
  const AccuracyRows({super.key});
  @override
  Widget build(BuildContext context) {
    final u = lenUnitOf(PrefService.of(context).get('len_unit'));
    return liveParams(["accuracy_h_m", "accuracy_v_m", "accuracy_3d_m", "accuracy_h_src", "accuracy_v_src"], (context, v, live) {
      Widget row(String label, String key) {
        final (val, unit) = lenText(v[key], u, 2);
        return Readout(label, val, unit: unit, dim: !live);
      }

      return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
        row(tr("Accuracy H"), "accuracy_h_m"),
        row(tr("Accuracy V"), "accuracy_v_m"),
        row(tr("Accuracy 3D"), "accuracy_3d_m"),
        Readout(tr("Accuracy from"), accuracySourceText(v["accuracy_h_src"], v["accuracy_v_src"]), dim: !live),
      ]);
    });
  }
}

/// The receiver's own model, firmware and versions, only the rows it reported.
class ReceiverInfoRows extends StatelessWidget {
  const ReceiverInfoRows({super.key});
  @override
  Widget build(BuildContext context) {
    return liveParams(["rx_model", "rx_fw", "rx_hw", "rx_protver"], (context, v, _) {
      final rows = receiverInfoRows(v);
      return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
        for (final (l, x) in rows) Readout(l, x),
      ]);
    });
  }
}

/// One row per satellite: system, number, elevation, azimuth, C/N0, used in the fix.
class SatTable extends StatelessWidget {
  final List<Sat> sats;
  const SatTable(this.sats, {super.key});

  @override
  Widget build(BuildContext context) {
    final it = instrumentText(context);
    final sc = systemColors(context);
    // a header word stays whole on a narrow phone: it shrinks instead of breaking ("C/" "N0")
    Widget h(String s) => Padding(
        padding: const EdgeInsets.only(bottom: 4),
        child: FittedBox(fit: BoxFit.scaleDown, alignment: Alignment.centerRight, child: Text(s, style: it.label, maxLines: 1)));
    Widget c(String s) => Text(s, style: it.value.copyWith(fontSize: 14), textAlign: TextAlign.end);
    return Table(
      defaultVerticalAlignment: TableCellVerticalAlignment.middle,
      columnWidths: const {
        0: FlexColumnWidth(2.2),
        1: FlexColumnWidth(1),
        2: FlexColumnWidth(1.1),
        3: FlexColumnWidth(1.2),
        4: FlexColumnWidth(1.3),
        5: FlexColumnWidth(1.2),
      },
      children: [
        TableRow(children: [
          Padding(padding: const EdgeInsets.only(bottom: 4), child: Text(tr("System"), style: it.label)),
          h("No."),
          h(tr("Elev")),
          h(tr("Azim")),
          h("C/N0"),
          h(tr("Used")),
        ]),
        for (final s in sats)
          TableRow(children: [
            Row(children: [
              Container(width: 8, height: 8, color: sc.of(s.sys)),
              const SizedBox(width: 4),
              // the name shrinks rather than being cut ("GLON...")
              Flexible(
                  child: FittedBox(
                      fit: BoxFit.scaleDown,
                      alignment: Alignment.centerLeft,
                      child: Text(systemNames[s.sys] ?? s.sys, style: it.label, maxLines: 1))),
            ]),
            c("${s.prn}"),
            c(fixed(s.el, 0)),
            c(fixed(s.az, 0)),
            c(fixed(s.cn0, 0)),
            c(s.used ? tr("yes") : tr("no")),
          ]),
      ],
    );
  }
}
