// Review round R20, reviewer B: the screen's half of the event contract for a binary position
// (NAV-PVT, HNR-PVT, RaceBox). The event's half is Java test_review_r20b (r20b5).
import 'package:bluetooth_gnss/status_logic.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  // R20-B5 lib/status_logic.dart isFixEvent. A binary position that lost its fix is an event
  // with "pvt_source" and no "lat" (Rust pvt_state writes lat only for a usable fix), so it was
  // not taken as a fix event and the accuracy, heights and PDOP of the last fix stayed on
  // screen as this epoch's; a Qstarz packet without a fix ("fix_status") cleared them.
  test('R20-B5: a binary position without a fix clears what only a fix has', () {
    final lost = <String, dynamic>{"pvt_keys_v": 1, "pvt_source": "nav_pvt", "status": "Invalid", "ANY_fix_quality": 0, "ANY_rmc_ts": 1796774400000};
    expect(isFixEvent(lost), isTrue);
    final clear = keysToClear(lost).toSet();
    for (final k in ["accuracy_h_m", "accuracy_v_m", "accuracy_h_src", "ANY_alt", "ANY_ellipsoidal_height", "ANY_pdop", "hdop", "vdop"]) {
      expect(clear, contains(k), reason: k);
    }
  });

  // R19-B's leftover: hdop / vdop of a binary position are left out when no NAV-DOP is near
  test('R20-B5: a fix without hdop / vdop does not keep the last ones', () {
    final fix = <String, dynamic>{"pvt_source": "hnr_pvt", "lat": 13.75, "lon": 100.5, "ANY_pdop": 1.3};
    expect(keysToClear(fix), containsAll(<String>["hdop", "vdop"]));
    expect(keysToClear(fix), isNot(contains("ANY_pdop")));
  });

  // negative: an event that is not about a fix clears nothing, and a fix keeps what it carries
  test('R20-B5: counts-only events clear nothing; a full fix keeps its values', () {
    expect(keysToClear(<String, dynamic>{"gga_only": true, "pvt_off": "ubx_only"}), isEmpty);
    expect(keysToClear(<String, dynamic>{"GN_GGA_count": 3}), isEmpty);
    final full = <String, dynamic>{"lat": 1.0, "lon": 2.0, "hdop": 0.9, "vdop": 1.2, "accuracy_h_m": 0.5};
    final clear = keysToClear(full).toSet();
    expect(clear.contains("hdop") || clear.contains("vdop") || clear.contains("accuracy_h_m"), isFalse);
  });
}
