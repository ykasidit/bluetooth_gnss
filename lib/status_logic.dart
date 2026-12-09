// Accuracy, rate and receiver-info texts for the connected screen, from the keys the service
// sends (Java status_readouts, Rust status_fields.rs). Pure: no Flutter widgets, no IO.
import 'gnss_view.dart';
import 'l10n.dart';

/// Keys whose absence from a fix event means "no longer known": the parser and the service
/// leave them out instead of sending 0 or NaN, and paramMap would otherwise keep an old value.
const absentIsUnknown = [
  "accuracy_h_m", "accuracy_v_m", "accuracy_3d_m", "accuracy_h_src", "accuracy_v_src",
  "gst_rms", "gst_lat_sd", "gst_lon_sd", "gst_alt_sd", "diff_age_s", "diff_station",
  "rx_rate_hz", "rx_bytes_per_s", "rx_model", "rx_fw", "rx_hw", "rx_protver", "rx_battery_pct",
  // the recording's files: sent only while one is open
  "logfile_rx", "logfile_rx_n_bytes", "logfile_location", "logfile_location_n_bytes", "logfile_paused", "logfile_files", "logfile_files_n_bytes",
  "gnss_week_rollover", // sent only with a fix whose date the service corrected
  // a binary position (NAV-PVT, RaceBox) has no height in a 2D fix and no PDOP when unknown;
  // a Qstarz packet without a fix has no height
  "ANY_alt", "ANY_ellipsoidal_height", "ANY_geoidal_height", "ANY_pdop",
  // a binary position has them only with a NAV-DOP of its epoch (NMEA and Qstarz always send them)
  "hdop", "vdop",
];

/// One GPS week-number era (1024 weeks) in ms, as Java gnss_time.ERA_MS.
const gpsEraMs = 1024 * 7 * 86400000;

/// How many eras the service added to the receiver's date (event key gnss_week_rollover, 1 or
/// 2 as Java gnss_time.ERAS_MAX); 0 = none, also for anything else in the key.
int rolloverEras(Object? v) => v is int && v >= 1 && v <= 2 ? v : 0;

/// The receiver's time with the service's correction, as it is sent and recorded; null when
/// there is no correction or no time.
int? rolloverCorrectedMs(Object? receiverMs, Object? eras) {
  final n = rolloverEras(eras);
  return n > 0 && receiverMs is int && receiverMs > 0 ? receiverMs + n * gpsEraMs : null;
}

/// An event that describes a whole fix: the parser's RMC state (always has "lat"), a Qstarz
/// packet ("fix_status") or a binary position ("pvt_source"; it has "lat" only with a usable
/// fix). Other events (GGA-only counts) say nothing about these keys.
bool isFixEvent(Map<String, dynamic> ev) => ev.containsKey("lat") || ev.containsKey("fix_status") || ev.containsKey("pvt_source");

/// The [absentIsUnknown] keys a fix event left out.
Iterable<String> keysToClear(Map<String, dynamic> ev) =>
    isFixEvent(ev) ? absentIsUnknown.where((k) => !ev.containsKey(k)) : const <String>[];

/// Where the accuracy came from, as one line; "-" when nothing gives one.
String accuracySourceText(Object? h, Object? v) {
  final hs = h is String && h.isNotEmpty ? h : null;
  final vs = v is String && v.isNotEmpty ? v : null;
  if (hs == null && vs == null) {
    return "-";
  }
  if (hs != null && vs != null) {
    // "HDOP x CEP" / "VDOP x CEP" are one rule
    if (hs == vs || (hs.endsWith("DOP x CEP") && vs.endsWith("DOP x CEP"))) {
      return hs == vs ? hs : "DOP x CEP";
    }
    return "H: $hs, V: $vs";
  }
  return hs != null ? "H: $hs" : "V: $vs";
}

/// Update rate: "10.0" (Hz), "-" when unknown.
String rateText(Object? hz) => fixed(hz, 1);

/// Data rate in bytes per second, whole: "1234"; "-" when unknown.
String dataRateText(Object? bps) => bps is num && bps.isFinite && bps >= 0 ? bps.round().toString() : "-";

/// "1234 of 98765" style damage line; "-" before any packet.
String packetsText(Object? pkts, Object? bad) {
  if (pkts is! int || pkts <= 0) {
    return "-";
  }
  final b = bad is int && bad >= 0 ? bad : 0;
  return tr("{b} damaged of {pkts}", {"b": b, "pkts": pkts});
}

/// The receiver's own model / firmware rows that are known: (label, value).
List<(String, String)> receiverInfoRows(Map<String, dynamic> v) {
  final out = <(String, String)>[];
  for (final (label, key) in [
    (tr("Receiver model"), "rx_model"),
    (tr("Firmware"), "rx_fw"),
    (tr("Hardware version"), "rx_hw"),
    (tr("Protocol version"), "rx_protver"),
  ]) {
    final x = v[key];
    if (x is String && x.trim().isNotEmpty) {
      out.add((label, x.trim()));
    }
  }
  return out;
}

/// GGA fix quality key of the session: the parser's (NMEA) or the Qstarz packet's.
Object? fixQualityOf(Map<String, dynamic> v) {
  final a = v["ANY_fix_quality"];
  if (a is String && a.isNotEmpty || a is int) {
    return a;
  }
  return v["fix_quality"];
}

/// An event's mock_location_set_ts says its fix was not sent (0: an unmocked DEMO, "Send
/// positions to Android" off, no provider took it). Unknown (no event yet) is not "not sent".
bool nothingSent(Object? setTs) => setTs is int && setTs <= 0;
