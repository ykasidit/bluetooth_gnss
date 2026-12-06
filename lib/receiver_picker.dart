// The receiver list: likely GPS receivers first, then the other paired devices, then a way
// to pair a new one. Used from the Connect button, the checklist and Settings.
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';

import 'channels.dart';
import 'connect.dart';
import 'main.dart';
import 'ui_logic.dart';

/// Shows the list; saves and returns the chosen address (null when dismissed).
Future<String?> pickReceiver(BuildContext context) async {
  final addr = await showModalBottomSheet<String>(
    context: context,
    isScrollControlled: true,
    showDragHandle: true,
    builder: (context) => const ReceiverPicker(),
  );
  if (addr != null && addr.isNotEmpty) {
    await prefService.set('target_bdaddr', addr);
    connectSelectedDevice.value = await getSelectedBdSummary(prefService);
    dlog("receiver chosen"); // no address in the trace
  }
  return addr;
}

class ReceiverPicker extends StatefulWidget {
  const ReceiverPicker({super.key});
  @override
  State<ReceiverPicker> createState() => _ReceiverPickerState();
}

class _ReceiverPickerState extends State<ReceiverPicker> {
  @override
  void initState() {
    super.initState();
    _refresh();
  }

  Future<void> _refresh() async {
    final l = await getPairedDevices();
    if (mounted) {
      pairedDevices.value = l;
    }
  }

  @override
  Widget build(BuildContext context) {
    final last = getSelectedBdaddr(prefService);
    return ValueListenableBuilder<List<PairedDevice>>(
      valueListenable: pairedDevices,
      builder: (context, all, _) {
        final (likely, other) = sortPaired(all, last);
        final t = Theme.of(context).textTheme;
        Widget tile(PairedDevice d, bool receiver) => ListTile(
              leading: Icon(receiver ? Icons.satellite_alt : Icons.bluetooth),
              title: Text(d.name),
              subtitle: Text(d.addr == last ? "Last used - ${shortAddr(d.addr)}" : shortAddr(d.addr)),
              onTap: () => Navigator.pop(context, d.addr),
            );
        return SafeArea(
          child: ConstrainedBox(
            constraints: BoxConstraints(maxHeight: MediaQuery.of(context).size.height * 0.8),
            child: ListView(
              shrinkWrap: true,
              children: [
                Padding(
                  padding: const EdgeInsets.fromLTRB(16, 0, 16, 8),
                  child: Text("Choose your GPS receiver", style: t.titleLarge),
                ),
                if (all.isEmpty)
                  const Padding(
                    padding: EdgeInsets.symmetric(horizontal: 16, vertical: 8),
                    child: Text("No paired Bluetooth devices yet. Switch the receiver on, then pair it in Android's Bluetooth settings."),
                  ),
                if (likely.isNotEmpty) ...[
                  _header(context, "Likely GPS receivers"),
                  for (final d in likely) tile(d, true),
                ],
                if (other.isNotEmpty) ...[
                  _header(context, "Other paired devices"),
                  for (final d in other) tile(d, false),
                ],
                const Divider(),
                ListTile(
                  leading: const Icon(Icons.add),
                  title: const Text("Not listed? Pair a new receiver"),
                  subtitle: const Text("Opens Android's Bluetooth settings. Come back here when it is paired."),
                  onTap: () async {
                    await openSystem('open_phone_blueooth_settings');
                  },
                ),
                ListTile(
                  leading: const Icon(Icons.refresh),
                  title: const Text("Refresh the list"),
                  onTap: _refresh,
                ),
              ],
            ),
          ),
        );
      },
    );
  }

  Widget _header(BuildContext context, String s) => Padding(
        padding: const EdgeInsets.fromLTRB(16, 12, 16, 4),
        child: Text(s, style: Theme.of(context).textTheme.labelLarge?.copyWith(color: Theme.of(context).colorScheme.primary)),
      );
}
