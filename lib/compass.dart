// The phone's compass on screen (WP15): a thin shell over MainActivity's compass_ui_shell. The
// sensor runs only while a view that shows it is built (counted holds) and the app is in front;
// both options are off by default. Readings are never logged; the declination question carries
// the position to Java only (never the trace).
import 'dart:async';

// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:flutter/foundation.dart' show ValueListenable;
import 'package:flutter/services.dart';
import 'package:pref/pref.dart';

import 'channels.dart';
import 'compass_logic.dart';
import 'l10n.dart';

const compassEvents = EventChannel("com.clearevo.bluetooth_gnss/compass_events");
const prefSkyCompass = "sky_compass";
const prefMapCompass = "map_compass";

/// The sky plot turns with the phone (else north up).
final ValueNotifier<bool> skyCompass = ValueNotifier(false);

/// The full map turns with the phone (heading up by compass).
final ValueNotifier<bool> mapCompass = ValueNotifier(false);

/// What the screen shows: heading of the screen's top, true or magnetic north, the phone's own
/// accuracy word for it; [none] = this phone has no rotation sensor.
class CompassShown {
  final double heading;
  final bool trueNorth;
  final bool lowAccuracy;
  final bool none;
  const CompassShown(this.heading, {this.trueNorth = false, this.lowAccuracy = false, this.none = false});
}

final ValueNotifier<CompassShown?> compassShown = ValueNotifier(null);

void compassPrefsLoad(BasePrefService p) {
  skyCompass.value = p.get(prefSkyCompass) == true;
  mapCompass.value = p.get(prefMapCompass) == true;
}

Future<void> compassSet(BasePrefService p, ValueNotifier<bool> n, String key, bool v) async {
  n.value = v;
  await p.set(key, v);
}

int _holds = 0;
StreamSubscription<dynamic>? _sub;
double? _decl;
bool _declAsking = false;
DateTime? _declAt;
bool _noneLogged = false;

/// The declination is asked again after this long (it moves with the position, slowly).
const Duration declEvery = Duration(minutes: 10);

void compassHold() {
  if (_holds++ > 0) {
    return;
  }
  _sub = compassEvents.receiveBroadcastStream().listen(_onEvent, onError: (Object e) {
    dlog("compass: ${e.runtimeType}"); // no message: one line per hold
  });
}

void compassRelease() {
  if (_holds <= 0 || --_holds > 0) {
    return;
  }
  unawaited(_sub?.cancel());
  _sub = null;
  compassShown.value = null;
}

void _onEvent(dynamic e) {
  final r = compassEventOf(e);
  if (r == null) {
    return;
  }
  if (r.none) {
    if (!_noneLogged) {
      _noneLogged = true;
      dlog("compass: this phone has no rotation vector sensor");
    }
    compassShown.value = const CompassShown(0, none: true);
    return;
  }
  _askDecl();
  final t = trueAzimuth(r.azMag, _decl);
  final o = compassShown.value;
  final h = compassSmooth(o == null || o.none ? null : o.heading, t.az);
  compassShown.value = CompassShown(h, trueNorth: t.trueNorth, lowAccuracy: r.acc <= compassAccLow);
}

void _askDecl() {
  final now = DateTime.now();
  if (_declAsking || (_declAt != null && now.difference(_declAt!) < declEvery)) {
    return;
  }
  final lat = paramMap["lat"]?.value, lon = paramMap["lon"]?.value, alt = paramMap["alt"]?.value;
  if (lat is! num || lon is! num) {
    return; // no position yet: magnetic north, and the view says so
  }
  _declAsking = true;
  _declAt = now;
  unawaited(() async {
    try {
      final d = await methodChannel.invokeMethod<double>("compass_declination", {"lat": lat.toDouble(), "lon": lon.toDouble(), "alt": alt is num ? alt.toDouble() : 0.0});
      _decl = d != null && d.isFinite ? d : null;
    } catch (e) {
      dlog("compass: declination ${e.runtimeType}");
    } finally {
      _declAsking = false;
    }
  }());
}

/// Holds the compass while [on] is true and this widget is built.
class CompassHold extends StatefulWidget {
  final ValueListenable<bool> on;
  final Widget child;
  const CompassHold({super.key, required this.on, required this.child});
  @override
  State<CompassHold> createState() => _CompassHoldState();
}

class _CompassHoldState extends State<CompassHold> {
  bool _held = false;

  bool _shown = true; // false while another page covers this one (its tickers are off)

  void _sync() {
    final want = widget.on.value && _shown;
    if (want && !_held) {
      compassHold();
    } else if (!want && _held) {
      compassRelease();
    }
    _held = want;
  }

  @override
  void initState() {
    super.initState();
    widget.on.addListener(_sync);
    _sync();
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    final shown = TickerMode.valuesOf(context).enabled;
    if (shown != _shown) {
      _shown = shown;
      _sync();
    }
  }

  @override
  void didUpdateWidget(CompassHold old) {
    super.didUpdateWidget(old);
    if (old.on != widget.on) {
      old.on.removeListener(_sync);
      if (_held) {
        compassRelease();
        _held = false;
      }
      widget.on.addListener(_sync);
      _sync();
    }
  }

  @override
  void dispose() {
    widget.on.removeListener(_sync);
    if (_held) {
      compassRelease();
    }
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => widget.child;
}

/// The note under a view that turns with the phone.
String compassNote(CompassShown? c) {
  if (c == null) {
    return tr("Compass: waiting for the phone's sensor.");
  }
  if (c.none) {
    return tr("This phone has no compass sensor: shown north up.");
  }
  final h = headingWhole(c.heading);
  final s = c.trueNorth
      ? tr("Turned with the phone: top of the screen {h} degrees from true north.", {"h": h})
      : tr("Turned with the phone: top of the screen {h} degrees from magnetic north (true north needs a position).", {"h": h});
  return c.lowAccuracy ? "$s ${tr("The phone reports its compass as inaccurate.")}" : s;
}

/// Test hook: forget the declination and counts between tests.
void compassResetForTest() {
  _holds = 0;
  unawaited(_sub?.cancel());
  _sub = null;
  _decl = null;
  _declAt = null;
  _declAsking = false;
  _noneLogged = false;
  compassShown.value = null;
}
