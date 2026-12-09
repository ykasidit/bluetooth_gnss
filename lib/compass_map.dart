// Heading-up map by the phone's compass (WP15, off by default, Map layers). Kept out of
// map_screen.dart: it only turns the given controller while the option is on.
import 'dart:async';

// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:flutter_map/flutter_map.dart';

import 'compass.dart';
import 'compass_logic.dart';
import 'l10n.dart';
import 'main.dart' show prefService;
import 'text_fit.dart';

class CompassMapTurner extends StatefulWidget {
  final MapController controller;
  final ValueChanged<double> onTurned;
  const CompassMapTurner({super.key, required this.controller, required this.onTurned});
  @override
  State<CompassMapTurner> createState() => _CompassMapTurnerState();
}

class _CompassMapTurnerState extends State<CompassMapTurner> {
  @override
  void initState() {
    super.initState();
    compassShown.addListener(_turn);
    mapCompass.addListener(_onOption);
  }

  @override
  void dispose() {
    compassShown.removeListener(_turn);
    mapCompass.removeListener(_onOption);
    super.dispose();
  }

  void _onOption() {
    if (!mapCompass.value && mounted) {
      try {
        widget.controller.rotate(0); // back to north up when the option goes off
        widget.onTurned(0);
      } catch (_) {
        // not laid out yet
      }
    }
  }

  void _turn() {
    final c = compassShown.value;
    if (!mounted || !mapCompass.value || c == null || c.none) {
      return;
    }
    try {
      final want = mapRotationFor(c.heading);
      if (mapTurnDue(widget.controller.camera.rotation, want)) {
        widget.controller.rotate(want);
        widget.onTurned(want);
      }
    } catch (_) {
      // the map is not laid out yet: the next reading turns it
    }
  }

  @override
  Widget build(BuildContext context) {
    return CompassHold(
      on: mapCompass,
      child: ListenableBuilder(
        listenable: Listenable.merge([mapCompass, compassShown]),
        builder: (context, _) {
          if (!mapCompass.value) {
            return const SizedBox.shrink();
          }
          final c = compassShown.value;
          final cs = Theme.of(context).colorScheme;
          return Container(
            key: const ValueKey("map_compass_note"),
            margin: const EdgeInsets.fromLTRB(8, 4, 0, 0),
            padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
            decoration: BoxDecoration(color: cs.surface.withValues(alpha: 0.85), borderRadius: BorderRadius.circular(4)),
            child: Text(compassNote(c), style: Theme.of(context).textTheme.bodySmall), // whole: three lines cut it at large text (R19-A2)
          );
        },
      ),
    );
  }
}

/// The Map layers row for the option.
Widget mapCompassTile() => ValueListenableBuilder<bool>(
      valueListenable: mapCompass,
      builder: (context, on, _) => SwitchListTile(
        key: const ValueKey("map_compass_tile"),
        title: PhraseText(trPhrases("Turn with the phone's compass")),
        subtitle: Text(tr("The direction the phone points is up. Off: north up.")),
        value: on,
        onChanged: (v) => unawaited(compassSet(prefService, mapCompass, prefMapCompass, v)),
      ),
    );

/// North up pressed: the compass option goes off too, else it would turn the map back at once.
void mapCompassOff() {
  if (mapCompass.value) {
    unawaited(compassSet(prefService, mapCompass, prefMapCompass, false));
  }
}
