import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/const.dart';
import 'package:flutter_test/flutter_test.dart';

// Review round 3 #3: the "Location sent" line must not stay green when nothing is sent.
void main() {
  const now = 1000000;

  test('fresh mock is OK', () {
    final s = mockStatusFor({"mock_location_set_ts": now - 500}, now);
    expect(s, startsWith(okMark));
  });

  test('old mock is expired', () {
    final s = mockStatusFor({"mock_location_set_ts": now - 5000}, now);
    expect(s, startsWith(errorMark));
  });

  test('nothing registered (ts 0) is not OK', () {
    final s = mockStatusFor({"mock_location_set_ts": 0}, now);
    expect(s, startsWith(errorMark));
  });

  test('void RMC (no fix) turns the line red', () {
    final s = mockStatusFor({"status": "Invalid", "lat": null, "lon": null}, now);
    expect(s, isNotNull);
    expect(s, startsWith(errorMark));
  });

  test('unrelated event leaves the line alone', () {
    expect(mockStatusFor({"foo": 1}, now), isNull);
  });
}
