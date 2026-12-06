// Pure logic behind the Dec 2026 UX screens: positive and negative cases.
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/oem_guides.dart';
import 'package:bluetooth_gnss/ui_logic.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/fake_platform.dart';

void main() {
  group('permissions', () {
    test('labels are words, one per kind', () {
      expect(
          permissionLabels([
            "android.permission.BLUETOOTH_CONNECT",
            "android.permission.BLUETOOTH_SCAN",
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.ACCESS_COARSE_LOCATION",
          ]),
          ["Nearby devices", "Location"]);
      expect(permissionLabel("android.permission.POST_NOTIFICATIONS"), "Notifications");
    });
    test('unknown or odd names do not throw', () {
      expect(permissionLabel("android.permission.SOME_NEW_THING"), "some new thing");
      expect(permissionLabel(""), "");
      expect(permissionLabel("."), "");
      expect(permissionLabels([]), isEmpty);
    });
  });

  group('paired devices', () {
    test('fromMap takes good rows and refuses junk', () {
      final d = PairedDevice.fromMap({"addr": "00:11:22:33:44:55", "name": "Garmin GLO 2", "major_class": 0x1f00, "spp": true})!;
      expect([d.addr, d.name, d.majorClass, d.spp], ["00:11:22:33:44:55", "Garmin GLO 2", 0x1f00, true]);
      expect(PairedDevice.fromMap({"addr": "AA:BB", "name": ""})!.name, "AA:BB", reason: "no name: the address");
      expect(PairedDevice.fromMap(null), isNull);
      expect(PairedDevice.fromMap("x"), isNull);
      expect(PairedDevice.fromMap({"name": "no addr"}), isNull);
      expect(PairedDevice.fromMap({"addr": ""}), isNull);
      expect(PairedDevice.fromMap({"addr": 5}), isNull);
      final odd = PairedDevice.fromMap({"addr": "A", "major_class": "x", "spp": "yes"})!;
      expect([odd.majorClass, odd.spp], [-1, false]);
    });
    test('receivers sort first; phones and headsets with SPP do not', () {
      const glo = PairedDevice("1", "Garmin GLO 2");
      const unknownSpp = PairedDevice("2", "BT-device", spp: true);
      const headset = PairedDevice("3", "Earbuds", majorClass: 0x0400, spp: true);
      const car = PairedDevice("4", "My car");
      const last = PairedDevice("5", "Zed");
      expect(looksLikeReceiver(glo), isTrue);
      expect(looksLikeReceiver(unknownSpp), isTrue);
      expect(looksLikeReceiver(headset), isFalse);
      expect(looksLikeReceiver(car), isFalse);
      final (a, b) = sortPaired([car, headset, last, unknownSpp, glo], "5");
      expect(a.map((d) => d.addr), ["5", "2", "1"], reason: "last used first, then by name (BT-device < Garmin)");
      expect(b.map((d) => d.addr), ["3", "4"]);
      final (e1, e2) = sortPaired([], "");
      expect([e1, e2], [isEmpty, isEmpty]);
    });
    test('short address', () {
      expect(shortAddr("00:11:22:33:44:55"), "...44:55");
      expect(shortAddr("abc"), "abc");
      expect(shortAddr(""), "");
    });
  });

  group('send state', () {
    const now = 1765000000000;
    test('fresh, stale, no fix, not taken, waiting', () {
      expect(sendState({}, now).$1, SendState.waiting);
      expect(sendState({"status": "Autonomous", "mock_location_set_ts": now - 500, "mock_location_system_ts": now - 500}, now).$1, SendState.sending);
      final st = sendState({"mock_location_set_ts": now - 5000, "mock_location_system_ts": now - 5000}, now);
      expect(st.$1, SendState.stale);
      expect(st.$2, closeTo(5, 0.01));
      expect(sendState({"status": "Invalid", "mock_location_set_ts": now}, now).$1, SendState.noFix);
      expect(sendState({"mock_location_set_ts": 0}, now).$1, SendState.notSent);
    });
    test('the age is the send time, not the offset-shifted fix time', () {
      // a -60 s timestamp offset: set_ts is a minute old, the send was just now
      expect(sendState({"mock_location_set_ts": now - 60000, "mock_location_system_ts": now - 100}, now).$1, SendState.sending);
    });
    test('wrong types stay waiting, never a crash', () {
      expect(sendState({"mock_location_set_ts": "x"}, now).$1, SendState.waiting);
      expect(sendState({"mock_location_set_ts": 1.5}, now).$1, SendState.waiting);
      expect(sendState({"status": null}, now).$1, SendState.waiting);
    });
    test('every state has a title and a detail', () {
      for (final s in SendState.values) {
        expect(sendStateTitle(s), isNotEmpty);
        expect(sendStateDetail(s, 2), isNotEmpty);
      }
      expect(sendStateDetail(SendState.sending, 0.4), "Last position sent just now");
      expect(sendStateDetail(SendState.stale, 12.2), "Last position sent 12 s ago");
    });
  });

  group('numbers on screen', () {
    test('speed units by region and by setting', () {
      expect(defaultSpeedUnit("US"), SpeedUnit.mph);
      expect(defaultSpeedUnit("gb"), SpeedUnit.mph);
      expect(defaultSpeedUnit("JP"), SpeedUnit.kmh);
      expect(defaultSpeedUnit(null), SpeedUnit.kmh);
      expect(speedUnitOf("knots", "US"), SpeedUnit.knots);
      expect(speedUnitOf("auto", "US"), SpeedUnit.mph);
      expect(speedUnitOf(null, "TH"), SpeedUnit.kmh);
      expect(speedUnitOf("junk", "TH"), SpeedUnit.kmh);
      expect(speedText(100, SpeedUnit.kmh), "100.0 km/h");
      expect(speedText(160.9344, SpeedUnit.mph), "100.0 mph");
      expect(speedText(18.52, SpeedUnit.knots), "10.0 kn");
    });
    test('unknown is a dash, never NaN or 0', () {
      expect(speedText(double.nan, SpeedUnit.kmh), "-");
      expect(speedText(double.infinity, SpeedUnit.kmh), "-");
      expect(speedText(null, SpeedUnit.kmh), "-");
      expect(speedText("12", SpeedUnit.kmh), "-");
      expect(numText(double.nan, 1, "m"), "-");
      expect(numText(null, 1, "m"), "-");
      expect(numText(1.25, 1, "m"), anyOf("1.3 m", "1.2 m"));
      expect(numText(7, 0, ""), "7");
    });
    test('fix quality words', () {
      expect(fixQualityText(4), "RTK fixed");
      expect(fixQualityText("5"), "RTK float");
      expect(fixQualityText(1), "Autonomous");
      // the Rust parser sends nmea's FixType names
      expect(fixQualityText("Gps"), "Autonomous");
      expect(fixQualityText("DGps"), "DGNSS");
      expect(fixQualityText("Rtk"), "RTK fixed");
      expect(fixQualityText("FloatRtk"), "RTK float");
      expect(fixQualityText("Estimated"), "Dead reckoning");
      expect(fixQualityText("Invalid"), "No fix");
      expect(fixQualityText("Other"), "Other");
      expect(fixQualityText(-1), "-");
      expect(fixQualityText(99), "-");
      expect(fixQualityText(null), "-");
      expect(fixQualityText("GPS fix (SPS)"), "GPS fix (SPS)");
    });
    test('corrections line', () {
      expect(ntripLine(configured: true, enabled: false, connected: false, packets: 9), "Off");
      // switched off during a session: the link the service still holds is what the card shows
      expect(ntripLine(configured: true, enabled: false, connected: true, packets: 9), "Connected, 9 packets received");
      expect(ntripLine(configured: false, enabled: true, connected: false, packets: 0), "Not set up");
      expect(ntripLine(configured: true, enabled: true, connected: true, packets: 0), "Connected, waiting for data");
      expect(ntripLine(configured: true, enabled: true, connected: true, packets: 12), "Connected, 12 packets received");
      expect(ntripLine(configured: true, enabled: true, connected: false, packets: 12), "Not connected");
    });
    test('offsets', () {
      expect(offsetsActive({}), isFalse);
      expect(offsetsActive({"mock_lat_offset_meters": "0.0", "mock_lon_offset_meters": "0"}), isFalse);
      expect(offsetsActive({"mock_alt_offset_meters": "-2.5"}), isTrue);
      expect(offsetsActive({"mock_lat_offset_meters": "junk", "mock_lon_offset_meters": null}), isFalse);
      expect(offsetText(1234, -300), "1.2 km north, 300 m west");
      expect(offsetText(-5, 0), "5 m south, 0 m east");
    });
    test('Garmin GLO tips', () {
      expect(isGarminGlo("Garmin GLO 2"), isTrue);
      expect(isGarminGlo("garmin glo #1234"), isTrue);
      expect(isGarminGlo("Garmin inReach"), isFalse);
      expect(isGarminGlo(""), isFalse);
    });
  });

  group('phone families', () {
    DeviceFacts f(String mk, [String br = "", Map<String, String> props = const {}, String model = ""]) =>
        DeviceFacts(manufacturer: mk, brand: br, props: props, model: model);
    test('detected by maker, brand or skin property', () {
      final cases = {
        f("samsung"): "samsung",
        f("Google"): "google",
        f("Xiaomi", "Redmi", {"ro.mi.os.version.name": "OS2.0"}): "xiaomi",
        f("Xiaomi", "POCO", {"ro.miui.ui.version.name": "V140"}): "xiaomi_miui",
        f("Xiaomi", "xiaomi", {"ro.miui.ui.version.name": "V816", "ro.mi.os.version.name": "OS1.0"}): "xiaomi",
        f("OnePlus"): "oppo",
        f("realme"): "oppo",
        f("unknown", "", {"ro.build.version.oplusrom": "V15"}): "oppo",
        f("vivo"): "vivo",
        f("vivo", "iQOO"): "iqoo",
        f("vivo", "vivo", {"ro.vivo.os.build.display.id": "Funtouch OS_14"}): "vivo",
        f("motorola"): "motorola",
        f("Amazon"): "amazon",
        f("", "", {}, "KFRASWI"): "amazon",
        f("Sony"): "sony",
        f("SHARP"): "sharp",
        f("HUAWEI"): "honor_huawei",
        f("HONOR"): "honor_huawei",
        f("LENOVO"): "lenovo",
        f("KYOCERA"): "kyocera",
        f("FCNT"): "fcnt",
        f("Nothing"): "nothing",
        f("TECNO MOBILE LIMITED"): "transsion",
        f("INFINIX MOBILITY LIMITED", "Infinix"): "transsion",
        f("HMD Global", "Nokia"): "hmd",
        f("Fairphone"): "generic",
        f(""): "generic",
      };
      cases.forEach((facts, id) => expect(detectFamilyId(facts), id, reason: "${facts.manufacturer}/${facts.brand} ${facts.props}"));
    });
    test('every detected id has its guide; ids are unique', () {
      final ids = oemGuides.map((g) => g.id).toList();
      expect(ids.toSet().length, ids.length);
      for (final id in ["samsung", "google", "xiaomi", "xiaomi_miui", "oppo", "vivo", "iqoo", "motorola", "amazon", "sony", "sharp", "honor_huawei", "lenovo", "kyocera", "fcnt", "nothing", "transsion", "hmd", "generic"]) {
        expect(guideById(id).id, id, reason: "no guide for $id");
      }
      expect(guideById("nope").id, "generic");
    });
    test('every guide: Settings first, a 7-tap row, ends at Developer options, has a https source', () {
      for (final g in oemGuides) {
        expect(g.unlock.first.label, "Settings", reason: g.id);
        expect(g.unlock.last.taps, 7, reason: g.id);
        expect(g.unlock.where((t) => t.taps > 1).length, 1, reason: g.id);
        expect(g.devopts.first.label, "Settings", reason: g.id);
        expect(g.devopts.last.label.toLowerCase(), "developer options", reason: g.id);
        expect(g.sources, isNotEmpty, reason: g.id);
        for (final s in g.sources) {
          expect(s, startsWith("https://"), reason: g.id);
        }
        expect(g.unlockText, contains("7 times"));
      }
    });
    test('the mock row hint follows the Android version', () {
      expect(mockWhere(34), contains("Location section"));
      expect(mockWhere(31), contains("Location section"));
      expect(mockWhere(30), contains("Debugging section"));
      expect(mockWhere(29), contains("Debugging section"));
      expect(mockWhere(28), isNot(contains("section")));
      expect(mockWhere(0), contains(mockLabel));
    });
    test('device facts from the channel, and junk', () {
      final d = DeviceFacts.fromMap({"manufacturer": "samsung", "brand": "samsung", "model": "SM-S921B", "release": "15", "sdk": 35, "props": {"ro.build.version.oneui": "70000", 5: 6}});
      expect([d.manufacturer, d.model, d.release, d.sdk, d.props], ["samsung", "SM-S921B", "15", 35, {"ro.build.version.oneui": "70000"}]);
      expect(d.displayName, "Samsung SM-S921B");
      expect(DeviceFacts.fromMap({"manufacturer": "Google", "model": "Pixel 8"}).displayName, "Google Pixel 8");
      expect(DeviceFacts.fromMap({"manufacturer": "OnePlus", "model": "OnePlus 12"}).displayName, "OnePlus 12");
      final junk = DeviceFacts.fromMap({"manufacturer": 1, "sdk": "35", "props": "x"});
      expect([junk.manufacturer, junk.sdk, junk.props], ["", 0, {}]);
      expect(DeviceFacts.fromMap(null).displayName, "");
    });
    test('web search names the model, nothing else from the phone', () {
      final u = Uri.parse(searchUrl(const DeviceFacts(manufacturer: "vivo", model: "V2250", release: "14")));
      expect(u.host, "www.google.com");
      expect(u.queryParameters["q"], contains("vivo V2250"));
      expect(u.queryParameters["q"], contains("mock location"));
    });
  });

  group('guide links', () {
    test('the five largest brands, Fire tablets and the generic guide each link a maker or Android guide and a video', () {
      for (final id in ["samsung", "xiaomi", "oppo", "vivo", "google", "amazon", "generic"]) {
        final g = guideById(id);
        expect(g.links.where((l) => l.kind == LinkKind.guide), isNotEmpty, reason: id);
        expect(g.links.where((l) => l.kind == LinkKind.video), isNotEmpty, reason: id);
      }
    });
    test('every link is https; videos are YouTube watch pages; guides are on the maker\'s or Android\'s own site', () {
      const makers = {
        "www.samsung.com", "www.mi.com", "support.oppo.com", "www.realme.com", "asia-exstatic-vivofs.vivo.com",
        "developer.android.com", "www.android.com", "developer.amazon.com",
      };
      for (final g in [...oemGuides, genericGuide]) {
        for (final l in g.links) {
          final u = Uri.parse(l.url);
          expect(u.scheme, "https", reason: l.url);
          if (l.kind == LinkKind.video) {
            expect(u.host, "www.youtube.com", reason: l.url);
            expect(u.path, "/watch");
            expect(u.queryParameters["v"], matches(RegExp(r"^[A-Za-z0-9_-]{11}$")), reason: l.url);
            expect(l.by, startsWith("YouTube: "));
          } else {
            expect(makers, contains(u.host), reason: l.url);
          }
          expect(l.step, inInclusiveRange(0, 2));
          expect(l.title.trim(), isNotEmpty);
        }
      }
    });
    test('links for a step include the ones for both steps', () {
      final g = guideById("google");
      expect(g.linksFor(2).map((l) => l.url), contains("https://developer.android.com/studio/debug/dev-options"));
      expect(g.linksFor(1).length, g.links.length);
    });
  });

  group('NTRIP switch migration', () {
    Future<Map<String, Object?>> run(Map<String, Object> before) async {
      await initPrefs(before);
      for (final k in ['use_ntrip']) {
        if (!before.containsKey(k)) {
          await app.prefService.remove(k);
        }
      }
      await app.migrateNtripSwitch(app.prefService);
      return {"use": app.prefService.get('use_ntrip'), "disable": app.prefService.get('disable_ntrip')};
    }

    test('a configured stream that was on stays on', () async {
      expect(await run({"disable_ntrip": false, "ntrip_mountpoint": "RTCM3"}), {"use": true, "disable": false});
    });
    test('no stream: off', () async {
      expect(await run({"disable_ntrip": false, "ntrip_mountpoint": ""}), {"use": false, "disable": true});
    });
    test('switched off before: stays off', () async {
      expect(await run({"disable_ntrip": true, "ntrip_mountpoint": "RTCM3"}), {"use": false, "disable": true});
    });
    test('runs once: a later choice is kept', () async {
      expect(await run({"use_ntrip": true, "disable_ntrip": false, "ntrip_mountpoint": ""}), {"use": true, "disable": false});
    });
  });
}
