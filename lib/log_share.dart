// The log file share: the whole trace as one gzip file (.txt.gz opens in any zip viewer and
// shows it is text; a 100 MB trace becomes about 7 MB). Compressed in its own isolate.
import 'dart:async';
import 'dart:io';
import 'dart:isolate';

import 'package:bluetooth_gnss/channels.dart';
import 'package:path/path.dart' as path;

/// Subfolder of the logs dir that holds the one file being shared.
const String shareCacheDir = "share_tmp";

/// Trace text gzips to 7-14 %; this is the estimate the free-space check doubles.
int gzipEstimate(int len) => len ~/ 6 + 4096;

/// Enough free space: unknown (< 0) lets the write try and report its own failure.
bool gzipRoomOk(int freeBytes, int len) => freeBytes < 0 || freeBytes >= 2 * gzipEstimate(len);

String _two(int v) => v.toString().padLeft(2, "0");

/// `bluetooth_gnss_log_<version>_<yyyyMMdd-HHmm>.txt.gz`; the version keeps only safe characters.
String gzipLogName(String version, DateTime t) {
  final v = version.replaceAll(RegExp(r"[^0-9A-Za-z.+-]"), "_");
  return "bluetooth_gnss_log_${v}_${t.year}${_two(t.month)}${_two(t.day)}-${_two(t.hour)}${_two(t.minute)}.txt.gz";
}

class LogShareCancelled implements Exception {
  const LogShareCancelled();
  @override
  String toString() => "LogShareCancelled";
}

/// What a failure is in the trace: its kind and OS error code only (a message can carry a path).
String shareFailText(Object e) {
  if (e is FileSystemException) {
    final code = e.osError?.errorCode;
    return "FileSystemException${code == null ? "" : " errno $code"}";
  }
  return e.runtimeType.toString();
}

class _Parts implements Sink<List<int>> {
  final List<List<int>> parts = [];
  @override
  void add(List<int> data) => parts.add(data);
  @override
  void close() {}
}

/// Gzips the first [len] bytes of [src] into [dst] (the trace keeps growing: the share is the
/// file as it was at the tap). [cancelled] is asked before each chunk; a cancel or a failure
/// deletes [dst]. Returns the bytes written.
Future<int> gzipFileTo(String src, String dst, int len,
    {void Function(int done)? onProgress, bool Function()? cancelled}) async {
  final out = await File(dst).open(mode: FileMode.write);
  var written = 0;
  try {
    final parts = _Parts();
    final enc = gzip.encoder.startChunkedConversion(parts);
    Future<void> drain() async {
      for (final p in parts.parts) {
        await out.writeFrom(p);
        written += p.length;
      }
      parts.parts.clear();
    }

    var done = 0;
    await for (final chunk in File(src).openRead(0, len)) {
      if (cancelled?.call() ?? false) {
        throw const LogShareCancelled();
      }
      enc.add(chunk);
      done += chunk.length;
      await drain();
      onProgress?.call(done);
    }
    if (done != len) {
      throw FileSystemException("short read", src);
    }
    enc.close();
    await drain();
    await out.close();
    return written;
  } catch (e) {
    try {
      await out.close();
    } catch (_) {}
    try {
      await File(dst).delete();
    } catch (_) {}
    rethrow;
  }
}

/// [gzipFileTo] in its own isolate. Progress comes back once per read (64 KB);
/// [cancel] stops the worker at its next read.
({Future<int> done, void Function() cancel}) gzipInIsolate(String src, String dst, int len, {void Function(int done)? onProgress}) {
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
  Future<int> run() async {
    try {
      return await _spawn(src, dst, len, fromWorker.sendPort);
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
Future<int> _spawn(String src, String dst, int len, SendPort reply) => Isolate.run(() => _worker(src, dst, len, reply));

Future<int> _worker(String src, String dst, int len, SendPort reply) async {
  final rx = ReceivePort();
  var stop = false;
  rx.listen((_) => stop = true);
  reply.send(rx.sendPort);
  try {
    return await gzipFileTo(src, dst, len, onProgress: reply.send, cancelled: () => stop);
  } finally {
    rx.close();
  }
}

/// The logs dir's share folder, emptied: never more than one file waits there.
Future<Directory> freshShareDir(String logDir) async {
  final d = Directory(path.join(logDir, shareCacheDir));
  await clearShareDir(logDir);
  await d.create(recursive: true);
  return d;
}

/// Removes what an earlier share left (a killed app never got to delete it).
Future<void> clearShareDir(String logDir) async {
  final d = Directory(path.join(logDir, shareCacheDir));
  try {
    if (await d.exists()) {
      await d.delete(recursive: true);
    }
  } catch (_) {
    // a file still open elsewhere: the next open tries again
  }
}

/// Free bytes where the share file goes (Java File.getUsableSpace); -1 when unknown.
Future<int> usableBytes(String dir) async {
  try {
    return await methodChannel.invokeMethod<int>('usable_bytes', {"dir": dir}) ?? -1;
  } catch (_) {
    return -1;
  }
}
