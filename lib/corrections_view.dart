// Corrections status on the connected screen (WP1, Dec 2026): the status block's line and the
// Corrections section's detail rows. Values come from the service's ntrip_status (2 s poll) and
// the parser's GGA fields 13/14 (diff_age_s, diff_station).
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:pref/pref.dart';

import 'app_theme.dart';
import 'connect.dart';
import 'connect_screen_connected.dart' show liveParams;
import 'instrument.dart';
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
            if (radioSession(s)) Readout(tr("Source"), tr("USB serial radio")),
            if (!connected && reason is String && reason.isNotEmpty) Readout(tr("Why"), trFrom(reason)),
            for (final (l, v) in correctionsRows(s, connected: connected)) Readout(l, v),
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
    ]);
  }
}
