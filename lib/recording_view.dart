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
import 'connect.dart';
import 'log_share.dart';
import 'main.dart';
import 'recording_logic.dart';
import 'track_export.dart';
import 'utils_ui.dart';

const _recKeys = ["logfile_location", "logfile_location_n_bytes", "logfile_rx", "logfile_rx_n_bytes", "logfile_paused"];

Map<String, ValueNotifier<dynamic>> _recNotifiers() {
  for (final k in _recKeys) {
    paramMapSubscribe(k);
  }
  // held here: connect() resets paramMap values while a page lives
  return {for (final k in _recKeys) k: paramMap[k]!};
}

Future<void> setRecording(BuildContext context, bool on) async {
  await prefService.set('log_bt_rx', on);
  bool ok = false;
  try {
    ok = await methodChannel.invokeMethod<Object?>("rx_log_set", {"on": on}) == true;
  } catch (e) {
    logError("recording: switching ${on ? "on" : "off"} failed: ${e.runtimeType}");
  }
  if (!on) {
    for (final k in _recKeys) {
      paramMap[k]?.value = null; // the next fix says the same
    }
  }
  if (on && !ok && context.mounted) {
    snackbar(context, "Could not start recording. See the Log page.");
  }
}

Future<void> pauseRecording(bool on) async {
  try {
    if (await methodChannel.invokeMethod<Object?>("rec_pause", {"on": on}) == true) {
      paramMap["logfile_paused"]?.value = on;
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
      listenable: Listenable.merge(ns.values.toList()),
      builder: (context, _) {
        final s = recState(ns["logfile_location"]!.value, ns["logfile_paused"]!.value);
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
              Text(recDetail(s, ns["logfile_location_n_bytes"]!.value, ns["logfile_rx_n_bytes"]!.value), style: t.bodyMedium),
              const SizedBox(height: 8),
              Wrap(spacing: 8, runSpacing: 8, children: [
                if (s == RecState.off)
                  FilledButton.tonalIcon(
                      style: FilledButton.styleFrom(minimumSize: size),
                      icon: const Icon(Icons.fiber_manual_record),
                      label: const Text("Record"),
                      onPressed: () => setRecording(context, true)),
                if (s != RecState.off)
                  OutlinedButton.icon(
                      style: OutlinedButton.styleFrom(minimumSize: size),
                      icon: Icon(s == RecState.on ? Icons.pause : Icons.play_arrow),
                      label: Text(s == RecState.on ? "Pause" : "Resume"),
                      onPressed: () => pauseRecording(s == RecState.on)),
                if (s != RecState.off)
                  OutlinedButton.icon(
                      style: OutlinedButton.styleFrom(minimumSize: size),
                      icon: const Icon(Icons.stop),
                      label: const Text("Stop"),
                      onPressed: () => setRecording(context, false)),
                TextButton.icon(
                    style: TextButton.styleFrom(minimumSize: size),
                    icon: const Icon(Icons.folder_open),
                    label: const Text("Recorded files"),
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
        title: const Text("Save a log of positions and receiver data"),
        subtitle: Text("Saving to ${display_dir(log_dir)}. Also switched on and off on the main screen."),
        pref: 'log_bt_rx',
      ),
      PrefDropdown<int>(
        title: const Text("Position every"),
        pref: 'rec_interval_s',
        items: [for (final s in recIntervals) DropdownMenuItem(value: s, child: Text(intervalLabel(s)))],
      ),
      PrefDropdown<int>(
        title: const Text("Only when moving faster than"),
        pref: 'rec_min_speed_kmh',
        items: [for (final k in recMinSpeeds) DropdownMenuItem(value: k, child: Text(minSpeedLabel(k)))],
      ),
      PrefDropdown<int>(
        title: const Text("Largest file"),
        pref: 'rec_max_file_mb',
        items: [for (final m in recMaxFileMbs) DropdownMenuItem(value: m, child: Text(maxFileLabel(m)))],
      ),
      PrefDropdown<int>(
        title: const Text("Space for recordings"),
        pref: 'rec_space_mb',
        items: [for (final m in recSpaceMbs) DropdownMenuItem(value: m, child: Text(spaceLabel(m)))],
      ),
      const ListTile(
        dense: true,
        title: Text("These apply from the next connection. The receiver data log is not filtered by the position interval or speed."),
      ),
      const PrefSwitch(title: Text("GPX: include speed and course"), pref: 'track_speed'),
      const PrefSwitch(title: Text("GPX: include satellites, DOP and accuracy"), pref: 'track_accuracy'),
      ListTile(
        leading: const Icon(Icons.folder_open),
        title: const Text("Recorded files"),
        subtitle: const Text("Share as CSV, GPX or KML, or delete"),
        onTap: () => openRecordedFiles(context),
      ),
    ]);
  }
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
          if (_ns[k]!.value is String && (_ns[k]!.value as String).isNotEmpty) _ns[k]!.value as String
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
                child: Text(n == 1 ? "Share the positions as" : "Share $n position files as one file", style: Theme.of(c).textTheme.titleMedium),
              ),
              const PrefSwitch(title: Text("GPX: include speed and course"), pref: 'track_speed'),
              const PrefSwitch(title: Text("GPX: include satellites, DOP and accuracy"), pref: 'track_accuracy'),
              for (final f in TrackFormat.values)
                ListTile(
                  title: Text(trackFormatLabel(f)),
                  subtitle: Text(switch (f) {
                    TrackFormat.gpx11 => "Most map and GIS apps; speed and course as Garmin's track point extension",
                    TrackFormat.gpx10 => "Older apps; speed and course in each point",
                    TrackFormat.kml => "Google Earth; the path only (no time, speed or accuracy per point)",
                    TrackFormat.csv => "The recorded file unchanged, one file each",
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
    final raw = [for (final f in fs) if (f.kind == RecKind.raw) f];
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
        files.addAll([for (final f in fs) XFile(f.path, mimeType: f.kind == RecKind.positions ? "text/csv" : "text/plain", name: f.name)]);
      } else {
        final total = csvs.fold<int>(0, (a, f) => a + f.bytes);
        stage = "space";
        final free = await usableBytes(log_dir);
        if (free >= 0 && free < 3 * total + 1000000) {
          if (mounted) snackbar(context, "Not enough free space to make the file (about ${sizeText(3 * total)} needed).");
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
                      title: Text("Making the ${trackFormatLabel(format)} file"),
                      content: ValueListenableBuilder<int>(
                          valueListenable: progress,
                          builder: (c, d, _) => Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.start, children: [
                                Text("${sizeText(d)} of ${sizeText(total)} read"),
                                const SizedBox(height: 12),
                                LinearProgressIndicator(value: total > 0 ? (d / total).clamp(0.0, 1.0) : null),
                              ])),
                      actions: [TextButton(onPressed: job.cancel, child: const Text("Cancel"))],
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
        dlog("recorded files: made a ${trackFormatLabel(format)} file from ${csvs.length} recordings: $result");
        files.add(XFile(dst, mimeType: trackFormatMime(format), name: name));
        files.addAll([for (final f in raw) XFile(f.path, mimeType: "text/plain", name: f.name)]);
      }
      if (!mounted) {
        return;
      }
      stage = "share";
      await Share.shareXFiles(files, subject: "Bluetooth GNSS recording");
      if (result != null && mounted) {
        snackbar(context, "Shared: $result");
      }
    } on TrackExportCancelled {
      dlog("recorded files: making the file cancelled");
    } catch (e) {
      final t = errorLogText("recorded files: could not share at $stage: ${shareFailText(e)}");
      if (t != null) dlog(t);
      if (mounted) snackbar(context, "Could not share. See the Log page.");
    } finally {
      cancel?.call();
      await clearShareDir(log_dir);
    }
  }

  Future<void> _delete(List<RecFile> fs) async {
    final open = _open;
    final del = [for (final f in fs) if (!open.contains(f.name)) f];
    if (del.isEmpty) {
      snackbar(context, "A file being recorded cannot be deleted. Stop recording first.");
      return;
    }
    final total = del.fold<int>(0, (a, f) => a + f.bytes);
    final ok = await showDialog<bool>(
        context: context,
        builder: (c) => AlertDialog(
              title: Text(del.length == 1 ? "Delete this file?" : "Delete ${del.length} files?"),
              content: Text("${sizeText(total)}. This cannot be undone."
                  "${del.length < fs.length ? " The file being recorded is kept." : ""}"),
              actions: [
                TextButton(onPressed: () => Navigator.of(c).pop(false), child: const Text("Cancel")),
                TextButton(onPressed: () => Navigator.of(c).pop(true), child: const Text("Delete")),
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

  @override
  Widget build(BuildContext context) {
    final files = _files;
    final sel = _selected;
    final small = Theme.of(context).textTheme.bodySmall;
    return Scaffold(
      appBar: AppBar(
        title: Text(sel.isEmpty ? "Recorded files" : "${sel.length} selected"),
        actions: [
          if (sel.isNotEmpty) ...[
            IconButton(icon: const Icon(Icons.share), tooltip: "Share selected", onPressed: () => _share(sel)),
            IconButton(icon: const Icon(Icons.delete_outline), tooltip: "Delete selected", onPressed: () => _delete(sel)),
            IconButton(icon: const Icon(Icons.close), tooltip: "Clear selection", onPressed: () => setState(_sel.clear)),
          ] else ...[
            if (files != null && files.isNotEmpty)
              IconButton(
                  icon: const Icon(Icons.select_all),
                  tooltip: "Select all",
                  onPressed: () => setState(() => _sel.addAll(files.map((f) => f.name)))),
            IconButton(icon: const Icon(Icons.refresh), tooltip: "Refresh", onPressed: _load),
          ],
        ],
      ),
      body: files == null
          ? const Center(child: CircularProgressIndicator())
          : ListenableBuilder(
              listenable: Listenable.merge(_ns.values.toList()),
              builder: (context, _) {
                final open = _open;
                final total = files.fold<int>(0, (a, f) => a + f.bytes);
                return ListView(children: [
                  Padding(
                    padding: const EdgeInsets.fromLTRB(16, 12, 16, 8),
                    child: Text(
                        files.isEmpty
                            ? "No recordings yet. Tap Record on the main screen while connected, or switch it on in Settings > Recording."
                            : "${files.length} file${files.length == 1 ? "" : "s"}, ${sizeText(total)}."
                                "${_free >= 0 ? " Free on this device: ${sizeText(_free)}." : ""}"
                                " Saved in ${display_dir(log_dir)}.",
                        style: small),
                  ),
                  for (final f in files)
                    ListTile(
                      key: ValueKey(f.name),
                      contentPadding: const EdgeInsets.only(left: 4, right: 4),
                      horizontalTitleGap: 4,
                      leading: Checkbox(value: _sel.contains(f.name), onChanged: (_) => _toggle(f.name)),
                      title: Text(f.name, style: Theme.of(context).textTheme.bodyMedium),
                      subtitle: Text("${recKindLabel(f.kind)}, ${sizeText(f.bytes)}\n${localStamp(f.modified)}"
                          "${open.contains(f.name) ? ", recording now" : ""}"),
                      onTap: () => _toggle(f.name),
                      trailing: Row(mainAxisSize: MainAxisSize.min, children: [
                        IconButton(icon: const Icon(Icons.share), tooltip: "Share", onPressed: () => _share([f])),
                        IconButton(
                            icon: const Icon(Icons.delete_outline),
                            tooltip: "Delete",
                            onPressed: open.contains(f.name) ? null : () => _delete([f])),
                      ]),
                    ),
                ]);
              },
            ),
    );
  }
}
