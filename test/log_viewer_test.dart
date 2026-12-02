import 'package:bluetooth_gnss/log_viewer.dart';
import 'package:flutter_test/flutter_test.dart';

// Review round 4 #3: the Messages tab must keep showing lines after the trace file restarts.
void main() {
  test('file restarted below the read offset: read from the start', () {
    expect(nextReadStart(120, 100000000), 0);
  });
  test('file grew: keep the offset', () {
    expect(nextReadStart(5000, 4000), 4000);
  });
}
