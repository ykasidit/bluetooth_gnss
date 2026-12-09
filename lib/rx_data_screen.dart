// The Receiver data page: what the receiver sends, live, and a box to send it commands.
// The lines come from the Java tap (rx_tap.java) by a single-flight poll; they hold positions
// and live in memory only: nothing here writes a line, a command or a file name to the trace.
import 'dart:async';
import 'dart:io';

import 'package:bluetooth_gnss/app_log.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/log_share.dart';
import 'package:bluetooth_gnss/main.dart';
import 'package:bluetooth_gnss/recording_logic.dart' show recTypes;
import 'package:bluetooth_gnss/rx_data_logic.dart';
import 'package:bluetooth_gnss/utils_ui.dart';
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:path/path.dart' as path;
import 'package:share_plus/share_plus.dart';

import 'app_theme.dart';
import 'l10n.dart';
import 'fix_badge.dart';
import 'rx_decode.dart';
import 'text_fit.dart';

String get rxPurpose => tr("What the receiver sends, as it arrives. Kept in this phone's memory only while this page is open (the last {rxLinesMax} lines); Save writes the receiver's data to a file.", {"rxLinesMax": rxLinesMax});

/// One send through the receiver link's write queue (rx_tap.java); returns the rx_tap status.
/// [kind] is text, hex, file or preset: only the kind and the length reach the trace.
Future<String> rxSend(Uint8List data, String kind) async {
  try {
    final r = await methodChannel.invokeMethod<Object?>("rx_send", {"data": data, "kind": kind});
    return r is String ? r : "not_connected";
  } catch (_) {
    return "not_connected";
  }
}

/// Parts sent one after another, [gapMs] apart; stops at the first that is not sent or when
/// [stopped] says so. Returns (parts sent, the status that stopped it or "sent").
Future<(int, String)> rxSendParts(List<Uint8List> parts, String kind,
    {int gapMs = rxSendGapMs, bool Function()? stopped, void Function(int done)? onProgress}) async {
  var done = 0;
  for (final p in parts) {
    if (stopped?.call() ?? false) {
      return (done, "stopped");
    }
    final st = await rxSend(p, kind);
    if (st != "sent") {
      return (done, st);
    }
    done++;
    onProgress?.call(done);
    if (done < parts.length) {
      await Future<void>.delayed(Duration(milliseconds: gapMs));
    }
  }
  return (done, "sent");
}

class ReceiverDataScreen extends StatefulWidget {
  final Duration pollInterval;
  const ReceiverDataScreen({super.key, this.pollInterval = const Duration(milliseconds: rxPollMs)});

  @override
  State<ReceiverDataScreen> createState() => _ReceiverDataScreenState();
}

class _RxStatus {
  final bool connected, writable;
  final int droppedBytes, droppedLines;
  const _RxStatus(this.connected, this.writable, this.droppedBytes, this.droppedLines);
}

class _ReceiverDataScreenState extends State<ReceiverDataScreen> {
  final RxRing _ring = RxRing();
  final RxStats _stats = RxStats();
  final Stopwatch _clock = Stopwatch()..start(); // rates: monotonic
  final ValueNotifier<int> _rev = ValueNotifier(0); // the lines changed
  final ValueNotifier<List<RxIdCount>> _counts = ValueNotifier(const []);
  final ValueNotifier<_RxStatus> _status = ValueNotifier(const _RxStatus(false, false, 0, 0));
  final ValueNotifier<String> _sendNote = ValueNotifier("");
  final ScrollController _scroll = ScrollController();
  final TextEditingController _input = TextEditingController();

  Timer? _timer; // one-shot, re-armed after each poll: polls never overlap
  bool _disposed = false;
  bool _paused = false; // the Pause button
  bool _scrolledUp = false; // the person scrolled away from the newest line
  List<RxLine>? _frozen; // what the list shows while paused or scrolled up
  int _frozenTotal = 0;
  final Set<String> _filter = {};

  String _mode = "text";
  bool _nmeaCs = true, _crlf = true, _ubxCs = false;
  bool _save = false;
  bool _sendingFile = false, _stopFile = false;
  bool _sendOpen = false;

  @override
  void initState() {
    super.initState();
    paramMapSubscribe("logfile_rx");
    paramMapSubscribe("logfile_rx_n_bytes");
    paramMapSubscribe("logfile_paused");
    _save = prefService.get('log_bt_rx') == true;
    unawaited(_open());
  }

  Future<void> _open() async {
    try {
      await methodChannel.invokeMethod<Object?>("rx_tap_open");
    } catch (_) {
      // the poll opens it as well
    }
    await _poll();
  }

  void _arm() {
    if (!_disposed) {
      _timer = Timer(widget.pollInterval, () => unawaited(_poll()));
    }
  }

  Future<void> _poll() async {
    try {
      final p = rxPollFrom(await methodChannel.invokeMethod<Object?>("rx_tap_poll"));
      if (p != null && !_disposed) {
        _take(p);
      }
    } catch (_) {
      // the next poll asks again
    }
    _arm();
  }

  void _take(RxPoll p) {
    final now = _clock.elapsedMilliseconds;
    if (p.lines.isNotEmpty) {
      _ring.addAll(p.lines);
      _stats.addAll(p.lines, now);
      _rev.value++;
    }
    _counts.value = _stats.snapshot(now);
    final o = _status.value;
    if (o.connected != p.connected || o.writable != p.writable || p.droppedBytes > 0 || p.droppedLines > 0) {
      _status.value = _RxStatus(p.connected, p.writable, o.droppedBytes + p.droppedBytes, o.droppedLines + p.droppedLines);
    }
  }

  @override
  void dispose() {
    _disposed = true;
    _stopFile = true;
    _timer?.cancel();
    unawaited(_close());
    _scroll.dispose();
    _input.dispose();
    super.dispose();
  }

  Future<void> _close() async {
    try {
      await methodChannel.invokeMethod<Object?>("rx_tap_close");
    } catch (_) {
      // the tap closes itself when nobody polls
    }
  }

  // ---- the list ----

  List<RxLine> get _source => _frozen ?? _ring.lines;

  void _hold(bool paused, bool scrolledUp) {
    final was = _paused || _scrolledUp;
    _paused = paused;
    _scrolledUp = scrolledUp;
    final now = _paused || _scrolledUp;
    if (now && !was) {
      _frozen = List.of(_ring.lines);
      _frozenTotal = _ring.total;
    } else if (!now && was) {
      _frozen = null;
    }
    _rev.value++;
    setState(() {});
  }

  bool _onScroll(ScrollNotification n) {
    // reverse list: 0 = the newest line at the bottom
    if (n is ScrollUpdateNotification && n.dragDetails != null) {
      final up = n.metrics.pixels > 24;
      if (up != _scrolledUp) {
        _hold(_paused, up);
      }
    }
    return false;
  }

  void _follow() {
    if (_scroll.hasClients) {
      _scroll.jumpTo(0);
    }
    _hold(false, false);
  }

  List<RxLine> _visible() => rxFiltered(_source, _filter);

  Future<void> _copy() async {
    await Clipboard.setData(ClipboardData(text: rxShareText(_visible())));
    if (mounted) {
      snackbar(context, tr("Copied {visible} lines", {"visible": _visible().length}));
    }
  }

  Future<void> _share() async {
    final lines = _visible();
    if (lines.isEmpty) {
      return;
    }
    try {
      final dir = await freshShareDir(log_dir);
      final name = rxShareName(DateTime.now());
      final f = File(path.join(dir.path, name));
      await f.writeAsString(rxShareText(lines), flush: true);
      if (!mounted) {
        return;
      }
      await Share.shareXFiles([XFile(f.path, mimeType: "text/plain", name: name)], subject: tr("Receiver data ({lines} lines)", {"lines": lines.length}));
    } catch (e) {
      final t = errorLogText("receiver data: could not share the lines: ${shareFailText(e)}");
      if (t != null) dlog(t);
      if (mounted) {
        snackbar(context, tr("Could not share the lines. Copy them instead."));
      }
    } finally {
      await clearShareDir(log_dir);
    }
  }

  void _clear() {
    _ring.clear();
    _stats.clear();
    _frozen = _paused || _scrolledUp ? [] : null;
    _frozenTotal = 0;
    _counts.value = const [];
    _status.value = _RxStatus(_status.value.connected, _status.value.writable, 0, 0);
    _rev.value++;
  }

  Future<void> _setSave(bool on) async {
    setState(() => _save = on);
    await prefService.set('log_bt_rx', on);
    if (!_status.value.connected) {
      return;
    }
    try {
      final ok = await methodChannel.invokeMethod<Object?>("rx_log_set", {"on": on, "types": recTypes(prefService)});
      if (on && ok != true && mounted) {
        snackbar(context, tr("Could not start saving. See the Log page."));
      }
    } catch (_) {
      // the setting stays: it applies at the next connect
    }
  }

  // ---- sending ----

  RxBytes _built() => _mode == "hex"
      ? rxHexBytes(_input.text, ubx: _ubxCs)
      : rxTextBytes(_input.text, checksum: _nmeaCs, crlf: _crlf);

  Future<void> _send() async {
    final b = _built();
    if (b.bytes == null) {
      _sendNote.value = b.error ?? "";
      return;
    }
    final st = await rxSend(b.bytes!, _mode);
    if (!_disposed) {
      _sendNote.value = rxSendStatusText(st, b.bytes!.length);
    }
  }

  Future<void> _sendFile() async {
    if (_sendingFile) {
      return;
    }
    Object? r;
    try {
      r = await methodChannel.invokeMethod<Object?>("rx_pick_file");
    } catch (_) {
      r = null;
    }
    if (_disposed || r is! Map) {
      return; // cancelled
    }
    final err = r["error"];
    if (err is String) {
      _sendNote.value = err == "too_big" ? tr("Not sent: the file is larger than 64 KB.") : tr("Not sent: the file could not be read.");
      return;
    }
    final data = r["data"];
    final name = r["name"] is String ? r["name"] as String : "";
    if (data is! Uint8List) {
      _sendNote.value = tr("Not sent: the file could not be read.");
      return;
    }
    final plan = rxPlanFile(data);
    if (plan.plan == null) {
      _sendNote.value = tr("Not sent: {error}", {"error": plan.error});
      return;
    }
    if (!mounted) {
      return;
    }
    final ok = await showDialog<bool>(
        context: context,
        builder: (c) => AlertDialog(
              title: Text(name.isEmpty ? tr("Send this file?") : tr("Send {name}?", {"name": name})),
              content: SingleChildScrollView(
                  child: Text(tr("To the receiver: {what}.\n\nCommands change how the receiver works, and some are kept in it after a restart. Send only a file you know.", {"what": plan.plan!.what}))),
              actions: [
                TextButton(onPressed: () => Navigator.pop(c, false), child: Text(tr("Cancel"))),
                FilledButton(onPressed: () => Navigator.pop(c, true), child: Text(tr("Send"))),
              ],
            ));
    if (ok != true || _disposed) {
      return;
    }
    final parts = plan.plan!.parts;
    setState(() {
      _sendingFile = true;
      _stopFile = false;
    });
    _sendNote.value = tr("Sending 0 of {parts}...", {"parts": parts.length});
    final (done, st) = await rxSendParts(parts, "file",
        stopped: () => _stopFile || _disposed, onProgress: (d) => _sendNote.value = tr("Sending {d} of {parts}...", {"d": d, "parts": parts.length}));
    // one line for the whole file: kind and sizes only
    dlog(st == "sent"
        ? "receiver data: sent a file to the receiver (${parts.length} parts, ${plan.plan!.bytes} bytes)"
        : "receiver data: sending a file stopped after $done of ${parts.length} parts ($st)");
    if (_disposed) {
      return;
    }
    _sendNote.value = st == "sent"
        ? tr("Sent the file: {parts} parts, {bytes} bytes.", {"parts": parts.length, "bytes": plan.plan!.bytes})
        : st == "stopped"
            ? tr("Stopped after {done} of {parts} parts.", {"done": done, "parts": parts.length})
            : tr("{st} {done} of {parts} parts were sent.", {"st": rxSendStatusText(st, 0), "done": done, "parts": parts.length});
    setState(() => _sendingFile = false);
  }

  // ---- build ----

  Widget _lineView(BuildContext context, RxLine l) {
    final cs = Theme.of(context).colorScheme;
    final st = Theme.of(context).extension<StatusColors>();
    final color = l.kind == "decoded"
        ? (st?.ok ?? cs.primary)
        : l.kind == "nmea" && l.cs < 0
            ? cs.error
            : l.kind == "nmea" || l.kind == "text"
                ? cs.onSurface
                : cs.onSurfaceVariant;
    final line = Padding(
      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 1),
      child: Text("${rxTime(l.ts)}  ${rxViewText(l)}",
          style: TextStyle(fontFamily: "monospace", fontSize: 12, color: color, fontFeatures: const [FontFeature.tabularFigures()])),
    );
    if (l.kind != "ubx" && l.kind != "rtcm") {
      return line;
    }
    // a binary frame: its fields on a tap (shown only here, never logged: they hold positions)
    return InkWell(onTap: () => _showFields(context, l), child: line);
  }

  Future<void> _showFields(BuildContext context, RxLine l) async {
    final d = rxDecode(l.kind, l.text);
    final it = instrumentText(context);
    await showDialog<void>(
      context: context,
      builder: (context) => AlertDialog(
        title: Text(d?.title ?? l.id),
        scrollable: true,
        content: d == null
            ? Text(tr("These bytes are not a whole frame that can be decoded."))
            : Column(crossAxisAlignment: CrossAxisAlignment.stretch, mainAxisSize: MainAxisSize.min, children: [
                for (final (k, v) in d.rows)
                  Padding(
                    padding: const EdgeInsets.only(bottom: 4),
                    child: Text.rich(TextSpan(children: [
                      TextSpan(text: "$k  ", style: it.label),
                      TextSpan(text: v, style: const TextStyle(fontFamily: "monospace", fontFeatures: [FontFeature.tabularFigures()])),
                    ])),
                  ),
                for (final n in d.notes) Padding(padding: const EdgeInsets.only(top: 6), child: Text(n, style: it.unit)),
              ]),
        actions: [TextButton(onPressed: () => Navigator.of(context).pop(), child: Text(tr("Close")))],
      ),
    );
  }

  Widget _statusLine(BuildContext context) => ValueListenableBuilder<_RxStatus>(
      valueListenable: _status,
      builder: (context, s, _) {
        final small = Theme.of(context).textTheme.bodySmall;
        final parts = <String>[
          s.connected ? tr("Connected.") : tr("Not connected: no data comes in."),
          tr("Tap a UBX or RTCM line to see its decoded fields."),
          if (s.droppedBytes > 0 || s.droppedLines > 0)
            tr("Not shown because the page could not keep up: {droppedBytes} bytes, {droppedLines} lines.", {"droppedBytes": s.droppedBytes, "droppedLines": s.droppedLines}),
        ];
        return Text(parts.join(" "), style: small);
      });

  Widget _chips(BuildContext context) => ValueListenableBuilder<List<RxIdCount>>(
      valueListenable: _counts,
      builder: (context, counts, _) {
        if (counts.isEmpty) {
          return const SizedBox.shrink();
        }
        const tab = TextStyle(fontFeatures: [FontFeature.tabularFigures()]);
        // one scrolling row: a wrap of 6+ ids took the lines' room on a phone
        return SingleChildScrollView(
            scrollDirection: Axis.horizontal,
            child: Row(children: [
          for (final c in counts)
            Padding(
                padding: const EdgeInsets.only(right: 6),
                child: FilterChip(
              visualDensity: VisualDensity.compact,
              label: Text("${c.id}  ${c.count}  ${c.rate.toStringAsFixed(1)}/s", style: tab),
              selected: _filter.contains(c.id),
              tooltip: tr("Show only these (tap again to show all)"),
              onSelected: (on) {
                setState(() => on ? _filter.add(c.id) : _filter.remove(c.id));
                _rev.value++;
              },
            )),
        ]));
      });

  Widget _saveRow(BuildContext context) {
    final small = Theme.of(context).textTheme.bodySmall;
    final name = paramMap["logfile_rx"]!, size = paramMap["logfile_rx_n_bytes"]!, paused = paramMap["logfile_paused"]!;
    return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
      SwitchListTile(
        dense: true,
        contentPadding: EdgeInsets.zero,
        title: Text(tr("Save to a file")),
        subtitle: Text(tr("The same log as Settings > Save a log of positions and receiver data")),
        value: _save,
        onChanged: _setSave,
      ),
      ValueListenableBuilder<_RxStatus>(
          valueListenable: _status,
          builder: (context, s, _) => AnimatedBuilder(
              animation: Listenable.merge([name, size, paused]),
              builder: (context, _) {
                final n = name.value, b = size.value;
                final String t;
                if (!_save) {
                  t = tr("Off: nothing is saved.");
                } else if (s.connected && n is String && n.isNotEmpty && paused.value == true) {
                  // Pause on the main screen's recording card stops this log as well (R11-A3)
                  t = tr("Paused: nothing is saved to {n} until you resume the recording on the main screen.", {"n": n});
                } else if (s.connected && n is String && n.isNotEmpty) {
                  t = tr("Saving to {n}{kB} in {log_dir}", {"n": n, "kB": b is int ? " (${b ~/ 1000} kB)" : "", "log_dir": display_dir(log_dir)});
                } else {
                  t = tr("Saving starts with the next connection, in {log_dir}", {"log_dir": display_dir(log_dir)});
                }
                return Text(t, style: small);
              })),
    ]);
  }

  Widget _sendBox(BuildContext context) {
    final small = Theme.of(context).textTheme.bodySmall;
    return ValueListenableBuilder<_RxStatus>(
        valueListenable: _status,
        builder: (context, s, _) {
          final can = s.connected && s.writable && !_sendingFile;
          return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
            if (!s.connected)
              Text(tr("Connect the receiver to send to it."), style: small)
            else if (!s.writable)
              Text(tr("This connection only reads: the app does not write to a Bluetooth LE receiver."), style: small),
            const SizedBox(height: 6),
            SegmentedButton<String>(
              segments: [ButtonSegment(value: "text", label: Text(tr("Text"))), ButtonSegment(value: "hex", label: Text(tr("Hex")))],
              selected: {_mode},
              onSelectionChanged: (v) => setState(() => _mode = v.first),
            ),
            const SizedBox(height: 6),
            TextField(
              controller: _input,
              style: const TextStyle(fontFamily: "monospace"),
              decoration: InputDecoration(
                isDense: true,
                border: const OutlineInputBorder(),
                labelText: _mode == "hex" ? tr("Bytes in hex") : tr("Line to send"),
                hintText: _mode == "hex" ? "B5 62 0A 04 00 00" : r"$PUBX,00",
              ),
              onChanged: (_) => setState(() {}),
              onSubmitted: can ? (_) => unawaited(_send()) : null,
            ),
            if (_mode == "text") ...[
              CheckboxListTile(
                  dense: true,
                  contentPadding: EdgeInsets.zero,
                  title: Text(tr("Add NMEA checksum (*hh)")),
                  value: _nmeaCs,
                  onChanged: (v) => setState(() => _nmeaCs = v == true)),
              CheckboxListTile(
                  dense: true,
                  contentPadding: EdgeInsets.zero,
                  title: Text(tr("End with CR LF")),
                  value: _crlf,
                  onChanged: (v) => setState(() => _crlf = v == true)),
            ] else
              CheckboxListTile(
                  dense: true,
                  contentPadding: EdgeInsets.zero,
                  title: Text(tr("Add u-blox checksum")),
                  subtitle: Text(tr("Type B5 62, class, id, length and payload")),
                  value: _ubxCs,
                  onChanged: (v) => setState(() => _ubxCs = v == true)),
            Builder(builder: (context) {
              final b = _built();
              final t = _input.text.trim().isEmpty ? "" : (b.bytes != null ? tr("Sends: {bytes}", {"bytes": rxPreview(b.bytes!)}) : b.error!);
              return t.isEmpty ? const SizedBox.shrink() : Text(t, style: small?.copyWith(fontFamily: "monospace"));
            }),
            const SizedBox(height: 6),
            Wrap(spacing: 8, runSpacing: 4, children: [
              FilledButton.icon(onPressed: can ? _send : null, icon: const Icon(Icons.send), label: Text(tr("Send"))),
              OutlinedButton.icon(onPressed: can ? _sendFile : null, icon: const Icon(Icons.upload_file), label: Text(tr("Send a file"))),
              if (_sendingFile)
                TextButton(onPressed: () => _stopFile = true, child: Text(tr("Stop"))),
            ]),
            ValueListenableBuilder<String>(
                valueListenable: _sendNote, builder: (context, t, _) => t.isEmpty ? const SizedBox.shrink() : Text(t, style: small)),
          ]);
        });
  }

  @override
  Widget build(BuildContext context) {
    final small = Theme.of(context).textTheme.bodySmall;
    final held = _paused || _scrolledUp;
    return Scaffold(
      appBar: AppBar(title: WrapTitle(trPhrases("Receiver data")), actions: const [FixBadge()]),
      body: LayoutBuilder(
          builder: (context, box) => Column(children: [
                // the controls scroll in at most half the height (a phone on its side, large text)
                ConstrainedBox(
                    constraints: BoxConstraints(maxHeight: box.maxHeight / 2),
                    child: SingleChildScrollView(
                        padding: const EdgeInsets.fromLTRB(10, 8, 10, 4),
                        child: Column(crossAxisAlignment: CrossAxisAlignment.start, mainAxisSize: MainAxisSize.min, children: [
                          Text(rxPurpose, style: small),
                          const SizedBox(height: 4),
                          _statusLine(context),
                          Wrap(spacing: 4, crossAxisAlignment: WrapCrossAlignment.center, children: [
                            IconButton(
                              isSelected: _paused,
                              icon: const Icon(Icons.pause),
                              selectedIcon: const Icon(Icons.play_arrow),
                              tooltip: _paused ? tr("Paused (tap to show new lines)") : tr("Pause"),
                              onPressed: () => _paused ? _follow() : _hold(true, _scrolledUp),
                            ),
                            IconButton(icon: const Icon(Icons.copy), tooltip: tr("Copy the shown lines"), onPressed: _copy),
                            IconButton(icon: const Icon(Icons.share), tooltip: tr("Share the shown lines as a text file"), onPressed: _share),
                            IconButton(icon: const Icon(Icons.delete_sweep_outlined), tooltip: tr("Clear"), onPressed: _clear),
                          ]),
                          _chips(context),
                          _saveRow(context),
                          // A plain toggle, not ExpansionTile: its animated
                          // height left the box outside this scroll view.
                          ListTile(
                            contentPadding: EdgeInsets.zero,
                            title: Text(tr("Send to the receiver")),
                            trailing: Icon(_sendOpen ? Icons.expand_less : Icons.expand_more),
                            onTap: () => setState(() => _sendOpen = !_sendOpen),
                          ),
                          if (_sendOpen)
                            Padding(padding: const EdgeInsets.only(bottom: 8), child: _sendBox(context)),
                        ]))),
                const Divider(height: 1),
                Expanded(
                  child: Stack(children: [
                    NotificationListener<ScrollNotification>(
                      onNotification: _onScroll,
                      child: ValueListenableBuilder<int>(
                          valueListenable: _rev,
                          builder: (context, _, __) {
                            final v = _visible();
                            if (v.isEmpty) {
                              return Center(child: Text(_ring.total == 0 ? tr("No data from the receiver yet.") : tr("No lines match the filter."), style: small));
                            }
                            return ListView.builder(
                              controller: _scroll,
                              reverse: true,
                              itemCount: v.length,
                              itemBuilder: (context, i) => _lineView(context, v[v.length - 1 - i]),
                            );
                          }),
                    ),
                    if (held)
                      Positioned(
                        right: 12,
                        bottom: 12,
                        child: ValueListenableBuilder<int>(
                            valueListenable: _rev,
                            builder: (context, _, __) => FilledButton.tonalIcon(
                                  onPressed: _follow,
                                  icon: const Icon(Icons.vertical_align_bottom),
                                  label: Text(tr("Show new lines ({frozenTotal})", {"frozenTotal": _ring.total - _frozenTotal})),
                                )),
                      ),
                  ]),
                ),
              ])),
    );
  }
}
