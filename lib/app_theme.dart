// The two looks: "navy" (default), the dark navy of the ClearEvo DICOM viewer and BatRay
// (clearevo_online_tools/public/batray/index.html palette), and "light", the earlier teal
// Material theme. Pure: no prefs, no IO.
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';

const themeIds = ["navy", "light"];
const themeLabels = {"navy": "Dark navy (default)", "light": "Light"};
const defaultThemeId = "navy";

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
      shape: RoundedRectangleBorder(borderRadius: BorderRadius.all(Radius.circular(8)), side: BorderSide(color: navyLine)),
    ),
    navigationBarTheme: const NavigationBarThemeData(backgroundColor: navyBar, indicatorColor: Color(0xFF1C5680)),
    dividerTheme: const DividerThemeData(color: navyLine),
    dialogTheme: const DialogThemeData(backgroundColor: navyCard, surfaceTintColor: Colors.transparent),
    bottomSheetTheme: const BottomSheetThemeData(backgroundColor: navyCard, surfaceTintColor: Colors.transparent),
    extensions: const [
      StatusColors(ok: navyOk, warn: navyWarn, okContainer: Color(0xFF123A2A), onOkContainer: Color(0xFFBFF5D9)),
    ],
  );
}

ThemeData lightTheme() => ThemeData(useMaterial3: true, colorSchemeSeed: Colors.teal, brightness: Brightness.light)
    .copyWith(extensions: const [_lightStatus]);

/// An unknown or missing id is the default.
ThemeData themeFor(String? id) => id == "light" ? lightTheme() : navyTheme();
