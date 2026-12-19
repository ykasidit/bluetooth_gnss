import 'dart:async';

import 'package:bluetooth_gnss/connect_screen.dart';
import 'package:bluetooth_gnss/log_viewer.dart';
import 'package:bluetooth_gnss/main.dart';
import 'package:bluetooth_gnss/settings_screen.dart';
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:package_info_plus/package_info_plus.dart';
import 'package:url_launcher/url_launcher.dart';
import 'channels.dart';
import 'connect.dart';
import 'help_screen.dart';
import 'map_screen.dart';
import 'mock_guide.dart';
import 'plot_screen.dart';
import 'recording_view.dart';
import 'ntrip_settings.dart' show NtripImportListener;
import 'rx_data_screen.dart';
import 'experimental.dart' show ExpListen, expAllowed;
import 'septentrio_view.dart';
import 'app_log.dart' show logError;
import 'app_theme.dart';
import 'text_fit.dart';
import 'connect_screen_connected.dart';
import 'utils_ui.dart';
import 'package:path/path.dart' as path;
import 'l10n.dart';
import 'fix_badge.dart';
import 'map_layers.dart' show TrackImportListener;

class HomeScreen extends StatefulWidget {
  const HomeScreen({super.key});

  @override
  State<HomeScreen> createState() => _HomeScreenState();
}

/// Wider than this the menu stays open beside the content (tablets, car head units).
const wideLayoutWidth = 900.0;

class _HomeScreenState extends State<HomeScreen> {
  Timer? _checkConnectTimer;
  StreamSubscription<dynamic>? _eventChannelSubscription;
  final _scaffold = GlobalKey<ScaffoldState>();

  @override
  void initState() {
    super.initState();
    dlog("home initState()");
    _eventChannelSubscription = initEventChannels();
    _checkConnectTimer = Timer.periodic(const Duration(seconds: 2), (timer) {
      unawaited(checkConnectState()); // single-flight inside
    });
  }

  @override
  void dispose() {
    dlog("home dispose()");
    _checkConnectTimer?.cancel();
    _eventChannelSubscription?.cancel();
    super.dispose();
  }

  Future<void> _launchUrl(String url) async {
    final uri = Uri.parse(url);
    if (!await launchUrl(uri, mode: LaunchMode.externalApplication) && mounted) {
      snackbar(context, tr("No app on this phone opened {url}", {"url": url}));
    }
  }

  Future<void> _about(BuildContext context) async {
    final info = await PackageInfo.fromPlatform();
    if (!context.mounted) {
      return;
    }
    showAboutDialog(
      context: context,
      applicationName: info.appName,
      applicationVersion: info.version,
      applicationLegalese: "Copyright (C) Kasidit Yusuf. GPL v2.",
      children: [
        Padding(
          padding: EdgeInsets.only(top: 16),
          child: Text(tr("Bluetooth GNSS connects an external GPS/GNSS receiver and gives its position to your other apps through Android's mock location. Free and open source (GPL v2).")),
        ),
        const SizedBox(height: 10),
        Text(tr("Fonts: B612 (Airbus / The B612 Project Authors) and IBM Plex, SIL Open Font License 1.1; see View licenses.")),
        const SizedBox(height: 10),
        Text(tr("For app developers: position JSON is also broadcast with the intent \"com.clearevo.libbluetooth_gnss_service.POSITION_UPDATE\".")),
        const SizedBox(height: 10),
        InkWell(
          onTap: () => _launchUrl('https://github.com/ykasidit/bluetooth_gnss'),
          child: Text(tr("Project homepage"), style: TextStyle(color: Theme.of(context).colorScheme.primary)),
        ),
      ],
    );
  }

  Future<void> _push(Widget page, [String? name]) => Navigator.of(context)
      .push(MaterialPageRoute<void>(builder: (_) => page, settings: RouteSettings(name: name ?? page.runtimeType.toString())));

  /// Menu entries: sections of the main screen (scroll to), then pages.
  static List<(String, String, IconData)> get _sections => [
    ("status", tr("Status"), Icons.speed),
    ("position", tr("Position"), Icons.my_location),
    ("signals", tr("Signal levels"), Icons.bar_chart),
    ("sky", tr("Sky view"), Icons.radar),
    ("trip", tr("Trip"), Icons.route),
    ("map", tr("Map"), Icons.map_outlined),
    ("corrections", tr("Corrections (NTRIP)"), Icons.cell_tower),
  ];

  Future<void> _go(String id, bool wide) async {
    if (!wide) {
      _scaffold.currentState?.closeDrawer();
    }
    switch (id) {
      case "fullmap":
        await openMap(context);
      case "webui":
        // the new screen (batray_merge phase 4, beta): a web page over the same service
        try {
          await methodChannel.invokeMethod("open_web_ui");
        } catch (e) {
          logError("open_web_ui failed: ${e.runtimeType}");
        }
      case "console":
        await _push(Scaffold(
            appBar: AppBar(title: Text(tr("Log")), actions: const [FixBadge()]),
            body: LogViewerXtermPage(filePath: path.join(log_dir, "app_trace.txt"))), "LogPage");
      case "scatter":
        await openPlot(context);
      case "rxdata":
        await _push(const ReceiverDataScreen(), "ReceiverDataPage");
      case "septentrio":
        await _push(const SeptentrioScreen(), "SeptentrioPage");
      case "recorded":
        await openRecordedFiles(context);
      case "settings":
        await _push(Scaffold(appBar: AppBar(title: Text(tr("Settings")), actions: const [FixBadge()]), body: const SettingsScreen()), "SettingsPage");
      case "guide":
        await _push(const MockGuideScreen());
      case "help":
        await _push(const HelpScreen());
      case "issue":
        await _launchUrl('https://github.com/ykasidit/bluetooth_gnss/issues');
      case "about":
        if (mounted) {
          await _about(context);
        }
      default:
        final ctx = sectionKeys[id]?.currentContext;
        if (ctx != null) {
          await Scrollable.ensureVisible(ctx, duration: const Duration(milliseconds: 250), alignment: 0.02);
        }
    }
  }

  Widget _menu(bool wide) {
    final t = Theme.of(context).textTheme;
    Widget head(String s) => Padding(
        padding: const EdgeInsets.fromLTRB(28, 16, 16, 6),
        child: Text(s.toUpperCase(), style: instrumentText(context).section));
    Widget item(String id, String label, IconData icon, {bool enabled = true}) => ListTile(
          dense: true,
          enabled: enabled,
          leading: Icon(icon),
          title: PhraseText(shownPhrases(label), style: t.bodyLarge),
          onTap: () => _go(id, wide),
        );
    return ValueListenableBuilder<ConnectState>(
      valueListenable: connectState,
      builder: (context, st, _) {
        final live = st == ConnectState.Connected;
        return ListView(padding: EdgeInsets.zero, children: [
          SafeArea(
            bottom: false,
            child: Padding(
              padding: const EdgeInsets.fromLTRB(28, 20, 16, 4),
              child: Text("Bluetooth GNSS", style: t.titleLarge),
            ),
          ),
          head(tr("Receiver")),
          for (final (id, label, icon) in _sections) item(id, label, icon, enabled: id == "status" || live),
          const Divider(indent: 16, endIndent: 16),
          head(tr("Tools")),
          item("fullmap", tr("Full-screen map"), Icons.map),
          item("webui", tr("New screen (beta)"), Icons.web),
          item("scatter", tr("Position scatter"), Icons.scatter_plot_outlined),
          item("rxdata", tr("Receiver data"), Icons.data_object),
          // WP17: shown while its experimental feature is on
          ExpListen(builder: (context, p) => expAllowed("septentrio", p) ? item("septentrio", tr("Septentrio receiver"), Icons.tune) : const SizedBox.shrink()),
          item("recorded", tr("Recorded files"), Icons.folder_open),
          item("console", tr("Log"), Icons.terminal),
          item("settings", tr("Settings"), Icons.settings),
          const Divider(indent: 16, endIndent: 16),
          item("guide", tr("Mock location setup"), Icons.developer_mode),
          item("help", tr("Help"), Icons.help_outline),
          item("issue", tr("Report an issue"), Icons.open_in_new),
          item("about", tr("About"), Icons.info_outline),
        ]);
      },
    );
  }

  @override
  Widget build(BuildContext context) {
    return LayoutBuilder(builder: (context, c) {
      final wide = c.maxWidth >= wideLayoutWidth;
      final body = SafeArea(top: false, bottom: false, child: const NtripImportListener(child: TrackImportListener(child: ConnectScreen())));
      return Scaffold(
        key: _scaffold,
        drawer: wide ? null : Drawer(child: _menu(false)),
        appBar: AppBar(
          automaticallyImplyLeading: !wide,
          title: const AppTitle(),
          actions: [
            const FixBadge(),
            ValueListenableBuilder<ConnectState>(
              valueListenable: connectState,
              builder: (context, st, _) => (st == ConnectState.Connected || st == ConnectState.Connecting)
                  ? IconButton(
                      icon: const Icon(Icons.link_off),
                      tooltip: tr("Disconnect"),
                      onPressed: () async {
                        await disconnect();
                      },
                    )
                  : const SizedBox.shrink(),
            ),
            IconButton(icon: const Icon(Icons.map_outlined), tooltip: tr("Map"), onPressed: () => openMap(context)),
          ],
        ),
        body: wide
            ? Row(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
                SizedBox(width: 280, child: Material(color: Theme.of(context).colorScheme.surfaceContainerLow, child: _menu(true))),
                VerticalDivider(width: 1, color: Theme.of(context).colorScheme.outlineVariant),
                Expanded(child: body),
              ])
            : body,
      );
    });
  }
}

// the name on two lines (a word per line), for a bar too narrow for one
final String _twoLines = 'Bluetooth GNSS'.replaceFirst(' ', '\n');

/// The app's name in the main AppBar: one line where it fits, else two lines shrunk to the room
/// the fix badge, Disconnect and Map leave (360 px while connected) - never cut to "Blu...".
class AppTitle extends StatelessWidget {
  const AppTitle({super.key});

  @override
  Widget build(BuildContext context) {
    return LayoutBuilder(builder: (context, c) {
      final tp = TextPainter(
          text: TextSpan(text: 'Bluetooth GNSS', style: DefaultTextStyle.of(context).style),
          textDirection: TextDirection.ltr,
          textScaler: MediaQuery.textScalerOf(context),
          maxLines: 1)
        ..layout();
      final fits = tp.width <= c.maxWidth;
      tp.dispose();
      if (fits) {
        return const Text('Bluetooth GNSS');
      }
      // an AppBar gives its title no height limit and clips it: two lines are scaled to the toolbar too (R15-A3)
      return ConstrainedBox(
        constraints: BoxConstraints(maxHeight: AppBarTheme.of(context).toolbarHeight ?? kToolbarHeight),
        child: FittedBox(
          fit: BoxFit.scaleDown,
          alignment: Alignment.centerLeft,
          child: Text(_twoLines, maxLines: 2, softWrap: false, overflow: TextOverflow.visible, textHeightBehavior: const TextHeightBehavior(applyHeightToFirstAscent: false, applyHeightToLastDescent: false)),
        ),
      );
    });
  }
}
