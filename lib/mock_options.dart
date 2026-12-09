// Mock location options (WP7) on screen: the "Sent to Android" settings, the banner while an
// option moves or freezes the position other apps get, and the status block's "held" line.
// A shift or freeze is applied only after a confirmation (as the map's test offset).
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:pref/pref.dart';

import 'app_theme.dart';
import 'text_fit.dart';
import 'channels.dart';
import 'connect.dart';
import 'connection_reach.dart' show demoSession;
import 'datum_logic.dart';
import 'datum_settings.dart';
import 'instrument.dart';
import 'main.dart';
import 'mock_options_logic.dart';
import 'l10n.dart';
import 'status_logic.dart' show nothingSent;

/// The speed below which the last event's position was held; 0 = not held.
final ValueNotifier<int> mockHeldKmh = ValueNotifier(0);

/// From one engine event that carries the mock keys (channels.dart).
void mockHeldFrom(Map<String, dynamic> ev) {
  final k = ev["mock_held"] == true ? holdKmhOf(ev["mock_hold_kmh"]) : 0;
  final v = ev["mock_held"] == true && k == 0 ? 1 : k; // held with an unknown speed still says held
  if (mockHeldKmh.value != v) {
    mockHeldKmh.value = v;
  }
}

/// Settings changed: to the service now (a session running), and the banners re-read.
Future<void> mockOptionsChanged() async {
  try {
    await setLiveArgs();
  } catch (e) {
    dlog("mock options: setLiveArgs failed: ${e.runtimeType}");
    setLiveArgsTs.value = DateTime.timestamp();
  }
}

Future<bool> _confirm(BuildContext context, String title, String text, String yes) async {
  final ok = await showDialog<bool>(
    context: context,
    builder: (context) => AlertDialog(
      title: Text(title),
      content: SingleChildScrollView(child: Text(text)),
      actions: [
        TextButton(onPressed: () => Navigator.pop(context, false), child: Text(tr("Cancel"))),
        FilledButton(onPressed: () => Navigator.pop(context, true), child: Text(yes)),
      ],
    ),
  );
  return ok == true;
}

/// Settings > Sent to Android.
class MockOptionsSettings extends StatefulWidget {
  const MockOptionsSettings({super.key});
  @override
  State<MockOptionsSettings> createState() => _MockOptionsSettingsState();
}

class _MockOptionsSettingsState extends State<MockOptionsSettings> {
  Future<void> _set(String key, Object value) async {
    await prefService.set(key, value);
    await mockOptionsChanged();
    if (mounted) {
      setState(() {});
    }
  }

  Future<void> _antennaDialog() async {
    final now = antennaHOf(prefService.get(prefMockAntennaH));
    final typed = await showDialog<String>(
      context: context,
      builder: (context) => _AntennaDialog(initial: now == 0 ? "" : "$now"),
    );
    if (typed == null || !mounted) {
      return;
    }
    final h = antennaHOf(typed);
    if (h > 0 &&
        !await _confirm(context, tr("Subtract {h} m?", {"h": h.toStringAsFixed(2)}),
            tr("Every altitude sent to other apps will be {h} m lower than the receiver's, until you remove it. A banner shows while it is set.", {"h": h.toStringAsFixed(2)}),
            tr("Subtract"))) {
      return;
    }
    await _set(prefMockAntennaH, h == 0 ? "0.0" : "$h");
    dlog("mock options: antenna height ${h > 0 ? 'set' : 'removed'}"); // not the number: typed values stay out of the trace
  }

  Future<void> _holdDialog() async {
    final now = holdKmhOf(prefService.get(prefMockHoldKmh));
    final k = await showDialog<int>(
      context: context,
      builder: (context) => SimpleDialog(
        title: Text(tr("Hold the position while stopped")),
        children: [
          for (final c in holdKmhChoices)
            ListTile(
              leading: Icon(c == now ? Icons.radio_button_checked : Icons.radio_button_unchecked),
              title: Text(c == 0 ? tr("Off") : tr("Below {c} km/h", {"c": c})),
              onTap: () => Navigator.pop(context, c),
            ),
        ],
      ),
    );
    if (k == null || k == now || !mounted) {
      return;
    }
    if (k > 0 &&
        !await _confirm(context, tr("Hold the position below {k} km/h?", {"k": k}),
            tr("While the receiver is slower than {k} km/h, other apps get the position where it slowed down, not the live one. It moves on above that speed, or after 10 m of slow drift. The status block says when it is held.", {"k": k}),
            tr("Hold"))) {
      return;
    }
    await _set(prefMockHoldKmh, k);
  }

  @override
  Widget build(BuildContext context) {
    final send = mockSendOf(prefService.get(prefMockSend));
    final ref = altRefOf(prefService.get(prefMockAltRef));
    final h = antennaHOf(prefService.get(prefMockAntennaH));
    final k = holdKmhOf(prefService.get(prefMockHoldKmh));
    final compass = prefService.get(prefMockCompass) == true;
    final cf = courseFilterOf(prefService.get(prefMockCourseFilter));
    final sysTime = prefService.get(prefMockSystemTime) is bool ? prefService.get(prefMockSystemTime) as bool : true;
    return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
      SwitchListTile(
        key: const ValueKey("mock_send_switch"),
        title: PhraseText(trPhrases("Send positions to Android")),
        subtitle: Text(send
            ? tr("Apps that use Android's location get the receiver's position.")
            : tr("Off: apps that use Android's location do not get the receiver's position. It is still shown here, recorded if recording is on, and sent by the NMEA output if that is on (it has its own switch).")),
        value: send,
        onChanged: (v) => _set(prefMockSend, v),
      ),
      ListTile(
        title: Text(tr("Altitude sent")),
        subtitle: Text("${altRefLabels[ref]}. ${altRefHelp(ref)}"),
        trailing: PopupMenuButton<String>(
          key: const ValueKey("mock_alt_ref_menu"),
          tooltip: tr("Altitude sent"),
          initialValue: ref,
          onSelected: (v) => _set(prefMockAltRef, v),
          itemBuilder: (context) => [for (final e in altRefLabels.entries) PopupMenuItem(value: e.key, child: Text(e.value))],
          child: const Padding(padding: EdgeInsets.all(12), child: Icon(Icons.arrow_drop_down)),
        ),
      ),
      ListTile(
        key: const ValueKey("mock_antenna_tile"),
        title: Text(tr("Antenna or pole height")),
        subtitle: Text(h > 0 ? tr("{h} m subtracted from the altitude sent", {"h": h.toStringAsFixed(2)}) : tr("None")),
        trailing: TextButton(onPressed: _antennaDialog, child: Text(h > 0 ? tr("Change") : tr("Set"))),
        onTap: _antennaDialog,
      ),
      SwitchListTile(
        title: Text(tr("Time from the phone's clock")),
        subtitle: Text(sysTime
            ? tr("Each position carries the phone's time when it was sent.")
            : tr("Off: each position carries the receiver's GNSS time. Some apps ignore positions whose time differs from the phone's clock.")),
        value: sysTime,
        onChanged: (v) => _set(prefMockSystemTime, v),
      ),
      ListTile(
        key: const ValueKey("mock_hold_tile"),
        title: Text(tr("Hold the position while stopped")),
        subtitle: Text(k > 0 ? tr("Below {k} km/h the stop position is sent", {"k": k}) : tr("Off: every position is sent as the receiver reports it")),
        trailing: TextButton(onPressed: _holdDialog, child: Text(tr("Change"))),
        onTap: _holdDialog,
      ),
      SwitchListTile(
        title: Text(tr("Bearing from the phone's compass when stopped")),
        subtitle: Text(
            tr("Below 5.4 km/h the receiver's course is not sent. With this on, the phone's compass gives the bearing instead. Right only when the phone is fixed in the vehicle facing forward, or lies flat with its top forward.")),
        value: compass,
        onChanged: (v) => _set(prefMockCompass, v),
      ),
      ListTile(
        title: Text(tr("Smooth the course sent")),
        subtitle: Text(cf == 0
            ? tr("Off: the receiver's course is sent as it reports it")
            : tr("{level}: higher levels smooth more but follow a turn later. Starts again after a stop or a 5 s gap.", {"level": courseFilterLabel(cf)})),
        trailing: PopupMenuButton<int>(
          key: const ValueKey("mock_course_filter_menu"),
          tooltip: tr("Smooth the course sent"),
          initialValue: cf,
          onSelected: (v) => _set(prefMockCourseFilter, v),
          itemBuilder: (context) => [for (final c in courseFilterChoices) PopupMenuItem(value: c, child: Text(courseFilterLabel(c)))],
          child: const Padding(padding: EdgeInsets.all(12), child: Icon(Icons.arrow_drop_down)),
        ),
      ),
      const GeoidSettings(),
      const DatumSettings(),
    ]);
  }
}

/// While an option moves or freezes the position other apps get.
class MockOptionsBanner extends StatelessWidget {
  const MockOptionsBanner({super.key});

  Future<void> _remove() async {
    await prefService.set(prefMockAntennaH, "0.0");
    await prefService.set(prefMockHoldKmh, 0);
    await prefService.set(prefDatum, datumOff);
    await mockOptionsChanged();
  }

  @override
  Widget build(BuildContext context) {
    return ListenableBuilder(
      listenable: Listenable.merge([setLiveArgsTs, demoSession, connectState, checklist, sessionMock]),
      builder: (context, _) {
        // the running session's values, else the settings' (R15-B2)
        final lines = mockShiftNotices(sessionOrPref, demo: demoForBanners(), datumId: sessionMock.value?[prefDatum]);
        if (lines.isEmpty) {
          return const SizedBox.shrink();
        }
        final cs = Theme.of(context).colorScheme;
        return Card(
          color: cs.errorContainer,
          child: ListTile(
            leading: Icon(Icons.warning_amber, color: cs.onErrorContainer),
            title: Text(lines.join("\n"), style: TextStyle(color: cs.onErrorContainer)),
            // under the text, not trailing: two notices at text 1.5 on a phone left a one-word column
            subtitle: Align(alignment: Alignment.centerLeft, child: TextButton(onPressed: _remove, child: Text(tr("Turn off")))),
          ),
        );
      },
    );
  }
}

/// Sent to Android (advanced): the raw values the service reports for these options.
List<List<String>> get mockStatRows => [
  [tr("Antenna height subtracted (m)"), "mock_antenna_height_m"],
  [tr("Held while stopped"), "mock_held"],
  [tr("Hold below (km/h, 0 = off)"), "mock_hold_kmh"],
];

/// Which altitude other apps get, in words (alt_type from the service and the setting).
class AltSentReadout extends StatelessWidget {
  const AltSentReadout({super.key});
  @override
  Widget build(BuildContext context) {
    paramMapSubscribe("alt_type");
    paramMapSubscribe("mock_alt_src");
    paramMapSubscribe("mock_location_set_ts");
    return ListenableBuilder(
      listenable: Listenable.merge([paramMap["alt_type"]!, paramMap["mock_alt_src"]!, paramMap["mock_location_set_ts"]!]),
      // a fix that was not sent has no "altitude sent" (R20-A3)
      builder: (context, _) => Readout(
          tr("Altitude sent"),
          nothingSent(paramMap["mock_location_set_ts"]!.value)
              ? tr("Not sent")
              : altSentText(paramMap["alt_type"]!.value, PrefService.of(context).get(prefMockAltRef), paramMap["mock_alt_src"]!.value)),
    );
  }
}

/// Where the bearing sent comes from, in words.
class BearingSrcReadout extends StatelessWidget {
  const BearingSrcReadout({super.key});
  @override
  Widget build(BuildContext context) {
    paramMapSubscribe("mock_location_bearing_src");
    paramMapSubscribe("mock_location_set_ts");
    return ListenableBuilder(
      listenable: Listenable.merge([paramMap["mock_location_bearing_src"]!, paramMap["mock_location_set_ts"]!]),
      builder: (context, _) => Readout(tr("Bearing sent from"),
          nothingSent(paramMap["mock_location_set_ts"]!.value) ? tr("Not sent") : bearingSrcText(paramMap["mock_location_bearing_src"]!.value)),
    );
  }
}

/// The status block's line while the sent position is held.
class HeldLine extends StatelessWidget {
  const HeldLine({super.key});
  @override
  Widget build(BuildContext context) {
    // the send switch changes the words: setLiveArgsTs moves when it is switched; the running
    // session's own switch (a Tasker start) wins over the setting (R16-A4)
    return ListenableBuilder(
      listenable: Listenable.merge([mockHeldKmh, setLiveArgsTs, sessionMock]),
      builder: (context, _) {
        final k = mockHeldKmh.value;
        if (k == 0) {
          return const SizedBox.shrink();
        }
        return Padding(
          padding: const EdgeInsets.only(top: 6),
          child: Row(children: [
            Icon(Icons.pause_circle_outline, color: statusColors(context).warn),
            const SizedBox(width: 8),
            Expanded(child: Text(heldText(k, send: sessionOrPref(prefMockSend)), style: Theme.of(context).textTheme.bodyLarge?.copyWith(color: statusColors(context).warn))),
          ]),
        );
      },
    );
  }
}

// Owns its controller: disposing it after showDialog returned raced the closing animation.
class _AntennaDialog extends StatefulWidget {
  const _AntennaDialog({required this.initial});
  final String initial;

  @override
  State<_AntennaDialog> createState() => _AntennaDialogState();
}

class _AntennaDialogState extends State<_AntennaDialog> {
  late final TextEditingController ctl = TextEditingController(text: widget.initial);
  String? err;

  @override
  void dispose() {
    ctl.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return AlertDialog(
      title: Text(tr("Antenna or pole height")),
      content: SingleChildScrollView(
        child: TextField(
          key: const ValueKey("antenna_height_field"),
          controller: ctl,
          autofocus: true,
          keyboardType: const TextInputType.numberWithOptions(decimal: true),
          decoration: InputDecoration(
            labelText: tr("Height in metres"),
            helperText: tr("From the ground to the antenna's reference point. Empty or 0 = none."),
            helperMaxLines: 3,
            errorText: err,
          ),
          onChanged: (s) => setState(() => err = antennaHError(s)),
        ),
      ),
      actions: [
        TextButton(onPressed: () => Navigator.pop(context), child: Text(tr("Cancel"))),
        FilledButton(
            onPressed: () {
              final e = antennaHError(ctl.text);
              if (e != null) {
                setState(() => err = e);
                return;
              }
              Navigator.pop(context, ctl.text.trim());
            },
            child: Text(tr("Apply"))),
      ],
    );
  }
}
