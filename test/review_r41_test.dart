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
    // R42: the families are rows under the switch (one checkbox each), no longer in the note
    final names = [for (final f in askGsvFamilies) f.$2];
    for (final (family, mark) in [("u-blox", "PUBX,40,GSV"), ("Hemisphere", r"$JASC,"), ("Quectel", "PQTMCFGMSGRATE,W,GSV,1"), ("Unicore", '"GPGSV 1')]) {
      expect(names.contains(family), isTrue, reason: family);
      expect(java.contains(mark), isTrue, reason: "$family is named, so its command is sent");
    }
    expect(askGsvNote.contains("Once per connection"), isTrue);
    expect(askGsvNote.contains("the receiver families ticked below"), isTrue);
    // R42: some families' receivers keep the change by themselves, so "none is saved" is gone
    expect(askGsvNote.contains("never sends a save, reset or speed-change command"), isTrue);
    expect(askGsvNote.contains("its row says so"), isTrue);
    expect(askGsvNote.contains("Turn this off and the app sends none of them"), isTrue);
    expect(ja!.contains("オフにすると"), isTrue);
    expect(ja.contains("保存、リセット、通信速度変更のコマンドは送りません"), isTrue);
    // hedged: no promise that a receiver acts on it or ignores the rest
    expect(askGsvNote.contains("may act"), isTrue);
    expect(askGsvNote.contains("is not known"), isTrue);
    expect(askGsvNote.toLowerCase().contains("bad elf"), isFalse);
    // the old one-family text is gone
    expect(askGsvNote.contains("one request"), isFalse);
    expect(File('lib/connection_reach.dart').readAsStringSync().contains("tr(askGsvNote)"), isTrue);
  });
}
