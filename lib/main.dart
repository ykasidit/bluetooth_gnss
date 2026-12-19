import 'dart:async';

// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:pref/pref.dart';
import 'ntrip_settings.dart' show ensureProfiles;
import 'alarm_logic.dart' show alarmDefaults;
import 'app_log.dart';
import 'app_theme.dart';
import 'channels.dart';
import 'compass.dart' show compassPrefsLoad;
import 'experimental.dart';
import 'map_base.dart' show mapBaseLoad;
import 'saved_args.dart' show followSettings;
import 'settings_transfer.dart' show applyManagedConfig;
import 'home.dart';
import 'l10n.dart';
import 'lang_settings.dart';
import 'package:flutter_localizations/flutter_localizations.dart';

const String bleUartModeKey = 'ble_uart_mode';
const String bleQstarzModeKey = 'ble_qstarz_mode';
late final PrefServiceShared prefService;

String log_dir = "";


/// The settings' values before the person changes them.
const Map<String, Object> appDefaults = {
    'reconnect': false,
    'sky_compass': false, // the sky plot turns with the phone's compass (WP15); north up by default
    'map_compass': false, // the full map turns with the phone's compass (WP15)
    'reconnect_interval_secs': 15,
    'reconnect_max_tries': 0, // never give up
    'ask_gsv': true, // one request per session for GSV output when the receiver sends none (R40-5)
    // R42: the receiver families that request is sent for (gsv_ask.java FAMILIES), all on
    'ask_gsv_ublox': true, 'ask_gsv_hemisphere': true, 'ask_gsv_quectel': true, 'ask_gsv_unicore': true,
    'ask_gsv_mtk': true, 'ask_gsv_sirf': true, 'ask_gsv_garmin': true, 'ask_gsv_airoha': true,
    'ask_gsv_skytraq': true, 'ask_gsv_casic': true, 'ask_gsv_st': true,
    'demo_mock': false, // a DEMO replay is not sent to other apps unless the person turns it on
    'secure': true,
    'device_cep': "5.0",
    'check_settings_location': false,
    'log_bt_rx': false,
    'rec_interval_s': 0, // every fix
    'rec_min_speed_kmh': 0,
    'rec_max_file_mb': 0, // no limit
    'rec_space_mb': 0, // no cap (logging still stops under 200 MB free)
    // WP18: the recording gate, off (accuracy in cm, fix type, correction age in s)
    'rec_gate_acc_cm': 0,
    'rec_gate_fix': 'any',
    'rec_gate_age_s': 0,
    'track_speed': true,
    'track_accuracy': true,
    // WP12: the files a recording writes (recording_logic recFileTypes, Java track_files.from_args)
    'rec_csv': true,
    'rec_raw': true,
    'rec_gpx': false,
    'rec_geojson': false,
    'rec_kml': false,
    'rec_nmea': false,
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
    // mock location options (WP7): the behaviour before they existed
    "mock_send": true,
    "mock_alt_ref": "ellipsoidal",
    "mock_antenna_height_m": "0.0",
    "mock_hold_kmh": 0,
    "mock_compass_bearing": false,
    // WP18: datum transformation of the sent position, off
    "mock_datum": "off",
    "mock_datum_custom": "",
    "mock_course_filter": 0, // off (WP14)
    "ntrip_rec": false, // corrections data not saved (WP14)
    'app_theme': defaultThemeId,
    'app_font': defaultFontId,
    prefAppLang: langAuto, // follows the phone's language
    prefKeepScreenOn: true, // as before the setting: on while connected
    'coord_format': "dd",
    'len_unit': "metric",
    'time_ref': "utc",
    // output to other apps (output_settings.dart): all off, every sentence kind on
    'nmea_out_server': false,
    'nmea_out_lan': false,
    'nmea_out_port': "10110",
    'nmea_out_client': false,
    'nmea_out_client_port': "10110",
    'nmea_out_s_gga': true,
    'nmea_out_s_rmc': true,
    'nmea_out_s_vtg': true,
    'nmea_out_s_gsa': true,
    'nmea_out_s_gsv': true,
    'nmea_out_s_gll': true,
    'nmea_out_s_other': true,
    // experimental outputs (output_extra.dart, WP17): all off
    'ntrip_srv_on': false,
    'ntrip_srv_port': "2101",
    'ntrip_srv_version': "2",
    'ntrip_srv_tls': false,
    'caster_on': false,
    'caster_port': "2101",
    'caster_lan': false,
    'caster_mount': "BTGNSS",
    'udp_out_on': false,
    'udp_out_host': "127.0.0.1",
    'udp_out_port': "10110",
    'bt_out_on': false,
    ...alarmDefaults, // every alarm off
};

final PageLogger pageLogger = PageLogger();

/// The look chosen in Settings; MaterialApp rebuilds on a change.
final ValueNotifier<String> themeId = ValueNotifier(defaultThemeId);

/// The font chosen in Settings.
final ValueNotifier<String> fontId = ValueNotifier(defaultFontId);

/// The bundled fonts' SIL OFL 1.1 texts, shown in the app's licence page.
void registerFontLicenses() {
  LicenseRegistry.addLicense(() async* {
    yield LicenseEntryWithLineBreaks(
        ['B612'], await rootBundle.loadString('assets/fonts/B612-OFL.txt'));
    yield LicenseEntryWithLineBreaks(['IBM Plex'],
        await rootBundle.loadString('assets/fonts/IBMPlex-OFL.txt'));
  });
}

Future<void> main() async {
  WidgetsFlutterBinding
      .ensureInitialized(); //https://stackoverflow.com/questions/57689492/flutter-unhandled-exception-servicesbinding-defaultbinarymessenger-was-accesse
  prefService = await PrefServiceShared.init(prefix: "pref_");
  await prefService.setDefaultValues(appDefaults);
  await migrateNtripSwitch(prefService);
  await ensureProfiles(prefService); // the caster set up before becomes profile 1
  await applyManagedConfig(prefService); // a device manager's settings, whole or not at all (WP19)
  themeId.value = (prefService.get('app_theme') ?? defaultThemeId).toString();
  compassPrefsLoad(prefService);
  fontId.value = (prefService.get('app_font') ?? defaultFontId).toString();
  langPref.value = langPrefOf(prefService.get(prefAppLang));
  applyLang();
  registerFontLicenses();
  installPrintMask();
  installErrorLogging();
  WidgetsBinding.instance.addObserver(LifecycleLogger());
  WidgetsBinding.instance.addObserver(LangObserver());
  logSettingChanges(prefService, appDefaults.keys);
  log_dir = await getLogDir();
  followSettings(prefService); // Tasker / tile / widget / boot starts use the settings as they are now (R15-B1)
  runApp(App());
  unawaited(tellServiceLang());
  unawaited(tellServiceExperimental(prefService)); // kept by the service for starts with the app closed
  mapBaseLoad(prefService); // an offline map file opens before the map preview asks for tiles
  WidgetsBinding.instance.addPostFrameCallback((_) {
    final v = WidgetsBinding.instance.platformDispatcher.views.firstOrNull;
    if (v != null) {
      dlog(uiHeader(v, themeId.value, fontId.value));
    }
  });
}

class App extends StatelessWidget {
  const App({super.key});
  @override
  Widget build(BuildContext context) {
    return PrefService(
        service: prefService,
        child: ValueListenableBuilder<String>(
          valueListenable: themeId,
          builder: (context, id, _) => ValueListenableBuilder<String>(
            valueListenable: fontId,
            builder: (context, font, _) => ValueListenableBuilder<String>(
              valueListenable: langActive,
              builder: (context, lang, _) => MaterialApp(
              title: 'Bluetooth GNSS',
              debugShowCheckedModeBanner: false,
              theme: themeFor(id, font),
              // Material's own words (Back, menu, OK) in the app's language
              locale: Locale(lang),
              supportedLocales: appLocales,
              // ignore: deprecated_member_use -- the material_ui delegates do not localise package:flutter/material widgets, which this app uses
              localizationsDelegates: GlobalMaterialLocalizations.delegates,
              home: const HomeScreen(),
              navigatorObservers: [pageLogger],
            ),
            ),
          ),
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

/// "Automatic" follows a change of the phone's language while the app runs.
class LangObserver with WidgetsBindingObserver {
  @override
  void didChangeLocales(List<Locale>? locales) {
    final before = langActive.value;
    applyLang(locales?.map((l) => l.languageCode).toList());
    if (langActive.value != before) {
      rebuildAllForLang();
      unawaited(tellServiceLang());
    }
  }
}
