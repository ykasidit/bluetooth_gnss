// WP20: the real fetch (settings_link.dart fetchSettingsText) against an https server on
// loopback with a throwaway self-signed certificate. Plain tests only: a testWidgets binding in
// this file would replace HttpClient with a mock that answers 400.
import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:bluetooth_gnss/settings_file.dart';
import 'package:bluetooth_gnss/settings_link.dart';
import 'package:flutter_test/flutter_test.dart';

// Self-signed test certificate for localhost / 127.0.0.1 made with openssl for this test only;
// it protects nothing.
const _cert = """-----BEGIN CERTIFICATE-----
MIIBmzCCAUGgAwIBAgIUGXnHf1lqto3f6e+lwJlP+YNE8s4wCgYIKoZIzj0EAwIw
FDESMBAGA1UEAwwJbG9jYWxob3N0MCAXDTI2MTIwOTAzMDYwOFoYDzIxMjYxMTE1
MDMwNjA4WjAUMRIwEAYDVQQDDAlsb2NhbGhvc3QwWTATBgcqhkjOPQIBBggqhkjO
PQMBBwNCAAQIYff2pOtj0O0B3CQL9ib77HaP0GeLXYYuK6OUKbY2Upsfg1qQTbSy
zAc81b9fiUha03uxcY/a9tOws4oDuxr8o28wbTAdBgNVHQ4EFgQUe3eV1kqi+0Xs
JmmGDX3FAxpGmm4wHwYDVR0jBBgwFoAUe3eV1kqi+0XsJmmGDX3FAxpGmm4wDwYD
VR0TAQH/BAUwAwEB/zAaBgNVHREEEzARgglsb2NhbGhvc3SHBH8AAAEwCgYIKoZI
zj0EAwIDSAAwRQIgAOgjj1kmB/mMdeRwHBuLwGQmJKbQ9ogRPTd+00dzv4UCIQDq
0gqqeZ7aXS1qL+fDAIn5DOELk/sl4kS6gtr0F0E/rg==
-----END CERTIFICATE-----
""";
const _key = """-----BEGIN PRIVATE KEY-----
MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQg39vwBstuccE7HOFQ
Cdr5vVPZzll0feHd56f2OySJR5mhRANCAAQIYff2pOtj0O0B3CQL9ib77HaP0GeL
XYYuK6OUKbY2Upsfg1qQTbSyzAc81b9fiUha03uxcY/a9tOws4oDuxr8
-----END PRIVATE KEY-----
""";

final String goodFile = jsonEncode({
  "app": settingsFileApp,
  "kind": settingsFileKind,
  "version": 1,
  "settings": {"speed_unit": "mph"},
});

HttpClient trusting() => HttpClient(context: SecurityContext(withTrustedRoots: false)..setTrustedCertificatesBytes(utf8.encode(_cert)));

void main() {
  late HttpServer server;
  late Uri base;
  late Map<String, Future<void> Function(HttpRequest)> routes;

  setUp(() async {
    final ctx = SecurityContext()
      ..useCertificateChainBytes(utf8.encode(_cert))
      ..usePrivateKeyBytes(utf8.encode(_key));
    server = await HttpServer.bindSecure(InternetAddress.loopbackIPv4, 0, ctx);
    base = Uri.parse("https://localhost:${server.port}");
    routes = {};
    server.listen((req) async {
      final h = routes[req.uri.path];
      if (h == null) {
        req.response.statusCode = 404;
        await req.response.close();
        return;
      }
      try {
        await h(req);
      } catch (_) {}
    });
  });
  tearDown(() => server.close(force: true));

  Future<SettingsFetch> get(String p, {Duration timeout = settingsFetchTimeout, Future<void>? cancel}) =>
      fetchSettingsText(base.resolve(p), cancel ?? Completer<void>().future, client: trusting, timeout: timeout);

  test('a settings file over https is read and passes the same check', () async {
    routes["/s.json"] = (r) async {
      r.response.headers.contentType = ContentType.json;
      r.response.write(goodFile);
      await r.response.close();
    };
    final f = await get("/s.json");
    expect(f.ok, isTrue, reason: f.log);
    expect(settingsImport(f.text!).values, {"speed_unit": "mph"});
  });

  test('a https redirect is followed, at most three', () async {
    routes["/a"] = (r) => r.response.redirect(base.resolve("/b"));
    routes["/b"] = (r) => r.response.redirect(base.resolve("/s.json"), status: 307);
    routes["/s.json"] = (r) async {
      r.response.write(goodFile);
      await r.response.close();
    };
    expect((await get("/a")).ok, isTrue);
    for (var i = 0; i < 5; i++) {
      routes["/loop$i"] = (r) => r.response.redirect(base.resolve("/loop${i + 1}"));
    }
    final f = await get("/loop0");
    expect(f.ok, isFalse);
    expect(f.log, "redirects");
  });

  test('a redirect to http or to a link with a password is not followed', () async {
    var plainAsked = false;
    final plain = await HttpServer.bind(InternetAddress.loopbackIPv4, 0);
    addTearDown(() => plain.close(force: true));
    plain.listen((r) async {
      plainAsked = true;
      r.response.write(goodFile);
      await r.response.close();
    });
    routes["/down"] = (r) => r.response.redirect(Uri.parse("http://127.0.0.1:${plain.port}/s.json"));
    final f = await get("/down");
    expect(f.ok, isFalse);
    expect(f.log, "redirect to non-https");
    expect(plainAsked, isFalse, reason: "the http address is never asked");
    routes["/cred"] = (r) => r.response.redirect(Uri.parse("https://u:p@localhost:${server.port}/s.json"));
    expect((await get("/cred")).log, "redirect to non-https");
  });

  test('not 200, too big (declared or streamed), not text', () async {
    routes["/gone"] = (r) async {
      r.response.statusCode = 410;
      await r.response.close();
    };
    final gone = await get("/gone");
    expect(gone.log, "http 410");
    expect(gone.args["code"], 410);
    expect((await get("/nothing")).log, "http 404");

    routes["/big"] = (r) async {
      r.response.contentLength = settingsFileMaxBytes + 1;
      r.response.add(List.filled(settingsFileMaxBytes + 1, 0x20));
      await r.response.close();
    };
    expect((await get("/big")).log, "too big");
    routes["/chunked"] = (r) async {
      // no length given: counted while read
      for (var i = 0; i < 20; i++) {
        r.response.add(List.filled(100 * 1024, 0x20));
        await r.response.flush();
      }
      await r.response.close();
    };
    expect((await get("/chunked")).log, "too big");
    routes["/exact"] = (r) async {
      r.response.add(utf8.encode(goodFile.padRight(settingsFileMaxBytes)));
      await r.response.close();
    };
    expect((await get("/exact")).ok, isTrue, reason: "1 MB itself is taken");

    routes["/bin"] = (r) async {
      r.response.add([0xff, 0xfe, 0x00, 0xc3]);
      await r.response.close();
    };
    expect((await get("/bin")).log, "not utf-8");
  });

  test('a server that never answers ends at the timeout; Cancel ends at once', () async {
    final held = <HttpRequest>[];
    routes["/slow"] = (r) async => held.add(r); // never answered
    final sw = Stopwatch()..start();
    final f = await get("/slow", timeout: const Duration(milliseconds: 400));
    expect(f.log, "timeout");
    expect(sw.elapsedMilliseconds, lessThan(5000));

    final cancel = Completer<void>();
    final fut = get("/slow", cancel: cancel.future);
    await Future<void>.delayed(const Duration(milliseconds: 100));
    sw.reset();
    cancel.complete();
    final c = await fut;
    expect(c.log, "cancelled");
    expect(sw.elapsedMilliseconds, lessThan(2000));
    for (final r in held) {
      unawaited(r.response.close().catchError((_) {}));
    }
  });

  test('a certificate the phone does not trust is refused', () async {
    routes["/s.json"] = (r) async {
      r.response.write(goodFile);
      await r.response.close();
    };
    final f = await fetchSettingsText(base.resolve("/s.json"), Completer<void>().future,
        client: () => HttpClient(context: SecurityContext(withTrustedRoots: false)));
    expect(f.ok, isFalse);
    expect(f.log, "tls");
  });

  test('a host that does not answer is a network failure, said without the link', () async {
    final s = await ServerSocket.bind(InternetAddress.loopbackIPv4, 0);
    final port = s.port;
    await s.close();
    final f = await fetchSettingsText(Uri.parse("https://127.0.0.1:$port/s.json"), Completer<void>().future, client: trusting);
    expect(f.ok, isFalse);
    expect(f.log, startsWith("network"));
    expect(f.log, isNot(contains("127.0.0.1")));
  });
}
