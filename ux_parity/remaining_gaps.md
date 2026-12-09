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

## Receiver connection

| Gap | Competitor (source) | What we lack | Size | PC build/test; device needed for | Legal / terms |
|---|---|---|---|---|---|
| RaceBox Mini / Micro over BLE | GC PRO "BLE support for Qstarz and RaceBox Mini/Micro" (GC-P) | No RaceBox characteristic or frame decoder; BLE handles Nordic UART and Qstarz only | M | PC: a pure decoder (Rust, like qstarz_parser.rs) with frames built from the published protocol description, positive and negative tests. Device: the GATT service and notification size on a real RaceBox | RaceBox publishes its BLE protocol document; read its terms of use before implementing from it |
| Device serial ports ("Serial interfaces", head units) | GC "Serial interfaces" (GC-P) | No source that opens a `/dev/tty*` port | M | PC: the line reader over a pipe / pty (stream_conn seam). Device: whether a head unit's port is readable by an app at all (permissions are set by the unit's maker); cannot be verified without such a unit | none known |
| Binary receivers without NMEA as the position source | DRG UBX NAV-PVT / NAV-SAT / HNR-PVT, "NMEA message unnecessary" (DRG-P) | The mock still needs NMEA RMC; NAV-PVT is decoded but does not drive `fix_from_params`; NAV-SAT / HNR-PVT not decoded | M | PC: Rust decoders + the fix path from recorded UBX files, joins `tool/longrun.sh` as a new input kind. Device: a u-blox receiver set to UBX-only output | u-blox interface descriptions are public documents |
| Phone location as the GGA source for NTRIP | LEF phone location "instead of using data from the external receiver" (LEF-P) | GGA source is the receiver or a typed position only | S | PC: the GGA builder from a fix (pure, `ntrip_gga`) and the source choice. Device: LocationManager fixes and the permission flow | none |

## NTRIP / corrections

| Gap | Competitor (source) | What we lack | Size | PC build/test; device needed for | Legal / terms |
|---|---|---|---|---|---|
| NTRIP reconnect backoff; keep the caster link while the receiver is away | RTKP "automatic reconnect with backoff" (RTKP-P); GM "stays connected to the caster even when the receiver is not connected" (GM-D) | Fixed 10 s retry (SVC:536); corrections end with the receiver link | S | PC: the retry schedule as a pure function, the existing NTRIP JVM tests with a fake caster. Device: none essential | Caster terms may limit reconnect rates; a backoff is the polite side |
| Corrections from a USB serial radio | GM "Correction input from USB Serial" (GM-P what's new); BEF "UHF radio support" (BEF-I 1.2.0) | No corrections source other than NTRIP / raw TCP | M | PC: a second USB link (usb_serial_conn + usb_chips over the existing fakes) feeding the RTCM queue; rx_frames already frames RTCM3. Device: a radio modem on OTG beside a Bluetooth receiver | none |
| NTRIP server output (push the receiver's RTCM to a caster) | GM NTRIP Server v1/v2 (GM-D); DRG RW "Ntrip client, server, simple caster" (DRG-P) | Not built (CLAUDE.md WP6) | L | PC: SOURCE (v1) / POST (v2) request against a local test caster in the JVM tests, RTCM framing from rx_frames. Device: a base receiver sending RTCM; a real caster account | Caster accounts and their terms are the person's; the mountpoint password must stay out of the trace |
| PointPerfect (SPARTN over the internet) | GM (GM-D) | No SPARTN / key handling | L | PC: the transport (MQTT or NTRIP to the service) against a fake broker; key file parsing. Device: a receiver that takes SPARTN (e.g. u-blox F9P with the right firmware) and a live subscription | Paid u-blox service: the person brings the subscription and its credentials; its service terms apply. Not n/a: nothing locks it to one receiver vendor's app |
| Corrections summary: systems and frequencies in the stream / in use | EOS "RTK Status" tab (EOS-R, EOS-L 4.2.3) | Types are named per message (`rtcmName`), no summary such as "GPS L1/L2, Galileo E1/E5b" | S | PC: pure mapping from the RTCM MSM types and their signal masks (needs the MSM header's signal mask, a small parse in Java) | none (RTCM 10403 message numbers; the standard itself is sold by RTCM, the numbers are widely published) |
| RTK diagnostics: cause and what to do | EOS "RTK Diagnostics" (EOS-L 4.2.3.1); BEF "NTRIP Checklist now includes diagnostics" (BEF-I, via search) | A reason line exists (`ntrip_reason`); no "what to do" per cause, no check of the chain (data arriving, receiver not getting RTK, GGA not sent, base too far) | M | PC: a pure rules function over existing inputs (ntrip_stats, diff_age_s, fix quality, distance to the stream) with a test per cause; texts in EN and JA. Device: real-world causes to confirm the advice | Advice text must be true for every receiver it is shown for (truthfulness rule) |
| GGA source "phone" | LEF (LEF-P) | see Receiver connection above | - | - | - |

## Status readouts

| Gap | Competitor (source) | What we lack | Size | PC build/test; device needed for | Legal / terms |
|---|---|---|---|---|---|
| Fix status always visible | EOS "Status: Fixed" next to the logo (EOS-L 3.5) | `FixRateLine` scrolls away and is absent on Map / Log / Settings | S | PC: widget test that the fix type shows in the AppBar (or a pinned strip) on every page, at 360 px and text 1.5 | none |
| Signals per frequency band (L1/L2/L5) | DRG RW "2 frequency reception status display" (DRG-P); EOS "Channels SNR Quality" (EOS-L 4.2.3) | One C/N0 per satellite; the NMEA 4.10 GSV signal ID is not read | M | PC: Rust GSV signal-ID parse (check what nmea 0.7 exposes; else our own field read) with recorded multi-band sentences; bars per band. Device: a dual-band receiver (F9P, etc.) to confirm the IDs per maker | none |
| Compass-oriented sky plot | RTKP "compass-oriented" (matrix 1.3, sky plot row) | North-up only | S | PC: rotation from a given azimuth. Device: the rotation-vector sensor (compass_shell exists) | none |
| Feet and inches; US survey foot | BEF "accuracy display in decimal feet and feet/inches" (BEF-I 2.0.0); SWM / EOS elevation units (SWM-M 19, EOS-L 4.1) | Metres or decimal (international) feet only | S | PC: `coord_format.dart` pure formatting tests | none |
| Trip dashboard: distance, session time, average / max speed, ascent | GCMD (GCMD-P); BEF speed/heading/altitude widgets (BEF-I 1.3.4) | No trip figures | S | PC: pure accumulation over the session track (plot_logic.dart already keeps it), long run checks it stays bounded | none |

## Logging

| Gap | Competitor (source) | What we lack | Size | PC build/test; device needed for | Legal / terms |
|---|---|---|---|---|---|
| Accuracy / correction-age gate for recording | SWM "minimum accuracy and maximum age of differential for point recording" (SWM-P what's new); GCMD accuracy and step filters (GCMD-P) | Recording filters are interval and minimum speed only | S | PC: one more rule in `track_rules` (pure) with tests; WP12's per-format writers take it too | none |
| Corrections data to a file | LEF "save NMEA & NTRIP data to file system" (2021 changelog via search, unverified) | NTRIP bytes are not logged | S | PC: a bounded writer beside the RTCM queue, the same space rules as the rx log. Device: none | The stream is the caster's data: a file for the person's own use only |
| RINEX export of raw data | BEU Surveyor UBX, RINEX export (BEU-H) | Raw data is logged as received; no RINEX | L | PC: UBX RXM-RAWX -> RINEX 3 conversion with reference files (e.g. compared against RTKLIB's convbin output). Device: a receiver that outputs RAWX | RTKLIB is BSD-2: usable as a test reference |
| Rename a recorded file | GCMD track history, rename (GCMD-P) | List, share, delete only | S | PC: widget test; Java side not involved | none |

## Terminal and receiver configuration

| Gap | Competitor (source) | What we lack | Size | PC build/test; device needed for | Legal / terms |
|---|---|---|---|---|---|
| Decoded fields of binary messages on the Receiver data page | GC PRO "Analysis of NMEA binary messages" (GC-P, GC-W) | Frames are named and checksum-checked, fields not shown | M | PC: Rust decoders return the fields as JSON (NAV-PVT exists, MON-VER exists, add NAV-SAT / NAV-STATUS / RTCM 1005 position); the page shows them. Device: none essential | none |
| u-blox base mode (survey-in / fixed), RAWX+SFRBX switch, read-back of settings | GM (GM-D) | `UbloxCard` does rate, messages and save only; no CFG-TMODE / VALGET | M | PC: frame builders and ACK handling in `ublox_cfg.dart` with tests from the interface descriptions. Device: Gen9 / M8 receivers to confirm keys and ACKs (the card is already "unverified on hardware") | none (public u-blox interface descriptions) |
| Septentrio rover/base and port set-up | GM (GM-D) | Nothing for Septentrio | L | PC: command builders for the documented ASCII command set, tests against the reference guide. Device: a Septentrio receiver (none in the owner's list of user groups) | Septentrio's command reference is public; no licence needed to send commands |

## Output to other apps and devices

| Gap | Competitor (source) | What we lack | Size | PC build/test; device needed for | Legal / terms |
|---|---|---|---|---|---|
| Antenna offset Location extras (`xOffset`, `yOffset`, `zOffset`, `antHeight`) | EOS (EOS-X); GEO | All other Eos keys are sent; these four are not | S | PC: `location_extras.of` tests (antHeight from `mock_antenna_height_m`; x/y/z need offset fields we do not have - send only what is set). Device: a GIS app that reads them | none |
| Bluetooth output to another device / app | DRG "use direct Bluetooth connection with other apps" (DRG-G; how is not described: unverified) | No Bluetooth server socket | M | PC: the writer side reuses nmea_out's per-client queue (pure rules tested). Device: an SPP server socket and a second device / app connecting; Android's Bluetooth server behaviour cannot be checked on a JVM | none |
| NTRIP server output | GM, DRG | see NTRIP above | - | - | - |

## Mock location options

| Gap | Competitor (source) | What we lack | Size | PC build/test; device needed for | Legal / terms |
|---|---|---|---|---|---|
| Geoid model files for orthometric height | EOS downloadable models e.g. GEOID18 (EOS-L 3.4, EOS-M); SWM GTX files (SWM-M 19); BEF "optional geoid models" (BEF-I 1.0.4) | The receiver's own separation is used | L | PC: GTX / grid reader with bilinear interpolation, checked against published test points of each model. Device: none essential | Check each model's licence before bundling: NGS GEOID18 is a US government product; EGM2008 is published by NGA; regional national models vary. Prefer "open a file the person downloaded" over bundling |
| Datum shifts / transformations (Eos "Set Datum Shifts", 14-parameter) | EOS (EOS-P, EOS-W) | Only test offsets in metres | L | PC: Helmert 7/14-parameter transformation as pure functions with published test vectors. Device: none essential | Android documents Location as WGS84: shifting into another datum changes every app's position, so it must be opt-in, confirmed and bannered like the test offset |
| Course low-pass filter | DRG "COG low pass filter" 1-5 (DRG-G) | Bearing sent raw above 1.5 m/s | S | PC: pure filter in `mock_opts` with turn and wrap-around (359 -> 1 deg) tests; long run checks the sent bearing | none |

## Map

| Gap | Competitor (source) | What we lack | Size | PC build/test; device needed for | Legal / terms |
|---|---|---|---|---|---|
| Map turns with the phone's compass | DRG compass on the map (DRG-G) | North-up button and moving heading cone only | S | PC: rotation from a given azimuth (as the sky plot). Device: the sensor (compass_shell exists) | none |

## App shell

| Gap | Competitor (source) | What we lack | Size | PC build/test; device needed for | Legal / terms |
|---|---|---|---|---|---|
| Screen reader checked with TalkBack | GCMD "Better TalkBack support" (GCMD-P) | Labels exist (WP10) but were never run with TalkBack | S | PC: Flutter semantics tests already; Device: a TalkBack pass on a phone (cannot be done on a PC) | none |
| Settings loaded from a URL | BEF "URL-based method for loading app and GNSS receiver settings" (BEF-N) | A settings file and managed configurations are built (WP19); no download of that file from a URL | S | PC: fetch with a size cap and the same all-or-nothing check (`settingsImport`, lib/settings_file.dart) over a fake HTTP server. Device: none essential | The link must never carry a caster password the person did not choose to share |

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
| Usage statistics / crash upload | RTKP | Against the app's "nothing uploaded unless you tap" rule (CLAUDE.md) |
