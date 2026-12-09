// Instrument widgets: section cards with a caps header, readout rows (label | value | unit, the
// value in fixed-width digits so 10 Hz updates do not move it), signal-level bars and a sky plot
// in the style of desktop GNSS tools.
import 'dart:math' as math;

// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';

import 'a11y_text.dart';
import 'app_theme.dart';
import 'compass_logic.dart';
import 'gnss_view.dart';
import 'signal_names.dart';
import 'text_fit.dart';

/// A titled block of the main screen; [trailing] sits right of the header.
class SectionCard extends StatelessWidget {
  final String title;
  final Widget child;
  final Widget? trailing;
  final EdgeInsets padding;
  const SectionCard({super.key, required this.title, required this.child, this.trailing, this.padding = const EdgeInsets.fromLTRB(12, 0, 12, 12)});

  @override
  Widget build(BuildContext context) {
    final it = instrumentText(context);
    return Card(
      child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
        Container(
          constraints: const BoxConstraints(minHeight: 36),
          padding: const EdgeInsets.fromLTRB(12, 6, 4, 6),
          decoration: BoxDecoration(border: Border(bottom: BorderSide(color: Theme.of(context).colorScheme.outlineVariant))),
          child: Row(children: [
            Expanded(child: Text(title.toUpperCase(), style: it.section)),
            if (trailing != null) trailing!,
          ]),
        ),
        Padding(padding: padding.copyWith(top: padding.top == 0 ? 8 : padding.top), child: child),
      ]),
    );
  }
}

final Map<(String, TextStyle, TextScaler), double> _wordWidths = {};

/// Width of the longest word of [text]: the least a label needs to wrap between words only.
/// Cached (labels are few and fixed; cleared at 512 entries): rows rebuild at the fix rate.
double longestWordWidth(String text, TextStyle style, TextScaler scaler) {
  final key = (text, style, scaler);
  final hit = _wordWidths[key];
  if (hit != null) {
    return hit;
  }
  final tp = TextPainter(text: TextSpan(text: text, style: style), textDirection: TextDirection.ltr, textScaler: scaler)..layout();
  final w = tp.minIntrinsicWidth.ceilToDouble() + 1;
  tp.dispose();
  if (_wordWidths.length >= 512) {
    _wordWidths.clear();
  }
  _wordWidths[key] = w;
  return w;
}

/// label ............ value unit
class Readout extends StatelessWidget {
  final String label;
  final String value;
  final String unit;
  final bool dim;
  const Readout(this.label, this.value, {super.key, this.unit = "", this.dim = false});

  @override
  Widget build(BuildContext context) {
    final it = instrumentText(context);
    final dis = Theme.of(context).disabledColor;
    // value at its own width (up to 60 %), right-aligned against one unit column; the label
    // gets the rest, so decimal points of same-precision values line up. The label always
    // keeps room for its longest word: a long value wraps before "Longitude" breaks in two.
    final scaler = MediaQuery.textScalerOf(context);
    final word = longestWordWidth(label, it.label, scaler);
    // the unit column grows with the text size ("mph" broke in two at 1.5), and a unit wider
    // than it shrinks instead of wrapping
    final unitW = 6 + 38 * scaler.scale(it.unit.fontSize ?? 12) / (it.unit.fontSize ?? 12);
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 3),
      child: LayoutBuilder(
        builder: (context, c) => Row(crossAxisAlignment: CrossAxisAlignment.baseline, textBaseline: TextBaseline.alphabetic, children: [
          Expanded(child: PhraseText(shownPhrases(label), style: it.label)),
          const SizedBox(width: 8),
          ConstrainedBox(
            constraints: BoxConstraints(maxWidth: math.max(c.maxWidth * 0.25, math.min(c.maxWidth * 0.6, c.maxWidth - 8 - unitW - word))),
            // one number or word is never broken inside ("179.991757" over "1"): it shrinks (R15-A5)
            child: value.contains(" ")
                ? Text(value, textAlign: TextAlign.end, style: dim ? it.value.copyWith(color: dis) : it.value, softWrap: true)
                : FittedBox(
                    fit: BoxFit.scaleDown,
                    alignment: Alignment.centerRight,
                    child: Text(value, style: dim ? it.value.copyWith(color: dis) : it.value, softWrap: false, maxLines: 1)),
          ),
          SizedBox(
              width: unitW,
              child: Padding(
                  padding: const EdgeInsets.only(left: 6),
                  child: FittedBox(fit: BoxFit.scaleDown, alignment: Alignment.centerLeft, child: Text(unit, style: it.unit, softWrap: false)))),
        ]),
      ),
    );
  }
}

/// A large value with its label above and unit beside, for the at-a-glance grid.
class BigReadout extends StatelessWidget {
  final String label;
  final String value;
  final String unit;
  final bool dim;
  const BigReadout(this.label, this.value, {super.key, this.unit = "", this.dim = false});

  @override
  Widget build(BuildContext context) {
    final it = instrumentText(context);
    final dis = Theme.of(context).disabledColor;
    final span = TextSpan(children: [
      TextSpan(text: value, style: dim ? it.valueLarge.copyWith(color: dis) : it.valueLarge),
      if (unit.isNotEmpty) TextSpan(text: " $unit", style: it.unit),
    ]);
    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 4, vertical: 6),
      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Text(label, style: it.label),
        // one word or number is never broken inside ("Autono" over "mous"): it shrinks (R15-A5)
        if (value.contains(" "))
          Text.rich(span, softWrap: true)
        else
          FittedBox(fit: BoxFit.scaleDown, alignment: Alignment.centerLeft, child: Text.rich(span, softWrap: false, maxLines: 1)),
      ]),
    );
  }
}

/// Lays children out in 2 columns on a phone, 3 on wider screens.
class ReadoutGrid extends StatelessWidget {
  final List<Widget> children;
  const ReadoutGrid({super.key, required this.children});
  @override
  Widget build(BuildContext context) {
    return LayoutBuilder(builder: (context, c) {
      final cols = c.maxWidth > 560 ? 3 : 2;
      final w = (c.maxWidth - 1) / cols;
      return Wrap(children: [for (final x in children) SizedBox(width: w, child: x)]);
    });
  }
}

/// Per-system counts: "GPS 9/12" chips in the system colour.
class SatSummaryRow extends StatelessWidget {
  final List<Sat> sats;
  const SatSummaryRow(this.sats, {super.key});
  @override
  Widget build(BuildContext context) {
    final it = instrumentText(context);
    final sc = systemColors(context);
    return Wrap(spacing: 12, runSpacing: 4, children: [
      for (final (sys, used, view) in satSummary(sats))
        Row(mainAxisSize: MainAxisSize.min, children: [
          Container(width: 10, height: 10, color: sc.of(sys)),
          const SizedBox(width: 4),
          Text("${systemNames[sys] ?? sys} ", style: it.label),
          Text("$used/$view", style: it.value.copyWith(fontSize: 14)),
        ]),
    ]);
  }
}

/// C/N0 range of the bars, dB-Hz.
const cn0Max = 60.0;

/// One bar per satellite: height = C/N0, filled when used in the fix, outlined when only
/// tracked; the PRN under it. Scrolls sideways when there are many.
class SignalBars extends StatelessWidget {
  final List<Sat> sats;
  const SignalBars(this.sats, {super.key});

  @override
  Widget build(BuildContext context) {
    final it = instrumentText(context);
    final sc = systemColors(context);
    final cs = Theme.of(context).colorScheme;
    const barW = 22.0, gap = 4.0, h = 140.0;
    // a band's bar is as wide as two digits at the chosen text size, so "L1" "44" stay apart
    final subW = (MediaQuery.textScalerOf(context).scale(10) * 2.0).clamp(18.0, 32.0);
    // a receiver that sends NMEA 4.10 signal IDs gets one bar per band, its name under it
    final banded = sats.any((s) => s.sigs.isNotEmpty);
    final lines = banded ? 3 : 2;
    // PRN and C/N0 (and band) under each bar: 10 px lines, grown with the text size (44 at 1.0)
    final under = 10 + lines * MediaQuery.textScalerOf(context).scale(10) * 1.7;
    final small = it.unit.copyWith(fontSize: 10, fontFeatures: const [FontFeature.tabularFigures()]);
    final strong = it.unit.copyWith(fontSize: 10, color: cs.onSurface);
    Widget bar(Sat s, double? cn0, double w) => SizedBox(
          width: w,
          height: h,
          child: Align(
            alignment: Alignment.bottomCenter,
            child: Container(
              height: cn0 == null ? 0 : (cn0.clamp(0, cn0Max) / cn0Max) * h,
              decoration: BoxDecoration(
                color: s.used ? sc.of(s.sys) : Colors.transparent,
                border: Border.all(color: sc.of(s.sys), width: 1.5),
              ),
            ),
          ),
        );
    Widget column(Sat s) {
      if (s.sigs.isEmpty) {
        // at least the bar's width, wider for a number that needs it: in a fixed 22 px a
        // three-digit satellite number wrapped at large text (R13-A12)
        return Container(
          constraints: const BoxConstraints(minWidth: barW),
          margin: const EdgeInsets.only(right: gap),
          child: Column(children: [
            bar(s, s.cn0, barW),
            const SizedBox(height: 2),
            Text("${s.prn}", style: small, softWrap: false),
            if (banded) Text(" ", style: small),
            Text(s.cn0 == null ? "-" : "${s.cn0!.round()}", style: strong, softWrap: false),
          ]),
        );
      }
      final bands = bandLevels(s.sys, s.sigs);
      return Container(
        margin: const EdgeInsets.only(right: gap + 2),
        child: Column(children: [
          Row(mainAxisSize: MainAxisSize.min, children: [
            for (final (_, cn0) in bands)
              Padding(padding: const EdgeInsets.only(right: 2), child: bar(s, cn0, subW - 2)),
          ]),
          const SizedBox(height: 2),
          Text("${s.prn}", style: small, softWrap: false),
          Row(mainAxisSize: MainAxisSize.min, children: [
            for (final (name, _) in bands)
              Container(
                  width: subW,
                  padding: const EdgeInsets.only(right: 2),
                  child: FittedBox(fit: BoxFit.scaleDown, child: Text(name, style: small, maxLines: 1))),
          ]),
          Row(mainAxisSize: MainAxisSize.min, children: [
            for (final (_, cn0) in bands)
              Container(
                  width: subW,
                  padding: const EdgeInsets.only(right: 2),
                  child: FittedBox(fit: BoxFit.scaleDown, child: Text("${cn0.round()}", style: strong, maxLines: 1))),
          ]),
        ]),
      );
    }

    // TalkBack: one summary; the satellite table below has every satellite
    return Semantics(
      container: true,
      label: signalSummary(sats),
      excludeSemantics: true,
      child: SizedBox(
        height: h + under,
        child: Padding(
          padding: const EdgeInsets.only(top: 8), // room for the "60" label above the top line
          child: Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
            SizedBox(
              width: 26,
              height: h,
              child: Stack(clipBehavior: Clip.none, children: [
                for (final v in const [0, 20, 40, 60])
                  Positioned(
                    top: h - h * v / cn0Max - 7,
                    right: 2,
                    child: Text("$v", style: it.unit.copyWith(fontSize: 10)),
                  ),
              ]),
            ),
            Expanded(
              child: SingleChildScrollView(
                scrollDirection: Axis.horizontal,
                child: CustomPaint(
                  painter: _GridPainter(h, cs.outlineVariant),
                  child: Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
                    for (final s in sats) column(s),
                  ]),
                ),
              ),
            ),
          ]),
        ),
      ),
    );
  }
}

class _GridPainter extends CustomPainter {
  final double h;
  final Color c;
  _GridPainter(this.h, this.c);
  @override
  void paint(Canvas canvas, Size size) {
    final p = Paint()
      ..color = c
      ..strokeWidth = 1;
    for (final v in const [0, 20, 40, 60]) {
      final y = h - h * v / cn0Max;
      canvas.drawLine(Offset(0, y), Offset(size.width, y), p);
    }
  }

  @override
  bool shouldRepaint(_GridPainter o) => o.h != h || o.c != c;
}

/// The square a compass letter of the sky plot is centred in, for a letter [labelPx] high.
double skyLabelBox(double labelPx) => labelPx + 4;

/// The sky plot's rim radius in a square of side [d]: the letters stand outside it.
double skyRadius(double d, double labelPx) => d / 2 - skyLabelBox(labelPx);

/// Polar plot: zenith in the centre, rings at 30 and 60 degrees elevation, north up, or
/// [heading] at the top when it turns with the phone.
class SkyPlot extends StatelessWidget {
  final List<Sat> sats;
  final double? heading;
  const SkyPlot(this.sats, {super.key, this.heading});

  @override
  Widget build(BuildContext context) {
    final it = instrumentText(context);
    final cs = Theme.of(context).colorScheme;
    final sc = systemColors(context);
    final h = heading;
    (double, double) turn((double, double) xy) => h == null ? xy : skyTurned(xy, h);
    final placed = [
      for (final s in sats)
        if (skyXY(s) case final xy?) (s, turn(xy))
    ];
    return LayoutBuilder(builder: (context, c) {
      final d = math.min(c.maxWidth, 320.0);
      // the N/E/S/W letters grow with the text size: the rim leaves them their room
      final labelPx = MediaQuery.textScalerOf(context).scale(12);
      final m = skyLabelBox(labelPx);
      final r = skyRadius(d, labelPx);
      return Center(
        child: Semantics(
          container: true,
          label: skySummary(sats, heading: h),
          excludeSemantics: true,
          child: SizedBox(
            width: d,
            height: d,
            child: Stack(children: [
              Positioned.fill(child: CustomPaint(painter: _SkyPainter(cs.outlineVariant, cs.outline, r))),
              for (final (t, x, y) in [for (final (t, xy) in [("N", (0.0, 1.0)), ("E", (1.0, 0.0)), ("S", (0.0, -1.0)), ("W", (-1.0, 0.0))]) (t, turn(xy).$1, -turn(xy).$2)])
                Positioned(
                  left: d / 2 + x * (r + m / 2) - m / 2,
                  top: d / 2 + y * (r + m / 2) - m / 2,
                  width: m,
                  height: m,
                  child: Center(child: Text(t, maxLines: 1, softWrap: false, style: it.label.copyWith(fontSize: 12, height: 1.0))),
                ),
              for (final (s, xy) in placed)
                Positioned(
                  left: d / 2 + xy.$1 * r - 11,
                  top: d / 2 - xy.$2 * r - 11,
                  child: Container(
                    width: 22,
                    height: 22,
                    alignment: Alignment.center,
                    decoration: BoxDecoration(
                      shape: BoxShape.circle,
                      color: s.used ? sc.of(s.sys) : cs.surface,
                      border: Border.all(color: sc.of(s.sys), width: 1.5),
                    ),
                    child: Text("${s.prn}", style: TextStyle(fontSize: 9, fontWeight: FontWeight.w700, color: s.used ? cs.surface : cs.onSurface)),
                  ),
                ),
            ]),
          ),
        ),
      );
    });
  }
}

class _SkyPainter extends CustomPainter {
  final Color ring;
  final Color rim;
  final double r;
  _SkyPainter(this.ring, this.rim, this.r);
  @override
  void paint(Canvas canvas, Size size) {
    final c = size.center(Offset.zero);
    final p = Paint()
      ..style = PaintingStyle.stroke
      ..strokeWidth = 1
      ..color = ring;
    canvas.drawCircle(c, r / 3, p);
    canvas.drawCircle(c, r * 2 / 3, p);
    canvas.drawLine(Offset(c.dx - r, c.dy), Offset(c.dx + r, c.dy), p);
    canvas.drawLine(Offset(c.dx, c.dy - r), Offset(c.dx, c.dy + r), p);
    canvas.drawCircle(c, r, p..color = rim);
  }

  @override
  bool shouldRepaint(_SkyPainter o) => o.ring != ring || o.rim != rim || o.r != r;
}
