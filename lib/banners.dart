// Banners that stay until the condition is gone: why the last session ended, and test
// offsets that move the position every app receives.
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';

import 'channels.dart';
import 'connect.dart';
import 'main.dart';
import 'mock_options_logic.dart';
import 'ui_logic.dart';
import 'l10n.dart';

String clockText(int ms) {
  final d = DateTime.fromMillisecondsSinceEpoch(ms);
  return "${d.hour.toString().padLeft(2, '0')}:${d.minute.toString().padLeft(2, '0')}";
}

class LastEndBanner extends StatelessWidget {
  const LastEndBanner({super.key});
  @override
  Widget build(BuildContext context) {
    return ValueListenableBuilder<(String, int)>(
      valueListenable: lastEnd,
      builder: (context, v, _) {
        final (reason, ts) = v;
        if (reason.isEmpty) {
          return const SizedBox.shrink();
        }
        final cs = Theme.of(context).colorScheme;
        return Card(
          color: cs.errorContainer,
          child: ListTile(
            leading: Icon(Icons.link_off, color: cs.onErrorContainer),
            title: Text(trFrom(reason), style: TextStyle(color: cs.onErrorContainer)),
            subtitle: ts > 0 ? Text(tr("at {time}", {"time": clockText(ts)}), style: TextStyle(color: cs.onErrorContainer)) : null,
          ),
        );
      },
    );
  }
}

Map<String, String?> offsetPrefs() => {
      for (final k in const ["mock_lat_offset_meters", "mock_lon_offset_meters", "mock_alt_offset_meters"])
        k: prefService.get(k) as String?,
    };

Future<void> removeOffsets() async {
  for (final k in const ["mock_lat_offset_meters", "mock_lon_offset_meters", "mock_alt_offset_meters"]) {
    await prefService.set(k, "0.0");
  }
  try {
    await setLiveArgs();
  } catch (e) {
    dlog("remove offsets: setLiveArgs failed: $e");
    setLiveArgsTs.value = DateTime.timestamp();
  }
}

class OffsetBanner extends StatelessWidget {
  const OffsetBanner({super.key});
  @override
  Widget build(BuildContext context) {
    return ValueListenableBuilder<DateTime>(
      valueListenable: setLiveArgsTs,
      builder: (context, _, __) {
        if (!offsetsActive(offsetPrefs())) {
          return const SizedBox.shrink();
        }
        final cs = Theme.of(context).colorScheme;
        return Card(
          color: cs.errorContainer,
          child: ListTile(
            leading: Icon(Icons.warning_amber, color: cs.onErrorContainer),
            title: Text(offsetNotice(prefService.get(prefMockSend)), style: TextStyle(color: cs.onErrorContainer)),
            trailing: TextButton(onPressed: removeOffsets, child: Text(tr("Remove offset"))),
          ),
        );
      },
    );
  }
}
