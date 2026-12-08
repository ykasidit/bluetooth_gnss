
import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/connect.dart';
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:pref/pref.dart';
import 'package:share_plus/share_plus.dart';

import 'channels.dart';
import 'coord_format.dart';
import 'gnss_view.dart';
import 'corrections_view.dart';
import 'ntrip_profiles.dart' show profileLabel, profileReady, typeTcp;
import 'instrument.dart';
import 'map_screen.dart';
import 'banners.dart';
import 'mock_options.dart';
import 'status_logic.dart';
import 'status_view.dart';
import 'connection_reach.dart';
import 'recording_view.dart';
import 'ublox_card.dart';
import 'alarm_view.dart' show AlarmRow;
import 'ui_logic.dart';
import 'utils_ui.dart';

class ConnectScreenConnected extends StatelessWidget {
  const ConnectScreenConnected({super.key});

  @override
  Widget build(BuildContext context) {
    return SingleChildScrollView(
        child: Padding(
      padding: const EdgeInsets.fromLTRB(8, 4, 8, 8),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: connectedRows(context),
      ),
    ));
  }
}

Color _sendColor(BuildContext context, SendState s) {
  switch (s) {
    case SendState.sending:
      return statusColors(context).ok;
    case SendState.stale:
    case SendState.noFix:
    case SendState.notSent:
    case SendState.noRmc:
      return statusColors(context).warn;
    case SendState.waiting:
      return Theme.of(context).colorScheme.outline;
    case SendState.demoLocal:
    case SendState.off:
      return Theme.of(context).colorScheme.tertiary;
  }
}

IconData _sendIcon(SendState s) {
  switch (s) {
    case SendState.sending:
      return Icons.check_circle;
    case SendState.waiting:
      return Icons.hourglass_top;
    case SendState.demoLocal:
      return Icons.play_circle_outline;
    case SendState.off:
      return Icons.location_disabled;
    default:
      return Icons.warning_amber_rounded;
  }
}

class SendStatusBlock extends StatelessWidget {
  const SendStatusBlock({super.key});
  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context).textTheme;
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: ValueListenableBuilder<(SendState, double)>(
          valueListenable: sendStateNotifier,
          builder: (context, v, _) {
            final (s, age) = v;
            final c = _sendColor(context, s);
            return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
              const DemoBanner(),
              Row(children: [
                Icon(_sendIcon(s), color: c, size: 44),
                const SizedBox(width: 12),
                Expanded(child: Text(sendStateTitle(s), style: t.headlineSmall?.copyWith(color: c))),
              ]),
              const SizedBox(height: 6),
              const FixRateLine(),
              const SizedBox(height: 6),
              Text(sendStateDetail(s, age, source: sourceOf(PrefService.of(context).get('source'))), style: t.bodyLarge),
              const HeldLine(), // a held (frozen) position is never just "sent" (WP7)
              const CorrectionsStatusLine(),
              const SizedBox(height: 6),
              ValueListenableBuilder<String>(
                valueListenable: sessionReceiverName,
                builder: (context, name, _) => Text(name.isEmpty ? "Connected" : "Connected to $name", style: t.bodyMedium),
              ),
              const SizedBox(height: 10),
              Align(
                alignment: Alignment.centerLeft,
                child: OutlinedButton.icon(
                  icon: const Icon(Icons.link_off),
                  label: const Text("Disconnect"),
                  style: OutlinedButton.styleFrom(minimumSize: const Size(160, 48)),
                  onPressed: () => disconnect(),
                ),
              ),
            ]);
          },
        ),
      ),
    );
  }
}

/// Listens to the given params (and the send state) and rebuilds [b] with them.
Widget liveParams(List<String> keys, Widget Function(BuildContext, Map<String, dynamic>, bool live) b) {
  for (final k in keys) {
    paramMapSubscribe(k);
  }
  // the notifiers listened to, held here: connect() clears paramMap while this builder lives
  final ns = {for (final k in keys) k: paramMap[k]!};
  return ListenableBuilder(
    listenable: Listenable.merge([sendStateNotifier, ...ns.values]),
    builder: (context, _) {
      final live = const {SendState.sending, SendState.demoLocal, SendState.off}.contains(sendStateNotifier.value.$1);
      return b(context, {for (final e in ns.entries) e.key: e.value.value}, live);
    },
  );
}

/// Section keys: the drawer scrolls the main screen to them.
final Map<String, GlobalKey> sectionKeys = {
  for (final k in const ["status", "position", "signals", "sky", "map", "corrections"]) k: GlobalKey(debugLabel: k),
};

/// The phone's own region: the MaterialApp has no supportedLocales, so its locale is always en_US.
String? deviceCountry() => WidgetsBinding.instance.platformDispatcher.locale.countryCode;

class GlanceGrid extends StatelessWidget {
  const GlanceGrid({super.key});
  @override
  Widget build(BuildContext context) {
    final unit = speedUnitOf(PrefService.of(context).get('speed_unit') as String?, deviceCountry());
    final (speedV, speedU) = splitUnit(unit);
    final lu = lenUnitOf(PrefService.of(context).get('len_unit'));
    return liveParams(["ANY_fix_quality", "fix_quality", "mock_location_set_accuracy", "n_sats", "speed_kmh", "ANY_alt", "hdop"], (context, v, live) {
      final sp = v["speed_kmh"];
      final (acc, accU) = lenText(v["mock_location_set_accuracy"], lu, 1);
      final (alt, altU) = lenText(v["ANY_alt"], lu, 1);
      return ReadoutGrid(children: [
        BigReadout("Fix", fixQualityText(fixQualityOf(v)), dim: !live),
        BigReadout("Accuracy", acc, unit: accU, dim: !live),
        BigReadout("Satellites used", v["n_sats"] is int ? "${v["n_sats"]}" : fixed(v["n_sats"], 0), dim: !live),
        BigReadout("Speed", sp is num && sp.isFinite ? (sp * speedV).toStringAsFixed(1) : "-", unit: speedU, dim: !live),
        BigReadout("Altitude (sea level)", alt, unit: altU, dim: !live),
        BigReadout("HDOP", fixed(v["hdop"], 2), dim: !live),
      ]);
    });
  }
}

/// km/h factor and unit label for the speed readouts.
(double, String) splitUnit(SpeedUnit u) => switch (u) {
      SpeedUnit.kmh => (1.0, "km/h"),
      SpeedUnit.mph => (1 / 1.609344, "mph"),
      SpeedUnit.knots => (1 / 1.852, "kn"),
    };

class PositionSection extends StatelessWidget {
  const PositionSection({super.key});
  @override
  Widget build(BuildContext context) {
    final unit = speedUnitOf(PrefService.of(context).get('speed_unit') as String?, deviceCountry());
    final (speedV, speedU) = splitUnit(unit);
    final pf = PrefService.of(context);
    final cf = coordFormatOf(pf.get('coord_format'));
    final lu = lenUnitOf(pf.get('len_unit'));
    final tr = timeRefOf(pf.get('time_ref'));
    // in the chosen format; Share adds a map link, which takes decimal degrees
    String posNow() => positionText(paramMap['lat']?.value, paramMap['lon']?.value, cf);
    return SectionCard(
      key: sectionKeys["position"],
      title: "Position",
      trailing: Row(mainAxisSize: MainAxisSize.min, children: [
        IconButton(
          tooltip: "Share position",
          icon: const Icon(Icons.share, size: 20),
          onPressed: () async {
            final lcsv = getLatLonCsv();
            if (lcsv.isEmpty) {
              snackbar(context, "No position yet");
              return;
            }
            final link = 'https://www.google.com/maps/search/?api=1&query=$lcsv';
            await Share.share(cf == CoordFormat.dd ? link : "${posNow()}\n$link");
          },
        ),
        IconButton(
          tooltip: "Copy position",
          icon: const Icon(Icons.content_copy, size: 20),
          onPressed: () async {
            final lcsv = posNow();
            if (lcsv.isEmpty) {
              snackbar(context, "No position yet");
              return;
            }
            await Clipboard.setData(ClipboardData(text: lcsv));
            if (context.mounted) {
              snackbar(context, 'Copied: $lcsv');
            }
          },
        ),
      ]),
      child: liveParams([
        "lat", "lon", "ANY_alt", "ANY_ellipsoidal_height", "ANY_geoidal_height", "speed_kmh", "speed_m_s",
        "mock_location_gnss_bearing", "ANY_rmc_ts", "hdop", "vdop", "ANY_pdop", "n_sats",
      ], (context, v, live) {
        final (la, ns) = latFmt(v["lat"], cf);
        final (lo, ew) = lonFmt(v["lon"], cf);
        final utm = utmOf(v["lat"], v["lon"]);
        (String, String) len(String k) => lenText(v[k], lu, 2);
        final sp = v["speed_kmh"];
        final hd = headingOf(v["mock_location_gnss_bearing"], v["speed_m_s"]);
        return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
          // nothing known yet (no latitude in this session): no "Last known" over a column of "-"
          if (!live && la != "-") Padding(padding: const EdgeInsets.only(bottom: 4), child: Text("Last known", style: instrumentText(context).label)),
          Readout("Latitude", la, unit: ns, dim: !live),
          Readout("Longitude", lo, unit: ew, dim: !live),
          Readout("UTM zone", utm?.zoneText ?? "-", dim: !live),
          Readout("UTM easting", utm == null ? "-" : utm.easting.toStringAsFixed(2), unit: "m", dim: !live),
          Readout("UTM northing", utm == null ? "-" : utm.northing.toStringAsFixed(2), unit: "m", dim: !live),
          Readout("Altitude (MSL)", len("ANY_alt").$1, unit: len("ANY_alt").$2, dim: !live),
          Readout("Ellipsoidal height", len("ANY_ellipsoidal_height").$1, unit: len("ANY_ellipsoidal_height").$2, dim: !live),
          Readout("Geoid separation", len("ANY_geoidal_height").$1, unit: len("ANY_geoidal_height").$2, dim: !live),
          Readout("Speed", sp is num && sp.isFinite ? (sp * speedV).toStringAsFixed(2) : "-", unit: speedU, dim: !live),
          Readout("Course", hd == null ? "-" : hd.toStringAsFixed(1), unit: "deg", dim: !live),
          Readout(timeLabel(tr), timeOfDayText(v["ANY_rmc_ts"], tr), dim: !live),
          Readout(dateLabel(tr), dateText(v["ANY_rmc_ts"], tr), dim: !live),
          Readout("PDOP", fixed(v["ANY_pdop"], 2), dim: !live),
          Readout("HDOP", fixed(v["hdop"], 2), dim: !live),
          Readout("VDOP", fixed(v["vdop"], 2), dim: !live),
          const AccuracyRows(),
        ]);
      }),
    );
  }
}

/// An old satellite list: dimmed under a "Last known" line, as Position does.
Widget _staleWrap(BuildContext context, bool stale, Widget child) {
  if (!stale) {
    return child;
  }
  return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
    Padding(
      padding: const EdgeInsets.only(bottom: 4),
      child: Text("Last known: no satellite data for over $satsStaleSecs s", style: instrumentText(context).label),
    ),
    Opacity(opacity: 0.45, child: child),
  ]);
}

class SignalsSection extends StatelessWidget {
  const SignalsSection({super.key});
  @override
  Widget build(BuildContext context) {
    return SectionCard(
      key: sectionKeys["signals"],
      title: "Signal levels",
      trailing: Padding(
        padding: const EdgeInsets.only(right: 8),
        child: Text("C/N0, dB-Hz", style: instrumentText(context).unit),
      ),
      child: ListenableBuilder(
        listenable: Listenable.merge([satsInView, satsStale]),
        builder: (context, _) {
          final sats = satsInView.value;
          if (sats.isEmpty) {
            return Text(
                "Waiting for satellite data. The receiver must send GSV sentences; some send them only once it has a fix.",
                style: instrumentText(context).label);
          }
          return _staleWrap(context, satsStale.value, Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
            SatSummaryRow(sats),
            const SizedBox(height: 8),
            SignalBars(sats),
            Text("Under each bar: satellite number, then C/N0. Filled: used in the fix. Outline: tracked, not used.",
                style: instrumentText(context).unit),
            ExpansionTile(
              title: Text("Satellite table", style: instrumentText(context).label),
              tilePadding: EdgeInsets.zero,
              childrenPadding: const EdgeInsets.only(bottom: 8),
              children: [SatTable(sats)],
            ),
          ]));
        },
      ),
    );
  }
}

class SkySection extends StatelessWidget {
  const SkySection({super.key});
  @override
  Widget build(BuildContext context) {
    return SectionCard(
      key: sectionKeys["sky"],
      title: "Sky view",
      child: ListenableBuilder(
        listenable: Listenable.merge([satsInView, satsStale]),
        builder: (context, _) {
          final sats = satsInView.value;
          if (sats.every((s) => skyXY(s) == null)) {
            return Text("No satellite positions yet (elevation and azimuth come from GSV).", style: instrumentText(context).label);
          }
          return _staleWrap(context, satsStale.value, SkyPlot(sats));
        },
      ),
    );
  }
}

class CorrectionsSection extends StatelessWidget {
  const CorrectionsSection({super.key});
  @override
  Widget build(BuildContext context) {
    final p = PrefService.of(context);
    String g(String k) => (p.get(k) ?? "").toString();
    return SectionCard(
      key: sectionKeys["corrections"],
      title: "Corrections (NTRIP)",
      child: ListenableBuilder(
        listenable: Listenable.merge([isNtripConnected, ntripPacketsCount]),
        builder: (context, _) {
          final prof = activeProfile(p);
          final tcp = prof.type == typeTcp;
          final configured = profileReady(prof);
          final enabled = !(p.get('disable_ntrip') as bool? ?? false);
          return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
            Readout("State", ntripLine(configured: configured, enabled: enabled, connected: isNtripConnected.value, packets: ntripPacketsCount.value)),
            Readout("Profile", profileLabel(prof)),
            Readout(tcp ? "Source (TCP)" : "Caster", g('ntrip_host').isEmpty ? "-" : "${g('ntrip_host')}:${g('ntrip_port')}${prof.tls ? " (TLS)" : ""}"),
            if (!tcp) Readout("Stream", g('ntrip_mountpoint').isEmpty ? "None" : g('ntrip_mountpoint')),
            Readout("Correction packets received", "${ntripPacketsCount.value}"),
            const CorrectionsDetails(),
          ]);
        },
      ),
    );
  }
}

List<Widget> connectedRows(BuildContext context) {
  final t = Theme.of(context).textTheme;
  return <Widget>[
    const AlarmRow(),
    const OffsetBanner(),
    const MockOptionsBanner(),
    KeyedSubtree(key: sectionKeys["status"], child: const SendStatusBlock()),
    const SectionCard(title: "At a glance", child: GlanceGrid()),
    const RecordingCard(),
    const PositionSection(),
    const SignalsSection(),
    const SkySection(),
    KeyedSubtree(key: sectionKeys["map"], child: const MapPreviewSection()),
    const AutoConnectOffer(),
    const CorrectionsSection(),
    const UbloxCard(),
    Card(
      child: ExpansionTile(
        title: const Text('Receiver details'),
        childrenPadding: const EdgeInsets.symmetric(horizontal: 12, vertical: 4),
        children: getDevSepcificRows(context),
      ),
    ),
    Card(
      child: ExpansionTile(
        title: const Text('Sent to Android (advanced)'),
        childrenPadding: const EdgeInsets.symmetric(horizontal: 12, vertical: 4),
        children: <Widget>[
          reactiveText(mockLocationSetStatus, style: instrumentText(context).value),
          const SizedBox(height: 6),
          ...getStatRows(context),
        ],
      ),
    ),
    Card(
      child: ExpansionTile(
        title: const Text('Check that your map app follows'),
        childrenPadding: const EdgeInsets.fromLTRB(16, 0, 16, 12),
        children: [
          Text(
            "Open your map app. Leave this phone or tablet where it is and walk away with the receiver: "
            "the position in the map app must move with you. If it stays, that app is not using the mock location.",
            style: t.bodyMedium,
          ),
        ],
      ),
    ),
    const SizedBox(height: 24),
  ];
}

/// After the first good session: offer automatic connection once.
class AutoConnectOffer extends StatelessWidget {
  const AutoConnectOffer({super.key});
  @override
  Widget build(BuildContext context) {
    return ValueListenableBuilder<(SendState, double)>(
      valueListenable: sendStateNotifier,
      builder: (context, st, _) {
        final p = PrefService.of(context);
        if (st.$1 != SendState.sending || (p.get('auto_offer_done') as bool? ?? false)) {
          return const SizedBox.shrink();
        }
        final t = Theme.of(context).textTheme;
        return Card(
          child: Padding(
            padding: const EdgeInsets.all(12),
            child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
              Text("It works. Connect automatically next time?", style: t.titleMedium),
              const PrefSwitch(title: Text("Reconnect if the link drops"), pref: 'reconnect'),
              const PrefSwitch(
                  title: Text("Connect when the device starts"),
                  subtitle: Text("On Android 14 and later Android may refuse this after a restart; a notification then offers Tap to connect."),
                  pref: 'autostart'),
              Align(
                alignment: Alignment.centerRight,
                child: TextButton(onPressed: () => p.set('auto_offer_done', true), child: const Text("Done")),
              ),
            ]),
          ),
        );
      },
    );
  }
}

List<Widget> getDevSepcificRows(BuildContext context) {
  if (isQstarz.value) {
    List<List<String>> m = [
      // the keys of the Rust Qstarz packet as the service sends them (no prefix since Oct 2025)
      ["Device time", "time"],
      ["Fix status", "fix_status_matched"],
      ['Float speed (km/h)', "float_speed_kmh"],
      ['Float height (m)', "float_height_m"],
      ["Heading (degrees)", "heading_degrees"],
      ['G-sensor X', "g_sensor_x"],
      ['G-sensor Y', "g_sensor_y"],
      ['G-sensor Z', "g_sensor_z"],
      ["Max SNR", "max_snr"],
      ["HDOP", "hdop"],
      ["VDOP", "vdop"],
      ['N Satellites in view', "satellite_count_view"],
      ['N Satellites used', "satellite_count_used"],
      ['Fix quality', "fix_quality_matched"],
      ['Battery (%)', "battery_percent"],
    ];
    return paramRowList(context, m);
  } else {
    List<List<String>> m = [
      ["Time from GNSS", "ANY_rmc_ts"],
      ["Fix status", "ANY_status"],
      ['Fix quality', "ANY_fix_quality"],
      ["GNSS bearing (deg)", "mock_location_gnss_bearing"],
      //["Sensor bearing (deg)", "mock_location_sensor_bearing"],
      ['Speed (km/h)', "speed_kmh"],
      ['Speed (mph)', "speed_mph"],
      ['Speed (m/s)', "speed_m_s"],
      ["Orthometric (MSL) Height", "ANY_alt"],
      ["Geoidal Height", "ANY_geoidal_height"],
      ["Ellipsoidal Height", "ANY_ellipsoidal_height"],
      ['HDOP', "hdop"],
      ['VDOP', "vdop"],
      ["Satellites used", "n_sats"],
      ["Galileo", "GA_n_sats_used"],
      ['GPS', "GP_n_sats_used"],
      ['GLONASS', "GL_n_sats_used"],
      ['BeiDou', "GB_n_sats_used"],
      ['QZSS', "GQ_n_sats_used"],
      ['u-blox fix type', "UBX_POSITION_navStat"],
      ['Horizontal accuracy (m)', "UBX_POSITION_hAcc"],
      ["Vertical accuracy (m)", "UBX_POSITION_vAcc"],
      ["GST RMS (m)", "gst_rms"],
      ["GST latitude sigma (m)", "gst_lat_sd"],
      ["GST longitude sigma (m)", "gst_lon_sd"],
      ["GST altitude sigma (m)", "gst_alt_sd"],
      ["Correction age (s)", "diff_age_s"],
      ["Reference station", "diff_station"],
      ["Update rate (Hz)", "rx_rate_hz"],
      ["Data rate (B/s)", "rx_bytes_per_s"],
    ];
    return [
      const ReceiverInfoRows(),
      ...paramRowList(context, m),
      liveParams(["rx_pkts", "rx_bad"], (context, v, _) => Readout("Packets", packetsText(v["rx_pkts"], v["rx_bad"]))),
    ];
  }
}

List<Widget> getStatRows(BuildContext context) {
  List<List<String>> m = [
    ["System Time at Mock", "mock_location_system_ts"],
    ["GNSS Time at Mock", "mock_location_gnss_ts"],
    ["Mock use System Time", "mock_location_timestamp_use_system_time"],
    ["Receiver time", "mock_location_base_ts"],
    ["Receiver lat (deg)", "mock_location_base_lat"],
    ["Receiver lon (deg)", "mock_location_base_lon"],
    ["Receiver alt (m)", "mock_location_base_alt"],
    ["Time Offset (secs)", "mock_timestamp_offset_secs"],
    ["Lat offset (m)", "mock_lat_offset_meters"],
    ["Lon offset (m)", "mock_lon_offset_meters"],
    ["Alt offset (m)", "mock_alt_offset_meters"],
    ["Sent: time", "mock_location_set_ts"],
    ["Sent: lat (deg)", "mock_location_set_lat"],
    ["Sent: lon (deg)", "mock_location_set_lon"],
    ["Sent: accuracy (m)", "mock_location_set_accuracy"],
    ["Sent: vertical accuracy (m)", "mock_location_set_vaccuracy"],
    ["Sent: alt (m)", "mock_location_set_alt"],
    ["Sent: bearing (deg)", "mock_location_set_bearing"],
    ["Mock altitude type", "alt_type"],
    ...mockStatRows, // WP7: which altitude, antenna height, held, bearing source
    ["GGA count", "ALL_GGA_count"], // summed over talkers in channels.dart
    ["RMC count", "ALL_RMC_count"],
    ["Log folder", "logfile_folder"],
    ["Trace log", "logfile_trace"],
    ["Trace log size", "logfile_trace_n_bytes"],
    ["Rx log", "logfile_rx"],
    ["Rx log size", "logfile_rx_n_bytes"],
    ["Location log", "logfile_location"],
    ["Location log size", "logfile_location_n_bytes"],
  ];
  List<Widget> ret = paramRowList(context, m);
  return [const AltSentReadout(), const BearingSrcReadout(), ...ret];
}
