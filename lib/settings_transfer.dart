// Settings export / import as a file and the device manager's configuration (WP19), the shell
// around settings_file.dart. The trace gets counts and setting names only, never a value or the
// file's name.
import 'dart:async';
import 'dart:io';

// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:path/path.dart' as path;
import 'package:pref/pref.dart';
import 'package:share_plus/share_plus.dart';

import 'alarm_view.dart' show pushAlarms;
import 'channels.dart';
import 'compass.dart' show compassPrefsLoad, prefSkyCompass, prefMapCompass;
import 'experimental.dart' show tellServiceExperimental;
import 'l10n.dart';
import 'lang_settings.dart' show setAppLang;
import 'log_share.dart' show freshShareDir, clearShareDir;
import 'log_viewer.dart' show appVersion;
import 'main.dart' show themeId, fontId, log_dir;
import 'mock_options.dart' show mockOptionsChanged;
import 'map_base.dart' show mapBaseReload;
import 'ntrip_profiles.dart' show activeKey, parseProfiles, prefsOfProfile;
import 'ntrip_settings.dart' show ntripFieldsGen;
import 'session_plot.dart' show storedPointsKey, storedPointsReload;
import 'settings_file.dart';
import 'settings_labels.dart';
import 'settings_link.dart' show loadSettingsFromLink;
import 'text_fit.dart';

/// Settings the device manager set at this start (names only), for the Settings page.
final ValueNotifier<List<String>> managedSet = ValueNotifier(const []);

/// Applies the device manager's managed configuration at start: whole or not at all.
Future<SettingsRead?> applyManagedConfig(BasePrefService p) async {
  Object? r;
  try {
    r = await methodChannel.invokeMethod<Object?>("managed_config");
  } catch (e) {
    dlog("settings: device manager configuration not read (${e.runtimeType})");
    return null;
  }
  if (r is! Map || r.isEmpty) return null; // no device manager, or it set nothing
  final read = managedCheck(r);
  dlog(managedLogText(read));
  if (!read.ok) return read;
  await storeSettings(p, read.values);
  managedSet.value = read.values.keys.toList()..sort();
  return read;
}

/// Bumped after settings were stored from a file or link: an open Settings page builds its
/// fields again (PrefText reads its pref once, R12-B4).
final ValueNotifier<int> settingsGen = ValueNotifier(0);

/// Stores checked values and applies the ones the app reads only at start.
Future<void> storeSettings(BasePrefService p, Map<String, Object> values) async {
  final activeBefore = p.get<Object>(activeKey);
  for (final e in values.entries) {
    await p.set(e.key, e.value);
  }
  // the active corrections profile, the list and the flat values stay one thing (R12-B2)
  final fixes = profileFixes(values, p.get, activeBefore, (list, id) {
    final x = parseProfiles(list is String ? list : null).where((x) => x.id == id).firstOrNull;
    return x == null ? const {} : prefsOfProfile(x);
  });
  for (final e in fixes.entries) {
    await p.set(e.key, e.value);
  }
  // the switch the person sees and the one the service reads stay in step (main.dart migrateNtripSwitch)
  if (values['use_ntrip'] is bool && !values.containsKey('disable_ntrip')) await p.set('disable_ntrip', !(values['use_ntrip'] as bool));
  if (values['disable_ntrip'] is bool && !values.containsKey('use_ntrip')) await p.set('use_ntrip', !(values['disable_ntrip'] as bool));
  if (values['app_theme'] is String) themeId.value = values['app_theme'] as String;
  if (values['app_font'] is String) fontId.value = values['app_font'] as String;
  if (values['app_lang'] is String) await setAppLang(values['app_lang'] as String);
  if (values.keys.any((k) => k.startsWith("exp_"))) await tellServiceExperimental(p);
  if (values.keys.any((k) => k == prefSkyCompass || k == prefMapCompass)) compassPrefsLoad(p);
  if (values.keys.any((k) => k.startsWith("map_") && k != prefMapCompass)) mapBaseReload(p);
  if (values.containsKey(storedPointsKey)) storedPointsReload(p);
  // what Settings sends to the service at each change goes now too: a running session must not
  // keep an offset, a hold or the send switch the screen no longer shows (R13-B1)
  if (values.keys.any((k) => k.startsWith("mock_"))) await mockOptionsChanged();
  if (values.keys.any((k) => k.startsWith("alarm_") || k == 'len_unit')) await pushAlarms(p);
  // the fields of an open Settings page (R12-B4)
  ntripFieldsGen.value++;
  settingsGen.value++;
}

// The confirmation's count lines: one setting is not "1 settings" (R14-A4).
String importCountText(int n, int private) => n != 1
    ? tr("{n} settings, {private} of them private. They replace the ones on this phone.", {"n": n, "private": private})
    : (private == 1
        ? tr("1 setting, a private one. It replaces the one on this phone.")
        : tr("1 setting, not a private one. It replaces the one on this phone."));

String expLeftOutText(int n) => n == 1
    ? tr("1 experimental switch in this file is not turned on: only you turn it on, in Settings > Experimental features.")
    : tr("{n} experimental switches in this file are not turned on: only you turn them on, in Settings > Experimental features.", {"n": n});

String privateChangedText(int n) => n == 1
    ? tr("1 private setting (one of: caster logins and passwords, hosts, positions) would replace yours.")
    : tr("{n} private settings (caster logins and passwords, hosts, positions) would replace yours.", {"n": n});

String _two(int v) => v.toString().padLeft(2, "0");

String settingsFileName(DateTime t) =>
    "bluetooth_gnss_settings_${t.year}${_two(t.month)}${_two(t.day)}-${_two(t.hour)}${_two(t.minute)}.json";

/// Export: asks whether to include private settings (with the warning), then shares the file.
Future<void> exportSettings(BuildContext context) async {
  final p = PrefService.of(context, listen: false);
  final private = await showDialog<bool>(
    context: context,
    builder: (context) {
      var withPrivate = false;
      return StatefulBuilder(
        builder: (context, set) => AlertDialog(
          title: Text(tr("Export settings")),
          scrollable: true,
          content: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.start, children: [
            Text(tr("Makes a JSON file with this app's settings, to keep or to import on another phone.")),
            CheckboxListTile(
              key: const ValueKey("export_private"),
              contentPadding: EdgeInsets.zero,
              value: withPrivate,
              onChanged: (v) => set(() => withPrivate = v ?? false),
              title: Text(tr("Include private settings")),
              subtitle: Text(tr("Caster logins and passwords, hosts, the receiver's address, typed positions, stored points and your own map address.")),
            ),
            if (withPrivate)
              Text(
                tr("Anyone who gets this file can read these, the passwords included. Keep it to yourself."),
                style: TextStyle(color: Theme.of(context).colorScheme.error),
              ),
          ]),
          actions: [
            TextButton(onPressed: () => Navigator.pop(context), child: Text(tr("Cancel"))),
            TextButton(key: const ValueKey("export_go"), onPressed: () => Navigator.pop(context, withPrivate), child: Text(tr("Export"))),
          ],
        ),
      );
    },
  );
  if (private == null) return;
  final text = settingsExportText(p.get, private: private, appVersion: await appVersion());
  final n = settingsExport(p.get, private: private)["settings"] as Map;
  try {
    final dir = await freshShareDir(log_dir);
    final name = settingsFileName(DateTime.now());
    final f = File(path.join(dir.path, name));
    await f.writeAsString(text);
    dlog("settings: exported ${n.length} settings (private ${private ? 'included' : 'left out'})");
    await Share.shareXFiles([XFile(f.path, mimeType: "application/json", name: name)], subject: "Bluetooth GNSS settings");
  } catch (e) {
    dlog("settings: export failed (${e.runtimeType})");
    if (context.mounted) sayResult(context, tr("Could not export the settings."));
  } finally {
    await clearShareDir(log_dir);
  }
}

/// Import: the person picks a file; it is checked whole, shown, and stored after a confirmation.
Future<void> importSettings(BuildContext context) async {
  final p = PrefService.of(context, listen: false);
  Object? r;
  try {
    r = await methodChannel.invokeMethod<Object?>("pick_settings_file");
  } catch (e) {
    r = null;
  }
  if (!context.mounted || r is! Map) return; // cancelled
  if (r["text"] is! String) {
    dlog("settings: import file not read (${r["error"] ?? "?"})");
    sayResult(context, r["error"] == "too_big" ? tr("Not imported: the file is larger than 1 MB.") : tr("Not imported: the file could not be read."));
    return;
  }
  await offerSettings(context, p, settingsImport(r["text"] as String), source: "file");
}

const int changesShownMax = 30; // lines of the confirmation's list of changes

/// A checked settings file (picked or from a link): the problems, or what would change and a
/// confirmation; stored only after it. [source] goes to the trace ("file" / "link").
Future<void> offerSettings(BuildContext context, BasePrefService p, SettingsRead read, {required String source}) async {
  if (!context.mounted) return;
  if (!read.ok) {
    dlog("settings: $source refused, ${read.refused.length} problems");
    await showDialog<void>(
      context: context,
      builder: (context) => AlertDialog(
        title: Text(tr("Settings not imported")),
        scrollable: true,
        content: Text([
          tr("Nothing was changed. The file has these problems:"),
          for (final x in read.refused) "${x.key}: ${tr(x.why, x.args)}",
        ].join("\n")),
        actions: [TextButton(onPressed: () => Navigator.pop(context), child: Text(tr("Close")))],
      ),
    );
    return;
  }
  final changes = settingsChanges(read, p.get);
  final privateChanged = changes.where((c) => c.private).length;
  // the changes that ask on their own in Settings come first and are never cut (R12-B3)
  final risky = changes.where((c) => riskySettings.contains(c.key)).length;
  final shown = risky > changesShownMax ? risky : changesShownMax;
  final ok = await showDialog<bool>(
    context: context,
    builder: (context) => AlertDialog(
      title: PhraseText(trPhrases("Import these settings?")),
      scrollable: true,
      content: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.start, children: [
        Text(importCountText(read.values.length, read.privateCount)),
        const SizedBox(height: 8),
        Text(changes.isEmpty
            ? tr("Nothing would change: this phone has the same values.")
            : tr("These would change ({n}):", {"n": changes.length})),
        if (risky > 0)
          Text(tr(riskyImportText), key: const ValueKey("import_risky"), style: TextStyle(color: Theme.of(context).colorScheme.error)),
        for (final c in changes.take(shown))
          Text(
            // by its Settings title and shown value, not the stored key and value (R13-A7)
            c.private
                ? "${settingLabel(c.key)}: ${tr("(private value, not shown)")}"
                : "${settingLabel(c.key)}: ${settingValueShown(c.key, p.get<Object>(c.key), p.get)} -> ${settingValueShown(c.key, read.values[c.key], p.get)}",
            key: ValueKey("change_${c.key}"),
            style: Theme.of(context).textTheme.bodySmall,
          ),
        if (changes.length > shown) Text(tr("... and {n} more.", {"n": changes.length - shown})),
        if (read.expLeftOut.isNotEmpty) ...[
          const SizedBox(height: 8),
          Text(
            expLeftOutText(read.expLeftOut.length),
            key: const ValueKey("import_exp_left_out"),
          ),
        ],
        if (privateChanged > 0) ...[
          const SizedBox(height: 8),
          Text(
            privateChangedText(privateChanged),
            style: TextStyle(color: Theme.of(context).colorScheme.error),
          ),
        ],
        const SizedBox(height: 8),
        Text(tr("Settings about the connection apply from the next connection.")),
      ]),
      actions: [
        TextButton(onPressed: () => Navigator.pop(context, false), child: Text(tr("Cancel"))),
        TextButton(key: const ValueKey("import_go"), onPressed: () => Navigator.pop(context, true), child: Text(tr("Import"))),
      ],
    ),
  );
  if (ok != true || !context.mounted) return;
  final messenger = ScaffoldMessenger.maybeOf(context); // the Settings page builds its fields again
  await storeSettings(p, read.values);
  dlog("settings: imported ${read.values.length} settings from a $source (${read.privateCount} private, ${changes.length} changed, ${read.expLeftOut.length} experimental switches left off)");
  messenger
    ?..hideCurrentSnackBar()
    ..showSnackBar(SnackBar(content: Text(tr("Settings imported.")), duration: const Duration(seconds: 6)));
}

void sayResult(BuildContext context, String s) =>
    ScaffoldMessenger.maybeOf(context)
      ?..hideCurrentSnackBar()
      ..showSnackBar(SnackBar(content: Text(s), duration: const Duration(seconds: 6)));

/// The Settings page's part: Export, Import, and what a device manager set.
class SettingsTransferSection extends StatelessWidget {
  const SettingsTransferSection({super.key});

  @override
  Widget build(BuildContext context) {
    return Column(crossAxisAlignment: CrossAxisAlignment.start, mainAxisSize: MainAxisSize.min, children: [
      Padding(
        padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 4),
        child: Wrap(spacing: 8, runSpacing: 4, children: [
          OutlinedButton.icon(
            key: const ValueKey("settings_export"),
            icon: const Icon(Icons.upload_file_outlined),
            label: Text(tr("Export settings")),
            onPressed: () => exportSettings(context),
          ),
          OutlinedButton.icon(
            key: const ValueKey("settings_import"),
            icon: const Icon(Icons.file_open_outlined),
            label: Text(tr("Import settings")),
            onPressed: () => importSettings(context),
          ),
          OutlinedButton.icon(
            key: const ValueKey("settings_link"),
            icon: const Icon(Icons.link),
            label: Text(tr("Load from a link")),
            onPressed: () => loadSettingsFromLink(context),
          ),
        ]),
      ),
      ValueListenableBuilder<List<String>>(
        valueListenable: managedSet,
        builder: (context, m, _) => m.isEmpty
            ? const SizedBox.shrink()
            : Padding(
                padding: const EdgeInsets.fromLTRB(16, 4, 16, 8),
                child: Text(
                  tr("Your organisation's device manager set {n} settings at this start: {keys}. A change made here lasts until the app starts again.",
                      {"n": m.length, "keys": m.map(settingLabel).join(", ")}),
                  style: Theme.of(context).textTheme.bodySmall,
                ),
              ),
      ),
    ]);
  }
}
