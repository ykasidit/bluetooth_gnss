// Review round "log 11" of the trace-log work (commit 58bf688), Dart side: no finding.
// "L11 checked" PASSES on 58bf688 and records what was read and run for this round: the
// hash mask round L10 added to errorLogText, and that no Dart line writes text that can
// quote what the person typed (the caster test's error, a setting's value). Production
// code is not changed here.
import 'dart:io';

import 'package:bluetooth_gnss/app_log.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  // A layout error names its render object with a 5-digit hex hash that differs per object
  // and per rebuild, and a native pointer differs per call: a day of either at 10 Hz is one
  // full report and five counts. Two different errors stay two.
  test('L11 checked: hashes and pointers do not make one error many', () {
    var full = 0, counted = 0;
    for (var i = 0; i < 864000; i++) {
      final hash = (i * 2654435761 & 0xfffff).toRadixString(16).padLeft(5, '0');
      final ptr = (0x7e2c000000 + i * 4096).toRadixString(16);
      final t = errorLogText(i.isEven
          ? "FLUTTER ERROR: A RenderFlex#$hash overflowed by ${i % 90 + 1} pixels on the right. (rendering library)\n#0 frame"
          : "DART UNCAUGHT: PlatformException(error, native call failed at 0x$ptr, null, null)\n#0 frame");
      if (t == null) {
        continue;
      }
      if (t.contains("#0 frame")) {
        full++;
      } else {
        counted++;
      }
    }
    expect(full, 2, reason: "each error once in full");
    expect(counted, 10, reason: "10, 100, 1000, 10000, 100000 of each");
  });

  // The caster test's failure text comes from Java with the host as typed (Util.short_error):
  // the settings page shows it (testResult) and never writes it; toasts are written through
  // dlog, so none of them may carry that text either.
  test('L11 checked: the caster test error is shown, never written', () {
    final src = File("lib/settings_screen.dart").readAsStringSync();
    expect(src.contains('final err = eventMap["callback_error"];'), isTrue, reason: "premise: the page reads the error");
    for (final l in src.split("\n")) {
      final t = l.trim();
      if (t.startsWith("//") || !(t.contains("dlog(") || t.contains("toast("))) {
        continue;
      }
      expect(t.contains(r"$err") || t.contains(r"$why") || t.contains(r"$host") || t.contains(r"$user") || t.contains(r"$pass"), isFalse,
          reason: "a trace line with the caster test's error or a caster setting: $t");
    }
    // free text the person types is written as "(set)"; a port keeps its value
    expect(settingLogText("ntrip_port", "2101"), "setting: ntrip_port = 2101");
    for (final k in ["ntrip_host", "ntrip_user", "ntrip_pass", "ntrip_mountpoint", "ref_lat_lon", "tcp_host"]) {
      expect(settingLogText(k, "http://base.myfarm-rtk.example"), "setting: $k = (set)");
    }
  });
}
