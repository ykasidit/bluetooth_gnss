# Receiver-bridge apps: feature matrix against Bluetooth GNSS

Date: 2026-12-08. Written by Claude (Fable 5.2). Research only: no code changed, nothing built.
Our side read at commit 492fca6 (branch ccr-ed5eb3b0-n72kvm); `origin/master` checked for anything it had.

**Refreshed 2026-12-08 by Claude (Opus 5.5) at commit 11c00e2**, after work packages WP1-WP11 were built. Only the
"Ours" column was re-checked (every row, against lib/, the Java sources and rust/src); the competitor columns and
sources are unchanged from the survey. Evidence is a file:line or a symbol at 11c00e2. "Have" means built and
covered by PC tests; most of it is NOT verified on a phone or a receiver (CLAUDE.md lists, per work package, what
is "unverified on a phone"). Rows that the WP12 builder is adding (live GPX / GeoJSON / KML / NMEA recording with
per-format switches, map layers of recorded and opened files) are marked **Building (WP12)**. What is still
Partial or Missing is in `remaining_gaps.md`.

**Updated 2026-12-09 by Claude (Opus 5.5) after WP12-WP20 were merged:** the rows WP12-WP20 changed were re-read
against the code; the **Building (WP12)** marks are replaced by what WP12 built (CLAUDE.md "Track files and map
layers"). Competitor columns unchanged.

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
- Other Java files are named by file only (all in `.../libbluetooth_gnss_service/` unless they are `ble_scan.java`,
  `Util.java`, `Autostart.java`, which are in `.../bluetooth_gnss/`).
- `lib/...` = Dart; `rust/src/...` = parser

Ours: **Have** / **Partial** / **Missing** / **Building (WP12)**. "n/a" = vendor-locked or not a bridge's job (reason given).

---

## 1. The matrix

### 1.1 Receiver connection

| Feature | Which apps have it | Ours |
|---|---|---|
| Bluetooth Classic (SPP) | GC (GC-P), LEF (LEF-P), GM (GM-D), DRG (DRG-P), EOS (EOS-L 3.2), BEF (BEF-P), SWM (SWM-M 16) | **Have** - RFC; picker lib/receiver_picker.dart:76-137 |
| Bluetooth LE | GC, PRO only: "BLE support for Qstarz and RaceBox Mini/Micro" (GC-P); GM "Bluetooth LE" (GM-D); SWM (SWM-M 16.1) | **Have (experimental)** - Nordic UART + Qstarz characteristics (RFC:6-7, 744), paired or found by the in-app scan (`BleScanSection`, lib/connection_reach.dart). RaceBox Mini / Micro data message decoded (rust/src/pvt_fix.rs, WP16, offsets from the GPL-3 ESP32-RaceBox client) behind the `racebox` switch; unverified on a device |
| BLE scan in the app, connect without pairing | SWM: "scanning for Bluetooth LE GNSS receivers ... may be connected without pairing" (SWM-C); GC/GM scan: unverified | **Have** - ble_scan.java:142 (bounded scan, `neverForLocation` on 12+), lib/connection_reach.dart:419 (WP8). Unverified on a phone |
| USB serial (OTG) | GC free (GC-W "USB"); GM (GM-D); SWM (SWM-M 16) ; DRG says not supported (DRG-P) | **Have** (BETA tag kept until the owner tests it, lib/receiver_picker.dart:65) - USB; CDC-ACM plus vendor chips (next row) |
| USB vendor chips: FTDI, Silicon Labs CP210x, Prolific PL2303, WCH, ST, Mediatek, u-blox | GC lists all of these (GC-P) | **Have** - FTDI / CP210x / PL2303 / CH34x set-up in usb_chips.java:7-46 (WP8); ST, Mediatek and u-blox native USB enumerate as CDC-ACM (assumed, not checked per chip). Unverified on hardware |
| USB: choose interface | GM "interface selection" (GM-D) | **Have** - port question on multi-port devices, `usb_port` (lib/receiver_picker.dart:214; USB:148 `usb_chips.MAX_PORTS`) |
| Baud rate choice | GM (GM-D); LEF "Baud Rate" (LEF-R); GC: a review says wrong baud shows garbage in Terminal (unverified detail) | **Have** (USB) - `usb_baud`, lib/receiver_picker.dart:188, 237 |
| "Serial interfaces" (device serial ports, e.g. head units) | GC "Serial interfaces" (GC-P) | **Have (experimental)** - `serial_port` source: /dev/tty* opened with termios in Rust (rust/src/serial_port.rs), list with access shown (`SerialPicker`); unverified on a head unit |
| TCP/IP client to an NMEA server | GC PRO (GC-P); GM "TCP/IP" (GM-D) | **Have** (beta, free) - tcp_conn.java; picker "Network" tab |
| Receiver chooser from paired devices, last used remembered | DRG (DRG-G "Select device"), EOS (EOS-G), LEF (LEF-M 3.3), all others | **Have** - lib/receiver_picker.dart:99-107 ("Last used") |
| Pair a new device from inside the app flow | SWM/GC: unverified | **Have** - "Not listed? Pair a new receiver", lib/receiver_picker.dart:137; BLE scan for non-bonding receivers |
| Secure / insecure RFCOMM choice | LEF "Bluetooth Connection Method: Secure via Reflection" (LEF-E) | **Have** - lib/settings_screen.dart:289 (`secure`), SVC:310 |
| Auto-reconnect when the link drops | DRG "Automatic reconnect interval" (seconds, 0 = off) and "Number of connection retries" (DRG-G); BEF "self-healing Bluetooth and corrections" (BEF-I 2.0.0); GM "Reconnect all button" (GM-P what's new); EOS "Auto-Connect GNSS" (EOS-L 3.3) | **Have** - interval 5/15/30/60 s and give-up count (`reconnect_interval_secs`, `reconnect_max_tries`: lib/connection_reach.dart:57-58, 231; SVC:1022 `m_reconnect_tries`); hung connects given up after 60 s (`connect_give_up`, R4-C) |
| Connect at boot | GC "Auto-start on device boot" (GC-P); DRG "Automatic startup at boot" (DRG-G) | **Have** - Autostart.java; lib/settings_screen.dart:178 (Android 14+ caveat stated) |
| After reboot, a notification offers to restart | RTKP (RTKP-P what's new) | **Have** - "Tap to connect your receiver" notification when Android 14+ refuses the boot start, connect_reach.java:125 (WP8). Unverified on a phone |
| Start another app after connecting | DRG "App to be started after Bluetooth connection" (DRG-G); EOS auto-launch Esri app (EOS-L 4.1, EOS-M) | **Have** - `OpenAppTile` lib/connection_reach.dart:253; connect_reach.java:16, 80 `open_app_action` (once per session the person started; never for boot/Tasker). Unverified on a phone |
| Start/stop by intent (Tasker) | DRG service start intent "DroggerGpsService" (DRG-G); others unverified | **Have, more** - bluetooth.CONNECT (with JSON config overrides), bluetooth.DISCONNECT, tasker.MOCK: ACT:528-560, AndroidManifest.xml |
| Simulation input source / load own NMEA file to replay | GC "Eigene NMEA Simulation laden" (GC-W); "Simulation" input source (Play review via search, unverified) | **Have** - DEMO source, bundled track or a picked file: demo_replay.java:16, SVC:3677, `DemoSettings` / `DemoBanner` lib/connection_reach.dart:314, 491 (labelled DEMO; mocked only with `demo_mock`) |
| Internal phone GPS as the position source for NTRIP | LEF (permission text: phone location "instead of using data from the external receiver", LEF-P) | **Have** (WP14) - GGA source "The phone's position" (`ntrip_gga_src` = phone; ntrip_cfg.java `GGA_PHONE`): the phone's GPS / network fixes (phone_loc_shell.java), mock fixes refused and the reason shown (phone_fix.java), older than 10 min not sent |
| Instrument model profiles (per-vendor decoding) | SWM "Instrument Model", "Generic NMEA" (SWM-M 16.1) | n/a as a list; we auto-detect NMEA / UBX / Qstarz (rust/src/protocol.rs) - **Have** in effect |
| Binary protocol instead of NMEA | DRG: UBX NAV-PVT, NAV-SAT, CFG-PMS, MON-VER, HNR-PVT, "NMEA message unnecessary" (DRG-P); GC PRO "Analysis of NMEA binary messages" (GC-P); GM: "proprietary binary messages are not supported yet" (GM-D) | **Have (experimental)** - Qstarz binary is a full position source (rust/src/qstarz_parser.rs); UBX NAV-PVT (+ NAV-DOP, NAV-SAT) drives the mock with no NMEA behind the `ubx_only` switch (rust/src/pvt_fix.rs, pvt_rules.java, WP16; NMEA RMC wins while it arrives); UBX NAV-PVT, NAV-SAT, MON-VER, ACK and RTCM3 header / MSM satellite count decoded on the Receiver data page when a line is tapped (lib/rx_decode.dart, WP15); UBX HNR-PVT (high-rate fused output of the M8 ADR / UDR products, UBX-13003221) as the position beside NAV-PVT under the same switch: while HNR-PVT arrives it is the position and NAV-PVT feeds its satellite count and PDOP (rust/src/pvt_fix.rs `hnr_pvt`, WP20); unverified with a UBX-only receiver and with an ADR / UDR receiver |
| High rate (10 Hz and more) | DRG "10 Hz or higher", 18 Hz presets (DRG-P, DRG-G) | **Have** - no rate limit in the path; long run at 10 Hz (tool/longrun.sh); measured rate shown (`rx_rate_hz`). Above 10 Hz untested |
| Connection status: data rate and total bytes | GM "Connected with data rate and total data received" (GM-D); DRG receive-buffer graph and "Msg Err/Total" (DRG-G) | **Have** - `FixRateLine` lib/status_view.dart:17-35 (rate Hz, B/s); "Packets" good/bad lib/connect_screen_connected.dart:540 (`rx_pkts` / `rx_bad`, rust/src/status_fields.rs:261). No receive-buffer graph |

### 1.2 NTRIP / corrections

| Feature | Which apps have it | Ours |
|---|---|---|
| NTRIP client | LEF, GM, EOS, BEF, SWM, DRG (RW models only, DRG-P), RTKP; BEU for GNSS Surveyor (BEU-H). GC: none listed | **Have** - NTR; lib/ntrip_settings.dart, lib/settings_screen.dart:423-427 |
| Saved profiles (several casters) | LEF "Save Profiles / Save Current Settings" (LEF-M 3.2); GM "+" next to NTRIP Connections, Edit/Delete (GM-D); EOS "Save as New Profile", "Differential Profile" (EOS-R, EOS-L 3.5); SWM add, remove, copy (SWM-C, SWM-M 16.3); BEF/BEU multiple profiles (BEU-H 3.3.3); RTKP unlimited in PRO, one free (RTKP-P) | **Have** - lib/ntrip_profiles.dart (`ntrip_profiles` pref, cap 50, `ensureProfiles` migration) (WP1) |
| Share / import a profile by QR code or URL | BEF "QR-code NTRIP profile sharing", "QR/URL NTRIP credential import" (BEF-I 2.0.5, 2.0.0); EOS by MDM (EOS-M) | **Have** - `ntrip://` / `tcp://` link and QR (`parseNtripUrl`, `QrView`: lib/ntrip_settings.dart:331, 471); import by VIEW intent or paste (lib/connect.dart:47); password only after a confirmation. No in-app camera scanner (another app scans the QR) |
| Provider directory / marketplace | BEF "provider directory including an RTK Marketplace" (BEF-I 2.0.0) | **Missing** - n/a: a commercial directory of paid services |
| Mountpoint list from the sourcetable | LEF "Refresh Stream List", stream picker (LEF-M 3.4; "pick a stream from list in settings menu", LEF-P via search, unverified); GM "source table fetch button" (GM-D); EOS mountpoint picker (EOS-R); BEF "NTRIP source table browsing" (BEF-I 2.0.6); RTKP PRO "Mountpoint browser" (RTKP-P) | **Have** - "Choose stream...", full-screen chooser lib/ntrip_settings.dart:277-300, lib/settings_screen.dart:423 |
| Nearest stream by distance | RTKP PRO "pick the nearest base station by distance" (RTKP-P) | **Have, free** - `parseStreamRows(nearestFirst)` lib/ntrip_logic.dart:32-48, `list_nearest_streams_first` |
| Mountpoint map | none verified in any of these apps | **Have** (WP19) - list / map switch in the stream chooser, `StreamMap` lib/stream_map.dart, `placedStreams` / `streamBounds` lib/ntrip_logic.dart (0.00 / 0.00 = no position, cap 3000) |
| Stream details in the list (format, systems, carrier) | not verified for any app | **Have** - `streamDetail` lib/ntrip_logic.dart:81 (format, carrier, systems, distance); search over them lib/ntrip_settings.dart:300 |
| Test the caster login before connecting | not verified elsewhere | **Have** - "Test", lib/settings_screen.dart:427 |
| NTRIP v1 | all NTRIP apps | **Have** - NTR:433-445 |
| NTRIP v2 (request side) | LEF "Network Protocol" choice (LEF-M), v2 named in what's new 2026-12-01 (LEF-P); GM "V1 & V2" (GM-P); SWM "NTRIP V2 is now supported" (SWM-C); RTKP "NTRIP 1.0/2.0" (RTKP-P) | **Have** - Auto / 1.0 / 2.0 per profile (`ntrip_version`, lib/ntrip_settings.dart:231); `Ntrip-Version: Ntrip/2.0` NTR:445; chunked body decoded (chunked_input.java, NTR:267, 301). Unverified against real casters |
| TLS / HTTPS | BEF "HTTPS/TLS for NTRIP" (BEF-I 2.0.5); EOS `diffHTTPSEnabled` (EOS-M), "Protocol: HTTP" choice (EOS-R); LEF "NTRIP over SSL/TLS" (LEF-P what's new April 2026, via search, unverified) | **Have** - TLS switch on any port (`ntrip_tls`, lib/ntrip_settings.dart:226). Unverified against a real TLS caster |
| Direct IP / raw TCP corrections (no NTRIP login) | EOS "DIP" tab (EOS-L 4.3.1); SWM "Direct TCP/IP connection for GNSS corrections" (SWM-P what's new) | **Have** - profile type "tcp" (`ntrip_type`, lib/ntrip_settings.dart:216; ntrip_cfg.java:137) |
| Corrections from USB serial (radio) | GM "Correction input from USB Serial" (GM-P what's new); BEF "UHF radio support" (BEF-I 1.2.0, receiver side) | **Have (experimental)** - `usb_radio`: a second USB serial device as the corrections source (usb_radio.java, corr_feed.java, lib/usb_radio_settings.dart); unverified with a radio |
| PointPerfect (SPARTN over internet, subscription) | GM (GM-D) | **Not built** - u-blox switched off PointPerfect over MQTT on 30 September 2026; its NTRIP service works with the NTRIP client (see remaining_gaps.md) |
| L-band / Atlas / SBAS source choice | BEF (BEF-P), EOS Atlas subscription (EOS-L 4.1) | n/a: a setting of the receiver hardware |
| Send GGA to the caster: switch | GM "Send NMEA GGA to Base Station" (GM-D); SWM "Send NMEA GGA to Base Station" (SWM-M 16.3); BEF "Send GGA" (BEF-R); EOS sends automatically (EOS-R) | **Have** - `ntrip_gga` switch, lib/ntrip_settings.dart:240-246 |
| GGA source: receiver / manual lat-lon / phone | LEF "Reported Location": "Get from External Receiver", "Manual Lat-Lon" + "Reported Latitude/Longitude" (LEF-R, LEF-M), phone location (LEF-P) | **Have** - receiver, typed position or the phone's own position (lib/ntrip_profiles.dart `ggaSources`; ntrip_cfg.java; WP14) |
| GGA interval | BEF "NTRIP GGA reports to every 10 seconds" (BEF-I 1.4.2); LEF/GM/SWM interval: unverified | **Have** - 1/5/10/29 s (`ntrip_gga_every`, lib/ntrip_settings.dart:266; SVC:1937-1939) |
| NTRIP auto-reconnect | RTKP "automatic reconnect with backoff" (RTKP-P); BEF "Improved NTRIP reconnection", "More reliable RTK reconnects" (BEF-I); GM client "stays connected to the caster even when the receiver is not connected" (GM-D) | **Have** (WP14) - retry every 10 s for the first 6 tries, then 20 s doubling to 5 min, reset after a stream held a minute (ntrip_link_rules.java); the caster stays connected for up to 10 min while the receiver link is lost with auto-reconnect on (RTCM dropped and counted meanwhile) |
| Auto-start corrections with the session | EOS "Auto-start streaming" (EOS-R) | **Have** - SVC:539-548 (`start_ntrip_conn_if_specified`) |
| NTRIP ends when the receiver disconnects | SWM (SWM-M 16.3) | **Have** (close() ends both) |
| Status: connected, bytes or packets received | LEF RTCM byte counts, gauge bars (LEF-R, LEF-M 3.4); SWM byte counter B/s (SWM-R); EOS streaming timer, blinking Tx LED (EOS-R); GM status per stream (GM-D) | **Have** - received, rate B/s, connected for, last data: `correctionsRows` lib/ntrip_logic.dart:225-232 from ntrip_stats.java; `CorrectionsStatusLine` lib/corrections_view.dart:27 |
| RTCM message type statistics | LEF "Added RTCM message stats" (LEF-P what's new 2026-11-28) | **Have** - RTCM3 framed with CRC24Q, 64 types counted (ntrip_stats.java), named on screen (`rtcmName`, `rtcmTypeLines` lib/ntrip_logic.dart:112-148; lib/corrections_view.dart:80) |
| Age of corrections | EOS "Age" (EOS-R, EOS-L 4.2.1), `diffAge` (EOS-X); GM "age of differential" (GM-D); RTKP "age of corrections" (RTKP-P); SWM in the NMEA data (SWM-R) | **Have** - GGA field 13 `diff_age_s` (rust/src/status_fields.rs), lib/corrections_view.dart:89 |
| Reference station ID | EOS "Station ID" (EOS-R), `diffID` (EOS-X); GM "reference station ID" (GM-D) | **Have** - GGA field 14 `diff_station`, lib/corrections_view.dart:90 |
| Correction type and constellations/frequencies in use | EOS "RTK Status" tab (EOS-R, EOS-L 4.2.3) | **Have** (WP14) - systems and bands from the MSM signal masks and the legacy 1001-1012 messages, station position from 1005/1006, 1007/1008/1033 and 1230 named (rtcm_summary.java; lib/rtk_diag.dart `streamSystems`, `streamExtras`). "In use" by the receiver is not reported by NMEA; the RTK check compares the stream with the systems of the satellites used |
| RTK diagnostics with cause and corrective action | EOS "RTK Diagnostics" (EOS-L 4.2.3.1); BEF "NTRIP Checklist now includes diagnostics" (BEF-I, via search) | **Have** (WP14) - "RTK check" in the Corrections section (lib/rtk_diag.dart `rtkHints`): no corrections, stream silent, receiver's age of corrections old, stream lacks the receiver's systems, corrections arrive but the fix stays autonomous, float over 5 min, base over 30 km; one cause and one thing to do each. Unverified against real receivers |
| "Apply Base Antenna PCO" | SWM (SWM-M 16.3) | **Missing** - n/a: it edits the RTCM stream (surveying workflow) |
| NTRIP server / caster (send the receiver's data out as a base) | GM NTRIP Server v1/v2 (GM-D); DRG RW "Ntrip client, server, simple caster" (DRG-P) | **Have, experimental (WP17)** - `ntrip_server.java` / `ntrip_server_rules.java`: NTRIP 1.0 SOURCE and 2.0 chunked POST of the receiver's own RTCM frames (CRC24Q-checked, `rtcm_cut`), backoff 5 s to 60 s, status and counts on the Output status page; optional local caster (loopback, or the network after a warning), 8 clients, bounded per-client queues. Behind `exp_ntrip_server`. Unverified against a real caster |
| Base / rover setup, P2P link | GM base mode (GM-D); DRG RW "P2P communication" (DRG-P); BEF base/rover (BEF-I 1.2.0) | **Partial** - P2P radio link n/a (vendor hardware); u-blox base set-up (survey-in / fixed, RTCM output) and Septentrio base built, experimental (WP17, section 1.6) |

### 1.3 Status readouts

| Feature | Which apps have it | Ours |
|---|---|---|
| Position (lat/lon), speed, time | all | **Have** - lib/connect_screen_connected.dart (Position section), lib/gnss_view.dart |
| Fix type incl. DGPS / RTK float / RTK fixed | GM (GM-R), EOS (EOS-L 4.2.1), SWM (SWM-R), LEF (LEF-R), DRG "DGNSS/FLOAT/FIXED" (DRG-G), BEF (BEF-R), RTKP (RTKP-P) | **Have** - `fixQualityText` lib/ui_logic.dart:232, glance tile lib/connect_screen_connected.dart:167 |
| Fix status in the app header at all times | EOS "Status: Fixed" next to the logo (EOS-L 3.5) | **Have** - `FixBadge` in every page's AppBar (lib/fix_badge.dart, short words, StatusColors, TalkBack label; "last known" when stale) (WP15) |
| Fix status in the notification | GM "live notification of fix status" (GM-P what's new); SWM notification "showing the current position" (SWM-M 16.1) | **Have** - fix type once per change (`m_notif_fix`, SVC:3887; R6-A), "No fix - no location sent" after 5 s (SVC:3556-3571). Unverified on a phone |
| HDOP / VDOP / PDOP | EOS (EOS-W, EOS-X), GM "DOP" (GM-D), SWM "DOP" (SWM-M 17.1) | **Have** - Position section, lib/connect_screen_connected.dart |
| Estimated accuracy from the receiver (GST: H RMS, V RMS, 3D RMS) | EOS "H RMS", "V RMS", 3D RMS (EOS-L 4.2.1, EOS-X); GM decodes GST, "estimated accuracy" (GM-D); SWM "Horizontal/Vertical Accuracy", GST required (SWM-M 16.1, SWM-R); RTKP "sigma H" (RTKP-P) | **Have** - GST keys rust/src/status_fields.rs:6; H / V / 3D with source (`status_readouts.pick`, status_readouts.java:57; lib/status_view.dart:46-56) |
| Satellites used / in view | all status apps | **Have** - glance grid, lib/instrument.dart `SatSummaryRow` |
| Per constellation used / in view | EOS under the sky plot (EOS-L 4.2.2), GC "GNSS System" per satellite (GC-W), GCMD (GCMD-P) | **Have** - `SatSummaryRow` lib/instrument.dart; lib/gnss_view.dart |
| Satellite list: ID, SNR, elevation, azimuth, system, in-use | GC (GC-W), DRG "SID, Azim, Elev, S/N" (DRG-G) | **Have** - `SatTable` lib/status_view.dart:77-105 (WP2) |
| SNR bar graph | EOS (EOS-G), SWM scrollable (SWM-M 17.2), GM (GM-D), RTKP colour bars (RTKP-P) | **Have** - lib/instrument.dart (Signal levels) |
| Sky plot | EOS, SWM, GM, RTKP "compass-oriented", GCMD colour by constellation | **Have** - lib/instrument.dart `SkyPlot`; north up by default, optional "turned with the phone" (compass button on Sky view, lib/compass.dart, lib/compass_logic.dart) (WP15). Compass unverified on a phone |
| Signals per frequency band (L1/L2/L5) | DRG RW "2 frequency reception status display" (DRG-P); EOS "Channels SNR Quality" (EOS-L 4.2.3) | **Have** - NMEA 4.10/4.11 GSV signal ID parsed (rust/src/gsv_signals.rs, versioned `sats` entries `sigs`), one bar per band with its name (`signalName`, lib/gnss_view.dart); a receiver without signal IDs keeps one bar per satellite (WP15). Unverified with a real 4.11 receiver |
| Measured update rate (Hz) | DRG header "Update rate ... real measured value" (DRG-G) | **Have** - `rx_rate_hz`, lib/status_view.dart:33, lib/ublox_card.dart:190 |
| Altitude: MSL, ellipsoidal, geoid separation | GM (GM-D), EOS (EOS-X `mslHeight`, `undulation`), SWM | **Have** - lib/connect_screen_connected.dart:261 and Position rows |
| UTM coordinates | GM (GM-D), SWM "Show UTM Coordinates" (SWM-M 19) | **Have** - `Utm` lib/coord_format.dart:69-79 (Norway/Svalbard zones) |
| Coordinate format choice (decimal / DMS / DM) | GCMD (GCMD-P); SWM "Latitude/Longitude: Sets the format" (SWM-M 19); EOS "lat/long projection" (EOS-L 4.1) | **Have** - `CoordFormat { dd, dm, dms }` lib/coord_format.dart:6, `coord_format` pref |
| Speed unit | SWM, GCMD (km/h, m/s) | **Have** - lib/settings_screen.dart:180-181 |
| Elevation / accuracy units (m, ft, ft-in) | SWM "Elevation" unit (SWM-M 19); EOS units for elevation (EOS-L 4.1); BEF "accuracy display in decimal feet and feet/inches" (BEF-I 2.0.0) | **Have** - metres, feet, feet and inches, US survey feet (`LenUnit`, lib/coord_format.dart), also in the accuracy alarm texts (alarm_rules.java) (WP15) |
| Local time / UTC switch | GCMD (GCMD-P what's new) | **Have** - `TimeRef { utc, local }` lib/coord_format.dart:178, `time_ref` |
| Course / heading | all dashboards | **Have** - only when moving (lib/gnss_view.dart) |
| Compass (phone sensor) for heading when stationary | DRG "Built-in sensor compass" (DRG-G) | **Have** - optional compass bearing when stopped (compass_shell.java:17, `mock_opts.bearing_pick` mock_opts.java:214), source shown (`BearingSrcReadout` lib/mock_options.dart:236). Unverified on a phone |
| Receiver battery level | SWM "GNSS battery level ... for compatible Bluetooth LE receivers" (SWM-C); GEO `battery` extra | **Have** - BLE Battery Service (ble_battery.java:17, `rx_battery_pct`, lib/connect_screen_connected.dart:535) and Qstarz (lib/connect_screen_connected.dart:499). BLE sequence unverified on a device |
| Receiver model, hardware and firmware version | DRG "Receiver Version" panel, MON-VER (DRG-G, DRG-P); EOS settings "general info and firmware" (EOS-L 4.1); BEF health (BEF-P) | **Have** (u-blox) - MON-VER parsed (rust/src/status_fields.rs:168), shown lib/status_view.dart:67; other makers' version sentences not read |
| Position scatter / deviation plot, precision statistics | BEF "deviation plot screen" (BEF-I 1.2.1); BEU Surveyor accuracy-over-time plot (BEU-H); RTKP "Validation mode": sigma E/N/U, CEP50, CEP95, DRMS, error ellipse; PRO E/N/U chart, session history (RTKP-P) | **Have** - `PlotScreen` lib/plot_screen.dart:65-136 (mean, std. dev. E/N/U, DRMS, 2DRMS, CEP50/95, 95 % ellipse, windows 1 min - all) (WP11). No accuracy-over-time chart, no session history |
| Trip dashboard: distance, session time, avg/max speed, ascent | GCMD (GCMD-P); BEF speed/heading/altitude widgets (BEF-I 1.3.4) | **Have** - Trip section: distance, session time, moving time, average (moving) and maximum speed, ascent, descent; memory only, reset per session; jitter within the accuracy and gaps not counted (lib/trip_logic.dart, lib/trip_view.dart) (WP15) |
| Position status "sent to Android" with age and reason | DRG "Mock Enabled/Disabled" (DRG-G); GM status of "Mock Location" (GM-D) | **Have, more** - sending / stale / no fix / not sent / no RMC / turned off with age (lib/ui_logic.dart; lib/connect_screen_connected.dart Status section) |
| What exactly was sent (time, lat, lon, accuracy, bearing) | EOS "Extras" button shows published keys (EOS-X) | **Have** - "Sent to Android (advanced)" rows, lib/connect_screen_connected.dart:549; `AltSentReadout` lib/mock_options.dart:223 |

### 1.4 Logging, export, share

| Feature | Which apps have it | Ours |
|---|---|---|
| Raw receiver data (NMEA) to a file | LEF "Log NMEA position data ... to a file" (LEF-P); GC terminal "Speichern (Log)" (GC-W); SWM "Record raw data ... for post-processing" (SWM-M, RawData folder); DRG RW "Get and save u-blox RAW messages" (DRG-P); BEU Surveyor UBX, RINEX export (BEU-H) | **Have** - rx log (`log_bt_rx`), also "Save to a file" on the Receiver data page (lib/rx_data_screen.dart:416); per-format switches `rec_raw` / `rec_nmea` (WP12, track_files.java). RINEX 3.04 observation file from UBX RXM-RAWX in a raw file, made on share (WP18, `lib/rinex.dart`, `lib/rinex_export.dart`; not checked against a receiver's own RAWX output; no navigation file) |
| Position log as CSV | DRG CSV (DRG-G); BEF "CSV logging" (BEF-I 1.0.4); RTKP PRO CSV export | **Have** - location CSV with `segment` column (track_rules.java; CLAUDE.md WP5); own switch `rec_csv` (WP12) |
| GPX track log | DRG GPX 1.0 / 1.1 (DRG-G); BEF GPX 1.0/1.1 export (BEF-N); BEU zipped GPX (BEU-H); GCMD GPX (GCMD-P); SWM GPX for tracks (SWM-C) | **Have** as export (GPX 1.1 / 1.0 made from the CSV on share, `readTrackPoints` lib/track_export.dart:100; lib/recording_view.dart:3) and live GPX 1.1 recording `rec_gpx` (WP12, track_writers.java); GeoJSON too (`rec_geojson`) |
| KML track log | BEU KML with altitude mode (BEU-I, BEU-H); SWM KMZ | **Have** as export (path only, lib/recording_view.dart:268); live KML 2.2 recording `rec_kml` (WP12). No KMZ (an imported KMZ is refused) |
| Log options: interval, speed filter, include speed/direction/accuracy, max file size, space cap with auto-delete | DRG: "Frequency of logging", "Speed filter(km/h)", "Save speed and direction", "Save accuracy", "Maximum a log size(MB)", "Size of log space(MB)" (DRG-G) | **Have** - `rec_interval_s`, `rec_min_speed_kmh`, `rec_max_file_mb`, `rec_space_mb` (lib/recording_view.dart:146-161), GPX speed/course and accuracy switches (lib/recording_view.dart:168-169); oldest-first delete (`track_rules.over_cap`, track_rules.java:102) |
| Log list in the app: view, share, delete | DRG "Log list" with trash and share (DRG-G); GC share from Terminal (GC-W); GCMD track history, rename, map preview (GCMD-P); BEU trips on map and graphs (BEU-H) | **Have** - `RecordedFilesScreen` lib/recording_view.dart:180 (size, date, share, delete, multi-select). Rename of a whole recording from the per-file menu (WP18, `recRenamePlan`); a recorded or opened file as a map layer (WP12, lib/track_layers.dart / lib/map_layers.dart) |
| Pause / resume logging, markers in the raw log on link loss | BEU (BEU-I 3.3.4) | **Have** - `rec_pause` (ACT:354; lib/recording_view.dart:55), `# Bluetooth GNSS: <event>` markers (`track_rules.markers_add`, track_rules.java:145) |
| NTRIP data to a file | LEF "save NMEA & NTRIP data to file system" (2021 changelog via search, unverified) | **Have** (WP14) - "Save corrections data while recording" (`ntrip_rec`): the caster's RTCM bytes to `<stamp>_rtcm.bin` beside the recording, same space cap and roll (track_rules.java) |
| Share current position | not verified elsewhere | **Have** - share link + copy, lib/connect_screen_connected.dart:202-215 |
| Debug log, capture and share | RTKP "Debug log", "Report a problem", automatic problem detection saves the last 5 minutes (RTKP-P); Trimble "Share log file" (outside the list) | **Have, more** - always-on scrubbed trace, Mark problem, Report (lib/log_viewer.dart:28-98, 461), whole trace shared as `.txt.gz` (lib/log_share.dart:1-14) |
| Waypoints / saved points | GCMD waypoints; BEF "stored locations" (BEF-I 1.2.0) | **Have** - "Store point" (mean of the scatter), up to 200, map markers, CSV share (lib/plot_screen.dart:4, 85; `stored_points` lib/session_plot.dart:85) |

### 1.5 Alarms and alerts

| Feature | Which apps have it | Ours |
|---|---|---|
| User-configurable alarms with thresholds | EOS: differential status, H RMS, 3D RMS, PDOP, minimum satellites, differential age (EOS-M `alarmDiffStatus`, `alarmHRMSValue`, `alarm3DRMSValue`, `alarmPDOPValue`, `alarmSatsValue`, `alarmDiffAgeValue`) | **Have** - `alarm_rules.step` alarm_rules.java:471 (link, no position, RTK fixed lost / not fixed, corrections down / old, accuracy, PDOP, satellites), `AlarmSettings` lib/alarm_view.dart:114 (WP3) |
| Alarm presets | EOS profiles: Submeter, Forestry, Subfoot, RTK, All Off (EOS-M, via search summary for the names) | **Have** - Navigation / Sub-metre / RTK / All off (lib/alarm_view.dart, CLAUDE.md WP3) |
| Sound when the receiver link is lost | EOS `alarmLostConnectionEnabled` (EOS-M) | **Have** - ToneGenerator on the alarm stream, alarm_shell.java:10, 42. Unverified on a phone |
| Continuous sound vs once | EOS `alarmContinuousAlertEnabled` (EOS-M) | **Have** - repeat every 15 s or once (CLAUDE.md WP3) |
| Notification when an alarm starts and clears | EOS `alarmLocalNotificationEnabled` (EOS-M); BEF "notifications" (BEF-I 1.0.4) | **Have** - own channel `BLUETOOTH_GNSS_ALARMS` (alarm_shell.java:33) |
| Visual alarm in the app | EOS "audible and visual alarms" (EOS-G) | **Have** - `AlarmRow` lib/alarm_view.dart:57 on the connected, connecting and idle screens |
| Minimum accuracy / maximum correction age gate for recording | SWM "minimum accuracy and maximum age of differential for point recording" (SWM-P what's new); GCMD accuracy and step filters | **Have (WP18)** - Settings > Recording "Record only good positions": accuracy, fix type, correction age (`track_rules.gate_why`; CSV / GPX / GeoJSON / KML only, raw and NMEA files keep everything; an unknown value does not pass) |

### 1.6 Terminal, commands, receiver configuration

| Feature | Which apps have it | Ours |
|---|---|---|
| Live NMEA terminal (view raw data) | GC "NMEA Terminal" (GC-W); EOS "Terminal" page (EOS-L 4.4); LEF data stream panel with GGA/GSA/GSV (LEF-R) | **Have** - `ReceiverDataScreen` lib/rx_data_screen.dart:58 (pause, filter by id, counts), rx_tap.java, rx_frames.java (WP4) |
| Save and share from the terminal | GC (GC-W) | **Have** - Copy / Share / Save, lib/rx_data_screen.dart:207-226, 416 |
| Send commands to the receiver | EOS "Terminal emulator to send configuration commands" (EOS-P) | **Have** - text (CR LF, NMEA checksum) or hex, a file, presets: `rxSend` lib/rx_data_screen.dart:27, 266-268 |
| Decode / analyse binary messages on screen | GC PRO (GC-P, GC-W) | **Have** - frames named and checksum-checked (rx_frames.java); a tapped UBX NAV-PVT / NAV-SAT / MON-VER / ACK or RTCM 3 line (header, MSM counts, 1005/1006) shows its fields (lib/rx_decode.dart, WP15); other messages are named only |
| u-blox: rover rate, base (survey-in or fixed), upload a config file, RAWX+SFRBX over USB, save to flash | GM (GM-D) | **Have (experimental)** - `UbloxCard` lib/ublox_card.dart:80: rate, message switches, save (CFG-CFG), legacy and CFG-VALSET by protocol (lib/ublox_cfg.dart); a file of UBX frames can be sent (lib/rx_data_logic.dart:346). u-center configuration file (WP20, experimental `exp_ublox`, lib/ublox_file.dart): the u-center text format (UBX-13005250 R30 9.4.2: version line, then `NAME - hex` per line) read into checksummed UBX frames, length checked, names checked against class and id, CFG-VALGET answers of a Gen 9 save sent as CFG-VALSET into their layer, every message shown with its bytes, sent one at a time with the card's ACK wait, stopped at the first NAK with its line number. Base (WP17, experimental `exp_ublox_base`, lib/ublox_base.dart): survey-in and fixed position (CFG-TMODE3 legacy, CFG-VALSET Gen 9, confirmation with the bytes), survey-in progress (NAV-SVIN), RTCM 1005/1074/1084/1094/1124/1230 and RXM-RAWX/SFRBX on/off, read-back (CFG-VALGET on Gen 9, CFG-TMODE3 / CFG-RATE / CFG-MSG polls on older). Gen 9 key-name text (u-center's undocumented Advanced Configuration save) is refused with the way to save hex instead; which format GM's upload takes was not checked. Unverified on hardware |
| Septentrio: rover/base, ports | GM (GM-D) | **Have, experimental (WP17)** - lib/septentrio.dart, `SeptentrioScreen` (drawer): rover, NMEA output, RTCM in, base by own position or a typed one, RTCM output, save; each command shown as its exact text before Send, `$R` / `$R?` answers read. Behind `exp_septentrio`. Unverified on a receiver |
| Own-hardware settings: power mode, update rate, GNSS selection, elevation mask, minimum signal, A-GNSS | DRG for DG-PRO1 (DRG-G) | n/a: vendor-locked (their product's settings) |
| Firmware update of the receiver | EOS (EOS-L 4.1), BEF (BEF-P), BEU (BEU-I) | n/a: vendor-locked |
| Tokens / activations / subscriptions on the receiver | BEF Flex Tokens (BEF-P), EOS activations, Atlas (EOS-L 4.1) | n/a: vendor-locked |
| Tilt compensation, smart handle, laser offset, utility locator | EOS (EOS-P), BEF laser offsets (BEF-I 1.1.0) | n/a: vendor hardware |
| Raw phone-GNSS RTK engine | RTKP (RTKP-P) | n/a: a different product (no external receiver) |

### 1.7 Output to other apps and devices

| Feature | Which apps have it | Ours |
|---|---|---|
| Mock location to all apps | all | **Have** - `lm_test_provider` SVC:2964, `fused_mock` SVC:2999 |
| Location extras on the mocked Location (metadata for GIS apps) | EOS: satellites, totalSatInView, pdop, hdop, vdop, diffAge, diffStatus, diffID, 3drms, vrms, hrms, mslHeight, undulation, receiverModel, mockProvider, utcTime, x/y/zOffset, antHeight (EOS-X); the same idea in Trimble Mobile Manager and Geode Connect (GEO) | **Have** - every key; `antHeight` from the antenna height setting (WP14); x/y/zOffset are not sent (decided, WP20): the Eos document lists them as floats with no meaning, unit, frame or sign, and the app has no antenna offset setting (its test offset is a test shift); location_extras.java |
| NMEA over TCP, app as server | GM "TCP Server" (GM-D) | **Have** - nmea_out.java:38-43, 259 (loopback unless allowed, 8 clients), `OutputSettings` lib/output_settings.dart:147. Unverified on a phone |
| NMEA over TCP, app as client | DRG "Output service type: TCP client", Host, TCP port, per-sentence switches GGA/VTG/RMC/GSA/GSV/GLL, retry every 100 ms (DRG-G); GM "TCP Client" (GM-D) | **Have** - TCP client with per-sentence switches (nmea_out.java, nmea_out_rules.java:73-86); retry every 5 s |
| NTRIP server output | GM (GM-D), DRG RW (DRG-P) | **Have, experimental (WP17)** - see the NTRIP server row |
| UDP output | not verified in any of these apps | **Have, experimental (WP17)** - `out_udp_bt.java`: UDP unicast or broadcast (loopback by default) and a Bluetooth SPP server (8 clients), the NMEA output's sentence choice, bounded queues. Behind `exp_out_udp_bt`. Unverified on a phone |
| Bluetooth output to another device/app | DRG: "use direct Bluetooth connection with other apps" (DRG-G; how is not described: unverified) | **Have, experimental (WP17)** - Bluetooth SPP server "Bluetooth GNSS NMEA" (`bt_spp_server.java`, 8 clients, the NMEA output's sentence choice, bounded queues). Behind `exp_out_udp_bt`. Unverified with a second device |
| Direct link to a named GIS app without mock location | GM "SW Maps Link" (GM-D); EOS WebSocket to ArcGIS Field Maps (EOS-P what's new); BEF Field Maps metadata (BEF-P what's new); DRG AgriBus-NAVI (DRG-P) | **Missing** - n/a: private two-vendor integrations without a public protocol; the Location extras and TCP output cover apps that read those |
| Broadcast intent with position JSON for developers | DRG developer notes (service intent, DRG-G); EOS documents extras for programmers (EOS-P) | **Have** - POSITION_UPDATE (SVC:197, 3303 `broadcast_if_sending`) and PARSED_NMEA_UPDATE |
| Multiple apps reading the receiver at once | EOS setting "allow multiple apps to access the Eos receiver's data concurrently" (EOS-L 4.1) | **Have** - mock + broadcasts + NMEA TCP server (up to 8 clients) |
| HTML5 browser page with live GNSS data | EOS "Integrated Browser for HTML5 apps" (EOS-P) | n/a: an embedded browser is a platform for Eos's own web apps, not a bridge function; the TCP output serves other apps |

### 1.8 Mock location options

| Feature | Which apps have it | Ours |
|---|---|---|
| Mock on/off switch separate from the connection | GM "Mock Location" switch (GM-D); LEF "GPS Mock Locations" (LEF-E); EOS "Replace Device Location" (EOS-L 3.3); DRG shows Enabled/Disabled (DRG-G) | **Have** - "Send positions to Android" (`mock_send`, lib/mock_options_logic.dart:6; `MockOptionsSettings` lib/mock_options.dart:55) (WP7) |
| Providers: gps + network + fused, and Play services' mock mode | not verified for any competitor | **Have** - SVC:2964 `lm_test_provider`, SVC:2999 `fused_mock` |
| Accuracy value: from the receiver's estimate | EOS "hrms ... passed on as Accuracy in mock provider" (EOS-X); SWM (SWM-R) | **Have** - GST, then PUBX, then DOP x CEP (`status_readouts.pick`, status_readouts.java:57) |
| Altitude sent: ellipsoidal or orthometric, user's choice | EOS "Altitude Reference": Ellipsoidal / Orthometric (EOS-L 3.4); SWM "Record GNSS Orthometric Height" (SWM-M 19) | **Have** - `mock_alt_ref` ellipsoidal / MSL (lib/mock_options_logic.dart:7; lib/mock_options.dart:140), shown by `AltSentReadout` |
| Geoid model files for orthometric height | EOS downloadable models, e.g. GEOID18 (EOS-L 3.4, EOS-M); SWM GTX files (SWM-M 19); BEF "optional geoid models" (BEF-I 1.0.4) | **Have (WP18)** - import a GTX grid (EGM96 / EGM2008 from PROJ's grids, at most 1 GB), bilinear (`geoid_grid.java`), Altitude sent = "Height from an imported geoid model"; outside the model the receiver's MSL height |
| Antenna / pole height | SWM "Instrument height" (SWM-M 16.1); EOS pole height (EOS-L 4.1), `antHeight` (EOS-X); BEF pole height sync (BEF-P what's new) | **Have** - `mock_antenna_height_m` subtracted after a confirmation, banner while set (lib/mock_options_logic.dart:8; `_AntennaDialog` lib/mock_options.dart:275); sent as the `antHeight` extra (WP14) |
| Position shift / datum shift | EOS "Compute and apply Position Shifts", "Set Datum Shifts", 14-parameter transformations (EOS-P, EOS-W) | **Have (WP18)** - test offsets as before, plus an opt-in datum transformation of the position sent (`datum.java`: Helmert 7-parameter and 14-parameter time-dependent presets ETRF2000 / ETRF2014 / ETRF2020 from EUREF TN1, OSGB36 (OS 7-parameter approximation), custom parameters), confirmation and banner; screen and recordings stay WGS84. No NAD83 preset (custom parameters cover it) |
| Time: GNSS time or system time, time offset | not verified elsewhere | **Have** - phone-clock switch (`mock_timestamp_use_system_time`, lib/mock_options_logic.dart:11) and the time offset field |
| Low-speed filters: stationary noise filter, course low-pass | DRG "Stationary noise filter", "COG low pass filter" 1-5 (DRG-G) | **Have** - stationary hold below 1/2/3/5 km/h (`mock_opts.hold_step`); course smoothing levels 1-5, off by default (`mock_opts.course_step`, WP14) |
| Bearing from the phone compass when stationary | DRG (DRG-G) | **Have** - `mock_compass_bearing` (mock_opts.java:18, 214; compass_shell.java). Unverified on a phone |
| Setup help for mock location | BEF "A new checklist ... walks users through enabling mock location" (BEF-N); EOS first-run message opens settings (EOS-L 3.3) | **Have, more** - checklist with per-row actions (lib/connect_screen_idle.dart), guide per phone maker (lib/mock_guide.dart, lib/oem_guides.dart) |
| "Does my map app follow?" check | not verified elsewhere | **Have** - lib/connect_screen_connected.dart:432 |
| Battery-optimisation exemption guidance | named as a needed step for LEF and GM by a third-party guide (LEF-R, GM-R) | **Have** - checklist row and button (lib/connect_screen_idle.dart:246; `battery_optimization_ignored` lib/connect.dart:834-838) |

### 1.9 Map

| Feature | Which apps have it | Ours |
|---|---|---|
| Map with the receiver's position | EOS "Map View" (EOS-L 4.2.4), DRG (DRG-G), SWM, GCMD | **Have** - OSM or another base map (`baseTiles` lib/map_base.dart, WP19), `MapScreen` lib/map_screen.dart |
| Accuracy circle | not verified elsewhere | **Have** - lib/map_screen.dart:70 |
| Track trace on the map | DRG, 1800 points (DRG-G); GCMD | **Have** - session track up to `trackMax` 3600 points, lib/map_screen.dart:210-220, lib/session_plot.dart:13 (WP11); tracks of recorded / opened files as map layers (WP12, up to 10 layers, 20000 points each) |
| Satellite imagery | DRG "Picture" switch (Google) (DRG-G); EOS Google Maps (EOS-G) | **Have** (WP19) - USGS The National Map imagery (public domain, United States only, zoom 16) or a tile address the person enters with its credit; Esri / Google / EOX not offered (terms: key, licence or non-commercial). lib/map_base_logic.dart, lib/map_base.dart; ux_parity/remaining_gaps.md has the terms |
| Offline maps | BEU Mapbox offline (BEU-H); SWM mbtiles | **Have** (WP19) - MBTiles / PMTiles raster files the person brings (lib/map_files.dart readers, `MapFileTileProvider` lib/map_base.dart, read in place through the picked file's descriptor). No download of areas. Unverified on a phone |
| Compass on the map, north-up toggle | DRG (DRG-G) | **Have** - layers sheet "Turn with the phone's compass" (default off, lib/compass_map.dart), North up turns it off (WP15). Unverified on a phone |
| Positions by system | not verified elsewhere | **Have** - lib/map_screen.dart:176-181 |
| Scale bar, zoom, follow | common | **Have** - lib/map_screen.dart:539, 595 |

### 1.10 App shell: look, language, access, price

| Feature | Which apps have it | Ours |
|---|---|---|
| Dark and light themes | SWM "Dark mode" (SWM-C); RTKP light/dark (RTKP-P); BEU day/night (BEU-H) | **Have** - lib/app_theme.dart; `app_theme` lib/settings_screen.dart:191 |
| Font choice | not seen elsewhere | **Have** - `app_font` lib/settings_screen.dart:200 |
| Keep display on (setting) | SWM "Setting to keep display on" (SWM-P what's new) | **Have** - `keep_screen_on` lib/lang_settings.dart:13 (WP10) |
| App language choice / localisation | RTKP "choose app language" (RTKP-P); DRG has Japanese and English guides (DRG-G); GC site in German (GC-W) | **Have** - English and Japanese, `app_lang` auto/en/ja (lib/lang_settings.dart:12, 41; lib/l10n.dart, lib/l10n_ja.dart; Java ui_text_ja.java). Japanese not yet checked by a native reader; no other language |
| Landscape, large fonts | RTKP (RTKP-P) | **Have** - wide layout at 900 px (lib/home.dart), 640x360 with text 1.3-1.5 tested (CLAUDE.md UX / R rounds) |
| Screen reader support | GCMD "Better TalkBack support" (GCMD-P) | **Partial** - TalkBack labels for status block, bars, sky plot, checklist (lib/a11y_text.dart; WP10); never run with TalkBack on a phone |
| Home-screen widget / quick-settings tile | not verified in any app (BEF "widgets" are in-app, BEF-I 1.3.4) | **Have** (WP19) - Quick Settings tile `quick_tile.java` and widget `status_widget.java` (state and fix type, redrawn once per change), rules in `surface_rules.java`. Unverified on a phone |
| In-app help, link to guide | DRG help button (DRG-P); GC video tutorials (GC-W) | **Have** - lib/help_screen.dart; lib/mock_guide.dart |
| Settings pushed by MDM / loaded from a URL | EOS MDM (EOS-M); BEF "URL-based method for loading app and GNSS receiver settings" (BEF-N) | **Have** - settings file export / import (lib/settings_file.dart, lib/settings_transfer.dart; private settings only when ticked) and Android managed configurations for the same keys (res/xml/app_restrictions.xml, applied at start) (WP19); "Load from a link" (WP20, lib/settings_link.dart): https only (also after each of at most 3 redirects), 1 MB, 20 s, the same whole-or-nothing check and a confirmation naming what changes (private values not shown), the link never logged. NTRIP profiles also by `ntrip://` link / QR |
| Usage statistics / crash reporting to the developer | RTKP Crashlytics, usage-statistics switch (RTKP-P) | none by design - nothing is uploaded unless the person taps Report |
| Price | GC: ads + IAP, PRO for BLE/TCP/binary (GC-P); LEF: IAP "subscription for the premium features" (LEF-P; which features: unverified); GM: IAP flag on Play, docs call it free with a paid PointPerfect subscription (GM-P, GM-R); RTKP: one-time PRO (RTKP-P); DRG, EOS, BEF, SWM, GCMD: no ads/IAP flag | **Have, better** - free, no ads, no purchases, GPL v2 source |
| Works with any receiver | EOS: Arrow/Skadi only (EOS-P); BEF: Flex only (BEF-P); DRG: tested with its own only (DRG-P) | **Have** - any NMEA receiver |

### 1.11 origin/master

Nothing on `origin/master` is missing here. master had the same settings (its "Disable NTRIP" became "Use RTK
corrections"), the same detail rows, and a "Messages" tab that showed the same trace file. One row was dropped
on the way: Qstarz "Device Time" (`QSTARZ_timestamp`, master lib/connect_screen_connected.dart:253); the Qstarz
keys were renamed and the time row is not in the current list (lib/connect_screen_connected.dart:399-415).
**Refresh (11c00e2): back** - "Device time" row, lib/connect_screen_connected.dart:484.
The `check_settings_location` pref of master is gone from settings on purpose (it was commented out there too).

---

## 2. Missing / Partial, as work packages

> **Refresh note (11c00e2):** this section is the plan as the survey wrote it, kept for its reasoning and
> constraints. WP1-WP11 have since been built (CLAUDE.md has a bullet per package); what they left open, and the
> rows that were never planned, are in `remaining_gaps.md`. The "WP12. Small items" below is the survey's list and
> is NOT the WP12 now being built (live GPX / GeoJSON / KML / NMEA recording and map layers of files); of its
> items, the `.txt.gz` log share, the GGA switch and interval, the fix type in the notification, the stream
> format/systems and the Qstarz device time are all done; only the compass-oriented sky plot is open.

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
7. Geoid model files and datum transformations: built in WP18 (GTX import, Helmert 7/14-parameter, opt-in
   with a banner).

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
Not applicable: satellite imagery and offline tiles (tile-source terms; the person's map app has them). WP19 later
built both within those terms: USGS public-domain imagery or the person's own tile address, and files the person brings.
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

---

## 5. Unverified candidates

Added at the refresh. Features these apps may have that are not rows above, because none of the sources listed in
this file was re-read to confirm them (the refresh read no external page). Do not plan on any of them until a
listed source, or a new one read for the purpose, shows the feature; then move it into section 1 with its key.

| Candidate | App | Why it is only a candidate |
|---|---|---|
| Forwarding the corrections stream to TCP clients (an RTCM output beside the NMEA output) | GM | Recalled from general knowledge of GNSS Master's output options; GM-D was read for NMEA TCP server/client and NTRIP server only, and this was not seen there |
| Accuracy-over-time chart in a status app (not only in a surveying mode) | RTKP | RTKP-P names an E/N/U chart for PRO; whether it is accuracy over time or position over time is not stated in the listing |
| Receiver-side data logging controlled from the app (log stored on the receiver, downloaded later) | BEF, BEU | Bad Elf receivers are known to log on the device; BEF-I / BEU-H were read for app features and do not confirm an app-side control in the versions read |
