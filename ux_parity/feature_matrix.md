# Receiver-bridge apps: feature matrix against Bluetooth GNSS

Date: 2026-12-08. Written by Claude (Fable 5.2). Research only: no code changed, nothing built.
Our side read at commit 492fca6 (branch ccr-ed5eb3b0-n72kvm); `origin/master` checked for anything it had.

## How this was done, and its limits

- Play listings: fetched as plain HTML on 2026-12-08 (`hl=en&gl=US`), description and "What's new" read from the page.
- Vendor docs read: docs.gnssmaster.com, the SW Maps Manual V3.0 PDF and Android changelog, the Drogger GPS app guide,
  gps-connector.com, Eos (product page, Location Extras PDF, MDM configuration page), Bad Elf (newsletter, GPS app
  version history, App Store listings), a reseller's 2025 Eos Tools Pro Android user guide, a Japanese prefecture's
  Lefebure manual, docs.rtkdata.com guides, SparkFun and Emlid docs.
- NOT readable from here (so their detail is missing or marked unverified): ardusimple.com (403), the GPS Connector
  forum (503), learn.sparkfun.com (403), chrome-stats (403), Bad Elf's freshdesk article (404), the Eos iOS
  walkthrough body (empty to a plain fetch). App screens were not seen: no app was installed or run.
  Lefebure publishes almost no documentation; most of its rows come from third-party setup guides.
- "unverified" = I saw it only in a search-result summary or could not confirm it in a page I read. Do not treat as fact.
- Paid/free: only the Play header flags ("Contains ads", "In-app purchases") are reliable. What exactly is behind
  each paywall is stated only where the listing or site says it.
- pro.petiole.gnss_commander is a phone-GNSS app (it does not connect an external receiver); it is used here only
  for status/dashboard features, as asked.

### Source keys

| Key | URL |
|---|---|
| GC-P | https://play.google.com/store/apps/details?id=de.pilablu.gpsconnector |
| GC-W | https://gps-connector.com/ |
| LEF-P | https://play.google.com/store/apps/details?id=com.lefebure.ntripclient |
| LEF-M | https://www.pref.miyagi.jp/documents/43845/ntripclientmanual.pdf (Japanese step-by-step manual of the app's screens) |
| LEF-R | https://docs.rtkdata.com/integration-hub/ntrip-clients-and-field-software/lefebure-ntrip-client |
| LEF-E | https://docs.emlid.com/reachrs2/integration/mock-location/ |
| LEF-S | https://docs.sparkfun.com/SparkFun_RTK_Firmware/gis_software_android/ |
| LEF-W | https://lefebure.com/software/android-ntripclient/ |
| GM-P | https://play.google.com/store/apps/details?id=com.gnssmaster |
| GM-D | https://docs.gnssmaster.com/ |
| GM-R | https://docs.rtkdata.com/integration-hub/ntrip-clients-and-field-software/gnss-master |
| DRG-P | https://play.google.com/store/apps/details?id=jp.bizstation.drgps |
| DRG-G | https://drogger.hatenadiary.jp/entry/drogger-gps_app_guide_en |
| EOS-P | https://play.google.com/store/apps/details?id=com.eos_gnss.eostoolspro |
| EOS-W | https://eos-gnss.com/products/software/eos-tools-pro |
| EOS-X | https://eos-gnss.com/softwares/Using-Android-Location-Extras-with-Eos-Tools-Pro_rev1.2.pdf |
| EOS-M | https://eos-gnss.com/knowledge-base/eos-tools-pro-app-configuration-for-mobile-device-management-mdm |
| EOS-L | https://landlogicsgroup.com/wp-content/uploads/2025/11/Android_EosToolsPro_UserGuide_042125.pdf (reseller's Android guide, 2025) |
| EOS-R | https://docs.rtkdata.com/integration-hub/ntrip-clients-and-field-software/eos-tools-pro |
| EOS-G | https://www.gpsworld.com/eos-positioning-announces-rtk-ntrip-app-for-android/ |
| EOS-I | https://apps.apple.com/us/app/id961459993 |
| BEF-P | https://play.google.com/store/apps/details?id=com.badelf.flexapp |
| BEF-I | https://apps.apple.com/app/id1486378497 (version history) |
| BEF-N | https://bad-elf.com/blogs/newsletter/bad-elf-flex-app-and-firmware-updates |
| BEF-R | https://docs.rtkdata.com/integration-hub/gnss-rovers-and-receivers/bad-elf-flex |
| BEU-I | https://apps.apple.com/us/app/bad-elf-gps/id391764718 |
| BEU-H | https://bad-elf.com/pages/gps-app-version-history |
| SWM-P | https://play.google.com/store/apps/details?id=np.com.softwel.swmaps |
| SWM-M | https://aviyaantech.com/SwMaps/assets/SW%20Maps%20Manual%20V3.0.pdf (ch. 16, 17, 19) |
| SWM-C | https://aviyaantech.com/swmaps/changelog-android.html |
| SWM-R | https://docs.rtkdata.com/integration-hub/ntrip-clients-and-field-software/sw-maps |
| RTKP-P | https://play.google.com/store/apps/details?id=at.designer2k2.rtkposition |
| GCMD-P | https://play.google.com/store/apps/details?id=pro.petiole.gnss_commander |
| GEO | https://www.junipersys.com/support/article/17090 (Geode Connect: a second vendor using the same Location Extras keys) |

### Our code, short paths

- `SVC` = android/app/src/main/java/com/clearevo/libbluetooth_gnss_service/bluetooth_gnss_service.java
- `NTR` = .../libbluetooth_gnss_service/ntrip_conn_mgr.java
- `RFC` = .../libbluetooth_gnss_service/rfcomm_conn_mgr.java
- `USB` = .../libbluetooth_gnss_service/usb_serial_conn.java
- `ACT` = android/app/src/main/java/com/clearevo/bluetooth_gnss/MainActivity.java
- `lib/...` = Dart; `rust/src/...` = parser

Ours: **Have** / **Partial** / **Missing**. "n/a" in the last column of section 2 means vendor-locked or not meaningful for a bridge.

---

## 1. The matrix

### 1.1 Receiver connection

| Feature | Which apps have it | Ours |
|---|---|---|
| Bluetooth Classic (SPP) | GC (GC-P), LEF (LEF-P), GM (GM-D), DRG (DRG-P), EOS (EOS-L 3.2), BEF (BEF-P), SWM (SWM-M 16) | **Have** - RFC; picker lib/receiver_picker.dart:96-150 |
| Bluetooth LE | GC, PRO only: "BLE support for Qstarz and RaceBox Mini/Micro" (GC-P); GM "Bluetooth LE" (GM-D); SWM (SWM-M 16.1) | **Partial** - BLE Nordic UART + Qstarz characteristic (SVC:74-76, RFC:635), but only for devices already paired in Android: the list is `getBondedDevices` (ACT:992, 1041). RaceBox not handled |
| BLE scan in the app, connect without pairing | SWM: "scanning for Bluetooth LE GNSS receivers ... may be connected without pairing" (SWM-C); GC/GM scan: unverified | **Missing** - no scan (ACT:992) |
| USB serial (OTG) | GC free (GC-W "USB"); GM (GM-D); SWM (SWM-M 16) ; DRG says not supported (DRG-P) | **Partial** - beta; CDC-ACM promised, single bulk-interface devices tried (USB:29-31); picker lib/receiver_picker.dart:174-258 |
| USB vendor chips: FTDI, Silicon Labs CP210x, Prolific PL2303, WCH, ST, Mediatek, u-blox | GC lists all of these (GC-P) | **Partial** - CDC only; FTDI/CP210x/PL2303/CH34x need their own setup requests, not sent (USB:29-31, lib/receiver_picker.dart:253 says "may not work") |
| USB: choose interface | GM "interface selection" (GM-D) | **Missing** - picks the first CDC data interface (USB:103-116) |
| Baud rate choice | GM (GM-D); LEF "Baud Rate" (LEF-R); GC: a review says wrong baud shows garbage in Terminal (unverified detail) | **Have** (USB) - 4800..921600, lib/ui_logic.dart:279, lib/receiver_picker.dart:234 |
| "Serial interfaces" (device serial ports, e.g. head units) | GC "Serial interfaces" (GC-P) | **Missing** |
| TCP/IP client to an NMEA server | GC PRO (GC-P); GM "TCP/IP" (GM-D) | **Have** (beta, free) - tcp_conn.java; lib/receiver_picker.dart:262-309 |
| Receiver chooser from paired devices, last used remembered | DRG (DRG-G "Select device"), EOS (EOS-G), LEF (LEF-M 3.3), all others | **Have** - lib/receiver_picker.dart:96-150 ("Last used") |
| Pair a new device from inside the app flow | SWM/GC: unverified | **Have** - opens Android's Bluetooth settings, lib/receiver_picker.dart:134 |
| Secure / insecure RFCOMM choice | LEF "Bluetooth Connection Method: Secure via Reflection" (LEF-E) | **Have** - lib/settings_screen.dart:329-332 |
| Auto-reconnect when the link drops | DRG "Automatic reconnect interval" (seconds, 0 = off) and "Number of connection retries" (DRG-G); BEF "self-healing Bluetooth and corrections" (BEF-I 2.0.0); GM "Reconnect all button" (GM-P what's new); EOS "Auto-Connect GNSS" (EOS-L 3.3) | **Partial** - on/off, fixed 15 s (SVC:458; lib/settings_screen.dart:262). No interval or retry count setting |
| Connect at boot | GC "Auto-start on device boot" (GC-P); DRG "Automatic startup at boot" (DRG-G) | **Have** - Autostart.java:23; lib/settings_screen.dart:263 (Android 14+ caveat stated) |
| After reboot, a notification offers to restart | RTKP (RTKP-P what's new) | **Missing** - on Android 14+ the boot start can be refused; we only say "open the app once" (lib/settings_screen.dart:265) |
| Start another app after connecting | DRG "App to be started after Bluetooth connection" (DRG-G); EOS auto-launch Esri app (EOS-L 4.1, EOS-M) | **Missing** |
| Start/stop by intent (Tasker) | DRG service start intent "DroggerGpsService" (DRG-G); others unverified | **Have, more** - bluetooth.CONNECT (with JSON config overrides), bluetooth.DISCONNECT, tasker.MOCK: ACT:426-445, AndroidManifest.xml:72-87 |
| Simulation input source / load own NMEA file to replay | GC "Eigene NMEA Simulation laden" (GC-W); "Simulation" input source (Play review via search, unverified) | **Missing** |
| Internal phone GPS as the position source for NTRIP | LEF (permission text: phone location "instead of using data from the external receiver", LEF-P) | **Missing** (see NTRIP GGA source) |
| Instrument model profiles (per-vendor decoding) | SWM "Instrument Model", "Generic NMEA" (SWM-M 16.1) | n/a as a list; we auto-detect NMEA / UBX / Qstarz (rust/src/protocol.rs) - **Have** in effect |
| Binary protocol instead of NMEA | DRG: UBX NAV-PVT, NAV-SAT, CFG-PMS, MON-VER, HNR-PVT, "NMEA message unnecessary" (DRG-P); GC PRO "Analysis of NMEA binary messages" (GC-P); GM: "proprietary binary messages are not supported yet" (GM-D) | **Partial** - Qstarz binary (rust/src/qstarz_parser.rs), UBX NAV-PVT only (rust/src/ubx_parser.rs:96); the mock still needs NMEA RMC |
| High rate (10 Hz and more) | DRG "10 Hz or higher", 18 Hz presets (DRG-P, DRG-G) | **Have** - no rate limit in the path; long run at 10 Hz (tool/longrun.sh, CLAUDE.md). Above 10 Hz untested |
| Connection status: data rate and total bytes | GM "Connected with data rate and total data received" (GM-D); DRG receive-buffer graph and "Msg Err/Total" (DRG-G) | **Missing** on screen - bytes only for the rx log (lib/connect_screen_connected.dart:474); parser error counts exist only in the trace (rust/src/diag.rs) |

### 1.2 NTRIP / corrections

| Feature | Which apps have it | Ours |
|---|---|---|
| NTRIP client | LEF, GM, EOS, BEF, SWM, DRG (RW models only, DRG-P), RTKP; BEU for GNSS Surveyor (BEU-H). GC: none listed | **Have** - NTR; lib/settings_screen.dart:314-324, 416-499 |
| Saved profiles (several casters) | LEF "Save Profiles / Save Current Settings" (LEF-M 3.2); GM "+" next to NTRIP Connections, Edit/Delete (GM-D); EOS "Save as New Profile", "Differential Profile" (EOS-R, EOS-L 3.5); SWM add, remove, copy (SWM-C, SWM-M 16.3); BEF/BEU multiple profiles (BEU-H 3.3.3); RTKP unlimited in PRO, one free (RTKP-P) | **Missing** - one set of fields (lib/settings_screen.dart:418-454) |
| Share / import a profile by QR code or URL | BEF "QR-code NTRIP profile sharing", "QR/URL NTRIP credential import" (BEF-I 2.0.5, 2.0.0); EOS by MDM (EOS-M) | **Missing** (Tasker `config` JSON can set them: ACT:436-443) |
| Provider directory / marketplace | BEF "provider directory including an RTK Marketplace" (BEF-I 2.0.0) | **Missing** - n/a: a commercial directory |
| Mountpoint list from the sourcetable | LEF "Refresh Stream List", stream picker (LEF-M 3.4; "pick a stream from list in settings menu", LEF-P via search, unverified); GM "source table fetch button" (GM-D); EOS mountpoint picker (EOS-R); BEF "NTRIP source table browsing" (BEF-I 2.0.6); RTKP PRO "Mountpoint browser" (RTKP-P) | **Have** - "Choose stream...", lib/settings_screen.dart:383-414, 188-211 |
| Nearest stream by distance | RTKP PRO "pick the nearest base station by distance" (RTKP-P) | **Have, free** - lib/settings_screen.dart:132-177, 474-477 |
| Mountpoint map | none verified in any of these apps | **Missing** (nobody to match) |
| Stream details in the list (format, systems, carrier) | not verified for any app | **Partial** - name, identifier, lat/lon, km (lib/settings_screen.dart:198-202); format and nav-system fields are not shown |
| Test the caster login before connecting | not verified elsewhere | **Have** - "Test", lib/settings_screen.dart:462-465 |
| NTRIP v1 | all NTRIP apps | **Have** - HTTP/1.0 request, NTR:313 |
| NTRIP v2 (request side) | LEF "Network Protocol" choice (LEF-M), v2 named in what's new 2026-12-01 (LEF-P); GM "V1 & V2" (GM-P); SWM "NTRIP V2 is now supported" (SWM-C); RTKP "NTRIP 1.0/2.0" (RTKP-P) | **Partial** - we always send a v1 request (NTR:313) but read an HTTP/1.1 "200 OK" answer and its header (NTR:196-200, 263-276); chunked transfer is refused (CLAUDE.md L17). No Ntrip-Version header, no v2 switch |
| TLS / HTTPS | BEF "HTTPS/TLS for NTRIP" (BEF-I 2.0.5); EOS `diffHTTPSEnabled` (EOS-M), "Protocol: HTTP" choice (EOS-R); LEF "NTRIP over SSL/TLS" (LEF-P what's new April 2026, via search, unverified) | **Partial** - TLS only when the port is 443 (NTR:110-113); no switch for another port |
| Direct IP / raw TCP corrections (no NTRIP login) | EOS "DIP" tab (EOS-L 4.3.1); SWM "Direct TCP/IP connection for GNSS corrections" (SWM-P what's new) | **Missing** |
| Corrections from USB serial (radio) | GM "Correction input from USB Serial" (GM-P what's new); BEF "UHF radio support" (BEF-I 1.2.0, receiver side) | **Missing** |
| PointPerfect (SPARTN over internet, subscription) | GM (GM-D) | **Missing** - n/a: a vendor subscription with its own key file |
| L-band / Atlas / SBAS source choice | BEF (BEF-P), EOS Atlas subscription (EOS-L 4.1) | n/a: receiver hardware |
| Send GGA to the caster: switch | GM "Send NMEA GGA to Base Station" (GM-D); SWM "Send NMEA GGA to Base Station" (SWM-M 16.3); BEF "Send GGA" (BEF-R); EOS sends automatically (EOS-R) | **Partial** - always on, no switch (SVC:98, 1232) |
| GGA source: receiver / manual lat-lon / phone | LEF "Reported Location": "Get from External Receiver", "Manual Lat-Lon" + "Reported Latitude/Longitude" (LEF-R, LEF-M), phone location (LEF-P) | **Partial** - receiver's own GGA only (SVC:1236-1241). The "Reference position" field is used only to sort streams (lib/settings_screen.dart:137, 478) |
| GGA interval | BEF "NTRIP GGA reports to every 10 seconds" (BEF-I 1.4.2); LEF/GM/SWM interval: unverified | **Partial** - fixed 29 s (SVC:101) |
| NTRIP auto-reconnect | RTKP "automatic reconnect with backoff" (RTKP-P); BEF "Improved NTRIP reconnection", "More reliable RTK reconnects" (BEF-I); GM client "stays connected to the caster even when the receiver is not connected" (GM-D) | **Have** - retried at most every 10 s while the receiver sends GGA (SVC:398-414), failures counted (CLAUDE.md L2-L5). No backoff |
| Auto-start corrections with the session | EOS "Auto-start streaming" (EOS-R) | **Have** - starts with the session when configured (SVC:1229-1231) |
| NTRIP ends when the receiver disconnects | SWM (SWM-M 16.3) | **Have** (close() ends both) |
| Status: connected, bytes or packets received | LEF RTCM byte counts, gauge bars (LEF-R, LEF-M 3.4); SWM byte counter B/s (SWM-R); EOS streaming timer, blinking Tx LED (EOS-R); GM status per stream (GM-D) | **Partial** - state line and packet count (lib/connect_screen_connected.dart:304-307); no bytes, no rate, no time connected |
| RTCM message type statistics | LEF "Added RTCM message stats" (LEF-P what's new 2026-11-28) | **Missing** |
| Age of corrections | EOS "Age" (EOS-R, EOS-L 4.2.1), `diffAge` (EOS-X); GM "age of differential" (GM-D); RTKP "age of corrections" (RTKP-P); SWM in the NMEA data (SWM-R) | **Missing** - GGA fields 13/14 are not read (no hit for age/station in rust/src/nmea_parser.rs) |
| Reference station ID | EOS "Station ID" (EOS-R), `diffID` (EOS-X); GM "reference station ID" (GM-D) | **Missing** |
| Correction type and constellations/frequencies in use | EOS "RTK Status" tab (EOS-R, EOS-L 4.2.3) | **Missing** |
| RTK diagnostics with cause and corrective action | EOS "RTK Diagnostics" (EOS-L 4.2.3.1); BEF "NTRIP Checklist now includes diagnostics" (BEF-I, via search) | **Partial** - one state line with reasons (lib/ui_logic.dart:234); failures in the trace (CLAUDE.md L2-L18) |
| "Apply Base Antenna PCO" | SWM (SWM-M 16.3) | **Missing** - n/a for a bridge (it edits the RTCM stream) |
| NTRIP server / caster (send the receiver's data out as a base) | GM NTRIP Server v1/v2 (GM-D); DRG RW "Ntrip client, server, simple caster" (DRG-P) | **Missing** |
| Base / rover setup, P2P link | GM base mode (GM-D); DRG RW "P2P communication" (DRG-P); BEF base/rover (BEF-I 1.2.0) | **Missing** - n/a mostly: receiver configuration |

### 1.3 Status readouts

| Feature | Which apps have it | Ours |
|---|---|---|
| Position (lat/lon), speed, time | all | **Have** - lib/connect_screen_connected.dart:203-211 |
| Fix type incl. DGPS / RTK float / RTK fixed | GM (GM-R), EOS (EOS-L 4.2.1), SWM (SWM-R), LEF (LEF-R), DRG "DGNSS/FLOAT/FIXED" (DRG-G), BEF (BEF-R), RTKP (RTKP-P) | **Have** - lib/ui_logic.dart:215 (`fixQualityText`), glance tile lib/connect_screen_connected.dart:136 |
| Fix status in the app header at all times | EOS "Status: Fixed" next to the logo (EOS-L 3.5) | **Partial** - on the main screen's glance grid only |
| Fix status in the notification | GM "live notification of fix status" (GM-P what's new); SWM notification "showing the current position" (SWM-M 16.1) | **Partial** - "Sending location to your apps" / "Not sending location" (SVC:2414, 2540), no fix type |
| HDOP / VDOP / PDOP | EOS (EOS-W, EOS-X), GM "DOP" (GM-D), SWM "DOP" (SWM-M 17.1) | **Have** - lib/connect_screen_connected.dart:212-214 |
| Estimated accuracy from the receiver (GST: H RMS, V RMS, 3D RMS) | EOS "H RMS", "V RMS", 3D RMS (EOS-L 4.2.1, EOS-X); GM decodes GST, "estimated accuracy" (GM-D); SWM "Horizontal/Vertical Accuracy", GST required (SWM-M 16.1, SWM-R); RTKP "sigma H" (RTKP-P) | **Partial** - u-blox PUBX,00 hAcc/vAcc when sent, else HDOP x CEP (SVC:2757-2762). GST is parsed by the crate and dropped (rust/src/nmea_parser.rs:584) |
| Satellites used / in view | all status apps | **Have** - lib/connect_screen_connected.dart:138; lib/instrument.dart:114 |
| Per constellation used / in view | EOS under the sky plot (EOS-L 4.2.2), GC "GNSS System" per satellite (GC-W), GCMD (GCMD-P) | **Have** - `SatSummaryRow` lib/instrument.dart:114; lib/gnss_view.dart:61 |
| Satellite list: ID, SNR, elevation, azimuth, system, in-use | GC (GC-W), DRG "SID, Azim, Elev, S/N" (DRG-G) | **Partial** - bars with number + C/N0 + used (lib/instrument.dart:138) and the sky plot; no table with elevation/azimuth numbers |
| SNR bar graph | EOS (EOS-G), SWM scrollable (SWM-M 17.2), GM (GM-D), RTKP colour bars (RTKP-P) | **Have** - lib/instrument.dart:138 |
| Sky plot | EOS, SWM, GM, RTKP "compass-oriented", GCMD colour by constellation | **Have** - lib/instrument.dart:227 (north-up, not compass-oriented) |
| Signals per frequency band (L1/L2/L5) | DRG RW "2 frequency reception status display" (DRG-P); EOS "Channels SNR Quality" (EOS-L 4.2.3) | **Missing** - one C/N0 per satellite (lib/gnss_view.dart:13) |
| Measured update rate (Hz) | DRG header "Update rate ... real measured value" (DRG-G) | **Missing** |
| Altitude: MSL, ellipsoidal, geoid separation | GM (GM-D), EOS (EOS-X `mslHeight`, `undulation`), SWM | **Have** - lib/connect_screen_connected.dart:205-207 |
| UTM coordinates | GM (GM-D), SWM "Show UTM Coordinates" (SWM-M 19) | **Missing** |
| Coordinate format choice (decimal / DMS / DM) | GCMD (GCMD-P); SWM "Latitude/Longitude: Sets the format" (SWM-M 19); EOS "lat/long projection" (EOS-L 4.1) | **Missing** - decimal degrees, 7 decimals (lib/gnss_view.dart:109) |
| Speed unit | SWM, GCMD (km/h, m/s) | **Have** - Automatic / km/h / mph / knots, lib/settings_screen.dart:267-276 |
| Elevation / accuracy units (m, ft, ft-in) | SWM "Elevation" unit (SWM-M 19); EOS units for elevation (EOS-L 4.1); BEF "accuracy display in decimal feet and feet/inches" (BEF-I 2.0.0) | **Missing** - metres only |
| Local time / UTC switch | GCMD (GCMD-P what's new) | **Partial** - UTC only (lib/gnss_view.dart:124) |
| Course / heading | all dashboards | **Have** - only when moving, lib/gnss_view.dart:144-150 |
| Compass (phone sensor) for heading when stationary | DRG "Built-in sensor compass" (DRG-G) | **Missing** - sensor bearing is commented out (lib/connect_screen_connected.dart:423) |
| Receiver battery level | SWM "GNSS battery level ... for compatible Bluetooth LE receivers" (SWM-C); GEO `battery` extra | **Partial** - Qstarz only (lib/connect_screen_connected.dart:414) |
| Receiver model, hardware and firmware version | DRG "Receiver Version" panel, MON-VER (DRG-G, DRG-P); EOS settings "general info and firmware" (EOS-L 4.1); BEF health (BEF-P) | **Missing** - UBX-MON-VER is polled (SVC:1021) but nothing parses or shows it (rust/src/ubx_parser.rs:96 handles NAV-PVT only) |
| Position scatter / deviation plot, precision statistics | BEF "deviation plot screen" (BEF-I 1.2.1); BEU Surveyor accuracy-over-time plot (BEU-H); RTKP "Validation mode": sigma E/N/U, CEP50, CEP95, DRMS, error ellipse; PRO E/N/U chart, session history (RTKP-P) | **Missing** |
| Trip dashboard: distance, session time, avg/max speed, ascent | GCMD (GCMD-P); BEF speed/heading/altitude widgets (BEF-I 1.3.4) | **Missing** - n/a mostly: the map app does this |
| Position status "sent to Android" with age and reason | DRG "Mock Enabled/Disabled" (DRG-G); GM status of "Mock Location" (GM-D) | **Have, more** - sending / stale / no fix / not sent / no RMC with age: lib/ui_logic.dart:111-135; lib/connect_screen_connected.dart:59-100 |
| What exactly was sent (time, lat, lon, accuracy, bearing) | EOS "Extras" button shows published keys (EOS-X) | **Have** - "Sent to Android (advanced)", lib/connect_screen_connected.dart:447-479 |

### 1.4 Logging, export, share

| Feature | Which apps have it | Ours |
|---|---|---|
| Raw receiver data (NMEA) to a file | LEF "Log NMEA position data ... to a file" (LEF-P); GC terminal "Speichern (Log)" (GC-W); SWM "Record raw data ... for post-processing" (SWM-M, RawData folder); DRG RW "Get and save u-blox RAW messages" (DRG-P); BEU Surveyor UBX, RINEX export (BEU-H) | **Have** - `<time>_rx.txt` (SVC:1428), switch lib/settings_screen.dart:333-337 |
| Position log as CSV | DRG CSV (DRG-G); BEF "CSV logging" (BEF-I 1.0.4); RTKP PRO CSV export | **Have** - CSV header SVC:2767 |
| GPX track log | DRG GPX 1.0 / 1.1 (DRG-G); BEF GPX 1.0/1.1 export (BEF-N); BEU zipped GPX (BEU-H); GCMD GPX (GCMD-P); SWM GPX for tracks (SWM-C) | **Missing** |
| KML track log | BEU KML with altitude mode (BEU-I, BEU-H); SWM KMZ | **Missing** |
| Log options: interval, speed filter, include speed/direction/accuracy, max file size, space cap with auto-delete | DRG: "Frequency of logging", "Speed filter(km/h)", "Save speed and direction", "Save accuracy", "Maximum a log size(MB)", "Size of log space(MB)" (DRG-G) | **Partial** - one switch; stops under 200 MB free (SVC:1354-1366). No interval, filter, size cap or auto-delete |
| Log list in the app: view, share, delete | DRG "Log list" with trash and share (DRG-G); GC share from Terminal (GC-W); GCMD track history, rename, map preview (GCMD-P); BEU trips on map and graphs (BEU-H) | **Missing** - the folder and file names are shown as text (lib/connect_screen_connected.dart:470-476); no list, share or delete |
| Pause / resume logging, markers in the raw log on link loss | BEU (BEU-I 3.3.4) | **Missing** |
| NTRIP data to a file | LEF "save NMEA & NTRIP data to file system" (2021 changelog via search, unverified) | **Missing** |
| Share current position | not verified elsewhere | **Have** - share link + copy, lib/connect_screen_connected.dart:164-190 |
| Debug log, capture and share | RTKP "Debug log", "Report a problem", automatic problem detection saves the last 5 minutes (RTKP-P); Trimble "Share log file" (outside the list) | **Have, more** - always-on scrubbed trace, Mark problem, Report by GitHub issue or file: lib/log_viewer.dart:405-473. Note: the share still sends plain text (lib/log_viewer.dart:439); CLAUDE.md line 15 says gzip, not in the code yet |
| Waypoints / saved points | GCMD waypoints; BEF "stored locations" (BEF-I 1.2.0) | **Missing** - n/a mostly: a GIS app's job |

### 1.5 Alarms and alerts

| Feature | Which apps have it | Ours |
|---|---|---|
| User-configurable alarms with thresholds | EOS: differential status, H RMS, 3D RMS, PDOP, minimum satellites, differential age (EOS-M `alarmDiffStatus`, `alarmHRMSValue`, `alarm3DRMSValue`, `alarmPDOPValue`, `alarmSatsValue`, `alarmDiffAgeValue`) | **Missing** (no sound or vibration code anywhere in lib/ or the Java sources) |
| Alarm presets | EOS profiles: Submeter, Forestry, Subfoot, RTK, All Off (EOS-M, via search summary for the names) | **Missing** |
| Sound when the receiver link is lost | EOS `alarmLostConnectionEnabled` (EOS-M) | **Missing** - notification text changes only (SVC:1047, 1466) |
| Continuous sound vs once | EOS `alarmContinuousAlertEnabled` (EOS-M) | **Missing** |
| Notification when an alarm starts and clears | EOS `alarmLocalNotificationEnabled` (EOS-M); BEF "notifications" (BEF-I 1.0.4) | **Partial** - the ongoing notification's text follows the state (SVC:2414, 2540); no alerting notification |
| Visual alarm in the app | EOS "audible and visual alarms" (EOS-G) | **Partial** - status block colour and words (lib/connect_screen_connected.dart:34-57), `LastEndBanner` (lib/banners.dart:16) |
| Minimum accuracy / maximum correction age gate for recording | SWM "minimum accuracy and maximum age of differential for point recording" (SWM-P what's new); GCMD accuracy and step filters | n/a: recording is the GIS app's; the alarm above covers the bridge side |

### 1.6 Terminal, commands, receiver configuration

| Feature | Which apps have it | Ours |
|---|---|---|
| Live NMEA terminal (view raw data) | GC "NMEA Terminal" (GC-W); EOS "Terminal" page (EOS-L 4.4); LEF data stream panel with GGA/GSA/GSV (LEF-R) | **Missing** - the Log page shows the app trace, which by rule holds no NMEA (lib/home.dart:111; CLAUDE.md) |
| Save and share from the terminal | GC (GC-W) | **Missing** |
| Send commands to the receiver | EOS "Terminal emulator to send configuration commands" (EOS-P) | **Missing** - the app only sends three fixed UBX frames to u-blox at connect (SVC:1020-1022) |
| Decode / analyse binary messages on screen | GC PRO (GC-P, GC-W) | **Missing** |
| u-blox: rover rate, base (survey-in or fixed), upload a config file, RAWX+SFRBX over USB, save to flash | GM (GM-D) | **Missing** |
| Septentrio: rover/base, ports | GM (GM-D) | **Missing** - n/a unless asked: one vendor |
| Own-hardware settings: power mode, update rate, GNSS selection, elevation mask, minimum signal, A-GNSS | DRG for DG-PRO1 (DRG-G) | n/a: vendor-locked (u-blox M8 in their product, their defaults) |
| Firmware update of the receiver | EOS (EOS-L 4.1), BEF (BEF-P), BEU (BEU-I) | n/a: vendor-locked |
| Tokens / activations / subscriptions on the receiver | BEF Flex Tokens (BEF-P), EOS activations, Atlas (EOS-L 4.1) | n/a: vendor-locked |
| Tilt compensation, smart handle, laser offset, utility locator | EOS (EOS-P), BEF laser offsets (BEF-I 1.1.0) | n/a: vendor hardware |
| Raw phone-GNSS RTK engine | RTKP (RTKP-P) | n/a: a different product (no external receiver) |

### 1.7 Output to other apps and devices

| Feature | Which apps have it | Ours |
|---|---|---|
| Mock location to all apps | all | **Have** - SVC:2139-2260 |
| Location extras on the mocked Location (metadata for GIS apps) | EOS: satellites, totalSatInView, pdop, hdop, vdop, diffAge, diffStatus, diffID, 3drms, vrms, hrms, mslHeight, undulation, receiverModel, mockProvider, utcTime, x/y/zOffset, antHeight (EOS-X); the same idea in Trimble Mobile Manager and Geode Connect (GEO) | **Partial** - only `satellites` (SVC:2240-2243) |
| NMEA over TCP, app as server | GM "TCP Server" (GM-D) | **Missing** |
| NMEA over TCP, app as client | DRG "Output service type: TCP client", Host, TCP port, per-sentence switches GGA/VTG/RMC/GSA/GSV/GLL, retry every 100 ms (DRG-G); GM "TCP Client" (GM-D) | **Missing** |
| NTRIP server output | GM (GM-D), DRG RW (DRG-P) | **Missing** |
| UDP output | not verified in any of these apps | **Missing** (nobody to match) |
| Bluetooth output to another device/app | DRG: "use direct Bluetooth connection with other apps" (DRG-G; how is not described: unverified) | **Missing** |
| Direct link to a named GIS app without mock location | GM "SW Maps Link" (GM-D); EOS WebSocket to ArcGIS Field Maps (EOS-P what's new); BEF Field Maps metadata (BEF-P what's new); DRG AgriBus-NAVI (DRG-P) | **Missing** - n/a: private integrations between two vendors |
| Broadcast intent with position JSON for developers | DRG developer notes (service intent, DRG-G); EOS documents extras for programmers (EOS-P) | **Have** - POSITION_UPDATE and PARSED_NMEA_UPDATE broadcasts, SVC:174-175, 2284-2297, 2808-2810; said in About, lib/home.dart:79 |
| Multiple apps reading the receiver at once | EOS setting "allow multiple apps to access the Eos receiver's data concurrently" (EOS-L 4.1) | **Have** in effect (mock + broadcasts); a TCP server would make it explicit |
| HTML5 browser page with live GNSS data | EOS "Integrated Browser for HTML5 apps" (EOS-P) | n/a |

### 1.8 Mock location options

| Feature | Which apps have it | Ours |
|---|---|---|
| Mock on/off switch separate from the connection | GM "Mock Location" switch (GM-D); LEF "GPS Mock Locations" (LEF-E); EOS "Replace Device Location" (EOS-L 3.3); DRG shows Enabled/Disabled (DRG-G) | **Missing** - a connection always mocks (when Android allows) |
| Providers: gps + network + fused, and Play services' mock mode | not verified for any competitor | **Have** - SVC:2052, 2071-2091, 2139 |
| Accuracy value: from the receiver's estimate | EOS "hrms ... passed on as Accuracy in mock provider" (EOS-X); SWM (SWM-R) | **Partial** - PUBX hAcc, else HDOP x CEP with a CEP setting (SVC:2757-2762; lib/settings_screen.dart:295-307). No GST |
| Altitude sent: ellipsoidal or orthometric, user's choice | EOS "Altitude Reference": Ellipsoidal / Orthometric (EOS-L 3.4); SWM "Record GNSS Orthometric Height" (SWM-M 19) | **Partial** - fixed rule: ellipsoidal when GGA has the separation, else MSL (SVC:2742-2743); shown as "Mock altitude type" (lib/connect_screen_connected.dart:467). No setting; AOSP documents Location altitude as WGS84 ellipsoidal |
| Geoid model files for orthometric height | EOS downloadable models, e.g. GEOID18 (EOS-L 3.4, EOS-M); SWM GTX files (SWM-M 19); BEF "optional geoid models" (BEF-I 1.0.4) | **Missing** - we pass on the receiver's own separation |
| Antenna / pole height | SWM "Instrument height" (SWM-M 16.1); EOS pole height (EOS-L 4.1), `antHeight` (EOS-X); BEF pole height sync (BEF-P what's new) | **Missing** (the altitude test offset can stand in: lib/settings_screen.dart:346) |
| Position shift / datum shift | EOS "Compute and apply Position Shifts", "Set Datum Shifts", 14-parameter transformations (EOS-P, EOS-W) | **Partial** - lat/lon/alt offsets in metres, labelled as test offsets, with a banner (lib/settings_screen.dart:342-376; lib/banners.dart:58). No datum transformation |
| Time: GNSS time or system time, time offset | not verified elsewhere | **Partial** - time offset has a field (lib/settings_screen.dart:343); system-time mode exists in the service (SVC:108) but is fixed on from Dart (lib/connect.dart:256, lib/main.dart:37), no switch |
| Low-speed filters: stationary noise filter, course low-pass | DRG "Stationary noise filter", "COG low pass filter" 1-5 (DRG-G) | **Partial** - bearing is sent only above 1.5 m/s (SVC:2025); no position hold, no course filter |
| Bearing from the phone compass when stationary | DRG (DRG-G) | **Missing** |
| Setup help for mock location | BEF "A new checklist ... walks users through enabling mock location" (BEF-N); EOS first-run message opens settings (EOS-L 3.3) | **Have, more** - checklist with per-row actions (lib/connect_screen_idle.dart:142-226), guide per phone maker (lib/mock_guide.dart, lib/oem_guides.dart) |
| "Does my map app follow?" check | not verified elsewhere | **Have** - lib/connect_screen_connected.dart:345-356 |
| Battery-optimisation exemption guidance | named as a needed step for LEF and GM by a third-party guide (LEF-R, GM-R) | **Missing** - no checklist row, no request (no hit for battery optimisation in lib/ or Java) |

### 1.9 Map

| Feature | Which apps have it | Ours |
|---|---|---|
| Map with the receiver's position | EOS "Map View" (EOS-L 4.2.4), DRG (DRG-G), SWM, GCMD | **Have** - OSM, lib/map_screen.dart:38 |
| Accuracy circle | not verified elsewhere | **Have** - lib/map_screen.dart:62 |
| Track trace on the map | DRG, 1800 points (DRG-G); GCMD | **Missing** |
| Satellite imagery | DRG "Picture" switch (Google) (DRG-G); EOS Google Maps (EOS-G) | **Missing** - constraint: needs a tile source whose terms allow it |
| Offline maps | BEU Mapbox offline (BEU-H); SWM mbtiles | **Missing** - n/a mostly |
| Compass on the map, north-up toggle | DRG (DRG-G) | **Partial** - north-up button when rotated (lib/map_screen.dart:471-476), heading cone when moving |
| Positions by system | not verified elsewhere | **Have** - lib/map_screen.dart:185, 381 |
| Scale bar, zoom, follow | common | **Have** - lib/map_screen.dart:434 |

### 1.10 App shell: look, language, access, price

| Feature | Which apps have it | Ours |
|---|---|---|
| Dark and light themes | SWM "Dark mode" (SWM-C); RTKP light/dark (RTKP-P); BEU day/night (BEU-H) | **Have** - lib/app_theme.dart:9-10 |
| Font choice | not seen elsewhere | **Have** - lib/settings_screen.dart:285-293 |
| Keep display on (setting) | SWM "Setting to keep display on" (SWM-P what's new) | **Partial** - always on while connected and visible (lib/connect.dart:470), no setting |
| App language choice / localisation | RTKP "choose app language" (RTKP-P); DRG has Japanese and English guides (DRG-G); GC site in German (GC-W) | **Missing** - English only (lib/connect_screen_connected.dart:124: no supportedLocales) |
| Landscape, large fonts | RTKP (RTKP-P) | **Have** - wide layout at 900 px (lib/home.dart), tested at 640x360 with text 1.3 (CLAUDE.md UX rounds) |
| Screen reader support | GCMD "Better TalkBack support" (GCMD-P) | **Partial** - six semantic labels in lib/; not reviewed with TalkBack |
| Home-screen widget / quick-settings tile | not verified in any app (BEF "widgets" are in-app, BEF-I 1.3.4) | **Missing** (nobody to match) |
| In-app help, link to guide | DRG help button (DRG-P); GC video tutorials (GC-W) | **Have** - lib/help_screen.dart; lib/mock_guide.dart |
| Settings pushed by MDM / loaded from a URL | EOS MDM (EOS-M); BEF "URL-based method for loading app and GNSS receiver settings" (BEF-N) | **Missing** (Tasker JSON overrides only) |
| Usage statistics / crash reporting to the developer | RTKP Crashlytics, usage-statistics switch (RTKP-P) | none by design - nothing is uploaded unless the person taps Report |
| Price | GC: ads + IAP, PRO for BLE/TCP/binary (GC-P); LEF: IAP "subscription for the premium features" (LEF-P; which features: unverified); GM: IAP flag on Play, docs call it free with a paid PointPerfect subscription (GM-P, GM-R); RTKP: one-time PRO (RTKP-P); DRG, EOS, BEF, SWM, GCMD: no ads/IAP flag | **Have, better** - free, no ads, no purchases, GPL v2 source |
| Works with any receiver | EOS: Arrow/Skadi only (EOS-P); BEF: Flex only (BEF-P); DRG: tested with its own only (DRG-P) | **Have** - any NMEA receiver |

### 1.11 origin/master

Nothing on `origin/master` is missing here. master had the same settings (its "Disable NTRIP" became "Use RTK
corrections"), the same detail rows, and a "Messages" tab that showed the same trace file. One row was dropped
on the way: Qstarz "Device Time" (`QSTARZ_timestamp`, master lib/connect_screen_connected.dart:253); the Qstarz
keys were renamed and the time row is not in the current list (lib/connect_screen_connected.dart:399-415).
The `check_settings_location` pref of master is gone from settings on purpose (it was commented out there too).

---

## 2. Missing / Partial, as work packages

Sizes: S = up to a day, M = a few days, L = a week or more, each with its tests. Order inside a package = value first.
User groups: CAR = tablets as car navigation (largest, Japan, Fire); GIS = field GIS with Bad Elf and similar;
MINE = mining/exploration tablets; OSM = OSM mapping with F9P + NTRIP; BOAT = boat/RV with Garmin GLO 2; DIY = legacy and DIY receivers.

### WP1. NTRIP parity (M to L) - OSM, GIS, MINE

Build:
1. Profiles: a list of saved casters (name, host, port, TLS, version, user, password, stream, GGA mode). Add, edit,
   copy, delete, choose the active one. The Corrections section shows the active profile's name. Migrate the single
   set of prefs into profile 1. Tasker `config` keeps working on the active profile.
2. NTRIP v2 request (HTTP/1.1, `Ntrip-Version: Ntrip/2.0`, Host header, chunked body decode) with a per-profile
   choice Auto / v1 / v2. Today only the answer side is read and chunked is refused (NTR:196-200, 313).
3. TLS switch per profile for any port (today: port 443 only, NTR:110).
4. GGA: switch on/off; source = receiver / fixed position typed by the person; interval 1, 5, 10, 29 s.
   (Phone location as a source like Lefebure: S extra, needs the location permission already held.)
5. Corrections status: bytes received, rate in B/s, time connected, last data age; from GGA fields 13/14 the age of
   corrections and station ID (Rust change, see WP2); RTCM message types seen with counts (parse only the 3-byte
   header + 12-bit type of each RTCM3 frame, pure function).
6. Stream list: show format and systems from the sourcetable row, a search box, distance always when a position is
   known (today an option).
7. Direct TCP corrections source (host + port, no login) as a profile type.
8. Import a profile from a QR code / `ntrip://user:pass@host:port/mount` URL; export the same (never the password
   unless the person confirms).

Not applicable (listed, not planned): PointPerfect (ArduSimple subscription and key file), L-band/Atlas, provider
marketplace, "Apply Base Antenna PCO", UHF radio.

Dependencies: 5 needs the GGA fields from WP2. 2 needs a chunked reader in front of the existing buffered stream
(CLAUDE.md L16-L18 fixed the header path: keep those tests green).
CLAUDE.md constraints: host, mountpoint, user, password and any typed position never reach the trace
(`args_for_log`, `request_for_log`, `secretSettings`, L1/L11); sourcetable rows are logged as counts only (L2);
one loop / one writer per NTRIP link with the generation check (`m_ntrip_gen`); failures through `Log.repeat`;
monotonic deadlines; every new parse (chunked, RTCM header, QR URL) gets positive and negative PC tests;
NTRIP joins `tool/longrun.sh` with the change that adds a new input kind.

### WP2. Accuracy and status readouts (M) - GIS, OSM, MINE, CAR (update rate)

Build:
1. Rust: emit GST (lat/lon/alt sigma, RMS) instead of dropping it (rust/src/nmea_parser.rs:584); emit GGA age of
   differential and station ID. Versioned JSON keys.
2. Java policy: accuracy sent to Android = GST horizontal when present, else PUBX hAcc, else HDOP x CEP; vertical
   likewise. Show which source is in use next to "Accuracy".
3. Screen: H RMS / V RMS / 3D RMS rows; "Age of corrections" and "Station" in the Corrections section; fix type in
   the AppBar or status block at all times; measured update rate (Hz) and receiver data rate (B/s, total) in
   Receiver details; parser counts (checksum errors / total) as a row.
4. Satellite table (number, system, elevation, azimuth, C/N0, used) under the bars; optional per-band signal from
   NMEA 4.10 GSV signal ID (L; nmea 0.7 may not expose it - check first).
5. Receiver model and firmware: parse UBX-MON-VER (already polled, SVC:1021) and show it; BLE Battery Service
   level for BLE receivers; bring back Qstarz device time.
6. Fix type in the notification text ("RTK fixed - sending location", once per change).
7. Coordinate format setting (decimal, DMS, DM), UTM row, elevation/accuracy unit (m / ft), local-time option.

Dependencies: none for 1-3; 6 touches `updateNotification` (must never throw, CLAUDE.md guarantees).
CLAUDE.md constraints: unknown is not a number (no GST = "-", never 0); fixed decimals and tabular figures;
nothing logged per sentence; widgets listen, never read `notifier.value` in build; Rust clippy-clean with
positive and negative tests; the GST shape check must not block a fix (a refusal names its sources and re-admits).
The receiver's Bluetooth name may be shown and logged; serial numbers inside MON-VER extensions should not go to the trace.

### WP3. Alarms (M) - GIS, OSM, MINE; link-lost alert also CAR and BOAT

Build: Settings > Alarms. Each alarm: on/off + threshold; action = sound, vibration, alert notification (own
channel so the person controls it in Android); "repeat while it lasts" or once.
- Receiver link lost / back.
- No fix (position not sent for N s).
- RTK: fixed lost (fixed -> float or worse); optional "not fixed for N s".
- Corrections: stream down for N s; age of corrections above N s.
- Accuracy (H RMS or the accuracy sent) above N m; PDOP above N; satellites used below N.
- Presets: Navigation (link lost only), Sub-metre, RTK, All off.
An alarm row on the main screen while one is active, with what and since when.

Dependencies: WP2 for H RMS and correction age (the others work today).
CLAUDE.md constraints: decided in the service's existing 1 s watch loop (`app_trace.watch_step`), pure decision
function with tests; hysteresis like `note_fix_state` (a state that flaps is counted, not alerted each time);
logged once per change; no emoji in notification text; periodic work never overlaps; sound never from a UI timer.
No new permission needed except VIBRATE (normal permission).

### WP4. Live data terminal and commands (M) - DIY, OSM, GIS; support for everyone

Build:
1. "Receiver data" page: live NMEA lines (binary shown as hex, UBX class/id named), pause, filter by sentence id,
   copy, counts per sentence, "Save to file" (starts the existing rx log) and "Share".
2. Send box: a text line (CR LF appended, NMEA checksum computed on request) or hex bytes; a few safe presets for
   u-blox (rate 1/5/10 Hz, enable GST/GSV) behind a confirmation; "Send a file" (u-center style config text) as
   in GNSS Master.
3. Decoded view of UBX NAV-PVT and MON-VER (what the Rust parser already decodes).

Dependencies: a tap from the service to Dart for raw bytes (a bounded ring buffer in Java, polled; not a broadcast
per sentence). Write path exists (`add_send_buffer`, SVC:1020).
CLAUDE.md constraints (strong): the terminal is NOT the trace. Raw lines hold positions, so they must never be
written to `app_trace.txt` or logcat; they live in memory with a stated cap and reach a file only through the rx
log the person switched on. `dlog` must not be used for them. Dart: no per-event logging, single-flight polling,
list cap stated. Commands sent are logged as kind and length only ("sent 24 bytes to the receiver"), never content
(a command can carry a position, e.g. a base position).

### WP5. Track logs and a log manager (M) - CAR/motorsport, BOAT, OSM, GIS

Build:
1. Formats next to the CSV: GPX 1.1 (and 1.0), KML. One file per session, a new track segment per reconnect.
2. Options: interval (every fix, 1 s ... 60 s), minimum speed, include speed/course/accuracy, maximum file size,
   total space cap with oldest-first delete.
3. "Recorded files" page: list with size and time, share (any app), delete, multi-select; pause/resume; a marker
   line in the raw log when the link drops and returns.

Dependencies: none (the fix -> `csv_line` path exists; add `gpx_point`, `kml_point` as pure functions).
CLAUDE.md constraints: bounded everything with the number stated; keep "stops under 200 MB free"; streams, not
queues of objects; these files are the person's own logs (positions allowed) but their names and folder must not
go to the trace; long run (`tool/longrun.sh`) checks every row against the truth for each new format.

### WP6. Output to other apps and devices (M, NTRIP server L) - GIS (extras), DIY/boat (TCP), base-station users

Build:
1. Location extras on every mocked fix, using the keys other vendors already publish so GIS apps that read them
   work unchanged: satellites (have), totalSatInView, pdop, hdop, vdop, hrms, vrms, 3drms, diffAge, diffStatus,
   diffID, mslHeight, undulation, utcTime, receiverModel, mockProvider = "BluetoothGNSS" (S; after WP2).
2. NMEA TCP server on a chosen port (localhost by default, "allow other devices on the network" as a second,
   explicit switch), several clients, per-sentence switches; NMEA TCP client (host, port) for apps that listen.
3. NTRIP server (push the receiver's RTCM to a caster) - only if base users ask; L.
4. UDP and Bluetooth-out: no competitor verified; leave out.

Not applicable: SW Maps Link, Field Maps WebSocket, AgriBus (private integrations; the TCP output covers apps
that take NMEA over TCP), HTML5 browser.

Dependencies: 1 needs WP2 values.
CLAUDE.md constraints: Android IPC rule prefers localhost TCP over broadcasts for anything big - this fits;
bulk data = streams; a slow client must never block the receiver loop (bounded per-client buffer, drop and
count); one loop per client, supervised; the trace logs client counts, never addresses on the person's network.

### WP7. Mock location options (S to M) - GIS, MINE, OSM; filters for CAR

Build:
1. "Send positions to Android" switch (connect and watch without mocking).
2. Altitude sent: Ellipsoidal (WGS84, Android's convention) / Mean sea level as the receiver reports; say on screen
   which one apps get. Antenna or pole height in metres (subtracted), shown in a banner like the test offset.
3. Accuracy source choice follows WP2; keep the CEP field as the fallback.
4. Time: GNSS time / phone time switch for the existing service option.
5. Stationary hold (position frozen below a speed threshold) and bearing from the phone compass when stopped:
   both optional, off by default.
6. Battery-optimisation row in the Setup checklist (state + button to Android's page), since a restricted app is
   the usual reason a session dies in the background.
7. Geoid model files (L): only if GIS users ask; the receiver's own separation is used today. Datum
   transformations (Eos 14-parameter): not applicable for a bridge - the GIS app owns the datum.

Dependencies: 6 none. 2 touches `fix_from_params` (pure; tests exist).
CLAUDE.md constraints: unknown stays unset (no altitude -> not set); any shift of the sent position must show a
banner while active (existing `OffsetBanner` rule) and be applied only after confirmation; pole height and
offsets are not positions but treat typed coordinates as personal; a filter that withholds or freezes a fix must
say so in the status block (truthful "sent" state).

### WP8. Connection reach (M) - CAR (USB head units), DIY, GIS

Build:
1. USB vendor chips: FTDI, CP210x, PL2303, CH340/CH341 set-up requests (or the MIT-licensed usb-serial-for-android
   library) so "USB serial, may not work" goes away; interface choice when a device has several.
2. BLE scan in the picker for receivers that do not bond; RaceBox (documented BLE protocol) if asked.
3. Reconnect: interval choice (5/15/30/60 s) and "give up after N tries" (0 = never).
4. "Open this app after connecting" (app chooser; e.g. the navigation app).
5. Demo source: replay a bundled or chosen NMEA file through the real path, clearly labelled DEMO in the status
   block and the notification, so a person can finish mock-location setup before the receiver arrives. Mocking
   from a demo needs its own confirmation.
6. Android 14+: when the boot start is refused, post a "Tap to connect" notification (today a plain refusal
   notification exists for FGS refusals; make boot use it too).

Dependencies: 1 is the largest; each chip needs a PC test of its control requests against a fake.
CLAUDE.md constraints: no OOP hierarchies for the USB drivers (functions taking the struct; a seam for the fake);
one loop per link, bounded waits; a demo must never look like real data; USB and Network keep the BETA tag until
the owner has tested them ("tested" = owner on a device).

### WP9. Receiver configuration for u-blox (M) - OSM, DIY

Build: a "u-blox" card shown only when MON-VER answers: output rate 1/5/10 Hz, enable GST/GSV/GSA, enable PUBX
accuracy (done silently today), save to the receiver's flash on request. Generic "send file" is in WP4.
Not applicable: Septentrio pages, DG-PRO1 power modes and A-GNSS, base mode / survey-in, firmware updates,
tokens, tilt, laser, locators (vendor-locked or surveying workflow).
CLAUDE.md constraints: every write to the receiver is shown and confirmed; pure frame builders with tests
(checksum, length); log kind and length only.

### WP10. Language and access (M) - CAR (Japan first)

Build: app strings through Flutter localisation with a language choice; Japanese first (the largest user group
and the lowest store rating), then the languages of the other top countries; TalkBack pass over the main screen,
picker and guide (labels for the status block, bars, sky plot summary); keep-screen-on as a setting.
CLAUDE.md constraints: truthfulness applies to every language; compose from a fact sheet and have a native
reader check (the ClearEvo tools rule), keep a "corrections welcome" note; log lines stay English ASCII; no
emoji; the OEM guide's link titles must stay the pages' own titles.

### WP11. Map and plots (S to M) - OSM, GIS

Build: session track on the map (bounded ring of points, e.g. 3600, clear button); position scatter with
mean, standard deviation E/N/U, CEP50/CEP95 over a chosen time (for checking an RTK setup); store a point.
Not applicable: satellite imagery and offline tiles (tile-source terms; the person's map app has them).
CLAUDE.md constraints: caps stated; no timer that only calls setState; tile URLs never in the trace (L19-L21
already mask them); the long run counts elements with the map excluded.

### WP12. Small items that close a row each (S)

- Log share as `.txt.gz` (CLAUDE.md line 15 says it does; lib/log_viewer.dart:439 still shares plain text).
- GGA switch, interval (if WP1 is deferred).
- Fix type in the notification (if WP2 is deferred).
- Stream list: show format/systems.
- Qstarz device time row back.
- Heading on the sky plot (compass-oriented option) - only if asked.

### Listed, not applicable (kept so nothing is lost)

| Feature | App | Why not |
|---|---|---|
| Receiver firmware update, health screens | EOS, BEF, BEU | vendor-locked protocols |
| Flex Tokens, activations, Atlas/L-band subscription, RTK marketplace | BEF, EOS | vendor commerce |
| PointPerfect | GM | vendor subscription with a key file |
| Skadi tilt compensation, smart handle, laser offset, Eos Locate | EOS, BEF | vendor hardware |
| DG-PRO1 power mode, GNSS selection, elevation mask, A-GNSS, P2P | DRG | vendor hardware and service |
| Septentrio configuration, base survey-in | GM | receiver set-up tool, not a bridge |
| SW Maps Link, Field Maps WebSocket/metadata, AgriBus-NAVI support | GM, EOS, BEF, DRG | private two-vendor integrations |
| HTML5 browser, MDM configuration | EOS | enterprise shell features |
| Raw phone-GNSS RTK engine, validation session history | RTKP | different product (no external receiver) |
| GIS data collection, stake-out, layers, exports | SWM | the GIS app's job |
| Track recording statistics, activity detection, waypoints | GCMD | phone-GNSS tracker; the person's map app does this |
| Datum transformations, geoid model library | EOS | the GIS app owns the datum; geoid files only on request (WP7.7) |
| Apply Base Antenna PCO | SWM | edits the correction stream; surveying workflow |
| Crashlytics / usage statistics | RTKP | against the app's "nothing uploaded unless you tap" rule |

---

## 3. Where Bluetooth GNSS is already level or better

1. Price and openness: free, no ads, no purchases, GPL v2. GPS Connector shows ads and sells BLE, TCP and binary
   analysis as PRO (GC-P); Lefebure has a premium subscription (LEF-P); RTK Position sells profiles, the
   mountpoint browser and CSV export (RTKP-P).
2. Every connection type is free here: BLE (Qstarz) and TCP are PRO in GPS Connector (GC-P).
3. Any NMEA receiver: Eos Tools Pro, Bad Elf Flex and Drogger GPS serve their own hardware (EOS-P, BEF-P, DRG-P).
4. Mock reach: gps + network + fused test providers and Play services' mock mode with retries (SVC:2052-2139).
   I could not verify what any competitor does for Google Maps' fused provider.
5. Honest send status: sending / stale / no fix / not sent / no RMC, with age and the reason a session ended
   (lib/ui_logic.dart:111-135; lib/banners.dart:16). Others show connected / mock enabled.
6. First-run help: a setup checklist with a button per open step, and mock-location steps per phone maker with
   sources (lib/connect_screen_idle.dart:142-226; lib/oem_guides.dart). Bad Elf Flex has a checklist (BEF-N);
   nobody else documents per-maker paths.
7. Support log: always on, scrubbed of positions, credentials and addresses, with Mark problem and Report
   (lib/log_viewer.dart:405-473). RTK Position has a debug log and problem report with Crashlytics (RTKP-P).
8. Automation: Tasker connect (with JSON overrides), disconnect, boot start (ACT:426-445). Drogger documents a
   service start intent only (DRG-G).
9. Nearest-stream sorting and a caster test button, free (lib/settings_screen.dart:132-177, 462-465); the
   nearest-base browser is PRO in RTK Position.
10. Positions by satellite system on the map, accuracy circle in metres, test offset with a standing banner
    (lib/map_screen.dart:62, 185; lib/banners.dart:58).
11. "Sent to Android" detail: exactly what was mocked (lib/connect_screen_connected.dart:447-479).
12. Developer broadcasts of position and parsed NMEA (SVC:174-175).
13. Robustness that is tested: parser never crashes the app, unknown values stay unknown, month-long 10 Hz
    simulated runs before a release (CLAUDE.md "Guarantees", tool/longrun.sh). No competitor publishes this.
14. Look: dark navy and light themes, three instrument fonts, wide-screen layout, 640x360 with large text.

---

## 4. Outside the asked list, seen on the way (for completeness, not researched in depth)

- "Bluetooth GPS Receiver" (Limo Software, Play what's new 1.1.0): NMEA no-fix diagnostics per sentence, manual
  mock coordinates with presets, setup wizard, night HUD speedometer, GPX/KML/CSV/GeoJSON track export, NTRIP.
  https://play.google.com/store/apps/details?id=com.limosoftware.blue_gps
- Trimble Mobile Manager: location extras through the mock provider, "Share log file".
  https://play.google.com/store/apps/details?id=com.trimble.trimblemobilemanager
