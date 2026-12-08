// Alarms (WP3): Settings > Alarms and the active-alarm row on the main screen. The service
// decides, sounds and notifies (Java alarm_rules / alarm_shell); this side only sends the
// settings and shows what alarm_status says, polled by the 2 s connect check.
import 'dart:async';

// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:pref/pref.dart';

import 'alarm_logic.dart';
import 'app_log.dart';
import 'channels.dart';
import 'coord_format.dart';

/// What the service shows now; set by [pollAlarms].
final ValueNotifier<AlarmStatus> alarmStatus = ValueNotifier(AlarmStatus.none);

/// The clock of the last poll while an alarm is shown: "since ... (N s)" ages with it.
final ValueNotifier<int> alarmClock = ValueNotifier(0);

/// Called by the 2 s connect check; writes nothing to the trace except a failure (counted).
Future<void> pollAlarms() async {
  try {
    final st = parseAlarmStatus(await methodChannel.invokeMethod<Object?>('alarm_status'));
    if (st != alarmStatus.value) {
      alarmStatus.value = st;
    }
    if (st.active.isNotEmpty) {
      alarmClock.value = DateTime.now().millisecondsSinceEpoch;
    }
  } catch (e) {
    logError("alarm_status failed: $e");
  }
}

/// The settings to the running service (and the saved connect args for boot / Tasker starts).
Future<void> pushAlarms(BasePrefService p) async {
  try {
    await methodChannel.invokeMethod('set_alarms', alarmArgs(p.get));
  } catch (e) {
    logError("set_alarms failed: $e");
  }
}

Future<void> silenceAlarms() async {
  try {
    await methodChannel.invokeMethod('alarm_silence');
  } catch (e) {
    logError("alarm_silence failed: $e");
  }
  await pollAlarms();
}

/// The main screen's alarm row: what and since when, while one is shown; nothing otherwise.
class AlarmRow extends StatelessWidget {
  const AlarmRow({super.key});

  @override
  Widget build(BuildContext context) {
    return ListenableBuilder(
      listenable: Listenable.merge([alarmStatus, alarmClock]),
      builder: (context, _) {
        final st = alarmStatus.value;
        if (st.active.isEmpty) {
          return const SizedBox.shrink();
        }
        final cs = Theme.of(context).colorScheme;
        final t = Theme.of(context).textTheme;
        final r = timeRefOf(PrefService.of(context).get('time_ref'));
        final now = alarmClock.value > 0 ? alarmClock.value : DateTime.now().millisecondsSinceEpoch;
        final on = TextStyle(color: cs.onErrorContainer);
        return Card(
          key: const ValueKey('alarm_row'),
          color: cs.errorContainer,
          child: Padding(
            padding: const EdgeInsets.fromLTRB(12, 10, 12, 6),
            child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
              for (final a in st.active)
                Padding(
                  padding: const EdgeInsets.only(bottom: 6),
                  child: Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
                    Icon(Icons.notifications_active, color: cs.onErrorContainer),
                    const SizedBox(width: 10),
                    Expanded(
                      child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                        Text("ALARM - ${a.text}", style: t.titleMedium?.merge(on)),
                        Text(alarmDetail(a, now, r), style: t.bodyMedium?.merge(on)),
                      ]),
                    ),
                  ]),
                ),
              Wrap(spacing: 8, crossAxisAlignment: WrapCrossAlignment.center, children: [
                if (st.silenced)
                  Text("Silenced until a new alarm starts", style: t.bodyMedium?.merge(on))
                else
                  OutlinedButton.icon(
                    style: OutlinedButton.styleFrom(minimumSize: const Size(120, 48), foregroundColor: cs.onErrorContainer),
                    icon: const Icon(Icons.volume_off),
                    label: const Text("Silence"),
                    onPressed: () => unawaited(silenceAlarms()),
                  ),
              ]),
            ]),
          ),
        );
      },
    );
  }
}

/// Settings > Alarms.
class AlarmSettings extends StatefulWidget {
  const AlarmSettings({super.key});
  @override
  State<AlarmSettings> createState() => _AlarmSettingsState();
}

class _AlarmSettingsState extends State<AlarmSettings> {
  bool _pushQueued = false, _inPreset = false;
  BasePrefService? _p;

  // every change of an alarm key: one push to the service and a rebuild of the summary
  void _changed() {
    if (mounted) {
      setState(() {});
    }
    if (_pushQueued || _inPreset) {
      return;
    }
    _pushQueued = true;
    scheduleMicrotask(() {
      _pushQueued = false;
      final p = _p;
      if (p != null) {
        unawaited(pushAlarms(p));
      }
    });
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final p = PrefService.of(context, listen: false);
    if (!identical(p, _p)) {
      _unlisten();
      _p = p;
      for (final k in alarmDefaults.keys) {
        p.addKeyListener(k, _changed);
      }
    }
  }

  void _unlisten() {
    final p = _p;
    if (p != null) {
      for (final k in alarmDefaults.keys) {
        p.removeKeyListener(k, _changed);
      }
    }
  }

  @override
  void dispose() {
    _unlisten();
    super.dispose();
  }

  Future<void> _applyPreset(AlarmPreset preset) async {
    final p = PrefService.of(context, listen: false);
    dlog("alarms: preset ${preset.id}");
    _inPreset = true; // one push for the whole preset, not one per key
    try {
      for (final e in preset.values.entries) {
        await p.set(e.key, e.value);
      }
    } finally {
      _inPreset = false;
    }
    _changed();
  }

  @override
  Widget build(BuildContext context) {
    final p = PrefService.of(context);
    final u = lenUnitOf(p.get('len_unit'));
    final current = presetMatching(p.get);
    final n = alarmsOn(alarmArgs(p.get));
    return Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.stretch, children: [
      ListTile(
        dense: true,
        title: Text(n == 0 ? "No alarm is on." : "$n ${n == 1 ? "alarm is" : "alarms are"} on."),
        subtitle: const Text("Checked every second while a session runs, also with this app in the background. "
            "Shown on the main screen with the time it started."),
      ),
      Padding(
        padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 4),
        child: Wrap(spacing: 8, runSpacing: 4, children: [
          for (final pr in alarmPresets)
            ChoiceChip(
              key: ValueKey('alarm_preset_${pr.id}'),
              label: Text(pr.label),
              selected: current == pr.id,
              tooltip: pr.detail,
              onSelected: (_) => unawaited(_applyPreset(pr)),
            ),
        ]),
      ),
      if (current != null)
        ListTile(dense: true, title: Text(alarmPresets.firstWhere((x) => x.id == current).detail)),
      const PrefSwitch(title: Text("Receiver link lost"), subtitle: Text("Also says when it is back"), pref: 'alarm_link'),
      PrefDropdown<int>(
        title: const Text("No position sent for"),
        pref: 'alarm_nofix_s',
        items: [for (final s in alarmNoFixSecs) DropdownMenuItem(value: s, child: Text(secsLabel(s)))],
      ),
      const PrefSwitch(
          title: Text("RTK fixed lost"), subtitle: Text("After RTK fixed, the fix becomes float or worse"), pref: 'alarm_rtk_lost'),
      PrefDropdown<int>(
        title: const Text("Not RTK fixed for"),
        pref: 'alarm_rtk_notfixed_s',
        items: [for (final s in alarmRtkNotFixedSecs) DropdownMenuItem(value: s, child: Text(secsLabel(s)))],
      ),
      PrefDropdown<int>(
        title: const Text("Corrections stream down for"),
        pref: 'alarm_ntrip_down_s',
        items: [for (final s in alarmNtripDownSecs) DropdownMenuItem(value: s, child: Text(secsLabel(s)))],
      ),
      PrefDropdown<int>(
        title: const Text("Corrections older than"),
        pref: 'alarm_corr_age_s',
        items: [for (final s in alarmCorrAgeSecs) DropdownMenuItem(value: s, child: Text(secsLabel(s)))],
      ),
      PrefDropdown<int>(
        title: const Text("Accuracy worse than"),
        pref: 'alarm_acc_cm',
        items: [for (final c in alarmAccCm) DropdownMenuItem(value: c, child: Text(accLabel(c, u)))],
      ),
      PrefDropdown<int>(
        title: const Text("PDOP above"),
        pref: 'alarm_pdop',
        items: [for (final d in alarmPdops) DropdownMenuItem(value: d, child: Text(countLabel(d)))],
      ),
      PrefDropdown<int>(
        title: const Text("Satellites used fewer than"),
        pref: 'alarm_sats_min',
        items: [for (final s in alarmSatsMin) DropdownMenuItem(value: s, child: Text(countLabel(s)))],
      ),
      const ListTile(
        dense: true,
        title: Text("Accuracy is the one sent to other apps (GST, else u-blox PUBX, else DOP x the receiver's CEP). "
            "Correction age is the receiver's own (GGA), else the time since the stream's last data."),
      ),
      const PrefSwitch(title: Text("Sound"), subtitle: Text("A tone at the alarm volume"), pref: 'alarm_sound'),
      const PrefSwitch(title: Text("Vibrate"), pref: 'alarm_vibrate'),
      const PrefSwitch(
          title: Text("Notification"),
          subtitle: Text("When an alarm starts and clears, on the \"Alarms\" channel you can change in Android's settings"),
          pref: 'alarm_notify'),
      const PrefSwitch(
          title: Text("Repeat while it lasts"),
          subtitle: Text("Sound and vibration every 15 s until it clears or you press Silence; off = once"),
          pref: 'alarm_repeat'),
    ]);
  }
}
