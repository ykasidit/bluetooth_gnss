// The settings file loaded from an https link (WP20), the shell around settings_file.dart's
// settingsUrlError / settingsImport / settingsChanges: fetch with a size cap, a timeout and
// https-only redirects, then the same check and confirmation as a picked file. The trace gets the
// outcome kind and a byte count only, never the link (it can carry a key or name a private host).
import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:typed_data' show BytesBuilder;

// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:pref/pref.dart';

import 'channels.dart' show dlog;
import 'l10n.dart';
import 'settings_file.dart';
import 'settings_transfer.dart' show offerSettings, sayResult;

/// A fetch's result: the text, or why not ([why] an English text for tr, [log] the trace's kind).
class SettingsFetch {
  final String? text;
  final String why, log;
  final Map<String, Object> args;
  const SettingsFetch.ok(String this.text)
      : why = "",
        log = "",
        args = const {};
  const SettingsFetch.fail(this.why, this.log, [this.args = const {}]) : text = null;
  bool get ok => text != null;
}

/// Answers a fetch was cut off by the person (no message, logged as "cancelled").
const SettingsFetch fetchCancelled = SettingsFetch.fail("", "cancelled");

typedef SettingsFetcher = Future<SettingsFetch> Function(Uri url, Future<void> cancel);

/// GET [url] (https, checked by the caller), following at most settingsRedirectsMax redirects
/// that stay https, reading at most settingsFileMaxBytes, all within [timeout]. [cancel]
/// completing closes the connection. [client] is for tests (a test certificate).
Future<SettingsFetch> fetchSettingsText(Uri url, Future<void> cancel,
    {HttpClient Function()? client, Duration timeout = settingsFetchTimeout}) async {
  final c = (client ?? HttpClient.new)();
  c.connectionTimeout = timeout;
  var cancelled = false;
  unawaited(cancel.then((_) {
    cancelled = true;
    c.close(force: true);
  }));
  try {
    return await _get(c, url).timeout(timeout);
  } on TimeoutException {
    return SettingsFetch.fail("Not loaded: no answer within {s} s.", "timeout", {"s": timeout.inSeconds});
  } on HandshakeException {
    return cancelled ? fetchCancelled : const SettingsFetch.fail("Not loaded: the secure connection failed (certificate).", "tls");
  } on TlsException {
    return cancelled ? fetchCancelled : const SettingsFetch.fail("Not loaded: the secure connection failed (certificate).", "tls");
  } catch (e) {
    // SocketException, HttpException, a connection closed by Cancel
    return cancelled ? fetchCancelled : SettingsFetch.fail("Not loaded: the server could not be reached.", "network ${e.runtimeType}");
  } finally {
    c.close(force: true);
  }
}

Future<SettingsFetch> _get(HttpClient c, Uri first) async {
  var url = first;
  for (var hop = 0;; hop++) {
    final req = await c.getUrl(url);
    req.followRedirects = false; // each hop is checked: a redirect to http is refused
    req.headers.set(HttpHeaders.acceptHeader, "application/json, text/plain, */*");
    final resp = await req.close();
    if (resp.isRedirect || const {301, 302, 303, 307, 308}.contains(resp.statusCode)) {
      await resp.drain<void>().catchError((_) {});
      final loc = resp.headers.value(HttpHeaders.locationHeader);
      if (hop >= settingsRedirectsMax) return const SettingsFetch.fail("Not loaded: too many redirects.", "redirects");
      final next = loc == null ? null : Uri.tryParse(loc);
      if (next == null) return const SettingsFetch.fail("Not loaded: the server could not be reached.", "redirect without a place");
      url = url.resolveUri(next);
      if (settingsUrlRefusal(url) != null) {
        return const SettingsFetch.fail("Not loaded: the link leads on to a link that is not https.", "redirect to non-https");
      }
      continue;
    }
    if (resp.statusCode != 200) {
      await resp.drain<void>().catchError((_) {});
      return SettingsFetch.fail("Not loaded: the server answered {code}.", "http ${resp.statusCode}", {"code": resp.statusCode});
    }
    if (resp.contentLength > settingsFileMaxBytes) {
      await resp.drain<void>().catchError((_) {});
      return const SettingsFetch.fail("Not imported: the file is larger than 1 MB.", "too big");
    }
    final bytes = BytesBuilder(copy: false);
    await for (final chunk in resp) {
      bytes.add(chunk);
      if (bytes.length > settingsFileMaxBytes) return const SettingsFetch.fail("Not imported: the file is larger than 1 MB.", "too big");
    }
    try {
      return SettingsFetch.ok(utf8.decode(bytes.takeBytes()));
    } on FormatException {
      return const SettingsFetch.fail("Not loaded: the answer is not text.", "not utf-8");
    }
  }
}

/// Settings > Settings file > "Load from a link": the link, the fetch (Cancel), then the file's
/// check and the confirmation that names what changes. [fetch] is for tests.
Future<void> loadSettingsFromLink(BuildContext context, {SettingsFetcher fetch = fetchSettingsText}) async {
  final p = PrefService.of(context, listen: false);
  final url = await showDialog<Uri>(context: context, builder: (context) => const _LinkDialog());
  if (url == null || !context.mounted) return;
  final cancel = Completer<void>();
  final got = Completer<SettingsFetch>();
  unawaited(fetch(url, cancel.future).then(got.complete, onError: (Object e) {
    got.complete(SettingsFetch.fail("Not loaded: the server could not be reached.", "error ${e.runtimeType}"));
  }));
  // the progress dialog is closed once: by the answer or by Cancel, whichever comes first
  var open = true;
  final nav = Navigator.of(context);
  unawaited(got.future.then((r) {
    if (!open) return;
    open = false;
    nav.pop(r);
  }));
  final r = await showDialog<SettingsFetch>(
    context: context,
    barrierDismissible: false,
    builder: (context) {
      return PopScope(
        canPop: false,
        child: AlertDialog(
          title: Text(tr("Loading settings")),
          scrollable: true,
          content: Column(mainAxisSize: MainAxisSize.min, children: [
            const LinearProgressIndicator(),
            const SizedBox(height: 12),
            Text(tr("Nothing changes until you have seen what the file holds.")),
          ]),
          actions: [
            TextButton(
              key: const ValueKey("settings_link_cancel"),
              onPressed: () {
                if (!open) return;
                open = false;
                Navigator.of(context).pop(fetchCancelled);
              },
              child: Text(tr("Cancel")),
            ),
          ],
        ),
      );
    },
  );
  open = false;
  if (!cancel.isCompleted) cancel.complete();
  if (r == null || r.log == "cancelled") {
    dlog("settings: link not loaded (cancelled)");
    return;
  }
  if (!context.mounted) return;
  if (!r.ok) {
    dlog("settings: link not loaded (${r.log})");
    sayResult(context, tr(r.why, r.args));
    return;
  }
  dlog("settings: link loaded (${utf8.encode(r.text!).length} bytes)");
  await offerSettings(context, p, settingsImport(r.text!), source: "link");
}

class _LinkDialog extends StatefulWidget {
  const _LinkDialog();
  @override
  State<_LinkDialog> createState() => _LinkDialogState();
}

class _LinkDialogState extends State<_LinkDialog> {
  final _c = TextEditingController();
  String? _error;

  @override
  void dispose() {
    _c.dispose();
    super.dispose();
  }

  void _go() {
    final why = settingsUrlError(_c.text);
    if (why != null) {
      setState(() => _error = tr(why));
      return;
    }
    Navigator.of(context).pop(settingsUrlOf(_c.text));
  }

  @override
  Widget build(BuildContext context) {
    return AlertDialog(
      title: Text(tr("Load settings from a link")),
      scrollable: true,
      content: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.start, children: [
        Text(tr("A settings file exported by this app, at an https link (for example from your organisation). It is checked whole and shown before anything changes.")),
        TextField(
          key: const ValueKey("settings_link_field"),
          controller: _c,
          keyboardType: TextInputType.url,
          autocorrect: false,
          decoration: InputDecoration(hintText: "https://", errorText: _error, errorMaxLines: 3),
          onSubmitted: (_) => _go(),
        ),
      ]),
      actions: [
        TextButton(onPressed: () => Navigator.of(context).pop(), child: Text(tr("Cancel"))),
        TextButton(key: const ValueKey("settings_link_go"), onPressed: _go, child: Text(tr("Load"))),
      ],
    );
  }
}
