// Corrections status on the connected screen (WP1, Dec 2026): the status block's line and the
// Corrections section's detail rows. Values come from the service's ntrip_status (2 s poll) and
// the parser's GGA fields 13/14 (diff_age_s, diff_station).
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:pref/pref.dart';

import 'coord_format.dart' show isFeetUnit, lenUnitOf;

import 'app_theme.dart';
import 'connect.dart';
import 'channels.dart' show satsInView;
import 'connect_screen_connected.dart' show liveParams;
import 'instrument.dart';
import 'plot_logic.dart' show fixIndex;
import 'rtk_diag.dart';
import 'status_logic.dart' show fixQualityOf;
import 'ntrip_logic.dart';
import 'ntrip_profiles.dart';
import 'l10n.dart';
import 'usb_radio_logic.dart' show radioSession;

bool correctionsOn(BasePrefService p) => p.get('use_ntrip') as bool? ?? false;

/// The active profile, as the flat prefs hold it, with its saved name.
NtripProfile activeProfile(BasePrefService p) {
  final id = p.get(activeKey) is int ? p.get(activeKey) as int : 0;
  final saved = parseProfiles(p.get(profilesKey) as String?);
  final name = saved.where((x) => x.id == id).map((x) => x.name).firstOrNull ?? '';
  return profileFromPrefs(p.get, id: id, name: name);
}

/// One line under the fix while corrections are on but not flowing, with the reason.
class CorrectionsStatusLine extends StatelessWidget {
  const CorrectionsStatusLine({super.key});
  @override
  Widget build(BuildContext context) {
    final p = PrefService.of(context);
    final prefOn = correctionsOn(p) && !(p.get('disable_ntrip') as bool? ?? false);
    final prefReady = profileReady(activeProfile(p));
    return ListenableBuilder(
      listenable: Listenable.merge([isNtripConnected, ntripStatus]),
      builder: (context, _) {
        // the running session's switch when the service says it: the settings may have changed since
        final sess = sessionSource(ntripStatus.value);
        // a session without corrections is "off" to the service also when they are switched on
        // but not set up: that the settings still say, and the person is told
        // a USB serial radio is the session's source (WP16): set up when chosen, its reason as NTRIP's
        final radio = radioSession(ntripStatus.value);
        final on = radio || (sess == null ? prefOn : (sess.on || (prefOn && !prefReady)));
        final ready = radio || (sess != null && sess.on ? true : prefReady);
        final line = correctionsLine(on: on, ready: ready, connected: isNtripConnected.value, status: ntripStatus.value);
        if (line == null) {
          return const SizedBox.shrink();
        }
        final sc = Theme.of(context).extension<StatusColors>();
        return Padding(
          padding: const EdgeInsets.only(top: 6),
          child: Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
            Icon(Icons.satellite_alt, size: 20, color: sc?.warn),
            const SizedBox(width: 8),
            Expanded(child: Text(line, style: Theme.of(context).textTheme.bodyMedium?.copyWith(color: sc?.warn))),
          ]),
        );
      },
    );
  }
}

/// Bytes, rate, time connected, last data, age of corrections, station and RTCM message types.
class CorrectionsDetails extends StatelessWidget {
  const CorrectionsDetails({super.key});
  @override
  Widget build(BuildContext context) {
    final it = instrumentText(context);
    return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
      ListenableBuilder(
        listenable: Listenable.merge([isNtripConnected, ntripStatus]),
        builder: (context, _) {
          final s = ntripStatus.value;
          final connected = isNtripConnected.value;
          final types = rtcmTypeLines(s['types']);
          final reason = s['reason'];
          return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
            if (!connected && reason is String && reason.isNotEmpty) Readout(tr("Why"), trFrom(reason)),
            for (final (l, v) in correctionsRows(s, connected: connected)) Readout(l, v),
            for (final (l, v) in correctionsLinkRows(s, connected: connected)) Readout(l, v),
            ..._streamSummary(it, s),
            if (types.isNotEmpty) ...[
              const SizedBox(height: 6),
              Text(tr("RTCM messages received"), style: it.label),
              for (final t in types) Text(t, style: it.value),
            ],
          ]);
        },
      ),
      liveParams(const ["diff_age_s", "diff_station"], (context, v, live) {
        final age = v["diff_age_s"], st = v["diff_station"];
        return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
          Readout(tr("Age of corrections (receiver)"), age is num ? age.toStringAsFixed(1) : "-", unit: age is num ? "s" : "", dim: !live),
          Readout(tr("Reference station (receiver)"), st == null || "$st".isEmpty ? "-" : "$st", dim: !live),
        ]);
      }),
      const RtkHints(),
    ]);
  }
}

/// Systems and bands in the stream, then the station / antenna / bias messages (WP14).
List<Widget> _streamSummary(InstrumentText it, Map<Object?, Object?> s) {
  final sys = streamSystems(s['systems']);
  if (sys.isEmpty) {
    return const [];
  }
  final extras = streamExtras(s['types'], glonass: sys.any((x) => x.name == "GLONASS"));
  return [
    const SizedBox(height: 6),
    Text(tr("Systems and bands in the stream"), style: it.label),
    for (final x in sys) Text(streamSystemLine(x), style: it.value),
    for (final (l, v) in extras) Readout(l, v),
  ];
}

int? _floatSince; // the shell's clock for "RTK float for N min" (rtk_diag.floatSinceStep)

/// Why RTK is not fixed, one cause and one thing to do per line (WP14).
class RtkHints extends StatelessWidget {
  const RtkHints({super.key});
  @override
  Widget build(BuildContext context) {
    final p = PrefService.of(context);
    return liveParams(const ["ANY_fix_quality", "fix_quality", "diff_age_s", "lat", "lon"], (context, v, live) {
      return ListenableBuilder(
        listenable: Listenable.merge([isNtripConnected, ntripStatus, satsInView]),
        builder: (context, _) {
          final s = ntripStatus.value;
          final sess = sessionSource(s);
          final radio = radioSession(s);
          final on = radio || (sess?.on ?? (correctionsOn(p) && !(p.get('disable_ntrip') as bool? ?? false)));
          final now = DateTime.now().millisecondsSinceEpoch;
          final fix = live ? fixIndex(fixQualityOf(v)) : -1;
          _floatSince = floatSinceStep(_floatSince, fix, now);
          final age = v["diff_age_s"];
          final hints = rtkHints(RtkInputs(
            on: on,
            radio: radio,
            miles: isFeetUnit(lenUnitOf(p.get('len_unit'))),
            connected: isNtripConnected.value,
            upS: s['up_s'] is num ? (s['up_s'] as num).round() : null,
            lastDataS: s['last_data_s'] is num ? (s['last_data_s'] as num).floor() : null,
            stream: streamSystems(s['systems']),
            rxUsed: receiverSystemsUsed(satsInView.value),
            fix: fix,
            floatS: floatSeconds(_floatSince, now),
            baseKm: live ? baseDistanceKm(s, v["lat"], v["lon"]) : null,
            rxAgeS: age is num && live ? age.toDouble() : null,
          ));
          if (hints.isEmpty) {
            return const SizedBox.shrink();
          }
          final it = instrumentText(context);
          final sc = Theme.of(context).extension<StatusColors>();
          return Padding(
            padding: const EdgeInsets.only(top: 8),
            child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
              Text(tr("RTK check"), style: it.label),
              for (final h in hints)
                Padding(
                  key: ValueKey("rtk_hint_${h.id}"),
                  padding: const EdgeInsets.only(top: 4),
                  child: Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
                    Icon(Icons.info_outline, size: 20, color: sc?.warn),
                    const SizedBox(width: 8),
                    Expanded(
                      child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
                        Text(h.cause, style: Theme.of(context).textTheme.bodyMedium?.copyWith(color: sc?.warn)),
                        Text(h.action, style: Theme.of(context).textTheme.bodySmall),
                      ]),
                    ),
                  ]),
                ),
            ]),
          );
        },
      );
    });
  }
}
