// The receiver list: a source choice (Bluetooth; USB and Network as beta), then for Bluetooth
// likely GPS receivers first, the other paired devices, a way to pair a new one; for USB the
// attached devices; for Network a host and port. Used from the Connect button, the checklist
// and Settings.
import 'dart:async';

// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';

import 'channels.dart';
import 'connect.dart';
import 'connection_reach.dart';
import 'experimental.dart';
import 'main.dart';
import 'ui_logic.dart';
import 'l10n.dart';
import 'text_fit.dart';

/// Shows the picker; saves the choice and returns it (a Bluetooth address, or "usb" / "tcp"
/// after those were saved by the picker), null when dismissed.
Future<String?> pickReceiver(BuildContext context) async {
  final addr = await showModalBottomSheet<String>(
    context: context,
    isScrollControlled: true,
    showDragHandle: true,
    builder: (context) => const ReceiverPicker(),
  );
  if (addr != null && addr.isNotEmpty) {
    if (addr != "usb" && addr != "tcp" && addr != "serial" && addr != demoSourceId) {
      await prefService.set('source', "bt");
      await prefService.set('target_bdaddr', addr);
    }
    connectSelectedDevice.value = await getSelectedBdSummary(prefService);
    dlog("receiver chosen, source ${sourceOf(prefService.get('source'))}"); // no address in the trace
  }
  return addr;
}

class ReceiverPicker extends StatefulWidget {
  const ReceiverPicker({super.key});
  @override
  State<ReceiverPicker> createState() => _ReceiverPickerState();
}

class _ReceiverPickerState extends State<ReceiverPicker> {
  late String _source = _startSource();

  // a saved USB / Network choice whose experimental switch is off opens on Bluetooth
  static String _startSource() {
    final s = sourceOf(prefService.get('source'));
    return sourceIds.contains(s) && _sourceAllowed(s) ? s : "bt";
  }

  static bool _sourceAllowed(String id) {
    final f = expFeatureOfSource(id);
    return f == null || expAllowed(f, prefService);
  }

  @override
  void initState() {
    super.initState();
    _refresh();
  }

  // one chip per source, wrapped onto the lines they need: four labels in one row were scaled
  // down to a few pixels at 360 dp with large text (R13-A1)
  Widget _sourceChoice() => Padding(
        padding: const EdgeInsets.fromLTRB(16, 0, 16, 8),
        child: Wrap(spacing: 8, runSpacing: 4, children: [
          for (final id in sourceIds)
            ChoiceChip(
              key: ValueKey('source_$id'),
              showCheckmark: false,
              selected: _source == id,
              onSelected: _sourceAllowed(id) ? (_) => setState(() => _source = id) : null,
              label: Row(mainAxisSize: MainAxisSize.min, children: [
                Flexible(child: Text(sourceLabels[id]!, overflow: TextOverflow.visible)),
                if (betaSources.contains(id)) ...[
                  const SizedBox(width: 4),
                  Text(tr("BETA"), maxLines: 1, style: TextStyle(fontSize: 9, fontWeight: FontWeight.w700, color: Theme.of(context).colorScheme.tertiary)),
                ],
              ]),
            ),
        ]),
      );

  /// Under the source choice while USB or Network is off.
  Widget _sourcesOffLine() => sourceIds.every(_sourceAllowed)
      ? const SizedBox.shrink()
      : Padding(
          padding: const EdgeInsets.fromLTRB(16, 0, 16, 8),
          child: Text(tr("USB, Network and Serial port receivers are experimental. Turn them on in Settings > Experimental features."),
              key: const ValueKey('exp_sources_off'), style: Theme.of(context).textTheme.bodySmall),
        );

  Future<void> _refresh() async {
    final l = await getPairedDevices();
    if (mounted) {
      pairedDevices.value = l;
    }
  }

  @override
  Widget build(BuildContext context) {
    if (_source != "bt") {
      final t = Theme.of(context).textTheme;
      return SafeArea(
        child: SingleChildScrollView(
          padding: EdgeInsets.only(bottom: MediaQuery.of(context).viewInsets.bottom),
          child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, mainAxisSize: MainAxisSize.min, children: [
            Padding(padding: const EdgeInsets.fromLTRB(16, 0, 16, 8), child: Text(tr("Choose your receiver"), style: t.titleLarge)),
            _sourceChoice(),
            _sourcesOffLine(),
            const BetaNote(),
            if (_source == "usb")
              const UsbPicker()
            else if (_source == "serial")
              const SerialPicker()
            else
              const TcpPicker(),
          ]),
        ),
      );
    }
    final last = getSelectedBdaddr(prefService);
    return ValueListenableBuilder<List<PairedDevice>>(
      valueListenable: pairedDevices,
      builder: (context, all, _) {
        final (likely, other) = sortPaired(all, last);
        final t = Theme.of(context).textTheme;
        final bleOn = expAllowed("ble", prefService);
        final raceBoxOn = expAllowed("racebox", prefService);
        Widget tile(PairedDevice d, bool receiver) {
          final addr = d.addr == last ? tr("Last used - {addr}", {"addr": shortAddr(d.addr)}) : shortAddr(d.addr);
          // a Bluetooth LE receiver (LE only, or a Qstarz) while that experimental feature is off
          final bleOff = !bleOn && usesBle(name: d.name, btType: d.type, scanned: false);
          // a RaceBox sends its position only as its binary message (experimental "racebox")
          final raceOff = !raceBoxOn && isRaceBoxName(d.name);
          final off = bleOff || raceOff;
          final why = bleOff
              ? tr("Bluetooth LE: experimental, turned off. Turn it on in Settings > Experimental features.")
              : tr("RaceBox: experimental, turned off. Turn it on in Settings > Experimental features.");
          return ListTile(
            leading: Icon(receiver ? Icons.satellite_alt : Icons.bluetooth),
            title: Text(d.name),
            subtitle: Text(off ? "$addr\n$why" : addr),
            enabled: !off,
            onTap: off ? null : () => Navigator.pop(context, d.addr),
          );
        }
        return SafeArea(
          child: ConstrainedBox(
            constraints: BoxConstraints(maxHeight: MediaQuery.of(context).size.height * 0.8),
            child: ListView(
              shrinkWrap: true,
              children: [
                Padding(
                  padding: const EdgeInsets.fromLTRB(16, 0, 16, 8),
                  child: Text(tr("Choose your receiver"), style: t.titleLarge),
                ),
                _sourceChoice(),
                _sourcesOffLine(),
                if (all.isEmpty)
                  Padding(
                    padding: EdgeInsets.symmetric(horizontal: 16, vertical: 8),
                    child: Text(tr("No paired Bluetooth devices yet. Switch the receiver on, then pair it in Android's Bluetooth settings.")),
                  ),
                if (likely.isNotEmpty) ...[
                  _header(context, tr("Likely GPS receivers")),
                  for (final d in likely) tile(d, true),
                ],
                if (other.isNotEmpty) ...[
                  _header(context, tr("Other paired devices")),
                  for (final d in other) tile(d, false),
                ],
                const Divider(),
                ListTile(
                  leading: const Icon(Icons.add),
                  title: Text(tr("Not listed? Pair a new receiver")),
                  subtitle: Text(tr("Opens Android's Bluetooth settings. Come back here when it is paired.")),
                  onTap: () async {
                    await openSystem('open_phone_blueooth_settings');
                  },
                ),
                ListTile(
                  leading: const Icon(Icons.refresh),
                  title: Text(tr("Refresh the list")),
                  onTap: _refresh,
                ),
                const Divider(),
                if (bleOn)
                  BleScanSection(paired: {for (final d in all) d.addr})
                else
                  ListTile(
                    key: const ValueKey('exp_ble_scan_off'),
                    enabled: false,
                    leading: const Icon(Icons.bluetooth_searching),
                    title: Text(tr("Scan for Bluetooth LE receivers")),
                    subtitle: Text(expOffHint),
                  ),
                const Divider(),
                const DemoPickerTile(),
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

/// The beta sources are new and untested on real devices: said plainly.
class BetaNote extends StatelessWidget {
  const BetaNote({super.key});
  @override
  Widget build(BuildContext context) => Padding(
        padding: const EdgeInsets.fromLTRB(16, 4, 16, 8),
        child: Text(
          tr("Beta: new in this version and not yet tested with many receivers. If it does not work with yours, please report it (Menu > Report an issue)."),
          style: Theme.of(context).textTheme.bodySmall,
        ),
      );
}

/// Attached USB devices; a tap asks Android for permission when needed, then saves the choice.
class UsbPicker extends StatefulWidget {
  const UsbPicker({super.key});
  @override
  State<UsbPicker> createState() => _UsbPickerState();
}

class _UsbPickerState extends State<UsbPicker> {
  List<Map<String, dynamic>>? _devs;
  String _baud = (prefService.get('usb_baud') ?? "$defaultUsbBaud").toString();
  String _msg = "";

  @override
  void initState() {
    super.initState();
    unawaited(_refresh());
  }

  Future<void> _refresh() async {
    final l = await listUsbDevices();
    if (mounted) {
      setState(() => _devs = l);
    }
  }

  String _name(Map<String, dynamic> d) {
    final p = d["product_name"];
    return p is String && p.trim().isNotEmpty ? p.trim() : tr("USB device");
  }

  Future<void> _choose(Map<String, dynamic> d) async {
    final name = (d["name"] ?? "").toString();
    final ports = d["ports"] is int ? d["ports"] as int : 1;
    var port = 0;
    if (ports > 1) {
      final last = int.tryParse("${prefService.get('usb_port') ?? ""}") ?? 0;
      final p = await askUsbPort(context, ports, last);
      if (p == null || !mounted) {
        return;
      }
      port = p;
    }
    if (d["has_permission"] != true) {
      setState(() => _msg = tr("Allow access in Android's dialog..."));
      final ok = await requestUsbPermission(name);
      if (!mounted) {
        return;
      }
      if (!ok) {
        setState(() => _msg = tr("Android did not allow access to this device."));
        return;
      }
    }
    await prefService.set('source', "usb");
    await prefService.set('usb_device_name', name);
    await prefService.set('usb_vendor_id', "${d["vendor_id"] ?? ""}");
    await prefService.set('usb_product_id', "${d["product_id"] ?? ""}");
    await prefService.set('usb_product_name', _name(d));
    await prefService.set('usb_baud', _baud);
    await prefService.set('usb_port', "$port");
    if (mounted) {
      Navigator.pop(context, "usb");
    }
  }

  @override
  Widget build(BuildContext context) {
    final devs = _devs;
    return Column(crossAxisAlignment: CrossAxisAlignment.stretch, mainAxisSize: MainAxisSize.min, children: [
      Padding(
        padding: const EdgeInsets.symmetric(horizontal: 16),
        child: DropdownButtonFormField<String>(
          initialValue: usbBauds.map((b) => "$b").contains(_baud) ? _baud : "$defaultUsbBaud",
          decoration: InputDecoration(labelText: tr("Baud rate"), helperText: tr("From the receiver's manual (often 9600 or 115200)")),
          items: [for (final b in usbBauds) DropdownMenuItem(value: "$b", child: choiceText("$b"))],
          onChanged: (v) => setState(() => _baud = v ?? "$defaultUsbBaud"),
        ),
      ),
      const SizedBox(height: 8),
      if (devs == null)
        ListTile(title: Text(tr("Looking for USB devices...")))
      else if (devs.isEmpty)
        ListTile(
          leading: Icon(Icons.usb_off),
          title: Text(tr("No USB device found")),
          subtitle: Text(tr("Plug the receiver in (a USB OTG adapter may be needed), then refresh.")),
        ),
      for (final d in devs ?? const <Map<String, dynamic>>[])
        ListTile(
          leading: const Icon(Icons.usb),
          title: Text(_name(d)),
          subtitle: Text(usbDeviceSubtitle(d)),
          onTap: () => _choose(d),
        ),
      if (_msg.isNotEmpty) Padding(padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 4), child: Text(_msg)),
      ListTile(leading: const Icon(Icons.refresh), title: Text(tr("Refresh the list")), onTap: _refresh),
    ]);
  }
}

/// A receiver that streams NMEA over TCP (a Wi-Fi bridge, a base station, a PC).
class TcpPicker extends StatefulWidget {
  const TcpPicker({super.key});
  @override
  State<TcpPicker> createState() => _TcpPickerState();
}

class _TcpPickerState extends State<TcpPicker> {
  late final TextEditingController _host = TextEditingController(text: (prefService.get('tcp_host') ?? "").toString());
  late final TextEditingController _port = TextEditingController(text: (prefService.get('tcp_port') ?? "").toString());
  String? _err;

  @override
  void dispose() {
    _host.dispose();
    _port.dispose();
    super.dispose();
  }

  Future<void> _use() async {
    final e = tcpError(_host.text, _port.text);
    if (e != null) {
      setState(() => _err = e);
      return;
    }
    await prefService.set('source', "tcp");
    await prefService.set('tcp_host', _host.text.trim());
    await prefService.set('tcp_port', _port.text.trim());
    if (mounted) {
      Navigator.pop(context, "tcp");
    }
  }

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 0, 16, 16),
      child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, mainAxisSize: MainAxisSize.min, children: [
        Text(tr("A receiver or bridge that sends NMEA over TCP on your network.")),
        TextField(
          controller: _host,
          decoration: InputDecoration(labelText: tr("Address"), hintText: "192.168.4.1"),
          keyboardType: TextInputType.url,
          autocorrect: false,
        ),
        TextField(
          controller: _port,
          decoration: InputDecoration(labelText: tr("Port"), errorText: _err),
          keyboardType: TextInputType.number,
        ),
        const SizedBox(height: 12),
        FilledButton(onPressed: _use, child: Text(tr("Use this receiver"))),
      ]),
    );
  }
}

/// A serial port of this device (/dev/tty*: a car head unit's GPS port, an industrial tablet's
/// RS-232). Experimental: most phones and tablets do not let apps open one, and the list says so.
class SerialPicker extends StatefulWidget {
  const SerialPicker({super.key});
  @override
  State<SerialPicker> createState() => _SerialPickerState();
}

class _SerialPickerState extends State<SerialPicker> {
  List<Map<String, dynamic>>? _ports;
  late final TextEditingController _path = TextEditingController(text: (prefService.get('serial_path') ?? "").toString());
  String _baud = (prefService.get('serial_baud') ?? "$defaultSerialBaud").toString();
  String? _err;

  @override
  void initState() {
    super.initState();
    unawaited(_refresh());
  }

  @override
  void dispose() {
    _path.dispose();
    super.dispose();
  }

  Future<void> _refresh() async {
    final l = await listSerialPorts();
    if (mounted) {
      setState(() => _ports = l);
    }
  }

  Future<void> _use() async {
    final p = _path.text.trim();
    if (!serialPathOk(p)) {
      setState(() => _err = tr("Enter a port such as /dev/ttyS1 (letters, digits, _ - . only)"));
      return;
    }
    await prefService.set('source', "serial");
    await prefService.set('serial_path', p);
    await prefService.set('serial_baud', _baud);
    if (mounted) {
      Navigator.pop(context, "serial");
    }
  }

  @override
  Widget build(BuildContext context) {
    final ports = _ports;
    final t = Theme.of(context).textTheme;
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 0, 16, 16),
      child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, mainAxisSize: MainAxisSize.min, children: [
        Text(tr("A receiver wired to a serial port of this device, such as a car head unit's GPS port. Most phones and tablets do not let apps open a serial port: then connecting says why.")),
        const SizedBox(height: 8),
        if (ports == null)
          Text(tr("Looking for serial ports..."), style: t.bodyMedium)
        else if (ports.isEmpty)
          Text(tr("No serial port found on this device."), style: t.bodyMedium),
        for (final d in ports ?? const <Map<String, dynamic>>[])
          ListTile(
            key: ValueKey('serial_${d["path"]}'),
            contentPadding: EdgeInsets.zero,
            leading: const Icon(Icons.settings_input_component),
            title: Text("${d["path"] ?? ""}"),
            subtitle: Text(d["open_to_apps"] == true ? tr("Apps may open it") : tr("Not open to apps on this device")),
            onTap: () => setState(() {
              _path.text = "${d["path"] ?? ""}";
              _err = null;
            }),
          ),
        TextField(
          key: const ValueKey('serial_path'),
          controller: _path,
          decoration: InputDecoration(labelText: tr("Serial port"), hintText: serialHint, errorText: _err),
          keyboardType: TextInputType.url,
          autocorrect: false,
        ),
        DropdownButtonFormField<String>(
          initialValue: serialBauds.map((b) => "$b").contains(_baud) ? _baud : "$defaultSerialBaud",
          decoration: InputDecoration(labelText: tr("Baud rate"), helperText: tr("From the receiver's manual (often 9600 or 115200)")),
          items: [for (final b in serialBauds) DropdownMenuItem(value: "$b", child: choiceText("$b"))],
          onChanged: (v) => setState(() => _baud = v ?? "$defaultSerialBaud"),
        ),
        const SizedBox(height: 12),
        // wraps rather than overflows on a 360 dp phone with large text
        Wrap(alignment: WrapAlignment.spaceBetween, spacing: 8, runSpacing: 8, children: [
          TextButton.icon(onPressed: _refresh, icon: const Icon(Icons.refresh), label: Text(tr("Refresh the list"))),
          FilledButton(key: const ValueKey('serial_use'), onPressed: _use, child: Text(tr("Use this receiver"))),
        ]),
      ]),
    );
  }
}
