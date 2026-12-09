// Alarms (WP3), pure: the settings sent to the service (Java alarm_rules reads them), the
// presets, and the active-alarm row's words from the service's alarm_status. The service
// decides every alarm in its 1 s watch loop, so they also fire with this screen closed.
// No widgets, no IO.
import 'coord_format.dart';
import 'l10n.dart';

/// Offered thresholds; 0 = that alarm is off. Seconds, centimetres, PDOP, satellites.
const List<int> alarmNoFixSecs = [0, 5, 10, 30, 60, 120];
const List<int> alarmRtkNotFixedSecs = [0, 30, 60, 120, 300, 600];
const List<int> alarmNtripDownSecs = [0, 10, 30, 60, 120, 300];
const List<int> alarmCorrAgeSecs = [0, 5, 10, 30, 60];
const List<int> alarmAccCm = [0, 2, 5, 10, 30, 50, 100, 200, 500, 1000];
const List<int> alarmPdops = [0, 2, 3, 4, 6, 10];
const List<int> alarmSatsMin = [0, 4, 5, 6, 8, 10, 12];

/// The alarm settings and their defaults: every alarm off; how an alarm is told, once one is on.
const Map<String, Object> alarmDefaults = {
  'alarm_link': false,
  'alarm_nofix_s': 0,
  'alarm_rtk_lost': false,
  'alarm_rtk_notfixed_s': 0,
  'alarm_ntrip_down_s': 0,
  'alarm_corr_age_s': 0,
  'alarm_acc_cm': 0,
  'alarm_pdop': 0,
  'alarm_sats_min': 0,
  'alarm_sound': true,
  'alarm_vibrate': true,
  'alarm_notify': true,
  'alarm_repeat': false,
};

int _pick(Object? v, List<int> offered) {
  final n = v is int ? v : int.tryParse("${v ?? ""}");
  return n != null && offered.contains(n) ? n : 0;
}

bool _on(Object? v, bool dflt) => v is bool ? v : dflt;

/// The args for connect and set_alarms (Java alarm_rules.from_args); anything not offered is off.
Map<String, Object> alarmArgs(Object? Function(String) get) => {
      "alarm_link": _on(get('alarm_link'), false),
      "alarm_nofix_s": _pick(get('alarm_nofix_s'), alarmNoFixSecs),
      "alarm_rtk_lost": _on(get('alarm_rtk_lost'), false),
      "alarm_rtk_notfixed_s": _pick(get('alarm_rtk_notfixed_s'), alarmRtkNotFixedSecs),
      "alarm_ntrip_down_s": _pick(get('alarm_ntrip_down_s'), alarmNtripDownSecs),
      "alarm_corr_age_s": _pick(get('alarm_corr_age_s'), alarmCorrAgeSecs),
      "alarm_acc_m": _pick(get('alarm_acc_cm'), alarmAccCm) / 100.0,
      "alarm_pdop": _pick(get('alarm_pdop'), alarmPdops),
      "alarm_sats_min": _pick(get('alarm_sats_min'), alarmSatsMin),
      "alarm_sound": _on(get('alarm_sound'), true),
      "alarm_vibrate": _on(get('alarm_vibrate'), true),
      "alarm_notify": _on(get('alarm_notify'), true),
      "alarm_repeat": _on(get('alarm_repeat'), false),
      // the person's length unit: the service words the accuracy alarm in it (R5-A4)
      "alarm_feet": isFeetUnit(lenUnitOf(get('len_unit'))),
      // which feet (WP15): decimal, feet and inches, US survey; Java alarm_rules K_LEN_UNIT
      "alarm_len_unit": lenUnitPref[lenUnitOf(get('len_unit'))]!,
    };

const Set<String> _notRules = {"alarm_sound", "alarm_vibrate", "alarm_notify", "alarm_repeat", "alarm_feet", "alarm_len_unit"};

/// How many alarms are on (for the Settings summary).
int alarmsOn(Map<String, Object> args) {
  var n = 0;
  for (final e in args.entries) {
    if (_notRules.contains(e.key)) {
      continue;
    }
    final v = e.value;
    if (v == true || v is num && v > 0) {
      n++;
    }
  }
  return n;
}

/// A preset: the alarm thresholds it sets (the sound / vibration / notification choices stay).
class AlarmPreset {
  final String id, label, detail;
  final Map<String, Object> values;
  const AlarmPreset(this.id, this.label, this.detail, this.values);
}

const Map<String, Object> _allOff = {
  'alarm_link': false,
  'alarm_nofix_s': 0,
  'alarm_rtk_lost': false,
  'alarm_rtk_notfixed_s': 0,
  'alarm_ntrip_down_s': 0,
  'alarm_corr_age_s': 0,
  'alarm_acc_cm': 0,
  'alarm_pdop': 0,
  'alarm_sats_min': 0,
};

List<AlarmPreset> get alarmPresets => alarmPresetsFor(LenUnit.metric);

/// The presets with their details in the chosen length unit (R14-A12: they said "1 m" / "5 cm"
/// beside thresholds shown in feet).
List<AlarmPreset> alarmPresetsFor(LenUnit u) => List.unmodifiable(<AlarmPreset>[
  AlarmPreset("nav", tr("Navigation"), tr("Receiver link lost only"), {..._allOff, 'alarm_link': true}),
  AlarmPreset("submetre", tr("Sub-metre"), tr("Link lost, no position for 10 s, accuracy worse than {acc}, PDOP above 4, fewer than 6 satellites", {"acc": accLabel(100, u)}), {
    ..._allOff,
    'alarm_link': true,
    'alarm_nofix_s': 10,
    'alarm_acc_cm': 100,
    'alarm_pdop': 4,
    'alarm_sats_min': 6,
  }),
  AlarmPreset("rtk", "RTK", tr("Link lost, no position for 10 s, RTK fixed lost, corrections down for 30 s or older than 10 s, accuracy worse than {acc}", {"acc": accLabel(5, u)}), {
    ..._allOff,
    'alarm_link': true,
    'alarm_nofix_s': 10,
    'alarm_rtk_lost': true,
    'alarm_ntrip_down_s': 30,
    'alarm_corr_age_s': 10,
    'alarm_acc_cm': 5,
  }),
  AlarmPreset("off", tr("All off"), tr("No alarms"), _allOff),
]);

/// The preset the settings match now, or null (changed by hand).
String? presetMatching(Object? Function(String) get) {
  final a = alarmArgs(get);
  for (final p in alarmPresets) {
    final b = alarmArgs((k) => p.values.containsKey(k) ? p.values[k] : get(k));
    if (_sameRules(a, b)) {
      return p.id;
    }
  }
  return null;
}

bool _sameRules(Map<String, Object> a, Map<String, Object> b) {
  for (final k in a.keys) {
    if (_notRules.contains(k)) {
      continue;
    }
    if (a[k] != b[k]) {
      return false;
    }
  }
  return true;
}

String secsLabel(int s) => s == 0 ? tr("Off") : (s >= 60 && s % 60 == 0 ? "${s ~/ 60} min" : "$s s");

/// A centimetre threshold in the chosen length unit ("5 cm", "1 m", "0.16 ft").
String accLabel(int cm, LenUnit u) {
  if (cm == 0) {
    return tr("Off");
  }
  if (u == LenUnit.feetInches) {
    return feetInchesText(cm / 100, 2);
  }
  if (isFeetUnit(u)) {
    final ft = cm / 100 * lenPerMetre(u);
    return "${ft < 1 ? ft.toStringAsFixed(2) : ft.toStringAsFixed(1)} ${lenSym(u)}";
  }
  return cm < 100 ? "$cm cm" : "${cm / 100 == (cm ~/ 100) ? cm ~/ 100 : cm / 100} m";
}

String countLabel(int n) => n == 0 ? tr("Off") : "$n";

/// One alarm shown now, from the service.
class ActiveAlarm {
  final String id, text;
  final int sinceMs;
  final int flaps;
  final bool flapping;
  const ActiveAlarm(this.id, this.text, this.sinceMs, this.flaps, this.flapping);

  @override
  bool operator ==(Object other) =>
      other is ActiveAlarm &&
      other.id == id &&
      other.text == text &&
      other.sinceMs == sinceMs &&
      other.flaps == flaps &&
      other.flapping == flapping;

  @override
  int get hashCode => Object.hash(id, text, sinceMs, flaps, flapping);
}

class AlarmStatus {
  final List<ActiveAlarm> active;
  final bool silenced;
  const AlarmStatus(this.active, this.silenced);
  static const none = AlarmStatus([], false);

  @override
  bool operator ==(Object other) {
    if (other is! AlarmStatus || other.silenced != silenced || other.active.length != active.length) {
      return false;
    }
    for (var i = 0; i < active.length; i++) {
      if (other.active[i] != active[i]) {
        return false;
      }
    }
    return true;
  }

  @override
  int get hashCode => Object.hash(silenced, Object.hashAll(active));
}

/// alarm_status's answer; anything malformed is skipped, never thrown.
AlarmStatus parseAlarmStatus(Object? m) {
  if (m is! Map) {
    return AlarmStatus.none;
  }
  final out = <ActiveAlarm>[];
  final list = m["active"];
  if (list is List) {
    for (final e in list.take(16)) {
      if (e is! Map) {
        continue;
      }
      final id = e["id"], text = e["text"], since = e["since_ms"], flaps = e["flaps"], flapping = e["flapping"];
      if (id is! String || text is! String || since is! int) {
        continue;
      }
      out.add(ActiveAlarm(id, text, since, flaps is int ? flaps : 0, flapping == true));
    }
  }
  return AlarmStatus(out, m["silenced"] == true && out.isNotEmpty);
}

/// "since 14:03:10 (2 min 5 s)" in the chosen time reference.
String sinceText(int sinceMs, int nowMs, TimeRef r) {
  final t = DateTime.fromMillisecondsSinceEpoch(sinceMs, isUtc: r == TimeRef.utc);
  String two(int x) => x.toString().padLeft(2, "0");
  final s = ((nowMs - sinceMs) / 1000).round().clamp(0, 1 << 31);
  final dur = s < 60 ? "$s s" : (s < 3600 ? tr("{s} min {s2} s", {"s": s ~/ 60, "s2": s % 60}) : "${s ~/ 3600} h ${s % 3600 ~/ 60} min");
  return tr("since {hour}:{minute}:{second}{UTC} ({dur})", {"hour": two(t.hour), "minute": two(t.minute), "second": two(t.second), "UTC": r == TimeRef.utc ? " UTC" : "", "dur": dur});
}

/// The row's detail for one alarm.
String alarmDetail(ActiveAlarm a, int nowMs, TimeRef r) {
  final since = sinceText(a.sinceMs, nowMs, r);
  return a.flapping ? tr("{since}, comes and goes ({flaps} times)", {"since": since, "flaps": a.flaps}) : since;
}
