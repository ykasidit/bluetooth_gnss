// WP19 base map: the typed tile address check, credits, the stored choice, an offline file opened
// through the activity's answer (refusals shown, never logged by name), tiles decoded from a real
// MBTiles file, and the "Base map" part of the layer sheet.
import 'dart:async';
import 'dart:io';
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_base.dart';
import 'package:bluetooth_gnss/map_base_logic.dart';
import 'package:bluetooth_gnss/map_files.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_map/flutter_map.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:latlong2/latlong.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

String fx(String n) => File("test/fixtures/map/$n").absolute.path;

Future<ui.Image> decodeTile(ImageProvider p) {
  final c = Completer<ui.Image>();
  final s = p.resolve(ImageConfiguration.empty);
  late ImageStreamListener l;
  l = ImageStreamListener((info, _) {
    s.removeListener(l);
    c.complete(info.image);
  }, onError: (e, _) => c.completeError(e));
  s.addListener(l);
  return c.future;
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test('a typed tile address: accepted forms', () {
    for (final ok in [
      "https://tiles.example.com/{z}/{x}/{y}.png",
      "http://10.0.0.5:8080/t/{z}/{x}/{y}",
      "https://example.com/wmts/{z}/{y}/{x}.jpg?key=abc&style=1",
      "https://example.com/tms/{z}/{x}/{-y}.png",
      "  https://example.com/{z}/{x}/{y}.png  ",
    ]) {
      expect(customUrlError(ok), isNull, reason: ok);
      expect(customTemplate(ok), isNotNull, reason: ok);
    }
    expect(customTemplate("https://example.com/tms/{z}/{x}/{-y}.png"), ("https://example.com/tms/{z}/{x}/{y}.png", true));
    expect(customTemplate("https://example.com/{z}/{x}/{y}.png"), ("https://example.com/{z}/{x}/{y}.png", false));
  });

  test('a typed tile address: refused forms, each with a reason', () {
    for (final bad in [
      "",
      "   ",
      "ftp://example.com/{z}/{x}/{y}",
      "example.com/{z}/{x}/{y}.png",
      "https:///{z}/{x}/{y}.png",
      "https://exa mple.com/{z}/{x}/{y}.png",
      "https://example.com/{z}/{x}.png",
      "https://example.com/{z}/{x}/{y}/{y}.png",
      "https://example.com/{z}/{x}/{y}/{-y}.png",
      "https://example.com/{z}/{z}/{x}/{y}.png",
      "https://{s}.example.com/{z}/{x}/{y}.png",
      "https://example.com/{z}/{x}/{y}.png?k={key}",
      "https://example.com/{z}/{x}/{y}.png?${"a" * 2100}",
      "javascript:alert(1)//{z}{x}{y}",
      "file:///sdcard/{z}/{x}/{y}.png",
    ]) {
      expect(customUrlError(bad), isNotNull, reason: bad);
      expect(customTemplate(bad), isNull, reason: bad);
    }
  });

  test('credits: each source its own words, a file credit as one plain line', () {
    expect(baseCredit(baseOsm), contains("OpenStreetMap"));
    expect(baseCredit(baseUsgs), usgsCredit);
    expect(baseCredit(baseCustom, customCredit: "  County orthophoto 2025 "), "County orthophoto 2025");
    expect(baseCredit(baseCustom), isNotEmpty);
    expect(baseCredit(baseFile, fileCredit: '<a href="https://x.org">&copy; Someone &amp; Co</a>'), "© Someone & Co");
    expect(baseCredit(baseFile, fileCredit: "<b></b>  "), isNot(contains("<")));
    expect(fileCreditText("x" * 500).length, creditMax);
    expect(fileCreditText("a\n\tb"), "a b");
    expect(baseOf("usgs"), baseUsgs);
    expect(baseOf("satellite"), baseOsm);
    expect(baseOf(3), baseOsm);
    expect(baseOf(null), baseOsm);
    expect(baseIds.toSet().length, baseIds.length);
  });

  testWidgets('an offline file: opened through the activity, refusals shown, the trace names no file', (tester) async {
    final fp = FakePlatform()..install();
    await initPrefs();
    mapBaseReset();
    await tester.runAsync(() async {
      // a file the activity opened: info read, the screen gets the file
      fp.mapOpen = {"path": fx("png.mbtiles"), "size": File(fx("png.mbtiles")).lengthSync()};
      await app.prefService.set(prefMapBase, baseFile);
      await app.prefService.set(prefMapFileUri, "content://x/document/7");
      await app.prefService.set(prefMapFileName, "secret-farm.mbtiles");
      mapBaseLoad(app.prefService);
      for (var i = 0; i < 100 && (mapFileState.value.opening || mapFileState.value.file == null); i++) {
        await Future<void>.delayed(const Duration(milliseconds: 10));
      }
      final s = mapFileState.value;
      expect(s.file, isNotNull, reason: "${s.error}");
      expect(s.file!.info.maxZoom, 2);
      expect(s.name, "secret-farm.mbtiles");
      expect(fp.lastArgs["open_map_file"], {"uri": "content://x/document/7"});

      // vector tiles refused with the reason, on screen only
      await openMapFilePath(fx("vector.mbtiles"), "v.mbtiles");
      expect(mapFileState.value.file, isNull);
      expect(mapFileState.value.error, mapFileRefusalText(MapFileRefusal.vector));
      // not a map file
      await openMapFilePath(fx("../../map_base_test.dart"), "x");
      expect(mapFileState.value.error, isNotNull);
      // the activity could not open it (permission gone after a reinstall)
      fp.mapOpen = null;
      mapBaseReset();
      mapBaseLoad(app.prefService);
      for (var i = 0; i < 100 && mapFileState.value.opening; i++) {
        await Future<void>.delayed(const Duration(milliseconds: 10));
      }
      expect(mapFileState.value.file, isNull);
      expect(mapFileState.value.error, isNotNull);
    });
    final trace = fp.dlogTail.join("\n");
    expect(trace, isNot(contains("secret-farm")));
    expect(trace, isNot(contains("content://")));
    expect(trace, isNot(contains("test/fixtures")));
    expect(trace, contains("map: offline MBTiles file opened (png, zoom 0-2)"));
    expect(trace, contains("map: offline file refused (vector)"));
    mapBaseReset();
  });

  testWidgets('file tiles decode; a tile the file lacks is transparent; the map draws the file layer', (tester) async {
    FakePlatform().install();
    await initPrefs();
    mapBaseReset();
    late MapFile f;
    await tester.runAsync(() async {
      await openMapFilePath(fx("png.mbtiles"), "p.mbtiles");
      f = mapFileState.value.file!;
      final img = await decodeTile(FileTileImage(f, 1, 1, 1, 0));
      expect((img.width, img.height), (4, 4));
      final px = (await img.toByteData(format: ui.ImageByteFormat.rawRgba))!.buffer.asUint8List();
      expect(px.sublist(0, 4), [40, 0, 60, 255], reason: "x 1, y 0 at zoom 1 (TMS flipped back)");
      final none = await decodeTile(FileTileImage(f, 1, 9, 0, 0));
      expect((none.width, none.height), (1, 1));
      final c = (await none.toByteData(format: ui.ImageByteFormat.rawRgba))!.buffer.asUint8List();
      expect(c[3], 0, reason: "transparent");
    });
    expect(FileTileImage(f, 1, 2, 3, 4), FileTileImage(f, 1, 2, 3, 4));
    expect(FileTileImage(f, 1, 2, 3, 4) == FileTileImage(f, 2, 2, 3, 4), isFalse, reason: "another file's tile");

    mapBase.value = baseFile;
    await tester.pumpWidget(MaterialApp(
        home: Scaffold(
            body: FlutterMap(
                options: const MapOptions(initialCenter: LatLng(0, 0), initialZoom: 1),
                children: [baseTiles(), baseAttribution()]))));
    await tester.pump();
    final layer = tester.widget<TileLayer>(find.byType(TileLayer));
    expect(layer.tileProvider, isA<MapFileTileProvider>());
    expect(find.textContaining("Fixture imagery"), findsOneWidget);

    mapBase.value = baseUsgs;
    await tester.pump();
    expect(tester.widget<TileLayer>(find.byType(TileLayer)).urlTemplate, usgsImageryUrl);
    expect(find.text(usgsCredit), findsOneWidget);

    // a custom choice not set up yet: the street map, never an empty template
    mapBase.value = baseCustom;
    mapCustomUrl.value = "";
    await tester.pump();
    expect(tester.widget<TileLayer>(find.byType(TileLayer)).urlTemplate, contains("openstreetmap"));
    mapCustomUrl.value = "https://example.com/t/{z}/{x}/{-y}.png";
    await tester.pump();
    final t = tester.widget<TileLayer>(find.byType(TileLayer));
    expect((t.urlTemplate, t.tms), ("https://example.com/t/{z}/{x}/{y}.png", true));

    // file chosen but not open: no network tiles in its place
    mapBaseReset();
    mapBase.value = baseFile;
    await tester.pump();
    expect(find.byType(TileLayer), findsNothing);
    await tester.pumpWidget(const SizedBox());
    mapBaseReset();
  });

  testWidgets('the Base map section: choice stored, own address checked before it is kept', (tester) async {
    final fp = FakePlatform()..install();
    await initPrefs();
    for (final k in [prefMapBase, prefMapCustomUrl, prefMapCustomCredit, prefMapFileUri, prefMapFileName]) {
      await app.prefService.remove(k);
    }
    mapBaseReset();
    await tester.pumpWidget(PrefService(
        service: app.prefService,
        child: const MaterialApp(home: Scaffold(body: SingleChildScrollView(child: BaseMapSection())))));
    expect(find.text("Aerial imagery (USGS, United States only)"), findsOneWidget);
    await tester.ensureVisible(find.byKey(const ValueKey("map_base_usgs")));
    await tester.tap(find.byKey(const ValueKey("map_base_usgs")));
    await tester.pumpAndSettle();
    expect(app.prefService.get<Object>(prefMapBase), baseUsgs);

    await tester.ensureVisible(find.byKey(const ValueKey("map_base_custom")));
    await tester.tap(find.byKey(const ValueKey("map_base_custom")));
    await tester.pumpAndSettle();
    expect(find.text("Not set up: the street map is shown."), findsOneWidget);
    await tester.ensureVisible(find.byKey(const ValueKey("map_custom_edit")));
    await tester.tap(find.byKey(const ValueKey("map_custom_edit")));
    await tester.pumpAndSettle();
    await tester.enterText(find.byKey(const ValueKey("map_custom_url")), "https://example.com/{z}/{x}.png");
    await tester.tap(find.text("Use it"));
    await tester.pumpAndSettle();
    expect(find.text("The address needs {z}, {x} and {y} once each."), findsOneWidget);
    expect(app.prefService.get<Object>(prefMapCustomUrl), isNull, reason: "a refused address is never stored");
    await tester.enterText(find.byKey(const ValueKey("map_custom_url")), "https://example.com/{z}/{x}/{y}.png?key=K123");
    await tester.enterText(find.byKey(const ValueKey("map_custom_credit")), "My county");
    await tester.tap(find.text("Use it"));
    await tester.pumpAndSettle();
    expect(app.prefService.get<Object>(prefMapCustomUrl), "https://example.com/{z}/{x}/{y}.png?key=K123");
    expect(mapCustomCredit.value, "My county");
    expect(find.text("Not set up: the street map is shown."), findsNothing);
    expect(fp.dlogTail.join("\n"), isNot(contains("K123")));

    // the file choice: a pick the person cancels changes nothing
    await tester.ensureVisible(find.byKey(const ValueKey("map_base_file")));
    await tester.tap(find.byKey(const ValueKey("map_base_file")));
    await tester.pumpAndSettle();
    fp.mapPick = null;
    await tester.ensureVisible(find.byKey(const ValueKey("map_file_pick")));
    await tester.tap(find.byKey(const ValueKey("map_file_pick")));
    await tester.pumpAndSettle();
    expect(fp.calls["pick_map_file"], 1);
    expect(app.prefService.get<Object>(prefMapFileUri), isNull);
    mapBaseReset();
  });

  test('recent satellite days, own-key presets, the last map view', () {
    final now = DateTime.utc(2026, 12, 19, 3);
    final latest = satLatest(now);
    expect(latest, DateTime.utc(2026, 12, 17));
    expect(satLatest(DateTime.utc(2027, 1, 1)), DateTime.utc(2026, 12, 30), reason: "across a year end");
    expect(satStep(latest, -1, latest), DateTime.utc(2026, 12, 16));
    expect(satStep(latest, 1, latest), latest, reason: "never after the newest day");
    expect(satStep(DateTime.utc(2026, 3, 1), -1, latest), DateTime.utc(2026, 2, 28));
    expect(satUrl("S30", DateTime.utc(2026, 12, 3)),
        "https://gibs.earthdata.nasa.gov/wmts/epsg3857/best/HLS_S30_Nadir_BRDF_Adjusted_Reflectance/default/2026-12-03/GoogleMapsCompatible_Level12/{z}/{y}/{x}.png");
    for (final (name, url, credit) in keyPresets) {
      expect(hasKeyPlaceholder(url), isTrue, reason: name);
      expect(customUrlError(url), isNull, reason: "$name: the address form is accepted once the key is in");
      expect(credit, isNotEmpty, reason: name);
    }
    expect(hasKeyPlaceholder("https://a.b/{z}/{x}/{y}.png?key=abc"), isFalse);
    for (final id in [baseTopo, baseSat]) {
      expect(baseCredit(id), isNotEmpty);
      expect(baseOf(id), id);
    }
    expect(lastViewOf(lastViewText(6.7, 101.62, 14)), (6.7, 101.62, 14.0));
    for (final bad in [null, 3, "", "1,2", "a,b,c", "91,0,3", "0,181,3", "0,0,-1", "0,0,40", "NaN,0,3", "1,2,3,4"]) {
      expect(lastViewOf(bad), isNull, reason: "$bad");
    }
  });

  testWidgets('recent satellite day stepper and a key preset refused until the key is in', (tester) async {
    FakePlatform().install();
    await initPrefs();
    for (final k in [prefMapBase, prefMapCustomUrl, prefMapCustomCredit]) {
      await app.prefService.remove(k);
    }
    mapBaseReset();
    await tester.pumpWidget(PrefService(
        service: app.prefService,
        child: const MaterialApp(home: Scaffold(body: SingleChildScrollView(child: BaseMapSection())))));
    await tester.tap(find.byKey(const ValueKey("map_base_sat_recent")));
    await tester.pumpAndSettle();
    expect(app.prefService.get<Object>(prefMapBase), baseSat);
    final latest = mapSatDate.value;
    expect(find.byKey(const ValueKey("map_sat_latest")), findsNothing);
    await tester.tap(find.byKey(const ValueKey("map_sat_prev")));
    await tester.pumpAndSettle();
    expect(mapSatDate.value, satStep(latest, -1, latest));
    await tester.tap(find.byKey(const ValueKey("map_sat_latest")));
    await tester.pumpAndSettle();
    expect(mapSatDate.value, latest);

    await tester.ensureVisible(find.byKey(const ValueKey("map_base_custom")));
    await tester.tap(find.byKey(const ValueKey("map_base_custom")));
    await tester.pumpAndSettle();
    await tester.ensureVisible(find.byKey(const ValueKey("map_custom_edit")));
    await tester.tap(find.byKey(const ValueKey("map_custom_edit")));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey("map_preset_Esri World Imagery")));
    await tester.pumpAndSettle();
    await tester.tap(find.text("Use it"));
    await tester.pumpAndSettle();
    expect(find.text("Replace YOUR_KEY (or YOUR_TOKEN, YOUR_INSTANCE_ID) with your own key."), findsOneWidget);
    expect(app.prefService.get<Object>(prefMapCustomUrl), isNull);
    mapSatDate.value = latest;
    mapBaseReset();
  });

  testWidgets('the OpenFreeMap beta: labelled beta, never the default, the street map while its style cannot be read', (tester) async {
    final fp = FakePlatform()..install();
    await initPrefs();
    await app.prefService.remove(prefMapBase);
    mapBaseReset();
    expect(baseOf(null), baseOsm, reason: "normal users keep OpenStreetMap");
    expect(baseLabel(baseOfm), contains("beta"));
    expect(baseNote(baseOfm), startsWith("BETA"));
    expect(baseCredit(baseOfm), contains("OpenStreetMap"));
    mapBase.value = baseOfm;
    await tester.pumpWidget(MaterialApp(home: FlutterMap(options: const MapOptions(), children: [baseTiles()])));
    // the test binding answers every HTTP request with 400: the style is not read
    await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 300)));
    await tester.pump();
    expect(find.byKey(const ValueKey("ofm")), findsNothing);
    expect(find.byType(TileLayer), findsOneWidget, reason: "the street map stands in");
    expect(fp.dlogTail.join("\n"), contains("map: OpenFreeMap style not read"));
    expect(fp.dlogTail.join("\n"), isNot(contains("openfreemap.org")));
    mapBaseReset();
  });
}
