
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';

import 'channels.dart';
import 'connect.dart';
import 'l10n.dart';
import 'status_logic.dart';

const double defaultChecklistIconSize = 35;
const double defaultConnectStateIconSize = 60;

/// A toast in the chosen language; the trace gets the English (logs stay English ASCII).
Future<void> toastTr(String en, [Map<String, Object?> args = const {}]) => toast(tr(en, args), log: trIn(langEn, en, args));

Future<void> toast(String msg, {String? log}) async {
  try {
    await methodChannel.invokeMethod("toast", {"msg": msg});
    dlog("toast: ${log ?? msg}");
  } catch (e) {
    print("WARNING: toast failed exception: $e");
  }
}

void snackbar(BuildContext context, String msg) {
  try {
    final snackBar = SnackBar(content: Text(msg));
    ScaffoldMessenger.of(context).showSnackBar(snackBar);
  } catch (e) {
    print("WARNING: snackbar failed exception: $e");
  }
}

List<Widget> paramRowList(BuildContext context, List<List<String>> m) {
  return m.map((me) => paramRow(context, me[1], title: me[0])).toList()
      as List<Widget>;
}

DateTime tsToDateTime(int ts_millis) {
  DateTime dateTime = DateTime.fromMillisecondsSinceEpoch(ts_millis);
  return dateTime;
}

String tsToDateTimeStr(int ts_millis) {
  DateTime dateTime = tsToDateTime(ts_millis);
  return "${dateTime.year}-${dateTime.month.toString().padLeft(2, '0')}-${dateTime.day.toString().padLeft(2, '0')} "
      "${dateTime.hour.toString().padLeft(2, '0')}:${dateTime.minute.toString().padLeft(2, '0')}:${dateTime.second.toString().padLeft(2, '0')}.${dateTime.millisecond.toString().padLeft(3, '0')}";
}

String? validateDouble(String? newValue) {
  double? tsoffset = double.tryParse(newValue ?? "");
  if (tsoffset == null) {
    return tr("Numbers with fractions only");
  }
  return null;
}

String? validateDoublePositive(String? newValue) {
  double? tsoffset = double.tryParse(newValue ?? "");
  if (tsoffset == null) {
    return tr("Numbers with fractions only");
  }
  if (tsoffset <= 0) {
    return tr("Greater than 0 only");
  }
  return null;
}

/// Keys the service sends only with a usable fix: without one their row keeps the last fix's
/// value, drawn as old (as the At a glance tiles are) while no position is being sent.
const fixOnlyParams = {"n_sats", "speed_kmh", "speed_mph", "speed_m_s", "mock_location_gnss_bearing"};

Row paramRow(BuildContext context, String param,
    {TextStyle? style, int double_fraction_digits = 2, String title = ""}) {
  paramMapSubscribe(param);
  // a "Sent:" row of a fix that was not sent (set time 0) says so, never the epoch or a value (R19-A1)
  // also the two "... Time at Mock" rows: with sending off the service still stamps them (R20-A3)
  final sentRow = param.startsWith("mock_location_set_") || param == "mock_location_system_ts" || param == "mock_location_gnss_ts";
  if (sentRow) {
    paramMapSubscribe("mock_location_set_ts");
  }
  final ValueNotifier<dynamic> shown = paramMap[param]!;
  final fixOnly = fixOnlyParams.contains(param);
  final Listenable changes = sentRow
      ? Listenable.merge([shown, paramMap["mock_location_set_ts"]!, sendStateNotifier])
      : fixOnly
          ? Listenable.merge([shown, sendStateNotifier])
          : shown;
  final ValueNotifier<dynamic>? setTs = sentRow ? paramMap["mock_location_set_ts"] : null;
  return Row(
    mainAxisAlignment: MainAxisAlignment.spaceBetween,
    children: <Widget>[
      // a long title wraps instead of pushing the row past the screen (UX10-1 at 412 px)
      Flexible(
        child: Text(
          '${title.isEmpty ? param.toUpperCase() : title}',
          style: style,
        ),
      ),
      ListenableBuilder(
        listenable: changes,
        builder: (context, child) {
          dynamic value = shown.value;
          if (setTs != null && nothingSent(setTs.value)) {
            return Expanded(child: Text(tr("Not sent"), textAlign: TextAlign.end, style: style, softWrap: true));
          }
          if (value is double && !value.isFinite) {
            value = null; // the receiver did not send it: "No data", never "NaN"
          }
          if (param.endsWith("_ts") && value is int && value <= 0) {
            value = null; // no time (an RMC without a date is -1): "No data", never 1970 (R21-C1)
          }
          if (value is double) {
            if (param.endsWith("_lat") || param.endsWith("_lon")) {
              double_fraction_digits = 7;
            }
            value = value.toStringAsFixed(double_fraction_digits);
          } else if (param.endsWith("_ts") && value is int) {
            value = tsToDateTimeStr(value);
          } else if (param.endsWith("_n_bytes") && value is int) {
            value = "${(value/1000).toInt()} kB";
          } else if (param.endsWith("_folder") && value is String) {
            value = display_dir(value);
          }
          //dlog("paramRow updated - param: $param value: $value");
          // a "Sent:" row keeps the last sent fix's value: old once none is being sent (R33-A3)
          final old = (fixOnly || sentRow) && !valuesLive(sendStateNotifier.value);
          return Expanded(
              child: Text(
                value == null ? tr("No data"):'$value',
                textAlign: TextAlign.end,
                style: old ? (style ?? const TextStyle()).copyWith(color: Theme.of(context).disabledColor) : style,
                softWrap: true,
                overflow: TextOverflow.fade,
              )
          );
        },
      ),
    ],
  );
}

/// Builds a reactive [Text] widget from a [ValueNotifier<String>].
Widget reactiveText(
  ValueNotifier<dynamic> value, {
  TextStyle? style,
  TextAlign? textAlign,
  int? maxLines,
  String Function(String)? map, // e.g. trFrom: the state keeps English, the screen shows the language
}) {
  return ValueListenableBuilder<dynamic>(
    valueListenable: value,
    builder: (_, val, __) => Text(
      map == null ? "$val" : map("$val"),
      style: style,
      textAlign: textAlign,
      maxLines: maxLines,
    ),
  );
}

/// Builds a reactive [Visibility] widget from a [ValueNotifier<bool>].
Widget reactiveVisibility(
  ValueNotifier<bool> value, {
  required Widget child,
}) {
  return ValueListenableBuilder<bool>(
    valueListenable: value,
    builder: (_, visible, __) => Visibility(visible: visible, child: child),
  );
}

String display_dir(String dir)
{
     return dir.replaceFirst("/storage/emulated/0/", tr("Internal storage: "));
}
