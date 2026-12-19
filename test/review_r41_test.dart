// Review round R41-4: the "ask for satellite data" setting says what it sends (the documented
// GSV commands of several receiver families, once) and that turning it off stops them.
import 'dart:io';

import 'package:bluetooth_gnss/connection_reach.dart';
import 'package:bluetooth_gnss/l10n_ja.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('R41-4 the setting names the families, the once, the no-save and the off switch', () {
    final ja = jaText[askGsvNote];
    expect(ja, isNotNull);
    // the families of gsv_ask.java's commands(), in both languages
    final java = File('android/app/src/main/java/com/clearevo/libbluetooth_gnss_service/gsv_ask.java').readAsStringSync();
    for (final (family, mark) in [("u-blox", "PUBX,40,GSV"), ("Hemisphere", r"$JASC,"), ("Quectel", "PQTMCFGMSGRATE,W,GSV,1"), ("Unicore", '"GPGSV 1')]) {
      expect(askGsvNote.contains(family), isTrue, reason: family);
      expect(ja!.contains(family), isTrue, reason: family);
      expect(java.contains(mark), isTrue, reason: "$family is named, so its command is sent");
    }
    expect(askGsvNote.contains("Once per connection"), isTrue);
    expect(askGsvNote.contains("several receiver families"), isTrue);
    expect(askGsvNote.contains("none asks the receiver to save anything"), isTrue);
    expect(askGsvNote.contains("Turn this off and the app sends none of them"), isTrue);
    expect(ja!.contains("オフにすると"), isTrue);
    expect(ja.contains("保存を求めることはありません"), isTrue);
    // hedged: no promise that a receiver acts on it or ignores the rest
    expect(askGsvNote.contains("may act"), isTrue);
    expect(askGsvNote.contains("is not known"), isTrue);
    expect(askGsvNote.toLowerCase().contains("bad elf"), isFalse);
    // the old one-family text is gone
    expect(askGsvNote.contains("one request"), isFalse);
    expect(File('lib/connection_reach.dart').readAsStringSync().contains("tr(askGsvNote)"), isTrue);
  });
}
