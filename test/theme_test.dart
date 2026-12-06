// The look: dark navy by default (BatRay / DICOM viewer palette), teal "Light" as the option.
import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/main.dart' as app;
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

double contrast(Color a, Color b) {
  double l(Color c) {
    double ch(double v) => v <= 0.03928 ? v / 12.92 : _p((v + 0.055) / 1.055);
    return 0.2126 * ch(c.r) + 0.7152 * ch(c.g) + 0.0722 * ch(c.b);
  }

  final x = l(a), y = l(b);
  return (x > y ? x + 0.05 : y + 0.05) / (x > y ? y + 0.05 : x + 0.05);
}

double _p(double v) {
  // v ^ 2.4 = exp(2.4 ln v) without dart:math: v^2 * v^0.4, v^0.4 by Newton on x^5 = v^2
  final v2 = v * v;
  var x = v2 > 0 ? v : 0.0;
  for (var i = 0; i < 40 && x > 0; i++) {
    x = x - (x * x * x * x * x - v2) / (5 * x * x * x * x);
  }
  return v2 * x;
}

void main() {
  test('default is the navy look; an unknown id falls back to it', () {
    expect(app.appDefaults['app_theme'], defaultThemeId);
    expect(defaultThemeId, "navy");
    expect(themeFor(null).colorScheme.brightness, Brightness.dark);
    expect(themeFor("navy").scaffoldBackgroundColor, navyBg);
    expect(themeFor("garbage").scaffoldBackgroundColor, navyBg);
    expect(themeFor("light").colorScheme.brightness, Brightness.light);
    expect(themeIds.every(themeLabels.containsKey), isTrue);
  });

  test('both looks carry the status colours', () {
    for (final id in themeIds) {
      expect(themeFor(id).extension<StatusColors>(), isNotNull, reason: id);
    }
  });

  test('text and status colours are readable (WCAG AA 4.5:1) in both looks', () {
    for (final id in themeIds) {
      final t = themeFor(id);
      final cs = t.colorScheme;
      final st = t.extension<StatusColors>()!;
      final pairs = {
        "text on page": (cs.onSurface, t.scaffoldBackgroundColor),
        "muted text on card": (cs.onSurfaceVariant, cs.surfaceContainerLow),
        "error on page": (cs.error, t.scaffoldBackgroundColor),
        "on error container": (cs.onErrorContainer, cs.errorContainer),
        "on primary": (cs.onPrimary, cs.primary),
        "ok on page": (st.ok, t.scaffoldBackgroundColor),
        "warn on page": (st.warn, t.scaffoldBackgroundColor),
        "on ok container": (st.onOkContainer, st.okContainer),
      };
      pairs.forEach((name, p) {
        expect(contrast(p.$1, p.$2), greaterThanOrEqualTo(4.5), reason: "$id: $name");
      });
    }
  });
}
