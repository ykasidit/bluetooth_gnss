package com.clearevo.libbluetooth_gnss_service;


import static android.app.PendingIntent.FLAG_IMMUTABLE;
import static android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION;
import static com.clearevo.bluetooth_gnss.app_calls.get_bd_map;
import static com.clearevo.libbluetooth_gnss_service.Log.LogObserver;
import static com.clearevo.libbluetooth_gnss_service.Log.d;
import static com.clearevo.libbluetooth_gnss_service.Log.getStackTraceString;
import static com.clearevo.libbluetooth_gnss_service.Utils.fromHexString;

import android.app.AppOpsManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.Intent;
import android.location.Location;
import android.location.LocationManager;
import android.location.LocationProvider;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.SystemClock;
import android.text.TextUtils;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;

import com.clearevo.bluetooth_gnss.MainActivity;
import com.clearevo.bluetooth_gnss.app_calls;
import com.clearevo.bluetooth_gnss.R;
import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationServices;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

//import com.flutter_rust_bridge.rust_lib_bluetooth_gnss.BuildConfig; //test that it can access



public class bluetooth_gnss_service extends Service implements rfcomm_conn_callbacks, ntrip_conn_callbacks, LogObserver {

    static final String TAG = "btgnss_service";
    public static final String BLE_GAP_SCAN_MODE = "ble_gap_scan_mode";
    public static final UUID nordic_uart_service_uuid = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E");
    public static final UUID qstarz_chrc_tx_uuid = UUID.fromString("6E400004-B5A3-F393-E0A9-E50E24DCCA9E");
    public static final UUID nus_chrc_tx_uuid = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E");
    static final String[] SATS_USED_KEYS = new String[]{"GP_n_sats_used", "GL_n_sats_used", "GA_n_sats_used", "GB_n_sats_used", "GQ_n_sats_used",
            "GI_n_sats_used"}; // every system nmea_parser.rs counts (NavIC: R21-B3)

    gnss_link g_rfcomm_mgr = null; // the receiver link, whatever its source
    volatile String m_source = SOURCE_BT;
    ntrip_conn_mgr m_ntrip_conn_mgr = null;

    Thread m_connect_thread = null;
    Thread m_ntrip_connecting_thread = null;
    Handler m_handler = new Handler();
    String m_bdaddr = "";
    volatile String m_dev_name = ""; // shown to the user instead of the address
    boolean m_auto_reconnect = false;
    boolean m_secure_rfcomm = true;
    Class m_target_activity_class;
    int m_icon_id;
    int m_ntrip_cb_count;
    int m_ntrip_cb_count_added_to_send_buffer;
    HashMap<String, Object> m_start_connect_args;

    boolean m_ubx_mode = true;
    boolean m_ubx_send_enable_extra_used_packets = true;
    boolean m_send_gga_to_ntrip = true;
    boolean m_all_ntrip_params_specified = false;
    long m_last_ntrip_gga_send_ts = 0;
    public static final long SEND_GGA_TO_NTRIP_EVERY_MILLIS = 29 * 1000;
    //{ntrip_user=null, ntrip_mountpoint=null, secure=true, autostart=false, ntrip_pass=null, ble_gap_scan_mode=false, reconnect=false, log_bt_rx_log_uri=, mock_location_timestamp_offset_millis=0, bdaddr=98:D3:61:FD:78:33, ntrip_host=igs-ip.net, ntrip_port=2101, disable_ntrip=false}
    public static final String BT_ARG_SECURE = "secure";
    public static final String BT_ARG_AUTOSTART = "autostart";
    public static final String BT_ARG_RECONNECT = "reconnect";
    public static final String BT_ARG_BDADDR = "bdaddr";
    public static final String BT_ARG_LOG_BT_RX_URI = "log_bt_rx_log_uri";
    public static final String BT_ARG_MOCK_USE_SYSTEM_TIMESTAMP = "mock_timestamp_use_system_time";
    public static final String BT_ARG_MOCK_TIMESTAMP_OFFSET_SECS = "mock_timestamp_offset_secs";
    public static final String BT_ARG_MOCK_LAT_OFFSET_METERS = "mock_lat_offset_meters";
    public static final String BT_ARG_MOCK_LON_OFFSET_METERS = "mock_lon_offset_meters";
    public static final String BT_ARG_MOCK_ALT_OFFSET_METERS = "mock_alt_offset_meters";
    public static final String BT_ARG_DEVICE_CEP = "device_cep";
    // receiver source (BETA for usb and tcp); absent = "bt", the behaviour before it existed
    public static final String BT_ARG_SOURCE = "source";
    public static final String SOURCE_BT = "bt";
    public static final String SOURCE_USB = "usb";
    public static final String SOURCE_TCP = "tcp";
    public static final String SOURCE_DEMO = "demo"; // an NMEA file replayed, labelled DEMO everywhere
    public static final String SOURCE_SERIAL = "serial"; // a /dev/tty* port of the device (experimental, WP16)
    public static final String BT_ARG_USB_DEVICE_NAME = "usb_device_name";
    public static final String BT_ARG_USB_VENDOR_ID = "usb_vendor_id";
    public static final String BT_ARG_USB_PRODUCT_ID = "usb_product_id";
    public static final String BT_ARG_USB_BAUD = "usb_baud";
    public static final String BT_ARG_TCP_HOST = "tcp_host";
    public static final String BT_ARG_TCP_PORT = "tcp_port";

    FusedLocationProviderClient fusedClient;
    public static final String[] BT_CONNECT_ARGS = {
            BT_ARG_BDADDR,
            BT_ARG_SECURE,
            BT_ARG_RECONNECT,
            BT_ARG_AUTOSTART,
            BT_ARG_LOG_BT_RX_URI,
            BT_ARG_DEVICE_CEP,
            BT_ARG_SOURCE,
            BT_ARG_USB_DEVICE_NAME,
            BT_ARG_USB_VENDOR_ID,
            BT_ARG_USB_PRODUCT_ID,
            BT_ARG_USB_BAUD,
            BT_ARG_TCP_HOST,
            BT_ARG_TCP_PORT,
            serial_port.ARG_PATH,
            serial_port.ARG_BAUD,
            usb_radio.ARG_SRC,
            usb_radio.ARG_NAME,
            usb_radio.ARG_VID,
            usb_radio.ARG_PID,
            usb_radio.ARG_BAUD,
            usb_radio.ARG_PORT,
            connect_reach.ARG_USB_PORT,
            connect_reach.ARG_RECONNECT_SECS,
            connect_reach.ARG_RECONNECT_MAX,
            connect_reach.ARG_DEMO_URI,
            connect_reach.ARG_DEMO_MOCK,
            gsv_ask.ARG,
            gsv_ask.ARG_UBLOX, gsv_ask.ARG_HEMISPHERE, gsv_ask.ARG_QUECTEL, gsv_ask.ARG_UNICORE, gsv_ask.ARG_MTK, gsv_ask.ARG_SIRF,
            gsv_ask.ARG_GARMIN, gsv_ask.ARG_AIROHA, gsv_ask.ARG_SKYTRAQ, gsv_ask.ARG_CASIC, gsv_ask.ARG_ST,
            connect_reach.ARG_BT_LE,
            connect_reach.ARG_BT_NAME,
            track_rules.ARG_INTERVAL_S,
            track_rules.ARG_MIN_SPEED_KMH,
            track_rules.ARG_MAX_FILE_MB,
            track_rules.ARG_SPACE_MB,
            track_files.ARG_CSV,
            track_files.ARG_RAW,
            "rec_gpx", // track_writers.ARG
            "rec_geojson",
            "rec_kml",
            track_files.ARG_NMEA,
            track_files.ARG_SPEED,
            track_files.ARG_ACCURACY,
            track_rules.ARG_GATE_ACC_CM,
            track_rules.ARG_GATE_FIX,
            track_rules.ARG_GATE_AGE_S,
    };

    public static final String[] BT_MOCK_ARGS = {
            BT_ARG_MOCK_USE_SYSTEM_TIMESTAMP,
            BT_ARG_MOCK_TIMESTAMP_OFFSET_SECS,
            BT_ARG_MOCK_LAT_OFFSET_METERS,
            BT_ARG_MOCK_LON_OFFSET_METERS,
            BT_ARG_MOCK_ALT_OFFSET_METERS,
            mock_opts.ARG_SEND,
            mock_opts.ARG_ALT_REF,
            mock_opts.ARG_ANTENNA_H,
            mock_opts.ARG_HOLD_KMH,
            mock_opts.ARG_COMPASS,
            datum.ARG,
            datum.ARG_CUSTOM,
    };


    public static final String NTRIP_ARG_HOST = "ntrip_host";
    public static final String NTRIP_ARG_PORT = "ntrip_port";
    public static final String NTRIP_ARG_MOUNTPOINT = "ntrip_mountpoint";
    public static final String NTRIP_ARG_USER = "ntrip_user";
    public static final String NTRIP_ARG_PASS = "ntrip_pass";
    public static final String NTRIP_ARG_DISABLE = "disable_ntrip";
    // the active corrections profile as flat args (Tasker's config can set each, WP1)
    public static final String[] NTRIP_CONNECT_ARGS = {NTRIP_ARG_HOST, NTRIP_ARG_PORT, NTRIP_ARG_MOUNTPOINT, NTRIP_ARG_USER, NTRIP_ARG_PASS, NTRIP_ARG_DISABLE,
            ntrip_cfg.K_TYPE, ntrip_cfg.K_TLS, ntrip_cfg.K_VERSION, ntrip_cfg.K_GGA, ntrip_cfg.K_GGA_SRC, ntrip_cfg.K_GGA_POS, ntrip_cfg.K_GGA_EVERY};
    volatile ntrip_cfg m_ntrip_cfg = null; // null (tests without the constructor): the behaviour before profiles
    volatile String m_ntrip_reason = null; // why corrections are not flowing, for the screen
    volatile ntrip_stats m_ntrip_stats = null; // created at the first try
    long m_fixed_gga_ns = 0; // the watch loop's last typed-position GGA (0 = none this stream)
    // WP14, no initializers (tests build the service without its constructor):
    volatile int m_ntrip_tries; // tries since the last stream that held a minute: the back-off
    volatile long m_ntrip_away_ns; // the receiver link was lost and the caster kept (0 = not away)
    volatile long m_ntrip_dropped_away; // correction bytes that came while the receiver was away
    volatile phone_fix.state m_phone_fix; // the phone's own position for the caster's GGA
    volatile phone_loc_shell m_phone_loc;
    volatile boolean m_phone_loc_permitted = true;
    volatile boolean m_rec_rtcm; // save the corrections data beside the recording
    volatile OutputStream m_rtcm_fos;
    volatile File logfile_rtcm;
    volatile long m_rtcm_bytes;
    volatile boolean m_rec_hk_wanted; // the corrections thread reached a megabyte: housekeeping at the receiver's next read
    // Guards the swap of a recording's file set (roll, close) against the corrections thread's
    // writes. Lock order: REC_SET, then Log's own; nothing called under it takes REC_SET again
    // from another thread or waits for one. Liveness: test_review_r12c.
    static final Object REC_SET = new Object();
    volatile String m_rec_stamp; // the open recording's file set, <yyyy-MM-dd_HH-mm-ss>[_n]
    String m_log_bt_rx_log_uri = "";
    boolean m_disable_ntrip = false;
    boolean m_ble_qstarz_mode = false; // kept for backward compat, now also true for BLE NUS NMEA devices
    boolean m_ble_mode = false;
    OutputStream m_log_bt_rx_fos = null;
    OutputStream m_log_bt_rx_csv_fos = null;
    long log_bt_rx_bytes_written = 0;
    public static bluetooth_gnss_service curInstance = null;
    boolean mock_location_timestamp_use_system_time = false;
    double mock_timestamp_offset_secs = 0.0;
    double mock_lat_offset_meters = 0.0;
    double mock_lon_offset_meters = 0.0;
    double mock_alt_offset_meters = 0.0;
    public static final double latlonMetersToDegMultiplier = 1.0 / 111_320.0;

    public static final String POSITION_UPDATE_INTENT_ACTION = "com.clearevo.libbluetooth_gnss_service.POSITION_UPDATE";
    public static final String PARSED_NMEA_UPDATE_INTENT_ACTION = "com.clearevo.libbluetooth_gnss_service.PARSED_NMEA_UPDATE";
    public static final String INTENT_EXTRA_DATA_JSON_KEY = "data_json";

    public void setLiveArgs(HashMap<String, Object> connectArgs)
    {
        // values come from Dart (Double), Gson (Double) or Tasker (String)
        mock_location_timestamp_use_system_time = arg_bool(connectArgs, BT_ARG_MOCK_USE_SYSTEM_TIMESTAMP, true);
        mock_timestamp_offset_secs = arg_double(connectArgs, BT_ARG_MOCK_TIMESTAMP_OFFSET_SECS, 0);
        mock_lat_offset_meters = arg_double(connectArgs, BT_ARG_MOCK_LAT_OFFSET_METERS, 0);
        mock_lon_offset_meters = arg_double(connectArgs, BT_ARG_MOCK_LON_OFFSET_METERS, 0);
        mock_alt_offset_meters = arg_double(connectArgs, BT_ARG_MOCK_ALT_OFFSET_METERS, 0);
        mock_opts_set(mock_opts.from_args(connectArgs));
        datum_set(connectArgs);
        geoid_drop(); // a model imported since is opened at the next fix
    }

    // WP18 datum transformation and geoid model; no initializers (tests build the service without its constructor)
    volatile datum.params m_datum;
    String m_datum_logged;
    volatile geoid_grid.reader m_geoid;
    volatile boolean m_geoid_tried;
    String m_geoid_src_told;

    void datum_set(Map<String, Object> a) {
        final datum.params p = datum.from_args(a);
        m_datum = p;
        final String line = datum.for_log(p, datum.custom_for_log(a == null ? null : a.get(datum.ARG_CUSTOM)));
        if (!line.equals(m_datum_logged)) {
            m_datum_logged = line;
            log(TAG, line);
        }
    }

    // the imported model's place; a seam (null on a JVM without a Context)
    File geoid_file() {
        try {
            return new File(new File(getFilesDir(), geoid_grid.DIR), geoid_grid.FILE);
        } catch (Throwable t) {
            return null;
        }
    }

    // opened once per setting change, on the fix thread
    geoid_grid.reader geoid_reader() {
        geoid_grid.reader r = m_geoid;
        if (r != null || m_geoid_tried)
            return r;
        m_geoid_tried = true;
        final String[] why = new String[1];
        r = geoid_grid.open(geoid_file(), why);
        m_geoid = r;
        log(TAG, r == null ? "geoid model: not used (" + why[0] + ")" : geoid_grid.for_log(r.h));
        return r;
    }

    void geoid_drop() {
        final geoid_grid.reader r = m_geoid;
        m_geoid = null;
        m_geoid_tried = false;
        m_geoid_src_told = null;
        if (r != null)
            geoid_grid.close(r);
    }

    // mock options (WP7): no initializers (tests build the service without its constructor)
    volatile mock_opts.opts m_mock_opts;
    volatile mock_opts.hold m_hold; // written by the fix path; setLiveArgs only drops it
    volatile mock_opts.course m_course; // course filter (WP14): written by the fix path; setLiveArgs only drops it
    volatile compass_shell m_compass;
    volatile boolean m_compass_tried;
    String m_mock_opts_logged;

    void mock_opts_set(mock_opts.opts o) {
        final mock_opts.opts was = mock_opts.or_default(m_mock_opts);
        m_mock_opts = o;
        m_hold = null; // a changed setting starts a new anchor
        m_course = null;
        final String line = mock_opts.for_log(o);
        if (!line.equals(m_mock_opts_logged)) {
            m_mock_opts_logged = line;
            log(TAG, "mock options: " + line);
        }
        if (was.send && !o.send)
            deactivate_mock_location(); // apps stop getting our positions at once
        if (!o.compass)
            compass_stop();
    }

    void compass_stop() {
        final compass_shell c = m_compass;
        m_compass = null;
        m_compass_tried = false;
        if (c != null)
            c.stop();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // If we get killed, after returning from here, restart
        log(TAG, "onStartCommand");
        Log.logObserver = this;
        // a session already connecting or connected (Tasker CONNECT, a second tap, auto-reconnect
        // on or off) is left as it is: no new args, counters or log files
        final boolean busy = link_busy();
        // the person's Disconnect reached Java before this start reached the service (R8-C1)
        final boolean cancelled = !busy && start_cancelled(start_args(intent));
        if (!cancelled)
            g_exiting = false;
        if (!busy && !cancelled) {
            m_link_gen++; // with the flags below: an older connect thread no longer reads them as its own
            m_link_last_fail = null; // the person's (or another app's) start: its story is written in full
            m_link_drop_ns = 0;
            m_link_drops = 0;
            closing = false;
            m_link_lost = false;
            m_stop_gen_start = g_stop_gen.get(); // a Disconnect after this is this session's (R38-1)
            m_alarm_session++; // alarms from an earlier session end quietly
            gga_only_reset();
            m_gsv_ask = new gsv_ask.state(); // one request per session (R40-5)
            rec_new_session();
            view_feed.reset(3); // a new session: no line, track or samples from the last one (as the app's connect())
        }
        // a refusal belongs to the start it happened in; the activity keeps this instance
        // bound, so the next start must try startForeground again (else the FGS timeout crashes)
        m_fgs_refused = false;
        m_notif_tap_action = null;
        // every startForegroundService must be answered by startForeground: the flag can be stale
        // (Android 9-13 silently ignores startForeground for a battery-restricted app)
        m_start_gen++;
        m_last_start_id = startId;
        m_started = true;
        m_idle_stopped = false;
        m_idle_since_ns = 0;
        m_was_foreground_at_start = m_is_foreground;
        m_is_foreground = false;
        // needed by every notification, including the "Not connected" one below
        m_target_activity_class = MainActivity.class;
        m_icon_id = R.mipmap.ic_launcher;

        curInstance = this;

        if (busy) {
            log(TAG, "onStartCommand: a session is already connecting or connected - left as it is");
            final String t = m_notif_title, x = m_notif_text;
            try {
                start_foreground(t == null || t.isEmpty() ? "Connecting..." : t, x == null ? "" : x, "");
            } catch (Throwable tr) {
                log(TAG, "start_foreground failed: " + tr);
            }
        } else if (cancelled) {
            log(TAG, "onStartCommand: Disconnect came after this start was asked for - not connecting");
            final String t = m_notif_title, x = m_notif_text;
            try {
                // every startForegroundService must be answered, then the start is ended below
                start_foreground(t == null || t.isEmpty() ? "Disconnected" : t, x == null ? "" : x, "");
            } catch (Throwable tr) {
                log(TAG, "start_foreground failed: " + tr);
            }
        } else {
            try {
                final HashMap<String, Object> connectArgs = args_of_start(intent);
                if (connectArgs == null) {
                    if (start_problem == null)
                        start_problem = "No connect settings";
                } else {
                    log(TAG, "onStartCommand args: "+args_for_log(connectArgs));
                    session_started(connectArgs);
                    m_source = parse_source(connectArgs.get(BT_ARG_SOURCE));
                    m_bdaddr = normalize_bdaddr((String) connectArgs.get(BT_ARG_BDADDR)); // Android wants upper case
                    if (SOURCE_BT.equals(m_source) && (m_bdaddr == null || m_bdaddr.isEmpty())) {
                        throw new Exception("invalid arg: "+BT_ARG_BDADDR+" val: "+m_bdaddr);
                    }
                    if (!SOURCE_BT.equals(m_source))
                        m_dev_name = stream_label(m_source, connectArgs); // also validates the args
                    m_secure_rfcomm = arg_bool(connectArgs, BT_ARG_SECURE, true);
                    m_auto_reconnect = arg_bool(connectArgs, BT_ARG_RECONNECT, false);
                    reach_args(connectArgs);
                    rec_args(connectArgs);
                    nmea_out_args(connectArgs);
                    m_alarm_cfg = alarm_rules.from_args(connectArgs);
                    m_log_bt_rx_log_uri = (String) connectArgs.get(BT_ARG_LOG_BT_RX_URI);
                    m_disable_ntrip = arg_bool(connectArgs, NTRIP_ARG_DISABLE, false);
                    // text from Dart and Tasker, a number from the web screen (JSON: 3.0 arrives as 3)
                    m_device_cep = arg_double(connectArgs, BT_ARG_DEVICE_CEP, m_device_cep);
                    setLiveArgs(connectArgs);

                    if (m_log_bt_rx_log_uri != null) {
                        String log_uri = m_log_bt_rx_log_uri;
                        if (!log_uri.isEmpty() && !link_busy()) { // the running session keeps its files
                            curInstance.prepare_log_output_streams();
                        }
                    }

                    if (m_auto_reconnect) {
                        start_auto_reconnect_thread(connectArgs);
                    } else {
                        connect(connectArgs);
                    }
                }
            } catch (Exception e) {
                String msg = "bluetooth_gnss_service: startservice: parse intent failed - cannot start... - exception: " + getStackTraceString(e);
                log(TAG, msg);
                start_problem = "Could not read the connect settings";
            }
        }

        // started with startForegroundService(): Android kills the app if no path calls startForeground
        if (!m_is_foreground && !m_fgs_refused) {
            try {
                String[] t = start_text(start_problem, dev_label());
                start_foreground(t[0], t[1], "");
            } catch (Throwable tr) {
                log(TAG, "start_foreground failed: " + tr);
            }
        }
        start_problem = null;
        // a session waiting to reconnect (started after that Disconnect) keeps the service
        if (cancelled && !session_live())
            start_end(startId);
        return restart_policy(Build.VERSION.SDK_INT);
    }

    // ---- a start the person cancelled before it arrived (R8-C1) ----
    // MainActivity answers "connect" and starts the service from a thread, and Android delivers
    // the start later still; a Disconnect in between found nothing to stop and the session then
    // started. Each start the app asks for carries the count of stops so far; a start that
    // arrives with an older count is not taken up. Starts without it (boot, broadcast) and
    // redelivered ones (a new process counts from 0) are never cancelled.
    public static final String ARG_STOP_GEN = "start_stop_gen";
    static final java.util.concurrent.atomic.AtomicInteger g_stop_gen = new java.util.concurrent.atomic.AtomicInteger();

    /** main thread, where the app asks for a start */
    public static void start_mark(Map<String, Object> args) {
        args.put(ARG_STOP_GEN, g_stop_gen.get());
    }

    /** the person's (or Tasker's) Disconnect */
    public static void user_stop() {
        g_stop_gen.incrementAndGet();
        com.clearevo.bluetooth_gnss.share_sender.stop("disconnect"); // the person's Disconnect ends a share too (phase 6)
    }

    public static boolean start_cancelled(Map<String, ?> args) {
        return args != null && start_cancelled(args.get(ARG_STOP_GEN), g_stop_gen.get());
    }

    static boolean start_cancelled(Object mark, int stops_now) {
        return mark instanceof Number && stops_now > ((Number) mark).intValue();
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> start_args(Intent intent) {
        try {
            return intent == null ? null : (Map<String, Object>) intent.getSerializableExtra("args");
        } catch (Throwable tr) {
            return null; // the start's own branch reports it
        }
    }

    // ends a start that was answered with startForeground but takes up no session; a seam for JVM tests
    void start_end(int start_id) {
        try {
            stopForeground(true);
        } catch (Throwable tr) {
            // stopSelf removes it too
        }
        m_is_foreground = false;
        stopSelf(start_id); // a no-op if a newer start already reached the system
    }

    public static final String log_uri_pref_key = "flutter.pref_log_uri";

    // the last failed connect try (fail_key; null = none since the last link or the person's start):
    // a try after it runs quiet and writes only a counted line (L6-J2: a receiver off all night)
    volatile String m_link_last_fail = null;
    // the quiet switch of a retry's connect thread: lifted once the link holds LINK_STEADY_NS
    volatile AtomicBoolean m_link_quiet = null;
    // when the current link came up (monotonic; not reset by close(): the connect thread reads it after)
    volatile long m_link_came_ns = 0;
    static final long LINK_STEADY_NS = 60_000_000_000L;
    static final String LINK_DROP_KEY = "link: the receiver keeps dropping the link";
    // a receiver link that keeps dropping (edge of range, a flaky adapter): drops under this apart
    // are one episode - counted, quiet retries - which ends only when a link holds this long
    static final long LINK_EPISODE_NS = 600_000_000_000L; // 10 min
    volatile long m_link_drop_ns = 0; // the last unexpected loss of a connected link (0 = none in this episode)
    volatile int m_link_drops = 0;    // losses in this episode

    // the drop just seen is part of an episode: the link held under a minute, or the last drop was recent
    static boolean drop_in_episode(long came_ns, long last_drop_ns, long now_ns) {
        return (came_ns != 0 && now_ns - came_ns < LINK_STEADY_NS) || (last_drop_ns != 0 && now_ns - last_drop_ns < LINK_EPISODE_NS);
    }

    // how long a link must hold to end the failure: a minute, LINK_EPISODE_NS once it dropped twice
    static long steady_needed_ns(String failed, int drops) {
        return LINK_DROP_KEY.equals(failed) && drops >= 2 ? LINK_EPISODE_NS : LINK_STEADY_NS;
    }

    // watch loop, once a second: a link that came up after failures and held long enough ends the failure
    void link_steady(long now) {
        final String failed = m_link_last_fail;
        final long up = m_link_up_ns;
        final int drops = m_link_drops;
        if (failed == null || up == 0 || now - up < steady_needed_ns(failed, drops))
            return;
        m_link_last_fail = null;
        m_link_drop_ns = 0;
        m_link_drops = 0;
        final AtomicBoolean q = m_link_quiet;
        if (q != null)
            q.set(false);
        if (steady_needed_ns(failed, drops) == LINK_EPISODE_NS)
            log(TAG, "link: up for " + (LINK_EPISODE_NS / 60_000_000_000L) + " min after failing with: " + failed + " (" + drops
                    + " drops, " + Log.repeat_count(LINK_UP_KEY) + " reconnects in this episode)");
        else
            log(TAG, "link: up for a minute after failing with: " + failed);
        Log.repeat_reset(failed);
        Log.repeat_reset(LINK_DROP_KEY);
        Log.repeat_reset(LINK_UP_KEY);
        app_trace.told_reset();
    }
    static final String LINK_UP_KEY = "link: up again after failing";

    void connect(HashMap<String, Object> connectArgs) {
        final AtomicBoolean caller = Log.quiet_switch();
        final boolean again = m_link_last_fail != null;
        if (again)
            m_link_quiet = Log.set_quiet(true); // the connect thread started below shares it
        try {
            connect_session(connectArgs);
        } finally {
            Log.restore_quiet(caller);
        }
    }

    void connect_session(HashMap<String, Object> connectArgs) {
        // as in onStartCommand: bumped where the flags are reset, and only for a start that is
        // not busy - a second connect() beside a live link must leave that link its own (R5-C1)
        if (m_bdaddr == null || !link_busy()) {
            m_link_gen++;
            closing = false;
            m_link_lost = false;
            gga_only_reset();
            view_feed.reset(1); // also each auto-reconnect try: no "sent" line from the last link; the track stays (P4-1)
        }
        {
            m_start_connect_args = connectArgs;
            if (m_bdaddr == null) {
                String msg = "bluetooth_gnss_service: startservice: Target Bluetooth device not specifed - cannot start...";
                log(TAG, msg);
                toast(msg);
                start_problem = "No Bluetooth device selected";
            } else {
                log(TAG, "onStartCommand got bdaddr");
                if (link_busy()) {
                    // already connecting or connected: foreground again (startForegroundService
                    // requires it) with the notification as it is, nothing else changes
                    log(TAG, "onStartCommand: a session is already connecting or connected");
                    final String t = m_notif_title, x = m_notif_text;
                    start_foreground(t == null || t.isEmpty() ? "Connecting..." : t, x == null ? "" : x, "");
                    return;
                }
                // foreground first: if Android refuses, do not open the receiver link at all
                start_foreground("Connecting...", dev_label(), "");
                if (m_fgs_refused)
                    return;
                if (need_reopen_logs(m_log_bt_rx_log_uri, m_log_bt_rx_fos))
                    prepare_log_output_streams(); // auto-reconnect after close() dropped them
                int start_ret = connect(connectArgs, m_bdaddr, m_secure_rfcomm, getApplicationContext());
                if (start_ret != 0 && start_ret != RET_EXP_OFF) { // exp_refuse wrote its own notification
                    start_problem = "Connect failed";
                    updateNotification("Not connected", "Could not connect to " + dev_label(), "");
                    if (!is_auto_reconnecting())
                        outputs_stop("could not start"); // no session, no retry: no output left listening
                }
                ntrip_session(m_start_connect_args);
                //ntrip connection would start after we get next gga bashed on this m_all_ntrip_params_specified flag
                // no session came of this start (refused, failed before its thread, or its thread
                // already failed and closed): nobody would stop the phone's location again (R18-C1)
                if (!session_live())
                    phone_loc_stop();
            }
        }
    }

    public void start_ntrip_conn_if_specified_but_not_connected() {

        if (!m_all_ntrip_params_specified) {
            return;
        }

        if (m_disable_ntrip) {
            return;
        }

        if (m_radio_chosen)
            return; // one corrections source per session: the USB radio (WP16)

        // called per GGA (10 a second at 10 Hz): the steady states log nothing
        if (is_trying_ntrip_connect() || is_ntrip_connected())
            return;

        try {
            if (ntrip_link_rules.retry_due(last_ntrip_connect_retry, mono_ms(), m_ntrip_tries)) {
                m_ntrip_tries++; // reset by a stream that holds a minute (ntrip_steady)
                if (m_all_ntrip_params_specified) {
                    if (m_ntrip_last_fail == null)
                        log(TAG, "start_ntrip_conn_if_specified call connect_ntrip() since m_all_ntrip_params_specified true");
                    int port = -1;
                    try {
                        // the settings screen accepts "2101 " (its check trims): so does this
                        final ntrip_cfg c = m_ntrip_cfg;
                        if (c != null) {
                            connect_ntrip(c);
                        } else {
                            port = Integer.parseInt(String.valueOf(m_start_connect_args.get(NTRIP_ARG_PORT)).trim());
                            connect_ntrip((String) m_start_connect_args.get(NTRIP_ARG_HOST), port, (String) m_start_connect_args.get(NTRIP_ARG_MOUNTPOINT), (String) m_start_connect_args.get(NTRIP_ARG_USER), (String) m_start_connect_args.get(NTRIP_ARG_PASS));
                        }
                    } catch (Exception e) {
                        // every 10 s while GGA arrives: written once, then counted (L6-J3)
                        m_ntrip_reason = ntrip_reason.of(e);
                        ntrip_fail("ntrip start: " + fail_key(e), "call connect_ntrip exception: " + Log.short_stack(e, 6));
                    }
                } else {
                    log(TAG, "dont call connect_ntrip() since m_all_ntrip_params_specified false");
                }
                last_ntrip_connect_retry = mono_ms();
            }
        } catch (Exception e) {
            log(TAG, "start_ntrip_conn_if_specified exception: " + getStackTraceString(e));
        }
    }

    long last_ntrip_connect_retry = 0;

    public boolean is_bt_connected() {
        final gnss_link l = g_rfcomm_mgr;
        return l != null && l.is_connected();
    }

    // Receiver data page: the link is up and writes what it is given
    public boolean link_takes_writes() {
        final gnss_link l = g_rfcomm_mgr;
        return l != null && l.is_connected() && l.takes_writes();
    }

    // Receiver data page's send: through the link's own bounded write queue; logged as kind and
    // length only. A file's parts are not logged one by one (the page writes one line for it).
    public String rx_send(byte[] data, String kind) {
        final String exp = rx_tap.send_feature(kind);
        if (exp != null && !exp_allows(exp)) { // WP17: the app greys these out; a send that gets here anyway is refused
            Log.repeat(TAG, "experimental off: " + exp, "experimental: " + exp + " is turned off - not sent to the receiver");
            return rx_tap.EXP_OFF;
        }
        final gnss_link l = g_rfcomm_mgr;
        final boolean up = l != null && l.is_connected();
        final String st = rx_tap.send_check(up, up && l.takes_writes(), data);
        if (!rx_tap.SENT.equals(st))
            return st;
        l.add_send_buffer(raw_rec.tx(l, data));
        live_rows.tx(data);
        if (!"file".equals(kind))
            log(TAG, rx_tap.send_log_text(kind, data.length));
        return st;
    }

    // Receiver data page's Save: the rx log the Settings switch starts at connect, started or
    // stopped in the running session (main thread, as close() and the CSV writer)
    /** Record pressed: the file types chosen now (WP12), when no recording is open. */
    public boolean rx_log_set(boolean on, Map<String, Object> types) {
        if (on && types != null && m_log_bt_rx_fos == null) {
            m_rec_formats = track_files.from_args(types);
            log(TAG, track_files.for_log(m_rec_formats));
        }
        return rx_log_set(on);
    }

    public boolean rx_log_set(boolean on) {
        if (on) {
            if (m_log_bt_rx_fos == null && logfile_folder != null) {
                m_log_bt_rx_log_uri = logfile_folder.getAbsolutePath();
                rec_new_session();
                prepare_log_output_streams();
                log(TAG, "receiver data: saving started from the Receiver data page");
            }
            return m_log_bt_rx_fos != null;
        }
        m_log_bt_rx_log_uri = "";
        final boolean was = m_log_bt_rx_fos != null;
        close_log_files();
        if (was)
            log(TAG, "receiver data: saving stopped from the Receiver data page");
        return true;
    }

    // ---- track recording (WP5): rules in track_rules; fields read with defaults (tests build the
    // service without its constructor). Files are named and listed only on screen, never in the trace.
    volatile int m_rec_interval_s, m_rec_min_kmh, m_rec_max_file_mb, m_rec_space_mb;
    volatile boolean m_rec_paused;
    volatile String m_rec_marker; // for the raw log, written by the reader before its next bytes
    volatile boolean m_rec_kept; // files kept open over a lost link: the next link is a new segment
    volatile int m_rec_seg; // the CSV's segment column is this + 1
    long m_rec_last_row_ms; // GNSS time of the last CSV row
    long m_rec_csv_bytes;
    // WP12: which files a recording has, and the open track / NMEA files (track_files is the shell)
    volatile track_files.formats m_rec_formats;
    volatile track_files.track[] m_rec_tracks;
    volatile track_files.nmea m_rec_nmea;

    track_files.formats rec_fmt() {
        final track_files.formats f = m_rec_formats;
        return f == null ? track_files.DEFAULT : f;
    }

    void rec_args(Map<String, Object> a) {
        m_rec_interval_s = track_rules.interval_s(a.get(track_rules.ARG_INTERVAL_S));
        m_rec_min_kmh = track_rules.bounded(a.get(track_rules.ARG_MIN_SPEED_KMH), track_rules.MAX_MIN_SPEED_KMH);
        m_rec_max_file_mb = track_rules.bounded(a.get(track_rules.ARG_MAX_FILE_MB), track_rules.MAX_FILE_MB);
        m_rec_space_mb = track_rules.bounded(a.get(track_rules.ARG_SPACE_MB), track_rules.MAX_SPACE_MB);
        m_rec_formats = track_files.from_args(a);
        m_rec_rtcm = arg_bool(a, ARG_NTRIP_REC, false);
        log(TAG, track_rules.options_text(m_rec_interval_s, m_rec_min_kmh, m_rec_max_file_mb, m_rec_space_mb));
        log(TAG, track_files.for_log(m_rec_formats)
                + (m_rec_rtcm && track_files.count(rec_fmt()) > 0 ? ", corrections data saved" : ""));
        m_rec_gate = track_rules.gate_from(a);
        log(TAG, track_rules.gate_text(m_rec_gate));
    }

    // WP18 recording gate: positions held back this recording, and the last reason (screen only)
    volatile track_rules.gate m_rec_gate;
    volatile long m_rec_gated;
    volatile String m_rec_gate_why;
    String m_rec_gate_told; // the trace gets one line per change of reason

    // true = record this fix; counts and tells (once per change) the ones held back
    boolean rec_gate_pass(double acc_m, Map<String, Object> p) {
        final String why = track_rules.gate_why_params(m_rec_gate, acc_m, p);
        m_rec_gate_why = why;
        if (!java.util.Objects.equals(why, m_rec_gate_told)) {
            m_rec_gate_told = why;
            Log.always(TAG, why == null ? "recording gate: positions recorded again" : "recording gate: holding positions back (" + why + ")");
        }
        if (why == null)
            return true;
        m_rec_gated++;
        return false;
    }

    // NMEA output (WP6): started with the session, stopped where the session ends (close() without
    // auto-reconnect, give-up, a failed link with no retry, onDestroy). A DEMO replay goes out only
    // with demo_mock, as it reaches the mock providers.
    void nmea_out_args(Map<String, Object> a) {
        // WP17: NTRIP server / local caster and UDP / Bluetooth output, each behind its experimental switch
        out_extra.start_shared(a, this::exp_allows, !connect_reach.demo_may_mock(m_source, m_demo_mock));
        final nmea_out_rules.config c = nmea_out_rules.from_args(a);
        if (!c.any()) {
            nmea_out.stop_shared("off for this session");
            return;
        }
        if (!connect_reach.demo_may_mock(m_source, m_demo_mock)) {
            nmea_out.stop_shared("DEMO replay");
            log(TAG, "output: off for a DEMO replay (its sending to other apps is off)");
            return;
        }
        log(TAG, nmea_out_rules.for_log(c));
        nmea_out.start_shared(c);
    }

    // every output of the session ends together (WP6 NMEA TCP, WP17 server / caster / UDP / Bluetooth)
    static void outputs_stop(String why) {
        nmea_out.stop_shared(why);
        out_extra.stop_shared(why);
    }

    // one fix -> one location CSV row, if the recording takes it (paused, interval, minimum speed)
    void rec_row(long mock_ts, double lat, double lon, double alt, long gnss_ts, double hdop, double vdop, double acc, double vacc,
                 int n_sats, double speed_m_s, double bearing) {
        rec_row(mock_ts, lat, lon, alt, gnss_ts, hdop, vdop, acc, vacc, n_sats, speed_m_s, bearing, null);
    }

    // fields: the parser's fields of this fix, for the recording gate (fix quality, correction age)
    void rec_row(long mock_ts, double lat, double lon, double alt, long gnss_ts, double hdop, double vdop, double acc, double vacc,
                 int n_sats, double speed_m_s, double bearing, Map<String, Object> fields) {
        final OutputStream csv = m_log_bt_rx_csv_fos;
        if (csv == null || m_rec_paused || !rec_gate_pass(acc, fields) || !track_rules.row_due(m_rec_last_row_ms, gnss_ts, m_rec_interval_s * 1000L)
                || !track_rules.speed_ok(speed_m_s, m_rec_min_kmh))
            return;
        boolean mb = false;
        if (!track_files.is_off(csv)) { // else the CSV is switched off for this recording
            try {
                final byte[] row = csv_line(mock_ts, java.time.ZoneId.systemDefault(), lat, lon, alt, gnss_ts, hdop, vdop, acc, vacc, n_sats,
                        speed_m_s, bearing, m_rec_seg + 1).getBytes(java.nio.charset.StandardCharsets.US_ASCII);
                csv.write(row);
                csv.flush();
                final long before = m_rec_csv_bytes;
                m_rec_csv_bytes += row.length;
                mb = before / track_rules.MB != m_rec_csv_bytes / track_rules.MB;
            } catch (Exception e) {
                Log.repeat(TAG, "write csv " + fail_key(e), "WARNING: write csv exception: " + Log.short_stack(e, 6));
            }
        }
        m_rec_last_row_ms = gnss_ts;
        final track_files.track[] tracks = m_rec_tracks;
        if (tracks != null) {
            final track_writers.pt p = new track_writers.pt(lat, lon, alt, gnss_ts, hdop, vdop, acc, vacc, n_sats, speed_m_s, bearing, m_rec_seg + 1);
            for (track_files.track t : tracks) {
                if (t == null)
                    continue;
                try {
                    final long before = t.bytes;
                    track_files.point(t, p);
                    mb |= before / track_rules.MB != t.bytes / track_rules.MB;
                } catch (Exception e) {
                    Log.repeat(TAG, "write track " + fail_key(e), "WARNING: write track file exception: " + Log.short_stack(e, 6));
                }
            }
        }
        if (mb)
            rec_housekeeping();
    }

    void rec_new_session() {
        m_rec_paused = false;
        m_rec_marker = null;
        m_rec_kept = false;
        m_rec_seg = 0;
        m_rec_gated = 0;
        m_rec_gate_why = null;
        m_rec_gate_told = null;
    }

    void rec_mark(String what) {
        final String old = m_rec_marker;
        final String m = track_rules.marker(what, System.currentTimeMillis());
        m_rec_marker = track_rules.markers_add(old, m);
        track_files.nmea_mark(m_rec_nmea, m);
    }

    // close() for a lost link while auto-reconnect goes on: the reader is gone, so written here
    void rec_link_lost() {
        final OutputStream fos = m_log_bt_rx_fos;
        m_rec_kept = true;
        try {
            if (fos != null) {
                final String m = track_rules.marker(track_rules.LINK_LOST, System.currentTimeMillis());
                fos.write(m.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                fos.flush();
                track_files.nmea_write_now(m_rec_nmea, m);
            }
        } catch (Exception e) {
            Log.repeat(TAG, "rec marker " + fail_key(e), "recording: could not write the link-lost marker: " + e.getClass().getSimpleName());
        }
    }

    void rec_link_back() {
        if (!m_rec_kept)
            return;
        m_rec_kept = false;
        m_rec_seg++;
        track_files.nmea_link(m_rec_nmea);
        rec_mark(track_rules.LINK_BACK);
    }

    // Pause / resume from the connected screen: nothing is written while paused; a resume is a new segment
    public boolean rec_pause(boolean on) {
        if (m_log_bt_rx_fos == null)
            return false;
        if (on == m_rec_paused)
            return true;
        m_rec_paused = on;
        if (!on)
            m_rec_seg++;
        rec_mark(on ? track_rules.PAUSED : track_rules.RESUMED);
        log(TAG, on ? "recording: paused by the person" : "recording: resumed by the person");
        return true;
    }

    // <stamp>, else <stamp>_2 ...: a roll within the same second must not replace the file just closed
    String rec_stamp(String stamp) {
        for (int n = 1; n < 100; n++) {
            final String st = track_rules.stamp_free(stamp, n);
            boolean free = true;
            for (String suf : track_rules.SUFFIXES)
                free &= !new File(logfile_folder, st + suf).exists();
            if (free)
                return st;
        }
        return stamp + "_" + System.nanoTime();
    }

    // every MB written: roll over at the maximum size, delete the oldest recordings over the cap
    void rec_housekeeping() {
        try {
            final int roll_mb = track_rules.roll_mb(m_rec_max_file_mb, m_rec_space_mb, Math.max(2, rec_file_count()));
            boolean due = track_rules.roll_due(log_bt_rx_bytes_written, roll_mb) || track_rules.roll_due(m_rec_csv_bytes, roll_mb);
            final track_files.track[] tracks = m_rec_tracks;
            if (tracks != null)
                for (track_files.track t : tracks)
                    due |= t != null && track_rules.roll_due(t.bytes, roll_mb);
            final track_files.nmea nm = m_rec_nmea;
            due |= nm != null && track_rules.roll_due(nm.bytes, roll_mb);
            due |= m_rtcm_fos != null && track_rules.roll_due(m_rtcm_bytes, roll_mb);
            if (due) {
                synchronized (REC_SET) {
                    // the person's Stop (main thread) closed the files after this read was written:
                    // a roll now would open a new set and go on recording
                    if (m_log_bt_rx_fos == null)
                        return;
                    log(TAG, "recording: a file reached " + roll_mb + " MB - continuing in new files");
                    prepare_log_output_streams(); // also checks the cap
                }
                return;
            }
            rec_cap_check();
        } catch (Throwable tr) {
            Log.repeat(TAG, "rec housekeeping " + fail_key(tr), "recording: housekeeping failed: " + tr.getClass().getSimpleName());
        }
    }

    void rec_cap_check() {
        final int cap = m_rec_space_mb;
        final File dir = logfile_folder;
        if (cap <= 0 || dir == null)
            return;
        final File[] fs = dir.listFiles();
        if (fs == null)
            return;
        final List<track_rules.file_info> l = new ArrayList<>();
        for (File f : fs) {
            if (f.isFile())
                l.add(new track_rules.file_info(f.getName(), f.length(), f.lastModified()));
        }
        final java.util.Set<String> open = new java.util.HashSet<>(rec_file_names());
        long freed = 0;
        int n = 0;
        for (String name : track_rules.over_cap(l, cap, open)) {
            final File f = new File(dir, name);
            final long len = f.length();
            if (f.delete()) {
                n++;
                freed += len;
            }
        }
        if (n > 0) // counts only: file names are the person's (they hold dates of their trips)
            log(TAG, "recording: deleted the " + n + " oldest recorded files (" + (freed / track_rules.MB) + " MB) to stay under the " + cap + " MB cap");
    }

    /** The files the open recording writes (the web screen's file_delete / file_rename refuse them; never logged). */
    public java.util.List<String> rec_files_open() {
        return rec_file_names();
    }

    // the files of the open recording, every format (screen and the space cap only, never the trace)
    java.util.List<String> rec_file_names() {
        final java.util.ArrayList<String> l = new java.util.ArrayList<>();
        final File rx = logfile_rx, csv = logfile_location;
        if (rx != null)
            l.add(rx.getName());
        if (csv != null)
            l.add(csv.getName());
        final track_files.track[] tracks = m_rec_tracks;
        if (tracks != null)
            for (track_files.track t : tracks)
                if (t != null)
                    l.add(t.file.getName());
        final track_files.nmea nm = m_rec_nmea;
        if (nm != null)
            l.add(nm.file.getName());
        final File rtcm = logfile_rtcm;
        if (rtcm != null)
            l.add(rtcm.getName());
        return l;
    }

    // files a recording of this session can roll at once: the chosen types and (WP14) the corrections data
    int rec_file_count() {
        return track_files.count(rec_fmt()) + (m_rec_rtcm ? 1 : 0);
    }

    java.util.List<Long> rec_file_sizes() {
        final java.util.ArrayList<Long> l = new java.util.ArrayList<>();
        final File rx = logfile_rx, csv = logfile_location;
        if (rx != null)
            l.add(rx.length());
        if (csv != null)
            l.add(csv.length());
        final track_files.track[] tracks = m_rec_tracks;
        if (tracks != null)
            for (track_files.track t : tracks)
                if (t != null)
                    l.add(t.bytes);
        final track_files.nmea nm = m_rec_nmea;
        if (nm != null)
            l.add(nm.file.length());
        final File rtcm = logfile_rtcm;
        if (rtcm != null)
            l.add(rtcm.length());
        return l;
    }

    // the stream objects only; the session's file names stay for the screen until close_log_files
    void close_log_streams() {
        synchronized (REC_SET) {
        final OutputStream rx = m_log_bt_rx_fos, csv = m_log_bt_rx_csv_fos, rtcm = m_rtcm_fos;
        final track_files.track[] tracks = m_rec_tracks;
        final track_files.nmea nm = m_rec_nmea;
        m_log_bt_rx_fos = null;
        m_log_bt_rx_csv_fos = null;
        m_rec_tracks = null;
        m_rec_nmea = null;
        m_rtcm_fos = null; // the next corrections bytes open the next file set's
        try { if (rx != null) rx.close(); } catch (Exception e) {}
        try { if (csv != null) csv.close(); } catch (Exception e) {}
        try { if (rtcm != null) rtcm.close(); } catch (Exception e) {}
        if (tracks != null)
            for (track_files.track t : tracks)
                track_files.close(t);
        track_files.close_nmea(nm);
        }
    }

    void close_log_files() {
        close_log_streams();
        logfile_rx = null;
        logfile_location = null;
        logfile_rtcm = null;
        m_rec_kept = false;
        m_rec_paused = false;
        m_rec_marker = null;
    }

    // what the screen shows of the recording: file names and sizes (the trace never gets them)
    void put_log_files(Map<String, Object> out) {
        final File dir = logfile_folder, trace = logfile_trace;
        if (dir == null || trace == null)
            return;
        try {
            out.put("logfile_folder", dir.getAbsolutePath());
            out.put("logfile_trace", trace.getName());
            out.put("logfile_trace_n_bytes", trace.length());
            final File rx = logfile_rx, csv = logfile_location;
            if (m_log_bt_rx_fos != null) { // a recording is open; each file only when switched on (WP12)
                if (rx != null) {
                    out.put("logfile_rx", rx.getName());
                    out.put("logfile_rx_n_bytes", rx.length());
                }
                if (csv != null) {
                    out.put("logfile_location", csv.getName());
                    out.put("logfile_location_n_bytes", csv.length());
                }
                out.put("logfile_files", new ArrayList<>(rec_file_names()));
                out.put("logfile_files_n_bytes", new ArrayList<>(rec_file_sizes()));
                out.put("logfile_paused", m_rec_paused);
                final track_rules.gate g = m_rec_gate;
                if (g != null && g.on()) { // WP18: positions the gate held back (screen only)
                    out.put("rec_gated", m_rec_gated);
                    out.put("rec_gate_why", m_rec_gate_why == null ? "" : m_rec_gate_why);
                }
            }
        } catch (Exception e) {
            // a size is shown at the next fix
        }
    }

    public boolean is_trying_bt_connect() {
        return m_connect_thread != null && m_connect_thread.isAlive();
    }

    // a session is connecting or connected: a second start (Tasker, the app) leaves it alone
    boolean link_busy() {
        final gnss_link m = g_rfcomm_mgr;
        return is_trying_bt_connect() || (m != null && m.is_connected());
    }

    // the notification as last shown, so a second start can re-assert it unchanged
    volatile String m_notif_title = "";
    volatile String m_notif_tap_action = null; // the boot refusal: a tap connects
    volatile String m_notif_text = "";

    // what the run record calls a session: connecting, connected or waiting to reconnect
    public boolean session_live() {
        return link_busy() || is_auto_reconnecting();
    }

    // between two tries of the auto-reconnect loop (neither connected nor connecting)
    public boolean is_auto_reconnecting() {
        final Thread t = m_auto_reconnect_thread;
        return m_auto_reconnect && t != null && t.isAlive();
    }

    public boolean is_trying_ntrip_connect() {
        return m_ntrip_connecting_thread != null && m_ntrip_connecting_thread.isAlive();
    }

    Thread m_auto_reconnect_thread = null;
    public static final long AUTO_RECONNECT_MILLIS = 15 * 1000;
    // connection reach (WP8): fields read with defaults, tests build the service without its constructor
    volatile int m_reconnect_secs = 0; // 0 = the default 15 s
    volatile int m_reconnect_max = 0; // 0 = never give up
    volatile int m_reconnect_tries = 0; // connect tries since the last link came up
    volatile long m_reconnect_ms_test = 0; // tests: a shorter pass
    volatile String m_open_app = null;
    volatile boolean m_open_app_done = false;
    volatile boolean m_started_by_boot = false;
    volatile boolean m_demo_mock = false;

    // for the app's DEMO label: see connect_reach.demo_session
    public String demo_session() {
        return connect_reach.demo_session(m_source, m_demo_mock);
    }
    volatile boolean m_bt_le = false;
    volatile String m_bt_scan_name = null;

    long reconnect_ms() {
        if (m_reconnect_ms_test > 0)
            return m_reconnect_ms_test;
        return reconnect_secs() * 1000L;
    }

    public int reconnect_secs() {
        return m_reconnect_secs > 0 ? m_reconnect_secs : connect_reach.DEFAULT_RECONNECT_SECS;
    }

    // For the Connecting screen (asked every 2 s while not connected; writes nothing to the trace):
    // the running session's own reconnect interval, and whether its recording is still open
    // (kept over a lost link). The settings may differ from the session's (changed since, Tasker).
    public HashMap<String, Object> session_info() {
        final HashMap<String, Object> m = new HashMap<>();
        m.put("reconnect_secs", reconnect_secs());
        m.put("recording", m_log_bt_rx_fos != null);
        m.put("rec_paused", m_rec_paused);
        // the files being written, for the Recorded files page (screen only, never logged): the
        // event keys come only with a position, and a lost link has none (R6-B2)
        final ArrayList<String> files = new ArrayList<>();
        if (m_log_bt_rx_fos != null)
            files.addAll(rec_file_names());
        m.put("rec_files", files);
        m.put("mock", session_mock());
        final gnss_link l = g_rfcomm_mgr;
        // the Connecting screen's warning (R39-1)
        m.put("bt_audio_retry", l instanceof rfcomm_conn_mgr && ((rfcomm_conn_mgr) l).m_audio_retry && !((rfcomm_conn_mgr) l).isClosed());
        if (m_source != null)
            m.put("source", m_source); // the hints are about this link, not the one Settings holds now (R15-B3)
        return m;
    }

    // What this session does to the position it sends, under the settings' names: the banners
    // read it, since a Tasker "config" can start a session the stored settings do not describe
    // (R15-B2). Screen only, never logged.
    HashMap<String, Object> session_mock() {
        final HashMap<String, Object> m = new HashMap<>();
        final mock_opts.opts o = mock_opts.or_default(m_mock_opts);
        m.put(mock_opts.ARG_SEND, o.send);
        m.put(mock_opts.ARG_ANTENNA_H, o.antenna_h_m);
        m.put(mock_opts.ARG_HOLD_KMH, o.hold_kmh);
        m.put(BT_ARG_MOCK_LAT_OFFSET_METERS, mock_lat_offset_meters);
        m.put(BT_ARG_MOCK_LON_OFFSET_METERS, mock_lon_offset_meters);
        m.put(BT_ARG_MOCK_ALT_OFFSET_METERS, mock_alt_offset_meters);
        final datum.params d = m_datum;
        m.put(datum.ARG, d == null ? "off" : d.id);
        return m;
    }

    // a new start's reach settings (the person's start: open an app once at its first link)
    void reach_args(Map<String, Object> a) {
        m_reconnect_secs = connect_reach.reconnect_secs(a.get(connect_reach.ARG_RECONNECT_SECS));
        m_reconnect_max = connect_reach.reconnect_max(a.get(connect_reach.ARG_RECONNECT_MAX));
        m_reconnect_tries = 0;
        final Object app = a.get(connect_reach.ARG_OPEN_APP);
        m_open_app = app == null ? null : app.toString().trim();
        m_open_app_done = false;
        m_started_by_boot = connect_reach.started_by_boot(a.get(connect_reach.ARG_STARTED_BY));
        m_demo_mock = arg_bool(a, connect_reach.ARG_DEMO_MOCK, false);
        m_gsv_ask_on = arg_bool(a, gsv_ask.ARG, true);
        m_gsv_off = gsv_ask.off_mask(a);
        m_bt_le = arg_bool(a, connect_reach.ARG_BT_LE, false);
        final Object n = a.get(connect_reach.ARG_BT_NAME);
        m_bt_scan_name = n == null ? null : n.toString();
        log(TAG, "reach: reconnect every " + reconnect_secs() + " s" + (m_reconnect_max > 0 ? ", give up after " + m_reconnect_max + " tries" : "")
                + (m_open_app != null && !m_open_app.isEmpty() ? ", open an app after connecting" : "")
                + (m_started_by_boot ? ", started at boot" : "")
                + (SOURCE_DEMO.equals(m_source) ? ", demo mock " + (m_demo_mock ? "on" : "off") : "")
                + (m_bt_le ? ", Bluetooth LE from a scan" : ""));
    }

    // the auto-reconnect loop reached its limit: the session ends as a lost link without retries
    void reconnect_gave_up(Thread loop, int tries) {
        if (m_auto_reconnect_thread != loop)
            return; // the person stopped or restarted meanwhile
        m_auto_reconnect_thread = null;
        reconnect_wake(false);
        // each try reset it: the session ends as the lost link it is, so the link alarm is not
        // ended as "link back" (R24-B1); the next start resets it
        m_link_lost = true;
        log(TAG, "auto-reconnect: gave up after " + tries + " tries");
        session_ended();
        close_log_files(); // kept open over the lost link (track_rules.keep_files_on_close)
        if (m_ntrip_away_ns != 0)
            close_ntrip(); // kept over the lost link
        outputs_stop("gave up reconnecting");
        final String why = connect_reach.gave_up_text(tries, dev_label());
        set_last_end(why);
        updateNotification("Not connected", why, "");
        run_record(false);
    }

    // the first link of a session the person started opens the app they chose, once
    void open_app_after_connect() {
        final String pkg = m_open_app;
        final int act = connect_reach.open_app_action(pkg, m_open_app_done, app_in_front());
        if (act == connect_reach.OPEN_NONE)
            return;
        m_open_app_done = true;
        log(TAG, "open app after connecting: " + (act == connect_reach.OPEN_NOW ? "opened" : "the app is not in front, offered in a notification"));
        try {
            open_app(pkg, act == connect_reach.OPEN_NOW);
        } catch (Throwable tr) {
            log(TAG, "open app after connecting failed: " + tr.getClass().getSimpleName());
        }
    }

    boolean app_in_front() {
        return app_calls.g_in_front;
    }

    // shell: start the app now, or post a notification that starts it on a tap
    void open_app(String pkg, boolean now) {
        final Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
        if (launch == null) {
            log(TAG, "open app after connecting: the chosen app is no longer installed");
            return;
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (now) {
            getApplicationContext().startActivity(launch);
            return;
        }
        CharSequence label = pkg;
        try {
            label = getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg, 0));
        } catch (Throwable tr) {
            // the package name stays the label
        }
        final PendingIntent pi = PendingIntent.getActivity(getApplicationContext(), 3, launch, FLAG_IMMUTABLE);
        final NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        nm.notify(3, new NotificationCompat.Builder(this, notification_channel_id)
                .setSmallIcon(m_icon_id)
                .setContentTitle(ui_text.t("Connected to " + dev_label()))
                .setContentText(ui_text.t("Tap to open " + label))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build());
    }

    // ---- experimental features (WP13): a link whose feature is off is not opened ----
    static final int RET_EXP_OFF = 3;

    // a seam for JVM tests; on a device the switches the app sent (experimental_store)
    boolean exp_allows(String id) {
        Context c = null;
        try {
            c = getApplicationContext();
        } catch (Throwable tr) {
            // JVM test without Android: experimental_store decides
        }
        return experimental_store.allows(c, id);
    }

    // whatever started it (the app, Tasker, boot, auto-reconnect): no retry, the reason on screen
    int exp_refuse(String id) {
        final String why = experimental.refusal_text(id);
        Log.repeat(TAG, "experimental off: " + id, "experimental: " + id + " is turned off - not connecting");
        stop_auto_reconnect_thread();
        close_log_files();
        outputs_stop("experimental feature off");
        set_last_end(why);
        updateNotification("Not connected", why, "");
        return RET_EXP_OFF;
    }

    // the experimental feature the running link needs that is now off, or null
    String link_exp_off() {
        final String need = SOURCE_BT.equals(m_source) ? (m_ble_mode ? experimental.BLE : null) : experimental.feature_of(m_source, false);
        if (need != null && !exp_allows(need))
            return need;
        if (SOURCE_BT.equals(m_source) && pvt_rules.is_racebox_name(m_dev_name) && !exp_allows(experimental.RACEBOX))
            return experimental.RACEBOX;
        return null;
    }

    // Settings: an experimental switch changed (main thread, R12-D2). What a running session does
    // with a feature that is now off stops at once; one turned on applies from the next connection.
    public void exp_changed() {
        out_extra.exp_changed(this::exp_allows);
        if (corr_feed.alive(m_radio) && !exp_allows(experimental.USB_RADIO)) {
            radio_stop();
            radio_tell(usb_radio.WHY_OFF);
        }
        final String off = link_exp_off();
        if (off == null || !session_live())
            return;
        log(TAG, "experimental: " + off + " was turned off - closing its session");
        alarm_user_stop(); // the person's own change: no link-lost alarm
        stop_auto_reconnect_thread();
        close();
        exp_refuse(off);
    }

    // a stop ended a live auto-reconnect loop; the close() that follows it tells the notification,
    // tile and widget when no link or connect try is left to do so (R25-B2)
    volatile boolean m_reconnect_wait_ended;

    public void stop_auto_reconnect_thread() {

        log(TAG, "stop_auto_reconnect_thread start");
        if (m_auto_reconnect_thread != null && m_auto_reconnect_thread.isAlive()) {
            //interrupt old thread so it will end...
            log(TAG, "stop_auto_reconnect_thread1.0");
            try {
                m_auto_reconnect_thread.interrupt();
                m_reconnect_wait_ended = true;
                // forgotten: a connect it already posted to the main thread sees it is no longer
                // the current one and does nothing (the person's Disconnect wins)
                m_auto_reconnect_thread = null;
                log(TAG, "stop_auto_reconnect_thread1.1");
            } catch (Exception e) {
                log(TAG, "interrrupt old m_auto_reconnect_thread failed exception: " + getStackTraceString(e));
            }
            log(TAG, "stop_auto_reconnect_thread1.2");
            m_handler.post(new Runnable() {
                @Override
                public void run() {
                    log(TAG, "Auto-Reconnect: Stopped");
                }
            });
        }
        reconnect_wake(false); // no retries left to keep the CPU for
        log(TAG, "stop_auto_reconnect_thread end");
    }

    void start_auto_reconnect_thread(HashMap<String, Object> connectArgs) {
        m_start_connect_args = connectArgs;
        if (m_auto_reconnect) {

            stop_auto_reconnect_thread();
            m_reconnect_wait_ended = false; // a restart, not the end of a session

            m_auto_reconnect_thread = new Thread() {

                public void run() {

                    log(TAG, "auto-reconnect thread: " + this.hashCode() + " START");

                    try {

                        while (m_auto_reconnect_thread == this && m_auto_reconnect) {

                            connect_watch(System.nanoTime()); // a try that never returns must not end the retries
                            //connect() must be run from main service thread in case it needs to post
                            if (!is_bt_connected() && !is_trying_bt_connect()) {
                                final int next = ++m_reconnect_tries; // reset when a link comes up
                                if (connect_reach.give_up(next, m_reconnect_max)) {
                                    final Thread gave = this;
                                    m_handler.post(() -> reconnect_gave_up(gave, next - 1));
                                    break;
                                }
                                if (m_link_last_fail == null) // a retry of the same failure is quiet (L6-J2)
                                    log(TAG, "auto-reconnect thread - has target dev and not connected - try reconnect...");
                                final Thread me = this;
                                m_handler.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (m_auto_reconnect_thread != me || !m_auto_reconnect) {
                                            log(TAG, "Auto-Reconnect: stopped before its try ran - not connecting");
                                            return;
                                        }
                                        if (m_link_last_fail == null)
                                            log(TAG, "Auto-Reconnect: Trying to connect...");
                                        connect(connectArgs);
                                    }
                                });
                            }
                            // connected or connecting: nothing to write (one pass every 15 s for days)

                            try {
                                Thread.sleep(reconnect_ms());
                            } catch (InterruptedException e) {
                                log(TAG, "auto-reconnect thread: " + this.hashCode() + " - sleep interrupted likely by close() - break out of loop and end now");
                                break;
                            }

                        }
                        // a new start turned auto-reconnect off and left this loop to end (R34-B1)
                        reconnect_wake_loop_ended(this);
                    } catch (Throwable tr) {
                        log(TAG, "auto-reconnect thread exception: " + getStackTraceString(tr));
                        reconnect_wake_loop_threw(this);
                    }

                    log(TAG, "auto-reconnect thread: " + this.hashCode() + " END");
                }

            };
            m_auto_reconnect_thread.start();

        }
    }

    int connect(HashMap<String, Object> connectArgs, String bdaddr, boolean secure, Context context) {
        closing = false;
        m_link_lost = false;
        gga_only_reset();
        int ret = -1;
        m_start_connect_args = connectArgs;

        try {


            if (is_trying_bt_connect()) {
                log(TAG, "connection already starting");
                return 1;
            } else if (g_rfcomm_mgr != null && g_rfcomm_mgr.is_connected()) {
                log(TAG, "already connected");
                return 2;
            } else if (close_hung(null) >= CONNECT_ABANDONED_MAX) {
                // each would add a connect thread and a closer that never end (R7-C1)
                throw new Exception("closes of earlier links have not ended - no new link until one does");
            } else if (!SOURCE_BT.equals(m_source)) {
                log(TAG, "connecting to the " + m_source + " source (beta)");
                if (g_rfcomm_mgr != null)
                    g_rfcomm_mgr.close();
                m_ble_mode = false;
                m_ble_qstarz_mode = false;
                final String exp = experimental.feature_of(m_source, false);
                if (exp != null && !exp_allows(exp))
                    return exp_refuse(exp);
                g_rfcomm_mgr = stream_link(m_source, connectArgs, getApplicationContext());
                start_connecting_thread(g_rfcomm_mgr);
            } else {

                log(TAG, "using dev bdaddr:" + bdaddr);
                HashMap<String, String> bdaddr_to_name_map = get_bd_map(m_handler, getApplicationContext(), null);
                String name = ""+bdaddr; //set default name to bdaddr and dont raise exception if not found name
                final String le_name = connect_reach.bt_name(bdaddr_to_name_map.get(bdaddr), m_bt_le, m_bt_scan_name);
                if (bdaddr_to_name_map.containsKey(bdaddr)) {
                    name = bdaddr_to_name_map.get(bdaddr);
                } else if (m_bt_le && !le_name.isEmpty()) {
                    name = le_name; // found by the app's Bluetooth LE scan, not paired
                } else {
                    log(TAG, "warning: bdaddr_to_name_map doesnt contain key of selected bdaddr: "+bdaddr);
                }
                if (name == null) {
                    throw new Exception("invalid state - device name is null");
                }
                log(TAG, "using dev name:" + name);
                m_dev_name = name.equals(bdaddr) ? "" : name;
                m_ble_qstarz_mode = name.startsWith("QSTARZ");
                log(TAG, "m_ble_qstarz_mode:" + m_ble_qstarz_mode);

                log(TAG, "connecting to: " + bdaddr);
                if (g_rfcomm_mgr != null) {
                    g_rfcomm_mgr.close();
                }
                try {
                    BluetoothAdapter.getDefaultAdapter().cancelDiscovery();
                } catch (Throwable tr) {}
                BluetoothDevice dev = BluetoothAdapter.getDefaultAdapter().getRemoteDevice(bdaddr);

                if (dev == null) {
                    toast("Please pair your Bluetooth GPS Receiver in phone Bluetooth Settings...");
                    throw new Exception("no paired bluetooth devices...");
                } else {
                    //ok
                }
                // Use BLE mode for QSTARZ or any BLE-type device
                m_ble_mode = m_bt_le || use_ble_mode(m_ble_qstarz_mode, dev.getType());
                log(TAG, "m_ble_mode:" + m_ble_mode + " dev.getType():" + dev.getType());
                if (m_ble_mode && !exp_allows(experimental.BLE))
                    return exp_refuse(experimental.BLE);
                if (pvt_rules.is_racebox_name(m_dev_name) && !exp_allows(experimental.RACEBOX))
                    return exp_refuse(experimental.RACEBOX); // its position comes only as the binary message
                g_rfcomm_mgr = new rfcomm_conn_mgr(dev, secure, this, m_ble_mode, this);
                start_connecting_thread(g_rfcomm_mgr);
            }
            ret = 0;
        } catch (Exception e) {
            // fails before its thread starts (no Nearby devices permission, a bad saved address):
            // each auto-reconnect pass fails the same way, so counted like the thread's (L13-J1)
            final String key = "link: " + fail_key(e);
            final boolean again = key.equals(m_link_last_fail);
            m_link_last_fail = key;
            Log.repeat(TAG, key, "connect() exception: " + Log.short_stack(e, 6));
            if (!again)
                toast("Could not connect to " + dev_label());
        }

        return ret;
    }


    volatile long m_ntrip_up_ns = 0; // when the current NTRIP stream was accepted (0 = none)

    // per read, cheap: a stream that came after failures and stayed up a minute ends the failure
    void ntrip_steady() {
        final String fail = m_ntrip_last_fail;
        final long up = m_ntrip_up_ns;
        if (up == 0 || System.nanoTime() - up < NTRIP_STEADY_NS)
            return;
        m_ntrip_tries = 0; // the next outage starts its back-off again
        if (fail == null)
            return;
        m_ntrip_last_fail = null;
        lift_ntrip_quiet();
        log(TAG, "ntrip: stream up for a minute after failing with: " + fail);
        for (String k : ntrip_fail_keys_take())
            Log.repeat_reset(k);
    }

    // the last NTRIP try's failure (null = none): a retry that fails the same way is quiet
    volatile String m_ntrip_last_fail = null;
    // the quiet switch a retry's threads (connect, watcher, reader) share: lifted together (L4-J1)
    volatile java.util.concurrent.atomic.AtomicBoolean m_ntrip_quiet = null;
    // bumped by close() and each try: a try that was stopped or replaced reports nothing (L4-J4)
    // (volatile int + updater, not an AtomicInteger field: bumped from the main and read threads)
    volatile int m_ntrip_gen = 0;
    static final java.util.concurrent.atomic.AtomicIntegerFieldUpdater<bluetooth_gnss_service> NTRIP_GEN =
            java.util.concurrent.atomic.AtomicIntegerFieldUpdater.newUpdater(bluetooth_gnss_service.class, "m_ntrip_gen");
    // every NTRIP failure key counted in this outage: all start again once a stream proves steady (L5-J2)
    java.util.HashSet<String> m_ntrip_fail_keys = null; // guarded by NTRIP_GEN (static: set even in tests without the constructor)
    static final int NTRIP_FAIL_KEYS_MAX = 64;

    void ntrip_fail(String key, String text) {
        synchronized (NTRIP_GEN) { // takes no other lock, calls nothing out
            if (m_ntrip_fail_keys == null || m_ntrip_fail_keys.size() >= NTRIP_FAIL_KEYS_MAX)
                m_ntrip_fail_keys = new java.util.HashSet<>();
            m_ntrip_fail_keys.add(key);
        }
        m_ntrip_last_fail = key;
        Log.repeat(TAG, key, text);
    }

    // the keys of this outage, and forget them
    java.util.List<String> ntrip_fail_keys_take() {
        synchronized (NTRIP_GEN) {
            final java.util.List<String> out = m_ntrip_fail_keys == null ? new java.util.ArrayList<>() : new java.util.ArrayList<>(m_ntrip_fail_keys);
            m_ntrip_fail_keys = null;
            return out;
        }
    }

    void lift_ntrip_quiet() {
        final java.util.concurrent.atomic.AtomicBoolean q = m_ntrip_quiet;
        if (q != null)
            q.set(false);
        Log.set_quiet(false);
    }

    /** A failure on a per-event / per-poll path: its full text once, then counted (L23-J4). */
    public static void event_fail(String tag, String where, Throwable e) {
        Log.repeat(tag, where + ": " + fail_key(e), where + " exception: " + Log.short_stack(e, 6));
    }

    // what makes two failures "the same": scrubbed first, numbers masked (ports, counts, timings), then cut
    static String fail_key(Throwable e) {
        String m = e.getMessage();
        m = m == null ? "" : m.trim().split("\n")[0];
        // hex first: a native pointer ("ssl=0x7e2c1a5f08") differs per try (L10-J1)
        m = Log.scrub(e.getClass().getSimpleName() + ": " + m).replaceAll("0x[0-9a-fA-F]+", "0x#").replaceAll("\\d+", "#");
        return m.length() > 160 ? m.substring(0, 160) : m;
    }

    public int connect_ntrip(String host, int port, String first_mount_point, String user, String pass) {
        return connect_ntrip(ntrip_cfg.of(host, port, first_mount_point, user, pass));
    }

    /** The session's corrections source, read once from its connect args. */
    void ntrip_session(Map<String, Object> args) {
        final ntrip_cfg c = ntrip_cfg.from_args(args);
        m_ntrip_cfg = c;
        m_all_ntrip_params_specified = ntrip_cfg.ready(c);
        m_send_gga_to_ntrip = ntrip_cfg.forwards_receiver_gga(c);
        m_ntrip_reason = null;
        m_fixed_gga_ns = 0;
        m_ntrip_tries = 0;
        if (ntrip_cfg.sends_phone_gga(c) && m_all_ntrip_params_specified && !m_disable_ntrip)
            phone_loc_start();
        else
            phone_loc_stop();
        radio_session(args);
        log(TAG, "m_all_ntrip_params_specified: " + m_all_ntrip_params_specified + (m_all_ntrip_params_specified ? " (" + ntrip_cfg.for_log(c) + ")" : ""));
    }

    public static final String ARG_NTRIP_REC = "ntrip_rec";

    // the phone's own position for the caster (WP14): LocationManager on the main looper
    void phone_loc_start() {
        if (m_phone_fix == null)
            m_phone_fix = new phone_fix.state();
        if (m_phone_loc != null)
            return;
        try {
            final phone_loc_shell p = phone_loc_shell.start(getApplicationContext(), android.os.Looper.getMainLooper(), m_phone_fix);
            m_phone_loc = p;
            m_phone_loc_permitted = p.permitted;
            log(TAG, "ntrip: the phone's position for the caster " + (p.permitted ? "started" : "not allowed (no location permission)"));
        } catch (Throwable tr) {
            log(TAG, "ntrip: the phone's position for the caster could not start: " + tr.getClass().getSimpleName());
        }
    }

    void phone_loc_stop() {
        final phone_loc_shell p = m_phone_loc;
        final phone_fix.state f = m_phone_fix;
        m_phone_loc = null;
        m_phone_fix = null; // a later session starts without this one's fix
        if (p == null)
            return;
        p.stop();
        log(TAG, "ntrip: the phone's position for the caster stopped (" + phone_fix.for_log(f) + ")");
    }

    // the receiver link is back: a stream kept over the outage feeds it again
    void ntrip_receiver_back() {
        final long away = m_ntrip_away_ns;
        if (away == 0)
            return;
        m_ntrip_away_ns = 0;
        log(TAG, "ntrip: the receiver is back after " + (System.nanoTime() - away) / 1_000_000_000L + " s; the caster stayed "
                + (is_ntrip_connected() ? "connected" : "down") + ", " + m_ntrip_dropped_away + " bytes of corrections had nowhere to go meanwhile");
    }

    // corrections data beside the recording (WP14): raw bytes as received, while recording and not paused
    void rtcm_rec(byte[] b) {
        if (!m_rec_rtcm || m_rec_paused || b == null || b.length == 0)
            return;
        // under REC_SET: a roll on the receiver's thread swaps the whole file set, this file included
        synchronized (REC_SET) {
        if (m_log_bt_rx_fos == null)
            return;
        OutputStream os = m_rtcm_fos;
        try {
            if (os == null) {
                // opened at the first corrections bytes of a recording file set, named by its stamp (the raw log may be off)
                final File dir = logfile_folder;
                final String name = track_rules.rtcm_name_for(m_rec_stamp);
                if (name == null || dir == null || !rx_log_space_ok(dir.getUsableSpace()))
                    return;
                final File f = create_new_file(dir, name);
                if (f == null)
                    return;
                os = get_df_os(f);
                logfile_rtcm = f;
                m_rtcm_bytes = 0;
                m_rtcm_fos = os;
                log(TAG, "recording: corrections data saved beside the receiver data");
            }
            final long before = m_rtcm_bytes;
            os.write(b);
            m_rtcm_bytes += b.length;
            if (before / track_rules.MB != m_rtcm_bytes / track_rules.MB) {
                final File dir = logfile_folder;
                if (dir != null && !rx_log_space_ok(dir.getUsableSpace())) {
                    m_rtcm_fos = null;
                    m_rec_rtcm = false; // not reopened in this session
                    os.close();
                    log(TAG, "recording: less than " + MIN_FREE_BYTES_FOR_RX_LOG + " bytes free - corrections data no longer saved");
                    return;
                }
                // the roll and the space cap are the receiver thread's (log_bt_rx): this thread
                // swapping the files lost what the receiver sent meanwhile
                m_rec_hk_wanted = true;
            }
        } catch (Exception e) {
            Log.repeat(TAG, "write rtcm " + fail_key(e), "recording: corrections data write failed: " + Log.short_stack(e, 6));
        }
        }
    }

    long gga_every_ms() {
        final ntrip_cfg c = m_ntrip_cfg;
        return c == null ? SEND_GGA_TO_NTRIP_EVERY_MILLIS : c.gga_every_ms;
    }

    /**
     * Watch loop, once a second: a source that does not wait for the receiver's GGA starts here
     * while the receiver link is up, and the typed position goes to the caster at its interval.
     */
    void ntrip_tick(long now_ns) {
        if (ntrip_link_rules.keep_expired(m_ntrip_away_ns, now_ns) && !is_bt_connected()) {
            log(TAG, "ntrip: closed, the receiver did not come back within " + ntrip_link_rules.KEEP_AWAY_MAX_NS / 60_000_000_000L
                    + " min (" + m_ntrip_dropped_away + " bytes of corrections had nowhere to go)");
            close_ntrip();
            return;
        }
        final ntrip_cfg c = m_ntrip_cfg;
        if (c == null || !m_all_ntrip_params_specified || m_disable_ntrip || closing || !is_bt_connected())
            return;
        if (!ntrip_cfg.starts_on_receiver_gga(c))
            start_ntrip_conn_if_specified_but_not_connected();
        if (!is_ntrip_connected() || !ntrip_gga.due(m_fixed_gga_ns, now_ns, c.gga_every_ms))
            return;
        final String gga, what;
        if (ntrip_cfg.sends_fixed_gga(c)) {
            gga = ntrip_gga.fixed(c.gga_lat, c.gga_lon, System.currentTimeMillis());
            what = "typed";
        } else if (ntrip_cfg.sends_phone_gga(c)) {
            final double[] f = phone_fix.pick(m_phone_fix, elapsed_realtime_ns());
            gga = f == null ? null : ntrip_gga.fixed(f[0], f[1], System.currentTimeMillis());
            what = "phone";
        } else {
            return;
        }
        final ntrip_conn_mgr m = m_ntrip_conn_mgr;
        if (gga == null || m == null)
            return; // a phone without a real fix: asked again next second
        m_fixed_gga_ns = now_ns;
        try {
            // the trace never holds the position: length and interval only
            Log.repeat(TAG, what + " gga sent to ntrip", "ntrip: GGA from the " + (what.equals("typed") ? "typed position" : "phone's own position")
                    + " sent to the caster (" + gga.length() + " bytes; every " + c.gga_every_ms / 1000 + " s while connected)");
            final byte[] b = gga.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
            m.send_buff_to_server(b);
            live_rows.up(b);
        } catch (Exception e) {
            event_fail(TAG, "ntrip send " + what + " GGA", e);
        }
    }

    /** For the app every 2 s: what the corrections stream does and why not. Writes nothing to the trace. */
    public HashMap<String, Object> ntrip_status() {
        final ntrip_stats st = m_ntrip_stats;
        final HashMap<String, Object> m = st == null ? new HashMap<>() : ntrip_stats.snapshot(st, System.nanoTime());
        final boolean up = corrections_up();
        m.put("connected", up);
        m.put("count", m_ntrip_cb_count);
        m.put("rec_rtcm", m_rtcm_fos != null && !m_rec_paused); // paused: rtcm_rec writes nothing (R20-A5)
        if (m_radio_chosen) {
            // the radio is the session's only source: no caster, stream, GGA or retry to tell
            m.put("corr_source", usb_radio.SRC_USB_RADIO);
            if (!up && m_radio_why != null)
                m.put("reason", m_radio_why);
            return m;
        }
        final ntrip_cfg c = m_ntrip_cfg;
        if (c != null) {
            m.put("type", c.type);
            // the session's own source, for the screen only (never logged): the settings may
            // have changed since this session read them (R4-A5)
            final boolean on = m_all_ntrip_params_specified && !m_disable_ntrip;
            m.put("session_on", on);
            if (on) {
                m.put("host", c.host);
                m.put("port", c.port);
                m.put("mount", c.mount);
                m.put("tls", c.tls);
            }
        }
        String why = up ? null : m_ntrip_reason;
        if (!up && why == null && c != null && m_all_ntrip_params_specified && !m_disable_ntrip && is_bt_connected()
                && ntrip_cfg.starts_on_receiver_gga(c) && m_ntrip_conn_mgr == null && m_gga_count == 0)
            why = ntrip_reason.WAITING_GGA;
        if (why != null)
            m.put("reason", why);
        // the phone's position (WP14): why no GGA goes out, shown beside a stream that may need one
        if (c != null && ntrip_cfg.sends_phone_gga(c) && m_all_ntrip_params_specified && !m_disable_ntrip) {
            final String pw = phone_fix.reason(m_phone_fix, elapsed_realtime_ns(), m_phone_loc_permitted);
            if (pw != null)
                m.put("gga_reason", pw);
        }
        final long away = m_ntrip_away_ns;
        if (away != 0) {
            m.put("kept_away_s", Math.max(0, (System.nanoTime() - away) / 1_000_000_000L));
            m.put("dropped_away_bytes", m_ntrip_dropped_away);
        }
        m.put("retry_s", m_ntrip_tries > 0 && !up ? ntrip_link_rules.retry_delay_ms(m_ntrip_tries) / 1000 : 0);
        return m;
    }

    public int connect_ntrip(ntrip_cfg cfg) {
        final boolean again = m_ntrip_last_fail != null;
        if (!again)
            log(TAG, "connect_ntrip set m_ntrip_conn_mgr start");

        if (is_trying_ntrip_connect()) {
            log(TAG, "connect_ntrip - omit as already trying ntrip_connect");
            return 0;
        }

        if (is_ntrip_connected()) {
            log(TAG, "connect_ntrip - omit as already trying ntrip_connected");
            return 0;
        }

        if (m_ntrip_conn_mgr != null) {
            final AtomicBoolean caller = Log.quiet_switch(); // the receiver's read thread: may be quiet itself (L8-J5)
            if (again)
                Log.set_quiet(true); // closing the failed try's manager: written once, at its failure
            try {
                m_ntrip_conn_mgr.close();
            } catch (Throwable e) {
            } finally {
                Log.restore_quiet(caller);
            }
            m_ntrip_conn_mgr = null;
        }

        try {
            m_ntrip_conn_mgr = new ntrip_conn_mgr(cfg, cfg.mount, this);
            if (!again)
                log(TAG, "connect_ntrip set m_ntrip_conn_mgr done");
            final int gen = NTRIP_GEN.incrementAndGet(this);
            if (m_ntrip_stats == null)
                m_ntrip_stats = new ntrip_stats();
            final ntrip_stats st = m_ntrip_stats;
            // started from a receiver link that is itself a quiet retry: this try shares the link's
            // switch, lifted with it when the link holds a minute (link_steady, L8-J5)
            final boolean link_quiet = Log.quiet();
            final ntrip_conn_mgr mgr = m_ntrip_conn_mgr;
            final java.util.concurrent.CountDownLatch noted = new java.util.concurrent.CountDownLatch(1);
            m_ntrip_noted = noted;
            //need new thread here else will fail network on mainthread below...
            m_ntrip_connecting_thread = new Thread() {
                public void run() {
                    // a retry after a failure writes only its outcome: one line per change plus a count;
                    // the stream's threads started below share this switch until lift_ntrip_quiet()
                    m_ntrip_quiet = again ? Log.set_quiet(true) : link_quiet ? Log.quiet_switch() : Log.set_quiet(false);
                    try {
                        mgr.connect();
                        Log.set_quiet(false); // this thread only: the stream's threads stay quiet
                        if (gen != m_ntrip_gen)
                            return; // stopped or replaced meanwhile
                        m_ntrip_up_ns = System.nanoTime();
                        live_rows.event(live_rows.CORR_UP);
                        m_ntrip_reason = null;
                        m_fixed_gga_ns = 0; // the typed position goes out at once on a new stream
                        ntrip_stats.up(st, m_ntrip_up_ns);
                        // a stream after failures counts as working once it stays up (ntrip_steady)
                    } catch (Exception e) {
                        Log.set_quiet(false);
                        if (gen != m_ntrip_gen)
                            return; // the person's Disconnect (or a newer try) ended it: not a failure
                        m_ntrip_reason = ntrip_reason.of(e);
                        final String key = fail_key(e);
                        // two failures taking turns keep their counts: written once each, then counted (L4-J3)
                        ntrip_fail(key, "m_ntrip_conn_mgr.connect() exception: " + Log.short_stack(e, 6));
                        if (again)
                            return; // the person was told at the first failure
                        // the reason in the screen's words: the exception text can carry the host
                        final String why = m_ntrip_reason;
                        try {
                            m_handler.post(
                                    new Runnable() {
                                        @Override
                                        public void run() {
                                            toast_long("Corrections (NTRIP): " + why);
                                        }
                                    }
                            );
                        } catch (Throwable tr) {
                        }
                    } finally {
                        noted.countDown(); // the stream's watcher may report its end from here on
                    }
                }
            };
            m_ntrip_connecting_thread.start();
            return 0;
        } catch (Exception e) {
            log(TAG, "connect_ntrip exception: " + getStackTraceString(e));
            m_ntrip_conn_mgr = null;
        }
        return -1;
    }

    public boolean is_ntrip_connected() {
        if (m_ntrip_conn_mgr != null && m_ntrip_conn_mgr.is_connected()) {
            return true;
        }
        return false;
    }

    /** Corrections flowing from the session's source: the NTRIP stream or the USB radio. */
    public boolean corrections_up() {
        return is_ntrip_connected() || (m_radio_chosen && m_radio_up);
    }

    // ---- corrections from a USB serial radio (WP16, experimental usb_radio) ----
    // the session's choice, read once from its args; the feed runs while the receiver link is up
    volatile boolean m_radio_chosen;
    volatile usb_radio.cfg m_radio_cfg;
    volatile corr_feed m_radio;
    volatile boolean m_radio_up;
    volatile String m_radio_why;
    volatile String m_radio_told; // the last reason written to the trace (one line per change)

    void radio_session(Map<String, Object> args) {
        m_radio_chosen = usb_radio.chosen(args);
        m_radio_up = false;
        m_radio_why = null;
        m_radio_told = null;
        try {
            m_radio_cfg = usb_radio.from_args(args);
        } catch (IllegalArgumentException e) {
            m_radio_cfg = null;
            m_radio_why = usb_radio.WHY_BAD_ARGS;
            Log.always(TAG, "corrections: USB radio settings not valid: " + Log.scrub(e.getMessage()));
        }
        if (m_radio_chosen)
            log(TAG, "corrections: from a USB serial radio" + (m_disable_ntrip ? "" : " (NTRIP not started: one source per session)"));
    }

    void radio_tell(String why) {
        m_radio_why = why;
        final String told = why == null ? "up" : why;
        if (told.equals(m_radio_told))
            return;
        m_radio_told = told;
        raw_rec.mark(why == null ? "corrections up" : "corrections down");
        Log.always(TAG, why == null ? "corrections: USB radio open, sending its data to the receiver" : "corrections: USB radio: " + why);
    }

    // link up: start the radio's loop (none running), or say why not
    void radio_start() {
        final usb_radio.cfg c = m_radio_cfg;
        if (!m_radio_chosen || c == null || corr_feed.alive(m_radio))
            return;
        if (!exp_allows(experimental.USB_RADIO)) {
            radio_tell(usb_radio.WHY_OFF);
            return;
        }
        if (m_ntrip_stats == null)
            m_ntrip_stats = new ntrip_stats();
        final Context ctx = getApplicationContext();
        final String rx_dev = receiver_usb_dev_name(ctx);
        m_radio = corr_feed.start("usb_radio", () -> radio_open(ctx, c, rx_dev), new corr_feed.sink() {
            public void data(byte[] b) {
                radio_data(b);
            }

            public void state(boolean up, Exception why) {
                if (up != m_radio_up)
                    live_rows.event(up ? live_rows.CORR_UP : live_rows.CORR_DOWN);
                m_radio_up = up;
                if (up) {
                    ntrip_stats st = m_ntrip_stats;
                    if (st != null)
                        ntrip_stats.up(st, System.nanoTime());
                    radio_tell(null);
                } else if (why != null) {
                    ntrip_stats st = m_ntrip_stats;
                    if (st != null)
                        ntrip_stats.up(st, 0);
                    radio_tell(usb_radio.why(why));
                }
            }
        }, usb_radio.RETRY_MS);
    }

    // the JVM seam: tests give a stream
    stream_conn.pair radio_open(Context ctx, usb_radio.cfg c, String rx_dev) throws Exception {
        return usb_radio.open(ctx, c, rx_dev);
    }

    void radio_data(byte[] b) {
        try {
            m_ntrip_cb_count += 1;
            final ntrip_stats st = m_ntrip_stats;
            if (st != null)
                ntrip_stats.add(st, b, System.nanoTime());
            raw_rec.offer(raw_format.CORR, 0, b, b.length);
            rtcm_rec(b); // saved with the recording like a caster's RTCM
            live_rows.corr(b);
            final gnss_link l = g_rfcomm_mgr;
            if (l != null)
                l.add_send_buffer(b);
        } catch (Exception e) {
            event_fail(TAG, "usb radio to receiver", e); // per read
        }
    }

    void radio_stop() {
        final corr_feed f = m_radio;
        m_radio = null;
        m_radio_up = false;
        corr_feed.stop(f, 1000);
    }

    // the receiver's own USB device, so the radio is never the receiver
    String receiver_usb_dev_name(Context ctx) {
        if (!SOURCE_USB.equals(m_source))
            return null;
        try {
            final Map<String, Object> a = m_start_connect_args;
            final android.hardware.usb.UsbManager m = (android.hardware.usb.UsbManager) ctx.getSystemService(Context.USB_SERVICE);
            final Object n = a.get(BT_ARG_USB_DEVICE_NAME);
            final android.hardware.usb.UsbDevice d = usb_serial_conn.find(m, n == null ? null : n.toString(),
                    usb_serial_conn.parse_usb_id(a.get(BT_ARG_USB_VENDOR_ID), BT_ARG_USB_VENDOR_ID),
                    usb_serial_conn.parse_usb_id(a.get(BT_ARG_USB_PRODUCT_ID), BT_ARG_USB_PRODUCT_ID));
            return d == null ? null : d.getDeviceName();
        } catch (Exception e) {
            return null;
        }
    }


    @Override //ntrip data callbacks
    public void on_read(byte[] read_buff) {

        try {
            //log(TAG, "ntrip on_read: "+read_buff.toString());
            m_ntrip_cb_count += 1;
            final ntrip_stats st = m_ntrip_stats;
            if (st != null)
                ntrip_stats.add(st, read_buff, System.nanoTime());
            ntrip_steady();
            raw_rec.offer(raw_format.CORR, 0, read_buff, read_buff.length);
            rtcm_rec(read_buff);
            live_rows.corr(read_buff);
            if (m_ntrip_away_ns != 0) {
                m_ntrip_dropped_away += read_buff.length; // the receiver is away: nowhere to send it
                return;
            }
            g_rfcomm_mgr.add_send_buffer(read_buff);
            m_ntrip_cb_count_added_to_send_buffer += 1;
        } catch (Exception e) {
            event_fail(TAG, "ntrip callback on_readline", e); // per read
        }
    }


    boolean closing = false;
    /** Bumped by each close() (under view_feed's lock); a fix feeds the view only under the generation it began in. */
    volatile long m_view_gen;
    static final java.util.concurrent.atomic.AtomicLongFieldUpdater<bluetooth_gnss_service> VIEW_GEN =
            java.util.concurrent.atomic.AtomicLongFieldUpdater.newUpdater(bluetooth_gnss_service.class, "m_view_gen");
    // the link dropped on the receiver's side: close() then runs for it, not for the person,
    // so the connect thread's catch must still store why the session ended (UX3-1)
    volatile boolean m_link_lost = false;

    // A receiver that sends GGA but no RMC is never mocked (RMC carries the fix status); the
    // screen must still hear that NMEA arrives. Read thread only.
    static final long GGA_ONLY_AFTER_NS = 3_000_000_000L; // no RMC for this long, at the least
    // while the receiver's RMC interval is not known (no two RMC yet): covers one RMC per 10 s
    static final long GGA_ONLY_FIRST_NS = 11_000_000_000L;
    static final long RMC_RHYTHM_MAX_NS = 30_000_000_000L; // a longer gap between two RMC is a stop, not an interval
    static final long GGA_ONLY_EVERY_NS = 1_000_000_000L; // at most one such event a second
    long m_gga_count = 0;
    long m_last_rmc_ns = 0; // 0 = none this session
    long m_rmc_gap_ns; // between the last two RMC, 0 = not known (a duration, not a stamp)
    boolean m_rmc_late_told; // "an RMC came after all" is written once a session
    long m_last_gga_only_ns = 0;
    long m_session_ns = System.nanoTime();

    // 0 = no RMC yet this session, 1 = no usable fix (void RMC), 2 = fixes going to Android
    volatile int m_fix_state = 0;
    volatile boolean m_gga_only_told = false;
    volatile long m_fixes_sent = 0;

    // a test provider took this fix (setMock reports its time only then)
    static boolean mock_taken(Map<String, Object> m) {
        final Object ts = m == null ? null : m.get("mock_location_set_ts");
        return ts instanceof Number && ((Number) ts).longValue() > 0;
    }

    static final long FIX_STEADY_NS = 30_000_000_000L;
    static final long FIX_KEEP_NS = 600_000_000_000L; // 10 min
    static final String FIX_FLAP_KEY = "position: the fix comes and goes";
    volatile int m_fix_prev = 0; // the state before m_fix_state
    volatile long m_fix_state_ns = 0; // when m_fix_state began (monotonic)
    volatile boolean m_fix_flapping = false; // changes are being counted: the state it settles in is written (L5-J1)
    // the last counted change (0 = none): changes within FIX_FLAP_EPISODE_NS of it stay counted,
    // also after a settle, so a fix at the edge for hours is one count, not 4 lines a minute (L23-J3)
    volatile long m_fix_flap_ns = 0;
    static final long FIX_FLAP_EPISODE_NS = FIX_KEEP_NS;

    // logged on change only: "no fix", "fix not taken by Android" and "fixes sent" differ in the trace.
    // A receiver at the edge of a fix flips every few seconds: a change away from a state that held
    // under FIX_STEADY_NS (not the session's first) is counted, not written (L4-J5).
    void note_fix_state(boolean usable, boolean taken) {
        final int st = !usable ? 1 : taken ? 2 : !mock_opts.or_default(m_mock_opts).send ? 4 : 3;
        if (st == 2)
            m_fixes_sent++;
        // the "no position" alarm: a fix sent, or a usable one when nothing may be sent (DEMO
        // unmocked, "Send positions to Android" off: the person's choice, not a fault, R2-C2)
        if (st == 2 || st == 4 || st == 3 && !connect_reach.demo_may_mock(m_source, m_demo_mock))
            m_alarm_pos_ns = System.nanoTime();
        if (st == m_fix_state) {
            if (m_fix_flapping && System.nanoTime() - m_fix_state_ns >= FIX_STEADY_NS) {
                m_fix_flapping = false; // the count goes on through the episode
                Log.always(TAG, fix_state_line(st) + " (steady for 30 s)");
            }
            return;
        }
        final long now = System.nanoTime();
        final long last_flap = m_fix_flap_ns;
        final boolean flap = (m_fix_prev != 0 && now - m_fix_state_ns < FIX_STEADY_NS)
                || (last_flap != 0 && now - last_flap < FIX_FLAP_EPISODE_NS);
        m_fix_prev = m_fix_state;
        m_fix_state = st;
        m_fix_state_ns = now;
        final String line = fix_state_line(st);
        if (flap) {
            m_fix_flapping = true;
            m_fix_flap_ns = now;
            Log.repeat(TAG, FIX_FLAP_KEY, FIX_FLAP_KEY + ", counted until it holds 30 s; now: " + fix_state_word(st));
            return;
        }
        m_fix_flapping = false;
        m_fix_flap_ns = 0;
        Log.repeat_reset(FIX_FLAP_KEY);
        Log.always(TAG, line); // once per change: also on a link that came up on a quiet retry (L8-J1)
    }

    static String fix_state_word(int st) {
        return st == 1 ? "no fix" : st == 2 ? "sent" : st == 4 ? "not sent (off)" : "not taken";
    }

    static String fix_state_line(int st) {
        return st == 1 ? "position: no valid fix from the receiver, nothing sent"
                : st == 2 ? "position: valid fix, sent to Android"
                : st == 4 ? "position: valid fix, not sent: sending to Android is off in Settings"
                : "position: valid fix, but no Android location provider took it";
    }

    // R40-5: a receiver that sends fixes but no GSV is asked once per session to send it.
    // Null until a start (tests build the service without its constructor); the receiver's
    // reader thread is the only one that steps it.
    volatile gsv_ask.state m_gsv_ask;
    volatile boolean m_gsv_ask_on;
    /** R42: bit i = receiver family i (gsv_ask.FAMILIES) is turned off; 0 = every family asked. */
    volatile int m_gsv_off;

    /**
     * Never throws, never waits: the request goes into the link's own bounded send queue
     * (dropped there when full) and nothing reads an answer; a link that takes no writes
     * (Bluetooth LE) or a queue that throws leaves the session as it is.
     */
    void gsv_ask_step(boolean usable_fix, Map<String, Object> params) {
        try {
            final gsv_ask.state s = m_gsv_ask;
            if (!m_gsv_ask_on || gsv_ask.done(s) || SOURCE_DEMO.equals(m_source) || params.get("pvt_source") != null)
                return;
            final int r = gsv_ask.step(s, m_gsv_ask_on, usable_fix, gsv_ask.has_gsv(params), System.nanoTime());
            if (r == gsv_ask.STARTED) {
                Log.always(TAG, gsv_ask.STARTED_LINE);
            } else if (r == gsv_ask.ASK) {
                final gnss_link l = g_rfcomm_mgr;
                if (l == null || !l.is_connected() || !l.takes_writes()) {
                    gsv_ask.not_sent(s);
                    Log.always(TAG, gsv_ask.NOT_SENT_LINE);
                    return;
                }
                final int off = m_gsv_off;
                final java.util.List<byte[]> cmds = gsv_ask.commands(s.gap_ns, off);
                if (cmds.isEmpty()) {
                    gsv_ask.not_sent(s);
                    Log.always(TAG, gsv_ask.NO_FAMILY_LINE);
                    return;
                }
                try {
                    for (byte[] c : cmds) {
                        l.add_send_buffer(raw_rec.tx(l, c));
                        live_rows.tx(c);
                    }
                } catch (Throwable t) {
                    gsv_ask.not_sent(s);
                    throw t;
                }
                Log.always(TAG, gsv_ask.asked_line(off, cmds.size()));
            }
        } catch (Throwable t) {
            Log.repeat(TAG, "gsv ask " + t.getClass().getName(), "satellites: the request for GSV output failed (" + t.getClass().getSimpleName() + "), not tried again");
        }
    }

    void gga_only_reset() {
        if (m_ntrip_away_ns == 0)
            m_ntrip_up_ns = 0; // a stream kept over the lost link keeps its time up
        // a new session: its failures and states are written in full again; a retry of a failed
        // link keeps its counts, its NTRIP failure and the fix state it told (L6-J2, L8-J1/J5)
        if (m_link_last_fail == null) {
            m_ntrip_last_fail = null;
            Log.repeat_clear();
            ntrip_fail_keys_take();
            app_trace.told_reset();
        }
        // the told fix state is kept only for a link that came up minutes ago (one that drops every
        // pass); after a night of retries the next link's state is news (L9-J1), and the time the
        // link was down is not time a state held (L9-J1b)
        final long came = m_link_came_ns;
        if (m_link_last_fail == null || came == 0 || System.nanoTime() - came > FIX_KEEP_NS) {
            m_fix_state = 0;
            m_fix_prev = 0;
            m_fix_state_ns = 0;
            m_fix_flapping = false;
            m_fix_flap_ns = 0;
            m_gga_only_told = false;
            m_rmc_late_told = false; // told with the line it corrects: a retry that keeps one keeps both (R31-B1)
            // the other once-a-session reasons why nothing is sent, as the fix state they explain (R32-B1/B2)
            m_pvt_off_told = null;
            m_mock_gate_logged = null;
        } else if (m_fix_state != 0) {
            m_fix_state_ns = System.nanoTime();
        }
        gsv_ask.link_up(m_gsv_ask); // a new link: fixes are counted again, what was asked stays asked
        m_gga_count = 0;
        m_last_rmc_ns = 0;
        m_rmc_gap_ns = 0;
        m_last_gga_only_ns = 0;
        m_session_ns = System.nanoTime();
    }

    /**
     * A GGA-only event is due: GGA_ONLY_AFTER_NS without RMC, counted from the last RMC or, before
     * the first one, from the session start (GGA often comes before the RMC of its epoch), and
     * none sent for GGA_ONLY_EVERY_NS.
     */
    /** The gap between the last two RMC: learned from a new RMC, kept over a gap that is no rhythm. */
    static long rmc_gap_step(long gap_ns, long last_rmc_ns, long now_ns) {
        final long g = now_ns - last_rmc_ns;

        return last_rmc_ns != 0 && g > 0 && g <= RMC_RHYTHM_MAX_NS ? g : gap_ns;
    }

    /**
     * How long without an RMC means "the receiver sends none": two of its own RMC intervals and a
     * second, at least GGA_ONLY_AFTER_NS (R30-B1: an RMC every 5 s beside GGA at 1 Hz was
     * "GGA but no RMC"); `unknown_ns` while no interval is known.
     */
    static long rmc_wait_ns(long gap_ns, long unknown_ns) {
        return gap_ns <= 0 ? unknown_ns : Math.max(GGA_ONLY_AFTER_NS, 2 * gap_ns + 1_000_000_000L);
    }

    static boolean gga_only_due(long last_rmc_ns, long session_ns, long last_sent_ns, long now_ns, long rmc_gap_ns) {
        final long since = last_rmc_ns != 0 ? last_rmc_ns : session_ns;
        if (now_ns - since < rmc_wait_ns(last_rmc_ns != 0 ? rmc_gap_ns : 0, GGA_ONLY_FIRST_NS))
            return false;
        return last_sent_ns == 0 || now_ns - last_sent_ns >= GGA_ONLY_EVERY_NS;
    }
    //return true if was connected
    public boolean close() {
        // closed: the view says waiting, never "sending" (P4-2; the watch loop that ticks it ends); a fix on its way
        // that passed onPositionUpdate's closing test before this is not fed after it (R2-J1)
        view_feed.closed(() -> {
            closing = true;
            VIEW_GEN.incrementAndGet(this); // written only here, under view_feed's lock: a fix that began before this feeds nothing
        });
        final boolean wait_ended = m_reconnect_wait_ended && !is_trying_bt_connect();
        m_reconnect_wait_ended = false;
        log(TAG, "close()0"); // the only breadcrumb of a close (L23: 4 lines per drop before)
        if (m_link_lost && !is_auto_reconnecting())
            session_ended();
        m_link_up_ns = 0;
        link_wake(false);
        deactivate_mock_location();
        compass_stop();


        boolean was_connected = false;

        if (g_rfcomm_mgr != null) {
            was_connected = g_rfcomm_mgr.is_connected();
            if (was_connected && !m_link_lost) {
                live_rows.event(live_rows.LINK_DOWN);
                raw_rec.mark("disconnected");
            }
            close_link(g_rfcomm_mgr);
        }

        if (ntrip_link_rules.keep_caster(m_link_lost, is_auto_reconnecting()) && is_ntrip_connected()) {
            // the receiver comes back on its own: the caster's stream stays up meanwhile (WP14)
            if (m_ntrip_away_ns == 0) {
                m_ntrip_away_ns = System.nanoTime();
                m_ntrip_dropped_away = 0;
                log(TAG, "ntrip: kept connected while the receiver reconnects (closed after " + ntrip_link_rules.KEEP_AWAY_MAX_NS / 60_000_000_000L + " min without it)");
            }
        } else {
            close_ntrip();
        }
        radio_stop();

        // a lost link with auto-reconnect keeps the session's files: one file per session
        if (track_rules.keep_files_on_close(m_link_lost, is_auto_reconnecting()) && m_log_bt_rx_fos != null)
            rec_link_lost();
        else
            close_log_files();

        //logfile_trace is kept open no need to close

        try {if (m_connect_thread.isAlive()) m_connect_thread.interrupt();} catch (Exception e) {}
        m_connect_thread = null;

        // a stop or a loss without auto-reconnect ends the session in the record too
        if (!is_auto_reconnecting()) {
            run_record(false);
            outputs_stop("session ended"); // kept over a lost link while auto-reconnect retries
            g_last_extras = java.util.Collections.emptyMap();
        }
        // stopped between two reconnect tries: no connect thread is left to say so
        if (wait_ended && !was_connected && !m_fgs_refused)
            updateNotification("Disconnected", dev_label(), "");
        return was_connected;
    }

    // the corrections stream and its session state; the phone position for GGA stops with it
    void close_ntrip() {
        NTRIP_GEN.incrementAndGet(this); // a try in flight reports nothing after this
        if (m_ntrip_up_ns != 0)
            live_rows.event(live_rows.CORR_DOWN);
        m_ntrip_up_ns = 0; // our own close is not "the caster dropped it"
        m_ntrip_away_ns = 0;
        if (m_ntrip_conn_mgr != null) {
            try {
                log(TAG, "close() m_ntrip_conn_mgr.close()");
                m_ntrip_conn_mgr.close();
            } catch (Exception e) {
            }
        }
        m_ntrip_cb_count = 0;
        m_ntrip_cb_count_added_to_send_buffer = 0;
        final ntrip_stats nst = m_ntrip_stats;
        if (nst != null)
            ntrip_stats.reset(nst);
        m_ntrip_reason = null;
        m_ntrip_tries = 0;
        phone_loc_stop();
    }

    static final long LINK_CLOSE_WAIT_MS = 1000; // the most close() waits for a link whose connect is in flight
    static final String LINK_CLOSE_KEY = "link: close did not end";

    // Closes the receiver link for close(). While its connect try is in flight the close runs off
    // the caller's thread (the main thread for the person's Disconnect) and is waited for at most
    // LINK_CLOSE_WAIT_MS: closing the socket is what ends a blocked connect(), and a wedged
    // Bluetooth stack can block that call too (R6-C1). A link that is up closes as before.
    void close_link(final gnss_link mgr) {
        final connect_try c = m_connect_try;
        if (c == null || c.mgr != mgr || c.done) {
            mgr.close();
            return;
        }
        final Thread closer = new Thread(() -> {
            try {
                mgr.close();
            } catch (Throwable tr) {
                // the session is over either way
            }
        }, "link_close");
        closer.setDaemon(true);
        closer.start();
        try {
            closer.join(LINK_CLOSE_WAIT_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (closer.isAlive()) {
            close_hung(closer);
            Log.repeat(TAG, LINK_CLOSE_KEY, "link: closing the link during its connect try did not end within " + LINK_CLOSE_WAIT_MS + " ms - left to end on its own");
        }
    }

    // Closers a wedged stack has not answered, each with its connect thread behind it. Bounded
    // like the watchdog's given-up tries: connect() opens no link while CONNECT_ABANDONED_MAX
    // of them are alive (R7-C1). Made at first use (tests skip the constructor).
    java.util.ArrayList<Thread> m_close_hung;

    // adds a closer (null = none) and answers how many are still alive; takes no other lock, calls nothing out
    synchronized int close_hung(Thread add) {
        if (m_close_hung == null)
            m_close_hung = new java.util.ArrayList<>();
        m_close_hung.removeIf(t -> !t.isAlive());
        if (add != null)
            m_close_hung.add(add);
        return m_close_hung.size();
    }

    void toast(String msg)
    {
        //dont toast if running in background
        if (m_is_bound) {
            try {
                Toast.makeText(this, ui_text.t(msg), Toast.LENGTH_SHORT).show();
            } catch (Throwable e) {
                log(TAG, "toast() exception: "+ getStackTraceString(e));
            }
            log(TAG, "toast msg: "+msg);
        } else {
            log(TAG, "m_is_bound false so omit: toast msg: "+msg);
        }


    }

    void toast_long(String msg)
    {
        //dont toast if running in background
        if (m_is_bound) {
            try {
                Toast.makeText(this, ui_text.t(msg), Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                log(TAG, "toast() exception: "+ getStackTraceString(e));
            }
            log(TAG, "toast msg: "+msg);
        } else {
            log(TAG, "m_is_bound false so omit: toast msg: "+msg);
        }


    }

    public void on_rfcomm_connected()
    {
        // the person's stop or onDestroy closed this session while the manager was on its way
        // here: its watcher reports no end, so nothing is told connected (R27-B2)
        if (closing) {
            log(TAG, "on_rfcomm_connected() after close(): ignored");
            return;
        }
        // stopped, and the next session has started since: `closing` is that session's (R28-B1)
        final connect_try my_try = CONNECT_TRY.get();
        if (link_stale(my_try)) {
            log(TAG, "on_rfcomm_connected() after a newer start: ignored");
            return;
        }
        final int gen = my_try != null ? my_try.gen : m_link_gen;
        // the watchdog gave this try up first: the same, and exactly one of the two wins (R27-B3)
        if (my_try != null && !my_try.outcome.compareAndSet(TRY_OPEN, TRY_UP) && my_try.outcome.get() == TRY_GIVEN_UP) {
            log(TAG, "on_rfcomm_connected() after its try was given up: ignored");
            return;
        }
        m_session_ns = System.nanoTime(); // the "no RMC" wait counts from link-up, not the connect attempt
        m_link_up_ns = m_session_ns;
        m_last_rx_ns = 0;
        m_link_came_ns = m_session_ns;
        final String failed = m_link_last_fail;
        if (failed != null) // counted until it holds a minute (link_steady): it may drop again at once (L7-J1)
            Log.repeat(TAG, LINK_UP_KEY, "link: connected after failing with: " + failed + " (quiet until it holds "
                    + (steady_needed_ns(failed, m_link_drops) == LINK_EPISODE_NS ? (LINK_EPISODE_NS / 60_000_000_000L) + " min)" : "a minute)"));
        log(TAG, "on_rfcomm_connected()");
        raw_rec.mark("connected");
        m_reconnect_tries = 0; // the give-up count is per outage
        live_rows.event(live_rows.LINK_UP);
        ntrip_receiver_back();
        rec_link_back();
        radio_start(); // a USB radio's corrections need a receiver to go to
        out_extra.link_up();
        nmea_out.link_up(nmea_out.current()); // the output is kept over a lost link: no line joined across it
        run_record(true);
        link_wake(true);
        reconnect_wake(false); // the outage is over
        // an auto-reconnect is a new link: the reason of the earlier drop is old news
        g_last_end_reason = "";
        g_last_end_ts = 0;
        m_handler.post(
                new Runnable() {
                    @Override
                    public void run() {
                        // stopped since: "Connected" would be the last word (R27-B2), or said
                        // for the next session while it is still connecting (R28-B1)
                        if (closing || gen != m_link_gen)
                            return;
                        updateNotification(connect_reach.connected_title(m_source, m_demo_mock, mock_opts.or_default(m_mock_opts).send), dev_label(), "");
                        open_app_after_connect();
                    }
                }
        );

        //send ubx queries to device to enable pubx accuracies and poll device info:
        if (m_ubx_mode && m_ubx_send_enable_extra_used_packets) {
            new Thread() {
                public void run() {
                    try {
                        send_query("B5 62 06 01 03 00 F1 00 01 FC 13");  //enable pubx config data - for pubx accuracies
                        send_query("B5 62 0A 04 00 00 0E 34");  //poll ubx-mon-ver for hardware/firmware info of the receiver
                        send_query("B5 62 0A 28 00 00 32 A0");  //poll ubx-mon-gnss default system-settings
                    } catch (Exception e) {
                        log(TAG, "m_ubx_send_enable_extra_used_packets exception: "+ getStackTraceString(e));
                    }
                }
            }.start();
        }
    }




    public void on_rfcomm_disconnected()
    {
        if (closing) {
            // our own close() ended the link (the person's Disconnect): not a lost link
            log(TAG, "on_rfcomm_disconnected() during close(): ignored");
            return;
        }
        reconnect_wake(true); // before the link's lock goes: never a moment without one (R34-B3)
        link_wake(false);
        log(TAG, "on_rfcomm_disconnected() m_auto_reconnect: "+m_auto_reconnect);
        m_handler.post(
                new Runnable() {
                    @Override
                    public void run() {
                        updateNotification("Disconnected", dev_label(), "");
                    }
                }
        );
        m_link_lost = true;
        raw_rec.mark("link lost");
        live_rows.event(live_rows.LINK_LOST);
        view_feed.reset(1); // link lost: no "sent" line or marker from it (the track stays: the session goes on)
        close(); // deactivates the mock providers too
    }

    public static HashMap<String, Object> jsonToMap(JSONObject jsonObj) throws Exception {
        HashMap<String, Object> map = new HashMap<>();

        // Get all keys of the JSONObject
        Iterator<String> keys = jsonObj.keys();

        // Iterate through keys and put key-value pairs into the HashMap
        while (keys.hasNext()) {
            String key = keys.next();
            Object value = jsonObj.get(key);

            if (value == JSONObject.NULL) {
                map.put(key, null); // convert sentinel to real null
            } else if (value instanceof JSONObject) {
                map.put(key, jsonToMap((JSONObject) value));
            } else if (value instanceof JSONArray) {
                map.put(key, jsonToList((JSONArray) value));
            } else {
                map.put(key, value);
            }

        }

        return map;
    }

    // Convert a JSONArray to a List<Object>
    public static List<Object> jsonToList(JSONArray array) throws Exception {
        List<Object> list = new ArrayList<>();

        // Iterate through the JSONArray
        for (int i = 0; i < array.length(); i++) {
            Object value = array.get(i);

            // If the value is a JSONObject, convert it to a Map
            if (value instanceof JSONObject) {
                list.add(jsonToMap((JSONObject) value));
            }
            // If the value is another JSONArray, convert it recursively
            else if (value instanceof JSONArray) {
                list.add(jsonToList((JSONArray) value));
            } else {
                list.add(value);  // Otherwise, add the value directly
            }
        }

        return list;
    }


    public static DateTimeFormatter sql_date_formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");


    public static String convertUnixTimeStampToSQLDateTime(long unixTimeStampMillis) throws Exception {
        // Convert Unix timestamp to LocalDateTime in UTC without timezone or locale
        LocalDateTime dateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(unixTimeStampMillis), ZoneOffset.UTC);

        // Format it as SQL datetime (yyyy-MM-dd HH:mm:ss.SSS) with milliseconds


        // Return formatted date time string
        return dateTime.format(sql_date_formatter);
    }


    @Override
    public void on_read_object(JSONObject object) {
        if (closing)
            return; // the rest of a read after close(): 10-20 objects per loss at 10 Hz, nothing to tell
        final long view_gen = m_view_gen; // the view this object may feed (R3-J6)

        if (object == null)
            return;
        // Dispatch by content: Qstarz objects have "fix_status" but no "type",
        // NMEA objects have "type": "nmea". This replaces the old m_ble_qstarz_mode flag.
        boolean is_qstarz_object = object.has("fix_status") && !object.has("type");
        if (is_qstarz_object) {
            /*
             {
             "fix_status":3,
             "fix_status_matched":"3D",
             "rcr":84,
             "millisecond":700,
             "latitude":6.41639016,
             "longitude":101.37057211,
             "timestamp_s":1726303552,
             "float_speed_kmh":0.2592799961566925,
             "float_height_m":27.68000030517578,
             "heading_degrees":100.06999969482422,
             "g_sensor_x":-0.17578125,
             "g_sensor_y":0.2578125,
             "g_sensor_z":0.93359375,
             "max_snr":22,
             "hdop":1.850000023841858,
             "vdop":0.9700000286102295,
             "satellite_count_view":20,
             "satellite_count_used":4,
             "fix_quality":1,
             "fix_quality_matched":"GPS fix (SPS)",
             "battery_percent":100,"dummy":0,
             "series_number":0,
             "gsv_fields":[{"prn":0,"elevation":8194,"azimuth":35,"snr":33},{"prn":0,"elevation":7168,"azimuth":39,"snr":98},{"prn":0,"elevation":7958,"azimuth":45,"snr":47}]}
* */
            try {
                //d(TAG, "on_read_object ondevicemessage start: "+object);
                HashMap<String, Object> qstarz_param_map = jsonToMap(object);
                if (object.getInt("fix_status") >= 3) {
                    //3D so fix is ok now - get lat lon to send mock location
                    double lat = new BigDecimal(object.getString("latitude")).doubleValue(); //handle old phone precision lost
                    double lon = new BigDecimal(object.getString("longitude")).doubleValue(); //handle old phone precision lost
                    //object.getDouble("latitude");
                    //object.getDouble("longitude");
                    double float_height_m = object.getDouble("float_height_m");
                    double heading_degrees = object.getDouble("heading_degrees");
                    double float_speed_kmh = object.getDouble("float_speed_kmh");
                    double hdop = object.getDouble("hdop");
                    double vdop = Double.NaN;
                    try{vdop = object.getDouble("vdop");}catch (Exception e){};
                    final status_readouts.accuracy acc = status_readouts.pick(qstarz_param_map, get_connected_device_CEP());
                    status_readouts.put_accuracy(acc, qstarz_param_map);
                    double accuracy = acc.h;
                    double vaccuracy = acc.v;
                    int satellite_count_used = object.getInt("satellite_count_used");
                    long new_ts = (object.getLong("timestamp_s")*1000L) + object.getLong("millisecond");
                    // the names the screen reads the fix time and the height by (as the NMEA state):
                    // without them a Qstarz session had no track, trip, scatter, time or altitude
                    qstarz_param_map.put("ANY_rmc_ts", new_ts);
                    if (!Double.isNaN(float_height_m) && !Double.isInfinite(float_height_m))
                        qstarz_param_map.put("ANY_alt", float_height_m);
                    try {
                        String time_str = QstarzUtils.getQstarzDatetime(object.getLong("timestamp_s"), object.getLong("millisecond"));//convertUnixTimeStampToSQLDateTime(new_ts);
                        object.put("time", time_str);
                        qstarz_param_map.put("time", time_str); // "Device time" row (master had it)
                    } catch (Exception e) {};
                    //d(TAG, "time: "+time_str);

                    try {
                        setMock(lat, lon, (float) accuracy, (float) vaccuracy, float_height_m, heading_degrees, (float) kmh_to_m_s(float_speed_kmh), false, satellite_count_used, hdop, "QSTARZ_BLE", new_ts, qstarz_param_map);
                    } catch (Exception e) {
                        // as the NMEA path: the screen still gets this packet
                        Log.repeat(TAG, "qstarz setMock " + fail_key(e), "qstarz setMock exception: " + Log.short_stack(e, 6));
                    } finally {
                        note_fix_state(true, mock_taken(qstarz_param_map));
                    }
                    notif_usable(true);
                } else {
                    note_fix_state(false, false);
                    notif_usable(false); // as the NMEA path: "No fix" in the notification after 5 s
                }
                put_status(qstarz_param_map, object.opt("fix_quality"));
                m_alarm_vals = alarm_rules.vals_from(qstarz_param_map, object.optInt("satellite_count_used", -1), System.nanoTime());
                put_log_files(qstarz_param_map);

                view_feed.event(qstarz_param_map, () -> !closing && view_gen == m_view_gen); // the view state the web screen shows (phase 4)
                try {
                    final app_calls ui = mainActivity;
                    if (ui != null) {
                        ui.onPositionUpdate(qstarz_param_map);
                    }
                } catch (Exception e) {
                    event_fail(TAG, "qstarz fix to activity", e); // per fix
                }
                //d(TAG, "on_read_object ondevicemessage success");
            } catch (Exception e) {
                event_fail(TAG, "on_read_object qstarz", e); // per packet
            }
        } else {
            // handle nmea parsed pkt
            try {
                //log(TAG, "rfcomm on_read_object: "+object);
                if (object.has("pvt_state")) {
                    on_pvt(object); // NAV-PVT / RaceBox: a position when no RMC arrives (WP16)
                    return;
                }
                if (!object.has("nmea"))
                    return; // UBX and other non-NMEA objects: nothing to do here
                String nmea_name = object.optString("name", null);
                String nmea = object.getString("nmea");
                if (nmea_name != null) {
                    JSONObject parsed_nmea = object;
                    if (nmea_name.startsWith("GGA")) {
                        m_gga_count++;
                        final long now_ns = System.nanoTime();
                        if (gga_only_due(m_last_rmc_ns, m_session_ns, m_last_gga_only_ns, now_ns, m_rmc_gap_ns)) {
                            m_last_gga_only_ns = now_ns;
                            if (!m_gga_only_told) {
                                m_gga_only_told = true;
                                Log.always(TAG, "position: the receiver sends GGA but no RMC sentence: nothing can be sent to Android");
                            }
                            final HashMap<String, Object> m = new HashMap<>();
                            m.put(object.optString("talker", "GN") + "_GGA_count", m_gga_count);
                            m.put("gga_only", true);
                            onPositionUpdate(m);
                        }
                        if (m_all_ntrip_params_specified && ntrip_cfg.starts_on_receiver_gga(m_ntrip_cfg)) {
                            start_ntrip_conn_if_specified_but_not_connected();
                        }
                        if (m_send_gga_to_ntrip && is_ntrip_connected()) {
                            long now = System.currentTimeMillis();
                            final long every = gga_every_ms();
                            if (now >= m_last_ntrip_gga_send_ts) {
                                // >= : a 1 s interval at 1 Hz sends every GGA, not every second one
                                if (now - m_last_ntrip_gga_send_ts >= every - 50) {
                                    m_last_ntrip_gga_send_ts = now;
                                    String send_str = (nmea.strip()) + "\r\n";
                                    // app_trace.txt is shared by users: no position in it
                                    Log.repeat(TAG, "gga sent to ntrip", "ntrip: GGA sent to the caster (" + send_str.length() + " bytes; every " + every / 1000 + " s while connected)");
                                    final byte[] gga_bytes = send_str.getBytes("ascii");
                                    m_ntrip_conn_mgr.send_buff_to_server(gga_bytes);
                                    live_rows.up(gga_bytes);
                                }
                            } else {
                                m_last_ntrip_gga_send_ts = 0;
                            }
                        }
                    } else if (nmea_name.equals("RMC")) {
                        final long rmc_ns = System.nanoTime();
                        m_rmc_gap_ns = rmc_gap_step(m_rmc_gap_ns, m_last_rmc_ns, rmc_ns);
                        m_last_rmc_ns = rmc_ns;
                        if (m_gga_only_told && !m_rmc_late_told) {
                            // slower than the first wait covers: the "no RMC" line above was early
                            m_rmc_late_told = true;
                            Log.always(TAG, "position: an RMC sentence arrived after all: the receiver sends RMC");
                        }
                        //log(TAG, "got rmc: " + object);
                        JSONObject params_state = object.getJSONObject("state");
                        if (params_state == null) {
                            throw new Exception("got RMC but 'state' is null");
                        }
                        onPositionUpdate(jsonToMap(params_state));
                    }
                    // no per-sentence message to the UI: Dart cached them and never read them
                }
            } catch (Exception e) {
                event_fail(TAG, "on_readline parse", e); // per sentence
            }
        }
    }

    // read path only (the parser's thread); no initializers (tests build the service without its constructor)
    long m_pvt_last_ns; // the last binary position used
    long m_pvt_off_ns; // the last counts-only event for a binary position whose feature is off
    String m_pvt_off_told; // the feature already named in the trace this session

    // A binary position (clearevo_engine pvt_fix.rs): used like an RMC's state while no RMC arrives and
    // its experimental feature is on; else once a second a counts-only event says why nothing is sent.
    void on_pvt(JSONObject object) throws Exception {
        final String feature = pvt_rules.feature(object.optString("type"));
        final long now = System.nanoTime();
        final int d = pvt_rules.decide(exp_allows(feature), m_last_rmc_ns, now, rmc_wait_ns(m_rmc_gap_ns, GGA_ONLY_FIRST_NS));
        if (d == pvt_rules.NMEA_PRESENT)
            return;
        if (d == pvt_rules.OFF) {
            if (!feature.equals(m_pvt_off_told)) {
                m_pvt_off_told = feature;
                Log.always(TAG, pvt_rules.off_line(feature));
            }
            if (m_pvt_off_ns == 0 || now - m_pvt_off_ns >= 1_000_000_000L) {
                m_pvt_off_ns = now;
                final HashMap<String, Object> m = new HashMap<>();
                m.put("gga_only", true); // counts only: nothing mocked or broadcast
                m.put("pvt_off", feature);
                onPositionUpdate(m);
            }
            return;
        }
        final HashMap<String, Object> state = jsonToMap(object.getJSONObject("pvt_state"));
        if (experimental.RACEBOX.equals(feature))
            pvt_rules.racebox_battery(state, m_dev_name);
        m_pvt_last_ns = now;
        onPositionUpdate(state);
        pvt_to_caster(state, now);
    }

    long m_pvt_gga_ns; // the last GGA made from a binary position for the caster, 0 = none

    // A receiver that sends only binary positions sends no GGA: the stream that waits for the
    // receiver's GGA is started at its first usable fix, and the caster gets a GGA made from it.
    void pvt_to_caster(Map<String, Object> state, long now) {
        try {
            final Object la = state.get("lat"), lo = state.get("lon");
            if (!(la instanceof Number) || !(lo instanceof Number) || !mock_fix_usable(state))
                return;
            if (m_all_ntrip_params_specified && ntrip_cfg.starts_on_receiver_gga(m_ntrip_cfg))
                start_ntrip_conn_if_specified_but_not_connected();
            if (!m_send_gga_to_ntrip || !is_ntrip_connected())
                return;
            final long every = gga_every_ms();
            if (!ntrip_gga.due(m_pvt_gga_ns, now, every))
                return;
            final String gga = ntrip_gga.fixed(((Number) la).doubleValue(), ((Number) lo).doubleValue(), System.currentTimeMillis());
            if (gga == null)
                return;
            m_pvt_gga_ns = now;
            caster_send(gga.getBytes("ascii"));
            Log.repeat(TAG, "pvt_gga_sent", "ntrip: position from the receiver's binary fix sent to the caster as GGA ("
                    + gga.length() + " bytes; every " + every / 1000 + " s while connected)");
        } catch (Throwable t) {
            Log.repeat(TAG, "pvt_gga_fail", "ntrip: GGA from a binary fix not sent: " + t.getClass().getSimpleName());
        }
    }

    private void send_query(String hex) {
        final byte[] b = fromHexString(hex);
        g_rfcomm_mgr.add_send_buffer(raw_rec.tx(g_rfcomm_mgr, b));
        live_rows.tx(b);
    }

    // the one place a position made from a binary fix leaves for the caster (tests replace it)
    void caster_send(byte[] b) throws Exception {
        final ntrip_conn_mgr m = m_ntrip_conn_mgr;
        if (m != null) {
            m.send_buff_to_server(b);
            live_rows.up(b);
        }
    }

    volatile int m_link_gen = 0; // bumped at each start / connect and per connect thread, main thread only

    public void start_connecting_thread(final gnss_link mgr)
    {
        final String source = m_source;
        raw_rec.source(source); // the kind only, for the segment's header
        live_rows.session("local".equals(demo_session()));
        // this link's generation: a thread that outlives its session (a name lookup close() cannot
        // stop) and ends after a new link started reports nothing on that new session
        final int gen = ++m_link_gen;
        final connect_try ct = new connect_try(mgr, System.nanoTime());
        ct.gen = gen;
        m_connect_thread = new Thread() {
            public void run() {
                final AtomicBoolean connected = new AtomicBoolean(false);
                CONNECT_TRY.set(ct);
                try (mgr) {
                    log(TAG, "start_connecting_thread "+hashCode()+" start connect()");
                    NativeParser.reset();
                    mgr.connect();
                    ct.done = true;
                    if (ct.abandoned) // the watchdog gave this try up and a newer one may be running
                        throw new Exception("connect() returned after its try was given up");
                    connected.set(true);
                    log(TAG, "start_connecting_thread "+hashCode()+" connect() done");
                    while (true) {
                        boolean is_conn_state_watcher_alive = mgr.is_conn_state_watcher_alive();
                        //log(TAG, "start_connecting_thread "+hashCode()+" is_conn_state_watcher_alive: "+is_conn_state_watcher_alive);
                        if (!is_conn_state_watcher_alive)
                            throw new Exception("Disconnected from device");
                        Thread.sleep(1000);
                    }
                } catch (final Exception caught) {
                    ct.done = true;
                    if (ct.abandoned) {
                        log(TAG, "start_connecting_thread " + hashCode() + " ended after its try was given up - not reported: " + caught.getClass().getSimpleName());
                        return;
                    }
                    if (gen != m_link_gen) {
                        log(TAG, "start_connecting_thread " + hashCode() + " ended after a newer link started - not reported: " + caught);
                        return;
                    }
                    m_link_up_ns = 0; // this try's link is gone (it may have reported connected first, L8-J2)
                    if (!is_auto_reconnecting())
                        outputs_stop("link ended"); // no retry follows: the session is over
                    // read now: the next start resets them
                    final boolean lost = m_link_lost;
                    final boolean by_user = closing && !lost;
                    // close() for a lost link interrupts this thread: that is the loss, not a stop
                    final Exception e = lost && caught instanceof InterruptedException ? new Exception("link lost", caught) : caught;
                    if (!by_user)
                        reconnect_wake(true); // a failed try or a drop: the retries need the CPU
                    link_wake(false); // also when connect() failed after reporting connected
                    final boolean bt_audio = !connected.get() && mgr instanceof rfcomm_conn_mgr && ((rfcomm_conn_mgr) mgr).m_bt_audio; // a Classic connect whose tries were spent (R39)
                    m_handler.post(
                            new Runnable() {
                                @Override
                                public void run() {
                                    String reason = connect_retry.fail_reason(end_reason_for(source, by_user, connected.get(), rfcomm_conn_mgr.is_bluetooth_on(), dev_label(), e), bt_audio);
                                    if (reason == null) {
                                        updateNotification("Disconnected", dev_label(), "");
                                    } else {
                                        set_last_end(reason);
                                        updateNotification(connected.get() ? "Disconnected" : "Could not connect", reason, "");
                                    }
                                }
                            }
                    );
                    final long came = m_link_came_ns;
                    final long now = System.nanoTime();
                    final boolean dropped = connected.get() && !by_user;
                    final long last_drop = m_link_drop_ns;
                    final boolean episode = dropped && drop_in_episode(came, last_drop, now);
                    if (dropped) {
                        m_link_drops = episode && last_drop != 0 ? m_link_drops + 1 : 1;
                        m_link_drop_ns = now;
                    }
                    if (episode) {
                        // up and down again within a minute, or a link that keeps dropping (edge of
                        // range, a source that accepts and closes): a failure like any other, quiet
                        // retries and one count for the episode (L7-J1); the watch loop's "link: ended"
                        // line says how long each link held
                        m_link_last_fail = LINK_DROP_KEY;
                        final String what = came != 0 && now - came < LINK_STEADY_NS
                                ? "link: the receiver dropped the link within a minute of connecting"
                                : "link: the receiver dropped the link again, " + (now - last_drop) / 1_000_000_000L + " s after the last drop";
                        Log.repeat(TAG, LINK_DROP_KEY, what + ": " + Log.short_stack(e, 6));
                    } else if (connected.get()) {
                        log(TAG, "start_connecting_thread exception: " + getStackTraceString(e));
                    } else {
                        // a try that never connected: the same failure again is counted, not written (L6-J2)
                        final String key = "link: " + fail_key(e);
                        m_link_last_fail = key;
                        Log.repeat(TAG, key, "start_connecting_thread exception: " + Log.short_stack(e, 6));
                    }
                } finally {
                    log(TAG, "start_connecting_thread "+hashCode()+" done");
                }
            }
        };
        ct.thread = m_connect_thread;
        m_connect_try = ct;
        m_connect_thread.start();
    }

    // ---- connect watchdog (R4-C1): Android's RFCOMM connect() has no bound of ours, and
    // auto-reconnect skips while a try runs, so a connect that never returns would end the
    // retries for good. A try older than CONNECT_GIVE_UP_NS is closed and forgotten. ----

    // above every source's own bound (SDP 15 s, BLE 15 s, TCP 10 s)
    static final long CONNECT_GIVE_UP_NS = 60_000_000_000L;
    static final String CONNECT_HUNG_KEY = "link: connect try did not end";

    // one connect try: written by its thread (done) and the main thread (abandoned)
    static final class connect_try {
        final gnss_link mgr;
        final long start_ns;
        final AtomicBoolean give_up_posted = new AtomicBoolean(false);
        volatile Thread thread;
        volatile int gen;           // m_link_gen as its thread was made
        volatile boolean done;      // connect() returned or threw
        volatile boolean abandoned; // given up by the watchdog: its result reports nothing
        // told connected or given up, whichever comes first (connect thread vs main thread)
        final java.util.concurrent.atomic.AtomicInteger outcome = new java.util.concurrent.atomic.AtomicInteger(TRY_OPEN);

        connect_try(gnss_link mgr, long start_ns) {
            this.mgr = mgr;
            this.start_ns = start_ns;
        }
    }

    // On a connect thread: its try is no longer the service's link (a start or connect came
    // after it). `closing` cannot tell: the start that follows a stop resets it.
    boolean link_stale(connect_try t) {
        return t != null && t.gen != m_link_gen;
    }

    static final int TRY_OPEN = 0, TRY_UP = 1, TRY_GIVEN_UP = 2;
    // the try a connect thread runs: on_rfcomm_connected() is called on that thread
    static final ThreadLocal<connect_try> CONNECT_TRY = new ThreadLocal<>();

    static final int CONNECT_ABANDONED_MAX = 8; // given-up connect threads still alive at once
    static final String CONNECT_WEDGED_KEY = "link: given-up connect tries do not end";
    java.util.ArrayList<Thread> m_connect_abandoned; // main thread only; made at first use (tests skip the constructor)
    volatile connect_try m_connect_try; // no initializer: tests build the service without its constructor
    volatile long m_connect_give_up_ms_test; // tests: a shorter bound

    static boolean connect_overdue(boolean done, long start_ns, long now_ns, long limit_ns) {
        return !done && now_ns - start_ns >= limit_ns;
    }

    long connect_give_up_ns() {
        final long t = m_connect_give_up_ms_test;
        return t > 0 ? t * 1_000_000L : CONNECT_GIVE_UP_NS;
    }

    // any thread, once a second (watch loop) and per auto-reconnect pass: posts the give-up once per try
    void connect_watch(long now_ns) {
        final connect_try c = m_connect_try;
        if (c == null || c.abandoned || !connect_overdue(c.done, c.start_ns, now_ns, connect_give_up_ns()))
            return;
        if (!c.give_up_posted.compareAndSet(false, true))
            return;
        m_handler.post(() -> connect_give_up(c));
    }

    // main thread: ends a try that outlived every bound, as a failed connect; auto-reconnect goes on
    void connect_give_up(connect_try c) {
        if (c.done || c.abandoned || m_connect_try != c || m_connect_thread != c.thread)
            return; // it ended meanwhile, or the person stopped or restarted
        // a stack so wedged that closing does not end connect() keeps each given-up thread for
        // good: past CONNECT_ABANDONED_MAX of them this try stays "trying" (no new try, no new
        // thread) and is looked at again each second until one of them ends (R5-C3)
        if (m_connect_abandoned == null)
            m_connect_abandoned = new java.util.ArrayList<>();
        m_connect_abandoned.removeIf(t -> !t.isAlive());
        if (m_connect_abandoned.size() >= CONNECT_ABANDONED_MAX) {
            Log.repeat(TAG, CONNECT_WEDGED_KEY, "link: " + m_connect_abandoned.size() + " given-up connect tries have not ended - no new try until one does");
            c.give_up_posted.set(false);
            return;
        }
        if (!c.outcome.compareAndSet(TRY_OPEN, TRY_GIVEN_UP))
            return; // the link came up first: nothing to give up
        m_connect_abandoned.add(c.thread);
        c.abandoned = true;
        m_connect_thread = null; // no longer "trying": the next auto-reconnect pass starts a new try
        m_link_last_fail = CONNECT_HUNG_KEY;
        reconnect_wake(true); // a hung try is an outage too
        Log.repeat(TAG, CONNECT_HUNG_KEY, "link: the connect try did not end within " + connect_give_up_ns() / 1_000_000_000L + " s - closed and given up");
        // closing the socket is what ends a blocked connect(); off the main thread, a wedged stack may block it too
        final Thread closer = new Thread(() -> {
            try {
                c.mgr.close();
            } catch (Throwable tr) {
                // the try is forgotten either way
            }
            c.thread.interrupt();
        }, "connect_give_up");
        closer.setDaemon(true);
        closer.start();
        if (!is_auto_reconnecting())
            outputs_stop("link ended"); // no retry follows: the session is over
        final String reason = end_reason_for(m_source, false, false, bt_on(), dev_label(), new Exception("connect timed out"));
        if (reason != null)
            set_last_end(reason);
        updateNotification("Could not connect", reason == null ? dev_label() : reason, "");
    }

    // never throws (no adapter on a JVM)
    static boolean bt_on() {
        try {
            return rfcomm_conn_mgr.is_bluetooth_on();
        } catch (Throwable tr) {
            return true;
        }
    }

    File logfile_rx = null;
    File logfile_location = null;
    SimpleDateFormat log_name_sdf = new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US);
    @Override
    public void on_bt_rx(byte[] buf, int n) {
        m_last_rx_ns = System.nanoTime();
        m_rx_bytes += n; // read thread only
        log_bt_rx(n == buf.length ? buf : java.util.Arrays.copyOf(buf, n));
        nmea_out.offer(nmea_out.current(), buf, n); // never blocks: a slow client drops, counted
        out_extra.offer(buf, n); // never blocks either
    }

    public void log_bt_rx(byte[] read_buf)
    {
        if (read_buf == null || read_buf.length == 0)
            return;
        // read once: the person's Stop (main thread) nulls and closes it at any moment
        final OutputStream fos = m_log_bt_rx_fos;
        try {
            if (logfile_folder != null) {
                if (m_log_bt_rx_log_uri != null && (!m_log_bt_rx_log_uri.isEmpty()) && read_buf != null) {
                    final String mark = m_rec_marker;
                    if (fos != null && mark != null) {
                        m_rec_marker = null;
                        fos.write(mark.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                    }
                    if (fos != null && !m_rec_paused) {
                        // check free space every ~1 MB, not per read
                        if ((log_bt_rx_bytes_written / 1_000_000) != ((log_bt_rx_bytes_written + read_buf.length) / 1_000_000)
                                && !rx_log_space_ok(logfile_folder.getUsableSpace())) {
                            log(TAG, "log_bt_rx: less than " + MIN_FREE_BYTES_FOR_RX_LOG + " bytes free - stop rx/location logging");
                            // reader thread has no Looper: show it from the main thread, and in the notification
                            m_handler.post(() -> {
                                toast("Logging stopped: storage almost full");
                                updateNotification("Bluetooth GNSS - Active...", "Logging stopped: storage almost full", "");
                            });
                            close_log_streams(); // every file of the recording
                            m_log_bt_rx_log_uri = ""; // also stops the reopen on reconnect
                            return;
                        }
                        final long before = log_bt_rx_bytes_written;
                        fos.write(read_buf);
                        if (!track_files.is_off(fos)) // else raw is switched off
                            log_bt_rx_bytes_written += read_buf.length;
                        boolean mb = before / track_rules.MB != log_bt_rx_bytes_written / track_rules.MB;
                        final track_files.nmea nm = m_rec_nmea;
                        if (nm != null) {
                            final long nb = nm.bytes;
                            track_files.nmea_feed(nm, read_buf, read_buf.length);
                            mb |= nb / track_rules.MB != nm.bytes / track_rules.MB;
                        }
                        if (mb || m_rec_hk_wanted) {
                            m_rec_hk_wanted = false;
                            rec_housekeeping();
                        }
                        //log(TAG, "log_bt_rx: written n bytes: "+read_buf.length);
                    }
                }
            }
        } catch (Throwable tr) {
            if (fos != null && m_log_bt_rx_fos != fos)
                return; // the recording was closed under this write (Stop): not a failure
            Log.repeat(TAG, "log_bt_rx " + fail_key(tr), "log_bt_rx exception: " + Log.short_stack(tr, 6));
        }
    }

    public static void log(String msg)
    {
        log(TAG, msg);
    }

    public static void log(String tag, String msg)
    {
        d(tag, msg);
    }

    /*public static boolean test_can_create_file_in_chosen_folder(Context context, String log_uri)
    {
        try {
            if (log_uri.isEmpty()) {
                throw new Exception("folder not chosen yet - please tick enable logging in settings to choose");
            }
            return test_can_create_file(context, log_uri);
        } catch (Throwable tr) {
            String msg = "WARNING: test_can_create_file_in_chosen_folder failed exception: "+ getStackTraceString(tr);
            log(TAG, msg);
            return false;
        }
    }*/

    public static File create_new_file(File log_folder, String fname) throws Exception {
        if (log_folder == null) {
            throw new Exception("no log folder set in settings");
        }
        File df = new File(log_folder, fname);
        if (df.exists()) {
            df.delete();
        }
        if (df.createNewFile()) {
            return df;
        }
        return null;
    }

    public OutputStream get_df_os(File df) throws Exception {
        return new FileOutputStream(df);
    }

    public void prepare_log_output_streams() {
        synchronized (REC_SET) {
        try {
            if (!logfile_folder.isDirectory()) {
                throw new Exception("failed to create log folder");
            }
            close_log_streams(); // a roll, or a new start while kept files were waiting for a link
            final track_files.formats fm = rec_fmt();
            // a power loss mid-write can tear the last track file's end: closed again (counts only)
            final int repaired = track_files.repair_newest(logfile_folder, java.util.Collections.emptySet());
            if (repaired > 0)
                log(TAG, "recording: closed the torn end of " + repaired + " earlier track files");
            logfile_rx = null;
            logfile_location = null;
            logfile_rtcm = null; // a roll: the next corrections bytes name the new set's file
            m_rec_stamp = null;
            if (track_files.count(fm) == 0) {
                log(TAG, "recording: every file type is off - nothing is recorded");
                return;
            }
            final String stamp = rec_stamp(log_name_sdf.format(new Date()));
            m_rec_stamp = stamp;
            m_rec_last_row_ms = 0;
            m_rec_csv_bytes = CSV_HEADER.length();
            log_bt_rx_bytes_written = 0;
            // a file switched off is an off sink: the recording is open (pause, segments) without it
            OutputStream rx_os = track_files.off_sink(), csv_os = track_files.off_sink();
            if (fm.raw) {
                File df = create_new_file(logfile_folder, (stamp + "_rx.txt"));
                logfile_rx = df;
                rx_os = get_df_os(df);
            }
            if (fm.csv) {
                File df_csv = create_new_file(logfile_folder, (stamp + "_location.csv"));
                logfile_location = df_csv;
                csv_os = get_df_os(df_csv);
                csv_os.write(CSV_HEADER.getBytes());
                csv_os.flush();
            }
            final track_files.track[] tracks = new track_files.track[track_writers.N];
            for (int i = 0; i < track_writers.N; i++) {
                if (fm.track[i])
                    tracks[i] = track_files.open(new File(logfile_folder, stamp + track_writers.SUFFIX[i]), i, stamp, fm.speed, fm.accuracy);
            }
            final File nmea_f = new File(logfile_folder, stamp + track_files.NMEA_SUFFIX);
            log(TAG, "log_bt_rx: log_fp: " + logfile_folder.getAbsolutePath());
            m_rec_tracks = tracks;
            m_rec_nmea = fm.nmea ? track_files.open_nmea(nmea_f, get_df_os(create_new_file(logfile_folder, nmea_f.getName()))) : null;
            m_log_bt_rx_csv_fos = csv_os;
            m_log_bt_rx_fos = rx_os;
            log(TAG, "log_bt_rx: m_log_bt_rx_fos ready");
            rec_cap_check();
        } catch (Throwable tr) {
            String msg = "WARNING: Logging failed - pls re-tick 'Settings' > 'Enable logging' - error:\n"+ getStackTraceString(tr);
            toast(msg);
            log(TAG, msg);
        }
        }
    }

    public void on_readline_stream_connected()
    {
        log(TAG, "on_readline_stream_connected()");
        m_handler.post(
                new Runnable() {
                    @Override
                    public void run() {
                        updateNotification("Connected", dev_label(), "");
                    }
                }
        );
    }

    public void on_readline_stream_closed()
    {
        log(TAG, "on_readline_stream_closed()");
        m_handler.post(
                new Runnable() {
                    @Override
                    public void run() {
                        updateNotification("Disconnected", dev_label(), "");
                    }
                }
        );
    }

    public void on_target_tcp_connected() {
        log(TAG, "on_target_tcp_connected()");
        raw_rec.mark("corrections up");
        m_last_ntrip_gga_send_ts = 0;
    }

    static final long NTRIP_STEADY_NS = 60_000_000_000L;

    // The try's connect thread has noted its outcome (m_ntrip_up_ns) once this is open. The
    // stream's watcher starts inside connect() and can meet a dead reader before that thread
    // has returned: its report then saw "no stream" and the connect thread marked the dead
    // stream up afterwards (R6-C3). No initializer: tests build the service without its constructor.
    volatile java.util.concurrent.CountDownLatch m_ntrip_noted;
    static final long NTRIP_NOTED_WAIT_MS = 2000; // bounded: the watcher is its try's own thread, the wait is microseconds

    public void on_target_tcp_disconnected(){
        raw_rec.mark("corrections down");
        final java.util.concurrent.CountDownLatch noted = m_ntrip_noted;
        if (noted != null && Thread.currentThread() != m_ntrip_connecting_thread) {
            try {
                noted.await(NTRIP_NOTED_WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt(); // close() is ending this watcher
            }
        }
        Log.set_quiet(false); // the watcher thread may have started quiet (a retry after a failure)
        final long up = m_ntrip_up_ns;
        if (up != 0) {
            live_rows.event(live_rows.CORR_DOWN);
            final ntrip_conn_mgr mm = m_ntrip_conn_mgr;
            m_ntrip_reason = mm != null && mm.m_read_timed_out ? ntrip_reason.TIMED_OUT : ntrip_reason.DROPPED;
            final ntrip_stats st = m_ntrip_stats;
            if (st != null)
                ntrip_stats.up(st, 0);
        }
        if (up != 0 && System.nanoTime() - up < NTRIP_STEADY_NS) {
            // accepted, then dropped: the next tries are retries of a failure (quiet, counted)
            final ntrip_conn_mgr m = m_ntrip_conn_mgr;
            final String key = m != null && m.m_read_timed_out
                    ? "ntrip: no data from the caster for " + (ntrip_conn_mgr.CONNECTED_SOCKET_OPERATION_TIMEOUT_MILLIS / 1000) + " s, read timed out, stream closed"
                    : "ntrip: the caster dropped the stream within a minute of accepting it";
            ntrip_fail(key, key);
        } else {
            final ntrip_conn_mgr m = m_ntrip_conn_mgr;
            log(TAG, "on_target_tcp_disconnected()" + (m != null && m.m_read_timed_out ? ": no data from the caster, read timed out" : ""));
        }
        m_ntrip_up_ns = 0;
    }

    File logfile_folder;
    File logfile_trace;

    @Override
    public void onCreate() {
        // started without the activity (boot, Tasker, auto-reconnect after a kill): open the trace here too
        trace_shell.start(getApplicationContext(), "service");
        ui_text.load(getApplicationContext()); // notifications in the language chosen in the app
        log(TAG, "onCreate()");
        super.onCreate();
        logfile_folder = Log.getLogsDir(getApplicationContext());
        logfile_trace = Log.getTraceLog(getApplicationContext());
        start_watch();
    }

    // ---- the watch loop: receiver stalls, the Rust parser's diagnostics, heartbeat, run record ----

    volatile long m_link_up_ns = 0;   // 0 = no receiver link
    volatile long m_last_rx_ns = 0;
    volatile long m_rx_bytes = 0;     // written by the read thread only
    final long m_created_ns = System.nanoTime();
    Thread m_watch_thread;
    static volatile boolean m_native_diag_ok = true;

    void start_watch() {
        if (m_watch_thread != null)
            return;
        m_watch_thread = new Thread(this::watch_loop, "trace_watch");
        m_watch_thread.setDaemon(true);
        m_watch_thread.start();
    }

    void stop_watch() {
        Thread t = m_watch_thread;
        m_watch_thread = null;
        if (t != null)
            t.interrupt();
    }

    static final long RECORD_EVERY_NS = 60_000_000_000L;

    // One loop, its own state in a local struct; a throw is logged once per kind and the loop goes on.
    void watch_loop() {
        final app_trace.watch w = new app_trace.watch(System.nanoTime());
        final alarm_shell.loop alarms = new alarm_shell.loop();
        long next_record = System.nanoTime();
        String last_err = null;
        while (m_watch_thread == Thread.currentThread()) {
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                break;
            }
            try {
                final long now = System.nanoTime();
                connect_watch(now);
                idle_watch(now);
                link_steady(now);
                ntrip_tick(now);
                watch_trace(w, now);
                alarm_shell.tick(this, alarms, now);
                if (now - next_record >= 0) {
                    next_record = now + RECORD_EVERY_NS;
                    run_record(session_live());
                }
                last_err = null;
            } catch (Throwable tr) {
                String e = String.valueOf(tr);
                if (!e.equals(last_err))
                    event_fail(TAG, "watch loop", tr); // once a second while it fails
                last_err = e;
            }
        }
        alarm_shell.end(this, alarms);
    }

    // ---- a started service with no session stops itself (R37-2): a failed connect with
    // auto-reconnect off, a link lost without retries and a give-up left the service started and
    // foreground for good (days of "link down" heartbeats, until Android killed the process).
    // The bound app keeps the instance; only the started state and the foreground go. Not while
    // an alarm shows (it sounds from the watch loop) and not before the state held IDLE_STOP_NS
    // (a start that opens its link a moment later). ----
    static final long IDLE_STOP_NS = 10_000_000_000L;
    volatile boolean m_started;      // a start reached onStartCommand and was not ended since
    volatile boolean m_idle_stopped; // the notification left behind offers no Disconnect
    volatile long m_idle_since_ns;   // watch loop only; 0 = not idle
    volatile int m_stop_gen_start;   // g_stop_gen when the session's start was taken up

    /** {the new idle-since, 1 when the stop is due}; pure */
    static long[] idle_step(boolean started, boolean live, boolean alarm, long since_ns, long now_ns) {
        if (!started || live || alarm)
            return new long[] {0, 0};
        if (since_ns == 0)
            return new long[] {now_ns == 0 ? 1 : now_ns, 0};
        return new long[] {since_ns, now_ns - since_ns >= IDLE_STOP_NS ? 1 : 0};
    }

    boolean alarm_shown() {
        final List<alarm_rules.item> v = m_alarm_view;
        return v != null && !v.isEmpty();
    }

    // watch loop, once a second
    void idle_watch(long now) {
        final long[] r = idle_step(m_started, session_live(), alarm_shown(), m_idle_since_ns, now);
        m_idle_since_ns = r[0];
        if (r[1] == 0)
            return;
        m_idle_since_ns = 0;
        final int gen = m_start_gen;
        m_handler.post(() -> idle_stop(gen));
    }

    // main thread, where starts arrive: a start since the watch loop looked keeps the service
    void idle_stop(int start_gen) {
        if (!m_started || start_gen != m_start_gen || session_live() || alarm_shown())
            return;
        log(TAG, "service: no session for " + IDLE_STOP_NS / 1_000_000_000L + " s - leaving the foreground and stopping");
        m_started = false;
        m_idle_stopped = true;
        // no reconnect wait is left whose end a later close() (onDestroy) would tell as
        // "Disconnected" over the reason kept here (a refused start stops the loop without a close, R38-2)
        m_reconnect_wait_ended = false;
        final boolean keep = idle_keeps_note(closing, m_link_lost, g_stop_gen.get() != m_stop_gen_start);
        if (keep)
            updateNotification(m_notif_title, m_notif_text, ""); // as it was, without the Disconnect action
        stop_started(m_last_start_id, keep);
    }

    // Why a session ended on its own (could not connect, link lost, gave up) stays as an ordinary
    // notification; after the person's own Disconnect nothing is left behind.
    static boolean idle_keeps_note(boolean closing, boolean link_lost) {
        return idle_keeps_note(closing, link_lost, false);
    }

    // user_stopped: a Disconnect came since the session's start. The link-lost mark alone does
    // not tell: it stays set while auto-reconnect waits for its next try (R38-1).
    static boolean idle_keeps_note(boolean closing, boolean link_lost, boolean user_stopped) {
        return !user_stopped && (!closing || link_lost);
    }

    // shell; a seam for JVM tests
    void stop_started(int start_id, boolean keep_note) {
        try {
            stopForeground(keep_note ? STOP_FOREGROUND_DETACH : STOP_FOREGROUND_REMOVE);
        } catch (Throwable tr) {
            // stopSelf ends the foreground state too
        }
        m_is_foreground = false;
        stopSelf(start_id); // a no-op if a newer start already reached the system
    }

    // a later socket try of a Bluetooth Classic connect (R37-1): said, never as a failure
    @Override
    public void on_connect_retry(int next_try, boolean audio) {
        final connect_try my_try = CONNECT_TRY.get();
        if (closing || link_stale(my_try) || (my_try != null && my_try.abandoned))
            return;
        if (m_link_last_fail != null)
            return; // a retry of a failed link (auto-reconnect): the notification keeps its words
        final int gen = my_try != null ? my_try.gen : m_link_gen;
        m_handler.post(() -> {
            if (closing || gen != m_link_gen || !is_trying_bt_connect())
                return; // stopped, restarted or ended since
            updateNotification("Connecting...", connect_retry.status_text(next_try, audio), "");
        });
    }

    // the watch loop's trace step; a receiver it calls stopped is not "Sending location" (R5-A6)
    void watch_trace(app_trace.watch w, long now) {
        view_feed.tick(); // the view state's clock, once a second
        for (String line : app_trace.watch_step(w, now, m_link_up_ns, m_last_rx_ns, bluetooth_gnss_service::parser_diag, this::hb_facts))
            log(TAG, line);
        final boolean silent = app_trace.stalled(w);
        if (silent == m_notif_silent)
            return;
        m_notif_silent = silent;
        notif_post();
    }

    // ---- alarms (WP3): rules in alarm_rules, Android side in alarm_shell; no initializers (tests
    // build the service without its constructor). The gens are written by the main thread only.
    volatile alarm_rules.cfg m_alarm_cfg;          // null = all off
    volatile alarm_rules.vals m_alarm_vals;        // the last position event's values
    volatile long m_alarm_pos_ns;                  // the last position sent (0 = none)
    volatile int m_alarm_session, m_alarm_stop, m_alarm_silence;
    volatile List<alarm_rules.item> m_alarm_view;  // published by the watch loop
    volatile boolean m_alarm_silenced;

    /** Settings > Alarms changed: applies to the running session at the next tick. */
    public void set_alarms(Map<String, Object> args) {
        m_alarm_cfg = alarm_rules.from_args(args);
    }

    /** The person's Disconnect: alarms end quietly (a lost link is not "lost" once they stopped it). */
    public void alarm_user_stop() {
        m_alarm_stop++;
    }

    /** Silence: no more sound or vibration for the alarms shown now. */
    public void alarm_silence() {
        m_alarm_silence++;
    }

    // never throws (tests build this service without a context)
    void run_record(boolean session) {
        try {
            trace_shell.record(getApplicationContext(), session);
        } catch (Throwable ignored) {
        }
    }

    static String parser_diag() {
        if (!m_native_diag_ok)
            return null;
        try {
            return NativeParser.diag();
        } catch (Throwable tr) {
            m_native_diag_ok = false;
            log(TAG, "parser diagnostics unavailable: " + tr);
            return null;
        }
    }

    static String dur(long ns) {
        long s = ns / 1_000_000_000L;
        return s >= 3600 ? (s / 3600) + "h" + (s % 3600 / 60) + "m" : s >= 60 ? (s / 60) + "m" + (s % 60) + "s" : s + "s";
    }

    String hb_facts() {
        final long now = System.nanoTime();
        final long up = m_link_up_ns;
        final Runtime rt = Runtime.getRuntime();
        return "service up " + dur(now - m_created_ns)
                + ", link " + (up != 0 ? "up " + dur(now - up) + " (" + m_source + ")" : (link_busy() ? "connecting" : "down"))
                + ", rx " + (m_rx_bytes / 1024) + " KB"
                + ", last rx " + (m_last_rx_ns == 0 ? "never" : dur(now - m_last_rx_ns) + " ago")
                + ", auto-reconnect " + (m_auto_reconnect ? "on" : "off")
                + ", fixes sent " + m_fixes_sent
                // the session's switch and the stream's state, not a manager left from an earlier session (L15-J1)
                + ", ntrip " + (m_disable_ntrip || m_ntrip_conn_mgr == null ? "off"
                        : "on (" + (is_ntrip_connected() ? "up" : "down") + "), " + m_ntrip_cb_count + " reads")
                + (m_radio_chosen ? ", usb radio " + (m_radio_up ? "up" : "down") + ", " + m_ntrip_cb_count + " reads" : "")
                + ", heap " + ((rt.totalMemory() - rt.freeMemory()) >> 20) + "/" + (rt.maxMemory() >> 20) + " MB";
    }

    volatile boolean m_is_foreground = false;
    String start_problem = null;

    // Go foreground once; later calls only update the notification (a repeated startForeground
    // from the background, e.g. auto-reconnect, is checked again on Android 14+). If Android
    // refuses (location FGS from the background: SecurityException /
    // ForegroundServiceStartNotAllowedException; 95.6% of 2.1.5's crashes), say so in a plain
    // notification and stop instead of crashing.
    void start_foreground(String title, String text, String ticker)
    {
        if (m_is_foreground) {
            updateNotification(title, text, ticker);
            return;
        }
        if (m_fgs_refused)
            return; // already handled: notification posted, service stopping
        log(TAG, "start_forgroud 0");
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU)
                startForeground(1, getMyActivityNotification(title, text, ticker));
            else
                startForeground(1, getMyActivityNotification(title, text, ticker), FOREGROUND_SERVICE_TYPE_LOCATION);
            m_is_foreground = true;
            log(TAG, "start_forgroud end");
        } catch (Throwable tr) {
            log(TAG, "start_foreground refused by Android: " + tr);
            if (m_was_foreground_at_start) {
                // a re-assert on a session that was already foreground (Android 14+ checks again,
                // e.g. Tasker with the screen off): Android keeps it foreground, so keep it and let
                // it connect / reconnect as before
                m_is_foreground = true;
                return;
            }
            m_fgs_refused = true;
            final int refused_gen = m_start_gen;
            final int refused_start_id = m_last_start_id;
            final String[] notice = connect_reach.refusal_notice(m_started_by_boot);
            m_notif_tap_action = m_started_by_boot ? "bluetooth.CONNECT" : null; // a tap connects with the saved settings
            updateNotification(notice[0], notice[1], "");
            if (m_handler != null) {
                m_handler.post(() -> {
                    if (!refusal_should_stop(refused_gen, m_start_gen, false)) {
                        log(TAG, "start_foreground refusal handler: a newer start followed - not stopping");
                        return;
                    }
                    stop_auto_reconnect_thread(); // it would keep posting connects that cannot go foreground
                    close();
                    // with its own startId: a no-op if a newer start already reached the system
                    // (-1, never started, is what stopSelf() itself passes)
                    stopSelf(refused_start_id);
                });
            }
        }
    }

    String notification_channel_id = "BLUETOOTH_GNSS_CHANNEL_ID";
    String notification_name = "BLUETOOTH_GNSS";

    private Notification getMyActivityNotification(String title, String text, String ticker){

        Intent notificationIntent = new Intent(this.getApplicationContext(), m_target_activity_class);
        final String tap = m_notif_tap_action;
        if (tap != null)
            notificationIntent.setAction(tap);
        PendingIntent pendingIntent =
                PendingIntent.getActivity(this.getApplicationContext(), 0, notificationIntent, FLAG_IMMUTABLE);


        NotificationManager mNotificationManager =
                (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
         {
            NotificationChannel channel = new NotificationChannel(notification_channel_id,
                    notification_name,
                    NotificationManager.IMPORTANCE_DEFAULT);
            channel.setDescription("Bluetooth GNSS Status");
            mNotificationManager.createNotificationChannel(channel);
        }

        Notification notification = null;

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, notification_channel_id)
                .setSmallIcon(m_icon_id)
                .setContentTitle(ui_text.t(title))
                .setContentText(ui_text.t(text))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true);
        // a session lives (also while connecting or between auto-reconnect tries)
        if (!m_idle_stopped && (!closing || is_bt_connected() || is_trying_bt_connect() || is_auto_reconnecting())) {
            Intent stop = new Intent(this.getApplicationContext(), m_target_activity_class);
            stop.setAction("bluetooth.DISCONNECT"); // the same path Tasker uses
            PendingIntent stopPi = PendingIntent.getActivity(this.getApplicationContext(), 1, stop, FLAG_IMMUTABLE);
            builder.addAction(0, ui_text.t("Disconnect"), stopPi);
        }
        // always, also on the note that stays after a session (owner, 2026-12-23); its receiver opens no screen
        final Intent exit = new Intent(this.getApplicationContext(), com.clearevo.bluetooth_gnss.exit_receiver.class);
        builder.addAction(0, ui_text.t("Exit app"), PendingIntent.getBroadcast(this.getApplicationContext(), 10, exit, FLAG_IMMUTABLE));

        notification = builder.build();

        return notification;
    }

    /** Exit app was tapped: no notification is posted until the next start or opened screen (app_exit). */
    public static volatile boolean g_exiting = false;

    /** Exit app: the session ends as at the person's Disconnect and the service leaves the foreground. */
    public void exit_app() {
        try {
            alarm_user_stop();
            stop_auto_reconnect_thread();
            close();
        } catch (Throwable tr) {
            log(TAG, "exit: " + Log.short_stack(tr, 6));
        }
        try {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } catch (Throwable tr) {
            log(TAG, "exit: still in the foreground (" + tr.getClass().getSimpleName() + ")");
        }
    }

    void updateNotification(String title, String text, String ticker) {
        m_notif_title = title == null ? "" : title;
        m_notif_text = text == null ? "" : text;

        if (ticker == null || ticker.length() == 0) {
            ticker = new Date().toString();
        }

        if (g_exiting)
            return; // Exit app took the notifications away
        try {
            Notification notification = getMyActivityNotification(title, text, ticker);
            NotificationManager mNotificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            mNotificationManager.notify(1, notification);
        } catch (Throwable tr) {
            log(TAG, "updateNotification failed: " + tr); // 2.1.5 crashed here with SecurityException
        }
        surface_publish();
    }

    // The tile and the widget follow the notification; they redraw only on a change (WP19).
    void surface_publish() {
        try {
            com.clearevo.bluetooth_gnss.surface_shell.publish(getApplicationContext(), surface_snap());
        } catch (Throwable tr) {
            Log.repeat(TAG, "surface " + tr.getClass().getSimpleName(), "surface: not updated (" + tr.getClass().getSimpleName() + ")");
        }
    }

    /** What the tile and the widget show: the session's state and the notification's fix word. */
    public surface_rules.snap surface_snap() {
        final int st = surface_rules.state_of(is_bt_connected(), is_trying_bt_connect(), is_auto_reconnecting());
        final String fix = m_notif_silent ? surface_rules.NO_DATA : m_notif_no_fix ? "No fix" : m_notif_fix;
        return new surface_rules.snap(st, dev_label(), fix);
    }

    // The phone's Location switch: Android's own answer (API 28+) when known, else any provider on.
    public static boolean location_on(Boolean master, boolean gps, boolean network)
    {
        return master != null ? master : gps || network;
    }

    public static boolean is_location_enabled(Context context)
    {
        Boolean master = null;
        boolean gps = false, network = false;
        try {
            LocationManager lm = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
            if (Build.VERSION.SDK_INT >= 28) {
                master = lm.isLocationEnabled();
            } else {
                gps = lm.isProviderEnabled(GPS_PROVIDER);
                network = lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
            }
        } catch(Exception e) {
            event_fail(TAG, "check location enabled", e);
        }
        return location_on(master, gps, network);
    }

    public static boolean is_mock_location_enabled(Context context, int app_uid, String app_id_string)
    {
        LocationManager locationManager = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
        boolean mock_enabled = false;
        try {
            //log(TAG,"is_mock_location_enabled Build.VERSION.SDK_INT >= Build.VERSION_CODES.M");
            AppOpsManager opsManager = (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
            mock_enabled = (opsManager.checkOp(AppOpsManager.OPSTR_MOCK_LOCATION, app_uid, app_id_string)== AppOpsManager.MODE_ALLOWED);
        } catch(Exception e) {
            if (e instanceof java.lang.SecurityException) {
                //no need to print - expected
            } else {
                event_fail(TAG, "check mock_enabled", e); // the app asks every 2 s
            }
            mock_enabled = false;
        }
        //log(TAG,"is_mock_location_enabled ret "+mock_enabled);
        return mock_enabled;
    }

    /*final float[] gravity = new float[3];
    final float[] geomagnetic = new float[3];
    final float[] sensor_r = new float[9];
    final float[] orientation = new float[3];

    SensorEventListener sensorListener = new SensorEventListener() {
        @Override
        public void onSensorChanged(SensorEvent event) {
            if (event.sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
                System.arraycopy(event.values, 0, gravity, 0, event.values.length);
            } else if (event.sensor.getType() == Sensor.TYPE_MAGNETIC_FIELD) {
                System.arraycopy(event.values, 0, geomagnetic, 0, event.values.length);
            }

            if (SensorManager.getRotationMatrix(sensor_r, null, gravity, geomagnetic)) {
                SensorManager.getOrientation(sensor_r, orientation);
                float azimuthRad = orientation[0];
                float _azimuthDeg = (float) Math.toDegrees(azimuthRad);
                if (_azimuthDeg < 0) _azimuthDeg += 360;
                azimuthDeg = _azimuthDeg;
                //Log.d(TAG, "sensors got new azimuthDeg: "+azimuthDeg);
                azimuthDegTs = System.currentTimeMillis();
            }
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {
        }
    };
    float azimuthDeg = Float.NaN;
    long azimuthDegTs = 0L;
    SensorManager sensorManager;
    Sensor accel;
    Sensor magnet;

    boolean init_sensor_done = false;

    void init_sensors()
    {
        try {
            sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
            accel = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            magnet = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
            sensorManager.registerListener(sensorListener, accel, SensorManager.SENSOR_DELAY_UI);
            sensorManager.registerListener(sensorListener, magnet, SensorManager.SENSOR_DELAY_UI);
            init_sensor_done = true;
        } catch (Throwable tr) {
            Log.d(TAG, "WARNING: init_sensors exception: "+Log.getStackTraceString(tr));
        }
    }

    void close_sensors()
    {
        try {
            if (sensorManager != null && sensorListener != null) {
                sensorManager.unregisterListener(sensorListener);
            }
        } catch (Throwable tr) {}
        init_sensor_done = false;
    }
*/

    // ---- pure helpers, unit tested in test_review_round1 ----

    // Tasker/intent configs arrive as Boolean or "true"/"false" strings
    static boolean arg_bool(Map<String, Object> args, String key, boolean def) {
        Object v = args.get(key);
        if (v instanceof Boolean)
            return (Boolean) v;
        if (v instanceof String) {
            String s = ((String) v).trim();
            if (s.equalsIgnoreCase("true"))
                return true;
            if (s.equalsIgnoreCase("false"))
                return false;
        }
        return def;
    }

    static final long MIN_FREE_BYTES_FOR_RX_LOG = 200L * 1000 * 1000;

    // keep the device usable: rx logging stops when free space runs low (no files deleted)
    static boolean rx_log_space_ok(long usable_bytes) {
        return usable_bytes >= MIN_FREE_BYTES_FOR_RX_LOG;
    }

    // connect args as text for the trace log (which users share): no passwords
    public static String args_for_log(Map<String, ?> args) {
        if (args == null)
            return "null";
        java.util.TreeMap<String, Object> m = new java.util.TreeMap<>(args);
        if (m.containsKey(NTRIP_ARG_PASS))
            m.put(NTRIP_ARG_PASS, "***");
        if (m.containsKey(ntrip_server_rules.ARG_PASS))
            m.put(ntrip_server_rules.ARG_PASS, "***");
        // users share the trace: no account, position, caster or home network host, mountpoint, file path or typed height (Log.scrub shortens addresses)
        for (String k : new String[]{NTRIP_ARG_USER, NTRIP_ARG_HOST, NTRIP_ARG_MOUNTPOINT, "ref_lat_lon", ntrip_cfg.K_GGA_POS, BT_ARG_TCP_HOST, BT_ARG_LOG_BT_RX_URI, "usb_device_name", serial_port.ARG_PATH, usb_radio.ARG_NAME, nmea_out_rules.ARG_CLIENT_HOST, mock_opts.ARG_ANTENNA_H,
                ntrip_server_rules.ARG_HOST, ntrip_server_rules.ARG_MOUNT, ntrip_server_rules.ARG_USER, ntrip_server_rules.ARG_CASTER_MOUNT, out_udp_bt_rules.ARG_UDP_HOST}) {
            Object v = m.get(k);
            if (v != null)
                m.put(k, v.toString().isEmpty() ? "(empty)" : "(set)");
        }
        return m.toString();
    }

    // re-take the link wake lock: wanted and (never taken, or its 12 h timeout ran out)
    static boolean link_wake_acquire_due(boolean want, boolean have, boolean held) {
        return want && (!have || !held);
    }

    // Play services mocking pauses (30 s retry) only after this many setMockLocation failures in a row
    static boolean fused_pause_after(int consecutive_failures) {
        return consecutive_failures >= 3;
    }

    volatile int m_fused_loc_failures = 0;

    volatile boolean m_fgs_refused = false;
    volatile int m_start_gen = 0;
    volatile int m_last_start_id = -1;
    volatile boolean m_was_foreground_at_start = false;

    // a refusal's close-and-stop belongs to the start it happened in, and never ends a session
    // that was already foreground before that start (Android keeps it foreground)
    static boolean refusal_should_stop(int refused_gen, int current_gen, boolean was_foreground) {
        return refused_gen == current_gen && !was_foreground;
    }

    // what a restart by Android needs to know of this session (session_record)
    void session_started(HashMap<String, Object> args) {
        try {
            final Context c = getApplicationContext();
            session_record.write_start(c.getFilesDir(), args, com.clearevo.bluetooth_gnss.Util.load_last_connect_args(c));
        } catch (Exception e) {
            session_record_failed(e);
        }
    }

    // link lost with no more tries: over, also when Android ends the process later
    void session_ended() {
        try {
            session_record.write_ended(getApplicationContext().getFilesDir());
        } catch (Exception e) {
            session_record_failed(e);
        }
    }

    private static void session_record_failed(Exception e) {
        if (e instanceof java.io.IOException) // else: no context (JVM tests)
            Log.repeat(TAG, "session_record", "session record not written: " + e.getClass().getSimpleName()); // never the message: a path
    }

    /** What this start connects with. Android's own restart of an ended session carries none (restart_policy): the saved
     *  connect settings, which hold what was changed while connected. Null: there are none. */
    HashMap<String, Object> args_of_start(Intent intent) throws Exception {
        if (intent != null) {
            final HashMap<String, Object> a = (HashMap<String, Object>) intent.getSerializableExtra("args");
            if (a == null)
                throw new Exception("no args in intent");
            return a;
        }
        final HashMap<String, Object> a;
        try {
            final String rec = session_record.read(getApplicationContext().getFilesDir());
            if (session_record.ended(rec)) {
                log(TAG, "started again by Android, but the session had ended before (link lost, no more tries): not connecting");
                start_problem = "The receiver link was lost";
                return null;
            }
            a = new HashMap<>(session_record.restart_args(com.clearevo.bluetooth_gnss.Util.load_last_connect_args(getApplicationContext()), rec));
        } catch (Exception e) {
            log(TAG, "started again by Android, no saved connect settings: " + e.getClass().getSimpleName());
            return null;
        }
        log(TAG, "started again by Android after it ended the app: connecting with the saved settings");
        a.put(connect_reach.ARG_STARTED_BY, "restart"); // not the person's own tap: no app is opened after connecting
        return a;
    }

    // onStartCommand result: a session whose process Android ended (an update of Android System WebView ends every
    // process that loaded it, low memory) is started again. Android 12+ mostly refuses the location service then:
    // the refusal is caught and posts "open Bluetooth GNSS to connect", so a session never ends without a word.
    // A session that was stopped (stopSelf / stopService) is not started again. Sticky, not "redeliver": Android waits
    // twice the age of a start it keeps (ActiveServices.scheduleServiceRestartLocked), hours after a drive.
    static int restart_policy(int sdk) {
        return START_STICKY;
    }

    // notification title/text for the end of onStartCommand
    static String[] start_text(String problem, String bdaddr) { // bdaddr: the label shown
        if (problem == null)
            return new String[] {"Connecting...", bdaddr};
        return new String[] {"Not connected", problem + " - open Bluetooth GNSS to connect"};
    }

    static String normalize_bdaddr(String s) {
        return s == null ? "" : s.trim().toUpperCase(java.util.Locale.ROOT);
    }

    // logging on, but close() after a link loss dropped the streams
    static boolean need_reopen_logs(String log_uri, Object rx_fos) {
        return log_uri != null && !log_uri.isEmpty() && rx_fos == null;
    }

    // what the UI may call "sent": 0 when no Android test provider took the location
    static long reported_mock_ts(java.util.Set<String> registered, long ts) {
        return registered.isEmpty() ? 0 : ts;
    }

    static double arg_double(Map<String, Object> args, String key, double def) {
        Object v = args.get(key);
        if (v instanceof Number)
            return ((Number) v).doubleValue();
        if (v instanceof String) {
            try {
                double d = Double.parseDouble(((String) v).trim());
                if (!Double.isNaN(d) && !Double.isInfinite(d))
                    return d;
            } catch (NumberFormatException e) {
            }
        }
        return def;
    }

    // BLE only for BLE-only devices (and Qstarz); dual-mode receivers keep RFCOMM as up to 3.0.7
    static boolean use_ble_mode(boolean qstarz, int dev_type) {
        return qstarz || dev_type == BluetoothDevice.DEVICE_TYPE_LE;
    }

    // the last RMC said "V" (void): the receiver has no fix, do not feed its stale position
    static boolean mock_fix_usable(Map<String, Object> params) {
        return !"Invalid".equals(params.get("status"));
    }

    // receiver time from the last RMC; fallback when there is none
    static long gnss_time_ms(Map<String, Object> params, long fallback) {
        Object v = params.get("ANY_rmc_ts");
        if (v instanceof Number && ((Number) v).longValue() > 0)
            return ((Number) v).longValue();
        return fallback;
    }

    static double kmh_to_m_s(double kmh) {
        return kmh / 3.6;
    }

    // CPU awake while the receiver link is up: with the screen off (navigation app in front,
    // or logging), Doze would otherwise delay reading, parsing and mocking
    static final long LINK_WAKE_TIMEOUT_MS = 12L * 3600 * 1000; // safety net if a release is ever missed

    static boolean link_wake_wanted(boolean link_up, boolean closing) {
        return link_up && !closing;
    }

    private final Object m_wake_guard = new Object(); // taken alone, around PowerManager calls only
    private android.os.PowerManager.WakeLock m_link_wake;

    void link_wake(boolean link_up) {
        if (link_up && link_stale(CONNECT_TRY.get()))
            return; // a stopped try's link: the lock is the next session's (R28-B1)
        synchronized (m_wake_guard) {
            try {
                boolean want = link_wake_wanted(link_up, closing);
                if (link_wake_acquire_due(want, m_link_wake != null, m_link_wake != null && m_link_wake.isHeld())) {
                    if (m_link_wake == null) {
                        android.os.PowerManager pm = (android.os.PowerManager) getSystemService(Context.POWER_SERVICE);
                        m_link_wake = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "bluetooth_gnss:receiver_link");
                        m_link_wake.setReferenceCounted(false);
                    }
                    m_link_wake.acquire(LINK_WAKE_TIMEOUT_MS);
                    log(TAG, "link wake lock acquired");
                } else if (!want && m_link_wake != null) {
                    if (m_link_wake.isHeld())
                        m_link_wake.release();
                    m_link_wake = null;
                    log(TAG, "link wake lock released");
                }
            } catch (Throwable tr) {
                log(TAG, "link wake lock: " + tr);
            }
        }
    }

    // CPU awake while auto-reconnect waits and tries without a link (R33-B1): the loop's
    // Thread.sleep and the main Handler run on the uptime clock, which stops in deep sleep, so with
    // the screen off a lost receiver was retried only when something else woke the phone. Taken
    // once per outage (a connect try failed or the link dropped) for at most RECONNECT_WAKE_MAX_MS
    // (Android releases it then; later tries run whenever the phone is awake, as before), released
    // at link-up, give-up, Disconnect and onDestroy. Cost: up to 30 min of partial wake lock per
    // outage, counted by Play vitals like the link's own.
    static final long RECONNECT_WAKE_MAX_MS = 30L * 60 * 1000;
    volatile boolean m_reconnect_wake_taken; // this outage had its lock (held or timed out)
    private android.os.PowerManager.WakeLock m_reconnect_wake;

    static boolean reconnect_wake_due(boolean want, boolean auto_reconnecting, boolean taken) {
        return want && auto_reconnecting && !taken;
    }

    // Serialises the flag with its PowerManager call (R34-B2): the link's watcher thread, the
    // connect thread and the main thread all come here. Lock order: RECONNECT_WAKE, then
    // m_wake_guard, then Log's; nothing called under it comes back here or takes another lock.
    private static final Object RECONNECT_WAKE = new Object();

    // want: an outage began or goes on; !want: the outage or the retries ended
    void reconnect_wake(boolean want) {
        synchronized (RECONNECT_WAKE) {
            if (!want) {
                if (!m_reconnect_wake_taken)
                    return;
                m_reconnect_wake_taken = false;
                reconnect_wake_lock(false);
                return;
            }
            if (!reconnect_wake_due(want, is_auto_reconnecting(), m_reconnect_wake_taken))
                return;
            m_reconnect_wake_taken = true;
            reconnect_wake_lock(true);
            if (!is_auto_reconnecting()) { // stopped while it was taken (the stop forgets the loop first)
                m_reconnect_wake_taken = false;
                reconnect_wake_lock(false);
            }
        }
    }

    // The loop's own end: tested and released under the lock, so a start that replaced the loop
    // meanwhile keeps the lock its new outage took (R35-B1).
    void reconnect_wake_loop_ended(Thread loop) {
        synchronized (RECONNECT_WAKE) {
            if (m_auto_reconnect_thread == loop && !m_auto_reconnect)
                reconnect_wake(false);
        }
    }

    // The loop threw: the same test under the lock (R36-B1).
    void reconnect_wake_loop_threw(Thread loop) {
        synchronized (RECONNECT_WAKE) {
            if (m_auto_reconnect_thread == loop)
                reconnect_wake(false); // ended on its own: nothing retries
        }
    }

    // the PowerManager half (a JVM test records it instead)
    void reconnect_wake_lock(boolean hold) {
        try {
            synchronized (m_wake_guard) {
                if (hold) {
                    if (m_reconnect_wake == null) {
                        android.os.PowerManager pm = (android.os.PowerManager) getSystemService(Context.POWER_SERVICE);
                        m_reconnect_wake = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "bluetooth_gnss:reconnect");
                        m_reconnect_wake.setReferenceCounted(false);
                    }
                    m_reconnect_wake.acquire(RECONNECT_WAKE_MAX_MS);
                    // per outage: counted, a link that keeps dropping must not fill the trace (L23)
                    Log.repeat(TAG, "reconnect wake held", "reconnect wake lock: held while auto-reconnect retries (at most " + RECONNECT_WAKE_MAX_MS / 60_000 + " min per outage)");
                } else if (m_reconnect_wake != null) {
                    if (m_reconnect_wake.isHeld())
                        m_reconnect_wake.release();
                    m_reconnect_wake = null;
                }
            }
        } catch (Throwable tr) {
            Log.repeat(TAG, "reconnect wake lock", "reconnect wake lock: " + tr.getClass().getSimpleName());
        }
    }

    // ---- mock robustness helpers (test_mock_robustness) ----

    // AppOp mode of OPSTR_MOCK_LOCATION; null when it could not be read (then do not block)
    static boolean mock_app_selected(Integer appop_mode) {
        return appop_mode == null || appop_mode == AppOpsManager.MODE_ALLOWED;
    }

    // a provider left by a killed run (Android 10 throws "already exists"): it is ours
    static boolean add_failure_means_registered(Throwable t) {
        return t instanceof IllegalArgumentException && String.valueOf(t.getMessage()).contains("already exists");
    }

    // our test provider is gone (another app, mock app changed): register again
    static boolean set_failure_needs_reactivate(Throwable t) {
        return t instanceof IllegalArgumentException || t instanceof SecurityException;
    }

    // GoogleApiAvailability result; anything but SUCCESS (0) can post a "get Play services" notification
    static boolean use_gms_fused(int availability) {
        return availability == 0; // ConnectionResult.SUCCESS
    }

    static final long FUSED_RETRY_MS = 30_000;

    // retry deadlines: a clock that only goes forward (the wall clock can be set back)
    static long mono_ms() {
        return System.nanoTime() / 1_000_000L;
    }

    // a failed Play services mock mode is retried, not given up for the session
    static boolean fused_retry_due(long failed_at, long now) {
        return failed_at != 0 && now - failed_at >= FUSED_RETRY_MS;
    }

    static float mock_accuracy(float a) {
        return (Float.isNaN(a) || a <= 0) ? DEFAULT_MOCK_ACCURACY : a; // HDOP 0 = unknown, not perfect
    }

    // East offset in true metres -> degrees of longitude at that latitude (a degree of longitude
    // is cos(lat) x 111.32 km; the map's long press measures the same way). Near a pole, none.
    static double offset_lon_deg(double lon_m, double lat) {
        final double c = Math.cos(Math.toRadians(lat));
        if (Double.isNaN(c) || c < 1e-6)
            return 0;
        return lon_m * latlonMetersToDegMultiplier / c;
    }

    static boolean mock_speed_valid(double s) {
        return !Double.isNaN(s) && s >= 0;
    }

    // Bearing only when moving: a standing receiver's course is noise and Google Maps turned its
    // arrow by it (the phone's compass azimuth was tried below this speed and dropped). NaN = none.
    static final float MOCK_BEARING_MIN_SPEED = 1.5f; // m/s, as lib/gnss_view.dart headingMinSpeedMs
    static double mock_bearing_for(double course, float speed_m_s) {
        if (Double.isNaN(course) || Double.isInfinite(course) || Float.isNaN(speed_m_s) || speed_m_s <= MOCK_BEARING_MIN_SPEED)
            return Double.NaN;
        return course;
    }

    // Guards the test-provider set, the Play services client and their add/set/remove calls
    // against close() on another thread. Taken alone; inside only binder calls and posts to
    // the main thread (Task listeners run later on the main thread and do not take it).
    final Object m_mock_lock = new Object();
    volatile long m_fused_failed_at = 0;
    volatile int m_fused_gen = 0;
    volatile boolean m_gms_ok = false;
    String m_mock_gate_logged = null;

    Integer mock_appop_mode() {
        try {
            AppOpsManager ops = (AppOpsManager) getSystemService(Context.APP_OPS_SERVICE);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_MOCK_LOCATION, android.os.Process.myUid(), getPackageName());
            return ops.checkOpNoThrow(AppOpsManager.OPSTR_MOCK_LOCATION, android.os.Process.myUid(), getPackageName());
        } catch (Throwable t) {
            return null; // unknown: do not block
        }
    }

    // which providers get a LocationManager test provider on this API level
    static boolean lm_test_provider(String provider, int sdk) {
        if (FUSED_PROVIDER.equals(provider))
            return sdk >= Build.VERSION_CODES.S; // LocationManager.FUSED_PROVIDER exists from API 31
        return true;
    }

    // Play services fused mock results: a trace line only when the outcome changes, not per fix
    static String fused_status_line(String prev, String now) {
        if (now == null || now.equals(prev))
            return null;
        return "Play services fused mock: " + now;
    }

    volatile String m_fused_mode_status = null;
    volatile String m_fused_loc_status = null;

    // Play services' fused provider (what Google Maps reads): mock mode once per client, the
    // location per fix; a failure is retried after FUSED_RETRY_MS with false then true, because
    // play-services-location 21.4 ignores a second setMockMode(true). Called under m_mock_lock.
    // Mock mode lives in the Play services process: when that restarts mid-session (an update, a
    // low-memory kill) it is gone while setMockLocation may still be accepted, so it is asked for
    // again every FUSED_REASSERT_MS; on a Play services that still has it that is the ignored
    // second call (R8-C2).
    static final long FUSED_REASSERT_MS = 60_000;
    volatile long m_fused_mode_at = 0; // when mock mode was last asked for (mono_ms)

    static boolean fused_reassert_due(long asked_at, long now) {
        return now - asked_at >= FUSED_REASSERT_MS;
    }

    // a seam: JVM tests give a client of their own
    FusedLocationProviderClient fused_client() {
        return LocationServices.getFusedLocationProviderClient(this);
    }

    void fused_mock(Location loc) {
        long now = mono_ms();
        if (m_fused_failed_at != 0) {
            if (!fused_retry_due(m_fused_failed_at, now))
                return;
            try {
                if (fusedClient != null)
                    fusedClient.setMockMode(false);
            } catch (Throwable e) {
            }
            fusedClient = null;
            m_fused_failed_at = 0;
            m_fused_loc_failures = 0;
            m_fused_gen++;
            Log.repeat(TAG, "fused mock: retrying", "Play services fused mock: retrying (every 30 s while it fails)"); // L10-J2
        }
        final int gen = m_fused_gen;
        try {
            final boolean first = fusedClient == null;
            if (first)
                fusedClient = fused_client();
            if (first || fused_reassert_due(m_fused_mode_at, now)) {
                m_fused_mode_at = now;
                fusedClient.setMockMode(true)
                        .addOnSuccessListener(v -> {
                            if (gen == m_fused_gen)
                                fused_status(true, "ok");
                        })
                        .addOnFailureListener(e -> {
                            if (gen != m_fused_gen)
                                return;
                            fused_status(true, "failed: " + e);
                            m_fused_failed_at = mono_ms();
                        });
            }
            fusedClient.setMockLocation(loc)
                    .addOnSuccessListener(v -> {
                        if (gen != m_fused_gen)
                            return;
                        m_fused_loc_failures = 0;
                        fused_status(false, "ok");
                    })
                    .addOnFailureListener(e -> {
                        if (gen != m_fused_gen)
                            return;
                        fused_status(false, "failed: " + e);
                        if (fused_pause_after(++m_fused_loc_failures) && m_fused_failed_at == 0)
                            m_fused_failed_at = mono_ms();
                    });
        } catch (Throwable e) {
            fused_status(false, "failed: " + e);
            m_fused_failed_at = now;
        }
    }

    // Task callbacks run on the main thread; they only record and log the change
    void fused_status(boolean mode, String now) {
        String line = fused_status_line(mode ? m_fused_mode_status : m_fused_loc_status, now);
        if (mode)
            m_fused_mode_status = now;
        else
            m_fused_loc_status = now;
        if (line != null)
            log(TAG, (mode ? "setMockMode: " : "setMockLocation: ") + line);
    }

    public static final String FUSED_PROVIDER = "fused";
    public static final String GPS_PROVIDER = "gps";
    public static final float DEFAULT_MOCK_ACCURACY = 5.0f;
    public static final String NETWORK_PROVIDER = "network";
    // network too (as up to 2.0.8): apps that blend providers (issue #101) otherwise switch to a coarse real network fix
    String[] providers_to_mock = new String[] {FUSED_PROVIDER, GPS_PROVIDER, NETWORK_PROVIDER};
    Set<String> registered_test_providers = new HashSet<>();

    // the extras of the last mocked fix, for the Output settings (screen only, never logged)
    public static volatile Map<String, Object> g_last_extras = java.util.Collections.emptyMap();

    // location_extras' map as a Bundle (Integer -> putInt, the rest as strings); null if empty or failed
    static Bundle extras_bundle(Map<String, Object> p, int n_sats, double cep) {
        try {
            final Map<String, Object> x = location_extras.of(p, n_sats, status_readouts.pick(p, cep));
            g_last_extras = java.util.Collections.unmodifiableMap(x);
            if (x.isEmpty())
                return null;
            final Bundle b = new Bundle();
            for (Map.Entry<String, Object> e : x.entrySet()) {
                if (e.getValue() instanceof Integer)
                    b.putInt(e.getKey(), (Integer) e.getValue());
                else
                    b.putString(e.getKey(), String.valueOf(e.getValue()));
            }
            return b;
        } catch (Throwable tr) {
            Log.repeat(TAG, "extras_bundle " + fail_key(tr), "location extras failed: " + Log.short_stack(tr, 6)); // per fix
            return null;
        }
    }

    // the fix's elapsed-realtime stamp; a seam so JVM tests run setMock past it on a clock of their own
    long elapsed_realtime_ns() {
        return SystemClock.elapsedRealtimeNanos();
    }

    static final String ROLLOVER_KEY = "time: gps week rollover";

    private void setMock(double latitude, double longitude, float accuracy, float vaccuracy, double altitude, double bearing_degrees, float speed_m_s, boolean alt_is_elipsoidal, int n_sats, double hdop, String talker, long gnss_ts, HashMap<String, Object> out_object) throws Exception
    {
        if (closing) {
            d(TAG, "setmock ignore as already closing");
            return;
        }

        if (Double.isNaN(latitude)) {
            Log.d(TAG, "lat is NaN - omit setmock");
            return;
        }
        if (Double.isNaN(longitude)) {
            Log.d(TAG, "lon is NaN - omit setmock");
            return;
        }
        accuracy = mock_accuracy(accuracy);
        // a receiver past its GPS week rollover: the date it gives is 1024 weeks back (R16-C2)
        final int eras = gnss_time.eras_behind(gnss_ts, System.currentTimeMillis());
        if (eras > 0) {
            gnss_ts += eras * gnss_time.ERA_MS;
            out_object.put("gnss_week_rollover", eras);
            Log.repeat(TAG, ROLLOVER_KEY, "time: the receiver's date is " + eras + " x 1024 weeks behind the phone's clock (GPS week rollover)"
                    + " - corrected in the time sent, recorded and used for the datum");
        }
        if (!connect_reach.demo_may_mock(m_source, m_demo_mock)) {
            out_object.put("mock_location_set_ts", 0L); // DEMO: never sent unless the person turned it on
            out_object.put("mock_demo_not_sent", true);
            // what the screen reads (At a glance, course, map, Trip); no "set" position: nothing was sent (R18-B1)
            out_object.put("mock_location_base_lat", latitude);
            out_object.put("mock_location_base_lon", longitude);
            out_object.put("mock_location_base_alt", altitude);
            out_object.put("mock_location_set_accuracy", accuracy);
            out_object.put("mock_location_gnss_bearing", bearing_degrees);
            out_object.put("bearing_degrees", bearing_degrees);
            out_object.put("speed_m_s", (double) speed_m_s);
            out_object.put("speed_kmh", speed_m_s * 3.6);
            out_object.put("speed_mph", speed_m_s * 2.23694);
            out_object.put("n_sats", n_sats);
            out_object.put("accuracy", accuracy);
            // shown here only, but recorded when recording is on: the card says "Recording" (R7-A3)
            rec_row(System.currentTimeMillis(), latitude, longitude, altitude, gnss_ts, hdop, getDoubleOrNaN(out_object, "vdop"), accuracy,
                    vaccuracy, n_sats, speed_m_s, bearing_degrees, out_object);
            return;
        }

        //double sensor_azimuth = azimuthDeg;

        /*
        gpt:
        What Advanced Users Say

    "To make Google Maps work, I had to mock both GPS and fused providers, and make sure to match timestamps with System.currentTimeMillis()."

    "Setting speed and bearing carefully improved how Maps responds."

    "Don't set bearing when you're stationary or it'll mess up the arrow."
        * */

        if (m_link_wake != null)
            link_wake(true); // re-takes it after the 12 h safety timeout in long sessions
        long system_ts = System.currentTimeMillis();
        final mock_opts.opts mo = mock_opts.or_default(m_mock_opts);
        final long system_ts_nanos = mo.send ? elapsed_realtime_ns() : 0; // read before activation, as before
        if (mo.send)
            activate_mock_location(); //this will check a static flag and not re-activate if already active
        long mock_base_ts = (mock_location_timestamp_use_system_time? system_ts : gnss_ts);
        long mock_set_ts = mock_base_ts + ((long)(mock_timestamp_offset_secs*1000.0));
        out_object.put("mock_location_system_ts", system_ts);
        out_object.put("mock_location_gnss_ts", gnss_ts);
        out_object.put("mock_location_timestamp_use_system_time", mock_location_timestamp_use_system_time);
        out_object.put("mock_location_base_ts", mock_base_ts);
        out_object.put("mock_timestamp_offset_secs", mock_timestamp_offset_secs);
        // "Send positions to Android" off: connected and shown here, no provider gets it
        out_object.put("mock_location_set_ts", mo.send ? reported_mock_ts(registered_test_providers, mock_set_ts) : 0L);
        if (!mo.send)
            out_object.put("mock_send_off", true);

        out_object.put("mock_location_base_lat", latitude);
        out_object.put("mock_location_base_lon", longitude);
        out_object.put("mock_location_base_alt", altitude);
        out_object.put("mock_lat_offset_meters", mock_lat_offset_meters);
        out_object.put("mock_lon_offset_meters", mock_lon_offset_meters);
        out_object.put("mock_alt_offset_meters", mock_alt_offset_meters);
        // stationary hold (off by default): the anchor is sent while slower than the chosen speed
        mock_opts.hold h = m_hold;
        if (h == null) {
            h = new mock_opts.hold();
            m_hold = h;
        }
        final boolean held = mock_opts.hold_step(h, latitude, longitude, speed_m_s, mo.hold_kmh, System.nanoTime());
        if (held) {
            latitude = h.lat;
            longitude = h.lon;
        }
        // always present: the screen keeps a key's last value, so "held" must also say "not held"
        out_object.put("mock_held", held);
        out_object.put("mock_hold_kmh", mo.hold_kmh);
        out_object.put("mock_antenna_height_m", mo.antenna_h_m);
        if (mock_opts.ALT_MODEL.equals(mo.alt_ref)) {
            // WP18: h - N from the imported model, else the receiver's MSL (the screen says which)
            final double n = alt_is_elipsoidal ? geoid_grid.undulation(geoid_reader(), latitude, longitude) : Double.NaN;
            final double o = geoid_grid.orthometric(altitude, n);
            final String src = Double.isNaN(o) ? geoid_grid.SRC_MSL : geoid_grid.SRC_MODEL;
            out_object.put("mock_alt_src", src);
            altitude = Double.isNaN(o) ? getDoubleOrNaN(out_object, "alt") : o;
            alt_is_elipsoidal = false;
            if (!src.equals(m_geoid_src_told)) {
                m_geoid_src_told = src;
                Log.always(TAG, "geoid model: altitude sent from " + src);
            }
        }
        longitude += offset_lon_deg(mock_lon_offset_meters, latitude); // at the receiver's latitude
        latitude += mock_lat_offset_meters*latlonMetersToDegMultiplier;
        altitude = mock_opts.alt_sent(altitude, mo.antenna_h_m, mock_alt_offset_meters);
        // WP18 datum transformation (opt-in): only what goes to other apps; the screen and the
        // recording keep the receiver's WGS84 position
        final double rec_lat = latitude, rec_lon = longitude, rec_alt = altitude;
        final datum.params dp = m_datum;
        if (dp != null) {
            final boolean ell_sent = alt_is_elipsoidal && mock_opts.ALT_ELLIPSOIDAL.equals(mo.alt_ref);
            final double[] t = datum.transform(latitude, longitude, ell_sent ? altitude : Double.NaN, dp,
                    datum.decimal_year(gnss_ts > 0 ? gnss_ts : system_ts));
            latitude = t[0];
            longitude = t[1];
            if (ell_sent)
                altitude = t[2];
            out_object.put("mock_datum", dp.id);
        }
        out_object.put("mock_location_set_lat", latitude);
        out_object.put("mock_location_set_lon", longitude);
        out_object.put("mock_location_set_accuracy", accuracy);
        out_object.put("mock_location_set_vaccuracy", vaccuracy);
        out_object.put("mock_location_set_alt", altitude);
        out_object.put("mock_location_gnss_bearing", bearing_degrees);
        //out_object.put("mock_location_sensor_bearing", sensor_azimuth);
        out_object.put("mock_location_set_bearing", null);
        /// ////// modern way
        double mock_bearing = mock_bearing_for(bearing_degrees, speed_m_s);
        if (mo.course_filter > 0) {
            mock_opts.course cf = m_course;
            if (cf == null) {
                cf = new mock_opts.course();
                m_course = cf;
            }
            // only the moving course is filtered (NaN below the gate restarts it); the compass is not
            mock_bearing = mock_opts.course_step(cf, mock_bearing, mo.course_filter, System.nanoTime());
        }
        double bearing_kind = Double.isNaN(mock_bearing) ? 0 : 1;
        if (Double.isNaN(mock_bearing) && mo.send && mo.compass) {
            final compass_shell c = compass_get();
            if (c != null) {
                final double az = c.az_mag;
                final boolean fresh = mock_opts.compass_fresh(az, c.at_ns, c.accuracy, System.nanoTime());
                final double[] bp = mock_opts.bearing_pick(mock_bearing, true, fresh, az,
                        fresh ? compass_shell.declination(latitude, longitude, altitude, system_ts) : Double.NaN);
                mock_bearing = bp[0];
                bearing_kind = bp[1];
            }
        }
        if (!Double.isNaN(mock_bearing))
            out_object.put("mock_location_set_bearing", mock_bearing);
        final String bsrc = mock_opts.bearing_src(bearing_kind);
        out_object.put("mock_location_bearing_src", bsrc == null ? "none" : bsrc);
        final Bundle extras = extras_bundle(out_object, n_sats, get_connected_device_CEP());

        // nothing registered and no Play services mock: no provider would take the fix
        if (mo.send && (m_gms_ok || !registered_test_providers.isEmpty())) send: synchronized (m_mock_lock) {
        if (closing)
            return; // close() deactivated while this fix was on its way
        if (!mock_opts.or_default(m_mock_opts).send) {
            // switched off while this fix was on its way: deactivated, stays so (R2-C1), and
            // the event must not say "sent" (R3-C1)
            out_object.put("mock_location_set_ts", 0L);
            out_object.put("mock_send_off", true);
            break send;
        }
        if (mock_app_lost(mono_ms())) {
            out_object.put("mock_location_set_ts", 0L);
            break send;
        }
        LocationManager locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        String lost_provider = null;
        for (String provider : providers_to_mock) {
            try {
                //Log.d(TAG, "setmock to provider: " + provider + " START");

                Location newLocation = new Location(provider);
                newLocation.setTime(mock_set_ts);

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    newLocation.setMock(true);
                }

                newLocation.setLatitude(latitude);
                newLocation.setLongitude(longitude);
                newLocation.setAccuracy(accuracy);
                if (!Double.isNaN(altitude)) // RMC-only receivers: no altitude, not NaN
                    newLocation.setAltitude(altitude);
                if (!Float.isNaN(vaccuracy)) {
                    newLocation.setVerticalAccuracyMeters(vaccuracy);
                }

                if (!Double.isNaN(mock_bearing))
                    newLocation.setBearing((float) mock_bearing);

                if (mock_speed_valid(speed_m_s))
                    newLocation.setSpeed(speed_m_s);

                if (extras != null)
                    newLocation.setExtras(extras); // copied by setExtras


                newLocation.setElapsedRealtimeNanos(system_ts_nanos);

                if (registered_test_providers.contains(provider)) {
                    try {
                        locationManager.setTestProviderLocation(provider, newLocation);
                    } catch (Throwable tr) {
                        if (set_failure_needs_reactivate(tr))
                            lost_provider = provider + ": " + tr;
                        else
                            Log.repeat(TAG, "setTestProviderLocation " + provider + " " + fail_key(tr), "WARNING: setTestProviderLocation for provider: " + provider + " exception: " + tr);
                    }
                }
                if (TextUtils.equals(provider, FUSED_PROVIDER) && m_gms_ok)
                    fused_mock(newLocation);

            } catch (Throwable tr) {
                if (("" + tr).contains("unknown")) {
                    // ok
                } else {
                    Log.repeat(TAG, "setTestProviderLocation " + provider + " " + fail_key(tr), "WARNING: setTestProviderLocation for provider: " + provider + " exception: " + tr);
                }
            }
        }
        if (lost_provider != null) {
            // our provider is gone (mock app changed, removed by another app): register again soon
            log(TAG, "setMock: test provider lost (" + lost_provider + ") - registering again");
            registered_test_providers.clear();
            g_mock_location_active = false;
            m_next_mock_activation_ms = mono_ms() + 1000;
        }
        }
        /// /////////////////


        long intent_pos_broadcast_ts = System.currentTimeMillis();
        // "Send positions to Android" off = shown in this app only: a broadcast reaches other apps too
        try {
            JSONObject jo = new JSONObject();
            try {jo.put("java_ts", intent_pos_broadcast_ts);} catch (Exception e) {}
            try {jo.put("system_ts", intent_pos_broadcast_ts);} catch (Exception e) {}
            try {jo.put("gnss_ts", gnss_ts);} catch (Exception e) {}
            try {jo.put("latitude", latitude);} catch (Exception e) {}
            try {jo.put("longitude", longitude);} catch (Exception e) {}
            try {jo.put("altitude", altitude);} catch (Exception e) {}
            try {jo.put("accuracy", accuracy);} catch (Exception e) {}
            try {jo.put("bearing", mock_bearing);} catch (Exception e) {}
            try {jo.put("speed_m_s", speed_m_s);} catch (Exception e) {}
            try {jo.put("n_sats", n_sats);} catch (Exception e) {}
            if (mo.send)
                broadcast_if_sending(POSITION_UPDATE_INTENT_ACTION, jo.toString());
        } catch (Throwable tr) {
            Log.repeat(TAG, "broadcast " + fail_key(tr), "WARNING: broadcast position intent failed exception: " + Log.short_stack(tr, 6));
        }
        out_object.put("intent_pos_broadcast_ts", intent_pos_broadcast_ts);

        //////////////hooks
        out_object.put("hdop", hdop);
        out_object.put("location_from_talker", talker);
        out_object.put("lat", rec_lat);
        out_object.put("lon", rec_lon);
        out_object.put("alt", rec_alt);
        out_object.put("alt_type", alt_is_elipsoidal?"ellipsoidal":"orthometric");
        out_object.put("bearing_degrees", bearing_degrees);
        //out_object.put("sensor_azimuth", sensor_azimuth);
        out_object.put("speed_m_s", (double) speed_m_s);
        double speed_kmh = speed_m_s * 3.6;
        double speed_mph = speed_m_s * 2.23694;
        out_object.put("speed_kmh", speed_kmh);
        out_object.put("speed_mph", speed_mph);
        out_object.put("n_sats", n_sats);
        out_object.put("accuracy", accuracy);

        rec_row(mock_set_ts, rec_lat, rec_lon, rec_alt, gnss_ts, hdop, getDoubleOrNaN(out_object, "vdop"), accuracy, vaccuracy, n_sats,
                speed_m_s, bearing_degrees, out_object);
        if (m_log_bt_rx_fos != null) {
            try {
                m_log_bt_rx_fos.flush();
            } catch (Exception e) {
                Log.repeat(TAG, "flush bt rx " + fail_key(e), "WARNING: write bt rx file exception: " + Log.short_stack(e, 6));
            }
        }
    }

    // a seam: JVM tests start a sensor of their own
    compass_shell compass_start() {
        return compass_shell.start(this, m_handler);
    }

    // the rotation vector sensor, started at the first fix that wants it (once per session)
    compass_shell compass_get() {
        final compass_shell c = m_compass;
        if (c != null || m_compass_tried || closing)
            return c;
        m_compass_tried = true;
        compass_shell n = null;
        try {
            n = compass_start();
        } catch (Throwable tr) {
            n = null;
        }
        m_compass = n;
        // close() or the option going off ran compass_stop() while the sensor was starting and
        // found nothing to stop; both set their flag first, so it is seen here (R2-C3)
        if (n != null && (closing || !mock_opts.or_default(m_mock_opts).compass)) {
            compass_stop();
            return null;
        }
        log(TAG, n == null ? "compass bearing: no rotation vector sensor, no bearing when stopped" : "compass bearing: sensor started");
        return n;
    }

    private void deactivate_mock_location() {
        synchronized (m_mock_lock) {
            deactivate_mock_location_locked();
        }
    }

    private void deactivate_mock_location_locked() {
        //close_sensors();
        if (fusedClient != null) {
            try {
                fusedClient.setMockMode(false);
            } catch (Throwable tr) {
                Log.d(TAG, "WARNING: deactivate_mock_location() fusedClient.setMockMode(false) exception: "+Log.getStackTraceString(tr));
            }
            fusedClient = null;
        }
        m_fused_failed_at = 0;
        m_fused_loc_failures = 0;
        m_fused_gen++; // callbacks from this session are now ignored
        m_fused_mode_status = null;
        m_fused_loc_status = null;
        if (is_mock_location_active()) {
            log(TAG, "deactivate_mock_location1");
            try {
                LocationManager locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);

                for (String provider : providers_to_mock) {
                    try {
                        if (!lm_test_provider(provider, Build.VERSION.SDK_INT))
                            continue;
                        //Log.d(TAG, "deactivate_mock_location() provider: " + provider+" START");
                        // Remove the test provider safely
                        log(TAG, "deactivate_mock_location set enabled false");
                        locationManager.setTestProviderEnabled(provider, false);
                        locationManager.removeTestProvider(provider);
                        //Log.d(TAG, "deactivate_mock_location() provider: " + provider+" SUCCESS");
                    } catch (Throwable tr) {
                        //Log.d(TAG, "deactivate_mock_location() provider: " + provider+" FAILED exception: "+Log.getStackTraceString(tr));
                        if ((""+tr).contains("unknown")) {
                            //ok
                        } else {
                            log("WARNING: setTestProviderEnabled for provider: " + provider + " exception: " + tr);
                        }
                    }
                }

                registered_test_providers.clear();
                g_mock_location_active = false;
                m_handler.post(
                        new Runnable() {
                            @Override
                            public void run() {
                                log(TAG, "deactivate_mock_location toast");
                                updateNotification("Not sending location", dev_label(), "");
                            }
                        }
                );
                log(TAG, "deactivate_mock_location success");
            } catch (Exception e) {
                log(TAG, "deactivate_mock_location exception: " + getStackTraceString(e));
            }
        }
    }

    //TODO: tell user must set to none if want to use app again
    /*public static boolean isDeviceUsingMockProvider(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return Settings.Secure.getString(
                    context.getContentResolver(),
                    Settings.Secure.MOCK_LOCATION_APP
            ) != null;
        } else {
            return !Settings.Secure.getString(
                    context.getContentResolver(),
                    Settings.Secure.ALLOW_MOCK_LOCATION
            ).equals("0");
        }
    }*/

    static final long MOCK_ACTIVATION_RETRY_MS = 5000;
    long m_next_mock_activation_ms = 0;
    static final String MOCK_REFUSED_KEY = "mock activation refused";
    boolean m_mock_refused = false; // under m_mock_lock: the last activation try registered nothing

    static final long MOCK_APPOP_CHECK_MS = 5000;
    long m_next_appop_check_ms = 0; // under m_mock_lock

    // Another mock location app (or None) chosen while we send: Android 10+ then drops our positions without an
    // exception, so the choice is asked again while mocking. True = ours no longer: deactivated here, and the
    // activation tries go on (it can be chosen again). Under m_mock_lock.
    private boolean mock_app_lost(long now_ms) {
        if (now_ms < m_next_appop_check_ms)
            return false;
        m_next_appop_check_ms = now_ms + MOCK_APPOP_CHECK_MS;
        final Integer mode = mock_appop_mode();
        if (mock_app_selected(mode))
            return false;
        log(TAG, "setMock: no longer the selected mock location app (appop " + mode + ") - nothing is sent");
        deactivate_mock_location();
        m_gms_ok = false; // asked again at the next activation; true would find the loss again every 5 s
        m_next_mock_activation_ms = now_ms + MOCK_ACTIVATION_RETRY_MS;
        return true;
    }

    private void activate_mock_location() {
        synchronized (m_mock_lock) {
            activate_mock_location_locked();
        }
    }

    private void activate_mock_location_locked() {
        if (closing) {
            d(TAG, "activate_mock_location ignore as already closing");
            return;
        }
        // read under the lock: "Send positions to Android" may have gone off (and deactivated,
        // under this lock) after the fix on its way copied the options (R2-C1)
        if (!mock_opts.or_default(m_mock_opts).send)
            return;
        //init_sensors();
        if (!is_mock_location_active() && mono_ms() >= m_next_mock_activation_ms) {
            // Android 10+ add/set do nothing silently unless we are the selected mock app
            Integer mode = mock_appop_mode();
            if (!mock_app_selected(mode)) {
                m_next_mock_activation_ms = mono_ms() + MOCK_ACTIVATION_RETRY_MS;
                String why = "not the selected mock location app (appop " + mode + ")";
                if (!why.equals(m_mock_gate_logged))
                    log(TAG, "activate_mock_location: " + why + " - retrying every " + MOCK_ACTIVATION_RETRY_MS + " ms");
                m_mock_gate_logged = why;
                return;
            }
            m_mock_gate_logged = null;
            // a try after a refused one (every 5 s for as long as Android refuses): counted, not told again
            final boolean again = m_mock_refused;
            try {
                m_gms_ok = use_gms_fused(com.google.android.gms.common.GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(this));
            } catch (Throwable t) {
                m_gms_ok = false;
            }
            if (!again)
                log(TAG, "activate_mock_location: Play services fused mock " + (m_gms_ok ? "on" : "off (Play services not available)"));
            try {
                if (!again)
                    log(TAG, "activate_mock_location 0");
                LocationManager locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
                for (String provider : providers_to_mock) {
                    try {
                        if (!lm_test_provider(provider, Build.VERSION.SDK_INT))
                            continue;
                        try {
                            locationManager.removeTestProvider(provider); // a killed run may have left it (Android 10 then refuses add)
                        } catch (Throwable ignored) {
                        }
                        LocationProvider providerObj = locationManager.getProvider(provider);
                        if (providerObj != null) {
                            locationManager.addTestProvider(
                                    provider,
                                    providerObj.requiresNetwork(),
                                    providerObj.requiresSatellite(),
                                    providerObj.requiresCell(),
                                    providerObj.hasMonetaryCost(),
                                    providerObj.supportsAltitude(),
                                    providerObj.supportsSpeed(),
                                    providerObj.supportsBearing(),
                                    providerObj.getPowerRequirement(),
                                    providerObj.getAccuracy()
                            );
                        } else {
                            log("activate_mock_location: getProvider(" + provider + ") returned null, using defaults");
                            locationManager.addTestProvider(
                                    provider,
                                    false,  // requiresNetwork
                                    true,   // requiresSatellite
                                    false,  // requiresCell
                                    false,  // hasMonetaryCost
                                    true,   // supportsAltitude
                                    true,   // supportsSpeed
                                    true,   // supportsBearing
                                    android.location.Criteria.POWER_LOW,
                                    android.location.Criteria.ACCURACY_FINE
                            );
                        }
                        locationManager.setTestProviderEnabled(provider, true);
                        registered_test_providers.add(provider);
                        //Log.d(TAG, "activate_mock_location() provider: " + provider+" SUCCESS");
                    } catch (Throwable tr) {
                        if (add_failure_means_registered(tr)) {
                            try {
                                locationManager.setTestProviderEnabled(provider, true);
                            } catch (Throwable ignored) {
                            }
                            registered_test_providers.add(provider);
                        } else if (!("" + tr).contains("unknown")) {
                            Log.repeat(TAG, "mock add " + provider + " " + fail_key(tr), "WARNING: setTestProviderEnabled for provider: " + provider + " exception: " + tr);
                        }
                    }
                }
                if (registered_test_providers.isEmpty()) {
                    // e.g. not selected as the mock location app: report it and retry later, not per fix
                    m_next_mock_activation_ms = mono_ms() + MOCK_ACTIVATION_RETRY_MS;
                    m_mock_refused = true;
                    Log.repeat(TAG, MOCK_REFUSED_KEY, "activate_mock_location: no test provider accepted - is Bluetooth GNSS the selected mock location app? retry every " + MOCK_ACTIVATION_RETRY_MS + " ms");
                    return;
                }
                m_mock_refused = false;
                Log.repeat_reset(MOCK_REFUSED_KEY);
                m_handler.post(
                        new Runnable() {
                            @Override
                            public void run() {
                                log(TAG, "activate_mock_location 1");
                                updateNotification("Sending location to your apps", status_readouts.notif_text(m_notif_fix, dev_label()), "");
                            }
                        }
                );
                g_mock_location_active = true;
                log(TAG, "activate_mock_location 2");
            } catch (Exception e) {
                String st = getStackTraceString(e);
                if (st.contains("already exists")) {
                    log(TAG, "activate_mock_location exception but already exits so set success flag");
                    g_mock_location_active = true;
                    m_handler.post(
                            new Runnable() {
                                @Override
                                public void run() {
                                    updateNotification("Sending location to your apps", status_readouts.notif_text(m_notif_fix, dev_label()), "");
                                }
                            }
                    );
                }
                if (!g_mock_location_active) {
                    // not per fix: the next try waits like a refused one
                    m_next_mock_activation_ms = mono_ms() + MOCK_ACTIVATION_RETRY_MS;
                    m_mock_refused = true;
                }
                Log.repeat(TAG, "mock activate " + fail_key(e), "activate_mock_location exception: " + Log.short_stack(e, 6));
            }
            if (!again)
                log(TAG, "activate_mock_location done");
        }
    }

    static boolean g_mock_location_active = false;

    private boolean is_mock_location_active() {
        return g_mock_location_active;
    }

    public String get_connected_device_alias()
    {
        return dev_label();
    }

    String dev_label() {
        return label_for(m_dev_name, m_bdaddr);
    }

    static String label_for(String name, String bdaddr) {
        if (name != null && !name.trim().isEmpty())
            return name.trim();
        return "your receiver"; // never the address on screen
    }

    // Why the last session ended, in plain words; null when the user stopped it.
    // by_user: close() was called (it closes the socket before it interrupts the thread, so
    // the thread sees an IOException, not an InterruptedException)
    static String end_reason(boolean by_user, boolean was_connected, boolean bt_on, String label, Throwable e) {
        if (by_user || e instanceof InterruptedException)
            return null;
        if (!bt_on)
            return "Bluetooth was turned off";
        if (was_connected)
            return "Lost the connection to " + label + ". Is it still switched on and in range?";
        return "Could not reach " + label + ". Is it switched on and near this device?";
    }

    // end_reason for any source; Bluetooth's texts unchanged
    static String end_reason_for(String source, boolean by_user, boolean was_connected, boolean bt_on, String label, Throwable e) {
        if (SOURCE_BT.equals(source))
            return end_reason(by_user, was_connected, bt_on, label, e);
        if (by_user || e instanceof InterruptedException)
            return null;
        if (SOURCE_DEMO.equals(source))
            return was_connected ? "The DEMO replay stopped." : "Could not open the DEMO file. Choose another file or the bundled one in Settings.";
        if (SOURCE_SERIAL.equals(source)) {
            final int errno = serial_port.errno_of(e);
            if (!was_connected && errno != 0)
                return serial_port.open_error_text(label, errno);
            return was_connected ? "Lost the connection to " + label + "." : "Could not open " + label + ".";
        }
        final boolean usb = SOURCE_USB.equals(source);
        if (usb && e instanceof SecurityException)
            return "No USB permission for " + label + ". Allow USB access for it in Bluetooth GNSS.";
        if (was_connected)
            return "Lost the connection to " + label + (usb ? ". Is it still plugged in?" : ". Is it still on and on the same network?");
        if (usb)
            return "Could not reach " + label + ". Is it plugged in?";
        return "Could not reach " + label + ". Check the host and port, and that this device is on the same network.";
    }

    // absent or empty = Bluetooth, as before the source existed
    static String parse_source(Object v) {
        if (v == null)
            return SOURCE_BT;
        final String s = v.toString().trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty() || s.equals(SOURCE_BT))
            return SOURCE_BT;
        if (s.equals(SOURCE_USB) || s.equals(SOURCE_TCP) || s.equals(SOURCE_DEMO) || s.equals(SOURCE_SERIAL))
            return s;
        throw new IllegalArgumentException("unknown source: " + s);
    }

    // label of a USB/TCP source before it opens; throws on bad args (checked at start)
    static String stream_label(String source, Map<String, Object> args) {
        if (SOURCE_TCP.equals(source))
            return tcp_conn.parse_host(args.get(BT_ARG_TCP_HOST)) + ":" + tcp_conn.parse_port(args.get(BT_ARG_TCP_PORT));
        if (SOURCE_DEMO.equals(source))
            return connect_reach.DEMO_LABEL;
        if (SOURCE_SERIAL.equals(source)) {
            serial_port.parse_baud(args.get(serial_port.ARG_BAUD));
            return serial_port.parse_path(args.get(serial_port.ARG_PATH));
        }
        usb_serial_conn.parse_port(args.get(connect_reach.ARG_USB_PORT));
        usb_serial_conn.parse_baud(args.get(BT_ARG_USB_BAUD));
        usb_serial_conn.parse_usb_id(args.get(BT_ARG_USB_VENDOR_ID), BT_ARG_USB_VENDOR_ID);
        usb_serial_conn.parse_usb_id(args.get(BT_ARG_USB_PRODUCT_ID), BT_ARG_USB_PRODUCT_ID);
        return "USB receiver";
    }

    // a USB or TCP link feeding the same parser and callbacks as Bluetooth
    gnss_link stream_link(String source, Map<String, Object> args, final Context ctx) {
        if (SOURCE_TCP.equals(source)) {
            final String host = tcp_conn.parse_host(args.get(BT_ARG_TCP_HOST));
            final int port = tcp_conn.parse_port(args.get(BT_ARG_TCP_PORT));
            return new stream_conn(SOURCE_TCP, on -> tcp_conn.open(host, port, tcp_conn.CONNECT_TIMEOUT_MS, tcp_conn.READ_TIMEOUT_MS, on), this, NativeParser::feed_bytes);
        }
        if (SOURCE_DEMO.equals(source)) {
            final Object u = args.get(connect_reach.ARG_DEMO_URI);
            final String uri = u == null ? "" : u.toString().trim();
            return new stream_conn(SOURCE_DEMO, on -> {
                log(TAG, "demo: replaying " + (uri.isEmpty() ? "the bundled file" : "a file the person chose"));
                return demo_replay.open(uri.isEmpty() ? ctx.getAssets().open(demo_replay.BUNDLED_ASSET)
                        : ctx.getContentResolver().openInputStream(android.net.Uri.parse(uri)));
            }, this, NativeParser::feed_bytes);
        }
        if (SOURCE_SERIAL.equals(source)) {
            final String path = serial_port.parse_path(args.get(serial_port.ARG_PATH));
            final int baud = serial_port.parse_baud(args.get(serial_port.ARG_BAUD));
            return new stream_conn(SOURCE_SERIAL, on -> {
                m_dev_name = path;
                return serial_port.open(serial_port.NATIVE, path, baud, on);
            }, this, NativeParser::feed_bytes);
        }
        final int port = usb_serial_conn.parse_port(args.get(connect_reach.ARG_USB_PORT));
        final Object name_arg = args.get(BT_ARG_USB_DEVICE_NAME);
        final String name = name_arg == null ? null : name_arg.toString();
        final int vid = usb_serial_conn.parse_usb_id(args.get(BT_ARG_USB_VENDOR_ID), BT_ARG_USB_VENDOR_ID);
        final int pid = usb_serial_conn.parse_usb_id(args.get(BT_ARG_USB_PRODUCT_ID), BT_ARG_USB_PRODUCT_ID);
        final int baud = usb_serial_conn.parse_baud(args.get(BT_ARG_USB_BAUD));
        return new stream_conn(SOURCE_USB, on -> {
            android.hardware.usb.UsbManager m = (android.hardware.usb.UsbManager) ctx.getSystemService(Context.USB_SERVICE);
            android.hardware.usb.UsbDevice d = usb_serial_conn.find(m, name, vid, pid);
            if (d != null)
                m_dev_name = usb_serial_conn.label(d);
            return usb_serial_conn.open(ctx, d, baud, port);
        }, this, NativeParser::feed_bytes);
    }

    public static volatile String g_last_end_reason = "";
    public static volatile long g_last_end_ts = 0;

    static void set_last_end(String reason) {
        g_last_end_reason = reason == null ? "" : reason;
        g_last_end_ts = System.currentTimeMillis(); // shown as a clock time
    }

    // Binder given to clients
    private final IBinder m_binder = new LocalBinder();
    // the screen host bound last (MainActivity); swapped atomically (tests build the
    // service without its constructor: no field initializer, a static updater)
    volatile app_calls mainActivity;
    static final java.util.concurrent.atomic.AtomicReferenceFieldUpdater<bluetooth_gnss_service, app_calls> UI_HOST =
            java.util.concurrent.atomic.AtomicReferenceFieldUpdater.newUpdater(bluetooth_gnss_service.class, app_calls.class, "mainActivity");

    public void set_callback(app_calls cb)
    {
        mainActivity = cb;
    }

    /** A host that leaves takes only its own callback away (another host may have bound since). */
    public void drop_callback(app_calls cb)
    {
        UI_HOST.compareAndSet(this, cb, null);
    }


    public final String[] GGA_MESSAGE_TALKER_TRY_LIST = {
            "GN",
            "GA",
            "GB",
            "GP",
            "GL",
            "GQ"
    };

    double m_device_cep = 5.0;
    double DEFAULT_UBLOX_M8030_CEP = 2.0;
    double DEFAULT_UBLOX_ZED_F9P_CEP = 1.5;

    public double get_connected_device_CEP()
    {
        return m_device_cep;
    }

    public static double getDoubleOrNaN(Map<String,Object> map, String key) {
        Object v = map.get(key);
        return (v instanceof Number) ? ((Number)v).doubleValue() : Double.NaN;
    }
    
    // One position from the parser's state at an RMC: what is mocked and logged.
    static final class fix {
        final double lat, lon, alt, hdop, vdop, speed_m_s, bearing, accuracy, vaccuracy;
        final boolean alt_is_ellipsoidal;
        final int n_sats;
        final long gnss_ts;
        final status_readouts.accuracy acc; // values and their sources, for the UI

        fix(double lat, double lon, double alt, boolean alt_is_ellipsoidal, double hdop, double vdop, double speed_m_s,
            double bearing, status_readouts.accuracy acc, int n_sats, long gnss_ts) {
            this.lat = lat;
            this.lon = lon;
            this.alt = alt;
            this.alt_is_ellipsoidal = alt_is_ellipsoidal;
            this.hdop = hdop;
            this.vdop = vdop;
            this.speed_m_s = speed_m_s;
            this.bearing = bearing;
            this.acc = acc;
            this.accuracy = acc.h;
            this.vaccuracy = acc.v;
            this.n_sats = n_sats;
            this.gnss_ts = gnss_ts;
        }
    }


    // Pure: the parser state at an RMC -> the fix to mock and log, or null when there is none.
    static fix fix_from_params(Map<String, Object> p, double cep, String[] sats_used_keys) {
        return fix_from_params(p, cep, sats_used_keys, mock_opts.ALT_ELLIPSOIDAL);
    }

    // alt_ref: mock_opts.ALT_ELLIPSOIDAL (when the receiver gave its geoid separation) or ALT_MSL
    static fix fix_from_params(Map<String, Object> p, double cep, String[] sats_used_keys, String alt_ref) {
        Object ts = p.get("lat_ts"), la = p.get("lat"), lo = p.get("lon");
        if (!(ts instanceof Number) || ((Number) ts).longValue() <= 0 || !(la instanceof Number) || !(lo instanceof Number) || !mock_fix_usable(p))
            return null;
        boolean ell = mock_opts.alt_is_ellipsoidal(p, alt_ref);
        double alt = getDoubleOrNaN(p, ell ? "ellipsoidal_height" : "alt");
        int n_sats = 0;
        for (String sk : sats_used_keys) {
            Object v = p.get(sk);
            if (v instanceof Number)
                n_sats += ((Number) v).intValue();
        }
        if (n_sats == 0 && p.get("n_sats_used") instanceof Number)
            n_sats = ((Number) p.get("n_sats_used")).intValue(); // no per-talker count: the parser's total
        double hdop = getDoubleOrNaN(p, "hdop");
        double vdop = getDoubleOrNaN(p, "vdop");
        double speed = getDoubleOrNaN(p, "speed_over_ground") * 0.514444; // knots -> m/s
        // VTG's true_course, else RMC's course
        double bearing = getDoubleOrNaN(p, p.containsKey("true_course") ? "true_course" : "course");
        // GST, else PUBX, else DOP x CEP: the rule is in status_readouts.pick
        final status_readouts.accuracy acc = status_readouts.pick(p, cep);
        return new fix(((Number) la).doubleValue(), ((Number) lo).doubleValue(), alt, ell, hdop, vdop, speed, bearing, acc, n_sats,
                gnss_time_ms(p, ((Number) ts).longValue()));
    }

    // segment: 1 at the start of a recording, +1 when the link is back after a loss or recording resumes
    static final String CSV_HEADER = "time,lat,lon,alt,gnss_time,hdop,vdop,accuracy,vaccuracy,n_sats,speed_m_s,bearing,segment\n";
    static final DateTimeFormatter CSV_LOCAL_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.US);
    static final DateTimeFormatter CSV_GNSS_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).withZone(ZoneOffset.UTC);

    // Pure: one location CSV row. time = the timestamp given to the mock (local zone), gnss_time = the
    // receiver's (UTC); lat/lon/alt are what was mocked (offsets applied).
    static String csv_line(long mock_ts, java.time.ZoneId zone, double lat, double lon, double alt, long gnss_ts, double hdop, double vdop,
                           double accuracy, double vaccuracy, int n_sats, double speed_m_s, double bearing, int segment) {
        return CSV_LOCAL_TIME.format(Instant.ofEpochMilli(mock_ts).atZone(zone)) + "," + lat + "," + lon + "," + alt + ","
                + CSV_GNSS_TIME.format(Instant.ofEpochMilli(gnss_ts)) + "," + hdop + "," + vdop + "," + accuracy + "," + vaccuracy + "," + n_sats + ","
                + speed_m_s + "," + bearing + "," + segment + "\n";
    }

    // The switch is read under the lock its turning off deactivates under (mock_opts_set), so
    // once that returned no position leaves; a copy read earlier in the fix is stale (R3-C1).
    void broadcast_if_sending(String action, String json) {
        final Object lock = m_mock_lock;
        synchronized (lock == null ? this : lock) { // null: a test built the service without its constructor
            if (mock_opts.or_default(m_mock_opts).send)
                send_json_broadcast(action, json);
        }
    }

    // the one place a position leaves the app as a broadcast (tests replace it)
    void send_json_broadcast(String action, String json) {
        Intent intent = new Intent();
        intent.setAction(action);
        intent.putExtra(INTENT_EXTRA_DATA_JSON_KEY, json);
        getApplicationContext().sendBroadcast(intent);
    }

    public void onPositionUpdate(HashMap<String, Object> params_map) {

        if (closing)
            return; // as on_read_object: per event, nothing to tell
        final long view_gen = m_view_gen; // the view this fix may feed: one close() later it feeds none (R3-J6)

        if (Boolean.TRUE.equals(params_map.get("gga_only"))) {
            // counts only: no position broadcast, nothing to mock
            view_feed.event(params_map, () -> !closing && view_gen == m_view_gen);
            try {
                final app_calls ui = mainActivity;
                if (ui != null)
                    ui.onPositionUpdate(params_map);
            } catch (Exception e) {
                event_fail(TAG, "gga-only event to activity", e); // once a second
            }
            return;
        }

        JSONObject jo = new JSONObject();
        for (String k :params_map.keySet()) {
            try {
                final Object v = params_map.get(k);
                jo.put(k, v == null ? null : JSONObject.wrap(v)); // Android writes a raw map or list as quoted toString text
            } catch (Exception e) {}
        }

        //log(TAG, "service: onPositionUpdate() start");
        // a DEMO replay reaches other apps (this broadcast, the mock providers) only if the person turned that on
        // nor with "Send positions to Android" off: shown in this app only
        if (connect_reach.demo_may_mock(m_source, m_demo_mock)) try {
            broadcast_if_sending(PARSED_NMEA_UPDATE_INTENT_ACTION, jo.toString());
        } catch (Throwable tr) {
            Log.repeat(TAG, "broadcast " + fail_key(tr), "WARNING: broadcast position intent failed exception: " + Log.short_stack(tr, 6));
        }
        fix f = null;
        try {
            f = fix_from_params(params_map, get_connected_device_CEP(), SATS_USED_KEYS, mock_opts.or_default(m_mock_opts).alt_ref);
            if (f != null)
                setMock(f.lat, f.lon, (float) f.accuracy, (float) f.vaccuracy, f.alt, f.bearing, (float) f.speed_m_s, f.alt_is_ellipsoidal, f.n_sats, f.hdop, "", f.gnss_ts, params_map);
        } catch (Exception e) {
            Log.repeat(TAG, "onPositionUpdate " + fail_key(e), "bluetooth_gnss_service onPositionUpdate exception: " + Log.short_stack(e, 6));
        }
        note_fix_state(f != null, mock_taken(params_map));
        gsv_ask_step(f != null, params_map);
        if (f != null)
            status_readouts.put_accuracy(f.acc, params_map);
        notif_usable(f != null);
        put_status(params_map, params_map.get("ANY_fix_quality"));
        m_alarm_vals = alarm_rules.vals_from(params_map, f == null ? -1 : f.n_sats, System.nanoTime());
        put_log_files(params_map);

        //log(TAG, "service: on_updated_nmea_params() act");

        //report params to activity
        view_feed.event(params_map, () -> !closing && view_gen == m_view_gen); // the view state the web screen shows (phase 4)
        try {
            final app_calls ui = mainActivity;
            if (ui != null) {
                ui.onPositionUpdate(params_map);
            }
        } catch (Exception e) {
            event_fail(TAG, "fix to activity", e); // per fix
        }
    }

    status_readouts.rates m_rates; // read path only; no initializer (tests build the service without its constructor)
    volatile String m_notif_fix; // fix type in the notification, null = none known

    // One fix arrived: update rate and data rate for the UI, the fix type for the notification.
    void put_status(Map<String, Object> out, Object fix_quality) {
        try {
            if (m_rates == null)
                m_rates = new status_readouts.rates();
            status_readouts.rate_add(m_rates, System.nanoTime(), m_rx_bytes);
            status_readouts.put_rates(m_rates, out);
            ble_battery.put(out); // a BLE receiver with the Battery Service; nothing otherwise
            notif_fix(status_readouts.fix_label(fix_quality));
        } catch (Throwable tr) {
            Log.repeat(TAG, "put_status " + fail_key(tr), "put_status exception: " + Log.short_stack(tr, 6));
        }
    }

    // once per change of fix type, while sending; updateNotification never throws
    void notif_fix(String f) {
        // "No fix" is the title's word, after its 5 s: never beside "Sending location" (R6-A3)
        if (status_readouts.is_no_fix_label(f)) {
            if (m_notif_bad_ns != 0)
                return; // the fix is going: the title's change tells it, a short gap writes nothing
            f = null; // a usable fix whose GGA says 0: no type claimed
        }
        if (java.util.Objects.equals(f, m_notif_fix))
            return;
        m_notif_fix = f;
        notif_post();
    }

    long m_notif_bad_ns; // first epoch without a usable fix, 0 = the last one had it (read path only)
    volatile boolean m_notif_no_fix; // the notification says "No fix"
    volatile boolean m_notif_silent; // the link is up and the receiver sends nothing (written by the watch loop only)

    // A tunnel: the link is up and nothing is sent, so the notification must not say "Sending".
    // Once per change; "no fix" only after it held NOTIF_NO_FIX_NS, back at the first usable fix.
    void notif_usable(boolean usable) {
        try {
            final long now = elapsed_realtime_ns();
            if (usable)
                m_notif_bad_ns = 0;
            else if (m_notif_bad_ns == 0)
                m_notif_bad_ns = now == 0 ? 1 : now;
            final boolean no_fix = status_readouts.no_fix_held(m_notif_bad_ns, now);
            if (no_fix == m_notif_no_fix)
                return;
            m_notif_no_fix = no_fix;
            notif_post();
        } catch (Throwable tr) {
            Log.repeat(TAG, "notif_usable " + fail_key(tr), "notif_usable exception: " + Log.short_stack(tr, 6));
        }
    }

    void notif_post() {
        if (m_handler == null)
            return;
        m_handler.post(() -> {
            if (closing)
                return;
            if (!is_mock_location_active())
                surface_publish(); // nothing is sent and the title says so; the widget's fix word still follows
            else
                updateNotification(status_readouts.notif_title(m_notif_no_fix, m_notif_silent),
                        status_readouts.notif_text(m_notif_no_fix || m_notif_silent ? null : m_notif_fix, dev_label()), "");
        });
    }

    public int get_ntrip_cb_count()
    {
        return m_ntrip_cb_count;
    }

    @Override
    public void onLog(Date d, String livel, String tag, String msg) {
        /*HashMap<String, Object> ret = new HashMap<>();
        ret.put("tx", false);
        ret.put("name", tag);
        ret.put("contents", msg);
        m_activity_for_nmea_param_callbacks.onDeviceMessage(gnss_sentence_parser.MessageType.App, ret);*/
    }

    /**
     * Class used for the client Binder.  Because we know this service always
     * runs in the same process as its clients, we don't need to deal with IPC.
     */
    public class LocalBinder extends Binder {
        public bluetooth_gnss_service getService() {
            // Return this instance of LocalService so clients can call public methods
            return bluetooth_gnss_service.this;
        }
    }

    volatile boolean m_is_bound = false;

    @Override
    public boolean onUnbind(Intent intent) {
        log(TAG, "onUnbind()");
        m_is_bound = false;
        return true; // ask for onRebind(), which sets m_is_bound again (onBind runs only once)
    }

    @Override
    public void onRebind(Intent intent) {
        log(TAG, "onRebind()");
        m_is_bound = true;
        super.onRebind(intent);
    }

    @Override
    public IBinder onBind(Intent intent) {
        m_is_bound = true;
        log(TAG, "onBind()");
        return m_binder;
    }

    @Override
    public void onDestroy() {
        log(TAG, "onDestroy()");
        // a service that is only bound, never started or its session ended (m_started: final 9 F1), is let go each time
        // the screen is hidden: the share goes on (final 5 F1)
        if (m_started)
            com.clearevo.bluetooth_gnss.share_sender.stop("service ended"); // never blocks
        view_feed.reset(1);
        stop_watch();
        run_record(false);
        boolean was_connected = close();
        if (curInstance == this)
            curInstance = null; // MainActivity reads state from it while unbound
        stop_auto_reconnect_thread();
        close_log_files(); // close() kept them if it ran while auto-reconnect was still on
        close_ntrip(); // close() kept it the same way
        outputs_stop("service stopped");
        raw_rec.seal(); // written out and closed; the next data opens a new one
        try {
            session_record.clear(getApplicationContext().getFilesDir()); // stopped, not killed: nothing to start again
        } catch (Exception e) {
            session_record_failed(e);
        }
        try {
            com.clearevo.bluetooth_gnss.surface_shell.publish(getApplicationContext(), surface_rules.NONE);
        } catch (Throwable tr) {
            Log.repeat(TAG, "surface " + tr.getClass().getSimpleName(), "surface: not updated (" + tr.getClass().getSimpleName() + ")");
        }
        log(TAG, "Stopped Bluetooth GNSS Service");
    }
}
