import 'dart:async';

// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:pref/pref.dart';
import 'channels.dart';
import 'home.dart';

const String bleUartModeKey = 'ble_uart_mode';
const String bleQstarzModeKey = 'ble_qstarz_mode';
late final PrefServiceShared prefService;

String log_dir = "";


/// The settings' values before the person changes them.
const Map<String, Object> appDefaults = {
    'reconnect': false,
    'secure': true,
    'device_cep': "5.0",
    'check_settings_location': false,
    'log_bt_rx': false,
    'disable_ntrip': false,
    'auto_offer_done': false,
    'speed_unit': "auto",
    'ble_gap_scan_mode': false,
    bleUartModeKey: false,
    bleQstarzModeKey: false,
    'autostart': false,
    'list_nearest_streams_first': true,
    'ntrip_host': "igs-ip.net",
    'ntrip_port': "2101",
    "mock_timestamp_use_system_time": true,
    "mock_timestamp_offset_secs": "0.0",
    "mock_lat_offset_meters": "0.0",
    "mock_lon_offset_meters": "0.0",
    "mock_alt_offset_meters": "0.0",
};

Future<void> main() async {
  WidgetsFlutterBinding
      .ensureInitialized(); //https://stackoverflow.com/questions/57689492/flutter-unhandled-exception-servicesbinding-defaultbinarymessenger-was-accesse
  prefService = await PrefServiceShared.init(prefix: "pref_");
  await prefService.setDefaultValues(appDefaults);
  await migrateNtripSwitch(prefService);
  log_dir = await getLogDir();
  dlog("log_dir: $log_dir");
  runApp(App());
}

class App extends StatelessWidget {
  const App({super.key});
  @override
  Widget build(BuildContext context) {
    return PrefService(
        service: prefService,
        child: MaterialApp(
          title: 'Bluetooth GNSS',
          debugShowCheckedModeBanner: false,
          theme: ThemeData(useMaterial3: true, colorSchemeSeed: Colors.teal, brightness: Brightness.light),
          darkTheme: ThemeData(useMaterial3: true, colorSchemeSeed: Colors.teal, brightness: Brightness.dark),
          themeMode: ThemeMode.system,
          home: const HomeScreen(),
        ));
  }
}

/// "Use RTK corrections" replaced the negative "Disable NTRIP": on only for those who had a stream set
/// and corrections not disabled. The service still reads disable_ntrip.
Future<void> migrateNtripSwitch(BasePrefService p) async {
  if (p.get('use_ntrip') != null) {
    return;
  }
  final disabled = p.get('disable_ntrip') as bool? ?? false;
  final mount = (p.get('ntrip_mountpoint') ?? "").toString();
  final use = !disabled && mount.isNotEmpty;
  await p.set('use_ntrip', use);
  await p.set('disable_ntrip', !use);
}
