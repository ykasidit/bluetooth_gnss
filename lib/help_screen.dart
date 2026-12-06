// Help: the steps, what works, and what to try when a map app does not follow.
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:url_launcher/url_launcher.dart';

import 'mock_guide.dart';

class HelpScreen extends StatelessWidget {
  const HelpScreen({super.key});

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context).textTheme;
    Widget h(String s) => Padding(padding: const EdgeInsets.fromLTRB(0, 16, 0, 4), child: Text(s, style: t.titleMedium));
    Widget p(String s) => Padding(padding: const EdgeInsets.only(bottom: 6), child: Text(s, style: t.bodyLarge));
    return Scaffold(
      appBar: AppBar(title: const Text("Help")),
      body: ListView(
        padding: const EdgeInsets.all(16),
        children: [
          h("Getting started"),
          p("1. Switch the receiver on and pair it in Android's Bluetooth settings."),
          p("2. Set Bluetooth GNSS as the mock location app (once per phone)."),
          Align(
            alignment: Alignment.centerLeft,
            child: OutlinedButton(
              onPressed: () => Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => const MockGuideScreen(), settings: const RouteSettings(name: "MockGuideScreen"))),
              child: const Text("Mock location setup"),
            ),
          ),
          p("3. On the Connect tab, tap Connect and choose your receiver."),
          p("4. Open your map or navigation app as usual."),
          h("Reported by users to work with"),
          p("Apps: Google Maps, OsmAnd, and other apps that accept Android's mock location."),
          p("Receivers: Garmin GLO / GLO 2, Qstarz, GNS 3000, Nokia LD-4W, u-blox based receivers."),
          p("The receiver must send NMEA data over Bluetooth. A receiver that pairs but sends no NMEA shows \"Waiting for data from the receiver\"."),
          h("The map app does not follow"),
          p("• Check the Connect tab says \"Sending location to your apps\"."),
          p("• Walk-away test: leave the phone or tablet where it is and walk away with the receiver. The position in the map app must move."),
          p("• Another app (for example a GIS app with its own Bluetooth connection) may hold the receiver: a receiver usually talks to one app at a time."),
          p("• Exempt Bluetooth GNSS from battery limits in the app's settings if the connection stops when the screen is off."),
          h("More help"),
          Wrap(spacing: 8, children: [
            OutlinedButton(
              onPressed: () => launchUrl(Uri.parse("https://github.com/ykasidit/bluetooth_gnss#readme"), mode: LaunchMode.externalApplication),
              child: const Text("Troubleshooting (README)"),
            ),
            OutlinedButton(
              onPressed: () => launchUrl(Uri.parse("https://github.com/ykasidit/bluetooth_gnss/issues"), mode: LaunchMode.externalApplication),
              child: const Text("Report an issue"),
            ),
          ]),
        ],
      ),
    );
  }
}
