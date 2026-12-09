// The Recorded files page's per-file menu (WP18: one menu instead of three icons).
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

/// Opens the menu of the file [name].
Future<void> openRecMenu(WidgetTester tester, String name) async {
  await tester.tap(find.byKey(ValueKey("rec_menu_$name")));
  await tester.pumpAndSettle();
}

/// The item [label] of the open menu.
Finder recMenuItem(String label) => find.widgetWithText(PopupMenuItem<String>, label);

/// Whether [label] in [name]'s menu can be chosen; closes the menu again.
Future<bool> recMenuEnabled(WidgetTester tester, String name, String label) async {
  await openRecMenu(tester, name);
  final on = tester.widget<PopupMenuItem<String>>(recMenuItem(label)).enabled;
  await tester.tapAt(const Offset(2, 2));
  await tester.pumpAndSettle();
  return on;
}

/// Chooses [label] in [name]'s menu.
Future<void> recMenuChoose(WidgetTester tester, String name, String label) async {
  await openRecMenu(tester, name);
  await tester.tap(recMenuItem(label));
  await tester.pumpAndSettle();
}
