import 'datum_logic.dart';
import 'l10n.dart';
// Mock location options (WP7): what goes to Android and how. Pure: prefs in, args / texts out.
// The service applies them (mock_opts.java); the widgets are in mock_options.dart.

/// Pref keys, also the arg names the service reads (mock_opts.java ARG_*).
const prefMockSend = "mock_send";
const prefMockAltRef = "mock_alt_ref";
const prefMockAntennaH = "mock_antenna_height_m";
const prefMockHoldKmh = "mock_hold_kmh";
const prefMockCompass = "mock_compass_bearing";
const prefMockSystemTime = "mock_timestamp_use_system_time";
const prefMockCourseFilter = "mock_course_filter";

/// Course smoothing levels; 0 = off (mock_opts.COURSE_FILTER_MAX). Level n weighs a new course 1/(n+1).
const List<int> courseFilterChoices = [0, 1, 2, 3, 4, 5];

int courseFilterOf(Object? v) {
  final n = v is num ? v : num.tryParse("${v ?? ''}");
  return n != null && n == n.roundToDouble() && courseFilterChoices.contains(n.toInt()) ? n.toInt() : 0;
}

String courseFilterLabel(int n) => n == 0 ? tr("Off") : tr("Level {n}", {"n": n});

const altEllipsoidal = "ellipsoidal";
const altMsl = "msl";
const altGeoidModel = "geoid_model"; // WP18: ellipsoidal height minus the imported model

Map<String, String> get altRefLabels => {
  altEllipsoidal: tr("Ellipsoidal (WGS84)"),
  altMsl: tr("Mean sea level, as the receiver reports"),
  altGeoidModel: tr("Height from an imported geoid model"),
};

/// Offered hold speeds in km/h; 0 = off (mock_opts.HOLD_KMH).
const List<int> holdKmhChoices = [0, 1, 2, 3, 5];

/// mock_opts.ANTENNA_H_MAX_M
const double antennaHMax = 100;

bool mockSendOf(Object? v) => v is bool ? v : true;

/// What the session the Connect button would start gives other apps: positions ("sends"),
/// nothing because it is a DEMO replay shown here only ("demo"), or nothing because "Send
/// positions to Android" is off ("off"). [demo] as demoSessionOf() answers.
/// With sending off but the NMEA output on ([nmeaOut]) the apps that read it still get the
/// receiver's sentences ("nmea"): the output has its own switch (R9-B1).
String idleSendKind(String demo, Object? mockSend, {bool nmeaOut = false, bool rtcmOut = false}) =>
    demo == "local" ? "demo" : (mockSendOf(mockSend) ? "sends" : (nmeaOut ? "nmea" : (rtcmOut ? "rtcm" : "off")));

/// The idle screen's line for a session that sends nothing; "" when it sends (R8-A2).
String idleNoSendText(String kind) => switch (kind) {
      "demo" => tr("DEMO replay shown here only: other apps get no position from it."),
      "off" => tr("Sending to Android is turned off in Settings: other apps get no position from this app."),
      "nmea" => tr(
          "Sending to Android is turned off in Settings: apps that use Android's location get no position from this app. The NMEA output is on: while connected it sends the receiver's sentences."),
      "rtcm" => tr(
          "Sending to Android is turned off in Settings: apps that use Android's location get no position from this app. The NTRIP server or local caster is on: while connected it sends the receiver's correction data."),
      _ => "",
    };

String altRefOf(Object? v) => v == altMsl || v == altGeoidModel ? v as String : altEllipsoidal;

/// The stored antenna height in metres; anything unusable is 0 (none).
double antennaHOf(Object? v) {
  final d = v is num ? v.toDouble() : double.tryParse("${v ?? ''}".trim());
  if (d == null || d.isNaN || d.isInfinite || d < 0 || d > antennaHMax) {
    return 0;
  }
  return d;
}

int holdKmhOf(Object? v) {
  final n = v is num ? v : num.tryParse("${v ?? ''}");
  return n != null && holdKmhChoices.contains(n) ? n.toInt() : 0;
}

/// The typed antenna height: null = fine, else why not.
String? antennaHError(String? s) {
  final t = (s ?? "").trim();
  if (t.isEmpty) {
    return null; // empty = none
  }
  final d = double.tryParse(t);
  if (d == null || d.isNaN || d.isInfinite) {
    return tr("A number of metres, for example 1.8");
  }
  if (d < 0 || d > antennaHMax) {
    return tr("Between 0 and {antennaHMax} m", {"antennaHMax": antennaHMax.toStringAsFixed(0)});
  }
  return null;
}

/// What the connect and live args carry (the service reads the same names).
Map<String, Object> mockOptArgs(Object? Function(String) get) => {
      prefMockSend: mockSendOf(get(prefMockSend)),
      prefMockAltRef: altRefOf(get(prefMockAltRef)),
      prefMockAntennaH: antennaHOf(get(prefMockAntennaH)),
      prefMockHoldKmh: holdKmhOf(get(prefMockHoldKmh)),
      prefMockCompass: get(prefMockCompass) == true,
      prefMockSystemTime: get(prefMockSystemTime) is bool ? get(prefMockSystemTime) as bool : true,
      ...datumArgs(get),
      prefMockCourseFilter: courseFilterOf(get(prefMockCourseFilter)),
    };

/// Banner lines for options that move or freeze the position other apps get; empty = no banner.
/// With "Send positions to Android" off nothing is sent: the lines say what they still change.
/// [demo] "local" = a DEMO replay shown here only: the service applies none of them (setMock
/// returns before the offset, the antenna height and the hold), so the lines say just that.
/// [datumId] = the running session's datum when it is known (its custom parameters are not).
List<String> mockShiftNotices(Object? Function(String) get, {String demo = "", Object? datumId}) {
  final out = <String>[];
  final send = mockSendOf(get(prefMockSend));
  final h = antennaHOf(get(prefMockAntennaH));
  if (h > 0) {
    final a = {"h": h.toStringAsFixed(2)};
    out.add(demo == "local"
        ? tr("Antenna height {h} m is set. It is not subtracted in a DEMO replay shown here only", a)
        : send
            ? tr("Antenna height {h} m is subtracted from the altitude sent to other apps", a)
            : tr("Antenna height {h} m is subtracted from the altitude shown and recorded here", a));
  }
  final k = holdKmhOf(get(prefMockHoldKmh));
  if (k > 0) {
    out.add(demo == "local"
        ? tr("Hold below {k} km/h is set. A DEMO replay shown here only is not held", {"k": k})
        : send
            ? tr("The position sent to other apps is held while slower than {k} km/h", {"k": k})
            : tr("The position shown and recorded here is held while slower than {k} km/h", {"k": k}));
  }
  final d = datumNotice(get, send: send, demo: demo, id0: datumId);
  if (d != null) {
    out.add(d);
  }
  return out;
}

/// The layers sheet's line under "Accuracy circle": "sent to Android" only for a session that
/// sends (R20-A1: it said so for a DEMO replay shown here only and with sending off).
String accuracyCircleNote(Object? send, {String demo = ""}) => demo == "local" || !mockSendOf(send)
    ? tr("Radius = the accuracy of the position shown here")
    : tr("Radius = the accuracy sent to Android");

/// The layers sheet's line under "Positions by system" for a receiver that sends them.
String systemsNote(String systems, Object? send, {String demo = ""}) => demo == "local" || !mockSendOf(send)
    ? tr("Sent by the receiver: {systems}.", {"systems": systems})
    : tr("Sent by the receiver: {systems}. Apps still get the receiver's combined position.", {"systems": systems});

/// The map's hint over a marker that is not this moment's position: "being sent" only for a
/// session that sends (R26-A2: it said "no new fix is being sent" with sending off and for a
/// DEMO replay shown here only, where no fix is ever sent).
/// [notTaken]: positions still arrive and the marker follows them, but no Android provider
/// takes them (R26-A3: that marker is not a "last known" one).
String oldPositionHint(Object? send, {String demo = "", bool notTaken = false}) => demo == "local" || !mockSendOf(send)
    ? tr("Last known position: no new position is arriving")
    : notTaken
        ? tr("This position is not sent: Android did not take it")
        : tr("Last known position: no new fix is being sent");

/// The test-offset banner's text.
String offsetNotice(Object? send, {String demo = ""}) => demo == "local"
    ? tr("A test offset is set. It does not move a DEMO replay shown here only")
    : mockSendOf(send)
        ? tr("A test offset moves the position sent to other apps")
        : tr("A test offset moves the position shown and recorded here");

/// The map's long-press question for an offset [where] ("12 m north, 3 m east") of the receiver,
/// or null when a long press sets none: the service moves no DEMO replay shown here only (R11-A2).
String? mapOffsetQuestion(Object? send, String where, {String demo = ""}) => demo == "local"
    ? null
    : mockSendOf(send)
        ? tr("Every app will get a position {lonM} of the receiver, until you remove the offset. Use this only to check that your map app follows.", {"lonM": where})
        : tr("The position shown and recorded here will be {where} of the receiver, until you remove the offset. Other apps get no position: Send positions to Android is off.", {"where": where});

/// Which altitude apps get, in words, from the service's alt_type and the setting.
/// [src]: the service's mock_alt_src with the geoid model chosen ("geoid_model" or "msl").
String altSentText(Object? altType, Object? ref, [Object? src]) {
  if (altType == "ellipsoidal") {
    return tr("Ellipsoidal (WGS84)");
  }
  if (altType != "orthometric") {
    return "-";
  }
  if (altRefOf(ref) == altGeoidModel) {
    return src == "geoid_model"
        ? tr("From the imported geoid model")
        : tr("Mean sea level (no geoid model for this place, or no geoid separation from the receiver)");
  }
  return altRefOf(ref) == altEllipsoidal ? tr("Mean sea level (the receiver sent no geoid separation)") : tr("Mean sea level");
}

/// The setting's subtitle: what Android apps expect and what they get.
String altRefHelp(String ref) => ref == altGeoidModel
    ? tr("The receiver's ellipsoidal height minus the geoid height from the model you imported (below). Where the model has no value, or without the receiver's geoid separation, the receiver's mean-sea-level height is sent and Sent to Android says so.")
    : ref == altMsl
    ? tr("Apps get the receiver's mean-sea-level height. Android documents Location altitude as WGS84 ellipsoidal, so apps that convert it themselves will be off by the geoid separation.")
    : tr("Android's convention. Sent when the receiver reports its geoid separation (NMEA GGA); otherwise the mean-sea-level height is sent and Sent to Android says so.");

String bearingSrcText(Object? src) {
  switch (src) {
    case "course":
      return tr("Receiver's course (moving)");
    case "compass":
      return tr("Phone compass (stopped)");
  }
  return "-";
}

/// The status block's line while a position is held.
String heldText(Object? kmh, {Object? send}) {
  final k = holdKmhOf(kmh);
  final h = k > 0 ? tr(" (below {k} km/h)", {"k": k}) : "";
  return mockSendOf(send)
      ? tr("Held while stopped{h}: other apps get the stop position, not the live one.", {"h": h})
      : tr("Held while stopped{h}: the stop position is shown and recorded, not the live one.", {"h": h});
}

/// Settings > Test offsets: what an offset moves. With "Send positions to Android" off nothing is
/// sent to other apps; the offset still moves what is shown and recorded here (R14-A11).
String testOffsetsHint(Object? send) => send == false
    ? tr("Move the position shown and recorded here, for testing only. A banner shows while any is set.")
    : tr("Move the position sent to other apps, for testing only. A banner shows while any is set.");
