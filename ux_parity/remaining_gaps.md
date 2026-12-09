# Remaining gaps against the receiver-bridge apps

Date: 2026-12-08, at commit 11c00e2. Written by Claude (Opus 5.5) from the refreshed `feature_matrix.md`: every
row still **Partial** or **Missing** there, except the rows WP12 is building now (live GPX / GeoJSON / KML / NMEA
recording with per-format switches, map layers of recorded and opened files). Source keys (GC-P, EOS-M, ...) are
the ones in `feature_matrix.md`; no new source was read. Sizes: S = up to a day, M = a few days, L = a week or
more, each with its tests.

"PC" = can be built and tested on a PC without hardware (JVM / cargo / flutter tests over fakes). What still needs
a device or a receiver to be verified is said per item. "n/a" is used only where the feature is vendor-locked or
not a bridge's job, with the reason; everything else is a gap to close.

Rows marked "nobody to match" in the matrix (UDP output) are not listed: no competitor in the survey was verified
to have them, so they are not parity gaps. WP19 (2026-12-09) built the mountpoint map, the home-screen widget and
the Quick Settings tile anyway, with satellite imagery, offline map files, and the settings file / managed
configurations; their rows are removed here.

### Satellite imagery: what the terms allow (WP19, 2026-12-09, pages fetched that day)

- USGS The National Map "USGSImageryOnly" (basemap.nationalmap.gov): public domain US government data, no key;
  the USGS asks for the credit "USDA, USGS The National Map: Orthoimagery"
  (https://www.usgs.gov/faqs/what-are-terms-uselicensing-map-services-and-data-national-map). Offered as
  "Aerial imagery (USGS, United States only)", zoom 0-16; outside the United States it has only low-resolution
  images, and the app says so.
- Esri World Imagery: use is under Esri's Master License Agreement with an ArcGIS Location Platform account and
  API key; not offered.
- EOX Sentinel-2 cloudless: CC BY-NC-SA (commercial use needs a paid licence); not offered.
- Google imagery: only through the Google Maps SDK with an API key and billing; not offered.
- NASA GIBS: low resolution for this use; not offered.
- For anything else the person enters a tile address of a source they have the right to use (`{z}/{x}/{y}`,
  `{-y}` for TMS) with its credit line, or opens an MBTiles / PMTiles raster file they bring.

WP20 (2026-12-09) closed: UBX HNR-PVT as a position source (experimental `ubx_only`, rust/src/pvt_fix.rs),
settings loaded from an https link (lib/settings_link.dart), and the antenna offset extras (decided: `antHeight`
is sent since WP14; `xOffset` / `yOffset` / `zOffset` are not, see the n/a table). The Bluetooth output and the
NTRIP server rows were stale: both were built in WP17 (experimental `out_udp_bt`, `ntrip_server`).

WP14 (2026-12-09) closed: phone position as the GGA source, NTRIP backoff and keeping the caster over a lost
receiver link, the corrections stream summary, RTK diagnostics, corrections data to a file, `antHeight`, the
course low-pass filter.

## Receiver connection

None left: UBX HNR-PVT was built in WP20 (experimental `ubx_only`; unverified with a u-blox ADR / UDR receiver).

## NTRIP / corrections

| Gap | Competitor (source) | What we lack | Size | PC build/test; device needed for | Legal / terms |
|---|---|---|---|---|---|
| PointPerfect (SPARTN over the internet) | GM (GM-D) | Not built (WP16): u-blox switched off PointPerfect over MQTT on 30 September 2026 (Thingstream docs; u-blox notice quoted in SparkFun RTK Everywhere issue #789). Its NTRIP service works with the NTRIP client (Settings > Corrections); registered as `pointperfect`, `built: false` | - | Device: a receiver that takes SPARTN and a live subscription, to confirm the NTRIP route | Paid u-blox service: the person brings the subscription and its credentials |

## Status readouts

None left: fix badge, signals per band, compass-oriented sky plot, feet and inches / US survey foot and the trip figures were built in WP15 (2026-12-09).

## Logging

None left: the live recording formats and map layers were built in WP12, RINEX and the recording gate in WP18.

## Terminal and receiver configuration

Decoded binary fields were built in WP15, u-blox base mode and Septentrio set-up in WP17 (both 2026-12-09; the u-blox base and Septentrio parts are experimental).

| Gap | Competitor (source) | What we lack | Size | PC build/test; device needed for | Legal / terms |
|---|---|---|---|---|---|
| u-blox configuration file upload | GM "upload a config file" (GM-D) | A file is sent as it is (raw UBX frames); a u-center text configuration file (one hex message per line) is not read. Which format GM's upload takes was not checked | S | PC: a parser of the u-center text format to UBX frames, sent one at a time with the ACK wait of the u-blox card. Device: a u-blox receiver | u-center's file format is described in u-blox documents |

## Output to other apps and devices

None left: the Bluetooth output and the NTRIP server were built in WP17 (experimental), the Location extras in WP6
and WP14 (`xOffset` / `yOffset` / `zOffset` decided n/a below).

## Mock location options

None left.

## Map

No gap left: satellite imagery and offline map files (WP19), the map turning with the compass (WP15).

## App shell

| Gap | Competitor (source) | What we lack | Size | PC build/test; device needed for | Legal / terms |
|---|---|---|---|---|---|
| Screen reader checked with TalkBack | GCMD "Better TalkBack support" (GCMD-P) | Labels exist (WP10) but were never run with TalkBack | S | PC: Flutter semantics tests already; Device: a TalkBack pass on a phone (cannot be done on a PC) | none |

## Vendor-locked or not a bridge's job (n/a, with the reason)

| Feature | App | Why n/a |
|---|---|---|
| L-band / Atlas / SBAS source choice | BEF, EOS | A setting inside the receiver hardware and its subscription |
| Provider directory / RTK marketplace | BEF | A commercial listing of paid services, not a function of the bridge |
| "Apply Base Antenna PCO" | SWM | Edits the correction stream's content; a bridge that rewrites RTCM risks wrong positions for every app; surveying workflow |
| Base / rover P2P radio link | DRG RW, BEF | Radio hardware of those products (u-blox base set-up is a gap above) |
| Own-hardware settings (DG-PRO1 power mode, A-GNSS ...) | DRG | Settings of one maker's product with its defaults |
| Firmware updates, tokens, activations | EOS, BEF, BEU | Vendor protocols and commerce for their own receivers |
| Tilt, smart handle, laser offset, utility locator | EOS, BEF | Vendor hardware |
| Raw phone-GNSS RTK engine | RTKP | A different product: no external receiver |
| SW Maps Link, Field Maps WebSocket, AgriBus-NAVI | GM, EOS, DRG | Private two-vendor integrations without a public protocol; the Location extras and NMEA TCP output already serve apps that read those |
| HTML5 browser | EOS | A platform for the vendor's own web apps; the TCP output serves other apps |
| Location extras `xOffset`, `yOffset`, `zOffset` | EOS | The Eos document (EOS-X, rev 1.2, re-read 2026-12-09) lists them as floats with no meaning, unit, frame or sign; the app has no antenna offset setting and its test offset is a test shift. A guessed meaning would move a GIS app's points; `antHeight` is sent (WP14) |
| Usage statistics / crash upload | RTKP | Against the app's "nothing uploaded unless you tap" rule (CLAUDE.md) |
