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
  // the Log page is pushed when asked for: it opens on the file's tail, not on its end
  test('first read: a small file from its start, a big one from its last MB', () {
    expect(firstReadStart(0), 0);
    expect(firstReadStart(5000), 0);
    expect(firstReadStart(logTailBytes), 0);
    expect(firstReadStart(logTailBytes + 10), 10);
  });
}
