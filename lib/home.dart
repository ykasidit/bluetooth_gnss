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
import 'package:path/path.dart' as path;

class HomeScreen extends StatefulWidget {
  const HomeScreen({super.key});

  @override
  State<HomeScreen> createState() => _HomeScreenState();
}

class _HomeScreenState extends State<HomeScreen> {
  int currentIndex = 0;

  final screens = {
    NavigationDestination(icon: Icon(Icons.bluetooth), label: 'Connect'): const ConnectScreen(),
    NavigationDestination(icon: Icon(Icons.map), label: 'Map'): MapScreen(),
    NavigationDestination(icon: Icon(Icons.settings), label: 'Settings'): const SettingsScreen(),
    NavigationDestination(icon: Icon(Icons.terminal), label: 'Log'): LogViewerXtermPage(filePath: path.join(log_dir, "app_trace.txt"))
  };

  Timer? _checkConnectTimer;
  StreamSubscription<dynamic>? _eventChannelSubscription;

  @override
  void initState() {
    super.initState();
    dlog("home initState()");
    dlog("home event stream sub");
    _eventChannelSubscription = initEventChannels();
    _checkConnectTimer = Timer.periodic(const Duration(seconds: 2), (timer) {
      unawaited(checkConnectState()); // single-flight inside
    });
  }

  @override
  void dispose() {
    dlog("home dispose()");
    dlog("home event stream cancel");
    _checkConnectTimer?.cancel();
    _eventChannelSubscription?.cancel();
    super.dispose();
  }

  Future<void> _launchUrl(String url) async {
    final uri = Uri.parse(url);
    if (!await launchUrl(uri, mode: LaunchMode.externalApplication)) {
      throw 'Could not launch $url';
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
      applicationIcon: Image.asset("assets/icons/ic_launcher.png", width: 48, height: 48),
      children: [
        const Padding(
          padding: EdgeInsets.only(top: 16),
          child: Text('Bluetooth GNSS connects an external Bluetooth GPS/GNSS receiver and gives its position to your other apps through Android\'s mock location. Free and open source (GPL v2).'),
        ),
        const SizedBox(height: 10),
        const Text('For app developers: position JSON is also broadcast with the intent "com.clearevo.libbluetooth_gnss_service.POSITION_UPDATE".'),
        const SizedBox(height: 10),
        InkWell(
          onTap: () => _launchUrl('https://github.com/ykasidit/bluetooth_gnss'),
          child: Text('Project homepage', style: TextStyle(color: Theme.of(context).colorScheme.primary)),
        ),
      ],
    );
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: const Text('Bluetooth GNSS'),
        actions: [
          ValueListenableBuilder<ConnectState>(
            valueListenable: connectState,
            builder: (context, st, _) => (st == ConnectState.Connected || st == ConnectState.Connecting)
                ? IconButton(
                    icon: const Icon(Icons.link_off),
                    tooltip: "Disconnect",
                    onPressed: () async {
                      await disconnect();
                    },
                  )
                : const SizedBox.shrink(),
          ),
          PopupMenuButton<String>(
            tooltip: "Menu",
            onSelected: (v) async {
              switch (v) {
                case "help":
                  await Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => const HelpScreen()));
                case "guide":
                  await Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => const MockGuideScreen()));
                case "issue":
                  await _launchUrl('https://github.com/ykasidit/bluetooth_gnss/issues');
                case "about":
                  if (context.mounted) {
                    await _about(context);
                  }
              }
            },
            itemBuilder: (context) => const [
              PopupMenuItem(value: "help", child: Text("Help")),
              PopupMenuItem(value: "guide", child: Text("Mock location setup")),
              PopupMenuItem(value: "issue", child: Text("Report an issue")),
              PopupMenuItem(value: "about", child: Text("About")),
            ],
          ),
        ],
      ),
      // left/right insets (landscape cutout, side navigation bar); AppBar and NavigationBar take top/bottom
      body: SafeArea(
          top: false,
          bottom: false,
          child: IndexedStack(index: currentIndex, children: screens.values.toList())),
      bottomNavigationBar: NavigationBar(
        selectedIndex: currentIndex,
        onDestinationSelected: (index) => setState(() {
          currentIndex = index;
        }),
        destinations: screens.keys.toList(),
      ),
    );
  }
}
