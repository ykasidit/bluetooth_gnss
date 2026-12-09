// RINEX 3.04 observation file from a raw receiver data file, made on share (WP18): two streamed
// passes over the file (the header needs every signal first), in its own isolate with Cancel.
// Memory: one read chunk, one UBX frame and the per-signal lock times (bounded by satellites x
// signals), never the file. The rules are in rinex.dart.
import 'dart:io';
import 'dart:isolate';

import 'rinex.dart';
import 'track_export.dart' show TrackExportCancelled;

class RinexStats {
  int epochs = 0, skipped = 0, badChecksum = 0, badEpochs = 0, unknownSignals = 0, phaseClipped = 0;
}

/// No RAWX epoch in the file: nothing to write.
class RinexNoRaw implements Exception {
  const RinexNoRaw();
  @override
  String toString() => "RinexNoRaw";
}

Stream<RawxEpoch> _epochs(String src, RinexStats st, void Function(int) progress, bool Function() cancelled) async* {
  final scan = UbxScan();
  await for (final chunk in File(src).openRead()) {
    if (cancelled()) {
      throw const TrackExportCancelled();
    }
    progress(chunk.length);
    for (final f in ubxFeed(scan, chunk)) {
      if (f.cls != rawxClass || f.id != rawxId) {
        continue;
      }
      final e = rawxDecode(f.payload);
      if (e == null) {
        st.badEpochs++;
        continue;
      }
      yield e;
    }
  }
  st.badChecksum = scan.badChecksum;
}

/// [src] (a raw receiver data file) as RINEX 3.04 observations in [dst]; a failure, a cancel or a
/// file without RAWX deletes [dst]. [onProgress] gets bytes read over both passes.
Future<RinexStats> exportRinex(String src, String dst, DateTime created, {void Function(int done)? onProgress, bool Function()? cancelled}) async {
  final st = RinexStats();
  var done = 0;
  void progress(int n) {
    done += n;
    onProgress?.call(done);
  }

  bool stop() => cancelled?.call() ?? false;
  final scan = RinexScan();
  await for (final e in _epochs(src, st, progress, stop)) {
    rinexScanEpoch(scan, e);
  }
  st.badEpochs = 0; // counted again by the second pass
  if (scan.epochs == 0) {
    throw const RinexNoRaw();
  }
  st.unknownSignals = scan.unknownSignals;
  final sink = File(dst).openWrite();
  try {
    sink.write(rinexHeader(scan, created));
    final w = RinexWrite();
    final buf = StringBuffer();
    await for (final e in _epochs(src, st, progress, stop)) {
      buf.write(rinexEpoch(w, scan, e));
      if (buf.length > 1 << 16) {
        sink.write(buf.toString());
        buf.clear();
        await sink.flush();
      }
    }
    sink.write(buf.toString());
    await sink.flush();
    await sink.close();
    st.epochs = w.epochs;
    st.skipped = w.skipped;
    st.phaseClipped = w.phaseClipped;
    return st;
  } catch (e) {
    try {
      await sink.close();
    } catch (_) {}
    try {
      await File(dst).delete();
    } catch (_) {}
    rethrow;
  }
}

/// The RINEX file's name: the recording's own name with ".obs".
String rinexName(String rawName) => "${rawName.replaceFirst(RegExp(r"_rx\.txt$"), "")}.obs";

/// [exportRinex] in its own isolate; [cancel] stops it at its next chunk.
({Future<RinexStats> done, void Function() cancel}) rinexInIsolate(String src, String dst, DateTime created, {void Function(int done)? onProgress}) {
  final fromWorker = ReceivePort();
  SendPort? toWorker;
  var cancelled = false;
  fromWorker.listen((m) {
    if (m is SendPort) {
      toWorker = m;
      if (cancelled) {
        m.send(true);
      }
    } else if (m is int) {
      onProgress?.call(m);
    }
  });
  Future<RinexStats> run() async {
    try {
      final r = await _spawn(src, dst, created.millisecondsSinceEpoch, fromWorker.sendPort);
      if (r.isEmpty) {
        throw const RinexNoRaw();
      }
      return RinexStats()
        ..epochs = r[0]
        ..skipped = r[1]
        ..badChecksum = r[2]
        ..badEpochs = r[3]
        ..unknownSignals = r[4]
        ..phaseClipped = r[5];
    } finally {
      fromWorker.close();
    }
  }

  return (
    done: run(),
    cancel: () {
      cancelled = true;
      toWorker?.send(true);
    }
  );
}

// top level: the closure sent to the isolate must not capture the ReceivePort (unsendable)
Future<List<int>> _spawn(String src, String dst, int createdMs, SendPort reply) => Isolate.run(() => _worker(src, dst, createdMs, reply));

Future<List<int>> _worker(String src, String dst, int createdMs, SendPort reply) async {
  final rx = ReceivePort();
  var stop = false;
  rx.listen((_) => stop = true);
  reply.send(rx.sendPort);
  try {
    final s = await exportRinex(src, dst, DateTime.fromMillisecondsSinceEpoch(createdMs, isUtc: true), onProgress: reply.send, cancelled: () => stop);
    return [s.epochs, s.skipped, s.badChecksum, s.badEpochs, s.unknownSignals, s.phaseClipped];
  } on RinexNoRaw {
    return const [];
  } finally {
    rx.close();
  }
}

/// The result told after the file is made.
String rinexResultCounts(RinexStats s) =>
    "${s.epochs} epochs, ${s.skipped} out of order, ${s.badChecksum} bad checksums, ${s.badEpochs} damaged RAWX, ${s.unknownSignals} unknown signals";
