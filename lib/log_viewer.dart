import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:bluetooth_gnss/app_log.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/log_share.dart';
import 'package:bluetooth_gnss/utils_ui.dart';
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:package_info_plus/package_info_plus.dart';
import 'package:path/path.dart' as path;
import 'package:share_plus/share_plus.dart';
import 'package:url_launcher/url_launcher.dart';
import 'package:xterm/xterm.dart';
import 'l10n.dart';

/// Where to read from next: the service restarts the trace file at its size cap,
/// after which the old offset is past the end.
int nextReadStart(int len, int pos) => len < pos ? 0 : pos;

/// The page opens on the file's last [logTailBytes] (about its 10000-line cap): the Log page is
/// pushed when asked for, so it must show what was written before it opened.
const int logTailBytes = 1 << 20;
int firstReadStart(int len) => len > logTailBytes ? len - logTailBytes : 0;

String get logPurpose => tr("The app's steps, as they happen: connecting, the receiver's data, settings, errors. Kept on this phone and sent only when you tap Report. When something goes wrong, tap Mark problem, then Report.");

String get logPrivacyNote => tr("The log holds no positions, passwords or Bluetooth addresses. It names your phone model and your receiver.");

/// The line Mark problem writes, easy to find in a long log.
const String markLine = "=== MARKED BY THE PERSON: problem seen here ===";

const String issuesNewUrl = "https://github.com/ykasidit/bluetooth_gnss/issues/new";

/// Longest encoded issue body: GitHub refuses very long new-issue URLs.
const int issueBodyMax = 6000;

Future<String> appVersion() async {
  try {
    final p = await PackageInfo.fromPlatform();
    return "${p.version}+${p.buildNumber}";
  } catch (e) {
    return "?";
  }
}

/// The last process-start block in [lines] (version, device, Android, permissions), or none.
List<String> startHeader(List<String> lines) {
  for (var i = lines.length - 1; i >= 0; i--) {
    if (lines[i].contains("=== ") && lines[i].contains(" process start ")) {
      return lines.skip(i).take(8).takeWhile((l) => l.contains(":start: ")).toList();
    }
  }
  return const [];
}

/// How far back from the shown tail [lastHeaderBefore] looks before it takes the file's head.
const int headerScanMax = 32 * 1024 * 1024;

/// The last process-start block that begins before [end] in the file: read backwards in chunks
/// up to [headerScanMax], else the file's first header.
Future<List<String>> lastHeaderBefore(RandomAccessFile raf, int end) async {
  const chunk = 1024 * 1024;
  const pat = " process start ";
  var hi = end;
  final lo = end > headerScanMax ? end - headerScanMax : 0;
  while (hi > lo) {
    final from = hi - chunk > lo ? hi - chunk : lo;
    final readEnd = hi + pat.length < end ? hi + pat.length : end;
    await raf.setPosition(from);
    final b = await raf.read(readEnd - from);
    final text = latin1.decode(b); // one char per byte: indexes are file offsets
    for (var i = text.lastIndexOf(pat); i >= 0; i = i > 0 ? text.lastIndexOf(pat, i - 1) : -1) {
      final at = from + i;
      final start = at > 512 ? at - 512 : 0;
      await raf.setPosition(start);
      var lines = utf8.decode(await raf.read(8192 + 512), allowMalformed: true).split("\n");
      if (start > 0) lines = lines.skip(1).toList();
      final h = startHeader(lines.take(lines.length > 1 ? lines.length - 1 : lines.length).toList());
      if (h.isNotEmpty) return h;
    }
    hi = from;
  }
  await raf.setPosition(0);
  return startHeader(utf8.decode(await raf.read(8192), allowMalformed: true).split("\n"));
}

/// Longest log line the issue carries; a longer one is cut, so it cannot push the rest out.
const int issueLineMax = 300;

String _issueLine(String l) => l.length <= issueLineMax ? l : "${l.substring(0, issueLineMax)}... (${l.length - issueLineMax} more chars)";

/// Lines before the person's mark carried with it, so the issue shows what led to it.
const int markContext = 20;

/// A new-issue link: the template, the log's start header, the last "Mark problem" with the
/// lines before it, and as many of the log's last lines as fit.
/// [header] is the file's own start header, for a long session whose lines no longer hold it.
String issueUrl(String version, List<String> lines, {int maxEncoded = issueBodyMax, List<String> header = const []}) {
  var head = startHeader(lines);
  if (head.isEmpty) {
    head = header;
  }
  String body(List<String> block, List<String> tail) =>
      "**What happened?**\n\n(please describe: what you did, what you expected, what you saw)\n\n"
      "**App** $version\n\n<details><summary>Log: start header${block.isEmpty ? "" : ", the marked moment"} and last ${tail.length} lines</summary>\n\n```\n"
      "${[
        ...head.map(_issueLine),
        if (head.isNotEmpty) "...",
        ...block,
        if (block.isNotEmpty) "...",
        ...tail
      ].join("\n")}\n```\n</details>\n";
  bool fits(List<String> block, List<String> tail) => Uri.encodeComponent(body(block, tail)).length <= maxEncoded;

  final mark = lines.lastIndexWhere((l) => l.contains(markLine));
  // the mark and the lines before it, in at most half the room
  final block = <String>[];
  if (mark >= 0) {
    for (var i = mark; i >= 0 && i >= mark - markContext; i--) {
      block.insert(0, _issueLine(lines[i]));
      if (Uri.encodeComponent(body(block, const [])).length > maxEncoded ~/ 2) {
        block.removeAt(0);
        break;
      }
    }
  }
  final tail = <String>[];
  for (var i = lines.length - 1; i > mark; i--) {
    tail.insert(0, _issueLine(lines[i]));
    if (!fits(block, tail)) {
      tail.removeAt(0);
      return _issue(version, body(block, tail));
    }
  }
  // everything after the mark fits: the mark joins the tail, which goes on before it
  tail.insertAll(0, block);
  for (var i = mark - block.length; i >= 0; i--) {
    tail.insert(0, _issueLine(lines[i]));
    if (!fits(const [], tail)) {
      tail.removeAt(0);
      break;
    }
  }
  return _issue(version, body(const [], tail));
}

String _issue(String version, String body) =>
    "$issuesNewUrl?title=${Uri.encodeComponent("Problem in $version: ")}&body=${Uri.encodeComponent(body)}";

class LogViewerXtermPage extends StatefulWidget {
  final String filePath;
  final Duration pollInterval;

  const LogViewerXtermPage({
    super.key,
    required this.filePath,
    this.pollInterval = const Duration(milliseconds: 500),
  });

  @override
  State<LogViewerXtermPage> createState() => _LogViewerXtermPageState();
}

class _LogViewerXtermPageState extends State<LogViewerXtermPage> {
  late Terminal terminal;
  late TerminalController terminalController;
  final ScrollController _scrollController = ScrollController();

  File? _file;
  RandomAccessFile? _raf;
  bool _rafBusy = false; // an operation of the poll is pending on _raf: it cannot be closed now
  Timer? _timer; // one-shot, re-armed after each poll: polls never overlap
  bool _disposed = false;

  int _pos = 0;
  bool _midLine = false; // the first read starts inside a line: drop that part

  String _search = "";
  bool _filterOnly = false;
  bool _follow = true;

  final List<String> _allLines = []; // at most maxLines
  List<String> _fileHeader = const []; // the file's own start header (read at open)

  static const int maxLines = 10000;

  void addLine(String line) {
    _allLines.add(line);
  }

  // once per poll, not per line: removeAt(0) per line moved 10000 entries each time
  void _trimLines() {
    if (_allLines.length > maxLines) {
      _allLines.removeRange(0, _allLines.length - maxLines);
    }
  }

  @override
  void initState() {
    super.initState();

    terminal = Terminal(maxLines: maxLines);
    terminal.setLineFeedMode(true); // "\n" = newline + return
    terminalController = TerminalController();

    _file = File(widget.filePath);
    unawaited(_initFile());
    // a share the app was killed in left its file
    unawaited(clearShareDir(path.dirname(widget.filePath)));
  }

  Future<void> _initFile() async {
    if (!await _file!.exists()) {
      await _file!.create(recursive: true);
    }

    final raf = await _file!.open();
    if (_disposed) {
      await raf.close();
      return;
    }
    _raf = raf;

    final len = await _file!.length();
    _pos = firstReadStart(len);
    _midLine = _pos > 0;
    final tailStart = _pos;
    await _poll();
    if (tailStart > 0 && !_disposed && _fileHeader.isEmpty) {
      // a long session: the start header is before the tail the page shows; the file holds
      // every process since it was last cut, so take the last header, not the first (L13-D1).
      // Its own handle: the poll timer moves _raf's position.
      final scan = await _file!.open();
      try {
        _fileHeader = await lastHeaderBefore(scan, tailStart);
      } finally {
        await scan.close();
      }
    }
  }

  void _arm() {
    if (!_disposed) {
      _timer = Timer(widget.pollInterval, () => unawaited(_poll()));
    }
  }

  Future<void> _poll() async {
    try {
      await _pollAppend();
    } catch (e) {
      // the trace file can be restarted or cleared under us: the next poll reads again
    }
    _arm();
  }

  Future<void> _pollAppend() async {
    final len = await _file!.length();
    _pos = nextReadStart(len, _pos);
    if (len <= _pos) return;

    final raf = _raf;
    if (_disposed || raf == null) return;
    final readLen = len - _pos;
    final List<int> bytes;
    _rafBusy = true;
    try {
      await raf.setPosition(_pos);
      bytes = await raf.read(readLen);
    } finally {
      _rafBusy = false;
      if (_disposed) unawaited(_closeRaf()); // the page was left during the read (R15-A1)
    }
    _pos = len;
    if (_disposed) return;

    final chunk = utf8.decode(bytes, allowMalformed: true);
    final lines = chunk.split('\n');
    if (_midLine) {
      _midLine = false;
      lines.removeAt(0);
    }

    final before = _allLines.length;
    for (var raw in lines) {
      if (raw.trim().isEmpty) continue;

      final line = raw;
      addLine(line);

      if (_lineMatches(line)) {
        if (_follow) {
          terminal.write(_highlight(line) + '\n');
        }
      }
    }
    // the newest start header the page has read wins: the issue's header must be the process
    // that wrote its lines, even when 10000 lines later it is trimmed away (L14-D1/D2); the 8
    // lines before cover a header split across two polls
    final from = before > 8 ? before - 8 : 0;
    final h = startHeader(_allLines.sublist(from));
    if (h.isNotEmpty) _fileHeader = h;
    _trimLines();
  }

  bool _lineMatches(String line) {
    if (!_filterOnly) return true;
    if (_search.isEmpty) return false;
    return line.toLowerCase().contains(_search.toLowerCase());
  }

  String _highlight(String line) {
    if (_search.isEmpty) return line;

    final lower = line.toLowerCase();
    final q = _search.toLowerCase();
    if (lower.length != line.length || q.length != _search.length) {
      return line; // lowercasing changed the length (e.g. U+0130): indexes would not match
    }
    int start = 0;
    final buf = StringBuffer();

    while (true) {
      final idx = lower.indexOf(q, start);
      if (idx < 0) {
        buf.write(line.substring(start));
        break;
      }

      buf.write(line.substring(start, idx));
      buf.write('\x1B[43;30m');
      buf.write(line.substring(idx, idx + _search.length));
      buf.write('\x1B[0m');

      start = idx + _search.length;
    }

    return buf.toString();
  }

  void _rebuildVisible() {
    // the scrollback too: ESC[2J alone left every old line above the new view
    terminal.buffer.clear();
    terminal.setCursor(0, 0);

    for (var line in _allLines) {
      if (_lineMatches(line)) {
        terminal.write(_highlight(line) + '\n');
      }
    }
  }

  @override
  void dispose() {
    _disposed = true;
    _cancelPack?.call();
    _timer?.cancel();
    if (!_rafBusy) unawaited(_closeRaf()); // else the read in flight closes it
    super.dispose();
  }

  Future<void> _closeRaf() async {
    final raf = _raf;
    _raf = null;
    try {
      await raf?.close();
    } catch (e) {
      // nothing to do for a handle that would not close
    }
  }

  Future<void> _copySelection() async {
    final sel = terminalController.selection;
    if (sel == null) return;

    final text = terminal.buffer.getText(sel);
    await Clipboard.setData(ClipboardData(text: text));
    terminalController.clearSelection();
  }

  Future<void> _shareSelection() async {
    final sel = terminalController.selection;
    if (sel == null) return;
    final text = terminal.buffer.getText(sel);
    try {
      await Share.share(text, subject: "Bluetooth GNSS log lines");
    } catch (e) {
      final t = errorLogText("log: could not share the selected lines: ${shareFailText(e)}");
      if (t != null) dlog(t);
    }
  }

  /// Cancels the gzip in flight (dispose, Cancel, Back); null when none runs.
  void Function()? _cancelPack;

  /// The whole trace as one .txt.gz through Android's share sheet; the file is removed when
  /// the share returns.
  Future<void> _sendFile(String version) async {
    if (_cancelPack != null) return; // one at a time
    final logDir = path.dirname(widget.filePath);
    var stage = "size";
    void fail(String msg) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(duration: const Duration(seconds: 10), content: Text(msg)));
      }
    }

    final progress = ValueNotifier<int>(0);
    var dialogUp = false;
    try {
      final len = await File(widget.filePath).length();
      stage = "space";
      final free = await usableBytes(logDir);
      if (!gzipRoomOk(free, len)) {
        dlog("log: not enough free space to pack the log (${free >> 20} MB free, about ${gzipEstimate(len) >> 20} MB needed)");
        fail(tr("Not enough free space on this phone to pack the log (about {len} MB needed). Free some space, or use Open a GitHub issue.", {"len": (2 * gzipEstimate(len) >> 20) + 1}));
        return;
      }
      stage = "pack";
      final dir = await freshShareDir(logDir);
      final name = gzipLogName(version, DateTime.now());
      final dst = path.join(dir.path, name);
      final job = gzipInIsolate(widget.filePath, dst, len, onProgress: (d) => progress.value = d);
      _cancelPack = job.cancel;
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
                    title: Text(tr("Preparing the log file")),
                    content: ValueListenableBuilder<int>(
                        valueListenable: progress,
                        builder: (c, d, _) => Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.start, children: [
                              Text(tr("Compressing the log: {d} of {len} MB", {"d": d >> 20, "len": len >> 20})),
                              const SizedBox(height: 12),
                              LinearProgressIndicator(value: len > 0 ? d / len : null),
                            ])),
                    actions: [TextButton(onPressed: job.cancel, child: Text(tr("Cancel")))],
                  ),
                )).whenComplete(() => dialogUp = false));
      }
      try {
        await job.done;
      } finally {
        _cancelPack = null;
        if (dialogUp && mounted) {
          Navigator.of(context, rootNavigator: true).pop();
        }
      }
      if (!mounted) return;
      stage = "share";
      await Share.shareXFiles([XFile(dst, mimeType: "application/gzip", name: name)],
          subject: "Bluetooth GNSS $version log (gzip-compressed text)",
          text: "Bluetooth GNSS $version log: the app's trace file, gzip-compressed text (.txt.gz, opens in any zip viewer). "
              "What happened: ");
    } on LogShareCancelled {
      dlog("log: sending the log file cancelled");
    } catch (e) {
      final t = errorLogText("log: could not send the log file at $stage: ${shareFailText(e)}");
      if (t != null) dlog(t);
      fail(tr("Could not send the log file. Try Open a GitHub issue, or copy lines from the log."));
    } finally {
      // progress is not disposed: the dialog's exit animation may still listen to it
      await clearShareDir(logDir);
    }
  }

  Future<void> _mark() async {
    dlog(markLine);
    await toastTr("Marked. Now tap Report to send the log.");
  }

  Future<void> _confirmClear() async {
    final ok = await showDialog<bool>(
        context: context,
        builder: (c) => AlertDialog(
              title: Text(tr("Delete the log?")),
              content:
                  Text(tr("The steps recorded so far are deleted from this phone. Send the log first if you want to report a problem.")),
              actions: [
                TextButton(onPressed: () => Navigator.pop(c, false), child: Text(tr("Cancel"))),
                TextButton(onPressed: () => Navigator.pop(c, true), child: Text(tr("Delete"))),
              ],
            ));
    if (ok != true || !mounted) {
      return;
    }
    final ret = await clearTraceFile();
    await (ret ? toastTr("Log deleted") : toastTr("Could not delete the log"));
    if (ret && mounted) {
      // the header the page held stays for reports (Java writes it back to the file too)
      final held = startHeader(_allLines);
      if (held.isNotEmpty) {
        _fileHeader = held;
      }
      _pos = 0;
      _allLines.clear();
      _follow = true;
      _rebuildVisible();
      setState(() {});
    }
  }

  Future<void> _report() async {
    // the choices first, the note after: on a phone on its side the sheet scrolls
    final choice = await showModalBottomSheet<String>(
        context: context,
        isScrollControlled: true,
        builder: (c) => SafeArea(
                child: SingleChildScrollView(
              child: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.start, children: [
                Padding(
                  padding: EdgeInsets.fromLTRB(16, 12, 16, 0),
                  child: Text(tr("Report a problem"), style: TextStyle(fontSize: 18, fontWeight: FontWeight.w600)),
                ),
                ListTile(
                  leading: const Icon(Icons.bug_report_outlined),
                  title: Text(tr("Open a GitHub issue")),
                  subtitle: Text(tr("Needs a GitHub account. The end of the log is filled in; you see it before sending.")),
                  onTap: () => Navigator.pop(c, "github"),
                ),
                ListTile(
                  leading: const Icon(Icons.share_outlined),
                  title: Text(tr("Send the log file")),
                  subtitle: Text(tr("By email or any other app on this phone. The whole log, compressed (.txt.gz).")),
                  onTap: () => Navigator.pop(c, "file"),
                ),
                Padding(
                  padding: const EdgeInsets.fromLTRB(16, 0, 16, 12),
                  child: Text(logPrivacyNote),
                ),
              ]),
            )));
    if (!mounted || choice == null) {
      return;
    }
    dlog("log: report via $choice");
    final version = await appVersion();
    if (choice == "github") {
      final url = issueUrl(version, _allLines, header: _fileHeader);
      if (!await launchUrl(Uri.parse(url), mode: LaunchMode.externalApplication) && mounted) {
        dlog("log: could not open the issue link (no app took it)");
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text(tr("Could not open the browser. Use Send the log file instead."))));
      }
    } else {
      await _sendFile(version);
    }
  }

  @override
  Widget build(BuildContext context) {
    final small = Theme.of(context).textTheme.bodySmall;
    // the controls scroll in at most half the height: a phone on its side with the keyboard
    // open, or large text, never overflows and always keeps room for the log
    return LayoutBuilder(
        builder: (context, box) => Column(children: [
              ConstrainedBox(
                  constraints: BoxConstraints(maxHeight: box.maxHeight / 2),
                  child: SingleChildScrollView(
                      child: Column(mainAxisSize: MainAxisSize.min, children: [
                    // ---------- WHAT THIS IS ----------
                    Padding(
                      padding: const EdgeInsets.fromLTRB(10, 8, 10, 0),
                      child: Text(logPurpose, style: small),
                    ),
                    // ---------- ACTIONS ----------
                    Padding(
                      padding: const EdgeInsets.fromLTRB(6, 6, 6, 0),
                      child: Wrap(spacing: 8, runSpacing: 4, crossAxisAlignment: WrapCrossAlignment.center, children: [
                        FilledButton.icon(onPressed: _report, icon: const Icon(Icons.send_outlined), label: Text(tr("Report"))),
                        OutlinedButton.icon(onPressed: _mark, icon: const Icon(Icons.flag_outlined), label: Text(tr("Mark problem"))),
                        IconButton(icon: const Icon(Icons.delete_outline), tooltip: tr("Delete the log"), onPressed: _confirmClear),
                      ]),
                    ),
                    // ---------- SEARCH / VIEW ----------
                    Padding(
                      padding: const EdgeInsets.all(6),
                      child: Row(
                        children: [
                          Expanded(
                            child: TextField(
                              decoration: InputDecoration(
                                labelText: tr("Search"),
                                isDense: true,
                                border: OutlineInputBorder(),
                              ),
                              onChanged: (v) {
                                _search = v;
                                _rebuildVisible();
                                setState(() {});
                              },
                            ),
                          ),
                          IconButton(
                            isSelected: _filterOnly,
                            icon: const Icon(Icons.filter_alt_outlined),
                            selectedIcon: const Icon(Icons.filter_alt),
                            tooltip: _filterOnly ? tr("Showing matching lines only") : tr("Show matching lines only"),
                            onPressed: () {
                              _filterOnly = !_filterOnly;
                              _rebuildVisible();
                              setState(() {});
                            },
                          ),
                          IconButton(
                            isSelected: _follow,
                            icon: const Icon(Icons.pause_outlined),
                            selectedIcon: const Icon(Icons.vertical_align_bottom),
                            tooltip: _follow ? tr("Following new lines (tap to pause)") : tr("Paused (tap to follow new lines)"),
                            onPressed: () {
                              final v = !_follow;
                              setState(() => _follow = v);
                              if (v) {
                                _rebuildVisible(); // the lines that came while paused
                                _scrollToBottom();
                              }
                            },
                          ),
                          ListenableBuilder(
                            listenable: terminalController,
                            builder: (context, _) {
                              final hasSelection = terminalController.selection != null;
                              return Row(mainAxisSize: MainAxisSize.min, children: [
                                IconButton(
                                  icon: const Icon(Icons.copy),
                                  onPressed: hasSelection ? _copySelection : null,
                                  tooltip: tr("Copy selection"),
                                ),
                                IconButton(
                                  icon: const Icon(Icons.share),
                                  onPressed: hasSelection ? _shareSelection : null,
                                  tooltip: tr("Share selection"),
                                ),
                              ]);
                            },
                          ),
                        ],
                      ),
                    ),
                  ]))),

              // ---------- TERMINAL ----------
              Expanded(
                child: TerminalView(
                  terminal,
                  controller: terminalController,
                  autofocus: false,
                  backgroundOpacity: 1.0,
                  textStyle: TerminalStyle.fromTextStyle(const TextStyle(fontSize: 10)),
                  readOnly: true,
                  scrollController: _scrollController,
                  // Desktop right-click = copy/paste like official example
                  onSecondaryTapDown: (details, cell) async {
                    final selection = terminalController.selection;
                    if (selection != null) {
                      final text = terminal.buffer.getText(selection);
                      terminalController.clearSelection();
                      await Clipboard.setData(ClipboardData(text: text));
                    } else {
                      final data = await Clipboard.getData('text/plain');
                      if (data?.text != null) {
                        terminal.paste(data!.text!);
                      }
                    }
                  },
                ),
              ),
            ]));
  }

  void _scrollToBottom() {
    // 3. Ensure the scroll happens after the new content has been built and sized
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (_scrollController.hasClients) {
        _scrollController.animateTo(
          _scrollController.position.maxScrollExtent,
          duration: const Duration(milliseconds: 300),
          curve: Curves.easeOut,
        );
        // Use jumpTo for instant scrolling:
        // _scrollController.jumpTo(_scrollController.position.maxScrollExtent);
      }
    });
  }
}
