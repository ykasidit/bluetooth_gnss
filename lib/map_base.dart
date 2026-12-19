// The map's base layer (WP19), the shell around map_base_logic.dart and map_files.dart: the chosen
// source's tile layer and credit, the "Base map" part of the layer sheet, the dialog for the
// person's own tile address, and an offline file (MBTiles / PMTiles) the person picks, read in
// place through a file descriptor the activity keeps open. The trace gets kinds and counts only:
// never the address, the file's name or a tile (a tile is a position).
import 'dart:async';
import 'dart:io';
import 'dart:ui' as ui;

// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/foundation.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_map/flutter_map.dart';
import 'package:pref/pref.dart';
import 'package:url_launcher/url_launcher.dart';
import 'package:vector_map_tiles/vector_map_tiles.dart' as vmt;

import 'app_log.dart';
import 'channels.dart';
import 'l10n.dart';
import 'map_base_logic.dart';
import 'map_files.dart';
import 'map_screen.dart' show osmTiles, osmAttribution;
import 'utils_ui.dart';
import 'text_fit.dart';

/// The chosen base (map_base_logic.dart baseIds); read from the settings at the first map.
final ValueNotifier<String> mapBase = ValueNotifier(baseOsm);
final ValueNotifier<String> mapCustomUrl = ValueNotifier("");
final ValueNotifier<String> mapCustomCredit = ValueNotifier("");

/// The day of the recent satellite images (UTC), for this run only: the newest likely day at start.
final ValueNotifier<DateTime> mapSatDate = ValueNotifier(satLatest(DateTime.now().toUtc()));

/// The open offline file, or why it is not open.
class MapFileState {
  final MapFile? file;
  final String name;
  final String? error; // shown under the choice
  final bool opening;
  final int gen; // tiles of an earlier file are never reused
  const MapFileState(this.file, this.name, this.error, this.opening, this.gen);
}

final ValueNotifier<MapFileState> mapFileState = ValueNotifier(const MapFileState(null, "", null, false, 0));

bool _loaded = false;

/// Reads the stored choice once (the map page and the preview call it).
void mapBaseLoad(BasePrefService p) {
  if (_loaded) {
    return;
  }
  _loaded = true;
  mapBase.value = baseOf(p.get<Object>(prefMapBase));
  mapCustomUrl.value = (p.get<Object>(prefMapCustomUrl) ?? "").toString();
  mapCustomCredit.value = (p.get<Object>(prefMapCustomCredit) ?? "").toString();
  if (mapBase.value == baseFile) {
    final uri = (p.get<Object>(prefMapFileUri) ?? "").toString();
    if (uri.isNotEmpty) {
      unawaited(_openUri(uri, (p.get<Object>(prefMapFileName) ?? "").toString()));
    }
  }
}

/// The stored choice read again after a settings file or a device manager changed it (R12-A3):
/// the map shows the imported base at once, not at the next start. A file already open stays open.
void mapBaseReload(BasePrefService p) {
  final fs = mapFileState.value;
  if (!_loaded || baseOf(p.get<Object>(prefMapBase)) != baseFile || (fs.file == null && !fs.opening)) {
    _loaded = false;
    mapBaseLoad(p);
    return;
  }
  mapBase.value = baseFile;
  mapCustomUrl.value = (p.get<Object>(prefMapCustomUrl) ?? "").toString();
  mapCustomCredit.value = (p.get<Object>(prefMapCustomCredit) ?? "").toString();
}

/// The stored choice read again (a settings file was imported, R12-B4): same as [mapBaseReload].
void mapBaseApply(BasePrefService p) {
  mapBaseReload(p);
}

/// For the tests: forget what was read.
@visibleForTesting
void mapBaseReset() {
  _loaded = false;
  _ofmStyle = null;
  mapBase.value = baseOsm;
  mapCustomUrl.value = "";
  mapCustomCredit.value = "";
  _closeFile();
  mapFileState.value = MapFileState(null, "", null, false, mapFileState.value.gen + 1);
}

Future<void> setMapBase(BasePrefService p, String id) async {
  if (mapBase.value == id) {
    return;
  }
  if (id == baseOfm) {
    _ofmStyle = null; // chosen again: try the style again
  }
  mapBase.value = id;
  await p.set(prefMapBase, id); // the trace gets "setting: map_base = <id>" (logSettingChanges)
}

// ---- the offline file: a RandomAccessFile over the activity's descriptor, one read at a time

RandomAccessFile? _raf;
Future<void> _tail = Future.value();

void _closeFile() {
  final r = _raf;
  _raf = null;
  if (r != null) {
    unawaited(r.close().then((_) {}, onError: (Object _) {}));
  }
  unawaited(methodChannel.invokeMethod<void>("close_map_file").then((_) {}, onError: (Object _) {}));
}

/// Reads through [r]; RandomAccessFile takes one operation at a time, so reads queue.
ByteRead rafRead(RandomAccessFile r) => (o, l) {
      final c = Completer<Uint8List>();
      _tail = _tail.then((_) async {
        try {
          await r.setPosition(o);
          c.complete(await r.read(l));
        } catch (e) {
          c.completeError(MapFileError(MapFileRefusal.corrupt, "read: ${e.runtimeType}"));
        }
      });
      return c.future;
    };

String mapFileRefusalText(MapFileRefusal r) => switch (r) {
      MapFileRefusal.notMapFile => tr("Not an MBTiles or PMTiles file."),
      MapFileRefusal.vector => tr("This file holds vector tiles. Only files with image (raster) tiles can be shown."),
      MapFileRefusal.unsupported => tr("This file uses a layout or compression this app does not read."),
      MapFileRefusal.noIndex => tr("This MBTiles file has no tile index, so every tile would read the whole file. Add the index with the tool that made it."),
      MapFileRefusal.corrupt => tr("The file is damaged or incomplete."),
    };

Future<void> _openUri(String uri, String name) async {
  final gen = mapFileState.value.gen + 1;
  _closeFile();
  mapFileState.value = MapFileState(null, name, null, true, gen);
  Object? r;
  try {
    r = await methodChannel.invokeMethod<Object?>("open_map_file", {"uri": uri});
  } catch (e) {
    logError("map: offline file open failed: ${e.runtimeType}");
  }
  if (mapFileState.value.gen != gen) {
    return; // another file was chosen meanwhile
  }
  if (r is! Map || r["path"] is! String) {
    dlog("map: offline file could not be opened");
    mapFileState.value = MapFileState(null, name, tr("The file could not be opened. Choose it again."), false, gen);
    return;
  }
  await _openPath(r["path"] as String, r["size"] is int ? r["size"] as int : -1, name, gen);
}

/// Opens a file the activity gave a path for (a /proc/self/fd path on a phone, a plain file in tests).
Future<void> openMapFilePath(String path, String name) async {
  final gen = mapFileState.value.gen + 1;
  _closeFile();
  mapFileState.value = MapFileState(null, name, null, true, gen);
  await _openPath(path, -1, name, gen);
}

Future<void> _openPath(String path, int size, String name, int gen) async {
  try {
    final raf = await File(path).open();
    final len = size >= 0 ? size : await raf.length();
    final f = await openMapFile(rafRead(raf), len);
    if (mapFileState.value.gen != gen) {
      await raf.close();
      return;
    }
    _raf = raf;
    final i = f.info;
    dlog("map: offline ${i.kind} file opened (${i.format.isEmpty ? "format unknown" : i.format}, zoom ${i.minZoom}-${i.maxZoom})");
    mapFileState.value = MapFileState(f, name, null, false, gen);
  } on MapFileError catch (e) {
    dlog("map: offline file refused (${e.why.name})"); // never the name or the path
    if (mapFileState.value.gen == gen) {
      mapFileState.value = MapFileState(null, name, mapFileRefusalText(e.why), false, gen);
    }
  } catch (e) {
    dlog("map: offline file not read (${e.runtimeType})");
    if (mapFileState.value.gen == gen) {
      mapFileState.value = MapFileState(null, name, mapFileRefusalText(MapFileRefusal.corrupt), false, gen);
    }
  }
}

/// The person picks a file: the activity keeps its permission and descriptor; stored as the base.
Future<void> pickMapFile(BuildContext context, BasePrefService p) async {
  Object? r;
  try {
    r = await methodChannel.invokeMethod<Object?>("pick_map_file");
  } catch (e) {
    logError("map: pick failed: ${e.runtimeType}");
  }
  if (r is! Map || r["uri"] is! String) {
    return; // nothing chosen
  }
  final uri = r["uri"] as String, name = r["name"] is String ? r["name"] as String : "";
  await p.set(prefMapFileUri, uri);
  await p.set(prefMapFileName, name);
  await setMapBase(p, baseFile);
  await _openUri(uri, name);
  if (context.mounted && mapFileState.value.error != null) {
    snackbar(context, mapFileState.value.error!);
  }
}

// ---- tiles

/// 1x1 transparent PNG: a tile the file does not have.
final Uint8List _clearPng = Uint8List.fromList(const [
  0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00, 0x00, 0x00, 0x0d, 0x49, 0x48, 0x44, 0x52, 0x00, 0x00, 0x00, 0x01,
  0x00, 0x00, 0x00, 0x01, 0x08, 0x06, 0x00, 0x00, 0x00, 0x1f, 0x15, 0xc4, 0x89, 0x00, 0x00, 0x00, 0x0d, 0x49, 0x44, 0x41,
  0x54, 0x78, 0x9c, 0x63, 0x60, 0x60, 0x60, 0x60, 0x00, 0x00, 0x00, 0x05, 0x00, 0x01, 0xa5, 0xf6, 0x45, 0x40, 0x00, 0x00,
  0x00, 0x00, 0x49, 0x45, 0x4e, 0x44, 0xae, 0x42, 0x60, 0x82,
]);

// flutter_map asks a TileProvider subclass for each tile's image (the framework's seam)
class MapFileTileProvider extends TileProvider {
  final MapFile file;
  final int gen;
  MapFileTileProvider(this.file, this.gen);
  @override
  ImageProvider getImage(TileCoordinates coordinates, TileLayer options) =>
      FileTileImage(file, gen, coordinates.z, coordinates.x, coordinates.y);
}

class FileTileImage extends ImageProvider<FileTileImage> {
  final MapFile file;
  final int gen, z, x, y;
  const FileTileImage(this.file, this.gen, this.z, this.x, this.y);

  @override
  Future<FileTileImage> obtainKey(ImageConfiguration configuration) => SynchronousFuture(this);

  @override
  ImageStreamCompleter loadImage(FileTileImage key, ImageDecoderCallback decode) =>
      MultiFrameImageStreamCompleter(codec: _load(decode), scale: 1);

  Future<ui.Codec> _load(ImageDecoderCallback decode) async {
    Uint8List? b;
    try {
      b = await file.tile(z, x, y);
    } on MapFileError catch (e) {
      final t = errorLogText("map: offline tile not read (${e.why.name})"); // counted, never the tile
      if (t != null) dlog(t);
    }
    return decode(await ui.ImmutableBuffer.fromUint8List(b ?? _clearPng));
  }

  @override
  bool operator ==(Object other) => other is FileTileImage && other.gen == gen && other.z == z && other.x == x && other.y == y;

  @override
  int get hashCode => Object.hash(gen, z, x, y);
}

// OpenFreeMap's style, read once per choice; a failure shows the street map until it is chosen again
Future<vmt.Style>? _ofmStyle;

Future<vmt.Style> _readOfmStyle() => vmt.StyleReader(uri: ofmStyleUrl, httpHeaders: {"User-Agent": "com.clearevo.bluetooth_gnss"}).read().catchError((Object e) {
      dlog("map: OpenFreeMap style not read (${e.runtimeType})"); // never the address
      throw e;
    });

/// The beta vector map, with the street map under it while the style loads or if it cannot.
Widget ofmTiles() => FutureBuilder<vmt.Style>(
      future: _ofmStyle ??= _readOfmStyle(),
      builder: (context, snap) {
        final st = snap.data;
        if (st == null) {
          return osmTiles();
        }
        return vmt.VectorTileLayer(
          key: const ValueKey("ofm"),
          theme: st.theme,
          sprites: st.sprites,
          tileProviders: st.providers,
          layerMode: vmt.VectorTileLayerMode.raster, // tiles drawn once off the UI thread: smooth panning on weak tablets
        );
      },
    );

/// The base tile layer for the chosen source.
Widget baseTiles() => ListenableBuilder(
      listenable: Listenable.merge([mapBase, mapCustomUrl, mapFileState, mapSatDate]),
      builder: (context, _) {
        switch (mapBase.value) {
          case baseOfm:
            return ofmTiles();
          case baseTopo:
            return TileLayer(urlTemplate: topoUrl, maxNativeZoom: topoMaxZoom, userAgentPackageName: 'com.clearevo.bluetooth_gnss');
          case baseSat:
            // one day of both sensors over the street map: no pass or cloud-free gap shows the streets
            final d = mapSatDate.value;
            return Stack(key: ValueKey("sat $d"), children: [
              osmTiles(),
              for (final sensor in const ["L30", "S30"])
                TileLayer(urlTemplate: satUrl(sensor, d), maxNativeZoom: satMaxZoom, userAgentPackageName: 'com.clearevo.bluetooth_gnss'),
            ]);
          case baseUsgs:
            return TileLayer(
              urlTemplate: usgsImageryUrl,
              maxNativeZoom: usgsMaxZoom,
              userAgentPackageName: 'com.clearevo.bluetooth_gnss',
            );
          case baseCustom:
            final t = customTemplate(mapCustomUrl.value);
            if (t == null) {
              return osmTiles(); // not set up yet: the street map, and the sheet says why
            }
            return TileLayer(urlTemplate: t.$1, tms: t.$2, userAgentPackageName: 'com.clearevo.bluetooth_gnss');
          case baseFile:
            final s = mapFileState.value;
            final f = s.file;
            if (f == null) {
              return const SizedBox.shrink(); // offline: no network tiles in its place
            }
            return TileLayer(
              key: ValueKey("file ${s.gen}"),
              tileProvider: MapFileTileProvider(f, s.gen),
              maxNativeZoom: f.info.maxZoom,
            );
          default:
            return osmTiles();
        }
      },
    );

/// The chosen source's credit (OpenStreetMap's own layer for OpenStreetMap).
Widget baseAttribution() => ListenableBuilder(
      listenable: Listenable.merge([mapBase, mapCustomUrl, mapCustomCredit, mapFileState]),
      builder: (context, _) {
        final id = mapBase.value;
        if (id == baseOsm || (id == baseCustom && customTemplate(mapCustomUrl.value) == null)) {
          return osmAttribution();
        }
        return SimpleAttributionLayer.singleLink(
          text: baseCredit(id, customCredit: mapCustomCredit.value, fileCredit: mapFileState.value.file?.info.attribution ?? ""),
          onTap: switch (id) {
            baseUsgs => () => launchUrl(Uri.parse(usgsTermsUrl), mode: LaunchMode.externalApplication),
            baseTopo => () => launchUrl(Uri.parse("https://opentopomap.org/about"), mode: LaunchMode.externalApplication),
            baseOfm => () => launchUrl(Uri.parse("https://openfreemap.org/"), mode: LaunchMode.externalApplication),
            baseSat => () => launchUrl(Uri.parse(gibsDocsUrl), mode: LaunchMode.externalApplication),
            _ => null,
          },
        );
      },
    );

/// The "Base map" part of the layer sheet.
class BaseMapSection extends StatelessWidget {
  const BaseMapSection({super.key});

  @override
  Widget build(BuildContext context) {
    final p = PrefService.of(context, listen: false);
    final t = Theme.of(context).textTheme;
    return ListenableBuilder(
      listenable: Listenable.merge([mapBase, mapCustomUrl, mapFileState, mapSatDate]),
      builder: (context, _) {
        final cur = mapBase.value;
        final fs = mapFileState.value;
        Widget? extra(String id) {
          if (id == baseSat) {
            final latest = satLatest(DateTime.now().toUtc());
            final d = mapSatDate.value;
            final shown = "${d.year}-${d.month.toString().padLeft(2, '0')}-${d.day.toString().padLeft(2, '0')}";
            return Wrap(crossAxisAlignment: WrapCrossAlignment.center, children: [
              IconButton(
                key: const ValueKey("map_sat_prev"),
                tooltip: tr("Day before"),
                icon: const Icon(Icons.chevron_left),
                onPressed: () => mapSatDate.value = satStep(d, -1, latest),
              ),
              Text(tr("Images of {date} (UTC)", {"date": shown}), style: t.bodyMedium),
              IconButton(
                key: const ValueKey("map_sat_next"),
                tooltip: tr("Day after"),
                icon: const Icon(Icons.chevron_right),
                onPressed: d.isBefore(latest) ? () => mapSatDate.value = satStep(d, 1, latest) : null,
              ),
              if (d.isBefore(latest))
                TextButton(key: const ValueKey("map_sat_latest"), onPressed: () => mapSatDate.value = latest, child: Text(tr("Newest"))),
            ]);
          }
          if (id == baseCustom) {
            final set = customTemplate(mapCustomUrl.value) != null;
            return Wrap(spacing: 8, crossAxisAlignment: WrapCrossAlignment.center, children: [
              if (!set && cur == baseCustom) Text(tr("Not set up: the street map is shown."), style: t.bodySmall),
              OutlinedButton(
                key: const ValueKey("map_custom_edit"),
                onPressed: () => editCustomSource(context, p),
                child: Text(set ? tr("Change the address") : tr("Enter the address")),
              ),
            ]);
          }
          if (id == baseFile) {
            final f = fs.file;
            return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
              if (fs.opening) Text(tr("Opening..."), style: t.bodySmall),
              if (f != null)
                Text(
                    tr("{name}: {kind}, zoom {min} to {max}", {
                      "name": fs.name.isEmpty ? tr("A file you chose") : fs.name,
                      "kind": f.info.kind,
                      "min": f.info.minZoom,
                      "max": f.info.maxZoom,
                    }),
                    style: t.bodySmall),
              if (fs.error != null) Text(fs.error!, style: t.bodySmall?.copyWith(color: Theme.of(context).colorScheme.error)),
              OutlinedButton.icon(
                key: const ValueKey("map_file_pick"),
                icon: const Icon(Icons.folder_open_outlined),
                label: Text(f == null ? tr("Choose a map file") : tr("Choose another file")),
                onPressed: () => pickMapFile(context, p),
              ),
            ]);
          }
          return null;
        }

        return Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.stretch, children: [
          Padding(padding: const EdgeInsets.fromLTRB(16, 8, 16, 0), child: Text(tr("Base map"), style: t.titleSmall)),
          for (final id in baseIds) ...[
            RadioListTile<String>(
              key: ValueKey("map_base_$id"),
              value: id,
              // ignore: deprecated_member_use -- RadioGroup is material_ui-only; this app still uses package:flutter/material
              groupValue: cur,
              // ignore: deprecated_member_use -- as above
              onChanged: (v) => v == null ? null : unawaited(setMapBase(p, v)),
              title: PhraseText(shownPhrases(baseLabel(id))),
              subtitle: Text(baseNote(id)),
            ),
            if (cur == id && extra(id) != null)
              Padding(padding: const EdgeInsets.fromLTRB(72, 0, 16, 8), child: extra(id)),
          ],
        ]);
      },
    );
  }
}

/// The person's own tile address and credit; stored only when the address is accepted.
Future<void> editCustomSource(BuildContext context, BasePrefService p) async {
  final url = TextEditingController(text: mapCustomUrl.value);
  final credit = TextEditingController(text: mapCustomCredit.value);
  final ok = await showDialog<bool>(
    context: context,
    builder: (context) {
      String? err;
      return StatefulBuilder(builder: (context, set) {
        return AlertDialog(
          title: Text(tr("My own tile source")),
          scrollable: true,
          content: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.start, children: [
            Text(tr("Use only a source whose terms allow you to use it in this way. The address may hold your own key: it stays on this phone and is never written to the log or put in an exported settings file unless you include private settings.")),
            const SizedBox(height: 8),
            Text(tr("Have a key? Fill in an address, then replace YOUR_KEY (or YOUR_TOKEN, YOUR_INSTANCE_ID) with yours:"), style: Theme.of(context).textTheme.bodySmall),
            Wrap(spacing: 6, children: [
              for (final (name, u, c) in keyPresets)
                ActionChip(
                  key: ValueKey("map_preset_$name"),
                  label: Text(name),
                  onPressed: () => set(() {
                    url.text = u;
                    credit.text = c;
                    err = null;
                  }),
                ),
            ]),
            const SizedBox(height: 8),
            TextField(
              key: const ValueKey("map_custom_url"),
              controller: url,
              keyboardType: TextInputType.url,
              decoration: InputDecoration(labelText: tr("Tile address"), hintText: customUrlExample, errorText: err, errorMaxLines: 3),
            ),
            // the sentence above its field: as the field's label it was one line, cut (R13-A5)
            const SizedBox(height: 16),
            Text(tr("Credit shown on the map (the source's required attribution)"), style: Theme.of(context).textTheme.bodySmall),
            TextField(key: const ValueKey("map_custom_credit"), controller: credit),
          ]),
          actions: [
            TextButton(onPressed: () => Navigator.pop(context, false), child: Text(tr("Cancel"))),
            TextButton(
              onPressed: () {
                final e = hasKeyPlaceholder(url.text) ? tr("Replace YOUR_KEY (or YOUR_TOKEN, YOUR_INSTANCE_ID) with your own key.") : customUrlError(url.text);
                if (e != null) {
                  set(() => err = e);
                  return;
                }
                Navigator.pop(context, true);
              },
              child: Text(tr("Use it")),
            ),
          ],
        );
      });
    },
  );
  if (ok != true) {
    return;
  }
  mapCustomUrl.value = url.text.trim();
  mapCustomCredit.value = credit.text.trim();
  await p.set(prefMapCustomUrl, mapCustomUrl.value);
  await p.set(prefMapCustomCredit, mapCustomCredit.value);
  await setMapBase(p, baseCustom);
  dlog("map: own tile source set"); // never the address
}
