
import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/connect.dart';
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:pref/pref.dart';
import 'package:share_plus/share_plus.dart';

import 'channels.dart';
import 'const.dart';
import 'banners.dart';
import 'ui_logic.dart';
import 'utils_ui.dart';

class ConnectScreenConnected extends StatelessWidget {
  const ConnectScreenConnected({super.key});

  @override
  Widget build(BuildContext context) {
    return SingleChildScrollView(
        child: Padding(
      padding: const EdgeInsets.all(8.0),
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
  }
}

IconData _sendIcon(SendState s) {
  switch (s) {
    case SendState.sending:
      return Icons.check_circle;
    case SendState.waiting:
      return Icons.hourglass_top;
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
              Row(children: [
                Icon(_sendIcon(s), color: c, size: 44),
                const SizedBox(width: 12),
                Expanded(child: Text(sendStateTitle(s), style: t.headlineSmall?.copyWith(color: c))),
              ]),
              const SizedBox(height: 6),
              Text(sendStateDetail(s, age), style: t.bodyLarge),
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

/// One value of the at-a-glance grid; grey while nothing is being sent.
Widget glanceTile(BuildContext context, String title, String param, String Function(Object?) fmt) {
  paramMapSubscribe(param);
  final t = Theme.of(context).textTheme;
  return ValueListenableBuilder<(SendState, double)>(
    valueListenable: sendStateNotifier,
    builder: (context, st, _) => ValueListenableBuilder<dynamic>(
      valueListenable: paramMap[param]!,
      builder: (context, v, _) {
        final live = st.$1 == SendState.sending;
        return Container(
          padding: const EdgeInsets.all(8),
          child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
            Text(title, style: t.labelLarge),
            Text(fmt(v), style: t.titleLarge?.copyWith(color: live ? null : Theme.of(context).disabledColor)),
          ]),
        );
      },
    ),
  );
}

class GlanceGrid extends StatelessWidget {
  const GlanceGrid({super.key});
  @override
  Widget build(BuildContext context) {
    final unit = speedUnitOf(PrefService.of(context).get('speed_unit') as String?,
        Localizations.maybeLocaleOf(context)?.countryCode ?? WidgetsBinding.instance.platformDispatcher.locale.countryCode);
    final tiles = <Widget>[
      glanceTile(context, "Fix", "ANY_fix_quality", fixQualityText),
      glanceTile(context, "Accuracy", "mock_location_set_accuracy", (v) => numText(v, 1, "m")),
      glanceTile(context, "Satellites", "n_sats", (v) => v is int ? "$v" : numText(v, 0, "")),
      glanceTile(context, "Speed", "speed_kmh", (v) => speedText(v, unit)),
      glanceTile(context, "Altitude (sea level)", "ANY_alt", (v) => numText(v, 1, "m")),
      ListenableBuilder(
        listenable: Listenable.merge([isNtripConnected, ntripPacketsCount]),
        builder: (context, _) {
          final p = PrefService.of(context);
          String g(String k) => (p.get(k) ?? "").toString();
          final configured = g('ntrip_host').isNotEmpty && g('ntrip_port').isNotEmpty && g('ntrip_mountpoint').isNotEmpty;
          final enabled = !(p.get('disable_ntrip') as bool? ?? false);
          return Container(
            padding: const EdgeInsets.all(8),
            child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
              Text("Corrections", style: Theme.of(context).textTheme.labelLarge),
              Text(ntripLine(configured: configured, enabled: enabled, connected: isNtripConnected.value, packets: ntripPacketsCount.value),
                  style: Theme.of(context).textTheme.bodyLarge),
            ]),
          );
        },
      ),
    ];
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(8),
        child: LayoutBuilder(builder: (context, c) {
          final cols = c.maxWidth > 560 ? 3 : 2;
          final w = (c.maxWidth - 1) / cols;
          return Wrap(children: [for (final x in tiles) SizedBox(width: w, child: x)]);
        }),
      ),
    );
  }
}

List<Widget> connectedRows(BuildContext context) {
  final t = Theme.of(context).textTheme;
  return <Widget>[
    const OffsetBanner(),
    const SendStatusBlock(),
    const GlanceGrid(),
    Card(
      child: Container(
        padding: const EdgeInsets.all(10.0),
        child: ValueListenableBuilder<(SendState, double)>(
          valueListenable: sendStateNotifier,
          builder: (context, st, _) {
            final live = st.$1 == SendState.sending;
            final style = t.headlineSmall?.copyWith(color: live ? null : Theme.of(context).disabledColor);
            return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: <Widget>[
              Text(live ? 'Position' : 'Position (last known)', style: t.titleMedium),
              paramRow(context, 'lat', title: "Latitude", double_fraction_digits: POS_FRACTION_DIGITS, style: style),
              paramRow(context, 'lon', title: "Longitude", double_fraction_digits: POS_FRACTION_DIGITS, style: style),
              Row(
                mainAxisAlignment: MainAxisAlignment.end,
                children: <Widget>[
                  IconButton.filledTonal(
                    tooltip: "Share position",
                    onPressed: () async {
                      var lcsv = getLatLonCsv();
                      if (lcsv.isEmpty) {
                        snackbar(context, "No position yet");
                        return;
                      }
                      await Share.share('https://www.google.com/maps/search/?api=1&query=$lcsv');
                    },
                    icon: const Icon(Icons.share),
                  ),
                  IconButton.filledTonal(
                    tooltip: "Copy position",
                    onPressed: () async {
                      var lcsv = getLatLonCsv();
                      if (lcsv.isEmpty) {
                        snackbar(context, "No position yet");
                        return;
                      }
                      await Clipboard.setData(ClipboardData(text: lcsv));
                      if (context.mounted) {
                        snackbar(context, 'Copied: $lcsv');
                      }
                    },
                    icon: const Icon(Icons.content_copy),
                  ),
                ],
              ),
            ]);
          },
        ),
      ),
    ),
    const AutoConnectOffer(),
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
          reactiveText(mockLocationSetStatus, style: t.bodyMedium),
          const SizedBox(height: 6),
          ...getStatRows(context),
        ],
      ),
    ),
    Card(child: ntripDetails(context)),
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
                  subtitle: Text("On Android 14 and later you may need to open the app once after a restart."),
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

Widget ntripDetails(BuildContext context) {
  final t = Theme.of(context).textTheme;
  final p = PrefService.of(context);
  String g(String k) => (p.get(k) ?? "").toString();
  Widget row(String a, Widget b) => Padding(
      padding: const EdgeInsets.symmetric(vertical: 4),
      child: Row(mainAxisAlignment: MainAxisAlignment.spaceBetween, children: [Text(a, style: t.bodyMedium), b]));
  return ExpansionTile(
    title: ValueListenableBuilder<bool>(
      valueListenable: isNtripConnected,
      builder: (context, up, _) => Text((p.get('disable_ntrip') as bool? ?? false) ? 'NTRIP off' : (up ? 'NTRIP Connected' : 'NTRIP Not Connected')),
    ),
    childrenPadding: const EdgeInsets.symmetric(horizontal: 12, vertical: 4),
    children: [
      row("Caster", Text(g('ntrip_host').isEmpty ? "-" : "${g('ntrip_host')}:${g('ntrip_port')}", style: t.bodyMedium)),
      row("Stream", Text(g('ntrip_mountpoint').isEmpty ? "None" : g('ntrip_mountpoint'), style: t.bodyMedium)),
      row("Corrections on", Text((p.get('disable_ntrip') as bool? ?? false) ? "No" : "Yes", style: t.bodyMedium)),
      row("Correction packets received", reactiveText(ntripPacketsCount, style: t.bodyMedium)),
    ],
  );
}

List<Widget> getDevSepcificRows(BuildContext context) {
  if (isQstarz.value) {
    List<List<String>> m = [
      // the keys of the Rust Qstarz packet as the service sends them (no prefix since Oct 2025)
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
    ];
    List<Widget> ret = paramRowList(context, m);
    return ret;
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
  return ret;
}
