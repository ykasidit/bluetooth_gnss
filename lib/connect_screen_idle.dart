import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/main.dart';
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';

import 'alarm_view.dart' show AlarmRow;
import 'banners.dart';
import 'channels.dart';
import 'mock_guide.dart';
import 'mock_options.dart' show MockOptionsBanner;
import 'mock_options_logic.dart';
import 'receiver_picker.dart';
import 'ui_logic.dart';
import 'l10n.dart';
import 'a11y_text.dart';
import 'text_fit.dart';

class ConnectScreenIdle extends StatelessWidget {
  const ConnectScreenIdle({super.key});

  @override
  Widget build(BuildContext context) {
    return SingleChildScrollView(
        child: Padding(
      padding: const EdgeInsets.all(12.0),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          const AlarmRow(),
          const LastEndBanner(),
          const OffsetBanner(),
          const MockOptionsBanner(),
          const ConnectCard(),
          const SizedBox(height: 8),
          const ChecklistCard(),
          ValueListenableBuilder<String>(
            valueListenable: selectedReceiverName,
            builder: (context, name, _) => isGarminGlo(name) ? const GarminGloTips() : const SizedBox.shrink(),
          ),
        ],
      ),
    ));
  }
}

/// The status in words and the one button that moves the person on.
class ConnectCard extends StatelessWidget {
  const ConnectCard({super.key});

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context).textTheme;
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: ListenableBuilder(
          listenable: Listenable.merge([connectState, checklist, selectedReceiverName, connectStatus, idleSend]),
          builder: (context, _) {
            final state = connectState.value;
            final name = selectedReceiverName.value;
            final receiverOpen = checklist.value.any((r) => r.id == CheckId.receiver && r.mark == CheckMark.todo);
            String? label;
            if (state == ConnectState.ReadyToConnect) {
              label = name.isEmpty ? tr("Connect") : tr("Connect to {name}", {"name": name});
            } else if (state == ConnectState.PendingRequirements && receiverOpen) {
              label = tr("Choose receiver and connect");
            }
            return Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                PhraseText(shownPhrases(trFrom(connectStatus.value)), style: t.titleMedium),
                const SizedBox(height: 12),
                FilledButton.icon(
                  icon: const Icon(Icons.link),
                  label: Text(label ?? tr("Connect")),
                  style: FilledButton.styleFrom(minimumSize: const Size.fromHeight(52)),
                  onPressed: label == null
                      ? null
                      : () async {
                          try {
                            await onConnectTap(() => pickReceiver(context));
                          } catch (e) {
                            dlog("connect tap: $e");
                            connectRefused("$e");
                          }
                        },
                ),
                if (state == ConnectState.ReadyToConnect) ...[
                  const SizedBox(height: 12),
                  MockWarning(kind: idleSend.value),
                ],
              ],
            );
          },
        ),
      ),
    );
  }
}

class MockWarning extends StatelessWidget {
  /// idleSendKind(): what the session Connect would start gives other apps.
  final String kind;
  const MockWarning({super.key, this.kind = "sends"});
  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context).textTheme;
    if (kind != "sends") {
      // no "only while connected" promise: this session sends other apps nothing (R8-A2)
      return Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
        Icon(Icons.info_outline, color: Theme.of(context).colorScheme.tertiary),
        const SizedBox(width: 16),
        Expanded(child: Text(idleNoSendText(kind), style: t.bodyMedium)),
      ]);
    }
    return ExpansionTile(
      tilePadding: EdgeInsets.zero,
      leading: Icon(Icons.info_outline, color: Theme.of(context).colorScheme.tertiary),
      title: Text(tr("Other apps get a position only while this app is connected."), style: t.bodyMedium),
      subtitle: Text(tr("Why?"), style: t.bodySmall?.copyWith(color: Theme.of(context).colorScheme.primary)),
      children: [
        Text(
          tr("• While Bluetooth GNSS is the mock location app, most apps get location only while it is connected to your receiver.\n• When disconnected, the internal GPS won't work for most apps.\n• To restore normal GPS, open Developer options > Select mock location app > None."),
          style: t.bodyMedium,
        ),
        Align(
          alignment: Alignment.centerLeft,
          child: TextButton(
            onPressed: () => openSystem('open_phone_developer_settings'),
            child: Text(tr("Open Developer options")),
          ),
        ),
      ],
    );
  }
}

/// The four setup steps with a mark, a word, and the action for the open one.
class ChecklistCard extends StatelessWidget {
  const ChecklistCard({super.key});

  @override
  Widget build(BuildContext context) {
    return ValueListenableBuilder<List<CheckRow>>(
      valueListenable: checklist,
      builder: (context, rows, _) {
        if (rows.isEmpty) {
          return const SizedBox.shrink();
        }
        final t = Theme.of(context).textTheme;
        return Card(
          child: Padding(
            padding: const EdgeInsets.fromLTRB(12, 12, 12, 4),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Text(tr("Setup"), style: t.titleMedium),
                const SizedBox(height: 4),
                for (var i = 0; i < rows.length; i++) _row(context, i + 1, rows[i]),
              ],
            ),
          ),
        );
      },
    );
  }

  Widget _row(BuildContext context, int n, CheckRow r) {
    final t = Theme.of(context).textTheme;
    final cs = Theme.of(context).colorScheme;
    final (IconData icon, Color color, String word) = switch (r.mark) {
      CheckMark.done => (Icons.check_circle, statusColors(context).ok, tr("done")),
      CheckMark.todo => (Icons.error, cs.error, tr("to do")),
      CheckMark.notYet => (Icons.radio_button_unchecked, cs.outline, tr("not yet")),
    };
    final actions = r.mark == CheckMark.todo ? _actions(context, r) : _doneActions(context, r);
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 6),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          ExcludeSemantics(child: Icon(icon, color: color, size: 28)),
          const SizedBox(width: 10),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                // TalkBack: one node with the step's state, then its own buttons
                Semantics(
                  container: true,
                  label: checkRowSpoken(n, r.title, word, r.detail),
                  excludeSemantics: true,
                  child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                    // Japanese breaks between phrases, never before one last character (R16-A1)
                    PhraseText([for (final (i, s) in shownPhrases(r.title).indexed) i == 0 ? "$n. $s" : s], style: t.bodyLarge),
                    if (r.detail.isNotEmpty) Text(r.detail, style: t.bodyMedium),
                  ]),
                ),
                if (r.id == CheckId.permissions && r.mark == CheckMark.todo) const PermissionExplainer(),
                if (actions.isNotEmpty) Wrap(spacing: 8, children: actions),
              ],
            ),
          ),
        ],
      ),
    );
  }

  List<Widget> _actions(BuildContext context, CheckRow r) {
    switch (r.id) {
      case CheckId.permissions:
        final blocked = r.blocked;
        return [
          if (!blocked)
            FilledButton(onPressed: () => requestPermissions(), child: Text(tr("Allow"))),
          OutlinedButton(onPressed: () => openSystem('open_app_settings'), child: Text(tr("Open app settings"))),
        ];
      case CheckId.bluetooth:
        return [
          FilledButton(
              onPressed: () async {
                if (!await openSystem('request_enable_bluetooth')) {
                  await openSystem('open_phone_blueooth_settings');
                }
              },
              child: Text(tr("Turn on"))),
          OutlinedButton(onPressed: () => pickReceiver(context), child: Text(tr("Use USB or network"))),
        ];
      case CheckId.receiver:
        final none = r.blocked;
        final bt = sourceOf(prefService.get('source')) == "bt";
        return [
          FilledButton(onPressed: () => pickReceiver(context), child: Text(tr("Choose"))),
          if (bt && none)
            FilledButton(onPressed: () => openSystem('open_phone_blueooth_settings'), child: Text(tr("Pair a receiver")))
          else if (bt)
            OutlinedButton(onPressed: () => openSystem('open_phone_blueooth_settings'), child: Text(tr("Pair a receiver"))),
        ];
      case CheckId.mock:
        return [
          FilledButton(
              onPressed: () => Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => const MockGuideScreen(), settings: const RouteSettings(name: "MockGuideScreen"))),
              child: Text(tr("Show me how"))),
        ];
      case CheckId.battery:
        return [
          OutlinedButton(onPressed: () => openSystem('open_battery_optimization_settings'), child: Text(tr("Open battery settings"))),
        ];
    }
  }

  List<Widget> _doneActions(BuildContext context, CheckRow r) {
    if (r.mark == CheckMark.done && r.id == CheckId.receiver && !r.title.contains("broadcast")) {
      return [TextButton(onPressed: () => pickReceiver(context), child: Text(tr("Change")))];
    }
    return const [];
  }
}

/// Why each permission, before Android's own dialog.
class PermissionExplainer extends StatelessWidget {
  const PermissionExplainer({super.key});
  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context).textTheme;
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 6),
      child: Text(
        tr("• Nearby devices: to talk to a Bluetooth receiver.\n• Location: Android requires it for an app that provides location to other apps. This app reads your phone's own position only if you choose \"The phone's position\" as the position sent to a corrections caster.\n• Notifications (optional): to show the connection status."),
        style: t.bodyMedium,
      ),
    );
  }
}

/// From Garmin's GLO 2 manual: the lights and the automatic power-off.
class GarminGloTips extends StatelessWidget {
  const GarminGloTips({super.key});
  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context).textTheme;
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          Text(tr("Garmin GLO tips"), style: t.titleMedium),
          const SizedBox(height: 6),
          Text(
            tr("• Blue light flashing slowly: waiting for this device. Solid blue: connected.\n• Green light flashing: searching for satellites. Solid green: position fix.\n• The GLO switches itself off after several minutes without a connection. Switch it on just before you tap Connect.\n(From Garmin's GLO 2 manual.)"),
            style: t.bodyMedium,
          ),
        ]),
      ),
    );
  }
}
