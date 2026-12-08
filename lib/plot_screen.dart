// Position scatter: the receiver's positions of this session around their mean, for checking an
// RTK setup or how still a receiver holds. A scatter with the CEP50 / CEP95 circles and the 95 %
// error ellipse, statistics (sd east / north / up, DRMS, 2DRMS, CEP), the deviation over time,
// and "Store point" for the mean. Computed only while this page is open, at most once a second
// of fix time (samplesVersion); the numbers come from plot_logic.dart.
import 'dart:async';
import 'dart:math' as math;
import 'dart:typed_data';
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/main.dart';
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:pref/pref.dart';
import 'package:share_plus/share_plus.dart';

import 'app_theme.dart';
import 'coord_format.dart';
import 'instrument.dart';
import 'plot_logic.dart';
import 'session_plot.dart';
import 'l10n.dart';

/// Window choices: seconds of fix time back from the newest sample, 0 = every sample kept.
List<(int, String)> get plotWindows => [(60, "1 min"), (300, "5 min"), (900, "15 min"), (3600, "1 h"), (0, tr("All"))];

/// The person's window and filter (kept for the run).
final ValueNotifier<int> plotWindowS = ValueNotifier(300);
final ValueNotifier<bool> plotFixedOnly = ValueNotifier(false);

/// Points drawn in the time chart: an hour at 10 Hz thinned to this many.
const chartMaxPoints = 600;

Future<void> openPlot(BuildContext context) => Navigator.of(context)
    .push(MaterialPageRoute<void>(builder: (_) => const PlotPage(), settings: const RouteSettings(name: "PlotPage")));

class PlotPage extends StatelessWidget {
  const PlotPage({super.key});
  @override
  Widget build(BuildContext context) => Scaffold(appBar: AppBar(title: Text(tr("Position scatter"))), body: const PlotScreen());
}

/// Colour of a sample by fix type: RTK fixed / float in the state colours, others the theme's.
Color fixColor(BuildContext context, int fix) {
  final sc = statusColors(context);
  if (fix == fixRtkFixed) {
    return sc.ok;
  }
  if (fix == fixRtkFloat) {
    return sc.warn;
  }
  return Theme.of(context).colorScheme.primary;
}

/// A length in the chosen unit with enough decimals for centimetres ("-" when unknown).
(String, String) lenFine(double? m, LenUnit u) {
  if (m == null) {
    return lenText(null, u, 3);
  }
  final v = m.abs();
  return lenText(m, u, v < 10000 ? 3 : 2);
}

class PlotScreen extends StatefulWidget {
  const PlotScreen({super.key});
  @override
  State<PlotScreen> createState() => _PlotScreenState();
}

class _PlotScreenState extends State<PlotScreen> {
  @override
  void initState() {
    super.initState();
    storedPointsLoad(prefService);
  }

  Future<void> _store(PlotStats s) async {
    final ok = await storedPointsAdd(prefService, storedFrom(s, DateTime.now().millisecondsSinceEpoch, sessionHeightRef));
    if (!mounted) {
      return;
    }
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(
        content: Text(ok
            ? tr("Stored as point {storedPoints}: the mean of {n} samples.", {"storedPoints": storedPoints.value.length, "n": s.n})
            : tr("{storedPointsMax} points are stored already. Delete some to store more.", {"storedPointsMax": storedPointsMax}))));
  }

  Widget _controls(BuildContext context) {
    return ListenableBuilder(
      listenable: Listenable.merge([plotWindowS, plotFixedOnly]),
      builder: (context, _) => Wrap(spacing: 8, runSpacing: 4, crossAxisAlignment: WrapCrossAlignment.center, children: [
        for (final (secs, label) in plotWindows)
          ChoiceChip(
            label: Text(label),
            selected: plotWindowS.value == secs,
            onSelected: (_) => plotWindowS.value = secs,
          ),
        FilterChip(
          label: Text(tr("RTK fixed only")),
          selected: plotFixedOnly.value,
          onSelected: (v) => plotFixedOnly.value = v,
        ),
      ]),
    );
  }

  @override
  Widget build(BuildContext context) {
    return ListenableBuilder(
      listenable: Listenable.merge([samplesVersion, plotWindowS, plotFixedOnly]),
      builder: (context, _) {
        final s = plotStats(sessionSamples, windowMs: plotWindowS.value * 1000, onlyFix: plotFixedOnly.value ? fixRtkFixed : -1);
        final u = lenUnitOf(PrefService.of(context).get('len_unit'));
        final cf = coordFormatOf(PrefService.of(context).get('coord_format'));
        return LayoutBuilder(builder: (context, c) {
          // side by side from 900 px (tablets, desktop); the plot is never taller than the page
          final wide = c.maxWidth >= 900;
          final plotSide = math.max(200.0, math.min(math.min(wide ? c.maxWidth * 0.5 - 40 : c.maxWidth - 40, 480.0), c.maxHeight - 60));
          final scatter = SectionCard(
            title: tr("Scatter around the mean"),
            child: s == null
                ? Padding(
                    padding: const EdgeInsets.symmetric(vertical: 24),
                    child: Text(
                        sessionSamples.length == 0
                            ? tr("No positions yet. Samples are the receiver's valid fixes in this session (up to {samplesMax}, an hour at 10 Hz); they are kept in memory only.", {"samplesMax": samplesMax})
                            : tr("No samples in this window{solution}.", {"solution": plotFixedOnly.value ? tr(" with an RTK fixed solution") : ''}),
                        style: instrumentText(context).label),
                  )
                : Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
                    Center(
                      child: SizedBox.square(
                        dimension: plotSide,
                        child: Semantics(
                          label: tr("Scatter plot of {n} positions around their mean", {"n": s.n}),
                          child: CustomPaint(painter: ScatterPainter(s, u, Theme.of(context), statusColors(context))),
                        ),
                      ),
                    ),
                    const SizedBox(height: 6),
                    _Legend(s),
                  ]),
          );
          final stats = s == null ? const SizedBox.shrink() : _StatsCard(s, u, cf);
          final chart = s == null || s.n < 2
              ? const SizedBox.shrink()
              : SectionCard(
                  title: tr("Deviation from the mean over time"),
                  child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
                    SizedBox(
                      height: 180,
                      child: Semantics(
                        label: tr("East, north and up deviation over {spanMs} seconds", {"spanMs": (s.spanMs / 1000).round()}),
                        child: CustomPaint(painter: DeviationPainter(s, u, Theme.of(context))),
                      ),
                    ),
                    const SizedBox(height: 4),
                    const _ChartLegend(),
                  ]),
                );
          final actions = Wrap(spacing: 8, runSpacing: 8, children: [
            FilledButton.icon(
              icon: const Icon(Icons.push_pin_outlined),
              label: Text(tr("Store point")),
              onPressed: s == null ? null : () => _store(s),
            ),
            OutlinedButton.icon(
              icon: const Icon(Icons.restart_alt),
              label: Text(tr("Restart samples")),
              onPressed: sessionSamples.length == 0 ? null : sessionSamplesClear,
            ),
          ]);
          final top = Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
            Padding(padding: const EdgeInsets.fromLTRB(4, 0, 4, 8), child: _controls(context)),
            Padding(padding: const EdgeInsets.fromLTRB(4, 0, 4, 8), child: actions),
          ]);
          return ListView(padding: const EdgeInsets.all(8), children: [
            top,
            if (wide)
              Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
                Expanded(child: scatter),
                Expanded(child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [stats, chart])),
              ])
            else ...[
              scatter,
              stats,
              chart,
            ],
            _StoredCard(u: u, cf: cf),
          ]);
        });
      },
    );
  }
}

class _Legend extends StatelessWidget {
  final PlotStats s;
  const _Legend(this.s);
  @override
  Widget build(BuildContext context) {
    final it = instrumentText(context);
    final cs = Theme.of(context).colorScheme;
    Widget key(Widget mark, String text) => Row(mainAxisSize: MainAxisSize.min, children: [mark, const SizedBox(width: 4), Text(text, style: it.label)]);
    Widget dot(Color c) => Container(width: 10, height: 10, decoration: BoxDecoration(color: c, shape: BoxShape.circle));
    Widget ring(Color c, {bool dashed = false}) =>
        Container(width: 14, height: 14, decoration: BoxDecoration(shape: BoxShape.circle, border: Border.all(color: c, width: dashed ? 1 : 2)));
    final fixes = <Widget>[
      for (var i = 0; i < fixNames.length; i++)
        if (s.byFix[i] > 0) key(dot(fixColor(context, i)), "${tr(fixNames[i])} ${(100 * s.byFix[i] / s.n).toStringAsFixed(0)} %"),
      if (s.byFix[fixNames.length] > 0) key(dot(fixColor(context, -1)), tr("Fix type not sent {n} %", {"n": (100 * s.byFix[fixNames.length] / s.n).toStringAsFixed(0)})),
    ];
    return Wrap(spacing: 14, runSpacing: 4, children: [
      ...fixes,
      key(ring(cs.onSurface), "CEP50"),
      key(ring(cs.onSurface, dashed: true), "CEP95"),
      key(ring(cs.tertiary), tr("95 % ellipse")),
      key(Icon(Icons.add, size: 14, color: cs.onSurface), tr("Mean")),
    ]);
  }
}

class _ChartLegend extends StatelessWidget {
  const _ChartLegend();
  @override
  Widget build(BuildContext context) {
    final it = instrumentText(context);
    final c = deviationColors(Theme.of(context));
    return Wrap(spacing: 14, children: [
      for (final (i, name) in [tr("East"), tr("North"), tr("Up")].indexed)
        Row(mainAxisSize: MainAxisSize.min, children: [Container(width: 14, height: 3, color: c[i]), const SizedBox(width: 4), Text(name, style: it.label)]),
    ]);
  }
}

class _StatsCard extends StatelessWidget {
  final PlotStats s;
  final LenUnit u;
  final CoordFormat cf;
  const _StatsCard(this.s, this.u, this.cf);

  @override
  Widget build(BuildContext context) {
    Readout len(String label, double? m) {
      final (v, unit) = lenFine(m, u);
      return Readout(label, v, unit: unit);
    }

    final (la, ns) = latFmt(s.meanLat, cf);
    final (lo, ew) = lonFmt(s.meanLon, cf);
    final span = s.spanMs / 1000;
    final ell = s.ellA == null ? "-" : "${lenFine(s.ellA! * ellipse95, u).$1} x ${lenFine(s.ellB! * ellipse95, u).$1}";
    return SectionCard(
      title: tr("Statistics"),
      child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
        Readout(tr("Samples"), "${s.n}", unit: ""),
        Readout(tr("Over"), span < 120 ? span.toStringAsFixed(0) : (span / 60).toStringAsFixed(1), unit: span < 120 ? "s" : "min"),
        Readout(tr("Mean latitude"), la, unit: ns),
        Readout(tr("Mean longitude"), lo, unit: ew),
        len(tr("Mean height{height}", {"height": s.nAlt < s.n && s.nAlt > 0 ? tr(" ({n} with height)", {"n": s.nAlt}) : ''}), s.meanAlt),
        len(tr("Std. dev. east"), s.sdE),
        len(tr("Std. dev. north"), s.sdN),
        len(tr("Std. dev. up"), s.sdU),
        len("DRMS", s.drms),
        len("2DRMS", s.drms == null ? null : 2 * s.drms!),
        len(tr("CEP50 (half the points within)"), s.cep50),
        len(tr("CEP95 (95 % within)"), s.cep95),
        len(tr("Farthest from the mean"), s.n < 2 ? null : s.maxH),
        Readout(tr("95 % ellipse"), ell, unit: s.ellA == null ? "" : (u == LenUnit.feet ? "ft" : "m")),
        Readout(tr("Ellipse major axis"), s.ellDeg == null ? "-" : s.ellDeg!.toStringAsFixed(0), unit: s.ellDeg == null ? "" : "deg"),
      ]),
    );
  }
}

class _StoredCard extends StatelessWidget {
  final LenUnit u;
  final CoordFormat cf;
  const _StoredCard({required this.u, required this.cf});

  Future<void> _clearAll(BuildContext context) async {
    final ok = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: Text(tr("Delete every stored point?")),
        scrollable: true, // a small landscape screen with large text: the whole text stays reachable
        content: Text(tr("{storedPoints} points will be deleted. Share them first to keep a copy.", {"storedPoints": storedPoints.value.length})),
        actions: [
          TextButton(onPressed: () => Navigator.pop(context, false), child: Text(tr("Cancel"))),
          FilledButton(onPressed: () => Navigator.pop(context, true), child: Text(tr("Delete all"))),
        ],
      ),
    );
    if (ok == true) {
      await storedPointsClear(prefService);
    }
  }

  String _copyText(StoredPoint p) {
    final h = p.alt == null ? "" : "\n${tr("height {h}", {"h": "${p.alt!.toStringAsFixed(3)} m${p.heightRef.isEmpty ? '' : ' (${p.heightRef})'}"})}";
    return "${positionText(p.lat, p.lon, cf)}$h";
  }

  @override
  Widget build(BuildContext context) {
    final it = instrumentText(context);
    final tref = timeRefOf(PrefService.of(context).get('time_ref'));
    return ValueListenableBuilder<List<StoredPoint>>(
      valueListenable: storedPoints,
      builder: (context, l, _) => SectionCard(
        title: tr("Stored points"),
        trailing: l.isEmpty
            ? null
            : Row(mainAxisSize: MainAxisSize.min, children: [
                IconButton(
                  tooltip: tr("Share all as CSV"),
                  icon: const Icon(Icons.share),
                  onPressed: () => unawaited(Share.share(storedCsv(l), subject: tr("Bluetooth GNSS stored points"))),
                ),
                IconButton(tooltip: tr("Delete all"), icon: const Icon(Icons.delete_sweep_outlined), onPressed: () => _clearAll(context)),
              ]),
        child: l.isEmpty
            ? Text(tr("None yet. \"Store point\" keeps the mean of the samples shown above, with its spread, on this device (up to {storedPointsMax} points); they show on the map, numbered.", {"storedPointsMax": storedPointsMax}),
                style: it.label)
            : Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
                for (final (i, p) in l.indexed)
                  Padding(
                    padding: const EdgeInsets.symmetric(vertical: 4),
                    child: Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
                      SizedBox(width: 32, child: Text("${i + 1}", style: it.value)),
                      Expanded(
                        child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                          // one coordinate a line: a comma-joined pair breaks mid-number on a phone
                          for (final (v, h) in [latFmt(p.lat, cf), lonFmt(p.lon, cf)])
                            Text("$v $h", style: it.value.copyWith(fontSize: 14)),
                          Text(
                            [
                              if (p.alt != null) tr("height {h}", {"h": "${lenFine(p.alt, u).$1} ${lenFine(p.alt, u).$2}"}),
                              tr("{n} samples over {spanS} s", {"n": p.n, "spanS": p.spanS}),
                              if (p.cep95 != null) "CEP95 ${lenFine(p.cep95, u).$1} ${lenFine(p.cep95, u).$2}",
                              p.fix,
                              "${dateText(p.atMs, tref)} ${timeOfDayText(p.atMs, tref)} ${tref == TimeRef.utc ? 'UTC' : ''}".trim(),
                            ].join(" | "),
                            style: it.label,
                          ),
                        ]),
                      ),
                      IconButton(
                        tooltip: tr("Copy point {i}", {"i": i + 1}),
                        icon: const Icon(Icons.copy),
                        onPressed: () async {
                          await Clipboard.setData(ClipboardData(text: _copyText(p)));
                          if (context.mounted) {
                            ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(tr("Point {i} copied", {"i": i + 1}))));
                          }
                        },
                      ),
                      IconButton(tooltip: tr("Delete point {i}", {"i": i + 1}), icon: const Icon(Icons.delete_outline), onPressed: () => storedPointsDelete(prefService, i)),
                    ]),
                  ),
              ]),
      ),
    );
  }
}

// ---------------------------------------------------------------- painters

/// East / north / up line colours, readable on the card in both looks.
List<Color> deviationColors(ThemeData th) => th.brightness == Brightness.dark
    ? const [Color(0xFF64B5F6), Color(0xFFFFB74D), Color(0xFFBA68C8)]
    : const [Color(0xFF1565C0), Color(0xFFB45309), Color(0xFF7B1FA2)];

/// Text of a ring's radius: "0.05 m", "2 ft".
String ringLabel(double m, LenUnit u) {
  final v = u == LenUnit.feet ? m / metresPerFoot : m;
  final unit = u == LenUnit.feet ? "ft" : "m";
  // up to 3 decimals, trailing zeros cut: 0.25, 0.5, 1.25, 20
  var t = v.toStringAsFixed(3);
  t = t.replaceFirst(RegExp(r"\.?0+$"), "");
  return "$t $unit";
}

class ScatterPainter extends CustomPainter {
  final PlotStats s;
  final LenUnit u;
  final ThemeData th;
  final StatusColors sc;
  ScatterPainter(this.s, this.u, this.th, this.sc);

  @override
  void paint(Canvas canvas, Size size) {
    final cs = th.colorScheme;
    final c = size.center(Offset.zero);
    final half = size.shortestSide / 2 - 4;
    // the radius in the chosen unit is a plain number: rings at quarters of it
    final rUnit = niceUp((u == LenUnit.feet ? plotRadiusM(s) / metresPerFoot : plotRadiusM(s)));
    final rM = u == LenUnit.feet ? rUnit * metresPerFoot : rUnit;
    final k = half / rM; // px per metre
    final grid = Paint()
      ..color = cs.outlineVariant
      ..style = PaintingStyle.stroke
      ..strokeWidth = 1;
    canvas.drawLine(Offset(c.dx - half, c.dy), Offset(c.dx + half, c.dy), grid);
    canvas.drawLine(Offset(c.dx, c.dy - half), Offset(c.dx, c.dy + half), grid);
    final label = (th.textTheme.bodySmall ?? const TextStyle()).copyWith(color: cs.onSurfaceVariant, fontSize: 11); // the app font
    for (var i = 1; i <= 4; i++) {
      canvas.drawCircle(c, half * i / 4, grid);
      if (i.isEven) {
        _text(canvas, ringLabel(rM * i / 4, u), Offset(c.dx + half * i / 4 * 0.7071 + 2, c.dy - half * i / 4 * 0.7071 - 14), label);
      }
    }
    _text(canvas, "N", Offset(c.dx + 4, c.dy - half), label.copyWith(fontWeight: FontWeight.bold));
    _text(canvas, "E", Offset(c.dx + half - 10, c.dy + 2), label.copyWith(fontWeight: FontWeight.bold));
    // points, grouped by colour, clipped to the plot (a far outlier sits on the edge)
    final groups = <int, List<double>>{};
    for (var i = 0; i < s.n; i++) {
      final f = s.fix[i] == fixRtkFixed || s.fix[i] == fixRtkFloat ? s.fix[i] : -1;
      var x = s.e[i] * k, y = -s.nn[i] * k;
      final d = math.sqrt(x * x + y * y);
      if (d > half) {
        x *= half / d;
        y *= half / d;
      }
      (groups[f] ??= []).addAll([c.dx + x, c.dy + y]);
    }
    for (final g in groups.entries) {
      final col = g.key == fixRtkFixed ? sc.ok : (g.key == fixRtkFloat ? sc.warn : cs.primary);
      canvas.drawRawPoints(
          ui.PointMode.points,
          Float32List.fromList(g.value),
          Paint()
            ..color = col.withValues(alpha: 0.7)
            ..strokeWidth = 3
            ..strokeCap = StrokeCap.round);
    }
    final ring = Paint()
      ..color = cs.onSurface
      ..style = PaintingStyle.stroke
      ..strokeWidth = 2;
    if (s.cep50 != null) {
      canvas.drawCircle(c, math.min(s.cep50! * k, half), ring);
    }
    if (s.cep95 != null) {
      canvas.drawCircle(c, math.min(s.cep95! * k, half), ring..strokeWidth = 1);
    }
    if (s.ellA != null && s.ellDeg != null) {
      canvas.save();
      canvas.translate(c.dx, c.dy);
      canvas.rotate(s.ellDeg! * math.pi / 180); // clockwise from north = the screen's up
      final a = math.min(s.ellA! * ellipse95 * k, half * 1.5), b = math.min(s.ellB! * ellipse95 * k, half * 1.5);
      canvas.drawOval(
          Rect.fromCenter(center: Offset.zero, width: b * 2, height: a * 2),
          Paint()
            ..color = cs.tertiary
            ..style = PaintingStyle.stroke
            ..strokeWidth = 2);
      canvas.restore();
    }
    final mean = Paint()
      ..color = cs.onSurface
      ..strokeWidth = 2;
    canvas.drawLine(c.translate(-7, 0), c.translate(7, 0), mean);
    canvas.drawLine(c.translate(0, -7), c.translate(0, 7), mean);
  }

  @override
  bool shouldRepaint(ScatterPainter o) => o.s != s || o.u != u || o.th != th;
}

void _text(Canvas canvas, String t, Offset at, TextStyle st) {
  final tp = TextPainter(text: TextSpan(text: t, style: st), textDirection: TextDirection.ltr)..layout();
  tp.paint(canvas, at);
  tp.dispose();
}

/// East, north and up deviation from the mean against time, one symmetric axis for all three.
class DeviationPainter extends CustomPainter {
  final PlotStats s;
  final LenUnit u;
  final ThemeData th;
  DeviationPainter(this.s, this.u, this.th);

  @override
  void paint(Canvas canvas, Size size) {
    final cs = th.colorScheme;
    final label = (th.textTheme.bodySmall ?? const TextStyle()).copyWith(color: cs.onSurfaceVariant, fontSize: 11); // the app font
    const left = 56.0, bottom = 16.0;
    final w = size.width - left - 4, h = size.height - bottom;
    var maxAbs = 0.0;
    for (var i = 0; i < s.n; i++) {
      maxAbs = math.max(maxAbs, math.max(s.e[i].abs(), s.nn[i].abs()));
      if (!s.u[i].isNaN) {
        maxAbs = math.max(maxAbs, s.u[i].abs());
      }
    }
    final yUnit = niceUp(math.max(u == LenUnit.feet ? maxAbs / metresPerFoot : maxAbs, 0.001));
    final yM = u == LenUnit.feet ? yUnit * metresPerFoot : yUnit;
    double y(double m) => h / 2 - m / yM * (h / 2);
    final t0 = s.ms[0], span = math.max(1.0, s.ms[s.n - 1] - t0);
    double x(double ms) => left + (ms - t0) / span * w;
    final grid = Paint()
      ..color = cs.outlineVariant
      ..strokeWidth = 1;
    for (final m in [-yM, 0.0, yM]) {
      canvas.drawLine(Offset(left, y(m)), Offset(left + w, y(m)), grid);
      _text(canvas, m == 0 ? "0" : "${m > 0 ? '+' : '-'}${ringLabel(m.abs(), u)}", Offset(0, y(m) - 7), label);
    }
    final secs = span / 1000;
    _text(canvas, secs < 120 ? "${secs.toStringAsFixed(0)} s" : "${(secs / 60).toStringAsFixed(1)} min", Offset(left + w - 48, h + 2), label);
    _text(canvas, "0", Offset(left, h + 2), label);
    final idx = thin(s.n, chartMaxPoints);
    final col = deviationColors(th);
    for (final (j, series) in [s.e, s.nn, s.u].indexed) {
      final p = ui.Path();
      var pen = false;
      for (final i in idx) {
        final v = series[i];
        if (v.isNaN) {
          pen = false; // no height: a gap, not 0
          continue;
        }
        final pt = Offset(x(s.ms[i]), y(v.clamp(-yM, yM)));
        if (pen) {
          p.lineTo(pt.dx, pt.dy);
        } else {
          p.moveTo(pt.dx, pt.dy);
          pen = true;
        }
      }
      canvas.drawPath(
          p,
          Paint()
            ..color = col[j]
            ..style = PaintingStyle.stroke
            ..strokeWidth = 1.5);
    }
  }

  @override
  bool shouldRepaint(DeviationPainter o) => o.s != s || o.u != u || o.th != th;
}
