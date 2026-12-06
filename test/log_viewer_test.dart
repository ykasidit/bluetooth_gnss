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
  issueTests();
}

// The Log page as a report tool (Dec 2026): a new-issue link that carries the start header and
// the end of the log, and never grows past what GitHub takes in a URL.
void issueTests() {
  test('issue link: header, last lines, bounded', () {
    final lines = [
      "2026-12-06 10:00:00.000:I:start: === com.clearevo.bluetooth_gnss 2026.12.061 (202612061) process start (app) ===",
      "2026-12-06 10:00:00.001:I:start: device: Google Pixel 8 (google), Android 16 API 36",
      for (var i = 0; i < 5000; i++) "2026-12-06 10:00:01.000:D:btgnss: line $i",
      "2026-12-06 10:09:00.000:D:btgnss_ui: $markLine",
    ];
    final url = issueUrl("2026.12.061+202612061", lines);
    expect(url.length, lessThan(issueBodyMax + 300));
    final body = Uri.decodeComponent(url.split("&body=")[1]);
    expect(body, contains("process start"));
    expect(body, contains("device: Google Pixel 8"));
    expect(body, contains(markLine));
    expect(body, contains("line 4999"));
    expect(body, isNot(contains(": line 0\n")));
    expect(url, startsWith(issuesNewUrl));
    // an empty log still gives a usable link
    expect(Uri.decodeComponent(issueUrl("v", []).split("&body=")[1]), contains("What happened?"));
  });
}
