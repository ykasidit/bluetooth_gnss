// Datum transformation and geoid model on screen (WP18): Settings > Sent to Android. A
// transformation is applied only after a confirmation and is bannered while on (MockOptionsBanner);
// the geoid model is a file the person imports. The trace gets the choice and the grid's size,
// never the file's name.
import 'dart:async';

// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';

import 'app_log.dart';
import 'channels.dart';
import 'datum_logic.dart';
import 'main.dart';
import 'mock_options.dart' show mockOptionsChanged;
import 'mock_options_logic.dart';
import 'l10n.dart';
import 'utils_ui.dart';
import 'text_fit.dart';

Future<bool> _ask(BuildContext context, String title, String text, String yes) async {
  final ok = await showDialog<bool>(
    context: context,
    builder: (c) => AlertDialog(
      title: Text(title),
      scrollable: true,
      content: Text(text),
      actions: [
        TextButton(onPressed: () => Navigator.pop(c, false), child: Text(tr("Cancel"))),
        FilledButton(onPressed: () => Navigator.pop(c, true), child: Text(yes)),
      ],
    ),
  );
  return ok == true;
}

/// Settings: the datum of the position sent to other apps.
class DatumSettings extends StatefulWidget {
  const DatumSettings({super.key});
  @override
  State<DatumSettings> createState() => _DatumSettingsState();
}

class _DatumSettingsState extends State<DatumSettings> {
  Future<void> _choose(String id) async {
    if (id == datumCustom) {
      final text = await showDialog<String>(context: context, builder: (_) => DatumCustomDialog(initial: datumCustomOf(prefService.get(prefDatumCustom))));
      if (text == null || !mounted) {
        return;
      }
      await prefService.set(prefDatumCustom, text);
    }
    if (id != datumOff &&
        (!mounted ||
            !await _ask(
                context,
                tr("Transform positions to {datum}?", {"datum": datumLabel(id)}),
                tr("Other apps will get positions in {datum}, not WGS84. Android documents a location as WGS84: use this only for an app that expects {datum}. The difference can be from centimetres to over 100 m. A banner says so while it is on.", {"datum": datumLabel(id)}),
                tr("Transform")))) {
      return;
    }
    await prefService.set(prefDatum, id);
    await mockOptionsChanged();
    if (mounted) {
      setState(() {});
    }
  }

  @override
  Widget build(BuildContext context) {
    final id = datumArgs(prefService.get)[prefDatum] as String;
    final c = datumCustomOf(prefService.get(prefDatumCustom));
    return ListTile(
      key: const ValueKey("mock_datum_tile"),
      title: Text(tr("Datum of the position sent")),
      subtitle: Text([datumLabel(id), datumHelp(id), if (id == datumCustom && c != null) datumCustomText(c)].join("\n")),
      trailing: PopupMenuButton<String>(
        key: const ValueKey("mock_datum_menu"),
        tooltip: tr("Datum of the position sent"),
        initialValue: id,
        onSelected: (v) => unawaited(_choose(v)),
        itemBuilder: (context) => [for (final d in [datumOff, ...datumPresets, datumCustom]) PopupMenuItem(value: d, child: Text(datumLabel(d)))],
        child: const Padding(padding: EdgeInsets.all(12), child: Icon(Icons.arrow_drop_down)),
      ),
    );
  }
}

/// Seven parameters, the rotation convention and the target ellipsoid; pops the stored text.
class DatumCustomDialog extends StatefulWidget {
  final DatumCustom? initial;
  const DatumCustomDialog({super.key, this.initial});
  @override
  State<DatumCustomDialog> createState() => _DatumCustomDialogState();
}

class _DatumCustomDialogState extends State<DatumCustomDialog> {
  late final List<TextEditingController> _c;
  late bool _cf = widget.initial?.coordinateFrame ?? false;
  late String _e = widget.initial?.ellipsoid ?? "grs80";
  String? _error;

  static List<String> get _labels => [
        tr("X shift (m)"),
        tr("Y shift (m)"),
        tr("Z shift (m)"),
        tr("X rotation (arc seconds)"),
        tr("Y rotation (arc seconds)"),
        tr("Z rotation (arc seconds)"),
        tr("Scale (ppm)"),
      ];

  @override
  void initState() {
    super.initState();
    final i = widget.initial;
    final v = i == null ? List<double>.filled(7, 0) : [...i.t, ...i.r, i.s];
    _c = [for (final x in v) TextEditingController(text: x == 0 ? "" : "$x")];
  }

  @override
  void dispose() {
    for (final c in _c) {
      c.dispose();
    }
    super.dispose();
  }

  void _ok() {
    final v = <double>[];
    for (var i = 0; i < 7; i++) {
      final t = _c[i].text.trim();
      final d = t.isEmpty ? 0.0 : datumNumber(t);
      if (d == null) {
        setState(() => _error = tr("{field}: a number, for example -446.448", {"field": _labels[i]}));
        return;
      }
      v.add(d);
    }
    final text = datumCustomText(DatumCustom(v.sublist(0, 3), v.sublist(3, 6), v[6], _cf, _e));
    if (datumCustomOf(text) == null) {
      setState(() => _error = tr("Shifts up to {t} m, rotations up to {r} arc seconds, scale up to {s} ppm.",
          {"t": datumMaxT.toStringAsFixed(0), "r": datumMaxR.toStringAsFixed(0), "s": datumMaxS.toStringAsFixed(0)}));
      return;
    }
    Navigator.pop(context, text);
  }

  @override
  Widget build(BuildContext context) {
    return AlertDialog(
      title: Text(tr("Custom Helmert parameters")),
      scrollable: true,
      content: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.stretch, children: [
        Text(tr("From WGS84 to your datum. Copy the values and the rotation convention from the source that publishes them.")),
        for (var i = 0; i < 7; i++)
          TextField(
            key: ValueKey("datum_param_$i"),
            controller: _c[i],
            keyboardType: const TextInputType.numberWithOptions(signed: true, decimal: true),
            decoration: InputDecoration(labelText: _labels[i]),
          ),
        const SizedBox(height: 8),
        DropdownButton<bool>(
          key: const ValueKey("datum_conv"),
          isExpanded: true,
          value: _cf,
          items: [
            DropdownMenuItem(value: false, child: choiceText(tr("Position vector rotations"))),
            DropdownMenuItem(value: true, child: choiceText(tr("Coordinate frame rotations"))),
          ],
          onChanged: (v) => setState(() => _cf = v ?? false),
        ),
        DropdownButton<String>(
          key: const ValueKey("datum_ellipsoid"),
          isExpanded: true,
          value: _e,
          items: [for (final e in datumEllipsoids.entries) DropdownMenuItem(value: e.key, child: choiceText(e.value))],
          onChanged: (v) => setState(() => _e = v ?? "grs80"),
        ),
        if (_error != null) Padding(padding: const EdgeInsets.only(top: 8), child: Text(_error!, style: TextStyle(color: Theme.of(context).colorScheme.error))),
      ]),
      actions: [
        TextButton(onPressed: () => Navigator.pop(context), child: Text(tr("Cancel"))),
        FilledButton(onPressed: _ok, child: Text(tr("Use"))),
      ],
    );
  }
}

/// Settings: the geoid model for "Height from an imported geoid model".
class GeoidSettings extends StatefulWidget {
  const GeoidSettings({super.key});
  @override
  State<GeoidSettings> createState() => _GeoidSettingsState();
}

class _GeoidSettingsState extends State<GeoidSettings> {
  Object? _info;
  bool _busy = false;

  @override
  void initState() {
    super.initState();
    unawaited(_read());
  }

  Future<void> _read() async {
    Object? info;
    try {
      info = await methodChannel.invokeMethod<Object?>("geoid_info");
    } catch (e) {
      logError("geoid model: info failed: ${e.runtimeType}");
    }
    if (mounted) {
      setState(() => _info = info);
    }
  }

  Future<void> _import() async {
    setState(() => _busy = true);
    Object? r;
    try {
      r = await methodChannel.invokeMethod<Object?>("pick_geoid_file");
    } catch (e) {
      logError("geoid model: import failed: ${e.runtimeType}");
    }
    if (!mounted) {
      return;
    }
    setState(() => _busy = false);
    if (r is Map && r["error"] != null) {
      snackbar(context, geoidErrorText(r["error"]));
      return;
    }
    if (r is Map) {
      await mockOptionsChanged(); // the service opens the new file at the next fix
      if (mounted) {
        snackbar(context, tr("Geoid model imported: {info}", {"info": geoidInfoText(r)}));
      }
    }
    await _read();
  }

  Future<void> _remove() async {
    if (!await _ask(context, tr("Remove the geoid model?"), tr("The altitude sent falls back to the receiver's mean-sea-level height."), tr("Remove"))) {
      return;
    }
    try {
      await methodChannel.invokeMethod<Object?>("geoid_remove");
    } catch (e) {
      logError("geoid model: remove failed: ${e.runtimeType}");
    }
    await mockOptionsChanged();
    await _read();
  }

  @override
  Widget build(BuildContext context) {
    final has = _info is Map;
    final chosen = altRefOf(prefService.get(prefMockAltRef)) == altGeoidModel;
    return ListTile(
      key: const ValueKey("geoid_tile"),
      title: Text(tr("Geoid model")),
      subtitle: Text([
        geoidInfoText(_info),
        tr("A GTX grid (the NOAA VDatum format PROJ uses), for example EGM96 or EGM2008 from PROJ's datum grids; at most 1 GB."),
        if (has && !chosen) tr("Used when Altitude sent is set to the geoid model."),
      ].join("\n")),
      isThreeLine: true,
      trailing: _busy
          ? const SizedBox(width: 24, height: 24, child: CircularProgressIndicator(strokeWidth: 2))
          : PopupMenuButton<String>(
              key: const ValueKey("geoid_menu"),
              tooltip: tr("Geoid model"),
              onSelected: (v) => unawaited(v == "import" ? _import() : _remove()),
              itemBuilder: (context) => [
                PopupMenuItem(value: "import", child: Text(has ? tr("Replace") : tr("Import"))),
                if (has) PopupMenuItem(value: "remove", child: Text(tr("Remove"))),
              ],
            ),
    );
  }
}
