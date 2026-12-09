// Datum transformation and geoid model settings (WP18), pure: prefs in, args / texts out. The
// service does the maths (Java datum.java, geoid_grid.java); the widgets are in datum_settings.dart.
import 'l10n.dart';

const prefDatum = "mock_datum"; // also the arg names the service reads (datum.ARG, ARG_CUSTOM)
const prefDatumCustom = "mock_datum_custom";

const datumOff = "off";
const datumCustom = "custom";

/// Presets (Java datum.PRESETS) and their sources.
const List<String> datumPresets = ["etrf2020", "etrf2014", "etrf2000", "osgb36"];

String datumLabel(String id) => switch (id) {
      "etrf2020" => "ETRF2020",
      "etrf2014" => "ETRF2014",
      "etrf2000" => "ETRF2000",
      "osgb36" => tr("OSGB36 (Great Britain, Helmert only)"),
      datumCustom => tr("Custom parameters"),
      _ => tr("Off: WGS84 as received"),
    };

String datumHelp(String id) => switch (id) {
      "etrf2020" || "etrf2014" || "etrf2000" =>
        tr("From ITRF2020 with the 14 parameters of EUREF Technical Note 1 at the date of each fix. The receiver's position is taken as ITRF2020: right for an autonomous fix, not for one from corrections that already give ETRS89."),
      "osgb36" => tr("Ordnance Survey's Helmert parameters from ETRS89. Ordnance Survey says this is good to about 3.5 m; its OSTN15 grid is the accurate one."),
      datumCustom => tr("A 7-parameter Helmert transformation from WGS84 with your own parameters."),
      _ => tr("Android documents a location as WGS84. Most apps expect it."),
    };

String datumOf(Object? v) => v is String && (datumPresets.contains(v) || v == datumCustom) ? v : datumOff;

/// The ellipsoids offered for custom parameters (Java datum.ELLIPSOIDS).
const Map<String, String> datumEllipsoids = {
  "grs80": "GRS 1980",
  "wgs84": "WGS 84",
  "airy": "Airy 1830",
  "bessel": "Bessel 1841",
  "clarke1866": "Clarke 1866",
  "intl1924": "International 1924",
  "krassowsky": "Krassowsky 1940",
};

/// Bounds as Java datum.MAX_T_M / MAX_R_ARCSEC / MAX_S_PPM.
const double datumMaxT = 10000, datumMaxR = 100, datumMaxS = 1000;

class DatumCustom {
  final List<double> t; // metres
  final List<double> r; // arcseconds
  final double s; // ppm
  final bool coordinateFrame;
  final String ellipsoid;
  const DatumCustom(this.t, this.r, this.s, this.coordinateFrame, this.ellipsoid);
}

/// The stored text "tx,ty,tz,rx,ry,rz,s,pv|cf,ellipsoid", as Java datum.custom reads it.
String datumCustomText(DatumCustom c) =>
    [...c.t, ...c.r, c.s].map((v) => v.toString()).join(",") + ",${c.coordinateFrame ? "cf" : "pv"},${c.ellipsoid}";

/// Parsed with Java's rules (decimal numbers only, bounded); null when Java would refuse it.
DatumCustom? datumCustomOf(Object? v) {
  if (v is! String) {
    return null;
  }
  final f = v.split(",");
  if (f.length != 9) {
    return null;
  }
  final n = <double>[];
  for (final s in f.take(7)) {
    final d = datumNumber(s);
    if (d == null) {
      return null;
    }
    n.add(d);
  }
  for (var i = 0; i < 3; i++) {
    if (n[i].abs() > datumMaxT || n[3 + i].abs() > datumMaxR) {
      return null;
    }
  }
  if (n[6].abs() > datumMaxS) {
    return null;
  }
  final conv = javaTrim(f[7]);
  final e = javaTrim(f[8]);
  if ((conv != "pv" && conv != "cf") || !datumEllipsoids.containsKey(e)) {
    return null;
  }
  return DatumCustom(n.sublist(0, 3), n.sublist(3, 6), n[6], conv == "cf", e);
}

/// Java's String.trim(): only characters up to U+0020 (Dart's trim also takes a no-break or
/// full-width space, which Java's Double.parseDouble then refuses).
String javaTrim(String s) {
  var a = 0, b = s.length;
  while (a < b && s.codeUnitAt(a) <= 0x20) {
    a++;
  }
  while (b > a && s.codeUnitAt(b - 1) <= 0x20) {
    b--;
  }
  return s.substring(a, b);
}

/// A typed number as Java's Double.parseDouble takes it after trim (ASCII digits, sign, dot,
/// exponent; no hex, no NaN, no Infinity); null otherwise.
double? datumNumber(String s) {
  final t = javaTrim(s);
  if (!RegExp(r"^[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?$").hasMatch(t)) {
    return null;
  }
  final d = double.tryParse(t);
  return d != null && d.isFinite ? d : null;
}

/// What the connect and live args carry: a custom choice whose parameters Java would refuse is
/// sent as off, so the banner and the service agree.
Map<String, Object> datumArgs(Object? Function(String) get) {
  var id = datumOf(get(prefDatum));
  final c = get(prefDatumCustom);
  if (id == datumCustom && datumCustomOf(c) == null) {
    id = datumOff;
  }
  return {prefDatum: id, prefDatumCustom: c is String ? c : ""};
}

/// The banner's line while a transformation is on; null when off. With sending off nothing
/// leaves the app, and a DEMO replay shown here only is never transformed.
/// [id0] = the running session's own datum id when known, instead of the settings'.
String? datumNotice(Object? Function(String) get, {required bool send, String demo = "", Object? id0}) {
  final id = id0 is String ? datumOf(id0) : datumArgs(get)[prefDatum] as String;
  if (id == datumOff) {
    return null;
  }
  final a = {"datum": datumLabel(id)};
  if (demo == "local") {
    return tr("Datum transformation to {datum} is set. A DEMO replay shown here only is not transformed", a);
  }
  return send
      ? tr("The position sent to other apps is transformed to {datum}: it is not WGS84. This app shows and records WGS84", a)
      : tr("Datum transformation to {datum} is set. Nothing is sent: Send positions to Android is off", a);
}

/// Java geoid_grid's refusals of a file that is not a GTX grid (codes, never shown).
const Set<String> _gtxRefusals = {"size does not match the header", "not a GTX header", "shorter than a GTX header", "grid outside the Earth"};
const String _gtxTooLarge = "larger than 1 GB";

/// Geoid model import results from the Java side.
String geoidErrorText(Object? why) {
  if (why == _gtxTooLarge) {
    return tr("The file is larger than 1 GB.");
  }
  if (_gtxRefusals.contains(why)) {
    return tr("This is not a GTX geoid grid (its header or size does not fit).");
  }
  return tr("The file could not be read.");
}

/// The model's extent in words, from geoid_info.
String geoidInfoText(Object? info) {
  if (info is! Map) {
    return tr("No geoid model imported.");
  }
  final rows = info["rows"], cols = info["cols"], dlat = info["dlat"], dlon = info["dlon"];
  if (rows is! int || cols is! int || dlat is! num || dlon is! num) {
    return tr("No geoid model imported.");
  }
  String m(num d) => "${(d * 60).toStringAsFixed(d * 60 < 1 ? 2 : 1)}'";
  return tr("{rows} x {cols} points, {dlat} x {dlon} spacing{global}",
      {"rows": rows, "cols": cols, "dlat": m(dlat), "dlon": m(dlon), "global": info["global"] == true ? tr(", whole Earth") : ""});
}
