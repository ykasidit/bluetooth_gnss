// Help: the steps, what works, and what to try when a map app does not follow.
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:url_launcher/url_launcher.dart';

import 'connect.dart' show openSystem;
import 'mock_guide.dart';
import 'l10n.dart';
import 'fix_badge.dart';

class HelpScreen extends StatelessWidget {
  const HelpScreen({super.key});

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context).textTheme;
    Widget h(String s) => Padding(padding: const EdgeInsets.fromLTRB(0, 16, 0, 4), child: Text(s, style: t.titleMedium));
    Widget p(String s) => Padding(padding: const EdgeInsets.only(bottom: 6), child: Text(s, style: t.bodyLarge));
    return Scaffold(
      appBar: AppBar(title: Text(tr("Help")), actions: const [FixBadge()]),
      body: ListView(
        padding: const EdgeInsets.all(16),
        children: [
          h(tr("Getting started")),
          p(tr("1. Switch the receiver on and pair it in Android's Bluetooth settings.")),
          p(tr("2. Set Bluetooth GNSS as the mock location app (once per phone).")),
          Align(
            alignment: Alignment.centerLeft,
            child: OutlinedButton(
              onPressed: () => Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => const MockGuideScreen(), settings: const RouteSettings(name: "MockGuideScreen"))),
              child: Text(tr("Mock location setup")),
            ),
          ),
          p(tr("3. On the main screen, tap the big button (\"Connect to\" your receiver, or \"Choose receiver and connect\" the first time). If a step of the Setup list under it is marked to do, its own button opens the right page.")),
          p(tr("4. Open your map or navigation app as usual.")),
          h(tr("Reported by users to work with")),
          p(tr("Apps: Google Maps, OsmAnd, and other apps that accept Android's mock location.")),
          p(tr("Receivers: Garmin GLO / GLO 2, Qstarz, GNS 3000, Nokia LD-4W, u-blox based receivers.")),
          p(tr("The receiver must send NMEA data (over Bluetooth, USB or the network). A receiver that pairs but sends no NMEA shows \"Waiting for data from the receiver\".")),
          h(tr("The map app does not follow")),
          p(tr("• Check the status at the top of the main screen says \"Sending location to your apps\".")),
          p(tr("• Walk-away test: leave the phone or tablet where it is and walk away with the receiver. The position in the map app must move.")),
          p(tr("• Another app (for example a GIS app with its own Bluetooth connection) may hold the receiver: a receiver usually talks to one app at a time.")),
          p(tr("• If the connection stops when the screen is off, exempt Bluetooth GNSS from battery optimization: in the list, show all apps, choose Bluetooth GNSS and turn its optimization off (the words differ between phones).")),
          Align(
            alignment: Alignment.centerLeft,
            child: OutlinedButton(
              onPressed: () => openSystem('open_battery_optimization_settings'),
              child: Text(tr("Open battery optimization")),
            ),
          ),
          h(tr("More help")),
          Wrap(spacing: 8, children: [
            OutlinedButton(
              onPressed: () => launchUrl(Uri.parse("https://github.com/ykasidit/bluetooth_gnss#readme"), mode: LaunchMode.externalApplication),
              child: Text(tr("Troubleshooting (README)")),
            ),
            OutlinedButton(
              onPressed: () => launchUrl(Uri.parse("https://github.com/ykasidit/bluetooth_gnss/issues"), mode: LaunchMode.externalApplication),
              child: Text(tr("Report an issue")),
            ),
          ]),
        ],
      ),
    );
  }
}
