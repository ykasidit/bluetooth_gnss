// The Trip section of the connected screen (WP15): figures from trip_logic.dart over the
// session (session_plot.dart feeds it). Memory only; a new session starts from zero.
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:pref/pref.dart';

import 'connect_screen_connected.dart' show deviceCountry, sectionKeys, splitUnit;
import 'app_theme.dart';
import 'coord_format.dart';
import 'instrument.dart';
import 'l10n.dart';
import 'session_plot.dart';
import 'trip_logic.dart';
import 'ui_logic.dart' show speedUnitOf;

class TripSection extends StatelessWidget {
  const TripSection({super.key});

  @override
  Widget build(BuildContext context) {
    final pf = PrefService.of(context);
    final (speedV, speedU) = splitUnit(speedUnitOf(pf.get('speed_unit') as String?, deviceCountry()));
    final lu = lenUnitOf(pf.get('len_unit'));
    return SectionCard(
      key: sectionKeys["trip"],
      title: tr("Trip"),
      trailing: IconButton(
        tooltip: tr("Start the trip figures again"),
        icon: const Icon(Icons.restart_alt, size: 20),
        onPressed: () {
          tripClear(sessionTrip);
          tripVersion.value++;
        },
      ),
      child: ValueListenableBuilder<int>(
        valueListenable: tripVersion,
        builder: (context, v, child) {
          final f = tripFigures(sessionTrip);
          final (dist, distU) = tripDistanceText(f.distanceM, isFeetUnit(lu), foot: 1 / lenPerMetre(lu), footSym: lenSym(lu));
          String speed(double? ms) => ms == null ? "-" : (ms * 3.6 * speedV).toStringAsFixed(1);
          (String, String) height(double m) => lenText(m, lu, 0);
          final (up, upU) = height(f.ascentM);
          final (down, downU) = height(f.descentM);
          return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
            Readout(tr("Distance"), dist, unit: distU),
            Readout(tr("Session time"), tripDurationText(f.sessionMs)),
            Readout(tr("Moving time"), tripDurationText(f.movingMs)),
            Readout(tr("Average speed (moving)"), speed(f.avgMovingSpeed), unit: speedU),
            Readout(tr("Maximum speed"), f.movingMs > 0 || f.maxSpeed > 0 ? speed(f.maxSpeed) : "-", unit: speedU),
            Readout(tr("Ascent"), up, unit: upU),
            Readout(tr("Descent"), down, unit: downU),
            Padding(
              padding: const EdgeInsets.only(top: 6),
              child: Text(
                  tr("From this session's positions, kept in memory only. Movement within the accuracy and gaps over 5 s (over two fix intervals of a slower receiver) are not counted."),
                  style: instrumentText(context).unit),
            ),
          ]);
        },
      ),
    );
  }
}
