import 'package:bluetooth_gnss/connect.dart';
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:pref/pref.dart';

import 'alarm_view.dart' show AlarmRow;
import 'recording_logic.dart';
import 'ui_logic.dart';
import 'l10n.dart';

class ConnectScreenConnecting extends StatelessWidget {
  const ConnectScreenConnecting({super.key});

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context).textTheme;
    return SingleChildScrollView(
      child: Padding(
        padding: const EdgeInsets.all(24.0),
        child: Column(
          children: [
            // a link lost with auto-reconnect lands here: its alarm must be readable and silenceable
            const AlarmRow(),
            const SizedBox(height: 24),
            const SizedBox(width: 56, height: 56, child: CircularProgressIndicator(strokeWidth: 5)),
            const SizedBox(height: 24),
            ValueListenableBuilder<String>(
              valueListenable: sessionReceiverName,
              builder: (context, name, _) => Text(
                name.isEmpty ? tr("Connecting to your receiver...") : tr("Connecting to {name}...", {"name": name}),
                style: t.headlineSmall,
                textAlign: TextAlign.center,
              ),
            ),
            ValueListenableBuilder<String>(
              valueListenable: connectStatus,
              builder: (context, st, _) => st.startsWith("Link lost")
                  ? Padding(padding: const EdgeInsets.only(top: 12), child: Text(trFrom(st), style: t.bodyLarge, textAlign: TextAlign.center))
                  : const SizedBox.shrink(),
            ),
            // the session's recording stays open over a lost link: said here, where its card is not
            ValueListenableBuilder<RecState>(
              valueListenable: sessionRecording,
              builder: (context, r, _) {
                final line = connectingRecText(r);
                return line == null
                    ? const SizedBox.shrink()
                    : Padding(
                        key: const ValueKey("connecting_recording"),
                        padding: const EdgeInsets.only(top: 12),
                        child: Text(line, style: t.bodyLarge, textAlign: TextAlign.center));
              },
            ),
            // extra connect tries while Bluetooth audio is connected (R39)
            ValueListenableBuilder<bool>(
              valueListenable: sessionAudioRetry,
              builder: (context, on, _) => on
                  ? Padding(
                      padding: const EdgeInsets.only(top: 12),
                      child: Text(tr("Bluetooth audio is connected - trying longer, it can make connecting slow"),
                          key: const ValueKey("connecting_bt_audio"), style: t.bodyLarge, textAlign: TextAlign.center))
                  : const SizedBox.shrink(),
            ),
            // the caster kept over a lost receiver link (WP14): its rows are on the Connected screen only
            ValueListenableBuilder<Map<Object?, Object?>>(
              valueListenable: ntripStatus,
              builder: (context, s, _) => s["kept_away_s"] is int
                  ? Padding(
                      padding: const EdgeInsets.only(top: 12),
                      child: Text(tr("Corrections: the caster stays connected for up to 10 min while the receiver is away."),
                          key: const ValueKey("connecting_caster_kept"), style: t.bodyLarge, textAlign: TextAlign.center))
                  : const SizedBox.shrink(),
            ),
            const SizedBox(height: 12),
            Text(connectingAdvice(sourceShown(PrefService.of(context).get('source'))), style: t.bodyLarge, textAlign: TextAlign.center),
            const SizedBox(height: 24),
            OutlinedButton.icon(
              icon: const Icon(Icons.close),
              label: Text(tr("Cancel")),
              style: OutlinedButton.styleFrom(minimumSize: const Size(200, 48)),
              onPressed: () => disconnect(),
            ),
          ],
        ),
      ),
    );
  }
}
