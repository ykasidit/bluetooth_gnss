import 'l10n.dart';
// Pure decisions for the screens: no widgets, no channels, no clock (inputs only), so
// tests run them from plain values.

/// The system permission names as a person reads them.
String permissionLabel(String p) {
  switch (p) {
    case "android.permission.BLUETOOTH_CONNECT":
    case "android.permission.BLUETOOTH_SCAN":
    case "android.permission.BLUETOOTH":
    case "android.permission.BLUETOOTH_ADMIN":
      return tr("Nearby devices");
    case "android.permission.ACCESS_FINE_LOCATION":
    case "android.permission.ACCESS_COARSE_LOCATION":
    case "android.permission.ACCESS_BACKGROUND_LOCATION":
      return tr("Location");
    case "android.permission.POST_NOTIFICATIONS":
      return tr("Notifications");
    case "android.permission.NEARBY_WIFI_DEVICES":
      return tr("Nearby devices");
  }
  final i = p.lastIndexOf('.');
  final s = i >= 0 ? p.substring(i + 1) : p;
  return s.replaceAll('_', ' ').toLowerCase();
}

/// One label per kind, in a stable order.
List<String> permissionLabels(List<String> perms) {
  final out = <String>[];
  for (final p in perms) {
    final l = permissionLabel(p);
    if (!out.contains(l)) {
      out.add(l);
    }
  }
  return out;
}

/// A paired device as get_bd_list reports it.
class PairedDevice {
  final String addr;
  final String name;
  final int majorClass; // BluetoothClass.Device.Major, -1 unknown
  final bool spp; // advertises the Serial Port service (cached UUIDs, may be missing)
  final int type; // BluetoothDevice.getType(): 1 classic, 2 LE only, 3 dual, 0 unknown
  const PairedDevice(this.addr, this.name, {this.majorClass = -1, this.spp = false, this.type = 0});

  static PairedDevice? fromMap(Object? m) {
    if (m is! Map) {
      return null;
    }
    final addr = m["addr"];
    if (addr is! String || addr.isEmpty) {
      return null;
    }
    final name = m["name"];
    final mc = m["major_class"];
    final spp = m["spp"];
    final type = m["type"];
    return PairedDevice(addr, name is String && name.isNotEmpty ? name : addr,
        majorClass: mc is int ? mc : -1, spp: spp == true, type: type is int ? type : 0);
  }
}

// BluetoothClass.Device.Major values that are never a GPS receiver
const _majorPhone = 0x0200, _majorAudio = 0x0400, _majorComputer = 0x0100;
const _majorPeripheral = 0x0500, _majorWearable = 0x0700, _majorToy = 0x0800, _majorHealth = 0x0900;

const _receiverWords = [
  "gps", "gnss", "glo", "bad elf", "badelf", "qstarz", "xgps", "holux", "ecodroid", "rtk",
  "ublox", "u-blox", "ardusimple", "garmin", "dual", "emlid", "reach", "trimble", "geode",
  "arrow", "sxblue", "f9p", "um980", "simplertk", "sparkfun", "nmea", "gns", "bt-q", "navilock",
];

/// Likely a GPS receiver: only used to sort, never to hide (the UUID cache can be empty).
bool looksLikeReceiver(PairedDevice d) {
  final n = d.name.toLowerCase();
  for (final w in _receiverWords) {
    if (n.contains(w)) {
      return true;
    }
  }
  return d.spp && !_neverReceiver(d.majorClass);
}

bool _neverReceiver(int major) =>
    major == _majorPhone || major == _majorAudio || major == _majorComputer ||
    major == _majorPeripheral || major == _majorWearable || major == _majorToy ||
    major == _majorHealth;

/// (likely receivers, other paired devices), each by name; [lastUsed] first in its group.
(List<PairedDevice>, List<PairedDevice>) sortPaired(List<PairedDevice> all, String lastUsed) {
  final a = <PairedDevice>[], b = <PairedDevice>[];
  for (final d in all) {
    (looksLikeReceiver(d) || d.addr == lastUsed ? a : b).add(d);
  }
  int cmp(PairedDevice x, PairedDevice y) {
    if (x.addr == lastUsed) {
      return -1;
    }
    if (y.addr == lastUsed) {
      return 1;
    }
    return x.name.toLowerCase().compareTo(y.name.toLowerCase());
  }
  a.sort(cmp);
  b.sort(cmp);
  return (a, b);
}

/// The end of the address only: tells two receivers of one model apart.
String shortAddr(String addr) => addr.length <= 5 ? addr : "...${addr.substring(addr.length - 5)}";

/// demoLocal: a DEMO replay that is shown here only, by the person's choice (nothing to fix).
/// off: "Send positions to Android" is off in Settings (WP7).
/// shownStale: demoLocal or off, and no new position came (the receiver or the replay stopped).
enum SendState { waiting, sending, stale, noFix, notSent, noRmc, demoLocal, off, shownStale }

/// What other apps get right now, from the last engine event and the clock.
/// [lastEv]: status, mock_location_set_ts, mock_location_system_ts of the last event, or empty.
(SendState, double) sendState(Map<String, dynamic> lastEv, int nowMs) {
  if (lastEv.isEmpty) {
    return (SendState.waiting, 0);
  }
  if (lastEv["status"] == "Invalid") {
    // the epoch said "no fix"; once epochs stop nothing says so any more (R28-A1: the headline
    // and "give it a clear view of the sky" stood for good over a receiver that sent nothing)
    final shown = lastEv["shown_ms"];
    if (shown is int && nowMs - shown >= sendFreshFor(lastEv["send_gap_ms"])) {
      return (SendState.waiting, (nowMs - shown) / 1000.0); // an age: waiting again, not a session's start
    }
    return (SendState.noFix, 0);
  }
  final demo = lastEv["mock_demo_not_sent"] == true;
  if (demo || lastEv["mock_send_off"] == true) {
    // shown here only: still a position that ages when no new one comes (R24-A3: a receiver
    // that went silent kept its last position on screen as this moment's, for good)
    final sys = lastEv["mock_location_system_ts"], shown = lastEv["shown_ms"];
    final at = sys is int ? sys : shown;
    if (at is int && nowMs - at >= sendFreshFor(lastEv["send_gap_ms"])) {
      return (SendState.shownStale, (nowMs - at) / 1000.0);
    }
    return (demo ? SendState.demoLocal : SendState.off, 0);
  }
  final ts = lastEv["mock_location_set_ts"];
  if (ts is! int) {
    return (SendState.waiting, 0);
  }
  if (ts == 0) {
    // the headline stays true of the last position (R28-A); the age says the fixes stopped,
    // so the values around it are drawn as old only then (R33-A1)
    final shown = lastEv["shown_ms"];
    final old = shown is int && nowMs - shown >= sendFreshFor(lastEv["send_gap_ms"]);
    return (SendState.notSent, old ? (nowMs - shown) / 1000.0 : 0);
  }
  final sys = lastEv["mock_location_system_ts"];
  final sent = sys is int ? sys : ts;
  final age = (nowMs - sent) / 1000.0;
  return (age * 1000 < sendFreshFor(lastEv["send_gap_ms"]) ? SendState.sending : SendState.stale, age);
}

/// A sent position is "being sent" for this long: the next one of a 1 Hz or faster receiver is due.
const sendFreshMs = 3000;

/// The longest interval between positions taken as a receiver's own rhythm (as the service's
/// stall watch, rhythm_step); a longer gap is a stop.
const sendRhythmMaxMs = 30000;

/// How long the last sent position counts as "being sent", from the receiver's interval
/// [gapMs] (the shorter of the last two gaps between sent positions, null = not known yet):
/// two intervals and a second for a receiver slower than 1 Hz, as the service's stall rule.
/// A receiver set to one fix every 5 s was "No new position" for 2 s of every 5 (R23-A1).
int sendFreshFor(Object? gapMs) {
  if (gapMs is! int || gapMs <= 1000 || gapMs > sendRhythmMaxMs) {
    return sendFreshMs;
  }
  return 2 * gapMs + 1000;
}

/// The receiver's interval after one more epoch at [sentMs] (the phone's clock): (the time
/// kept, the last gap, the interval to judge by). A gap that is not a rhythm (a stop, time
/// going back, events queued and delivered in one millisecond) tells nothing new and keeps
/// what was learned ([lastGapMs], [judged]: the interval judged by so far): forgetting it
/// made a receiver with one epoch every 10 s "No new position" for 7 s of every 10 after
/// each of its first two epochs that followed a stop (R27-A1). A real change of rate still
/// shows: the shorter of the last two gaps counts.
(int, int, int?) sendGapStep(int lastSentMs, int lastGapMs, int sentMs, [int? judged]) {
  final gap = lastSentMs > 0 ? sentMs - lastSentMs : 0;
  if (gap <= 0 || gap > sendRhythmMaxMs) {
    return (sentMs, lastGapMs, lastSentMs > 0 ? judged : null);
  }
  return (sentMs, gap, lastGapMs > 0 ? (gap < lastGapMs ? gap : lastGapMs) : null);
}

String sendStateTitle(SendState s) {
  switch (s) {
    case SendState.sending:
      return tr("Sending location to your apps");
    case SendState.noFix:
      return tr("Receiver has no fix - nothing is sent");
    case SendState.stale:
    case SendState.shownStale:
      return tr("No new position from the receiver");
    case SendState.notSent:
      return tr("Android did not take the position - nothing is sent");
    case SendState.waiting:
      return tr("Waiting for data from the receiver");
    case SendState.noRmc:
      return tr("The receiver sends no RMC sentence - nothing is sent");
    case SendState.demoLocal:
      return tr("DEMO - shown here only, nothing is sent");
    case SendState.off:
      return tr("Not sending to Android - turned off in Settings");
  }
}

String sendStateDetail(SendState s, double ageSecs, {String source = "bt"}) {
  switch (s) {
    case SendState.sending:
      return ageSecs < 1.5 ? tr("Last position sent just now") : tr("Last position sent {ageSecs} s ago", {"ageSecs": ageSecs.toStringAsFixed(0)});
    case SendState.stale:
      return tr("Last position sent {ageSecs} s ago", {"ageSecs": ageSecs.toStringAsFixed(0)});
    case SendState.shownStale:
      return tr("Last position received {ageSecs} s ago", {"ageSecs": ageSecs.toStringAsFixed(0)});
    case SendState.noFix:
      return tr("Give the receiver a clear view of the sky. A cold start can take a few minutes.");
    case SendState.notSent:
      return tr("Android did not take the position yet. Check that Bluetooth GNSS is the mock location app.");
    case SendState.waiting:
      if (source == demoSourceId && ageSecs > 0) {
        // waiting again after epochs that reached the screen (R29-A2): not "the file has none"
        return tr("Nothing the app can show has arrived from the DEMO replay for {ageSecs} s.", {"ageSecs": ageSecs.toStringAsFixed(0)});
      }
      if (source == demoSourceId) {
        return tr("If this stays, the DEMO file has no NMEA positions the app can read."); // no receiver in a replay (R20-A2)
      }
      return source == "usb"
          ? tr("If this stays, the receiver may not be sending NMEA data. Check the baud rate (Change > USB).")
          : tr("If this stays, the receiver may not be sending NMEA data.");
    case SendState.noRmc:
      return tr("Position data (GGA) arrives, but Android needs the RMC sentence. Turn on RMC output in the receiver's settings if it has one.");
    case SendState.demoLocal:
      return tr("The positions come from a recorded file. Other apps get nothing unless you turn that on in Settings > DEMO replay.");
    case SendState.off:
      return tr("The receiver is connected and shown here. Apps that use Android's location get nothing until you turn on Settings > Sent to Android > Send positions to Android.");
  }
}

enum SpeedUnit { kmh, mph, knots }

/// Default unit by the phone's region: the few countries that sign roads in mph.
SpeedUnit defaultSpeedUnit(String? countryCode) {
  const mph = {"US", "GB", "LR", "MM", "PR", "VI", "GU", "AS", "MP", "BS", "BZ", "AG", "DM", "GD", "KN", "LC", "VC", "VG", "KY", "FK", "SH", "WS"};
  return mph.contains((countryCode ?? "").toUpperCase()) ? SpeedUnit.mph : SpeedUnit.kmh;
}

SpeedUnit speedUnitOf(String? pref, String? countryCode) {
  switch (pref) {
    case "kmh":
      return SpeedUnit.kmh;
    case "mph":
      return SpeedUnit.mph;
    case "knots":
      return SpeedUnit.knots;
  }
  return defaultSpeedUnit(countryCode);
}

/// [kmh] from the receiver; null or non-finite stays unknown.
String speedText(Object? kmh, SpeedUnit u) {
  if (kmh is! num || !kmh.isFinite) {
    return "-";
  }
  switch (u) {
    case SpeedUnit.kmh:
      return "${kmh.toStringAsFixed(1)} km/h";
    case SpeedUnit.mph:
      return "${(kmh / 1.609344).toStringAsFixed(1)} mph";
    case SpeedUnit.knots:
      return "${(kmh / 1.852).toStringAsFixed(1)} kn";
  }
}

/// A number from the receiver, or "-" when it did not send one.
String numText(Object? v, int digits, String unit) {
  if (v is! num || !v.isFinite) {
    return "-";
  }
  return "${v.toStringAsFixed(digits)}${unit.isEmpty ? "" : " $unit"}";
}

/// NMEA GGA fix quality as words.
String fixQualityText(Object? q) {
  // GGA quality as a number, or the Rust parser's nmea FixType name (Debug: "Gps", "FloatRtk", ...);
  // words as NMEA 0183 4.x and u-blox tools use them
  final v = q is int ? q : (q is String ? int.tryParse(q) : null);
  final byNum = [tr("No fix"), tr("Autonomous"), "DGNSS", "PPS", tr("RTK fixed"), tr("RTK float"), tr("Dead reckoning"), tr("Manual"), tr("Simulation")];
  if (v != null) {
    return v >= 0 && v < byNum.length ? byNum[v] : "-";
  }
  if (q is String && q.isNotEmpty) {
    const byName = {
      "invalid": 0, "gps": 1, "dgps": 2, "pps": 3, "rtk": 4, "floatrtk": 5, "estimated": 6, "manual": 7, "simulation": 8,
    };
    final i = byName[q.toLowerCase()];
    return i == null ? q : byNum[i];
  }
  return "-";
}

/// The corrections line on the connected screen.
String ntripLine({required bool configured, required bool enabled, required bool connected, required int packets}) {
  // the service's word first: the settings can change while a session runs
  if (connected) {
    return packets > 0 ? tr("Connected, {packets} packets received", {"packets": packets}) : tr("Connected, waiting for data");
  }
  if (!enabled) {
    return tr("Off");
  }
  if (!configured) {
    return tr("Not set up");
  }
  return tr("Not connected");
}

/// Test offsets that move the position every app receives; any non-zero one is shown as a banner.
bool offsetsActive(Map<String, String?> prefs) {
  for (final k in const ["mock_lat_offset_meters", "mock_lon_offset_meters", "mock_alt_offset_meters"]) {
    final v = double.tryParse(prefs[k] ?? "0") ?? 0;
    if (v != 0) {
      return true;
    }
  }
  return false;
}

/// "1.2 km north, 300 m east" for the long-press confirmation.
String offsetText(double latM, double lonM) {
  String one(double m, String pos, String neg) {
    final a = m.abs();
    final d = a >= 1000 ? "${(a / 1000).toStringAsFixed(1)} km" : "${a.toStringAsFixed(0)} m";
    return tr(m >= 0 ? pos : neg, {"d": d});
  }
  return "${one(latM, "{d} north", "{d} south")}${tr(", ")}${one(lonM, "{d} east", "{d} west")}";
}

/// Garmin's GLO manual tips apply when the chosen receiver is a GLO.
bool isGarminGlo(String name) => name.toLowerCase().startsWith("garmin glo");

// ---- receiver sources (Dec 2026): Bluetooth, and USB serial / TCP as beta ----
// Contract with the service (bluetooth_gnss_service parse_source / stream_link): connect args
// source "bt"|"usb"|"tcp", usb_device_name, usb_vendor_id, usb_product_id, usb_baud, tcp_host, tcp_port.

const sourceIds = ["bt", "usb", "tcp", "serial"];
Map<String, String> get sourceLabels => {"bt": "Bluetooth", "usb": "USB", "tcp": tr("Network"), "serial": tr("Serial port")};
const betaSources = {"usb", "tcp", "serial"};

/// Speeds a device serial port is offered at (Java serial_port.BAUDS, Rust serial_port BAUDS).
const serialBauds = [1200, 2400, 4800, 9600, 19200, 38400, 57600, 115200, 230400, 460800, 921600];
const defaultSerialBaud = 9600;
const serialHint = "/dev/ttyS1"; // a path, the same in every language

/// The service's rule for a serial port path (Java serial_port.path_ok, Rust path_ok):
/// /dev/tty followed by letters, digits, _ - . only, at most 64 characters, no "..".
bool serialPathOk(String p) =>
    p.length <= 64 && p.length > "/dev/tty".length && p.startsWith("/dev/tty") && !p.contains("..") &&
    RegExp(r"^[A-Za-z0-9_.\-]+$").hasMatch(p.substring(5));
const usbBauds = [4800, 9600, 19200, 38400, 57600, 115200, 230400, 460800, 921600];
const defaultUsbBaud = 9600;

/// "demo" (a recorded file replayed, WP8) is chosen from the picker's DEMO entry, not a tab.
const demoSourceId = "demo";

String sourceOf(Object? pref) => pref is String && (sourceIds.contains(pref) || pref == demoSourceId) ? pref : "bt";

/// What the DEMO is called on every screen: always starts with DEMO.
String demoName(Object? uri, Object? name) {
  final u = (uri ?? "").toString().trim();
  if (u.isEmpty) {
    return tr("DEMO replay (bundled track)");
  }
  final n = (name ?? "").toString().trim();
  return n.isEmpty ? tr("DEMO replay (a file you chose)") : tr("DEMO replay ({n})", {"n": n});
}

/// Null when the host and port are usable, else why not (same rules as the service's tcp_conn
/// parse_host / parse_port: no "host:port" in the host, port 1..65535).
String? tcpError(String host, String port) {
  final h = host.trim();
  if (h.isEmpty) {
    return tr("Enter the receiver's address");
  }
  if (h.contains(" ") || h.contains("/") || (h.contains(":") && !h.contains("::") && h.split(":").length == 2)) {
    return tr("Enter the address without a port or path");
  }
  final p = int.tryParse(port.trim());
  if (p == null || p < 1 || p > 65535) {
    return tr("Port must be 1 to 65535");
  }
  return null;
}

/// What the main button and the status call the chosen USB/TCP receiver ("" = none chosen).
String streamName(String source, Map<String, Object?> p) {
  String s(String k) => (p[k] ?? "").toString().trim();
  switch (source) {
    case "usb":
      if (s("usb_device_name").isEmpty && s("usb_vendor_id").isEmpty) {
        return "";
      }
      return s("usb_product_name").isNotEmpty ? s("usb_product_name") : tr("USB receiver");
    case "tcp":
      return tcpError(s("tcp_host"), s("tcp_port")) == null ? "${s("tcp_host")}:${s("tcp_port")}" : "";
    case "serial":
      return serialPathOk(s("serial_path")) ? s("serial_path") : "";
    case demoSourceId:
      return demoName(p["demo_uri"], p["demo_name"]);
  }
  return "";
}

/// The advice under "Connecting": what matters for this kind of link.
String connectingAdvice(String source) => switch (source) {
      "usb" => tr("Make sure the receiver is switched on and its USB cable is plugged in."),
      "tcp" => tr("Make sure the receiver is switched on and this device is on its network."),
      "serial" => tr("Make sure the receiver is switched on and wired to this device's serial port."),
      demoSourceId => tr("DEMO: replaying a recorded file, no receiver is needed."),
      _ => tr("Make sure the receiver is switched on and near this device."),
    };

/// The source part of the connect args. Bluetooth sends only source "bt" (the rest as before).
Map<String, Object?> sourceArgs(String source, Map<String, Object?> p) {
  String s(String k) => (p[k] ?? "").toString().trim();
  switch (source) {
    case "usb":
      return {
        "source": "usb",
        "usb_device_name": s("usb_device_name"),
        "usb_vendor_id": s("usb_vendor_id"),
        "usb_product_id": s("usb_product_id"),
        "usb_baud": s("usb_baud").isEmpty ? "$defaultUsbBaud" : s("usb_baud"),
        "usb_port": s("usb_port").isEmpty ? "0" : s("usb_port"),
      };
    case "tcp":
      return {"source": "tcp", "tcp_host": s("tcp_host"), "tcp_port": s("tcp_port")};
    case "serial":
      return {"source": "serial", "serial_path": s("serial_path"), "serial_baud": s("serial_baud").isEmpty ? "$defaultSerialBaud" : s("serial_baud")};
    case demoSourceId:
      // an empty uri = the bundled track; demo_mock off unless the person turned it on (with a warning)
      return {"source": demoSourceId, "demo_uri": s("demo_uri"), "demo_mock": p["demo_mock"] == true};
  }
  return {"source": "bt"};
}

/// The attached USB device that is the saved receiver: same vendor and product (the bus name only
/// picks between two of one model; Android renames on a replug and reuses freed names), else the
/// same name when no ids were saved, else the only device when nothing was named. Null when none fits.
Map<String, Object?>? findUsbDevice(List<Map<String, Object?>> devs, Map<String, Object?> p) {
  String s(Object? v) => (v ?? "").toString().trim();
  int? id(Object? v) {
    final t = s(v).toLowerCase();
    return t.startsWith("0x") ? int.tryParse(t.substring(2), radix: 16) : (num.tryParse(t)?.toInt());
  }

  final name = s(p["usb_device_name"]);
  final vid = id(p["usb_vendor_id"]), pid = id(p["usb_product_id"]);
  if (vid != null && pid != null) {
    // the ids name the receiver; the bus name only picks between two of the same model (Android
    // gives a freed bus name to the next device plugged in)
    final same = devs.where((d) => id(d["vendor_id"]) == vid && id(d["product_id"]) == pid).toList();
    if (same.isEmpty) {
      return null;
    }
    return same.firstWhere((d) => s(d["name"]) == name, orElse: () => same.first);
  }
  if (name.isNotEmpty) {
    final byName = devs.where((d) => s(d["name"]) == name);
    return byName.isEmpty ? null : byName.first;
  }
  // nothing named at all: the only device attached (as the service's find_device)
  return devs.length == 1 ? devs.first : null;
}
