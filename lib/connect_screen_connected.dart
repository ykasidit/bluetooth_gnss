import 'dart:async';

import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/connect.dart';
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:pref/pref.dart';
import 'package:share_plus/share_plus.dart';

import 'channels.dart';
import 'fix_badge.dart' show fixWordLive;
import 'coord_format.dart';
import 'gnss_view.dart';
import 'corrections_view.dart';
import 'experimental.dart' show pvtOffDetail;
import 'usb_radio_logic.dart' show radioLabel, radioSession;
import 'ntrip_logic.dart' show sessionSource, sourceDiffers;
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
import 'text_fit.dart';
import 'l10n.dart';
import 'trip_view.dart';
import 'compass.dart';
import 'main.dart' show prefService;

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
    case SendState.shownStale:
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
              // TalkBack reads the state, its detail and the receiver as one node; Disconnect stays a button
              MergeSemantics(
                child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
                  const DemoBanner(),
                  Row(children: [
                    Icon(_sendIcon(s), color: c, size: 44),
                    const SizedBox(width: 12),
                    Expanded(child: PhraseText(shownPhrases(sendStateTitle(s)), style: t.headlineSmall?.copyWith(color: c))),
                  ]),
                  const SizedBox(height: 6),
                  const FixRateLine(),
                  const SizedBox(height: 6),
                  ValueListenableBuilder<String>(
                    valueListenable: pvtOffFeature,
                    builder: (context, off, _) => Text(
                        s == SendState.noRmc && off.isNotEmpty
                            ? pvtOffDetail(off)
                            : sendStateDetail(s, age, source: sourceShown(PrefService.of(context).get('source'))),
                        style: t.bodyLarge),
                  ),
                  const HeldLine(), // a held (frozen) position is never just "sent" (WP7)
                  const CorrectionsStatusLine(),
                  const SizedBox(height: 6),
                  ValueListenableBuilder<String>(
                    valueListenable: sessionReceiverName,
                    builder: (context, name, _) => Text(name.isEmpty ? tr("Connected") : tr("Connected to {name}", {"name": name}), style: t.bodyMedium),
                  ),
                ]),
              ),
              const SizedBox(height: 10),
              Align(
                alignment: Alignment.centerLeft,
                child: OutlinedButton.icon(
                  icon: const Icon(Icons.link_off),
                  label: Text(tr("Disconnect")),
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
      final live = valuesLive(sendStateNotifier.value);
      return b(context, {for (final e in ns.entries) e.key: e.value.value}, live);
    },
  );
}

/// Section keys: the drawer scrolls the main screen to them.
final Map<String, GlobalKey> sectionKeys = {
  for (final k in const ["status", "position", "signals", "sky", "trip", "map", "corrections"]) k: GlobalKey(debugLabel: k),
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
      final (acc, accU) = lenGlance(v["mock_location_set_accuracy"], lu);
      final (alt, altU) = lenText(v["ANY_alt"], lu, 1);
      return ReadoutGrid(children: [
        // "No fix" is what the receiver says this epoch, as the title-bar badge (R33-A2)
        BigReadout(tr("Fix"), fixQualityText(fixQualityOf(v)), dim: !fixWordLive(sendStateNotifier.value)),
        BigReadout(tr("Accuracy"), acc, unit: accU, dim: !live),
        BigReadout(tr("Satellites used"), v["n_sats"] is int ? "${v["n_sats"]}" : fixed(v["n_sats"], 0), dim: !live),
        BigReadout(tr("Speed"), sp is num && sp.isFinite ? (sp * speedV).toStringAsFixed(1) : "-", unit: speedU, dim: !live),
        BigReadout(tr("Altitude (sea level)"), alt, unit: altU, dim: !live),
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
    final tref = timeRefOf(pf.get('time_ref'));
    // in the chosen format; Share adds a map link, which takes decimal degrees
    String posNow() => positionText(paramMap['lat']?.value, paramMap['lon']?.value, cf);
    return SectionCard(
      key: sectionKeys["position"],
      title: tr("Position"),
      trailing: Row(mainAxisSize: MainAxisSize.min, children: [
        IconButton(
          tooltip: tr("Share position"),
          icon: const Icon(Icons.share, size: 20),
          onPressed: () async {
            final lcsv = getLatLonCsv();
            if (lcsv.isEmpty) {
              snackbar(context, tr("No position yet"));
              return;
            }
            final link = 'https://www.google.com/maps/search/?api=1&query=$lcsv';
            await Share.share(cf == CoordFormat.dd ? link : "${posNow()}\n$link");
          },
        ),
        IconButton(
          tooltip: tr("Copy position"),
          icon: const Icon(Icons.content_copy, size: 20),
          onPressed: () async {
            final lcsv = posNow();
            if (lcsv.isEmpty) {
              snackbar(context, tr("No position yet"));
              return;
            }
            await Clipboard.setData(ClipboardData(text: lcsv));
            if (context.mounted) {
              snackbar(context, tr("Copied: {lcsv}", {"lcsv": lcsv}));
            }
          },
        ),
      ]),
      child: liveParams([
        "lat",
        "lon",
        "ANY_alt",
        "ANY_ellipsoidal_height",
        "ANY_geoidal_height",
        "speed_kmh",
        "speed_m_s",
        "mock_location_gnss_bearing",
        "ANY_rmc_ts",
        "gnss_week_rollover",
        "hdop",
        "vdop",
        "ANY_pdop",
        "n_sats",
      ], (context, v, live) {
        final (la, ns) = latFmt(v["lat"], cf);
        final (lo, ew) = lonFmt(v["lon"], cf);
        final utm = utmOf(v["lat"], v["lon"]);
        (String, String) len(String k) => lenText(v[k], lu, 2);
        final sp = v["speed_kmh"];
        final hd = headingOf(v["mock_location_gnss_bearing"], v["speed_m_s"]);
        return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
          // nothing known yet (no latitude in this session): no "Last known" over a column of "-"
          if (!live && la != "-") Padding(padding: const EdgeInsets.only(bottom: 4), child: Text(tr("Last known"), style: instrumentText(context).label)),
          Readout(tr("Latitude"), la, unit: ns, dim: !live),
          Readout(tr("Longitude"), lo, unit: ew, dim: !live),
          Readout(tr("UTM zone"), utm?.zoneText ?? "-", dim: !live),
          Readout(tr("UTM easting"), utm == null ? "-" : utm.easting.toStringAsFixed(2), unit: "m", dim: !live),
          Readout(tr("UTM northing"), utm == null ? "-" : utm.northing.toStringAsFixed(2), unit: "m", dim: !live),
          Readout(tr("Altitude (MSL)"), len("ANY_alt").$1, unit: len("ANY_alt").$2, dim: !live),
          Readout(tr("Ellipsoidal height"), len("ANY_ellipsoidal_height").$1, unit: len("ANY_ellipsoidal_height").$2, dim: !live),
          Readout(tr("Geoid separation"), len("ANY_geoidal_height").$1, unit: len("ANY_geoidal_height").$2, dim: !live),
          Readout(tr("Speed"), sp is num && sp.isFinite ? (sp * speedV).toStringAsFixed(2) : "-", unit: speedU, dim: !live),
          Readout(tr("Course"), hd == null ? "-" : hd.toStringAsFixed(1), unit: "deg", dim: !live),
          Readout(timeLabel(tref), timeOfDayText(v["ANY_rmc_ts"], tref), dim: !live),
          Readout(dateLabel(tref), dateText(v["ANY_rmc_ts"], tref), dim: !live),
          // a receiver past its GPS week rollover: the date above is its own, the one used differs (R17-A1)
          if (rolloverCorrectedMs(v["ANY_rmc_ts"], v["gnss_week_rollover"]) case final int fixedMs) ...[
            Readout(tr("Date used"), dateText(fixedMs, tref), dim: !live),
            Padding(
              key: const ValueKey("week_rollover_note"),
              padding: const EdgeInsets.only(top: 2, bottom: 6),
              child: Text(
                tr("The receiver gives a date {weeks} weeks back (GPS week rollover). The corrected date is used in the receiver's time sent to Android and in the CSV, GPX, GeoJSON and KML recordings. The receiver's own sentences keep its date: NMEA output, raw and NMEA recordings.",
                    {"weeks": 1024 * rolloverEras(v["gnss_week_rollover"])}),
                style: Theme.of(context).textTheme.bodySmall,
              ),
            ),
          ],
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
      child: Text(tr("Last known: no satellite data for over {satsStaleSecs} s", {"satsStaleSecs": satsStaleSecs}), style: instrumentText(context).label),
    ),
    Opacity(opacity: 0.45, child: child),
  ]);
}

/// What the sections say when positions arrive and the receiver sends no GSV (R40-2).
String noGsvText() => tr(
    "Your receiver is sending positions but no satellite list (GSV sentences). Signal levels and the sky view need GSV; some receivers can turn it on in their own app or settings.");

/// Signal levels without GSV (R40-3): the satellites the receiver's GSA name as used in the
/// fix, as numbers per system. No bars, no levels.
class UsedPrnsList extends StatelessWidget {
  final List<(String, List<int>)> used;
  const UsedPrnsList(this.used, {super.key});
  @override
  Widget build(BuildContext context) {
    final it = instrumentText(context);
    final sc = systemColors(context);
    return Column(key: const ValueKey("used_prns"), crossAxisAlignment: CrossAxisAlignment.stretch, children: [
      for (final (sys, prns) in used)
        Padding(
          padding: const EdgeInsets.only(top: 6),
          child: Semantics(
            container: true,
            label: tr("{system}: {n} used in the fix, numbers {list}", {"system": systemNames[sys] ?? sys, "n": prns.length, "list": prns.join(", ")}),
            excludeSemantics: true,
            child: Wrap(spacing: 6, runSpacing: 4, crossAxisAlignment: WrapCrossAlignment.center, children: [
              Row(mainAxisSize: MainAxisSize.min, children: [
                Container(width: 10, height: 10, color: sc.of(sys)),
                const SizedBox(width: 4),
                Text("${systemNames[sys] ?? sys} ", style: it.label),
                Text("${prns.length}", style: it.value.copyWith(fontSize: 14)),
              ]),
              for (final p in prns)
                Container(
                  padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 2),
                  decoration: BoxDecoration(border: Border.all(color: sc.of(sys)), borderRadius: BorderRadius.circular(4)),
                  child: Text("$p", maxLines: 1, softWrap: false, style: it.value.copyWith(fontSize: 13)),
                ),
            ]),
          ),
        ),
      Padding(
        padding: const EdgeInsets.only(top: 6),
        child: Text(tr("Satellites used in the fix, from the receiver's GSA sentences. Signal levels and positions in the sky need GSV."), style: it.unit),
      ),
    ]);
  }
}

class SignalsSection extends StatelessWidget {
  const SignalsSection({super.key});
  @override
  Widget build(BuildContext context) {
    return SectionCard(
      key: sectionKeys["signals"],
      title: tr("Signal levels"),
      trailing: Padding(
        padding: const EdgeInsets.only(right: 8),
        child: Text("C/N0, dB-Hz", style: instrumentText(context).unit),
      ),
      child: ListenableBuilder(
        listenable: Listenable.merge([satsInView, satsStale, noGsv, usedPrns]),
        builder: (context, _) {
          final sats = satsInView.value;
          if (sats.isEmpty && noGsv.value) {
            final used = usedPrns.value;
            return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
              Text(noGsvText(), key: const ValueKey("no_gsv_signals"), style: instrumentText(context).label),
              if (used.isNotEmpty) UsedPrnsList(used),
            ]);
          }
          if (sats.isEmpty) {
            return Text(tr("Waiting for satellite data. The receiver must send GSV sentences; some send them only once it has a fix."),
                style: instrumentText(context).label);
          }
          return _staleWrap(
              context,
              satsStale.value,
              Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
                SatSummaryRow(sats),
                const SizedBox(height: 8),
                SignalBars(sats),
                Text(
                    sats.any((s) => s.sigs.isNotEmpty)
                        ? tr("Under each bar: satellite number, band, then C/N0; one bar per band the receiver reports. Filled: used in the fix. Outline: tracked, not used.")
                        : tr("Under each bar: satellite number, then C/N0. Filled: used in the fix. Outline: tracked, not used."),
                    style: instrumentText(context).unit),
                ExpansionTile(
                  title: Text(tr("Satellite table"), style: instrumentText(context).label),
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
      title: tr("Sky view"),
      trailing: ValueListenableBuilder<bool>(
        valueListenable: skyCompass,
        builder: (context, on, _) => IconButton(
          key: const ValueKey("sky_compass"),
          tooltip: on ? tr("Turned with the phone: tap for north up") : tr("North up: tap to turn with the phone"),
          isSelected: on,
          icon: Icon(on ? Icons.explore : Icons.explore_outlined),
          onPressed: () => unawaited(compassSet(prefService, skyCompass, prefSkyCompass, !on)),
        ),
      ),
      child: CompassHold(
        on: skyCompass,
        child: ListenableBuilder(
          listenable: Listenable.merge([satsInView, satsStale, skyCompass, compassShown, noGsv]),
          builder: (context, _) {
            final sats = satsInView.value;
            if (sats.isEmpty && noGsv.value) {
              return Text(noGsvText(), key: const ValueKey("no_gsv_sky"), style: instrumentText(context).label);
            }
            if (sats.every((s) => skyXY(s) == null)) {
              return Text(tr("No satellite positions yet (elevation and azimuth come from GSV)."), style: instrumentText(context).label);
            }
            final c = compassShown.value;
            final turned = skyCompass.value && c != null && !c.none;
            final plot = _staleWrap(context, satsStale.value, SkyPlot(sats, heading: turned ? c.heading : null));
            if (!skyCompass.value) {
              return plot;
            }
            return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
              plot,
              Padding(
                padding: const EdgeInsets.only(top: 4),
                child: Text(compassNote(c), key: const ValueKey("sky_compass_note"), style: instrumentText(context).label),
              ),
            ]);
          },
        ),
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
      title: tr("Corrections (NTRIP)"),
      child: ListenableBuilder(
        listenable: Listenable.merge([isNtripConnected, ntripPacketsCount, ntripStatus]),
        builder: (context, _) {
          if (radioSession(ntripStatus.value)) {
            // the session takes its corrections from a USB serial radio (WP16): no caster rows
            final name = radioLabel(p.get);
            return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
              Readout(tr("State"), ntripLine(configured: true, enabled: true, connected: isNtripConnected.value, packets: ntripPacketsCount.value)),
              Readout(tr("Source"), name.isEmpty ? tr("USB serial radio") : tr("USB serial radio: {name}", {"name": name})),
              Readout(tr("Correction packets received"), "${ntripPacketsCount.value}"),
              const CorrectionsDetails(),
            ]);
          }
          final prof = activeProfile(p);
          final enabled = !(p.get('disable_ntrip') as bool? ?? false);
          // the running session's own source: the settings are read once, at its start
          final sess = sessionSource(ntripStatus.value);
          final differ = sess != null &&
              sourceDiffers(sess, on: enabled && profileReady(prof), type: prof.type, host: prof.host, port: prof.port, mount: prof.mount, tls: prof.tls);
          final tcp = differ ? sess.type == typeTcp : prof.type == typeTcp;
          final configured = differ ? sess.on : profileReady(prof);
          final host = differ ? (sess.on ? "${sess.host}:${sess.port}${sess.tls ? " (TLS)" : ""}" : "-") : (g('ntrip_host').isEmpty ? "-" : "${g('ntrip_host')}:${g('ntrip_port')}${prof.tls ? " (TLS)" : ""}");
          final mount = differ ? sess.mount : g('ntrip_mountpoint');
          return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
            Readout(tr("State"), ntripLine(configured: configured, enabled: differ ? sess.on : enabled, connected: isNtripConnected.value, packets: ntripPacketsCount.value)),
            if (differ)
              Padding(
                key: const ValueKey("corrections_settings_differ"),
                padding: const EdgeInsets.symmetric(vertical: 4),
                child: Text(tr("The corrections settings differ from this connection's. They apply from the next connection."),
                    style: Theme.of(context).textTheme.bodyMedium?.copyWith(color: statusColors(context).warn)),
              )
            else
              Readout(tr("Profile"), profileLabel(prof)),
            Readout(tcp ? tr("Source (TCP)") : tr("Caster"), host),
            if (!tcp) Readout(tr("Stream"), mount.isEmpty ? tr("None") : mount),
            Readout(tr("Correction packets received"), "${ntripPacketsCount.value}"),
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
    SectionCard(title: tr("At a glance"), child: GlanceGrid()),
    const RecordingCard(),
    const PositionSection(),
    const SignalsSection(),
    const SkySection(),
    const TripSection(),
    KeyedSubtree(key: sectionKeys["map"], child: const MapPreviewSection()),
    const AutoConnectOffer(),
    const CorrectionsSection(),
    const UbloxCard(),
    Card(
      child: ExpansionTile(
        title: Text(tr("Receiver details")),
        childrenPadding: const EdgeInsets.symmetric(horizontal: 12, vertical: 4),
        children: getDevSepcificRows(context),
      ),
    ),
    Card(
      child: ExpansionTile(
        title: Text(tr("Sent to Android (advanced)")),
        childrenPadding: const EdgeInsets.symmetric(horizontal: 12, vertical: 4),
        children: <Widget>[
          reactiveText(mockLocationSetStatus, style: instrumentText(context).value, map: trFrom),
          const SizedBox(height: 6),
          ...getStatRows(context),
        ],
      ),
    ),
    // only for a session that sends: with sending off or a DEMO shown here only no map app
    // can follow, and "that app is not using the mock location" would be the wrong reason (R20-A4)
    ValueListenableBuilder<(SendState, double)>(
      valueListenable: sendStateNotifier,
      builder: (context, st, _) => st.$1 == SendState.off || st.$1 == SendState.demoLocal || st.$1 == SendState.shownStale
          ? const SizedBox.shrink()
          : Card(
              child: ExpansionTile(
                title: Text(tr("Check that your map app follows")),
                childrenPadding: const EdgeInsets.fromLTRB(16, 0, 16, 12),
                children: [
                  Text(
                    tr("Open your map app. Leave this phone or tablet where it is and walk away with the receiver: the position in the map app must move with you. If it stays, that app is not using the mock location."),
                    style: t.bodyMedium,
                  ),
                ],
              ),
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
              Text(tr("It works. Connect automatically next time?"), style: t.titleMedium),
              PrefSwitch(title: PhraseText(trPhrases("Reconnect if the link drops")), pref: 'reconnect'),
              PrefSwitch(
                  title: PhraseText(trPhrases("Connect when the device starts")),
                  subtitle: Text(tr("On Android 14 and later Android may refuse this after a restart; a notification then offers Tap to connect.")),
                  pref: 'autostart'),
              Align(
                alignment: Alignment.centerRight,
                child: TextButton(onPressed: () => p.set('auto_offer_done', true), child: Text(tr("Done"))),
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
      [tr("Device time"), "time"],
      [tr("Fix status"), "fix_status_matched"],
      [tr("Float speed (km/h)"), "float_speed_kmh"],
      [tr("Float height (m)"), "float_height_m"],
      [tr("Heading (degrees)"), "heading_degrees"],
      [tr("G-sensor X"), "g_sensor_x"],
      [tr("G-sensor Y"), "g_sensor_y"],
      [tr("G-sensor Z"), "g_sensor_z"],
      [tr("Max SNR"), "max_snr"],
      ["HDOP", "hdop"],
      ["VDOP", "vdop"],
      [tr("N Satellites in view"), "satellite_count_view"],
      [tr("N Satellites used"), "satellite_count_used"],
      [tr("Fix quality"), "fix_quality_matched"],
      [tr("Battery (%)"), "battery_percent"],
    ];
    return paramRowList(context, m);
  } else {
    List<List<String>> m = [
      [tr("Time from GNSS"), "ANY_rmc_ts"],
      [tr("Fix status"), "ANY_status"],
      [tr("Fix quality"), "ANY_fix_quality"],
      [tr("GNSS bearing (deg)"), "mock_location_gnss_bearing"],
      //["Sensor bearing (deg)", "mock_location_sensor_bearing"],
      [tr("Speed (km/h)"), "speed_kmh"],
      [tr("Speed (mph)"), "speed_mph"],
      [tr("Speed (m/s)"), "speed_m_s"],
      [tr("Orthometric (MSL) Height"), "ANY_alt"],
      [tr("Geoidal Height"), "ANY_geoidal_height"],
      [tr("Ellipsoidal Height"), "ANY_ellipsoidal_height"],
      ['HDOP', "hdop"],
      ['VDOP', "vdop"],
      [tr("Satellites used"), "n_sats"],
      ["Galileo", "GA_n_sats_used"],
      ['GPS', "GP_n_sats_used"],
      ['GLONASS', "GL_n_sats_used"],
      ['BeiDou', "GB_n_sats_used"],
      ['QZSS', "GQ_n_sats_used"],
      [tr("u-blox fix type"), "UBX_POSITION_navStat"],
      [tr("Horizontal accuracy (m)"), "UBX_POSITION_hAcc"],
      [tr("Vertical accuracy (m)"), "UBX_POSITION_vAcc"],
      [tr("GST RMS (m)"), "gst_rms"],
      [tr("GST latitude sigma (m)"), "gst_lat_sd"],
      [tr("GST longitude sigma (m)"), "gst_lon_sd"],
      [tr("GST altitude sigma (m)"), "gst_alt_sd"],
      [tr("Correction age (s)"), "diff_age_s"],
      [tr("Reference station"), "diff_station"],
      [tr("Update rate (Hz)"), "rx_rate_hz"],
      [tr("Data rate (B/s)"), "rx_bytes_per_s"],
      // a Bluetooth LE receiver with the standard Battery Service; "-" for every other receiver
      [tr("Receiver battery (%)"), "rx_battery_pct"],
    ];
    return [
      const ReceiverInfoRows(),
      ...paramRowList(context, m),
      liveParams(["rx_pkts", "rx_bad"], (context, v, _) => Readout(tr("Packets"), packetsText(v["rx_pkts"], v["rx_bad"]))),
    ];
  }
}

List<Widget> getStatRows(BuildContext context) {
  List<List<String>> m = [
    [tr("System Time at Mock"), "mock_location_system_ts"],
    [tr("GNSS Time at Mock"), "mock_location_gnss_ts"],
    [tr("Mock use System Time"), "mock_location_timestamp_use_system_time"],
    [tr("Time before the offset"), "mock_location_base_ts"],
    [tr("Receiver lat (deg)"), "mock_location_base_lat"],
    [tr("Receiver lon (deg)"), "mock_location_base_lon"],
    [tr("Receiver alt (m)"), "mock_location_base_alt"],
    [tr("Time Offset (secs)"), "mock_timestamp_offset_secs"],
    [tr("Lat offset (m)"), "mock_lat_offset_meters"],
    [tr("Lon offset (m)"), "mock_lon_offset_meters"],
    [tr("Alt offset (m)"), "mock_alt_offset_meters"],
    [tr("Sent: time"), "mock_location_set_ts"],
    [tr("Sent: lat (deg)"), "mock_location_set_lat"],
    [tr("Sent: lon (deg)"), "mock_location_set_lon"],
    [tr("Sent: accuracy (m)"), "mock_location_set_accuracy"],
    [tr("Sent: vertical accuracy (m)"), "mock_location_set_vaccuracy"],
    [tr("Sent: alt (m)"), "mock_location_set_alt"],
    [tr("Sent: bearing (deg)"), "mock_location_set_bearing"],
    [tr("Mock altitude type"), "alt_type"],
    ...mockStatRows, // WP7: which altitude, antenna height, held, bearing source
    [tr("GGA count"), "ALL_GGA_count"], // summed over talkers in channels.dart
    [tr("RMC count"), "ALL_RMC_count"],
    [tr("Log folder"), "logfile_folder"],
    [tr("Trace log"), "logfile_trace"],
    [tr("Trace log size"), "logfile_trace_n_bytes"],
    [tr("Rx log"), "logfile_rx"],
    [tr("Rx log size"), "logfile_rx_n_bytes"],
    [tr("Location log"), "logfile_location"],
    [tr("Location log size"), "logfile_location_n_bytes"],
  ];
  List<Widget> ret = paramRowList(context, m);
  return [const AltSentReadout(), const BearingSrcReadout(), ...ret];
}
