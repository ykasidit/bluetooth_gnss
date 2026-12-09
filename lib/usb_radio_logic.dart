// Corrections from a USB serial radio (WP16, experimental usb_radio): pure rules. The service's
// usb_radio.java reads RTCM from a second USB serial device (a radio modem receiving a base's
// corrections) and sends it to the receiver like NTRIP data. One source per session: with the
// radio chosen the service starts no NTRIP stream.
import 'l10n.dart';

const corrSrcKey = "corr_src";
const corrSrcRadio = "usb_radio";
const radioNameKey = "usb_radio_name";
const radioVidKey = "usb_radio_vid";
const radioPidKey = "usb_radio_pid";
const radioBaudKey = "usb_radio_baud";
const radioPortKey = "usb_radio_port";
const radioProductKey = "usb_radio_product"; // shown only, never sent
const radioPrefKeys = [corrSrcKey, radioNameKey, radioVidKey, radioPidKey, radioBaudKey, radioPortKey, radioProductKey];
const defaultRadioBaud = 9600; // the radios' usual over-the-air RTCM speed; the manual says

/// Java usb_radio.WHY_*: the reasons ntrip_status carries for the radio, shown through trFrom.
const radioWhys = [
  "The experimental feature \"Corrections from a USB serial radio\" is turned off.",
  "The USB radio is not plugged in.",
  "Android has not allowed this app to use the USB radio. Open the app and choose the radio again.",
  "The USB radio chosen is the receiver itself. Choose the radio's own USB device.",
  "The USB radio could not be read.",
  "The USB radio stopped sending.",
  "The USB radio settings are not valid.",
];

String _s(Object? v) => (v ?? "").toString().trim();

/// The radio is the corrections source and a device is named (the service refuses an unnamed one).
bool radioChosen(Object? Function(String key) get) =>
    _s(get(corrSrcKey)) == corrSrcRadio && (_s(get(radioNameKey)).isNotEmpty || _s(get(radioVidKey)).isNotEmpty);

/// The corrections-source part of the connect args: nothing unless the radio is chosen (the
/// service then defaults to NTRIP as before).
Map<String, Object?> corrArgs(Object? Function(String key) get) {
  if (_s(get(corrSrcKey)) != corrSrcRadio) {
    return const {};
  }
  return {
    corrSrcKey: corrSrcRadio,
    radioNameKey: _s(get(radioNameKey)),
    radioVidKey: _s(get(radioVidKey)),
    radioPidKey: _s(get(radioPidKey)),
    radioBaudKey: _s(get(radioBaudKey)).isEmpty ? "$defaultRadioBaud" : _s(get(radioBaudKey)),
    radioPortKey: _s(get(radioPortKey)).isEmpty ? "0" : _s(get(radioPortKey)),
  };
}

int? _id(Object? v) {
  final t = _s(v).toLowerCase();
  return t.startsWith("0x") ? int.tryParse(t.substring(2), radix: 16) : int.tryParse(t);
}

/// The attached device that is the chosen radio, never the receiver's own USB device
/// ([receiverDev], "" when the receiver is not on USB): same rule as Java usb_radio.find.
Map<String, Object?>? findRadioDevice(List<Map<String, Object?>> devs, Object? Function(String key) get, String receiverDev) {
  final others = [for (final d in devs) if (receiverDev.isEmpty || _s(d["name"]) != receiverDev) d];
  final name = _s(get(radioNameKey));
  final vid = _id(get(radioVidKey)), pid = _id(get(radioPidKey));
  if (vid != null && pid != null) {
    final same = others.where((d) => _id(d["vendor_id"]) == vid && _id(d["product_id"]) == pid).toList();
    if (same.isEmpty) {
      return null;
    }
    return same.firstWhere((d) => _s(d["name"]) == name, orElse: () => same.first);
  }
  if (name.isEmpty) {
    return null; // never "the only device": it could be the receiver
  }
  return others.where((d) => _s(d["name"]) == name).firstOrNull;
}

/// What the settings call the chosen radio ("" = none chosen).
String radioLabel(Object? Function(String key) get) {
  if (_s(get(radioNameKey)).isEmpty && _s(get(radioVidKey)).isEmpty) {
    return "";
  }
  final p = _s(get(radioProductKey));
  return p.isNotEmpty ? p : tr("USB radio");
}

/// The running session takes its corrections from the radio (the service's ntrip_status says so).
bool radioSession(Map<Object?, Object?> status) => status['corr_source'] == corrSrcRadio;
