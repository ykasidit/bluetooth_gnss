// The map's base layer (WP19), pure: which sources are offered, their credits and limits, and the
// check of a tile address the person types for their own source. No Flutter, no IO.
//
// Imagery sources checked 2026-12-09 (each address fetched with curl first):
// - USGS The National Map "USGSImageryOnly" (basemap.nationalmap.gov): "Map services and data
//   downloaded from The National Map are free and in the public domain. There are no restrictions"
//   (usgs.gov FAQ "What are the Terms of Use/Licensing for map services and data from The National
//   Map?"), credit requested. United States imagery (NAIP, 1 m) to zoom 16; elsewhere Blue Marble /
//   Landsat at small scales only. OFFERED.
// - Esri World Imagery: "licensed under the Esri Master License Agreement" (its ArcGIS item page);
//   apps reach it through ArcGIS Location Platform with an account and API key (Esri E300
//   product-specific terms 97, 109). NOT offered: a key and account the owner would hold.
// - EOxCloudless (Sentinel-2 cloudless, EOX): CC BY-NC-SA 4.0 for non-commercial use, commercial use
//   needs a paid EOX licence (cloudless.eox.at/documentation/license). NOT offered: the app's users
//   include field and survey work.
// - Google imagery: only through the Google Maps SDK with a key and billing. NOT offered.
// Anything else the person can enter as their own source; its terms are theirs to follow.
import 'l10n.dart';

const String baseOsm = "osm";
const String baseUsgs = "usgs";
const String baseCustom = "custom";
const String baseFile = "file";
const List<String> baseIds = [baseOsm, baseUsgs, baseCustom, baseFile];

/// Preference keys. The custom address can carry the person's own key and the file is theirs:
/// both are masked in the trace (app_log.dart secretSettings).
const String prefMapBase = "map_base";
const String prefMapCustomUrl = "map_custom_url";
const String prefMapCustomCredit = "map_custom_credit";
const String prefMapFileUri = "map_file_uri";
const String prefMapFileName = "map_file_name";

const String usgsImageryUrl = "https://basemap.nationalmap.gov/arcgis/rest/services/USGSImageryOnly/MapServer/tile/{z}/{y}/{x}";
const int usgsMaxZoom = 16; // the service's tile cache ends at 1:9,028 (zoom 16)
const String usgsTermsUrl = "https://www.usgs.gov/faqs/what-are-terms-uselicensing-map-services-and-data-national-map";
const String osmCredit = "\u00A9 OpenStreetMap contributors"; // OpenStreetMap's required credit, as map_screen.dart
const String usgsCredit = "USDA, USGS The National Map: Orthoimagery"; // the service's own copyrightText

/// A stored choice, or OpenStreetMap for anything else.
String baseOf(Object? v) => v is String && baseIds.contains(v) ? v : baseOsm;

String baseLabel(String id) => switch (id) {
      baseUsgs => tr("Aerial imagery (USGS, United States only)"),
      baseCustom => tr("My own tile source"),
      baseFile => tr("Offline map file"),
      _ => tr("OpenStreetMap"),
    };

String baseNote(String id) => switch (id) {
      baseUsgs => tr("Public domain aerial photos from the U.S. Geological Survey, up to zoom {z}. Outside the United States it shows only low-resolution images.", {"z": usgsMaxZoom}),
      baseCustom => tr("A tile address you enter, for a source you have the right to use. Its terms and its credit are yours to follow; the address is kept on this phone and never written to the log."),
      baseFile => tr("An MBTiles or PMTiles file with raster tiles that you made or downloaded. Read on this phone, nothing is downloaded."),
      _ => tr("Street map from the OpenStreetMap servers (needs a network connection)."),
    };

/// A typed tile address, checked: (template for flutter_map, tms) or the reason it is refused.
/// Accepts http(s) with {z}, {x} and {y} (or {-y} for a TMS source whose rows count from the
/// bottom), each once, and nothing else in braces.
(String, bool)? customTemplate(String raw) {
  final s = raw.trim();
  if (customUrlError(s) != null) return null;
  final tms = s.contains("{-y}");
  return (tms ? s.replaceAll("{-y}", "{y}") : s, tms);
}

String? customUrlError(String raw) {
  final s = raw.trim();
  if (s.isEmpty) return tr("Enter the tile address.");
  final u = Uri.tryParse(s.replaceAll(RegExp(r"\{-?[a-z]\}"), "0"));
  if (u == null || !(u.scheme == "https" || u.scheme == "http") || u.host.isEmpty || s.contains(RegExp(r"\s"))) {
    return tr("Start with https:// (or http://) and a host name, without spaces.");
  }
  final holes = RegExp(r"\{([^{}]*)\}").allMatches(s).map((m) => m.group(1)).toList();
  for (final h in holes) {
    if (!const {"z", "x", "y", "-y"}.contains(h)) return tr("Only {z}, {x} and {y} (or {-y}) may be in braces.");
  }
  int count(String k) => holes.where((h) => h == k).length;
  final ys = count("y") + count("-y");
  if (count("z") != 1 || count("x") != 1 || ys != 1) return tr("The address needs {z}, {x} and {y} once each.");
  if (s.length > 2048) return tr("The address is too long.");
  return null;
}

/// The credit line on the map for a base layer: the source's own words.
String baseCredit(String id, {String customCredit = "", String fileCredit = ""}) => switch (id) {
      baseUsgs => usgsCredit,
      baseCustom => customCredit.trim().isEmpty ? tr("Tiles: your own source") : customCredit.trim(),
      baseFile => fileCreditText(fileCredit).isEmpty ? tr("Tiles: your map file") : fileCreditText(fileCredit),
      _ => osmCredit,
    };

/// A map file's own attribution as one plain line: MBTiles metadata often holds HTML links.
String fileCreditText(String raw) {
  final t = raw.replaceAll(RegExp(r"<[^>]*>"), "").replaceAll("&copy;", "\u00A9").replaceAll("&amp;", "&").replaceAll(RegExp(r"\s+"), " ").trim();
  return t.length > creditMax ? "${t.substring(0, creditMax - 3)}..." : t;
}

const int creditMax = 160;
const String customUrlExample = "https://example.com/tiles/{z}/{x}/{y}.png"; // shown as the field hint
