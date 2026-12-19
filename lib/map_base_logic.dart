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
//
// Added 2026-12-19 (pages and tiles fetched that day):
// - OpenTopoMap (tile.opentopomap.org): "OpenTopoMap steht unter der Lizenz CC-BY-SA ... kostenlos
//   und frei verwendet werden" with the credit below (opentopomap.org/about, "Verwendung"); tiles to
//   zoom 17. OFFERED. (OSM's Humanitarian style is discontinued; OpenFreeMap is vector-only.)
// - NASA GIBS, Harmonized Landsat Sentinel-2 (HLS_L30 / HLS_S30 Nadir BRDF Adjusted Reflectance,
//   GoogleMapsCompatible_Level12 PNG, one layer per day, transparent where no pass that day): "NASA
//   promotes full and open sharing of data", acknowledgement requested (GIBS docs "Data Use Guidance
//   and Acknowledgements"); Sentinel-2 needs "Contains modified Copernicus Sentinel data". 30 m,
//   no key, usually 2 days behind. OFFERED as the freshest free imagery.
// - OpenFreeMap (tiles.openfreemap.org, style "liberty"): "Is commercial usage allowed? Yes", no keys,
//   no limits on views (openfreemap.org); OSM data, OpenMapTiles schema. Vector only: drawn by
//   vector_map_tiles 9.0.0-beta.9 (CPU renderer; 10.x needs the Flutter dev channel and flutter_gpu
//   app-wide). OFFERED as a beta choice, never the default.
// - Own-key presets (address checked to exist, key refused, 2026-12-19): MapTiler, Mapbox, Esri
//   (ibasemaps-api, "Token Invalid"), Copernicus Data Space Sentinel Hub WMTS ("Invalid instance id").
import 'l10n.dart';

const String baseOsm = "osm";
const String baseTopo = "topo";
const String baseSat = "sat_recent";
const String baseOfm = "ofm";
const String baseUsgs = "usgs";
const String baseCustom = "custom";
const String baseFile = "file";
const List<String> baseIds = [baseOsm, baseOfm, baseTopo, baseSat, baseUsgs, baseCustom, baseFile];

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
const String topoUrl = "https://tile.opentopomap.org/{z}/{x}/{y}.png";
const int topoMaxZoom = 17;
const String topoCredit = "Map data: \u00A9 OpenStreetMap contributors, SRTM | Map style: \u00A9 OpenTopoMap (CC-BY-SA)";
const String ofmStyleUrl = "https://tiles.openfreemap.org/styles/liberty";
const String ofmCredit = "OpenFreeMap \u00A9 OpenMapTiles Data from OpenStreetMap"; // the credit openfreemap.org asks for
const int satMaxZoom = 12; // GoogleMapsCompatible_Level12
const int satLagDays = 2; // GIBS's newest HLS day is about two days back
const String satCredit = "NASA GIBS, HLS: USGS/NASA Landsat, contains modified Copernicus Sentinel data";
const String gibsDocsUrl = "https://nasa-gibs.github.io/gibs-api-docs/";

/// One HLS layer's tiles for one UTC day: "L30" (Landsat) or "S30" (Sentinel-2).
String satUrl(String sensor, DateTime day) {
  final d = "${day.year.toString().padLeft(4, '0')}-${day.month.toString().padLeft(2, '0')}-${day.day.toString().padLeft(2, '0')}";
  return "https://gibs.earthdata.nasa.gov/wmts/epsg3857/best/HLS_${sensor}_Nadir_BRDF_Adjusted_Reflectance/default/$d/GoogleMapsCompatible_Level12/{z}/{y}/{x}.png";
}

/// The newest day the imagery is likely to have, as a UTC date.
DateTime satLatest(DateTime nowUtc) => DateTime.utc(nowUtc.year, nowUtc.month, nowUtc.day - satLagDays);

/// [day] moved by [step] days, never after [latest].
DateTime satStep(DateTime day, int step, DateTime latest) {
  final d = DateTime.utc(day.year, day.month, day.day + step);
  return d.isAfter(latest) ? latest : d;
}

/// A source the person has a key for: the address with a placeholder to replace, and its credit.
typedef KeyPreset = (String name, String url, String credit);
const List<KeyPreset> keyPresets = [
  ("MapTiler Streets", "https://api.maptiler.com/maps/streets-v2/256/{z}/{x}/{y}.png?key=YOUR_KEY", "\u00A9 MapTiler \u00A9 OpenStreetMap contributors"),
  ("MapTiler Satellite", "https://api.maptiler.com/maps/satellite/256/{z}/{x}/{y}.jpg?key=YOUR_KEY", "\u00A9 MapTiler \u00A9 OpenStreetMap contributors"),
  ("Mapbox Satellite Streets", "https://api.mapbox.com/styles/v1/mapbox/satellite-streets-v12/tiles/256/{z}/{x}/{y}?access_token=YOUR_TOKEN", "\u00A9 Mapbox \u00A9 OpenStreetMap \u00A9 Maxar"),
  ("Esri World Imagery", "https://ibasemaps-api.arcgis.com/arcgis/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}?token=YOUR_KEY", "Powered by Esri | Esri, Maxar, Earthstar Geographics, and the GIS User Community"),
  ("Copernicus Sentinel-2 (10 m)", "https://sh.dataspace.copernicus.eu/ogc/wmts/YOUR_INSTANCE_ID?REQUEST=GetTile&SERVICE=WMTS&VERSION=1.0.0&TILEMATRIXSET=PopularWebMercator256&LAYER=TRUE-COLOR&MAXCC=20&TILEMATRIX={z}&TILEROW={y}&TILECOL={x}&FORMAT=image/jpeg", "Contains modified Copernicus Sentinel data"),
];

/// A preset's placeholder still in the address: the person has not put their key in yet.
bool hasKeyPlaceholder(String url) => url.contains(RegExp(r"YOUR_(KEY|TOKEN|INSTANCE_ID)"));

/// The map's last view, stored as "lat,lon,zoom" (map_last_view; a position: secret, device-only).
const String prefMapLastView = "map_last_view";

String lastViewText(double lat, double lon, double zoom) => "${lat.toStringAsFixed(6)},${lon.toStringAsFixed(6)},${zoom.toStringAsFixed(1)}";

/// (lat, lon, zoom) or null for anything that is not a usable view.
(double, double, double)? lastViewOf(Object? v) {
  if (v is! String) return null;
  final p = v.split(",");
  if (p.length != 3) return null;
  final n = p.map((e) => double.tryParse(e.trim())).toList();
  if (n.any((e) => e == null || !e.isFinite)) return null;
  final (lat, lon, z) = (n[0]!, n[1]!, n[2]!);
  if (lat.abs() > 90 || lon.abs() > 180 || z < 0 || z > 22) return null;
  return (lat, lon, z);
}

/// A stored choice, or OpenStreetMap for anything else.
String baseOf(Object? v) => v is String && baseIds.contains(v) ? v : baseOsm;

String baseLabel(String id) => switch (id) {
      baseOfm => tr("Clearer street map (OpenFreeMap, beta)"),
      baseTopo => tr("Topographic map (OpenTopoMap)"),
      baseSat => tr("Recent satellite images (NASA, 30 m)"),
      baseUsgs => tr("Aerial imagery (USGS, United States only)"),
      baseCustom => tr("My own tile source"),
      baseFile => tr("Offline map file"),
      _ => tr("OpenStreetMap"),
    };

String baseNote(String id) => switch (id) {
      baseOfm => tr("BETA: drawn on this phone from map data, in a style like the big map apps. It may be slow or incomplete on older tablets; if it stays blank, choose OpenStreetMap."),
      baseTopo => tr("Contour lines, terrain and paths from OpenStreetMap and SRTM, up to zoom {z} (needs a network connection).", {"z": topoMaxZoom}),
      baseSat => tr("Landsat and Sentinel-2 images of one day, about {d} days old at the newest, worldwide. A pass every few days; clouds and gaps show the street map underneath. Coarse: one pixel is 30 m.", {"d": satLagDays}),
      baseUsgs => tr("Public domain aerial photos from the U.S. Geological Survey, up to zoom {z}. Outside the United States it shows only low-resolution images.", {"z": usgsMaxZoom}),
      baseCustom => tr("A tile address you enter, for a source you have the right to use, for example sharper satellite images with your own MapTiler, Mapbox, Esri or Copernicus key. Its terms and its credit are yours to follow; the address is kept on this phone and never written to the log."),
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
      baseOfm => ofmCredit,
      baseTopo => topoCredit,
      baseSat => satCredit,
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
