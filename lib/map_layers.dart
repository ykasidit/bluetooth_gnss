// Track files on the map (WP12), the shell around track_layers.dart: which layers are shown, the
// polylines, the layer sheet's section (recordings with a checkbox each, files from other apps,
// Open a file), and a file opened with or shared to this app. Layers are memory only; the trace
// gets kinds and counts, never a name, a path or a position.
import 'dart:async';
import 'dart:io';

// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_map/flutter_map.dart';
import 'package:latlong2/latlong.dart';
import 'package:path/path.dart' as path;

import 'app_log.dart';
import 'channels.dart';
import 'connect.dart' show sessionRecFiles;
import 'l10n.dart';
import 'main.dart' show log_dir;
import 'map_screen.dart' show openMap;
import 'recording_logic.dart';
import 'track_layers.dart';
import 'utils_ui.dart';

class MapLayer {
  final String path, name;
  final bool recorded; // our own recording, else a file from another app
  final int color;
  final LayerFormat? format;
  final LayerData? data; // null while it is read
  const MapLayer(this.path, this.name, this.recorded, this.color, this.format, this.data);
}

/// The layers on the map, oldest first; at most [layersMax].
final ValueNotifier<List<MapLayer>> mapLayers = ValueNotifier(const []);

/// Set when a layer is added: the map shows its whole extent once.
final ValueNotifier<LatLngBounds?> mapLayerFit = ValueNotifier(null);

/// Line colours, all readable over light OSM tiles with a white casing; none is the session
/// track's magenta.
const List<Color> layerColors = [
  Color(0xFF1565C0),
  Color(0xFF2E7D32),
  Color(0xFFE65100),
  Color(0xFF6A1B9A),
  Color(0xFF00838F),
  Color(0xFF4E342E),
  Color(0xFF283593),
  Color(0xFF558B2F),
  Color(0xFFAD1457),
  Color(0xFF37474F),
];

bool layerShown(String p) => mapLayers.value.any((l) => l.path == p);

int _freeColor() {
  final used = {for (final l in mapLayers.value) l.color};
  for (var i = 0; i < layerColors.length; i++) {
    if (!used.contains(i)) return i;
  }
  return mapLayers.value.length % layerColors.length;
}

/// The extent of a layer's points; null without any.
LatLngBounds? layerBounds(LayerData d) {
  final pts = [
    for (final l in d.lines)
      for (var i = 0; i < l.length; i += 2) LatLng(l[i], l[i + 1])
  ];
  return pts.isEmpty ? null : LatLngBounds.fromPoints(pts);
}

/// The sentence for a read layer: points, kept points, damaged parts.
String layerInfoText(MapLayer l) {
  final d = l.data;
  if (d == null) {
    return tr("Reading...");
  }
  final fmt = l.format == null || l.recorded ? "" : "${layerFormatLabel(l.format!)}, "; // a recording names its kind already
  final pts = d.thinned
      ? tr("{points} points, {kept} shown (thinned evenly)", {"points": d.points, "kept": d.kept})
      : tr("{points} points", {"points": d.points});
  final bad = d.skipped > 0 ? tr("; {n} damaged parts skipped", {"n": d.skipped}) : "";
  return "$fmt$pts$bad";
}

String layerRefusalText(LayerRefusal r) => switch (r) {
      LayerRefusal.notTrack => tr("Not a track file this app reads (GPX, KML, GeoJSON, NMEA or its own CSV)."),
      LayerRefusal.unreadable => tr("Could not read the file."),
    };

/// Adds a file as a layer and reads it; the text to show when it was not added, else null.
Future<String?> addLayer(String p, String name, {required bool recorded}) async {
  if (layerShown(p)) {
    return null;
  }
  if (mapLayers.value.length >= layersMax) {
    return tr("At most {n} layers on the map. Remove one first.", {"n": layersMax});
  }
  final color = _freeColor();
  mapLayers.value = [...mapLayers.value, MapLayer(p, name, recorded, color, null, null)];
  final (d, f, why) = await readLayerFile(p, name);
  if (!layerShown(p)) {
    return null; // removed while it was read
  }
  if (d == null) {
    removeLayer(p);
    dlog("map layers: a file was not added (${why?.name})");
    return layerRefusalText(why ?? LayerRefusal.unreadable);
  }
  mapLayers.value = [
    for (final l in mapLayers.value) l.path == p ? MapLayer(p, name, recorded, color, f, d) : l,
  ];
  dlog("map layers: added a ${recorded ? "recorded" : "outside"} ${layerFormatLabel(f!)} layer: ${d.points} points, ${d.kept} kept, ${d.skipped} damaged");
  final b = layerBounds(d);
  if (b != null) {
    mapLayerFit.value = b;
  }
  if (d.points == 0) {
    return tr("No positions in this file.");
  }
  return null;
}

void removeLayer(String p) {
  mapLayers.value = [for (final l in mapLayers.value) if (l.path != p) l];
}

/// Reads a layer again (a recording that is still being written).
Future<void> reloadLayer(String p) async {
  final l = mapLayers.value.where((l) => l.path == p).firstOrNull;
  if (l == null) return;
  final (d, f, _) = await readLayerFile(p, l.name);
  if (d == null || !layerShown(p)) return;
  mapLayers.value = [for (final x in mapLayers.value) x.path == p ? MapLayer(p, l.name, l.recorded, l.color, f, d) : x];
}

/// The layers on the map: a line per run, a dot for a lone position.
Widget fileLayers() => ValueListenableBuilder<List<MapLayer>>(
      valueListenable: mapLayers,
      builder: (context, layers, _) {
        final lines = <Polyline>[];
        final dots = <CircleMarker>[];
        for (final l in layers) {
          final d = l.data;
          if (d == null) continue;
          final c = layerColors[l.color % layerColors.length];
          for (final r in d.lines) {
            if (r.length >= 4) {
              lines.add(Polyline(
                points: [for (var i = 0; i < r.length; i += 2) LatLng(r[i], r[i + 1])],
                color: c,
                strokeWidth: 3,
                borderColor: Colors.white,
                borderStrokeWidth: 1.5,
              ));
            } else if (r.length == 2) {
              dots.add(CircleMarker(point: LatLng(r[0], r[1]), radius: 4, color: c, borderColor: Colors.white, borderStrokeWidth: 1.5));
            }
          }
        }
        if (lines.isEmpty && dots.isEmpty) {
          return const SizedBox.shrink();
        }
        return Stack(children: [
          if (lines.isNotEmpty) PolylineLayer(polylines: lines),
          if (dots.isNotEmpty) CircleLayer(circles: dots),
        ]);
      },
    );

/// The recordings the map can draw (not the raw log), newest first.
Future<List<RecFile>> listMapRecordings() async {
  final entries = <(String, String, int, DateTime)>[];
  final dir = Directory(log_dir);
  if (log_dir.isEmpty || !await dir.exists()) {
    return const [];
  }
  await for (final e in dir.list(followLinks: false)) {
    if (e is! File) continue;
    try {
      final st = await e.stat();
      entries.add((path.basename(e.path), e.path, st.size, st.modified));
    } catch (_) {
      // deleted meanwhile (the space cap)
    }
  }
  return [for (final f in recordedFiles(entries)) if (recLayerFormat(f.kind) != null) f];
}

/// Recordings listed in the sheet; the rest are on the Recorded files page.
const int sheetRecordingsMax = 12;

Future<void> openTrackFile(BuildContext context) async {
  Object? r;
  try {
    r = await methodChannel.invokeMethod<Object?>("pick_track_file");
  } catch (e) {
    logError("map layers: pick failed: ${e.runtimeType}");
  }
  if (!context.mounted) return;
  await addPicked(context, r);
}

/// A file the activity copied for us ({path, name} or {error}); null = none chosen.
Future<void> addPicked(BuildContext context, Object? r) async {
  if (r is! Map) return;
  final err = r["error"];
  String? msg;
  if (err == "too_big") {
    msg = tr("The file is larger than 200 MB.");
  } else if (r["path"] is! String) {
    msg = layerRefusalText(LayerRefusal.unreadable);
  } else {
    final name = r["name"] is String ? r["name"] as String : "";
    msg = await addLayer(r["path"] as String, name.isEmpty ? tr("A file you chose") : name, recorded: false);
  }
  if (msg != null && context.mounted) {
    snackbar(context, msg);
  }
}

/// A track file opened with or shared to this app, from the 2 s poll (connect.dart).
final ValueNotifier<Map<Object?, Object?>?> trackImport = ValueNotifier(null);

Future<void> pollTrackImport() async {
  final t = await methodChannel.invokeMethod<Object?>('take_track_import');
  if (t is Map) {
    trackImport.value = t;
  }
}

/// The layer sheet's part for track files.
class LayerFilesSection extends StatefulWidget {
  const LayerFilesSection({super.key});
  @override
  State<LayerFilesSection> createState() => _LayerFilesSectionState();
}

class _LayerFilesSectionState extends State<LayerFilesSection> {
  List<RecFile>? _recs;

  @override
  void initState() {
    super.initState();
    unawaited(_load());
  }

  Future<void> _load() async {
    List<RecFile> l;
    try {
      l = await listMapRecordings();
    } catch (e) {
      final t = errorLogText("map layers: could not list the recordings: ${e.runtimeType}");
      if (t != null) dlog(t);
      l = const [];
    }
    if (mounted) setState(() => _recs = l);
  }

  Future<void> _set(String p, String name, bool on, {required bool recorded}) async {
    if (!on) {
      removeLayer(p);
      return;
    }
    final msg = await addLayer(p, name, recorded: recorded);
    if (msg != null && mounted) snackbar(context, msg);
  }

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context).textTheme;
    return ListenableBuilder(
      listenable: Listenable.merge([mapLayers, sessionRecFiles]),
      builder: (context, _) {
        final recs = _recs;
        final shown = mapLayers.value;
        // shown recordings the list below does not carry (older than its cap, renamed or deleted
        // since): each keeps a row, so one can be removed alone (R12-A4)
        final listed = {for (final f in (recs ?? const <RecFile>[]).take(sheetRecordingsMax)) f.path};
        final unlisted = [for (final l in shown) if (l.recorded && recs != null && !listed.contains(l.path)) l];
        final outside = [for (final l in shown) if (!l.recorded) l];
        Widget swatch(int c) => Container(width: 14, height: 14, decoration: BoxDecoration(color: layerColors[c % layerColors.length], shape: BoxShape.circle));
        MapLayer? layerOf(String p) => shown.where((l) => l.path == p).firstOrNull;
        return Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.stretch, children: [
          Padding(padding: const EdgeInsets.fromLTRB(16, 8, 16, 0), child: Text(tr("Recorded tracks"), style: t.titleSmall)),
          if (recs == null)
            Padding(padding: const EdgeInsets.fromLTRB(16, 4, 16, 4), child: Text(tr("Reading..."), style: t.bodySmall)) // no animation: a settling test ends
          else if (recs.isEmpty)
            Padding(
                padding: const EdgeInsets.fromLTRB(16, 4, 16, 4),
                child: Text(tr("No recordings yet. Switch recording on and choose its files in Settings > Recording."), style: t.bodySmall)),
          for (final f in (recs ?? const <RecFile>[]).take(sheetRecordingsMax))
            CheckboxListTile(
              key: ValueKey("layer ${f.name}"),
              value: layerShown(f.path),
              onChanged: (v) => _set(f.path, f.name, v == true, recorded: true),
              secondary: layerOf(f.path) == null ? null : swatch(layerOf(f.path)!.color),
              title: FittedBox(fit: BoxFit.scaleDown, alignment: Alignment.centerLeft, child: Text(f.name, softWrap: false)),
              subtitle: Text([
                recKindLabel(f.kind),
                localStamp(f.modified),
                if (sessionRecFiles.value.contains(f.name)) tr("recording now"),
                if (layerOf(f.path) != null) layerInfoText(layerOf(f.path)!),
              ].join(", ")),
            ),
          for (final l in unlisted)
            CheckboxListTile(
              key: ValueKey("layer ${l.path}"),
              value: true,
              onChanged: (_) => removeLayer(l.path),
              secondary: swatch(l.color),
              title: FittedBox(fit: BoxFit.scaleDown, alignment: Alignment.centerLeft, child: Text(l.name, softWrap: false)),
              subtitle: Text(layerInfoText(l)),
            ),
          if (recs != null && recs.length > sheetRecordingsMax)
            Padding(
                padding: const EdgeInsets.fromLTRB(16, 0, 16, 4),
                child: Text(tr("{n} older recordings: use Show on map on the Recorded files page.", {"n": recs.length - sheetRecordingsMax}), style: t.bodySmall)),
          Padding(padding: const EdgeInsets.fromLTRB(16, 8, 16, 0), child: Text(tr("Files from other apps"), style: t.titleSmall)),
          for (final l in outside)
            CheckboxListTile(
              key: ValueKey("layer ${l.path}"),
              value: true,
              onChanged: (_) => removeLayer(l.path),
              secondary: swatch(l.color),
              title: FittedBox(fit: BoxFit.scaleDown, alignment: Alignment.centerLeft, child: Text(l.name, softWrap: false)),
              subtitle: Text(layerInfoText(l)),
            ),
          Padding(
            padding: const EdgeInsets.fromLTRB(16, 4, 16, 0),
            child: Wrap(spacing: 8, runSpacing: 4, children: [
              OutlinedButton.icon(icon: const Icon(Icons.file_open_outlined), label: Text(tr("Open a file")), onPressed: () => openTrackFile(context)),
              if (shown.isNotEmpty)
                OutlinedButton.icon(
                    icon: const Icon(Icons.layers_clear_outlined), label: Text(tr("Remove all")), onPressed: () => mapLayers.value = const []),
            ]),
          ),
          Padding(
            padding: const EdgeInsets.fromLTRB(16, 4, 16, 0),
            child: Text(
                tr("GPX, KML, GeoJSON, NMEA or this app's CSV; up to {layers} layers, {points} points each (longer tracks are thinned evenly). Kept in memory only.",
                    {"layers": layersMax, "points": layerPointsMax}),
                style: t.bodySmall),
          ),
        ]);
      },
    );
  }
}

/// Opens the map with a track file another app opened us with or shared to us.
class TrackImportListener extends StatefulWidget {
  final Widget child;
  const TrackImportListener({super.key, required this.child});
  @override
  State<TrackImportListener> createState() => _TrackImportListenerState();
}

class _TrackImportListenerState extends State<TrackImportListener> {
  @override
  void initState() {
    super.initState();
    trackImport.addListener(_on);
  }

  @override
  void dispose() {
    trackImport.removeListener(_on);
    super.dispose();
  }

  void _on() {
    final t = trackImport.value;
    if (t == null) {
      return;
    }
    trackImport.value = null;
    WidgetsBinding.instance.addPostFrameCallback((_) async {
      if (!mounted) return;
      final open = openMap(context); // the layer appears on it once read
      await addPicked(context, t);
      await open;
    });
    WidgetsBinding.instance.ensureVisualUpdate(); // an idle screen draws no frame of its own
  }

  @override
  Widget build(BuildContext context) => widget.child;
}
