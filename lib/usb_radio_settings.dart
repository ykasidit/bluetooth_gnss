// Settings > Corrections: take corrections from a USB serial radio instead of NTRIP (WP16,
// experimental usb_radio). Greyed out with the way to turn it on while the feature is off.
import 'dart:async';

// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:pref/pref.dart';

import 'channels.dart';
import 'connection_reach.dart' show usbDeviceSubtitle;
import 'experimental.dart';
import 'l10n.dart';
import 'ui_logic.dart';
import 'usb_radio_logic.dart';
import 'text_fit.dart';

class UsbRadioSettings extends StatelessWidget {
  const UsbRadioSettings({super.key});

  @override
  Widget build(BuildContext context) => ExpListen(builder: (context, p) => _UsbRadioBody(p: p));
}

class _UsbRadioBody extends StatefulWidget {
  final BasePrefService p;
  const _UsbRadioBody({required this.p});
  @override
  State<_UsbRadioBody> createState() => _UsbRadioBodyState();
}

class _UsbRadioBodyState extends State<_UsbRadioBody> {
  BasePrefService get _p => widget.p;

  Future<void> _set(String k, Object v) async {
    await _p.set(k, v);
    if (mounted) {
      setState(() {});
    }
  }

  Future<void> _choose() async {
    final d = await showModalBottomSheet<Map<String, dynamic>>(
      context: context,
      isScrollControlled: true,
      showDragHandle: true,
      builder: (context) => const _RadioDevicePicker(),
    );
    if (d == null || !mounted) {
      return;
    }
    final name = (d["name"] ?? "").toString();
    if (d["has_permission"] != true && !await requestUsbPermission(name)) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(tr("Android did not allow access to this device."))));
      }
      return;
    }
    final prod = d["product_name"];
    await _p.set(radioNameKey, name);
    await _p.set(radioVidKey, "${d["vendor_id"] ?? ""}");
    await _p.set(radioPidKey, "${d["product_id"] ?? ""}");
    await _p.set(radioProductKey, prod is String && prod.trim().isNotEmpty ? prod.trim() : tr("USB radio"));
    await _p.set(radioPortKey, "0");
    dlog("usb radio chosen"); // no device name in the trace
    if (mounted) {
      setState(() {});
    }
  }

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context).textTheme;
    if (!expAllowed("usb_radio", _p)) {
      return ListTile(
        key: const ValueKey('usb_radio_off'),
        enabled: false,
        leading: const Icon(Icons.settings_input_antenna),
        title: Text(tr("Corrections from a USB serial radio")),
        subtitle: Text(expOffHint),
      );
    }
    final on = (_p.get<Object>(corrSrcKey) ?? "").toString() == corrSrcRadio;
    final label = radioLabel(_p.get<Object>);
    final baud = (_p.get<Object>(radioBaudKey) ?? "$defaultRadioBaud").toString();
    return Column(crossAxisAlignment: CrossAxisAlignment.stretch, mainAxisSize: MainAxisSize.min, children: [
      SwitchListTile(
        key: const ValueKey('usb_radio_on'),
        secondary: const Icon(Icons.settings_input_antenna),
        title: Text(tr("Corrections from a USB serial radio")),
        subtitle: Text(tr("RTCM from a radio modem on a second USB port goes to the receiver. NTRIP is not used while this is on. Experimental: not yet tested by the developer with a real radio.")),
        value: on,
        onChanged: (v) => unawaited(_set(corrSrcKey, v ? corrSrcRadio : "ntrip")),
      ),
      if (on) ...[
        ListTile(
          key: const ValueKey('usb_radio_choose'),
          contentPadding: const EdgeInsets.only(left: 32, right: 16),
          leading: const Icon(Icons.usb),
          title: Text(label.isEmpty ? tr("Choose the radio") : label),
          subtitle: Text(label.isEmpty ? tr("No radio chosen yet: corrections will not start") : tr("Tap to choose another")),
          onTap: _choose,
        ),
        Padding(
          padding: const EdgeInsets.fromLTRB(32, 0, 16, 8),
          child: DropdownButtonFormField<String>(
            key: const ValueKey('usb_radio_baud'),
            initialValue: usbBauds.map((b) => "$b").contains(baud) ? baud : "$defaultRadioBaud",
            decoration: InputDecoration(labelText: tr("Baud rate"), helperText: tr("From the radio's manual")),
            items: [for (final b in usbBauds) DropdownMenuItem(value: "$b", child: choiceText("$b"))],
            onChanged: (v) => unawaited(_set(radioBaudKey, v ?? "$defaultRadioBaud")),
          ),
        ),
        Padding(
          padding: const EdgeInsets.fromLTRB(32, 0, 16, 8),
          child: Text(tr("Applies from the next connection."), style: t.bodySmall),
        ),
      ],
    ]);
  }
}

/// The attached USB devices; the receiver's own one is marked and cannot be chosen.
class _RadioDevicePicker extends StatefulWidget {
  const _RadioDevicePicker();
  @override
  State<_RadioDevicePicker> createState() => _RadioDevicePickerState();
}

class _RadioDevicePickerState extends State<_RadioDevicePicker> {
  List<Map<String, dynamic>>? _devs;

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

  @override
  Widget build(BuildContext context) {
    final p = PrefService.of(context, listen: false);
    final rx = sourceOf(p.get('source')) == "usb" ? (p.get<Object>('usb_device_name') ?? "").toString() : "";
    final devs = _devs;
    return SafeArea(
      child: ListView(shrinkWrap: true, children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(16, 0, 16, 8),
          child: Text(tr("Choose the radio"), style: Theme.of(context).textTheme.titleLarge),
        ),
        if (devs == null)
          ListTile(title: Text(tr("Looking for USB devices...")))
        else if (devs.isEmpty)
          ListTile(
            leading: const Icon(Icons.usb_off),
            title: Text(tr("No USB device found")),
            subtitle: Text(tr("Plug the radio in (a USB hub may be needed beside the receiver), then refresh.")),
          ),
        for (final d in devs ?? const <Map<String, dynamic>>[])
          Builder(builder: (context) {
            final isRx = rx.isNotEmpty && (d["name"] ?? "").toString() == rx;
            final prod = d["product_name"];
            return ListTile(
              leading: const Icon(Icons.usb),
              title: Text(prod is String && prod.trim().isNotEmpty ? prod.trim() : tr("USB device")),
              subtitle: Text(isRx ? "${usbDeviceSubtitle(d)}\n${tr("This is the receiver")}" : usbDeviceSubtitle(d)),
              enabled: !isRx,
              onTap: isRx ? null : () => Navigator.pop(context, d),
            );
          }),
        ListTile(leading: const Icon(Icons.refresh), title: Text(tr("Refresh the list")), onTap: _refresh),
      ]),
    );
  }
}
