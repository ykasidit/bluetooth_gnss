// Review round R12, reviewer D: the Experimental features gate (WP13). An experimental feature is
// turned on only by the person's own tick in Settings > Experimental features: a settings file, a
// settings link and a device manager's configuration can turn switches off, never on.
import 'dart:convert';

import 'package:bluetooth_gnss/experimental.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/l10n_ja.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/settings_file.dart';
import 'package:bluetooth_gnss/settings_transfer.dart';
import 'package:bluetooth_gnss/ublox_card.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

String fileOf(Map<String, Object?> settings) =>
    jsonEncode({"app": settingsFileApp, "kind": settingsFileKind, "version": 1, "settings": settings});

void main() {
  test('R12-D1: a file or a device manager never turns an experimental switch on; off is taken', () {
    for (final f in expShown) {
      expect(settingSpecs.containsKey(expPref(f.id)), isTrue, reason: f.id);
    }
    final want = <String, Object?>{for (final k in expPrefKeys) k: true, 'speed_unit': 'mph'};
    for (final r in [settingsImport(fileOf(want)), managedCheck(want)]) {
      expect(r.ok, isTrue, reason: "the rest of the file is still taken");
      expect(r.values, {'speed_unit': 'mph'});
      expect(r.expLeftOut.toSet(), expPrefKeys.toSet());
    }
    final off = settingsImport(fileOf({'exp_on': false, 'exp_ble': false, 'exp_usb': true}));
    expect(off.values, {'exp_on': false, 'exp_ble': false});
    expect(off.expLeftOut, ['exp_usb']);
    // garbage for a switch still refuses the whole file
    expect(settingsImport(fileOf({'exp_ble': "yes"})).ok, isFalse);
    expect(settingsImport(fileOf({'exp_pointperfect': true})).ok, isFalse, reason: "a reserved name is not a setting");
  });

  testWidgets('R12-D1: a device manager\'s configuration leaves the switches off, in the app and in the service', (tester) async {
    final fp = FakePlatform()..install();
    await initPrefs({});
    fp.managedConfig = {'exp_on': true, 'exp_tcp': true, 'exp_ntrip_server': true, 'reconnect': true};
    final r = await applyManagedConfig(app.prefService);
    expect(r!.ok, isTrue);
    expect(app.prefService.get('reconnect'), true);
    for (final id in ["tcp", "ntrip_server", "ble"]) {
      expect(expAllowed(id, app.prefService), isFalse, reason: id);
    }
    expect(fp.experimental?["on"], isNot(true));
    expect(fp.experimental?["ids"] ?? const <Object?>[], isEmpty);
    expect(managedSet.value, ['reconnect']);
    expect(fp.dlogTail.join("\n"), contains("3 experimental switches left off"));
    managedSet.value = const [];
  });

  testWidgets('R12-D1: Import says the switches stay off, in English and Japanese, and stores none', (tester) async {
    final fp = FakePlatform()..install();
    await initPrefs({'speed_unit': 'auto'});
    const note = "{n} experimental switches in this file are not turned on: only you turn them on, in Settings > Experimental features.";
    expect(jaText.containsKey(note), isTrue);
    await tester.pumpWidget(PrefService(
        service: app.prefService, child: const MaterialApp(home: Scaffold(body: SettingsTransferSection()))));
    fp.settingsPick = {"text": fileOf({'speed_unit': 'mph', 'exp_on': true, 'exp_usb': true, 'exp_septentrio': true})};
    await tester.tap(find.byKey(const ValueKey("settings_import")));
    await tester.pumpAndSettle();
    expect(find.text(tr(note, {"n": 3})), findsOneWidget);
    expect(find.byKey(const ValueKey("change_exp_usb")), findsNothing);
    await tester.tap(find.byKey(const ValueKey("import_go")));
    await tester.pumpAndSettle();
    expect(app.prefService.get('speed_unit'), 'mph');
    for (final id in ["usb", "septentrio"]) {
      expect(expAllowed(id, app.prefService), isFalse, reason: id);
    }
    expect(app.prefService.get('exp_on'), isNot(true));
    expect(fp.experimental?["on"], isNot(true));
    await tester.pumpWidget(const SizedBox());
  });

  test('R12-D3: the u-blox card\'s writes carry their own kind, so the service can refuse them', () {
    expect(ubxCardSendKind, "ublox");
  });
}
