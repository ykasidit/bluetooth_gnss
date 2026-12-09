// Settings > Look: the app's language (WP10) and keeping the screen on while connected (car use).
import 'dart:async';

// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:pref/pref.dart';
import 'package:url_launcher/url_launcher.dart';

import 'channels.dart';
import 'l10n.dart';
import 'text_fit.dart';

const prefAppLang = 'app_lang';
const prefKeepScreenOn = 'keep_screen_on';
const translationIssuesUrl = 'https://github.com/ykasidit/bluetooth_gnss/issues';

/// The screen stays on only while a receiver is connected and the person did not turn it off
/// (the default, as before this setting: on while connected).
bool screenOnWanted(bool connected, Object? pref) => connected && pref != false;

/// The saved choice, any other value read as "auto".
String langPrefOf(Object? v) => v is String && langChoices.contains(v) ? v : langAuto;

/// Applies a language choice: texts, Material's own words, and the service's notifications.
Future<void> setAppLang(String choice) async {
  langPref.value = langPrefOf(choice);
  applyLang();
  rebuildAllForLang();
  await tellServiceLang();
}

/// The Java service words its notifications in the same language; "auto" it resolves itself
/// from the phone's language, so a boot start follows a change made while the app was closed.
Future<void> tellServiceLang() async {
  try {
    await methodChannel.invokeMethod('set_app_lang', {'lang': langPref.value});
  } catch (e) {
    dlog("set_app_lang failed: ${e.runtimeType}");
  }
}

class LanguageSettings extends StatelessWidget {
  const LanguageSettings({super.key});

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context).textTheme;
    return Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
      PrefDropdown<String>(
        title: Text(tr("Language")),
        pref: prefAppLang,
        items: [
          for (final id in langChoices) DropdownMenuItem(value: id, child: choiceText(langChoiceText(id))),
        ],
        onChange: (String? v) => unawaited(setAppLang(v ?? langAuto)),
      ),
      Padding(
        padding: const EdgeInsets.fromLTRB(16, 0, 16, 8),
        child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
          // both languages on purpose: a person who cannot read the current one still finds it
          Text("Translations are machine-assisted - corrections welcome.", style: t.bodySmall),
          Text("翻訳は機械翻訳を元にしています。修正のご提案を歓迎します。", style: t.bodySmall),
          TextButton(
            style: TextButton.styleFrom(padding: EdgeInsets.zero, alignment: Alignment.centerLeft),
            onPressed: () => unawaited(launchUrl(Uri.parse(translationIssuesUrl), mode: LaunchMode.externalApplication)),
            child: Text(tr("Report a translation on GitHub issues")),
          ),
        ]),
      ),
      PrefSwitch(
        title: PhraseText(trPhrases("Keep the screen on while connected")),
        subtitle: Text(tr("For car use. Off: Android turns the screen off as usual.")),
        pref: prefKeepScreenOn,
      ),
    ]);
  }
}
