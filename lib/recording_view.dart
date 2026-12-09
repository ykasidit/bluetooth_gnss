// Track recording (WP5) on screen: the recording line of the main screen (state, sizes, Record /
// Pause / Resume / Stop), the Recording settings, and the Recorded files page (list with size and
// date, share as CSV / GPX 1.1 / GPX 1.0 / KML, delete, multi-select). File names and the folder
// are shown here only: the trace gets counts and kinds, never a name or a position.
import 'dart:async';
import 'dart:io';

// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:path/path.dart' as path;
import 'package:pref/pref.dart';
import 'package:share_plus/share_plus.dart';

import 'app_log.dart';
import 'channels.dart';
import 'coord_format.dart' show lenUnitOf;
import 'rinex_export.dart';
import 'connect.dart';
import 'log_share.dart';
import 'main.dart';
import 'recording_logic.dart';
import 'track_export.dart';
import 'utils_ui.dart';
import 'l10n.dart';
import 'text_fit.dart';
import 'fix_badge.dart';
import 'connection_reach.dart' show PrefListen;
import 'map_layers.dart';
import 'map_screen.dart' show openMap;
import 'track_layers.dart' show layersMax;

const _recKeys = [
  "logfile_location", "logfile_location_n_bytes", "logfile_rx", "logfile_rx_n_bytes", "logfile_paused",
  "logfile_files", "logfile_files_n_bytes", // every open file (WP12)
  "rec_gated", "rec_gate_why", // positions the gate held back (WP18)
];

Map<String, ValueNotifier<dynamic>> _recNotifiers() {
  for (final k in _recKeys) {
    paramMapSubscribe(k);
  }
  // held here: connect() resets paramMap values while a page lives
  return {for (final k in _recKeys) k: paramMap[k]!};
}

Future<void> setRecording(BuildContext context, bool on) async {
  final types = recTypes(prefService);
  if (on && !recAnyType(types)) {
    snackbar(context, recNothingText()); // recording on would write no file
    return;
  }
  await prefService.set('log_bt_rx', on);
  bool ok = false;
  try {
    ok = await methodChannel.invokeMethod<Object?>("rx_log_set", {"on": on, "types": types}) == true;
  } catch (e) {
    logError("recording: switching ${on ? "on" : "off"} failed: ${e.runtimeType}");
  }
  if (!on) {
    for (final k in _recKeys) {
      paramMap[k]?.value = null; // the next fix says the same
    }
    linkedRecording.value = RecState.off;
  }
  if (on && !ok && context.mounted) {
    snackbar(context, tr("Could not start recording. See the Log page."));
  }
}

Future<void> pauseRecording(bool on) async {
  try {
    if (await methodChannel.invokeMethod<Object?>("rec_pause", {"on": on}) == true) {
      paramMap["logfile_paused"]?.value = on;
      if (linkedRecording.value != RecState.off) {
        linkedRecording.value = on ? RecState.paused : RecState.on;
      }
    }
  } catch (e) {
    logError("recording: pause failed: ${e.runtimeType}");
  }
}

Future<void> openRecordedFiles(BuildContext context) => Navigator.of(context).push(MaterialPageRoute<void>(
    builder: (_) => const RecordedFilesScreen(), settings: const RouteSettings(name: "RecordedFilesPage")));

/// The main screen's recording line: what is being written, and the buttons to change it.
class RecordingCard extends StatelessWidget {
  const RecordingCard({super.key});
  @override
  Widget build(BuildContext context) {
    final ns = _recNotifiers();
    return ListenableBuilder(
      listenable: Listenable.merge([...ns.values, linkedRecording]),
      builder: (context, _) {
        final s = cardRecState(ns["logfile_location"]!.value, ns["logfile_paused"]!.value, linkedRecording.value, ns["logfile_files"]!.value);
        final open = recOpenFiles(ns["logfile_files"]!.value, ns["logfile_files_n_bytes"]!.value);
        final t = Theme.of(context).textTheme;
        final cs = Theme.of(context).colorScheme;
        const size = Size(120, 44);
        return Card(
          child: Padding(
            padding: const EdgeInsets.fromLTRB(12, 10, 12, 10),
            child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
              Row(children: [
                Icon(
                    switch (s) {
                      RecState.on => Icons.fiber_manual_record,
                      RecState.paused => Icons.pause_circle_outline,
                      RecState.off => Icons.radio_button_unchecked,
                    },
                    color: s == RecState.on ? cs.error : cs.outline),
                const SizedBox(width: 8),
                Expanded(child: Text(recTitle(s), style: t.titleMedium)),
              ]),
              const SizedBox(height: 4),
              Text(recDetail(s, ns["logfile_location_n_bytes"]!.value, ns["logfile_rx_n_bytes"]!.value, open), style: t.bodyMedium),
              if (s != RecState.off && recGateText(ns["rec_gated"]!.value, ns["rec_gate_why"]!.value) != null)
                Text(recGateText(ns["rec_gated"]!.value, ns["rec_gate_why"]!.value)!, style: t.bodySmall),
              const SizedBox(height: 8),
              Wrap(spacing: 8, runSpacing: 8, children: [
                if (s == RecState.off)
                  FilledButton.tonalIcon(
                      style: FilledButton.styleFrom(minimumSize: size),
                      icon: const Icon(Icons.fiber_manual_record),
                      label: Text(tr("Record")),
                      onPressed: () => setRecording(context, true)),
                if (s != RecState.off)
                  OutlinedButton.icon(
                      style: OutlinedButton.styleFrom(minimumSize: size),
                      icon: Icon(s == RecState.on ? Icons.pause : Icons.play_arrow),
                      label: Text(s == RecState.on ? tr("Pause") : tr("Resume")),
                      onPressed: () => pauseRecording(s == RecState.on)),
                if (s != RecState.off)
                  OutlinedButton.icon(
                      style: OutlinedButton.styleFrom(minimumSize: size),
                      icon: const Icon(Icons.stop),
                      label: Text(tr("Stop")),
                      onPressed: () => setRecording(context, false)),
                TextButton.icon(
                    style: TextButton.styleFrom(minimumSize: size),
                    icon: const Icon(Icons.folder_open),
                    label: Text(tr("Recorded files")),
                    onPressed: () => openRecordedFiles(context)),
              ]),
            ]),
          ),
        );
      },
    );
  }
}

/// Settings > Recording.
class RecordingSettings extends StatelessWidget {
  const RecordingSettings({super.key});
  @override
  Widget build(BuildContext context) {
    return Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.stretch, children: [
      PrefCheckbox(
        title: Text(tr("Save a log of positions and receiver data")),
        subtitle: Text(tr("Saving to {log_dir}. Also switched on and off on the main screen.", {"log_dir": display_dir(log_dir)})),
        pref: 'log_bt_rx',
      ),
      const RecFileTypes(),
      PrefDropdown<int>(
        title: Text(tr("Position every")),
        pref: 'rec_interval_s',
        items: [for (final s in recIntervals) DropdownMenuItem(value: s, child: Text(intervalLabel(s)))],
      ),
      PrefDropdown<int>(
        title: Text(tr("Only when moving faster than")),
        pref: 'rec_min_speed_kmh',
        items: [for (final k in recMinSpeeds) DropdownMenuItem(value: k, child: Text(minSpeedLabel(k)))],
      ),
      PrefDropdown<int>(
        title: Text(tr("Largest file")),
        pref: 'rec_max_file_mb',
        items: [for (final m in recMaxFileMbs) DropdownMenuItem(value: m, child: Text(maxFileLabel(m)))],
      ),
      PrefDropdown<int>(
        title: Text(tr("Space for recordings")),
        pref: 'rec_space_mb',
        items: [for (final m in recSpaceMbs) DropdownMenuItem(value: m, child: FittedBox(fit: BoxFit.scaleDown, alignment: Alignment.centerLeft, child: Text(spaceLabel(m), maxLines: 1)))],
      ),
      const RecGateSettings(),
      ListTile(
        dense: true,
        title: Text(tr("These apply from the next connection or the next Record. The receiver data and NMEA files are not filtered by the position interval, speed or quality.")),
      ),
      PrefSwitch(title: Text(tr("GPX: include speed and course")), pref: 'track_speed'),
      PrefSwitch(title: Text(tr("GPX: include satellites, DOP and accuracy")), pref: 'track_accuracy'),
      ListTile(
        leading: const Icon(Icons.folder_open),
        title: Text(tr("Recorded files")),
        subtitle: Text(tr("Share, show on the map, or delete")),
        onTap: () => openRecordedFiles(context),
      ),
    ]);
  }
}

/// Shown when recording is switched on with every file type off.
String recNothingText() => tr("Every file type is off in Settings > Recording: nothing would be saved. Switch on at least one.");

/// The file types a recording writes, one checkbox each, under the recording switch (WP12).
class RecFileTypes extends StatelessWidget {
  const RecFileTypes({super.key});

  static String label(String k) => switch (k) {
        "rec_csv" => tr("Location CSV"),
        "rec_raw" => tr("Raw receiver data"),
        "rec_gpx" => "GPX 1.1",
        "rec_geojson" => "GeoJSON",
        "rec_kml" => "KML 2.2",
        _ => tr("NMEA sentences"),
      };

  static String sub(String k) => switch (k) {
        "rec_csv" => tr("Every position with its accuracy; can be shared as GPX or KML later"),
        "rec_raw" => tr("Every byte from the receiver, as received"),
        "rec_gpx" => tr("Opens in most map and GIS apps, also while it is being written"),
        "rec_geojson" => tr("For QGIS and web maps; one line per segment"),
        "rec_kml" => tr("For Google Earth"),
        _ => tr("The receiver's own checksum-valid sentences, for replay and NMEA tools"),
      };

  @override
  Widget build(BuildContext context) => PrefListen(
        keys: ['log_bt_rx', ...recFileTypes.keys],
        builder: (context, p) {
          final types = recTypes(p);
          final on = p.get<Object>('log_bt_rx') == true;
          final cs = Theme.of(context).colorScheme;
          return Padding(
            padding: const EdgeInsets.only(left: 24), // under the recording switch
            child: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.stretch, children: [
              Padding(
                padding: const EdgeInsets.fromLTRB(16, 4, 16, 0),
                child: Text(tr("Files a recording writes"), style: Theme.of(context).textTheme.titleSmall),
              ),
              for (final k in recFileTypes.keys)
                PrefCheckbox(title: Text(label(k)), subtitle: Text(sub(k)), pref: k),
              if (!recAnyType(types))
                ListTile(
                  leading: Icon(Icons.warning_amber, color: cs.error),
                  title: Text(on ? recNothingText() : tr("Every file type is off: recording would save nothing.")),
                )
              else if (recNoShareable(types))
                ListTile(
                  leading: const Icon(Icons.info_outline),
                  title: Text(tr("To share a recording as GPX or KML, switch on Location CSV, GPX or KML.")),
                ),
            ]),
          );
        },
      );
}

class RecordedFilesScreen extends StatefulWidget {
  const RecordedFilesScreen({super.key});
  @override
  State<RecordedFilesScreen> createState() => _RecordedFilesState();
}

class _RecordedFilesState extends State<RecordedFilesScreen> {
  List<RecFile>? _files;
  final Set<String> _sel = {};
  int _free = -1;
  bool _loading = false;
  late final Map<String, ValueNotifier<dynamic>> _ns = _recNotifiers();

  @override
  void initState() {
    super.initState();
    unawaited(_load());
  }

  Set<String> get _open => {
        for (final k in const ["logfile_location", "logfile_rx"])
          if (_ns[k]!.value is String && (_ns[k]!.value as String).isNotEmpty) _ns[k]!.value as String,
        for (final (n, _) in recOpenFiles(_ns["logfile_files"]!.value, const [])) n,
        ...sessionRecFiles.value, // the session's own word: no position event while the link is down
      };

  Future<void> _load() async {
    if (_loading) {
      return;
    }
    _loading = true;
    try {
      final entries = <(String, String, int, DateTime)>[];
      final dir = Directory(log_dir);
      if (log_dir.isNotEmpty && await dir.exists()) {
        await for (final e in dir.list(followLinks: false)) {
          if (e is! File) {
            continue;
          }
          try {
            final st = await e.stat();
            entries.add((path.basename(e.path), e.path, st.size, st.modified));
          } catch (_) {
            // deleted meanwhile (the space cap)
          }
        }
      }
      final free = await usableBytes(log_dir);
      if (!mounted) {
        return;
      }
      setState(() {
        _files = recordedFiles(entries);
        _free = free;
        _sel.removeWhere((n) => !_files!.any((f) => f.name == n));
      });
    } catch (e) {
      final t = errorLogText("recorded files: could not list the folder: ${shareFailText(e)}");
      if (t != null) dlog(t);
      if (mounted) {
        setState(() => _files = const []);
      }
    } finally {
      _loading = false;
    }
  }

  void _toggle(String name) => setState(() => _sel.contains(name) ? _sel.remove(name) : _sel.add(name));

  List<RecFile> get _selected => [for (final f in _files ?? const <RecFile>[]) if (_sel.contains(f.name)) f];

  Future<TrackFormat?> _askFormat(int n) => showModalBottomSheet<TrackFormat>(
        context: context,
        isScrollControlled: true,
        builder: (c) => SafeArea(
          child: SingleChildScrollView(
            child: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.stretch, children: [
              Padding(
                padding: const EdgeInsets.fromLTRB(16, 16, 16, 4),
                child: Text(n == 1 ? tr("Share the positions as") : tr("Share {n} position files as one file", {"n": n}), style: Theme.of(c).textTheme.titleMedium),
              ),
              PrefSwitch(title: Text(tr("GPX: include speed and course")), pref: 'track_speed'),
              PrefSwitch(title: Text(tr("GPX: include satellites, DOP and accuracy")), pref: 'track_accuracy'),
              for (final f in TrackFormat.values)
                ListTile(
                  title: Text(tr(trackFormatLabel(f))),
                  subtitle: Text(switch (f) {
                    TrackFormat.gpx11 => tr("Most map and GIS apps; speed and course as Garmin's track point extension"),
                    TrackFormat.gpx10 => tr("Older apps; speed and course in each point"),
                    TrackFormat.kml => tr("Google Earth; the path only (no time, speed or accuracy per point)"),
                    TrackFormat.csv => tr("The recorded file unchanged, one file each"),
                  }),
                  onTap: () => Navigator.of(c).pop(f),
                ),
            ]),
          ),
        ),
      );

  Future<void> _share(List<RecFile> fs) async {
    if (fs.isEmpty) {
      return;
    }
    final csvs = [for (final f in fs) if (f.kind == RecKind.positions) f];
    final raw = [for (final f in fs) if (f.kind != RecKind.positions) f]; // shared as they are
    var format = TrackFormat.csv;
    if (csvs.isNotEmpty) {
      final f = await _askFormat(csvs.length);
      if (f == null || !mounted) {
        return;
      }
      format = f;
    }
    var stage = "export";
    var dialogUp = false;
    void Function()? cancel;
    try {
      final files = <XFile>[];
      String? result;
      if (format == TrackFormat.csv) {
        files.addAll([for (final f in fs) XFile(f.path, mimeType: recKindMime(f.kind), name: f.name)]);
      } else {
        final total = csvs.fold<int>(0, (a, f) => a + f.bytes);
        stage = "space";
        final free = await usableBytes(log_dir);
        if (free >= 0 && free < 3 * total + 1000000) {
          if (mounted) snackbar(context, tr("Not enough free space to make the file (about {total} needed).", {"total": sizeText(3 * total)}));
          return;
        }
        stage = "export";
        final dir = await freshShareDir(log_dir);
        final name = exportName([for (final f in csvs) f.name], format);
        final dst = path.join(dir.path, name);
        final progress = ValueNotifier<int>(0);
        final opts = TrackOptions(speed: prefService.get('track_speed') as bool? ?? true, accuracy: prefService.get('track_accuracy') as bool? ?? true);
        final job = exportInIsolate([for (final f in csvs) f.path], dst, format, opts, name, onProgress: (d) => progress.value = d);
        cancel = job.cancel;
        if (!mounted) {
          job.cancel();
        } else {
          dialogUp = true;
          unawaited(showDialog<void>(
              context: context,
              barrierDismissible: false,
              builder: (c) => PopScope(
                    canPop: false,
                    onPopInvokedWithResult: (didPop, _) {
                      if (!didPop) job.cancel();
                    },
                    child: AlertDialog(
                      title: Text(tr("Making the {format} file", {"format": tr(trackFormatLabel(format))})),
                      content: ValueListenableBuilder<int>(
                          valueListenable: progress,
                          builder: (c, d, _) => Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.start, children: [
                                Text(tr("{d} of {total} read", {"d": sizeText(d), "total": sizeText(total)})),
                                const SizedBox(height: 12),
                                LinearProgressIndicator(value: total > 0 ? (d / total).clamp(0.0, 1.0) : null),
                              ])),
                      actions: [TextButton(onPressed: job.cancel, child: Text(tr("Cancel")))],
                    ),
                  )).whenComplete(() => dialogUp = false));
        }
        final TrackStats st;
        try {
          st = await job.done;
        } finally {
          cancel = null;
          if (dialogUp && mounted) {
            Navigator.of(context, rootNavigator: true).pop();
          }
        }
        result = exportResultText(st.points, st.segments, st.skipped);
        dlog("recorded files: made a ${trackFormatLabel(format)} file from ${csvs.length} recordings: ${st.points} points, ${st.segments} segments, ${st.skipped} damaged rows skipped");
        files.add(XFile(dst, mimeType: trackFormatMime(format), name: name));
        files.addAll([for (final f in raw) XFile(f.path, mimeType: recKindMime(f.kind), name: f.name)]);
      }
      if (!mounted) {
        return;
      }
      stage = "share";
      final sent = await Share.shareXFiles(files, subject: tr("Bluetooth GNSS recording"));
      if (result != null && mounted) {
        snackbar(context, shareOutcomeText(sent.status == ShareResultStatus.dismissed, result));
      }
    } on TrackExportCancelled {
      dlog("recorded files: making the file cancelled");
    } catch (e) {
      final t = errorLogText("recorded files: could not share at $stage: ${shareFailText(e)}");
      if (t != null) dlog(t);
      if (mounted) snackbar(context, tr("Could not share. See the Log page."));
    } finally {
      cancel?.call();
      await clearShareDir(log_dir);
    }
  }

  Future<void> _delete(List<RecFile> fs) async {
    final open = _open;
    final del = [for (final f in fs) if (!open.contains(f.name)) f];
    if (del.isEmpty) {
      snackbar(context, tr("A file being recorded cannot be deleted. Stop recording first."));
      return;
    }
    final total = del.fold<int>(0, (a, f) => a + f.bytes);
    final ok = await showDialog<bool>(
        context: context,
        builder: (c) => AlertDialog(
              title: Text(del.length == 1 ? tr("Delete this file?") : tr("Delete {del} files?", {"del": del.length})),
              scrollable: true, // a small landscape screen with large text: the whole text stays reachable
              content: Text(tr("{total}. This cannot be undone.{kept}", {"total": sizeText(total), "kept": del.length < fs.length ? tr(" The file being recorded is kept.") : ""})),
              actions: [
                TextButton(onPressed: () => Navigator.of(c).pop(false), child: Text(tr("Cancel"))),
                TextButton(onPressed: () => Navigator.of(c).pop(true), child: Text(tr("Delete"))),
              ],
            ));
    if (ok != true) {
      return;
    }
    var n = 0;
    for (final f in del) {
      try {
        await File(f.path).delete();
        n++;
      } catch (e) {
        final t = errorLogText("recorded files: could not delete a file: ${shareFailText(e)}");
        if (t != null) dlog(t);
      }
    }
    dlog("recorded files: deleted $n of ${del.length} files");
    _sel.clear();
    await _load();
  }

  Future<void> _act(String a, RecFile f) => switch (a) {
        "map" => _showOnMap([f]),
        "share" => _share([f]),
        "rinex" => _rinex(f),
        "rename" => _rename(f),
        _ => _delete([f]),
      };

  /// Renames every file of [f]'s recording (same folder; the stamp stays first, so the order
  /// and the space cap's "oldest first" do not change).
  Future<void> _rename(RecFile f) async {
    final names = <String>{};
    try {
      await for (final e in Directory(log_dir).list(followLinks: false)) {
        names.add(path.basename(e.path));
      }
    } catch (e) {
      final t = errorLogText("recorded files: could not list the folder: ${shareFailText(e)}");
      if (t != null) dlog(t);
      if (mounted) snackbar(context, tr("Could not rename. See the Log page."));
      return;
    }
    if (!mounted) {
      return;
    }
    final open = _open;
    final label = await showDialog<String>(
        context: context, builder: (_) => RecRenameDialog(initial: recLabel(f.name), check: (l) => recRenamePlan(f.name, l, names, open).problem));
    if (label == null || !mounted) {
      return;
    }
    final plan = recRenamePlan(f.name, label, names, _open);
    if (plan.problem != null) {
      snackbar(context, plan.problem!);
      return;
    }
    var n = 0;
    for (final (from, to) in plan.moves) {
      try {
        if (await File(path.join(log_dir, to)).exists()) {
          throw const FileSystemException("taken");
        }
        await File(path.join(log_dir, from)).rename(path.join(log_dir, to));
        n++;
      } catch (e) {
        final t = errorLogText("recorded files: could not rename a file: ${shareFailText(e)}");
        if (t != null) dlog(t);
        if (mounted) snackbar(context, tr("Could not rename. See the Log page."));
        break;
      }
    }
    dlog("recorded files: renamed $n of ${plan.moves.length} files of a recording");
    _sel.clear();
    await _load();
  }

  /// A RINEX 3.04 observation file from the raw file's UBX RXM-RAWX, then shared.
  Future<void> _rinex(RecFile f) async {
    final ok = await showDialog<bool>(
        context: context,
        builder: (c) => AlertDialog(
              title: Text(tr("Make a RINEX file?")),
              scrollable: true,
              content: Text(rinexAboutText()),
              actions: [
                TextButton(onPressed: () => Navigator.of(c).pop(false), child: Text(tr("Cancel"))),
                TextButton(onPressed: () => Navigator.of(c).pop(true), child: Text(tr("Make"))),
              ],
            ));
    if (ok != true || !mounted) {
      return;
    }
    var dialogUp = false;
    void Function()? cancel;
    try {
      final free = await usableBytes(log_dir);
      if (free >= 0 && free < 3 * f.bytes + 1000000) {
        if (mounted) snackbar(context, tr("Not enough free space to make the file (about {total} needed).", {"total": sizeText(3 * f.bytes)}));
        return;
      }
      final dir = await freshShareDir(log_dir);
      final name = rinexName(f.name);
      final dst = path.join(dir.path, name);
      final progress = ValueNotifier<int>(0);
      final job = rinexInIsolate(f.path, dst, DateTime.timestamp(), onProgress: (d) => progress.value = d);
      cancel = job.cancel;
      if (!mounted) {
        job.cancel();
      } else {
        dialogUp = true;
        final total = 2 * f.bytes; // two passes
        unawaited(showDialog<void>(
            context: context,
            barrierDismissible: false,
            builder: (c) => PopScope(
                  canPop: false,
                  onPopInvokedWithResult: (didPop, _) {
                    if (!didPop) job.cancel();
                  },
                  child: AlertDialog(
                    title: Text(tr("Making the RINEX file")),
                    content: ValueListenableBuilder<int>(
                        valueListenable: progress,
                        builder: (c, d, _) => Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.start, children: [
                              Text(tr("{d} of {total} read", {"d": sizeText(d), "total": sizeText(total)})),
                              const SizedBox(height: 12),
                              LinearProgressIndicator(value: total > 0 ? (d / total).clamp(0.0, 1.0) : null),
                            ])),
                    actions: [TextButton(onPressed: job.cancel, child: Text(tr("Cancel")))],
                  ),
                )).whenComplete(() => dialogUp = false));
      }
      final RinexStats st;
      try {
        st = await job.done;
      } finally {
        cancel = null;
        if (dialogUp && mounted) {
          Navigator.of(context, rootNavigator: true).pop();
        }
      }
      dlog("recorded files: made a RINEX file: ${rinexResultCounts(st)}");
      if (!mounted) {
        return;
      }
      final sent = await Share.shareXFiles([XFile(dst, mimeType: "text/plain", name: name)], subject: tr("Bluetooth GNSS recording"));
      if (mounted) {
        snackbar(context, shareOutcomeText(sent.status == ShareResultStatus.dismissed, tr("{n} epochs", {"n": st.epochs})));
      }
    } on RinexNoRaw {
      dlog("recorded files: RINEX: no RAWX in the file");
      if (mounted) snackbar(context, tr("No raw measurements (UBX RXM-RAWX) in this file: nothing to write."));
    } on TrackExportCancelled {
      dlog("recorded files: making the RINEX file cancelled");
    } catch (e) {
      final t = errorLogText("recorded files: could not make the RINEX file: ${shareFailText(e)}");
      if (t != null) dlog(t);
      if (mounted) snackbar(context, tr("Could not share. See the Log page."));
    } finally {
      cancel?.call();
      await clearShareDir(log_dir);
    }
  }

  /// Shows recordings on the map as layers (the raw log is not a track); at most [layersMax].
  Future<void> _showOnMap(List<RecFile> fs) async {
    final drawable = [for (final f in fs) if (recLayerFormat(f.kind) != null) f];
    if (drawable.isEmpty) {
      snackbar(
          context,
          fs.any((f) => f.kind == RecKind.corrections)
              ? tr("A corrections data file is not a track. Choose a CSV, GPX, GeoJSON, KML or NMEA file.")
              : tr("The raw receiver data file is not a track. Choose a CSV, GPX, GeoJSON, KML or NMEA file."));
      return;
    }
    final room = layersMax - mapLayers.value.where((l) => !drawable.any((f) => f.path == l.path)).length;
    if (drawable.length > room) {
      snackbar(context, tr("At most {n} layers on the map. Remove one first.", {"n": layersMax}));
      if (room <= 0) return;
    }
    final adds = [for (final f in drawable.take(room)) addLayer(f.path, f.name, recorded: true)];
    if (!mounted) return;
    final open = openMap(context);
    for (final a in adds) {
      final msg = await a;
      if (msg != null && mounted) snackbar(context, msg);
    }
    await open;
  }

  @override
  Widget build(BuildContext context) {
    final files = _files;
    final sel = _selected;
    final small = Theme.of(context).textTheme.bodySmall;
    return Scaffold(
      appBar: AppBar(
        // wraps, never cut: "Recorded files" did not fit beside the actions at text 1.5 (R13-A3)
        title: WrapTitle(sel.isEmpty ? trPhrases("Recorded files") : [tr("{n} selected", {"n": sel.length})]),
        // the selection's actions on their own row: beside the badge and four icons the count
        // was shrunk to a few pixels at 360 px with large text (R16-A2)
        bottom: sel.isEmpty
            ? null
            : PreferredSize(
                preferredSize: const Size.fromHeight(48),
                child: Row(mainAxisAlignment: MainAxisAlignment.end, children: [
                  IconButton(icon: const Icon(Icons.map_outlined), tooltip: tr("Show selected on map"), onPressed: () => _showOnMap(sel)),
                  IconButton(icon: const Icon(Icons.share), tooltip: tr("Share selected"), onPressed: () => _share(sel)),
                  IconButton(icon: const Icon(Icons.delete_outline), tooltip: tr("Delete selected"), onPressed: () => _delete(sel)),
                  IconButton(icon: const Icon(Icons.close), tooltip: tr("Clear selection"), onPressed: () => setState(_sel.clear)),
                ]),
              ),
        actions: [
          const FixBadge(),
          if (sel.isEmpty) ...[
            if (files != null && files.isNotEmpty)
              IconButton(
                  icon: const Icon(Icons.select_all),
                  tooltip: tr("Select all"),
                  onPressed: () => setState(() => _sel.addAll(files.map((f) => f.name)))),
            IconButton(icon: const Icon(Icons.refresh), tooltip: tr("Refresh"), onPressed: _load),
          ],
        ],
      ),
      body: files == null
          ? const Center(child: CircularProgressIndicator())
          : ListenableBuilder(
              listenable: Listenable.merge([..._ns.values, sessionRecFiles]),
              builder: (context, _) {
                final open = _open;
                final total = files.fold<int>(0, (a, f) => a + f.bytes);
                return ListView(children: [
                  Padding(
                    padding: const EdgeInsets.fromLTRB(16, 12, 16, 8),
                    child: Text(
                        files.isEmpty
                            ? tr("No recordings yet. Tap Record on the main screen while connected, or switch it on in Settings > Recording.")
                            : tr("{files} file{s}, {total}.{free} Saved in {log_dir}.", {"files": files.length, "s": files.length == 1 ? "" : "s", "total": sizeText(total), "free": _free >= 0 ? tr(" Free on this device: {f}.", {"f": sizeText(_free)}) : "", "log_dir": display_dir(log_dir)}),
                        style: small),
                  ),
                  for (final f in files)
                    ListTile(
                      key: ValueKey(f.name),
                      contentPadding: const EdgeInsets.only(left: 4, right: 4),
                      horizontalTitleGap: 4,
                      leading: Checkbox(value: _sel.contains(f.name), onChanged: (_) => _toggle(f.name)),
                      // whole and at its text size, on the lines it needs: the end of the name tells
                      // the files of a recording apart, and one line shrank a long name to a few
                      // pixels (R13-A4)
                      title: fileNameText(f.name, style: Theme.of(context).textTheme.bodyMedium),
                      subtitle: Text("${recKindLabel(f.kind)}, ${sizeText(f.bytes)}\n${localStamp(f.modified)}"
                          "${open.contains(f.name) ? tr(", recording now") : ""}"),
                      onTap: () => _toggle(f.name),
                      // one menu, not three icons: at 360 px the icons left the name a few letters (WP18)
                      trailing: PopupMenuButton<String>(
                        key: ValueKey("rec_menu_${f.name}"),
                        tooltip: tr("More"),
                        onSelected: (a) => unawaited(_act(a, f)),
                        itemBuilder: (c) => [
                          if (recLayerFormat(f.kind) != null) PopupMenuItem(value: "map", child: Text(tr("Show on map"))),
                          PopupMenuItem(value: "share", child: Text(tr("Share"))),
                          if (f.kind == RecKind.raw) PopupMenuItem(value: "rinex", child: Text(tr("Make a RINEX file"))),
                          PopupMenuItem(value: "rename", enabled: !open.contains(f.name), child: Text(tr("Rename"))),
                          PopupMenuItem(value: "delete", enabled: !open.contains(f.name), child: Text(tr("Delete"))),
                        ],
                      ),
                    ),
                ]);
              },
            ),
    );
  }
}

/// What the RINEX file is made from and what it is not; shown before Make.
String rinexAboutText() => tr(
    "A RINEX 3.04 observation file from the raw measurements (UBX RXM-RAWX) in this receiver data file. Only u-blox receivers set to send RXM-RAWX have them; NMEA receivers do not. No navigation file is made. Made from the published u-blox and RINEX formats; the developer has not checked it against a receiver's own RAWX output.");

/// Settings > Recording: record a position only when it is good enough (WP18).
class RecGateSettings extends StatelessWidget {
  const RecGateSettings({super.key});
  @override
  Widget build(BuildContext context) => PrefListen(
        keys: const ['len_unit'],
        builder: (context, p) {
          final unit = lenUnitOf(p.get<Object>('len_unit'));
          return Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.stretch, children: [
            ListTile(
              dense: true,
              title: Text(tr("Record only good positions")),
              subtitle: Text(tr(
                  "A position that misses a check below is left out of the CSV, GPX, GeoJSON and KML files. An unknown value does not pass. The receiver data and NMEA files keep everything.")),
            ),
            PrefDropdown<int>(
              title: Text(tr("Accuracy better than")),
              pref: 'rec_gate_acc_cm',
              items: [for (final c in recGateAccCms) DropdownMenuItem(value: c, child: Text(gateAccLabel(c, unit: unit)))],
            ),
            PrefDropdown<String>(
              title: Text(tr("Fix type at least")),
              pref: 'rec_gate_fix',
              items: [for (final f in recGateFixes) DropdownMenuItem(value: f, child: Text(gateFixLabel(f)))],
            ),
            PrefDropdown<int>(
              title: Text(tr("Correction age")),
              pref: 'rec_gate_age_s',
              items: [for (final s in recGateAgeSs) DropdownMenuItem(value: s, child: Text(gateAgeLabel(s)))],
            ),
          ]);
        },
      );
}

/// The name for a recording; [check] says why a name cannot be used (null = it can).
class RecRenameDialog extends StatefulWidget {
  final String initial;
  final String? Function(String) check;
  const RecRenameDialog({super.key, required this.initial, required this.check});
  @override
  State<RecRenameDialog> createState() => _RecRenameDialogState();
}

class _RecRenameDialogState extends State<RecRenameDialog> {
  late final TextEditingController _c = TextEditingController(text: widget.initial);
  String? _error;

  @override
  void dispose() {
    _c.dispose();
    super.dispose();
  }

  void _ok() {
    final e = widget.check(_c.text);
    if (e != null) {
      setState(() => _error = e);
      return;
    }
    Navigator.pop(context, _c.text.trim());
  }

  @override
  Widget build(BuildContext context) => AlertDialog(
        title: Text(tr("Rename the recording")),
        scrollable: true,
        content: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.stretch, children: [
          Text(tr("Every file of this recording gets the name after its start time. The files stay in the same folder.")),
          TextField(
            key: const ValueKey("rec_rename_field"),
            controller: _c,
            autofocus: true,
            maxLength: recLabelMax,
            decoration: InputDecoration(labelText: tr("Name"), errorText: _error),
            onSubmitted: (_) => _ok(),
          ),
        ]),
        actions: [
          TextButton(onPressed: () => Navigator.pop(context), child: Text(tr("Cancel"))),
          FilledButton(key: const ValueKey("rec_rename_ok"), onPressed: _ok, child: Text(tr("Rename"))),
        ],
      );
}
