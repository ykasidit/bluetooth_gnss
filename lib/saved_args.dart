// The saved connect settings follow Settings (R15-B1). A Tasker CONNECT, the quick tile, the
// widget and a boot start connect with what the last Connect tap saved: a setting changed since
// ("Start at boot" off, an output closed to the network, a caster removed, recording off, a DEMO
// replay no longer sent to apps) must reach them too, not only the next Connect from the app.
// "Sent to Android" and the alarms already go there with setLiveArgs / set_alarms.
import 'dart:async';
import 'dart:convert';

import 'package:flutter/foundation.dart' show VoidCallback;
import 'package:pref/pref.dart';

import 'app_log.dart';
import 'channels.dart';
import 'connection_reach.dart' show reachArgs;
import 'experimental.dart' show expAllowed;
import 'main.dart' show log_dir;
import 'ntrip_profiles.dart' show ntripArgs;
import 'output_settings.dart' show outputArgs;
import 'recording_logic.dart' show recArgs;
import 'usb_radio_logic.dart' show corrArgs, corrSrcKey;

/// The connect args that come from Settings alone, as connect() sends them: everything but the
/// receiver (only a Connect tap chooses it), "open an app" (the person's own start only) and
/// the "Sent to Android" / alarm values (sent at each change already).
Map<String, Object?> settingsConnectArgs(BasePrefService p, String logDir) {
  final corr = expAllowed("usb_radio", p) ? corrArgs(p.get) : const <String, Object?>{};
  return {
    ...reachArgs(p),
    ...recArgs(p),
    'ntrip_rec': p.get<Object>('ntrip_rec') == true,
    ...outputArgs(p),
    'secure': p.get<Object>('secure') ?? true,
    'device_cep': p.get<Object>('device_cep') ?? "5.0",
    'reconnect': p.get<Object>('reconnect') ?? false,
    'log_bt_rx_log_uri': p.get<Object>('log_bt_rx') == true ? logDir : "",
    'disable_ntrip': p.get<Object>('disable_ntrip') ?? false,
    ...ntripArgs(p.get),
    // not the radio (or its switch is off): said, so a saved radio does not stay (R12 known)
    ...(corr.isEmpty ? const {corrSrcKey: "ntrip"} : corr),
    'autostart': p.get<Object>('autostart') ?? false,
    'demo_mock': p.get<Object>('demo_mock') == true,
  }..remove('open_app');
}

String? _sent; // the args last given to the service, as JSON (compared only, never logged)
bool _busy = false;
bool _again = false;

/// Gives the service the settings' connect args when they differ from the last ones given.
/// Single-flight; a change during a push is pushed after it. Logs no value.
Future<void> pushSavedArgs(BasePrefService p) async {
  if (_busy) {
    _again = true;
    return;
  }
  _busy = true;
  try {
    do {
      _again = false;
      final args = settingsConnectArgs(p, log_dir);
      final text = jsonEncode(args);
      if (text == _sent) {
        continue;
      }
      try {
        final changed = await methodChannel.invokeMethod<Object?>('settings_args', args);
        _sent = text;
        if (changed == true) {
          dlog("saved connect settings updated from Settings");
        }
      } catch (e) {
        logError("settings_args failed: ${e.runtimeType}");
      }
    } while (_again);
  } finally {
    _busy = false;
  }
}

/// Pushes once now (settings changed while the app was closed: a device manager's, an update)
/// and after every change of a stored setting; returns the remover.
VoidCallback followSettings(BasePrefService p) {
  bool queued = false;
  void changed() {
    if (queued) {
      return;
    }
    queued = true; // several settings stored in one turn (a profile, an import) are one push
    scheduleMicrotask(() {
      queued = false;
      unawaited(pushSavedArgs(p));
    });
  }

  p.addListener(changed);
  changed();
  return () => p.removeListener(changed);
}

/// For tests: forget what was sent.
void savedArgsReset() {
  _sent = null;
  _busy = false;
  _again = false;
}
