// Review round R11, reviewer B: Dart checks that mirror a Java parser, and privacy.
import 'dart:convert';

import 'package:bluetooth_gnss/ntrip_logic.dart';
import 'package:bluetooth_gnss/ntrip_profiles.dart';
import 'package:bluetooth_gnss/plot_logic.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  // What Java ntrip_cfg.port_of answers (Integer.parseInt of the trimmed text, 1..65535).
  const javaPortOk = {
    "2101": true,
    "1": true,
    "65535": true,
    " 443 ": true,
    "+2101": true,
    "": false,
    "0": false,
    "65536": false,
    "-2101": false,
    "21 01": false,
    "2101.0": false,
    "2e3": false,
    "0x835": false, // 2101 as hex: int.tryParse takes it
    "0X835": false,
    "99999999999999999999": false,
  };

  test('R11-B1: a caster port is decimal digits only, as Java reads it', () {
    // int.tryParse takes "0x835" as 2101: the profile was "ready" here while the service
    // (Integer.parseInt) had no port and started no corrections, and said nothing.
    for (final e in javaPortOk.entries) {
      expect(ntripPortOf(e.key) != null, e.value, reason: "port '${e.key}'");
      expect(profileReady(NtripProfile(id: 1, host: "caster.example", port: e.key, mount: "M")), e.value, reason: "caster '${e.key}'");
      expect(profileReady(NtripProfile(id: 1, type: typeTcp, host: "base.example", port: e.key)), e.value, reason: "tcp '${e.key}'");
    }
  });

  test('R11-B1: with a port the service cannot read the screen says "not set up", not "settings differ"', () {
    // the service's answer for such a session: no corrections in it
    const sess = SessionSource(on: false);
    const prof = NtripProfile(id: 1, host: "caster.example", port: "0x835", mount: "M");
    final ready = profileReady(prof);
    // the status block's line (CorrectionsStatusLine): on = sess.on || (prefOn && !prefReady)
    final line = correctionsLine(on: sess.on || !ready, ready: ready, connected: false);
    expect(line, isNotNull, reason: "corrections are switched on and do nothing: the person is told");
    expect(line, contains("not set up"));
    // the Corrections section: "They apply from the next connection" would be false
    expect(sourceDiffers(sess, on: ready, type: prof.type, host: prof.host, port: prof.port, mount: prof.mount, tls: prof.tls), isFalse);
    // a session on port 2101 is not "the same" as a typed 0x835
    const live = SessionSource(on: true, host: "caster.example", port: 2101, mount: "M");
    expect(sourceDiffers(live, on: true, type: typeNtrip, host: "caster.example", port: "0x835", mount: "M", tls: false), isTrue);
    expect(sourceDiffers(live, on: true, type: typeNtrip, host: "caster.example", port: " 2101 ", mount: "M", tls: false), isFalse);
  });

  // Java ntrip_cfg.pos_of: split at ",", each part String.trim()med (code points <= U+0020 only)
  // and read by Double.parseDouble, which trims the same way: a no-break or full-width space
  // beside a number is a NumberFormatException there, so no GGA is ever sent.
  bool javaTakes(String s) {
    final p = s.replaceAll(RegExp(r'^[\x00-\x20]+|[\x00-\x20]+$'), '').split(',');
    if (p.length != 2) {
      return false;
    }
    final num = RegExp(r'^[\x00-\x20]*[+-]?(\d+\.?\d*([eE][+-]?\d+)?|\.\d+([eE][+-]?\d+)?)[\x00-\x20]*$');
    return p.every(num.hasMatch);
  }

  test('R11-B2: a typed GGA position the field accepts reaches the service in a form it reads', () {
    const typed = [
      "13.7563, 100.5018",
      "13.7563,100.5018",
      " -33.9 , +151.2 ",
      "13.7563,\u00a0100.5018", // no-break space, as copied from a web page
      "13.7563,\u3000100.5018", // full-width space (a Japanese keyboard)
      "\u00a013.7563 ,100.5018\u00a0",
      "35.6812\u2009,139.7671",
    ];
    for (final t in typed) {
      expect(posOf(t), isNotNull, reason: "premise: the Settings field accepts '$t'");
      final sent = ntripArgs((k) => switch (k) { 'ntrip_gga_pos' => t, 'ntrip_gga_src' => 'fixed', _ => null })['ntrip_gga_pos'];
      expect(sent, isA<String>());
      expect(javaTakes(sent as String), isTrue, reason: "'$t' sent as '$sent'");
      final a = posOf(t)!, b = posOf(sent)!;
      expect(b.$1, a.$1);
      expect(b.$2, a.$2);
    }
    // what the field refuses is sent as it is (the service refuses it too)
    for (final t in ["", "abc", "13.7", "91,0", "0,181", "1,2,3"]) {
      expect(posOf(t), isNull);
      expect(ntripArgs((k) => k == 'ntrip_gga_pos' ? t : null)['ntrip_gga_pos'], t);
    }
  });

  test('R11-B3: a stored point with the lowest 64-bit time is left out', () {
    // (-2^63).abs() is still negative, so it passed R10-B3's range check and DateTime threw
    Map<String, Object?> pt(int at) => {"n": 1, "lat": 13.0, "lon": 100.0, "at_ms": at};
    const lowest = -9223372036854775808;
    final p = storedFromJson(jsonDecode(jsonEncode(pt(lowest))));
    if (p != null) {
      // not left out: then it must be usable where it is shown and shared
      expect(() => DateTime.fromMillisecondsSinceEpoch(p.atMs, isUtc: true), returnsNormally);
    }
    expect(p, isNull);
    expect(storedFromJson(pt(8640000000000000)), isNotNull);
    expect(storedFromJson(pt(-8640000000000000)), isNotNull);
    expect(storedFromJson(pt(8640000000000001)), isNull);
    expect(storedFromJson(pt(-8640000000000001)), isNull);
    expect(storedFromJson(pt(9223372036854775807)), isNull);
  });
}
