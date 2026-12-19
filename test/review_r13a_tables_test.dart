// Review round R13-A: the tables behind the layout and wording fixes stay complete.
import 'dart:io';

import 'package:bluetooth_gnss/connection_reach.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/l10n_ja.dart';
import 'package:bluetooth_gnss/settings_file.dart';
import 'package:bluetooth_gnss/settings_labels.dart';
import 'package:bluetooth_gnss/text_fit.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  tearDown(() => langActive.value = langEn);

  test('every setting that travels has a Settings title, in English and Japanese', () {
    for (final k in settingSpecs.keys) {
      final t = settingTitleEn(k);
      if (settingsWithoutPage.contains(k)) {
        expect(t, isNull, reason: k);
        continue;
      }
      expect(t, isNotNull, reason: "$k: add its title to settingTitles (lib/settings_labels.dart)");
      for (final en in [t!.$1, t.$2]) {
        if (en.isEmpty) continue;
        final same = RegExp(r"^[A-Z0-9 .]+$").hasMatch(en) || const {"Bluetooth", "GeoJSON", "GPX 1.1", "KML 2.2"}.contains(en) ||
            askGsvFamilies.any((f) => f.$2 == en); // R42: a maker's name is the same in every language
        expect(same || jaText.containsKey(en), isTrue, reason: "$k: \"$en\" has no Japanese (is it the text the Settings page shows?)");
      }
      langActive.value = langEn;
      expect(settingLabel(k), isNot(contains(k)), reason: "the stored key is not shown");
    }
    for (final k in settingTitles.keys) {
      expect(settingSpecs.containsKey(k), isTrue, reason: "$k is not a setting that travels");
    }
  });

  test('a title in the table is a text some page shows through tr()', () {
    final src = [for (final f in Directory("lib").listSync().whereType<File>()) if (f.path.endsWith(".dart") && !f.path.endsWith("settings_labels.dart")) f.readAsStringSync()].join("\n");
    for (final e in settingTitles.entries) {
      for (final en in [e.value.$1, e.value.$2]) {
        if (en.isEmpty) continue;
        expect(src.contains('"$en"'), isTrue, reason: "${e.key}: \"$en\" is not a text of any page");
      }
    }
  });

  test('values are worded as Settings words them; an unknown value is shown as stored', () {
    Object? get(String k) => k == "len_unit" ? "metric" : null;
    langActive.value = langEn;
    expect(settingValueShown("mock_send", true, get), "On");
    expect(settingValueShown("disable_ntrip", true, get), "Off", reason: "the service's inverted switch");
    expect(settingValueShown("corr_src", "usb_radio", get), "On");
    expect(settingValueShown("corr_src", "ntrip", get), "Off");
    expect(settingValueShown("reconnect_max_tries", 0, get), "Never");
    expect(settingValueShown("rec_interval_s", 0, get), "Every fix");
    expect(settingValueShown("alarm_acc_cm", 50, get), "50 cm");
    expect(settingValueShown("alarm_acc_cm", 50, (k) => "feet"), contains("ft"));
    expect(settingValueShown("source", "demo", get), "DEMO");
    expect(settingValueShown("source", "tcp", get), "Network");
    expect(settingValueShown("app_lang", "ja", get), "日本語");
    expect(settingValueShown("speed_unit", "warp", get), "warp");
    expect(settingValueShown("tcp_port", "2101", get), "2101");
    expect(settingValueShown("speed_unit", null, get), "-");
    expect(settingLabel("exp_usb"), "Experimental features > USB receivers");
    expect(settingLabel("ble_uart_mode"), "Setting without a page (ble_uart_mode)");
    expect(settingLabel("no_such_key"), "Setting without a page (no_such_key)");
    langActive.value = langJa;
    expect(settingValueShown("mock_send", false, get), "オフ");
    expect(settingLabel("exp_usb"), "試験的な機能 > USB 受信機");
  });

  test('Japanese phrase breaks join to the translation', () {
    langActive.value = langJa;
    for (final e in jaPhrases.entries) {
      expect(e.value.join(), jaText[e.key], reason: e.key);
      expect(e.value.every((p) => p.length > 1), isTrue, reason: "${e.key}: no piece of one character");
      expect(trPhrases(e.key), e.value);
    }
    expect(trPhrases("Settings"), [jaText["Settings"]], reason: "no table entry: one piece");
    langActive.value = langEn;
    expect(trPhrases("Recorded files"), ["Recorded files"]);
  });
}
