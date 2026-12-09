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
import 'l10n.dart';
import 'text_fit.dart';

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
/// [lenUnit]: the unit just chosen, when its pref may not be written yet.
Future<void> pushAlarms(BasePrefService p, {Object? lenUnit}) async {
  try {
    await methodChannel.invokeMethod('set_alarms', alarmArgs((k) => k == 'len_unit' && lenUnit != null ? lenUnit : p.get(k)));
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
                        Text(tr("ALARM - {text}", {"text": trFrom(a.text)}), style: t.titleMedium?.merge(on)),
                        Text(alarmDetail(a, now, r), style: t.bodyMedium?.merge(on)),
                      ]),
                    ),
                  ]),
                ),
              Wrap(spacing: 8, crossAxisAlignment: WrapCrossAlignment.center, children: [
                if (st.silenced)
                  Text(tr("Silenced until a new alarm starts"), style: t.bodyMedium?.merge(on))
                else
                  OutlinedButton.icon(
                    style: OutlinedButton.styleFrom(minimumSize: const Size(120, 48), foregroundColor: cs.onErrorContainer),
                    icon: const Icon(Icons.volume_off),
                    label: Text(tr("Silence")),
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
        title: Text(n == 0 ? tr("No alarm is on.") : (n == 1 ? tr("{n} alarm is on.", {"n": n}) : tr("{n} alarms are on.", {"n": n}))),
        subtitle: Text(tr("Checked every second while a session runs, also with this app in the background. Shown on the main screen with the time it started.")),
      ),
      Padding(
        padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 4),
        child: Wrap(spacing: 8, runSpacing: 4, children: [
          for (final pr in alarmPresetsFor(u))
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
        ListTile(dense: true, title: Text(alarmPresetsFor(u).firstWhere((x) => x.id == current).detail)),
      PrefSwitch(title: Text(tr("Receiver link lost")), subtitle: Text(tr("Also says when it is back")), pref: 'alarm_link'),
      PrefDropdown<int>(
        title: Text(tr("No position sent for")),
        pref: 'alarm_nofix_s',
        items: [for (final s in alarmNoFixSecs) DropdownMenuItem(value: s, child: choiceText(secsLabel(s)))],
      ),
      PrefSwitch(
          title: Text(tr("RTK fixed lost")), subtitle: Text(tr("After RTK fixed, the fix becomes float or worse")), pref: 'alarm_rtk_lost'),
      PrefDropdown<int>(
        title: Text(tr("Not RTK fixed for")),
        pref: 'alarm_rtk_notfixed_s',
        items: [for (final s in alarmRtkNotFixedSecs) DropdownMenuItem(value: s, child: choiceText(secsLabel(s)))],
      ),
      PrefDropdown<int>(
        title: Text(tr("Corrections stream down for")),
        pref: 'alarm_ntrip_down_s',
        items: [for (final s in alarmNtripDownSecs) DropdownMenuItem(value: s, child: choiceText(secsLabel(s)))],
      ),
      PrefDropdown<int>(
        title: Text(tr("Corrections older than")),
        pref: 'alarm_corr_age_s',
        items: [for (final s in alarmCorrAgeSecs) DropdownMenuItem(value: s, child: choiceText(secsLabel(s)))],
      ),
      PrefDropdown<int>(
        title: Text(tr("Accuracy worse than")),
        pref: 'alarm_acc_cm',
        items: [for (final c in alarmAccCm) DropdownMenuItem(value: c, child: choiceText(accLabel(c, u)))],
      ),
      PrefDropdown<int>(
        title: Text(tr("PDOP above")),
        pref: 'alarm_pdop',
        items: [for (final d in alarmPdops) DropdownMenuItem(value: d, child: choiceText(countLabel(d)))],
      ),
      PrefDropdown<int>(
        title: Text(tr("Satellites used fewer than")),
        pref: 'alarm_sats_min',
        items: [for (final s in alarmSatsMin) DropdownMenuItem(value: s, child: choiceText(countLabel(s)))],
      ),
      ListTile(
        dense: true,
        title: Text(tr("Accuracy is the one sent to other apps (GST, else u-blox PUBX, else DOP x the receiver's CEP). Correction age is the receiver's own (GGA), else the time since the stream's last data.")),
      ),
      PrefSwitch(title: Text(tr("Sound")), subtitle: Text(tr("A tone at the alarm volume")), pref: 'alarm_sound'),
      PrefSwitch(title: Text(tr("Vibrate")), pref: 'alarm_vibrate'),
      PrefSwitch(
          title: Text(tr("Notification")),
          subtitle: Text(tr("When an alarm starts and clears, on the \"Alarms\" channel you can change in Android's settings")),
          pref: 'alarm_notify'),
      PrefSwitch(
          title: Text(tr("Repeat while it lasts")),
          subtitle: Text(tr("Sound and vibration every 15 s until it clears or you press Silence; off = once")),
          pref: 'alarm_repeat'),
    ]);
  }
}
