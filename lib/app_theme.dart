// The two looks: "navy" (default), the dark navy of the ClearEvo DICOM viewer and BatRay
// (clearevo_online_tools/public/batray/index.html palette), and "light", the earlier teal
// Material theme; and the three fonts (B612 default, IBM Plex Sans, Roboto). Live values use
// the family's monospaced cut (Roboto: tabular figures) so 10 Hz numbers do not jitter.
// Pure: no prefs, no IO.
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'l10n.dart';

const themeIds = ["navy", "light"];
Map<String, String> get themeLabels => {"navy": tr("Dark navy (default)"), "light": tr("Light")};
const defaultThemeId = "navy";

const fontIds = ["b612", "plex", "roboto"];
/// Official family names; B612 was made for Airbus cockpit displays, IBM Plex is IBM's.
const fontLabels = {"b612": "B612", "plex": "IBM Plex Sans", "roboto": "Roboto"};
const defaultFontId = "b612";

/// Text family for a font id; null = the platform font (Roboto on Android).
String? fontFamilyFor(String? id) => switch (id) {
      "plex" => "IBM Plex Sans",
      "roboto" => null,
      _ => "B612",
    };

/// Family for live numbers: a monospaced cut, or null with tabular figures (Roboto).
// The same family as the labels: all three have equal-width digits (B612 1300 units, Plex 600,
// Roboto 1150) and narrow "." and ":"; a mono cut gave "0. 0113098" and "15: 31: 06".
String? valueFamilyFor(String? id) => fontFamilyFor(id);

/// Styles of a readout: the label, the live value (fixed-width digits) and its unit.
class InstrumentText extends ThemeExtension<InstrumentText> {
  final TextStyle label;
  final TextStyle value;
  final TextStyle valueLarge;
  final TextStyle unit;
  final TextStyle section;
  const InstrumentText({required this.label, required this.value, required this.valueLarge, required this.unit, required this.section});

  @override
  InstrumentText copyWith({TextStyle? label, TextStyle? value, TextStyle? valueLarge, TextStyle? unit, TextStyle? section}) => InstrumentText(
      label: label ?? this.label,
      value: value ?? this.value,
      valueLarge: valueLarge ?? this.valueLarge,
      unit: unit ?? this.unit,
      section: section ?? this.section);

  @override
  InstrumentText lerp(InstrumentText? other, double t) => t < 0.5 || other == null ? this : other;
}

InstrumentText instrumentText(BuildContext context) =>
    Theme.of(context).extension<InstrumentText>() ?? _instrumentFor(Theme.of(context), defaultFontId);

InstrumentText _instrumentFor(ThemeData th, String? fontId) {
  final cs = th.colorScheme;
  final vf = valueFamilyFor(fontId);
  const tab = [FontFeature.tabularFigures()];
  final lf = fontFamilyFor(fontId);
  return InstrumentText(
    label: TextStyle(fontFamily: lf, fontFamilyFallback: cjkFallback, fontSize: 13, color: cs.onSurfaceVariant, letterSpacing: 0.2),
    value: TextStyle(fontFamily: vf, fontFamilyFallback: cjkFallback, fontSize: 16, color: cs.onSurface, fontFeatures: tab),
    valueLarge: TextStyle(fontFamily: vf, fontFamilyFallback: cjkFallback, fontSize: 24, color: cs.onSurface, fontFeatures: tab, height: 1.15),
    unit: TextStyle(fontFamily: lf, fontFamilyFallback: cjkFallback, fontSize: 12, color: cs.onSurfaceVariant),
    section: TextStyle(fontFamily: lf, fontFamilyFallback: cjkFallback, fontSize: 12, fontWeight: FontWeight.w700, color: cs.primary, letterSpacing: 1.2),
  );
}

/// Colour per GNSS system (talker id) for bars, sky dots and map markers; 3:1 on the card in both looks.
class SystemColors extends ThemeExtension<SystemColors> {
  final Map<String, Color> bySys;
  const SystemColors(this.bySys);
  Color of(String sys) => bySys[sys] ?? bySys["?"]!;
  @override
  SystemColors copyWith({Map<String, Color>? bySys}) => SystemColors(bySys ?? this.bySys);
  @override
  SystemColors lerp(SystemColors? other, double t) => t < 0.5 || other == null ? this : other;
}

const _navySys = SystemColors({
  "GP": Color(0xFF4FC3F7), // GPS
  "GL": Color(0xFFFF8A65), // GLONASS
  "GA": Color(0xFF81C784), // Galileo
  "GB": Color(0xFFF48FB1), // BeiDou
  "GQ": Color(0xFFFFD54F), // QZSS
  "GI": Color(0xFFCE93D8), // NavIC
  "?": Color(0xFFB0BEC5),
});
const _lightSys = SystemColors({
  "GP": Color(0xFF0277BD),
  "GL": Color(0xFFBF360C), // deep orange 900: white text on it 4.5:1+
  "GA": Color(0xFF2E7D32),
  "GB": Color(0xFFC2185B),
  "GQ": Color(0xFF8D6E00),
  "GI": Color(0xFF7B1FA2),
  "?": Color(0xFF546E7A),
});

SystemColors systemColors(BuildContext context) => Theme.of(context).extension<SystemColors>() ?? _lightSys;

/// Names shown for talker ids.
Map<String, String> get systemNames => {"GP": "GPS", "GL": "GLONASS", "GA": "Galileo", "GB": "BeiDou", "GQ": "QZSS", "GI": "NavIC", "GN": tr("Combined")};

/// Colours for states that are not errors: "sending", "done", "waiting on something".
class StatusColors extends ThemeExtension<StatusColors> {
  final Color ok;
  final Color warn;
  final Color okContainer;
  final Color onOkContainer;
  const StatusColors({required this.ok, required this.warn, required this.okContainer, required this.onOkContainer});

  @override
  StatusColors copyWith({Color? ok, Color? warn, Color? okContainer, Color? onOkContainer}) => StatusColors(
      ok: ok ?? this.ok,
      warn: warn ?? this.warn,
      okContainer: okContainer ?? this.okContainer,
      onOkContainer: onOkContainer ?? this.onOkContainer);

  @override
  StatusColors lerp(StatusColors? other, double t) {
    if (other == null) {
      return this;
    }
    return StatusColors(
        ok: Color.lerp(ok, other.ok, t)!,
        warn: Color.lerp(warn, other.warn, t)!,
        okContainer: Color.lerp(okContainer, other.okContainer, t)!,
        onOkContainer: Color.lerp(onOkContainer, other.onOkContainer, t)!);
  }
}

StatusColors statusColors(BuildContext context) =>
    Theme.of(context).extension<StatusColors>() ?? _lightStatus;

const _lightStatus = StatusColors(
    ok: Color(0xFF2E7D32), warn: Color(0xFFB45309), okContainer: Color(0xFFC8E6C9), onOkContainer: Color(0xFF1B5E20));

// BatRay / DICOM viewer palette
const navyBg = Color(0xFF070F18);
const navyCard = Color(0xFF0A1626);
const navyBar = Color(0xFF0D1F33);
const navyRaised = Color(0xFF12283F);
const navyLine = Color(0xFF1C3550);
const navyText = Color(0xFFCDD9E5);
const navyMuted = Color(0xFFA7BCCF);
const navyOutline = Color(0xFF6F8AA6);
const navyAccent = Color(0xFF2AA9E0);
const navyOk = Color(0xFF5FD39A);
const navyWarn = Color(0xFFFFB74D);
const navyError = Color(0xFFFF8A80);

ThemeData navyTheme() {
  const cs = ColorScheme(
    brightness: Brightness.dark,
    primary: navyAccent,
    onPrimary: Color(0xFF04121F),
    primaryContainer: Color(0xFF1C5680),
    onPrimaryContainer: Color(0xFFCDEFFF),
    secondary: Color(0xFF7FB0D8),
    onSecondary: Color(0xFF04121F),
    secondaryContainer: Color(0xFF26476A),
    onSecondaryContainer: Color(0xFFEAF4FF),
    tertiary: Color(0xFFFFD24A),
    onTertiary: Color(0xFF1A1400),
    error: navyError,
    onError: Color(0xFF2A0606),
    errorContainer: Color(0xFF4A1C1C),
    onErrorContainer: Color(0xFFFFD7D2),
    surface: navyBg,
    onSurface: navyText,
    onSurfaceVariant: navyMuted,
    surfaceContainerLowest: navyBg,
    surfaceContainerLow: navyCard,
    surfaceContainer: navyCard,
    surfaceContainerHigh: navyBar,
    surfaceContainerHighest: navyRaised,
    outline: navyOutline,
    outlineVariant: navyLine,
    inverseSurface: navyText,
    onInverseSurface: navyBg,
    inversePrimary: Color(0xFF1C5680),
  );
  final base = ThemeData(useMaterial3: true, colorScheme: cs);
  return base.copyWith(
    scaffoldBackgroundColor: navyBg,
    appBarTheme: const AppBarTheme(
      backgroundColor: navyBar,
      foregroundColor: navyText,
      surfaceTintColor: Colors.transparent,
      shape: Border(bottom: BorderSide(color: navyLine)),
    ),
    cardTheme: const CardThemeData(
      color: navyCard,
      surfaceTintColor: Colors.transparent,
      margin: EdgeInsets.symmetric(horizontal: 0, vertical: 4),
      shape: RoundedRectangleBorder(borderRadius: BorderRadius.all(Radius.circular(4)), side: BorderSide(color: navyLine)),
    ),
    popupMenuTheme: const PopupMenuThemeData(
      color: navyRaised,
      surfaceTintColor: Colors.transparent,
      shape: RoundedRectangleBorder(borderRadius: BorderRadius.all(Radius.circular(4)), side: BorderSide(color: navyLine)),
    ),
    drawerTheme: const DrawerThemeData(backgroundColor: navyCard, surfaceTintColor: Colors.transparent, shape: RoundedRectangleBorder()),
    navigationDrawerTheme: const NavigationDrawerThemeData(
        backgroundColor: navyCard, surfaceTintColor: Colors.transparent, indicatorColor: Color(0xFF1C5680)),
    navigationBarTheme: const NavigationBarThemeData(backgroundColor: navyBar, indicatorColor: Color(0xFF1C5680)),
    dividerTheme: const DividerThemeData(color: navyLine),
    dialogTheme: const DialogThemeData(backgroundColor: navyCard, surfaceTintColor: Colors.transparent),
    bottomSheetTheme: const BottomSheetThemeData(backgroundColor: navyCard, surfaceTintColor: Colors.transparent),
    extensions: const [
      StatusColors(ok: navyOk, warn: navyWarn, okContainer: Color(0xFF123A2A), onOkContainer: Color(0xFFBFF5D9)),
      _navySys,
    ],
  );
}

ThemeData lightTheme() {
  final base = ThemeData(useMaterial3: true, colorSchemeSeed: Colors.teal, brightness: Brightness.light);
  return base.copyWith(
    cardTheme: CardThemeData(
      margin: const EdgeInsets.symmetric(horizontal: 0, vertical: 4),
      shape: RoundedRectangleBorder(borderRadius: const BorderRadius.all(Radius.circular(4)), side: BorderSide(color: base.colorScheme.outlineVariant)),
    ),
    drawerTheme: const DrawerThemeData(shape: RoundedRectangleBorder()),
    extensions: const [_lightStatus, _lightSys],
  );
}

/// An unknown or missing id is the default, for the look and for the font.
ThemeData themeFor(String? id, [String? fontId]) {
  final th = id == "light" ? lightTheme() : navyTheme();
  final f = fontIds.contains(fontId) ? fontId : defaultFontId;
  final family = fontFamilyFor(f);
  final withFont = th.copyWith(
    textTheme: th.textTheme.apply(fontFamily: family, fontFamilyFallback: cjkFallback),
    primaryTextTheme: th.primaryTextTheme.apply(fontFamily: family, fontFamilyFallback: cjkFallback),
  );
  return withFont.copyWith(extensions: [...withFont.extensions.values, _instrumentFor(withFont, f)]);
}
